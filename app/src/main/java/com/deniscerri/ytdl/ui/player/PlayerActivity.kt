package com.deniscerri.ytdl.ui.player

import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.text.Cue
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.deniscerri.ytdl.R
import com.deniscerri.ytdl.util.VideoPlayerUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

private data class SubtitleCue(val startMs: Long, val endMs: Long, val text: String)

class PlayerActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_PATHS = "paths"
        const val EXTRA_TITLE = "title"
        const val EXTRA_AUTHOR = "author"
        const val EXTRA_TYPE = "type"
        const val EXTRA_URL = "url"
        const val EXTRA_DURATION_MS = "duration_ms"
        const val TYPE_AUDIO = "audio"
        const val TYPE_VIDEO = "video"
    }

    private lateinit var player: ExoPlayer
    private lateinit var playerView: PlayerView
    private lateinit var subtitleView: SubtitleView
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val paths = ArrayList<String>()
    private val subtitleFiles = ArrayList<String>()
    private val subtitleCues = mutableListOf<SubtitleCue>()
    private var mainPath: String? = null
    private var isAudio = false
    private var title = ""
    private var author = ""
    private var url = ""
    private var durationMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)

        paths.addAll(intent.getStringArrayListExtra(EXTRA_PATHS) ?: emptyList())
        title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        author = intent.getStringExtra(EXTRA_AUTHOR).orEmpty()
        url = intent.getStringExtra(EXTRA_URL).orEmpty()
        durationMs = intent.getLongExtra(EXTRA_DURATION_MS, 0L)
        isAudio = intent.getStringExtra(EXTRA_TYPE) == TYPE_AUDIO

        findViewById<TextView>(R.id.player_title).text = title
        subtitleFiles.addAll(paths.filter { isSubtitle(it) })
        mainPath = paths.firstOrNull { !isSubtitle(it) } ?: paths.firstOrNull()

        if (mainPath == null) {
            Toast.makeText(this, R.string.no_media_file, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        player = VideoPlayerUtil.buildPlayer(this)
        playerView = findViewById(R.id.player_view)
        subtitleView = findViewById(R.id.subtitle_view)
        playerView.player = player
        player.setMediaSource(
            DefaultMediaSourceFactory(this)
                .createMediaSource(MediaItem.fromUri(uriFor(mainPath!!)))
        )
        player.prepare()

        findViewById<Button>(R.id.back_button).setOnClickListener { finish() }
        findViewById<Button>(R.id.subtitles_button).setOnClickListener { showSubtitleDialog() }

        val lyricsButton = findViewById<Button>(R.id.lyrics_button)
        lyricsButton.visibility = if (isAudio) View.VISIBLE else View.GONE
        lyricsButton.setOnClickListener { showLyrics() }

        scope.launch {
            while (isActive) {
                updateSubtitle(player.currentPosition)
                delay(200)
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { player.release() }
        super.onDestroy()
    }

    private fun uriFor(path: String): Uri =
        if (path.startsWith("content://")) Uri.parse(path)
        else FileProvider.getUriForFile(this, packageName + ".fileprovider", File(path))

    private fun isSubtitle(path: String): Boolean {
        val extension = path.substringAfterLast('.', "").lowercase()
        return extension in setOf("vtt", "srt", "ttml", "ass", "ssa")
    }

    private fun showSubtitleDialog() {
        if (subtitleFiles.isEmpty()) {
            Toast.makeText(this, R.string.no_subtitles, Toast.LENGTH_SHORT).show()
            return
        }
        val names = subtitleFiles.map { File(it).name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.subtitles)
            .setItems(names) { _, which -> loadSubtitle(subtitleFiles[which]) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun loadSubtitle(path: String) {
        subtitleCues.clear()
        subtitleCues.addAll(runCatching { parseSubtitles(File(path).readText()) }.getOrElse { emptyList() })
        if (subtitleCues.isEmpty()) {
            Toast.makeText(this, R.string.invalid_subtitle, Toast.LENGTH_SHORT).show()
            subtitleView.setCues(emptyList())
            return
        }
        updateSubtitle(player.currentPosition)
    }

    private fun updateSubtitle(positionMs: Long) {
        if (subtitleCues.isEmpty()) {
            subtitleView.setCues(emptyList())
            return
        }
        val cue = subtitleCues.firstOrNull { positionMs >= it.startMs && positionMs < it.endMs }
        subtitleView.setCues(cue?.let { listOf(Cue.Builder().setText(it.text).build()) } ?: emptyList())
    }

    private fun showLyrics() {
        LyricsDialog.show(this, title, author, durationMs, url)
    }

    private fun parseSubtitles(source: String): List<SubtitleCue> {
        val lines = source.replace("\r\n", "\n").replace('\r', '\n').lines()
        val cues = mutableListOf<SubtitleCue>()
        var index = 0
        while (index < lines.size) {
            val line = lines[index].trim()
            if (!line.contains("-->")) {
                index++
                continue
            }
            val parts = line.split("-->", limit = 2)
            val start = parseTime(parts[0].trim())
            val end = parseTime(parts[1].trim().substringBefore(' '))
            if (start == null || end == null || end <= start) {
                index++
                continue
            }
            val text = StringBuilder()
            index++
            while (index < lines.size && lines[index].trim().isNotEmpty()) {
                text.append(lines[index].trim()).append('\n')
                index++
            }
            val clean = text.toString().trim().replace(Regex("<[^>]+>"), "")
            if (clean.isNotBlank()) cues.add(SubtitleCue(start, end, clean))
        }
        return cues
    }

    private fun parseTime(value: String): Long? {
        val parts = value.trim().replace(',', '.').split(':')
        if (parts.size !in 2..3) return null
        return runCatching {
            val seconds = parts.last().toDouble().toLong()
            if (parts.size == 3) {
                val minutes = parts[1].toLong()
                val hours = parts[0].toLong()
                (hours * 3600 + minutes * 60 + seconds) * 1000L
            } else {
                val minutes = parts[0].toLong()
                (minutes * 60 + seconds) * 1000L
            }
        }.getOrNull()
    }
}