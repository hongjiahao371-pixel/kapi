// Package store is the authoritative server state: an append-only log plus an
// in-memory index rebuilt by replaying it.
//
// Why not SQLite: this server does exactly four things with persisted data —
// append a change, read a row, read a tail of the log, and test whether a
// change_id has been seen. All four are O(1) or O(n) over a slice. A personal
// ledger is tens of thousands of rows, which is a few megabytes in memory. A
// database engine would add a CGO or a 30MB pure-Go dependency, a schema
// migration story, and a corrupt-file recovery story, in exchange for nothing.
//
// The log stores MERGED SNAPSHOTS, not raw changes. That makes replay
// trivial (last snapshot per row wins), makes /changes return exactly what a
// client needs, and means a restart never has to re-run merge logic.
//
// Durability: every Push is appended as JSON lines and fsynced BEFORE the
// in-memory index is updated. The log is therefore always at least as advanced
// as memory, so a crash can lose in-memory state but never committed state.
// A client that retries after a crash is de-duplicated by change_id, which is
// itself rebuilt from the log.
package store

import (
	"bufio"
	"bytes"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"sort"

	"math/big"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"kapi/sync/internal/merge"
	"kapi/sync/internal/pro"
)

// PairCodeTTL is how long a pairing code stays valid.
const PairCodeTTL = 10 * time.Minute

var (
	ErrPairCodeInvalid = errors.New("pair code is invalid or expired")
	ErrUnauthorized    = errors.New("invalid token")
	ErrBadSince        = errors.New("since must be >= 0")
	ErrLimitOutOfRange = errors.New("limit must be between 1 and 1000")
	ErrTestFixture     = errors.New("test fixtures require isolated instance")
	ErrEmptyPush       = errors.New("no changes supplied")
	ErrLogCorrupt      = errors.New("log file is corrupt beyond the final record")
	ErrWriteForbidden  = errors.New("record write is not permitted")
)

// LogEntry is one line of the append-only log.
type LogEntry struct {
	Seq       int64  `json:"seq"`
	Entity    string `json:"entity"`
	EntityID  string `json:"entity_id"`
	Op        string `json:"op"`
	ChangeID  string `json:"change_id"`
	Origin    string `json:"origin"`
	CreatedAt int64  `json:"created_at"`
	// Snapshot is the fully merged row AFTER this change was applied.
	Snapshot *merge.Record `json:"snapshot"`
}

// Device is a paired client.
//
// TokenHash is serialised. That is safe because Device is only ever written to
// meta.json — the HTTP layer hands clients a PairResult, never a Device — and
// necessary because a hash that is not persisted is a hash that does not
// survive a restart, which silently signs every paired phone out of its own
// data the first time the container bounces.
type Device struct {
	ID         string `json:"id"`
	Name       string `json:"name"`
	Pulled     int64  `json:"pull_time,omitempty"`
	Pushed     int64  `json:"push_time,omitempty"`
	Cursor     int64  `json:"pull_cursor,omitempty"`
	Problem    string `json:"problem,omitempty"`
	ProblemAt  int64  `json:"problem_at,omitempty"`
	TokenHash  string `json:"token_hash"`
	PairedAt   int64  `json:"paired_at"`
	LastSeenAt int64  `json:"last_seen_at"`
}

// RejectedChange tells a client that one of its pushes lost a comparison, so
// the client can warn the user instead of silently losing an edit.
type RejectedChange struct {
	ChangeID string `json:"change_id"`
	Entity   string `json:"entity"`
	EntityID string `json:"entity_id"`
	Reason   string `json:"reason"`
	// Fields the push lost, for field-level LWW losses.
	Fields []string `json:"fields,omitempty"`
	// Kinds: "stale", "delete_rejected".
	Kind string `json:"kind"`
}

// PushResult is the response to POST /v1/push.
type PushResult struct {
	Applied  []string         `json:"applied"`
	Rejected []RejectedChange `json:"rejected"`
	Cursor   int64            `json:"cursor"`
}

// Health is the response to GET /v1/health. Its real job is to be the first
// thing the Android pairing wizard calls, so a user stuck on "连不上" can be
// told which of the five steps failed.
type Health struct {
	TestInstance bool   `json:"test_instance,omitempty"`
	OK           bool   `json:"ok"`
	ServerVer    string `json:"server_version"`
	DBSeq        int64  `json:"db_seq"`
	DeviceCount  int    `json:"device_count"`
	Rows         int    `json:"rows"`
	PairCode     string `json:"pair_code,omitempty"`
}

