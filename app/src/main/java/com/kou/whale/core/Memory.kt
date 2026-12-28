package com.kou.whale.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class Memo(
    val id: String,
    /** 称呼 / 偏好 / 禁忌 */
    val kind: String,
    val text: String,
    val ts: Long
)

/**
 * 跨任务的长期记忆：只记用户亲口说过的称呼、偏好、禁忌。
 *
 * 故意不做向量检索、不引数据库 —— 就是一个几十条的小 JSON 文件，
 * 每次开工整体拼进 system，成本可控、行为可预期、用户能看懂也能自己删。
 */
object Memory {

    const val KIND_ADDRESS = "称呼"
    const val KIND_AVOID = "禁忌"
    const val KIND_PREF = "偏好"
    /** 可复用的操作知识：「某功能在设置的哪一项」「某个入口怎么找」 */
    const val KIND_EXPERIENCE = "经验"

    private const val FILE_NAME = "memory.json"
    private const val TMP_NAME = "memory.json.tmp"
    private const val MAX = 40
    private const val MAX_TEXT = 40
    private const val PROMPT_MAX_ITEMS = 20
    private const val PROMPT_MAX_CHARS = 600

    /** 记忆里永远不许出现凭据。中文按包含判，英文按词边界判（避免 pinterest 命中 pin） */
    private val CREDENTIAL_CN = listOf(
        "密码", "验证码", "动态码", "安全码", "校验码", "口令", "卡号", "账号", "身份证", "密钥"
    )
    private val CREDENTIAL_EN = Regex(
        "(?i)\\b(password|passwd|passcode|pin|otp|cvv|token|secret|account)\\b"
    )

    private val cached = ArrayList<Memo>()
    private var file: File? = null

    // ------------------------------------------------------------- lifecycle

    fun init(ctx: Context) {
        if (file != null) return
        val dir = ctx.applicationContext.filesDir
        file = File(dir, FILE_NAME)
        load()
    }

    // ------------------------------------------------------------------ read

    @Synchronized
    fun all(): List<Memo> = cached.toList()

    @Synchronized
    fun size(): Int = cached.size

    @Synchronized
    fun isEmpty(): Boolean = cached.isEmpty()

    // ----------------------------------------------------------------- write

    /** 返回 true 表示真的记下了（非重复、非凭据、非空） */
    @Synchronized
    fun add(kind: String, raw: String): Boolean {
        val text = tidy(raw)
        if (text.length < 2) return false
        if (looksLikeCredential(text)) {
            Logx.d("Memory", "拒收凭据类记忆：${text.take(20)}")
            return false
        }
        val k = normalizeKind(kind)
        if (isDuplicate(k, text)) return false

        cached.add(Memo(UUID.randomUUID().toString().take(8), k, text, System.currentTimeMillis()))
        evict()
        save()
        Logx.d("Memory", "记下 [$k] $text")
        return true
    }

    @Synchronized
    fun remove(id: String): Boolean {
        val ok = cached.removeAll { it.id == id }
        if (ok) save()
        return ok
    }

    @Synchronized
    fun clear() {
        cached.clear()
        save()
    }

    // ------------------------------------------------------------ prompt view

    /**
     * 拼成塞进 system 的那几行。空记忆返回 ""。
     * 排序：称呼 > 禁忌 > 偏好（称呼最省事，偏好最多也最可丢）。
     */
    @Synchronized
    fun renderPrompt(): String {
        if (cached.isEmpty()) return ""
        val ordered = cached.sortedBy { rankOf(it.kind) }
        val sb = StringBuilder()
        var chars = 0
        var used = 0
        for (m in ordered) {
            if (used >= PROMPT_MAX_ITEMS) break
            val line = "- ${m.kind}：${m.text}\n"
            if (chars + line.length > PROMPT_MAX_CHARS && used > 0) break
            sb.append(line)
            chars += line.length
            used++
        }
        return sb.toString().trimEnd()
    }

    // ---------------------------------------------------------------- helpers

    private fun rankOf(kind: String): Int = when (kind) {
        KIND_ADDRESS -> 0
        KIND_AVOID -> 1
        KIND_PREF -> 2
        KIND_EXPERIENCE -> 3
        else -> 2
    }

