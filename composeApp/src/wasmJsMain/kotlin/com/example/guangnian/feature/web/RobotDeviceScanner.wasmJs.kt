package com.example.guangnian.feature.web

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

actual class RobotDeviceScanner {
    actual suspend fun scan(timeoutMs: Long): DiscoveredRobotDevice? {
        return null
    }
}

@Composable
actual fun rememberRobotDeviceScanner(): RobotDeviceScanner {
    return remember { RobotDeviceScanner() }
}
