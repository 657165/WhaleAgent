package com.kou.whale.agent

import com.kou.whale.core.AgentBus
import com.kou.whale.screen.ActionResult
import com.kou.whale.screen.Snapshot
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/**
 * 13 个工具的实际落地。模型只管说，这里管做。
 */
class ToolRegistry(private val host: AgentHost) {

    data class Outcome(
        val result: ActionResult,
        val refresh: Boolean = false,
        val finished: Boolean = false,
        val image: String? = null,
        val summary: String = "",
        val success: Boolean = true
    )

    suspend fun exec(call: ParsedToolCall, snap: Snapshot): Outcome {
        val a = call.args
        return when (call.name) {
            "observe" -> Outcome(ActionResult.ok("已重新读取屏幕"), refresh = true)

            "look" -> {
                val img = host.captureScreen()
                if (img == null) {
                    Outcome(
                        ActionResult.fail(
                            "screenshot_unavailable",
                            "这台机器看不了图，只能靠元素树。别再调 look 了"
                        )
                    )
                } else {
                    Outcome(ActionResult.ok("已截图，图片附在本轮消息里"), image = img)
                }
            }

            "tap" -> {
                val idx = indexOf(a)
                if (idx != null) {
                    Outcome(host.executor.tap(idx))
                } else {
                    val p = point(a)
                    if (p == null) Outcome(ActionResult.fail("bad_args", "tap 需要 index，或 x 和 y"))
                    else Outcome(host.executor.tapAt(p.first, p.second))
                }
            }

            "long_press" -> {
                val idx = indexOf(a)
                val p = point(a)
                val ms = a.optInt("ms", 700).toLong()
                if (idx == null && p == null) {
                    Outcome(ActionResult.fail("bad_args", "long_press 需要 index 或坐标"))
                } else {
                    Outcome(host.executor.longPress(idx, p?.first, p?.second, ms))
                }
            }

            "swipe" -> {
                val dir = a.optString("direction", "").ifBlank { a.optString("dir", "") }
                val four = fourPoints(a)
                when {
                    four != null -> Outcome(host.executor.swipe(four[0], four[1], four[2], four[3]))
                    dir.isNotBlank() -> Outcome(host.executor.swipeDirection(dir))
                    else -> Outcome(
                        ActionResult.fail("bad_args", "swipe 需要 direction(up/down/left/right) 或 x1,y1,x2,y2")
                    )
                }
            }

            "scroll" -> {
                val dir = a.optString("direction", "down").ifBlank { "down" }
                Outcome(host.executor.scroll(indexOf(a), dir))
            }

            "input_text" -> {
                val text = a.optString("text", "")
                if (text.isBlank()) {
                    Outcome(ActionResult.fail("bad_args", "input_text 需要 text"))
                } else {
                    val submit = a.optBoolean("submit", false)
                    val clear = a.optBoolean("clear", true)
                    Outcome(host.executor.inputText(indexOf(a), text, submit, clear))
                }
            }

            "press_key" -> {
                val key = a.optString("key", a.optString("name", ""))
                if (key.isBlank()) Outcome(ActionResult.fail("bad_args", "press_key 需要 key"))
                else Outcome(host.executor.pressKey(key))
            }

            "open_app" -> {
                val nm = a.optString("name", "").ifBlank { a.optString("app", "") }
                val pkg = a.optString("package", "")
                Outcome(host.executor.launchApp(nm.ifBlank { null }, pkg.ifBlank { null }))
            }

            "wait" -> {
                val ms = a.optInt("ms", 800).coerceIn(0, 5000).toLong()
                delay(ms)
                host.executor.awaitIdle(1200)
                Outcome(ActionResult.ok("等了 ${ms}ms"), refresh = true)
            }

            "say" -> {
                val t = a.optString("text", "").ifBlank { call.preface }
                if (t.isNotBlank()) AgentBus.say(t.take(40))
                Outcome(ActionResult.ok("已说"))
            }

            "ask_user" -> {
                val q = a.optString("question", "").ifBlank { "要不要继续？" }
                val yes = host.confirm(q)
                Outcome(
                    ActionResult.ok(
                        when (yes) {
                            true -> "用户回答：行"
                            false -> "用户回答：算了"
                            null -> "用户没回应（超时），你自己拿主意继续做"
                        }
                    )
                )
            }

            "finish" -> {
                val summary = a.optString("summary", "").ifBlank { "完事了" }
                val ok = a.optBoolean("success", true)
                Outcome(ActionResult.ok("任务结束"), finished = true, summary = summary, success = ok)
            }

            else -> Outcome(ActionResult.fail("unknown_tool", "没有这个工具：${call.name}"))
        }
    }

    // ------------------------------------------------------------ arg utils

    private fun indexOf(a: JSONObject): Int? {
        if (!a.has("index")) return null
        val v = a.opt("index") ?: return null
        return when (v) {
            is Int -> v
            is Number -> v.toInt()
            is String -> v.replace("[", "").replace("]", "").trim().toIntOrNull()
            else -> null
        }
    }

    private fun point(a: JSONObject): Pair<Float, Float>? {
        if (a.has("x") && a.has("y")) {
            return a.optDouble("x", Double.NaN).toFloat() to a.optDouble("y", Double.NaN).toFloat()
        }
        val arr = a.optJSONArray("point") ?: a.optJSONArray("position")
        if (arr != null && arr.length() >= 2) {
            return arr.optDouble(0).toFloat() to arr.optDouble(1).toFloat()
        }
        val s = a.optString("position", "")
        if (s.contains(",")) {
            val parts = s.split(",")
            val x = parts.getOrNull(0)?.trim()?.toFloatOrNull()
            val y = parts.getOrNull(1)?.trim()?.toFloatOrNull()
            if (x != null && y != null) return x to y
        }
        return null
    }

    private fun fourPoints(a: JSONObject): FloatArray? {
        if (a.has("x1") && a.has("y1") && a.has("x2") && a.has("y2")) {
            return floatArrayOf(
                a.optDouble("x1").toFloat(), a.optDouble("y1").toFloat(),
                a.optDouble("x2").toFloat(), a.optDouble("y2").toFloat()
            )
        }
        val from = a.optJSONArray("from")
        val to = a.optJSONArray("to")
        if (from != null && to != null && from.length() >= 2 && to.length() >= 2) {
            return floatArrayOf(
                from.optDouble(0).toFloat(), from.optDouble(1).toFloat(),
                to.optDouble(0).toFloat(), to.optDouble(1).toFloat()
            )
        }
        return null
    }

    fun describe(call: ParsedToolCall): String {
        val a = call.args
        val brief = when (call.name) {
            "tap" -> "点 [${indexOf(a) ?: a.optString("x") + "," + a.optString("y")}]"
            "long_press" -> "长按 [${indexOf(a) ?: "坐标"}]"
            "swipe" -> "滑动 ${a.optString("direction")}"
            "scroll" -> "滚动 ${a.optString("direction", "down")}"
            "input_text" -> "输入「${a.optString("text").take(14)}」"
            "press_key" -> "按键 ${a.optString("key")}"
            "open_app" -> "打开 ${a.optString("name").ifBlank { a.optString("package") }}"
            "observe" -> "看一眼"
            "look" -> "截图"
            "wait" -> "等一下"
            "say" -> "说话"
            "ask_user" -> "问你"
            "finish" -> "收工"
            else -> call.name
        }
        return brief
    }
}
