// Package kv owns short-lived, reconstructible Valkey state.
package kv

import (
	"context"
	"errors"
	"fmt"
	"strconv"
	"strings"
	"time"

	"github.com/google/uuid"
	"github.com/redis/go-redis/v9"
)

type Valkey struct {
	Client        *redis.Client
	LeaseVersions LeaseVersionSource
}

type OpenOptions struct {
	PoolSize     int
	MinIdleConns int
	DialTimeout  time.Duration
	ReadTimeout  time.Duration
	WriteTimeout time.Duration
	PoolTimeout  time.Duration
}

func Open(ctx context.Context, redisURL string) (*Valkey, error) {
	return OpenWithOptions(ctx, redisURL, OpenOptions{})
}

func OpenWithOptions(ctx context.Context, redisURL string, config OpenOptions) (*Valkey, error) {
	options, err := redis.ParseURL(redisURL)
	if err != nil {
		return nil, fmt.Errorf("parse Valkey URL: %w", err)
	}
	if config.PoolSize > 0 {
		options.PoolSize = config.PoolSize
	}
	if config.MinIdleConns >= 0 {
		options.MinIdleConns = config.MinIdleConns
	}
	if config.DialTimeout > 0 {
		options.DialTimeout = config.DialTimeout
	}
	if config.ReadTimeout > 0 {
		options.ReadTimeout = config.ReadTimeout
	}
	if config.WriteTimeout > 0 {
		options.WriteTimeout = config.WriteTimeout
	}
	if config.PoolTimeout > 0 {
		options.PoolTimeout = config.PoolTimeout
	}
	client := redis.NewClient(options)
	if err := client.Ping(ctx).Err(); err != nil {
		_ = client.Close()
		return nil, fmt.Errorf("ping Valkey: %w", err)
	}
	return &Valkey{Client: client}, nil
}
func (v *Valkey) Close() error {
	if v == nil || v.Client == nil {
		return nil
	}
	return v.Client.Close()
}
func (v *Valkey) Ping(ctx context.Context) error { return v.Client.Ping(ctx).Err() }

func (v *Valkey) Consume(ctx context.Context, scope, nonce string, ttl time.Duration) (bool, error) {
	return v.Client.SetNX(ctx, "proof:"+scope+":"+nonce, "1", ttl).Result()
}

var fixedWindowRateScript = redis.NewScript(`
local current=redis.call('GET',KEYS[1])
if current and tonumber(current)>=tonumber(ARGV[1]) then return 0 end
current=redis.call('INCR',KEYS[1])
if current==1 then redis.call('PEXPIRE',KEYS[1],ARGV[2]) end
return 1`)

func (v *Valkey) Allow(ctx context.Context, key string, limit int64, window time.Duration) (bool, error) {
	if key == "" || limit < 1 || window <= 0 {
		return false, errors.New("invalid rate limit request")
	}
	allowed, err := fixedWindowRateScript.Run(ctx, v.Client, []string{key}, limit, window.Milliseconds()).Int64()
	return allowed == 1, err
}

func (v *Valkey) Publish(ctx context.Context, channel string, id uuid.UUID) error {
	if channel == "" || id == uuid.Nil {
		return errors.New("authority notification is invalid")
	}
	return v.Client.Publish(ctx, channel, id.String()).Err()
}

func (v *Valkey) Subscribe(ctx context.Context, channels ...string) (AuthoritySubscription, error) {
	if len(channels) == 0 {
		return nil, errors.New("authority notification channels are required")
	}
	for _, channel := range channels {
		if channel == "" {
			return nil, errors.New("authority notification channel is empty")
		}
	}
	subscription := v.Client.Subscribe(ctx, channels...)
	if _, err := subscription.Receive(ctx); err != nil {
		_ = subscription.Close()
		return nil, err
	}
	return &valkeyAuthoritySubscription{subscription: subscription}, nil
}

type valkeyAuthoritySubscription struct{ subscription *redis.PubSub }

func (s *valkeyAuthoritySubscription) Receive(ctx context.Context) (AuthorityMessage, error) {
	message, err := s.subscription.ReceiveMessage(ctx)
	if err != nil {
		return AuthorityMessage{}, err
	}
	id, err := uuid.Parse(message.Payload)
	if err != nil || id == uuid.Nil {
		return AuthorityMessage{}, errors.New("invalid authority notification payload")
	}
	return AuthorityMessage{Channel: message.Channel, ID: id}, nil
}

