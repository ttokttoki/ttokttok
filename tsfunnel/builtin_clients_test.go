package main

import (
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
)

func museAuthorize(t *testing.T, a *App, id, redirect string) (int, string) {
	t.Helper()
	q := url.Values{"response_type": {"code"}, "client_id": {id}, "redirect_uri": {redirect},
		"code_challenge": {strings.Repeat("a", 43)}, "code_challenge_method": {"S256"}, "state": {"s"}}
	r := httptest.NewRequest(http.MethodGet, "/oauth/authorize?"+q.Encode(), nil)
	r.Header.Set("Accept-Language", "ko")
	w := httptest.NewRecorder()
	a.handleAuthorize(w, r)
	body, _ := io.ReadAll(w.Result().Body)
	return w.Code, string(body)
}

func TestBuiltinNamesOpenTheConsentPage(t *testing.T) {
	const callback = "https://agent.meta.ai/api/hatch/oauth/callback"
	for _, id := range []string{"muse", "Muse", "muse "} {
		a, _, _ := newTestApp(t)
		if status, body := museAuthorize(t, a, id, callback); status != http.StatusOK || !strings.Contains(body, "pairing_code") {
			t.Errorf("%q: status %d, want the consent page", id, status)
		}
		if len(a.state.Tokens) != 0 || len(a.authCodes) != 0 {
			t.Errorf("%q: something was issued without the pairing code", id)
		}
	}
	a, _, _ := newTestApp(t)
	for _, bad := range []string{"https://evil.example/cb", "https://meta.ai.evil.example/cb", "https://notmeta.ai/cb",
		"http://agent.meta.ai/cb", "https://x@agent.meta.ai/cb", "https://agent.meta.ai:8443/cb", ""} {
		if status, _ := museAuthorize(t, a, "muse", bad); status != http.StatusBadRequest {
			t.Errorf("redirect %q: status %d, want 400", bad, status)
		}
	}
	if status, _ := museAuthorize(t, a, "someone", callback); status != http.StatusBadRequest {
		t.Errorf("another name: status %d, want 400", status)
	}
	if len(a.state.Clients) != 0 {
		t.Errorf("refused requests left %d clients", len(a.state.Clients))
	}
}

func TestBuiltinClientsConnectWithoutRegistering(t *testing.T) {
	const callback = "https://agent.meta.ai/api/hatch/oauth/callback"
	a, _, srv := newTestApp(t)
	form := authorizeForm("Muse", testCode)
	form.Set("redirect_uri", callback)
	resp, _ := postAuthorize(t, srv, form)
	loc, err := url.Parse(resp.Header.Get("Location"))
	if err != nil || resp.StatusCode != http.StatusFound || !strings.HasPrefix(loc.String(), callback+"?") {
		t.Fatalf("Muse: status %d, Location %q", resp.StatusCode, loc)
	}
	status, out := exchange(t, srv, url.Values{"grant_type": {"authorization_code"}, "code": {loc.Query().Get("code")},
		"code_verifier": {testVerifier}, "client_id": {"Muse"}, "redirect_uri": {callback}})
	token, _ := out["access_token"].(string)
	if status != http.StatusOK || mcpStatus(t, srv, token) != http.StatusOK {
		t.Fatalf("Muse: token status %d", status)
	}
	a.revokeAll()
	if mcpStatus(t, srv, token) != http.StatusUnauthorized {
		t.Fatal("a revoked built-in client still gets in")
	}
}

func TestBuiltinClientsUseTheDeviceFlow(t *testing.T) {
	for _, id := range []string{"pickle", "dots", "muse"} {
		_, clock, srv := newTestApp(t)
		poll, form := deviceRequest(t, srv, url.Values{"client_id": {id}}, 200)
		clock.t = clock.t.Add(deviceInterval)
		deviceError(t, srv, poll, "authorization_pending")
		form.Set("pairing_code", testCode)
		form.Set("scope", "default")
		verifyDevice(t, srv, form, true, 200)
		clock.t = clock.t.Add(2 * deviceInterval)
		status, out := exchange(t, srv, poll)
		if token, _ := out["access_token"].(string); status != 200 || mcpStatus(t, srv, token) != 200 {
			t.Fatalf("%s: token status %d", id, status)
		}
	}
	_, _, srv := newTestApp(t)
	deviceRequest(t, srv, url.Values{"client_id": {"someone"}}, 401)
	if status, _ := museAuthorize(t, func() *App { a, _, _ := newTestApp(t); return a }(), "pickle", "https://agent.meta.ai/cb"); status != 400 {
		t.Errorf("Pickle has no web address of its own: status %d, want 400", status)
	}
}

func TestPairingCodeInTheClientIDFieldIsExplained(t *testing.T) {
	a, _, _ := newTestApp(t)
	status, body := museAuthorize(t, a, "123456", "https://agent.meta.ai/api/hatch/oauth/callback")
	if status != http.StatusBadRequest || !strings.Contains(body, "muse 라고 적고") {
		t.Errorf("status %d, want 400 with the explanation", status)
	}
	if _, body = museAuthorize(t, a, "123456", "https://claude.ai/api/mcp/auth_callback"); strings.Contains(body, "muse") || !strings.Contains(body, "claude 라고 적고") {
		t.Error("Claude and Duet are told Muse's Client ID")
	}
}
