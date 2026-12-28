package com.kou.whale.ui

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.kou.whale.core.Journal
import com.kou.whale.core.JournalEntry
import com.kou.whale.core.Memo
import com.kou.whale.core.Memory

/**
 * 「她的记忆」：用户能看见她到底记住了什么，也能逐条删。
 * 记忆不是黑盒 —— 记错了要能自己纠正，记多了要能自己清。
 */
class MemoryActivity : Activity() {

    private lateinit var listBox: LinearLayout
    private lateinit var journalHead: LinearLayout
    private lateinit var journalCount: TextView
    private lateinit var journalClear: TextView
    private lateinit var journalBox: LinearLayout
    private lateinit var counter: TextView
    private lateinit var input: EditText
    private lateinit var clearBtn: TextView
    private lateinit var kindChips: List<TextView>

    private var newKind: String = Memory.KIND_PREF
    private var clearArmedAt = 0L
    private var journalClearArmedAt = 0L

    private val blue = Color.parseColor("#2B6CE8")
    private val textDark = Color.parseColor("#12243D")
    private val textDim = Color.parseColor("#6B7C93")
    private val danger = Color.parseColor("#E2503F")
    private val border = Color.parseColor("#DCE7F6")
    private val borderBlue = Color.parseColor("#C9DDFB")

