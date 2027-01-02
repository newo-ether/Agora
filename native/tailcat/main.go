// Each bridge accepts exactly one authenticated local socket. The target
// is fixed before listening. Neither the HTTP stack nor DNS sees a tc key.
package main

/*
#include <stdint.h>
*/
import "C"

import (
	"context"
	"crypto/subtle"
	"io"
	"net"
	"sync"
	"time"
	"unsafe"

	tc "github.com/tailscale/tailcat"
	"tailscale.com/types/logger"
)

func main() {}

type route struct {
	address tc.Addr
	port    int
}
type session struct {
	client    *tc.Client
	users     int
	last      time.Time
	path      int
	connected bool
	retired   bool
}

var lock sync.Mutex
var pool = map[route]*session{}

func acquire(r route) *session {
	lock.Lock()
	defer lock.Unlock()
	s := pool[r]
	if s == nil {
		if len(pool) >= 64 {
			return nil
		}
		s = &session{client: &tc.Client{Server: r.address, Logf: logger.Discard}}
		pool[r] = s
		go func() {
			for {
				time.Sleep(45 * time.Second)
				lock.Lock()
				expired := s.users == 0 && (s.retired || time.Since(s.last) >= 45*time.Second)
				if expired && pool[r] == s {
					delete(pool, r)
				}
				lock.Unlock()
				if expired {
					s.client.Close()
					return
				}
			}
		}()
	}
	s.users++
	return s
}
func (s *session) release() {
	lock.Lock()
	defer lock.Unlock()
	s.last = time.Now()
	s.users--
}

// Probe through the same node as business traffic, never a second CLI.
// Only the route class crosses the ABI. Never export endpoint details.
func (s *session) probe() {
	defer s.release()
	for i := 0; i < 8; i++ {
		ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
		result, err := s.client.DiscoPing(ctx)
		cancel()
		if err == nil {
			lock.Lock()
			if result.Endpoint != "" {
				s.path = 2
			} else if result.DERPRegionID != 0 {
				s.path = 1
			}
			lock.Unlock()
			if result.Endpoint != "" {
				return
			}
		}
		time.Sleep(time.Second)
	}
}

//export AgoraPath
func AgoraPath(addr *C.char, port C.int) C.int {
	lock.Lock()
	defer lock.Unlock()
	if s := pool[route{tc.Addr(C.GoString(addr)), int(port)}]; s != nil {
		return C.int(s.path)
	}
	return 0
}

func valid(a tc.Addr) bool {
	if len(a) < 90 || len(a) > 240 {
		return false
	}
	ci, err := tc.ParseAddr(a)
	return err == nil && ci.RegionID > 0 && len(ci.Region) == 0 && !ci.PresharedKey.IsZero() &&
		!ci.ServerPublic.IsZero() && !ci.ServerDiscoPublic.IsZero() && ci.Addr() == a
}

//export AgoraDial
func AgoraDial(addr *C.char, port C.int, nonce *C.char) C.int {
	r := route{tc.Addr(C.GoString(addr)), int(port)}
	if (r.port != 14216 && r.port != 7435 && r.port != 39453) || !valid(r.address) {
		return 0
	}
	secret := C.GoBytes(unsafe.Pointer(nonce), 32)
	l, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		return 0
	}
	go func() {
		defer l.Close()
		l.(*net.TCPListener).SetDeadline(time.Now().Add(5 * time.Second))
		c, err := l.Accept()
		if err != nil {
			return
		}
		l.Close()
		defer c.Close()
		c.SetDeadline(time.Now().Add(5 * time.Second))
		var v [32]byte
		if _, err := io.ReadFull(c, v[:]); err != nil || subtle.ConstantTimeCompare(secret, v[:]) != 1 {
			return
		}
		c.SetDeadline(time.Time{})
		s, stream := dial(r, true)
		if stream == nil {
			return
		}
		defer s.release()
		defer stream.Close()
		lock.Lock()
		if s.users == 1 {
			s.users++
			go s.probe()
		}
		lock.Unlock()
		if _, err = c.Write([]byte{1}); err == nil {
			tc.ProxyConns(c, stream)
		}
	}()
	return C.int(l.Addr().(*net.TCPAddr).Port)
}

// A restarted server has lost the ephemeral peer map. A cached node
// cannot announce again. Re-bootstrap once before exposing any stream.
func dial(r route, retry bool) (*session, net.Conn) {
	s := acquire(r)
	if s == nil {
		return nil, nil
	}
	lock.Lock()
	warm := s.connected && retry
	lock.Unlock()
	timeout := 14 * time.Second
	if warm {
		timeout = 5 * time.Second
	}
	ctx, cancel := context.WithTimeout(context.Background(), timeout)
	stream, err := s.client.DialTCPPort(ctx, uint16(r.port))
	cancel()
	lock.Lock()
	if err == nil {
		s.connected = true
		lock.Unlock()
		return s, stream
	}
	if pool[r] == s {
		delete(pool, r)
		s.retired = true
	}
	lock.Unlock()
	s.release()
	if warm {
		return dial(r, false)
	}
	return nil, nil
}
