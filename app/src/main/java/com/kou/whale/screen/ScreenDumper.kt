package com.kou.whale.screen

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.kou.whale.core.Logx
import kotlin.math.abs

/**
 * 把当前屏幕的无障碍节点树压成一小段文本 + 索引表。
 *
 * 一切节点读写必须在主线程调用（AccessibilityNodeInfo 不是线程安全的），
 * 拿到数据后立刻释放节点引用，对外只暴露 [NodeRef]。
 */
class ScreenDumper(private val service: AccessibilityService) {

    companion object {
        const val SELF_PKG = "com.kou.whale"
        private const val MAX_INTERACTIVE = 70
        private const val MAX_TEXT = 40
        private const val MAX_LABEL = 40
        private const val MAX_CHARS = 2600
        private const val MIN_EMIT_SIZE = 6
    }

    private var obtained = 0
    private var recycled = 0

    private class Flat(
        val windowId: Int,
        val path: List<Int>,
        val depth: Int,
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
        var end: Int = -1
        val inter: Boolean get() = clickable || longClickable || editable || scrollable || checkable
        val label: String get() = text.ifBlank { desc }
    }

    // ---------------------------------------------------------------- dump

    fun dump(): Snapshot {
        obtained = 0
        recycled = 0
        val dm = service.resources.displayMetrics
        val screen = Rect(0, 0, dm.widthPixels, dm.heightPixels)

        val flat = ArrayList<Flat>(256)
        val nodes = ArrayList<AccessibilityNodeInfo>(256)
        var windowCount = 0
        var activePkg = ""

        try {
            val windows = runCatching { service.windows }.getOrNull()
            if (!windows.isNullOrEmpty()) {
                for (w in windows) {
                    val wt = runCatching { w.type }.getOrDefault(-1)
                    if (wt == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
                    // 只跳过自己的悬浮层（鲸鱼气泡），正常 App 窗口都要读
                    if (wt == android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue
                    val root = runCatching { w.root }.getOrNull() ?: continue
                    windowCount++
                    val pkg = root.packageName?.toString() ?: ""
                    if (activePkg.isBlank() && root.isFocused) activePkg = pkg
                    visit(root, w.id, emptyList(), 0, flat, nodes, screen)
                }
            } else {
                val root = service.rootInActiveWindow
                if (root != null) {
                    windowCount = 1
                    activePkg = root.packageName?.toString() ?: ""
                    visit(root, 0, emptyList(), 0, flat, nodes, screen)
                }
            }
        } catch (t: Throwable) {
            Logx.e("Dump", "遍历失败", t)
        } finally {
            for (n in nodes.asReversed()) {
                runCatching { n.recycle(); recycled++ }
            }
        }

        if (flat.isEmpty()) {
            return Snapshot.empty("读不到任何节点（可能前台是纯自绘界面，或无障碍被关）")
                .let {
                    Snapshot(
                        it.text, emptyList(), activePkg, windowCount, System.currentTimeMillis(),
                        "empty${System.currentTimeMillis()}".hashCode(), false,
                        "obtained=$obtained recycled=$recycled"
                    )
                }
        }

        return compose(flat, activePkg, windowCount, screen)
    }

    private fun visit(
        node: AccessibilityNodeInfo,
        windowId: Int,
        path: List<Int>,
        depth: Int,
        out: MutableList<Flat>,
        nodes: MutableList<AccessibilityNodeInfo>,
        screen: Rect
    ) {
        if (depth > 40) return
        obtained++
        nodes.add(node)

        val b = Rect()
        runCatching { node.getBoundsInScreen(b) }
        val idx = out.size
        out.add(
            Flat(
                windowId = windowId,
                path = path,
                depth = depth,
                cls = shortCls(node),
                viewId = shortId(node),
                text = clip(node.text?.toString()),
                desc = clip(node.contentDescription?.toString()),
                bounds = Rect(b),
                clickable = node.isClickable,
                longClickable = node.isLongClickable,
                editable = node.isEditable,
                scrollable = node.isScrollable,
                checkable = node.isCheckable,
                checked = node.isChecked,
                focused = node.isFocused,
                enabled = node.isEnabled,
                pkg = node.packageName?.toString() ?: ""
            )
        )

        val visible = !b.isEmpty && Rect.intersects(b, screen)
        if (visible) {
            val n = node.childCount
            for (i in 0 until n) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                visit(child, windowId, path + i, depth + 1, out, nodes, screen)
            }
        }
        out[idx].end = out.size
    }

    // ------------------------------------------------------------- compose

    private fun compose(flat: List<Flat>, pkg: String, windows: Int, screen: Rect): Snapshot {
        val absorbed = BooleanArray(flat.size)
        // 先标记"可点容器吸收子元素"，避免同一块内容出现两遍
        for (i in flat.indices) {
            val f = flat[i]
            if (!f.inter) continue
            if (f.end <= i + 1) continue
            val hasInterDesc = (i + 1 until f.end).any { flat[it].inter }
            if (!hasInterDesc) for (j in i + 1 until f.end) absorbed[j] = true
        }

        data class Row(val f: Flat, val label: String, val prio: Int)

        val rows = ArrayList<Row>(64)
        val textLines = ArrayList<String>(48)

        for (i in flat.indices) {
            val f = flat[i]
            if (f.bounds.width() < MIN_EMIT_SIZE || f.bounds.height() < MIN_EMIT_SIZE) continue

            if (f.inter) {
                var label = f.label
                if (label.isBlank()) {
                    label = (i + 1 until maxOf(i + 1, f.end))
                        .asSequence()
                        .map { flat[it].label }
                        .filter { it.isNotBlank() }
                        .distinct()
                        .take(2)
                        .joinToString(" | ")
                }
                val prio = when {
                    f.focused -> 0
                    f.editable -> 1
                    f.clickable && label.isNotBlank() -> 2
                    f.clickable -> 3
                    else -> 4
                }
                rows.add(Row(f, label, prio))
                continue
            }

            if (absorbed[i]) continue
            val txt = f.label
            if (txt.isNotBlank() && txt.length > 1) {
                if (textLines.lastOrNull() != txt) textLines.add(txt)
            }
        }

        rows.sortWith(compareBy<Row> { it.prio }.thenBy { it.f.bounds.top }.thenBy { it.f.bounds.left })
        val keep = rows.take(MAX_INTERACTIVE)

        val refs = ArrayList<NodeRef>(keep.size)
        val sb = StringBuilder(1024 + keep.size * 60)
        sb.append("#SNAP ").append(keep.size)
            .append(" | ").append(screen.width()).append('x').append(screen.height())
            .append(" | pkg=").append(pkg.ifBlank { "?" })
            .append(" | wins=").append(windows)
        if (flat.any { it.label.isBlank() } ) sb.append(" | 注：部分元素无文字")

        keep.forEachIndexed { i, r ->
            if (sb.length > MAX_CHARS) return@forEachIndexed
            val ref = NodeRef(
                index = i,
                windowId = r.f.windowId,
                path = r.f.path,
                cls = r.f.cls,
                viewId = r.f.viewId,
                text = r.f.text,
                desc = r.f.desc,
                bounds = r.f.bounds,
                clickable = r.f.clickable,
                longClickable = r.f.longClickable,
                editable = r.f.editable,
                scrollable = r.f.scrollable,
                checkable = r.f.checkable,
                checked = r.f.checked,
                focused = r.f.focused,
                enabled = r.f.enabled,
                pkg = r.f.pkg
            )
            refs.add(ref)
            sb.append('\n')
            val flags = buildString {
                if (r.f.clickable) append('c')
                if (r.f.longClickable) append('l')
                if (r.f.editable) append('e')
                if (r.f.scrollable) append('s')
                if (r.f.focused) append('f')
                if (r.f.checkable) append('k')
                if (r.f.checkable && r.f.checked) append('K')
                if (!r.f.enabled) append('d')
            }
            val shown = if (r.label.isBlank()) "" else " \"${r.label}\""
            val id = if (r.f.viewId.isNotBlank()) " #${r.f.viewId}" else ""
            sb.append('[').append(i).append("] ").append(r.f.cls).append(shown).append(id)
            if (flags.isNotEmpty()) sb.append(' ').append(flags)
            sb.append(" (").append(r.f.bounds.left).append(',').append(r.f.bounds.top)
                .append(',').append(r.f.bounds.right).append(',').append(r.f.bounds.bottom).append(')')
        }

        if (textLines.isNotEmpty()) {
            sb.append("\n--TEXT--")
            var counted = 0
            for (t in textLines) {
                if (counted >= MAX_TEXT || sb.length > MAX_CHARS) break
                sb.append('\n').append(t.take(MAX_LABEL))
                counted++
            }
        }

        val text = sb.toString()
        val hash = text.hashCode()
        Logx.d("Dump", "lines=${refs.size} chars=${text.length} pkg=$pkg | ${text.replace("\n", " | ").take(240)}")
        return Snapshot(
            text = text,
            refs = refs,
            pkg = pkg,
            windowCount = windows,
            at = System.currentTimeMillis(),
            hash = hash,
            hadScreenshot = false,
            nodeStats = "obtained=$obtained recycled=$recycled nodes=${flat.size}"
        )
    }

    // ------------------------------------------------------------- resolve

    /**
     * 把 NodeRef 还原成真实节点。调用方负责 recycle 返回值。
     */
    fun resolve(ref: NodeRef): AccessibilityNodeInfo? {
        val roots = collectRoots()
        var result: AccessibilityNodeInfo? = null
        try {
            // 1) 按窗口 + 路径精确走
            val winRoot = roots.firstOrNull { it.first == ref.windowId }?.second
                ?: roots.firstOrNull { it.second.packageName?.toString() == ref.pkg }?.second
            var node: AccessibilityNodeInfo? = winRoot
            var walked: AccessibilityNodeInfo? = null
            if (node != null) {
                var ok = true
                for (step in ref.path) {
                    val cur = node ?: run { ok = false; break }
                    if (cur.childCount <= step) { ok = false; break }
                    val child = runCatching { cur.getChild(step) }.getOrNull()
                    if (child == null) { ok = false; break }
                    node = child
                }
                walked = node
                if (ok && node != null && matches(node, ref)) {
                    result = node
                    return result
                }
                // 路径走歪了，把走出来的这条链释放掉（若它就是 root 则交给 finally）
                if (walked != null && roots.none { it.second === walked }) {
                    runCatching { walked.recycle() }
                }
            }

            // 2) 全树打分找唯一最优
            result = findBest(ref, roots)
            return result
        } finally {
            for ((_, r) in roots) {
                if (r !== result) runCatching { r.recycle() }
            }
        }
    }

    private fun matches(node: AccessibilityNodeInfo, ref: NodeRef): Boolean {
        val id = shortId(node)
        val label = clip(node.text?.toString()).ifBlank { clip(node.contentDescription?.toString()) }
        if (ref.viewId.isNotBlank() && id.isNotBlank()) return id == ref.viewId
        return label == ref.label || ref.label.isBlank()
    }

    private fun findBest(ref: NodeRef, roots: List<Pair<Int, AccessibilityNodeInfo>>): AccessibilityNodeInfo? {
        var bestScore = 0
        var bestNode: AccessibilityNodeInfo? = null
        var tie = false

        for ((_, root) in roots) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            var guard = 0
            while (queue.isNotEmpty() && guard++ < 4000) {
                val n = queue.removeFirst()

                var score = 0
                if (ref.viewId.isNotBlank() && shortId(n) == ref.viewId) score += 3
                val label = clip(n.text?.toString()).ifBlank { clip(n.contentDescription?.toString()) }
                if (label.isNotBlank() && label == ref.label) score += 2
                if (shortCls(n) == ref.cls) score += 1
                val b = Rect(); runCatching { n.getBoundsInScreen(b) }
                if (b == ref.bounds) score += 1
                if (score > 0 && n.isClickable == ref.clickable) score += 1

                // 先把子节点取出来入队，之后才能安全 recycle 当前节点
                val childCount = runCatching { n.childCount }.getOrDefault(0)
                for (i in 0 until childCount) {
                    runCatching { n.getChild(i) }.getOrNull()?.let { queue.add(it) }
                }

                if (score > bestScore) {
                    if (bestNode !== n) runCatching { bestNode?.recycle() }
                    bestScore = score
                    bestNode = n
                    tie = false
                } else if (score == bestScore && score >= 5) {
                    tie = true
                    runCatching { n.recycle() }
                } else {
                    runCatching { n.recycle() }
                }
            }
        }
        if (tie || bestScore < 4) {
            runCatching { bestNode?.recycle() }
            return null
        }
        return bestNode
    }

