package store

import (
	"encoding/json"
	"errors"
	"fmt"
	"kapi/sync/internal/merge"
	"math"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"time"
)

// A superseded snapshot may be dropped, but NEVER its retry identity. Old
// readers also remember these entries and skip seq=0 on every valid cursor.
func (s *Store) compactLocked() (int64, error) {
	if len(s.rows) == len(s.log) {
		return 0, nil
	}
	keep := make([]LogEntry, 0, len(s.rows))
	ids := append([]LogEntry(nil), s.retired...)
	for _, e := range s.log {
		if s.rows[key(e.Entity, e.EntityID)] == e.Snapshot {
			keep = append(keep, e)
			continue
		}
		id := LogEntry{ChangeID: e.ChangeID, Op: "retired"}
		if strings.HasPrefix(e.ChangeID, "nas-edit/") {
			id.EntityID = e.EntityID
		}
		ids = append(ids, id)
	}
	if len(keep) != len(s.rows) || len(keep) == 0 || keep[len(keep)-1].Seq != s.seq {
		return 0, ErrLogCorrupt
	}
	old := s.logSize
	if err := s.replaceLocked(ids, keep, nil); err != nil {
		return 0, err
	}
	s.retired = ids
	s.log = keep
	s.maintenanceProblem = ""
	return old - s.logSize, nil
}
func (s *Store) Compact() (int64, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.compactLocked()
}

// Write a complete replacement before switching files. Existing requests
// only ever see the old or the new cursor, including after process death.
func (s *Store) replaceLocked(parts ...[]LogEntry) error {
	if s.logFile == nil {
		return os.ErrClosed
	}
	if err := s.logFile.Sync(); err != nil {
		return err
	}
	f, err := os.CreateTemp(s.dir, ".journal-*")
	if err != nil {
		return err
	}
	tmp := f.Name()
	defer func() {
		if f != s.logFile {
			f.Close()
			os.Remove(tmp)
		}
	}()
	enc := json.NewEncoder(f)
	for _, rows := range parts {
		for _, e := range rows {
			if err := enc.Encode(e); err != nil {
				return err
			}
		}
	}
	if err = f.Sync(); err != nil {
		return err
	}
	info, err := f.Stat()
	if err != nil {
		return err
	}
	if info.Size() > 128<<20 && info.Size() > s.logSize {
		return errors.New("整理后的数据超过快照容量，请先整理旧日志")
	}
	if err = os.Rename(tmp, filepath.Join(s.dir, "log.jsonl")); err != nil {
		return err
	}
	s.logFile.Close()
	s.logFile = f
	s.logSize = info.Size()
	if d, e := os.Open(s.dir); e == nil {
		d.Sync()
		d.Close()
	}
	return nil
}

type RestorePlan struct {
	Revision string `json:"revision"`
	From     int64  `json:"from"`
	Current  int64  `json:"current"`
	Added    int    `json:"added"`
	Changed  int    `json:"changed"`
	Removed  int    `json:"removed"`
	Skipped  int    `json:"skipped"`
	Undo     string `json:"undo,omitempty"`
}

func sameSnapshot(a, b *merge.Record) bool {
	// A field added after the snapshot must sync as a newer null. Do not
	// generate another revision for the same logical absence on every restore.
	for k, v := range a.Values {
		if string(v) != "null" && string(v) != string(b.Values[k]) {
			return false
		}
	}
	for k, v := range b.Values {
		if string(v) != "null" && string(v) != string(a.Values[k]) {
			return false
		}
	}
	return true
}
func (s *Store) canRestoreLocked(actor string, row *merge.Record) bool {
	if row == nil || row.Entity != TxnEntity {
		return false
	}
	_, err := s.writeGuard(editActor(actor), row, merge.Change{Entity: TxnEntity, EntityID: row.EntityID, Op: merge.OpUpsert, Lamport: row.Lamport, Origin: editActor(actor)})
	return err == nil
}

