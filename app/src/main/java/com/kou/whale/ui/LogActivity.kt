package com.kou.whale.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.kou.whale.core.AgentBus
import com.kou.whale.core.Logx

class LogActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var box: TextView
    private lateinit var scroll: ScrollView

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1200)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@LogActivity, 16), Ui.dp(this@LogActivity, 24), Ui.dp(this@LogActivity, 16), Ui.dp(this@LogActivity, 16))
        }

        val head = Ui.row(this)
        head.addView(Ui.text(this, "运行日志", 18f, Color.parseColor("#12243D"), bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(
            Ui.text(this, "复制", 13f, Color.parseColor("#2B6CE8")).apply {
                setPadding(Ui.dp(this@LogActivity, 12), Ui.dp(this@LogActivity, 6), Ui.dp(this@LogActivity, 12), Ui.dp(this@LogActivity, 6))
                background = Ui.round(Color.WHITE, 12, this@LogActivity, 1, Color.parseColor("#C9DDFB"))
                setOnClickListener {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("whale-log", Logx.dump()))
                    Toast.makeText(this@LogActivity, "已复制", Toast.LENGTH_SHORT).show()
                }
            }
        )
        head.addView(
            Ui.text(this, "清空", 13f, Color.parseColor("#6B7C93")).apply {
                setPadding(Ui.dp(this@LogActivity, 12), Ui.dp(this@LogActivity, 6), Ui.dp(this@LogActivity, 4), Ui.dp(this@LogActivity, 6))
                setOnClickListener { Logx.clear(); AgentBus.clear(); refresh() }
            }
        )
        body.addView(head, Ui.lpMatch().apply { bottomMargin = Ui.dp(this@LogActivity, 10) })

        box = Ui.text(this, "", 10.5f, Color.parseColor("#3A4A60"), mono = true).apply {
            setTextIsSelectable(true)
            gravity = Gravity.START
        }
        scroll = ScrollView(this).apply { addView(box) }
        body.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        setContentView(body)
    }

    override fun onResume() {
        super.onResume()
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    private fun refresh() {
        val txt = Logx.dump()
        if (txt != box.text.toString()) {
            box.text = txt
            scroll.post { scroll.fullScroll(android.view.View.FOCUS_DOWN) }
        }
    }
}
