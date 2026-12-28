package com.kou.whale.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings as ASettings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.kou.whale.core.Capability
import com.kou.whale.core.RomGuide
import com.kou.whale.service.AgentAccessibilityService

class GuideActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@GuideActivity, 18), Ui.dp(this@GuideActivity, 26), Ui.dp(this@GuideActivity, 18), Ui.dp(this@GuideActivity, 30))
        }
        body.addView(Ui.text(this, "授权引导", 20f, Color.parseColor("#12243D"), bold = true))
        body.addView(
            Ui.text(
                this,
                "检测到你用的是 ${Capability.romName}（${android.os.Build.VERSION.RELEASE}）。" +
                    "国产系统会主动杀掉后台的无障碍服务，下面几项缺一个都可能让她中途失联。",
                12.5f,
                Color.parseColor("#6B7C93")
            ).apply { setPadding(0, Ui.dp(this@GuideActivity, 6), 0, Ui.dp(this@GuideActivity, 14)) }
        )

        val accOn = AgentAccessibilityService.alive
        body.addView(
            stepCard(
                if (accOn) "① 无障碍服务" else "① 无障碍服务（还没开）",
                "设置 › 无障碍 › 已下载的服务 › 小鲸鱼娘",
                if (accOn) "已连接 ✓" else "必须开，不然她看不见也动不了",
                if (accOn) "#2FA36B" else "#E2503F"
            ) { startActivity(Intent(ASettings.ACTION_ACCESSIBILITY_SETTINGS)) },
            Ui.lpMatch().apply { bottomMargin = Ui.dp(this@GuideActivity, 10) }
        )

        RomGuide.steps().forEachIndexed { i, s ->
            body.addView(
                stepCard("${i + 2}. ${s.title}", s.path, s.why) { },
                Ui.lpMatch().apply { bottomMargin = Ui.dp(this@GuideActivity, 10) }
            )
        }

        val ignored = RomGuide.batteryOptimizationIgnored(this)
        body.addView(
            stepCard(
                if (ignored) "电池优化：已忽略 ✓" else "电池优化：还没忽略",
                "设置 › 应用 › 小鲸鱼娘 › 电池 › 不优化",
                if (ignored) "好" else "不关的话息屏十几分钟就可能被冻结",
                if (ignored) "#2FA36B" else "#C98A2B"
            ) { openBattery() },
            Ui.lpMatch().apply { bottomMargin = Ui.dp(this@GuideActivity, 18) }
        )

        val row = Ui.row(this)
        row.addView(btn("应用详情") { openAppDetail() }, LinearLayout.LayoutParams(0, Ui.dp(this, 46), 1f).apply { rightMargin = Ui.dp(this@GuideActivity, 8) })
        row.addView(btn("电池优化") { openBattery() }, LinearLayout.LayoutParams(0, Ui.dp(this, 46), 1f))
        body.addView(row, Ui.lpMatch())

        setContentView(ScrollView(this).apply { addView(body) })
    }

    private fun stepCard(title: String, path: String, why: String, color: String = "#2B6CE8", onClick: () -> Unit): LinearLayout {
        val c = Ui.card(this)
        c.addView(Ui.text(this, title, 14f, Color.parseColor(color), bold = true))
        if (path.isNotBlank()) {
            c.addView(
                Ui.text(this, path, 12.5f, Color.parseColor("#12243D"))
                    .apply { setPadding(0, Ui.dp(this@GuideActivity, 6), 0, 0) }
            )
        }
        if (why.isNotBlank()) {
            c.addView(
                Ui.text(this, why, 11.5f, Color.parseColor("#6B7C93"))
                    .apply { setPadding(0, Ui.dp(this@GuideActivity, 4), 0, 0) }
            )
        }
        c.setOnClickListener { onClick() }
        return c
    }

    private fun btn(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(Color.parseColor("#2B6CE8"))
        background = Ui.round(Color.WHITE, 13, this@GuideActivity, 1, Color.parseColor("#C9DDFB"))
        setOnClickListener { onClick() }
    }

    private fun openBattery() {
        runCatching {
            startActivity(Intent(ASettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }.onFailure {
            runCatching { startActivity(Intent(ASettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
        }
    }

    private fun openAppDetail() {
        runCatching {
            startActivity(Intent(ASettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }
}