    fun normalizeKind(raw: String): String {
        val s = raw.trim()
        return when {
            s.contains("称呼") || s.contains("名字") || s.contains("name", true) -> KIND_ADDRESS
            s.contains("禁忌") || s.contains("别") || s.contains("禁止") || s.contains("avoid", true) -> KIND_AVOID
            s.contains("经验") || s.contains("技巧") || s.contains("在哪") -> KIND_EXPERIENCE
            else -> KIND_PREF
        }
    }

    /** 从文字里猜类型，手动添加时用 */
    fun guessKind(raw: String): String = when {
        raw.contains("叫我") || raw.contains("称呼") || raw.contains("叫我什么") -> KIND_ADDRESS
        raw.startsWith("别") || raw.contains("不要") || raw.contains("禁止") -> KIND_AVOID
        else -> KIND_PREF
    }

    private fun tidy(raw: String): String {
        var s = raw.replace("\n", " ").replace("\r", " ").trim()
        s = s.trim(' ', '-', '·', '、', '，', ',', '。', '.', ':', '：', '「', '」', '"', '\'')
        s = s.replace(Regex("\\s+"), " ")
        if (s.length > MAX_TEXT) s = s.take(MAX_TEXT)
        return s
    }

    /** internal：Journal 也用同一套凭据红线 */
    internal fun looksLikeCredential(s: String): Boolean {
        if (CREDENTIAL_CN.any { s.contains(it) }) return true
        return CREDENTIAL_EN.containsMatchIn(s)
    }

    private fun norm(s: String): String =
        s.lowercase().filter { it.isLetterOrDigit() }

    private fun isDuplicate(kind: String, text: String): Boolean {
        val n = norm(text)
        if (n.length < 2) return true
        return cached.any { m ->
            if (m.kind != kind) return@any false
            val e = norm(m.text)
            if (e == n) return@any true
            // 一条包含另一条，且短的那条够长，才算重复
            val short = if (e.length <= n.length) e else n
            val long = if (e.length <= n.length) n else e
            short.length >= 4 && long.contains(short)
        }
    }

    private fun evict() {
        while (cached.size > MAX) {
            // 先丢最旧的「偏好」，再丢「经验」，然后才是「禁忌」；称呼绝不主动丢
            val victim = cached.filter { it.kind == KIND_PREF }.minByOrNull { it.ts }
                ?: cached.filter { it.kind == KIND_EXPERIENCE }.minByOrNull { it.ts }
                ?: cached.filter { it.kind == KIND_AVOID }.minByOrNull { it.ts }
                ?: break
            cached.remove(victim)
        }
    }

    // ------------------------------------------------------------------- disk

    private fun load() {
        val f = file ?: return
        if (!f.exists()) return
        runCatching {
            val raw = f.readText(Charsets.UTF_8)
            if (raw.isBlank()) return
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val text = o.optString("text", "").trim()
                if (text.isEmpty()) continue
                cached.add(
                    Memo(
                        id = o.optString("id", "").ifBlank { UUID.randomUUID().toString().take(8) },
                        kind = normalizeKind(o.optString("kind", KIND_PREF)),
                        text = text,
                        ts = o.optLong("ts", System.currentTimeMillis())
                    )
                )
            }
            Logx.d("Memory", "载入 ${cached.size} 条记忆")
        }.onFailure {
            Logx.e("Memory", "读记忆文件失败，按空处理", it)
            cached.clear()
        }
    }

    private fun save() {
        val f = file ?: return
        runCatching {
            val arr = JSONArray()
            cached.forEach { m ->
                arr.put(
                    JSONObject()
                        .put("id", m.id)
                        .put("kind", m.kind)
                        .put("text", m.text)
                        .put("ts", m.ts)
                )
            }
            val tmp = File(f.parentFile, TMP_NAME)
            tmp.writeText(arr.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(f)) {
                f.delete()
                if (!tmp.renameTo(f)) {
                    // rename 失败就退化成直接写，别把数据丢了
                    f.writeText(arr.toString(), Charsets.UTF_8)
                    tmp.delete()
                }
            }
        }.onFailure { Logx.e("Memory", "写记忆文件失败", it) }
    }
}
