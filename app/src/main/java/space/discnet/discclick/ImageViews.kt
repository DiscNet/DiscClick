package space.discnet.discclick

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.*

internal fun Context.dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

private fun fit(bitmap: Bitmap, space: RectF): RectF {
    val w = bitmap.width.toFloat()
    val h = bitmap.height.toFloat()
    val scale = min(space.width() / w, space.height() / h)
    return RectF(0f, 0f, w * scale, h * scale).apply {
        offset(space.centerX() - centerX(), space.centerY() - centerY())
    }
}

private fun Canvas.brackets(bounds: RectF, length: Float, paint: Paint) {
    for (dx in listOf(-1, 1)) for (dy in listOf(-1, 1)) {
        val x = if (dx > 0) bounds.left else bounds.right
        val y = if (dy > 0) bounds.top else bounds.bottom
        drawLine(x, y, x + dx * length, y, paint)
        drawLine(x, y, x, y + dy * length, paint)
    }
}

class TargetView(context: Context, attrs: AttributeSet) : View(context, attrs) {
    var bitmap: Bitmap? = null
        set(value) { field = value; invalidate() }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF263347.toInt() }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF669FF7.toInt()
        strokeCap = Paint.Cap.ROUND
        strokeWidth = context.dp(2).toFloat()
    }
    private val photo = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        canvas.drawColor(0xFF111925.toInt())
        val step = context.dp(16)
        for (x in width / 2 % step until width step step) {
            for (y in height / 2 % step until height step step) {
                canvas.drawCircle(x.toFloat(), y.toFloat(), d * .85f, dot)
            }
        }
        val image = bitmap
        val inset = d * 15
        val region = RectF(inset, inset, width - inset, height - inset)
        if (image != null) {
            region.bottom -= 43 * d
            region.inset(9*d, 9*d)
            val box = fit(image, region)
            canvas.drawBitmap(image, null, box, photo)
            box.inset(-7*d, -7*d)
            canvas.brackets(box, min(12*d, box.width()/3), edge)
        } else {
            canvas.brackets(region, 15*d, edge)
        }
    }
}

class CropView(context: Context, attrs: AttributeSet) : View(context, attrs) {
    var bitmap: Bitmap? = null
        set(value) { field = value; reset() }
    var onCrop: (Rect) -> Unit = {}
    private val selected = RectF(0f, 0f, 1f, 1f)
    private val initial = RectF()
    private val anchor = PointF()
    private var moving = false
    private val density = resources.displayMetrics.density
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF6CA7FF.toInt()
        strokeWidth = 2 * density
        style = Paint.Style.STROKE
    }
    private val handle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 3 * density
        strokeCap = Paint.Cap.ROUND
    }

    fun reset() = select(RectF(0f, 0f, 1f, 1f))

    fun select(bounds: RectF) {
        selected.set(bounds)
        invalidate()
        bitmap?.let { onCrop(pixels(it)) }
    }

    fun selection() = RectF(selected)

    private fun pixels(b: Bitmap) = Rect(
        (selected.left * b.width).roundToInt(), (selected.top * b.height).roundToInt(),
        (selected.right * b.width).roundToInt(), (selected.bottom * b.height).roundToInt()
    )

    fun crop(): Bitmap? {
        val src = bitmap ?: return null
        val rect = pixels(src)
        if (rect.width() < 24 || rect.height() < 24) return null
        return Bitmap.createBitmap(src, rect.left, rect.top, rect.width(), rect.height())
    }

    private fun viewport(b: Bitmap) =
        fit(b, RectF(0f, 0f, width.toFloat(), height.toFloat()).apply { inset(14*density, 14*density) })

    private fun box(viewport: RectF) = RectF(
        selected.left * viewport.width(), selected.top * viewport.height(),
        selected.right * viewport.width(), selected.bottom * viewport.height()
    ).apply { offset(viewport.left, viewport.top) }

    override fun onDraw(canvas: Canvas) {
        val src = bitmap ?: return
        val view = viewport(src)
        val rect = box(view)
        canvas.drawBitmap(src, null, view, bitmapPaint)
        canvas.save()
        canvas.clipRect(view)
        canvas.clipOutRect(rect)
        canvas.drawColor(0xA5000000.toInt())
        canvas.restore()
        canvas.drawRect(rect, edge)
        canvas.brackets(rect, min(16*density, min(rect.width(), rect.height()) / 3), handle)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val src = bitmap ?: return false
        if (!isEnabled) return false
        val v = viewport(src)
        val x = ((event.x - v.left) / v.width()).coerceIn(0f, 1f)
        val y = ((event.y - v.top) / v.height()).coerceIn(0f, 1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                initial.set(selected)
                anchor.set(x, y)
                val r = box(v)
                val horizontal = min(abs(r.left-event.x), abs(r.right-event.x))
                val vertical = min(abs(r.top-event.y), abs(r.bottom-event.y))
                val corner = max(horizontal, vertical) < density * 22
                moving = !corner && selected.contains(x, y) && (selected.width() < .999f || selected.height() < .999f)
                if (corner) {
                    anchor.set(if (x < selected.centerX()) selected.right else selected.left,
                        if (y < selected.centerY()) selected.bottom else selected.top)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (moving) {
                    select(RectF(initial).apply {
                        offset((x-anchor.x).coerceIn(-left, 1f-right), (y-anchor.y).coerceIn(-top, 1f-bottom))
                    })
                } else {
                    select(RectF(min(x, anchor.x), min(y, anchor.y), max(x, anchor.x), max(y, anchor.y)))
                }
            }
            MotionEvent.ACTION_CANCEL -> select(initial)
            MotionEvent.ACTION_UP -> {
                if (selected.width() <= 0 || selected.height() <= 0) select(initial)
                performClick()
            }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
