package store

import (
	"kapi/sync/internal/merge"
	"os"
	"path/filepath"
	"testing"
)

func mustSend(t *testing.T, s *Store, changes ...merge.Change) {
	t.Helper()
	if _, e := s.Push("a", changes); e != nil {
		t.Fatal(e)
	}
}
func TestCompactReplayAndRestoreHistory(t *testing.T) {
	s, dir := newTestStore(t)
	code, _ := s.PairCode()
	p, e := s.Pair(code, "phone")
	if e != nil {
		t.Fatal(e)
	}
	old := txn("a", "first", 1, 700)
	mustSend(t, s, old, txn("a", "second", 2, 100))
	file, e := s.CreateBackup(true)
	if e != nil {
		t.Fatal(e)
	}
	name := filepath.Base(file)
	preview := func() RestorePlan {
		v, e := s.RestoreRows(name, "", "")
		if e != nil {
			t.Fatal(e)
		}
		return v
	}
	current := txn("a", "first", 3, 350)
	current.Data["merchant"] = merge.V("new")
	del := txn("a", "second", 4, 0)
	del.Op = merge.OpDelete
	del.Data = nil
	del.FV = nil
	mustSend(t, s, current, del)
	before := preview()
	mustSend(t, s, txn("a", "third", 5, 120))
	if _, e := s.RestoreRows(name, "", before.Revision); e == nil {
		t.Fatal("accepted outdated preview")
	}
	if _, e = s.Compact(); e != nil {
		t.Fatal(e)
	}
	if e = s.Close(); e != nil {
		t.Fatal(e)
	}
	s, e = Open(dir)
	if e != nil {
		t.Fatal(e)
	}
	defer s.Close()
	alt := old
	alt.Lamport = 999
	alt.Data["amount_minor"] = merge.V(1)
	alt.FV = nil
	mustSend(t, s, alt)
	if s.seq != 5 || len(s.log) != 3 || len(s.retired) != 2 {
		t.Fatal("retry changed data", s.seq)
	}
	for i := int64(0); i < 5; {
		rows, cur, more, err := s.Changes(i, 1)
		if err != nil || len(rows) != 1 || cur <= i || cur < 3 || (cur == 4 && !rows[0].Snapshot.Deleted) || more != (cur < 5) {
			t.Fatal(i, rows)
		}
		i = cur
	}
	x := preview()
	if x.Added != 1 || x.Removed != 1 || x.Changed != 1 {
		t.Fatal(x)
	}
	done, e := s.RestoreRows(name, "", x.Revision)
	if e != nil || done.Undo == "" {
		t.Fatal(done, e)
	}
	if y := preview(); y.Added+y.Removed+y.Changed != 0 || s.seq != 8 {
		t.Fatal(y)
	}
	if _, e = s.Authenticate(p.Token); e != nil {
		t.Fatal(e)
	}
	y, e := s.RestoreRows(done.Undo, "", "")
	if e != nil {
		t.Fatal(e)
	}
	if _, e = s.RestoreRows(done.Undo, "", y.Revision); e != nil {
		t.Fatal(e)
	}
	if row, _ := s.Row("txn", "first"); jsonInt(row.Values["amount_minor"]) != 350 {
		t.Fatal(row)
	}
	if _, e = s.RestoreRows("../"+name, "", ""); e == nil {
		t.Fatal("unsafe archive")
	}
	if e = s.Close(); e != nil {
		t.Fatal(e)
	}
	restarted, e := Open(dir)
	if e != nil {
		t.Fatal(e)
	}
	defer restarted.Close()
	if restarted.seq != 11 {
		t.Fatal(restarted.seq)
	}
}
func TestHealthRevokeFailuresAndRepair(t *testing.T) {
	s, dir := newTestStore(t)
	code, _ := s.PairCode()
	d, e := s.Pair(code, "phone")
	if e != nil {
		t.Fatal(e)
	}
	mustSend(t, s, txn("a", "one", 1, 100))
	s.Observe(d.DeviceID, "push", 0, "上传失败")
	s.Observe(d.DeviceID, "pull", 0, "")
	m := s.Monitor(true)
	if *m.Devices[0].Pending != 1 || m.Devices[0].Problem == "" || m.Count != 1 {
		t.Fatal(m)
	}
	s.Observe(d.DeviceID, "push", 0, "")
	dir2 := filepath.Join(dir, "backups")
	if err := os.WriteFile(dir2, []byte("x"), 0600); err != nil {
		t.Fatal(err)
	}
	if _, err := s.CreateBackup(true); err == nil || len(s.Monitor(false).Alerts) == 0 {
		t.Fatal("missing alert")
	}
	if err := os.Remove(dir2); err != nil {
		t.Fatal(err)
	}
	if _, err := s.CreateBackup(false); err != nil || len(s.Monitor(false).Alerts) > 0 {
		t.Fatal("backup recovery", err)
	}
	if err := s.Revoke(d.DeviceID); err != nil {
		t.Fatal(err)
	}
	if _, err := s.Pair(code, "stale"); err == nil {
		t.Fatal("code reuse")
	}
	s.Close()
	r, e := Open(dir)
	if e != nil {
		t.Fatal(e)
	}
	defer r.Close()
	if _, err := r.Authenticate(d.Token); err == nil || r.seq != 1 {
		t.Fatal("revocation not persistent")
	}
}
func TestAuditAndBudgetNet(t *testing.T) {
	s, _ := newTestStore(t)
	at := int64(1792100000000)
	bill := func(id string, n int64) merge.Change {
		c := txn("a", id, 1, n)
		c.Data["occurred_at"] = merge.V(at)
		c.Data["direction"] = merge.V("EXPENSE")
		c.Data["ledger_id"] = merge.V("L1")
		c.Data["shortcut_external_key"] = merge.V("same")
		return c
	}
	a, b, r := bill("one", 900), bill("two", 900), bill("refund", 200)
	b.Data["exclude_from_budget"] = merge.V(true)
	r.Data["direction"] = merge.V("INCOME")
	r.Data["refund_of_id"] = merge.V("one")
	z := txn("a", "budget", 1, 0)
	z.Entity = "budget"
	z.Data["payload"] = merge.V(map[string]any{"amountMinor": 1000, "month": monthKey(at), "ledgerId": "L1"})
	mustSend(t, s, a, b, r, z)
	m := s.Monitor(true)
	if m.Count != 1 || m.Findings[0].Other == "" {
		t.Fatal(m)
	}
	x := s.Insights(TxQuery{}, monthKey(at))
	if len(x.Budgets) != 1 || x.Budgets[0].Value != 700 || s.seq != 4 {
		t.Fatal(x)
	}
}
func BenchmarkIncrementalTail100k(b *testing.B) {
	s := &Store{log: make([]LogEntry, 100000)}
	for i := range s.log {
		s.log[i].Seq = int64(i + 1)
	}
	b.ResetTimer()
	for b.Loop() {
		_, _, _, _ = s.Changes(99999, 20)
	}
}
