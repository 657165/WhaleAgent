package com.kou.whale.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class JournalEntry(
    val ts: Long,
    val task: String,
    val ok: Boolean,
    val steps: Int
)

/**
 * 跨任务的「经历」：她替你做过什么。和 Memory 的分工——
 *   Memory 回答「你是谁」（称呼/偏好/禁忌，用户亲口说的）
 *   Journal 回答「我们做过什么」（每次任务的指令、步数、结果）
 *
 * 每个任务收尾追加一条，纯本地拼装：不调模型、不花额度、不碰屏幕内容。
 * 参考记忆分工铁律：只存「做了什么+结果」，屏幕上一眼过的内容（聊天记录、
 * 照片、网页正文）永远不进这里。
 *
 * 上限 20 条、超 14 天自动清；渲染预算 8 条 / 500 字符。
 */
object Journal {

    private const val FILE_NAME = "journal.json"
    private const val TMP_NAME = "journal.json.tmp"
    private const val MAX = 20
    private const val FOLD_TAKE = 10
    private const val MAX_TASK = 30
    private const val MAX_AGE_MS = 14L * 24 * 3600 * 1000
    private const val PROMPT_MAX_ITEMS = 8
    private const val PROMPT_MAX_CHARS = 500
    private const val MAX_DIGEST = 600

    private const val DAY_MS = 24L * 3600 * 1000

    private var file: File? = null
    private val cached = ArrayList<JournalEntry>()

    /** 更早经历的长期摘要（迭代式：旧摘要 + 最老一批 → 新摘要），也落盘 */
    private var digest: String = ""

    // ------------------------------------------------------------- lifecycle

    fun init(ctx: Context) {
        if (file != null) return
        val dir = ctx.applicationContext.filesDir
        file = File(dir, FILE_NAME)
        load()
    }

    // ------------------------------------------------------------------ read

    @Synchronized
    fun all(): List<JournalEntry> = cached.toList()

    @Synchronized
    fun size(): Int = cached.size

    @Synchronized
    fun clear() {
        if (cached.isEmpty()) return
        cached.clear()
        save()
        Logx.d("Journal", "经历已全部清空")
    }

    /** 拼进 system 的「最近的经历」小节。空字符串表示还没有经历。 */
    @Synchronized
    fun renderPrompt(): String {
        if (cached.isEmpty() && digest.isBlank()) return ""
        val now = System.currentTimeMillis()
        val sb = StringBuilder()
        var chars = 0

        // 长期摘要放最前——它最稳定，也最该先进预算
        if (digest.isNotBlank()) {
            val head = "（更早的事，摘要）\n${digest}\n"
            sb.append(head)
            chars += head.length
        }

        val lines = ArrayList<String>()
        // 最近的排前面：预算不够时保住最新的
        for (e in cached.reversed()) {
            if (lines.size >= PROMPT_MAX_ITEMS) break
            val line = "- ${fmtAgo(now - e.ts)} · ${e.task} · ${fmtOutcome(e)}"
            if (chars + line.length > PROMPT_MAX_CHARS) break
            lines.add(line)
            chars += line.length
        }
        sb.append(lines.joinToString("\n"))
        return sb.toString().trim()
    }

    /** 给记忆页用的「多久之前」，与 prompt 里的口径一致 */
    fun ago(ts: Long): String = fmtAgo(System.currentTimeMillis() - ts)

    // ------------------------------------------------------------------ 折叠

    /**
     * 条数到上限时，取最老一批准备折叠。只读不改——等 LLM 成功后 commitFold()
     * 才真正删除。失败的话下次任务再试，期间新 append 不受影响。
     */
    @Synchronized
    fun pendingFold(): Pair<String, List<JournalEntry>>? {
        if (cached.size < MAX) return null
        return digest to cached.take(FOLD_TAKE)
    }

    /** 折叠成功：换新摘要、删掉已折的那批 */
    @Synchronized
    fun commitFold(newDigest: String) {
        if (cached.size < FOLD_TAKE) return
        repeat(FOLD_TAKE) { cached.removeAt(0) }
        digest = newDigest.take(MAX_DIGEST)
        save()
        Logx.d("Journal", "经历折叠完成，剩 ${cached.size} 条，摘要 ${digest.length} 字")
    }