func (s *valkeyAuthoritySubscription) Close() error { return s.subscription.Close() }

type Lease struct {
	SessionID        uuid.UUID `json:"session_id"`
	HolderDeviceID   uuid.UUID `json:"holder_device_id"`
	ID               uuid.UUID `json:"lease_id"`
	Version          int64     `json:"version"`
	ExpiresAt        time.Time `json:"expires_at"`
	ParticipantToken int64     `json:"-"`
}

var ErrLeaseHeld = errors.New("control lease already held")

// ErrQuotaReached is retained for source compatibility with older callers;
// ReserveLiveSession no longer returns it because live subscriptions are
// unlimited.
var ErrQuotaReached = errors.New("live session quota reached")

var reserveLiveScript = redis.NewScript(`
local key=KEYS[1]
local now=tonumber(ARGV[1])
local expires=tonumber(ARGV[2])
local member=ARGV[3]
redis.call('ZREMRANGEBYSCORE',key,'-inf',now)
redis.call('ZADD',key,expires,member)
redis.call('PEXPIRE',key,120000)
return 1`)

const maxLiveSessionReservationBatch = 256

var reserveLiveSessionsScript = redis.NewScript(`
local key=KEYS[1]
local now=tonumber(ARGV[1])
local expires=tonumber(ARGV[2])
local device=ARGV[3]
redis.call('ZREMRANGEBYSCORE',key,'-inf',now)
for index=4,#ARGV do
  redis.call('ZADD',key,expires,ARGV[index]..':'..device)
end
redis.call('PEXPIRE',key,120000)
return #ARGV-3`)

// ReserveLiveSession records an active subscription for its short lease
// window.  There is intentionally no account-wide quota: the sorted set is
// only an expiry/reconnect registry and remains bounded by active clients.
// The variadic argument is accepted for source compatibility with older
// callers, but is ignored.
func (v *Valkey) ReserveLiveSession(ctx context.Context, userID, sessionID, deviceID uuid.UUID, _ ...int) (bool, error) {
	now := time.Now().UTC()
	member := sessionID.String() + ":" + deviceID.String()
	result, err := reserveLiveScript.Run(ctx, v.Client, []string{"live-sessions:" + userID.String()}, now.UnixMilli(), now.Add(60*time.Second).UnixMilli(), member).Int()
	if err != nil {
		return false, err
	}
	if result != 1 {
		return false, errors.New("live session reservation was not accepted")
	}
	return true, nil
}

// ReserveLiveSessions refreshes a bounded set for one account/device in one
// Valkey operation. It is used only by the Relay's already-bounded authority
// refresh and preserves the same member format and expiry as the single-item
// operation.
func (v *Valkey) ReserveLiveSessions(ctx context.Context, userID uuid.UUID, sessionIDs []uuid.UUID, deviceID uuid.UUID) error {
	if len(sessionIDs) == 0 {
		return nil
	}
	if len(sessionIDs) > maxLiveSessionReservationBatch {
		return errors.New("live session reservation batch exceeds limit")
	}
	now := time.Now().UTC()
	arguments := make([]any, 0, len(sessionIDs)+3)
	arguments = append(arguments, now.UnixMilli(), now.Add(60*time.Second).UnixMilli(), deviceID.String())
	for _, sessionID := range sessionIDs {
		if sessionID == uuid.Nil {
			return errors.New("live session reservation contains invalid session")
		}
		arguments = append(arguments, sessionID.String())
	}
	reserved, err := reserveLiveSessionsScript.Run(ctx, v.Client, []string{"live-sessions:" + userID.String()}, arguments...).Int()
	if err != nil {
		return err
	}
	if reserved != len(sessionIDs) {
		return errors.New("live session reservation batch was not accepted")
	}
	return nil
}
func (v *Valkey) ReleaseLiveSession(ctx context.Context, userID, sessionID, deviceID uuid.UUID) error {
	return v.Client.ZRem(ctx, "live-sessions:"+userID.String(), sessionID.String()+":"+deviceID.String()).Err()
}

