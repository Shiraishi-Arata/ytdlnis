package com.deniscerri.ytdl.ui.player

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.Window
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.deniscerri.ytdl.R
import java.util.Locale

/** Custom glassy playback settings sheet (speed, volume, aspect, audio-only, sleep timer). */
class PlayerOptionsDialog(
    context: Context,
    private val state: State,
    private val onSpeedChanged: (Float) -> Unit,
    private val onVolumeChanged: (Float) -> Unit,
    private val onToggleMute: () -> Unit,
    private val onAspectChanged: (Int) -> Unit,
    private val onAudioOnlyChanged: (Boolean) -> Unit,
    private val onSleepTimerChanged: (Int) -> Unit
) : Dialog(context) {

    data class State(
        val speed: Float,
        val volume: Float,
        val muted: Boolean,
        val aspect: Int,
        val isVideo: Boolean,
        val audioOnly: Boolean,
        val sleepMinutes: Int
    )

    private var speed = state.speed
    private var volume = state.volume
    private var muted = state.muted
    private var aspect = state.aspect
    private var audioOnly = state.audioOnly
    private var sleepMinutes = state.sleepMinutes

    private lateinit var speedValue: TextView
    private lateinit var volumeValue: TextView
    private lateinit var muteToggle: TextView
    private lateinit var sleepValue: TextView
    private lateinit var audioOnlyToggle: TextView
    private lateinit var optionsScroll: ScrollView
    private lateinit var speedPresets: LinearLayout
    private lateinit var aspectPresets: LinearLayout
    private lateinit var sleepPresets: LinearLayout

    private val speedPresetValues = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    private val sleepPresetValues = listOf(0, 5, 10, 15, 30, 45, 60)

    override fun onCreate(savedInstanceState: Bundle?) {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        super.onCreate(savedInstanceState)
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_player_options, null)
        setContentView(view)
        stylePlayerDialog(this)

        speedValue = view.findViewById(R.id.options_speed_value)
        volumeValue = view.findViewById(R.id.options_volume_value)
        muteToggle = view.findViewById(R.id.options_mute_toggle)
        sleepValue = view.findViewById(R.id.options_sleep_value)
        audioOnlyToggle = view.findViewById(R.id.options_audio_only_toggle)
        optionsScroll = view.findViewById(R.id.options_scroll)
        speedPresets = view.findViewById(R.id.options_speed_presets)
        aspectPresets = view.findViewById(R.id.options_aspect_presets)
        sleepPresets = view.findViewById(R.id.options_sleep_presets)

        val speedSlider = view.findViewById<AuroraSliderView>(R.id.options_speed_slider)
        val volumeSlider = view.findViewById<AuroraSliderView>(R.id.options_volume_slider)

        speedSlider.minValue = 0.5f
        speedSlider.maxValue = 2f
        speedSlider.step = 0.05f
        speedSlider.value = speed
        speedSlider.onValueChanged = { value, _ ->
            speed = value
            onSpeedChanged(value)
            updateSpeedUi()
        }

        volumeSlider.minValue = 0f
        volumeSlider.maxValue = 1f
        volumeSlider.step = 0.01f
        volumeSlider.value = volume
        volumeSlider.onValueChanged = { value, _ ->
            volume = value
            muted = value <= 0.001f
            onVolumeChanged(value)
            updateVolumeUi()
        }

        muteToggle.setOnClickListener {
            muted = !muted
            onToggleMute()
            updateVolumeUi()
        }

        view.findViewById<ImageButton>(R.id.options_close).setOnClickListener { dismiss() }
        view.findViewById<TextView>(R.id.options_done).setOnClickListener { dismiss() }

        val aspectSection = view.findViewById<View>(R.id.options_aspect_section)
        val audioSection = view.findViewById<View>(R.id.options_audio_section)
        aspectSection.visibility = if (state.isVideo) View.VISIBLE else View.GONE
        audioSection.visibility = if (state.isVideo) View.VISIBLE else View.GONE

        audioOnlyToggle.setOnClickListener {
            audioOnly = !audioOnly
            onAudioOnlyChanged(audioOnly)
            updateAudioOnlyUi()
        }

        updateSpeedUi()
        updateVolumeUi()
        updateAspectUi()
        updateAudioOnlyUi()
        updateSleepUi()
        clampScrollHeight(optionsScroll, 0.7f)
    }

    private fun updateSpeedUi() {
        speedValue.text = String.format(Locale.US, "%.2fx", speed)
        renderPills(speedPresets, speedPresetValues.map { String.format(Locale.US, "%.2gx", it) }, speedPresetValues.indexOfFirst { kotlin.math.abs(it - speed) < 0.025f }) { index ->
            speed = speedPresetValues[index]
            onSpeedChanged(speed)
            speedSliderSync(speed)
            updateSpeedUi()
        }
    }

    private fun speedSliderSync(value: Float) {
        findViewById<AuroraSliderView?>(R.id.options_speed_slider)?.let { slider ->
            if (kotlin.math.abs(slider.value - value) > 0.001f) slider.value = value
        }
    }

    private fun updateVolumeUi() {
        val percent = (volume * 100f).toInt().coerceIn(0, 100)
        volumeValue.text = context.getString(R.string.player_volume_percent, percent)
        muteToggle.text = context.getString(if (muted) R.string.player_muted else R.string.player_mute)
        muteToggle.setBackgroundResource(if (muted) R.drawable.bg_player_chip_selected else R.drawable.bg_player_chip)
        muteToggle.setTextColor(context.getColor(if (muted) R.color.player_text else R.color.player_text_secondary))
    }

    private fun updateAspectUi() {
        val labels = listOf(
            context.getString(R.string.player_aspect_fit),
            context.getString(R.string.player_aspect_fill),
            context.getString(R.string.player_aspect_zoom)
        )
        renderPills(aspectPresets, labels, aspect) { index ->
            aspect = index
            onAspectChanged(index)
            updateAspectUi()
        }
    }

    private fun updateAudioOnlyUi() {
        val on = audioOnly
        audioOnlyToggle.text = context.getString(if (on) R.string.player_on else R.string.player_off)
        audioOnlyToggle.setBackgroundResource(if (on) R.drawable.bg_player_chip_selected else R.drawable.bg_player_chip)
        audioOnlyToggle.setTextColor(context.getColor(if (on) R.color.player_text else R.color.player_text_secondary))
    }

    private fun updateSleepUi() {
        sleepValue.text = if (sleepMinutes <= 0) context.getString(R.string.player_sleep_off)
        else context.getString(R.string.player_sleep_minutes, sleepMinutes)
        val labels = sleepPresetValues.map { minutes ->
            if (minutes == 0) context.getString(R.string.player_sleep_off)
            else context.getString(R.string.player_sleep_minutes, minutes)
        }
        renderPills(sleepPresets, labels, sleepPresetValues.indexOf(sleepMinutes)) { index ->
            sleepMinutes = sleepPresetValues[index]
            onSleepTimerChanged(sleepMinutes)
            updateSleepUi()
        }
    }
}
