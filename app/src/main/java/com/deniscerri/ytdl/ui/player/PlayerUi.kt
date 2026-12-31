package com.deniscerri.ytdl.ui.player

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.deniscerri.ytdl.R

internal fun playerDp(context: Context, value: Int): Int =
    (value * context.resources.displayMetrics.density).toInt()

internal fun stylePlayerDialog(dialog: Dialog, horizontalMarginDp: Int = 10, bottomMarginDp: Int = 12) {
    val window = dialog.window ?: return
    window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    window.setGravity(Gravity.BOTTOM)
    window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    window.setDimAmount(0.68f)
    window.attributes = window.attributes.apply {
        windowAnimations = R.style.PlayerSheetAnimation
    }
    val horizontal = playerDp(dialog.context, horizontalMarginDp)
    val bottom = playerDp(dialog.context, bottomMarginDp)
    window.decorView.setPadding(horizontal, 0, horizontal, bottom)
}

internal fun stylePlayerPanelDialog(dialog: Dialog) {
    val window = dialog.window ?: return
    window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    window.setDimAmount(0.6f)
    window.attributes = window.attributes.apply {
        windowAnimations = R.style.PlayerPanelAnimation
    }
}

internal fun makePill(context: Context, text: String, selected: Boolean): TextView =
    TextView(context).apply {
        this.text = text
        textSize = 12f
        gravity = Gravity.CENTER
        setTextColor(context.getColor(if (selected) R.color.player_text else R.color.player_text_secondary))
        setBackgroundResource(if (selected) R.drawable.bg_player_chip_selected else R.drawable.bg_player_chip)
        setPadding(playerDp(context, 12), playerDp(context, 8), playerDp(context, 12), playerDp(context, 8))
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        isClickable = true
        isFocusable = true
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = playerDp(context, 5) }
    }

internal fun renderPills(
    container: LinearLayout,
    labels: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit
) {
    container.removeAllViews()
    labels.forEachIndexed { index, label ->
        val pill = makePill(container.context, label, index == selectedIndex)
        pill.setOnClickListener { onSelected(index) }
        container.addView(pill)
    }
}

internal fun clampScrollHeight(scrollView: ScrollView, maxScreenFraction: Float = 0.68f) {
    scrollView.post {
        val maxHeight = (scrollView.resources.displayMetrics.heightPixels * maxScreenFraction).toInt()
        if (scrollView.height > maxHeight && maxHeight > 0) {
            val params = scrollView.layoutParams
            params.height = maxHeight
            scrollView.layoutParams = params
        }
    }
}
