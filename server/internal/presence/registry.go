// Package presence tracks short-lived authenticated connections.
// Device identity and revocation remain durable in PostgreSQL; this registry
// only answers whether a device has a live server connection.
package presence

import (
	"sync"
	"time"

	"github.com/google/uuid"
)

const DefaultTTL = 45 * time.Second

type Entry struct {
	UserID     uuid.UUID
	DeviceID   uuid.UUID
	Connection uuid.UUID
	Role       string
	LastSeenAt time.Time
}

type Registry struct {
	mu        sync.Mutex
	ttl       time.Duration
	clock     func() time.Time
	entries   map[uuid.UUID]Entry
	byDevice  map[uuid.UUID]map[uuid.UUID]struct{}
	byUser    map[uuid.UUID]map[uuid.UUID]struct{}
	lastPrune time.Time
}

func New(ttl time.Duration) *Registry {
	if ttl <= 0 {
		ttl = DefaultTTL
	}
	return &Registry{
		ttl:      ttl,
		clock:    time.Now,
		entries:  make(map[uuid.UUID]Entry),
		byDevice: make(map[uuid.UUID]map[uuid.UUID]struct{}),
		byUser:   make(map[uuid.UUID]map[uuid.UUID]struct{}),
	}
}

func (r *Registry) Register(userID, deviceID, connectionID uuid.UUID, role string) {
	if r == nil || userID == uuid.Nil || deviceID == uuid.Nil || connectionID == uuid.Nil {
		return
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	now := r.clock()
	r.maybePruneLocked(now)
	if old, exists := r.entries[connectionID]; exists {
		r.removeIndexLocked(connectionID, old)
	}
	entry := Entry{
		UserID: userID, DeviceID: deviceID, Connection: connectionID,
		Role: role, LastSeenAt: now,
	}
	r.entries[connectionID] = entry
	r.addIndexLocked(connectionID, entry)
}

func (r *Registry) Touch(connectionID uuid.UUID) bool {
	if r == nil || connectionID == uuid.Nil {
		return false
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	now := r.clock()
	entry, ok := r.entries[connectionID]
	if !ok {
		return false
	}
	if !entry.LastSeenAt.After(now.Add(-r.ttl)) {
		r.deleteLocked(connectionID, entry)
		return false
	}
	entry.LastSeenAt = now
	r.entries[connectionID] = entry
	return true
}

func (r *Registry) Remove(connectionID uuid.UUID) {
	if r == nil || connectionID == uuid.Nil {
		return
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	if entry, ok := r.entries[connectionID]; ok {
		r.deleteLocked(connectionID, entry)
	}
}

func (r *Registry) Online(userID, deviceID uuid.UUID) (time.Time, bool) {
	if r == nil || userID == uuid.Nil || deviceID == uuid.Nil {
		return time.Time{}, false
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	cutoff := r.clock().Add(-r.ttl)
	conns := r.byDevice[deviceID]
	var latest time.Time
	for connID := range conns {
		entry, ok := r.entries[connID]
		if !ok || !entry.LastSeenAt.After(cutoff) {
			if ok {
				r.deleteLocked(connID, entry)
			} else {
				delete(conns, connID)
			}
			continue
		}
		if entry.UserID == userID && entry.LastSeenAt.After(latest) {
			latest = entry.LastSeenAt
		}
	}
	return latest, !latest.IsZero()
}

// OnlineDevice reports the newest live connection for a device when the
// account is not known to the caller (for example, the admin connection list).
func (r *Registry) OnlineDevice(deviceID uuid.UUID) (time.Time, bool) {
	if r == nil || deviceID == uuid.Nil {
		return time.Time{}, false
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	cutoff := r.clock().Add(-r.ttl)
	conns := r.byDevice[deviceID]
	var latest time.Time
	for connID := range conns {
		entry, ok := r.entries[connID]
		if !ok || !entry.LastSeenAt.After(cutoff) {
			if ok {
				r.deleteLocked(connID, entry)
			} else {
				delete(conns, connID)
			}
			continue
		}
		if entry.LastSeenAt.After(latest) {
			latest = entry.LastSeenAt
		}
	}
	return latest, !latest.IsZero()
}

// OnlineDeviceCount returns distinct devices with a live connection. Roles
// accept both realtime labels (pc/android) and durable device types.
func (r *Registry) OnlineDeviceCount(userID uuid.UUID, roles ...string) int {
	if r == nil || userID == uuid.Nil {
		return 0
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	cutoff := r.clock().Add(-r.ttl)
	allowed := make(map[string]struct{}, len(roles))
	for _, role := range roles {
		allowed[role] = struct{}{}
	}
	devices := make(map[uuid.UUID]struct{})
	conns := r.byUser[userID]
	for connID := range conns {
		entry, ok := r.entries[connID]
		if !ok || !entry.LastSeenAt.After(cutoff) {
			if ok {
				r.deleteLocked(connID, entry)
			} else {
				delete(conns, connID)
			}
			continue
		}
		if len(allowed) > 0 && !presenceRoleAllowed(allowed, entry.Role) {
			continue
		}
		devices[entry.DeviceID] = struct{}{}
	}
	return len(devices)
}

func presenceRoleAllowed(allowed map[string]struct{}, role string) bool {
	if _, ok := allowed[role]; ok {
		return true
	}
	if role == "WINDOWS_PC" || role == "PC_AGENT" {
		_, ok := allowed["pc"]
		return ok
	}
	if role == "ANDROID" {
		_, ok := allowed["android"]
		return ok
	}
	return false
}

func (r *Registry) addIndexLocked(id uuid.UUID, entry Entry) {
	if r.byDevice == nil {
		r.byDevice = make(map[uuid.UUID]map[uuid.UUID]struct{})
	}
	if r.byUser == nil {
		r.byUser = make(map[uuid.UUID]map[uuid.UUID]struct{})
	}
	if r.byDevice[entry.DeviceID] == nil {
		r.byDevice[entry.DeviceID] = make(map[uuid.UUID]struct{})
	}
	r.byDevice[entry.DeviceID][id] = struct{}{}
	if r.byUser[entry.UserID] == nil {
		r.byUser[entry.UserID] = make(map[uuid.UUID]struct{})
	}
	r.byUser[entry.UserID][id] = struct{}{}
}

func (r *Registry) removeIndexLocked(id uuid.UUID, entry Entry) {
	if set := r.byDevice[entry.DeviceID]; set != nil {
		delete(set, id)
		if len(set) == 0 {
			delete(r.byDevice, entry.DeviceID)
		}
	}
	if set := r.byUser[entry.UserID]; set != nil {
		delete(set, id)
		if len(set) == 0 {
			delete(r.byUser, entry.UserID)
		}
	}
}

func (r *Registry) deleteLocked(id uuid.UUID, entry Entry) {
	delete(r.entries, id)
	r.removeIndexLocked(id, entry)
}

func (r *Registry) maybePruneLocked(now time.Time) {
	interval := r.ttl / 4
	if interval < time.Second {
		interval = time.Second
	}
	if interval > 10*time.Second {
		interval = 10 * time.Second
	}
	if !r.lastPrune.IsZero() && now.After(r.lastPrune) && now.Sub(r.lastPrune) < interval {
		return
	}
	r.lastPrune = now
	cutoff := now.Add(-r.ttl)
	for id, entry := range r.entries {
		if !entry.LastSeenAt.After(cutoff) {
			r.deleteLocked(id, entry)
		}
	}
}
