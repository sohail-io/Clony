package libcore

import (
	"context"
	"encoding/json"
	"errors"
	"github.com/matsuridayo/libneko/speedtest"
	"github.com/sagernet/sing-box/boxapi"
	"io"
	"libcore/device"
	"net"
	"net/http"
	"strings"
	"time"
)

var ip8Endpoints = []string{"https://ip4.ip8.com/", "https://ip4-2.ip8.com/", "https://ip6.ip8.com/"}

type proxyProbeResult struct {
	Status  string `json:"status"`
	IP      string `json:"ip"`
	Country string `json:"country"`
	Latency int64  `json:"latency"`
	Error   string `json:"error"`
}

func configureProbeClient(client *http.Client) {
	if transport, ok := client.Transport.(*http.Transport); ok {
		transport.TLSHandshakeTimeout = 20 * time.Second
		transport.ResponseHeaderTimeout = 20 * time.Second
	}
	client.CheckRedirect = func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }
}

func singleURLTest(client *http.Client, link string, timeout int32) (int32, error) {
	configureProbeClient(client)
	if timeout < 20000 {
		timeout = 20000
	}
	return speedtest.UrlTest(client, link, timeout, speedtest.UrlTestStandard_FisrtHandshake)
}

// Both the IP and connectivity evidence must use the supplied profile's outbound.
// Reject missing instances before creating a client; never fall back to direct.
func ProbeProxy(instance *BoxInstance, fallbackURL string) (payload string, err error) {
	defer device.DeferPanicToError("ProbeProxy", func(failure error) { err = failure })
	if instance == nil || instance.Box == nil {
		return "", errors.New("a profile-bound proxy instance is required")
	}
	parent := instance.probeContext
	if parent == nil {
		parent = context.Background()
	}
	ctx, cancel := context.WithTimeout(parent, 45*time.Second)
	defer cancel()
	client := boxapi.CreateProxyHttpClient(instance.Box, nil)
	defer client.CloseIdleConnections()
	configureProbeClient(client)
	result, ok := probeCountryUsingClient(ctx, client, "https://api2.ip8.com/ip/info")
	if !ok {
		result = probeUsingClient(ctx, client, ip8Endpoints, []string{fallbackURL})
	}
	encoded, err := json.Marshal(result)
	return string(encoded), err
}

// The public ip8 homepage gets the exit IP and its country in the same response.
// Keep these together: a second self-lookup can have a different IP on rotating proxies.
func probeCountryUsingClient(ctx context.Context, client *http.Client, endpoint string) (proxyProbeResult, bool) {
	requestCtx, cancel := context.WithTimeout(ctx, 15*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(requestCtx, http.MethodPost, endpoint, nil)
	if err != nil {
		return proxyProbeResult{}, false
	}
	req.Header.Set("User-Agent", "NekoBox-Proxy-Check/1.0")
	req.Header.Set("Origin", "https://ip8.com")
	start := time.Now()
	response, err := client.Do(req)
	if err != nil {
		return proxyProbeResult{}, false
	}
	defer response.Body.Close()
	if response.StatusCode != http.StatusOK {
		return proxyProbeResult{}, false
	}
	var info struct {
		Retcode int      `json:"retcode"`
		IP      []string `json:"ip"`
		Data    map[string]struct {
			GeoIP struct {
				Country string `json:"country"`
			} `json:"geoip"`
		} `json:"data"`
	}
	body, err := io.ReadAll(io.LimitReader(response.Body, 131073))
	if err != nil || len(body) > 131072 || json.Unmarshal(body, &info) != nil || info.Retcode != 200 {
		return proxyProbeResult{}, false
	}
	for _, address := range info.IP {
		if ip := net.ParseIP(address); ip != nil {
			country := strings.TrimSpace(info.Data[address].GeoIP.Country)
			if len(country) > 120 || strings.ContainsAny(country, "\r\n\t") {
				country = ""
			}
			return proxyProbeResult{Status: "working", IP: ip.String(), Country: country, Latency: time.Since(start).Milliseconds()}, true
		}
	}
	return proxyProbeResult{}, false
}

func probeUsingClient(ctx context.Context, client *http.Client, ipURLs, fallbackURLs []string) proxyProbeResult {
	var lastError error
	var verified *proxyProbeResult
	for pass, urls := range [][]string{ipURLs, fallbackURLs} {
		for _, link := range urls {
			if link == "" {
				continue
			}
			limit := 20 * time.Second
			if verified != nil {
				limit = 5 * time.Second
			}
			requestCtx, cancel := context.WithTimeout(ctx, limit)
			req, err := http.NewRequestWithContext(requestCtx, http.MethodGet, link, nil)
			if err != nil {
				cancel()
				lastError = err
				continue
			}
			req.Header.Set("User-Agent", "NekoBox-Proxy-Check/1.0")
			start := time.Now()
			response, err := client.Do(req)
			if err != nil {
				cancel()
				lastError = err
				if ctx.Err() != nil {
					break
				}
				continue
			}
			latency := time.Since(start).Milliseconds()
			body, readError := io.ReadAll(io.LimitReader(response.Body, 513))
			response.Body.Close()
			cancel()
			// A genuine HTTP response through the proxy is positive connectivity
			// evidence even if ip8 blocks the lookup. Never mine HTML for an IP.
			result := proxyProbeResult{Status: "working", Latency: latency}
			if pass == 0 && response.StatusCode == http.StatusOK && readError == nil && len(body) <= 512 {
				if ip := net.ParseIP(strings.TrimSpace(string(body))); ip != nil {
					result.IP = ip.String()
				}
			}
			if result.IP != "" || pass != 0 {
				return result
			}
			if verified == nil {
				verified = &result
			}
		}
		if verified != nil {
			return *verified
		}
		if ctx.Err() != nil {
			break
		}
	}
	message := "No test endpoint responded"
	if lastError != nil {
		message = lastError.Error()
	}
	return proxyProbeResult{Status: classifyProbeError(lastError), Error: message}
}

func classifyProbeError(err error) string {
	if err == nil {
		return "unverified"
	}
	message := strings.ToLower(err.Error())
	// Timeouts, resets, TLS problems and unavailable destinations do not prove
	// that a proxy is unusable. Reserve Failed for explicit rejection evidence.
	for _, hard := range []string{"connection refused", "authentication failed", "authentication rejected", "auth failure", "invalid username", "invalid password", "no acceptable authentication"} {
		if strings.Contains(message, hard) {
			return "failed"
		}
	}
	return "unverified"
}
