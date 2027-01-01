package space.discnet.discclick

import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.*

/**
 * The reduced image only proposes locations. A sub-pixel phase difference during
 * downsampling must not decide whether a tiny button passes the user's threshold.
 * The original RGBA buffer is borrowed only for the duration of a single scan.
 */
class TemplateSearch(private val source: Mat) : AutoCloseable {
    private val small = Mat()
    private val gray = Mat()
    private val response = Mat()
    private val detail = Mat()
    private val error = Mat()
    private val cache = mutableMapOf<Pair<Int, Int>, Template>()
    private var screen: Mat? = null
    private var rx = 1.0
    private var ry = 1.0
    private var key = 0 to 0
    var hasDetail = false
        private set
    var fits = false
        private set

    private class Template(original: Mat, w: Int, h: Int, sw: Int, sh: Int) : AutoCloseable {
        val color = Mat()
        val gray = Mat()
        val coarse = Mat()
        val valid: Boolean
        init {
            if (original.cols() == w && original.rows() == h) original.copyTo(color)
            else Imgproc.resize(original, color, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
            Imgproc.cvtColor(color, gray, Imgproc.COLOR_RGBA2GRAY)
            Imgproc.resize(gray, coarse, Size(sw.toDouble(), sh.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
            val range = Core.minMaxLoc(coarse)
            valid = range.maxVal - range.minVal >= 3
        }
        override fun close() { color.release(); gray.release(); coarse.release() }
    }

    fun begin(input: Mat) {
        val dimensions = input.cols() to input.rows()
        if (key != dimensions) {
            cache.values.forEach { it.close() }
            cache.clear()
            key = dimensions
        }
        screen = input
        fits = false
        Imgproc.cvtColor(input, gray, Imgproc.COLOR_RGBA2GRAY)
        val factor = min(1.0, max(640.0 / max(gray.cols(), gray.rows()),
            9.0 / min(source.cols(), source.rows())).coerceAtMost(960.0 / max(gray.cols(), gray.rows())))
        val shape = Size(round(gray.cols() * factor), round(gray.rows() * factor))
        Imgproc.resize(gray, small, shape, 0.0, 0.0, Imgproc.INTER_AREA)
        rx = gray.cols() / shape.width
        ry = gray.rows() / shape.height
        val limits = Core.minMaxLoc(small)
        hasDetail = limits.maxVal - limits.minVal >= 4
    }

    fun finish() { screen = null }

    // Called from Python. No Mat or frame data crosses the language boundary.
    fun match(scale: Double): DoubleArray? {
        val input = checkNotNull(screen)
        val w = (source.cols() * scale).roundToInt()
        val h = (source.rows() * scale).roundToInt()
        if (w !in 1..gray.cols() || h !in 1..gray.rows()) return null
        val sw = max(1, (w / rx).roundToInt())
        val sh = max(1, (h / ry).roundToInt())
        fits = true
        val id = w to h
        // Bound native memory even if a whole screenshot is used as a reference.
        val keep = w.toLong() * h <= 300_000
        val template = cache[id] ?: Template(source, w, h, sw, sh).also { if (keep) cache[id] = it }
        try {
            if (!template.valid || !hasDetail) return null
            Imgproc.matchTemplate(small, template.coarse, response, Imgproc.TM_CCOEFF_NORMED)
            var best: DoubleArray? = null
            var score = -1.0
            // A second copy may have the same luminance but the wrong color.
            repeat(3) {
                val peak = Core.minMaxLoc(response)
                if (!peak.maxVal.isFinite() || (it > 0 && peak.maxVal < .48)) return best
                val px = peak.maxLoc.x.toInt()
                val py = peak.maxLoc.y.toInt()
                val x = ((px + sw / 2.0) * rx - w / 2.0).roundToInt()
                val y = ((py + sh / 2.0) * ry - h / 2.0).roundToInt()
                val refined = refine(input, template, x, y, w, h)
                val candidate = min(refined[0], 1.0 - refined[1])
                if (candidate > score) {
                    score = candidate
                    best = refined
                }
                if (score >= .965 || peak.maxVal < .48) return best
                val left = max(0, px - max(2, sw / 3))
                val top = max(0, py - max(2, sh / 3))
                val right = min(response.cols(), px + max(2, sw / 3) + 1)
                val bottom = min(response.rows(), py + max(2, sh / 3) + 1)
                val avoid = response.submat(top, bottom, left, right)
                try { avoid.setTo(Scalar(-1.0)) } finally { avoid.release() }
            }
            return best
        } finally {
            if (!keep) template.close()
        }
    }

    private fun refine(input: Mat, template: Template, x: Int, y: Int, w: Int, h: Int): DoubleArray {
        val margin = ceil(max(rx, ry)).toInt() + 2
        val left = (x - margin).coerceIn(0, gray.cols() - w)
        val top = (y - margin).coerceIn(0, gray.rows() - h)
        val right = (x + w + margin).coerceIn(left + w, gray.cols())
        val bottom = (y + h + margin).coerceIn(top + h, gray.rows())
        val window = gray.submat(top, bottom, left, right)
        try {
            Imgproc.matchTemplate(window, template.gray, detail, Imgproc.TM_CCOEFF_NORMED)
        } finally { window.release() }
        val peak = Core.minMaxLoc(detail)
        val ax = left + peak.maxLoc.x.toInt()
        val ay = top + peak.maxLoc.y.toInt()
        val region = input.submat(Rect(ax, ay, w, h))
        val diff = try {
            Core.absdiff(region, template.color, error)
            val mean = Core.mean(error).`val`
            (mean[0] + mean[1] + mean[2]) / 765.0
        } finally { region.release() }
        return doubleArrayOf(peak.maxVal, diff, ax.toDouble(), ay.toDouble(), w.toDouble(), h.toDouble())
    }

    override fun close() {
        finish()
        cache.values.forEach { it.close() }
        cache.clear()
        listOf(source, small, gray, response, detail, error).forEach { it.release() }
    }
}
