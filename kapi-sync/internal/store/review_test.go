package store

import (
	"errors"
	"os"
	"path/filepath"
	"testing"

	"kapi/sync/internal/merge"
)

func TestProductionRejectsFixtures(t *testing.T) {
	s, _ := newTestStore(t)
	code, _ := s.PairCode()
	if _, e := s.Pair(code, "e2e-dir-a"); e == nil {
		t.Fatal("test paired")
	}
	if _, e := s.Push("a", []merge.Change{txn("a", "real", 1, 1), txn("a", "test-wx-1", 2, 1)}); e == nil || s.seq != 0 {
		t.Fatal("partial test data")
	}
	isolated, clean, e := OpenTest()
	if e != nil {
		t.Fatal(e)
	}
	defer clean()
	defer isolated.Close()
	if isolated.Pro.Enabled() || isolated.TestDirectory() == "" || s.TestDirectory() != "" {
		t.Fatal("isolation must not grant Pro or expose the production directory")
	}
	if !isolated.HealthInfo().TestInstance || s.HealthInfo().TestInstance {
		t.Fatal("isolation")
	}
	code, _ = isolated.PairCode()
	if _, err := isolated.Pair(code, "e2e-dir-a"); err != nil {
		t.Fatal(err)
	}
	mustSend(t, isolated, txn("a", "e2e-123-a", 3, 123))
}

func pairBill(id string, at int64) merge.Change {
	c := txn("a", id, 1, 1500)
	for k, v := range map[string]any{"account_id": "A", "merchant": "店", "occurred_at": at, "direction": "EXPENSE"} {
		c.Data[k] = merge.V(v)
	}
	return c
}

func accountTest(id string) merge.Change {
	c := txn("a", id, 1, 0)
	c.Entity = EntityAccount
	c.Data["name"] = merge.V(id + "名")
	c.Data["ledger_id"] = merge.V("L1")
	return c
}

func TestArchiveKeepsTransfer(t *testing.T) {
	s, _ := newTestStore(t)
	a, b := accountTest("A"), accountTest("B")
	c := pairBill("one", 10001)
	c.Data["to_account_id"] = merge.V("B")
	mustSend(t, s, a, b, c)
	for _, id := range []string{"A", "B"} {
		mustSend(t, s, merge.Change{Entity: EntityAccount, EntityID: id, Op: merge.OpDelete, Origin: "a", ChangeID: "del" + id, Lamport: 12})
	}
	m := s.Monitor(true)
	page := s.ListTx(TxQuery{})
	if m.Count != 0 || len(m.Archived) != 2 || page.Rows[0].SignedMinor() != 0 || page.Rows[0].AccountName != "A名（已归档） → B名（已归档）" {
		t.Fatal(m, page)
	}
	d := pairBill("other", 30001)
	d.Data["account_id"] = merge.V("missing")
	mustSend(t, s, d)
	if s.Monitor(true).Count != 1 {
		t.Fatal("missing reference lost")
	}
}

func TestReviewSnapshotAndRetry(t *testing.T) {
	s, dir := newTestStore(t)
	mustSend(t, s, accountTest("A"), pairBill("one", 12001), pairBill("two", 12999))
	f := s.Monitor(true).Findings[0]
	if len(f.Pair) != 2 || f.Revision == "" {
		t.Fatal(f)
	}
	change := txn("a", "two", 3, 1500)
	change.Data["note"] = merge.V("edited")
	mustSend(t, s, change)
	if _, err := s.ReviewRemove("", "one", "two", f.Revision); err == nil {
		t.Fatal("stale review")
	}
	f = s.Monitor(true).Findings[0]
	before := s.seq
	undo, e := s.ReviewRemove("", "one", "two", f.Revision)
	if undo == "" || e != nil || s.Monitor(true).Transactions != 1 {
		t.Fatal(e)
	}
	if _, err := s.ReviewRemove("", "one", "two", f.Revision); err == nil {
		t.Fatal("retry")
	}
	s.Close()
	s2, err := Open(dir)
	if err != nil {
		t.Fatal(err)
	}
	defer s2.Close()
	mustSend(t, s2, pairBill("one", 12001))
	rows, _, _, _ := s2.Changes(before, 100)
	if len(rows) != 1 || !rows[0].Snapshot.Deleted || s2.Monitor(true).Count != 0 {
		t.Fatal(rows)
	}
}

