package store

import (
	"encoding/json"
	"errors"
	"math"
	"path/filepath"
	"strings"

	"kapi/sync/internal/merge"
)

// Weak matches are prompts only, even when all visible fields coincide.
func duplicateSignature(r *merge.Record) (string, string) {
	t := readRecord(r)
	if r.Deleted || t.AmountMinor <= 0 || t.OccurredAt <= 0 || t.SignedMinor() == 0 || t.RefundOfID != "" {
		return "", ""
	}
	owner := jsonStr(r.Values["family_created_by"])
	scope := []any{ledgerOf(r), owner, t.Direction}
	if id := strings.TrimSpace(jsonStr(r.Values["shortcut_external_key"])); id != "" {
		return editHash(append(scope, "order", id)), "交易标识相同"
	}
	merchant := strings.ToLower(strings.TrimSpace(t.Merchant))
	if merchant == "" || t.AccountID == "" {
		return "", ""
	}
	return editHash(append(scope, "detail", merchant, t.AccountID, t.AmountMinor, t.OccurredAt/1000)), "同账户、同秒、同商户及金额"
}

func accountInScope(r *merge.Record, ledger string) bool {
	if r == nil {
		return false
	}
	raw := jsonStr(r.Values["ledger_scope_json"])
	if raw == "" {
		return true
	}
	var scope []string
	if json.Unmarshal([]byte(raw), &scope) != nil || scope == nil {
		return false
	}
	for _, l := range scope {
		if l == ledger {
			return true
		}
	}
	return len(scope) == 0
}

func (s *Store) historicalNameLocked(ledger, id string) string {
	a := s.rows[key(EntityAccount, id)]
	if !accountInScope(a, ledger) {
		return id
	}
	name := strings.TrimSpace(jsonStr(a.Values["name"]))
	if name == "" {
		return id
	}
	if a.Deleted {
		return name + "（已归档）"
	}
	return name
}

func (s *Store) AccountLabels(r *merge.Record) (string, string) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	t := readRecord(r)
	return s.historicalNameLocked(t.LedgerID, t.AccountID), s.historicalNameLocked(t.LedgerID, t.ToAccountID)
}

type ReviewItem struct {
	ID        string `json:"id"`
	Merchant  string `json:"merchant"`
	Amount    int64  `json:"amount"`
	At        int64  `json:"at"`
	Account   string `json:"account"`
	Source    string `json:"source"`
	Direction string `json:"direction"`
	Note      string `json:"note"`
}

func (s *Store) reviewItemLocked(r *merge.Record) ReviewItem {
	t := readRecord(r)
	var ev struct {
		Source string `json:"source"`
	}
	_ = json.Unmarshal([]byte(jsonStr(r.Values["time_evidence_json"])), &ev)
	source := map[string]string{"CREATION": "订单创建时间", "USER": "用户确认时间"}[ev.Source]
	if source == "" {
		source = jsonStr(r.Values["source"])
	}
	return ReviewItem{r.EntityID, t.Merchant, t.AmountMinor, t.OccurredAt, s.historicalNameLocked(t.LedgerID, t.AccountID), source, t.Direction, t.Note}
}

func pairRevision(a, b *merge.Record) string {
	if a.EntityID > b.EntityID {
		a, b = b, a
	}
	return editHash([]*merge.Record{a, b})
}

// Only one explicitly selected record can be retired. Never infer the winner.
func (s *Store) ReviewRemove(actor, id, keep, revision string) (string, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	a, b := s.rows[key(TxnEntity, id)], s.rows[key(TxnEntity, keep)]
	if id == keep || !s.editorAllowedLocked(actor, a) || !s.editorAllowedLocked(actor, b) {
		return "", ErrWriteForbidden
	}
	sa, _ := duplicateSignature(a)
	sb, _ := duplicateSignature(b)
	if sa == "" || sa != sb || pairRevision(a, b) != revision {
		return "", ErrEditConflict
	}
	if jsonInt(a.Values["attachment_count"]) > 0 {
		return "", errors.New("含附件的流水请单独核对")
	}
	var max int64
	for _, r := range s.rows {
		if r.Lamport > max {
			max = r.Lamport
		}
		if !r.Deleted && r.Entity == TxnEntity && jsonStr(r.Values["refund_of_id"]) == id {
			return "", errors.New("该笔已有退款，不能单独移除")
		}
	}
	if max == math.MaxInt64 {
		return "", ErrEditConflict
	}
	backup, err := s.backupLocked(true)
	if err != nil {
		return "", errors.New("备份失败，未移除")
	}
	actor = editActor(actor)
	c := merge.Change{ChangeID: "nas-review/" + editHash([]string{id, keep, revision}), Entity: TxnEntity, EntityID: id, Origin: actor, Op: merge.OpDelete, Lamport: max + 1}
	if _, err = s.pushLocked(actor, []merge.Change{c}); err != nil {
		return "", err
	}
	if !s.rows[key(TxnEntity, id)].Deleted {
		return "", ErrEditConflict
	}
	return filepath.Base(backup), nil
}