// Store is safe for concurrent use.
type Store struct {
	isolated bool
	Pro      *pro.Manager // Local entitlements never enter journal rows or the sync outbox.
	mu       sync.RWMutex
	dir      string

	seq  int64
	rows map[string]*merge.Record // key: entity + "\x00" + entityID
	log  []LogEntry
	seen map[string]struct{}

	devices map[string]*Device
	byHash  map[string]*Device

	pairCode string
	pairExp  time.Time

	logFile            *os.File
	logSize            int64
	retired            []LogEntry
	backupProblem      string
	metaProblem        bool
	lastCheckpoint     int64
	maintenanceProblem string

	importMappings map[string]map[string]string
	importFormats  map[string]map[string]int
	now            func() time.Time // injectable for tests
	writeGuard     func(string, *merge.Record, merge.Change) (merge.Change, error)
}

// SetWriteGuard is used only by an explicitly shared family space. Legacy and
// private stores retain their existing merge protocol and behaviour.
func (s *Store) SetWriteGuard(guard func(string, *merge.Record, merge.Change) (merge.Change, error)) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.writeGuard = guard
}

func key(entity, entityID string) string { return entity + "\x00" + entityID }

// Open loads (or creates) a store rooted at dir.
func Open(dir string) (*Store, error) {
	_, existingLogErr := os.Stat(filepath.Join(dir, "log.jsonl"))
	hadLocalData := existingLogErr == nil
	if existingLogErr != nil && !errors.Is(existingLogErr, os.ErrNotExist) {
		return nil, existingLogErr
	}
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return nil, err
	}
	s := &Store{
		dir:            dir,
		rows:           map[string]*merge.Record{},
		seen:           map[string]struct{}{},
		devices:        map[string]*Device{},
		byHash:         map[string]*Device{},
		now:            time.Now,
		importMappings: map[string]map[string]string{},
	}
	entitlements, entErr := pro.Open(dir, hadLocalData)
	if entErr != nil {
		return nil, entErr
	}
	s.Pro = entitlements
	if err := s.replay(); err != nil {
		return nil, err
	}

	f, err := os.OpenFile(filepath.Join(dir, "log.jsonl"), os.O_CREATE|os.O_WRONLY|os.O_APPEND, 0o600)
	if err != nil {
		return nil, err
	}
	s.logFile = f
	info, err := f.Stat()
	if err != nil {
		f.Close()
		return nil, err
	}
	s.logSize = info.Size()

	if _, err := s.rotatePairCode(); err != nil {
		f.Close()
		return nil, err
	}
	return s, nil
}

func (s *Store) Close() error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.logFile == nil {
		return nil
	}
	err := errors.Join(s.saveMeta(), s.logFile.Close())
	s.logFile = nil
	return err
}

// replay rebuilds in-memory state from the log.
//
// Torn-write vs. corruption, precisely:
//
// A crash during append leaves a partial final line with NO trailing newline,
// because the newline is part of the very write that got cut short. That is
// the only shape a torn write can take, and it is distinguishable from real
// damage: a file that ends in a newline had every write complete, so an
// unparseable line inside it is corruption and must be reported, not hidden.
//
// The earlier version of this function treated ANY unparseable final line as
// torn, which meant a genuinely corrupt log was silently truncated on every
// start — losing every change after the bad line, with no error anywhere.
func (s *Store) replay() error {
	path := filepath.Join(s.dir, "log.jsonl")
	file, err := os.Open(path)
	if errors.Is(err, os.ErrNotExist) {
		return s.replayMeta()
	}
	if err != nil {
		return err
	}
	defer file.Close()
	rd := bufio.NewReader(file)
	var size int64
	for n := 1; ; n++ {
		line, e := rd.ReadBytes('\n')
		if e == io.EOF {
			if len(line) > 0 {
				if err := os.Truncate(path, size); err != nil {
					return err
				}
			}
			break
		}
		if e != nil {
			return e
		}
		size += int64(len(line))
		if len(bytes.TrimSpace(line)) == 0 {
			continue
		}
		var x LogEntry
		if json.Unmarshal(line, &x) != nil || x.ChangeID == "" {
			return fmt.Errorf("%w: line %d", ErrLogCorrupt, n)
		}
		if x.Seq == 0 && x.Op == "retired" && x.Snapshot == nil {
			s.retired = append(s.retired, x)
		} else {
			if x.Seq <= s.seq || x.Snapshot == nil || x.Snapshot.Entity != x.Entity || x.Snapshot.EntityID != x.EntityID {
				return fmt.Errorf("%w: line %d", ErrLogCorrupt, n)
			}
			s.rows[key(x.Entity, x.EntityID)] = x.Snapshot
			s.seq = x.Seq
			s.log = append(s.log, x)
		}
		s.seen[x.ChangeID] = struct{}{}
	}
	s.logSize = size
	return s.replayMeta()
}

