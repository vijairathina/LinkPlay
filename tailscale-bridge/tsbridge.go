package tsbridge

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"os"
	"strconv"
	"strings"
	"sync"
	"time"

	"tailscale.com/net/netmon"
	"tailscale.com/tsnet"
)

type StatusPayload struct {
	State   string `json:"state"`
	AuthURL string `json:"authUrl"`
	SelfIP  string `json:"selfIp"`
	SelfDNS string `json:"selfDns"`
	Error   string `json:"error"`
}

var (
	mu           sync.Mutex
	server       *tsnet.Server
	cancelFunc   context.CancelFunc
	status       = StatusPayload{State: "Disconnected"}
	forwarders   []net.Listener
	reverseLn    net.Listener
	cachedIfaces []netmon.Interface
)

type androidIfaceDTO struct {
	Name      string   `json:"name"`
	Index     int      `json:"index"`
	MTU       int      `json:"mtu"`
	Up        bool     `json:"up"`
	Loopback  bool     `json:"loopback"`
	Multicast bool     `json:"multicast"`
	Addrs     []string `json:"addrs"`
}

func init() {
	netmon.RegisterInterfaceGetter(func() ([]netmon.Interface, error) {
		mu.Lock()
		cached := cachedIfaces
		mu.Unlock()
		if len(cached) > 0 {
			return cached, nil
		}
		ifs, err := net.Interfaces()
		if err == nil && len(ifs) > 0 {
			ret := make([]netmon.Interface, len(ifs))
			for i := range ifs {
				c := ifs[i]
				ret[i] = netmon.Interface{Interface: &c}
			}
			return ret, nil
		}
		// Fallback when Android 11+ SELinux denies NETLINK_ROUTE (RTM_GETLINK)
		_, loNet, _ := net.ParseCIDR("127.0.0.1/8")
		return []netmon.Interface{
			{
				Interface: &net.Interface{
					Index: 1,
					MTU:   65536,
					Name:  "lo",
					Flags: net.FlagUp | net.FlagLoopback,
				},
				AltAddrs: []net.Addr{loNet},
			},
		}, nil
	})
}

func SetInterfacesJSON(jsonStr string) {
	var items []androidIfaceDTO
	if err := json.Unmarshal([]byte(jsonStr), &items); err != nil {
		return
	}
	var out []netmon.Interface
	var defaultIf string
	for i, it := range items {
		idx := it.Index
		if idx <= 0 {
			idx = i + 1
		}
		mtu := it.MTU
		if mtu <= 0 {
			mtu = 1500
		}
		var flags net.Flags
		if it.Up {
			flags |= net.FlagUp
		}
		if it.Loopback {
			flags |= net.FlagLoopback
		}
		if it.Multicast {
			flags |= net.FlagMulticast
		}
		var addrs []net.Addr
		for _, a := range it.Addrs {
			ip, ipNet, err := net.ParseCIDR(a)
			if err == nil && ipNet != nil {
				ipNet.IP = ip
				addrs = append(addrs, ipNet)
			}
		}
		if defaultIf == "" && it.Up && !it.Loopback && len(addrs) > 0 {
			defaultIf = it.Name
		}
		out = append(out, netmon.Interface{
			Interface: &net.Interface{
				Index: idx,
				MTU:   mtu,
				Name:  it.Name,
				Flags: flags,
			},
			AltAddrs: addrs,
		})
	}
	if len(out) > 0 {
		mu.Lock()
		cachedIfaces = out
		mu.Unlock()
		if defaultIf != "" {
			netmon.UpdateLastKnownDefaultRouteInterface(defaultIf)
		}
	}
}

func setStatus(fn func(*StatusPayload)) {
	mu.Lock()
	defer mu.Unlock()
	fn(&status)
}

func Start(stateDir string, hostname string, authKey string) error {
	Stop()

	if strings.TrimSpace(hostname) == "" {
		hostname = "linkplay-tv"
	}
	if err := os.MkdirAll(stateDir, 0700); err != nil {
		setStatus(func(s *StatusPayload) {
			s.State = "Error"
			s.Error = err.Error()
		})
		return err
	}

	// Android does not set HOME / XDG_* / TMPDIR; logpolicy.LogsDir panics without them.
	_ = os.Setenv("HOME", stateDir)
	_ = os.Setenv("XDG_CONFIG_HOME", stateDir)
	_ = os.Setenv("XDG_STATE_HOME", stateDir)
	_ = os.Setenv("XDG_CACHE_HOME", stateDir)
	_ = os.Setenv("TMPDIR", stateDir)

	ctx, cancel := context.WithCancel(context.Background())
	srv := &tsnet.Server{
		Dir:      stateDir,
		Hostname: hostname,
		AuthKey:  strings.TrimSpace(authKey),
		Logf:     func(format string, args ...any) {},
		UserLogf: func(format string, args ...any) {},
	}

	mu.Lock()
	server = srv
	cancelFunc = cancel
	status = StatusPayload{State: "Starting"}
	mu.Unlock()

	var startErr error
	func() {
		defer func() {
			if r := recover(); r != nil {
				startErr = fmt.Errorf("tailscale panic: %v", r)
			}
		}()
		startErr = srv.Start()
	}()
	if startErr != nil {
		setStatus(func(s *StatusPayload) {
			s.State = "Error"
			s.Error = startErr.Error()
		})
		cancel()
		return startErr
	}

	go pollStatus(ctx, srv)
	return nil
}

