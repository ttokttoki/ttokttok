package main

import (
	"io"
	"net/http"
	"net/url"
)

// claudeAddPath is a short address the owner's agent can hand over. Duet cannot
// reach this phone, and its app cuts everything after the "?" from a link, so
// it cannot pass on Claude's own link, which carries the name and address there.
const claudeAddPath = "/duet"

// claudeAddLink opens Claude's "Add custom connector" form with the name and
// address filled in; the owner still confirms there.
// claude.com/docs/connectors/building/directory-vs-custom
func claudeAddLink(base string) string {
	return "https://claude.ai/customize/connectors?modal=add-custom-connector&connectorName=" +
		url.QueryEscape(serverTitle) + "&connectorUrl=" + url.QueryEscape(base+"/mcp")
}

// handleClaudeAdd says nothing that the caller did not already know: the address
// it is served from. It takes no input, so it cannot send anyone elsewhere.
func (a *App) handleClaudeAdd(w http.ResponseWriter, r *http.Request) {
	h := w.Header()
	if r.Method != http.MethodGet && r.Method != http.MethodHead {
		h.Set("Allow", "GET, HEAD")
		w.WriteHeader(http.StatusMethodNotAllowed)
		return
	}
	h.Set("Content-Type", "text/html; charset=utf-8")
	h.Set("Cache-Control", "no-store")
	h.Set("X-Frame-Options", "DENY")
	h.Set("X-Content-Type-Options", "nosniff")
	h.Set("Referrer-Policy", "no-referrer")
	h.Set("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; img-src 'self'; frame-ancestors 'none'; form-action 'none'; base-uri 'none'")
	if a.publicBase == "" {
		w.WriteHeader(http.StatusServiceUnavailable)
		return
	}
	if r.Method == http.MethodHead {
		return
	}
	_, _ = io.WriteString(w, consentHeadPrefix+"ko"+consentHeadMid+"똑똑이 추가하기"+consentHeadStyle+consentBrandMark+
		`<h1>듀엣에 똑똑이를<br>추가할까요?</h1></div>
<p>버튼을 누르면 이름과 주소가 채워진 창이 열려요. 거기서 <strong>추가</strong>와 <strong>연결</strong>을 차례로 누르세요.</p>
<p class="link"><a href="`+esc(claudeAddLink(a.publicBase))+`">추가 창 열기</a></p>
<dl><dt>창이 안 열리면 ‘커스텀 커넥터 추가’에 직접 넣으세요</dt><dd>이름: `+esc(serverTitle)+`</dd><dd>`+esc(a.publicBase)+`/mcp</dd></dl>
</main></body></html>`)
}