func (s *Store) replayMeta() error {
	b, err := os.ReadFile(filepath.Join(s.dir, "meta.json"))
	if errors.Is(err, os.ErrNotExist) {
		return nil
	}
	if err != nil {
		return err
	}
	var m struct {
		Devices        []*Device                    `json:"devices"`
		PairCode       string                       `json:"pair_code"`
		PairExp        int64                        `json:"pair_exp"`
		ImportMappings map[string]map[string]string `json:"import_category_mappings,omitempty"`
		ImportFormats  map[string]map[string]int    `json:"import_field_mappings,omitempty"`
	}
	if err := json.Unmarshal(b, &m); err != nil {
		return err
	}
	for _, d := range m.Devices {
		s.devices[d.ID] = d
		s.byHash[d.TokenHash] = d
	}
	if m.ImportMappings != nil {
		s.importMappings = m.ImportMappings
	}
	s.importFormats = m.ImportFormats
	s.pairCode = m.PairCode
	if m.PairExp > 0 {
		s.pairExp = time.UnixMilli(m.PairExp)
	}
	return nil
}

func (s *Store) saveMeta() error {
	m := struct {
		Devices        []*Device                    `json:"devices"`
		PairCode       string                       `json:"pair_code"`
		PairExp        int64                        `json:"pair_exp"`
		ImportMappings map[string]map[string]string `json:"import_category_mappings,omitempty"`
		ImportFormats  map[string]map[string]int    `json:"import_field_mappings,omitempty"`
	}{
		Devices:        mapValues(s.devices),
		PairCode:       s.pairCode,
		PairExp:        s.pairExp.UnixMilli(),
		ImportMappings: s.importMappings,
		ImportFormats:  s.importFormats,
	}
	b, err := json.MarshalIndent(m, "", "  ")
	if err != nil {
		return err
	}
	tmp := filepath.Join(s.dir, "meta.json.tmp")
	if err := os.WriteFile(tmp, b, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, filepath.Join(s.dir, "meta.json"))
}

func mapValues(m map[string]*Device) []*Device {
	out := make([]*Device, 0, len(m))
	for _, d := range m {
		out = append(out, d)
	}
	return out
}

// ---------------------------------------------------------------------------
// pairing and auth
// ---------------------------------------------------------------------------

// PairCode returns the current pairing code, rotating it if expired.
func (s *Store) PairCode() (string, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.pairCode == "" || s.now().After(s.pairExp) {
		return s.rotatePairCode()
	}
	return s.pairCode, nil
}

func (s *Store) rotatePairCode() (string, error) {
	n, err := rand.Int(rand.Reader, big.NewInt(1_000_000))
	if err != nil {
		return "", err
	}
	s.pairCode = fmt.Sprintf("%06d", n.Int64())
	s.pairExp = s.now().Add(PairCodeTTL)
	if err := s.saveMeta(); err != nil {
		return "", err
	}
	return s.pairCode, nil
}

// PairResult is what the client gets back. Token is returned exactly once.
type PairResult struct {
	DeviceID string `json:"device_id"`
	Token    string `json:"token"`
	Cursor   int64  `json:"cursor"`
}

// OpenTest always owns a new directory. Never switch an existing data store into test mode.
func OpenTest() (*Store, func(), error) {
	d, e := os.MkdirTemp("", "kapi-e2e-")
	if e != nil {
		return nil, nil, e
	}
	cleanup := func() { _ = os.RemoveAll(d) }
	s, e := Open(d)
	if e != nil {
		cleanup()
		return nil, nil, e
	}
	s.isolated = true
	return s, cleanup, nil
}

func (s *Store) TestDirectory() string {
	if s.isolated {
		return s.dir
	}
	return ""
}

