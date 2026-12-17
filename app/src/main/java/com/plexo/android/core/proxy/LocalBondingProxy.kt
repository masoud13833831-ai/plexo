package com.plexo.android.core.proxy

import com.plexo.android.core.network.DualNetworkController
import com.plexo.android.core.network.NetworkScheduler
import com.plexo.android.data.model.AppSettings
import com.plexo.android.data.model.NetworkInterfaceType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong

data class ProxyStatus(
    val isRunning: Boolean = false,
    val host: String = "127.0.0.1",
    val port: Int = 10808,
    val totalConnectionsHandled: Long = 0L,
    val lastError: String? = null
) {
    val address: String get() = "$host:$port"
}

/**
 * Non-root local loopback bonding proxy (127.0.0.1:<port>).
 *
 * Automatically detects SOCKS5 (first byte 0x05) or HTTP / HTTP CONNECT requests
 * on the same port and dispatches each outgoing TCP connection across Wi-Fi and
 * Cellular using NetworkScheduler + DualNetworkController.openBoundSocket(...).
 *
 * Zero root and zero remote server required. Any proxy-aware browser or app on
 * Android can point to 127.0.0.1:<port> to spread concurrent connections across
 * both interfaces.
 */
class LocalBondingProxy(
    private val networkController: DualNetworkController,
    private val scheduler: NetworkScheduler,
    private val scope: CoroutineScope
) {
    private val _status = MutableStateFlow(ProxyStatus())
    val status: StateFlow<ProxyStatus> = _status.asStateFlow()

    @Volatile
    private var activeSettings: AppSettings = AppSettings()

    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val totalConnections = AtomicLong(0L)

    fun updateSettings(settings: AppSettings) {
        activeSettings = settings
    }

    fun start(settings: AppSettings) {
        activeSettings = settings
        if (_status.value.isRunning) return

        val port = settings.proxyPort.coerceIn(1024, 65535)
        acceptJob = scope.launch(Dispatchers.IO) {
            try {
                val bindAddr = InetAddress.getByName("127.0.0.1")
                val server = ServerSocket(port, 128, bindAddr)
                serverSocket = server
                _status.value = ProxyStatus(
                    isRunning = true,
                    host = "127.0.0.1",
                    port = port,
                    totalConnectionsHandled = totalConnections.get(),
                    lastError = null
                )

                while (isActive && !server.isClosed) {
                    val client = try {
                        server.accept()
                    } catch (_: IOException) {
                        break
                    }
                    launch(Dispatchers.IO) {
                        handleClient(client)
                    }
                }
            } catch (e: Exception) {
                _status.update {
                    it.copy(
                        isRunning = false,
                        lastError = e.message ?: "Failed to bind proxy on 127.0.0.1:$port"
                    )
                }
            } finally {
                stopInternal()
            }
        }
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        stopInternal()
    }

    private fun stopInternal() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        _status.update { it.copy(isRunning = false) }
    }

    private suspend fun handleClient(client: Socket) {
        client.use { socket ->
            socket.tcpNoDelay = true
            socket.soTimeout = 30_000
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()

            input.mark(1)
            val firstByte = input.read()
            if (firstByte == -1) return
            input.reset()

            val handled = totalConnections.incrementAndGet()
            _status.update { it.copy(totalConnectionsHandled = handled) }

            if (firstByte.toByte() == ProxyProtocol.SOCKS5_VERSION) {
                handleSocks5(input, output)
            } else {
                handleHttp(input, output)
            }
        }
    }

    private suspend fun handleSocks5(input: InputStream, output: OutputStream) {
        val dataIn = DataInputStream(input)
        val version = dataIn.readByte()
        if (version != ProxyProtocol.SOCKS5_VERSION) return

        val nMethods = dataIn.readUnsignedByte()
        val methods = ByteArray(nMethods)
        dataIn.readFully(methods)

        // Reply: no authentication required
        output.write(byteArrayOf(ProxyProtocol.SOCKS5_VERSION, ProxyProtocol.SOCKS5_AUTH_NONE))
        output.flush()

        // Read CONNECT request
        val reqVersion = dataIn.readByte()
        val cmd = dataIn.readByte()
        dataIn.readByte() // RSV
        val atyp = dataIn.readByte()

        if (reqVersion != ProxyProtocol.SOCKS5_VERSION || cmd != ProxyProtocol.SOCKS5_CMD_CONNECT) {
            output.write(ProxyProtocol.buildSocks5Reply(ProxyProtocol.SOCKS5_REP_CMD_NOT_SUPPORTED))
            output.flush()
            return
        }

        val host = when (atyp) {
            ProxyProtocol.SOCKS5_ATYP_IPV4 -> {
                val addr = ByteArray(4)
                dataIn.readFully(addr)
                ProxyProtocol.parseIpv4Bytes(addr)
            }
            ProxyProtocol.SOCKS5_ATYP_DOMAIN -> {
                val len = dataIn.readUnsignedByte()
                val domain = ByteArray(len)
                dataIn.readFully(domain)
                String(domain, Charsets.UTF_8)
            }
            ProxyProtocol.SOCKS5_ATYP_IPV6 -> {
                val addr = ByteArray(16)
                dataIn.readFully(addr)
                ProxyProtocol.parseIpv6Bytes(addr)
            }
            else -> {
                output.write(ProxyProtocol.buildSocks5Reply(ProxyProtocol.SOCKS5_REP_ATYP_NOT_SUPPORTED))
                output.flush()
                return
            }
        }

        val portHigh = dataIn.readByte()
        val portLow = dataIn.readByte()
        val port = ProxyProtocol.parsePortBytes(portHigh, portLow)

        val (upstream, iface) = connectWithFailover(host, port) ?: run {
            output.write(ProxyProtocol.buildSocks5Reply(ProxyProtocol.SOCKS5_REP_GENERAL_FAILURE))
            output.flush()
            return
        }

        upstream.use { remote ->
            output.write(ProxyProtocol.buildSocks5Reply(ProxyProtocol.SOCKS5_REP_SUCCEEDED))
            output.flush()
            relayBidirectional(input, output, remote, iface)
        }
    }

    private suspend fun handleHttp(input: InputStream, output: OutputStream) {
        val requestLine = readLineAscii(input) ?: return
        val headers = ArrayList<String>()
        while (true) {
            val line = readLineAscii(input) ?: break
            if (line.isEmpty()) break
            headers += line
        }

        val target = ProxyProtocol.parseHttpRequestLine(requestLine) ?: run {
            output.write("HTTP/1.1 400 Bad Request\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
            output.flush()
            return
        }

        when (target) {
            is ProxyProtocol.ProxyTarget.Tunnel -> {
                val (upstream, iface) = connectWithFailover(target.host, target.port) ?: run {
                    output.write("HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                    output.flush()
                    return
                }
                upstream.use { remote ->
                    output.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.US_ASCII))
                    output.flush()
                    relayBidirectional(input, output, remote, iface)
                }
            }

            is ProxyProtocol.ProxyTarget.PlainHttp -> {
                val (upstream, iface) = connectWithFailover(target.host, target.port) ?: run {
                    output.write("HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                    output.flush()
                    return
                }
                upstream.use { remote ->
                    val remoteOut = remote.getOutputStream()
                    val headerBlock = buildString {
                        append(target.rewrittenRequestLine).append("\r\n")
                        for (h in headers) {
                            if (!h.startsWith("Proxy-Connection:", ignoreCase = true)) {
                                append(h).append("\r\n")
                            }
                        }
                        append("Connection: close\r\n\r\n")
                    }
                    val bytes = headerBlock.toByteArray(Charsets.ISO_8859_1)
                    remoteOut.write(bytes)
                    remoteOut.flush()
                    networkController.recordBytes(iface, bytes.size.toLong())
                    relayBidirectional(input, output, remote, iface)
                }
            }
        }
    }

    private fun connectWithFailover(host: String, port: Int): Pair<Socket, NetworkInterfaceType>? {
        val settings = activeSettings
        val state = networkController.state.value
        val primary = scheduler.pickInterface(state, settings) ?: return null

        return try {
            val socket = networkController.openBoundSocket(primary, host, port)
            socket to primary
        } catch (_: IOException) {
            if (!settings.autoFailover) return null
            val fallback = scheduler.pickInterface(state, settings, exclude = primary) ?: return null
            runCatching {
                networkController.openBoundSocket(fallback, host, port) to fallback
            }.getOrNull()
        }
    }

    private suspend fun relayBidirectional(
        clientIn: InputStream,
        clientOut: OutputStream,
        remote: Socket,
        iface: NetworkInterfaceType
    ) {
        networkController.incrementActiveConnections(iface)
        try {
            coroutineScope {
                val uplink = launch(Dispatchers.IO) {
                    pump(clientIn, remote.getOutputStream(), iface)
                    runCatching { remote.shutdownOutput() }
                }
                val downlink = launch(Dispatchers.IO) {
                    pump(remote.getInputStream(), clientOut, iface)
                }
                uplink.join()
                downlink.join()
            }
        } finally {
            networkController.decrementActiveConnections(iface)
        }
    }

    private fun pump(input: InputStream, output: OutputStream, iface: NetworkInterfaceType) {
        val buffer = ByteArray(16 * 1024)
        try {
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                output.write(buffer, 0, read)
                output.flush()
                networkController.recordBytes(iface, read.toLong())
            }
        } catch (_: IOException) {
            // Normal end-of-stream or reset when peer closes
        }
    }

    private fun readLineAscii(input: InputStream): String? {
        val baos = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (baos.size() == 0) null else baos.toString(Charsets.ISO_8859_1.name())
            }
            if (b == '\n'.code) {
                val bytes = baos.toByteArray()
                val length = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, length, Charsets.ISO_8859_1)
            }
            baos.write(b)
            prev = b
        }
    }
}
