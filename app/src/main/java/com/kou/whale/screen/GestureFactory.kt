package com.kou.whale.screen

import android.accessibilityservice.GestureDescription
import android.graphics.Path

/**
 * dispatchGesture 的三个硬性约束，踩了就静默失败：
 * 1. 时长不能为 0；2. Path 至少要有两个点；3. 长按必须 > 500ms 且几乎不位移。
 */
object GestureFactory {

    private const val TAP_MS = 60L
    private const val LONG_PRESS_MS = 700L

    fun tap(x: Float, y: Float): GestureDescription {
        val p = Path().apply {
            moveTo(x, y)
            lineTo(x + 1f, y + 1f)
        }
        return build(GestureDescription.StrokeDescription(p, 0, TAP_MS))
    }

    fun longPress(x: Float, y: Float, ms: Long = LONG_PRESS_MS): GestureDescription {
        val p = Path().apply {
            moveTo(x, y)
            lineTo(x + 0.5f, y + 0.5f)
        }
        return build(GestureDescription.StrokeDescription(p, 0, ms.coerceIn(600, 6000)))
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long = 280L): GestureDescription {
        val p = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        return build(GestureDescription.StrokeDescription(p, 0, ms.coerceIn(80, 5000)))
    }

    /** 拖动：按住 → 慢速移动，用于拖拽排序/滑块 */
    fun drag(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long = 700L): GestureDescription {
        val p = Path().apply {
            moveTo(x1, y1)
            lineTo((x1 + x2) / 2f, (y1 + y2) / 2f)
            lineTo(x2, y2)
        }
        return build(GestureDescription.StrokeDescription(p, 0, ms.coerceIn(300, 6000)))
    }

    private fun build(stroke: GestureDescription.StrokeDescription): GestureDescription =
        GestureDescription.Builder().addStroke(stroke).build()
}
