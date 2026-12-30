package ru.jeland.os.navigation

import android.app.Presentation
import android.content.ComponentName
import android.content.Context
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.graphics.drawable.ColorDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import ru.jeland.os.core.SettingsStore

internal const val CARPLAY_MAP_DISPLAY_NAME = "Jeland OS CarPlay map"

internal enum class JePlayConfigResult { IDLE, SENDING, ACCEPTED, DISABLED, FAILED }

internal enum class CarPlayMapTarget(val title:String,val defaults:CarPlayFrameOptions) {
    NAVIGATION("Навигация",CarPlayFrameOptions(focusY=.70f)),
    HOME("Главная",CarPlayFrameOptions(focusY=1f,framesPerSecond=15)),
    CLUSTER("Приборная панель",CarPlayFrameOptions(focusY=.70f,framesPerSecond=10));

    val settingsPrefix get() = "carplay.view.v2.${name.lowercase()}."
}

/** Application-owned map stream. All view changes are serialized on the main thread. */
internal class JePlayMapStream(context: Context, private val settings: SettingsStore) : AutoCloseable {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val outputs = linkedMapOf<Any, Output>()
    private val _selected = MutableStateFlow(settings.string("navigation.source", "comaps") == "carplay")
    val selected = _selected.asStateFlow()
    private val _status = MutableStateFlow(JePlayMapStatus.CONNECTING)
    val status = _status.asStateFlow()
    private val _options = MutableStateFlow(CarPlayMapTarget.entries.associateWith(::readOptions))
    val options = _options.asStateFlow()
    private val _sourceConfig = MutableStateFlow(CarPlayStreamConfig.read(settings))
    val sourceConfig = _sourceConfig.asStateFlow()
    private val _configResult = MutableStateFlow(JePlayConfigResult.IDLE)
    val configResult = _configResult.asStateFlow()
    private val sendingConfig get() = _configResult.value == JePlayConfigResult.SENDING
    private val configTimeout = Runnable {
        if (sendingConfig) {
            _configResult.value = JePlayConfigResult.FAILED
            if (outputs.isEmpty()) stopWhenUnused.run()
        }
    }
    private var session: Session? = null
    private var failedService: ComponentName? = null
    private var requestedService: ComponentName? = null
    private var closingSession = false
    private var closed = false
    private val stopWhenUnused = Runnable {
        if (outputs.isEmpty() && !sendingConfig) {
            requestedService = null
            stopSession()
            if (failedService == null) _status.value = JePlayMapStatus.CONNECTING
        }
    }

    private data class Output(
        val service: ComponentName,
        val surface: Surface,
        val width: Int,
        val height: Int,
        val options: CarPlayFrameOptions,
    )

    fun select(carPlay: Boolean) {
        if (_selected.value == carPlay) return
        _selected.value = carPlay
        settings.put("navigation.source", if (carPlay) "carplay" else "comaps")
        if (!carPlay) {
            main.removeCallbacks(stopWhenUnused)
            main.removeCallbacks(configTimeout)
            if (sendingConfig) _configResult.value = JePlayConfigResult.IDLE
            requestedService = null
            stopSession()
            failedService = null
            _status.value = JePlayMapStatus.CONNECTING
        } else {
            outputs.values.lastOrNull()?.let { startSession(it.service) }
        }
    }

    /** A settings-only attach also works before the phone connects, with no widget on screen. */
    fun applySourceConfig(service: ComponentName, config: CarPlayStreamConfig) {
        if (closed || sendingConfig || !supportsCarPlayStreamConfig(app, service)) return
        config.save(settings)
        _sourceConfig.value = config
        main.removeCallbacks(stopWhenUnused)
        _configResult.value = JePlayConfigResult.SENDING
        main.postDelayed(configTimeout, 12_000)
        startSession(service)
    }

    private fun finishConfig(result: JePlayConfigResult) {
        if (!sendingConfig) return
        main.removeCallbacks(configTimeout)
        _configResult.value = result
        if (outputs.isEmpty()) main.postDelayed(stopWhenUnused, 400)
    }

    private fun readOptions(target:CarPlayMapTarget):CarPlayFrameOptions {
        val prefix=target.settingsPrefix
        val defaults=target.defaults
        fun number(key:String,default:Float,range:ClosedFloatingPointRange<Float>) =
            settings.string(prefix+key,default.toString()).toFloatOrNull()?.takeIf{it in range}?:default
        return defaults.copy(fill=settings.string(prefix+"fill",defaults.fill.toString()).toBooleanStrictOrNull()?:defaults.fill,
            zoom=number("zoom",defaults.zoom,1f..2f),focusX=number("x",defaults.focusX,0f..1f),focusY=number("y",defaults.focusY,0f..1f))
    }

