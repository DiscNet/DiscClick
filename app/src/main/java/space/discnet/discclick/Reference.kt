package space.discnet.discclick

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import android.util.AtomicFile
import androidx.exifinterface.media.ExifInterface
import java.io.File
import kotlin.math.max
import kotlin.math.min

/** Only the selected crop is persisted. The source remains in the document provider. */
class Reference(private val context: Context) {
    private val file = AtomicFile(File(context.filesDir, "reference.png"))

    fun read(): Bitmap? =
        if (!file.baseFile.isFile) null else file.openRead().use { BitmapFactory.decodeStream(it) }

    fun delete() = file.delete()

    fun save(bitmap: Bitmap) {
        val stream = file.startWrite()
        try {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }

    fun open(uri: Uri): Bitmap {
        require(uri.scheme == "content")
        fun input() = checkNotNull(context.contentResolver.openInputStream(uri))
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
        input().use { BitmapFactory.decodeStream(it, null, options) }
        require(options.outWidth > 0 && options.outHeight > 0)
        while (max(options.outWidth, options.outHeight) / options.inSampleSize > 4096 ||
            options.outWidth.toLong() * options.outHeight / options.inSampleSize / options.inSampleSize > 10_000_000) {
            options.inSampleSize *= 2
        }
        options.inJustDecodeBounds = false
        options.inPreferredConfig = Bitmap.Config.ARGB_8888
        val source = input().use { checkNotNull(BitmapFactory.decodeStream(it, null, options)) }
        val exif = runCatching { input().use { ExifInterface(it) } }.getOrNull() ?: return source
        if (!exif.isFlipped && exif.rotationDegrees == 0) return source
        val matrix = Matrix().apply {
            if (exif.isFlipped) postScale(-1f, 1f)
            postRotate(exif.rotationDegrees.toFloat())
        }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    // A constant template has undefined normalized correlation.
    fun hasContrast(image: Bitmap): Boolean {
        var low = 255
        var high = 0
        for (y in 0 until image.height step max(1, image.height / 96)) {
            for (x in 0 until image.width step max(1, image.width / 96)) {
                val px = image.getPixel(x, y)
                if (Color.alpha(px) < 64) continue
                val luma = (Color.red(px) * 77 + Color.green(px) * 150 + Color.blue(px) * 29) shr 8
                low = min(low, luma)
                high = max(high, luma)
                if (high - low >= 18) return true
            }
        }
        return false
    }
}
