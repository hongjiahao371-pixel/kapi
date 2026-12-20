package panel

import (
	"encoding/json"
	"io"
	"net/http"
	"net/url"
	"time"
)

func (h *Handler) monitor(w http.ResponseWriter, r *http.Request) {
	if r.Method != "GET" {
		w.WriteHeader(405)
		return
	}
	m := h.st.Monitor(r.URL.Query().Get("inspect") == "1")
	if h.scoped {
		actor := r.Header.Get("X-Guizhang-Family-Actor")
		if actor != "family-owner-admin" {
			m.Devices = nil
			if len(m.Alerts) > 0 {
				m.Alerts = []string{"此空间有同步或备份异常，请检查连接"}
			}
		}
	}
	writeJSON(w, 200, m)
}
func (h *Handler) insights(w http.ResponseWriter, r *http.Request) {
	if r.Method != "GET" {
		w.WriteHeader(405)
		return
	}
	q := h.query(r)
	month := r.URL.Query().Get("month")
	if month == "" {
		month = time.Now().Format("2006-01")
	}
	if _, err := time.Parse("2006-01", month); err != nil {
		w.WriteHeader(400)
		return
	}
	writeJSON(w, 200, h.st.Insights(q, month))
}
func (h *Handler) history(w http.ResponseWriter, r *http.Request) {
	if r.Method != "GET" {
		w.WriteHeader(405)
		return
	}
	a, err := h.st.History()
	if err != nil {
		writeJSON(w, 500, map[string]string{"message": "资产快照读取失败"})
		return
	}
	writeJSON(w, 200, a)
}
func (h *Handler) maintain(w http.ResponseWriter, r *http.Request) {
	if r.Method != "POST" {
		w.WriteHeader(405)
		return
	}
	if raw := r.Header.Get("Origin"); raw != "" {
		u, e := url.Parse(raw)
		if e != nil || u.Host != r.Host || (u.Scheme != "http" && u.Scheme != "https") {
			w.WriteHeader(403)
			return
		}
	}
	if r.Header.Get("Sec-Fetch-Site") == "cross-site" {
		w.WriteHeader(403)
		return
	}
	var cmd struct{ Action, Name, Revision, Device, ID, Keep string }
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, 8192))
	dec.DisallowUnknownFields()
	if dec.Decode(&cmd) != nil || dec.Decode(&struct{}{}) != io.EOF {
		w.WriteHeader(400)
		return
	}
	actor := ""
	if h.scoped {
		actor = r.Header.Get("X-Guizhang-Family-Actor")
	}
	fail := func(msg string) { writeJSON(w, 409, map[string]string{"message": msg}) }
	switch cmd.Action {
	case "review-remove":
		if cmd.ID == "" || cmd.Keep == "" || cmd.Revision == "" || cmd.ID == cmd.Keep {
			w.WriteHeader(400)
			return
		}
		undo, err := h.st.ReviewRemove(actor, cmd.ID, cmd.Keep, cmd.Revision)
		if err != nil {
			fail("未移除。请重新检查版本、记账人、退款关联和备份状态。")
			return
		}
		writeJSON(w, 200, map[string]string{"undo": undo})
	case "preview", "restore":
		if (cmd.Action == "restore") != (cmd.Revision != "") {
			w.WriteHeader(400)
			return
		}
		p, err := h.st.RestoreRows(cmd.Name, actor, cmd.Revision)
		if err != nil {
			fail("未恢复。请检查快照、磁盘空间与账本变化，重新预览后再试。")
			return
		}
		writeJSON(w, 200, p)
	case "compact":
		if h.scoped && actor != "family-owner-admin" {
			w.WriteHeader(403)
			return
		}
		freed, err := h.st.Compact()
		if err != nil {
			fail("日志整理失败，请检查剩余空间")
			return
		}
		writeJSON(w, 200, map[string]int64{"freed": freed})
	case "revoke":
		if h.scoped && actor != "family-owner-admin" {
			w.WriteHeader(403)
			return
		}
		if cmd.Device == "" || h.st.Revoke(cmd.Device) != nil {
			fail("该设备已断开或无法保存")
			return
		}
		writeJSON(w, 200, map[string]bool{"revoked": true})
	default:
		w.WriteHeader(400)
	}
}
func (h *Handler) Scoped()       { h.scoped = true }
func (h *Handler) Sample() error { return h.st.SampleAssets(h.prices()) }
