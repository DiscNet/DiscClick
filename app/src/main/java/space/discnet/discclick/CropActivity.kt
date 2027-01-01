package space.discnet.discclick

import android.graphics.RectF
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import space.discnet.discclick.databinding.ActivityCropBinding

class CropActivity : ComponentActivity() {
    private lateinit var ui: ActivityCropBinding

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = ActivityCropBinding.inflate(layoutInflater)
        installContent(ui.root)
        val source = intent.data ?: return finish()
        val store = Reference(this)
        ui.back.setOnClickListener { finish() }
        ui.reset.setOnClickListener { ui.crop.reset() }
        ui.crop.onCrop = { rect ->
            ui.dimensions.text = getString(R.string.density, rect.width(), rect.height())
        }
        lifecycleScope.launch {
            try {
                ui.crop.bitmap = withContext(Dispatchers.IO) { store.open(source) }
                savedInstanceState?.getParcelable<RectF>("selection")?.let(ui.crop::select)
                busy(false)
            } catch (error: Exception) {
                if (!isFinishing && !isDestroyed) message(R.string.picture_error)
                finish()
            }
        }
        ui.save.setOnClickListener {
            val image = ui.crop.crop() ?: return@setOnClickListener message(R.string.crop_error)
            busy(true)
            lifecycleScope.launch {
                try {
                    if (!withContext(Dispatchers.Default) { store.hasContrast(image) }) {
                        message(R.string.crop_error)
                        busy(false)
                        return@launch
                    }
                    withContext(Dispatchers.IO) { store.save(image) }
                    setResult(RESULT_OK)
                    finish()
                } catch (error: Exception) {
                    message(R.string.save_error)
                    busy(false)
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelable("selection", ui.crop.selection())
    }

    private fun busy(value: Boolean) {
        ui.loading.isVisible = value
        ui.save.isEnabled = !value
        ui.crop.isEnabled = !value
        ui.reset.isEnabled = !value
    }

    private fun message(id: Int) = Toast.makeText(this, id, Toast.LENGTH_LONG).show()
}