    fun collectRoots(): List<Pair<Int, AccessibilityNodeInfo>> {
        val list = ArrayList<Pair<Int, AccessibilityNodeInfo>>()
        val windows = runCatching { service.windows }.getOrNull()
        if (!windows.isNullOrEmpty()) {
            for (w in windows) {
                val r = runCatching { w.root }.getOrNull() ?: continue
                val wt = runCatching { w.type }.getOrDefault(-1)
                if (wt == android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) {
                    runCatching { r.recycle() }; continue
                }
                list.add(w.id to r)
            }
        } else {
            service.rootInActiveWindow?.let { list.add(0 to it) }
        }
        return list
    }

    /** 新快照里找同一个元素的新 index */
    fun remapIndex(oldRef: NodeRef, snap: Snapshot): Int? {
        val fp = oldRef.fingerprint()
        snap.refs.firstOrNull { it.fingerprint() == fp }?.let { return it.index }
        if (oldRef.viewId.isNotBlank()) {
            snap.refs.filter { it.viewId == oldRef.viewId }.let { if (it.size == 1) return it[0].index }
        }
        var best: NodeRef? = null
        var bestD = Int.MAX_VALUE
        for (r in snap.refs) {
            if (r.label != oldRef.label) continue
            val d = abs(r.bounds.top - oldRef.bounds.top) + abs(r.bounds.left - oldRef.bounds.left)
            if (d < bestD) { bestD = d; best = r }
        }
        return if (bestD <= 120) best?.index else null
    }

