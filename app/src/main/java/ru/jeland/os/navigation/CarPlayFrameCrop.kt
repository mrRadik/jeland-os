package ru.jeland.os.navigation

/** Each consumer may choose its own crop, magnification and refresh rate. */
internal data class CarPlayFrameOptions(
    val fill: Boolean = true,
    val zoom: Float = 1f,
    val focusX: Float = .5f,
    val focusY: Float = .5f,
    val framesPerSecond: Int = 30,
) {
    init {
        require(zoom.isFinite() && zoom >= 1f)
        require(focusX in 0f..1f && focusY in 0f..1f)
        require(framesPerSecond in 1..60)
    }
}

/** Normalized texture coordinates, with the origin at the lower left. */
internal data class CarPlayFrameCrop(val left: Float, val bottom: Float, val right: Float, val top: Float)

internal data class CarPlayFrameLayout(val x:Int,val y:Int,val width:Int,val height:Int,val crop:CarPlayFrameCrop)

internal fun carPlayFrameLayout(aspect:Double,width:Int,height:Int,options:CarPlayFrameOptions):CarPlayFrameLayout {
    require(aspect.isFinite()&&aspect>0&&width>0&&height>0)
    val targetAspect=width.toDouble()/height
    val frameWidth=if(!options.fill&&aspect<targetAspect)(height*aspect).toInt().coerceAtLeast(1)else width
    val frameHeight=if(!options.fill&&aspect>targetAspect)(width/aspect).toInt().coerceAtLeast(1)else height
    return CarPlayFrameLayout((width-frameWidth)/2,(height-frameHeight)/2,frameWidth,frameHeight,
        carPlayFrameCrop(aspect,frameWidth,frameHeight,options))
}

internal fun carPlayFrameCrop(
    sourceAspect: Double,
    width: Int,
    height: Int,
    options: CarPlayFrameOptions,
): CarPlayFrameCrop {
    require(sourceAspect.isFinite() && sourceAspect > 0 && width > 0 && height > 0)
    val targetAspect = width.toDouble() / height
    // Reserve room to pan when the stream spans the entire width.
    // Apply the same magnification on both axes to preserve road geometry.
    val pan = kotlin.math.abs(options.focusX - .5f)
    val ratio = minOf(1.0, targetAspect / sourceAspect).toFloat()
    val zoom = maxOf(options.zoom, (1f + .5f * pan) * ratio)
    val visibleWidth = (minOf(1.0, targetAspect / sourceAspect) / zoom).toFloat()
    val visibleHeight = (minOf(1.0, sourceAspect / targetAspect) / zoom).toFloat()
    val left = if (targetAspect >= sourceAspect || visibleWidth >= .5f)
        (1f - visibleWidth) * options.focusX
    else (options.focusX - visibleWidth / 2).coerceIn(0f, 1f - visibleWidth)
    val bottom = (1f - options.focusY - visibleHeight / 2).coerceIn(0f, 1f - visibleHeight)
    return CarPlayFrameCrop(left, bottom, left + visibleWidth, bottom + visibleHeight)
}