var acquireScript = redis.NewScript(`
local current=redis.call('GET',KEYS[1])
local clock=redis.call('TIME')
local now=tonumber(clock[1])*1000+math.floor(tonumber(clock[2])/1000)
local expires=now+tonumber(ARGV[3])
local collaborative=ARGV[5]~='0'
if current then
  redis.call('ZREMRANGEBYSCORE',KEYS[3],'-inf',now)
  local separator=string.find(current,'|',1,true)
  local current_holder=separator and string.sub(current,1,separator-1) or ''
  if redis.call('ZCARD',KEYS[3])==0 then
    local legacy_ttl=redis.call('PTTL',KEYS[1])
    if current_holder~='' and legacy_ttl>0 then
      redis.call('ZADD',KEYS[3],now+legacy_ttl,current_holder)
    end
  end
  if not collaborative and current_holder~=ARGV[1] then
    return nil
  end
  local prev_score=redis.call('ZSCORE',KEYS[3],ARGV[1])
  if prev_score and tonumber(prev_score)>=expires then
    expires=tonumber(prev_score)+1
  end
  local participant_score=expires
  redis.call('ZADD',KEYS[3],participant_score,ARGV[1])
  local latest=redis.call('ZRANGE',KEYS[3],-1,-1,'WITHSCORES')
  if latest[2] and tonumber(latest[2])>expires then
    expires=tonumber(latest[2])
  end
  redis.call('PEXPIREAT',KEYS[1],expires)
  redis.call('PEXPIREAT',KEYS[3],expires)
  return {current,tostring(participant_score)}
end
local version
if ARGV[4] and ARGV[4]~='' then
  local numeric_version=tonumber(ARGV[4])
  if not numeric_version or numeric_version<1 or numeric_version>9007199254740991 or math.floor(numeric_version)~=numeric_version then
    return redis.error_reply('invalid durable lease version')
  end
  local highest=tonumber(redis.call('GET',KEYS[2]) or '0') or 0
  if numeric_version<=highest then
    return redis.error_reply('STALE_LEASE_VERSION')
  end
  -- Lua numbers are doubles and tostring() switches large safe integers to
  -- scientific notation. Preserve PostgreSQL's canonical decimal text on the
  -- wire so every client parses the exact fencing token.
  version=ARGV[4]
  redis.call('SET',KEYS[2],version)
else
  version=redis.call('INCR',KEYS[2])
end
local value=ARGV[1]..'|'..ARGV[2]..'|'..version
redis.call('PSETEX',KEYS[1],ARGV[3],value)
redis.call('DEL',KEYS[3])
redis.call('ZADD',KEYS[3],expires,ARGV[1])
redis.call('PEXPIREAT',KEYS[3],expires)
return {value,tostring(expires)}`)

// Acquire atomically creates or joins the session's shared control lease. A
// join preserves the first holder's compatibility field, lease ID, and fencing
// version while registering the joining device as an independently releasable
// participant. Authorization and the account boundary are enforced by the API
// and durable store before this account-scoped primitive is used.
func (v *Valkey) Acquire(ctx context.Context, sessionID, holderID uuid.UUID, duration time.Duration) (Lease, error) {
	return v.AcquireWithMode(ctx, sessionID, holderID, duration, true)
}