    /** 便宜的界面指纹，用来判断界面是否已经稳定 */
    fun quickSignature(): Int {
        val roots = collectRoots()
        var h = roots.size * 7919
        try {
            for ((_, root) in roots) {
                val q = ArrayDeque<AccessibilityNodeInfo>()
                q.add(root)
                var n = 0
                while (q.isNotEmpty() && n++ < 120) {
                    val x = q.removeFirst()
                    h = h * 31 + (x.text?.toString()?.hashCode() ?: 0)
                    h = h * 31 + (x.className?.toString()?.hashCode() ?: 0)
                    val c = runCatching { x.childCount }.getOrDefault(0)
                    for (i in 0 until c) {
                        runCatching { x.getChild(i) }.getOrNull()?.let { q.add(it) }
                    }
                    if (x !== root) runCatching { x.recycle() }
                }
            }
        } catch (t: Throwable) {
            Logx.e("Dump", "quickSignature 失败", t)
        } finally {
            roots.forEach { (_, r) -> runCatching { r.recycle() } }
        }
        return h
    }

    // --------------------------------------------------------------- utils

    private fun clip(s: String?): String {
        if (s.isNullOrBlank()) return ""
        val t = s.replace('\n', ' ').replace('\r', ' ').trim()
        return if (t.length > MAX_LABEL) t.substring(0, MAX_LABEL) + "…" else t
    }

    private fun shortCls(node: AccessibilityNodeInfo): String {
        val raw = node.className?.toString() ?: ""
        if (raw.isBlank()) return "View"
        return raw.substringAfterLast('.')
    }

    private fun shortId(node: AccessibilityNodeInfo): String {
        val raw = runCatching { node.viewIdResourceName }.getOrNull() ?: return ""
        val id = raw.substringAfter(":id/", raw.substringAfterLast('/'))
        if (id.length > 28) return ""
        if (id == "content" || id == "parentPanel") return ""
        return id
    }
}
