package com.kou.whale.screen

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.hardware.HardwareBuffer
import android.os.Build
import android.util.Base64
import android.view.Display
import com.kou.whale.core.Capability
import com.kou.whale.core.Logx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.lang.reflect.Proxy
import java.util.concurrent.Executor
import kotlin.coroutines.resume

/**
 * 只有 API 30+ 才能从无障碍服务直接截图。API 29 上永远返回 null，调用方必须能退化成元素树。
 *
 * 这里用反射而不是直接调 takeScreenshot：API 30/34 上回调类名和返回类型改过名，
 * 反射能让同一份 APK 在 26~36 上都能编译通过，跑不跑得起来由运行时决定。
 */
object ScreenShooter {

    private const val MAX_W = 720
    private const val QUALITY = 60

    suspend fun capture(service: AccessibilityService, maxWidth: Int = MAX_W): String? {
        if (!Capability.canScreenshot) return null
        return withContext(Dispatchers.Main.immediate) {
            val bmp = withTimeoutOrNull(4000) { grab(service) } ?: return@withContext null
            try {
                val scaled = scale(bmp, maxWidth)
                val bos = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, QUALITY, bos)
                if (scaled !== bmp) scaled.recycle()
                Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
            } catch (t: Throwable) {
                Logx.e("Shot", "编码失败", t)
                null
            } finally {
                runCatching { bmp.recycle() }
            }
        }
    }

    private suspend fun grab(service: AccessibilityService): Bitmap? =
        suspendCancellableCoroutine { cont ->
            try {
                val cbClass = Class.forName("android.accessibilityservice.AccessibilityService\$TakeScreenshotCallback")
                val proxy = Proxy.newProxyInstance(cbClass.classLoader, arrayOf(cbClass)) { _, method, args ->
                    when (method.name) {
                        "onSuccess" -> {
                            val result = args?.getOrNull(0)
                            val bmp = bitmapOf(result)
                            if (cont.isActive) cont.resume(bmp)
                        }

                        "onFailure" -> {
                            val code = args?.getOrNull(0)
                            Logx.d("Shot", "截图失败 code=$code")
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                    null
                }

                val m = AccessibilityService::class.java.getMethod(
                    "takeScreenshot",
                    Int::class.javaPrimitiveType,
                    Executor::class.java,
                    cbClass
                )
                m.invoke(service, Display.DEFAULT_DISPLAY, service.mainExecutor, proxy)
            } catch (t: Throwable) {
                Logx.d("Shot", "takeScreenshot 不可用：${t.javaClass.simpleName} ${t.message}")
                if (cont.isActive) cont.resume(null)
            }
        }

    private fun bitmapOf(result: Any?): Bitmap? {
        if (result == null) return null
        return runCatching {
            val hw = result.javaClass.getMethod("getHardwareBuffer").invoke(result) as? HardwareBuffer
                ?: return null
            val cs = runCatching {
                result.javaClass.getMethod("getColorSpace").invoke(result) as android.graphics.ColorSpace
            }.getOrNull()
            val bmp = Bitmap.wrapHardwareBuffer(hw, cs)?.copy(Bitmap.Config.ARGB_8888, false)
            runCatching { hw.close() }
            bmp
        }.getOrElse {
            Logx.e("Shot", "解码截图失败", it)
            null
        }
    }

    private fun scale(src: Bitmap, maxWidth: Int): Bitmap {
        if (src.width <= maxWidth) return src
        val ratio = maxWidth.toFloat() / src.width
        val h = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, maxWidth, h, true)
    }

    @Suppress("unused")
    private val sdkGuard = Build.VERSION.SDK_INT
}
