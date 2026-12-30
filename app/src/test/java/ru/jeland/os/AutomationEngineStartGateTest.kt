package ru.jeland.os

import org.junit.Assert.*
import org.junit.Test
import ru.jeland.os.core.*
import ru.jeland.os.core.automation.*

class AutomationEngineStartGateTest {
    @Test fun restartConfirmedByRegularPollWithoutReplayingOnReconnect() {
        val store=MemorySettingsStore()
        val gate=AutomationEngineStartGate(store)
        fun sample(engine:Int, at:Long) = gate.sample(engine,engine*4,at,at,wallMillis=10000+at)
        assertNull(sample(1,0))
        val first=sample(1,1700)
        assertNotNull(first)
        assertNull(sample(0,3000))
        assertNull(sample(0,3000))
        assertEquals(first,gate.cycleId)
        assertNull(sample(0,8000))
        assertNull(gate.cycleId)
        assertNull(sample(1,9000))
        val second=sample(1,14000)
        assertNotNull(second)
        assertNotEquals(first,second)
        assertEquals(6000L,gate.engineOffMillis(24000))
        val restored=AutomationEngineStartGate(store)
        assertNull(restored.sample(1,4,15000,15000))
        assertNull(restored.sample(1,4,20000,20000))
        assertEquals(second,restored.cycleId)
    }

