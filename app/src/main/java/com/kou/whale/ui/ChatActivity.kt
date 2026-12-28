package com.kou.whale.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.kou.whale.R
import com.kou.whale.core.AgentBus
import com.kou.whale.core.Capability
import com.kou.whale.core.Role
import com.kou.whale.core.ChatMessage
import com.kou.whale.core.Settings
import com.kou.whale.service.AgentAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class ChatActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var msgsBox: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var statusLine: TextView
    private lateinit var stopBtn: TextView

    private val presets = listOf(
        "把 WLAN 关掉",
        "打开计算器算 12×34",
        "去设置看看还剩多少存储",
        "回到桌面"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AgentBus.init(applicationContext)

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#40000000"))
            setOnClickListener { finish() }
        }

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F7FAFF"))
                cornerRadii = floatArrayOf(
                    Ui.dp(this@ChatActivity, 22).toFloat(), Ui.dp(this@ChatActivity, 22).toFloat(),
                    Ui.dp(this@ChatActivity, 22).toFloat(), Ui.dp(this@ChatActivity, 22).toFloat(),
                    0f, 0f, 0f, 0f
                )
            }
            setOnClickListener { }
            setPadding(Ui.dp(this@ChatActivity, 16), Ui.dp(this@ChatActivity, 14), Ui.dp(this@ChatActivity, 16), Ui.dp(this@ChatActivity, 12))
        }

        // 头部
        val head = Ui.row(this)
        val avatar = android.widget.ImageView(this).apply {
            setImageResource(R.drawable.whale_face)
            background = Ui.round(Color.WHITE, 18, this@ChatActivity, 1, Color.parseColor("#D7E7FF"))
            clipToOutline = true
        }
        head.addView(avatar, LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)))
        val titleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleBox.addView(Ui.text(this, "小鲸鱼娘", 15f, Color.parseColor("#12243D"), bold = true))
        statusLine = Ui.text(this, "", 11f, Color.parseColor("#6B7C93"))
        titleBox.addView(statusLine)
        head.addView(titleBox, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = Ui.dp(this@ChatActivity, 10) })

        stopBtn = Ui.text(this, "停", 13f, Color.parseColor("#E2503F")).apply {
            setPadding(Ui.dp(this@ChatActivity, 12), Ui.dp(this@ChatActivity, 6), Ui.dp(this@ChatActivity, 12), Ui.dp(this@ChatActivity, 6))
            background = Ui.round(Color.parseColor("#FDECEA"), 12, this@ChatActivity)
            setOnClickListener {
                AgentAccessibilityService.instance?.stopAgent("被你叫停了")
                Toast.makeText(this@ChatActivity, "已叫停", Toast.LENGTH_SHORT).show()
            }
        }
        head.addView(stopBtn, LinearLayout.LayoutParams(-2, -2))
        head.addView(
            Ui.text(this, "  收起", 13f, Color.parseColor("#6B7C93")).apply {
                setPadding(Ui.dp(this@ChatActivity, 8), Ui.dp(this@ChatActivity, 6), Ui.dp(this@ChatActivity, 4), Ui.dp(this@ChatActivity, 6))
                setOnClickListener { finish() }
            }
        )
        panel.addView(head, Ui.lpMatch().apply { bottomMargin = Ui.dp(this@ChatActivity, 8) })

        // 消息区
        msgsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, Ui.dp(this@ChatActivity, 4), 0, Ui.dp(this@ChatActivity, 8))
        }
        scroll = ScrollView(this).apply {
            addView(msgsBox)
            isFillViewport = false
        }
        panel.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // 输入区
        val inputRow = Ui.row(this)
        input = EditText(this).apply {
            hint = "说点什么，比如：把亮度调到最低"
            textSize = 14f
            setTextColor(Color.parseColor("#12243D"))
            setHintTextColor(Color.parseColor("#9AA9BC"))
            background = Ui.round(Color.WHITE, 14, this@ChatActivity, 1, Color.parseColor("#DCE7F6"))
            setPadding(Ui.dp(this@ChatActivity, 14), Ui.dp(this@ChatActivity, 10), Ui.dp(this@ChatActivity, 14), Ui.dp(this@ChatActivity, 10))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 4
        }
        inputRow.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        val send = Ui.text(this, "发", 14f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            background = Ui.round(Color.parseColor("#2B6CE8"), 14, this@ChatActivity)
            setPadding(Ui.dp(this@ChatActivity, 18), Ui.dp(this@ChatActivity, 11), Ui.dp(this@ChatActivity, 18), Ui.dp(this@ChatActivity, 11))
            setOnClickListener { sendNow() }
        }
        inputRow.addView(send, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = Ui.dp(this@ChatActivity, 8) })
        panel.addView(inputRow, Ui.lpMatch().apply { topMargin = Ui.dp(this@ChatActivity, 6) })

        val h = (resources.displayMetrics.heightPixels * 0.72f).toInt()
        root.addView(panel, FrameLayout.LayoutParams(-1, h, Gravity.BOTTOM))
        setContentView(root)

        renderAll()
        scope.launch {
            AgentBus.flow.collect { m -> append(m); scrollDown() }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        scrollDown()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun refreshStatus() {
        val s = Settings.of(this)
        val acc = if (AgentAccessibilityService.alive) "无障碍 ✓" else "无障碍 ✗"
        val see = if (Capability.canScreenshot) "可看图" else "只读元素"
        val full = s.guardMode == Settings.GUARD_FULL
        statusLine.text = "$acc · $see · ${s.model}${if (full) " · 全权" else ""}"
        statusLine.setTextColor(
            if (full) Color.parseColor("#E2503F") else Color.parseColor("#6B7C93")
        )
        stopBtn.visibility = if (AgentBus.running) View.VISIBLE else View.GONE
    }

    private fun sendNow() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        val svc = AgentAccessibilityService.instance
        if (svc == null) {
            Toast.makeText(this, "无障碍没开，我动不了。先去开启。", Toast.LENGTH_LONG).show()
            return
        }
        if (AgentBus.running) {
            Toast.makeText(this, "还在忙上一个", Toast.LENGTH_SHORT).show()
            return
        }
        if (!Settings.of(this).isConfigured()) {
            Toast.makeText(this, "先配模型", Toast.LENGTH_SHORT).show()
            startActivity(Intent(this, SettingsActivity::class.java))
            return
        }
        input.setText("")
        svc.engine.start(t)
        Toast.makeText(this, "缩下去看它干", Toast.LENGTH_SHORT).show()
        finish()
    }

    // ------------------------------------------------------------- render

    private fun renderAll() {
        msgsBox.removeAllViews()
        val recent = AgentBus.messages.takeLast(60)
        if (recent.isEmpty()) {
            msgsBox.addView(
                Ui.text(this, "说一句话，我就自己动手。可以试试：", 12.5f, Color.parseColor("#6B7C93")).apply {
                    setPadding(0, Ui.dp(this@ChatActivity, 8), 0, Ui.dp(this@ChatActivity, 8))
                }
            )
            presets.forEach { p ->
                msgsBox.addView(
                    Ui.text(this, p, 13f, Color.parseColor("#2B6CE8")).apply {
                        background = Ui.round(Color.WHITE, 12, this@ChatActivity, 1, Color.parseColor("#C9DDFB"))
                        setPadding(Ui.dp(this@ChatActivity, 12), Ui.dp(this@ChatActivity, 8), Ui.dp(this@ChatActivity, 12), Ui.dp(this@ChatActivity, 8))
                        setOnClickListener { input.setText(p); sendNow() }
                    },
                    LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = Ui.dp(this@ChatActivity, 8) }
                )
            }
            return
        }
        recent.forEach { append(it) }
        scrollDown()
    }

    private fun append(m: ChatMessage) {
        when (m.role) {
            Role.USER -> {
                val tv = Ui.text(this, m.text, 14f, Color.WHITE).apply {
                    background = Ui.round(Color.parseColor("#2B6CE8"), 14, this@ChatActivity)
                    setPadding(Ui.dp(this@ChatActivity, 13), Ui.dp(this@ChatActivity, 9), Ui.dp(this@ChatActivity, 13), Ui.dp(this@ChatActivity, 9))
                }
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
                col.addView(tv, LinearLayout.LayoutParams(-2, -2))
                col.addView(timeLabel(m.ts, alignEnd = true), LinearLayout.LayoutParams(-2, -2))
                val wrap = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
                wrap.addView(col, LinearLayout.LayoutParams(-2, -2))
                msgsBox.addView(wrap, Ui.lpMatch().apply { topMargin = Ui.dp(this@ChatActivity, 6) })
            }

            Role.WHALE -> {
                val wrap = Ui.row(this)
                val face = android.widget.ImageView(this).apply {
                    setImageResource(R.drawable.whale_face)
                    background = Ui.round(Color.WHITE, 14, this@ChatActivity, 1, Color.parseColor("#D7E7FF"))
                    clipToOutline = true
                }
                wrap.addView(face, LinearLayout.LayoutParams(Ui.dp(this, 28), Ui.dp(this, 28)))
                val tv = Ui.text(this, m.text, 14f, Color.parseColor("#12243D")).apply {
                    background = Ui.round(Color.WHITE, 14, this@ChatActivity, 1, Color.parseColor("#E3ECF9"))
                    setPadding(Ui.dp(this@ChatActivity, 13), Ui.dp(this@ChatActivity, 9), Ui.dp(this@ChatActivity, 13), Ui.dp(this@ChatActivity, 9))
                }
                wrap.addView(tv, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = Ui.dp(this@ChatActivity, 8) })
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                col.addView(wrap, LinearLayout.LayoutParams(-2, -2))
                col.addView(timeLabel(m.ts, alignEnd = false), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = Ui.dp(this@ChatActivity, 36) })
                msgsBox.addView(col, Ui.lpMatch().apply { topMargin = Ui.dp(this@ChatActivity, 6) })
            }

            Role.ACTION -> {
                val color = when (m.tag) {
                    "fail" -> "#E2503F"
                    "warn" -> "#C98A2B"
                    else -> "#8C9AAD"
                }
                msgsBox.addView(
                    Ui.text(this, m.text, 11.5f, Color.parseColor(color)).apply {
                        setPadding(Ui.dp(this@ChatActivity, 36), Ui.dp(this@ChatActivity, 3), 0, 0)
                    },
                    Ui.lpMatch()
                )
            }

            Role.SYSTEM -> {
                msgsBox.addView(
                    Ui.text(this, m.text, 11.5f, Color.parseColor("#9AA9BC")).apply {
                        gravity = Gravity.CENTER
                        setPadding(0, Ui.dp(this@ChatActivity, 8), 0, Ui.dp(this@ChatActivity, 2))
                    },
                    Ui.lpMatch()
                )
            }
        }
        if (AgentBus.running != (stopBtn.visibility == View.VISIBLE)) refreshStatus()
    }

    private fun timeLabel(ts: Long, alignEnd: Boolean): android.widget.TextView =
        Ui.text(this, java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ts)), 10f, Color.parseColor("#9AA9BC")).apply {
            gravity = if (alignEnd) Gravity.END else Gravity.START
        }

    private fun scrollDown() {
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }
}
