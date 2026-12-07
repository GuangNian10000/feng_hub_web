package com.example.guangnian.core.network

import com.example.guangnian.core.utils.KLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * 本地双向 TCP 代理转发服务。
 * 将监听在 127.0.0.1:<localPort> 的 TCP 连接透明转发到 <targetIp>:<targetPort>。
 * 用于将非安全上下文的 HTTP 地址转为 127.0.0.1，使 Chromium WebView 认定为 Secure Context，
 * 从而正常支持 Web 音频/麦克风 (getUserMedia / Speech API) 等安全限制 API。
 */
class LocalTcpProxyServer(
    val targetIp: String,
    val targetPort: Int,
) {
    private companion object {
        private const val TAG = "LocalTcpProxyServer"
    }

    private var serverSocket: ServerSocket? = null
    var localPort: Int = -1
        private set

    private val scope = CoroutineScope(Dispatchers.IO + Job())
    private val activeSockets = mutableSetOf<Socket>()

    @Synchronized
    fun start(): Int {
        if (serverSocket != null && !serverSocket!!.isClosed) {
            return localPort
        }

        val preferredPort = 18000 + (targetPort % 10000)
        try {
            val server = try {
                ServerSocket(preferredPort, 50, InetAddress.getByName("127.0.0.1"))
            } catch (_: Exception) {
                ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
            }
            serverSocket = server
            localPort = server.localPort
            KLog.i(TAG, "LocalTcpProxyServer started at 127.0.0.1:$localPort -> $targetIp:$targetPort", null)

            scope.launch {
                acceptLoop(server)
            }
        } catch (e: Exception) {
            KLog.e(TAG, "Failed to start LocalTcpProxyServer", e)
        }
        return localPort
    }

    private suspend fun acceptLoop(server: ServerSocket) {
        while (scope.isActive && !server.isClosed) {
            try {
                val clientSocket = withContext(Dispatchers.IO) { server.accept() }
                trackSocket(clientSocket)
                scope.launch {
                    handleConnection(clientSocket)
                }
            } catch (e: Exception) {
                if (server.isClosed) break
                KLog.w(TAG, "Error accepting local proxy connection: ${e.message}", e)
            }
        }
    }

    private suspend fun handleConnection(clientSocket: Socket) {
        var targetSocket: Socket? = null
        try {
            clientSocket.tcpNoDelay = true
            targetSocket = withContext(Dispatchers.IO) {
                Socket().apply {
                    tcpNoDelay = true
                    connect(InetSocketAddress(targetIp, targetPort), 5000)
                }
            }
            trackSocket(targetSocket)

            val clientToTarget = scope.launch {
                pipeClientToTarget(clientSocket.getInputStream(), targetSocket.getOutputStream())
            }
            val targetToClient = scope.launch {
                pipeStreams(targetSocket.getInputStream(), clientSocket.getOutputStream())
            }

            clientToTarget.join()
            targetToClient.join()
        } catch (e: Exception) {
            KLog.w(TAG, "Proxy forwarding connection interrupted: ${e.message}", null)
        } finally {
            closeQuietly(clientSocket)
            closeQuietly(targetSocket)
            untrackSocket(clientSocket)
            untrackSocket(targetSocket)
        }
    }

    private fun pipeClientToTarget(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(8192)
        val hostRegex = Regex("""(?i)Host:\s*(127\.0\.0\.1|localhost)(:\d+)?""")
        val targetHostHeader = "Host: $targetIp:$targetPort"
        var isHeaderStage = true

        try {
            var read: Int
            while (input.read(buffer).also { read = it } != -1) {
                if (isHeaderStage) {
                    // 使用 ISO_8859_1 保证字节 1:1 无损映射，绝不损坏非 UTF-8 二进制字节
                    val chunkString = String(buffer, 0, read, Charsets.ISO_8859_1)
                    if (chunkString.contains("Host:", ignoreCase = true)) {
                        val replacedString = hostRegex.replace(chunkString, targetHostHeader)
                        val replacedBytes = replacedString.toByteArray(Charsets.ISO_8859_1)
                        output.write(replacedBytes)
                    } else {
                        output.write(buffer, 0, read)
                    }
                    if (chunkString.contains("\r\n\r\n") || chunkString.contains("\n\n")) {
                        isHeaderStage = false
                    }
                } else {
                    // Header 解析完毕后，后续数据走纯 byte 级无损最高速管道
                    output.write(buffer, 0, read)
                }
                output.flush()
            }
        } catch (_: Exception) {
            // Socket 已关闭或传输完成
        }
    }

    private fun pipeStreams(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(8192)
        try {
            var read: Int
            while (input.read(buffer).also { read = it } != -1) {
                output.write(buffer, 0, read)
                output.flush()
            }
        } catch (_: Exception) {
            // Socket 已关闭或传输完成
        }
    }

    @Synchronized
    private fun trackSocket(socket: Socket) {
        activeSockets.add(socket)
    }

    @Synchronized
    private fun untrackSocket(socket: Socket?) {
        if (socket != null) {
            activeSockets.remove(socket)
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
        KLog.i(TAG, "Stopping LocalTcpProxyServer on port $localPort", null)
        scope.cancel()
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null

        activeSockets.forEach { closeQuietly(it) }
        activeSockets.clear()
        localPort = -1
    }
}
