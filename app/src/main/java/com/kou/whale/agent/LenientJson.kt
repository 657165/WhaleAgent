package com.kou.whale.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * 国产模型吐出来的 JSON 基本没法直接用：中文引号、单引号、True/None、尾逗号、裸 key、
 * ```json 围栏、半截被截断……这里是统一的清洗入口。
 */
object LenientJson {

    private val FENCE = Regex("```(?:json|JSON|javascript|js)?\\s*", RegexOption.IGNORE_CASE)
    private val BARE_KEY = Regex("([{,]\\s*)([A-Za-z_][A-Za-z0-9_\\-]*)\\s*:")
    private val TRAILING_COMMA = Regex(",\\s*([}\\]])")

    fun parseObject(raw: String): JSONObject? {
        val candidates = candidates(raw)
        for (c in candidates) {
            runCatching { JSONObject(c) }.getOrNull()?.let { return it }
            runCatching { JSONArray(c) }.getOrNull()?.let { arr -> arr.optJSONObject(0)?.let { return it } }
        }
        return null
    }

    fun parseArrayOrObject(raw: String): Any? {
        for (c in candidates(raw)) {
            runCatching { JSONObject(c) }.getOrNull()?.let { return it }
            runCatching { JSONArray(c) }.getOrNull()?.let { return it }
        }
        return null
    }

    private fun candidates(raw: String): List<String> {
        val out = ArrayList<String>(6)
        var s = raw.replace("\uFEFF", "").trim()
        s = s.replace(FENCE, "").replace("```", "").trim()
        if (s.isBlank()) return out
        out.add(s)

        val norm = normalize(s)
        if (norm != s) out.add(norm)

        extractFirstBalanced(s, '{')?.let { if (it != norm) out.add(it) }
        extractFirstBalanced(norm, '{')?.let { out.add(it) }
        extractFirstBalanced(s, '[')?.let { out.add(it) }

        val fixed = fixKeywords(norm)
        out.add(fixed)
        extractFirstBalanced(fixed, '{')?.let { out.add(it) }
        return out.distinct()
    }

    /** 全角标点 / 单引号 / 裸换行 → 合法 JSON 词法 */
    private fun normalize(src: String): String {
        val sb = StringBuilder(src.length + 16)
        var i = 0
        while (i < src.length) {
            val c = src[i]
            when {
                c == '"' -> {
                    sb.append('"')
                    i++
                    while (i < src.length) {
                        val d = src[i]
                        if (d == '\\' && i + 1 < src.length) {
                            sb.append(d).append(src[i + 1]); i += 2; continue
                        }
                        if (d == '"') { sb.append('"'); i++; break }
                        if (d == '\n') { sb.append("\\n"); i++; continue }
                        if (d == '\r') { i++; continue }
                        sb.append(d); i++
                    }
                }
                c == '\'' -> {
                    sb.append('"')
                    i++
                    while (i < src.length) {
                        val d = src[i]
                        if (d == '\\' && i + 1 < src.length) { sb.append(d).append(src[i + 1]); i += 2; continue }
                        if (d == '\'') { sb.append('"'); i++; break }
                        if (d == '"') { sb.append("\\\""); i++; continue }
                        if (d == '\n') { sb.append("\\n"); i++; continue }
                        sb.append(d); i++
                    }
                }
                c == '“' || c == '”' || c == '＂' -> { sb.append('"'); i++ }
                c == '‘' || c == '’' -> { sb.append('\''); i++ }
                c == '：' -> { sb.append(':'); i++ }
                c == '，' -> { sb.append(','); i++ }
                c == '｛' -> { sb.append('{'); i++ }
                c == '｝' -> { sb.append('}'); i++ }
                c == '［' -> { sb.append('['); i++ }
                c == '］' -> { sb.append(']'); i++ }
                c == '\u3000' -> { sb.append(' '); i++ }
                else -> { sb.append(c); i++ }
            }
        }
        return sb.toString()
    }

    private fun fixKeywords(s: String): String {
        var out = s
            .replace(Regex("\\bTrue\\b"), "true")
            .replace(Regex("\\bFalse\\b"), "false")
            .replace(Regex("\\bNone\\b"), "null")
            .replace(Regex("\\bundefined\\b"), "null")
            .replace(Regex("\\bNaN\\b"), "null")
        out = BARE_KEY.replace(out) { m -> m.groupValues[1] + "\"" + m.groupValues[2] + "\":" }
        repeat(3) { out = TRAILING_COMMA.replace(out, "$1") }
        return out
    }

    /** 从一堆废话里抠出第一个括号配平的 JSON 片段 */
    fun extractFirstBalanced(src: String, open: Char): String? {
        val close = if (open == '{') '}' else ']'
        val start = src.indexOf(open)
        if (start < 0) return null
        var depth = 0
        var inStr = false
        var esc = false
        var i = start
        while (i < src.length) {
            val c = src[i]
            if (inStr) {
                when {
                    esc -> esc = false
                    c == '\\' -> esc = true
                    c == '"' -> inStr = false
                }
            } else {
                when (c) {
                    '"' -> inStr = true
                    open -> depth++
                    close -> {
                        depth--
                        if (depth == 0) return src.substring(start, i + 1)
                    }
                }
            }
            i++
        }
        return null
    }
}
