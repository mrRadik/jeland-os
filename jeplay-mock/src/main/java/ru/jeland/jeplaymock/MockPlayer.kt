package ru.jeland.jeplaymock

import android.app.*
import android.content.Intent
import android.graphics.*
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.*

private data class Song(val name: String, val artist: String, val duration: Long, val color: Int)

class MockPlayer(private val app: MockApp) {
    private val songs = listOf(
        Song("Маяк", "Тихий берег", 183000, 0xff12877d.toInt()),
        Song("Орбита", "Северный свет", 214000, 0xff8e52d2.toInt()),
        Song("Встречная полоса", "Полдень", 156000, 0xffdf6645.toInt())
    )
    private var index = 0
    private val song get() = songs[index]
    val title get() = song.name
    val artist get() = song.artist
    var playing = true
        private set
    var cover = artwork()
        private set
    private var position = 0L
    private var last = SystemClock.elapsedRealtime()
    private val main = Handler(Looper.getMainLooper())
    private var session: MediaSession? = null
    private val tick = object : Runnable {
        override fun run() {
            advance()
            if (position >= song.duration) skip(1) else publish()
        }
    }

    fun sync() {
        if (!app.connected) {
            advance()
            main.removeCallbacks(tick)
            session?.release()
            session = null
        } else if (session == null) {
            last = SystemClock.elapsedRealtime()
            session = MediaSession(app, "JePlayMock").apply {
                setCallback(object : MediaSession.Callback() {
                    override fun onPlay() = play(true)
                    override fun onPause() = play(false)
                    override fun onSkipToPrevious() = skip(-1)
                    override fun onSkipToNext() = skip(1)
                }, main)
            }
            publish(true)
            session?.isActive = true
        }
    }

    private fun advance() {
        val now = SystemClock.elapsedRealtime()
        if (session != null && playing) position += now - last
        last = now
    }

    fun play(value: Boolean) {
        if (!app.connected) return
        advance()
        playing = value
        publish()
        app.notifyState()
    }

    fun skip(delta: Int) {
        if (!app.connected) return
        index = (index + delta + songs.size) % songs.size
        cover = artwork()
        position = 0
        last = SystemClock.elapsedRealtime()
        publish(true)
        app.notifyState()
    }

    private fun publish(metadata: Boolean = false) {
        val current = session ?: return
        if (metadata) current.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, song.duration)
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, cover).build())
        current.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SKIP_TO_NEXT)
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                position, if (playing) 1f else 0f, last).build())
        main.removeCallbacks(tick)
        if (playing) main.postDelayed(tick, 1000)
    }

    private fun artwork(): Bitmap {
        val bitmap = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 170f, 320f, song.color, 0xff11162c.toInt(), Shader.TileMode.CLAMP)
        canvas.drawPaint(paint)
        paint.shader = null
        paint.color = 0xffffe1ad.toInt()
        canvas.drawCircle(215f - index * 45, 114f, 56f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        paint.color = 0xaaedfffa.toInt()
        repeat(13) { i ->
            val y = 154f + i * 14
            canvas.drawPath(Path().apply {
                moveTo(-5f, y)
                cubicTo(90f, y - 116 + 6 * i, 184f, y + 100, 328f, y - index * 28)
            }, paint)
        }
        return bitmap
    }
}

/** Keep the silent test session available when the panel is behind Jeland OS. */
class MusicService : Service() {
    private val app get() = application as MockApp
    private val update: () -> Unit = {
        app.player.sync()
        if (!app.connected && !app.cycling) stopSelf()
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)!!.createNotificationChannel(
            NotificationChannel("session", "Тест музыки", NotificationManager.IMPORTANCE_LOW))
        app.listeners.add(update)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val panel = PendingIntent.getActivity(this, 0, Intent(this, PanelActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        startForeground(1, Notification.Builder(this, "session").setSmallIcon(R.drawable.ic_route)
            .setContentTitle("JePlay Mock").setContentText("Тестовая медиасессия без звука")
            .setContentIntent(panel).build())
        update()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?) = null
    override fun onDestroy() {
        app.listeners.remove(update)
        super.onDestroy()
    }
}
