package ru.jeland.os.core.automation

import ru.jeland.os.core.*
import java.util.UUID

/** OEM INFO/74 (0=stopped, 1=running), corroborated by recorded power/engine transitions.
 * Android resume, accessory mode, stale packets and RPM hypotheses are NOT engine starts.
 * First attachment can confirm an already running engine; the durable cycle ID prevents replay.
 */
class AutomationEngineStartGate(private val store:SettingsStore) {
    private fun persist(key:String,value:String) {
        if(store is DurableSettingsStore)store.putDurable(key,value)else store.put(key,value)
    }
    private val storedCycle=store.string(ACTIVE,"")
    var cycleId=storedCycle.substringBefore('|').takeIf {it.isNotBlank()};private set
    private var cycleEngineOffMillis=storedCycle.substringAfter('|',"").toLongOrNull()?.takeIf {it>=0}
    private var lastStopWall=store.string(STOPPED_AT,"").toLongOrNull()
    private var sawRunning=false
    private var last:Long?=null
    private var since:Long?=null
    private var startWall:Long?=null
    private var stoppedSince:Long?=null
    val confirmationSince get() = since ?: stoppedSince?.takeIf { cycleId != null || sawRunning }
    val needsConfirmation get() = confirmationSince != null
    fun interrupted(){last=null;since=null;startWall=null;stoppedSince=null}
    fun vehicleSlept(wallMillis:Long?=System.currentTimeMillis()){
        if(cycleId!=null||sawRunning) {
            persist(STOPPED_AT,wallMillis?.toString().orEmpty())
            lastStopWall=wallMillis
        }
        if(cycleId!=null)persist(ACTIVE,"")
        cycleId=null;cycleEngineOffMillis=null;sawRunning=false;interrupted()
    }
    fun boot(identity:String?) {
        if(identity.isNullOrBlank())return
        val previous=store.string(BOOT,"")
        if(previous==identity)return
        if(previous.isNotEmpty())vehicleSlept(null)
        persist(BOOT,identity)
    }
    fun engineOffMillis(wallMillis:Long):Long? {
        if(cycleId!=null)return cycleEngineOffMillis
        val stoppedAt=lastStopWall?:return null
        return ((startWall?:wallMillis)-stoppedAt).takeIf {it>=0}
    }
    fun sample(engine:Int?,power:Int?,at:Long,now:Long,enabled:Boolean=true,wallMillis:Long=System.currentTimeMillis()):String? {
        if(engine !in listOf(0,1)||now-at !in 0..15_000||at<0){interrupted();return null}
        if(last!=null&&at<=last!!)return null
        if(last!=null&&at-last!!>10_000)interrupted()
        last=at
        if(engine==0) {
            since=null;startWall=null
            // Start-stop or a stall with ignition on does not rearm comfort commands.
            if(power==0) {
                if(stoppedSince==null)stoppedSince=at
                if(at-stoppedSince!!>=1500&&(cycleId!=null||sawRunning)) {
                    vehicleSlept(wallMillis-(now-stoppedSince!!))
                }
            }else stoppedSince=null
            return null
        }
        sawRunning=true
        stoppedSince=null
        if(cycleId!=null||!enabled){since=null;return null}
        if(since==null){since=at;startWall=wallMillis-(now-at);return null}
        if(at-since!!<1000)return null
        val id=UUID.randomUUID().toString()
        val offMillis=engineOffMillis(wallMillis)
        persist(ACTIVE,if(offMillis!=null)"$id|$offMillis"else id)
        cycleId=id;cycleEngineOffMillis=offMillis
        since=null;startWall=null
        return id
    }
    companion object {
        private const val ACTIVE="automation.engineStart.active"
        private const val STOPPED_AT="automation.engineStart.stoppedAt"
        private const val BOOT="automation.engineStart.boot"
    }
}
