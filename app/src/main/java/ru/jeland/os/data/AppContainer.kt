package ru.jeland.os.data

import android.content.Context
import ru.jeland.os.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.asStateFlow
import ru.jeland.os.core.automation.*

class AndroidSettingsStore(context: Context) : DurableSettingsStore {
    private val prefs=context.applicationContext.getSharedPreferences("jelandos_mock_only",Context.MODE_PRIVATE)
    override fun string(key: String, default: String)=prefs.getString(key,default) ?: default
    override fun put(key: String, value: String) { prefs.edit().putString(key,value).apply() }
    override fun putDurable(key:String,value:String){check(prefs.edit().putString(key,value).commit()){"Settings marker not persisted"}}
}
/** Constructor DI keeps mock implementations replaceable without a service locator in UI. */
class AppContainer(context: Context,automationDatabaseOverride:ru.jeland.os.data.automation.AutomationDatabase?=null,settingsStoreOverride:SettingsStore?=null) {
    private val store:SettingsStore=settingsStoreOverride?:AndroidSettingsStore(context)
    val firstRun=FirstRunSettings(store)
    private val routing=VehicleRouting(context,store)
    val car=routing.session
    init {if(ru.jeland.os.BuildConfig.LOCAL_DEMO)car.useVehicle(false)}
    val startup=SystemStartup(context,store,car::recordIntegration,wakeControl={WakeStartupService.sync(context,it)})
    val assistantAvatar=OemAssistantAvatar(context,car::recordIntegration)
    val vehicle: VehicleRepository=routing.vehicle
    val climate: ClimateRepository=routing.climate
    val seats: SeatRepository=routing.seats
    // The test session has its own permissions. The vehicle link stays in DEMO.
    private val mediaLink = if (ru.jeland.os.BuildConfig.JEPLAY_MOCK)
        kotlinx.coroutines.flow.MutableStateFlow(VehicleLinkState(demo=false, writesEnabled=true))
        else car.link
    val media: MediaRepository=ru.jeland.os.data.media.VehicleMediaRepository(store,mediaLink,
        ru.jeland.os.data.media.OemPhoneMusicTransport(context,car::recordIntegration),car::recordIntegration)
    val nativeApps=NativeApps(context,car::recordIntegration)
    val cameras=OemCameraLauncher(context,car::recordIntegration,
        {car.link.value.let {!it.demo&&it.connected&&it.writesEnabled}},car::openCameras)
    val weather: WeatherRepository=ExistingWeatherRepository(nativeApps,MockWeatherRepository(store),car.link)
    // A native map session is shared by the full-screen tab and the home widget.
    val navigation=ru.jeland.os.navigation.OfflineNavigationRepository(context)
    val theme: ThemeRepository=PersistentThemeRepository(store)
    val dayNight=AndroidDayNightProvider(context,car.link,car::recordIntegration)
    val cluster: ClusterBridge=MockClusterBridge()
    val apps=AndroidAppsRepository(context,store)
    val connectivity:ConnectivityRepository=AndroidConnectivityRepository(context,car::recordIntegration)
    val preferences:InterfaceRepository=PersistentInterfaceRepository(store)
    val updateNews=ru.jeland.os.data.updates.UpdateNewsRepository(store,ru.jeland.os.BuildConfig.VERSION_CODE.toLong(),car::recordIntegration)
    val updates=ru.jeland.os.data.updates.AppUpdateManager(context,store,car::recordIntegration)
    private val automationScope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val automationJobs=mutableSetOf<Job>()
    val automationDatabase=automationDatabaseOverride?:ru.jeland.os.data.automation.AutomationDatabase.open(context,
        store.string("automation.engineStart.restartIntervalMinutes","0").toIntOrNull()?:0)
    val automations=ru.jeland.os.data.automation.RoomAutomationRepository(automationDatabase)
    val automationTemperature=ru.jeland.os.data.automation.LiveAutomationTemperatureRepository(car.link,automationScope)
    val automationSessions=ru.jeland.os.core.automation.AutomationSessionTracker(automations)
    val trips=TripJournal(context.applicationContext)
    val automationTrip=ru.jeland.os.data.automation.AndroidAutomationTripMonitor(context,store,car.link,car::recordIntegration,
        ::startAutomationTrip,{automationJobs.toList().forEach {it.cancel()}},
        onSpeed={sample, wall, live ->
            if(trips.speed(sample, wall, live))TripRecordingService.start(context, automatic=true)
        },onSpeedUnavailable=trips::signalLost,
        onTripEnded={if(trips.state.value.recording)TripRecordingService.finish(context)},
        initialTripAutoStart=trips.state.value.autoStart,
        onEngineSample={engine, ignition, at ->
            if(trips.engine(engine, ignition, at)&&trips.state.value.recording)TripRecordingService.finish(context)
        },onEngineUnavailable=trips::engineUnavailable,onVehicleSleeping=trips::vehicleSlept)

    val clusterProjection=ru.jeland.os.data.cluster.ClusterProjection(context.applicationContext,preferences,car::recordIntegration)
    internal val clusterReadouts=ClusterReadoutCache()
    init {clusterProjection.start()}
    private val dashboardOwners=mutableSetOf<Any>()
    private val dashboardVisibility=kotlinx.coroutines.flow.MutableStateFlow(false)
    val dashboardVisible=dashboardVisibility.asStateFlow()
    private var mediaClock:Job?=null
    fun acquireDashboard(owner:Any):Boolean {
        if(!dashboardOwners.add(owner))return false
        dashboardVisibility.value=true
        if(dashboardOwners.size!=1)return false
        mediaClock=automationScope.launch {while(true){delay(1000);media.tick()}}
        return true
    }
    fun releaseDashboard(owner:Any):Boolean {
        if(!dashboardOwners.remove(owner)||dashboardOwners.isNotEmpty())return false
        dashboardVisibility.value=false;mediaClock?.cancel();mediaClock=null
        return true
    }

    fun setTripAutoStart(value:Boolean) {
        trips.setAutoStart(value)
        automationTrip.setTripAutoStart(value)
    }
    val automationEngine=ru.jeland.os.core.automation.AutomationEngine(automations,automationTemperature,
        LiveAutomationActionExecutor(car::executeAutomation))
    private fun startAutomationTrip(session:AutomationSession) {
        val job=automationScope.launch(start=CoroutineStart.LAZY) {
            try {
                automations.setCurrent(session)
                val result=automationEngine.onSessionStarted(session)
                car.recordIntegration("AUTOMATION_TRIP_DONE trip=${session.id} repeated=${result.repeated} results=${result.runs.map {it.status}}")
            }catch(cancelled:CancellationException){throw cancelled}
            catch(e:Exception){car.recordIntegration("AUTOMATION_TRIP_ERROR trip=${session.id} ${e.javaClass.simpleName}; no retry")}
        }
        automationJobs+=job
        job.invokeOnCompletion {automationJobs.remove(job)}
        job.start()
    }
}
