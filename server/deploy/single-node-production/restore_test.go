package deployment

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
)

func TestRestoreRequiresStoppedApplication(t *testing.T) {
	cases := []struct {
		name       string
		stopFails  bool
		listFails  bool
		inspectBad bool
		containers string
		state      string
		allowed    bool
	}{
		{name: "stop failure", stopFails: true, containers: "one", state: "running"},
		{name: "still running", containers: "one", state: "running"},
		{name: "restarting", containers: "one", state: "restarting"},
		{name: "paused", containers: "one", state: "paused"},
		{name: "unknown state", containers: "one", state: "unknown"},
		{name: "list failure", listFails: true},
		{name: "inspect failure", containers: "one", inspectBad: true},
		{name: "another application still running", containers: "one\ntwo", state: "exited"},
		{name: "already stopped", containers: "one", state: "exited", allowed: true},
		{name: "not started", containers: "one", state: "created", allowed: true},
		{name: "dead container", containers: "one", state: "dead", allowed: true},
		{name: "fresh restore without application container", allowed: true},
	}
	source, err := os.ReadFile("termlink-deploy")
	if err != nil {
		t.Fatal(err)
	}
	functions := deploymentFunction(t, string(source), "assert_stopped_service") + "\n" + deploymentFunction(t, string(source), "restore_runtime")
	for _, test := range cases {
		t.Run(test.name, func(t *testing.T) {
			directory := t.TempDir()
			trace := filepath.Join(directory, "commands")
			functionPath := filepath.Join(directory, "functions.sh")
			if err := os.WriteFile(functionPath, []byte(functions), 0600); err != nil {
				t.Fatal(err)
			}
			script := `set -Eeuo pipefail
TEMP_PATHS=()
COMPOSE=(compose_fixture)
SECRET_NAMES=(postgres-password)
DATA_DIR="$FIXTURE_ROOT/data"
SECRETS_DIR="$FIXTURE_ROOT/secrets"
mkdir -p "$DATA_DIR" "$SECRETS_DIR"
: > "$FIXTURE_ROOT/backup"
: > "$FIXTURE_ROOT/identity"
: > "$FIXTURE_TRACE"
need_command() { :; }
log() { :; }
die() { printf '%s\n' "$*" >&2; exit 1; }
age() {
  while [[ $# -gt 0 ]]; do
    if [[ "$1" == --output ]]; then : > "$2"; return 0; fi
    shift
  done
  return 1
}
validate_restore_payload() {
  printf 'validate\n' >> "$FIXTURE_TRACE"
  mkdir -p "$2/database" "$2/secrets"
  printf 'self-owned fixture dump\n' > "$2/database/termlink.dump"
  printf 'self-owned fixture value' > "$2/secrets/postgres-password"
}
compose_fixture() {
  printf 'compose %s\n' "$*" >> "$FIXTURE_TRACE"
  case "$1" in
    stop) [[ "$FIXTURE_STOP_FAILS" == false ]] ;;
    ps)
      [[ "$FIXTURE_LIST_FAILS" == false ]] || return 31
      printf '%s\n' "$FIXTURE_CONTAINERS"
      ;;
    *) cat >/dev/null ;;
  esac
}
docker() {
  printf 'docker %s\n' "$*" >> "$FIXTURE_TRACE"
  [[ "$1" == inspect && "$FIXTURE_INSPECT_BAD" == false ]] || return 32
  if [[ "${@: -1}" == two ]]; then printf 'running\n'; else printf '%s\n' "$FIXTURE_STATE"; fi
}
apply_secret_permissions() { :; }
verify_secrets() { :; }
start_stack() { printf 'start_stack\n' >> "$FIXTURE_TRACE"; }
doctor_runtime() { :; }
source "$FIXTURE_FUNCTIONS"
restore_runtime "$FIXTURE_ROOT/backup" "$FIXTURE_ROOT/identity" true
[[ "$RESTORE_ACTIVE" == 0 ]]
`
			command := exec.Command("bash", "-c", script)
			command.Stdin = strings.NewReader("")
			command.Env = append(os.Environ(),
				"FIXTURE_ROOT="+directory, "TMPDIR="+directory,
				"FIXTURE_TRACE="+trace, "FIXTURE_FUNCTIONS="+functionPath,
				fmt.Sprintf("FIXTURE_STOP_FAILS=%t", test.stopFails),
				fmt.Sprintf("FIXTURE_LIST_FAILS=%t", test.listFails),
				fmt.Sprintf("FIXTURE_INSPECT_BAD=%t", test.inspectBad),
				"FIXTURE_CONTAINERS="+test.containers, "FIXTURE_STATE="+test.state)
			output, runErr := command.CombinedOutput()
			commands, err := os.ReadFile(trace)
			if err != nil {
				t.Fatal(err)
			}
			if (runErr == nil) != test.allowed {
				t.Fatalf("allowed=%t, result=%v, output=%s, commands=%s", test.allowed, runErr, output, commands)
			}
			text := string(commands)
			if !strings.HasPrefix(text, "validate\ncompose stop server\n") {
				t.Fatalf("restore did not validate before stopping: %s", text)
			}
			for _, action := range []string{"dropdb", "createdb", "pg_restore", "start_stack"} {
				if strings.Contains(text, action) != test.allowed {
					t.Fatalf("action %q allowed=%t, commands=%s", action, test.allowed, text)
				}
			}
			if test.allowed && !strings.Contains(text, "compose ps --all --quiet server\n") {
				t.Fatalf("restore skipped stopped-state confirmation: %s", text)
			}
		})
	}
}

// Execute the production functions while replacing only external commands.
func deploymentFunction(t *testing.T, source, name string) string {
	t.Helper()
	start := strings.Index(source, name+"() {\n")
	if start < 0 {
		t.Fatalf("deployment function %s is missing", name)
	}
	body := source[start:]
	end := strings.Index(body, "\n}\n")
	if end < 0 {
		t.Fatalf("deployment function %s has no end", name)
	}
	return body[:end+3]
}
