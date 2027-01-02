package main

import (
	"errors"
	"net"
	"net/netip"

	"tailscale.com/net/netmon"
)

// Ask the kernel to select a source for a numeric documentation address.
// UDP connect needs neither DNS nor packets. Do not bind a VPN, alter routes,
// or pass interface names, IPs or disallowed network details across JNI.
func sourceAddress(remote netip.Addr) netip.Addr {
	c, err := net.DialUDP("udp", nil, net.UDPAddrFromAddrPort(netip.AddrPortFrom(remote, 443)))
	if err != nil {
		return netip.Addr{}
	}
	defer c.Close()
	return c.LocalAddr().(*net.UDPAddr).AddrPort().Addr().Unmap()
}

func routeInterfaces(source func(netip.Addr) netip.Addr) ([]netmon.Interface, error) {
	var ips []net.Addr
	for _, dst := range []string{"192.0.2.1", "2001:db8::1"} {
		ip := source(netip.MustParseAddr(dst))
		if ip.IsGlobalUnicast() {
			ips = append(ips, &net.IPNet{IP: net.IP(ip.AsSlice()), Mask: net.CIDRMask(ip.BitLen(), ip.BitLen())})
		}
	}
	if len(ips) == 0 {
		return nil, errors.New("no active route")
	}
	device := &net.Interface{Name: "android", MTU: 1500, Flags: net.FlagUp | net.FlagRunning}
	return []netmon.Interface{{Interface: device, AltAddrs: ips}}, nil
}
