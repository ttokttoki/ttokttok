package main

import (
	"log"
	"net/url"
	"slices"
	"strings"
)

// builtinClient is an agent the app offers by name. Its name is its Client ID,
// so nobody has to register first: some connector forms (Muse on Android) do
// not go on without a Client ID, and agents without such a form save a step.
type builtinClient struct {
	name string
	// hosts are where the agent's own sign-in answers, subdomains included.
	hosts []string
}

var builtinClients = map[string]builtinClient{
	"muse":    {"Muse", []string{"meta.ai"}}, // agent.meta.ai/api/hatch/oauth/callback
	"pickle":  {"Pickle", nil},
	"dots":    {"Dots", nil},
	"claude":  {"Claude", []string{"claude.ai", "claude.com"}},
	"duet":    {"Duet", []string{"claude.ai", "claude.com"}},
	"chatgpt": {"ChatGPT", []string{"chatgpt.com"}},
}

const maxBuiltinID = 10

func (b builtinClient) returnsTo(raw string) bool {
	u, err := url.Parse(raw)
	if err != nil || u.Scheme != "https" || u.User != nil || u.Port() != "" || u.Fragment != "" {
		return false
	}
	host := strings.ToLower(u.Hostname())
	return slices.ContainsFunc(b.hosts, func(h string) bool { return host == h || strings.HasSuffix(host, "."+h) })
}

// builtinIDFor names the Client ID for the agent whose address raw is, or "".
func builtinIDFor(raw string) string {
	for _, id := range []string{"muse", "claude", "chatgpt"} {
		if builtinClients[id].returnsTo(raw) {
			return id
		}
	}
	return ""
}

// addBuiltinLocked does for a built-in client what /oauth/register does for
// others: a public client that gets nothing until the owner enters the pairing
// code. With a redirect, that has to be the agent's own HTTPS host; without
// one, the client is for the device flow only. Any other request changes nothing.
// A phone keyboard may write the name as "Muse ".
func (a *App) addBuiltinLocked(id, redirectURI string) {
	if len(id) > maxBuiltinID || a.stateReadOnly {
		return
	}
	b, ok := builtinClients[strings.ToLower(strings.TrimSpace(id))]
	if !ok || redirectURI != "" && !b.returnsTo(redirectURI) {
		return
	}
	c, known := a.state.Clients[id]
	if known && (redirectURI == "" || redirectAllowed(c, redirectURI)) {
		return
	}
	if !known {
		c = OAuthClient{
			ClientID:                id,
			ClientName:              b.name,
			RedirectURIs:            []string{},
			GrantTypes:              []string{"authorization_code", "refresh_token", deviceGrantType},
			ResponseTypes:           []string{"code"},
			TokenEndpointAuthMethod: "none",
			CreatedAt:               a.now().Unix(),
		}
	}
	if redirectURI != "" {
		// The newest one only: an agent has one address at a time.
		c.RedirectURIs = []string{redirectURI}
	}
	a.state.Clients[id] = c
	a.pruneUnlinkedLocked(id)
	if err := a.saveStateLocked(); err != nil {
		log.Printf("[OAuth] Added a built-in client but could not persist state: %v", err)
	}
}
