package controllease

import (
	"context"
	"errors"
	"sync/atomic"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/termlink/termlink/server/internal/kv"
	"github.com/termlink/termlink/server/internal/store"
)

type fakeVersions struct{ next atomic.Int64 }

func (f *fakeVersions) NextControlLeaseVersion(context.Context) (int64, error) {
	return f.next.Add(1), nil
}

type fakeStore struct {
	permission string
	permErr    error
	policy     store.SessionControlPolicy
	policyErr  error
	saveErr    error
	deleteErr  error
	saves      []string
	deletes    []string
}

func (f *fakeStore) SessionPermission(context.Context, uuid.UUID, uuid.UUID, uuid.UUID) (string, error) {
	if f.permErr != nil {
		return "", f.permErr
	}
	return f.permission, nil
}

func (f *fakeStore) SessionControlPolicy(context.Context, uuid.UUID, uuid.UUID, uuid.UUID) (store.SessionControlPolicy, error) {
	if f.policyErr != nil {
		return store.SessionControlPolicy{}, f.policyErr
	}
	return f.policy, nil
}

func (f *fakeStore) SaveLease(_ context.Context, _, _, leaseID, _, _ uuid.UUID, _ time.Time, _ int64, auditAction, _ string) error {
	if f.saveErr != nil {
		return f.saveErr
	}
	f.saves = append(f.saves, auditAction+":"+leaseID.String())
	return nil
}

func (f *fakeStore) DeleteLease(_ context.Context, _, _, _, leaseID uuid.UUID, auditAction, _ string) error {
	if f.deleteErr != nil {
		return f.deleteErr
	}
	f.deletes = append(f.deletes, auditAction+":"+leaseID.String())
	return nil
}

func TestControlLeaseModeEnforcementAndDurableRollback(t *testing.T) {
	coord, err := kv.NewMemoryCoordinator(&fakeVersions{})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = coord.Close() })
	st := &fakeStore{
		permission: "MANAGE",
		policy: store.SessionControlPolicy{
			Mode: store.ControlModeSingle, LocalPriority: true, PolicyVersion: 1,
			PCID: uuid.New(), PCDeviceID: uuid.New(),
		},
	}
	svc := Service{Store: st, Coordinator: coord}
	ctx := context.Background()
	userID, sessionID, devA, devB := uuid.New(), uuid.New(), uuid.New(), uuid.New()

	// Save failure rolls back coordinator lease cleanly
	st.saveErr = errors.New("pg down")
	if _, err := svc.Acquire(ctx, userID, devA, sessionID, 30*time.Second, "t1"); err == nil {
		t.Fatal("expected acquire failure when SaveLease fails")
	}
	if _, err := coord.GetLease(ctx, sessionID); err == nil {
		t.Fatal("expected coordinator lease to be rolled back after SaveLease failure")
	}
	st.saveErr = nil

	// SINGLE mode: devA acquires, devB is rejected
	leaseA, err := svc.Acquire(ctx, userID, devA, sessionID, 30*time.Second, "t2")
	if err != nil {
		t.Fatalf("acquire A: %v", err)
	}
	if _, err := svc.Acquire(ctx, userID, devB, sessionID, 30*time.Second, "t3"); !errors.Is(err, ErrLeaseHeld) {
		t.Fatalf("SINGLE acquire B got %v, want ErrLeaseHeld", err)
	}
	if _, err := svc.Renew(ctx, userID, devB, sessionID, leaseA.ID, 30*time.Second, "t4"); !errors.Is(err, ErrLeaseNotHeld) {
		t.Fatalf("SINGLE renew B got %v, want ErrLeaseNotHeld", err)
	}

	// TAKEOVER mode also enforces holder-only in V1
	st.policy.Mode = store.ControlModeTakeover
	if _, err := svc.Acquire(ctx, userID, devB, sessionID, 30*time.Second, "t5"); !errors.Is(err, ErrLeaseHeld) {
		t.Fatalf("TAKEOVER acquire B got %v, want ErrLeaseHeld", err)
	}

	// COLLABORATIVE mode allows devB to join and renew
	st.policy.Mode = store.ControlModeCollaborative
	leaseB, err := svc.Acquire(ctx, userID, devB, sessionID, 30*time.Second, "t6")
	if err != nil || leaseB.ID != leaseA.ID || leaseB.Version != leaseA.Version {
		t.Fatalf("COLLABORATIVE acquire B=%+v err=%v", leaseB, err)
	}
	if _, err := svc.Renew(ctx, userID, devB, sessionID, leaseA.ID, 30*time.Second, "t7"); err != nil {
		t.Fatalf("COLLABORATIVE renew B: %v", err)
	}

	// Switching back to SINGLE rejects non-holder devB renewal
	st.policy.Mode = store.ControlModeSingle
	if _, err := svc.Renew(ctx, userID, devB, sessionID, leaseA.ID, 30*time.Second, "t8"); !errors.Is(err, ErrLeaseNotHeld) {
		t.Fatalf("renew B after switch to SINGLE got %v, want ErrLeaseNotHeld", err)
	}

	// Releasing devA deletes durable lease since devB was evicted
	if err := svc.Release(ctx, userID, devA, sessionID, leaseA.ID, "t9"); err != nil {
		t.Fatalf("release A: %v", err)
	}
	if len(st.deletes) != 1 {
		t.Fatalf("expected 1 durable delete, got %v", st.deletes)
	}

	// M1: Mode switch to SINGLE when non-holder is the last remaining participant deletes durable row.
	st.policy.Mode = store.ControlModeCollaborative
	lease2, err := svc.Acquire(ctx, userID, devA, sessionID, 30*time.Second, "t10")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := svc.Acquire(ctx, userID, devB, sessionID, 30*time.Second, "t11"); err != nil {
		t.Fatal(err)
	}
	// Primary holder devA releases while devB remains.
	if err := svc.Release(ctx, userID, devA, sessionID, lease2.ID, "t12"); err != nil {
		t.Fatal(err)
	}
	st.policy.Mode = store.ControlModeSingle
	if _, err := svc.Renew(ctx, userID, devB, sessionID, lease2.ID, 30*time.Second, "t13"); !errors.Is(err, ErrLeaseNotHeld) {
		t.Fatalf("expected ErrLeaseNotHeld on final non-holder eviction, got %v", err)
	}
	if len(st.deletes) != 2 {
		t.Fatalf("expected durable delete after final participant eviction, got %v", st.deletes)
	}
}
