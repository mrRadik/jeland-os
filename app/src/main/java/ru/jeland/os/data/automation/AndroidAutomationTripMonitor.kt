package ru.jeland.os.data.automation

import android.content.*
import android.os.*
import android.provider.Settings
import com.desaysv.ivi.vdb.*
import com.desaysv.ivi.vdb.event.VDEvent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import ru.jeland.os.core.*
import ru.jeland.os.core.automation.*
import java.util.concurrent.Executors

/** Reads motion/power only; a newly durably claimed trip is delivered once to the live coordinator. */
class AndroidAutomationTripMonitor(context:Context,private val store:SettingsStore,
    private val link:StateFlow<VehicleLinkState>,private val report:(String)->Unit={},
    private val onTripStarted:(AutomationSession)->Unit={},private val onInvalidated:()->Unit={},
    private val onSpeed:(VehicleSpeedSample,Long,Boolean)->Unit={_,_,_->},
    private val onSpeedUnavailable:()->Unit={},
    private val onTripEnded:()->Unit={},
    initialTripAutoStart:Boolean=false,
    private val onEngineSample:(Int?,Int?,Long)->Unit={_,_,_->},
    private val onEngineUnavailable:()->Unit={},
    private val onVehicleSleeping:()->Unit={},
    private val confirmEngine:()->Unit={}) {
    private val app=context.applicationContext
    private val main=Handler(Looper.getMainLooper())
    private val worker=Executors.newSingleThreadExecutor {r->Thread(r,"Automation-trip-read").apply {isDaemon=true}}
    private val gate=AutomationTripGate(store)
    private val engineGate=AutomationEngineStartGate(store)
    @Volatile private var foreground=false
    @Volatile private var recordingTrip=false
    private var tripAutoStart=initialTripAutoStart
    private var lastNativeSpeedAt=Long.MIN_VALUE/2
    private var lastGaugeSpeedAt=Long.MIN_VALUE/2
    private var usingGaugeSpeed=false
    private val gaugeSpeed=CarInfoTripSpeed(app,main,worker,report) {sample,wall->
        if(wantsGauge()&&sample.atMillis-lastNativeSpeedAt>TripMeter.MAX_TRIP_GAP_MS){
            if(!usingGaugeSpeed){
                usingGaugeSpeed=true
                onSpeedUnavailable()
                gate.interrupted()
                report("TRIP_CARINFO_SPEED using=119")
            }
            lastGaugeSpeedAt=sample.atMillis
            onSpeed(sample,wall,true)
            if(automationConnected()&&enabled)observeMovement(sample,wall)
        }
    }
    private val speedRetry=object:Runnable {
        override fun run() {
            if(!wantsGauge())return
            gaugeSpeed.start()
            if(speedBinder?.isBinderAlive!=true||!binding)checkConnection()
            main.postDelayed(this,5000)
        }
    }
    private fun automationConnected()=foreground&&!link.value.demo&&link.value.connected
    private fun wantsSpeed()=!link.value.demo&&(recordingTrip||automationConnected())
    private fun wantsGauge()=!link.value.demo&&(recordingTrip||(tripAutoStart||enabled)&&automationConnected())

    private fun updateSpeedWatch() {
        main.removeCallbacks(speedRetry)
        if(wantsGauge()){
            gaugeSpeed.start()
            main.postDelayed(speedRetry,5000)
        }else{
            gaugeSpeed.stop()
            if(usingGaugeSpeed||!wantsSpeed())onSpeedUnavailable()
            usingGaugeSpeed=false
            lastGaugeSpeedAt=Long.MIN_VALUE/2
        }
    }

    fun setTripRecording(value:Boolean) {
        recordingTrip=value
        updateSpeedWatch()
        if(value)checkConnection()
    }

    fun setTripAutoStart(value:Boolean) {
        tripAutoStart=value
        updateSpeedWatch()
        if(value)checkConnection()
    }
    private var binding=false
    private var carState:IVDBus?=null
    @Volatile private var speedBinder:IBinder?=null
    private var connecting=false
    private var lastLiveSpeedEvent=Long.MIN_VALUE
    private var lastPowerMode:Int?=null
    @Volatile private var lastSpeedLogAt=Long.MIN_VALUE/2
    @Volatile private var enabled=store.string(LIVE_ENABLED,"true")=="true"
    private val mutable=MutableStateFlow(AutomationTripState(enabled,gate.phase,gate.tripId))
    val state=mutable.asStateFlow()
    init {
        val boot=runCatching {Settings.Global.getInt(app.contentResolver,Settings.Global.BOOT_COUNT).toString()}.getOrNull()
        runCatching {gate.boot(boot);engineGate.boot(boot)}
            .onFailure {publish("Ошибка сохранения состояния поездки; автоматических действий нет.")}
        CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate).launch {
            link.map {it.demo to it.connected}.distinctUntilChanged().collect {
                if(link.value.demo&&recordingTrip)onTripEnded()
                updateSpeedWatch()
                checkConnection()
            }
        }
        CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate).launch {
            link.collect {state->
                if(!foreground||state.demo||!state.connected){engineGate.interrupted();onEngineUnavailable();return@collect}
                observeEngine(state)
            }
        }
    }
    private var confirmationSample: Long? = null
    private fun observeEngine(state:VehicleLinkState) {
        val now=SystemClock.elapsedRealtime()
        val sample=state.raw[VdsKey(VerifiedVehicleProtocol.INFO,74)]?:return
        val wallMillis=System.currentTimeMillis()
        val power=state.raw[VdsKey(VerifiedVehicleProtocol.INFO,13)]?.takeIf {now-it.receivedMillis in 0..15_000}?.values?.singleOrNull()
        onEngineSample(sample.values?.singleOrNull(),power,sample.receivedMillis)
        val wasRunning=engineGate.cycleId!=null
        runCatching {engineGate.sample(sample.values?.singleOrNull(),power,sample.receivedMillis,now,enabled,wallMillis)}
            .onSuccess {id->
                val pending = engineGate.confirmationSince
                if (pending != confirmationSample) {
                    confirmationSample = pending
                    if (pending != null) confirmEngine()
                }
                if(wasRunning&&engineGate.cycleId==null){
                    onTripEnded()
                    gate.vehicleSlept() // Confirmed engine + ignition OFF also ends the movement cycle, even before HU sleep.
                    onInvalidated();publish("Двигатель и зажигание выключены. Ожидаем следующий запуск.")
                }
                if(id!=null) {
                    publish("Работа двигателя подтверждена. Выполняем сценарии запуска двигателя один раз.")
                    onTripStarted(AutomationSession(java.util.UUID.fromString(id),wallMillis,LaunchEvent.ENGINE_START,
                        engineGate.engineOffMillis(wallMillis)))
                }
            }.onFailure {publish("Не удалось сохранить цикл двигателя. Автоматические команды не запускаются.")}
    }
    private fun publish(detail:String) {
        val next=AutomationTripState(enabled,gate.phase,gate.tripId,detail)
        if(mutable.value==next)return
        mutable.value=next
        report("AUTOMATION_TRIP phase=${gate.phase} enabled=$enabled trip=${gate.tripId} $detail")
    }
    fun setEnabled(value:Boolean) {
        enabled=value;store.put(LIVE_ENABLED,value.toString());gate.interrupted()
        updateSpeedWatch()
        if(!value){onInvalidated();publish("Автоматический запуск выключен. Ручной запуск доступен.")}
        else publish("Автоматический запуск включён. Ожидаем событие, выбранное в сценарии.")
        checkConnection()
    }
    fun resume(){foreground=true;updateSpeedWatch();checkConnection()}
    fun pause(){foreground=false;onEngineUnavailable();updateSpeedWatch();onInvalidated();gate.interrupted();engineGate.interrupted();if(enabled)publish("Приложение в фоне. Подтверждённые циклы сохранены, отправка остановлена.")}
    private val speedCallback=object:IVDBusCallback.Stub() {
        override fun onVDBusCallback(value:VDEvent?){speedEvent(value,false)}
        override fun onVDBusNotify(value:VDEvent?){speedEvent(value,false)}
    }
    private fun speedEvent(event:VDEvent?,initial:Boolean) {
        if(event?.id!=519||!wantsSpeed())return
        val received=SystemClock.elapsedRealtime()
        val wallTime=System.currentTimeMillis()
        val sourceTime=event.timeMillis
        val sample=runCatching {
            val bundle=event.payload?:return@runCatching null
            if(bundle.getBoolean("IS_NULL",false))return@runCatching null
            val raw=bundle.getDoubleArray("DoubleVector")?.singleOrNull()?:return@runCatching null
            val decoded=VehicleSpeedSample.fromVds(raw,sourceTime,received,wallTime)
            if(received-lastSpeedLogAt>=1000){
                lastSpeedLogAt=received
                report("AUTOMATION_SPEED eventTime=$sourceTime received=$received initial=$initial value=$raw accepted=${decoded!=null}")
            }
            decoded
        }.getOrNull()
        main.post {
            if(!wantsSpeed())return@post
            if(sample!=null){
                if(sample.atMillis<=lastLiveSpeedEvent)return@post
                if(!initial){
                    lastLiveSpeedEvent=sample.atMillis
                    lastNativeSpeedAt=sample.atMillis
                    if(usingGaugeSpeed){
                        usingGaugeSpeed=false
                        onSpeedUnavailable()
                        gate.interrupted()
                    }
                }
                val sampleWallTime=wallTime-(received-sample.atMillis)
                if(!usingGaugeSpeed)onSpeed(sample,sampleWallTime,!initial)
            }else if(!initial&&!recentGaugeSpeed())onSpeedUnavailable()
            if(!automationConnected()||!enabled)return@post
            if(usingGaugeSpeed)return@post
            // A cached/polled moving value cannot prove a new trip, nor erase live confirmation.
            if(initial&&sample!=null&&kotlin.math.abs(sample.metresPerSecond)>.2)return@post
            if(sample==null){gate.interrupted();publish("Нет корректного свежего значения скорости; действий нет.");return@post}
            observeMovement(sample,wallTime)
        }
    }
    private fun observeMovement(sample:VehicleSpeedSample,wallTime:Long) {
        val previous=gate.phase
        val result=runCatching {gate.speed(sample.metresPerSecond,sample.atMillis,SystemClock.elapsedRealtime())}
        if(result.isFailure){gate.interrupted();publish("Ошибка сохранения начала поездки. Сценарии не запускаются.");return}
        val id=result.getOrNull()
        if(id!=null){
            publish("Начало поездки подтверждено. Выполняем подходящие сценарии один раз.")
            onTripStarted(AutomationSession(java.util.UUID.fromString(id),wallTime,LaunchEvent.MOVEMENT,
                engineGate.engineOffMillis(wallTime)))
        }else if(gate.phase!=previous)publish(when(gate.phase) {
            TripStartPhase.READY->"Остановка зафиксирована. Ждём начала движения."
            TripStartPhase.CONFIRMING->"Подтверждаем устойчивое движение: от 5,4 км/ч, не менее 2,5 с."
            TripStartPhase.WAIT_STOP->"Ждём достоверной остановки; открытие приложения на ходу не является стартом."
            TripStartPhase.STARTED->"Поездка уже подтверждена. Остановка и переподключение её не повторяют."
        })
    }
    private fun recentGaugeSpeed()=wantsGauge()&&
        SystemClock.elapsedRealtime()-lastGaugeSpeedAt<=TripMeter.MAX_TRIP_GAP_MS
    private val powerCallback=object:IVDBusCallback.Stub() {
        override fun onVDBusCallback(value:VDEvent?){powerEvent(value)}
        override fun onVDBusNotify(value:VDEvent?){powerEvent(value)}
    }
    private fun powerEvent(event:VDEvent?,initial:Boolean=false) {
        val mode=runCatching {if(event?.id==196609)event.payload?.getInt("status",-1)else null}.getOrNull()
        main.post {
            val previous=lastPowerMode
            if(mode!=null&&mode>=0)lastPowerMode=mode
            if(!initial&&mode in listOf(26,40))onTripEnded()
            if(mode in listOf(26,40)&&previous !in listOf(26,40)) {
                onVehicleSleeping()
                onInvalidated()
                runCatching {gate.vehicleSlept();engineGate.vehicleSlept(System.currentTimeMillis().takeUnless {initial})}
                    .onSuccess {publish("Штатная система подтвердила сон ГУ. Ждём следующего запуска.")}
                    .onFailure {publish("Завершение поездки не сохранено; повторный запуск не разрешаем.")}
            }
        }
    }
    private val powerConnection=object:ServiceConnection {
        override fun onServiceConnected(name:ComponentName,binder:IBinder) {
            carState=IVDBus.Stub.asInterface(binder)
            val current=carState
            worker.execute {runCatching {
                current?.subscribe(intArrayOf(196609),android.os.Process.myPid(),app.packageName,powerCallback)
                powerEvent(current?.get(VDEvent(196609,Bundle())),initial=true)
            }.onFailure {main.post {if(enabled)publish("Состояние сна ГУ недоступно. Завершение поездки автоматически не угадываем.")}}}
        }
        override fun onServiceDisconnected(name:ComponentName){carState=null}
        override fun onBindingDied(name:ComponentName) {
            carState=null
            if(binding)runCatching {app.unbindService(this)}
            binding=false
        }
    }
    private fun checkConnection() {
        if(!automationConnected()){
            onInvalidated();gate.interrupted()
            publish("Нужен активный режим ГУ и связь с автомобилем. Открытие приложения ничего не запускает.")
        }
        if(!wantsSpeed())return
        if(!binding)runCatching {
            binding=app.bindService(Intent("action.desaysv.ivi.vds.carstate.SERVICE").setComponent(ComponentName(
                "com.desaysv.ivi.vds.carstate","com.desaysv.ivi.vds.carstate.service.CarStateService")),powerConnection,Context.BIND_AUTO_CREATE)
        }.onFailure {publish("Штатное состояние питания недоступно; поездка не сбрасывается по догадке.")}
        if(connecting)return
        connecting=true
        worker.execute {
            val result=runCatching {
                val binder=Class.forName("android.os.ServiceManager").getMethod("checkService",String::class.java)
                    .invoke(null,"com.desaysv.ivi.vds.vehicle.service.VehicleService") as? IBinder
                    ?:error("VehicleService unavailable")
                check(binder.interfaceDescriptor=="com.desaysv.ivi.vdb.IVDBus")
                val bus=IVDBus.Stub.asInterface(binder)
                if(speedBinder!==binder){bus.subscribe(intArrayOf(519),android.os.Process.myPid(),app.packageName,speedCallback);speedBinder=binder}
                speedEvent(bus.get(VDEvent(519,Bundle())),true)
            }
            main.post {connecting=false
                if(result.isFailure){
                    report("AUTOMATION_TRIP_SOURCE_UNAVAILABLE ${result.exceptionOrNull()?.javaClass?.simpleName}")
                    if(!recentGaugeSpeed()) {
                        onSpeedUnavailable();gate.interrupted()
                        publish("Штатная скорость недоступна. Начало поездки не подтверждено.")
                    }
                }else if(!usingGaugeSpeed&&gate.phase==TripStartPhase.WAIT_STOP) {
                    publish("Подключён штатный канал скорости. Ждём остановки и устойчивого движения.")
                }
            }
        }
    }
    companion object {const val LIVE_ENABLED="automation.live.enabled"}
}
