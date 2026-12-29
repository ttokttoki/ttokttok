package main

import (
	"bytes"
	"context"
	"crypto/hmac"
	"crypto/sha256"
	"crypto/tls"
	"encoding/base64"
	"encoding/json"
	"io"
	"log"
	"net"
	"net/http"
	"net/http/httptest"
	"net/netip"
	"os"
	"strings"
	"sync"
	"testing"
	"time"
)

const eventSecret = "whsec_MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDE="

// eventRig is an App with one agent paired through its own website, and that
// website's callback. The callback is on loopback, which the sender refuses,
// so the test stands in for DNS and the network, as hookRig does.
type eventRig struct {
	app    *App
	clock  *fakeClock
	ctl    *httptest.Server
	ctx    context.Context
	got    chan hookCall
	mu     sync.Mutex
	dials  []string
	verify int
	answer func(w http.ResponseWriter, r *http.Request, body map[string]any) bool
	waits  []time.Duration
	later  []func()
}

func newEventRig(t *testing.T) *eventRig {
	t.Helper()
	app, clock, _ := newTestApp(t)
	rig := &eventRig{app: app, clock: clock, ctl: newControlServer(t, app), got: make(chan hookCall, 64)}
	srv := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		raw, _ := io.ReadAll(r.Body)
		var body map[string]any
		_ = json.Unmarshal(raw, &body)
		rig.mu.Lock()
		if body["type"] == "verification" {
			rig.verify++
		}
		answer := rig.answer
		rig.mu.Unlock()
		if answer == nil || !answer(w, r, body) {
			_ = json.NewEncoder(w).Encode(map[string]any{"challenge": body["challenge"]})
		}
		if body["type"] != "verification" {
			rig.got <- hookCall{path: r.URL.RequestURI(), header: r.Header.Clone(), body: raw}
		}
	}))
	t.Cleanup(srv.Close)
	app.webhooks.resolve = func(_ context.Context, host string) ([]netip.Addr, error) {
		switch host {
		case "hooks.example":
			return []netip.Addr{netip.MustParseAddr("203.0.113.10")}, nil
		case "home.example":
			return []netip.Addr{netip.MustParseAddr("203.0.113.10"), netip.MustParseAddr("192.168.0.1")}, nil
		case "tailnet.example":
			return []netip.Addr{netip.MustParseAddr("100.64.0.7")}, nil
		}
		return nil, &net.DNSError{Err: "no such host", Name: host, IsNotFound: true}
	}
	app.webhooks.directDial = func(ctx context.Context, _, addr string) (net.Conn, error) {
		rig.mu.Lock()
		rig.dials = append(rig.dials, addr)
		rig.mu.Unlock()
		var d net.Dialer
		return d.DialContext(ctx, "tcp", srv.Listener.Addr().String())
	}
	tr := app.events.client.Transport.(*http.Transport)
	tr.TLSClientConfig = &tls.Config{InsecureSkipVerify: true} // the stand-in's own certificate
	tr.DisableKeepAlives = true
	app.events.after = func(d time.Duration, f func()) {
		rig.mu.Lock()
		rig.waits, rig.later = append(rig.waits, d), append(rig.later, f)
		rig.mu.Unlock()
	}
	rig.ctx = rig.pair("chatgpt", "https://chatgpt.com/connector/oauth/abc")
	return rig
}

func (r *eventRig) pair(id, redirect string) context.Context {
	r.app.mu.Lock()
	defer r.app.mu.Unlock()
	c := OAuthClient{ClientID: id, ClientName: "Name of " + id}
	if redirect != "" {
		c.RedirectURIs = []string{redirect}
	}
	r.app.state.Clients[id] = c
	r.app.state.Tokens["hash-"+id] = TokenRecord{ClientID: id, ExpiresAt: r.clock.now().Add(30 * 24 * time.Hour).UnixMilli()}
	return withCaller(context.Background(), rpcCaller{ClientID: id, TokenHash: "hash-" + id, AuthGen: r.app.authGen.Load()})
}

func subscribeParams(url string, more map[string]any) map[string]any {
	p := map[string]any{"name": eventMessage, "arguments": map[string]any{}, "cursor": nil,
		"delivery": map[string]any{"mode": "webhook", "url": url, "secret": eventSecret}}
	for k, v := range more {
		p[k] = v
	}
	return p
}

