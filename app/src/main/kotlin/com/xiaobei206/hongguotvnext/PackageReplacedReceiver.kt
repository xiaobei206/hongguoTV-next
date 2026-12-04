package com.xiaobei206.hongguotvnext

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Captures a system-confirmed replacement of this installed package when update DEBUG is enabled. */
class PackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        DebugCenter.recordCritical(
            DebugCategory.UPDATE_INSTALL,
            "系统已广播 MY_PACKAGE_REPLACED；当前应用版本=${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        )
    }
}
