package store

import (
	"sort"
	"strings"
	"time"
)

type SyncDevice struct {
	ID        string `json:"id"`
	Name      string `json:"name"`
	Last      int64  `json:"last"`
	Pull      int64  `json:"pull"`
	Push      int64  `json:"push"`
	Cursor    int64  `json:"cursor"`
	Pending   *int   `json:"pending"`
	Problem   string `json:"problem"`
	ProblemAt int64  `json:"problem_at"`
}
type Finding struct {
	ID      string `json:"id"`
	Other   string `json:"other,omitempty"`
	Message string `json:"message"`
}
type Monitor struct {
	Devices      []SyncDevice `json:"devices"`
	Seq          int64        `json:"seq"`
	Bytes        int64        `json:"bytes"`
	Redundant    int          `json:"redundant"`
	Transactions int          `json:"transactions"`
	Findings     []Finding    `json:"findings"`
	Count        int          `json:"count"`
	Alerts       []string     `json:"alerts"`
	Latest       int64        `json:"latest"`
	Shared       bool         `json:"shared"`
}

// Record observed requests only. A returned page is not an acknowledgement of
// a phone's local DB commit, and the phone's offline outbox is not visible here.
func (s *Store) Observe(id, action string, cursor int64, problem string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	d := s.devices[id]
	if d == nil {
		return
	}
	now := s.now().UnixMilli()
	before := d.Problem
	first := problem == "" && (d.Pulled == 0 && action == "pull" || d.Pushed == 0 && action == "push")
	if problem == "" {
		if action == "push" {
			d.Pushed = now
		} else {
			d.Pulled = now
			d.Cursor = cursor
		}
	}
	if problem != "" || before != "" && (action == "pull") == strings.HasPrefix(before, "拉取") {
		d.Problem = problem
		d.ProblemAt = now
	}
	if before != d.Problem || first || now-s.lastCheckpoint >= 60000 {
		s.metaProblem = s.saveMeta() != nil
		if !s.metaProblem {
			s.lastCheckpoint = now
		}
	}
}
func (s *Store) Monitor(inspect bool) Monitor {
	s.mu.RLock()
	defer s.mu.RUnlock()
	m := Monitor{Seq: s.seq, Bytes: s.logSize, Shared: s.writeGuard != nil, Redundant: len(s.log) - len(s.rows), Alerts: []string{}, Devices: []SyncDevice{}, Findings: []Finding{}}
	for _, d := range s.devices {
		info := SyncDevice{ID: d.ID, Name: d.Name, Last: max(d.Pulled, d.Pushed), Pull: d.Pulled, Push: d.Pushed, Cursor: d.Cursor, Problem: d.Problem, ProblemAt: d.ProblemAt}
		if d.Pulled > 0 && d.Cursor <= s.seq {
			n := len(s.log) - sort.Search(len(s.log), func(i int) bool { return s.log[i].Seq > d.Cursor })
			info.Pending = &n
		} else if d.Cursor > s.seq {
			info.Problem = "设备进度超出本空间，请核对恢复记录"
		}
		if info.Problem != "" {
			m.Alerts = append(m.Alerts, d.Name+" · "+info.Problem)
		}
		m.Devices = append(m.Devices, info)
	}
	sort.Slice(m.Devices, func(i, j int) bool { return m.Devices[i].Last > m.Devices[j].Last })
	if s.metaProblem {
		m.Alerts = append(m.Alerts, "设备状态暂未保存，请检查存储权限")
	}
	for _, problem := range []string{s.backupProblem, s.maintenanceProblem} {
		if problem != "" {
			m.Alerts = append(m.Alerts, problem)
		}
	}
	backups, err := s.Backups()
	if err != nil {
		m.Alerts = append(m.Alerts, "快照目录不可读")
	} else if len(backups) > 0 {
		m.Latest = backups[0].CreatedAt
		if s.now().Sub(time.UnixMilli(m.Latest)) > 26*time.Hour {
			m.Alerts = append(m.Alerts, "超过 26 小时没有新快照")
		}
	} else if s.seq > 0 {
		m.Alerts = append(m.Alerts, "当前空间还没有快照")
	}
	if !inspect {
		return m
	}
	finding := func(id, other, msg string) {
		m.Count++
		if len(m.Findings) < 50 {
			m.Findings = append(m.Findings, Finding{id, other, msg})
		}
	}
	ids := make([]string, 0)
	for k, r := range s.rows {
		if r.Entity == TxnEntity && !r.Deleted {
			ids = append(ids, k)
		}
	}
	sort.Strings(ids)
	m.Transactions = len(ids)
	seen := map[string]string{}
	for _, k := range ids {
		r := s.rows[k]
		t := readRecord(r)
		for _, ref := range [][3]string{{EntityAccount, t.AccountID, "付款或收款账户"}, {EntityAccount, t.ToAccountID, "转入账户"}, {EntityCategory, t.CategoryID, "分类"}, {TxnEntity, t.RefundOfID, "退款原单"}} {
			if ref[1] == "" {
				continue
			}
			linked := s.rows[key(ref[0], ref[1])]
			if linked == nil || linked.Deleted || ledgerOf(linked) != t.LedgerID {
				finding(t.ID, "", ref[2]+"缺失、已删除或跨账本")
			}
		}
		if t.AmountMinor <= 0 || t.OccurredAt <= 0 {
			finding(t.ID, "", "金额或交易时间不完整")
			continue
		}
		provider := jsonStr(r.Values["shortcut_external_key"])
		label := "交易标识相同"
		if provider == "" {
			if strings.TrimSpace(t.Merchant) == "" || t.AccountID == "" {
				continue
			}
			provider = editHash([]any{t.Merchant, t.OccurredAt, t.AmountMinor, t.AccountID, t.ToAccountID})
			label = "商户、时间、账户和金额相同"
		}
		sig := editHash([]string{t.LedgerID, t.Direction, jsonStr(r.Values["family_created_by"]), provider})
		if prev, ok := seen[sig]; ok {
			finding(t.ID, prev, label+"，请核对")
		} else {
			seen[sig] = t.ID
		}
	}
	return m
}

