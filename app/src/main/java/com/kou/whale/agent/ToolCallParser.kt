package com.kou.whale.agent

import com.kou.whale.core.Logx
import org.json.JSONArray
import org.json.JSONObject

data class ParsedToolCall(
    val name: String,
    val args: JSONObject,
    /** 命中的解析层级，便于排查 */
    val via: String,
    /** 工具调用前面的自然语言（她要说的那句话） */
    val preface: String = ""
)

/**
 * 五级兜底解析。国产 OpenAI 兼容服务几乎都不会给标准 tool_calls，
 * 全靠在正文里塞 <tool_call>{...}</tool_call>，而且经常裹 Markdown 围栏。
 */
object ToolCallParser {

    private val NAME_KEYS = listOf("name", "tool", "tool_name", "action", "function", "func", "command", "toolName")
    private val ARG_KEYS = listOf("arguments", "parameters", "params", "args", "input", "args_json", "options")

    private val ALIAS = mapOf(
        "click" to "tap", "click_element" to "tap", "tap_index" to "tap", "tap_on" to "tap", "press_button" to "tap",
        "type" to "input_text", "input" to "input_text", "set_text" to "input_text", "enter_text" to "input_text",
        "text_input" to "input_text", "type_text" to "input_text", "fill" to "input_text",
        "key" to "press_key", "press" to "press_key", "keypress" to "press_key", "key_event" to "press_key",
        "launch" to "open_app", "open" to "open_app", "start_app" to "open_app", "launch_app" to "open_app",
        "screenshot" to "look", "see" to "look", "view" to "look", "capture" to "look",
        "snapshot" to "observe", "screen" to "observe", "read_screen" to "observe", "observe_screen" to "observe",
        "longpress" to "long_press", "long_click" to "long_press", "hold" to "long_press",
        "done" to "finish", "end" to "finish", "stop" to "finish", "complete" to "finish", "task_done" to "finish",
        "answer" to "say", "speak" to "say", "talk" to "say", "reply" to "say",
        "ask" to "ask_user", "confirm" to "ask_user", "ask_human" to "ask_user",
        "sleep" to "wait", "delay" to "wait", "pause" to "wait"
    )

    /** chatglm_web_api 等服务会把提示词里的 <tool_call> 转成全角，模型跟着学；这里统一回来 */
    fun sanitize(raw: String): String = raw
        .replace('＜', '<')
        .replace('＞', '>')
        .replace('｛', '{')
        .replace('｝', '}')
        .replace('［', '[')
        .replace('］', ']')

    fun parse(rawContent: String, native: JSONArray?): ParsedToolCall? {
        val content = sanitize(rawContent)
        // 1) 原生 tool_calls
        if (native != null && native.length() > 0) {
            val first = native.optJSONObject(0)
            val fn = first?.optJSONObject("function")
            val nm = fn?.optString("name") ?: first?.optString("name")
            if (!nm.isNullOrBlank()) {
                val rawArgs = fn?.opt("arguments") ?: first?.opt("arguments")
                val args = toObject(rawArgs) ?: JSONObject()
                return finishCall(nm, args, "native", "")
            }
        }

        val text = content.replace("\uFEFF", "").trim()
        if (text.isBlank()) return null

        // 2) 整段就是一个 {name, arguments}
        LenientJson.parseObject(text)?.let { o ->
            fromObject(o, "whole")?.let { return it }
        }

        // 3) ```json 围栏里
        Regex("```(?:json|JSON)?\\s*([\\s\\S]*?)```").findAll(text).forEach { m ->
            LenientJson.parseObject(m.groupValues[1])?.let { o ->
                fromObject(o, "fence")?.let { return it }
            }
        }

        // 4) <tool_call>...</tool_call>
        val tagRe = Regex("<\\s*tool_(?:call|s)\\s*>([\\s\\S]*?)<\\s*/\\s*tool_(?:call|s)\\s*>", RegexOption.IGNORE_CASE)
        tagRe.findAll(text).forEach { m ->
            val inner = m.groupValues[1]
            LenientJson.parseObject(inner)?.let { o ->
                fromObject(o, "tag")?.let { return it }
            }
            LenientJson.parseArrayOrObject(inner).let { any ->
                if (any is JSONArray) {
                    any.optJSONObject(0)?.let { o -> fromObject(o, "tag-array")?.let { return it } }
                }
            }
        }

        // 4b) 只有开标签的半截输出
        val openOnly = text.indexOf("<tool_call>", ignoreCase = true)
        if (openOnly >= 0) {
            val rest = text.substring(openOnly)
            val brace = LenientJson.extractFirstBalanced(rest, '{')
            if (brace != null) {
                LenientJson.parseObject(brace)?.let { o ->
                    fromObject(o, "tag-open")?.let { return it }
                }
            }
        }

        // 5) 正文里第一个配平的 {...}
        LenientJson.extractFirstBalanced(text, '{')?.let { seg ->
            LenientJson.parseObject(seg)?.let { o ->
                fromObject(o, "braces")?.let { return it }
            }
        }

        Logx.d("Parse", "解析不出工具调用：${text.take(160)}")
        return null
    }

