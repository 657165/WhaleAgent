package com.kou.whale.core

import android.content.Context
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList

enum class Role { USER, WHALE, ACTION, SYSTEM }

data class ChatMessage(
    val role: Role,
    val text: String,
    val ts: Long = System.currentTimeMillis(),
    /** ACTION 行的附加标记，例如 "ok" / "fail" / "warn" */
    val tag: String = ""
)

/**
 * 全局消息总线：agent 线程往里发，UI 订阅。同时落盘做历史。
 */
object AgentBus {

    private const val MAX_KEEP = 200

    val messages = CopyOnWriteArrayList<ChatMessage>()

    private val _flow = MutableSharedFlow<ChatMessage>(
        replay = 0,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val flow = _flow.asSharedFlow()

    @Volatile
    var running: Boolean = false
        private set

    private var appCtx: Context? = null

    fun init(ctx: Context) {
        if (appCtx != null) return
        appCtx = ctx.applicationContext
        load()
    }

    fun post(msg: ChatMessage) {
        messages.add(msg)
        while (messages.size > MAX_KEEP) messages.removeAt(0)
        _flow.tryEmit(msg)
        save()
    }

    fun say(text: String) {
        if (text.isBlank()) return
        post(ChatMessage(Role.WHALE, text.trim()))
    }

    fun action(text: String, tag: String = "") {
        post(ChatMessage(Role.ACTION, text, tag = tag))
    }

    fun user(text: String) {
        post(ChatMessage(Role.USER, text.trim()))
    }

    fun system(text: String) = post(ChatMessage(Role.SYSTEM, text))

    fun setRunning(v: Boolean) {
        running = v
    }

    fun clear() {
        messages.clear()
        save()
        appCtx?.let { Settings.of(it).clearChatHistory() }
    }

    private fun save() {
        val ctx = appCtx ?: return
        runCatching {
            val arr = JSONArray()
            messages.takeLast(80).forEach { m ->
                arr.put(
                    JSONObject()
                        .put("r", m.role.name)
                        .put("t", m.text)
                        .put("ts", m.ts)
                        .put("g", m.tag)
                )
            }
            Settings.of(ctx).saveChatHistory(arr.toString())
        }
    }

    private fun load() {
        val ctx = appCtx ?: return
        runCatching {
            val raw = Settings.of(ctx).chatHistoryJson()
            if (raw.isBlank() || raw == "[]") return
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val role = runCatching { Role.valueOf(o.optString("r", "WHALE")) }.getOrDefault(Role.WHALE)
                messages.add(
                    ChatMessage(
                        role = role,
                        text = o.optString("t", ""),
                        ts = o.optLong("ts", System.currentTimeMillis()),
                        tag = o.optString("g", "")
                    )
                )
            }
        }
    }
}
