package com.kou.whale.core

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 内存环形日志 + logcat。用于在 App 里排查「她为什么没点对」。
 */
object Logx {

    private const val TAG = "WhaleAgent"
    private const val MAX = 500

    private val buf = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val listeners = mutableListOf<() -> Unit>()

    @Synchronized
    fun d(tag: String, msg: String) {
        val line = "${fmt.format(Date())} [$tag] $msg"
        buf.addLast(line)
        while (buf.size > MAX) buf.removeFirst()
        Log.d(TAG, "[$tag] $msg")
        listeners.forEach { runCatching { it.invoke() } }
    }

    @Synchronized
    fun e(tag: String, msg: String, tr: Throwable? = null) {
        val line = "${fmt.format(Date())} [$tag] !!! $msg${tr?.let { " | ${it.javaClass.simpleName}: ${it.message}" } ?: ""}"
        buf.addLast(line)
        while (buf.size > MAX) buf.removeFirst()
        Log.e(TAG, "[$tag] $msg", tr)
        listeners.forEach { runCatching { it.invoke() } }
    }

    @Synchronized
    fun dump(): String = buf.joinToString("\n")

    @Synchronized
    fun addListener(l: () -> Unit) {
        listeners.add(l)
    }

    @Synchronized
    fun removeListener(l: () -> Unit) {
        listeners.remove(l)
    }

    fun clear() = synchronized(this) { buf.clear() }
}
