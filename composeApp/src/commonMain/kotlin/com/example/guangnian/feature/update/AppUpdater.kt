package com.example.guangnian.feature.update

import androidx.compose.runtime.Composable

expect object AppUpdater {
    fun checkUpdate()
    fun getAppVersionName(): String
    @Composable
    fun rememberAppVersion(): String
}
