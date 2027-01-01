package space.discnet.discclick

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Point
import android.media.Image
import android.os.SystemClock
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.min
import kotlin.math.roundToInt

/** One instance per session, accessed only on the analysis thread. */
class Vision(context: Context, bitmap: Bitmap) : AutoCloseable {
    init {
        check(OpenCVLoader.initLocal())
        Core.setNumThreads(2)
        if (!Python.isStarted()) Python.start(AndroidPlatform(context.applicationContext))
    }

    private val settings = Options(context)
    private val tracker = Python.getInstance().getModule("detector").callAttr(
        "Detector", settings.threshold, settings.repeat, settings.interval
    )
    private val source = Mat().also { Utils.bitmapToMat(bitmap, it) }
    private val frame = Mat()
    private val gray = Mat()
    private val response = Mat()
    private val errors = Mat()
    private val templates = mutableMapOf<Pair<Int, Int>, Template>()
    private var width = 0
    private var height = 0

    private class Template(source: Mat, w: Int, h: Int) : AutoCloseable {
        val color = Mat()
        val gray = Mat()
        val valid: Boolean

        init {
            Imgproc.resize(source, color, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
            Imgproc.cvtColor(color, gray, Imgproc.COLOR_RGBA2GRAY)
            val range = Core.minMaxLoc(gray)
            valid = range.maxVal - range.minVal >= 8
        }
        override fun close() { color.release(); gray.release() }
    }

    fun scan(image: Image, generation: Long): Point? {
        if (width != image.width || height != image.height) {
            clearTemplates()
            width = image.width
            height = image.height
        }
        val plane = image.planes[0]
        require(plane.pixelStride == 4 && plane.buffer.isDirect)
        // Honor the row stride. Padding pixels never enter the coordinate system.
        val full = Mat(height, width, CvType.CV_8UC4, plane.buffer, plane.rowStride.toLong())
        try {
            val factor = min(1.0, 960.0 / maxOf(width, height))
            val reduced = Size((width * factor).roundToInt().toDouble(), (height * factor).roundToInt().toDouble())
            Imgproc.resize(full, frame, reduced, 0.0, 0.0, Imgproc.INTER_AREA)
        } finally { full.release() }
        Imgproc.cvtColor(frame, gray, Imgproc.COLOR_RGBA2GRAY)
        val coords = tracker.callAttr("scan", this, SystemClock.uptimeMillis(), generation)?.asList() ?: return null
        return Point(coords[0].toInt(), coords[1].toInt())
    }

    fun confirmed(now: Long, generation: Long) { tracker.callAttr("confirmed", now, generation) }

    // Public methods used from Python, one call per candidate scale, no image copies over JNI.
    fun ratioX() = width.toDouble() / frame.cols()
    fun ratioY() = height.toDouble() / frame.rows()

    fun match(scale: Double): DoubleArray? {
        val w = (source.cols() * scale / ratioX()).roundToInt()
        val h = (source.rows() * scale / ratioY()).roundToInt()
        if (w !in 6..frame.cols() || h !in 6..frame.rows()) return null
        val template = templates.getOrPut(w to h) { Template(source, w, h) }
        if (!template.valid) return null
        Imgproc.matchTemplate(gray, template.gray, response, Imgproc.TM_CCOEFF_NORMED)
        val peak = Core.minMaxLoc(response)
        val loc = peak.maxLoc
        val roi = frame.submat(Rect(loc.x.toInt(), loc.y.toInt(), w, h))
        val difference = try {
            Core.absdiff(roi, template.color, errors)
            val mean = Core.mean(errors).`val`
            (mean[0] + mean[1] + mean[2]) / (3 * 255.0)
        } finally { roi.release() }
        return doubleArrayOf(peak.maxVal, difference, loc.x, loc.y, w.toDouble(), h.toDouble())
    }

    private fun clearTemplates() {
        templates.values.forEach { it.close() }
        templates.clear()
    }

    override fun close() {
        clearTemplates()
        listOf(source, frame, gray, response, errors).forEach { it.release() }
        tracker.close()
    }
}