type Meter struct {
	Name  string `json:"name"`
	Value int64  `json:"value"`
	Limit int64  `json:"limit,omitempty"`
	Count int    `json:"count,omitempty"`
}
type Insights struct {
	Members []Meter `json:"members"`
	Budgets []Meter `json:"budgets"`
	Month   string  `json:"month"`
	Shared  bool    `json:"shared"`
}

// Match ledger and scope first. Linked refunds follow the original payer,
// category and budget exclusion. Transfers never count as consumption.
func (s *Store) Insights(q TxQuery, month string) Insights {
	s.mu.RLock()
	defer s.mu.RUnlock()
	result := Insights{Members: []Meter{}, Budgets: []Meter{}, Month: month, Shared: s.writeGuard != nil}
	members := map[string]*Meter{}
	spending := map[string]int64{}
	for _, r := range s.rows {
		if r.Entity != TxnEntity || r.Deleted {
			continue
		}
		t := readRecord(r)
		if q.LedgerID != "" && t.LedgerID != q.LedgerID {
			continue
		}
		category, v, ok := s.expenseCategoryLocked(t)
		if !ok {
			continue
		}
		payer := r
		if t.RefundOfID != "" && v < 0 {
			payer = s.rows[key(TxnEntity, t.RefundOfID)]
			if payer == nil || ledgerOf(payer) != t.LedgerID {
				continue
			}
		}
		if result.Shared && q.match(t) {
			id := jsonStr(payer.Values["family_created_by"])
			if members[id] == nil {
				name := jsonStr(payer.Values["family_created_name"])
				if name == "" {
					name = "未标记成员"
				}
				members[id] = &Meter{Name: name}
			}
			members[id].Value += v
			members[id].Count++
		}
		if monthKey(t.OccurredAt) != month || jsonStr(r.Values["exclude_from_budget"]) == "true" || jsonStr(payer.Values["exclude_from_budget"]) == "true" {
			continue
		}
		spending[key(t.LedgerID, "")] += v
		if cat := s.rows[key(EntityCategory, category)]; cat != nil {
			if parent := jsonStr(cat.Values["parent_id"]); parent != "" {
				category = parent
			}
		}
		if category != "" {
			spending[key(t.LedgerID, category)] += v
		}
	}
	for _, person := range members {
		result.Members = append(result.Members, *person)
	}
	sort.Slice(result.Members, func(i, j int) bool { return result.Members[i].Value > result.Members[j].Value })
	cats := s.refNamesLocked(EntityCategory)
	books := s.ledgerNamesLocked()
	for _, r := range s.rows {
		if r.Entity != "budget" || r.Deleted {
			continue
		}
		doc := payload(r)
		if jsonStr(doc["month"]) != month {
			continue
		}
		book, cat := jsonStr(doc["ledgerId"]), jsonStr(doc["categoryId"])
		if book == "" {
			book = "L1"
		}
		if q.LedgerID != "" && book != q.LedgerID {
			continue
		}
		title := "总预算"
		if cat != "" {
			title = resolveName(cats, cat)
		}
		if q.LedgerID == "" {
			title = resolveName(books, book) + " · " + title
		}
		result.Budgets = append(result.Budgets, Meter{Name: title, Value: spending[key(book, cat)], Limit: jsonInt(doc["amountMinor"])})
	}
	sort.Slice(result.Budgets, func(i, j int) bool { return result.Budgets[i].Name < result.Budgets[j].Name })
	return result
}
