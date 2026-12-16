package com.example.bigping.update

import android.app.Activity
import android.app.AlertDialog
import android.widget.Toast
import kotlin.concurrent.thread

/** 更新提示 UI：检查 → 弹窗 → 下载（进度显示在弹窗里）→ 调起安装 */
object UpdatePrompt {

    /** 每次进程启动最多自动提示一次 */
    @Volatile
    private var promptedThisLaunch = false

    /** 首页启动时调用（自动检查）；silent=true 时无更新/网络异常都不打扰 */
    fun checkOnLaunch(activity: Activity) {
        if (promptedThisLaunch) return
        promptedThisLaunch = true
        checkAndPrompt(activity, silent = true)
    }

    /** 设置页"检查更新"手动触发（带详细失败原因，方便定位电视端问题） */
    fun checkManually(activity: Activity) {
        Toast.makeText(activity, "正在检查更新…", Toast.LENGTH_SHORT).show()
        thread {
            val (info, error) = UpdateChecker.checkDetailed()
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                when {
                    info != null -> showUpdateDialog(activity, info)
                    error != null -> AlertDialog.Builder(activity)
                        .setTitle("检查更新失败")
                        .setMessage("$error\n\n当前版本：v${com.example.bigping.BuildConfig.VERSION_NAME}")
                        .setPositiveButton("知道了", null)
                        .show()
                    else -> Toast.makeText(
                        activity,
                        "已是最新版本（v${com.example.bigping.BuildConfig.VERSION_NAME}）",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun checkAndPrompt(activity: Activity, silent: Boolean) {
        thread {
            val info = UpdateChecker.check()
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                when {
                    info != null -> showUpdateDialog(activity, info)
                    !silent -> Toast.makeText(activity, "已是最新版本", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showUpdateDialog(activity: Activity, info: UpdateChecker.Info) {
        val dialog = AlertDialog.Builder(activity)
            .setTitle("发现新版本 v${info.versionName}")
            .setMessage(info.notes.ifBlank { "包含最新修复" })
            .setPositiveButton("立即升级", null)
            .setNegativeButton("以后再说", null)
            .create()
        dialog.show()
        // 下载期间改弹窗文字，防止误触重复下载
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
            dialog.setMessage("正在下载… 0%")
            thread {
                try {
                    val apk = UpdateChecker.download(activity, info) { pct ->
                        activity.runOnUiThread {
                            if (!activity.isDestroyed) dialog.setMessage("正在下载… $pct%")
                        }
                    }
                    activity.runOnUiThread {
                        if (activity.isDestroyed) return@runOnUiThread
                        dialog.dismiss()
                        Toast.makeText(activity, "下载完成，请在弹出的界面确认安装", Toast.LENGTH_LONG).show()
                        UpdateChecker.install(activity, apk)
                    }
                } catch (e: Exception) {
                    activity.runOnUiThread {
                        if (activity.isDestroyed) return@runOnUiThread
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                        dialog.setMessage("下载失败：${e.message ?: "网络异常"}\n可稍后到 设置 → 检查更新 重试")
                    }
                }
            }
        }
    }
}
