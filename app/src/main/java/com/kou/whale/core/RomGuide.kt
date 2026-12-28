package com.kou.whale.core

import android.content.Context
import android.provider.Settings as ASettings

/**
 * 国产 ROM 的保活引导。不同品牌藏的地方完全不一样，写死路径比"去设置里找找"有用得多。
 */
object RomGuide {

    data class Step(val title: String, val path: String = "", val why: String = "")

    fun steps(): List<Step> = when (Capability.rom) {
        Capability.Rom.MIUI -> listOf(
            Step("允许自启动", "设置 › 应用设置 › 应用管理 › 小鲸鱼娘 › 自启动", "不让系统在锁屏后清掉她"),
            Step("允许后台弹出界面", "同页 › 其他权限 › 后台弹出界面", "否则她没法在你用别的 App 时冒出来"),
            Step("省电策略改为「无限制」", "同页 › 省电策略 › 无限制", "否则息屏后会被掐"),
            Step("锁住后台卡片", "多任务界面 › 长按小鲸鱼娘卡片 › 锁定", "防止一键清理顺手清掉")
        )

        Capability.Rom.COLOROS -> listOf(
            Step("允许自启动", "设置 › 应用管理 › 小鲸鱼娘 › 自启动管理", "开机和后台自动恢复"),
            Step("允许后台活动", "同页 › 耗电管理 › 允许后台活动 + 不限制耗电", "否则一段时间后就被冻结"),
            Step("允许悬浮窗", "同页 › 权限管理 › 悬浮窗", "气泡才能显示"),
            Step("锁定最近任务", "多任务界面 › 卡片右上角 › 锁定")
        )

        Capability.Rom.ORIGINOS -> listOf(
            Step("允许自启动", "i管家 › 应用管理 › 自启动 › 打开小鲸鱼娘", "后台恢复"),
            Step("后台高耗电", "设置 › 电池 › 后台高耗电 › 允许", "防止被冻结"),
            Step("悬浮窗权限", "设置 › 应用与权限 › 权限管理 › 悬浮窗", "气泡才能显示"),
            Step("电池优化白名单", "设置 › 电池 › 后台耗电管理 › 不优化")
        )

        Capability.Rom.EMUI -> listOf(
            Step("启动管理改为手动", "设置 › 应用 › 应用启动管理 › 小鲸鱼娘 › 关闭自动管理", "然后手动打开三项"),
            Step("三项全开", "自启动 + 关联启动 + 后台活动", "少一项都会被清"),
            Step("忽略电池优化", "设置 › 电池 › 更多电池设置 › 休眠时保持网络连接")
        )

        Capability.Rom.OTHER -> listOf(
            Step("关闭电池优化", "设置 › 应用 › 小鲸鱼娘 › 电池 › 不优化", "防止后台被冻结"),
            Step("允许后台运行", "如果系统有「自启动」开关，一并打开")
        )
    }

    fun batteryOptimizationIgnored(ctx: Context): Boolean {
        return runCatching {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            pm.isIgnoringBatteryOptimizations(ctx.packageName)
        }.getOrDefault(false)
    }

    /** 无障碍服务是否在系统已启用列表里（比 instance 更客观） */
    fun accessibilityEnabled(ctx: Context): Boolean {
        val raw = runCatching {
            ASettings.Secure.getString(ctx.contentResolver, ASettings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull() ?: return false
        return raw.contains("com.kou.whale", true)
    }
}
