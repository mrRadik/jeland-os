package ru.jeland.os

import android.app.Activity
import android.app.Instrumentation
import android.content.*
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.desaysv.ivi.vdb.event.id.carlan.bean.VDNetworkStatus
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ru.jeland.os.core.*
import ru.jeland.os.data.*
import ru.jeland.os.navigation.findJePlayMapService
import ru.jeland.os.ui.*
import ru.jeland.os.ui.theme.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File

@RunWith(AndroidJUnit4::class)
class ConnectivityInstrumentation {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private fun container()=(ui.activity.application as JelandApplication).container
    @Before fun portraitDemo() {
        ui.runOnIdle {container().car.useVehicle(false)}
        ui.waitUntil(5000){ui.onAllNodes(isRoot()).fetchSemanticsNodes().singleOrNull()?.boundsInRoot?.let {it.height>it.width}==true}
    }
    private fun capture(name:String) {
        ui.waitForIdle();android.os.SystemClock.sleep(350)
        val folder=File(ui.activity.getExternalFilesDir(null),"qa-0.5.0").apply {mkdirs()}
        File(folder,"$name.png").outputStream().use {ui.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG,100,it)}
    }
    @Test fun liveHeaderUpdatesWithoutInventingSignalAndFitsBothThemes() {
        var reading by mutableStateOf(ConnectivityState(wifi=true,wifiLevel=4,cellular=true,mobileLevel=3,networkType="4G",available=true,
            wifiEnabled=true,bluetoothEnabled=true,bluetoothConnected=true))
        for(dark in listOf(true,false)) {
            ui.activityRule.scenario.onActivity {it.setContent {JelandTheme(dark) {
                Column(Modifier.fillMaxSize().background(Jeland.colors.background)) {
                    JelandHeader(reading,VehicleLinkState(demo=false,connected=true))
                    WeatherWidget(WeatherState(null,"","Штатная погода",demo=false),Modifier,{})
                }
            }}}
            ui.onNodeWithTag("mobile-network-type").assertTextEquals("4G")
            ui.onNodeWithTag("bluetooth-indicator").assertContentDescriptionEquals("Bluetooth: телефон подключён")
            ui.onNodeWithTag("wifi-indicator").assertContentDescriptionEquals("Wi-Fi подключён, уровень 4")
            ui.onNodeWithText("—°",substring=true).assertIsDisplayed();ui.onNodeWithText("+8°",substring=true).assertDoesNotExist()
            for(tag in listOf("mobile-network-type","bluetooth-indicator","wifi-indicator")) {
                val header=ui.onNodeWithTag("jeland-header").fetchSemanticsNode().boundsInRoot
                val icon=ui.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
                assertTrue("Header clips $tag",header.contains(icon.topLeft)&&header.contains(icon.bottomRight))
            }
            capture("native-weather-header-${if(dark)"dark"else"light"}")
        }
        ui.runOnIdle {reading=ConnectivityState(available=true,wifiEnabled=false,bluetoothEnabled=false,bluetoothConnected=false)}
        ui.onNodeWithTag("mobile-network-type").assertTextEquals("—")
        ui.onNodeWithTag("wifi-indicator").assertDoesNotExist()
        ui.onNodeWithTag("bluetooth-indicator").assertDoesNotExist()
        ui.runOnIdle {reading=ConnectivityState(available=true,wifiEnabled=true,bluetoothEnabled=true,bluetoothConnected=false)}
        ui.onNodeWithTag("wifi-indicator").assertDoesNotExist()
        ui.onNodeWithTag("bluetooth-indicator").assertDoesNotExist()
        capture("radios-off")
    }
    @Test fun carButtonDispatchesToNativeSettingsInsteadOfDemoCarPage() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val monitor=instrumentation.addMonitor(IntentFilter(Settings.ACTION_SETTINGS),Instrumentation.ActivityResult(Activity.RESULT_OK,null),true)
        try {
            assertFalse("This test targets local BlueStacks, not a head unit",container().nativeApps.settingsAvailable)
            ui.onNodeWithTag("nav-car").performClick()
            ui.waitUntil(5000){monitor.hits==1}
            ui.onNodeWithTag("vehicle-status-card").assertIsDisplayed()
            ui.onNodeWithTag("car-tab-quick").assertDoesNotExist()
            assertFalse(container().nativeApps.engineeringAvailable)
            ui.onNodeWithTag("quick-engineering").performClick()
            ui.onNodeWithText("Инженерное меню недоступно на этом устройстве.").assertIsDisplayed()
            assertEquals("Engineering must not fall back to settings",1,monitor.hits)
            ui.onNodeWithTag("nav-settings").performClick()
            ui.onNodeWithTag("settings-tab-development").performScrollTo().performClick()
            ui.onNodeWithTag("open-demo-car").performScrollTo().performClick()
            ui.onNodeWithTag("car-tab-quick").assertExists()
        } finally {instrumentation.removeMonitor(monitor)}
    }
    @Test fun oemParcelUsesExactReadOrderAndIsReadOnly() {
        val p=Parcel.obtain()
        try {
            p.writeByte(1.toByte());p.writeByte(1.toByte());p.writeString("4G");p.writeByte(0.toByte());p.writeInt(3)
            p.writeString("discarded IP");p.writeString("discarded VPN");p.writeString("READ")
            p.writeInt(0);p.writeInt(0);p.writeInt(10)
            val end=p.dataPosition();p.setDataPosition(0)
            val state=VDNetworkStatus.CREATOR.createFromParcel(p)
            assertTrue(state.connected);assertTrue(state.registered);assertEquals("4G",state.type);assertEquals(3,state.level)
            assertEquals(end,p.dataPosition())
            assertThrows(UnsupportedOperationException::class.java){state.writeToParcel(p,0)}
        } finally {p.recycle()}
    }
    @Test fun phoneConnectionOpensStockDeviceManagementOrSystemBluetooth() {
        val native=NativeApps.phoneConnectionIntent()
        assertEquals(ComponentName("com.desaysv.setting","com.desaysv.setting.ui.activity.SettingActivity"),native.component)
        assertEquals("com.desaysv.setting.ACTION_LINK_DEVICE_SETTING",native.action)
        val action=if(container().nativeApps.settingsAvailable)native.action!! else Settings.ACTION_BLUETOOTH_SETTINGS
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val monitor=instrumentation.addMonitor(IntentFilter(action),Instrumentation.ActivityResult(Activity.RESULT_OK,null),true)
        try {
            ui.onNodeWithTag("nav-settings").performClick()
            ui.onNodeWithTag("settings-phone-connection").performScrollTo().performClick()
            ui.waitUntil(5000){monitor.hits==1}
        } finally {instrumentation.removeMonitor(monitor)}
    }
    @Test fun carPlayMapIsOptionalAndCoMapsOpensByDefault() {
        ui.runOnIdle {container().navigation.carPlay.select(false)}
        val mapService = findJePlayMapService(ui.activity)
        val arguments = InstrumentationRegistry.getArguments()
        arguments.getString("expectedJePlayPackage")?.let { expected ->
            assertEquals(expected, mapService?.packageName ?: "absent")
        }
        ui.onNodeWithTag("nav-navigation").performClick()
        ui.onNodeWithTag("comaps-navigation-screen").assertIsDisplayed()
        ui.onNodeWithTag("climate-bar").assertIsDisplayed()
        val carPlay = ui.onNodeWithTag("navigation-mode-carplay")
        if (mapService != null) {
            carPlay.assertIsNotSelected().performClick()
            ui.onNodeWithTag("carplay-navigation-screen").assertIsDisplayed()
            ui.onNodeWithTag("climate-bar").assertIsDisplayed()
            if (arguments.getString("checkCarPlayWaiting") == "true") {
                val waiting = ui.onNodeWithTag("carplay-map-waiting")
                ui.waitUntil(5000) { ui.onAllNodesWithTag("carplay-map-waiting").fetchSemanticsNodes().isNotEmpty() }
                waiting.assertIsDisplayed()
                ui.onNodeWithTag("carplay-map-viewport").assertDoesNotExist()
                ui.runOnIdle { container().vehicle.simulateOpening(VehicleOpening.FRONT_LEFT) }
                ui.onNodeWithTag("vehicle-event-notice").assertIsDisplayed()
                waiting.assertIsDisplayed()
                ui.runOnIdle { container().vehicle.closeAllOpenings() }
                ui.onNodeWithTag("vehicle-event-notice").assertDoesNotExist()
                waiting.assertIsDisplayed()
                ui.onNodeWithTag("carplay-map-viewport").assertDoesNotExist()
            }
            if (arguments.getString("checkCarPlayLiveOverlay") == "true") assertDoorWarningOverCarPlay()
            ui.onNodeWithTag("navigation-mode-comaps").performClick()
            ui.onNodeWithTag("comaps-navigation-screen").assertIsDisplayed()
        } else {
            carPlay.assertDoesNotExist()
            ui.onNodeWithTag("navigation-mode-comaps").assertDoesNotExist()
        }
    }

    @Test fun carPlayCalibrationStaysHiddenUntilConfirmed() {
        org.junit.Assume.assumeTrue(ui.activity.packageName=="ru.jeland.os.jeplaytest")
        ui.onNodeWithTag("nav-settings").performClick()
        ui.onNodeWithTag("settings-tab-navigation").performClick()
        val advanced=ui.onNodeWithTag("carplay-advanced")
        val apply=ui.onNodeWithTag("carplay-source-apply")
        val reset=ui.onNodeWithTag("carplay-frame-reset")
        advanced.assertIsDisplayed()
        apply.assertDoesNotExist()
        reset.assertDoesNotExist()
        advanced.performClick()
        ui.onNodeWithTag("carplay-advanced-cancel").performClick()
        apply.assertDoesNotExist()
        advanced.performClick()
        ui.onNodeWithTag("carplay-advanced-confirm").performClick()
        ui.onNodeWithTag("carplay-source-960x1280").assertIsSelected()
        apply.assertExists()
        reset.assertExists()
        advanced.performClick()
        apply.assertDoesNotExist()
        reset.assertDoesNotExist()
    }

    @Test fun sharedCarPlaySourceFollowsNavigationIntoWidgets() {
        org.junit.Assume.assumeTrue(ui.activity.packageName=="ru.jeland.os.jeplaytest")
        val repository=container().preferences
        val previous=repository.state.value
        val stream=container().navigation.carPlay
        val previousSource=stream.selected.value
        fun waitForMap(tag:String) {
            ui.waitUntil(10_000){ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()}
            ui.onNodeWithTag(tag).assertIsDisplayed()
        }
        try {
            ui.runOnIdle {
                repository.change(previous.copy(style=DashboardStyle.CLASSIC,clusterDesign=ClusterDesign.CLASSIC,
                    clusterNavigationMode=ClusterNavigationMode.MAP))
                stream.select(false)
            }
            ui.onNodeWithTag("nav-navigation").performClick()
            ui.onNodeWithTag("navigation-mode-carplay").performClick()
            waitForMap("carplay-map-viewport")
            ui.onNodeWithTag("nav-home").performClick()
            waitForMap("carplay-map-home")
            ui.onNodeWithTag("nav-settings").performClick()
            ui.onNodeWithTag("settings-tab-cluster").performClick()
            ui.onNodeWithTag("open-cluster-preview").performScrollTo().performClick()
            waitForMap("carplay-map-cluster")
        }finally {
            ui.runOnIdle {stream.select(previousSource);repository.change(previous)}
        }
    }

    private fun assertDoorWarningOverCarPlay() {
        val viewport = ui.onNodeWithTag("carplay-map-viewport")
        ui.waitUntil(5000) { ui.onAllNodesWithTag("carplay-map-viewport").fetchSemanticsNodes().isNotEmpty() }
        val bounds = viewport.fetchSemanticsNode().boundsInRoot
        val x = bounds.center.x.toInt()
        val y = bounds.center.y.toInt()
        val firstMapRow = bounds.top.toInt() + 4
        val mapRows = firstMapRow until firstMapRow + 32
        val criticalWarning = ui.onNodeWithTag("vehicle-motion-warning")
        val fixtureColor = android.graphics.Color.rgb(176,0,176)
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        // Capture the composed display, including the native surface and popup window.
        fun screenshot() = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("screencap -p"))
            .use { BitmapFactory.decodeStream(it) }
        var paintedRows = emptyList<Int>()
        ui.waitUntil(5000) { screenshot()?.let { frame ->
            try {
                paintedRows = mapRows.filter { frame.getPixel(x,it)==fixtureColor }
                paintedRows.isNotEmpty()&&frame.getPixel(x,y)==fixtureColor
            } finally { frame.recycle() }
        } == true }
        try {
            ui.runOnIdle {
                VehicleOpening.entries.forEach(container().vehicle::simulateOpening)
                container().vehicle.simulateMoving(true)
            }
            criticalWarning.assertIsDisplayed()
            viewport.assertIsDisplayed()
            val frame = requireNotNull(screenshot())
            try {
                assertEquals(fixtureColor,frame.getPixel(x,y))
                assertTrue("The warning should be visible over the map",paintedRows.any {
                    frame.getPixel(x,it)!=fixtureColor
                })
            } finally { frame.recycle() }
        } finally {
            ui.runOnIdle {
                container().vehicle.closeAllOpenings()
                container().vehicle.simulateMoving(false)
            }
        }
        criticalWarning.assertDoesNotExist()
        viewport.assertIsDisplayed()
    }
    @Test fun weatherModeSwitchRemovesDemoAndNeverLaunchesOrRequestsNetwork() {
        var launches=0
        var weatherGpsAccesses=0
        val context=object:ContextWrapper(ui.activity.applicationContext) {
            override fun getApplicationContext():Context=this
            override fun startActivity(intent:Intent){launches++}
            override fun getSystemService(name:String):Any? {if(name==Context.LOCATION_SERVICE)weatherGpsAccesses++;return super.getSystemService(name)}
        }
        val link=MutableStateFlow(VehicleLinkState(demo=true))
        val native=NativeApps(context)
        assertFalse(native.weatherAvailable)
        val weather=ExistingWeatherRepository(native,MockWeatherRepository(MemorySettingsStore()),link)
        runBlocking {
            assertTrue(withTimeout(3000){weather.state.first {it.demo}}.demo)
            link.value=VehicleLinkState(demo=false)
            val live=withTimeout(3000){weather.state.first {!it.demo}}
            assertNull(live.temperature);assertEquals("",live.city);weather.useCity("Do not fetch")
            assertNull(weather.state.value.temperature)
        }
        assertEquals(0,launches)
        assertFalse(native.openWeather());assertEquals(0,launches)
        assertFalse(native.openEngineering());assertEquals(0,launches)
        val engineering=NativeApps.engineeringIntent()
        assertEquals("com.desaysv.engmode",engineering.component!!.packageName)
        assertEquals("com.desaysv.engmode.MainActivity",engineering.component!!.className)
        assertEquals(Intent.ACTION_MAIN,engineering.action)
        assertTrue(engineering.hasCategory(Intent.CATEGORY_LAUNCHER))
        assertNull(engineering.extras)
        assertTrue(native.openSettings());assertEquals(1,launches)
        assertEquals("com.desaysv.setting.ui.activity.SettingActivity",NativeApps.settingsIntent().component!!.className)
        assertEquals("com.liontech.weather.SplashActivity",NativeApps.weatherIntent().component!!.className)
        @Suppress("DEPRECATION") val permissions=context.packageManager.getPackageInfo(context.packageName,4096).requestedPermissions.orEmpty()
        // Foreground GPS is now needed by our navigation, not by the weather adapter.
        assertEquals("Weather must not request the location service",0,weatherGpsAccesses)
        for(p in listOf("INTERNET","CHANGE_WIFI_STATE","BLUETOOTH_SCAN","ACCESS_BACKGROUND_LOCATION","SYSTEM_ALERT_WINDOW"))assertFalse(p,permissions.contains("android.permission.$p"))
    }
    @Test fun radioObserverSurvivesMissingAutomotiveHardwareAndStops() {
        val journal=mutableListOf<String>()
        val radio=AndroidConnectivityRepository(ui.activity.applicationContext){journal.add(it)}
        ui.runOnIdle {radio.start();radio.start()}
        ui.waitUntil(5000){radio.state.value.available}
        ui.runOnIdle {radio.stop()}
        val snapshot=radio.state.value
        android.os.SystemClock.sleep(500)
        assertEquals(snapshot,radio.state.value)
        assertTrue(journal.none {it.contains("SSID")||it.contains("MAC")})
        ui.runOnIdle {radio.start();radio.stop()}
    }
}
