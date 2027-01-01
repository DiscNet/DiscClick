package space.discnet.discclick

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.util.Log
import android.view.Display
import android.view.WindowManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlin.math.abs

/** A projection, its consent token and its virtual display live for exactly one session. */
class CaptureService : Service(), DisplayManager.DisplayListener {
    companion object {
        const val CONSENT = "consent"
        private const val STOP = "space.discnet.discclick.STOP"
        private const val CHANNEL = "detection"
        private const val ID = 18
        var current: CaptureService? = null
            private set
    }
    private val main = Handler(Looper.getMainLooper())
    private val displays by lazy { getSystemService(DisplayManager::class.java) }
    private val lock by lazy { getSystemService(KeyguardManager::class.java) }
    private val analysis = HandlerThread("DiscClick-vision", Process.THREAD_PRIORITY_BACKGROUND)
    private lateinit var worker: Handler
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var size = Point()
    @Volatile private var reader: ImageReader? = null
    @Volatile private var ended = false
    @Volatile private var outstanding = false
    private var registered = false
    // The following fields belong to the analysis thread.
    private var vision: Vision? = null
    private var pending: Image? = null
    private var pendingGeneration = -1L
    private var nextScan = 0L

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = end()
    }

    private val projectionEvents = object : MediaProjection.Callback() {
        override fun onStop() { end() }

        override fun onCapturedContentResize(width: Int, height: Int) {
            // Per-app sharing can offset the projected window. Only accept the physical display.
            main.removeCallbacks(checkProjectionSize)
            captured = Point(width, height)
            main.postDelayed(checkProjectionSize, 350)
            Session.waitForScreen(400)
        }
    }
    private var captured: Point? = null
    private val checkProjectionSize = Runnable {
        val actual = captured ?: return@Runnable
        if (ended) return@Runnable
        val screen = screenSize()
        if (abs(screen.x - actual.x) > 2 || abs(screen.y - actual.y) > 2) end(R.string.capture_error)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == STOP) {
            end()
            return START_NOT_STICKY
        }
        if (current != null || ended) return START_NOT_STICKY
        current = this
        try {
            val consent = checkNotNull(intent.getParcelableExtra<Intent>(CONSENT))
            val notifications = getSystemService(NotificationManager::class.java)
            notifications.createNotificationChannel(NotificationChannel(
                CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW
            ))
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else startForeground(ID, notification())

            if (TapService.current == null) {
                end(R.string.access_error)
                return START_NOT_STICKY
            }
            projection = checkNotNull(getSystemService(MediaProjectionManager::class.java)
                .getMediaProjection(Activity.RESULT_OK, consent))
            projection!!.registerCallback(projectionEvents, main)
            ContextCompat.registerReceiver(this, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_NOT_EXPORTED)
            registered = true
            displays.registerDisplayListener(this, main)
            analysis.start()
            worker = Handler(analysis.looper)
            worker.post {
                try {
                    val bitmap = checkNotNull(Reference(this).read())
                    if (!ended) {
                        vision = Vision(this, bitmap)
                        main.post { startCapture(bitmap.width, bitmap.height) }
                    }
                } catch (e: Exception) {
                    fail(e)
                } catch (e: LinkageError) {
                    fail(e)
                }
            }
        } catch (e: Exception) {
            Log.e("DiscClick", "Could not start projection", e)
            end(R.string.capture_error)
        }
        return START_NOT_STICKY
    }

    private fun startCapture(w: Int, h: Int) {
        if (ended) return
        val screen = screenSize()
        if (w * .9 > maxOf(screen.x, screen.y) || h * .9 > maxOf(screen.x, screen.y) ||
            minOf(w, h) * .9 > minOf(screen.x, screen.y)) {
            end(R.string.too_large)
            return
        }
        try {
            checkNotNull(TapService.current).show()
        } catch (e: RuntimeException) {
            Log.e("DiscClick", "Overlay unavailable", e)
            end(R.string.overlay_error)
            return
        }
        if (attach(screen)) Session.transition(Phase.RUNNING)
    }

    @Suppress("DEPRECATION")
    private fun screenSize(): Point {
        if (Build.VERSION.SDK_INT >= 30) {
            val bounds = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
            return Point(bounds.width(), bounds.height())
        }
        return Point().also { displays.getDisplay(Display.DEFAULT_DISPLAY).getRealSize(it) }
    }

    private fun attach(dimensions: Point): Boolean {
        val old = reader
        return try {
            size = dimensions
            val next = ImageReader.newInstance(size.x, size.y, PixelFormat.RGBA_8888, 3)
            reader = next
            next.setOnImageAvailableListener(::receive, worker)
            val existing = display
            val dpi = resources.configuration.densityDpi
            if (existing == null) {
                display = checkNotNull(projection!!.createVirtualDisplay(
                    "DiscClick", size.x, size.y, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    next.surface, null, main
                ))
            } else {
                existing.resize(size.x, size.y, dpi)
                existing.surface = next.surface
            }
            true
        } catch (e: RuntimeException) {
            Log.e("DiscClick", "Display resize failed", e)
            end(R.string.capture_error)
            false
        } finally {
            if (old != null) worker.post {
                if (pending?.width != size.x || pending?.height != size.y) discard()
                old.close()
            }
        }
    }

    // Keep only the latest frame. Work never backs up behind OpenCV or a gesture.
    private fun receive(source: ImageReader) {
        if (ended || source !== reader) return
        try {
            val image = source.acquireLatestImage() ?: return
            if (!Session.mayScan() || outstanding) {
                image.close()
                return
            }
            val schedule = pending == null
            pending?.close()
            pending = image
            pendingGeneration = Session.generation
            if (schedule) worker.postAtTime(analyze, maxOf(nextScan, Session.notBefore))
        } catch (error: RuntimeException) {
            if (!ended && reader === source) fail(error)
        }
    }

    private val analyze = object : Runnable {
        override fun run() {
            val frame = pending ?: return
            val generation = pendingGeneration
            if (ended || !Session.mayScan() || generation != Session.generation || outstanding) {
                discard()
                return
            }
            val now = SystemClock.uptimeMillis()
            if (now < Session.notBefore) {
                worker.postAtTime(this, Session.notBefore)
                return
            }
            pending = null
            nextScan = now + 165
            try {
                val hit = frame.use { vision?.scan(it, generation) } ?: return
                if (ended || generation != Session.generation) return
                outstanding = true
                main.post { dispatch(hit, generation) }
            } catch (error: Exception) {
                fail(error)
            }
        }
    }

    private fun dispatch(hit: Point, generation: Long) {
        val taps = TapService.current
        if (ended || generation != Session.generation || !Session.mayScan() || taps == null ||
            SystemClock.uptimeMillis() < Session.notBefore || lock.isKeyguardLocked ||
            !getSystemService(PowerManager::class.java).isInteractive ||
            hit.x !in 0 until size.x || hit.y !in 0 until size.y || screenSize() != size) {
            outstanding = false
            return
        }
        try {
            taps.tap(hit) { success ->
                if (ended) return@tap
                if (success) {
                    val now = SystemClock.uptimeMillis()
                    Session.counted()
                    // Let the non-touchable marker fade before processing the next observation.
                    Session.waitForScreen(440)
                    worker.post {
                        try { vision?.confirmed(now, generation) }
                        catch (error: RuntimeException) { fail(error) }
                    }
                }
                outstanding = false
            }
        } catch (e: RuntimeException) {
            Log.e("DiscClick", "Gesture unavailable", e)
            end(R.string.access_error)
        }
    }

    private fun discard() {
        worker.removeCallbacks(analyze)
        pending?.close()
        pending = null
    }

    private fun fail(error: Throwable) {
        Log.e("DiscClick", "Analysis failed", error)
        main.post { end(R.string.detection_error) }
    }

    fun togglePause() {
        if (ended || display == null) return
        val pause = Session.current.phase == Phase.RUNNING
        Session.transition(if (pause) Phase.PAUSED else Phase.RUNNING)
        TapService.current?.paused(pause)
        getSystemService(NotificationManager::class.java).notify(ID, notification())
        if (pause) worker.post { discard() }
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1,
            Intent(this, CaptureService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val label = if (Session.current.phase == Phase.PAUSED) R.string.notif_paused else R.string.notif_running
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_crosshair)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(label))
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(
                this, R.drawable.ic_stop), getString(R.string.stop), stop).build()).build()
    }

    override fun onDisplayAdded(displayId: Int) = Unit
    override fun onDisplayRemoved(displayId: Int) {
        if (displayId == Display.DEFAULT_DISPLAY) end()
    }
    override fun onDisplayChanged(displayId: Int) {
        if (ended || display == null || displayId != Display.DEFAULT_DISPLAY) return
        val next = screenSize()
        if (next != size) {
            Session.transition(Session.current.phase)
            Session.waitForScreen(600)
            attach(next)
        }
    }

    fun end(error: Int? = null) {
        if (ended) return
        ended = true
        if (error != null) Toast.makeText(this, error, Toast.LENGTH_LONG).show()
        Session.transition(Phase.IDLE)
        TapService.current?.hide()
        main.removeCallbacks(checkProjectionSize)
        if (registered) unregisterReceiver(screenOff)
        displays.unregisterDisplayListener(this)
        display?.release()
        display = null
        val old = reader
        reader = null
        old?.setOnImageAvailableListener(null, null)
        if (::worker.isInitialized) worker.post {
            discard()
            old?.close()
            vision?.close()
            vision = null
            analysis.quitSafely()
        }
        projection?.unregisterCallback(projectionEvents)
        projection?.stop()
        projection = null
        if (current === this) current = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        end()
        super.onDestroy()
    }
}