    fun setOptions(target:CarPlayMapTarget,value:CarPlayFrameOptions) {
        val prefix=target.settingsPrefix
        val options=value.copy(framesPerSecond=target.defaults.framesPerSecond)
        if(_options.value[target]==options)return
        _options.value=_options.value+(target to options)
        settings.put(prefix+"fill",options.fill.toString())
        settings.put(prefix+"zoom",options.zoom.toString())
        settings.put(prefix+"x",options.focusX.toString())
        settings.put(prefix+"y",options.focusY.toString())
    }

    fun updateOutput(key: Any, service: ComponentName, surface: Surface, width: Int, height: Int, options: CarPlayFrameOptions) {
        if (closed) { surface.release(); return }
        main.removeCallbacks(stopWhenUnused)
        val output = Output(service, surface, width, height, options)
        outputs.put(key, output)?.let { previous ->
            if (previous.surface !== surface) releaseOutput(key, previous)
        }
        if (!_selected.value) return
        if (session?.service != service && failedService != service) {
            startSession(service)
        } else {
            session?.renderer?.updateTarget(key, surface, width, height, options)
        }
    }

    fun removeOutput(key: Any, afterRelease: () -> Unit = {}) {
        val output = outputs.remove(key)
        if (output != null) releaseOutput(key, output, afterRelease) else afterRelease()
        if (outputs.isEmpty()) {
            // A page switch can replace its TextureView without restarting the decoder.
            main.removeCallbacks(stopWhenUnused)
            main.postDelayed(stopWhenUnused, 400)
        }
    }

    private fun releaseOutput(key: Any, output: Output, afterRelease: () -> Unit = {}) {
        val release = { output.surface.release(); afterRelease() }
        session?.renderer?.removeTarget(key, release) ?: release()
    }

    fun retry() {
        val service = outputs.values.lastOrNull()?.service ?: return
        failedService = null
        stopSession()
        startSession(service)
    }

    private fun startSession(service: ComponentName) {
        if (closed || (!sendingConfig && (outputs.isEmpty() || !_selected.value))) return
        requestedService = service
        failedService = null
        _status.value = JePlayMapStatus.CONNECTING
        if (session != null) stopSession()
        maybeStartSession()
    }

    private fun maybeStartSession() {
        val service = requestedService ?: return
        if (closed || closingSession || session != null || failedService == service) return
        if (!sendingConfig && (outputs.isEmpty() || !_selected.value)) return
        val next = Session(service)
        session = next
        outputs.forEach { (key, output) ->
            next.renderer.updateTarget(key, output.surface, output.width, output.height, output.options)
        }
    }

    private fun stopSession() {
        val current = session
        session = null
        if (current != null) {
            closingSession = true
            current.close {
                closingSession = false
                maybeStartSession()
            }
        }
    }

    override fun close() {
        closed = true
        requestedService = null
        main.removeCallbacks(stopWhenUnused)
        main.removeCallbacks(configTimeout)
        val current = session
        outputs.forEach { (key, output) ->
            val release = { output.surface.release() }
            current?.renderer?.removeTarget(key, release) ?: release()
        }
        outputs.clear()
        stopSession()
    }

