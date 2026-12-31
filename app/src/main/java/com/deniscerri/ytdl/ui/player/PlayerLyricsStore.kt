package com.deniscerri.ytdl.ui.player

import android.content.Context
import com.deniscerri.ytdl.database.models.LrcLine
import com.deniscerri.ytdl.database.models.Lyrics
import com.deniscerri.ytdl.util.extractors.lyrics.LyricsUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Shared lyrics lookup used by the player, the docked mini player and the floating lyrics card. */
object PlayerLyricsStore {
    private val cache = mutableMapOf<String, Result<Lyrics?>>()

    private fun key(title: String, author: String, durationMs: Long, url: String) =
        listOf(title.trim(), author.trim(), durationMs.toString(), url.trim()).joinToString("|")

    suspend fun load(
        context: Context,
        title: String,
        author: String,
        durationMs: Long,
        url: String,
        force: Boolean = false
    ): Lyrics? = withContext(Dispatchers.IO) {
        if (title.isBlank() && url.isBlank()) return@withContext null
        val appContext = context.applicationContext
        val cacheKey = key(title, author, durationMs, url)
        if (!force) {
            val cached = synchronized(cache) {
                if (cache.containsKey(cacheKey)) Pair(true, cache[cacheKey]) else Pair(false, null)
            }
            if (cached.first) return@withContext cached.second?.getOrNull()
        }
        val result = runCatching {
            val util = LyricsUtil(appContext)
            val match = util.forSong(title, author, durationMs, url)
            match.lyrics?.let { found -> if (found.loaded) found else util.load(found) }
        }
        synchronized(cache) { cache[cacheKey] = result }
        result.getOrNull()
    }

    fun activeLineIndex(lyrics: Lyrics?, positionMs: Long): Int {
        val lines = lyrics?.synced ?: return -1
        if (lines.isEmpty()) return -1
        var low = 0
        var high = lines.size - 1
        var index = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].timeMs <= positionMs) {
                index = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return index
    }

    fun activeLine(lyrics: Lyrics?, positionMs: Long): LrcLine? {
        val index = activeLineIndex(lyrics, positionMs)
        return if (index >= 0) lyrics?.synced?.getOrNull(index) else null
    }

    fun activeLineText(lyrics: Lyrics?, positionMs: Long): String? {
        val line = activeLine(lyrics, positionMs)?.text?.trim()
        if (!line.isNullOrBlank()) return line
        val plainLines = plainLines(lyrics)
        if (plainLines.isEmpty()) return null
        val duration = lyrics?.durationSec?.takeIf { it > 0 }?.toLong()?.times(1000)
        if (duration == null || duration <= 0) return plainLines.firstOrNull()
        val fraction = (positionMs.coerceAtLeast(0L).toFloat() / duration.toFloat()).coerceIn(0f, 0.999f)
        return plainLines[(fraction * plainLines.size).toInt().coerceIn(0, plainLines.size - 1)]
    }

    fun plainLines(lyrics: Lyrics?): List<String> =
        lyrics?.plain?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
}
