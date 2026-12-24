// Package controllease coordinates mode-aware control lease acquisition,
// renewal, and release across the ephemeral coordinator and durable PostgreSQL
// fencing store for both mobile API and browser workspace endpoints.
package controllease

import (
	"context"
	"errors"
	"sync"
	"time"

	"github.com/google/uuid"
	"github.com/redis/go-redis/v9"
	"github.com/termlink/termlink/server/internal/kv"
	"github.com/termlink/termlink/server/internal/store"
)

const rollbackTimeout = 3 * time.Second

var (
	ErrPermissionDenied = errors.New("control permission not granted")
	ErrLeaseHeld        = errors.New("control lease held by another device")
	ErrLeaseNotHeld     = errors.New("control lease not held")
	ErrUnavailable      = errors.New("control lease coordinator unavailable")
)

type Store interface {
	SessionPermission(ctx context.Context, userID, deviceID, sessionID uuid.UUID) (string, error)
	SessionControlPolicy(ctx context.Context, userID, deviceID, sessionID uuid.UUID) (store.SessionControlPolicy, error)
	SaveLease(ctx context.Context, userID, actorID, leaseID, sessionID, holderID uuid.UUID, expiresAt time.Time, version int64, auditAction, traceID string) error
	DeleteLease(ctx context.Context, userID, actorID, sessionID, leaseID uuid.UUID, auditAction, traceID string) error
}

type Coordinator interface {
	AcquireWithMode(ctx context.Context, sessionID, holderID uuid.UUID, duration time.Duration, collaborative bool) (kv.Lease, error)
	GetLease(ctx context.Context, sessionID uuid.UUID) (kv.Lease, error)
	RenewForDevice(ctx context.Context, lease kv.Lease, deviceID uuid.UUID, duration time.Duration) (kv.Lease, error)
	ReleaseForDevice(ctx context.Context, lease kv.Lease, deviceID uuid.UUID) (accepted, released bool, err error)
	RollbackForDevice(ctx context.Context, lease kv.Lease, deviceID uuid.UUID) (accepted, released bool, err error)
}

type Service struct {
	Store       Store
	Coordinator Coordinator
	OnRollback  func(ctx context.Context, stage string, err error, sessionID, leaseID uuid.UUID)
}

type RenewResult struct {
	Lease   kv.Lease
	Expired bool
}

type refMutex struct {
	mu   sync.Mutex
	refs int
}

var (
	sessionLocksMu sync.Mutex
	sessionLocks   = map[uuid.UUID]*refMutex{}
)

// lockSession serializes lease mutations per session so a failed durable write
// rollback can never race with and evict a concurrent newer renewal.
func lockSession(sessionID uuid.UUID) func() {
	sessionLocksMu.Lock()
	entry := sessionLocks[sessionID]
	if entry == nil {
		entry = &refMutex{}
		sessionLocks[sessionID] = entry
	}
	entry.refs++
	sessionLocksMu.Unlock()

	entry.mu.Lock()
	return func() {
		entry.mu.Unlock()
		sessionLocksMu.Lock()
		entry.refs--
		if entry.refs == 0 && sessionLocks[sessionID] == entry {
			delete(sessionLocks, sessionID)
		}
		sessionLocksMu.Unlock()
	}
}

func boundedCleanupContext(ctx context.Context) (context.Context, context.CancelFunc) {
	return context.WithTimeout(context.WithoutCancel(ctx), rollbackTimeout)
}

func (s Service) Acquire(ctx context.Context, userID, deviceID, sessionID uuid.UUID, duration time.Duration, traceID string) (kv.Lease, error) {
	unlock := lockSession(sessionID)
	defer unlock()

	permission, err := s.Store.SessionPermission(ctx, userID, deviceID, sessionID)
	if err != nil {
		return kv.Lease{}, err
	}
	if permission != "CONTROL" && permission != "MANAGE" {
		return kv.Lease{}, ErrPermissionDenied
	}
	policy, err := s.Store.SessionControlPolicy(ctx, userID, deviceID, sessionID)
	if err != nil {
		return kv.Lease{}, err
	}
	if !policy.Valid() {
		return kv.Lease{}, ErrPermissionDenied
	}
	collaborative := policy.Mode == store.ControlModeCollaborative
	lease, err := s.Coordinator.AcquireWithMode(ctx, sessionID, deviceID, duration, collaborative)
	if err != nil {
		if errors.Is(err, kv.ErrLeaseHeld) {
			return kv.Lease{}, ErrLeaseHeld
		}
		return kv.Lease{}, ErrUnavailable
	}
	if err := s.Store.SaveLease(ctx, userID, deviceID, lease.ID, lease.SessionID, lease.HolderDeviceID, lease.ExpiresAt, lease.Version, "lease.acquire", traceID); err != nil {
		cleanupCtx, cancel := boundedCleanupContext(ctx)
		defer cancel()
		if _, _, rollbackErr := s.Coordinator.RollbackForDevice(cleanupCtx, lease, deviceID); rollbackErr != nil && s.OnRollback != nil {
			s.OnRollback(cleanupCtx, "lease_acquire_cache_rollback_failed", rollbackErr, sessionID, lease.ID)
		}
		return kv.Lease{}, err
	}
	return lease, nil
}

