package com.example.guangnian.core.network

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LocalTcpProxyServerTest {

    @Test
    fun keepAliveRewritesHostAndOriginAcrossMultipleRequests() {
        val observedHosts = CopyOnWriteArrayList<String>()
        val observedOrigins = CopyOnWriteArrayList<String>()

        val upstream = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val upstreamThread = thread(isDaemon = true) {
            try {
                upstream.accept().use { sock ->
                    val input = sock.getInputStream()
                    val output = sock.getOutputStream()
                    val reader = BufferedReader(InputStreamReader(input, Charsets.ISO_8859_1))

                    repeat(2) { idx ->
                        val requestLine = reader.readLine() ?: return@use
                        var contentLen = 0
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            when {
                                line.startsWith("Host:", ignoreCase = true) ->
                                    observedHosts.add(line.substringAfter(':').trim())
                                line.startsWith("Origin:", ignoreCase = true) ->
                                    observedOrigins.add(line.substringAfter(':').trim())
                                line.startsWith("Content-Length:", ignoreCase = true) ->
                                    contentLen = line.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                        }
                        if (contentLen > 0) {
                            val chars = CharArray(contentLen)
                            var read = 0
                            while (read < contentLen) {
                                val n = reader.read(chars, read, contentLen - read)
                                if (n == -1) break
                                read += n
                            }
                        }
                        val body = """{"ok":true,"idx":$idx,"req":"$requestLine"}"""
                        val resp = buildString {
                            append("HTTP/1.1 200 OK\r\n")
                            append("Content-Type: application/json\r\n")
                            append("Content-Length: ${body.toByteArray().size}\r\n")
                            append("\r\n")
                            append(body)
                        }
                        output.write(resp.toByteArray(Charsets.ISO_8859_1))
                        output.flush()
                    }
                }
            } catch (_: Exception) {
            }
        }

        val proxy = LocalTcpProxyServer("127.0.0.1", upstream.localPort)
        val proxyPort = proxy.start()
        assertTrue(proxyPort > 0)

        try {
            Socket("127.0.0.1", proxyPort).use { client ->
                client.soTimeout = 3000
                val out = client.getOutputStream()
                val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.ISO_8859_1))

                val req1 = "GET /api/robot/pointcloud HTTP/1.1\r\n" +
                    "Host: 127.0.0.1:$proxyPort\r\n" +
                    "Origin: http://127.0.0.1:$proxyPort\r\n" +
                    "Connection: keep-alive\r\n\r\n"
                out.write(req1.toByteArray(Charsets.ISO_8859_1))
                out.flush()

                val resp1 = readHttpResponse(reader)
                assertTrue(resp1.contains(""""idx":0"""))

                val body2 = """{"kind":"arm","value":25}"""
                val req2 = "POST /api/robot/execute HTTP/1.1\r\n" +
                    "Host: 127.0.0.1:$proxyPort\r\n" +
                    "Origin: http://127.0.0.1:$proxyPort\r\n" +
                    "Content-Length: ${body2.toByteArray().size}\r\n" +
                    "Connection: keep-alive\r\n\r\n$body2"
                out.write(req2.toByteArray(Charsets.ISO_8859_1))
                out.flush()

                val resp2 = readHttpResponse(reader)
                assertTrue(resp2.contains(""""idx":1"""))
            }

            assertEquals(
                listOf("127.0.0.1:${upstream.localPort}", "127.0.0.1:${upstream.localPort}"),
                observedHosts
            )
            assertEquals(
                listOf("http://127.0.0.1:${upstream.localPort}", "http://127.0.0.1:${upstream.localPort}"),
                observedOrigins
            )
        } finally {
            proxy.stop()
            upstream.close()
            upstreamThread.join(1000)
        }
    }

    @Test
    fun upstreamClosePropagatesImmediatelyToClientSocket() {
        val upstream = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val upstreamThread = thread(isDaemon = true) {
            try {
                upstream.accept().use { sock ->
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.ISO_8859_1))
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val resp = "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok"
                    sock.getOutputStream().write(resp.toByteArray(Charsets.ISO_8859_1))
                    sock.getOutputStream().flush()
                    // 模拟 Node.js keepAliveTimeout 到期主动关闭上游连接
                }
            } catch (_: Exception) {
            }
        }

        val proxy = LocalTcpProxyServer("127.0.0.1", upstream.localPort)
        val proxyPort = proxy.start()

        try {
            Socket("127.0.0.1", proxyPort).use { client ->
                client.soTimeout = 2000
                client.getOutputStream().write(
                    "GET /api/robot/status HTTP/1.1\r\nHost: 127.0.0.1:$proxyPort\r\n\r\n".toByteArray()
                )
                client.getOutputStream().flush()
                val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.ISO_8859_1))
                val resp = readHttpResponse(reader)
                assertEquals("ok", resp)

                // 上游关闭后，代理应立即关闭本地客户端 socket（读到 EOF 或重置），不能挂死在连接池里
                val eof = client.getInputStream().read()
                assertEquals(-1, eof)
            }
        } finally {
            proxy.stop()
            upstream.close()
            upstreamThread.join(1000)
        }
    }

    @Test
    fun websocketUpgradeSwitchesToBidirectionalRawPassthrough() {
        val upstream = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val upstreamThread = thread(isDaemon = true) {
            try {
                upstream.accept().use { sock ->
                    val input = sock.getInputStream()
                    val output = sock.getOutputStream()
                    val reader = BufferedReader(InputStreamReader(input, Charsets.ISO_8859_1))
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    output.write(
                        ("HTTP/1.1 101 Switching Protocols\r\n" +
                            "Upgrade: websocket\r\n" +
                            "Connection: Upgrade\r\n\r\n").toByteArray(Charsets.ISO_8859_1)
                    )
                    output.flush()

                    // 回显客户端发来的任意原始字节（模拟 WebSocket 帧双向转发）
                    val buf = ByteArray(64)
                    val n = input.read(buf)
                    if (n > 0) {
                        output.write(buf, 0, n)
                        output.flush()
                    }
                }
            } catch (_: Exception) {
            }
        }

        val proxy = LocalTcpProxyServer("127.0.0.1", upstream.localPort)
        val proxyPort = proxy.start()

        try {
            Socket("127.0.0.1", proxyPort).use { client ->
                client.soTimeout = 3000
                val out = client.getOutputStream()
                val inp = client.getInputStream()

                val upgradeReq = "GET /ws?role=mobile HTTP/1.1\r\n" +
                    "Host: 127.0.0.1:$proxyPort\r\n" +
                    "Origin: http://127.0.0.1:$proxyPort\r\n" +
                    "Upgrade: websocket\r\n" +
                    "Connection: Upgrade\r\n\r\n"
                out.write(upgradeReq.toByteArray(Charsets.ISO_8859_1))
                out.flush()

                val headerBuf = ByteArray(256)
                val headerLen = inp.read(headerBuf)
                val headerStr = String(headerBuf, 0, headerLen, Charsets.ISO_8859_1)
                assertTrue(headerStr.contains("101 Switching Protocols"))

                val payload = byteArrayOf(0x81.toByte(), 0x04, 0x70, 0x69, 0x6e, 0x67)
                out.write(payload)
                out.flush()

                val echo = ByteArray(payload.size)
                var got = 0
                while (got < echo.size) {
                    val r = inp.read(echo, got, echo.size - got)
                    if (r == -1) break
                    got += r
                }
                assertEquals(payload.toList(), echo.toList())
            }
        } finally {
            proxy.stop()
            upstream.close()
            upstreamThread.join(1000)
        }
    }

    private fun readHttpResponse(reader: BufferedReader): String {
        var contentLen = 0
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                contentLen = line.substringAfter(':').trim().toIntOrNull() ?: 0
            }
        }
        val chars = CharArray(contentLen)
        var read = 0
        while (read < contentLen) {
            val n = reader.read(chars, read, contentLen - read)
            if (n == -1) break
            read += n
        }
        return String(chars, 0, read)
    }
}
