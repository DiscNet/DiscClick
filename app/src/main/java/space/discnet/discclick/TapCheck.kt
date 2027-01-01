package space.discnet.discclick

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Point
import android.graphics.Rect
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** An end-to-end check. A dispatch callback alone is not a passing result. */
class TapCheck(private val host: Activity) {
    companion object {
        fun sample(context: Context): Bitmap {
            val side = context.dp(76)
            val image = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            image.eraseColor(context.getColor(R.color.panel))
            val inset = context.dp(7)
            val mark = checkNotNull(context.getDrawable(R.drawable.ic_logo))
            mark.setBounds(inset, inset, side - inset, side - inset)
            mark.draw(Canvas(image))
            return image
        }
    }

    private val status = TextView(host).apply {
        gravity = Gravity.CENTER
        textSize = 15f
        setTextColor(host.getColor(R.color.blue))
        setText(R.string.starting)
    }
    private val target = ImageView(host).apply {
        setImageBitmap(sample(host))
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = host.getString(R.string.test_target)
        setOnClickListener { CaptureService.current?.testClickReceived() }
    }
    private val dialog = AlertDialog.Builder(host)
        .setTitle(R.string.test_title)
        .setView(LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(host.dp(16), host.dp(12), host.dp(16), host.dp(8))
            addView(TextView(host).apply {
                setText(R.string.test_wait)
                textSize = 15f
                gravity = Gravity.CENTER
            })
            addView(target, host.dp(96), host.dp(96))
            addView(status)
        })
        .setNegativeButton(R.string.cancel) { _, _ -> cancel() }
        .setOnCancelListener { cancel() }
        .create()

    private fun cancel() {
        if (Session.testing) {
            CaptureService.current?.end() ?: Session.transition(Phase.IDLE)
        }
    }

    fun show() {
        Session.check = java.lang.ref.WeakReference(this)
        dialog.show()
    }

    fun dismiss() { dialog.dismiss() }
    fun report(text: String) { if (status.text != text) status.text = text }

    /** The test cannot send a tap into another window, a dialog action or the preview. */
    fun accepts(point: Point): Boolean {
        if (!dialog.isShowing || !target.hasWindowFocus() || !target.isShown || host.isFinishing) return false
        val xy = IntArray(2)
        target.getLocationOnScreen(xy)
        val region = Rect(xy[0], xy[1], xy[0] + target.width, xy[1] + target.height)
        region.inset(target.width / 4, target.height / 4)
        return region.contains(point.x, point.y)
    }
}
