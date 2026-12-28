package com.kou.whale.overlay

import android.animation.ObjectAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.kou.whale.R
import com.kou.whale.core.AgentBus
import com.kou.whale.core.Logx
import com.kou.whale.core.Role
import com.kou.whale.core.Settings
import com.kou.whale.service.AgentAccessibilityService
import com.kou.whale.ui.ChatActivity
import com.kou.whale.ui.Ui
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/**
 * 鲸鱼气泡。用 TYPE_ACCESSIBILITY_OVERLAY，不需要「显示在其他应用上层」权限，
 * 服务一断窗口自动消失，不会留残影。
 */
class OverlayManager(private val service: AgentAccessibilityService) {

    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private val settings = Settings.of(service)
    private val slop: Int = Ui.dp(service, 8).coerceAtLeast(8)

    private var root: LinearLayout? = null
    private var whale: ImageView? = null
    private var bubble: TextView? = null
    private var card: LinearLayout? = null
    private var cardText: TextView? = null
    private var lp: WindowManager.LayoutParams? = null

    /** 点鲸鱼弹出的小聊天窗，真正的「不切 App」就靠它 */
    private var chat: ChatPanel? = null

    /** 订阅 AgentBus，把进度和她说的话弹成气泡 */
    private var busScope: CoroutineScope? = null

    private var pendingConfirm: CompletableDeferred<Boolean>? = null
    private var breath: ObjectAnimator? = null
    private var hideBubble: Runnable? = null
    private var longPressJob: Runnable? = null

    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var moved = false
    private var savedY = 0
    private var savedX = 0
    private var taskMode = false

    /** 气泡出现前的窗口位置；气泡把 root 撑宽会触发 clamp 挪窗，消失后要挪回来 */
    private var anchorX = Int.MIN_VALUE
    private var anchorY = Int.MIN_VALUE

    fun isShown(): Boolean = root != null

