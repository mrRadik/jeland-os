package ru.jeland.os.navigation

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.util.Size
import android.view.SurfaceControlViewHost
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.core.os.BundleCompat
import ru.jeland.os.data.JEPLAY_PACKAGES

private const val EMBED_MAP_ACTION = "com.shihab.diplay.action.EMBED_MAP"

internal fun findJePlayMapService(context: Context): ComponentName? =
    JEPLAY_PACKAGES.firstNotNullOfOrNull { packageName ->
        context.packageManager.queryIntentServices(Intent(EMBED_MAP_ACTION).setPackage(packageName), 0)
            .mapNotNull { it.serviceInfo }
            .firstOrNull { it.exported && it.enabled && it.applicationInfo.enabled }
            ?.let { ComponentName(it.packageName, it.name) }
    }

internal enum class JePlayMapStatus { CONNECTING, WAITING, STREAMING, SHARING_DISABLED, FAILED }

/** Hosts a single instrument-cluster map using JePlay's public launcher protocol. */
internal class JePlayMapView(
    context: Context,
    private val mapService: ComponentName,
    private val streamConfig: CarPlayStreamConfig? = null,
    private val onStatus: (JePlayMapStatus) -> Unit
) : SurfaceView(context), SurfaceHolder.Callback {
    private val main = Handler(Looper.getMainLooper())
    private var connection: MapConnection? = null
    private var size = Size(0, 0)

    init {
        // Avoid Android 11's SurfaceView punching a hole in the enclosing Compose window.
        // The screen removes the surface while one of JelandOS's panels is open.
        setZOrderOnTop(true)
        holder.setFormat(PixelFormat.TRANSLUCENT)
        holder.addCallback(this)
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (width <= 0 || height <= 0 || (width == size.width && height == size.height)) return
        size = Size(width, height)
        val current = connection
        if (current != null) {
            current.resize()
        } else {
            val pending = MapConnection()
            connection = pending
            pending.bind()
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        val current = connection
        current?.close()
        size = Size(0, 0)
        // Android 11 retains the installed package until the view leaves the window.
        // A retry can create a fresh view if the surface disappears while the screen is visible.
        if (current?.hasPackage == true) onStatus(JePlayMapStatus.FAILED)
    }

    fun close() {
        holder.removeCallback(this)
        connection?.close()
    }

    private inner class MapConnection : ServiceConnection {
        private val replies = Messenger(Handler(main.looper) { message -> receive(message); true })
        private val timeout = Runnable { fail() }
        private var bindRequested = false
        private var remote: Messenger? = null
        private var pendingPackage: SurfaceControlViewHost.SurfacePackage? = null
        private var showingMap = false
        val hasPackage get() = pendingPackage != null || showingMap

        fun bind() {
            val intent = Intent(EMBED_MAP_ACTION).setComponent(mapService)
            bindRequested = true
            val accepted = try {
                context.bindService(intent, this, Context.BIND_AUTO_CREATE)
            } catch (_: SecurityException) {
                false
            }
            if (accepted) main.postDelayed(timeout, 6_000)
            else fail()
        }

        @Suppress("DEPRECATION") // JePlay's protocol expects the Binder token on every API level.
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            if (connection !== this) return
            val token = hostToken
            val targetDisplay = display
            if (token == null || targetDisplay == null) {
                fail()
                return
            }
            remote = Messenger(binder)
            if (!send(ATTACH, dimensions().apply {
                putBinder("hostToken", token)
                putInt("displayId", targetDisplay.displayId)
                streamConfig?.let { putBundle("streamConfig", it.bundle()) }
            })) fail()
        }

        override fun onServiceDisconnected(name: ComponentName) = fail()
        override fun onBindingDied(name: ComponentName) = fail()
        override fun onNullBinding(name: ComponentName) = fail()

        fun resize() {
            if (remote != null && !send(RESIZE, dimensions())) fail()
        }

        private fun dimensions() = Bundle().apply {
            putInt("width", size.width)
            putInt("height", size.height)
        }

        private fun receive(message: Message) {
            if (message.what == ATTACHED) {
                val data = message.data
                val surfacePackage = runCatching {
                    BundleCompat.getParcelable(data, "surfacePackage", SurfaceControlViewHost.SurfacePackage::class.java)
                }.getOrNull()
                if (connection !== this || hasPackage) {
                    surfacePackage?.release()
                    return
                }
                if (surfacePackage == null) {
                    fail()
                    return
                }
                main.removeCallbacks(timeout)
                pendingPackage = surfacePackage
                updateStream(data)
            } else if (connection === this) {
                when (message.what) {
                    STREAM_STATE -> if (hasPackage) updateStream(message.data)
                    ERROR -> fail(
                        if (message.data.getString("error") == "disabled") JePlayMapStatus.SHARING_DISABLED
                        else JePlayMapStatus.FAILED
                    )
                }
            }
        }

        private fun updateStream(data: Bundle) {
            if (data.getBoolean("streamActive")) {
                pendingPackage?.let {
                    setChildSurfacePackage(it)
                    pendingPackage = null
                    showingMap = true
                }
                onStatus(JePlayMapStatus.STREAMING)
            } else {
                // Android 11 only removes an installed package when its SurfaceView is detached.
                if (showingMap) close()
                onStatus(JePlayMapStatus.WAITING)
            }
        }

        private fun send(what: Int, data: Bundle? = null): Boolean {
            val service = remote ?: return false
            return try {
                service.send(Message.obtain(null, what).apply {
                    replyTo = replies
                    if (data != null) setData(data)
                })
                true
            } catch (_: RemoteException) {
                false
            }
        }

        fun fail(status: JePlayMapStatus = JePlayMapStatus.FAILED) {
            if (connection !== this) return
            close()
            onStatus(status)
        }

        fun close() {
            connection = null
            main.removeCallbacks(timeout)
            send(DETACH)
            pendingPackage?.release()
            pendingPackage = null
            remote = null
            if (bindRequested) {
                bindRequested = false
                try {
                    context.unbindService(this)
                } catch (_: IllegalArgumentException) {
                    // A rejected bind may not have registered this connection.
                }
            }
        }
    }

    private companion object {
        const val ATTACH = 1
        const val RESIZE = 2
        const val DETACH = 3
        const val ATTACHED = 101
        const val STREAM_STATE = 102
        const val ERROR = 199
    }
}