func (s Service) Renew(ctx context.Context, userID, deviceID, sessionID, leaseID uuid.UUID, duration time.Duration, traceID string) (RenewResult, error) {
	unlock := lockSession(sessionID)
	defer unlock()

	permission, permissionErr := s.Store.SessionPermission(ctx, userID, deviceID, sessionID)
	if permissionErr != nil && !errors.Is(permissionErr, store.ErrDenied) {
		return RenewResult{}, permissionErr
	}
	if permissionErr != nil || (permission != "CONTROL" && permission != "MANAGE") {
		existing, leaseErr := s.Coordinator.GetLease(ctx, sessionID)
		if leaseErr != nil && !errors.Is(leaseErr, redis.Nil) {
			return RenewResult{}, ErrUnavailable
		}
		if leaseErr == nil && existing.ID == leaseID {
			accepted, released, releaseErr := s.Coordinator.ReleaseForDevice(ctx, existing, deviceID)
			if releaseErr != nil {
				return RenewResult{}, ErrUnavailable
			}
			if accepted && !released {
				return RenewResult{}, ErrPermissionDenied
			}
		}
		if err := s.Store.DeleteLease(ctx, userID, deviceID, sessionID, leaseID, "lease.revoke.permission", traceID); err != nil {
			return RenewResult{}, err
		}
		return RenewResult{}, ErrPermissionDenied
	}
	policy, err := s.Store.SessionControlPolicy(ctx, userID, deviceID, sessionID)
	if err != nil {
		return RenewResult{}, err
	}
	if !policy.Valid() {
		return RenewResult{}, ErrPermissionDenied
	}
	lease, err := s.Coordinator.GetLease(ctx, sessionID)
	if errors.Is(err, redis.Nil) {
		if err := s.Store.DeleteLease(ctx, userID, deviceID, sessionID, leaseID, "lease.release", traceID); err != nil {
			return RenewResult{}, err
		}
		return RenewResult{Expired: true}, nil
	}
	if err != nil {
		return RenewResult{}, ErrUnavailable
	}
	if lease.ID != leaseID {
		return RenewResult{}, ErrLeaseNotHeld
	}
	if policy.Mode != store.ControlModeCollaborative && lease.HolderDeviceID != deviceID {
		cleanupCtx, cancel := boundedCleanupContext(ctx)
		defer cancel()
		accepted, released, releaseErr := s.Coordinator.ReleaseForDevice(cleanupCtx, lease, deviceID)
		if releaseErr != nil {
			return RenewResult{}, ErrUnavailable
		}
		if accepted && released {
			if deleteErr := s.Store.DeleteLease(cleanupCtx, userID, deviceID, sessionID, leaseID, "lease.release", traceID); deleteErr != nil {
				return RenewResult{}, deleteErr
			}
		}
		return RenewResult{}, ErrLeaseNotHeld
	}
	renewed, err := s.Coordinator.RenewForDevice(ctx, lease, deviceID, duration)
	if err != nil {
		if errors.Is(err, kv.ErrLeaseHeld) {
			return RenewResult{}, ErrLeaseNotHeld
		}
		return RenewResult{}, ErrUnavailable
	}
	if err := s.Store.SaveLease(ctx, userID, deviceID, renewed.ID, renewed.SessionID, renewed.HolderDeviceID, renewed.ExpiresAt, renewed.Version, "", traceID); err != nil {
		cleanupCtx, cancel := boundedCleanupContext(ctx)
		defer cancel()
		if accepted, released, releaseErr := s.Coordinator.RollbackForDevice(cleanupCtx, renewed, deviceID); releaseErr != nil {
			if s.OnRollback != nil {
				s.OnRollback(cleanupCtx, "lease_renewal_cache_rollback_failed", releaseErr, sessionID, leaseID)
			}
		} else if accepted && released {
			if deleteErr := s.Store.DeleteLease(cleanupCtx, userID, deviceID, sessionID, leaseID, "", traceID); deleteErr != nil && s.OnRollback != nil {
				s.OnRollback(cleanupCtx, "lease_renewal_store_rollback_failed", deleteErr, sessionID, leaseID)
			}
		}
		return RenewResult{}, err
	}
	return RenewResult{Lease: renewed}, nil
}

func (s Service) Release(ctx context.Context, userID, deviceID, sessionID, leaseID uuid.UUID, traceID string) error {
	unlock := lockSession(sessionID)
	defer unlock()

	permission, err := s.Store.SessionPermission(ctx, userID, deviceID, sessionID)
	if err != nil {
		return err
	}
	if permission != "CONTROL" && permission != "MANAGE" {
		return ErrPermissionDenied
	}
	lease, err := s.Coordinator.GetLease(ctx, sessionID)
	if errors.Is(err, redis.Nil) {
		return s.Store.DeleteLease(ctx, userID, deviceID, sessionID, leaseID, "lease.release", traceID)
	}
	if err != nil {
		return ErrUnavailable
	}
	if lease.ID != leaseID {
		return ErrLeaseNotHeld
	}
	accepted, released, err := s.Coordinator.ReleaseForDevice(ctx, lease, deviceID)
	if err != nil {
		return ErrUnavailable
	}
	if !accepted {
		return ErrLeaseNotHeld
	}
	if released {
		return s.Store.DeleteLease(ctx, userID, deviceID, sessionID, leaseID, "lease.release", traceID)
	}
	return nil
}
