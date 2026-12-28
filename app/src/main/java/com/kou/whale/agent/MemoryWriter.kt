package com.kou.whale.agent

import android.content.Context
import com.kou.whale.core.Logx
import com.kou.whale.core.Memory
import com.kou.whale.llm.ChatMsg
import com.kou.whale.llm.LlmClient
import com.kou.whale.llm.LlmResult
import org.json.JSONArray
import org.json.JSONObject

/**
 * 任务收尾后跑一次轻量抽取：把「用户这个人」的偏好沉淀进 Memory。
 *
 * 三条铁律：
 * 1. 只在任务正常结束时跑（被叫停的不跑，免得半截任务被误记）。
 * 2. 任何失败都静默 —— 用户不该因为「记不记住」看到一个报错。
 * 3. 抽出来还要过 Memory.add() 的去重与凭据过滤，模型说什么不算数。
 */
class MemoryWriter(private val ctx: Context, private val client: LlmClient) {

    private companion object {
        const val MAX_NEW = 3

        const val SYS =
            "你是一个记忆整理器。你只做一件事：从手机操作记录里抠出值得长期记住的用户信息。" +
                "你只输出 JSON 数组，不解释、不道歉、不加围栏。"

        const val RULES = """规则：
1. 只抽用户亲口说过、以后还能复用的东西：怎么称呼他、喜好、习惯、明确禁忌。
2. 一次性任务指令不算。"把WLAN关掉"、"打开设置"、"算一下12乘34" 本身不是偏好，别抽；
   但操作过程中如果发现了可复用的知识（某个设置在第几项、某个入口怎么找），
   要抽成「经验」——判断标准：下次做类似任务时这条还能帮上忙。
3. 每条不超过 30 个字，尽量用用户的原话，不要润色、不要加主语。
4. 最多 3 条。没有值得记的就输出 []，不要硬凑。
5. 绝对不记密码、验证码、卡号、账号、身份证。
6. kind 只能是这四个之一：称呼 / 偏好 / 禁忌 / 经验。
   - 称呼：他希望被怎么叫
   - 偏好：喜欢什么、习惯什么
   - 禁忌：不要做什么、讨厌什么
   - 经验：可复用的操作知识，比如「亮度调节在设置第 6 项」

只输出数组，格式：
[{"kind":"称呼","text":"叫他阿七"},{"kind":"经验","text":"飞行模式在设置第 3 项"}]"""
    }

    /**
     * @param task    用户这一轮的任务原话
     * @param heard   过程中用户说过/回应过的话（含 task 本身）
     * @param summary 她最后的收尾话
     * @param ok      任务是否顺利完成
     * @return 真正被记下的条目文字（已去重），可能为空
     */
    suspend fun harvest(
        task: String,
        heard: List<String>,
        summary: String,
        ok: Boolean
    ): List<String> {
        val t = task.trim()
        if (t.isEmpty()) return emptyList()
        Memory.init(ctx)

        val user = buildString {
            append("任务原话：").append(t).append('\n')
            val extra = heard.drop(1).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            if (extra.isNotEmpty()) {
                append("过程中用户说的话：\n")
                extra.take(8).forEach { append("- ").append(it.take(60)).append('\n') }
            }
            append("这次结果：").append(if (ok) "完成了" else "没做完")
            if (summary.isNotBlank()) append("（").append(summary.take(60)).append("）")
            append("\n\n").append(RULES)
        }

        val r = client.chat(listOf(ChatMsg("system", SYS), ChatMsg("user", user)), 260, 0.1)
        if (r !is LlmResult.Ok) {
            val err = r as LlmResult.Err
            Logx.d("Memory", "抽取跳过：${err.code} ${err.message.take(60)}")
            return emptyList()
        }

        val items = parseItems(r.content)
        if (items.isEmpty()) return emptyList()

        val added = ArrayList<String>(items.size)
        for (o in items.take(MAX_NEW)) {
            val text = o.optString("text", "").ifBlank { o.optString("content", "") }
            // org.json 会把 JSON null 读成字符串 "null"，挡一下
            if (text.isBlank() || text == "null") continue
            val kind = Memory.normalizeKind(o.optString("kind", Memory.KIND_PREF))
            if (Memory.add(kind, text)) added.add(text.trim())
        }
        if (added.isNotEmpty()) Logx.d("Memory", "本轮新增 ${added.size} 条")
        return added
    }

    /** 模型可能给数组、给单个对象、给 {"items":[...]}、给带围栏的脏东西 */
    private fun parseItems(raw: String): List<JSONObject> {
        val cleaned = ToolCallParser.sanitize(raw)
        val any = LenientJson.parseArrayOrObject(cleaned) ?: run {
            Logx.d("Memory", "抽取结果解析不出：${cleaned.take(120)}")
            return emptyList()
        }
        val arr: JSONArray = when (any) {
            is JSONArray -> any
            is JSONObject -> any.optJSONArray("items")
                ?: any.optJSONArray("memories")
                ?: any.optJSONArray("data")
                ?: if (any.has("text") || any.has("kind")) JSONArray().put(any) else JSONArray()
            else -> JSONArray()
        }
        val out = ArrayList<JSONObject>(arr.length())
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(it) }
        }
        return out
    }
}
