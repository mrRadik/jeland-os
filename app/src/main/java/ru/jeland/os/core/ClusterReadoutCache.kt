package ru.jeland.os.core

enum class ClusterConnection { LIVE, STALE, LOST }

/** Keeps each displayed trip period's last complete frame across display recreation. */
internal class ClusterReadoutCache {
    private data class Frame(val panel: ClusterPanelState, val received: Long)
    private val lastGood = mutableMapOf<ClusterTripPeriod, Frame>()

    fun update(panel: ClusterPanelState, link: VehicleLinkState, now: Long): ClusterPanelState {
        if (link.demo) {
            lastGood.clear()
            return panel
        }
        val period = panel.tripPeriod
        val health = link.clusterNativeFeedHealth(now)
        val interruption = link.clusterTelemetry.interruptedAtMillis
        if (health.gaugePackets && health.warningPackets && interruption == null) {
            val received = minOf(link.clusterTelemetry.gauge!!.receivedMillis, link.clusterTelemetry.warnings!!.receivedMillis)
            if (lastGood[period]?.received?.let { received >= it } != false) lastGood[period] = Frame(panel, received)
            return panel.copy(connection = ClusterConnection.LIVE)
        }
        val cached = lastGood[period]
        val frame = if (cached != null && now - cached.received in 0 until HOLD_MILLIS) {
            val brief = link.connected && interruption != null && now - interruption in 0 until 500
            cached.panel.copy(connection = if (brief) ClusterConnection.LIVE else ClusterConnection.STALE, navigation = panel.navigation)
        } else {
            lastGood.remove(period)
            ClusterPanelState(
                speed = 0.0, rpm = 0.0, fuel = 0.0, fuelLiters = 0.0, rangeKm = 0.0,
                coolantLevel = 0.0, outside = 0.0, odometer = 0.0, voltage = 0.0,
                tripKm = 0.0, tripMillis = 0, consumption = 0.0, tripPeriod = panel.tripPeriod,
                navigation = panel.navigation, connection = ClusterConnection.LOST
            )
        }
        // A healthy warning channel can still report critical changes during a gauge outage.
        return if (health.warningPackets) frame.copy(
            lamps = panel.lamps, message = panel.message, indicators = panel.indicators,
            openings = panel.openings, coolantCondition = panel.coolantCondition
        ) else frame
    }

    private companion object {
        const val HOLD_MILLIS = 12_000L
    }
}
