package com.plexo.android.core.vpn

/**
 * Architectural documentation & optional stub for packet-level VPN bonding on Android.
 *
 * ## What works 100% locally on non-root Android (implemented in this app):
 * - **DualNetworkController**: Holds simultaneous Wi-Fi and Cellular `Network` handles via
 *   `ConnectivityManager.requestNetwork(...)`.
 * - **ParallelDownloadEngine**: Combines Wi-Fi + Cellular for a SINGLE large HTTP/HTTPS file
 *   using parallel `Range` chunks, dynamic shared queue, failover, and tail-racing.
 * - **LocalBondingProxy** (`127.0.0.1:<port>`): Spreads concurrent TCP connections from any
 *   proxy-aware app or browser across Wi-Fi and Cellular using HTTP CONNECT or SOCKS5.
 *
 * ## What requires a remote bonding server (NOT possible purely locally without root):
 * - Speeding up a **single** arbitrary app's single TCP stream (e.g., a video call or game)
 *   requires capturing all packets via `android.net.VpnService` (TUN interface), encapsulating
 *   them over BOTH Wi-Fi and Cellular using UDP/MPTCP/WireGuard-style tunnels, and reassembling
 *   them at a **remote relay server** that presents one public IP to the destination.
 * - Without a remote server, splitting packets of a single TCP flow across two different source
 *   IPs (Wi-Fi NAT IP vs. Carrier CGNAT IP) causes servers to drop or reset the TCP connection.
 *
 * This file is intentionally a documentation stub rather than a non-functional fake VpnService.
 */
object OptionalBondingVpnNote {
    const val REQUIRES_REMOTE_SERVER = true
    const val LOCAL_NON_ROOT_SUMMARY =
        "Plexo Android bonds Wi-Fi + Cellular locally with zero root and zero server for " +
            "parallel Range downloads and concurrent proxied connections (HTTP CONNECT / SOCKS5). " +
            "System-wide single-stream packet bonding requires a remote relay server with VpnService."
}
