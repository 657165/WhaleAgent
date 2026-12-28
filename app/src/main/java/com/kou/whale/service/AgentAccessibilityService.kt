package com.kou.whale.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import com.kou.whale.agent.AgentEngine
import com.kou.whale.agent.AgentHost
import com.kou.whale.core.AgentBus
import com.kou.whale.core.Capability
import com.kou.whale.core.Logx
import com.kou.whale.core.Settings
import com.kou.whale.overlay.OverlayManager
import com.kou.whale.screen.ActionExecutor
import com.kou.whale.screen.ScreenDumper
import com.kou.whale.screen.ScreenShooter
import com.kou.whale.screen.Snapshot

class AgentAccessibilityService : AccessibilityService(), AgentHost {

    companion object {
        @Volatile
        var instance: AgentAccessibilityService? = null
            private set

        val alive: Boolean get() = instance != null

        @Volatile
        var lastPkg: String = ""

        fun peekSnapshot(): Snapshot? = instance?.executor?.current
    }

    lateinit var dumper: ScreenDumper
        private set

    override lateinit var executor: ActionExecutor

    lateinit var engine: AgentEngine
        private set

    lateinit var overlay: OverlayManager
        private set

    override val hostContext: Context get() = this

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        AgentBus.init(applicationContext)
        dumper = ScreenDumper(this)
        executor = ActionExecutor(this, dumper)
        engine = AgentEngine(this)
        overlay = OverlayManager(this)
        runCatching { overlay.show() }
            .onFailure { Logx.e("Svc", "气泡创建失败", it) }

        if (Settings.of(this).keepAliveNotification) {
            runCatching { KeepAliveService.start(this) }
        }
        Logx.d("Svc", "无障碍已连接 · ${Capability.summary()}")
        AgentBus.system("我醒了 · ${Capability.summary()}")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg != "com.kou.whale") lastPkg = pkg
    }

    override fun onInterrupt() {
        Logx.d("Svc", "onInterrupt")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardown("无障碍被关了，我看不见了")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardown("服务销毁")
        super.onDestroy()
    }

    private fun teardown(reason: String) {
        if (instance === this) instance = null
        runCatching { engine.cancel(reason) }
        runCatching { overlay.hide() }
        AgentBus.system(reason)
        Logx.d("Svc", reason)
    }

    fun stopAgent(reason: String) {
        engine.cancel(reason)
    }

    // ------------------------------------------------------------- AgentHost

    override suspend fun confirm(question: String): Boolean? {
        val o = instance?.overlay ?: return false
        return o.confirm(question)
    }

    override suspend fun captureScreen(): String? = ScreenShooter.capture(this)

    override fun onTaskStart() {
        runCatching { overlay.setTaskMode(true) }
    }

    override fun onTaskEnd(success: Boolean, summary: String) {
        runCatching { overlay.setTaskMode(false) }
        runCatching { MainBridge.onFinished(success, summary) }
    }
}

/** 让 Activity 侧知道任务结束了（避免循环依赖） */
object MainBridge {
    @Volatile
    var onFinished: (Boolean, String) -> Unit = { _, _ -> }
}
