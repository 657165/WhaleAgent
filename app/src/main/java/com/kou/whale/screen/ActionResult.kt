package com.kou.whale.screen

/** 一个动作的执行结果，最终会被序列化成喂给模型的 JSON。 */
data class ActionResult(
    val ok: Boolean,
    val detail: String = "",
    val error: String? = null,
    val hint: String? = null,
    val extra: Map<String, String> = emptyMap()
) {
    fun toJson(): String {
        val sb = StringBuilder("{")
        sb.append("\"ok\":").append(ok)
        if (detail.isNotBlank()) sb.append(",\"detail\":").append(quote(detail))
        if (error != null) sb.append(",\"error\":").append(quote(error))
        if (hint != null) sb.append(",\"hint\":").append(quote(hint))
        for ((k, v) in extra) sb.append(',').append(quote(k)).append(':').append(quote(v))
        sb.append('}')
        return sb.toString()
    }

    companion object {
        fun ok(detail: String, vararg extra: Pair<String, String>) =
            ActionResult(true, detail, extra = extra.toMap())

        fun fail(error: String, hint: String = "") =
            ActionResult(false, error = error, hint = hint.ifBlank { null })

        private fun quote(s: String): String {
            val sb = StringBuilder("\"")
            for (c in s) {
                when (c) {
                    '"' -> sb.append("\\\"")
                    '\\' -> sb.append("\\\\")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> if (c < ' ') sb.append(' ') else sb.append(c)
                }
            }
            sb.append('"')
            return sb.toString()
        }
    }
}
