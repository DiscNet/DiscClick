package space.discnet.discclick

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import space.discnet.discclick.databinding.ActivityMainBinding

fun ComponentActivity.installContent(view: View) {
    WindowCompat.setDecorFitsSystemWindows(window, false)
    setContentView(view)
    ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
        val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val margin = maxOf(0, (v.resources.displayMetrics.widthPixels - safe.left - safe.right - dp(580)) / 2)
        v.setPadding(safe.left + margin, safe.top, safe.right + margin, safe.bottom)
        insets
    }
}

class MainActivity : ComponentActivity() {
    private lateinit var ui: ActivityMainBinding
    private val options by lazy { Options(this) }
    private val reference by lazy { Reference(this) }
    private var startingHere = false

    private val crop = registerForActivityResult(StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) loadReference()
    }
    private val pick = registerForActivityResult(OpenDocument()) { uri ->
        if (uri != null && !Session.current.active) {
            crop.launch(Intent(this, CropActivity::class.java).setData(uri))
        }
    }
    private val notification = registerForActivityResult(RequestPermission()) { requestProjection() }
    private val projection = registerForActivityResult(StartActivityForResult()) { result ->
        val token = result.data
        if (result.resultCode == RESULT_OK && token != null && !Session.current.active) {
            if (!Session.current.connected) {
                toast(R.string.access_error)
            } else {
                startingHere = true
                Session.transition(Phase.STARTING)
                try {
                    startForegroundService(Intent(this, CaptureService::class.java)
                        .putExtra(CaptureService.CONSENT, token))
                } catch (_: RuntimeException) {
                    Session.transition(Phase.IDLE)
                    startingHere = false
                    toast(R.string.capture_error)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = ActivityMainBinding.inflate(layoutInflater)
        installContent(ui.root)
        ui.choose.clipToOutline = true
        ui.access.clipToOutline = true
        ui.help.setOnClickListener {
            AlertDialog.Builder(this).setTitle(R.string.help).setMessage(R.string.usage)
                .setPositiveButton(R.string.ok, null).show()
        }
        ui.choose.setOnClickListener { choose() }
        ui.remove.setOnClickListener {
            reference.delete()
            ui.target.bitmap = null
            render(Session.current)
        }
        ui.access.setOnClickListener { explainAccess() }
        ui.start.setOnClickListener {
            when {
                Session.current.active -> {
                    startingHere = false
                    val service = CaptureService.current
                    if (service != null) service.end() else {
                        val stop = Intent(this, CaptureService::class.java)
                        stopService(stop)
                        Session.transition(Phase.IDLE)
                    }
                }
                ui.target.bitmap == null -> choose()
                !Session.current.connected -> explainAccess()
                !options.informed -> AlertDialog.Builder(this).setTitle(R.string.consent)
                    .setMessage(R.string.capture_note)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.proceed) { _, _ ->
                        options.informed = true
                        begin()
                    }.show()
                else -> begin()
            }
        }
        ui.threshold.listen(options.threshold - 70) { value, fromUser ->
            if (fromUser) options.threshold = 70 + value
            ui.score.text = getString(R.string.percent, 70 + value)
            ViewCompat.setStateDescription(ui.threshold, ui.score.text)
        }
        ui.interval.listen((options.interval - 500)/100) { value, fromUser ->
            if (fromUser) options.interval = 500 + value * 100
            ui.time.text = getString(R.string.seconds, (500 + value * 100) / 1000.0)
            ViewCompat.setStateDescription(ui.interval, ui.time.text)
        }
        ui.repeatToggle.isChecked = options.repeat
        ui.repeatRow.setOnClickListener { ui.repeatToggle.toggle() }
        ui.repeatToggle.setOnCheckedChangeListener { _, enabled ->
            options.repeat = enabled
            repeatHint()
        }
        repeatHint()
        loadReference()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                Session.state.collect { status ->
                    render(status)
                    if (startingHere && status.phase == Phase.RUNNING) {
                        startingHere = false
                        moveTaskToBack(true)
                    }
                    if (!status.active) startingHere = false
                }
            }
        }
    }

    private fun loadReference() {
        lifecycleScope.launch {
            ui.target.bitmap = withContext(Dispatchers.IO) { runCatching { reference.read() }.getOrNull() }
            render(Session.current)
        }
    }

    private fun repeatHint() {
        ui.delay.isVisible = options.repeat
        ui.repeatHint.setText(if (options.repeat) R.string.continuous else R.string.once)
        ViewCompat.setStateDescription(ui.repeatRow, ui.repeatHint.text)
    }

    private fun choose() {
        runCatching { pick.launch(arrayOf("image/*")) }.onFailure { toast(R.string.picture_error) }
    }

    private fun explainAccess() {
        AlertDialog.Builder(this).setTitle(R.string.access).setMessage(R.string.access_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.access) { _, _ ->
                runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    .onFailure { toast(R.string.access_error) }
            }.show()
    }

    private fun begin() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED) notification.launch(Manifest.permission.POST_NOTIFICATIONS)
        else requestProjection()
    }

    private fun requestProjection() {
        try {
            val manager = getSystemService(MediaProjectionManager::class.java)
            val intent = if (Build.VERSION.SDK_INT >= 34)
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            else manager.createScreenCaptureIntent()
            projection.launch(intent)
        } catch (_: RuntimeException) {
            toast(R.string.capture_error)
        }
    }

    private fun render(status: Status) {
        val image = ui.target.bitmap
        val active = status.active
        ui.state.setText(when (status.phase) {
            Phase.RUNNING -> R.string.running
            Phase.PAUSED -> R.string.paused
            Phase.STARTING -> R.string.starting
            Phase.IDLE -> R.string.idle
        })
        val tint = getColor(if (active) R.color.blue else R.color.subtext)
        ui.state.setTextColor(tint)
        val light = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(tint)
            setSize(dp(7), dp(7))
        }
        ui.state.setCompoundDrawablesRelativeWithIntrinsicBounds(light, null, null, null)
        ui.start.setText(if (active) R.string.stop else R.string.start)
        ui.start.backgroundTintList = android.content.res.ColorStateList.valueOf(
            if (active) 0xFFAD393F.toInt() else getColor(R.color.primary)
        )
        ui.empty.isVisible = image == null
        ui.info.isVisible = image != null
        if (image != null) ui.size.text = getString(R.string.density, image.width, image.height)
        ui.remove.isVisible = image != null && !active
        ui.change.isVisible = !active
        ui.accessState.setText(if (status.connected) R.string.enabled else R.string.enable)
        ui.permission.setText(if (status.connected) R.string.access_on else R.string.access_hint)
        ui.sessionNote.isVisible = active || status.count > 0
        val countLabel = if (status.count == 1) getString(R.string.one_tap) else getString(R.string.counter, status.count)
        ui.sessionNote.text = when (status.phase) {
            Phase.RUNNING -> countLabel + "  ·  " + getString(R.string.in_app)
            Phase.STARTING -> getString(R.string.starting)
            else -> countLabel
        }
        listOf(ui.choose, ui.threshold, ui.interval, ui.repeatRow, ui.repeatToggle, ui.access)
            .forEach { it.isEnabled = !active }
    }

    override fun onStart() {
        Session.foreground(true)
        super.onStart()
    }

    override fun onStop() {
        super.onStop()
        Session.foreground(false)
    }

    private fun SeekBar.listen(initial: Int, action: (Int, Boolean) -> Unit) {
        progress = initial
        action(progress, false)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) = action(value, fromUser)
            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onStopTrackingTouch(bar: SeekBar) {}
        })
    }

    private fun toast(id: Int) = Toast.makeText(this, id, Toast.LENGTH_LONG).show()
}