// Only local snapshots of this space. Never replace device credentials,
// entitlements, family membership, or lower the synchronization cursor.
func (s *Store) RestoreRows(name, actor, revision string) (RestorePlan, error) {
	var plan RestorePlan
	if !strings.HasPrefix(name, "kapi-") || !strings.HasSuffix(name, ".zip") || filepath.Base(name) != name {
		return plan, errors.New("请选择本空间的快照")
	}
	archive := filepath.Join(s.dir, "backups", name)
	fi, err := os.Lstat(archive)
	if err != nil || !fi.Mode().IsRegular() {
		return plan, errors.New("找不到快照")
	}
	temp, err := os.MkdirTemp(s.dir, ".preview-*")
	if err != nil {
		return plan, err
	}
	defer os.RemoveAll(temp)
	dest := filepath.Join(temp, "check")
	if err = RestoreBackup(archive, dest); err != nil {
		return plan, errors.New("快照校验失败，请换一份备份")
	}
	other, err := Open(dest)
	if err != nil {
		return plan, err
	}
	defer other.Close()
	s.mu.Lock()
	defer s.mu.Unlock()
	plan.From = other.seq
	plan.Current = s.seq
	entries := []LogEntry{}
	keys := map[string]bool{}
	max := int64(0)
	for _, rows := range []map[string]*merge.Record{s.rows, other.rows} {
		for k, r := range rows {
			keys[k] = true
			if r.Lamport > max {
				max = r.Lamport
			}
		}
	}
	if max == math.MaxInt64 {
		return plan, errors.New("版本号超限")
	}
	sorted := make([]string, 0, len(keys))
	for k := range keys {
		sorted = append(sorted, k)
	}
	sort.Strings(sorted)
	for _, k := range sorted {
		cur, target := s.rows[k], other.rows[k]
		deleted := target == nil || target.Deleted
		if deleted && (cur == nil || cur.Deleted) {
			continue
		}
		if !deleted && cur != nil && !cur.Deleted && sameSnapshot(cur, target) {
			continue
		}
		if s.writeGuard != nil {
			if cur == nil || cur.Entity != TxnEntity || !s.canRestoreLocked(actor, cur) || (target != nil && !s.canRestoreLocked(actor, target)) {
				plan.Skipped++
				continue
			}
		}
		var row *merge.Record
		op := merge.OpUpsert
		stamp := merge.FVEntry{L: max + 1, D: "nas-restore"}
		if deleted {
			plan.Removed++
			op = merge.OpDelete
			row = cur.Clone()
			row.Deleted = true
			row.DelFV = stamp
		} else {
			if cur == nil || cur.Deleted {
				plan.Added++
			} else {
				plan.Changed++
			}
			row = target.Clone()
			if row.FV == nil {
				row.FV = merge.FieldVersions{}
			}
			if cur != nil {
				row.DelFV = cur.DelFV
				for field := range cur.Values {
					if _, ok := row.Values[field]; !ok {
						row.Values[field] = merge.V(nil)
					}
				}
			}
			for field := range row.Values {
				row.FV[field] = stamp
			}
		}
		row.Lamport = max + 1
		seq := s.seq + int64(len(entries)) + 1
		entries = append(entries, LogEntry{Seq: seq, Entity: row.Entity, EntityID: row.EntityID, Op: op, Origin: stamp.D, Snapshot: row, ChangeID: fmt.Sprintf("restore/%d/%s", seq, editHash(row)), CreatedAt: s.now().UnixMilli()})
	}
	plan.Revision = editHash([]any{name, actor, plan, entriesIdentity(entries)})
	if revision == "" {
		return plan, nil
	}
	if plan.Revision != revision {
		return plan, errors.New("账本或快照已变化，请重新预览")
	}
	if len(entries) == 0 {
		return plan, nil
	}
	backup, err := s.backupLocked(true)
	if err != nil {
		return plan, err
	}
	plan.Undo = filepath.Base(backup)
	if err = s.replaceLocked(s.retired, s.log, entries); err != nil {
		return plan, err
	}
	for _, e := range entries {
		s.rows[key(e.Entity, e.EntityID)] = e.Snapshot
		s.seen[e.ChangeID] = struct{}{}
		s.log = append(s.log, e)
		s.seq = e.Seq
	}
	return plan, nil
}
func entriesIdentity(entries []LogEntry) []string {
	ids := make([]string, len(entries))
	for i, e := range entries {
		ids[i] = e.ChangeID
	}
	return ids
}
func (s *Store) HasDevice(id string) bool {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return s.devices[id] != nil
}
func (s *Store) Revoke(id string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	d := s.devices[id]
	if d == nil {
		return ErrUnauthorized
	}
	delete(s.devices, id)
	delete(s.byHash, d.TokenHash)
	old, expiry := s.pairCode, s.pairExp
	s.pairCode = ""
	s.pairExp = time.Time{}
	if err := s.saveMeta(); err != nil {
		s.devices[id] = d
		s.byHash[d.TokenHash] = d
		s.pairCode = old
		s.pairExp = expiry
		return err
	}
	return nil
}
