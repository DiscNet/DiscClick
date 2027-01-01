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
import android.content.res.Configuration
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
    private var testing = false
    private var sentTest = false
    private var received = false
    private var gesture = 0L
    private var started = 0L
    private var best = 0
    private var scanned = 0
    private var last: Observation? = null
    private var flash = 0
    private var flashUntil = 0L
    private var stalledSince = 0L
    private var threshold = 90
    @Volatile private var lastFrame = 0L
    @Volatile private var busy = false
    // The following fields belong to the analysis thread.
    private var vision: Vision? = null
    private var pending: Image? = null
    private var pendingSource: ImageReader? = null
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
            main.postDelayed(checkProjectionSize, 750)
            Session.waitForScreen(850)
        }
    }
    private var captured: Point? = null
    private val checkProjectionSize = Runnable {
        val actual = captured ?: return@Runnable
        if (ended) return@Runnable
        val screen = screenSize()
        if (abs(screen.x - actual.x) > 2 || abs(screen.y - actual.y) > 2) {
            end(R.string.capture_error)
        } else syncSize()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == STOP) {
            end()
            return START_NOT_STICKY
        }
        if (current != null || ended) return START_NOT_STICKY
        if (Session.current.phase != Phase.STARTING) {
            stopSelf()
            return START_NOT_STICKY
        }
        current = this
        testing = Session.testing
        threshold = if (testing) 90 else Options(this).threshold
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
                    val bitmap = if (testing) TapCheck.sample(this) else checkNotNull(Reference(this).read())
                    if (!ended) {
                        vision = Vision(this, bitmap, testing)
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
        if (maxOf(w, h) * .75 > maxOf(screen.x, screen.y) ||
            minOf(w, h) * .75 > minOf(screen.x, screen.y)) {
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
        if (attach(screen)) {
            started = SystemClock.uptimeMillis()
            Session.transition(Phase.RUNNING)
            main.post(monitor)
        }
    }

    @Suppress("DEPRECATION")
    private fun screenSize(): Point {
        // Query the physical display. The service configuration may still be portrait
        // immediately after a full-screen activity forces a landscape rotation.
        return Point().also { displays.getDisplay(Display.DEFAULT_DISPLAY).getRealSize(it) }
    }

    private fun syncSize() {
        if (ended || display == null) return
        val next = screenSize()
        if (next.x > 0 && next.y > 0 && next != size) {
            Session.transition(Session.current.phase)
            Session.waitForScreen(480)
            last = null
            attach(next)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        syncSize()
    }

    private fun attach(dimensions: Point): Boolean {
        val old = reader
        return try {
            size = dimensions
            val next = ImageReader.newInstance(size.x, size.y, PixelFormat.RGBA_8888, 3)
            reader = next
            lastFrame = 0L
            stalledSince = SystemClock.uptimeMillis()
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
                if (pendingSource === old) discard()
                old.close()
            }
        }
    }

    // Keep only the latest frame. Work never backs up behind OpenCV or a gesture.
    private fun receive(source: ImageReader) {
        if (ended || source !== reader) return
        try {
            val image = source.acquireLatestImage() ?: return
            lastFrame = SystemClock.uptimeMillis()
            if (!Session.mayScan() || outstanding || (testing && Session.current.count > 0)) {
                image.close()
                return
            }
            val schedule = pending == null
            pending?.close()
            pending = image
            pendingSource = source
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
            if (ended || pendingSource !== reader || !Session.mayScan() || generation != Session.generation || outstanding) {
                discard()
                return
            }
            val now = SystemClock.uptimeMillis()
            if (now < Session.notBefore) {
                worker.postAtTime(this, Session.notBefore)
                return
            }
            pending = null
            val source = pendingSource
            pendingSource = null
            nextScan = now + 165
            busy = true
            try {
                val result = frame.use { vision?.scan(it, generation) } ?: return
                if (ended || generation != Session.generation || source !== reader) return
                if (result.hit != null) outstanding = true
                main.post {
                    if (!ended && generation == Session.generation && source === reader && Session.mayScan()) {
                        last = result
                        scanned++
                        best = maxOf(best, result.score)
                        result.hit?.let { dispatch(it, generation) }
                    } else if (result.hit != null) outstanding = false
                }
            } catch (error: Exception) {
                fail(error)
            } finally { busy = false }
        }
    }

    private fun dispatch(hit: Point, generation: Long) {
        val taps = TapService.current
        if (ended || generation != Session.generation || !Session.mayScan() || taps == null ||
            SystemClock.uptimeMillis() < Session.notBefore || lock.isKeyguardLocked ||
            !getSystemService(PowerManager::class.java).isInteractive ||
            hit.x !in 0 until size.x || hit.y !in 0 until size.y || screenSize() != size) {
            outstanding = false
            syncSize()
            return
        }
        val request = ++gesture
        sentTest = testing
        val timeout = Runnable {
            if (!ended && gesture == request && outstanding) {
                gesture++
                outstanding = false
                // Unknown outcome: never silently repeat a possibly completed tap.
                if (testing) end(R.string.gesture_timeout) else {
                    togglePauseIfRunning()
                    showBriefly(R.string.unconfirmed, 6000)
                    Toast.makeText(this, R.string.gesture_timeout, Toast.LENGTH_LONG).show()
                }
            }
        }
        main.postDelayed(timeout, 5000)
        try {
            taps.tap(hit) { outcome ->
                if (ended || request != gesture || !outstanding) return@tap
                main.removeCallbacks(timeout)
                when (outcome) {
                    Delivery.COMPLETED -> {
                        val now = SystemClock.uptimeMillis()
                        Session.counted()
                        showBriefly(R.string.tap_confirmed, 1050)
                        Session.waitForScreen(480)
                        worker.post {
                            try { vision?.confirmed(now, generation) }
                            catch (error: RuntimeException) { fail(error) }
                        }
                        if (testing) main.postDelayed({
                            if (!ended) end(if (received) R.string.test_ok else R.string.test_missed)
                        }, 1050)
                    }
                    Delivery.CANCELED, Delivery.REJECTED -> {
                        val reason = if (outcome == Delivery.CANCELED) R.string.gesture_canceled else R.string.gesture_denied
                        if (testing) end(reason) else {
                            Session.waitForScreen(400)
                            showBriefly(reason, 1600)
                        }
                    }
                    Delivery.COVERED -> showBriefly(R.string.blocked_touch, 1300)
                    Delivery.STALE -> sentTest = false
                }
                outstanding = false
            }
        } catch (e: RuntimeException) {
            Log.e("DiscClick", "Gesture unavailable", e)
            end(R.string.access_error)
        }
    }

    fun testClickReceived() {
        if (testing && sentTest && !ended && (outstanding || Session.current.count == 1)) received = true
    }

    private fun showBriefly(id: Int, ms: Long) {
        flash = id
        flashUntil = SystemClock.uptimeMillis() + ms
        report()
    }

    fun details(): String = when {
        Session.current.phase == Phase.PAUSED -> getString(R.string.notif_paused)
        Session.visible -> getString(R.string.in_app)
        Session.blocked -> getString(R.string.system_help)
        !busy && !outstanding && SystemClock.uptimeMillis() - lastFrame > 2800 ->
            getString(R.string.no_capture_long)
        last == null -> getString(R.string.scanning)
        else -> getString(R.string.score_help, last?.score ?: 0, threshold)
    }

    private fun report() {
        val now = SystemClock.uptimeMillis()
        val stale = !busy && !outstanding && now - lastFrame > 1000
        val observed = last
        val text = when {
            now < flashUntil && flash == R.string.unconfirmed -> getString(flash)
            Session.current.phase == Phase.PAUSED -> getString(R.string.paused)
            Session.visible && !testing -> getString(R.string.in_disc)
            Session.blocked -> getString(R.string.system_screen)
            now < flashUntil && flash == R.string.tap_confirmed -> getString(flash, Session.current.count)
            now < flashUntil -> getString(flash)
            outstanding -> getString(R.string.sending)
            stale && now - maxOf(lastFrame, started) > 2800 -> getString(R.string.no_capture)
            observed == null -> getString(R.string.scanning)
            observed.blank -> getString(R.string.no_details)
            !observed.fits -> getString(R.string.rotate)
            observed.waiting -> getString(R.string.matched)
            else -> getString(R.string.score_live, observed.score, threshold)
        }
        if (testing) Session.check.get()?.report(text)
        else TapService.current?.report(text, stale && Session.mayScan())
    }

    private val monitor = object : Runnable {
        override fun run() {
            if (ended) return
            if (TapService.current == null) return end(R.string.lost_service)
            syncSize()
            if (ended) return
            val now = SystemClock.uptimeMillis()
            if (testing && now - started > 35_000 && Session.current.count == 0) {
                return end(if (scanned == 0) R.string.no_capture_long else R.string.test_unseen)
            }
            report()
            if (!Session.mayScan() || busy || outstanding || now - lastFrame <= 1000) {
                stalledSince = now
            } else if (now - stalledSince >= 4500) {
                // Rebind the same display instead of reusing the single-use consent token.
                if (!attach(size)) return
            }
            main.postDelayed(this, 500)
        }
    }

    private fun discard() {
        worker.removeCallbacks(analyze)
        pending?.close()
        pending = null
        pendingSource = null
    }

    private fun fail(error: Throwable) {
        Log.e("DiscClick", "Analysis failed", error)
        main.post { end(R.string.detection_error) }
    }

    private fun togglePauseIfRunning() {
        if (Session.current.phase == Phase.RUNNING) togglePause()
    }

    fun togglePause() {
        if (ended || display == null || testing) return
        flashUntil = 0L
        last = null
        val pause = Session.current.phase == Phase.RUNNING
        Session.transition(if (pause) Phase.PAUSED else Phase.RUNNING)
        TapService.current?.paused(pause)
        report()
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
        if (displayId == Display.DEFAULT_DISPLAY) syncSize()
    }

    fun end(error: Int? = null) {
        if (ended) return
        ended = true
        main.removeCallbacks(monitor)
        val count = Session.current.count
        val taps = if (count == 1) getString(R.string.one_tap) else getString(R.string.counter, count)
        Session.message.value = when {
            error != null -> getString(error)
            testing -> ""
            scanned == 0 -> getString(R.string.note_none)
            else -> getString(R.string.note_stopped, scanned, best, taps)
        }
        if (error != null && error != R.string.test_ok) {
            Toast.makeText(this, error, Toast.LENGTH_LONG).show()
        }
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