    /** The public EMBED_MAP service renders its only view into our own virtual window. */
    private inner class Session(val service: ComponentName) {
        private val config = _sourceConfig.value.takeIf { supportsCarPlayStreamConfig(app, service) }
        private val sourceWidth = config?.width ?: 1280
        private val sourceHeight = config?.height ?: 720
        private var virtualDisplay: VirtualDisplay? = null
        private var presentation: Presentation? = null
        private var container: FrameLayout? = null
        private var mapView: JePlayMapView? = null
        private var viewGeneration = 0
        private var viewStatus = JePlayMapStatus.CONNECTING
        private var active = false
        private var frameReady = false
        private val frameTimeout = Runnable { if (active && !frameReady) fail() }
        val renderer = CarPlayFrameRenderer(
            sourceWidth=sourceWidth,
            sourceHeight=sourceHeight,
            onInputReady = { surface -> if (session === this) openDisplay(surface) },
            onFirstFrame = {
                if (session === this && active) {
                    frameReady = true
                    main.removeCallbacks(frameTimeout)
                    _status.value = JePlayMapStatus.STREAMING
                }
            },
            onFailure = { fail() },
        )

        private fun openDisplay(surface: Surface) {
            try {
                val manager = checkNotNull(app.getSystemService(DisplayManager::class.java))
                // PUBLIC lets JePlay find the destination display; OWN_CONTENT_ONLY prevents
                // Android from mirroring the car's real screens into our texture.
                val virtual = checkNotNull(manager.createVirtualDisplay(
                    CARPLAY_MAP_DISPLAY_NAME, sourceWidth, sourceHeight, 160, surface,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION,
                ))
                virtualDisplay = virtual
                Log.i("JePlayMapStream","Virtual map display=${virtual.display.displayId}")
                val dialog = Presentation(app, checkNotNull(virtual.display), android.R.style.Theme_Material_NoActionBar_Fullscreen)
                presentation = dialog
                dialog.setOnDismissListener { if (session === this) fail() }
                dialog.window?.apply {
                    setBackgroundDrawable(ColorDrawable(Color.BLACK))
                    clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
                    @Suppress("DEPRECATION")
                    decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                }
                val frame = FrameLayout(dialog.context).apply { setBackgroundColor(Color.BLACK) }
                container = frame
                dialog.setContentView(frame)
                dialog.show()
                dialog.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                dialog.window?.setGravity(Gravity.FILL)
                replaceMapView()
            } catch (error: RuntimeException) {
                Log.e("JePlayMapStream","Virtual map display failed",error)
                fail()
            }
        }

        private fun replaceMapView() {
            val parent = container ?: return
            val generation = ++viewGeneration
            mapView?.close()
            parent.removeAllViews()
            active = false
            frameReady = false
            viewStatus = JePlayMapStatus.CONNECTING
            renderer.resetFrame()
            mapView = JePlayMapView(parent.context, service, config) { status ->
                if (session !== this || generation != viewGeneration) return@JePlayMapView
                when (status) {
                    JePlayMapStatus.STREAMING -> {
                        finishConfig(JePlayConfigResult.ACCEPTED)
                        Log.i("JePlayMapStream","Map source active")
                        if (!active) {
                            active = true
                            frameReady = false
                            renderer.resetFrame()
                            main.removeCallbacks(frameTimeout)
                            main.postDelayed(frameTimeout, 6_000)
                        }
                    }
                    JePlayMapStatus.WAITING -> {
                        finishConfig(JePlayConfigResult.ACCEPTED)
                        if (viewStatus == JePlayMapStatus.STREAMING) {
                            active = false
                            frameReady = false
                            main.removeCallbacks(frameTimeout)
                            renderer.resetFrame()
                            // Android 11 detaches an installed SurfacePackage with its view.
                            main.post { if (session === this && generation == viewGeneration) replaceMapView() }
                        }
                        _status.value = JePlayMapStatus.WAITING
                    }
                    JePlayMapStatus.CONNECTING -> _status.value = JePlayMapStatus.CONNECTING
                    else -> fail(status)
                }
                viewStatus = status
            }.also { parent.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        }

        private fun fail(status: JePlayMapStatus = JePlayMapStatus.FAILED) {
            if (session !== this) return
            Log.w("JePlayMapStream","Map connection ended: $status")
            finishConfig(if (status == JePlayMapStatus.SHARING_DISABLED) JePlayConfigResult.DISABLED else JePlayConfigResult.FAILED)
            failedService = service
            stopSession()
            _status.value = status
        }

        fun close(onClosed: () -> Unit) {
            viewGeneration++
            main.removeCallbacks(frameTimeout)
            mapView?.close()
            mapView = null
            presentation?.setOnDismissListener(null)
            runCatching {presentation?.dismiss()}
            presentation = null
            container = null
            runCatching {virtualDisplay?.release()}
            virtualDisplay = null
            renderer.close(onClosed)
        }
    }

}

/** Compose can clip and overlay these outputs normally; they share the application's decoder input. */
internal class JePlayFrameView(
    context: Context,
    private val stream: JePlayMapStream,
    private val service: ComponentName,
    private var options: CarPlayFrameOptions,
) : TextureView(context), TextureView.SurfaceTextureListener {
    private val outputKey = Any()
    private var surface: Surface? = null
    private var released = false

    init { surfaceTextureListener = this }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        if (released) return
        val output = Surface(texture)
        surface = output
        stream.updateOutput(outputKey, service, output, width, height, options)
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
        surface?.let { stream.updateOutput(outputKey, service, it, width, height, options) }
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        surface = null
        stream.removeOutput(outputKey) { texture.release() }
        return false // The renderer releases the EGL window before we release its SurfaceTexture.
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit

    fun setOptions(value:CarPlayFrameOptions) {
        if(options==value)return
        options=value
        surface?.let { stream.updateOutput(outputKey,service,it,width,height,options) }
    }

    fun close() {
        released = true
        // Android will call onSurfaceTextureDestroyed when the TextureView leaves the window.
    }
}
