package space.discnet.discclick

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.SystemClock
import android.view.*
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityEvent
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

enum class Delivery { COMPLETED, CANCELED, REJECTED, COVERED, STALE }

class TapService : AccessibilityService() {
    companion object {
        private var connected = WeakReference<TapService>(null)
        val current: TapService? get() = connected.get()
    }

    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private var controls: LinearLayout? = null
    private var playPause: ImageButton? = null
    private var pulse: Pulse? = null
    private var moving = false
    private var feedback: TextView? = null
    private val protectedApps by lazy {
        setOf(packageName, "com.android.settings", "com.android.systemui",
            "com.android.permissioncontroller", "com.google.android.permissioncontroller",
            "com.android.packageinstaller", "com.google.android.packageinstaller")
    }

    override fun onServiceConnected() {
        connected = WeakReference(this)
        Session.connect(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Follow foreground changes while paused too, so resuming doesn't leave
        // the previous window's protection state latched over an unrelated app.
        val phase = Session.current.phase
        if ((phase != Phase.RUNNING && phase != Phase.PAUSED) || Session.testing ||
            event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val app = event.packageName?.toString() ?: return
        // Overlay windows do not indicate a foreground app change.
        if (app == packageName) return
        // A transient SystemUI pane (volume, a heads-up notification or the projection
        // indicator) doesn't necessarily send a second window event when dismissed.
        // Keep installer, permission, settings and full-screen system windows blocked.
        if (app == "com.android.systemui" && !event.isFullScreen) {
            Session.waitForScreen(850)
            return
        }
        Session.block(app in protectedApps)
    }

    override fun onInterrupt() { CaptureService.current?.end(R.string.lost_service) }

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    private fun disconnect() {
        if (current === this) {
            connected.clear()
            Session.connect(false)
            CaptureService.current?.end(R.string.lost_service)
        }
        hide()
    }

    fun tap(point: Point, result: (Delivery) -> Unit) {
        val marker = pulse ?: return result(Delivery.REJECTED)
        if (!Session.mayScan()) return result(Delivery.STALE)
        if (Session.testing) {
            if (Session.check.get()?.accepts(point) != true) return result(Delivery.STALE)
        } else {
            val bar = controls ?: return result(Delivery.REJECTED)
            val bounds = Rect()
            bar.getBoundsOnDisplay(bounds)
            if (moving || bounds.contains(point.x, point.y)) return result(Delivery.COVERED)
        }
        val path = Path().apply { moveTo(point.x.toFloat(), point.y.toFloat()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 86))
            .build()
        val callback = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (pulse === marker) marker.showAt(point)
                result(Delivery.COMPLETED)
            }
            override fun onCancelled(gestureDescription: GestureDescription?) = result(Delivery.CANCELED)
        }
        if (!dispatchGesture(gesture, callback, null)) result(Delivery.REJECTED)
    }

    private fun View.getBoundsOnDisplay(rect: Rect) {
        val xy = IntArray(2)
        getLocationOnScreen(xy)
        rect.set(xy[0], xy[1], xy[0] + width, xy[1] + height)
    }

    private fun params(width: Int, height: Int, extra: Int = 0) = LayoutParams(
        width, height, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL or extra,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        windowAnimations = 0
    }

