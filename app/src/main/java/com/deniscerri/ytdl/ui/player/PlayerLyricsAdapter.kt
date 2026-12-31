package com.deniscerri.ytdl.ui.player

import android.annotation.SuppressLint
import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.deniscerri.ytdl.R
import com.deniscerri.ytdl.database.models.LrcLine

/** Synced / plain lyrics list with word-level progress and smooth active-line styling. */
class PlayerLyricsAdapter(
    private val onLineClick: (Int) -> Unit
) : RecyclerView.Adapter<PlayerLyricsAdapter.Holder>() {

    private var lines: List<LrcLine> = emptyList()
    private var synced = false
    var current: Int = -1
        private set
    private var sungWords = 0

    class Holder(val text: TextView) : RecyclerView.ViewHolder(text)

    @SuppressLint("NotifyDataSetChanged")
    fun submit(newLines: List<LrcLine>, isSynced: Boolean) {
        lines = newLines
        synced = isSynced
        current = -1
        sungWords = 0
        notifyDataSetChanged()
    }

    fun setCurrent(index: Int, sung: Int = 0) {
        if (index == current && sung == sungWords) return
        val old = current
        current = index
        sungWords = sung
        if (old >= 0 && old < lines.size) notifyItemChanged(old, PAYLOAD_STYLE)
        if (index >= 0 && index < lines.size) notifyItemChanged(index, PAYLOAD_STYLE)
    }

    fun setSungWords(sung: Int) {
        if (sung == sungWords || current < 0 || current >= lines.size) return
        if (lines[current].words.isEmpty()) return
        sungWords = sung
        notifyItemChanged(current, PAYLOAD_WORDS)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val tv = LayoutInflater.from(parent.context)
            .inflate(R.layout.player_lyrics_line, parent, false) as TextView
        return Holder(tv).also { holder ->
            tv.setOnClickListener {
                val position = holder.bindingAdapterPosition
                if (synced && position != RecyclerView.NO_POSITION) onLineClick(position)
            }
        }
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        bind(holder.text, position, animate = false)
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty()) {
            if (payloads.all { it == PAYLOAD_STYLE }) {
                bind(holder.text, position, animate = true)
            } else {
                bind(holder.text, position, animate = false)
            }
        } else {
            bind(holder.text, position, animate = false)
        }
    }

    private fun bind(tv: TextView, position: Int, animate: Boolean) {
        val line = lines.getOrNull(position) ?: return
        val active = !synced || position == current

        if (position == current && line.words.isNotEmpty()) {
            val builder = SpannableStringBuilder()
            line.words.forEachIndexed { index, word ->
                val start = builder.length
                builder.append(word.text)
                if (index >= sungWords) {
                    builder.setSpan(
                        ForegroundColorSpan(Color.argb(100, 255, 255, 255)),
                        start,
                        builder.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                } else {
                    builder.setSpan(
                        ForegroundColorSpan(Color.parseColor("#7CE7D0")),
                        start,
                        builder.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
            }
            tv.text = builder
        } else {
            tv.text = line.text.ifBlank { "♪" }
            tv.setTextColor(Color.WHITE)
        }

        val targetAlpha = when {
            !synced -> 0.94f
            active -> 1f
            position < current -> 0.32f
            else -> 0.46f
        }
        val targetScale = if (synced && active) 1.05f else 1f
        tv.animate().cancel()
        if (animate) {
            tv.animate().alpha(targetAlpha).scaleX(targetScale).scaleY(targetScale)
                .setDuration(220).start()
        } else {
            tv.alpha = targetAlpha
            tv.scaleX = targetScale
            tv.scaleY = targetScale
        }
    }

    override fun getItemCount(): Int = lines.size

    companion object {
        private const val PAYLOAD_STYLE = "style"
        private const val PAYLOAD_WORDS = "words"
    }
}