    @Test fun accessoryAwakeAndMissingDataNeverStartHeaters() {
        val gate=AutomationEngineStartGate(MemorySettingsStore())
        for(i in 0..10){assertNull(gate.sample(0,1,i*5000L,i*5000L));assertNull(gate.sample(null,4,i*5000L,i*5000L))}
        assertNull(gate.cycleId)
    }
    @Test fun twoFreshDistinctRunningReadingsConfirmOneCycle() {
        val gate=AutomationEngineStartGate(MemorySettingsStore())
        assertNull(gate.sample(1,4,0,0));assertNull(gate.sample(1,4,0,1000));assertNull(gate.sample(1,4,500,500))
        val id=gate.sample(1,4,1500,1500);assertNotNull(id)
        repeat(10){assertNull(gate.sample(1,4,5000L+it*5000,5000L+it*5000));assertEquals(id,gate.cycleId)}
    }
    @Test fun resumeReconnectProcessRestartAndStartStopDoNotRepeat() {
        val store=MemorySettingsStore();val gate=AutomationEngineStartGate(store)
        gate.sample(1,4,0,0);val id=gate.sample(1,4,5000,5000)
        gate.interrupted();assertNull(gate.sample(1,4,10000,10000))
        gate.sample(0,4,15000,15000);gate.sample(0,4,20000,20000)
        assertNull(gate.sample(1,4,25000,25000))
        assertEquals(id,AutomationEngineStartGate(store).cycleId)
    }
    @Test fun headUnitRebootRearmsWithoutUsingAnOldParkingDuration() {
        val store=MemorySettingsStore()
        store.put("automation.engineStart.stoppedAt","1000")
        val before=AutomationEngineStartGate(store)
        before.boot("12")
        before.sample(1,4,0,0,wallMillis=2000)
        val first=before.sample(1,4,1000,1000,wallMillis=3000)
        assertNotNull(first)
        AutomationEngineStartGate(store).apply {boot("12");assertEquals(first,cycleId)}

        val rebooted=AutomationEngineStartGate(store)
        rebooted.boot("13")
        assertNull(rebooted.cycleId)
        assertNull(rebooted.sample(1,4,0,0,wallMillis=10000))
        val next=rebooted.sample(1,4,1000,1000,wallMillis=11000)
        assertNotNull(next)
        assertNotEquals(first,next)
        assertNull(rebooted.engineOffMillis(11000))
    }
    @Test fun confirmedEngineAndIgnitionOffOrRealSleepRearm() {
        val gate=AutomationEngineStartGate(MemorySettingsStore())
        gate.sample(1,4,0,0);val first=gate.sample(1,4,5000,5000)
        gate.sample(0,0,10000,10000);assertNotNull(gate.cycleId)
        gate.sample(0,0,15000,15000);assertNull(gate.cycleId)
        gate.sample(1,4,20000,20000);val next=gate.sample(1,4,25000,25000)
        assertNotNull(next);assertNotEquals(first,next)
        gate.vehicleSlept();assertNull(gate.cycleId)
    }
    @Test fun oldFutureUnknownAndSingleSpikeNeverConfirm() {
        for(value in listOf(-1,2,7,255)) {
            val gate=AutomationEngineStartGate(MemorySettingsStore())
            assertNull(gate.sample(value,4,0,0));assertNull(gate.sample(value,4,5000,5000))
        }
        val gate=AutomationEngineStartGate(MemorySettingsStore())
        assertNull(gate.sample(1,4,0,16000));assertNull(gate.sample(1,4,17000,16000))
        gate.sample(1,4,20000,20000);gate.sample(0,4,25000,25000)
        assertNull(gate.sample(1,4,30000,30000));assertNull(gate.cycleId)
    }
    @Test fun parkingDurationIsMeasuredUntilRestartAndPersistsForTheWholeCycle() {
        val store=MemorySettingsStore()
        var gate=AutomationEngineStartGate(store)
        val wall=1_800_000_000_000L
        fun sample(engine:Int,power:Int,at:Long)=gate.sample(engine,power,at,at,wallMillis=wall+at)
        sample(1,4,1_000)
        assertNotNull(sample(1,4,2_000))
        assertNull(gate.engineOffMillis(wall+2_000))

        // A long drive and a short stop still count as a quick restart.
        val stop=3_600_000L
        sample(0,0,stop)
        sample(0,0,stop+2_000)
        sample(0,0,stop+4_000)
        gate.vehicleSlept(wall+stop+5_000)
        gate=AutomationEngineStartGate(store)
        val restart=stop+1_199_900L
        sample(1,4,restart)
        assertEquals(1_199_900L,gate.engineOffMillis(wall+restart))
        assertNotNull(sample(1,4,restart+1_000))
        gate=AutomationEngineStartGate(store)
        assertEquals(1_199_900L,gate.engineOffMillis(wall+restart+3_600_000))

        val secondStop=restart+3_600_000
        sample(0,0,secondStop)
        sample(0,0,secondStop+2_000)
        val nextStart=secondStop+1_200_000
        sample(1,4,nextStart)
        assertNotNull(sample(1,4,nextStart+1_000))
        assertEquals(1_200_000L,gate.engineOffMillis(wall+nextStart+1_000))
    }
    @Test fun initialParkedStateAndLegacyCycleDoNotInventAnOffDuration() {
        val gate=AutomationEngineStartGate(MemorySettingsStore())
        gate.sample(0,0,0,0,wallMillis=10_000)
        gate.sample(0,0,2_000,2_000,wallMillis=12_000)
        assertNull(gate.engineOffMillis(13_000))
        gate.sample(1,4,3_000,3_000,wallMillis=13_000)
        assertNotNull(gate.sample(1,4,4_000,4_000,wallMillis=14_000))
        gate.vehicleSlept(15_000)
        gate.sample(1,4,6_000,6_000,wallMillis=16_000)
        assertNotNull(gate.sample(1,4,7_000,7_000,wallMillis=17_000))
        assertEquals(1_000L,gate.engineOffMillis(17_000))

        val store=MemorySettingsStore()
        store.put("automation.engineStart.active","legacy-id|skip")
        val legacy=AutomationEngineStartGate(store)
        assertEquals("legacy-id",legacy.cycleId)
        assertNull(legacy.engineOffMillis(18_000))
    }
    @Test fun disabledAutoNeverClaimsAndPersistenceFailureNeverEmits() {
        val gate=AutomationEngineStartGate(MemorySettingsStore())
        gate.sample(1,4,0,0,false);gate.sample(1,4,5000,5000,false);assertNull(gate.cycleId)
        val store=object:DurableSettingsStore {
            override fun string(key:String,default:String)=default
            override fun put(key:String,value:String)=Unit
            override fun putDurable(key:String,value:String){error("disk full")}
        }
        val failed=AutomationEngineStartGate(store);failed.sample(1,4,0,0)
        assertTrue(runCatching {failed.sample(1,4,5000,5000)}.isFailure);assertNull(failed.cycleId)
    }
}