// AcquireWithMode atomically creates or (when collaborative is true, or when
// the caller is already the primary holder) refreshes the session control lease.
// Non-collaborative modes (SINGLE/TAKEOVER) reject other devices with ErrLeaseHeld.
func (v *Valkey) AcquireWithMode(ctx context.Context, sessionID, holderID uuid.UUID, duration time.Duration, collaborative bool) (Lease, error) {
	key := "lease:" + sessionID.String()
	leaseID := uuid.New()
	modeArg := "0"
	if collaborative {
		modeArg = "1"
	}
	for attempt := 0; attempt < 8; attempt++ {
		version := ""
		if v.LeaseVersions != nil {
			allocated, err := v.LeaseVersions.NextControlLeaseVersion(ctx)
			if err != nil {
				return Lease{}, fmt.Errorf("allocate durable lease version: %w", err)
			}
			if allocated < 1 {
				return Lease{}, errors.New("durable lease version is invalid")
			}
			version = strconv.FormatInt(allocated, 10)
		}
		now := time.Now().UTC()
		res, err := acquireScript.Run(ctx, v.Client, []string{key, key + ":version", key + ":participants"}, holderID.String(), leaseID.String(), duration.Milliseconds(), version, modeArg).Slice()
		if err != nil && strings.Contains(err.Error(), "STALE_LEASE_VERSION") {
			continue
		}
		if errors.Is(err, redis.Nil) {
			return Lease{}, ErrLeaseHeld
		}
		if err != nil {
			return Lease{}, err
		}
		if len(res) != 2 {
			return Lease{}, errors.New("invalid lease state")
		}
		value, ok := res[0].(string)
		tokenText, tokOK := res[1].(string)
		if !ok || !tokOK {
			return Lease{}, errors.New("invalid lease state")
		}
		token, err := strconv.ParseInt(tokenText, 10, 64)
		if err != nil {
			return Lease{}, err
		}
		lease, err := parseLeaseValue(sessionID, value)
		if err != nil {
			return Lease{}, err
		}
		lease.ExpiresAt = now.Add(duration)
		lease.ParticipantToken = token
		return lease, nil
	}
	return Lease{}, errors.New("durable lease version regressed")
}

var releaseScript = redis.NewScript(`
if redis.call('GET',KEYS[1])~=ARGV[1] then return 0 end
redis.call('DEL',KEYS[1],KEYS[2])
return 1`)

// Release performs a fenced hard release. It is reserved for rollback and
// administrative cleanup; an Android's ordinary release uses ReleaseForDevice
// so it cannot revoke other participants in the shared lease.
func (v *Valkey) Release(ctx context.Context, lease Lease) (bool, error) {
	value := lease.HolderDeviceID.String() + "|" + lease.ID.String() + "|" + fmt.Sprint(lease.Version)
	key := "lease:" + lease.SessionID.String()
	result, err := releaseScript.Run(ctx, v.Client, []string{key, key + ":participants"}, value).Int()
	return result == 1, err
}

var releaseForDeviceScript = redis.NewScript(`
local current=redis.call('GET',KEYS[1])
if not current or current~=ARGV[1] then return 0 end
local clock=redis.call('TIME')
local now=tonumber(clock[1])*1000+math.floor(tonumber(clock[2])/1000)
redis.call('ZREMRANGEBYSCORE',KEYS[2],'-inf',now)
local removed=redis.call('ZREM',KEYS[2],ARGV[2])
local remaining=redis.call('ZCARD',KEYS[2])
if remaining==0 then
  local separator=string.find(current,'|',1,true)
  local legacy_holder=separator and string.sub(current,1,separator-1) or ''
  if removed==0 and legacy_holder~=ARGV[2] then return 0 end
  redis.call('DEL',KEYS[1],KEYS[2])
  return 2
end
if removed==0 then return 0 end
local latest=redis.call('ZRANGE',KEYS[2],-1,-1,'WITHSCORES')
redis.call('PEXPIREAT',KEYS[1],latest[2])
redis.call('PEXPIREAT',KEYS[2],latest[2])
return 1`)

// ReleaseForDevice removes one Android from a shared lease. accepted reports
// whether the exact lease included that device; released is true only when it
// was the last live participant and the shared lease was deleted.
func (v *Valkey) ReleaseForDevice(ctx context.Context, lease Lease, deviceID uuid.UUID) (accepted, released bool, err error) {
	value := lease.HolderDeviceID.String() + "|" + lease.ID.String() + "|" + fmt.Sprint(lease.Version)
	key := "lease:" + lease.SessionID.String()
	result, err := releaseForDeviceScript.Run(ctx, v.Client, []string{key, key + ":participants"}, value, deviceID.String()).Int()
	if err != nil {
		return false, false, err
	}
	return result == 1 || result == 2, result == 2, nil
}

