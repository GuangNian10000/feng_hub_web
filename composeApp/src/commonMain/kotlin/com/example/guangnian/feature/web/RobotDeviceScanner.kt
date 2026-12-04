package com.example.guangnian.feature.web

import androidx.compose.runtime.Composable
import kotlinx.serialization.Serializable

@Serializable
data class FengbotWifiPayload(
    val type: String? = null,
    val wifi_ip: String? = null,
    val web_port: Int? = null
)

data class DiscoveredRobotDevice(
    val type: String,
    val wifi_ip: String,
    val web_port: Int
)

expect class RobotDeviceScanner {
    suspend fun scan(timeoutMs: Long = 3000L): DiscoveredRobotDevice?
}

@Composable
expect fun rememberRobotDeviceScanner(): RobotDeviceScanner
