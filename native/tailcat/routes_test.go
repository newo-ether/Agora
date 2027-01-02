package main

import (
	"net/netip"
	"testing"
)

func TestRouteCandidates(t *testing.T) {
	for _, mode := range []int{0, 1, 2, 3} {
		list, err := routeInterfaces(func(dst netip.Addr) netip.Addr {
			if dst.Is4() && mode&1 != 0 {
				return netip.MustParseAddr("10.10.0.2")
			}
			if dst.Is6() && mode&2 != 0 {
				return netip.MustParseAddr("2001:db8::2")
			}
			return netip.IPv4Unspecified()
		})
		if mode == 0 {
			if err == nil || len(list) != 0 {
				t.Fatal("no usable route")
			}
			continue
		}
		if err != nil || len(list) != 1 || !list[0].IsUp() || len(list[0].AltAddrs) != mode%2+mode/2 {
			t.Fatal("invalid address family selection")
		}
	}
}
