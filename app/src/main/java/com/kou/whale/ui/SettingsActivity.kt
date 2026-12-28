package com.kou.whale.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.kou.whale.core.Memory
import com.kou.whale.core.ModelPresets
import com.kou.whale.core.ProviderConfig
import com.kou.whale.core.Settings
import com.kou.whale.llm.ChatMsg
import com.kou.whale.llm.LlmClient
import com.kou.whale.llm.LlmResult
import com.kou.whale.service.KeepAliveService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var baseUrl: EditText
    private lateinit var apiKey: EditText
    private lateinit var model: EditText
    private lateinit var maxSteps: EditText
    private lateinit var timeout: EditText
    private lateinit var warnBox: TextView
    private lateinit var reasonSeg: List<TextView>
    private lateinit var reasonHint: TextView
    private var reasonMode = Settings.REASONING_OFF
    private lateinit var result: TextView
    private lateinit var toggleLook: TextView
    private lateinit var toggleAlive: TextView
    private lateinit var toggleMemory: TextView
    private lateinit var segHint: TextView
    private lateinit var segViews: List<TextView>
    private lateinit var memoryEntry: TextView
    private lateinit var presetBox: LinearLayout
    private lateinit var modelBox: LinearLayout
    private lateinit var mainMsg: TextView

    // 备用档
    private lateinit var extrasBox: LinearLayout
    private lateinit var extraName: EditText
    private lateinit var extraUrl: EditText
    private lateinit var extraKey: EditText
    private lateinit var extraModel: EditText
    private lateinit var extraFormHint: TextView
    private lateinit var extraSaveBtn: TextView
    private lateinit var extraModelBox: LinearLayout
    private lateinit var extraMsg: TextView
    private var editingIdx = -1
    private var extras: MutableList<ProviderConfig> = mutableListOf()

    private var presetOpen = false

    private var autoLook = true
    private var keepAlive = true
    private var memoryOn = true
    private var guardMode = Settings.GUARD_NORMAL

    private val blue = Color.parseColor("#2B6CE8")
    private val textDark = Color.parseColor("#12243D")
    private val textDim = Color.parseColor("#6B7C93")
    private val danger = Color.parseColor("#E2503F")
    private val okGreen = Color.parseColor("#2FA36B")
    private val borderBlue = Color.parseColor("#C9DDFB")

    private fun dp(v: Int): Int = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Memory.init(applicationContext)
        val s = Settings.of(this)
        autoLook = s.autoLook
        keepAlive = s.keepAliveNotification
        memoryOn = s.memoryEnabled
        guardMode = s.guardMode
        reasonMode = s.reasoningEffort

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@SettingsActivity, 18), Ui.dp(this@SettingsActivity, 26), Ui.dp(this@SettingsActivity, 18), Ui.dp(this@SettingsActivity, 30))
        }
        body.addView(Ui.text(this, "设置", 20f, Color.parseColor("#12243D"), bold = true))
        body.addView(
            Ui.text(
                this,
                "出厂什么都没配。任何 OpenAI 兼容服务都能接：官方、中转、局域网的本地桥。" +
                    "填完点「测这个配置」先验证一次，别等任务跑到一半才发现填错。",
                12f,
                Color.parseColor("#6B7C93")
            )
                .apply { setPadding(0, Ui.dp(this@SettingsActivity, 4), 0, Ui.dp(this@SettingsActivity, 16)) }
        )

        baseUrl = field(body, "接口地址", s.baseUrl, Settings.EXAMPLE_BASE_URL, false)

        // ---------------------------------------------------------- 常用地址
        val presetToggle = Ui.text(this, "常用地址 ›", 12.5f, blue, bold = true).apply {
            setPadding(dp(2), dp(7), 0, dp(7))
            setOnClickListener {
                presetOpen = !presetOpen
                presetBox.visibility = if (presetOpen) View.VISIBLE else View.GONE
                text = if (presetOpen) "常用地址 ⌃" else "常用地址 ›"
            }
        }
        body.addView(presetToggle, Ui.lpMatch())
        presetBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        ModelPresets.all.forEach { p ->
            presetBox.addView(
                Ui.text(this, "${p.vendor}  ·  ${p.baseUrl}", 11.5f, textDim).apply {
                    setPadding(dp(10), dp(9), dp(10), dp(9))
                    background = Ui.round(Color.parseColor("#F5F8FD"), 10, this@SettingsActivity)
                    setOnClickListener {
                        baseUrl.setText(p.baseUrl)
                        // 模型名只在空着的时候顺手带上，别覆盖用户自己填的
                        if (model.text.isBlank()) model.setText(p.model)
                        presetOpen = false
                        presetBox.visibility = View.GONE
                        presetToggle.text = "常用地址 ›"
                        result.setTextColor(textDim)
                        result.text = "已填入 ${p.vendor}，填上 Key 就能用"
                    }
                },
                Ui.lpMatch().apply { bottomMargin = dp(5) }
            )
        }
        body.addView(presetBox, Ui.lpMatch())

        apiKey = secretField(body, "API Key", s.apiKey, "sk-...")

        model = field(body, "模型名", s.model, "agnes-3.0-flash", false)

        // ------------------------------------------------ 拉模型 / 测连接（主配置）
        val mainTools = Ui.row(this)
        val mainPull = Ui.text(this, "拉取模型列表 ›", 12.5f, blue, bold = true).apply {
            setPadding(dp(2), dp(7), dp(20), dp(7))
            setOnClickListener {
                pullModelsFor(
                    baseUrl.text.toString(), apiKey.text.toString(), this, modelBox, mainMsg
                ) { m -> model.setText(m) }
            }
        }
        val mainProbe = Ui.text(this, "测这个配置 ›", 12.5f, blue, bold = true).apply {
            setPadding(dp(2), dp(7), dp(2), dp(7))
            setOnClickListener { probeMain(this) }
        }
        mainTools.addView(mainPull)
        mainTools.addView(mainProbe)
        body.addView(mainTools, Ui.lpMatch())
        modelBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        body.addView(modelBox, Ui.lpMatch())
        mainMsg = Ui.text(this, "点「测这个配置」只发一次最小请求，不会改动已保存的配置。", 11f, textDim)
            .apply { setPadding(dp(2), 0, 0, dp(2)) }
        body.addView(mainMsg, Ui.lpMatch())

        // ---------------------------------------------------------- 备用配置
        body.addView(
            Ui.text(this, "备用配置（限流 / 失效时按顺序往下切）", 12.5f, textDim)
                .apply { setPadding(0, dp(16), 0, dp(4)) },
            Ui.lpMatch()
        )
        body.addView(
            Ui.text(
                this,
                "各档可以是完全不同的地址、Key、模型。最多再挂 ${Settings.MAX_EXTRAS} 档，" +
                    "算上主配置共 ${Settings.MAX_EXTRAS + 1} 档。" +
                    "一档只试一次，切了就用到本次任务结束，下次任务回第一档。",
                11f,
                textDim
            ).apply { setPadding(dp(2), 0, 0, dp(8)) },
            Ui.lpMatch()
        )
        extras = Settings.of(this).extras.toMutableList()
        extrasBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(extrasBox, Ui.lpMatch())

        extraFormHint = Ui.text(this, "新增一档", 12f, blue, bold = true)
            .apply { setPadding(dp(2), dp(10), 0, dp(4)) }
        body.addView(extraFormHint, Ui.lpMatch())
        extraName = field(body, "名字（方便认，可留空）", "", "比如：DeepSeek 免费额度", false)
        extraUrl = field(body, "接口地址", "", Settings.EXAMPLE_BASE_URL, false)
        extraKey = secretField(body, "API Key", "", "本地桥这类不需要鉴权的可以留空")
        extraModel = field(body, "模型名", "", "deepseek-chat", false)

        // 备用档也要能试。备用档平时不用、出事才顶上，不测等于埋雷。
        val exTools = Ui.row(this)
        val exPull = Ui.text(this, "拉取模型列表 ›", 12.5f, blue, bold = true).apply {
            setPadding(dp(2), dp(6), dp(20), dp(6))
            setOnClickListener {
                pullModelsFor(
                    extraUrl.text.toString(), extraKey.text.toString(), this, extraModelBox, extraMsg
                ) { m -> extraModel.setText(m) }
            }
        }
        val exProbe = Ui.text(this, "测这一档 ›", 12.5f, blue, bold = true).apply {
            setPadding(dp(2), dp(6), dp(2), dp(6))
            setOnClickListener {
                probeConfig(
                    extraUrl.text.toString(), extraKey.text.toString(), extraModel.text.toString(),
                    extraMsg, this
                )
            }
        }
        exTools.addView(exPull)
        exTools.addView(exProbe)
        body.addView(exTools, Ui.lpMatch())
        extraModelBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        body.addView(extraModelBox, Ui.lpMatch())
        extraMsg = Ui.text(this, HINT_PROBE, 11f, textDim).apply { setPadding(dp(2), 0, 0, dp(2)) }
        body.addView(extraMsg, Ui.lpMatch())

        val extraBtns = Ui.row(this)
        extraSaveBtn = Ui.text(this, "保存这一档", 12.5f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            background = Ui.round(blue, 12, this@SettingsActivity)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setOnClickListener { saveExtra() }
        }
        val extraCancel = Ui.text(this, "清空", 12.5f, textDim).apply {
            gravity = Gravity.CENTER
            background = Ui.round(Color.parseColor("#F1F5FB"), 12, this@SettingsActivity)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setOnClickListener { clearExtraForm() }
        }
        extraBtns.addView(
            extraSaveBtn,
            LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) }
        )
        extraBtns.addView(extraCancel, LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(extraBtns, Ui.lpMatch().apply { topMargin = dp(8) })
        renderExtras()

        maxSteps = field(body, "最大步数", s.maxSteps.toString(), "${Settings.MIN_STEPS} ~ ${Settings.MAX_STEPS}", true)
        timeout = field(body, "任务超时（秒）", s.taskTimeoutSec.toString(), "60 ~ ${Settings.MAX_TIMEOUT_SEC}", true)
        warnBox = Ui.text(this, "", 11.5f, danger)
            .apply { setPadding(dp(2), dp(6), dp(2), 0) }
        body.addView(warnBox, Ui.lpMatch())

        // ---------------------------------------------------------- 深度思考
        body.addView(
            Ui.text(this, "深度思考", 12.5f, textDim)
                .apply { setPadding(0, dp(18), 0, dp(6)) },
            Ui.lpMatch()
        )
        val reasonRow = Ui.row(this)
        val reasonPairs = listOf(
            Settings.REASONING_OFF to "关",
            Settings.REASONING_LOW to "低",
            Settings.REASONING_MEDIUM to "中",
            Settings.REASONING_HIGH to "高"
        )
        val reasonViews = ArrayList<TextView>(reasonPairs.size)
        reasonPairs.forEachIndexed { i, p ->
            val t = Ui.text(this, p.second, 12.5f, blue).apply {
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(11), dp(4), dp(11))
                setOnClickListener {
                    reasonMode = p.first
                    Settings.of(this@SettingsActivity).reasoningEffort = p.first
                    renderReason()
                }
            }
            reasonViews.add(t)
            reasonRow.addView(
                t,
                LinearLayout.LayoutParams(0, -2, 1f)
                    .apply { if (i < reasonPairs.size - 1) rightMargin = dp(8) }
            )
        }
        reasonSeg = reasonViews
        body.addView(reasonRow, Ui.lpMatch())
        reasonHint = Ui.text(this, "", 11.5f, textDim)
            .apply { setPadding(dp(2), dp(6), 0, 0) }
        body.addView(reasonHint, Ui.lpMatch())
        renderReason()

        toggleLook = toggle(body, "自动看图（仅 Android 11+ 有效）", autoLook) {
            autoLook = !autoLook
            renderToggle(toggleLook, "自动看图（仅 Android 11+ 有效）", autoLook)
        }
        toggleAlive = toggle(body, "常驻通知防杀（推荐开）", keepAlive) {
            keepAlive = !keepAlive
            renderToggle(toggleAlive, "常驻通知防杀（推荐开）", keepAlive)
        }

        // ---------------------------------------------------------- 确认强度
        body.addView(
            Ui.text(this, "确认强度", 12.5f, textDim)
                .apply { setPadding(0, dp(18), 0, dp(6)) },
            Ui.lpMatch()
        )
        val segRow = Ui.row(this)
        val pairs = listOf(
            Settings.GUARD_STRICT to "严格",
            Settings.GUARD_NORMAL to "推荐",
            Settings.GUARD_FULL to "完全放权"
        )
        val views = ArrayList<TextView>(pairs.size)
        pairs.forEachIndexed { i, p ->
            val t = Ui.text(this, p.second, 12.5f, blue).apply {
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(11), dp(4), dp(11))
                setOnClickListener {
                    guardMode = p.first
                    Settings.of(this@SettingsActivity).guardMode = p.first
                    renderSeg()
                }
            }
            views.add(t)
            segRow.addView(
                t,
                LinearLayout.LayoutParams(0, -2, 1f)
                    .apply { if (i < pairs.size - 1) rightMargin = dp(8) }
            )
        }
        segViews = views
        body.addView(segRow, Ui.lpMatch())

        segHint = Ui.text(this, "", 12f, textDim)
            .apply { setPadding(0, dp(6), 0, 0) }
        body.addView(segHint, Ui.lpMatch())
        renderSeg()

        // ---------------------------------------------------------------- 记忆
        toggleMemory = toggle(body, "记住我的偏好", memoryOn) {
            memoryOn = !memoryOn
            Settings.of(this@SettingsActivity).memoryEnabled = memoryOn
            renderToggle(toggleMemory, "记住我的偏好", memoryOn)
        }
        body.addView(
            Ui.text(this, "开着的话，每次任务收尾会多跑一次小请求，把你说过的偏好记下来。", 11.5f, textDim)
                .apply { setPadding(dp(2), dp(4), 0, dp(2)) },
            Ui.lpMatch()
        )

        memoryEntry = Ui.text(this, "她的记忆  ›", 13f, blue, bold = true).apply {
            background = Ui.round(Color.WHITE, 12, this@SettingsActivity, 1, borderBlue)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            setOnClickListener {
                startActivity(Intent(this@SettingsActivity, MemoryActivity::class.java))
            }
        }
        body.addView(memoryEntry, Ui.lpMatch().apply { topMargin = dp(8) })
        refreshMemoryEntry()

        result = Ui.text(this, "", 12.5f, Color.parseColor("#6B7C93")).apply {
            setPadding(0, Ui.dp(this@SettingsActivity, 12), 0, Ui.dp(this@SettingsActivity, 12))
        }
        body.addView(result, Ui.lpMatch())

        // 「测试连接」原来在这里，已经拆到上面配置区就近的位置（主配置一处、每档备用一处），
        // 底部只留保存，避免「同一个测试有两个入口但含义不同」的困惑。
        body.addView(
            btn("保存") { save() },
            Ui.lpMatch().apply { height = Ui.dp(this@SettingsActivity, 46) }
        )

        setContentView(ScrollView(this).apply { addView(body) })
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        refreshMemoryEntry()
    }

    private fun field(parent: LinearLayout, label: String, value: String, hint: String, number: Boolean): EditText {
        parent.addView(
            Ui.text(this, label, 12.5f, Color.parseColor("#6B7C93"))
                .apply { setPadding(0, Ui.dp(this@SettingsActivity, 8), 0, Ui.dp(this@SettingsActivity, 4)) }
        )
        val e = EditText(this).apply {
            setText(value)
            this.hint = hint
            textSize = 13.5f
            setTextColor(Color.parseColor("#12243D"))
            setHintTextColor(Color.parseColor("#9AA9BC"))
            background = Ui.round(Color.WHITE, 12, this@SettingsActivity, 1, Color.parseColor("#DCE7F6"))
            setPadding(Ui.dp(this@SettingsActivity, 12), Ui.dp(this@SettingsActivity, 10), Ui.dp(this@SettingsActivity, 12), Ui.dp(this@SettingsActivity, 10))
            inputType = if (number) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
            maxLines = 1
        }
        parent.addView(e, Ui.lpMatch())
        return e
    }

    /**
     * Key 这类凭据用密码框，右边挂一个「显示 / 隐藏」。
     * 框和按钮包在同一个圆角背景里，视觉上还是一个输入框。
     */
    private fun secretField(parent: LinearLayout, label: String, value: String, hint: String): EditText {
        parent.addView(
            Ui.text(this, label, 12.5f, Color.parseColor("#6B7C93"))
                .apply { setPadding(0, Ui.dp(this@SettingsActivity, 8), 0, Ui.dp(this@SettingsActivity, 4)) }
        )
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.round(Color.WHITE, 12, this@SettingsActivity, 1, Color.parseColor("#DCE7F6"))
            setPadding(Ui.dp(this@SettingsActivity, 12), 0, Ui.dp(this@SettingsActivity, 6), 0)
        }
        val e = EditText(this).apply {
            setText(value)
            this.hint = hint
            textSize = 13.5f
            setTextColor(Color.parseColor("#12243D"))
            setHintTextColor(Color.parseColor("#9AA9BC"))
            background = null
            setPadding(0, Ui.dp(this@SettingsActivity, 10), 0, Ui.dp(this@SettingsActivity, 10))
            maxLines = 1
            typeface = Typeface.MONOSPACE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        wrap.addView(e, LinearLayout.LayoutParams(0, -2, 1f))

        var shown = false
        val eye = Ui.text(this, "显示", 11.5f, blue, bold = true).apply {
            setPadding(dp(8), dp(9), dp(8), dp(9))
            setOnClickListener {
                shown = !shown
                // 改 inputType 会重置字体和光标，两个都得手动补回来，否则切一次光标就跳到开头
                val caret = e.selectionEnd
                e.inputType = if (shown)
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                else
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                e.typeface = Typeface.MONOSPACE
                e.setSelection(caret.coerceIn(0, e.text.length))
                text = if (shown) "隐藏" else "显示"
                setTextColor(if (shown) danger else blue)
            }
        }
        wrap.addView(eye, LinearLayout.LayoutParams(-2, -2))
        parent.addView(wrap, Ui.lpMatch())
        return e
    }

    private fun toggle(parent: LinearLayout, label: String, on: Boolean, onClick: () -> Unit): TextView {
        val t = Ui.text(this, "", 13f, Color.parseColor("#12243D")).apply {
            background = Ui.round(Color.WHITE, 12, this@SettingsActivity, 1, Color.parseColor("#DCE7F6"))
            setPadding(Ui.dp(this@SettingsActivity, 12), Ui.dp(this@SettingsActivity, 11), Ui.dp(this@SettingsActivity, 12), Ui.dp(this@SettingsActivity, 11))
            setOnClickListener { onClick() }
        }
        renderToggle(t, label, on)
        parent.addView(t, Ui.lpMatch().apply { topMargin = Ui.dp(this@SettingsActivity, 6) })
        return t
    }

    private fun renderToggle(t: TextView, label: String, on: Boolean) {
        t.text = "$label    ${if (on) "开" else "关"}"
        t.setTextColor(if (on) Color.parseColor("#2B6CE8") else Color.parseColor("#9AA9BC"))
    }

    private fun renderSeg() {
        val modes = intArrayOf(Settings.GUARD_STRICT, Settings.GUARD_NORMAL, Settings.GUARD_FULL)
        segViews.forEachIndexed { i, t ->
            val on = modes[i] == guardMode
            t.setTextColor(if (on) Color.WHITE else blue)
            t.background = if (on) Ui.round(blue, 12, this)
            else Ui.round(Color.WHITE, 12, this, 1, borderBlue)
        }
        segHint.text = when (guardMode) {
            Settings.GUARD_STRICT -> "每一步点击都先问你。最安全，最慢。"
            Settings.GUARD_FULL -> "什么都不问，直接做。支付、卸载、删除都不拦 —— 只有密码框依旧不碰。"
            else -> "花钱、删除、授权、卸载会问一句，其余直接做。"
        }
        segHint.setTextColor(if (guardMode == Settings.GUARD_FULL) danger else textDim)
    }

    private fun renderReason() {
        val modes = listOf(
            Settings.REASONING_OFF, Settings.REASONING_LOW,
            Settings.REASONING_MEDIUM, Settings.REASONING_HIGH
        )
        reasonSeg.forEachIndexed { i, t ->
            val on = modes[i] == reasonMode
            t.setTextColor(if (on) Color.WHITE else blue)
            t.background = if (on) Ui.round(blue, 12, this)
            else Ui.round(Color.WHITE, 12, this, 1, borderBlue)
        }
        reasonHint.text = when (reasonMode) {
            Settings.REASONING_OFF -> "关（推荐）。手机操控每步都要快决策，实测开思考每步慢 2~5 倍。"
            else -> "每步先「想一下」再动手，明显变慢也多烧 token。有的厂商不区分低中高，只认开不开。"
        }
        reasonHint.setTextColor(if (reasonMode == Settings.REASONING_OFF) textDim else danger)
    }

    private fun refreshMemoryEntry() {
        val n = Memory.size()
        memoryEntry.text = if (n == 0) "她的记忆  ›  还什么都没记" else "她的记忆  ›  $n 条"
    }

    // ------------------------------------------------------------------ 备用档

    /**
     * 重画已保存的备用档列表。每档一张小卡片：序号 + 名字 + 模型 + 地址 + 改/删。
     * 序号从 2 开始，因为第 1 档是上面那份主配置，用户看着才连得上。
     */
    private fun renderExtras() {
        extrasBox.removeAllViews()

        if (extras.isEmpty()) {
            extrasBox.addView(
                Ui.text(this, "还没有备用配置。主配置一旦限流或欠费，任务就直接停下了。", 11.5f, textDim)
                    .apply { setPadding(dp(2), dp(2), 0, dp(6)) },
                Ui.lpMatch()
            )
        }

        extras.forEachIndexed { idx, cfg ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Ui.round(Color.WHITE, 11, this@SettingsActivity, 1, borderBlue)
                setPadding(dp(11), dp(8), dp(11), dp(9))
            }
            val head = Ui.row(this)
            head.addView(
                Ui.text(this, "${idx + 2}.  ${cfg.label()}", 12.5f, textDark, bold = true),
                LinearLayout.LayoutParams(0, -2, 1f)
            )
            // 副标题平时写「模型 · 地址」，点「测」时就地变成测试结果 —— 不重画卡片，结果留得住
            val desc = Ui.text(this, "${cfg.model}   ·   ${cfg.baseUrl}", 10.5f, textDim)
                .apply { setPadding(0, dp(2), 0, 0) }
            head.addView(
                Ui.text(this, "测", 12f, blue, bold = true).apply {
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                    setOnClickListener {
                        probeConfig(cfg.baseUrl, cfg.apiKey, cfg.model, desc, this)
                    }
                }
            )
            head.addView(
                Ui.text(this, "改", 12f, blue, bold = true).apply {
                    setPadding(dp(8), dp(2), dp(10), dp(2))
                    setOnClickListener { loadExtraIntoForm(idx) }
                }
            )
            head.addView(
                Ui.text(this, "删", 12f, danger).apply {
                    setPadding(dp(4), dp(2), dp(2), dp(2))
                    setOnClickListener { removeExtra(idx) }
                }
            )
            card.addView(head, Ui.lpMatch())
            card.addView(desc, Ui.lpMatch())
            extrasBox.addView(card, Ui.lpMatch().apply { bottomMargin = dp(6) })
        }

        val left = Settings.MAX_EXTRAS - extras.size
        extrasBox.addView(
            Ui.text(
                this,
                if (left > 0) "还能加 $left 档（算上主配置共 ${Settings.MAX_EXTRAS + 1} 档）"
                else "到上限了，想再加先删一档",
                11f,
                textDim
            ).apply { setPadding(dp(2), 0, 0, dp(2)) },
            Ui.lpMatch()
        )
    }

    /**
     * 存一档。地址和模型名是硬门槛——缺一个这档就永远用不上，
     * 与其静默忽略不如当场说清楚。Key 允许空，本地桥/内网服务常常免鉴权。
     */
    private fun saveExtra() {
        val url = extraUrl.text.toString().trim()
        val mdl = extraModel.text.toString().trim()
        if (url.isBlank() || mdl.isBlank()) {
            say(extraMsg, "接口地址和模型名都要填，缺一个这档就用不上", danger)
            return
        }

        val editing = editingIdx >= 0 && editingIdx < extras.size
        if (!editing && extras.size >= Settings.MAX_EXTRAS) {
            say(extraMsg, "最多 ${Settings.MAX_EXTRAS} 档，先删一档再加", danger)
            return
        }

        val cfg = ProviderConfig(
            id = if (editing) extras[editingIdx].id else System.currentTimeMillis().toString(),
            name = extraName.text.toString().trim(),
            baseUrl = url,
            apiKey = extraKey.text.toString(),
            model = mdl
        )
        if (editing) extras[editingIdx] = cfg else extras.add(cfg)

        // 提示文案要在清表单之前算好 —— clearExtraForm() 会把 editingIdx 复位成 -1
        val tip = if (editing) "已改好第 ${editingIdx + 2} 档" else "已加一档，现在共 ${extras.size} 档备用"

        Settings.of(this).extras = extras
        renderExtras()
        clearExtraForm()
        say(extraMsg, tip, okGreen)
    }

    private fun loadExtraIntoForm(idx: Int) {
        val c = extras.getOrNull(idx) ?: return
        editingIdx = idx
        extraName.setText(c.name)
        extraUrl.setText(c.baseUrl)
        extraKey.setText(c.apiKey)
        extraModel.setText(c.model)
        extraFormHint.text = "正在改第 ${idx + 2} 档 · ${c.label()}"
        extraFormHint.setTextColor(danger)
        extraSaveBtn.text = "保存修改"
        extraModelBox.visibility = View.GONE
        say(extraMsg, "", textDim)
    }

    private fun removeExtra(idx: Int) {
        val gone = extras.getOrNull(idx) ?: return
        extras.removeAt(idx)
        Settings.of(this).extras = extras
        // 删掉的是正在编辑的那档 → 表单清空；删的是前面的 → 编辑下标要往前挪
        when {
            editingIdx == idx -> clearExtraForm()
            editingIdx > idx -> editingIdx--
        }
        renderExtras()
        say(extraMsg, "已删掉「${gone.label()}」", textDim)
    }

    private fun clearExtraForm() {
        editingIdx = -1
        extraName.setText("")
        extraUrl.setText("")
        extraKey.setText("")
        extraModel.setText("")
        extraFormHint.text = "新增一档"
        extraFormHint.setTextColor(blue)
        extraSaveBtn.text = "保存这一档"
        extraModelBox.visibility = View.GONE
        say(extraMsg, HINT_PROBE, textDim)
    }

    private fun btn(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 14.5f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        background = Ui.round(Color.parseColor("#2B6CE8"), 13, this@SettingsActivity)
        setOnClickListener { onClick() }
    }

    private fun save() {
        val s = Settings.of(this)
        s.baseUrl = baseUrl.text.toString().trim()
        s.apiKey = apiKey.text.toString()
        s.model = model.text.toString().trim()
        // 备用档在 saveExtra() 里已经即时落盘了，这里再同步一次，防止有人改了表单没点「保存这一档」
        s.extras = extras
        // 上限会被 coerce 裁掉，把实际存下的值写回输入框 —— 不然用户填 100 保存后
        // 界面上还写着 100，看起来像「没反应」，其实是默默变成了 40。
        val wantSteps = maxSteps.text.toString().toIntOrNull() ?: Settings.DEFAULT_MAX_STEPS
        s.maxSteps = wantSteps
        maxSteps.setText(s.maxSteps.toString())
        val wantTimeout = timeout.text.toString().toIntOrNull() ?: 480
        s.taskTimeoutSec = wantTimeout
        timeout.setText(s.taskTimeoutSec.toString())

        // 步数和超时是一对：每步实测量级 2~5 秒，跑不满的超时会在中途掐掉任务
        val budget = s.maxSteps * 5
        if (budget > s.taskTimeoutSec) {
            warnBox.text = "提示：${s.maxSteps} 步按每步 5 秒算要 ${budget} 秒，" +
                "当前超时 ${s.taskTimeoutSec} 秒可能跑不完，建议把超时调到 ${budget} 以上。"
            warnBox.setTextColor(danger)
        } else {
            warnBox.text = ""
        }
        s.autoLook = autoLook
        s.keepAliveNotification = keepAlive
        s.guardMode = guardMode
        s.memoryEnabled = memoryOn
        // 开关立刻生效，不用等回到主界面
        KeepAliveService.sync(this)
        result.text = "已保存"
        result.setTextColor(Color.parseColor("#2FA36B"))
    }

    /**
     * 问厂商要真实可用的模型名。带版本号的模型名几个月就换一茬，
     * 让用户凭记忆敲只会得到「地址或模型名不对」，分不清是哪个错。
     * 有些服务不实现 /models，拉不到就提示手填，不算错误。
     *
     * 主配置和备用档共用这一个，各自传自己的地址/Key/结果区。
     */
    private fun pullModelsFor(
        rawUrl: String,
        rawKey: String,
        btn: TextView,
        box: LinearLayout,
        msg: TextView,
        onPick: (String) -> Unit
    ) {
        val url = rawUrl.trim()
        if (url.isBlank()) {
            say(msg, "先填接口地址", danger)
            return
        }
        btn.isEnabled = false
        btn.text = "拉取中…"
        say(msg, "正在问 $url ……", textDim)
        val key = rawKey.trim()
        scope.launch {
            val list = runCatching { LlmClient(url, key, "").listModels() }
                .getOrDefault(emptyList())
            btn.isEnabled = true
            btn.text = "拉取模型列表 ›"
            box.removeAllViews()
            if (list.isEmpty()) {
                box.visibility = View.GONE
                say(msg, "拉不到列表。有些服务没实现 /models，直接手填模型名也一样能用。", danger)
                return@launch
            }
            val shown = chatOnly(list)
            val dropped = list.size - shown.size
            say(
                msg,
                if (dropped > 0) "共 ${list.size} 个，滤掉 $dropped 个画图/视频类，剩下 ${shown.size} 个对话模型"
                else "拉到 ${shown.size} 个，点一个填入",
                textDim
            )
            shown.take(60).forEach { m ->
                box.addView(
                    Ui.text(this@SettingsActivity, m, 11.5f, textDim).apply {
                        setPadding(dp(10), dp(9), dp(10), dp(9))
                        background = Ui.round(Color.parseColor("#F5F8FD"), 10, this@SettingsActivity)
                        setOnClickListener {
                            onPick(m)
                            box.visibility = View.GONE
                            say(msg, "已填入 $m", textDim)
                        }
                    },
                    Ui.lpMatch().apply { bottomMargin = dp(5) }
                )
            }
            box.visibility = View.VISIBLE
        }
    }

    /**
     * /models 返回的是一个厂商的全部模型，画图、生视频、向量化、语音全在里面。
     * 拿 agnes 举例：9 个里有 5 个不是聊天模型，随手点一个就会一直 404。
     * 只滤明显不对的几类；如果滤完一个不剩就原样还回去，免得把冷门厂商的列表清空。
     */
    private fun chatOnly(list: List<String>): List<String> {
        val noise = listOf(
            "image", "video", "embed", "tts", "whisper",
            "rerank", "moderation", "speech", "dall", "stable-diffusion"
        )
        val keep = list.filter { m ->
            val s = m.lowercase()
            noise.none { s.contains(it) }
        }
        return if (keep.isEmpty()) list else keep
    }

    /** 测主配置。用输入框里的**当前值**，不落盘 —— 「试试看」不该改动已保存的配置。 */
    private fun probeMain(btn: TextView) {
        probeConfig(
            baseUrl.text.toString(),
            apiKey.text.toString(),
            model.text.toString(),
            mainMsg,
            btn
        )
    }

    /**
     * 测一档：只发一次最小请求（"只回一个字：好"），最长等 30 秒。
     * 结果就地写进 [msg]，不碰任何已保存的配置。
     */
    private fun probeConfig(
        rawUrl: String,
        key: String,
        rawModel: String,
        msg: TextView,
        btn: TextView
    ) {
        val url = rawUrl.trim()
        val mdl = rawModel.trim()
        if (url.isBlank() || mdl.isBlank()) {
            say(msg, "地址和模型名都要填，缺一个都连不上", danger)
            return
        }
        val old = btn.text
        btn.isEnabled = false
        btn.text = "测着呢…"
        say(msg, "正在连 $url……", textDim)
        scope.launch {
            val t0 = System.currentTimeMillis()
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val effort = Settings.of(this@SettingsActivity).reasoningEffort
                    val tk = if (effort != Settings.REASONING_OFF) 600 else 32
                    LlmClient(url, key, mdl, 30_000, effort)
                        .chat(listOf(ChatMsg("user", "只回一个字：好")), tk, 0.0)
                }.getOrElse { LlmResult.Err(it.message ?: "请求根本没发出去", 0) }
            }
            val cost = System.currentTimeMillis() - t0
            btn.isEnabled = true
            btn.text = old
            when (r) {
                is LlmResult.Ok ->
                    say(msg, "✓ 通了 · $mdl · ${cost}ms · 回了「${r.content.trim().take(16)}」", okGreen)

                is LlmResult.Err ->
                    say(msg, "✗ " + probeErr(r.code, r.message), danger)
            }
        }
    }

    /**
     * 把 HTTP 状态翻成「下一步该干嘛」。这里是配置页，不是任务气泡，
     * 所以不给安慰话，直接说清是哪一样填错了。
     */
    private fun probeErr(code: Int, msg: String): String = when {
        code == 401 || code == 403 -> "Key 不对或没权限（$code）"
        code == 402 -> "额度用完了（402），换一档或者充值"
        code == 404 -> "地址或模型名不对（404）· 点「拉取模型列表」看真名"
        code == 429 -> "被限流了（429）· 这一档暂时不能用，过会儿再测"
        code == 408 -> "30 秒没回字，超时了"
        code >= 500 -> "厂商自己的服务器出错（$code），不是你填错"
        code == 0 -> "连不上：${msg.take(50)} · 检查地址和网络"
        else -> "HTTP $code · ${msg.take(50)}"
    }

    private fun say(t: TextView, s: String, c: Int) {
        t.setTextColor(c)
        t.text = s
    }

    private fun unused(v: View) = v

    private companion object {
        const val HINT_PROBE = "填好可以点「测这一档」验证，只发一次请求，不影响已保存的档。"
    }
}
