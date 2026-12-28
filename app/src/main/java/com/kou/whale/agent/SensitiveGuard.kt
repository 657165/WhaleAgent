package com.kou.whale.agent

import com.kou.whale.core.Settings
import com.kou.whale.screen.Snapshot
import org.json.JSONObject

/**
 * 三档确认强度，档位由用户在设置里选：
 *   严格 GUARD_STRICT —— 每一步都弹卡
 *   推荐 GUARD_NORMAL —— 凭据硬拦 + 高危弹卡
 *   全权 GUARD_FULL   —— 全放行，只剩凭据硬拦
 *
 * **凭据（密码/验证码/PIN）在任何档位都排在最前面硬拦**，这条不随开关变化。
 */
object SensitiveGuard {

    const val NONE = 0
    const val LOW = 1
    const val HIGH = 2

    data class Verdict(val level: Int, val reason: String = "", val block: Boolean = false)

    private val CREDENTIAL = listOf(
        "密码", "支付密码", "验证码", "动态码", "安全码", "校验码", "口令",
        "password", "passwd", "passcode", "pin", "otp", "cvv", "token", "secret"
    )

    private val HIGH_WORDS = listOf(
        "支付", "付款", "转账", "红包", "充值", "购买", "下单", "结算", "立即支付", "确认支付",
        "卸载", "删除", "清空", "格式化", "恢复出厂", "清除数据",
        "退出登录", "注销", "解绑", "拨号", "呼叫", "发送", "send",
        "允许", "授予", "授权", "安装", "root"
    )

    private val SCREEN_DANGER = listOf("支付", "付款", "转账", "红包", "密码")

    fun classify(
        name: String,
        args: JSONObject,
        snap: Snapshot?,
        mode: Int = Settings.GUARD_NORMAL
    ): Verdict {
        val index = args.optInt("index", -1)
        val ref = if (index >= 0) snap?.ref(index) else null
        val target = ref?.label.orEmpty()
        val argText = args.optString("text", "")

        // 1) 凭据：任何档位都最先判，直接拒，不弹窗
        if (name == "input_text") {
            val hay = target + " " + argText + " " + ref?.viewId.orEmpty()
            val hit = CREDENTIAL.firstOrNull { c -> hay.contains(c, true) }
            if (hit != null) {
                return Verdict(HIGH, "目标像凭据输入框（$hit）", block = true)
            }
        }

        // 2) 完全放权：后面所有高危判定整段跳过
        if (mode == Settings.GUARD_FULL) return Verdict(NONE)

        // 3) 高危动作文本
        if (name in setOf("tap", "long_press", "input_text")) {
            val haystack = buildString {
                append(target).append(' ').append(argText)
                if (ref != null) append(' ').append(ref.viewId)
            }
            val hit = HIGH_WORDS.firstOrNull { haystack.contains(it, true) }
            if (hit != null) return Verdict(HIGH, "动作涉及「$hit」")
        }

        // 4) 屏幕上下文放大
        if (snap != null && name in setOf("tap", "long_press", "input_text")) {
            val danger = SCREEN_DANGER.firstOrNull { snap.text.contains(it) }
            if (danger != null) return Verdict(HIGH, "当前页面与「$danger」相关")
        }

        // 5) 在敏感页面上回车提交，只算低危
        if (name == "press_key" && args.optString("key").lowercase() == "enter") {
            if (snap != null && SCREEN_DANGER.any { snap.text.contains(it) }) {
                return Verdict(if (mode == Settings.GUARD_STRICT) HIGH else LOW, "在敏感页面上回车提交")
            }
        }

        // 6) 严格档：每一次点击/输入都先问一句（滑动、滚动不拦，否则列表翻两页就点到手断）
        if (mode == Settings.GUARD_STRICT && name in setOf("tap", "long_press", "input_text")) {
            return Verdict(HIGH, "严格模式：这一步也会先问你")
        }

        return Verdict(NONE)
    }

    fun confirmText(name: String, args: JSONObject, snap: Snapshot?, verdict: Verdict): String {
        val index = args.optInt("index", -1)
        val ref = if (index >= 0) snap?.ref(index) else null
        val target = ref?.label.orEmpty().ifBlank {
            when (name) {
                "input_text" -> "「${args.optString("text").take(12)}」"
                "swipe" -> "滑动"
                "press_key" -> "按键 ${args.optString("key")}"
                else -> "这个位置"
            }
        }
        val verb = when (name) {
            "tap" -> "点"
            "long_press" -> "长按"
            "input_text" -> "填"
            "press_key" -> "按"
            "swipe" -> "滑"
            else -> "操作"
        }
        return "$verb「${target.take(14)}」？${verdict.reason.ifBlank { "" }}"
    }
}
