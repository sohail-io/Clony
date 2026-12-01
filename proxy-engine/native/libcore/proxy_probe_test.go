package libcore

import (
	"context"
	"errors"
	"net/http"
	"net/http/httptest"
	"sync/atomic"
	"testing"
	"time"
)

func TestProbeRejectsMissingProfile(t *testing.T) {
	if _, err := ProbeProxy(nil, "https://ip4.ip8.com/"); err == nil {
		t.Fatal("missing profile permitted direct lookup")
	}
	if _, err := ProbeProxy(&BoxInstance{}, "https://ip4.ip8.com/"); err == nil {
		t.Fatal("empty profile permitted direct lookup")
	}
}

func TestIP8CountryMatchesExitInSameResponse(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			t.Error("ip8 homepage requires POST")
		}
		w.Write([]byte(`{"retcode":200,"ip":["203.0.113.21"],"data":{"203.0.113.21":{"geoip":{"country":"United States"}},"203.0.113.99":{"geoip":{"country":"Canada"}}}}`))
	}))
	defer server.Close()
	result, ok := probeCountryUsingClient(context.Background(), server.Client(), server.URL)
	if !ok || result.IP != "203.0.113.21" || result.Country != "United States" || result.Status != "working" {
		t.Fatalf("incorrect country association: %+v", result)
	}
}

func TestIP8CountryRequiresValidExitAndAllowsMissingCountry(t *testing.T) {
	for _, entry := range []struct {
		payload string
		valid   bool
	}{
		{`{"retcode":200,"ip":["2001:db8::25"],"data":{}}`, true},
		{`{"retcode":200,"ip":["not-an-ip"],"data":{}}`, false},
		{`{"retcode":-50,"ip":["203.0.113.21"]}`, false},
		{`<html>203.0.113.21</html>`, false},
	} {
		server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { w.Write([]byte(entry.payload)) }))
		_, ok := probeCountryUsingClient(context.Background(), server.Client(), server.URL)
		server.Close()
		if ok != entry.valid {
			t.Fatalf("bad response validation for %s", entry.payload)
		}
	}
}

func TestProbeSlowHeadersSingleRequest(t *testing.T) {
	var requests atomic.Int32
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		requests.Add(1)
		time.Sleep(4100 * time.Millisecond) // Above the old hard-coded 3-second header deadline.
		w.Write([]byte("203.0.113.21\n"))
	}))
	defer server.Close()
	client := &http.Client{Transport: &http.Transport{ResponseHeaderTimeout: 3 * time.Second}}
	configureProbeClient(client)
	defer client.CloseIdleConnections()
	result := probeUsingClient(context.Background(), client, []string{server.URL}, nil)
	if result.Status != "working" || result.IP != "203.0.113.21" {
		t.Fatalf("slow usable proxy misclassified: %+v", result)
	}
	if requests.Load() != 1 {
		t.Fatal("connectivity test sent duplicate requests")
	}
	if result.Latency < 4000 {
		t.Fatal("delay not included in measured request")
	}
}

func TestProbeStatusClassification(t *testing.T) {
	for _, message := range []string{"context deadline exceeded", "i/o timeout", "connection reset by peer", "tls: certificate verify failed", "no such host"} {
		if classifyProbeError(errors.New(message)) != "unverified" {
			t.Fatalf("unproven failure marked dead: %s", message)
		}
	}
	for _, message := range []string{"connect: connection refused", "SOCKS authentication failed"} {
		if classifyProbeError(errors.New(message)) != "failed" {
			t.Fatal("explicit rejection lost")
		}
	}
}

func TestIP8LookupIsOptionalAndUsesAlternate(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/blocked" {
			w.WriteHeader(403)
			w.Write([]byte("<html>Blocked 192.0.2.10</html>"))
			return
		}
		w.Write([]byte("2001:db8::25"))
	}))
	defer server.Close()
	client := server.Client()
	configureProbeClient(client)
	result := probeUsingClient(context.Background(), client, []string{server.URL + "/blocked"}, nil)
	if result.Status != "working" || result.IP != "" {
		t.Fatal("lookup-only block marked healthy proxy dead or extracted HTML IP")
	}
	result = probeUsingClient(context.Background(), client, []string{server.URL + "/blocked", server.URL + "/ip"}, nil)
	if result.Status != "working" || result.IP != "2001:db8::25" {
		t.Fatal("alternate ip8 address not used")
	}
}

func TestSingleURLProbeDoesNotRepeatGET(t *testing.T) {
	var requests atomic.Int32
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { requests.Add(1); w.WriteHeader(204) }))
	defer server.Close()
	if _, err := singleURLTest(server.Client(), server.URL, 5000); err != nil {
		t.Fatal(err)
	}
	if requests.Load() != 1 {
		t.Fatal("single-proxy test still sends two requests")
	}
}
