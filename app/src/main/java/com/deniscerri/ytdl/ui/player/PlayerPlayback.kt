package com.deniscerri.ytdl.ui.player

import androidx.media3.common.Player

/**
 * Manual next/previous always cycles through the listed queue (wrapping around), while automatic
 * advancement at the end of a track still follows [Player.REPEAT_MODE_OFF], ALL, ONE and shuffle.
 */
fun Player.seekAdjacent(forward: Boolean) {
    val count = mediaItemCount
    if (count <= 0) return
    if (count == 1) {
        seekTo(currentMediaItemIndex.coerceAtLeast(0), 0L)
        return
    }
    val current = currentMediaItemIndex.coerceIn(0, count - 1)
    val target = if (shuffleModeEnabled) {
        var next = current
        while (next == current) next = (0 until count).random()
        next
    } else if (forward) {
        (current + 1) % count
    } else {
        (current - 1 + count) % count
    }
    seekTo(target, 0L)
}
