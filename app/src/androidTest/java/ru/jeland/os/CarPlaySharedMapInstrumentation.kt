package ru.jeland.os

import android.graphics.Color
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.widget.LinearLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import ru.jeland.os.navigation.CARPLAY_MAP_DISPLAY_NAME
import ru.jeland.os.navigation.CarPlayFrameOptions
import ru.jeland.os.navigation.CarPlayStreamConfig
import ru.jeland.os.navigation.JePlayConfigResult
import ru.jeland.os.navigation.JePlayFrameView
import ru.jeland.os.navigation.JePlayMapStatus
import ru.jeland.os.navigation.JePlayMapStream
import ru.jeland.os.navigation.findJePlayMapService

@RunWith(AndroidJUnit4::class)
class CarPlaySharedMapInstrumentation {
    @Test fun settingsCanSendSourceBeforeOpeningAWidget() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(context.packageName=="ru.jeland.os.jeplaytest")
        val service=checkNotNull(findJePlayMapService(context))
        val manager=context.getSystemService(DisplayManager::class.java)
        val stream=JePlayMapStream(context,ru.jeland.os.core.MemorySettingsStore())
        val config=CarPlayStreamConfig(1600,600,100,50,65)
        val source=config.bundle()
        assertEquals(setOf("widthPixels","heightPixels","scalePercent","markerXPercent","markerYPercent"),source.keySet())
        assertEquals(1600,source.getInt("widthPixels"))
        assertEquals(600,source.getInt("heightPixels"))
        assertEquals(100,source.getInt("scalePercent"))
        assertEquals(50,source.getInt("markerXPercent"))
        assertEquals(65,source.getInt("markerYPercent"))
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        try {
            instrumentation.runOnMainSync {stream.applySourceConfig(service,config)}
            await(15_000){stream.configResult.value!=JePlayConfigResult.SENDING}
            assertEquals(JePlayConfigResult.ACCEPTED,stream.configResult.value)
            assertFalse(stream.selected.value)
            await(5000){manager.displays.none {it.name==CARPLAY_MAP_DISPLAY_NAME}}
            assertTrue(manager.displays.none {it.name==CARPLAY_MAP_DISPLAY_NAME})
        }finally {instrumentation.runOnMainSync {stream.close()}}
    }

    @Test fun oneEmbedFeedsTwoIndependentOutputs() {
        // The separate JePlay mock build supplies a moving map through the standard EMBED_MAP API.
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue("Run with the JePlay mock client",context.packageName=="ru.jeland.os.jeplaytest")
        val manager=context.getSystemService(DisplayManager::class.java)
        fun sourceDisplays()=manager.displays.filter {it.name==CARPLAY_MAP_DISPLAY_NAME}.map {it.displayId}
        val service=checkNotNull(findJePlayMapService(context)) {"Install the JePlay mock first"}
        lateinit var stream:JePlayMapStream
        var oldSelection=false
        var cleanup:(()->Unit)?=null
        lateinit var root:LinearLayout
        lateinit var first:JePlayFrameView
        lateinit var second:JePlayFrameView
        ActivityScenario.launch(MainActivity::class.java).use {scenario->
            try {
                scenario.onActivity {activity->
                    stream=(activity.application as JelandApplication).container.navigation.carPlay
                    oldSelection=stream.selected.value
                    stream.select(true)
                    root=LinearLayout(activity).apply {orientation=LinearLayout.VERTICAL}
                    first=JePlayFrameView(activity,stream,service,CarPlayFrameOptions())
                    second=JePlayFrameView(activity,stream,service,CarPlayFrameOptions(fill=false,framesPerSecond=10))
                    root.addView(first,LinearLayout.LayoutParams(-1,0,1f))
                    root.addView(second,LinearLayout.LayoutParams(-1,0,1f))
                    cleanup={root.removeAllViews();stream.select(oldSelection)}
                    activity.setContentView(root)
                }
                await(15_000){stream.status.value==JePlayMapStatus.STREAMING}
                assertEquals(JePlayMapStatus.STREAMING,stream.status.value)
                var bothRendered=false
                await(5_000){
                    scenario.onActivity {
                        fun showsMap(view:JePlayFrameView):Boolean {
                            val image=view.bitmap?:return false
                            val colors=listOf(image.getPixel(image.width/2,image.height/2),image.getPixel(image.width/3,image.height/3))
                            image.recycle()
                            return colors.any {Color.red(it)+Color.green(it)+Color.blue(it)>50}
                        }
                        bothRendered=showsMap(first)&&showsMap(second)
                    }
                    bothRendered
                }
                assertTrue("Both outputs must contain video frames",bothRendered)
                val source=sourceDisplays().single()
                scenario.onActivity {root.removeView(first)}
                SystemClock.sleep(650)
                assertEquals(listOf(source),sourceDisplays())
                assertEquals(JePlayMapStatus.STREAMING,stream.status.value)
                scenario.onActivity {root.removeView(second)}
                await(5_000){sourceDisplays().isEmpty()}
                assertTrue("Virtual map display must close when its last consumer leaves",sourceDisplays().isEmpty())
            }finally {
                scenario.onActivity {cleanup?.invoke()}
            }
        }
    }

    private fun await(timeout:Long,condition:()->Boolean) {
        val deadline=SystemClock.elapsedRealtime()+timeout
        while(!condition()&&SystemClock.elapsedRealtime()<deadline)SystemClock.sleep(75)
    }
}