func TestReviewProtected(t *testing.T) {
	s, _ := newTestStore(t)
	mustSend(t, s, accountTest("A"), pairBill("one", 12001), pairBill("two", 12001))
	f := s.Monitor(true).Findings[0]
	refund := pairBill("refund", 12001)
	refund.Data["refund_of_id"] = merge.V("one")
	refund.Data["direction"] = merge.V("INCOME")
	mustSend(t, s, refund)
	if _, err := s.ReviewRemove("", "one", "two", f.Revision); err == nil {
		t.Fatal("refund")
	}
	s.SetWriteGuard(func(_ string, _ *merge.Record, c merge.Change) (merge.Change, error) { return c, ErrWriteForbidden })
	if _, err := s.ReviewRemove("", "two", "one", f.Revision); err == nil {
		t.Fatal("unauthorized")
	}
	if s.seq != 4 {
		t.Fatal(s.seq)
	}
}

func TestReviewKeys(t *testing.T) {
	makeRow := func(id, key, member string) *merge.Record {
		c := pairBill(id, 12001)
		c.Data["shortcut_external_key"] = merge.V(key)
		c.Data["family_created_by"] = merge.V(member)
		r, _ := merge.Apply(nil, c)
		return r
	}
	a, _ := duplicateSignature(makeRow("one", "wx:1", "A"))
	for _, r := range []*merge.Record{makeRow("two", "wx:2", "A"), makeRow("two", "wx:1", "B"), makeRow("two", "", "A")} {
		if b, _ := duplicateSignature(r); a == b {
			t.Fatal("unrelated")
		}
	}
}

func TestReviewRequiresBackupAndPreservesAttachments(t *testing.T) {
	for _, reason := range []string{"attachment", "backup"} {
		t.Run(reason, func(t *testing.T) {
			s, dir := newTestStore(t)
			first := pairBill("one", 12001)
			if reason == "attachment" {
				first.Data["attachment_count"] = merge.V(1)
			} else if err := os.WriteFile(filepath.Join(dir, "backups"), nil, 0600); err != nil {
				t.Fatal(err)
			}
			mustSend(t, s, accountTest("A"), first, pairBill("two", 12002))
			f := s.Monitor(true).Findings[0]
			if _, err := s.ReviewRemove("", "one", "two", f.Revision); err == nil || s.seq != 3 || s.Monitor(true).Transactions != 2 {
				t.Fatal("unsafe removal")
			}
		})
	}
}

func TestReservedFixtureCannotBeRevived(t *testing.T) {
	s, _ := newTestStore(t)
	const id = "e2e-retired"
	mustSend(t, s, merge.Change{Entity: TxnEntity, EntityID: id, ChangeID: "retire", Op: merge.OpDelete, Origin: "a", Lamport: 10})
	mustSend(t, s, txn("a", id, 1, 123))
	if _, err := s.Push("a", []merge.Change{txn("a", id, 11, 123)}); !errors.Is(err, ErrTestFixture) {
		t.Fatalf("expected test fixture guard, got %v", err)
	}
	if row, ok := s.Row(TxnEntity, id); !ok || !row.Deleted {
		t.Fatal("retired fixture became visible")
	}
}

func TestReviewDoesNotRevealAccountOutsideLedger(t *testing.T) {
	s, _ := newTestStore(t)
	a := accountTest("A")
	a.Data["ledger_scope_json"] = merge.V(`["L2"]`)
	mustSend(t, s, a, pairBill("one", 12001))
	r, _ := s.Row(TxnEntity, "one")
	from, _ := s.AccountLabels(r)
	if from != "A" || s.ListTx(TxQuery{}).Rows[0].AccountName != "A" || s.Monitor(true).Count != 1 {
		t.Fatal("out-of-scope name exposed or reference not flagged")
	}
}