func pollStatus(ctx context.Context, srv *tsnet.Server) {
	lc, err := srv.LocalClient()
	if err != nil {
		setStatus(func(s *StatusPayload) {
			s.State = "Error"
			s.Error = err.Error()
		})
		return
	}

	ticker := time.NewTicker(350 * time.Millisecond)
	defer ticker.Stop()

	for {
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
			st, err := lc.Status(ctx)
			if err != nil {
				setStatus(func(s *StatusPayload) {
					s.Error = err.Error()
				})
				continue
			}

			var selfIP string
			var selfDNS string
			if st.Self != nil {
				for _, ip := range st.Self.TailscaleIPs {
					if ip.Is4() {
						selfIP = ip.String()
						break
					}
				}
				selfDNS = strings.TrimSuffix(st.Self.DNSName, ".")
			}

			backendState := st.BackendState
			authURL := st.AuthURL
			mappedState := "Starting"
			switch backendState {
			case "Running":
				mappedState = "Connected"
			case "NeedsLogin":
				mappedState = "NeedsLogin"
			case "Stopped", "NoState":
				mappedState = "Disconnected"
			}

			setStatus(func(s *StatusPayload) {
				s.State = mappedState
				s.AuthURL = authURL
				s.SelfIP = selfIP
				s.SelfDNS = selfDNS
				if mappedState == "Connected" {
					s.Error = ""
				}
			})
		}
	}
}

func Stop() {
	mu.Lock()
	cancel := cancelFunc
	srv := server
	fws := forwarders
	rev := reverseLn
	cancelFunc = nil
	server = nil
	forwarders = nil
	reverseLn = nil
	status = StatusPayload{State: "Disconnected"}
	mu.Unlock()

	if cancel != nil {
		cancel()
	}
	for _, ln := range fws {
		_ = ln.Close()
	}
	if rev != nil {
		_ = rev.Close()
	}
	if srv != nil {
		_ = srv.Close()
	}
}

func Logout() error {
	mu.Lock()
	srv := server
	mu.Unlock()
	if srv == nil {
		return nil
	}
	lc, err := srv.LocalClient()
	if err != nil {
		return err
	}
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	return lc.Logout(ctx)
}

func GetStatusJSON() string {
	mu.Lock()
	snap := status
	mu.Unlock()
	b, _ := json.Marshal(snap)
	return string(b)
}

func StartForwarder(localPort int, remoteHost string, remotePort int) (int, error) {
	mu.Lock()
	srv := server
	mu.Unlock()
	if srv == nil {
		return 0, fmt.Errorf("tailscale not started")
	}

	ln, err := net.Listen("tcp", fmt.Sprintf("127.0.0.1:%d", localPort))
	if err != nil {
		return 0, err
	}

	mu.Lock()
	forwarders = append(forwarders, ln)
	mu.Unlock()

	actualPort := ln.Addr().(*net.TCPAddr).Port
	target := net.JoinHostPort(strings.TrimSpace(remoteHost), strconv.Itoa(remotePort))

	go func() {
		for {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			go func(localConn net.Conn) {
				defer localConn.Close()
				ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
				remoteConn, err := srv.Dial(ctx, "tcp", target)
				cancel()
				if err != nil {
					return
				}
				defer remoteConn.Close()

				done := make(chan struct{}, 2)
				go func() {
					_, _ = io.Copy(remoteConn, localConn)
					done <- struct{}{}
				}()
				go func() {
					_, _ = io.Copy(localConn, remoteConn)
					done <- struct{}{}
				}()
				<-done
			}(c)
		}
	}()

	return actualPort, nil
}

func StartReverseProxy(tailscalePort int, localTargetPort int) error {
	mu.Lock()
	srv := server
	oldRev := reverseLn
	mu.Unlock()
	if srv == nil {
		return fmt.Errorf("tailscale not started")
	}
	if oldRev != nil {
		_ = oldRev.Close()
	}

	ln, err := srv.Listen("tcp", fmt.Sprintf(":%d", tailscalePort))
	if err != nil {
		return err
	}

	mu.Lock()
	reverseLn = ln
	mu.Unlock()

	localTarget := net.JoinHostPort("127.0.0.1", strconv.Itoa(localTargetPort))
	go func() {
		for {
			rc, err := ln.Accept()
			if err != nil {
				return
			}
			go func(remoteConn net.Conn) {
				defer remoteConn.Close()
				lc, err := net.DialTimeout("tcp", localTarget, 5*time.Second)
				if err != nil {
					return
				}
				defer lc.Close()

				done := make(chan struct{}, 2)
				go func() {
					_, _ = io.Copy(lc, remoteConn)
					done <- struct{}{}
				}()
				go func() {
					_, _ = io.Copy(remoteConn, lc)
					done <- struct{}{}
				}()
				<-done
			}(rc)
		}
	}()

	return nil
}
