package com.plexo.android

import com.plexo.android.core.proxy.ProxyProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyProtocolTest {

    @Test
    fun parsesHttpConnectTunnel() {
        val target = ProxyProtocol.parseHttpRequestLine("CONNECT github.com:443 HTTP/1.1")
        assertTrue(target is ProxyProtocol.ProxyTarget.Tunnel)
        val tunnel = target as ProxyProtocol.ProxyTarget.Tunnel
        assertEquals("github.com", tunnel.host)
        assertEquals(443, tunnel.port)
    }

    @Test
    fun parsesHttpConnectIpv6() {
        val target = ProxyProtocol.parseHttpRequestLine("CONNECT [2001:db8::1]:8443 HTTP/1.1")
        assertTrue(target is ProxyProtocol.ProxyTarget.Tunnel)
        val tunnel = target as ProxyProtocol.ProxyTarget.Tunnel
        assertEquals("2001:db8::1", tunnel.host)
        assertEquals(8443, tunnel.port)
    }

    @Test
    fun parsesPlainHttpAbsoluteUri() {
        val target = ProxyProtocol.parseHttpRequestLine("GET http://example.com:8080/files/test.bin?a=1 HTTP/1.1")
        assertTrue(target is ProxyProtocol.ProxyTarget.PlainHttp)
        val http = target as ProxyProtocol.ProxyTarget.PlainHttp
        assertEquals("example.com", http.host)
        assertEquals(8080, http.port)
        assertEquals("GET /files/test.bin?a=1 HTTP/1.1", http.rewrittenRequestLine)
    }

    @Test
    fun parsesSocks5PrimitivesAndReply() {
        assertEquals("192.0.2.1", ProxyProtocol.parseIpv4Bytes(byteArrayOf(192.toByte(), 0, 2, 1)))
        assertEquals(443, ProxyProtocol.parsePortBytes(0x01, 0xBB.toByte()))
        val reply = ProxyProtocol.buildSocks5Reply(ProxyProtocol.SOCKS5_REP_SUCCEEDED)
        assertEquals(10, reply.size)
        assertEquals(ProxyProtocol.SOCKS5_VERSION, reply[0])
        assertEquals(ProxyProtocol.SOCKS5_REP_SUCCEEDED, reply[1])
    }
}
