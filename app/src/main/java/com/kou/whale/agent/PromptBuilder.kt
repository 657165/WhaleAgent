package com.kou.whale.agent

import android.content.Context
import com.kou.whale.core.Capability
import com.kou.whale.core.Journal
import com.kou.whale.core.Logx
import com.kou.whale.core.Memory
import com.kou.whale.screen.Snapshot

/**
 * 提示词分两层，和 qq-bridge 一个思路：
 *   行为层（协议/工具/红线）= prompt_protocol.md
 *   人格层（人设/语气）    = persona_whale_phone.md
 * 再加上一小段可变的【你记得的事】，拼装后整体塞进 system。
 */
class PromptBuilder(private val ctx: Context) {

    private val protocol: String = load("prompt_protocol.md")
    private val persona: String = load("persona_whale_phone.md")

    /** 每次任务只记一次，别每步刷屏 */
    private var memLogged = false

    /** 经历在构造时渲染一次。任务内必须逐字节稳定，否则前缀缓存全废 */
    private val journalText: String

    init {
        Memory.init(ctx)
        Journal.init(ctx)
        journalText = Journal.renderPrompt()
    }

    private fun load(name: String): String = runCatching {
        ctx.assets.open(name).bufferedReader().use { it.readText() }
    }.getOrElse {
        Logx.e("Prompt", "读不到 $name", it)
        ""
    }

    fun system(): String {
        val head = buildString {
            append("【设备】").append(Capability.summary()).append('\n')
            if (!Capability.canScreenshot) {
                append("【注意】这台机器看不了图，只有元素树。所有判断都基于屏幕文本，别指望截图。\n")
            }
            if (!Capability.canImeEnter) {
                append("【注意】这台机器发不了 IME 回车，提交要靠点「搜索/发送/确定」按钮。\n")
            }
            val mem = Memory.renderPrompt()
            if (mem.isNotEmpty()) {
                append("【你记得的事】\n").append(mem).append('\n')
            }
            if (journalText.isNotEmpty()) {
                append("【你最近替他做过的事】\n").append(journalText).append('\n')
            }
            if (!memLogged) {
                memLogged = true
                Logx.d(
                    "Prompt",
                    if (mem.isEmpty()) "system 无记忆"
                    else "system 注入记忆 ${Memory.size()} 条：${mem.replace('\n', ' ').take(120)}"
                )
                Logx.d(
                    "Prompt",
                    if (journalText.isEmpty()) "system 无经历"
                    else "system 注入经历 ${Journal.size()} 条：${journalText.replace('\n', ' ').take(120)}"
                )
            }
        }
        return head + "\n" + persona + "\n\n---\n\n" + protocol
    }

    fun taskMessage(task: String): String =
        "【任务】$task\n\n（任务从现在开始。先看下面这一步的屏幕，然后决定第一个动作。）"

    /** 已完成步骤压缩成几行，避免每轮重发历史 */
    fun progressMessage(lines: List<String>): String {
        if (lines.isEmpty()) return "【已完成步骤】暂无，还没动过手。"
        val sb = StringBuilder("【已完成步骤】\n")
        lines.takeLast(18).forEach { sb.append(it).append('\n') }
        if (lines.size > 18) sb.append("（更早的省略）\n")
        return sb.toString()
    }

    fun screenMessage(task: String, snap: Snapshot, step: Int, maxSteps: Int, sameAsBefore: Boolean, failureStreak: Int): String {
        val sb = StringBuilder()
        sb.append("【任务】").append(task).append('\n')
        sb.append("【第 ").append(step).append('/').append(maxSteps).append(" 步】")
        if (sameAsBefore) sb.append("（屏幕和上一步一样，说明上一个动作没起作用，换路子）")
        if (failureStreak >= 2) sb.append("（已连续 ").append(failureStreak).append(" 次失败，别再硬来）")
        sb.append('\n').append(snap.text)
        if (snap.refs.isEmpty()) {
            sb.append("\n（这一屏读不到任何元素，可能是自绘界面或正在加载）")
        }
        sb.append("\n\n继续做上面那个任务。下一步：只输出一个 tool_call，别问用户，别原地观察第三次。")
        return sb.toString()
    }
}
