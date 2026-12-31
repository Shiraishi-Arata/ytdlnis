package com.deniscerri.ytdl.ui.player

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.Window
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.deniscerri.ytdl.R

/** Custom subtitle track chooser (Off / embedded / sidecar tracks). */
class PlayerTrackDialog(
    context: Context,
    private val options: List<Option>
) : Dialog(context) {

    data class Option(
        val label: String,
        val meta: String = "",
        val selected: Boolean,
        val onSelect: () -> Unit
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        super.onCreate(savedInstanceState)
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_player_tracks, null)
        setContentView(view)
        stylePlayerDialog(this)

        view.findViewById<ImageButton>(R.id.tracks_close).setOnClickListener { dismiss() }
        val container = view.findViewById<LinearLayout>(R.id.tracks_container)
        val inflater = LayoutInflater.from(context)
        options.forEach { option ->
            val row = inflater.inflate(R.layout.item_player_track, container, false)
            row.findViewById<TextView>(R.id.track_label).text = option.label
            val metaView = row.findViewById<TextView>(R.id.track_meta)
            if (option.meta.isBlank()) {
                metaView.visibility = View.GONE
            } else {
                metaView.visibility = View.VISIBLE
                metaView.text = option.meta
            }
            row.findViewById<ImageView>(R.id.track_check).visibility =
                if (option.selected) View.VISIBLE else View.GONE
            if (option.selected) {
                row.setBackgroundResource(R.drawable.bg_player_choice_selected)
            }
            row.setOnClickListener {
                dismiss()
                option.onSelect()
            }
            container.addView(row)
        }
        clampScrollHeight(view.findViewById<ScrollView>(R.id.tracks_scroll), 0.65f)
    }
}
