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
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat

data class Observation(val score: Int, val hit: Point?, val waiting: Boolean, val fits: Boolean, val blank: Boolean)

class Vision(context: Context, bitmap: Bitmap, testing: Boolean) : AutoCloseable {
    init {
        check(OpenCVLoader.initLocal())
        Core.setNumThreads(2)
        if (!Python.isStarted()) Python.start(AndroidPlatform(context.applicationContext))
    }

    private val settings = Options(context)
    private val tracker = Python.getInstance().getModule("detector").callAttr(
        "Detector", if (testing) 90 else settings.threshold, !testing && settings.repeat, settings.interval
    )
    private val search = TemplateSearch(Mat().also { Utils.bitmapToMat(bitmap, it) })

    fun scan(image: Image, generation: Long): Observation {
        val plane = image.planes[0]
        require(plane.pixelStride == 4 && plane.buffer.isDirect)
        val full = Mat(image.height, image.width, CvType.CV_8UC4, plane.buffer, plane.rowStride.toLong())
        try {
            search.begin(full)
            val result = tracker.callAttr("inspect", search, SystemClock.uptimeMillis(), generation).asList()
            val x = result[1].toInt()
            val y = result[2].toInt()
            val point = if (x >= 0 && y >= 0) Point(x, y) else null
            return Observation(result[0].toInt(), point, result[3].toInt() != 0, search.fits, !search.hasDetail)
        } finally {
            search.finish()
            full.release()
        }
    }

    fun confirmed(now: Long, generation: Long) { tracker.callAttr("confirmed", now, generation) }
    override fun close() { search.close(); tracker.close() }
}
