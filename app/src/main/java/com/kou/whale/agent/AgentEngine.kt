package com.kou.whale.agent

import android.os.SystemClock
import com.kou.whale.core.AgentBus
import com.kou.whale.core.Journal
import com.kou.whale.core.Logx
import com.kou.whale.core.Settings
import com.kou.whale.llm.ChatMsg
import com.kou.whale.llm.LlmClient
import com.kou.whale.llm.LlmResult
import com.kou.whale.screen.ActionResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 观察 → 决策 → 执行 → 再观察。
 * 进度只以「一行一步」的形式回灌，屏幕 dump 永远只带最新一份，token 才压得住。
 */
class AgentEngine(private val host: AgentHost) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    val isRunning: Boolean
        get() = job?.isActive == true

    fun start(task: String) {
        if (isRunning) {
            AgentBus.say("还在忙上一个")
            return
        }
        val t = task.trim()
        if (t.isEmpty()) return
        val cfg = Settings.of(host.hostContext)
        if (!cfg.isConfigured()) {
            AgentBus.user(t)
            AgentBus.say("还没配模型，" + cfg.missing())
            AgentBus.action("去「设置」里填接口地址、API Key、模型名", "warn")
            return
        }
        job = scope.launch { runTask(t) }
    }

    fun cancel(reason: String = "停了") {
        val j = job
        if (j == null || !j.isActive) return
        j.cancel()
        AgentBus.setRunning(false)
        AgentBus.say(reason)
        runCatching { host.onTaskEnd(false, reason) }
    }

    private val uiActions = setOf("tap", "long_press", "swipe", "scroll", "input_text", "press_key", "open_app")

    private suspend fun runTask(task: String) {
        val settings = Settings.of(host.hostContext)
        val prompt = PromptBuilder(host.hostContext)
        val registry = ToolRegistry(host)
        val executor = host.executor
        // 主配置 + 备用档，按顺序建 client。每档可以是完全不同的厂商。
        val chain = settings.chain()
        val effort = settings.reasoningEffort
        // 思考也要吃 max_tokens，512 会被思考吃穿导致回答截断，开了就把预算加大
        val stepTokens = if (effort != Settings.REASONING_OFF) Settings.REASONING_MAX_TOKENS else 512
        val clients = chain.map { LlmClient(it.baseUrl, it.apiKey, it.model, 60_000, effort) }
        if (clients.isEmpty()) {
            AgentBus.say("没有可用的模型配置")
            AgentBus.setRunning(false)
            return
        }
        var tier = 0
        var activeClient: LlmClient = clients[0]
        var activeKey: String = chain[0].apiKey

        AgentBus.setRunning(true)
        AgentBus.user(task)
        host.onTaskStart()

        val progress = ArrayList<String>()
        // 这一轮用户说过的话（任务 + 确认卡问出的回答），任务结束后交给 MemoryWriter 抽偏好
        val heard = ArrayList<String>()
        heard.add(task)
        var prevHash = Int.MIN_VALUE
        var streak = 0
        var summary = ""
        var success = false
        var extraImage: String? = null
        var denyKey: String? = null
        var denyAt = 0L
        var lastKey = ""
        var repeatCount = 0
        // 档位链已经完整跑完的圈数。限流/上游故障整链倒下时允许回卷一轮，最多一圈
        var laps = 0
        var step = 0

        try {
            var snap = executor.refresh()
            // 任务是从我们自己的界面里发起的，先退回桌面，别让她对着聊天框发呆
            if (snap.pkg == "com.kou.whale") {
                executor.pressKey("home")
                delay(700)
                snap = executor.refresh()
            }
            val maxSteps = settings.maxSteps
            val deadline = SystemClock.elapsedRealtime() + settings.taskTimeoutSec * 1000L

            while (step < maxSteps) {
                if (SystemClock.elapsedRealtime() > deadline) {
                    summary = "超时了，先停"
                    break
                }
                step++
                val same = snap.hash == prevHash && prevHash != Int.MIN_VALUE

                val msgs = ArrayList<ChatMsg>()
                msgs.add(ChatMsg("system", prompt.system()))
                msgs.add(ChatMsg("user", prompt.taskMessage(task)))
                if (progress.isNotEmpty()) msgs.add(ChatMsg("user", prompt.progressMessage(progress)))
                msgs.add(
                    ChatMsg(
                        "user",
                        prompt.screenMessage(task, snap, step, maxSteps, same, streak),
                        extraImage
                    )
                )
                extraImage = null

                // ---- 要决策
                var call: ParsedToolCall? = null
                var rawText = ""
                var lastErr = ""

                var attempt = 0
                while (attempt < 3) {
                    val hb = scope.launch {
                        delay(7000)
                        runCatching { AgentBus.action("她在想…") }
                    }
                    val r = activeClient.chat(msgs, stepTokens, 0.2)
                    hb.cancel()

                    if (r is LlmResult.Err) {
                        val friendly = friendlyErr(r.code, r.message)
                        lastErr = friendly
                        Logx.e("Agent", "模型返回：code=${r.code} ${r.body.take(200)}")
                        AgentBus.action("模型那边：$friendly", "fail")

                        // Key 类 / 上游挂了 → 顺延到下一档重试，**不占重试配额**。
                        // 404 也切：这一档的模型名可能写错，下一档也许是对的。
                        // 断网(0) 和超时(408) 不切——换谁都是同一个本地网络，白烧请求。
                        val tierProblem = r.code == 401 || r.code == 402 ||
                            r.code == 403 || r.code == 404 || r.code == 429 || r.code >= 500
                        // 408 超时 / 429 限流 / 5xx 上游故障 = 暂时性，值得等。
                        // code 0 是没网、DNS 挂了、连接被拒，重试必然一样，纯烧额度。
                        val retryable = r.code == 408 || r.code == 429 || r.code >= 500

                        if (tierProblem && tier < clients.lastIndex) {
                            tier++
                            activeClient = clients[tier]
                            activeKey = chain[tier].apiKey
                            Logx.d("Agent", "code=${r.code} 切到第 ${tier + 1} 档：${chain[tier].label()}")
                            AgentBus.action("切到「${chain[tier].label()}」重试", "warn")
                            continue
                        }
                        // 已经是最后一档，且这类错误换个档也没意义 → 报错里点明试了几档，
                        // 别让用户以为这是第一档配错了。429/5xx 仍按暂时性错误走退避重试。
                        if (tierProblem && clients.size > 1 && !retryable) {
                            Logx.e("Agent", "${clients.size} 档全部失败，最后一档：${chain[tier].label()}")
                            AgentBus.action("${clients.size} 档都试过了", "fail")
                            throw RuntimeException(
                                "$friendly（${clients.size} 档配置都试过了，最后一档是「${chain[tier].label()}」）"
                            )
                        }

                        if (attempt < 2 && retryable) {
                            val wait = backoffMs(r.code, attempt)
                            AgentBus.action("等 ${wait / 1000} 秒再试（第 ${attempt + 2} 次）", "warn")
                            delay(wait)
                            attempt++
                            continue
                        }

                        // 限流/上游故障这类「过几分钟自己会好」的错，整链跑完一遍都倒下时，
                        // 回第一档再来一轮 —— 第一档往往是最便宜最该用的，限流这会儿可能已经过了。
                        // 只回卷一圈，防止全部 Key 都真死时无限烧请求；且回卷前看一眼任务 deadline，
                        // 没多少时间了就直接认输，别拖到超时被掐。
                        if (retryable && laps < 1 &&
                            SystemClock.elapsedRealtime() + 30_000 < deadline
                        ) {
                            laps++
                            tier = 0
                            activeClient = clients[0]
                            activeKey = chain[0].apiKey
                            attempt = 0
                            Logx.d("Agent", "code=${r.code} 整链跑完一圈，回第一档再来一轮")
                            AgentBus.action("都限流了，从头再试一轮", "warn")
                            continue
                        }
                        throw RuntimeException(friendly)
                    }

                    if (r is LlmResult.Ok) {
                        rawText = r.content
                        call = ToolCallParser.parse(r.content, r.nativeToolCalls)
                        if (call != null) {
                            Logx.d("Agent", "step$step via=${call.via} raw=${r.content.take(200)}")
                            break
                        }
                        Logx.d("Agent", "解析失败 raw=${r.content.take(300)}")
                        msgs.add(ChatMsg("assistant", r.content.take(400)))
                        msgs.add(
                            ChatMsg(
                                "user",
                                "格式不对。只输出一个：<tool_call>{\"name\":\"tap\",\"arguments\":{\"index\":0}}</tool_call>" +
                                    " 不要围栏、不要解释、不要多个。"
                            )
                        )
                        attempt++
                    }
                }

                if (call == null) {
                    summary = "我脑子卡了，模型不按格式来"
                    AgentBus.action("连续 3 次解析失败，原始输出：${rawText.take(200)}", "fail")
                    break
                }

                val callNow: ParsedToolCall = call!!

                // ---- 她顺便说了句话
                speakPreface(rawText)

                val key = "${callNow.name}|${callNow.args}|${snap.hash}"
                if (key == lastKey) {
                    repeatCount++
                    if (repeatCount >= 2) {
                        summary = "同一个动作试了三次都没用，我停了"
                        AgentBus.action("检测到死循环：${registry.describe(callNow)}", "fail")
                        break
                    }
                } else {
                    repeatCount = 0
                    lastKey = key
                }

                // ---- 安全拦截（档位每次现读，设置里切了下一个动作立刻生效）
                val mode = Settings.of(host.hostContext).guardMode
                val verdict = SensitiveGuard.classify(callNow.name, callNow.args, snap, mode)
                val outcome = when {
                    verdict.block -> {
                        AgentBus.action("拦截：${verdict.reason}", "warn")
                        ToolRegistry.Outcome(ActionResult.fail("credential_blocked", "密码类一律不碰"))
                    }

                    verdict.level >= SensitiveGuard.HIGH -> {
                        val now = SystemClock.elapsedRealtime()
                        if (denyKey == key && now - denyAt < 30_000L) {
                            ToolRegistry.Outcome(ActionResult.fail("user_denied", "用户刚拒绝过同一个操作"))
                        } else {
                            val q = SensitiveGuard.confirmText(callNow.name, callNow.args, snap, verdict)
                            val yes = host.confirm(q)
                            heard.add(
                                when (yes) {
                                    true -> "问「$q」→ 你同意了"
                                    false -> "问「$q」→ 你拒绝了"
                                    null -> "问「$q」→ 你没回应"
                                }
                            )
                            if (yes == true) {
                                registry.exec(callNow, snap)
                            } else if (yes == null) {
                                AgentBus.action("没人确认，跳过：${registry.describe(callNow)}", "warn")
                                ToolRegistry.Outcome(ActionResult.fail("user_denied", "用户没回应，这一步先跳过"))
                            } else {
                                denyKey = key
                                denyAt = SystemClock.elapsedRealtime()
                                AgentBus.action("你拒绝了：${registry.describe(callNow)}", "warn")
                                ToolRegistry.Outcome(ActionResult.fail("user_denied", "用户拒绝了这一步"))
                            }
                        }
                    }

                    else -> registry.exec(callNow, snap)
                }

                val res = outcome.result
                AgentBus.action(
                    "${registry.describe(callNow)} → ${if (res.ok) "ok" else res.error ?: "失败"}",
                    if (res.ok) "ok" else "fail"
                )

                if (outcome.finished) {
                    summary = outcome.summary.ifBlank { res.detail }
                    success = outcome.success
                    break
                }

                streak = if (res.ok) 0 else streak + 1
                if (streak >= 3) {
                    summary = "连续失败太多次，我停了"
                    break
                }

                progress.add(
                    "$step. ${registry.describe(callNow)}" +
                        (if (res.ok) " → ok" else " → 失败(${res.error})")
                )

                if (outcome.image != null) extraImage = outcome.image

                // ---- 重新观察
                if (outcome.refresh || callNow.name in uiActions) {
                    prevHash = snap.hash
                    snap = executor.refresh()
                } else {
                    prevHash = Int.MIN_VALUE
                }
            }

            if (summary.isBlank()) summary = "步数用完了，还没弄完"
        } catch (c: CancellationException) {
            summary = summary.ifBlank { "停了" }
            throw c
        } catch (t: Throwable) {
            Logx.e("Agent", "任务异常", t)
            summary = "出岔子了：${t.message ?: t.javaClass.simpleName}"
            success = false
            AgentBus.action("任务异常：" + (t.message ?: "").take(70), "fail")
        } finally {
            AgentBus.setRunning(false)
            if (summary.isNotBlank()) AgentBus.say(summary)
            runCatching { host.onTaskEnd(success, summary) }
            // 经历纯本地拼装，不花额度。被叫停/异常也记 —— 「没做成」也是经历
            runCatching { Journal.append(task, success, step) }
        }

        // 任务正常收尾（没被叫停）→ 后台沉淀一次用户偏好 + 折叠过长的经历
        if (settings.memoryEnabled) {
            scope.launch {
                harvestMemory(task, heard, summary, success, activeKey)
                foldJournal(activeKey)
            }
        }
    }

    /** 记忆抽取单独包一层：任何异常都不许冒到用户面前 */
    private suspend fun harvestMemory(
        task: String,
        heard: List<String>,
        summary: String,
        ok: Boolean,
        apiKey: String
    ) {
        runCatching {
            val s = Settings.of(host.hostContext)
            val writer = MemoryWriter(host.hostContext, LlmClient(s.baseUrl, apiKey, s.model))
            writer.harvest(task, heard, summary, ok).forEach {
                AgentBus.action("记下了：$it", "ok")
            }
        }.onFailure { Logx.d("Agent", "记忆抽取异常：${it.message}") }
    }

    /**
     * 经历折叠：条数攒到上限时，把「旧摘要 + 最老一批」压成新的长期摘要（迭代式，
     * 不重算全部）。一次 LLM 调用，任何失败都静默 —— 经历还在，下次任务收尾再试。
     */
    private suspend fun foldJournal(apiKey: String) {
        runCatching {
            Journal.init(host.hostContext)
            val pending = Journal.pendingFold() ?: return
            val s = Settings.of(host.hostContext)
            val sys = "你是记忆压缩器。把已有摘要和一批更早的操作经历合并成一份新的长期摘要。" +
                "要求：不超过 400 字；保留反复出现的任务、稳定的偏好和行得通的做法；" +
                "丢弃只出现过一次的细节。直接输出摘要正文，不要解释、不要标题、不要列表符号。"
            val user = buildString {
                append("【已有摘要】\n").append(pending.first.ifBlank { "（还没有）" })
                append("\n\n【更早经历】\n")
                pending.second.forEach {
                    append("- ").append(it.task)
                        .append("（").append(if (it.ok) "做成了" else "没做成").append("）\n")
                }
            }
            val client = LlmClient(s.baseUrl, apiKey, s.model)
            val r = client.chat(listOf(ChatMsg("system", sys), ChatMsg("user", user)), 700, 0.2)
            if (r is LlmResult.Ok && r.content.isNotBlank()) {
                Journal.commitFold(r.content.trim())
                AgentBus.action("把更早的经历整理成了摘要", "ok")
            }
        }.onFailure { Logx.d("Agent", "经历折叠跳过：${it.message}") }
    }

    private fun friendlyErr(code: Int, msg: String): String = when {
        code == 408 -> "上游超时没回字，我等等再试"
        code == 429 -> "上游限流了，歇一两分钟再试"
        code == 401 || code == 403 -> "Key 不对或者没权限"
        code == 404 -> "接口地址或模型名不对"
        code >= 500 -> "上游服务器出错（$code）"
        code == 0 -> msg.take(40)
        else -> "HTTP $code"
    }

    /**
     * 退避时长。429 是额度/频率限制，免费额度通常要等半分钟才恢复，
     * 退 2.6 秒等于马上再撞一次；其它暂时性错误不用等这么久。
     */
    private fun backoffMs(code: Int, attempt: Int): Long = when {
        code == 429 -> if (attempt == 0) 10_000L else 30_000L
        else -> if (attempt == 0) 1_200L else 4_000L
    }

    /** tool_call 前面那一小句口语，短就冒出来，长了当废话丢掉 */
    private fun speakPreface(raw: String) {
        var head = ToolCallParser.sanitize(raw)
        val tagIdx = head.indexOf("<tool_call", ignoreCase = true)
        if (tagIdx >= 0) head = head.substring(0, tagIdx)
        else {
            val braceIdx = head.indexOf('{')
            if (braceIdx >= 0) head = head.substring(0, braceIdx)
        }
        head = head.replace("```", "").trim().trim('\n', ' ', '：', ':')
        if (head.isEmpty()) return
        if (head.length > 14) return
        if (head.startsWith("json", true)) return
        AgentBus.say(head)
    }
}