    fun show() {
        if (root != null) return
        val w = Ui.dp(service, 64)

        whale = ImageView(service).apply {
            setImageResource(R.drawable.whale_face)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ui.round(Color.WHITE, 32, service, 2, Color.parseColor("#D7E7FF"))
            clipToOutline = true
            contentDescription = "小鲸鱼娘"
            alpha = settings.overlayAlpha
        }
        val whaleBox = FrameLayout(service).apply {
            addView(
                whale,
                FrameLayout.LayoutParams(w, w).apply {
                    gravity = Gravity.CENTER
                    setMargins(Ui.dp(service, 4), Ui.dp(service, 4), Ui.dp(service, 4), Ui.dp(service, 4))
                }
            )
            layoutParams = LinearLayout.LayoutParams(w + Ui.dp(service, 8), w + Ui.dp(service, 8))
        }

        bubble = TextView(service).apply {
            background = Ui.round(Color.WHITE, 14, service, 1, Color.parseColor("#D7E7FF"))
            setTextColor(Color.parseColor("#12243D"))
            textSize = 13f
            maxWidth = Ui.dp(service, 210)
            setPadding(Ui.dp(service, 12), Ui.dp(service, 9), Ui.dp(service, 12), Ui.dp(service, 9))
            visibility = View.GONE
            setOnClickListener { openChat() }
        }

        card = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.round(Color.WHITE, 16, service, 2, Color.parseColor("#FFD9A8"))
            setPadding(Ui.dp(service, 14), Ui.dp(service, 12), Ui.dp(service, 14), Ui.dp(service, 12))
            visibility = View.GONE
        }
        cardText = TextView(service).apply {
            setTextColor(Color.parseColor("#12243D"))
            textSize = 13.5f
            setLineSpacing(0f, 1.15f)
        }
        val yes = TextView(service).apply {
            text = "行"
            textSize = 13.5f
            setTextColor(Color.WHITE)
            background = Ui.round(Color.parseColor("#2B6CE8"), 12, service)
            setPadding(Ui.dp(service, 18), Ui.dp(service, 8), Ui.dp(service, 18), Ui.dp(service, 8))
            setOnClickListener { answerConfirm(true) }
        }
        val no = TextView(service).apply {
            text = "算了"
            textSize = 13.5f
            setTextColor(Color.parseColor("#6B7C93"))
            background = Ui.round(Color.parseColor("#F1F5FB"), 12, service)
            setPadding(Ui.dp(service, 18), Ui.dp(service, 8), Ui.dp(service, 18), Ui.dp(service, 8))
            setOnClickListener { answerConfirm(false) }
        }
        val btnRow = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            addView(no, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = Ui.dp(service, 8) })
            addView(yes, LinearLayout.LayoutParams(-2, -2))
        }
        card?.addView(cardText, LinearLayout.LayoutParams(-2, -2))
        card?.addView(
            btnRow,
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = Ui.dp(service, 10); gravity = Gravity.END }
        )

        root = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            clipChildren = false
            addView(card, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = Ui.dp(service, 6) })
            addView(bubble, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = Ui.dp(service, 2) })
            addView(whaleBox)
        }

        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.TOP or Gravity.START
        p.x = if (settings.bubbleX < 0) screenW() - Ui.dp(service, 84) else settings.bubbleX
        p.y = settings.bubbleY
        lp = p

        runCatching { wm.addView(root, p) }
            .onFailure {
                Logx.e("Overlay", "addView 失败", it)
                root = null
            }

        whale?.setOnTouchListener(dragListener)
        chat = ChatPanel(service)
        startBreathing()
        startBus()
    }

    fun hide() {
        breath?.cancel()
        busScope?.cancel()
        busScope = null
        handler.removeCallbacksAndMessages(null)
        chat?.hide()
        chat = null
        root?.let { runCatching { wm.removeView(it) } }
        root = null
        card = null
        bubble = null
        whale = null
        pendingConfirm?.let { if (!it.isCompleted) it.complete(false) }
        pendingConfirm = null
    }

    // ------------------------------------------------------------- bubble

    /**
     * 鲸鱼头顶的气泡。
     *
     * @param holdMs 停留多久。进度类一闪而过，她说的话和报错要留够读的时间。
     * @param accent true 时变成红字暖底，用于失败/拦截/切 Key 这类要人注意的事。
     */
    fun say(text: String, holdMs: Long = 2600, accent: Boolean = false) {
        val b = bubble ?: return
        val t = text.trim()
        if (t.isEmpty()) return
        hideBubble?.let { handler.removeCallbacks(it) }
        b.text = t.take(48)
        b.setTextColor(if (accent) Color.parseColor("#B23A2A") else Color.parseColor("#12243D"))
        b.background = Ui.round(
            if (accent) Color.parseColor("#FFF4F1") else Color.WHITE,
            14,
            service,
            1,
            if (accent) Color.parseColor("#F3C4B8") else Color.parseColor("#D7E7FF")
        )
        // 记下气泡出现前的位置（只在第一个气泡时记），消失后好挪回来
        if (anchorX == Int.MIN_VALUE) {
            lp?.let { anchorX = it.x; anchorY = it.y }
        }
        b.alpha = 0f
        b.visibility = View.VISIBLE
        b.animate().alpha(1f).setDuration(130).start()
        clampInto()
        val hider = Runnable {
            b.animate().alpha(0f).setDuration(180).withEndAction {
                if (b.alpha == 0f) {
                    b.visibility = View.GONE
                    restoreAnchor()
                }
            }.start()
        }
        hideBubble = hider
        handler.postDelayed(hider, holdMs)
    }

    /**
     * 气泡显示时 root 被撑宽，clampInto() 会把窗口往左推好让气泡完整可见。
     * 气泡消失后得挪回原处，不然鲸鱼会一直停在屏幕中间。
     */
    private fun restoreAnchor() {
        val p = lp ?: return
        if (anchorX == Int.MIN_VALUE) return
        val nx = anchorX
        val ny = anchorY
        anchorX = Int.MIN_VALUE
        anchorY = Int.MIN_VALUE
        if (p.x == nx && p.y == ny) return
        p.x = nx
        p.y = ny
        runCatching { wm.updateViewLayout(root, p) }
    }

    /** 她说的话本身没有 tag，只能靠字面判断是不是坏消息，好让气泡变红 */
    private fun looksBad(t: String): Boolean =
        BAD_WORDS.any { t.contains(it) }

    private val BAD_WORDS = listOf(
        "出岔子", "失败", "不行", "停了", "卡了", "超时", "拒绝", "没权限", "不对", "拦"
    )

    /**
     * 把总线上的消息接到气泡上：任务跑到第几步、她说了什么，不用点开面板也看得见。
     *
     * 分级是必须的——一步能产生 2~3 条消息，全弹会闪成故障灯：
     *   WHALE（她说的话）  → 弹，留 4.2 秒
     *   ACTION 失败/警告   → 弹红底，留 3.2 秒
     *   ACTION 普通步骤    → 弹，留 1.6 秒
     *   「她在想…」        → 不弹（噪音）
     *   SYSTEM / USER      → 不弹
     */
    private fun startBus() {
        busScope?.cancel()
        busScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { s ->
            s.launch {
                AgentBus.flow.collect { m ->
                    // 面板开着的时候消息已经滚动在里面了，再弹气泡是重复
                    if (chat?.isShown() == true) return@collect
                    // 气泡只播「她开口说的话」。点 [16] → ok / 她在想… / 等 10 秒再试
                    // 这类执行过程（含 fail）一律不上气泡，过程都收在聊天面板里看。
                    // 任务出岔子时她的总结（"出岔子了：…"）本身是 WHALE，仍会弹红气泡。
                    when (m.role) {
                        Role.WHALE -> say(m.text, 4200, accent = looksBad(m.text))
                        else -> Unit
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------ confirm

    suspend fun confirm(question: String): Boolean? {
        val d = CompletableDeferred<Boolean>()
        withContext(Dispatchers.Main.immediate) {
            pendingConfirm?.let { if (!it.isCompleted) it.complete(false) }
            pendingConfirm = d
            val c = card ?: run { d.complete(false); return@withContext }
            cardText?.text = question
            c.visibility = View.VISIBLE
            clampInto()
            vibrate(18)
        }
        val r = withTimeoutOrNull(15_000) { d.await() }
        withContext(Dispatchers.Main.immediate) {
            card?.visibility = View.GONE
            pendingConfirm = null
            clampInto()
        }
        return r
    }

    private fun answerConfirm(v: Boolean) {
        pendingConfirm?.let { if (!it.isCompleted) it.complete(v) }
    }

    // --------------------------------------------------------- task mode

    fun setTaskMode(on: Boolean) {
        val p = lp ?: return
        val w = whale ?: return
        taskMode = on
        if (on) {
            // 开始干活了，聊天面板收起来，别挡她看屏幕
            chat?.hide()
            savedY = p.y
            savedX = p.x
            p.y = Ui.dp(service, 56)
            p.x = screenW() - Ui.dp(service, 76)
            runCatching { wm.updateViewLayout(root, p) }
            w.animate().alpha(0.35f).setDuration(200).start()
        } else {
            p.y = savedY
            p.x = savedX
            runCatching { wm.updateViewLayout(root, p) }
            w.animate().alpha(settings.overlayAlpha).setDuration(200).start()
        }
    }

    fun pulse() {
        whale?.animate()?.scaleX(1.12f)?.scaleY(1.12f)?.setDuration(120)?.withEndAction {
            whale?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(140)?.start()
        }?.start()
        vibrate(12)
    }

    // ------------------------------------------------------------ internals

    /**
     * 点鲸鱼。默认弹 overlay 小面板（不离开当前 App），面板做不出来才退回整页 Activity。
     */
    private fun openChat() {
        val p = chat
        if (p == null) {
            expandChat()
            return
        }
        runCatching { p.toggle() }.onFailure {
            Logx.e("Overlay", "聊天面板失败，退回整页", it)
            expandChat()
        }
    }

    /** 整页聊天。面板里的「展开」按钮走的是 ChatPanel 自己那份，这里只是兜底 */
    private fun expandChat() {
        val i = Intent(service, ChatActivity::class.java)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        runCatching { service.startActivity(i) }
            .onFailure { Logx.e("Overlay", "打开对话框失败", it) }
    }

    private val dragListener = View.OnTouchListener { _, e ->
        val p = lp ?: return@OnTouchListener false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = e.rawX
                downRawY = e.rawY
                startX = p.x
                startY = p.y
                moved = false
                scheduleLongPress()
                true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - downRawX
                val dy = e.rawY - downRawY
                if (!moved && (abs(dx) > slop || abs(dy) > slop)) {
                    moved = true
                    cancelLongPress()
                    // 用户自己拖了，就别再自动归位
                    anchorX = Int.MIN_VALUE
                    anchorY = Int.MIN_VALUE
                    savePos()
                }
                if (moved) {
                    p.x = startX + dx.toInt()
                    p.y = startY + dy.toInt()
                    clamp(p)
                    runCatching { wm.updateViewLayout(root, p) }
                }
                true
            }

            MotionEvent.ACTION_UP -> {
                cancelLongPress()
                if (!moved) openChat() else savePos()
                true
            }

            MotionEvent.ACTION_CANCEL -> {
                cancelLongPress()
                true
            }

            else -> false
        }
    }

    private fun scheduleLongPress() {
        cancelLongPress()
        val r = Runnable {
            if (moved) return@Runnable
            vibrate(30)
            pulse()
            say("停了")
            service.stopAgent("被你按停了")
        }
        longPressJob = r
        handler.postDelayed(r, 600)
    }

    private fun cancelLongPress() {
        longPressJob?.let { handler.removeCallbacks(it) }
        longPressJob = null
    }

    private fun savePos() {
        val p = lp ?: return
        settings.bubbleX = p.x
        settings.bubbleY = p.y
    }

    private fun clampInto() {
        val p = lp ?: return
        root?.post { clamp(p); runCatching { wm.updateViewLayout(root, p) } }
    }

    private fun clamp(p: WindowManager.LayoutParams) {
        val sw = screenW()
        val sh = screenH()
        val w = root?.width ?: 0
        val h = root?.height ?: 0
        if (p.x > sw - w) p.x = (sw - w).coerceAtLeast(0)
        if (p.x < 0) p.x = 0
        if (p.y > sh - h) p.y = (sh - h).coerceAtLeast(0)
        if (p.y < 0) p.y = 0
    }

    private fun screenW(): Int = service.resources.displayMetrics.widthPixels
    private fun screenH(): Int = service.resources.displayMetrics.heightPixels

    private fun startBreathing() {
        val w = whale ?: return
        breath?.cancel()
        breath = ObjectAnimator.ofFloat(w, "translationY", 0f, -Ui.dp(service, 5).toFloat()).apply {
            duration = 1300
            repeatMode = ObjectAnimator.REVERSE
            repeatCount = ObjectAnimator.INFINITE
            start()
        }
    }

    private fun vibrate(ms: Long) {
        runCatching {
            val v = service.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            if (!v.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(ms)
            }
        }
    }
}
