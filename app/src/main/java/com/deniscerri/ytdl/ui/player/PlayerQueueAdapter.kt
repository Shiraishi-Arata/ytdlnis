package com.deniscerri.ytdl.ui.player

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.deniscerri.ytdl.R
import com.squareup.picasso.Picasso

class PlayerQueueAdapter(
    private val onItemClick: (Int) -> Unit
) : RecyclerView.Adapter<PlayerQueueAdapter.Holder>() {

    private val items = mutableListOf<PlayerMedia>()
    private var currentIndex = -1
    private var playing = false
    private var dragEnabled = true

    class Holder(val root: View) : RecyclerView.ViewHolder(root) {
        val number: TextView = root.findViewById(R.id.queue_number)
        val equalizer: EqualizerBarsView = root.findViewById(R.id.queue_equalizer)
        val artwork: ImageView = root.findViewById(R.id.queue_art)
        val title: TextView = root.findViewById(R.id.queue_title)
        val author: TextView = root.findViewById(R.id.queue_author)
        val duration: TextView = root.findViewById(R.id.queue_duration)
        val drag: ImageView = root.findViewById(R.id.queue_drag)
    }

    @SuppressLint("NotifyDataSetChanged")
    fun submit(newItems: List<PlayerMedia>, current: Int, isPlaying: Boolean) {
        items.clear()
        items.addAll(newItems)
        currentIndex = current
        playing = isPlaying
        notifyDataSetChanged()
    }

    fun updateState(current: Int, isPlaying: Boolean) {
        val old = currentIndex
        if (old == current && playing == isPlaying) return
        currentIndex = current
        playing = isPlaying
        if (old in items.indices) notifyItemChanged(old, PAYLOAD_STATE)
        if (current in items.indices && current != old) notifyItemChanged(current, PAYLOAD_STATE)
    }

    fun moveItem(from: Int, to: Int): Boolean {
        if (from !in items.indices || to !in items.indices || from == to) return false
        val moved = items.removeAt(from)
        items.add(to, moved)
        currentIndex = when {
            currentIndex == from -> to
            from < currentIndex && to >= currentIndex -> currentIndex - 1
            from > currentIndex && to <= currentIndex -> currentIndex + 1
            else -> currentIndex
        }
        notifyItemMoved(from, to)
        return true
    }

    fun currentItems(): List<PlayerMedia> = items.toList()

    fun setDragEnabled(enabled: Boolean) {
        if (dragEnabled == enabled) return
        dragEnabled = enabled
        if (items.isNotEmpty()) notifyItemRangeChanged(0, items.size, PAYLOAD_STATE)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.player_queue_item, parent, false)
        return Holder(view).also { holder ->
            view.setOnClickListener {
                val position = holder.bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) onItemClick(position)
            }
        }
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items.getOrNull(position) ?: return
        bindStatic(holder, item, position)
        bindState(holder, position)
        if (dragEnabled) {
            holder.drag.visibility = View.VISIBLE
            holder.drag.setOnTouchListener { v, event ->
                if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
                    onStartDrag?.invoke(holder)
                }
                false
            }
        } else {
            holder.drag.visibility = View.INVISIBLE
        }
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it == PAYLOAD_STATE }) {
            bindState(holder, position)
            val item = items.getOrNull(position)
            if (item != null && dragEnabled) {
                holder.drag.setOnTouchListener { _, event ->
                    if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
                        onStartDrag?.invoke(holder)
                    }
                    false
                }
            }
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    private fun bindStatic(holder: Holder, item: PlayerMedia, position: Int) {
        holder.number.text = (position + 1).toString()
        holder.title.text = item.title.ifBlank { item.author.ifBlank { item.mediaPath.substringAfterLast('/') } }
        holder.author.text = item.author.ifBlank { if (item.isAudio) "Audio" else "Video" }
        val duration = item.durationMs
        holder.duration.text = if (duration > 0) formatPlayerTime(duration) else ""
        val artworkUri = item.artworkUri(holder.root.context)
        holder.artwork.setImageDrawable(null)
        if (artworkUri != null) {
            Picasso.get()
                .load(artworkUri)
                .noFade()
                .error(ColorDrawable(Color.TRANSPARENT))
                .into(holder.artwork)
        }
    }

    private fun bindState(holder: Holder, position: Int) {
        val active = position == currentIndex
        holder.root.setBackgroundResource(
            if (active) R.drawable.bg_player_queue_item_active else R.drawable.bg_player_track_row
        )
        holder.root.alpha = if (active) 1f else 0.86f
        holder.title.setTextColor(
            if (active) holder.root.context.getColor(R.color.player_accent)
            else holder.root.context.getColor(R.color.player_text)
        )
        holder.number.visibility = if (active) View.GONE else View.VISIBLE
        holder.equalizer.visibility = if (active) View.VISIBLE else View.GONE
        holder.equalizer.setPlaying(active && playing)
    }

    override fun getItemCount(): Int = items.size

    var onStartDrag: ((RecyclerView.ViewHolder) -> Unit)? = null

    companion object {
        private const val PAYLOAD_STATE = "state"
    }
}