func (r *eventRig) call(ctx context.Context, method string, params map[string]any) map[string]any {
	return r.app.handleRPC(ctx, map[string]any{"jsonrpc": "2.0", "id": 7, "method": method, "params": params})
}

func (r *eventRig) subscribe(t *testing.T, more map[string]any) map[string]any {
	t.Helper()
	resp := r.call(r.ctx, "events/subscribe", subscribeParams("https://hooks.example/cb?token=hidden", more))
	res, ok := resp["result"].(map[string]any)
	if !ok {
		t.Fatalf("subscribe: %v", resp)
	}
	return res
}

func (r *eventRig) message(t *testing.T, pkg string) (int, map[string]any) {
	t.Helper()
	raw, _ := json.Marshal(map[string]any{"package": pkg, "app": "카카오톡", "title": "보낸 사람", "room": "모임",
		"text": "점심 먹었어?", "timestamp": r.clock.now().Unix(), "reply_key": "key~1"})
	return control(t, r.ctl, "secret", "POST", "/control/message", string(raw))
}

func (r *eventRig) wait(t *testing.T) hookCall {
	t.Helper()
	select {
	case c := <-r.got:
		return c
	case <-time.After(5 * time.Second):
		t.Fatal("the event was not delivered")
		return hookCall{}
	}
}

func (r *eventRig) none(t *testing.T) {
	t.Helper()
	select {
	case c := <-r.got:
		t.Fatalf("an event went out: %s", c.body)
	case <-time.After(150 * time.Millisecond):
	}
}

func errorCode(t *testing.T, resp map[string]any) int {
	t.Helper()
	e, ok := resp["error"].(map[string]any)
	if !ok {
		t.Fatalf("no error in %v", resp)
	}
	return e["code"].(int)
}

func TestEventsAreOffered(t *testing.T) {
	r := newEventRig(t)
	init := r.call(r.ctx, "initialize", nil)["result"].(map[string]any)
	if _, ok := init["capabilities"].(map[string]any)["events"]; !ok {
		t.Error("initialize does not offer events")
	}
	events := r.call(r.ctx, "events/list", nil)["result"].(map[string]any)["events"].([]map[string]any)
	if len(events) != 1 || events[0]["name"] != eventMessage {
		t.Fatalf("events: %v", events)
	}
	for _, field := range []string{"description", "delivery", "inputSchema", "payloadSchema"} {
		if events[0][field] == nil {
			t.Errorf("the event has no %s", field)
		}
	}
}

func TestEventReachesTheAgent(t *testing.T) {
	r := newEventRig(t)
	res := r.subscribe(t, nil)
	if res["cursor"] != nil || res["truncated"] != false {
		t.Errorf("result: %v", res)
	}
	if want := r.clock.now().Add(eventDefaultTTL).UTC().Format(time.RFC3339); res["refreshBefore"] != want {
		t.Errorf("refreshBefore %v, want %s", res["refreshBefore"], want)
	}
	if status, body := r.message(t, "com.kakao.talk"); status != http.StatusAccepted || body["queued"] != float64(1) {
		t.Fatalf("message: %d %v", status, body)
	}
	c := r.wait(t)
	var ev struct {
		EventID, Name, Timestamp string
		Data                     phoneMessage
	}
	if err := json.Unmarshal(c.body, &ev); err != nil {
		t.Fatal(err)
	}
	if ev.Name != eventMessage || ev.EventID == "" || ev.EventID != c.header.Get("webhook-id") ||
		ev.Data.Text != "점심 먹었어?" || ev.Data.ReplyKey != "key~1" || ev.Data.Room != "모임" {
		t.Errorf("event: %s", c.body)
	}
	if _, err := time.Parse(time.RFC3339, ev.Timestamp); err != nil {
		t.Errorf("timestamp: %v", err)
	}
	if c.header.Get("X-MCP-Subscription-Id") != res["id"] || c.path != "/cb?token=hidden" {
		t.Errorf("subscription %q at %q", c.header.Get("X-MCP-Subscription-Id"), c.path)
	}
	// The signature as the receiver works it out, from the published recipe.
	mac := hmac.New(sha256.New, []byte("01234567890123456789012345678901"))
	mac.Write([]byte(c.header.Get("webhook-id") + "." + c.header.Get("webhook-timestamp") + "." + string(c.body)))
	if want := "v1," + base64.StdEncoding.EncodeToString(mac.Sum(nil)); c.header.Get("webhook-signature") != want {
		t.Errorf("signature %q, want %q", c.header.Get("webhook-signature"), want)
	}
}

