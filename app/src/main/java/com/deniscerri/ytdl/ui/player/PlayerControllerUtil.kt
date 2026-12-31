package com.deniscerri.ytdl.ui.player

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

object PlayerControllerUtil {
    /** Connects to [PlaybackService]. Callback is always delivered on the main thread. */
    fun connect(
        context: Context,
        onConnected: (MediaController) -> Unit,
        onError: (Throwable) -> Unit = {}
    ): ListenableFuture<MediaController> {
        val appContext = context.applicationContext
        val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        val future = MediaController.Builder(appContext, token).buildAsync()
        future.addListener({
            try {
                onConnected(future.get())
            } catch (t: Throwable) {
                onError(t)
            }
        }, ContextCompat.getMainExecutor(appContext))
        return future
    }

    fun release(future: ListenableFuture<MediaController>?) {
        if (future == null) return
        runCatching { MediaController.releaseFuture(future) }
    }
}
