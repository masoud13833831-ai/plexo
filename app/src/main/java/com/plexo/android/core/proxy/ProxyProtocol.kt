package com.plexo.android.core.proxy

import java.net.InetAddress
import java.net.URI

/**
 * Pure-Kotlin parsers and encoders for HTTP CONNECT, plain HTTP absolute-URI proxy
 * requests, and SOCKS5 CONNECT requests.
 */
object ProxyProtocol {

    sealed class ProxyTarget {
        data class Tunnel(val host: String, val port: Int) : ProxyTarget()
        data class PlainHttp(
            val host: String,
            val port: Int,
            val rewrittenRequestLine: String
        ) : ProxyTarget()
    }

    /**
     * Parses an HTTP proxy request line such as:
     * - "CONNECT example.com:443 HTTP/1.1"
     * - "GET http://example.com:8080/path?q=1 HTTP/1.1"
     */
    fun parseHttpRequestLine(line: String): ProxyTarget? {
        val parts = line.trim().split(Regex("\\s+"))
        if (parts.size < 3) return null
        val method = parts[0].uppercase()
        val target = parts[1]
        val version = parts[2]

        return if (method == "CONNECT") {
            val (host, port) = parseHostPort(target, defaultPort = 443) ?: return null
            ProxyTarget.Tunnel(host, port)
        } else {
            val uri = runCatching { URI(target) }.getOrNull() ?: return null
            val host = uri.host ?: return null
            val port = if (uri.port > 0) uri.port else if (uri.scheme.equals("https", true)) 443 else 80
            val path = buildString {
                append(if (uri.rawPath.isNullOrEmpty()) "/" else uri.rawPath)
                if (!uri.rawQuery.isNullOrEmpty()) {
                    append('?').append(uri.rawQuery)
                }
            }
            ProxyTarget.PlainHttp(
                host = host,
                port = port,
                rewrittenRequestLine = "$method $path $version"
            )
        }
    }

    fun parseHostPort(hostPort: String, defaultPort: Int): Pair<String, Int>? {
        val trimmed = hostPort.trim()
        if (trimmed.isEmpty()) return null

        // Bracketed IPv6 literal: [::1]:443
        if (trimmed.startsWith('[')) {
            val closeIdx = trimmed.indexOf(']')
            if (closeIdx <= 1) return null
            val host = trimmed.substring(1, closeIdx)
            val portPart = trimmed.substring(closeIdx + 1)
            val port = if (portPart.startsWith(':')) {
                portPart.substring(1).toIntOrNull() ?: return null
            } else {
                defaultPort
            }
            return if (port in 1..65535) host to port else null
        }

        val colonIdx = trimmed.lastIndexOf(':')
        if (colonIdx == -1) {
            return trimmed to defaultPort
        }
        val host = trimmed.substring(0, colonIdx)
        val port = trimmed.substring(colonIdx + 1).toIntOrNull() ?: return null
        return if (host.isNotEmpty() && port in 1..65535) host to port else null
    }

    const val SOCKS5_VERSION: Byte = 0x05
    const val SOCKS5_AUTH_NONE: Byte = 0x00
    const val SOCKS5_CMD_CONNECT: Byte = 0x01
    const val SOCKS5_ATYP_IPV4: Byte = 0x01
    const val SOCKS5_ATYP_DOMAIN: Byte = 0x03
    const val SOCKS5_ATYP_IPV6: Byte = 0x04

    const val SOCKS5_REP_SUCCEEDED: Byte = 0x00
    const val SOCKS5_REP_GENERAL_FAILURE: Byte = 0x01
    const val SOCKS5_REP_CMD_NOT_SUPPORTED: Byte = 0x07
    const val SOCKS5_REP_ATYP_NOT_SUPPORTED: Byte = 0x08

    fun parseIpv4Bytes(bytes: ByteArray): String {
        require(bytes.size == 4) { "IPv4 address must be 4 bytes" }
        return bytes.joinToString(".") { (it.toInt() and 0xFF).toString() }
    }

    fun parseIpv6Bytes(bytes: ByteArray): String {
        require(bytes.size == 16) { "IPv6 address must be 16 bytes" }
        return InetAddress.getByAddress(bytes).hostAddress ?: "::"
    }

    fun parsePortBytes(high: Byte, low: Byte): Int =
        ((high.toInt() and 0xFF) shl 8) or (low.toInt() and 0xFF)

    fun buildSocks5Reply(replyCode: Byte): ByteArray = byteArrayOf(
        SOCKS5_VERSION,
        replyCode,
        0x00, // RSV
        SOCKS5_ATYP_IPV4,
        0x00, 0x00, 0x00, 0x00, // BND.ADDR 0.0.0.0
        0x00, 0x00              // BND.PORT 0
    )
}
