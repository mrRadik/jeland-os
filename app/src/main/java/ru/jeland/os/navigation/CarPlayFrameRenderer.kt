package ru.jeland.os.navigation

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** One decoded input texture, rendered to any number of independent window surfaces. */
internal class CarPlayFrameRenderer(
    private val sourceWidth:Int,
    private val sourceHeight:Int,
    private val onInputReady: (Surface) -> Unit,
    private val onFirstFrame: () -> Unit,
    private val onFailure: () -> Unit,
) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("CarPlay map renderer").apply { start() }
    private val gl = Handler(thread.looper)
    @Volatile private var closed = false

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var pbuffer: EGLSurface = EGL14.EGL_NO_SURFACE
    private var config: EGLConfig? = null
    private var inputTexture: SurfaceTexture? = null
    private var inputSurface: Surface? = null
    private var textureId = 0
    private var program = 0
    private var positionAttribute = 0
    private var texCoordAttribute = 0
    private var matrixUniform = 0
    private val matrix = FloatArray(16)
    private val vertices = bufferOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val coordinates = bufferOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
    private val aspect = sourceWidth.toDouble()/sourceHeight
    private var hasFrame = false
    private var frameReported = false
    private val targets = linkedMapOf<Any, Target>()

    private data class Target(
        val surface: Surface,
        val eglSurface: EGLSurface,
        var width: Int,
        var height: Int,
        var options: CarPlayFrameOptions,
        var lastFrameAt: Long = 0,
    )

    init {
        gl.post {
            if (!closed) {
                try { initialize() } catch (error: RuntimeException) {
                    Log.e("JePlayMapStream","EGL initialization failed",error)
                    fail()
                }
            }
        }
    }

    fun updateTarget(key: Any, surface: Surface, width: Int, height: Int, options: CarPlayFrameOptions) {
        if (closed || width <= 0 || height <= 0) return
        gl.post {
            if (closed) return@post
            var target = targets[key]
            if (target?.surface !== surface) {
                removeTargetOnGl(key)
                if (!surface.isValid) return@post
                val eglSurface = runCatching { EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0) }.getOrNull()
                    ?: return@post
                if (eglSurface == EGL14.EGL_NO_SURFACE) return@post
                target = Target(surface, eglSurface, width, height, options)
                targets[key] = target
            } else {
                checkNotNull(target).width = width
                target.height = height
                target.options = options
            }
            if (hasFrame) reportFrame(draw(target, System.nanoTime(), force = true))
        }
    }

    fun removeTarget(key: Any, release: () -> Unit) {
        if (!gl.post { removeTargetOnGl(key); release() }) release()
    }

    fun resetFrame() {
        if (!closed) gl.post { hasFrame = false; frameReported = false }
    }

    private fun initialize() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY)
        check(EGL14.eglInitialize(display, IntArray(1), 0, IntArray(1), 0))
        val attributes = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, configs.size, count, 0) && count[0] > 0)
        config = checkNotNull(configs[0])
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT)
        pbuffer = EGL14.eglCreatePbufferSurface(display, config,
            intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        check(pbuffer != EGL14.EGL_NO_SURFACE && makeCurrent(pbuffer))

        program = createProgram()
        positionAttribute = GLES20.glGetAttribLocation(program, "position")
        texCoordAttribute = GLES20.glGetAttribLocation(program, "texCoord")
        matrixUniform = GLES20.glGetUniformLocation(program, "textureMatrix")
        check(positionAttribute >= 0 && texCoordAttribute >= 0 && matrixUniform >= 0)
        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        textureId = textures[0]
        check(textureId != 0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val texture = SurfaceTexture(textureId)
        inputTexture = texture
        texture.setDefaultBufferSize(sourceWidth,sourceHeight)
        texture.setOnFrameAvailableListener({ renderFrame() }, gl)
        val surface = Surface(texture)
        inputSurface = surface
        main.post { if (!closed) onInputReady(surface) }
    }

    private fun renderFrame() {
        if (closed) return
        try {
            check(makeCurrent(pbuffer))
            val texture = checkNotNull(inputTexture)
            texture.updateTexImage()
            texture.getTransformMatrix(matrix)
            val first = !hasFrame
            hasFrame = true
            reportFrame(drawAll(force = first))
        } catch (error: RuntimeException) {
            Log.e("JePlayMapStream","Frame rendering failed",error)
            fail()
        }
    }

    private fun reportFrame(drawn:Boolean) {
        if(drawn&&!frameReported) {
            frameReported=true
            main.post {if(!closed)onFirstFrame()}
        }
    }

    private fun drawAll(force: Boolean):Boolean {
        val now = System.nanoTime()
        var drawn=false
        targets.values.forEach { if(draw(it, now, force))drawn=true }
        makeCurrent(pbuffer)
        return drawn
    }

    private fun draw(target: Target, now: Long, force: Boolean):Boolean {
        val interval = 1_000_000_000L / target.options.framesPerSecond
        if (!force && now - target.lastFrameAt < interval) return false
        if (!target.surface.isValid || !makeCurrent(target.eglSurface)) return false
        val layout = carPlayFrameLayout(aspect, target.width, target.height, target.options)
        val crop = layout.crop
        coordinates.position(0)
        coordinates.put(floatArrayOf(crop.left, crop.bottom, crop.right, crop.bottom,
            crop.left, crop.top, crop.right, crop.top)).position(0)
        GLES20.glViewport(0, 0, target.width, target.height)
        GLES20.glClearColor(0f,0f,0f,1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glViewport(layout.x,layout.y,layout.width,layout.height)
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glUniformMatrix4fv(matrixUniform, 1, false, matrix, 0)
        GLES20.glEnableVertexAttribArray(positionAttribute)
        GLES20.glVertexAttribPointer(positionAttribute, 2, GLES20.GL_FLOAT, false, 0, vertices)
        GLES20.glEnableVertexAttribArray(texCoordAttribute)
        GLES20.glVertexAttribPointer(texCoordAttribute, 2, GLES20.GL_FLOAT, false, 0, coordinates)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        val drawn=EGL14.eglSwapBuffers(display, target.eglSurface)
        if (drawn) target.lastFrameAt = now
        return drawn
    }

    private fun makeCurrent(surface: EGLSurface) = EGL14.eglMakeCurrent(display, surface, surface, context)

    private fun removeTargetOnGl(key: Any) {
        targets.remove(key)?.let {
            makeCurrent(pbuffer)
            EGL14.eglDestroySurface(display, it.eglSurface)
        }
    }

    private fun fail() {
        if (closed) return
        closed = true
        releaseGl()
        thread.quitSafely()
        main.post(onFailure)
    }

    override fun close() = close {}

    fun close(onClosed: () -> Unit) {
        if (closed) {
            if (!gl.post { main.post(onClosed) }) main.post(onClosed)
            return
        }
        closed = true
        if (!gl.post { releaseGl(); main.post(onClosed); thread.quitSafely() }) main.post(onClosed)
    }

    private fun releaseGl() {
        if (pbuffer != EGL14.EGL_NO_SURFACE) makeCurrent(pbuffer)
        inputTexture?.setOnFrameAvailableListener(null)
        inputSurface?.release()
        inputTexture?.release()
        if (textureId != 0) GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
        if (program != 0) GLES20.glDeleteProgram(program)
        if (display != EGL14.EGL_NO_DISPLAY) {
            targets.values.forEach { EGL14.eglDestroySurface(display, it.eglSurface) }
            targets.clear()
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (pbuffer != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, pbuffer)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
        }
        EGL14.eglReleaseThread()
    }

    private fun createProgram(): Int {
        val vertex = compileShader(GLES20.GL_VERTEX_SHADER, """
            attribute vec2 position;
            attribute vec2 texCoord;
            uniform mat4 textureMatrix;
            varying vec2 uv;
            void main() {
                gl_Position = vec4(position, 0.0, 1.0);
                uv = (textureMatrix * vec4(texCoord, 0.0, 1.0)).xy;
            }
        """.trimIndent())
        val fragment = compileShader(GLES20.GL_FRAGMENT_SHADER, """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES mapTexture;
            varying vec2 uv;
            void main() { gl_FragColor = texture2D(mapTexture, uv); }
        """.trimIndent())
        val result = GLES20.glCreateProgram()
        GLES20.glAttachShader(result, vertex)
        GLES20.glAttachShader(result, fragment)
        GLES20.glLinkProgram(result)
        GLES20.glDeleteShader(vertex)
        GLES20.glDeleteShader(fragment)
        val linked = IntArray(1)
        GLES20.glGetProgramiv(result, GLES20.GL_LINK_STATUS, linked, 0)
        if (linked[0] == 0) {
            GLES20.glDeleteProgram(result)
            error("CarPlay map shader link failed")
        }
        return result
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            GLES20.glDeleteShader(shader)
            error("CarPlay map shader compilation failed")
        }
        return shader
    }

    companion object {
        private fun bufferOf(vararg values: Float): FloatBuffer = ByteBuffer.allocateDirect(values.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(values); position(0) }
    }
}
