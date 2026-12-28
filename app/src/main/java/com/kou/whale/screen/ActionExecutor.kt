package com.kou.whale.screen

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import com.kou.whale.core.Capability
import com.kou.whale.core.Logx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * 所有能改变手机状态的动作都从这里走。索引失效的自动重认也在这里兜住。
 */
class ActionExecutor(
    private val service: AccessibilityService,
    val dumper: ScreenDumper
) {

    @Volatile
    var current: Snapshot = Snapshot.empty("还没读过屏幕")

    private val gestureLock = Mutex()

    private val main get() = Dispatchers.Main.immediate

    // ------------------------------------------------------------ snapshot

    suspend fun refresh(): Snapshot = withContext(main) {
        val s = runCatching { dumper.dump() }.getOrElse {
            Logx.e("Act", "dump 失败", it)
            Snapshot.empty("读取屏幕失败")
        }
        current = s
        s
    }

    suspend fun awaitIdle(maxMs: Long = 1200) {
        var last = Int.MIN_VALUE
        var stable = 0
        val t0 = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() - t0 < maxMs) {
            val sig = withContext(main) { runCatching { dumper.quickSignature() }.getOrDefault(0) }
            if (sig == last) {
                stable++
                if (stable >= 2) return
            } else {
                stable = 0
                last = sig
            }
            delay(120)
        }
    }

    // --------------------------------------------------------------- target

    private data class Outcome(val node: AccessibilityNodeInfo?, val error: ActionResult?)

    /** index → 真实节点，带一次自动刷新重认 */
    private suspend fun nodeFor(index: Int): Outcome {
        var snap = current
        var ref = snap.ref(index)

        if (ref == null) {
            snap = refresh()
            ref = snap.ref(index) ?: return Outcome(
                null,
                ActionResult.fail("index_stale", "屏幕上没有 [$index] 这个元素，先 observe 再看")
            )
        }

        if (snap.ageMs() > 1200L) {
            val fresh = refresh()
            val ni = dumper.remapIndex(ref, fresh)
            if (ni != null) {
                snap = fresh
                ref = fresh.ref(ni)
            }
        }

        var target = ref ?: return Outcome(null, ActionResult.fail("index_stale", "元素已消失"))
        var node = withContext(main) { runCatching { dumper.resolve(target) }.getOrNull() }

        if (node == null) {
            val fresh = refresh()
            val ni = dumper.remapIndex(target, fresh)
            if (ni == null) {
                return Outcome(null, ActionResult.fail("index_stale", "界面已变化，[$index] 找不到了，先 observe"))
            }
            target = fresh.ref(ni) ?: return Outcome(null, ActionResult.fail("index_stale", "元素已消失"))
            node = withContext(main) { runCatching { dumper.resolve(target) }.getOrNull() }
        }

        return if (node == null) {
            Outcome(null, ActionResult.fail("index_stale", "元素无法定位，先 observe"))
        } else {
            Outcome(node, null)
        }
    }

    private fun centerOf(node: AccessibilityNodeInfo): Pair<Float, Float> {
        val b = Rect()
        node.getBoundsInScreen(b)
        return (b.left + b.width() / 2f) to (b.top + b.height() / 2f)
    }

    // ------------------------------------------------------------- gestures

    private suspend fun dispatch(g: GestureDescription, extraWaitMs: Long): Boolean =
        gestureLock.withLock {
            val r = withTimeoutOrNull(9000L + extraWaitMs) {
                withContext(main) {
                    suspendCancellableCoroutine<Boolean> { cont ->
                        val accepted = runCatching {
                            service.dispatchGesture(
                                g,
                                object : AccessibilityService.GestureResultCallback() {
                                    override fun onCompleted(gestureDescription: GestureDescription?) {
                                        if (cont.isActive) cont.resume(true)
                                    }

                                    override fun onCancelled(gestureDescription: GestureDescription?) {
                                        if (cont.isActive) cont.resume(false)
                                    }
                                },
                                null
                            )
                        }.getOrDefault(false)
                        if (!accepted && cont.isActive) cont.resume(false)
                    }
                }
            }
            r ?: false
        }

    // ------------------------------------------------------------------ tap

    suspend fun tap(index: Int): ActionResult {
        val (node, err) = nodeFor(index)
        if (node == null) return err!!
        try {
            if (node.isEnabled) {
                val clicked = withContext(main) {
                    runCatching { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
                }
                if (clicked) {
                    awaitIdle()
                    return ActionResult.ok("已点击 [$index] ${label(node)}")
                }
            }

            val anc = clickableAncestor(node)
            if (anc != null) {
                val clicked = withContext(main) {
                    runCatching { anc.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
                }
                runCatching { anc.recycle() }
                if (clicked) {
                    awaitIdle()
                    return ActionResult.ok("已点击父级按钮 [$index] ${label(node)}")
                }
            }

            val (cx, cy) = centerOf(node)
            val ok = dispatch(GestureFactory.tap(cx, cy), 80)
            awaitIdle()
            return if (ok) ActionResult.ok("已点击 [$index] @(${cx.toInt()},${cy.toInt()})")
            else ActionResult.fail("gesture_rejected", "手势被系统拒绝，可能屏幕正在切换，稍等再试")
        } finally {
            runCatching { node.recycle() }
        }
    }

    suspend fun tapAt(x: Float, y: Float): ActionResult {
        val ok = dispatch(GestureFactory.tap(x, y), 80)
        awaitIdle()
        return if (ok) ActionResult.ok("已点击坐标 ($x,$y)")
        else ActionResult.fail("gesture_rejected", "坐标点击被拒绝")
    }

    suspend fun longPress(index: Int?, x: Float?, y: Float?, ms: Long = 700): ActionResult {
        if (index != null) {
            val (node, err) = nodeFor(index)
            if (node == null) return err!!
            try {
                if (node.isLongClickable) {
                    val done = withContext(main) {
                        runCatching { node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) }
                            .getOrDefault(false)
                    }
                    if (done) {
                        awaitIdle()
                        return ActionResult.ok("已长按 [$index] ${label(node)}")
                    }
                }
                val (cx, cy) = centerOf(node)
                val ok = dispatch(GestureFactory.longPress(cx, cy, ms), ms + 400)
                awaitIdle()
                return if (ok) ActionResult.ok("已长按 [$index]")
                else ActionResult.fail("gesture_rejected", "长按手势被拒绝")
            } finally {
                runCatching { node.recycle() }
            }
        }
        if (x == null || y == null) return ActionResult.fail("bad_args", "长按需要 index 或坐标")
        val ok = dispatch(GestureFactory.longPress(x, y, ms), ms + 400)
        awaitIdle()
        return if (ok) ActionResult.ok("已长按 ($x,$y)") else ActionResult.fail("gesture_rejected", "长按被拒绝")
    }

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long = 280): ActionResult {
        val ok = dispatch(GestureFactory.swipe(x1, y1, x2, y2, ms), ms + 600)
        awaitIdle()
        return if (ok) ActionResult.ok("已滑动 (${x1.toInt()},${y1.toInt()})→(${x2.toInt()},${y2.toInt()})")
        else ActionResult.fail("gesture_rejected", "滑动手势被拒绝，可能起点在系统手势区")
    }

    /** 按方向滑屏，区域取屏幕 70% 中间带，避开状态栏和导航区 */
    suspend fun swipeDirection(direction: String): ActionResult {
        val dm = service.resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val dx = w * 0.32f
        val dy = h * 0.32f
        return when (direction.lowercase()) {
            "up", "上", "向上" -> swipe(cx, cy + dy, cx, cy - dy, 260)
            "down", "下", "向下" -> swipe(cx, cy - dy, cx, cy + dy, 260)
            "left", "左", "向左" -> swipe(cx + dx, cy, cx - dx, cy, 260)
            "right", "右", "向右" -> swipe(cx - dx, cy, cx + dx, cy, 260)
            else -> ActionResult.fail("bad_args", "direction 只能是 up/down/left/right")
        }
    }

    suspend fun scroll(index: Int?, direction: String): ActionResult {
        val forward = direction.lowercase() in listOf("down", "下", "forward", "向下")
        if (index != null) {
            val (node, err) = nodeFor(index)
            if (node != null) {
                try {
                    if (node.isScrollable) {
                        val act = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                        else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                        val done = withContext(main) { runCatching { node.performAction(act) }.getOrDefault(false) }
                        if (done) {
                            awaitIdle()
                            return ActionResult.ok("已滚动 [$index]")
                        }
                    }
                    val b = Rect()
                    node.getBoundsInScreen(b)
                    val ok = dispatch(
                        if (forward) GestureFactory.swipe(
                            b.exactCenterX(), b.bottom - b.height() * 0.25f,
                            b.exactCenterX(), b.top + b.height() * 0.25f, 260
                        )
                        else GestureFactory.swipe(
                            b.exactCenterX(), b.top + b.height() * 0.25f,
                            b.exactCenterX(), b.bottom - b.height() * 0.25f, 260
                        ),
                        500
                    )
                    awaitIdle()
                    return if (ok) ActionResult.ok("已在该区域滑动）") else ActionResult.fail("gesture_rejected", "滑动失败")
                } finally {
                    runCatching { node.recycle() }
                }
            }
            if (err != null && err.error != "index_stale") return err
        }
        return swipeDirection(direction)
    }

    // ----------------------------------------------------------------- text

    suspend fun inputText(index: Int?, text: String, submit: Boolean, clear: Boolean): ActionResult {
        var node: AccessibilityNodeInfo? = null
        if (index != null) {
            val (n, _) = nodeFor(index)
            node = n
        }
        if (node == null || !node.isEditable) {
            node?.let { runCatching { it.recycle() } }
            node = withContext(main) {
                runCatching { service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
            }
        }
        if (node == null) {
            return ActionResult.fail("cannot_set_text", "没找到输入框；先用 tap 点一下输入框，再 input_text")
        }

        try {
            if (!node.isEditable) {
                // 点一下让它变成可编辑，再重新取焦点
                val (cx, cy) = centerOf(node)
                dispatch(GestureFactory.tap(cx, cy), 200)
                delay(300)
                runCatching { node.recycle() }
                node = withContext(main) {
                    runCatching { service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
                }
                if (node == null || !node.isEditable) {
                    return ActionResult.fail("cannot_set_text", "这个位置不接受文字输入")
                }
            }

            withContext(main) { runCatching { node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) } }

            val old = withContext(main) { runCatching { node.text?.toString() }.getOrNull() ?: "" }
            val toSet = if (!clear && old.isNotBlank() && old != "null") old + text else text

            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, toSet)
            }
            var ok = withContext(main) {
                runCatching { node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }.getOrDefault(false)
            }
            if (!ok) {
                // 兜底：写剪贴板再粘贴
                runCatching {
                    val cm = service.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("whale", toSet))
                }
                withContext(main) { runCatching { node.performAction(AccessibilityNodeInfo.ACTION_PASTE) } }
                ok = true
            }
            awaitIdle(800)

            if (submit) {
                val s = submitText(node)
                if (!s.ok) {
                    runCatching { node.recycle() }
                    return ActionResult(ok, "已输入但没提交：${s.hint ?: ""}", error = s.error, hint = s.hint)
                }
                awaitIdle(900)
                runCatching { node.recycle() }
                return ActionResult.ok("已输入并提交")
            }
            runCatching { node.recycle() }
            return if (ok) ActionResult.ok("已输入${if (clear) "(替换)" else "(追加)"}: $toSet")
            else ActionResult.fail("cannot_set_text", "输入失败")
        } catch (t: Throwable) {
            runCatching { node?.recycle() }
            Logx.e("Act", "inputText 失败", t)
            return ActionResult.fail("cannot_set_text", t.message ?: "输入异常")
        }
    }

    /** 回车：API 30+ 直接发 IME_ENTER；29 上找「搜索/发送/确定」按钮点 */
    private suspend fun submitText(node: AccessibilityNodeInfo): ActionResult {
        if (Capability.canImeEnter) {
            val ok = withContext(main) {
                runCatching { node.performAction(0x01000000 /* ACTION_IME_ENTER, API 30+ */) }.getOrDefault(false)
            }
            if (ok) return ActionResult.ok("已回车")
        }
        val btn = findActionButton()
        if (btn != null) {
            val ok = withContext(main) {
                runCatching { btn.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
            }
            runCatching { btn.recycle() }
            if (ok) return ActionResult.ok("已点提交按钮")
        }
        return ActionResult.fail("enter_unsupported", "这台机器发不了回车，也没找到提交按钮；可以手动 tap 那个按钮")
    }

    private suspend fun findActionButton(): AccessibilityNodeInfo? = withContext(main) {
        val keys = listOf("搜索", "发送", "确定", "完成", "查询", "前往", "开始", "Search", "Send", "Go", "Done", "OK", "Enter")
        val roots = runCatching { dumper.collectRoots() }.getOrDefault(emptyList())
        var found: AccessibilityNodeInfo? = null
        try {
            for ((_, root) in roots) {
                val q = ArrayDeque<AccessibilityNodeInfo>()
                q.add(root)
                var guard = 0
                while (q.isNotEmpty() && guard++ < 1500 && found == null) {
                    val n = q.removeFirst()
                    val l = (n.text?.toString() ?: "").ifBlank { n.contentDescription?.toString() ?: "" }
                    val caret = n.isClickable && l.isNotBlank() &&
                        keys.any { k -> l.equals(k, true) || l.contains(k, true) }
                    if (caret) {
                        found = n
                        break
                    }
                    for (i in 0 until n.childCount) {
                        runCatching { n.getChild(i) }.getOrNull()?.let { q.add(it) }
                    }
                    if (n !== root) runCatching { n.recycle() }
                }
            }
        } finally {
            for ((_, r) in roots) if (r !== found) runCatching { r.recycle() }
        }
        found
    }

    // ----------------------------------------------------------------- keys

    suspend fun pressKey(key: String): ActionResult {
        val k = key.lowercase()
        val action = when (k) {
            "back", "返回" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home", "桌面", "回到桌面" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents", "最近", "多任务" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications", "通知", "下拉通知" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings", "快捷设置" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            "lock", "锁屏" -> 8 // GLOBAL_ACTION_LOCK_SCREEN (API 28+)
            "enter", "回车" -> {
                val f = withContext(main) {
                    runCatching { service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
                }
                return if (f != null) {
                    val r = submitText(f)
                    runCatching { f.recycle() }
                    r
                } else {
                    ActionResult.fail("enter_unsupported", "没有聚焦的输入框")
                }
            }
            else -> return ActionResult.fail("bad_args", "不认识的键：$key")
        }
        val ok = withContext(main) { runCatching { service.performGlobalAction(action) }.getOrDefault(false) }
        awaitIdle(900)
        return if (ok) ActionResult.ok("已按 $k") else ActionResult.fail("gesture_rejected", "系统拒绝了这个全局动作")
    }

    // ------------------------------------------------------------ app launch

    suspend fun launchApp(name: String?, pkg: String?): ActionResult = withContext(Dispatchers.IO) {
        val pm = service.packageManager
        var target: String? = null

        if (!pkg.isNullOrBlank()) {
            target = pkg.trim()
        }
        if (target == null && !name.isNullOrBlank()) {
            val wanted = name.trim().lowercase()
            val hits = ArrayList<Triple<String, String, Int>>() // pkg, label, score
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val list = runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
            for (ri in list) {
                val p = ri.activityInfo?.packageName ?: continue
                val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(p)
                val l = label.lowercase()
                val score = when {
                    l == wanted -> 3
                    l.startsWith(wanted) -> 2
                    l.contains(wanted) || wanted.contains(l) -> 1
                    p.lowercase().contains(wanted) -> 1
                    else -> 0
                }
                if (score > 0) hits.add(Triple(p, label, score))
            }
            hits.sortByDescending { it.third }
            target = hits.firstOrNull()?.first
            if (target == null) {
                val names = hits.take(3).joinToString { it.second }
                return@withContext ActionResult.fail(
                    "app_not_found",
                    "没找到「$name」" + if (names.isBlank()) "" else "，相近的有：$names"
                )
            }
        }
        if (target == null) return@withContext ActionResult.fail("bad_args", "open_app 需要 name 或 package")

        val li = pm.getLaunchIntentForPackage(target)
            ?: return@withContext ActionResult.fail("app_not_found", "$target 没有可启动的界面")
        li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        withContext(main) { runCatching { service.startActivity(li) } }
        delay(900)
        awaitIdle(1500)
        ActionResult.ok("已启动 $target")
    }

    // ----------------------------------------------------------------- utils

    private suspend fun clickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        withContext(main) {
            var cur: AccessibilityNodeInfo? = node
            var depth = 0
            while (depth < 6) {
                val c = cur ?: return@withContext null
                val p = runCatching { c.parent }.getOrNull() ?: return@withContext null
                if (p.isClickable) return@withContext p
                if (c !== node) runCatching { c.recycle() }
                cur = p
                depth++
            }
            null
        }

    private fun label(node: AccessibilityNodeInfo): String {
        val t = (node.text?.toString() ?: "").ifBlank { node.contentDescription?.toString() ?: "" }
        return t.take(20)
    }
}
