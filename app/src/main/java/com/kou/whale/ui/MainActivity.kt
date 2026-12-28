package com.kou.whale.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings as ASettings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.kou.whale.core.AgentBus
import com.kou.whale.core.Capability
import com.kou.whale.core.Memory
import com.kou.whale.core.RomGuide
import com.kou.whale.core.Settings
import com.kou.whale.service.AgentAccessibilityService
import com.kou.whale.service.KeepAliveService

class MainActivity : Activity() {

    private lateinit var statusCard: LinearLayout
    private lateinit var scope: kotlinx.coroutines.CoroutineScope

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        scope = kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main
        )
        AgentBus.init(applicationContext)
        Memory.init(applicationContext)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@MainActivity, 18), Ui.dp(this@MainActivity, 28), Ui.dp(this@MainActivity, 18), Ui.dp(this@MainActivity, 28))
        }

        // 头像 + 标题
        val head = Ui.row(this)
        val avatar = android.widget.ImageView(this).apply {
            setImageResource(com.kou.whale.R.drawable.whale_face)
            background = Ui.round(Color.WHITE, 26, this@MainActivity, 2, Color.parseColor("#D7E7FF"))
            clipToOutline = true
        }
        head.addView(avatar, LinearLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52)))
        val titleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleBox.addView(Ui.text(this, "小鲸鱼娘", 21f, Color.parseColor("#12243D"), bold = true))
        titleBox.addView(Ui.text(this, "能看见屏幕，也能替你动手", 12.5f, Color.parseColor("#6B7C93")))
        head.addView(titleBox, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = Ui.dp(this@MainActivity, 12) })
        body.addView(head, Ui.lpMatch().apply { bottomMargin = Ui.dp(this@MainActivity, 18) })

        // 状态卡
        statusCard = Ui.card(this)
        body.addView(statusCard, Ui.lpMatch().apply { bottomMargin = Ui.dp(this@MainActivity, 16) })

        // 主按钮
        body.addView(
            button("跟我说话", primary = true) {
                startActivity(Intent(this, ChatActivity::class.java))
            },
            Ui.lpMatch().apply { bottomMargin = Ui.dp(this@MainActivity, 10) }
        )
        body.addView(
            button("授权引导（国产手机必看）") {
                startActivity(Intent(this, GuideActivity::class.java))
            },
            Ui.lpMatch().apply { bottomMargin = Ui.dp(this@MainActivity, 10) }
        )
        val row = Ui.row(this)
        row.addView(
            button("设置") { startActivity(Intent(this, SettingsActivity::class.java)) },
            LinearLayout.LayoutParams(0, Ui.dp(this, 46), 1f).apply { rightMargin = Ui.dp(this@MainActivity, 8) }
        )
        row.addView(
            button("日志") { startActivity(Intent(this, LogActivity::class.java)) },
            LinearLayout.LayoutParams(0, Ui.dp(this, 46), 1f)
        )
        body.addView(row, Ui.lpMatch().apply { bottomMargin = Ui.dp(this@MainActivity, 16) })

        body.addView(
            Ui.text(
                this,
                "长按悬浮的鲸鱼＝急停，拖她可以换位置，点她跟我说话。",
                12f,
                Color.parseColor("#6B7C93")
            )
        )

        setContentView(ScrollView(this).apply { addView(body) })
        maybeRunIntentTask(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        maybeRunIntentTask(intent)
    }

    /** adb 用：am start -n com.kou.whale/.ui.MainActivity --es task "把 WLAN 关掉" */
    private fun maybeRunIntentTask(i: Intent?) {
        if (i == null) return
        // 允许 adb 预置模型配置：--es baseUrl ... --es apiKey ... --es model ...
        val b = i.getStringExtra(EXTRA_BASE_URL)
        val k = i.getStringExtra(EXTRA_API_KEY)
        val m = i.getStringExtra(EXTRA_MODEL)
        if (b != null || k != null || m != null) {
            val st = Settings.of(this)
            if (b != null) st.baseUrl = b
            if (k != null) st.apiKey = k
            if (m != null) st.model = m
            Toast.makeText(this, "模型配置已写入", Toast.LENGTH_SHORT).show()
            refreshStatus()
        }
        val t = i.getStringExtra(EXTRA_TASK)?.trim().orEmpty()
        if (t.isEmpty()) return
        val svc = AgentAccessibilityService.instance
        if (svc == null) {
            Toast.makeText(this, "无障碍没开，跑不了", Toast.LENGTH_LONG).show()
            return
        }
        svc.engine.start(t)
        finish()
    }

    companion object {
        const val EXTRA_TASK = "task"
        const val EXTRA_BASE_URL = "baseUrl"
        const val EXTRA_API_KEY = "apiKey"
        const val EXTRA_MODEL = "model"
    }

    override fun onResume() {
        super.onResume()
        // 从设置页回来时把「待命通知」开关同步一次（关了要真停，开了要真起）
        KeepAliveService.sync(this)
        refreshStatus()
    }

    private fun refreshStatus() {
        val c = statusCard
        c.removeAllViews()

        val connected = AgentAccessibilityService.alive
        val enabledInSystem = RomGuide.accessibilityEnabled(this)

        val head = Ui.row(this)
        head.addView(
            Ui.text(
                this,
                if (connected) "● 无障碍已连接" else if (enabledInSystem) "◌ 已授权但还没连上" else "○ 无障碍未开启",
                14.5f,
                Color.parseColor(if (connected) "#2FA36B" else "#E2503F"),
                bold = true
            ),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        if (!connected) {
            head.addView(
                Ui.text(this, "去开启 ›", 13.5f, Color.parseColor("#2B6CE8"), bold = true).apply {
                    setPadding(Ui.dp(this@MainActivity, 10), Ui.dp(this@MainActivity, 4), 0, Ui.dp(this@MainActivity, 4))
                    setOnClickListener { openAccessibility() }
                }
            )
        }
        c.addView(head, Ui.lpMatch().apply { bottomMargin = Ui.dp(this@MainActivity, 10) })

        c.addView(line("设备", Capability.summary()))
        c.addView(line("看图", if (Capability.canScreenshot) "支持截图（API 30+）" else "不支持截图，只读界面元素"))
        val s = Settings.of(this)
        c.addView(
            line(
                "模型",
                if (s.isConfigured()) "${s.model} @ ${s.baseUrl}" else "未配置 · 去设置里填"
            )
        )
        c.addView(line("步数上限", "${s.maxSteps} 步 / ${s.taskTimeoutSec / 60} 分钟"))
        c.addView(
            line(
                "确认强度",
                when (s.guardMode) {
                    Settings.GUARD_STRICT -> "严格 · 每一步都问"
                    Settings.GUARD_FULL -> "完全放权 · 密码框仍不碰"
                    else -> "推荐 · 花钱/删除/授权才问"
                },
                if (s.guardMode == Settings.GUARD_FULL) Color.parseColor("#E2503F") else Color.parseColor("#12243D")
            )
        )
        c.addView(
            line(
                "记忆",
                if (!s.memoryEnabled) "关（不记偏好）"
                else if (Memory.isEmpty()) "开 · 还什么都没记"
                else "开 · ${Memory.size()} 条"
            )
        )
        c.addView(
            line(
                "电池优化",
                if (RomGuide.batteryOptimizationIgnored(this)) "已忽略（好）" else "未忽略（国产 ROM 建议关掉）"
            )
        )
        c.addView(line("待命通知", if (s.keepAliveNotification) "开" else "关"))

        if (!connected) {
            c.addView(
                Ui.text(
                    this,
                    if (enabledInSystem) "系统里已勾选，但服务没连上。把开关关掉再打开一次。"
                    else "去「设置 › 无障碍 › 已下载的服务 › 小鲸鱼娘」打开。",
                    12.5f,
                    Color.parseColor("#E2503F")
                ).apply { setPadding(0, Ui.dp(this@MainActivity, 8), 0, 0) }
            )
        }
    }

    private fun line(k: String, v: String, vColor: Int = Color.parseColor("#12243D")): View {
        val row = Ui.row(this)
        row.addView(Ui.text(this, k, 12.5f, Color.parseColor("#6B7C93")), LinearLayout.LayoutParams(Ui.dp(this, 72), -2))
        row.addView(Ui.text(this, v, 12.5f, vColor), LinearLayout.LayoutParams(0, -2, 1f))
        row.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4))
        return row
    }

    private fun button(label: String, primary: Boolean = false, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 14.5f
            gravity = Gravity.CENTER
            setTextColor(if (primary) Color.WHITE else Color.parseColor("#2B6CE8"))
            background = if (primary) Ui.round(Color.parseColor("#2B6CE8"), 14, this@MainActivity)
            else Ui.round(Color.WHITE, 14, this@MainActivity, 1, Color.parseColor("#C9DDFB"))
            setPadding(Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 12), Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 12))
            setOnClickListener { onClick() }
        }

    private fun openAccessibility() {
        runCatching {
            startActivity(Intent(ASettings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(this, "找到「小鲸鱼娘」并打开", Toast.LENGTH_LONG).show()
        }
    }
}
