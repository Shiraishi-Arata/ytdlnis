package com.deniscerri.ytdl.ui.player

import android.content.Context
import android.net.Uri
import android.os.Parcelable
import android.util.Base64
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.deniscerri.ytdl.database.enums.DownloadType
import com.deniscerri.ytdl.database.models.HistoryItem
import java.io.File
import kotlinx.parcelize.Parcelize

/**
 * One playable entry in the player queue. Kept independent from ExoPlayer so the queue can be
 * passed through intents and reconstructed from the MediaSession after the activity is recreated.
 */
@Parcelize
data class PlayerMedia(
    val title: String = "",
    val author: String = "",
    val type: String = PlayerActivity.TYPE_AUDIO,
    val url: String = "",
    val durationMs: Long = 0L,
    val mediaPath: String = "",
    val subtitlePaths: ArrayList<String> = arrayListOf(),
    val artwork: String = "",
    val sourceId: Long = -1L
) : Parcelable {

    val isAudio: Boolean get() = type == PlayerActivity.TYPE_AUDIO
    val stableKey: String get() = if (url.isNotBlank()) url else mediaPath

    fun mediaUri(context: Context): Uri = uriForPath(context, mediaPath)

    fun artworkUri(context: Context): Uri? = when {
        artwork.isBlank() -> null
        artwork.startsWith("http://") || artwork.startsWith("https://") || artwork.startsWith("content://") ->
            Uri.parse(artwork)
        else -> runCatching { uriForPath(context, artwork) }.getOrNull()
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun toMediaItem(context: Context): MediaItem {
        val subtitleConfigurations = subtitlePaths.mapIndexed { index, path ->
            val mime = when (File(path).extension.lowercase()) {
                "srt" -> "application/x-subrip"
                "vtt" -> "text/vtt"
                "ttml" -> "application/ttml+xml"
                "ass", "ssa" -> "text/x-ssa"
                else -> "text/vtt"
            }
            MediaItem.SubtitleConfiguration.Builder(uriForPath(context, path))
                .setMimeType(mime)
                .setLabel(File(path).name)
                .setSelectionFlags(if (index == 0) androidx.media3.common.C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }

        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(author)
            .setArtworkUri(artworkUri(context))
            .setDurationMs(durationMs)
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .build()

        return MediaItem.Builder()
            .setMediaId(encodeMediaId(this))
            .setUri(mediaUri(context))
            .setMediaMetadata(metadata)
            .setSubtitleConfigurations(subtitleConfigurations)
            .build()
    }

    companion object {
        private const val ID_PREFIX = "ytdlplayer1"

        fun encodeMediaId(media: PlayerMedia): String {
            val encodedUrl = Base64.encodeToString(
                media.url.toByteArray(Charsets.UTF_8),
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
            return listOf(ID_PREFIX, media.type, encodedUrl, media.sourceId.toString(), media.durationMs.toString())
                .joinToString("|")
        }

        fun fromMediaItem(item: MediaItem): PlayerMedia {
            val parts = item.mediaId.split("|", limit = 5)
            val type = if (parts.size >= 2 && parts[1] == PlayerActivity.TYPE_AUDIO) {
                PlayerActivity.TYPE_AUDIO
            } else {
                PlayerActivity.TYPE_VIDEO
            }
            val url = if (parts.size >= 3) {
                runCatching {
                    String(
                        Base64.decode(parts[2], Base64.URL_SAFE or Base64.NO_WRAP),
                        Charsets.UTF_8
                    )
                }.getOrDefault("")
            } else ""
            val sourceId = parts.getOrNull(3)?.toLongOrNull() ?: -1L
            val metaDuration = item.mediaMetadata.durationMs ?: 0L
            val duration = parts.getOrNull(4)?.toLongOrNull()?.takeIf { it > 0 } ?: metaDuration
            val subtitles = ArrayList<String>()
            item.localConfiguration?.subtitleConfigurations?.forEach { subtitles.add(it.uri.toString()) }
            return PlayerMedia(
                title = item.mediaMetadata.title?.toString().orEmpty(),
                author = item.mediaMetadata.artist?.toString().orEmpty(),
                type = type,
                url = url,
                durationMs = duration,
                mediaPath = item.localConfiguration?.uri?.toString().orEmpty(),
                subtitlePaths = subtitles,
                artwork = item.mediaMetadata.artworkUri?.toString().orEmpty(),
                sourceId = sourceId
            )
        }

        fun uriForPath(context: Context, path: String): Uri {
            if (path.startsWith("content://") || path.startsWith("http://") ||
                path.startsWith("https://") || path.startsWith("file://")
            ) {
                return Uri.parse(path)
            }
            val file = File(path)
            return runCatching {
                FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
            }.getOrElse { Uri.fromFile(file) }
        }
    }
}

object PlayerMediaFactory {
    private val SUBTITLE_EXTENSIONS = setOf("srt", "vtt", "ttml", "ass", "ssa")
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "avif", "heic")
    private val LYRICS_EXTENSIONS = setOf("lrc")
    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "avi", "mov", "flv", "3gp", "ts", "m4v", "ogv"
    )
    private val AUDIO_EXTENSIONS = setOf(
        "mp3", "m4a", "aac", "opus", "ogg", "oga", "flac", "wav", "wma", "mka", "alac"
    )

    private fun extensionOf(path: String): String {
        if (path.startsWith("content://")) return ""
        return path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
    }

    fun isSubtitle(path: String) = extensionOf(path) in SUBTITLE_EXTENSIONS
    fun isImage(path: String) = extensionOf(path) in IMAGE_EXTENSIONS
    fun isLyrics(path: String) = extensionOf(path) in LYRICS_EXTENSIONS

    private fun pathAvailable(path: String): Boolean {
        if (path.isBlank()) return false
        if (path.startsWith("content://")) return true
        return File(path).exists()
    }

    fun parseDurationMs(value: String): Long {
        if (value.isBlank()) return 0L
        val parts = value.trim().split(":").mapNotNull { it.trim().toDoubleOrNull() }
        if (parts.isEmpty()) return 0L
        return when (parts.size) {
            1 -> (parts[0] * 1000.0).toLong()
            2 -> ((parts[0] * 60.0) + parts[1]).toLong().coerceAtLeast(0L) * 1000L
            else -> ((parts[0] * 3600.0) + (parts[1] * 60.0) + parts[2]).toLong().coerceAtLeast(0L) * 1000L
        }
    }

    private fun pickMainPath(paths: List<String>, isAudio: Boolean): String? {
        val candidates = paths.filterNot { isSubtitle(it) || isImage(it) || isLyrics(it) }
        if (candidates.isEmpty()) return null
        val preferred = if (isAudio) AUDIO_EXTENSIONS else VIDEO_EXTENSIONS
        return candidates.firstOrNull { extensionOf(it) in preferred } ?: candidates.first()
    }

    private fun siblingSubtitles(mediaPath: String): List<String> {
        if (mediaPath.startsWith("content://")) return emptyList()
        val file = File(mediaPath)
        val parent = file.parentFile ?: return emptyList()
        val base = file.nameWithoutExtension
        if (!parent.exists()) return emptyList()
        return runCatching {
            parent.listFiles()?.filter { child ->
                child.isFile && isSubtitle(child.name) &&
                    (child.nameWithoutExtension == base ||
                        child.nameWithoutExtension.startsWith("$base.") ||
                        child.nameWithoutExtension.startsWith("${base}_") ||
                        child.nameWithoutExtension.startsWith("$base-"))
            }?.map { it.absolutePath }.orEmpty()
        }.getOrDefault(emptyList())
    }

    fun fromHistoryItem(item: HistoryItem): PlayerMedia? {
        if (item.type != DownloadType.audio && item.type != DownloadType.video) return null
        val allPaths = item.downloadPath.filter { it.isNotBlank() }
        val present = allPaths.filter { pathAvailable(it) }
        val paths = if (present.isNotEmpty()) present else allPaths
        val isAudio = item.type == DownloadType.audio
        val mediaPath = pickMainPath(paths, isAudio) ?: return null
        val subtitles = LinkedHashSet<String>()
        paths.filter { isSubtitle(it) }.forEach { subtitles.add(it) }
        siblingSubtitles(mediaPath).forEach { subtitles.add(it) }
        val artwork = paths.firstOrNull { isImage(it) }
            ?: item.thumb.takeIf { it.isNotBlank() && (it.startsWith("http") || pathAvailable(it)) }
            ?: ""
        val title = item.title.ifBlank {
            if (mediaPath.startsWith("content://")) "" else File(mediaPath).nameWithoutExtension
        }
        return PlayerMedia(
            title = title,
            author = item.author,
            type = if (isAudio) PlayerActivity.TYPE_AUDIO else PlayerActivity.TYPE_VIDEO,
            url = item.url,
            durationMs = parseDurationMs(item.duration),
            mediaPath = mediaPath,
            subtitlePaths = ArrayList(subtitles),
            artwork = artwork,
            sourceId = item.id
        )
    }

    fun fromLegacy(
        paths: List<String>,
        title: String,
        author: String,
        type: String,
        url: String,
        durationMs: Long,
        thumb: String = ""
    ): PlayerMedia? {
        val isAudio = type == PlayerActivity.TYPE_AUDIO
        val present = paths.filter { pathAvailable(it) }
        val usable = if (present.isNotEmpty()) present else paths
        val mediaPath = pickMainPath(usable, isAudio) ?: usable.firstOrNull() ?: return null
        val subtitles = LinkedHashSet<String>()
        usable.filter { isSubtitle(it) }.forEach { subtitles.add(it) }
        siblingSubtitles(mediaPath).forEach { subtitles.add(it) }
        val artwork = usable.firstOrNull { isImage(it) }
            ?: thumb.takeIf { it.isNotBlank() && (it.startsWith("http") || pathAvailable(it)) }
            ?: ""
        return PlayerMedia(
            title = title.ifBlank { if (mediaPath.startsWith("content://")) "" else File(mediaPath).nameWithoutExtension },
            author = author,
            type = if (isAudio) PlayerActivity.TYPE_AUDIO else PlayerActivity.TYPE_VIDEO,
            url = url,
            durationMs = durationMs,
            mediaPath = mediaPath,
            subtitlePaths = ArrayList(subtitles),
            artwork = artwork
        )
    }
}
