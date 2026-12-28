package com.kou.whale.llm

import com.kou.whale.core.Logx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class ChatMsg(
    val role: String,
    val text: String,
    /** base64 jpeg，可选；有值时 content 会变成多模态数组 */
    val imageBase64: String? = null
)

sealed class LlmResult {
    data class Ok(
        val content: String,
        val nativeToolCalls: JSONArray?,
        val usage: String
    ) : LlmResult()

    data class Err(val message: String, val code: Int = 0, val body: String = "") : LlmResult()
}

/**
 * 最小 OpenAI 兼容客户端。
 * 故意不引 OkHttp（本机无缓存），也故意不发 tools 字段（国产代理常因未知字段 400）。
 */
class LlmClient(
    private val baseUrl: String,
    private val apiKey: String,
    private val model: String,
    private val timeoutMs: Int = 60_000,
    /** off 不发任何思考参数；其它值原样放进 reasoning_effort */
    private val reasoningEffort: String = "off"
) {

    /**
     * 算出接口根。三种写法都认：
     *   https://api.deepseek.com            → 补 /v1
     *   https://open.bigmodel.cn/api/paas/v4 → 已有版本段，原样用
     *   https://x/v1/chat/completions        → 去掉尾段
     * 不能像以前那样只看 endsWith("/v1")，智谱的 v4 会被拼成 /v4/v1 打 404。
     */
    private fun apiBase(): String {
        var b = baseUrl.trim().trimEnd('/')
        if (b.endsWith("/chat/completions")) b = b.removeSuffix("/chat/completions").trimEnd('/')
        if (!Regex("/v\\d+$").containsMatchIn(b)) b = "$b/v1"
        return b
    }

    private fun endpoint(): String = "${apiBase()}/chat/completions"

    fun modelsEndpoint(): String = "${apiBase()}/models"

    /**
     * 拉厂商真实可用的模型名。宁可多一次请求，也别让用户凭记忆敲
     * `glm-5.3-flash` 这种带版本号的名字——敲错只会得到「接口地址或模型名不对」，
     * 分不清是哪个错。失败一律返回空列表，不抛。
     */
    suspend fun listModels(): List<String> = withContext(Dispatchers.IO) {
        val url = modelsEndpoint()
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 15_000
                setRequestProperty("Accept", "application/json")
                if (apiKey.isNotBlank()) setRequestProperty("Authorization", "Bearer $apiKey")
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { s ->
                BufferedReader(InputStreamReader(s, Charsets.UTF_8)).readText()
            } ?: ""
            if (code !in 200..299) {
                Logx.e("LLM", "拉模型列表 HTTP $code: ${text.take(200)}")
                return@withContext emptyList()
            }
            val root = runCatching { JSONObject(text) }.getOrNull() ?: return@withContext emptyList()
            val arr = root.optJSONArray("data") ?: root.optJSONArray("models")
                ?: return@withContext emptyList()
            val out = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").ifBlank { o.optString("name") }
                if (id.isNotBlank()) out.add(id)
            }
            out.sorted()
        } catch (t: Throwable) {
            Logx.e("LLM", "拉模型列表失败", t)
            emptyList()
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    suspend fun chat(
        messages: List<ChatMsg>,
        maxTokens: Int = 512,
        temperature: Double = 0.2
    ): LlmResult = withContext(Dispatchers.IO) {
        val url = endpoint()
        // 思考参数是可选字段。不支持它的厂商多半会 400 —— 所以带 400 自愈：
        // 只要报错里提到 reasoning，就剥掉这个参数原样再发一次，别让一个
        // 「锦上添花」的开关把整个任务打死。
        var withReasoning = reasoningEffort != "off" && reasoningEffort.isNotBlank()
        var attempt = 0
        while (true) {
            attempt++
            var conn: HttpURLConnection? = null
            try {
                val body = JSONObject().apply {
                    put("model", model)
                    put("temperature", temperature)
                    put("max_tokens", maxTokens)
                    put("stream", false)
                    if (withReasoning) put("reasoning_effort", reasoningEffort)
                    put("messages", JSONArray().apply {
                        messages.forEach { m -> put(buildMessage(m)) }
                    })
                }

                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15_000
                    readTimeout = timeoutMs
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "application/json")
                    if (apiKey.isNotBlank()) {
                        setRequestProperty("Authorization", "Bearer $apiKey")
                        setRequestProperty("x-api-key", apiKey)
                    }
                }

                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.use { s ->
                    BufferedReader(InputStreamReader(s, Charsets.UTF_8)).readText()
                } ?: ""

                if (code !in 200..299) {
                    Logx.e("LLM", "HTTP $code: ${text.take(300)}")
                    if (code == 400 && withReasoning && text.contains("reasoning", ignoreCase = true) && attempt < 3) {
                        Logx.d("LLM", "厂商不认 reasoning_effort，去掉重发")
                        withReasoning = false
                        continue
                    }
                    return@withContext LlmResult.Err("HTTP $code", code, text.take(600))
                }

                return@withContext parseOk(text)
            } catch (t: Throwable) {
            Logx.e("LLM", "请求失败", t)
            val raw = t.message ?: t.javaClass.simpleName
            val isTimeout = raw.contains("timed out", true) || raw.contains("timeout", true)
            val msg = if (isTimeout) "请求超时（上游 ${timeoutMs / 1000}s 没回字）" else raw
            // 超时是暂时性的（上游卡住），给它独立码让上层重试；
            // 连不上/没网/DNS 挂了仍然是 0，重试只会白烧一次额度。
            // 必须 return —— 这里在 while 里，不 return 会无限重跑。
            return@withContext LlmResult.Err(msg, if (isTimeout) 408 else 0)
            } finally {
                runCatching { conn?.disconnect() }
            }
        }
        // 循环内所有出口都已 return；这行只为让编译器确认 lambda 的返回类型
        @Suppress("UNREACHABLE_CODE")
        return@withContext LlmResult.Err("unreachable", 0)
    }

    private fun buildMessage(m: ChatMsg): JSONObject {
        val o = JSONObject()
        o.put("role", m.role)
        if (m.imageBase64 == null) {
            o.put("content", m.text)
        } else {
            o.put(
                "content",
                JSONArray().apply {
                    put(JSONObject().put("type", "text").put("text", m.text))
                    put(
                        JSONObject().put("type", "image_url").put(
                            "image_url",
                            JSONObject().put("url", "data:image/jpeg;base64,${m.imageBase64}")
                        )
                    )
                }
            )
        }
        return o
    }

    private fun parseOk(raw: String): LlmResult {
        val root = runCatching { JSONObject(raw) }.getOrNull()
            ?: return LlmResult.Err("返回不是合法 JSON", 200, raw.take(400))

        // 有些代理把错误塞在 200 里
        if (root.has("error")) {
            val e = root.optJSONObject("error")
            val msg = e?.optString("message") ?: root.optString("error")
            return LlmResult.Err(msg.ifBlank { "上游返回 error" }, 200, raw.take(400))
        }
        if (root.has("status") && root.optInt("status", 0) < 0) {
            return LlmResult.Err("上游拒绝: ${root.optString("status")}", 200, raw.take(400))
        }

        val choice = root.optJSONArray("choices")?.optJSONObject(0)
            ?: return LlmResult.Err("没有 choices", 200, raw.take(400))
        val msg = choice.optJSONObject("message")
            ?: return LlmResult.Err("没有 message", 200, raw.take(400))

        var content = msg.optString("content", "")
        if (content.isBlank() || content == "null") {
            content = msg.optString("reasoning_content", "")
        }
        val native = msg.optJSONArray("tool_calls")
        val usage = root.optJSONObject("usage")?.let {
            "in=${it.optInt("prompt_tokens")} out=${it.optInt("completion_tokens")}"
        } ?: ""

        if (content.isBlank() && native == null) {
            return LlmResult.Err("模型返回空内容", 200, raw.take(400))
        }
        return LlmResult.Ok(content, native, usage)
    }
}