    // ------------------------------------------------------------------ 删除

    /** 记忆页单条删除（按 ts 匹配） */
    @Synchronized
    fun remove(ts: Long): Boolean {
        val idx = cached.indexOfFirst { it.ts == ts }
        if (idx < 0) return false
        cached.removeAt(idx)
        save()
        return true
    }

    private fun fmtOutcome(e: JournalEntry): String = when {
        e.steps == 0 -> "没动手"
        e.ok -> "${e.steps} 步完成"
        else -> "${e.steps} 步，没做成"
    }

    /** 时间感必须显式写出来——模型不会自己换算 epoch */
    private fun fmtAgo(ms: Long): String {
        val s = ms / 1000
        return when {
            s < 90 -> "刚刚"
            s < 3600 -> "${s / 60} 分钟前"
            s < DAY_MS -> "${s / 3600} 小时前"
            s < 7 * DAY_MS -> "${s / DAY_MS} 天前"
            else -> SimpleDateFormat("M月d日", Locale.getDefault()).format(Date(System.currentTimeMillis() - ms))
        }
    }

    // ------------------------------------------------------------------ write

    @Synchronized
    fun append(task: String, ok: Boolean, steps: Int) {
        val t = tidy(task)
        if (t.isEmpty()) return
        if (Memory.looksLikeCredential(t)) {
            Logx.d("Journal", "拒收凭据类任务：${t.take(20)}")
            return
        }
        // 和上一条一模一样的不记（连发同一指令反复跑很常见）
        if (cached.lastOrNull()?.let { it.task == t && it.ok == ok && it.steps == steps } == true) return

        cached.add(JournalEntry(System.currentTimeMillis(), t, ok, steps))
        evict()
        save()
        Logx.d("Journal", "记下经历：$t（${if (ok) "成" else "败"}，$steps 步），共 ${cached.size} 条")
    }

    /** 截断 + 压空白 + 凭据兜底 */
    private fun tidy(raw: String): String =
        raw.replace(Regex("\\s+"), " ").trim().take(MAX_TASK)

    private fun evict() {
        val now = System.currentTimeMillis()
        // 先按条数裁（保留最新的），再按年龄裁
        while (cached.size > MAX) cached.removeAt(0)
        cached.removeAll { now - it.ts > MAX_AGE_MS }
    }

    private fun load() {
        val f = file ?: return
        runCatching {
            if (!f.exists()) return
            val root = runCatching { JSONObject(f.readText()) }.getOrElse {
                // 旧版是纯数组，兼容读一次
                JSONObject().put("entries", JSONArray(f.readText()))
            }
            val arr = root.optJSONArray("entries") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                cached.add(
                    JournalEntry(
                        ts = o.optLong("ts"),
                        task = o.optString("task"),
                        ok = o.optBoolean("ok"),
                        steps = o.optInt("steps")
                    )
                )
            }
            digest = root.optString("digest").orEmpty()
            Logx.d("Journal", "载入 ${cached.size} 条经历${if (digest.isNotBlank()) "（含长期摘要）" else ""}")
        }.onFailure {
            // 半截 JSON 直接重开，别让一个坏文件卡死启动
            Logx.e("Journal", "经历文件读不出来，重开：${it.message}")
            cached.clear()
        }
    }

    private fun save() {
        val f = file ?: return
        runCatching {
            val arr = JSONArray()
            cached.forEach { e ->
                arr.put(
                    JSONObject()
                        .put("ts", e.ts)
                        .put("task", e.task)
                        .put("ok", e.ok)
                        .put("steps", e.steps)
                )
            }
            val root = JSONObject()
                .put("digest", digest)
                .put("entries", arr)
            val tmp = File(f.parentFile, TMP_NAME)
            tmp.writeText(root.toString())
            if (!tmp.renameTo(f)) {
                // rename 失败（目标被占用等）就直接覆盖写，别静默丢数据
                f.writeText(root.toString())
                tmp.delete()
            }
        }.onFailure { Logx.e("Journal", "经历写盘失败：${it.message}") }
    }
}
