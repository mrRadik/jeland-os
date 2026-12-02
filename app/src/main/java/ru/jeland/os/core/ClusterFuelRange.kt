package ru.jeland.os.core

/** The VDS range can be reset to zero or a sentinel while the engine is off. */
internal class ClusterFuelRange(private val settings: SettingsStore) {
    var kilometres: Int? = settings.string(STORED, "").toIntOrNull()?.takeIf { it in VALID_KM }
        private set
    private var lastReadingAt: Long? = null

    fun update(raw: Map<VdsKey, RawVehicleSample>, now: Long): Int? {
        val engine = raw[ENGINE]?.takeIf { now - it.receivedMillis in 0..FRESH_MILLIS }
        val reading = raw[RANGE]?.takeIf { now - it.receivedMillis in 0..FRESH_MILLIS }
        if (engine?.values != listOf(1) || reading == null || lastReadingAt?.let { reading.receivedMillis <= it } == true) {
            return kilometres
        }
        val value = decode(reading.values) ?: return kilometres
        // A shutdown reset can arrive before the corresponding engine state.
        if (value == 0 && reading.receivedMillis > engine.receivedMillis) return kilometres
        lastReadingAt = reading.receivedMillis
        if (value != kilometres) {
            settings.put(STORED, value.toString())
            kilometres = value
        }
        return kilometres
    }

    companion object {
        private const val STORED = "cluster.last-fuel-range-km"
        private const val FRESH_MILLIS = 8_000L
        private val VALID_KM = 0..2_000
        private val ENGINE = VdsKey(VerifiedVehicleProtocol.INFO, 74)
        private val RANGE = VdsKey(VerifiedVehicleProtocol.INFO, 72)

        fun decode(values: List<Int>?): Int? = values?.takeIf { it.size == 2 }
            ?.let(VerifiedVehicleProtocol::unsigned)?.takeIf { it in VALID_KM }
    }
}