func TestEventFilterRenewalAndUnsubscribe(t *testing.T) {
	r := newEventRig(t)
	only := map[string]any{"arguments": map[string]any{"package": "com.kakao.talk"}}
	first := r.subscribe(t, only)
	r.message(t, "com.other.chat")
	r.none(t)

	// The same wish again renews it: no second copy, no second question.
	r.clock.t = r.clock.t.Add(time.Hour)
	again := r.subscribe(t, map[string]any{"arguments": only["arguments"],
		"delivery": map[string]any{"mode": "webhook", "url": "https://hooks.example/cb?token=hidden",
			"secret": "whsec_" + base64.StdEncoding.EncodeToString(bytes.Repeat([]byte("n"), 32))}})
	if first["id"] != again["id"] || first["refreshBefore"] == again["refreshBefore"] || r.verify != 1 {
		t.Errorf("renewal: %v then %v, asked %d times", first, again, r.verify)
	}
	r.message(t, "com.kakao.talk")
	if n := len(strings.Fields(r.wait(t).header.Get("webhook-signature"))); n != 2 {
		t.Errorf("%d signatures right after a new secret, want both", n)
	}
	r.clock.t = r.clock.t.Add(eventOldSecretFor + time.Second)
	r.message(t, "com.kakao.talk")
	if n := len(strings.Fields(r.wait(t).header.Get("webhook-signature"))); n != 1 {
		t.Errorf("%d signatures later, want one", n)
	}
	r.none(t)

	bye := map[string]any{"name": eventMessage, "arguments": only["arguments"],
		"delivery": map[string]any{"mode": "webhook", "url": "https://hooks.example/cb?token=hidden"}}
	for range 2 {
		if res, ok := r.call(r.ctx, "events/unsubscribe", bye)["result"].(map[string]any); !ok || len(res) != 0 {
			t.Fatalf("unsubscribe: %v", res)
		}
	}
	r.message(t, "com.kakao.talk")
	r.none(t)
}

func TestEventSubscriptionLifetime(t *testing.T) {
	for _, c := range []struct {
		ttl  any
		want time.Duration
	}{{float64(1000), eventMinTTL}, {float64(3600000), time.Hour}, {json.Number("7200000"), 2 * time.Hour},
		{nil, eventMaxTTL}, {float64(1e18), eventMaxTTL}} {
		r := newEventRig(t)
		res := r.subscribe(t, map[string]any{"ttlMs": c.ttl})
		if want := r.clock.now().Add(c.want).UTC().Format(time.RFC3339); res["refreshBefore"] != want {
			t.Errorf("ttl %v: %v, want %s", c.ttl, res["refreshBefore"], want)
		}
		if c.want == time.Hour {
			r.clock.t = r.clock.t.Add(time.Hour)
			r.message(t, "com.kakao.talk")
			r.none(t)
		}
	}
}

