package com.kou.whale.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.kou.whale.core.Logx

/**
 * 开机后先把常驻通知挂上，别让进程一上来就是「可随手回收」的最低权重档。
 *
 * 注意这里不碰无障碍：普通 App 没有 WRITE_SECURE_SETTINGS，改不了
 * enabled_accessibility_services。已授权过的服务由系统在开机后自己重绑，
 * 我们只负责别让她在重绑完成之前就被 ROM 冻掉。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(ctx: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON" -> Unit
            else -> return
        }
        val app = ctx.applicationContext
        Logx.d("Boot", "开机广播 → 拉起保活")
        runCatching { KeepAliveService.sync(app) }
            .onFailure { Logx.e("Boot", "开机拉起保活失败", it) }
    }
}
