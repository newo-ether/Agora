//go:build android && cgo

package main

import "tailscale.com/net/netmon"

// Upstream feature/androidbin/register.go intentionally omits its fallback
// in c-shared builds, expecting a host app to supply interface information.
// Only run this when the Android sandbox denies net.Interfaces. Keep any
// upstream hook if a future version starts registering it for cgo.
func init() {
	if _, registered := netmon.HookInterfacesFallback.GetOk(); !registered {
		netmon.HookInterfacesFallback.Set(func() ([]netmon.Interface, error) {
			return routeInterfaces(sourceAddress)
		})
	}
}
