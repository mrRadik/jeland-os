package ru.jeland.jeplaymock

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import kotlin.math.*

/** A continuous synthetic street grid. Use elapsed time so a rebind doesn't reset the route. */
class RouteView(context: Context) : View(context) {
    var moving = false
        set(value) { field = value; invalidate() }
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val road = Path()
    private val arrow = Path().apply {
        moveTo(0f, -32f)
        lineTo(23f, 25f)
        lineTo(0f, 15f)
        lineTo(-23f, 25f)
        close()
    }

    override fun onDraw(canvas: Canvas) = with(canvas) {
        drawColor(0xff182738.toInt())
        if (!moving || width == 0 || height == 0) return@with
        val scale = max(width / 1440f, height / 950f)
        val half = width / scale / 2f
        val distance = (SystemClock.elapsedRealtime() % 96000L) * .06f
        val offset = distance % 240f
        fun x(y: Float) = 125f * sin((y - distance) * PI.toFloat() / 480f)
        fun stroke(path: Path, color: Long, size: Float) {
            pen.style = Paint.Style.STROKE
            pen.color = color.toInt()
            pen.strokeWidth = size
            drawPath(path, pen)
        }
        fun label(text: String, x: Float, y: Float, color: Long, size: Float) {
            pen.style = Paint.Style.FILL
            pen.color = color.toInt()
            pen.textSize = size
            drawText(text, x, y, pen)
        }
        save()
        translate(width / 2f, height * .61f)
        scale(scale, scale)
        translate(-x(0f), 0f)
        for (row in -4..2) {
            val y = row * 240f + offset
            for (col in -5..4) {
                val left = col * 200f + 12
                pen.color = if ((row + col - (distance / 240).toInt()).mod(4) == 0) 0xff214438.toInt() else 0xff213247.toInt()
                pen.style = Paint.Style.FILL
                drawRoundRect(left, y + 13, left + 176, y + 228, 15f, 15f, pen)
                pen.color = 0xff354659.toInt()
                pen.strokeWidth = 6f
                drawLine(left - 12, y, left - 12, y + 240, pen)
                drawLine(left - 12, y + 120, left + 188, y + 120, pen)
            }
        }
        road.reset()
        road.moveTo(420f, -780f)
        for (i in -39..26) road.lineTo(420f + 64 * sin(i * .13f - distance * PI.toFloat() / 720), i * 20f)
        stroke(road, 0xff245b73, 100f)
        for (row in -4..2) {
            val y = row * 240f + offset
            pen.strokeWidth = 16f
            pen.color = 0xff495d72.toInt()
            drawLine(-960f, y, 960f, y, pen)
            val street = when ((row - (distance / 240).toInt()).mod(3)) {
                0 -> "ул. Лесная"
                1 -> "пр. Мира"
                else -> "ул. Речная"
            }
            label(street, if (row.mod(2) == 0) 172f else -320f, y - 16f, 0xffb0c3d5, 19f)
        }
        road.reset()
        road.moveTo(x(480f), 480f)
        for (i in 47 downTo -72) road.lineTo(x(i * 10f), i * 10f)
        stroke(road, 0xff132031, 48f)
        stroke(road, 0xff627389, 36f)
        road.reset()
        road.moveTo(x(0f), 0f)
        for (i in -1 downTo -72) road.lineTo(x(i * 10f), i * 10f)
        stroke(road, 0xff1484d6, 25f)
        stroke(road, 0xff54e2ff, 14f)
        translate(x(0f), 0f)
        pen.style = Paint.Style.FILL
        pen.color = 0x442ccfff
        drawCircle(0f, 0f, 52f, pen)
        rotate(atan2(x(-10f) - x(0f), 10f) * 180f / PI.toFloat())
        stroke(arrow, 0xff112238, 12f)
        stroke(arrow, 0xffffffff, 7f)
        pen.style = Paint.Style.FILL
        pen.color = 0xff118fff.toInt()
        drawPath(arrow, pen)
        restore()
        save()
        scale(scale, scale)
        val left = max(half - 137, 8f)
        pen.color = 0xee0e1929.toInt()
        drawRoundRect(left, 18f, left + 274, 76f, 20f, 20f, pen)
        label("JEPLAY   /   TEST", left + 18, 54f, 0xff5fe6d0, 19f)
        label("${(240 - offset).toInt()} м", left + 190, 54f, 0xffffffff, 20f)
        restore()
        postInvalidateDelayed(33)
    }
}