var rollbackForDeviceScript = redis.NewScript(`
local current=redis.call('GET',KEYS[1])
if not current or current~=ARGV[1] then return 0 end
local clock=redis.call('TIME')
local now=tonumber(clock[1])*1000+math.floor(tonumber(clock[2])/1000)
redis.call('ZREMRANGEBYSCORE',KEYS[2],'-inf',now)
local score=redis.call('ZSCORE',KEYS[2],ARGV[2])
if not score or tostring(math.floor(tonumber(score)))~=ARGV[3] then return 0 end
local removed=redis.call('ZREM',KEYS[2],ARGV[2])
if removed==0 then return 0 end
local remaining=redis.call('ZCARD',KEYS[2])
if remaining==0 then
  redis.call('DEL',KEYS[1],KEYS[2])
  return 2
end
local latest=redis.call('ZRANGE',KEYS[2],-1,-1,'WITHSCORES')
redis.call('PEXPIREAT',KEYS[1],latest[2])
redis.call('PEXPIREAT',KEYS[2],latest[2])
return 1`)

// RollbackForDevice conditionally removes deviceID only when its exact
// participant score still matches the acquisition/renewal being rolled back,
// preventing a distributed rollback from evicting a newer renewal on another node.
func (v *Valkey) RollbackForDevice(ctx context.Context, lease Lease, deviceID uuid.UUID) (accepted, released bool, err error) {
	if lease.ParticipantToken <= 0 {
		return false, false, nil
	}
	value := lease.HolderDeviceID.String() + "|" + lease.ID.String() + "|" + fmt.Sprint(lease.Version)
	key := "lease:" + lease.SessionID.String()
	result, err := rollbackForDeviceScript.Run(ctx, v.Client, []string{key, key + ":participants"}, value, deviceID.String(), strconv.FormatInt(lease.ParticipantToken, 10)).Int()
	if err != nil {
		return false, false, err
	}
	return result == 1 || result == 2, result == 2, nil
}

func (v *Valkey) ForceRelease(ctx context.Context, sessionID uuid.UUID) (Lease, bool, error) {
	key := "lease:" + sessionID.String()
	value, err := forceReleaseScript.Run(ctx, v.Client, []string{key, key + ":participants"}).Text()
	if errors.Is(err, redis.Nil) {
		return Lease{}, false, nil
	}
	if err != nil {
		return Lease{}, false, err
	}
	lease, err := parseLeaseValue(sessionID, value)
	if err != nil {
		return Lease{}, false, err
	}
	return lease, true, nil
}

// Reading and deleting must be one Redis operation. A GET followed by DEL can
// erase a replacement lease acquired between those commands.
var forceReleaseScript = redis.NewScript(`
local value=redis.call('GET',KEYS[1])
if not value then return nil end
redis.call('DEL',KEYS[1],KEYS[2])
return value`)

var getLeaseScript = redis.NewScript(`
local value=redis.call('GET',KEYS[1])
if not value then return nil end
return {value,redis.call('PTTL',KEYS[1])}`)

func (v *Valkey) GetLease(ctx context.Context, sessionID uuid.UUID) (Lease, error) {
	key := "lease:" + sessionID.String()
	result, err := getLeaseScript.Run(ctx, v.Client, []string{key}).Slice()
	if err != nil {
		return Lease{}, err
	}
	if len(result) != 2 {
		return Lease{}, errors.New("invalid lease state")
	}
	value, ok := result[0].(string)
	if !ok {
		return Lease{}, errors.New("invalid lease state")
	}
	ttlMilliseconds, ok := result[1].(int64)
	if !ok {
		return Lease{}, errors.New("invalid lease TTL")
	}
	lease, err := parseLeaseValue(sessionID, value)
	if err != nil {
		return Lease{}, err
	}
	lease.ExpiresAt = time.Now().UTC().Add(time.Duration(ttlMilliseconds) * time.Millisecond)
	return lease, nil
}

var isLeaseParticipantActiveScript = redis.NewScript(`
local current=redis.call('GET',KEYS[1])
if not current or current~=ARGV[1] then return 0 end
local clock=redis.call('TIME')
local now=tonumber(clock[1])*1000+math.floor(tonumber(clock[2])/1000)
redis.call('ZREMRANGEBYSCORE',KEYS[2],'-inf',now)
local remaining=redis.call('ZCARD',KEYS[2])
if remaining==0 then
  redis.call('DEL',KEYS[1],KEYS[2])
  return 0
end
local score=redis.call('ZSCORE',KEYS[2],ARGV[2])
if score and tonumber(score)>now then return 1 end
return 0`)

