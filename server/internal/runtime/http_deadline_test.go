package runtime

import (
	"errors"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/gorilla/websocket"
	"github.com/termlink/termlink/server/internal/config"
)

func TestNewHTTPServerBoundsRequestReadTime(t *testing.T) {
	server := NewHTTPServer(config.Config{}, nil)
	if server.ReadTimeout != 20*time.Second || server.ReadHeaderTimeout != 5*time.Second {
		t.Fatalf("read deadlines = %s/%s, want 20s/5s", server.ReadTimeout, server.ReadHeaderTimeout)
	}
	if server.IdleTimeout != time.Minute || server.WriteTimeout != 0 {
		t.Fatalf("idle/write deadlines changed: %s/%s", server.IdleTimeout, server.WriteTimeout)
	}
}

func TestHTTPReadDeadlineAllowsNormalBody(t *testing.T) {
	const body = `{"value":"normal request"}`
	server := httptest.NewUnstartedServer(nil)
	server.Config = NewHTTPServer(config.Config{}, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		actual, err := io.ReadAll(r.Body)
		if err != nil {
			t.Errorf("read normal body: %v", err)
			w.WriteHeader(http.StatusRequestTimeout)
			return
		}
		if string(actual) != body {
			t.Errorf("body = %q", actual)
		}
		w.WriteHeader(http.StatusNoContent)
	}))
	server.Config.ReadTimeout = time.Second
	server.Start()
	defer server.Close()

	response, err := server.Client().Post(server.URL+"/body", "application/json", strings.NewReader(body))
	if err != nil {
		t.Fatal(err)
	}
	defer response.Body.Close()
	if response.StatusCode != http.StatusNoContent {
		t.Fatalf("status = %d, want 204", response.StatusCode)
	}
}

func TestHTTPReadDeadlineExpiresDuringHandlerBodyRead(t *testing.T) {
	const deadline = 50 * time.Millisecond
	readResult := make(chan error, 1)
	server := httptest.NewUnstartedServer(nil)
	server.Config = NewHTTPServer(config.Config{}, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		// The client sends its complete body normally; defer the handler's read.
		<-time.After(3 * deadline)
		_, err := io.ReadAll(r.Body)
		readResult <- err
		if err != nil {
			w.WriteHeader(http.StatusRequestTimeout)
			return
		}
		w.WriteHeader(http.StatusNoContent)
	}))
	server.Config.ReadTimeout = deadline
	server.Start()
	defer server.Close()
	client := server.Client()
	client.Timeout = 2 * time.Second
	response, err := client.Post(server.URL+"/body", "application/octet-stream", strings.NewReader(strings.Repeat("x", 64<<10)))
	if err != nil {
		t.Fatal(err)
	}
	defer response.Body.Close()
	if response.StatusCode != http.StatusRequestTimeout {
		t.Fatalf("status = %d, want 408", response.StatusCode)
	}
	select {
	case err := <-readResult:
		var timeout net.Error
		if !errors.As(err, &timeout) || !timeout.Timeout() {
			t.Fatalf("body read error = %v, want timeout", err)
		}
	case <-time.After(time.Second):
		t.Fatal("handler did not finish")
	}
}

func TestWebSocketUpgradeClearsHTTPReadDeadlineAndKeepsOwnDeadline(t *testing.T) {
	const deadline = 50 * time.Millisecond
	readResult := make(chan error, 1)
	server := httptest.NewUnstartedServer(nil)
	server.Config = NewHTTPServer(config.Config{}, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		upgrader := websocket.Upgrader{}
		socket, err := upgrader.Upgrade(w, r, nil)
		if err != nil {
			readResult <- err
			return
		}
		defer socket.Close()
		kind, body, err := socket.ReadMessage()
		if err == nil {
			err = socket.WriteMessage(kind, body)
		}
		if err != nil {
			readResult <- err
			return
		}
		if err = socket.SetReadDeadline(time.Now().Add(deadline)); err == nil {
			_, _, err = socket.ReadMessage()
		}
		readResult <- err
	}))
	server.Config.ReadTimeout = deadline
	server.Start()
	defer server.Close()

	client, _, err := websocket.DefaultDialer.Dial("ws"+strings.TrimPrefix(server.URL, "http")+"/socket", nil)
	if err != nil {
		t.Fatal(err)
	}
	defer client.Close()
	// Normal upgraded traffic remains valid after the HTTP request deadline.
	<-time.After(3 * deadline)
	if err := client.SetWriteDeadline(time.Now().Add(time.Second)); err != nil {
		t.Fatal(err)
	}
	if err := client.WriteMessage(websocket.TextMessage, []byte("normal websocket message")); err != nil {
		t.Fatal(err)
	}
	if err := client.SetReadDeadline(time.Now().Add(time.Second)); err != nil {
		t.Fatal(err)
	}
	_, reply, err := client.ReadMessage()
	if err != nil || string(reply) != "normal websocket message" {
		t.Fatalf("upgraded reply = %q, error = %v", reply, err)
	}
	select {
	case err := <-readResult:
		var timeout net.Error
		if !errors.As(err, &timeout) || !timeout.Timeout() {
			t.Fatalf("websocket's own read deadline error = %v, want timeout", err)
		}
	case <-time.After(time.Second):
		t.Fatal("websocket's own deadline did not expire")
	}
}
