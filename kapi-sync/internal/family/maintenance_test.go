package family_test

import (
	"bytes"
	"kapi/sync/internal/store"
	"testing"
)

func TestScopedRestoreAndRevocation(t *testing.T) {
	f := setup(t)
	f.enable()
	a, b := f.join("甲").Shared[0], f.join("乙").Shared[0]
	base := a.BasePath + "/v1/panel/"
	f.push(a, "initial", 200)
	if e := f.hub.CreateBackups(); e != nil {
		t.Fatal(e)
	}
	var snaps struct{ Items []store.BackupInfo }
	f.good("GET", base+"backups", a.Token, nil, &snaps)
	f.push(a, "one", 100)
	f.push(b, "two", 300)
	var x store.Insights
	f.good("GET", base+"insights", a.Token, nil, &x)
	if len(x.Members) != 2 || x.Members[0].Value != 300 || x.Members[1].Value != 300 {
		t.Fatal(x)
	}
	cmd := map[string]string{"action": "preview", "name": snaps.Items[0].Name}
	var p store.RestorePlan
	f.good("POST", base+"maintain", "owner-admin", cmd, &p)
	if p.Skipped != 2 || p.Removed != 0 {
		t.Fatal(p)
	}
	f.good("POST", base+"maintain", a.Token, cmd, &p)
	if p.Skipped != 1 || p.Removed != 1 {
		t.Fatal(p)
	}
	cmd["action"] = "restore"
	cmd["revision"] = p.Revision
	if status, _ := f.call("POST", base+"maintain", b.Token, cmd); status != 409 {
		t.Fatal(status)
	}
	f.good("POST", base+"maintain", a.Token, cmd, &p)
	if bytes.Contains(f.row(a, "two"), []byte(`"deleted":true`)) || !bytes.Contains(f.row(a, "one"), []byte(`"deleted":true`)) {
		t.Fatal("other member data changed")
	}
	f.good("POST", base+"maintain", a.Token, map[string]string{"action": "preview", "name": p.Undo}, &p)
	if p.Added != 1 {
		t.Fatal(p)
	}
	revoke := map[string]string{"action": "revoke", "device": b.DeviceID}
	if status, _ := f.call("POST", base+"maintain", a.Token, revoke); status != 403 {
		t.Fatal(status)
	}
	f.good("POST", base+"maintain", "owner-admin", revoke, nil)
	if status, _ := f.call("GET", base+"monitor", b.Token, nil); status != 401 {
		t.Fatal(status)
	}
	f.good("GET", base+"monitor", a.Token, nil, nil)
}
