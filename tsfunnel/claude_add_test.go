package main

import (
	"html"
	"net/http"
	"net/http/httptest"
	"net/url"
	"regexp"
	"strings"
	"testing"
)

func TestClaudeAddPageCarriesTheWholeLink(t *testing.T) {
	app, _, _ := newTestApp(t)
	app.publicBase = "https://phone.example.ts.net"
	get := func(method, path string) *httptest.ResponseRecorder {
		rec := httptest.NewRecorder()
		app.ServeHTTP(rec, httptest.NewRequest(method, path, nil))
		return rec
	}
	rec := get("GET", "/duet?connectorUrl=https://evil.example")
	body := rec.Body.String()
	if rec.Code != 200 || rec.Header().Get("Cache-Control") != "no-store" || strings.Contains(body, "evil") {
		t.Fatalf("got %d %v %s", rec.Code, rec.Header(), body)
	}
	m := regexp.MustCompile(`<a href="([^"]+)"`).FindStringSubmatch(body)
	if m == nil {
		t.Fatal("no link")
	}
	u, err := url.Parse(html.UnescapeString(m[1]))
	if err != nil || u.Scheme != "https" || u.Host != "claude.ai" || u.Path != "/customize/connectors" {
		t.Fatalf("link %q: %v", m[1], err)
	}
	q := u.Query()
	if q.Get("modal") != "add-custom-connector" || q.Get("connectorName") != "똑똑이" || q.Get("connectorUrl") != "https://phone.example.ts.net/mcp" || len(q) != 3 {
		t.Errorf("query %v", q)
	}
	if rec := get("HEAD", "/duet"); rec.Code != 200 || rec.Body.Len() != 0 {
		t.Errorf("HEAD: %d, %d bytes", rec.Code, rec.Body.Len())
	}
	if rec := get("POST", "/duet"); rec.Code != http.StatusMethodNotAllowed {
		t.Errorf("POST: %d", rec.Code)
	}
	app.publicBase = ""
	if rec := get("GET", "/duet"); rec.Code != http.StatusServiceUnavailable {
		t.Errorf("without an address: %d", rec.Code)
	}
}
