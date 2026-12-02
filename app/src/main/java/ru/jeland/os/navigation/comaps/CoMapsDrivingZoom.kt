package ru.jeland.os.navigation.comaps

/** Each scale change requires two fixes past a hysteresis boundary. */
internal class CoMapsDrivingZoom {
    private val boundariesKmh = doubleArrayOf(18.0, 45.0, 80.0)
    private var band: Int? = null
    private var pendingBand: Int? = null
    private var lastFixAt: Long? = null
    val level: Int get() = 18 - (band ?: 0)

    fun update(speedMps: Double, at: Long) {
        if (!speedMps.isFinite() || speedMps !in 0.0..70.0 || lastFixAt?.let { at <= it } == true) return
        val continuous = lastFixAt?.let { at - it <= 4_000 } == true
        lastFixAt = at
        val kmh = speedMps * 3.6
        val current = band
        if (current == null) {
            band = boundariesKmh.count { kmh >= it }
            return
        }
        var next = current
        while (next < boundariesKmh.size && kmh >= boundariesKmh[next] + 5.0) next++
        while (next > 0 && kmh <= boundariesKmh[next - 1] - 5.0) next--
        if (next == current) {
            pendingBand = null
        } else if (continuous && pendingBand == next) {
            band = next
            pendingBand = null
        } else {
            pendingBand = next
        }
    }

    fun reset() {
        band = null
        pendingBand = null
        lastFixAt = null
    }
}
