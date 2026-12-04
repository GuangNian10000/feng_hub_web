package com.example.guangnian.feature.web

import android.content.Context
import android.net.wifi.WifiManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.example.guangnian.core.utils.KLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

private val jsonParser = Json { ignoreUnknownKeys = true }

actual class RobotDeviceScanner(private val context: Context) {
    actual suspend fun scan(timeoutMs: Long): DiscoveredRobotDevice? = withContext(Dispatchers.IO) {
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = wifiManager?.createMulticastLock("fengbot_wifi_search")
        lock?.setReferenceCounted(false)

        try {
            lock?.acquire()
        } catch (e: Exception) {
            KLog.w("RobotDeviceScanner", "Acquire MulticastLock failed: ${e.message}")
        }

        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(39020))
                soTimeout = 1000
            }

            val buffer = ByteArray(2048)
            val startTime = System.currentTimeMillis()

            while (System.currentTimeMillis() - startTime < timeoutMs) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                    val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                    KLog.d("RobotDeviceScanner", "Received UDP packet: $text")

                    val payload = jsonParser.decodeFromString<FengbotWifiPayload>(text)
                    if (payload.type == "fengbot.wifi" && !payload.wifi_ip.isNullOrBlank()) {
                        val ip = payload.wifi_ip.trim()
                        val port = payload.web_port ?: 8080
                        KLog.d("RobotDeviceScanner", "Found robot device: ip=$ip, port=$port")
                        return@withContext DiscoveredRobotDevice(
                            type = payload.type,
                            wifi_ip = ip,
                            web_port = port
                        )
                    }
                } catch (_: SocketTimeoutException) {
                    // Timeout per receive call, continue loop until total timeoutMs reached
                } catch (e: Exception) {
                    KLog.w("RobotDeviceScanner", "Parsing UDP packet error: ${e.message}")
                }
            }
        } catch (e: Exception) {
            KLog.e("RobotDeviceScanner", "UDP socket error on port 39020: ${e.message}", e)
        } finally {
            try {
                socket?.close()
            } catch (_: Exception) {}
            try {
                if (lock?.isHeld == true) {
                    lock.release()
                }
            } catch (e: Exception) {
                KLog.w("RobotDeviceScanner", "Release MulticastLock failed: ${e.message}")
            }
        }

        null
    }
}

@Composable
actual fun rememberRobotDeviceScanner(): RobotDeviceScanner {
    val context = LocalContext.current.applicationContext
    return remember(context) { RobotDeviceScanner(context) }
}
