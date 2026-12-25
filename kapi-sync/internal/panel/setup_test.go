package panel

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"kapi/sync/internal/security"
	"kapi/sync/internal/store"
)

func TestFirstRunSetupPersistsPrivatelyAndClosesOnceInitialized(t *testing.T) {
	dir := t.TempDir()
	st, err := store.Open(dir)
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()

	var callbackToken string
	h := NewPendingSetup(st, dir, func(tok string) { callbackToken = tok })
	mux := http.NewServeMux()
	h.Register(mux)

	// 1. Before setup: GET /v1/panel/setup reports setup_required=true; protected endpoint returns 401.
	w := httptest.NewRecorder()
	mux.ServeHTTP(w, httptest.NewRequest(http.MethodGet, "/v1/panel/setup", nil))
	if w.Code != http.StatusOK || !strings.Contains(w.Body.String(), `"setup_required":true`) {
		t.Fatalf("unexpected setup status: %d %s", w.Code, w.Body.String())
	}
	w = httptest.NewRecorder()
	mux.ServeHTTP(w, httptest.NewRequest(http.MethodGet, "/v1/panel/summary", nil))
	if w.Code != http.StatusUnauthorized || !strings.Contains(w.Body.String(), `"setup_required"`) {
		t.Fatalf("expected setup_required 401, got %d %s", w.Code, w.Body.String())
	}

	// 2. Weak token (< 32 chars) rejected.
	body, _ := json.Marshal(map[string]string{"token": "short-token"})
	w = httptest.NewRecorder()
	mux.ServeHTTP(w, httptest.NewRequest(http.MethodPost, "/v1/panel/setup", bytes.NewReader(body)))
	if w.Code != http.StatusBadRequest {
		t.Fatalf("expected 400 for short token, got %d %s", w.Code, w.Body.String())
	}

	// 3. Strong token accepted and persisted with 0600 permissions.
	chosen := strings.Repeat("a1b2c3d4", 8) // 64 chars
	body, _ = json.Marshal(map[string]string{"token": chosen})
	w = httptest.NewRecorder()
	mux.ServeHTTP(w, httptest.NewRequest(http.MethodPost, "/v1/panel/setup", bytes.NewReader(body)))
	if w.Code != http.StatusOK {
		t.Fatalf("expected 200 on setup, got %d %s", w.Code, w.Body.String())
	}
	if callbackToken != chosen {
		t.Fatalf("callback did not receive initialized token")
	}
	tokenFile := filepath.Join(dir, "panel-token")
	info, err := os.Stat(tokenFile)
	if err != nil {
		t.Fatal(err)
	}
	if info.Mode().Perm() != 0600 {
		t.Fatalf("expected 0600 mode, got %o", info.Mode().Perm())
	}
	loaded, pending, err := security.ResolvePanelTokenWithSetup(dir, "", true)
	if err != nil || pending || loaded != chosen {
		t.Fatalf("re-resolve mismatch: loaded=%q pending=%v err=%v", loaded, pending, err)
	}

	// 4. Subsequent setup attempts fail closed with 409 Conflict.
	w = httptest.NewRecorder()
	mux.ServeHTTP(w, httptest.NewRequest(http.MethodGet, "/v1/panel/setup", nil))
	if w.Code != http.StatusOK || !strings.Contains(w.Body.String(), `"setup_required":false`) {
		t.Fatalf("expected setup_required:false after init, got %d %s", w.Code, w.Body.String())
	}
	body, _ = json.Marshal(map[string]string{"token": strings.Repeat("f0e1d2c3", 8)})
	w = httptest.NewRecorder()
	mux.ServeHTTP(w, httptest.NewRequest(http.MethodPost, "/v1/panel/setup", bytes.NewReader(body)))
	if w.Code != http.StatusConflict {
		t.Fatalf("expected 409 after init, got %d %s", w.Code, w.Body.String())
	}

	// 5. Protected endpoints now accept chosen token and reject wrong tokens.
	req := httptest.NewRequest(http.MethodGet, "/v1/panel/summary", nil)
	req.Header.Set("X-Panel-Token", chosen)
	w = httptest.NewRecorder()
	mux.ServeHTTP(w, req)
	if w.Code != http.StatusOK {
		t.Fatalf("expected 200 with initialized token, got %d %s", w.Code, w.Body.String())
	}
	req = httptest.NewRequest(http.MethodGet, "/v1/panel/summary", nil)
	req.Header.Set("X-Panel-Token", "wrong")
	w = httptest.NewRecorder()
	mux.ServeHTTP(w, req)
	if w.Code != http.StatusUnauthorized {
		t.Fatalf("expected 401 with wrong token, got %d %s", w.Code, w.Body.String())
	}
}
