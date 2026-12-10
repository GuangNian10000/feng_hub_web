package com.example.guangnian.feature.update

import androidx.compose.runtime.Composable

actual object AppUpdater {
    actual fun checkUpdate() {
        // Web 平台始终通过浏览器访问最新部署版本，无需客户端 APK 更新机制
    }

    actual fun getAppVersionName(): String = "1.0.0"

    @Composable
    actual fun rememberAppVersion(): String = getAppVersionName()
}
