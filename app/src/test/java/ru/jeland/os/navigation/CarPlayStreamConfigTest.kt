package ru.jeland.os.navigation

import org.junit.Assert.*
import org.junit.Test
import ru.jeland.os.core.MemorySettingsStore

class CarPlayStreamConfigTest {
    @Test fun upgradeStartsWithCalibratedSourceAndKeepsSubsequentChanges() {
        val store = MemorySettingsStore()
        store.put("carplay.stream.config", "960,1280,100,50,65")
        val source = CarPlayStreamConfig.read(store)
        assertEquals(960, source.width)
        assertEquals(1280, source.height)
        assertEquals(60, source.markerXPercent)
        assertEquals(100, source.scalePercent)
        assertEquals(45, source.markerYPercent)
        val legacy = MemorySettingsStore()
        legacy.put("carplay.stream.config.v2", "1280,720,100,50,55")
        assertEquals(CarPlayStreamConfig(1280,720,100,60,55), CarPlayStreamConfig.read(legacy))
        source.copy(markerXPercent=50).save(legacy)
        assertEquals(50,CarPlayStreamConfig.read(legacy).markerXPercent)
        val adjusted = source.copy(markerYPercent=55)
        adjusted.save(store)
        assertEquals(adjusted, CarPlayStreamConfig.read(store))
    }

    @Test fun calibratedFramesFillEachTargetAtOriginalZoom() {
        val positions = mapOf(CarPlayMapTarget.NAVIGATION to .7f, CarPlayMapTarget.HOME to 1f, CarPlayMapTarget.CLUSTER to .7f)
        for ((target,y) in positions) {
            assertEquals(CarPlayFrameOptions(focusY=y,framesPerSecond=target.defaults.framesPerSecond),target.defaults)
        }
    }

    @Test fun negotiatedDimensionsRoundHeightFirstAndFollowItsAspect() {
        val example = CarPlayStreamConfig(1600, 600, 100, 50, 65)
        assertEquals(1600, example.width)
        assertEquals(600, example.height)
        val scaled = example.copy(scalePercent = 125)
        assertEquals(752, scaled.height)
        assertEquals(2008, scaled.width)
        val store = MemorySettingsStore()
        scaled.save(store)
        assertEquals(scaled, CarPlayStreamConfig.read(store))
    }

    @Test fun invalidSettingsAndInvalidScaledDimensionsAreRejected() {
        val store = MemorySettingsStore()
        store.put("carplay.stream.config.v2", "1280,720,100,100,80")
        assertEquals(CarPlayStreamConfig(), CarPlayStreamConfig.read(store))
        assertThrows(IllegalArgumentException::class.java) {CarPlayStreamConfig(320,240,25)}
        assertThrows(IllegalArgumentException::class.java) {CarPlayStreamConfig(3840,2160,150)}
        assertThrows(IllegalArgumentException::class.java) {CarPlayStreamConfig(markerYPercent=96)}
    }
}
