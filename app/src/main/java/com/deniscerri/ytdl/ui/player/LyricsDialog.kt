package com.deniscerri.ytdl.ui.player

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import com.deniscerri.ytdl.R
import com.deniscerri.ytdl.util.extractors.lyrics.LyricsUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LyricsDialog(context: Context, private val title: String, private val author: String, private val durationMs: Long, private val url: String) :
    Dialog(context) {

    private val appContext: Context = context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var lyricsUtil: LyricsUtil

    init {
        setContentView(LayoutInflater.from(appContext).inflate(R.layout.dialog_lyrics_simple, null))
        val titleView = findViewById<TextView>(R.id.lyrics_dialog_title)
        val progress = findViewById<ProgressBar>(R.id.lyrics_dialog_progress)
        val text = findViewById<TextView>(R.id.lyrics_dialog_text)
        titleView.text = if (author.isNotBlank()) "$title - $author" else title

        findViewById<Button>(R.id.lyrics_dialog_close).setOnClickListener { dismiss() }

        lyricsUtil = LyricsUtil(appContext)
        progress.visibility = View.VISIBLE
        text.visibility = View.GONE
        scope.launch {
            val lyrics = try {
                val match = withContext(Dispatchers.IO) {
                    lyricsUtil.forSong(title, author, durationMs, url)
                }
                match.lyrics?.let { withContext(Dispatchers.IO) { lyricsUtil.load(it) } }
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
            if (!isShowing) return@launch
            progress.visibility = View.GONE
            text.visibility = View.VISIBLE
            text.text = when {
                lyrics == null -> appContext.getString(R.string.no_lyrics_found)
                lyrics.isSynced -> lyrics.synced.joinToString("\n") { it.text }
                lyrics.plain.isNotBlank() -> lyrics.plain
                else -> appContext.getString(R.string.no_lyrics_found)
            }
        }
    }

    companion object {
        fun show(context: Context, title: String, author: String, durationMs: Long, url: String) {
            LyricsDialog(context, title, author, durationMs, url).show()
        }
    }

    override fun dismiss() {
        scope.cancel()
        super.dismiss()
    }
}