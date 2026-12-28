package ru.jeland.os.navigation

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import ru.jeland.os.core.SettingsStore

/** JePlay negotiates one map canvas with the iPhone for every launcher output. */
internal data class CarPlayStreamConfig(
    val widthPixels: Int = 960,
    val heightPixels: Int = 1280,
    val scalePercent: Int = 100,
    val markerXPercent: Int = 60,
    val markerYPercent: Int = 45,
) {
    // Same rounding order as JePlay's CarPlayClusterDisplay.config().
    val height = roundToEight(heightPixels * scalePercent / 100.0)
    val width = roundToEight(height * widthPixels.toDouble() / heightPixels)

    init {
        require(widthPixels in 320..3840 && heightPixels in 240..2160)
        require(scalePercent in 25..150 && width in 320..3840 && height in 240..2160)
        require(markerXPercent in 5..95 && markerYPercent in 5..95)
    }

    fun bundle() = Bundle().apply {
        putInt("widthPixels", widthPixels)
        putInt("heightPixels", heightPixels)
        putInt("scalePercent", scalePercent)
        putInt("markerXPercent", markerXPercent)
        putInt("markerYPercent", markerYPercent)
    }

    fun save(store: SettingsStore) {
        store.put(KEY, listOf(widthPixels, heightPixels, scalePercent, markerXPercent, markerYPercent).joinToString(","))
    }

    companion object {
        // Start upgraded installations on the vehicle-tested calibration, then keep manual edits.
        private const val KEY = "carplay.stream.config.v3"
        private fun roundToEight(value: Double) = (Math.round(value / 8) * 8).toInt().coerceAtLeast(8)

        fun read(store: SettingsStore): CarPlayStreamConfig {
            val saved = store.string(KEY, "")
            if (saved.isNotEmpty()) return parse(saved)
            val previous = parse(store.string("carplay.stream.config.v2", ""))
            val migrated = if (previous.markerXPercent == 50) previous.copy(markerXPercent = 60) else previous
            return migrated.also { it.save(store) }
        }

        private fun parse(saved: String): CarPlayStreamConfig {
            val parts = saved.split(',')
            if (parts.size != 5) return CarPlayStreamConfig()
            val values = parts.map { it.toIntOrNull() ?: return CarPlayStreamConfig() }
            return runCatching { CarPlayStreamConfig(values[0], values[1], values[2], values[3], values[4]) }
                .getOrDefault(CarPlayStreamConfig())
        }
    }
}

@Suppress("DEPRECATION")
internal fun supportsCarPlayStreamConfig(context: Context, service: ComponentName): Boolean =
    runCatching {
        context.packageManager.getPackageInfo(service.packageName, 0).longVersionCode >= 4103L
    }.getOrDefault(false)
