package store

import (
	"encoding/json"
	"kapi/sync/internal/investment"
	"os"
	"path/filepath"
	"sort"
	"time"
)

// Independently sampled observations. Never price old holdings with today's
// quote, nor infer historical assets by subtracting current transactions.
type AssetPoint struct {
	Day      string           `json:"day"`
	Net      int64            `json:"net"`
	Excluded int              `json:"excluded"`
	Balances map[string]int64 `json:"balances"`
}

func (s *Store) historyLocked() ([]AssetPoint, error) {
	b, err := os.ReadFile(filepath.Join(s.dir, "daily-assets.json"))
	if os.IsNotExist(err) {
		return []AssetPoint{}, nil
	}
	if err != nil {
		return nil, err
	}
	var a []AssetPoint
	err = json.Unmarshal(b, &a)
	return a, err
}
func (s *Store) History() ([]AssetPoint, error) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return s.historyLocked()
}
func (s *Store) SampleAssets(cache map[string]investment.Quote) error {
	view := s.Assets(cache, "")
	if len(view.Accounts) == 0 {
		return nil
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	a, err := s.historyLocked()
	if err != nil {
		return err
	}
	today := s.now().In(time.Local).Format("2006-01-02")
	point := AssetPoint{today, view.Summary.NetMinor, view.Summary.ExcludedAccounts, map[string]int64{}}
	for _, account := range view.Accounts {
		if account.ValueMinor != nil && account.IncludeNetAssets && account.Currency == "CNY" && account.Kind != "VIRTUAL" {
			point.Balances[account.ID] = *account.ValueMinor
		}
	}
	if len(point.Balances) == 0 {
		return nil
	}
	i := sort.Search(len(a), func(i int) bool { return a[i].Day >= today })
	if i < len(a) && a[i].Day == today {
		a[i] = point
	} else {
		a = append(a, point)
		sort.Slice(a, func(i, j int) bool { return a[i].Day < a[j].Day })
	}
	if len(a) > 366 {
		a = a[len(a)-366:]
	}
	b, err := json.Marshal(a)
	if err != nil {
		return err
	}
	p := filepath.Join(s.dir, "daily-assets.json")
	if err = os.WriteFile(p+".tmp", b, 0600); err != nil {
		return err
	}
	return os.Rename(p+".tmp", p)
}