// IsLeaseParticipantActive atomically verifies the exact lease fence and one
// participant's independent TTL. It never adds a participant or extends a key.
func (v *Valkey) IsLeaseParticipantActive(ctx context.Context, lease Lease, deviceID uuid.UUID) (bool, error) {
	if lease.SessionID == uuid.Nil || lease.HolderDeviceID == uuid.Nil || lease.ID == uuid.Nil || lease.Version < 1 || deviceID == uuid.Nil {
		return false, errors.New("invalid lease participant query")
	}
	value := lease.HolderDeviceID.String() + "|" + lease.ID.String() + "|" + strconv.FormatInt(lease.Version, 10)
	key := "lease:" + lease.SessionID.String()
	result, err := isLeaseParticipantActiveScript.Run(ctx, v.Client, []string{key, key + ":participants"}, value, deviceID.String()).Int()
	if err != nil {
		return false, err
	}
	return result == 1, nil
}

func parseLeaseValue(sessionID uuid.UUID, value string) (Lease, error) {
	parts := strings.Split(value, "|")
	if len(parts) != 3 {
		return Lease{}, errors.New("invalid lease state")
	}
	holder, err := uuid.Parse(parts[0])
	if err != nil {
		return Lease{}, err
	}
	id, err := uuid.Parse(parts[1])
	if err != nil {
		return Lease{}, err
	}
	version, err := strconv.ParseInt(parts[2], 10, 64)
	if err != nil {
		return Lease{}, err
	}
	return Lease{SessionID: sessionID, HolderDeviceID: holder, ID: id, Version: version}, nil
}

var renewScript = redis.NewScript(`
local current=redis.call('GET',KEYS[1])
if not current or current~=ARGV[1] then return 0 end
local clock=redis.call('TIME')
local now=tonumber(clock[1])*1000+math.floor(tonumber(clock[2])/1000)
local expires=now+tonumber(ARGV[3])
redis.call('ZREMRANGEBYSCORE',KEYS[2],'-inf',now)
if redis.call('ZCARD',KEYS[2])==0 then
  local separator=string.find(current,'|',1,true)
  local legacy_holder=separator and string.sub(current,1,separator-1) or ''
  local legacy_ttl=redis.call('PTTL',KEYS[1])
  if legacy_holder==ARGV[2] and legacy_ttl>0 then
    redis.call('ZADD',KEYS[2],now+legacy_ttl,legacy_holder)
  else
    return 0
  end
end
local score=redis.call('ZSCORE',KEYS[2],ARGV[2])
if not score or tonumber(score)<=now then return '' end
if tonumber(score)>=expires then
  expires=tonumber(score)+1
end
local participant_score=expires
redis.call('ZADD',KEYS[2],participant_score,ARGV[2])
local latest=redis.call('ZRANGE',KEYS[2],-1,-1,'WITHSCORES')
if latest[2] and tonumber(latest[2])>expires then
  expires=tonumber(latest[2])
end
redis.call('PEXPIREAT',KEYS[1],expires)
redis.call('PEXPIREAT',KEYS[2],expires)
return tostring(participant_score)`)

func (v *Valkey) Renew(ctx context.Context, lease Lease, duration time.Duration) (Lease, error) {
	return v.RenewForDevice(ctx, lease, lease.HolderDeviceID, duration)
}

// RenewForDevice refreshes the shared lease and the calling device's
// participant lifetime without changing the protocol-visible first holder.
func (v *Valkey) RenewForDevice(ctx context.Context, lease Lease, deviceID uuid.UUID, duration time.Duration) (Lease, error) {
	value := lease.HolderDeviceID.String() + "|" + lease.ID.String() + "|" + fmt.Sprint(lease.Version)
	key := "lease:" + lease.SessionID.String()
	now := time.Now().UTC()
	tokenText, err := renewScript.Run(ctx, v.Client, []string{key, key + ":participants"}, value, deviceID.String(), duration.Milliseconds()).Text()
	if err != nil {
		return Lease{}, err
	}
	if tokenText == "" {
		return Lease{}, ErrLeaseHeld
	}
	token, err := strconv.ParseInt(tokenText, 10, 64)
	if err != nil {
		return Lease{}, err
	}
	lease.ExpiresAt = now.Add(duration)
	lease.ParticipantToken = token
	return lease, nil
}
