package com.example.guangnian.feature.update

import android.app.Activity
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.example.guangnian.feature.update.core.AppUpdateCoordinator
import com.example.guangnian.feature.update.ui.AppUpdateDialog
import java.io.File

actual object AppUpdater {
    private var activityContext: Activity? = null

    fun init(activity: Activity) {
        this.activityContext = activity
    }

    actual fun getAppVersionName(): String {
        val context = activityContext ?: return "1.0.0"
        return try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
        } catch (e: Exception) {
            "1.0.0"
        }
    }

    @Composable
    actual fun rememberAppVersion(): String {
        val context = LocalContext.current
        return remember(context) {
            try {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
            } catch (e: Exception) {
                "1.0.0"
            }
        }
    }

    actual fun checkUpdate() {
        val context = activityContext ?: return
        AppUpdateCoordinator.checkUpdate(context, object : AppUpdateCoordinator.UpdateCallback {
            override fun onNoUpdate() {
                // 已经是最新版本，默认可以不弹提示或日志记录
            }

            override fun onUpdateAvailable(
                versionName: String,
                updateDesc: String,
                isForceUpdate: Boolean,
                downloadUrl: String,
                versionNo: String,
                fileSize: Long
            ) {
                val dialog = AppUpdateDialog(context)
                dialog.show(versionName, updateDesc, isForceUpdate) {
                    AppUpdateCoordinator.startDownload(
                        context,
                        downloadUrl,
                        versionNo,
                        fileSize,
                        object : AppUpdateCoordinator.UpdateCallback {
                            override fun onNoUpdate() {}
                            override fun onUpdateAvailable(
                                versionName: String,
                                updateDesc: String,
                                isForceUpdate: Boolean,
                                downloadUrl: String,
                                versionNo: String,
                                fileSize: Long
                            ) {}

                            override fun onDownloadProgress(progress: Int) {
                                dialog.updateProgress(progress)
                            }

                            override fun onDownloadComplete(apkFile: File) {
                                dialog.dismiss()
                                AppUpdateCoordinator.installApk(context, apkFile)
                            }

                            override fun onError(errorMsg: String) {
                                dialog.dismiss()
                                Toast.makeText(context, "下载失败: $errorMsg", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                }
            }

            override fun onDownloadProgress(progress: Int) {}
            override fun onDownloadComplete(apkFile: File) {}
            override fun onError(errorMsg: String) {
                // Toast.makeText(context, errorMsg, Toast.LENGTH_SHORT).show()
            }
        })
    }
}
