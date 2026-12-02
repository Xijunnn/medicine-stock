package com.yaopin.kucun.bubble

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast
import com.yaopin.kucun.Prefs
import com.yaopin.kucun.R
import java.io.File
import kotlin.math.abs

/**
 * Accessibility service that shows a floating button over WeChat.
 * Tapping it screenshots the current screen and opens the stock-out screen with it.
 * It reads nothing on its own: the screen is captured only when the button is tapped.
 */
class BubbleService : AccessibilityService() {

    private val main = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var prefs: Prefs
    private var bubble: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var foregroundPkg: String? = null
    private var capturing = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        wm = getSystemService(WindowManager::class.java)
        prefs = Prefs(this)
        running = true
        refresh()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        // Keyboards, the status bar and our own windows don't change which app is in front.
        if (pkg == packageName || pkg == "com.android.systemui" || isInputMethod(pkg)) return
        foregroundPkg = pkg
        refresh()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        running = false
        panel?.close()
        removeBubble()
        super.onDestroy()
    }

    private fun isInputMethod(pkg: String): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_INPUT_METHODS) ?: return false
        return enabled.split(':').any { it.startsWith("$pkg/") }
    }

    private fun refresh() {
        if (panel?.isShowing == true) return
        val show = prefs.bubbleEnabled && (!prefs.bubbleWeChatOnly || foregroundPkg == WECHAT)
        if (show) showBubble() else removeBubble()
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        if (bubble != null) return
        val size = dp(52)
        val view = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xE600796B.toInt())
                setStroke(dp(2), 0xFFFFFFFF.toInt())
            }
            elevation = dp(6).toFloat()
            contentDescription = "识别当前屏幕并出库"
            addView(
                ImageView(this@BubbleService).apply { setImageResource(R.drawable.ic_notification) },
                FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER),
            )
        }
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.bubbleX.takeIf { it >= 0 } ?: (resources.displayMetrics.widthPixels - size - dp(8))
            y = prefs.bubbleY.takeIf { it >= 0 } ?: (resources.displayMetrics.heightPixels / 3)
        }

        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        view.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false
                    v.alpha = 0.7f
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                    if (moved) { lp.x = startX + dx.toInt(); lp.y = startY + dy.toInt(); wm.updateViewLayout(v, lp) }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.alpha = 1f
                    if (moved) { prefs.bubbleX = lp.x; prefs.bubbleY = lp.y }
                    else if (e.action == MotionEvent.ACTION_UP) onBubbleTap()
                }
            }
            true
        }
        try {
            wm.addView(view, lp)
            bubble = view; params = lp
        } catch (_: Exception) {}
    }

    private fun removeBubble() {
        bubble?.let { runCatching { wm.removeView(it) } }
        bubble = null
    }

    private var panel: OverlayPanel? = null

    private fun onBubbleTap() {
        if (capturing || panel?.isShowing == true) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            Toast.makeText(this, "需要 Android 11 以上才能截屏识别", Toast.LENGTH_LONG).show()
            return
        }
        captureScreen { file ->
            if (file == null) return@captureScreen
            bubble?.visibility = View.GONE
            panel = OverlayPanel(
                ctx = this,
                wm = wm,
                captureMore = { done -> captureScreen(done) },
                onClosed = { panel = null; bubble?.visibility = View.VISIBLE },
            ).also { it.start(file) }
        }
    }

    /** Hides the button, waits for the frame to redraw without it, then screenshots. */
    private fun captureScreen(onDone: (File?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) { onDone(null); return }
        capturing = true
        val wasVisible = bubble?.visibility
        bubble?.visibility = View.INVISIBLE
        main.postDelayed({
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    capturing = false
                    if (wasVisible != null) bubble?.visibility = wasVisible
                    val file = runCatching {
                        val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                        val bmp = hw!!.copy(Bitmap.Config.ARGB_8888, false)
                        result.hardwareBuffer.close()
                        saveCapture(this@BubbleService, bmp)
                    }.getOrNull()
                    if (file == null) Toast.makeText(this@BubbleService, "截屏失败，请重试", Toast.LENGTH_SHORT).show()
                    onDone(file)
                }

                override fun onFailure(errorCode: Int) {
                    capturing = false
                    if (wasVisible != null) bubble?.visibility = wasVisible
                    Toast.makeText(this@BubbleService, "截屏失败（$errorCode），请稍后再试", Toast.LENGTH_SHORT).show()
                    onDone(null)
                }
            })
        }, 300)
    }

    companion object {
        const val WECHAT = "com.tencent.mm"

        /** True while the service is connected. */
        @Volatile var running = false
            private set

        private fun saveCapture(ctx: Context, bmp: Bitmap): File {
            val dir = File(ctx.cacheDir, "captures").apply { mkdirs() }
            // Keep only recent captures.
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(10)?.forEach { it.delete() }
            val f = File(dir, "screen_${System.currentTimeMillis()}.jpg")
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            return f
        }

        fun isEnabled(ctx: Context): Boolean {
            val list = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return list.split(':').any { it.equals("${ctx.packageName}/${BubbleService::class.java.name}", ignoreCase = true) }
        }
    }
}