    private fun icon(drawable: Int, label: Int): ImageButton = ImageButton(this).apply {
        setImageResource(drawable)
        contentDescription = getString(label)
        background = RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), null,
            GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) })
    }

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        if (pulse != null) return
        if (!Session.testing) showControls()
        val marker = Pulse()
        val overlay = params(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT,
            LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        if (Build.VERSION.SDK_INT >= 30) overlay.layoutInDisplayCutoutMode =
            LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        windows.addView(marker, overlay)
        pulse = marker
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showControls() {
        val layout = params(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        layout.x = dp(10)
        layout.y = dp(64)
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            elevation = dp(5).toFloat()
            setPadding(0, dp(2), dp(3), dp(2))
            background = GradientDrawable().apply {
                setColor(0xFA161C27.toInt())
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), 0xFF3B485B.toInt())
            }
        }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER }
        bar.addView(row)
        val grip = icon(R.drawable.ic_grip, R.string.drag)
        var startX = 0f
        var startY = 0f
        grip.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    moving = true
                    startX = event.rawX - layout.x
                    startY = event.rawY - layout.y
                }
                MotionEvent.ACTION_MOVE -> {
                    val d = resources.displayMetrics
                    layout.x = (event.rawX - startX).roundToInt().coerceIn(0, maxOf(0, d.widthPixels - bar.width))
                    layout.y = (event.rawY - startY).roundToInt().coerceIn(0, maxOf(0, d.heightPixels - bar.height))
                    if (bar.isAttachedToWindow) windows.updateViewLayout(bar, layout)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    moving = false
                    Session.waitForScreen(240)
                }
            }
            true
        }
        row.addView(grip, dp(36), dp(48))
        playPause = icon(R.drawable.ic_pause, R.string.pause).apply {
            setColorFilter(getColor(R.color.blue))
            setOnClickListener { CaptureService.current?.togglePause() }
        }
        row.addView(playPause, dp(48), dp(48))
        row.addView(icon(R.drawable.ic_stop, R.string.stop).apply {
            setOnClickListener { CaptureService.current?.end() }
        }, dp(48), dp(48))
        feedback = TextView(this).apply {
            setText(R.string.scanning)
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.blue))
            textSize = 12f
            isSingleLine = true
            setPadding(dp(2), 0, dp(2), dp(8))
            setOnClickListener {
                val details = CaptureService.current?.details() ?: return@setOnClickListener
                Toast.makeText(this@TapService, details, Toast.LENGTH_LONG).show()
            }
        }
        bar.addView(feedback, dp(132), LayoutParams.WRAP_CONTENT)
        windows.addView(bar, layout)
        controls = bar
    }

    fun report(message: String, refresh: Boolean) {
        feedback?.let {
            if (it.text != message) it.text = message
            // Static screens may stop generating frames. Refresh the real overlay,
            // never re-issue a tap from an old image after a transition.
            it.alpha = if (refresh && it.alpha == 1f) .82f else 1f
        }
    }

    fun paused(value: Boolean) {
        playPause?.apply {
            setImageResource(if (value) R.drawable.ic_play else R.drawable.ic_pause)
            contentDescription = getString(if (value) R.string.resume else R.string.pause)
        }
    }

    fun hide() {
        pulse?.let { runCatching { windows.removeViewImmediate(it) } }
        pulse = null
        controls?.let { runCatching { windows.removeViewImmediate(it) } }
        controls = null
        feedback = null
        playPause = null
        moving = false
    }

    /** Draw in screen coordinates, compensating for the overlay's actual origin. */
    private inner class Pulse : View(this@TapService) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val xy = IntArray(2)
        private var point: Point? = null
        private var start = -1L

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        fun showAt(location: Point) {
            point = location
            start = -1L
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val target = point ?: return
            val now = SystemClock.uptimeMillis()
            if (start < 0) {
                start = now
                Session.waitForScreen(470)
            }
            val elapsed = now - start
            if (elapsed >= 430) {
                point = null
                return
            }
            getLocationOnScreen(xy)
            val t = (elapsed / 430f).coerceIn(0f, 1f)
            val d = resources.displayMetrics.density
            val fade = 1f - t * t
            canvas.translate((target.x - xy[0]).toFloat(), (target.y - xy[1]).toFloat())
            paint.style = Paint.Style.FILL
            paint.color = Color.argb((80 * fade).roundToInt(), 34, 132, 255)
            val radius = d * (13f + 22f * (1f - (1f - t) * (1f - t)))
            canvas.drawCircle(0f, 0f, radius, paint)
            paint.color = Color.argb((255 * fade).roundToInt(), 28, 128, 255)
            canvas.drawCircle(0f, 0f, 9*d, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.2f*d
            canvas.drawCircle(0f, 0f, radius, paint)
            paint.color = Color.argb((240 * fade).roundToInt(), 221, 243, 255)
            paint.strokeWidth = 1.5f*d
            canvas.drawCircle(0f, 0f, 9*d, paint)
            postInvalidateOnAnimation()
        }
    }
}