func TestEventSubscribeRefusals(t *testing.T) {
	r := newEventRig(t)
	ok := "https://hooks.example/cb"
	hook := func(url, secret string) map[string]any {
		return map[string]any{"delivery": map[string]any{"mode": "webhook", "url": url, "secret": secret}}
	}
	for name, c := range map[string]struct {
		more map[string]any
		code int
	}{
		"unknown event":    {map[string]any{"name": "screen.changed"}, rpcEventNotFound},
		"unknown filter":   {map[string]any{"arguments": map[string]any{"room": "x"}}, rpcInvalidParams},
		"polling":          {map[string]any{"delivery": map[string]any{"mode": "poll"}}, rpcInvalidParams},
		"no delivery":      {map[string]any{"delivery": nil}, rpcInvalidParams},
		"plain http":       {hook("http://hooks.example/cb", eventSecret), rpcInvalidParams},
		"credentials":      {hook("https://a:b@hooks.example/cb", eventSecret), rpcInvalidParams},
		"fragment":         {hook(ok+"#x", eventSecret), rpcInvalidParams},
		"this phone":       {hook("https://127.0.0.1/cb", eventSecret), rpcInvalidParams},
		"home network":     {hook("https://192.168.0.1/cb", eventSecret), rpcInvalidParams},
		"nat64 to home":    {hook("https://[64:ff9b::c0a8:1]/cb", eventSecret), rpcInvalidParams},
		"bare name":        {hook("https://my-mac/cb", eventSecret), rpcInvalidParams},
		"short secret":     {hook(ok, "whsec_c2hvcnQ="), rpcInvalidParams},
		"no prefix":        {hook(ok, strings.TrimPrefix(eventSecret, "whsec_")), rpcInvalidParams},
		"negative ttl":     {map[string]any{"ttlMs": float64(-1)}, rpcInvalidParams},
		"resolves to home": {hook("https://home.example/cb", eventSecret), rpcCallbackError},
		"resolves to tail": {hook("https://tailnet.example/cb", eventSecret), rpcCallbackError},
		"no such host":     {hook("https://gone.example/cb", eventSecret), rpcCallbackError},
	} {
		if got := errorCode(t, r.call(r.ctx, "events/subscribe", subscribeParams(ok, c.more))); got != c.code {
			t.Errorf("%s: code %d, want %d", name, got, c.code)
		}
	}
	if len(r.dials) != 0 {
		t.Errorf("dialed %v", r.dials)
	}
	// An agent that runs on a computer, and no agent at all.
	local := r.pair("local", "http://localhost:1234/cb")
	device := r.pair("device", "")
	for _, ctx := range []context.Context{local, device, context.Background()} {
		if got := errorCode(t, r.call(ctx, "events/subscribe", subscribeParams(ok, nil))); got != rpcEventForbidden {
			t.Errorf("code %d, want %d", got, rpcEventForbidden)
		}
	}
	if n := len(r.app.state.EventSubscriptions); n != 0 {
		t.Errorf("%d subscriptions were stored", n)
	}
}

func TestEventCallbackHasToAnswer(t *testing.T) {
	r := newEventRig(t)
	reason := ""
	for _, c := range []struct {
		status int
		body   string
		want   string
	}{{200, `{"challenge":"something else"}`, "challenge_failed"}, {200, "hello", "challenge_failed"},
		{404, `{}`, "http_error"}, {302, `{}`, "http_error"}} {
		r.answer = func(w http.ResponseWriter, _ *http.Request, _ map[string]any) bool {
			w.Header().Set("Location", "https://hooks.example/other")
			w.WriteHeader(c.status)
			_, _ = io.WriteString(w, c.body)
			return true
		}
		resp := r.call(r.ctx, "events/subscribe", subscribeParams("https://hooks.example/cb", nil))
		if errorCode(t, resp) != rpcCallbackError {
			t.Fatalf("answer %v", resp)
		}
		reason = resp["error"].(map[string]any)["data"].(map[string]any)["reason"].(string)
		if reason != c.want {
			t.Errorf("reason %q, want %q", reason, c.want)
		}
	}
	// Revoked while the callback was being asked.
	r.answer = func(http.ResponseWriter, *http.Request, map[string]any) bool {
		_, _, _ = r.app.revokeClient("chatgpt")
		return false
	}
	if got := errorCode(t, r.call(r.ctx, "events/subscribe", subscribeParams("https://hooks.example/cb", nil))); got != rpcEventForbidden {
		t.Errorf("code %d after a revoke, want %d", got, rpcEventForbidden)
	}
	if n := len(r.app.state.EventSubscriptions); n != 0 {
		t.Errorf("%d subscriptions were stored", n)
	}
}

func TestEventsStopWithAccess(t *testing.T) {
	for name, stop := range map[string]func(r *eventRig){
		"revoke":     func(r *eventRig) { _, _, _ = r.app.revokeClient("chatgpt") },
		"revoke all": func(r *eventRig) { _, _, _ = r.app.revokeAll() },
		"no token left": func(r *eventRig) {
			r.app.mu.Lock()
			clear(r.app.state.Tokens)
			r.app.mu.Unlock()
		},
	} {
		r := newEventRig(t)
		r.subscribe(t, nil)
		stop(r)
		if _, body := r.message(t, "com.kakao.talk"); body["queued"] != float64(0) {
			t.Errorf("%s: %v", name, body)
		}
		r.none(t)
		r.app.mu.Lock()
		if n := len(r.app.state.EventSubscriptions); n != 0 {
			t.Errorf("%s: %d subscriptions left", name, n)
		}
		r.app.mu.Unlock()
	}
	r := newEventRig(t)
	r.subscribe(t, nil)
	r.app.setPaused(true)
	if status, _ := r.message(t, "com.kakao.talk"); status != http.StatusConflict {
		t.Errorf("paused: status %d", status)
	}
	r.none(t)
}

