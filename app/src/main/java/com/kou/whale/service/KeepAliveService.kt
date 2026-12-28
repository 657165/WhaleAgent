package com.kou.whale.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.kou.whale.R
import com.kou.whale.core.Logx
import com.kou.whale.core.Settings

/**
 * 国产 ROM 上进程权重太低会被杀。一个低优先级常驻通知能把权重拉高，
 * targetSdk 29 下通知权限是默认授予的，不需要额外申请。
 *
 * 注意：这个服务必须「早于无障碍」起来。以前只有 onServiceConnected 里才启动，
 * 结果无障碍一掉线保活就跟着没了，进程权重塌回最低，更容易被彻底冻结 ——
 * 所以 App 启动和开机广播也会调 sync()。
 */
class KeepAliveService : Service() {

    companion object {
        private const val CHANNEL = "whale_alive"
        private const val ID = 1001

        fun start(ctx: Context) {
            runCatching {
                ContextCompat.startForegroundService(ctx, Intent(ctx, KeepAliveService::class.java))
            }.onFailure { Logx.e("Alive", "启动保活服务失败", it) }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.stopService(Intent(ctx, KeepAliveService::class.java)) }
        }

        /** 按设置决定启停。任何地方都可以调，重复 start 只会刷新通知，不会叠加。 */
        fun sync(ctx: Context) {
            if (Settings.of(ctx).keepAliveNotification) start(ctx) else stop(ctx)
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, "常驻运行", NotificationManager.IMPORTANCE_MIN).apply {
                        setShowBadge(false)
                        enableLights(false)
                        enableVibration(false)
                    }
                )
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 无障碍没连上时通知文案要说实话，别让人以为悬浮鲸鱼已经在
        val live = AgentAccessibilityService.alive
        val n: Notification = runCatching {
            NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(if (live) "小鲸鱼娘在待命" else "小鲸鱼娘在等无障碍授权")
                .setContentText(
                    if (live) "点悬浮的鲸鱼跟我说话"
                    else "去「设置 › 无障碍 › 已下载的服务」把「小鲸鱼娘」打开"
                )
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setSilent(true)
                .build()
        }.getOrElse {
            NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_launcher_foreground).build()
        }
        runCatching { startForeground(ID, n) }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
