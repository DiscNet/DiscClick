package space.discnet.discclick

import android.content.Context
import android.os.SystemClock
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class Options(context: Context) {
    private val prefs = context.getSharedPreferences("preferences", Context.MODE_PRIVATE)
    var threshold: Int
        get() = prefs.getInt("threshold", 90)
        set(value) = prefs.edit { putInt("threshold", value.coerceIn(70, 99)) }
    var repeat: Boolean
        get() = prefs.getBoolean("repeat", false)
        set(value) = prefs.edit { putBoolean("repeat", value) }
    var interval: Int
        get() = prefs.getInt("interval", 1000)
        set(value) = prefs.edit { putInt("interval", value.coerceIn(500, 5000)) }
    var informed: Boolean
        get() = prefs.getBoolean("informed", false)
        set(value) = prefs.edit { putBoolean("informed", value) }
}

enum class Phase { IDLE, STARTING, RUNNING, PAUSED }
data class Status(val phase: Phase = Phase.IDLE, val count: Int = 0, val connected: Boolean = false) {
    val active get() = phase != Phase.IDLE
}

/** UI and services share one process. All transitions happen on the main thread. */
object Session {
    var check = java.lang.ref.WeakReference<TapCheck>(null)
    @Volatile var testing = false
    val message = MutableStateFlow("")
    private val mutable = MutableStateFlow(Status())
    val state = mutable.asStateFlow()
    val current get() = state.value
    fun connect(ready: Boolean) = mutable.update { it.copy(connected = ready) }
    fun counted() = mutable.update { it.copy(count = it.count + 1) }
    fun clearResult() {
        if (current.active) return
        mutable.update { it.copy(count = 0) }
        message.value = ""
    }

    @Volatile var generation = 0L
        private set
    @Volatile var visible = false
        private set
    @Volatile var blocked = false
        private set
    @Volatile var notBefore = 0L
        private set

    fun transition(phase: Phase) {
        generation++
        mutable.update { it.copy(phase = phase, count = if (phase == Phase.STARTING) 0 else it.count) }
        if (phase == Phase.RUNNING) waitForScreen(500)
        if (phase == Phase.IDLE) {
            blocked = false
            testing = false
            check.clear()
        }
    }

    fun foreground(inApp: Boolean) {
        visible = inApp
        generation++
        if (!inApp) waitForScreen(650)
    }

    fun block(value: Boolean) {
        if (blocked != value) {
            blocked = value
            generation++
            if (!value) waitForScreen(300)
        }
    }

    fun waitForScreen(ms: Long) {
        notBefore = maxOf(notBefore, SystemClock.uptimeMillis() + ms)
    }

    fun mayScan() = current.phase == Phase.RUNNING && current.connected && !blocked && (visible == testing)
}
