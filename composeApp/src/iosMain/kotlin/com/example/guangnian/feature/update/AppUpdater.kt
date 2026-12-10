@file:OptIn(ExperimentalForeignApi::class)
package com.example.guangnian.feature.update

import androidx.compose.runtime.Composable
import kotlinx.cinterop.*
import platform.Foundation.*
import platform.UIKit.*
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

actual object AppUpdater {
    private const val PGYER_CHECK_API = "https://api.pgyer.com/apiv2/app/check"
    private const val API_KEY = "59b5cb2950f211ea6c5a08d445fe9496"
    private const val APP_KEY = "50a4e56d92d53dd0d2e98cd90fa36d12"

    actual fun getAppVersionName(): String {
        return (NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String)
            ?: "1.0.0"
    }

    @Composable
    actual fun rememberAppVersion(): String = getAppVersionName()

    actual fun checkUpdate() {
        // iOS 平台更新功能占位/暂未开启
    }

    private fun showUpdateDialog(version: String, desc: String, buildKey: String) {
        val alert = UIAlertController.alertControllerWithTitle(
            title = "发现新版本 V$version",
            message = desc.ifEmpty { "优化部分已知问题，提升用户体验。" },
            preferredStyle = UIAlertControllerStyleAlert
        )

        val updateAction = UIAlertAction.actionWithTitle("立即更新", style = UIAlertActionStyleDefault) { _ ->
            val installUrlString = "itms-services://?action=download-manifest&url=https://www.pgyer.com/app/plist/$buildKey"
            val installUrl = NSURL.URLWithString(installUrlString)
            if (installUrl != null) {
                UIApplication.sharedApplication.openURL(installUrl)
            }
        }

        val cancelAction = UIAlertAction.actionWithTitle("稍后更新", style = UIAlertActionStyleCancel, handler = null)

        alert.addAction(cancelAction)
        alert.addAction(updateAction)

        val window = UIApplication.sharedApplication.windows.firstOrNull { (it as? UIWindow)?.isKeyWindow() == true } as? UIWindow
            ?: UIApplication.sharedApplication.keyWindow

        var rootViewController = window?.rootViewController
        while (rootViewController?.presentedViewController != null) {
            rootViewController = rootViewController.presentedViewController
        }
        rootViewController?.presentViewController(alert, animated = true, completion = null)
    }
}
