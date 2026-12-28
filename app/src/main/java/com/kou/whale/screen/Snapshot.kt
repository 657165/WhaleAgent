package com.kou.whale.screen

import android.graphics.Rect

/**
 * 一次 dump 里某个元素的"身份证"。绝不持有 AccessibilityNodeInfo（跨轮会失效并泄漏）。
 */
data class NodeRef(
    val index: Int,
    val windowId: Int,
    val path: List<Int>,
    val cls: String,
    val viewId: String,
    val text: String,
    val desc: String,
    val bounds: Rect,
    val clickable: Boolean,
    val longClickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val checkable: Boolean,
    val checked: Boolean,
    val focused: Boolean,
    val enabled: Boolean,
    val pkg: String
) {
    val label: String get() = text.ifBlank { desc }

    /** 用于在新 dump 里认领同一个元素 */
    fun fingerprint(): String = "$viewId|$cls|$label|${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}"

    fun describe(): String {
        val flags = buildString {
            if (clickable) append('c')
            if (longClickable) append('l')
            if (editable) append('e')
            if (scrollable) append('s')
            if (focused) append('f')
            if (checkable) append('k')
            if (checkable && checked) append('K')
            if (!enabled) append('d')
        }
        val id = if (viewId.isNotBlank()) " #$viewId" else ""
        val t = if (label.isNotBlank()) " \"${label}\"" else ""
        return "[$index] $cls$t$id $flags (${bounds.left},${bounds.top},${bounds.right},${bounds.bottom})"
    }
}

/**
 * 一次屏幕快照。text 是直接喂给模型的部分，refs 是索引→元素 的映射。
 */
class Snapshot(
    val text: String,
    val refs: List<NodeRef>,
    val pkg: String,
    val windowCount: Int,
    val at: Long,
    val hash: Int,
    val hadScreenshot: Boolean,
    val nodeStats: String
) {
    fun ref(index: Int): NodeRef? = refs.firstOrNull { it.index == index }

    fun ageMs(): Long = System.currentTimeMillis() - at

    companion object {
        fun empty(reason: String): Snapshot = Snapshot(
            text = "#SNAP 0 | $reason",
            refs = emptyList(),
            pkg = "",
            windowCount = 0,
            at = System.currentTimeMillis(),
            hash = reason.hashCode(),
            hadScreenshot = false,
            nodeStats = reason
        )
    }
}
