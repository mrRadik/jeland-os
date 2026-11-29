package ru.jeland.os

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import ru.jeland.os.core.*
import ru.jeland.os.ui.cluster.*
import java.io.File
import java.util.concurrent.atomic.AtomicReference

class ClusterPpsFrameInstrumentation {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()

    @Test fun coldNoticeAppearsAndClearsOnAllCustomPanels() {
        val condition=mutableStateOf(ClusterCoolantCondition.COLD)
        val design=mutableStateOf(ClusterDesign.SPORT)
        ui.runOnIdle {ui.activity.setContent {
            ClusterArtwork(ClusterPanelState(speed=18.0,rpm=1_100.0,coolantCondition=condition.value),design.value,
                true,"08:30",Modifier.fillMaxWidth().aspectRatio(1920f/720f))
        }}
        for(layout in listOf(ClusterDesign.CLASSIC,ClusterDesign.SPORT,ClusterDesign.NAVIGATION)) {
            ui.runOnIdle {design.value=layout;condition.value=ClusterCoolantCondition.COLD}
            ui.onNodeWithTag("cluster-readout-notices").assertContentDescriptionEquals("Двигатель холодный")
            ui.runOnIdle {condition.value=ClusterCoolantCondition.NORMAL}
            ui.onNodeWithTag("cluster-readout-notices").assertDoesNotExist()
        }
    }

    @Test fun limiterSetSpeedChangesOnAllCustomPanels() {
        val incoming=mutableStateOf(UiState(car=VehicleLinkState(demo=false,connected=true)))
        val design=mutableStateOf(ClusterDesign.CLASSIC)
        val observed=AtomicReference<ClusterPanelState>()
        val tick=SystemClock.elapsedRealtime()
        val testContext=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context
        val gauge=testContext.assets.open("cluster-pps/field-warm.txt").bufferedReader().use {it.readText()}
            .substringBefore("__JOS_WARNINGS__")
        ui.runOnIdle {ui.activity.setContent {
            val panel=rememberClusterPanelSnapshot(incoming.value,null,null,tick)
            SideEffect {observed.set(panel)}
            ClusterArtwork(panel,design.value,true,"13:55",Modifier.fillMaxWidth().aspectRatio(1920f/720f)
                .testTag("limiter-replay"))
        }}

        val folder=File(ui.activity.getExternalFilesDir(null),"qa-cluster-limiter-replay").apply {mkdirs()}
        for(layout in listOf(ClusterDesign.CLASSIC,ClusterDesign.SPORT,ClusterDesign.NAVIGATION)) {
            ui.runOnIdle {design.value=layout}
            var previous:List<Int>?=null
            for(target in listOf(null,30,35,30)) {
                // Synthetic button outcomes in the same PPS wire format as the field capture.
                val warnings=MutableList(54){0}.apply {
                    if(target==null)this[9]=0x40 else this[8]=0x10
                    this[20]=255;this[21]=255 // No active OEM warning message in this scenario.
                }
                val packed=target?.shl(4)?:0x1fff
                val auxiliary=MutableList(54){0}.apply {this[48]=packed ushr 5;this[49]=(packed and 31) shl 3}
                val batch=ClusterPpsBatch.parse(gauge+
                    "__JOS_WARNINGS__\n"+ppsFrame("a00d",warnings)+"\n__JOS_WARNINGS_EXIT__:0\n"+
                    "__JOS_AUXILIARY__\n"+ppsFrame("a005",auxiliary)+"\n__JOS_AUXILIARY_EXIT__:0\n")
                ui.runOnIdle {
                    val telemetry=batch.telemetry(SystemClock.elapsedRealtime())
                    assertNull(telemetry.error)
                    incoming.value=incoming.value.copy(car=incoming.value.car.copy(clusterTelemetry=telemetry))
                }
                ui.waitForIdle()
                val panel=observed.get()
                assertNull(panel.message)
                val limiter=checkNotNull(panel.limiter) {"$layout limiter should be visible"}
                assertEquals("$layout target",target,limiter.targetKmh)
                val image=ui.onNodeWithTag("limiter-replay").captureToImage().asAndroidBitmap()
                val pixels=footerPixels(image)
                previous?.let {assertNotEquals("$layout target text did not redraw for $target",it,pixels)}
                previous=pixels
                val name="${layout.name.lowercase()}-${target?:"no-target"}.png"
                File(folder,name).outputStream().use {image.compress(Bitmap.CompressFormat.PNG,100,it)}
            }
        }
    }