    private fun dp(v: Int): Int = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Memory.init(applicationContext)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(26), dp(18), dp(30))
        }

        // 标题行
        val head = Ui.row(this)
        head.addView(
            Ui.text(this, "她的记忆", 20f, textDark, bold = true),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        head.addView(
            Ui.text(this, "关闭", 13f, textDim).apply {
                setPadding(dp(10), dp(6), dp(4), dp(6))
                setOnClickListener { finish() }
            }
        )
        body.addView(head, Ui.lpMatch())

        body.addView(
            Ui.text(
                this,
                "只记你自己说过的称呼、偏好、禁忌，和她在操作里摸出来的经验。她每次开工都会带上这些。" +
                    "记错了就在这里删掉，下次就不提了。下面还列着她替你做过的任务经历。",
                12f,
                textDim
            ).apply { setPadding(0, dp(4), 0, dp(16)) },
            Ui.lpMatch()
        )

        // 手动记一条：类型胶囊
        body.addView(
            Ui.text(this, "手动记一条", 12.5f, textDim)
                .apply { setPadding(0, 0, 0, dp(6)) },
            Ui.lpMatch()
        )
        val chipRow = Ui.row(this)
        kindChips = listOf(
            Memory.KIND_ADDRESS, Memory.KIND_PREF, Memory.KIND_AVOID, Memory.KIND_EXPERIENCE
        ).map { k ->
            val t = Ui.text(this, k, 12.5f, blue).apply {
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(7), dp(14), dp(7))
                setOnClickListener {
                    newKind = k
                    renderChips()
                }
            }
            chipRow.addView(t, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
            t
        }
        body.addView(chipRow, Ui.lpMatch().apply { bottomMargin = dp(8) })

        input = EditText(this).apply {
            hint = "比如：叫我阿七 / 亮度喜欢最低 / 别开振动"
            textSize = 13.5f
            setTextColor(textDark)
            setHintTextColor(Color.parseColor("#9AA9BC"))
            background = Ui.round(Color.WHITE, 12, this@MemoryActivity, 1, border)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            inputType = InputType.TYPE_CLASS_TEXT
            maxLines = 2
        }
        val inputRow = Ui.row(this)
        inputRow.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        inputRow.addView(
            Ui.text(this, "记一条", 13.5f, Color.WHITE, bold = true).apply {
                gravity = Gravity.CENTER
                background = Ui.round(blue, 12, this@MemoryActivity)
                setPadding(dp(16), dp(11), dp(16), dp(11))
                setOnClickListener { addNow() }
            },
            LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) }
        )
        body.addView(inputRow, Ui.lpMatch().apply { bottomMargin = dp(18) })

        counter = Ui.text(this, "", 12.5f, textDim)
        body.addView(counter, Ui.lpMatch().apply { bottomMargin = dp(6) })

        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(listBox, Ui.lpMatch())

        // ---- 她的经历（Journal）：做过什么、几步、成没成，可单删可清空
        journalHead = Ui.row(this).apply {
            setPadding(0, dp(22), 0, dp(6))
        }
        journalHead.addView(
            Ui.text(this, "她的经历", 15f, textDark, bold = true),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        journalCount = Ui.text(this, "", 12f, textDim)
        journalHead.addView(journalCount, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(10) })
        journalClear = Ui.text(this, "清空", 12.5f, danger).apply {
            setPadding(dp(8), dp(4), dp(4), dp(4))
            setOnClickListener { clearJournal() }
        }
        journalHead.addView(journalClear, LinearLayout.LayoutParams(-2, -2))
        body.addView(journalHead, Ui.lpMatch())

        journalBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(journalBox, Ui.lpMatch())

        body.addView(
            Ui.text(this, "设置页可以关掉记忆开关，关了之后新经历和新记忆都不再记。", 11.5f, textDim)
                .apply { setPadding(0, dp(14), 0, 0) },
            Ui.lpMatch()
        )

        clearBtn = Ui.text(this, "全部清空", 13f, danger).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setOnClickListener { clearAll() }
        }
        body.addView(clearBtn, Ui.lpMatch().apply { topMargin = dp(20) })

        setContentView(ScrollView(this).apply { addView(body) })
        renderChips()
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    // ---------------------------------------------------------------- render

    private fun renderChips() {
        kindChips.forEach { t ->
            val on = t.text.toString() == newKind
            t.setTextColor(if (on) Color.WHITE else blue)
            t.background = if (on) Ui.round(blue, 11, this)
            else Ui.round(Color.WHITE, 11, this, 1, borderBlue)
        }
    }

    private fun render() {
        val all = Memory.all()
        counter.text = if (all.isEmpty()) "还什么都没记" else "共 ${all.size} 条"
        renderJournal()

        listBox.removeAllViews()
        if (all.isEmpty()) {
            listBox.addView(
                Ui.text(this, "她现在什么都不记得。说一句「叫我阿七」试试。", 13f, textDim)
                    .apply { setPadding(0, dp(10), 0, dp(10)) },
                Ui.lpMatch()
            )
            clearBtn.visibility = View.GONE
            return
        }
        clearBtn.visibility = View.VISIBLE
        clearBtn.text = "全部清空"
        clearArmedAt = 0L

        all.sortedWith(
            compareBy<Memo> { rank(it.kind) }.thenByDescending { it.ts }
        ).forEach { m ->
            listBox.addView(item(m), Ui.lpMatch().apply { bottomMargin = dp(8) })
        }
    }

    private fun renderJournal() {
        val list = Journal.all().sortedByDescending { it.ts }
        journalCount.text = if (list.isEmpty()) "" else "共 ${list.size} 条"
        journalBox.removeAllViews()
        if (list.isEmpty()) {
            journalHead.visibility = View.GONE
            return
        }
        journalHead.visibility = View.VISIBLE
        list.forEach { e ->
            journalBox.addView(journalItem(e), Ui.lpMatch().apply { bottomMargin = dp(7) })
        }
    }

    private fun journalItem(e: JournalEntry): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.round(Color.WHITE, 13, this@MemoryActivity, 1, border)
            setPadding(dp(13), dp(10), dp(8), dp(10))
        }
        val line = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        line.addView(
            Ui.text(
                this,
                "${Journal.ago(e.ts)} · ${e.task}",
                13.5f,
                textDark
            )
        )
        line.addView(
            Ui.text(
                this,
                when {
                    e.steps == 0 -> "没动手"
                    e.ok -> "做了 ${e.steps} 步，完成"
                    else -> "做了 ${e.steps} 步，没做成"
                },
                11.5f,
                if (e.ok) textDim else danger
            ).apply { setPadding(0, dp(3), 0, 0) }
        )
        card.addView(line, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(
            Ui.text(this, "删", 13f, danger).apply {
                setPadding(dp(12), dp(8), dp(8), dp(8))
                setOnClickListener {
                    Journal.remove(e.ts)
                    Toast.makeText(this@MemoryActivity, "这条经历删了", Toast.LENGTH_SHORT).show()
                    renderJournal()
                }
            },
            LinearLayout.LayoutParams(-2, -2)
        )
        return card
    }

    /** 点两次才真清空经历 */
    private fun clearJournal() {
        val now = SystemClock.elapsedRealtime()
        if (journalClearArmedAt == 0L || now - journalClearArmedAt > 4000L) {
            journalClearArmedAt = now
            journalClear.text = "真的清空？"
            return
        }
        journalClearArmedAt = 0L
        Journal.clear()
        journalClear.text = "清空"
        Toast.makeText(this, "经历清空了", Toast.LENGTH_SHORT).show()
        renderJournal()
    }

    private fun rank(kind: String): Int = when (kind) {
        Memory.KIND_ADDRESS -> 0
        Memory.KIND_AVOID -> 1
        else -> 2
    }

    private fun item(m: Memo): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.round(Color.WHITE, 13, this@MemoryActivity, 1, border)
            setPadding(dp(13), dp(11), dp(8), dp(11))
        }
        val kindColor = when (m.kind) {
            Memory.KIND_ADDRESS -> "#2B6CE8"
            Memory.KIND_AVOID -> "#E2503F"
            else -> "#C98A2B"
        }
        val line = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        line.addView(Ui.text(this, m.kind, 11f, Color.parseColor(kindColor), bold = true))
        line.addView(
            Ui.text(this, m.text, 13.5f, textDark).apply { setPadding(0, dp(3), 0, 0) }
        )
        card.addView(line, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(
            Ui.text(this, "删", 13f, danger).apply {
                setPadding(dp(12), dp(8), dp(8), dp(8))
                setOnClickListener {
                    Memory.remove(m.id)
                    Toast.makeText(this@MemoryActivity, "忘了", Toast.LENGTH_SHORT).show()
                    render()
                }
            },
            LinearLayout.LayoutParams(-2, -2)
        )
        return card
    }

    // ----------------------------------------------------------------- write

    private fun addNow() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) {
            Toast.makeText(this, "先写点什么", Toast.LENGTH_SHORT).show()
            return
        }
        if (Memory.add(newKind, t)) {
            input.setText("")
            Toast.makeText(this, "记下了", Toast.LENGTH_SHORT).show()
            render()
        } else {
            Toast.makeText(this, "这条和已有的重复了，或者里面有不该记的东西", Toast.LENGTH_LONG).show()
        }
    }

    /** 点两次才真清空，避免手滑把记忆全删了 */
    private fun clearAll() {
        val now = SystemClock.elapsedRealtime()
        if (clearArmedAt == 0L || now - clearArmedAt > 4000L) {
            clearArmedAt = now
            clearBtn.text = "真的清空？再点一次"
            clearBtn.setTextColor(Color.WHITE)
            clearBtn.background = Ui.round(danger, 13, this)
            return
        }
        Memory.clear()
        clearBtn.background = null
        clearBtn.setTextColor(danger)
        Toast.makeText(this, "全忘了", Toast.LENGTH_SHORT).show()
        render()
    }
}
