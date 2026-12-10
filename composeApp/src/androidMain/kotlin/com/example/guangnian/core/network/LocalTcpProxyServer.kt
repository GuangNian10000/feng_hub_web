package com.example.guangnian.core.network

import com.example.guangnian.core.utils.KLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 本地双向 TCP 代理转发服务。
 * 将监听在 127.0.0.1:<localPort> 的 TCP 连接透明转发到 <targetIp>:<targetPort>。
 * 用于将非安全上下文的 HTTP 地址转为 127.0.0.1，使 Chromium WebView 认定为 Secure Context，
 * 从而正常支持 Web 音频/麦克风 (getUserMedia / Speech API) 等安全限制 API。
 *
 * 优化说明：
 * 1. 使用独立线程池避免长连接阻塞占用 Dispatchers.IO，防止协程池饥饿。
 * 2. 正确处理 HTTP/1.1 Keep-Alive 复用连接上的每一次请求头重写（Host / Origin），
 *    并在 WebSocket 升级后自动切入纯二进制直通模式。
 * 3. 上游关闭或超时时立即关闭对应的本地客户端 Socket，避免 WebView 连接池复用到半关闭僵尸连接。
 */
class LocalTcpProxyServer(
    val targetIp: String,
    val targetPort: Int,
) {
    private companion object {
        private const val TAG = "LocalTcpProxyServer"
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val HTTP_READ_TIMEOUT_MS = 90_000
        private const val DRAIN_TIMEOUT_MS = 5_000L
        private const val MAX_HEADER_BYTES = 64 * 1024
        private val ORIGIN_LOCAL_REGEX = Regex("""(?i)^https?://(127\.0\.0\.1|localhost)(:\d+)?$""")
    }

    private var serverSocket: ServerSocket? = null
    var localPort: Int = -1
        private set

    private var executor: ExecutorService = newExecutor()
    private var scope: CoroutineScope = CoroutineScope(executor.asCoroutineDispatcher() + SupervisorJob())
    private val socketLock = Any()
    private val activeSockets = mutableSetOf<Socket>()

    private fun newExecutor(): ExecutorService = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "LocalTcpProxy").apply { isDaemon = true }
    }

    @Synchronized
    fun start(): Int {
        if (serverSocket != null && !serverSocket!!.isClosed) {
            return localPort
        }

        if (executor.isShutdown) {
            executor = newExecutor()
            scope = CoroutineScope(executor.asCoroutineDispatcher() + SupervisorJob())
        }

        val preferredPort = 18000 + (targetPort % 10000)
        try {
            val loopback = InetAddress.getByName("127.0.0.1")
            val server = try {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(loopback, preferredPort), 128)
                }
            } catch (_: Exception) {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(loopback, 0), 128)
                }
            }
            serverSocket = server
            localPort = server.localPort
            logInfo("LocalTcpProxyServer started at 127.0.0.1:$localPort -> $targetIp:$targetPort")

            scope.launch {
                acceptLoop(server)
            }
        } catch (e: Exception) {
            logError("Failed to start LocalTcpProxyServer", e)
        }
        return localPort
    }

    private fun acceptLoop(server: ServerSocket) {
        while (scope.isActive && !server.isClosed) {
            try {
                val clientSocket = server.accept()
                trackSocket(clientSocket)
                scope.launch {
                    handleConnection(clientSocket)
                }
            } catch (e: Exception) {
                if (server.isClosed) break
                logWarn("Error accepting local proxy connection: ${e.message}", e)
            }
        }
    }

    private suspend fun handleConnection(clientSocket: Socket) {
        var targetSocket: Socket? = null
        try {
            clientSocket.tcpNoDelay = true
            clientSocket.keepAlive = true
            targetSocket = Socket().apply {
                tcpNoDelay = true
                keepAlive = true
                soTimeout = HTTP_READ_TIMEOUT_MS
                connect(InetSocketAddress(targetIp, targetPort), CONNECT_TIMEOUT_MS)
            }
            trackSocket(targetSocket)

            val upgradedToStream = AtomicBoolean(false)
            val target = targetSocket

            val targetToClient = scope.launch {
                try {
                    pipeTargetToClient(
                        input = target.getInputStream(),
                        output = clientSocket.getOutputStream(),
                        targetSocket = target,
                        upgradedToStream = upgradedToStream,
                    )
                } finally {
                    // 上游已关闭或超时：立即关闭本地客户端连接，防止 WebView 复用半关闭的池化连接
                    closeQuietly(clientSocket)
                }
            }

            val clientToTarget = scope.launch {
                try {
                    pipeClientToTarget(
                        input = clientSocket.getInputStream(),
                        output = target.getOutputStream(),
                        upgradedToStream = upgradedToStream,
                    )
                } finally {
                    // 客户端发送 EOF 后通知上游写入结束，同时等待未读完的 HTTP 响应刷回
                    try {
                        if (!target.isClosed && !target.isOutputShutdown) {
                            target.shutdownOutput()
                        }
                    } catch (_: Exception) {
                    }
                }
            }

            clientToTarget.join()
            withTimeoutOrNull(DRAIN_TIMEOUT_MS) {
                targetToClient.join()
            }
            if (targetToClient.isActive) {
                targetToClient.cancel()
            }
        } catch (e: Exception) {
            logWarn("Proxy forwarding connection interrupted: ${e.message}", null)
        } finally {
            closeQuietly(clientSocket)
            closeQuietly(targetSocket)
            untrackSocket(clientSocket)
            untrackSocket(targetSocket)
        }
    }

    private fun pipeClientToTarget(
        input: InputStream,
        output: OutputStream,
        upgradedToStream: AtomicBoolean,
    ) {
        val reader = ProxyBufferedReader(input)
        try {
            while (scope.isActive) {
                if (upgradedToStream.get()) {
                    reader.copyRemainingTo(output)
                    break
                }

                val headerResult = reader.readHttpHeaders(MAX_HEADER_BYTES) ?: break
                if (!headerResult.hasCompleteHeaders) {
                    if (headerResult.bytes.isNotEmpty()) {
                        output.write(headerResult.bytes)
                        output.flush()
                    }
                    reader.copyRemainingTo(output)
                    break
                }

                val parsed = rewriteRequestHeaders(headerResult.bytes)
                output.write(parsed.headerBytes)
                output.flush()

                if (parsed.isUpgrade) {
                    upgradedToStream.set(true)
                    reader.copyRemainingTo(output)
                    break
                }

                if (parsed.isChunked) {
                    val ok = reader.forwardChunkedBody(output)
                    output.flush()
                    if (!ok) {
                        reader.copyRemainingTo(output)
                        break
                    }
                } else if (parsed.contentLength > 0L) {
                    val ok = reader.forwardExactBytes(parsed.contentLength, output)
                    output.flush()
                    if (!ok) break
                }
            }
        } catch (_: Exception) {
            // Socket 已关闭或传输完成
        }
    }

    private fun pipeTargetToClient(
        input: InputStream,
        output: OutputStream,
        targetSocket: Socket,
        upgradedToStream: AtomicBoolean,
    ) {
        val buffer = ByteArray(16384)
        var checkedUpgrade = false
        try {
            while (scope.isActive) {
                val read = try {
                    input.read(buffer)
                } catch (_: SocketTimeoutException) {
                    // 仅在非 WebSocket/SSE 模式下触发超时，安全回收空闲连接
                    if (upgradedToStream.get()) continue else break
                }
                if (read == -1) break

                if (!checkedUpgrade && read > 0) {
                    checkedUpgrade = true
                    val head = String(buffer, 0, minOf(read, 1024), Charsets.ISO_8859_1)
                    if (isStreamingOrUpgradeResponse(head)) {
                        upgradedToStream.set(true)
                        try {
                            targetSocket.soTimeout = 0
                        } catch (_: Exception) {
                        }
                    }
                }

                output.write(buffer, 0, read)
                output.flush()
            }
        } catch (_: Exception) {
            // Socket 已关闭或传输完成
        }
    }

    private fun isStreamingOrUpgradeResponse(head: String): Boolean {
        val firstLineEnd = head.indexOf('\n')
        val statusLine = if (firstLineEnd >= 0) head.substring(0, firstLineEnd) else head
        if (statusLine.startsWith("HTTP/", ignoreCase = true) && statusLine.contains(" 101 ")) {
            return true
        }
        return head.contains("text/event-stream", ignoreCase = true)
    }

    private data class RewrittenHeaders(
        val headerBytes: ByteArray,
        val contentLength: Long,
        val isChunked: Boolean,
        val isUpgrade: Boolean,
    )

    private fun rewriteRequestHeaders(rawHeaderWithTerminator: ByteArray): RewrittenHeaders {
        val headerText = String(rawHeaderWithTerminator, Charsets.ISO_8859_1)
        val trimmed = headerText.removeSuffix("\r\n\r\n")
        val lines = trimmed.split("\r\n")
        if (lines.isEmpty()) {
            return RewrittenHeaders(rawHeaderWithTerminator, 0L, isChunked = false, isUpgrade = false)
        }

        val out = StringBuilder(trimmed.length + 64)
        out.append(lines[0]).append("\r\n")

        var contentLength = 0L
        var isChunked = false
        var isUpgrade = false

        for (i in 1 until lines.size) {
            val line = lines[i]
            val colonIdx = line.indexOf(':')
            if (colonIdx <= 0) {
                out.append(line).append("\r\n")
                continue
            }
            val name = line.substring(0, colonIdx).trim()
            val value = line.substring(colonIdx + 1).trim()

            when {
                name.equals("Host", ignoreCase = true) -> {
                    out.append("Host: ").append(targetIp).append(':').append(targetPort).append("\r\n")
                }
                name.equals("Origin", ignoreCase = true) && ORIGIN_LOCAL_REGEX.matches(value) -> {
                    out.append("Origin: http://").append(targetIp).append(':').append(targetPort).append("\r\n")
                }
                name.equals("Content-Length", ignoreCase = true) -> {
                    contentLength = value.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                    out.append(line).append("\r\n")
                }
                name.equals("Transfer-Encoding", ignoreCase = true) -> {
                    if (value.contains("chunked", ignoreCase = true)) {
                        isChunked = true
                    }
                    out.append(line).append("\r\n")
                }
                name.equals("Upgrade", ignoreCase = true) -> {
                    if (value.equals("websocket", ignoreCase = true)) {
                        isUpgrade = true
                    }
                    out.append(line).append("\r\n")
                }
                else -> {
                    out.append(line).append("\r\n")
                }
            }
        }
        out.append("\r\n")
        return RewrittenHeaders(
            headerBytes = out.toString().toByteArray(Charsets.ISO_8859_1),
            contentLength = contentLength,
            isChunked = isChunked,
            isUpgrade = isUpgrade,
        )
    }

    private data class HeaderReadResult(
        val bytes: ByteArray,
        val hasCompleteHeaders: Boolean,
    )

    private inner class ProxyBufferedReader(private val input: InputStream) {
        private val buf = ByteArray(16384)
        private var pos = 0
        private var len = 0

        private fun ensureAvailable(): Boolean {
            if (pos < len) return true
            pos = 0
            len = input.read(buf)
            return len > 0
        }

        private fun readByte(): Int {
            if (!ensureAvailable()) return -1
            return buf[pos++].toInt() and 0xFF
        }

        fun readHttpHeaders(maxBytes: Int): HeaderReadResult? {
            val out = ByteArrayOutputStream(1024)
            var state = 0
            while (out.size() < maxBytes) {
                val b = readByte()
                if (b == -1) {
                    return if (out.size() == 0) null else HeaderReadResult(out.toByteArray(), false)
                }
                out.write(b)
                state = when (state) {
                    0 -> if (b == '\r'.code) 1 else 0
                    1 -> if (b == '\n'.code) 2 else if (b == '\r'.code) 1 else 0
                    2 -> if (b == '\r'.code) 3 else 0
                    3 -> if (b == '\n'.code) return HeaderReadResult(out.toByteArray(), true) else if (b == '\r'.code) 1 else 0
                    else -> 0
                }
            }
            return HeaderReadResult(out.toByteArray(), false)
        }

        fun forwardExactBytes(totalBytes: Long, output: OutputStream): Boolean {
            var remaining = totalBytes
            while (remaining > 0L) {
                if (!ensureAvailable()) return false
                val avail = len - pos
                val toWrite = minOf(avail.toLong(), remaining).toInt()
                output.write(buf, pos, toWrite)
                pos += toWrite
                remaining -= toWrite
            }
            return true
        }

        private fun readLineWithCrlf(): ByteArray? {
            val line = ByteArrayOutputStream(64)
            while (line.size() < MAX_HEADER_BYTES) {
                val b = readByte()
                if (b == -1) return if (line.size() == 0) null else line.toByteArray()
                line.write(b)
                if (b == '\n'.code) {
                    return line.toByteArray()
                }
            }
            return line.toByteArray()
        }

        fun forwardChunkedBody(output: OutputStream): Boolean {
            while (true) {
                val sizeLineBytes = readLineWithCrlf() ?: return false
                output.write(sizeLineBytes)
                val sizeLine = String(sizeLineBytes, Charsets.ISO_8859_1).trimEnd('\r', '\n')
                val hexPart = sizeLine.substringBefore(';').trim()
                val chunkSize = hexPart.toLongOrNull(16) ?: return false
                if (chunkSize == 0L) {
                    while (true) {
                        val trailer = readLineWithCrlf() ?: return false
                        output.write(trailer)
                        if (trailer.size == 2 && trailer[0] == '\r'.code.toByte() && trailer[1] == '\n'.code.toByte()) {
                            return true
                        }
                        if (trailer.size == 1 && trailer[0] == '\n'.code.toByte()) {
                            return true
                        }
                    }
                }
                if (!forwardExactBytes(chunkSize, output)) return false
                val crlf = readLineWithCrlf() ?: return false
                output.write(crlf)
            }
        }

        fun copyRemainingTo(output: OutputStream) {
            if (pos < len) {
                output.write(buf, pos, len - pos)
                output.flush()
                pos = len
            }
            while (scope.isActive) {
                val read = input.read(buf)
                if (read == -1) break
                output.write(buf, 0, read)
                output.flush()
            }
        }
    }

    private fun trackSocket(socket: Socket) {
        synchronized(socketLock) {
            activeSockets.add(socket)
        }
    }

    private fun untrackSocket(socket: Socket?) {
        if (socket != null) {
            synchronized(socketLock) {
                activeSockets.remove(socket)
            }
        }
    }

    private fun closeQuietly(socket: Socket?) {
        try {
            socket?.close()
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun stop() {
        logInfo("Stopping LocalTcpProxyServer on port $localPort")
        scope.cancel()
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null

        val socketsSnapshot = synchronized(socketLock) {
            val copy = activeSockets.toList()
            activeSockets.clear()
            copy
        }
        socketsSnapshot.forEach { closeQuietly(it) }
        executor.shutdownNow()
        localPort = -1
    }

    private fun logInfo(msg: String) {
        runCatching { KLog.i(TAG, msg, null) }
    }

    private fun logWarn(msg: String, e: Throwable?) {
        runCatching { KLog.w(TAG, msg, e) }
    }

    private fun logError(msg: String, e: Throwable?) {
        runCatching { KLog.e(TAG, msg, e) }
    }
}
