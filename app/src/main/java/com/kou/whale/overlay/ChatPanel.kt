package com.kou.whale.overlay

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.kou.whale.R
import com.kou.whale.core.AgentBus
import com.kou.whale.core.ChatMessage
import com.kou.whale.core.Logx
import com.kou.whale.core.Role
import com.kou.whale.core.Settings
import com.kou.whale.service.AgentAccessibilityService
import com.kou.whale.ui.ChatActivity
import com.kou.whale.ui.Ui
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 点鲸鱼弹出来的小聊天窗。**不再切 App**，就在当前应用上叠一层。
 *
 * 与 [OverlayManager] 的鲸鱼气泡是两个独立的窗口：
 * 气泡那个带 FLAG_NOT_FOCUSABLE（不抢焦点，才能一直飘在别人上面不捣乱），
 * 这个必须**去掉** FLAG_NOT_FOCUSABLE，否则 EditText 拿不到输入法。
 *
 * 位置故意放屏幕上部：非 Activity 窗口拿不到可靠的 IME inset，
 * ADJUST_RESIZE 对 overlay 无效，贴底一定会被键盘盖住。
 */
class ChatPanel(private val service: AgentAccessibilityService) {

    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var root: View? = null
    private var listBox: LinearLayout? = null
    private var scroll: ScrollView? = null
    private var input: EditText? = null
    private var statusLine: TextView? = null
    private var stopBtn: TextView? = null
    private var scope: CoroutineScope? = null

    /** 常见动作用点按就够，别为了打两个字去等输入法 */
    private val chips = listOf("回到桌面", "打开设置", "看看现在这屏幕", "把亮度调到最低")

    fun isShown(): Boolean = root != null

    fun toggle() {
        if (isShown()) hide() else show()
    }

