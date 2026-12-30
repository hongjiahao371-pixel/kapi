package panel

import (
	"encoding/json"
	"errors"
	"net/http"
	"os"
	"strings"

	"kapi/sync/internal/security"
	"kapi/sync/internal/store"
)

// NewPendingSetup builds a root panel Handler that requires one-time web token
// initialization before any authenticated ledger endpoint becomes accessible.
// Once initialized, the token is atomically saved to dataDir/panel-token (0600)
// and the setup endpoint is permanently closed.
func NewPendingSetup(st *store.Store, dataDir string, onInit func(string)) *Handler {
	h := &Handler{
		st:           st,
		setupAllowed: true,
		setupDir:     dataDir,
		onTokenInit:  onInit,
		imports:      newImportService(st),
	}
	h.configureCommerce(os.Getenv("KAPI_COMMERCE_BASE_URL"))
	return h
}

func (h *Handler) authState() (token string, setupPending bool) {
	h.tokenMu.RLock()
	defer h.tokenMu.RUnlock()
	return h.token, h.setupAllowed && h.token == ""
}

func (h *Handler) isSetupPending() bool {
	_, pending := h.authState()
	return pending
}

func (h *Handler) setup(w http.ResponseWriter, r *http.Request) {
	switch r.Method {
	case http.MethodGet:
		writeJSON(w, http.StatusOK, map[string]any{
			"setup_required": h.isSetupPending(),
			"min_length":     security.MinPanelTokenLength,
		})
	case http.MethodPost:
		var in struct {
			Token string `json:"token"`
		}
		dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4<<10))
		dec.DisallowUnknownFields()
		if err := dec.Decode(&in); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{
				"error":   "bad_request",
				"message": "请求格式不正确",
			})
			return
		}
		tok := strings.TrimSpace(in.Token)
		if len(tok) < security.MinPanelTokenLength || len(tok) > 256 || strings.ContainsAny(tok, "\r\n\t ") {
			writeJSON(w, http.StatusBadRequest, map[string]string{
				"error":   "invalid_token",
				"message": "面板令牌长度需为 32–256 个字符，且不能包含空白字符。",
			})
			return
		}
		h.tokenMu.Lock()
		if !h.setupAllowed || h.token != "" {
			h.tokenMu.Unlock()
			writeJSON(w, http.StatusConflict, map[string]string{
				"error":   "already_initialized",
				"message": "面板令牌已完成初始化，请直接使用已有令牌登录。",
			})
			return
		}
		if err := security.SaveInitialPanelToken(h.setupDir, tok); err != nil {
			if errors.Is(err, os.ErrExist) {
				h.setupAllowed = false
				h.tokenMu.Unlock()
				writeJSON(w, http.StatusConflict, map[string]string{
					"error":   "already_initialized",
					"message": "面板令牌已存在，请从数据目录 panel-token 读取后登录。",
				})
				return
			}
			h.tokenMu.Unlock()
			writeJSON(w, http.StatusInternalServerError, map[string]string{
				"error":   "save_failed",
				"message": err.Error(),
			})
			return
		}
		h.token = tok
		h.setupAllowed = false
		callback := h.onTokenInit
		h.tokenMu.Unlock()

		if callback != nil {
			callback(tok)
		}
		writeJSON(w, http.StatusOK, map[string]any{
			"ok": true,
		})
	default:
		w.Header().Set("Allow", "GET, POST")
		writeJSON(w, http.StatusMethodNotAllowed, map[string]string{
			"error":   "method_not_allowed",
			"message": "仅支持 GET 或 POST",
		})
	}
}
