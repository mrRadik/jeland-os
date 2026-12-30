package ru.jeland.jeplaymock

import android.app.Service
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.*
import android.util.Log
import android.view.SurfaceControlViewHost

internal const val CLIENT = "ru.jeland.os.jeplaytest"
private const val ATTACH = 1
private const val RESIZE = 2
private const val DETACH = 3
private const val ATTACHED = 101
private const val STREAM_STATE = 102
private const val ERROR = 199

/** One host per Messenger. A delayed DETACH cannot tear down a newer connection. */
class MapService : Service() {
    private val app get() = application as MockApp
    private val main = Handler(Looper.getMainLooper())
    private val inbox = Messenger(Handler(Looper.getMainLooper()) { message ->
        val peer = message.replyTo
        if (peer != null && packageManager.getPackagesForUid(message.sendingUid)?.contains(CLIENT) == true) {
            handle(peer, message)
        }
        true
    })
    private val hosts = mutableMapOf<Messenger, Host>()
    private val onState: () -> Unit = {
        hosts.values.toList().forEach { host ->
            val error = app.mapError
            if (error != null) reject(host.peer, error)
            else if (host.view.moving != app.connected) {
                host.view.moving = app.connected
                reply(host.peer, STREAM_STATE)
            }
        }
    }

    private inner class Host(val peer: Messenger, val surface: SurfaceControlViewHost, val view: RouteView) :
        IBinder.DeathRecipient {
        override fun binderDied() {
            main.post { if (hosts[peer] === this) remove(peer) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        app.listeners.add(onState)
    }

    override fun onBind(intent: Intent): IBinder = inbox.binder

    private fun handle(peer: Messenger, message: Message) {
        try {
            if (message.what == DETACH) return remove(peer)
            if (message.what != ATTACH && message.what != RESIZE) return
            app.mapError?.let { return reject(peer, it) }
            val data = message.data
            val w = data.getInt("width")
            val h = data.getInt("height")
            require(w in 1..8192 && h in 1..8192 && w.toLong() * h <= 16_777_216)
            if (message.what == RESIZE) {
                require(!data.containsKey("streamConfig"))
                hosts.getValue(peer).surface.relayout(w, h)
                return
            }
            data.getBundle("streamConfig")?.let { config ->
                val width=config.getInt("widthPixels")
                val height=config.getInt("heightPixels")
                val scale=config.getInt("scalePercent")
                val x=config.getInt("markerXPercent")
                val y=config.getInt("markerYPercent")
                require(width in 320..3840 && height in 240..2160 && scale in 25..150 && x in 5..95 && y in 5..95)
                Log.i("JePlayMock","streamConfig=${width}x$height scale=$scale marker=$x,$y")
            }
            remove(peer)
            val token = requireNotNull(data.getBinder("hostToken"))
            val display = requireNotNull(getSystemService(DisplayManager::class.java)?.getDisplay(data.getInt("displayId", -1)))
            val context = createDisplayContext(display)
            val view = RouteView(context).apply { moving = app.connected }
            @Suppress("DEPRECATION")
            val surface = SurfaceControlViewHost(context, display, token)
            val host = Host(peer, surface, view)
            hosts[peer] = host
            peer.binder.linkToDeath(host, 0)
            surface.setView(view, w, h)
            val pkg = checkNotNull(surface.surfacePackage)
            try {
                Log.i("JePlayMock", "ATTACHED ${w}x$h display=${display.displayId} active=${app.connected}")
                reply(peer, ATTACHED, Bundle().apply { putParcelable("surfacePackage", pkg) })
            } finally {
                pkg.release()
            }
        } catch (e: Exception) {
            Log.e("JePlayMock", "Host failed", e)
            reject(peer, "host")
        }
    }

    private fun reply(peer: Messenger, code: Int, data: Bundle = Bundle()) {
        data.putBoolean("streamActive", app.connected)
        try {
            peer.send(Message.obtain(null, code).apply { setData(data) })
        } catch (_: RemoteException) {
            remove(peer)
        }
    }

    private fun reject(peer: Messenger, error: String) {
        Log.i("JePlayMock", "ERROR $error")
        remove(peer)
        reply(peer, ERROR, Bundle().apply { putString("error", error) })
    }

    private fun remove(peer: Messenger) {
        val host = hosts.remove(peer) ?: return
        runCatching { peer.binder.unlinkToDeath(host, 0) }
        host.surface.release()
    }

    override fun onUnbind(intent: Intent): Boolean {
        hosts.keys.toList().forEach(::remove)
        return false
    }

    override fun onDestroy() {
        app.listeners.remove(onState)
        hosts.keys.toList().forEach(::remove)
        super.onDestroy()
    }
}