    private fun ppsFrame(name:String,bytes:List<Int>):String =
        "[n]@$name\ndata:json:{\"len\":${bytes.size},\"data\":$bytes}"

    private fun footerPixels(bitmap:Bitmap):List<Int> = buildList {
        for(y in bitmap.height*707/768 until bitmap.height*744/768) {
            for(x in bitmap.width*1730/2048 until bitmap.width*1930/2048) add(bitmap.getPixel(x,y))
        }
    }

    @Test fun typedNativePacketsUpdateAllThreeRenderedPanels() {
        val testContext=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context
        val text=testContext.assets.open("cluster-pps/field-warm.txt").bufferedReader().use {it.readText()}
        val tick=SystemClock.elapsedRealtime()
        val incoming=mutableStateOf(UiState(car=VehicleLinkState(demo=false,connected=true)))
        val design=mutableStateOf(ClusterDesign.CLASSIC)
        val observed=AtomicReference<ClusterPanelState>()
        ui.runOnIdle {ui.activity.setContent {
            val s by incoming
            val p=rememberClusterPanelSnapshot(s,null,null,tick)
            SideEffect {observed.set(p)}
            ClusterArtwork(p,design.value,true,"13:55",Modifier.fillMaxWidth().aspectRatio(1920f/720f).testTag("pps-live-artwork"))
        }}
        ui.waitForIdle();Thread.sleep(30)
        ui.runOnIdle {
            val at=SystemClock.elapsedRealtime()
            assertTrue(at>tick)
            val parsed=ClusterPpsBatch.parse(text).telemetry(at)
            assertNull(parsed.error)
            val raw=mapOf(26 to listOf(1),72 to listOf(1,121),71 to listOf(0,0,6,204))
                .mapKeys {VdsKey(VerifiedVehicleProtocol.INFO,it.key)}.mapValues {RawVehicleSample(it.value,at)}
            incoming.value=incoming.value.copy(car=incoming.value.car.copy(raw=raw,clusterTelemetry=parsed))
        }
        val folder=File(ui.activity.getExternalFilesDir(null),"qa-pps-json-v2").apply {mkdirs()}
        for(d in listOf(ClusterDesign.CLASSIC,ClusterDesign.SPORT,ClusterDesign.NAVIGATION)) {
            ui.runOnIdle {design.value=d};ui.waitForIdle()
            val p=observed.get()
            assertEquals(800.0,p.rpm!!,.001);assertEquals(0.0,p.speed!!,.001);assertNull(p.coolant)
            assertEquals("P",p.gear);assertNull(p.message);assertEquals(11,p.indicators!!.size)
            assertTrue(p.lamps.containsAll(setOf(ClusterLamp.EPB,ClusterLamp.BELT,ClusterLamp.START_STOP_UNAVAILABLE)))
            ui.onNodeWithTag("pps-live-artwork").captureToImage().asAndroidBitmap().let {bitmap->
                File(folder,"${d.name.lowercase()}.png").outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
            }
        }
        ui.runOnIdle {
            val old=SystemClock.elapsedRealtime()-4000
            incoming.value=incoming.value.copy(car=incoming.value.car.copy(clusterTelemetry=ClusterPpsBatch.parse(text).telemetry(old)))
        }
        ui.waitForIdle()
        assertEquals(ClusterConnection.STALE,observed.get().connection)
        assertEquals(800.0,observed.get().rpm!!,.001)
        assertEquals(11,observed.get().indicators!!.size)
    }
}