func TestEventRetries(t *testing.T) {
	r := newEventRig(t)
	r.subscribe(t, nil)
	status := http.StatusServiceUnavailable
	r.answer = func(w http.ResponseWriter, _ *http.Request, _ map[string]any) bool {
		w.WriteHeader(status)
		return true
	}
	// again runs the retry that is due, once the failed attempt has asked for it.
	again := func(n int) {
		t.Helper()
		for range 200 {
			r.mu.Lock()
			if len(r.later) == n {
				f := r.later[n-1]
				r.mu.Unlock()
				f()
				return
			}
			r.mu.Unlock()
			time.Sleep(5 * time.Millisecond)
		}
		t.Fatalf("no retry number %d", n)
	}
	r.message(t, "com.kakao.talk")
	first := r.wait(t)
	r.clock.t = r.clock.t.Add(2 * time.Second)
	again(1)
	second := r.wait(t)
	if first.header.Get("webhook-id") != second.header.Get("webhook-id") ||
		first.header.Get("webhook-timestamp") == second.header.Get("webhook-timestamp") || !bytes.Equal(first.body, second.body) {
		t.Error("a retry must be the same event, signed anew")
	}
	again(2)
	r.wait(t)
	again(3)
	r.wait(t)
	time.Sleep(50 * time.Millisecond)
	r.mu.Lock()
	if len(r.waits) != len(eventRetryAfter) {
		t.Errorf("waits %v", r.waits)
	}
	r.later, r.waits = nil, nil
	status = http.StatusBadRequest
	r.mu.Unlock()
	r.message(t, "com.kakao.talk")
	r.wait(t)
	r.mu.Lock()
	status = http.StatusGone
	r.mu.Unlock()
	r.message(t, "com.kakao.talk")
	r.wait(t)
	time.Sleep(100 * time.Millisecond)
	r.mu.Lock()
	defer r.mu.Unlock()
	r.app.mu.Lock()
	defer r.app.mu.Unlock()
	if len(r.waits) != 0 || len(r.app.state.EventSubscriptions) != 0 {
		t.Errorf("waits %v, %d subscriptions after 410", r.waits, len(r.app.state.EventSubscriptions))
	}
}

func TestEventSubscriptionsSurviveARestartAndStayPrivate(t *testing.T) {
	var logged bytes.Buffer
	log.SetOutput(&logged)
	defer log.SetOutput(os.Stderr)
	r := newEventRig(t)
	r.subscribe(t, nil)
	r.message(t, "com.kakao.talk")
	r.wait(t)
	time.Sleep(50 * time.Millisecond)

	_, st := control(t, r.ctl, "secret", "GET", "/control/status", "")
	raw, _ := json.Marshal(st)
	if names, _ := st["event_agents"].([]any); len(names) != 1 || names[0] != "Name of chatgpt" {
		t.Errorf("event_agents: %v", st["event_agents"])
	}
	for _, private := range []string{"token=hidden", eventSecret, "점심", "보낸 사람", "모임"} {
		if strings.Contains(string(raw), private) || strings.Contains(logged.String(), private) {
			t.Errorf("%q shows in the status or the log", private)
		}
	}

	r.app.mu.Lock()
	r.app.state.EventSubscriptions = nil
	r.app.readStateLocked()
	r.app.mu.Unlock()
	if len(r.app.state.EventSubscriptions) != 1 || r.app.state.EventSubscriptions[0].Secret != eventSecret {
		t.Error("the subscription was not in the state file")
	}
}

func TestPublicIP(t *testing.T) {
	for addr, want := range map[string]bool{
		"203.0.113.10": true, "2606:4700::1111": true, "64:ff9b::cb00:710a": true,
		"127.0.0.1": false, "::1": false, "10.0.0.1": false, "192.168.1.1": false, "172.16.0.1": false,
		"169.254.1.1": false, "fe80::1": false, "fd7a:115c:a1e0::1": false, "fc00::1": false, "100.64.0.7": false,
		"0.0.0.0": false, "224.0.0.1": false, "255.255.255.255": false, "::ffff:192.168.1.1": false, "64:ff9b::7f00:1": false,
	} {
		if got := publicIP(netip.MustParseAddr(addr)); got != want {
			t.Errorf("publicIP(%s) = %v", addr, got)
		}
	}
}
