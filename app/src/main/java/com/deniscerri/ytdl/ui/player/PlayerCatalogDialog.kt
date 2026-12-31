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

/** The menu opened by the three-dot / hamburger button: a catalog of everything the player can do. */
class PlayerCatalogDialog(
    context: Context,
    private val subtitle: String,
    private val actions: List<Action>
) : Dialog(context) {

    data class Action(
        val iconRes: Int,
        val title: String,
        val value: String = "",
        val onClick: () -> Unit
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        super.onCreate(savedInstanceState)
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_player_catalog, null)
        setContentView(view)
        stylePlayerDialog(this)

        view.findViewById<TextView>(R.id.catalog_subtitle).text = subtitle
        view.findViewById<ImageButton>(R.id.catalog_close).setOnClickListener { dismiss() }

        val container = view.findViewById<LinearLayout>(R.id.catalog_rows)
        val inflater = LayoutInflater.from(context)
        actions.forEach { action ->
            val row = inflater.inflate(R.layout.item_player_catalog, container, false)
            row.findViewById<ImageView>(R.id.catalog_icon).setImageResource(action.iconRes)
            row.findViewById<TextView>(R.id.catalog_row_title).text = action.title
            val valueView = row.findViewById<TextView>(R.id.catalog_row_value)
            if (action.value.isBlank()) {
                valueView.visibility = View.GONE
            } else {
                valueView.visibility = View.VISIBLE
                valueView.text = action.value
            }
            row.setOnClickListener {
                dismiss()
                action.onClick()
            }
            container.addView(row)
        }
        clampScrollHeight(view.findViewById<ScrollView>(R.id.catalog_scroll), 0.7f)
    }
}
