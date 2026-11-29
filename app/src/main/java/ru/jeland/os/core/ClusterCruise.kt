package ru.jeland.os.core

/** Conventional cruise (CCS), from SOP4 RcMAdasCruiseControlUpdate and its green lamp helper. */
data class ClusterCruise(val indicatorOn: Boolean, val showsTarget: Boolean, val targetKmh: Int?) {
    companion object {
        fun decode(warnings: List<Int>?, auxiliary: List<Int>?): ClusterCruise? {
            if (warnings?.size != 49 || warnings.any { it !in 0..255 }) return null
            val indicatorOn = warnings[10] and 0x02 != 0
            val showsTarget = warnings[8] and 0x20 != 0 || warnings[9] and 0x80 != 0
            if (!indicatorOn && !showsTarget) return null
            return ClusterCruise(indicatorOn, showsTarget, if (showsTarget) decodeEms2Target(auxiliary) else null)
        }
    }
}

/** SOP4 a005 EMS2 target at bytes 48–49, shared by conventional cruise and the limiter. */
internal fun decodeEms2Target(auxiliary: List<Int>?): Int? {
    if (auxiliary?.size != 52 || auxiliary.any { it !in 0..255 }) return null
    val packed = (auxiliary[48] shl 5) or (auxiliary[49] ushr 3)
    if (packed == 0x1fff) return null
    return (packed ushr 4).coerceAtMost(150).takeIf { it > 0 }
}
