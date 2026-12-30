package ru.jeland.os.data.media

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import ru.jeland.os.core.LiveMediaPolicy
import ru.jeland.os.core.MediaArtwork
import ru.jeland.os.core.PhoneMusicSample
import ru.jeland.os.core.Track
import ru.jeland.os.data.JEPLAY_PACKAGES
import ru.jeland.os.data.roadalerts.StrelkaNotificationListener

/** Reads the current Android media session and sends commands only to the same JePlay session. */
internal class JePlayMediaSession(private val app: Context) {
    data class Snapshot(val token: MediaSession.Token, val sample: PhoneMusicSample)

    private val sessions = app.getSystemService(MediaSessionManager::class.java)
    private val listener = ComponentName(app, StrelkaNotificationListener::class.java)
    private var artworkKey: List<Any>? = null
    private var artwork: MediaArtwork? = null

    fun read(): Snapshot? = runCatching {
        val controller = activeController() ?: return@runCatching null
        val playback = controller.playbackState ?: return@runCatching null
        if (playback.state !in activeStates) return@runCatching null
        val metadata = controller.metadata ?: return@runCatching null
        val title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim()?.takeIf(String::isNotEmpty)
            ?: return@runCatching null
        val artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty().take(250)
        val duration = LiveMediaPolicy.milliseconds(metadata.getLong(MediaMetadata.METADATA_KEY_DURATION)) ?: 0
        val bitmap = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val key = bitmap?.let { listOf(controller.sessionToken, title, artist, it.generationId) }
        if (key != artworkKey) {
            artwork = runCatching { MediaArtworkLoader.bitmap(bitmap) }.getOrNull()
            artworkKey = key
        }
        Snapshot(controller.sessionToken, PhoneMusicSample(
            ready = playback.state == PlaybackState.STATE_PLAYING || playback.state == PlaybackState.STATE_PAUSED,
            track = Track(title.take(250), artist, duration),
            playback = playback.state,
            position = LiveMediaPolicy.milliseconds(playback.position),
            receivedAt = SystemClock.elapsedRealtime(),
            artwork = artwork,
        ))
    }.getOrNull()

    fun send(token: MediaSession.Token, action: Int, permit: () -> Boolean) {
        val controller = checkNotNull(activeController()?.takeIf { it.sessionToken == token })
        val playback = checkNotNull(controller.playbackState)
        val capability = when (action) {
            1 -> PlaybackState.ACTION_PLAY
            2 -> PlaybackState.ACTION_PAUSE
            4 -> PlaybackState.ACTION_SKIP_TO_PREVIOUS
            5 -> PlaybackState.ACTION_SKIP_TO_NEXT
            else -> error("Unsupported JePlay action")
        }
        check(playback.state in activeStates && playback.actions and capability != 0L && permit())
        with(controller.transportControls) {
            when (action) {
                1 -> play()
                2 -> pause()
                4 -> skipToPrevious()
                5 -> skipToNext()
            }
        }
    }

    private fun activeController(): MediaController? {
        if (!hasAccess(app)) return null
        val active = sessions?.getActiveSessions(listener) ?: return null
        if (ru.jeland.os.BuildConfig.JEPLAY_MOCK) return active.firstOrNull { it.packageName in JEPLAY_PACKAGES }
        return active.firstOrNull()?.takeIf { it.packageName in JEPLAY_PACKAGES }
    }

    companion object {
        private val activeStates = setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_PAUSED, PlaybackState.STATE_BUFFERING)

        fun hasAccess(context: Context): Boolean = context.getSystemService(NotificationManager::class.java)
            ?.isNotificationListenerAccessGranted(ComponentName(context, StrelkaNotificationListener::class.java)) == true
    }
}