func testClient(name string) bool {
	name = strings.ToLower(strings.TrimSpace(name))
	switch name {
	case "full-book-test", "full-book-fresh", "offline-delete-regression", "offline-delete-fresh-reader", "investment-roundtrip":
		return true
	}
	return strings.HasPrefix(name, "e2e-")
}

func reservedTestID(id string) bool {
	for _, p := range []string{"e2e-", "test-wx-", "test-learn-", "learn-test-"} {
		if strings.HasPrefix(id, p) {
			return true
		}
	}
	return false
}

// Pair exchanges a pairing code for a long-lived device token.
func (s *Store) Pair(code, deviceName string) (*PairResult, error) {
	s.mu.Lock()
	defer s.mu.Unlock()

	if !s.isolated && testClient(deviceName) {
		return nil, ErrPairCodeInvalid
	}
	code = strings.TrimSpace(code)
	if s.pairCode == "" || s.now().After(s.pairExp) || code != s.pairCode {
		return nil, ErrPairCodeInvalid
	}

	raw := make([]byte, 32)
	if _, err := rand.Read(raw); err != nil {
		return nil, err
	}
	token := hex.EncodeToString(raw)
	sum := sha256.Sum256([]byte(token))
	id := "dev_" + hex.EncodeToString(sum[:4])

	d := &Device{ID: id, Name: deviceName, TokenHash: hex.EncodeToString(sum[:]), PairedAt: s.now().UnixMilli(), LastSeenAt: s.now().UnixMilli()}
	s.devices[id] = d
	s.byHash[d.TokenHash] = d
	if err := s.saveMeta(); err != nil {
		return nil, err
	}
	return &PairResult{DeviceID: id, Token: token, Cursor: s.seq}, nil
}

// Authenticate resolves a bearer token to a device and bumps last-seen.
func (s *Store) Authenticate(token string) (*Device, error) {
	sum := sha256.Sum256([]byte(strings.TrimSpace(token)))
	s.mu.Lock()
	defer s.mu.Unlock()
	d, ok := s.byHash[hex.EncodeToString(sum[:])]
	if !ok || (!s.isolated && testClient(d.Name)) {
		return nil, ErrUnauthorized
	}
	d.LastSeenAt = s.now().UnixMilli()
	copy := *d
	return &copy, nil
}

// ---------------------------------------------------------------------------
// sync
// ---------------------------------------------------------------------------

// Changes returns log entries after `since`, up to limit.
func (s *Store) Changes(since int64, limit int) ([]LogEntry, int64, bool, error) {
	if since < 0 {
		return nil, 0, false, ErrBadSince
	}
	if limit < 1 || limit > 1000 {
		return nil, 0, false, ErrLimitOutOfRange
	}
	s.mu.RLock()
	defer s.mu.RUnlock()

	out := make([]LogEntry, 0, limit)
	cursor := since
	hasMore := false
	start := sort.Search(len(s.log), func(i int) bool { return s.log[i].Seq > since })
	for _, e := range s.log[start:] {
		if len(out) == limit {
			hasMore = true
			break
		}
		out = append(out, e)
		cursor = e.Seq
	}
	return out, cursor, hasMore, nil
}

