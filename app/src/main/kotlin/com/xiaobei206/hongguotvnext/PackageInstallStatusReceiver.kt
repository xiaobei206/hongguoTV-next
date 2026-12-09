package com.xiaobei206.hongguotvnext

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build

/**
 * Receives the asynchronous result of PackageInstaller.Session.commit().
 * The system confirmation activity is launched only for STATUS_PENDING_USER_ACTION.
 */
class PackageInstallStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SESSION_STATUS) return
        val sessionId = intent.getIntExtra(EXTRA_SESSION_ID, -1)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val statusMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirmation = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT) as? Intent
                }
                if (confirmation == null) {
                    AppUpdateManager.markSessionFailure(
                        context, sessionId,
                        "PackageInstaller 返回 STATUS_PENDING_USER_ACTION，但没有提供 EXTRA_INTENT；statusMessage=${statusMessage.orEmpty()}",
                    )
                    return
                }
                try {
                    confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(confirmation)
                    AppUpdateManager.markSessionConfirmationOpened(context, sessionId)
                } catch (error: Exception) {
                    AppUpdateManager.markSessionFailure(
                        context,
                        sessionId,
                        "PackageInstaller 确认界面无法启动：${error.javaClass.name}: ${error.message.orEmpty()}",
                    )
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                AppUpdateManager.markSessionSuccess(context, sessionId, statusMessage)
            }

            else -> {
                AppUpdateManager.markSessionFailure(
                    context,
                    sessionId,
                    "PackageInstaller 会话被拒绝：status=$status; statusMessage=${statusMessage.orEmpty()}",
                )
            }
        }
    }

    companion object {
        const val ACTION_SESSION_STATUS =
            "com.xiaobei206.hongguotvnext.action.PACKAGE_INSTALL_SESSION_STATUS"
        const val EXTRA_SESSION_ID = "package_install_session_id"
    }
}