    fun show() {
        if (root != null) return
        val ctx = service
        val sw = ctx.resources.displayMetrics.widthPixels
        val sh = ctx.resources.displayMetrics.heightPixels

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.round(Color.parseColor("#F7FAFF"), 20, ctx, 2, Color.parseColor("#D7E7FF"))
            setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 12), Ui.dp(ctx, 14), Ui.dp(ctx, 12))
        }

        // ---------------------------------------------------------------- 头部
        val head = Ui.row(ctx)
        head.addView(
            ImageView(ctx).apply {
                setImageResource(R.drawable.whale_face)
                background = Ui.round(Color.WHITE, 15, ctx, 1, Color.parseColor("#D7E7FF"))
                clipToOutline = true
                contentDescription = "小鲸鱼娘"
            },
            LinearLayout.LayoutParams(Ui.dp(ctx, 30), Ui.dp(ctx, 30))
        )

        val titleBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        titleBox.addView(Ui.text(ctx, "小鲸鱼娘", 14f, Color.parseColor("#12243D"), bold = true))
        statusLine = Ui.text(ctx, "", 10.5f, Color.parseColor("#6B7C93"))
        titleBox.addView(statusLine!!)
        head.addView(
            titleBox,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { leftMargin = Ui.dp(ctx, 8) }
        )

        stopBtn = Ui.text(ctx, "停", 12f, Color.parseColor("#E2503F"), bold = true).apply {
            setPadding(Ui.dp(ctx, 11), Ui.dp(ctx, 5), Ui.dp(ctx, 11), Ui.dp(ctx, 5))
            background = Ui.round(Color.parseColor("#FDECEA"), 10, ctx)
            setOnClickListener {
                service.stopAgent("被你叫停了")
                refreshStatus()
            }
        }
        head.addView(stopBtn!!, LinearLayout.LayoutParams(-2, -2))

        head.addView(
            Ui.text(ctx, "展开", 12f, Color.parseColor("#2B6CE8"), bold = true).apply {
                setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 5), Ui.dp(ctx, 8), Ui.dp(ctx, 5))
                setOnClickListener { expand() }
            }
        )
        head.addView(
            Ui.text(ctx, "×", 17f, Color.parseColor("#6B7C93")).apply {
                setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 2), Ui.dp(ctx, 2), Ui.dp(ctx, 4))
                setOnClickListener { hide() }
            }
        )
        card.addView(head, Ui.lpMatch().apply { bottomMargin = Ui.dp(ctx, 6) })

        // -------------------------------------------------------------- 消息区
        listBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, Ui.dp(ctx, 2), 0, Ui.dp(ctx, 2))
        }
        scroll = ScrollView(ctx).apply {
            addView(listBox)
            isFillViewport = false
            isVerticalScrollBarEnabled = false
        }
        card.addView(scroll!!, LinearLayout.LayoutParams(-1, (sh * 0.26f).toInt()))

        // -------------------------------------------------------------- 快捷条
        val chipRow = Ui.row(ctx)
        chips.forEach { t ->
            chipRow.addView(
                Ui.text(ctx, t, 11.5f, Color.parseColor("#2B6CE8")).apply {
                    background = Ui.round(Color.WHITE, 11, ctx, 1, Color.parseColor("#C9DDFB"))
                    setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 6), Ui.dp(ctx, 10), Ui.dp(ctx, 6))
                    setOnClickListener { send(t) }
                },
                LinearLayout.LayoutParams(-2, -2).apply { rightMargin = Ui.dp(ctx, 6) }
            )
        }
        card.addView(
            HorizontalScrollView(ctx).apply {
                isHorizontalScrollBarEnabled = false
                addView(chipRow)
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(ctx, 8) }
        )

        // -------------------------------------------------------------- 输入行
        val inputRow = Ui.row(ctx)
        input = EditText(ctx).apply {
            hint = "说点什么，比如：把亮度调到最低"
            textSize = 13.5f
            setTextColor(Color.parseColor("#12243D"))
            setHintTextColor(Color.parseColor("#9AA9BC"))
            background = Ui.round(Color.WHITE, 14, ctx, 1, Color.parseColor("#DCE7F6"))
            setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 9), Ui.dp(ctx, 12), Ui.dp(ctx, 9))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 3
            setSingleLine(false)
            // EditText 自己会消费 touch 去定位光标，setOnClickListener 常常不触发，
            // 所以用 touch 兜一层，focus 变化再兜一层。
            setOnTouchListener { _, e ->
                if (e.actionMasked == android.view.MotionEvent.ACTION_UP) focusForTyping()
                false
            }
            setOnFocusChangeListener { _, has ->
                if (has) focusForTyping() else hideImeOnly()
            }
        }
        inputRow.addView(
            input!!,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        inputRow.addView(
            Ui.text(ctx, "发", 13f, Color.WHITE, bold = true).apply {
                gravity = Gravity.CENTER
                background = Ui.round(Color.parseColor("#2B6CE8"), 13, ctx)
                setPadding(Ui.dp(ctx, 17), Ui.dp(ctx, 10), Ui.dp(ctx, 17), Ui.dp(ctx, 10))
                setOnClickListener { send(input?.text?.toString().orEmpty()) }
            },
            LinearLayout.LayoutParams(-2, -2).apply { leftMargin = Ui.dp(ctx, 7) }
        )
        card.addView(inputRow, Ui.lpMatch().apply { topMargin = Ui.dp(ctx, 6) })

        // ---------------------------------------------------------------- 挂窗
        val p = WindowManager.LayoutParams(
            sw - Ui.dp(ctx, 24),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // 注意：这里**不能**有 FLAG_NOT_FOCUSABLE，否则输入法弹不出来。
            // FLAG_NOT_TOUCH_MODAL 保留，面板以外的触摸照样能操作原 App。
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        p.y = statusBarHeight() + Ui.dp(ctx, 46)
        p.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN

        runCatching { wm.addView(card, p) }.onFailure {
            Logx.e("ChatPanel", "面板挂载失败，退回整页聊天", it)
            expand()
            return
        }

        root = card
        renderAll()
        refreshStatus()

        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { s ->
            s.launch {
                AgentBus.flow.collect {
                    renderAll()
                    refreshStatus()
                }
            }
        }
    }

    fun hide() {
        hideKeyboard()
        scope?.cancel()
        scope = null
        root?.let { runCatching { wm.removeView(it) } }
        root = null
        listBox = null
        scroll = null
        input = null
        statusLine = null
        stopBtn = null
    }

    // ------------------------------------------------------------- 发送 / 状态

    private fun send(raw: String) {
        val t = raw.trim()
        if (t.isEmpty()) return
        if (!AgentAccessibilityService.alive) {
            AgentBus.action("无障碍没连上，我动不了", "fail")
            return
        }
        if (AgentBus.running) {
            AgentBus.action("还在忙上一个，等它做完", "warn")
            return
        }
        input?.setText("")
        hideKeyboard()
        // 收起面板再干活，别挡着她的视线
        hide()
        service.engine.start(t)
    }

    private fun refreshStatus() {
        val s = Settings.of(service)
        val full = s.guardMode == Settings.GUARD_FULL
        statusLine?.text = if (s.model.isBlank()) "还没配模型" else s.model + if (full) " · 全权" else ""
        statusLine?.setTextColor(
            if (full) Color.parseColor("#E2503F") else Color.parseColor("#6B7C93")
        )
        stopBtn?.visibility = if (AgentBus.running) View.VISIBLE else View.GONE
    }

    // ------------------------------------------------------------------ 渲染

    private fun renderAll() {
        val box = listBox ?: return
        box.removeAllViews()
        val recent = AgentBus.messages.takeLast(14)
        if (recent.isEmpty()) {
            box.addView(
                Ui.text(service, "有事说一声，我替你点。", 12f, Color.parseColor("#9AA9BC")).apply {
                    gravity = Gravity.CENTER
                },
                Ui.lpMatch().apply { topMargin = Ui.dp(service, 8) }
            )
            return
        }
        recent.forEach { box.addView(rowOf(it), LinearLayout.LayoutParams(-1, -2)) }
        scroll?.post { scroll?.fullScroll(View.FOCUS_DOWN) }
    }

    /** 气泡下面挂一行小时间，聊天没有时间就没法对账 */
    private fun timeLabel(ts: Long, alignEnd: Boolean): TextView =
        Ui.text(service, fmtTime(ts), 9.5f, Color.parseColor("#9AA9BC")).apply {
            gravity = if (alignEnd) Gravity.END else Gravity.START
        }

    private fun fmtTime(ts: Long): String =
        java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ts))

    private fun rowOf(m: ChatMessage): View {
        val ctx = service
        return when (m.role) {
            Role.USER -> LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
                setPadding(Ui.dp(ctx, 40), Ui.dp(ctx, 2), 0, Ui.dp(ctx, 2))
                addView(
                    Ui.text(ctx, m.text, 12.5f, Color.WHITE).apply {
                        background = Ui.round(Color.parseColor("#2B6CE8"), 12, ctx)
                        setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 7), Ui.dp(ctx, 10), Ui.dp(ctx, 7))
                    },
                    LinearLayout.LayoutParams(-2, -2)
                )
                addView(timeLabel(m.ts, alignEnd = true), LinearLayout.LayoutParams(-2, -2))
            }

            Role.WHALE -> LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.START
                setPadding(0, Ui.dp(ctx, 2), Ui.dp(ctx, 40), Ui.dp(ctx, 2))
                addView(
                    Ui.text(ctx, m.text, 12.5f, Color.parseColor("#12243D")).apply {
                        background = Ui.round(Color.WHITE, 12, ctx, 1, Color.parseColor("#E3ECF9"))
                        setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 7), Ui.dp(ctx, 10), Ui.dp(ctx, 7))
                    },
                    LinearLayout.LayoutParams(-2, -2)
                )
                addView(timeLabel(m.ts, alignEnd = false), LinearLayout.LayoutParams(-2, -2))
            }

            Role.ACTION -> Ui.text(ctx, "· ${m.text}", 11f, tagColor(m.tag)).apply {
                setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 2), Ui.dp(ctx, 8), Ui.dp(ctx, 2))
            }

            Role.SYSTEM -> Ui.text(ctx, m.text, 10.5f, Color.parseColor("#9AA9BC")).apply {
                gravity = Gravity.CENTER
                setPadding(0, Ui.dp(ctx, 3), 0, Ui.dp(ctx, 3))
            }
        }
    }

    private fun tagColor(tag: String): Int = when (tag) {
        "ok" -> Color.parseColor("#2FA36B")
        "fail" -> Color.parseColor("#E2503F")
        "warn" -> Color.parseColor("#C97716")
        else -> Color.parseColor("#6B7C93")
    }

    // ------------------------------------------------------------------ 杂项

    /** 展开成整页聊天（看完整历史、多轮调试） */
    private fun expand() {
        hide()
        val i = Intent(service, ChatActivity::class.java)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        runCatching { service.startActivity(i) }
            .onFailure { Logx.e("ChatPanel", "展开失败", it) }
    }

    /** 非 Activity 窗口点 EditText 不会自动弹输入法，得手动要 */
    private fun focusForTyping() {
        val i = input ?: return
        i.requestFocus()
        i.post {
            val imm = service.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            if (imm == null) {
                Logx.d("ChatPanel", "没有 InputMethodManager")
                return@post
            }
            val ok = imm.showSoftInput(i, InputMethodManager.SHOW_FORCED)
            Logx.d(
                "ChatPanel",
                "要输入法 ok=$ok hasFocus=${i.hasFocus()} winFocus=${i.hasWindowFocus()} active=${imm.isActive}"
            )
        }
    }

    private fun hideImeOnly() {
        val i = input ?: return
        val imm = service.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        runCatching { imm?.hideSoftInputFromWindow(i.windowToken, 0) }
    }

    private fun hideKeyboard() {
        hideImeOnly()
        input?.clearFocus()
    }

    private fun statusBarHeight(): Int {
        val id = service.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) runCatching { service.resources.getDimensionPixelSize(id) }
            .getOrDefault(Ui.dp(service, 24)) else Ui.dp(service, 24)
    }
}
