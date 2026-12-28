package com.kou.whale.core

import android.os.Build

/**
 * 运行时能力探测：一份 APK 从 Android 8 装到 Android 16，靠这里决定走哪条实现。
 */
object Capability {

    /** API 30+ 才有 AccessibilityService.takeScreenshot */
    val canScreenshot: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /** API 30+ 才有 AccessibilityNodeInfo.ACTION_IME_ENTER */
    val canImeEnter: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /** API 28+ 才支持 dispatchGesture 的连续/多 stroke 更稳，但 26/27 基本可用 */
    val gestureOk: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N

    enum class Rom { MIUI, COLOROS, ORIGINOS, EMUI, OTHER }

    val rom: Rom by lazy {
        val brand = (Build.BRAND ?: "").lowercase()
        val manu = (Build.MANUFACTURER ?: "").lowercase()
        when {
            brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") ||
                manu.contains("xiaomi") -> Rom.MIUI
            brand.contains("oppo") || brand.contains("realme") || brand.contains("oneplus") ||
                manu.contains("oppo") -> Rom.COLOROS
            brand.contains("vivo") || brand.contains("iqoo") || manu.contains("vivo") -> Rom.ORIGINOS
            brand.contains("huawei") || brand.contains("honor") || manu.contains("huawei") ||
                manu.contains("honor") -> Rom.EMUI
            else -> Rom.OTHER
        }
    }

    val romName: String
        get() = when (rom) {
            Rom.MIUI -> "小米 / Redmi"
            Rom.COLOROS -> "OPPO / 一加 / realme"
            Rom.ORIGINOS -> "vivo / iQOO"
            Rom.EMUI -> "华为 / 荣耀"
            Rom.OTHER -> "通用 Android"
        }

    /** 是否国内 ROM（需要额外保活授权） */
    val isCnRom: Boolean get() = rom != Rom.OTHER

    fun summary(): String =
        "Android ${Build.VERSION.RELEASE}(API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL} · " +
            "截图=${if (canScreenshot) "可用" else "不可用·仅元素树"} · IME回车=${if (canImeEnter) "可用" else "不可用"}"
}