    /** 从 JSONObject 里抠出 name + arguments */
    private fun fromObject(o: JSONObject, via: String): ParsedToolCall? {
        // {"function": {"name": ..., "arguments": {...}}}
        val nested = o.optJSONObject("function")
        if (nested != null) {
            fromObject(nested, "$via>function")?.let { return it }
        }
        var nm: String? = null
        for (k in NAME_KEYS) {
            val v = o.opt(k)
            if (v is String && v.isNotBlank() && v != "null") { nm = v; break }
        }
        if (nm == null) return null

        var args = JSONObject()
        for (k in ARG_KEYS) {
            if (!o.has(k)) continue
            val parsed = toObject(o.opt(k))
            if (parsed != null) {
                args = parsed
                break
            }
        }
        if (args.length() == 0) {
            // 有些模型把参数平铺在同一层
            val flat = JSONObject()
            val it = o.keys()
            while (it.hasNext()) {
                val k = it.next()
                if (k.lowercase() in NAME_KEYS || k.lowercase() in ARG_KEYS) continue
                flat.put(k, o.opt(k))
            }
            if (flat.length() > 0) args = flat
        }
        return finishCall(nm, args, via, "")
    }

    private fun toObject(v: Any?): JSONObject? = when (v) {
        null -> null
        is JSONObject -> if (v.length() == 0) null else v
        is String -> {
            val s = v.trim()
            if (s.isBlank() || s == "null") null
            else LenientJson.parseObject(s)
        }
        else -> null
    }

    private fun finishCall(rawName: String, rawArgs: JSONObject, via: String, preface: String): ParsedToolCall? {
        val name = canonical(rawName) ?: return null
        return ParsedToolCall(name, normalizeArgs(name, rawArgs), via, preface)
    }

    private val KNOWN = setOf(
        "observe", "look", "tap", "long_press", "swipe", "scroll", "input_text",
        "press_key", "open_app", "wait", "say", "ask_user", "finish"
    )

    private fun canonical(raw: String): String? {
        var n = raw.trim().lowercase()
            .substringBefore('(')
            .replace('-', '_')
            .replace(' ', '_')
            .trim('_', '.', '"')
        if (n.startsWith("functions.")) n = n.removePrefix("functions.")
        if (n in KNOWN) return n

        if (n.startsWith("scroll_")) return "scroll"

        ALIAS[n]?.let { return it }

        // 前缀/包含兜底：tap_element / observe_screen_now
        KNOWN.firstOrNull { n == it || n.startsWith("${it}_") || n.endsWith("_$it") }?.let { return it }
        return null
    }

    // ---------------------------------------------------------- arg cleanup

    private fun normalizeArgs(name: String, args: JSONObject): JSONObject {
        val o = JSONObject()
        val it = args.keys()
        while (it.hasNext()) {
            val k = it.next()
            o.put(k, args.opt(k))
        }

        // index 别名
        if (!o.has("index")) {
            for (k in listOf("idx", "id", "i", "target", "element", "element_index", "element_id")) {
                if (o.has(k)) { o.put("index", o.opt(k)); break }
            }
        }
        val idx = o.opt("index")
        if (idx is String) {
            val digits = idx.replace("[", "").replace("]", "").trim()
            digits.toIntOrNull()?.let { o.put("index", it) }
        }
        if (o.has("index") && o.opt("index") == JSONObject.NULL) o.remove("index")

        // text 别名
        if (!o.has("text")) {
            for (k in listOf("content", "value", "string", "query", "input_text")) {
                val v = o.opt(k)
                if (v is String && v != "null") { o.put("text", v); break }
            }
        }
        // direction 别名
        if (!o.has("direction")) {
            for (k in listOf("dir", "to", "orient")) {
                val v = o.opt(k)
                if (v is String) { o.put("direction", v); break }
            }
        }
        if (name == "scroll" && !o.has("direction")) {
            val raw = args.toString().lowercase()
            o.put("direction", if (raw.contains("up") || raw.contains("上")) "up" else "down")
        }
        // 包名别名
        if (!o.has("package") && o.has("pkg")) o.put("package", o.opt("pkg"))
        if (!o.has("package") && o.has("package_name")) o.put("package", o.opt("package_name"))

        if (o.opt("index") == JSONObject.NULL) o.remove("index")
        return o
    }
}