// Push applies a batch of changes.
//
// Ordering note: the whole batch is merged against working copies, serialised,
// and written in ONE append+fsync, and only then committed to memory. A crash
// before the commit leaves the log ahead of memory, which replay resolves in
// the client's favour — the client retries, change_ids de-duplicate, nothing is
// lost and nothing is applied twice.
func (s *Store) Push(deviceID string, changes []merge.Change) (*PushResult, error) {
	if len(changes) == 0 {
		return nil, ErrEmptyPush
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if !s.isolated {
		if d := s.devices[deviceID]; d != nil && testClient(d.Name) {
			return nil, ErrUnauthorized
		}
		for _, c := range changes {
			if c.Entity != TxnEntity || c.Op != merge.OpUpsert || !reservedTestID(c.EntityID) {
				continue
			}
			if _, known := s.seen[c.ChangeID]; known {
				continue
			}
			// Accept stale acknowledgements for an already cleaned fixture only when they cannot revive it.
			old := s.rows[key(c.Entity, c.EntityID)]
			if old != nil && old.Deleted {
				if next, _ := merge.Apply(old, c); next.Deleted {
					continue
				}
			}
			return nil, ErrTestFixture
		}
	}
	return s.pushLocked(deviceID, changes)
}

// Caller holds mu. The shortcut writer shares the exact append/fsync/replay path.
func (s *Store) pushLocked(deviceID string, changes []merge.Change) (*PushResult, error) {
	if s.writeGuard != nil {
		guarded := make([]merge.Change, len(changes))
		for i, ch := range changes {
			var err error
			guarded[i], err = s.writeGuard(deviceID, s.rows[key(ch.Entity, ch.EntityID)], ch)
			if err != nil {
				return nil, err
			}
		}
		changes = guarded
	}

	working := map[string]*merge.Record{}
	entries := make([]LogEntry, 0, len(changes))
	res := &PushResult{Applied: []string{}, Rejected: []RejectedChange{}}
	seq := s.seq
	now := s.now().UnixMilli()

	for _, ch := range changes {
		if err := ch.Validate(); err != nil {
			res.Rejected = append(res.Rejected, RejectedChange{
				ChangeID: ch.ChangeID, Entity: ch.Entity, EntityID: ch.EntityID,
				Reason: err.Error(), Kind: "invalid",
			})
			continue
		}
		if _, dup := s.seen[ch.ChangeID]; dup {
			res.Applied = append(res.Applied, ch.ChangeID)
			continue
		}

		k := key(ch.Entity, ch.EntityID)
		cur, ok := working[k]
		if !ok {
			cur = s.rows[k]
		}

		merged, mres := merge.Apply(cur, ch)

		seq++
		entries = append(entries, LogEntry{
			Seq: seq, Entity: ch.Entity, EntityID: ch.EntityID, Op: ch.Op,
			ChangeID: ch.ChangeID, Origin: ch.Origin, CreatedAt: now, Snapshot: merged,
		})
		working[k] = merged
		s.seen[ch.ChangeID] = struct{}{}
		res.Applied = append(res.Applied, ch.ChangeID)

		if len(mres.RejectedFields) > 0 {
			res.Rejected = append(res.Rejected, RejectedChange{
				ChangeID: ch.ChangeID, Entity: ch.Entity, EntityID: ch.EntityID,
				Reason: "another device changed this row more recently",
				Fields: mres.RejectedFields, Kind: "stale",
			})
		}
		if mres.DeleteRejected {
			res.Rejected = append(res.Rejected, RejectedChange{
				ChangeID: ch.ChangeID, Entity: ch.Entity, EntityID: ch.EntityID,
				Reason: "this row was edited after it was deleted; the edit wins",
				Kind:   "delete_rejected",
			})
		}
	}

	if len(entries) > 0 {
		if err := s.appendEntries(entries); err != nil {
			// Nothing committed: roll the in-memory bookkeeping back so a
			// retry sees a clean slate.
			for _, e := range entries {
				delete(s.seen, e.ChangeID)
			}
			return nil, err
		}
		for _, e := range entries {
			s.rows[key(e.Entity, e.EntityID)] = e.Snapshot
			s.log = append(s.log, e)
		}
		s.seq = seq
	}

	res.Cursor = s.seq
	return res, nil
}

func (s *Store) appendEntries(entries []LogEntry) error {
	var buf strings.Builder
	for _, e := range entries {
		b, err := json.Marshal(e)
		if err != nil {
			return err
		}
		buf.Write(b)
		buf.WriteByte('\n')
	}
	_, err := s.logFile.WriteString(buf.String())
	if err == nil {
		err = s.logFile.Sync()
	}
	if err != nil {
		_, seekErr := s.logFile.Seek(s.logSize, io.SeekStart)
		if e := errors.Join(seekErr, s.logFile.Truncate(s.logSize)); e != nil {
			s.logFile.Close()
			return errors.Join(err, e)
		}
		return err
	}
	s.logSize += int64(buf.Len())
	return nil
}

// Row returns the current state of one row, for the admin/debug endpoint.
func (s *Store) Row(entity, entityID string) (*merge.Record, bool) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	r, ok := s.rows[key(entity, entityID)]
	return r, ok
}

// HealthInfo reports server state for the pairing wizard.
func (s *Store) HealthInfo() Health {
	s.mu.RLock()
	defer s.mu.RUnlock()
	count := len(s.devices)
	if !s.isolated {
		for _, d := range s.devices {
			if testClient(d.Name) {
				count--
			}
		}
	}
	return Health{TestInstance: s.isolated,
		OK:          true,
		ServerVer:   Version,
		DBSeq:       s.seq,
		DeviceCount: count,
		Rows:        len(s.rows),
	}
}

// Version is stamped at build time.
var Version = "0.6.3"
