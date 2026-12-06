package ru.jeland.os.ui.cluster

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import ru.jeland.os.core.*
import ru.jeland.os.data.cluster.CLUSTER_SELF_TEST_MILLIS
import ru.jeland.os.data.cluster.ClusterSelfTest
import ru.jeland.os.localization.localized
import ru.jeland.os.localization.LocalizedText as Text
import ru.jeland.os.ui.theme.Jeland
import androidx.compose.ui.unit.sp

private val selfTestCommonIndicators=setOf(2,3,7,8,17,21,22,23,27,32,84,107,123,137)
private val selfTestIndicators=listOf(
    setOf(4,18,20,24,26,36,38,42,45,50,58,70),
    setOf(5,19,37,39,41,44,52,60,71,104,145,151,216),
    setOf(6,18,34,35,36,38,40,43,54,59,72,140,152,217),
).map {phase->ClusterIndicatorCatalog.definitions.filter {it.bit in selfTestCommonIndicators||it.bit in phase}}
/** Exercise the normal cluster layout with representative vehicle states. */
@Composable internal fun ClusterSelfTestArtwork(test:ClusterSelfTest,design:ClusterDesign,dark:Boolean,accent:ClusterAccent,modifier:Modifier) {
    val phaseLength=CLUSTER_SELF_TEST_MILLIS/3
    val startedAt=test.endsAt-CLUSTER_SELF_TEST_MILLIS
    val phase by produceState(0,startedAt) {
        while(true) {
            val elapsed=(SystemClock.elapsedRealtime()-startedAt).coerceAtLeast(0)
            value=(elapsed/phaseLength).toInt().coerceIn(0,2)
            if(elapsed>=CLUSTER_SELF_TEST_MILLIS)break
            delay((value+1)*phaseLength-elapsed)
        }
    }
    val sample=when(phase) {
        0->ClusterPanelState(speed=0.0,rpm=850.0,gear="P",coolantCondition=ClusterCoolantCondition.COLD,
            message=ClusterMessageCatalog.find(43),driveMode=ClusterDriveMode.ECO)
        1->ClusterPanelState(speed=36.0,rpm=2_250.0,gear="D",coolantCondition=ClusterCoolantCondition.HOT,
            message=ClusterMessageCatalog.find(9),driveMode=ClusterDriveMode.COMFORT)
        else->ClusterPanelState(speed=60.0,rpm=2_600.0,gear="D",coolantCondition=ClusterCoolantCondition.NORMAL,
            cruise=ClusterCruise(true,true,60),driveMode=ClusterDriveMode.SPORT,
            navigation=NavigationState(demo=false,active=true,destination="",distanceToManeuver=300,street=""))
    }.copy(indicators=selfTestIndicators[phase],lamps=setOf(ClusterLamp.LEFT,ClusterLamp.RIGHT),
        fuel=.58,rangeKm=330.0,outside=18.0,odometer=2100.0,coolantLevel=if(phase==1).95 else .4,
        tripKm=12.8,tripMillis=1_020_000L,consumption=8.2,demo=true)
    val road=if(phase==2)RoadAlert("cluster-self-test","Камера 60 км/ч",localized("Пример уведомления"),startedAt,test.endsAt)else null
    val colors=Jeland.colors
    Column(modifier.background(colors.panel,RoundedCornerShape(14.dp)).padding(14.dp)
        .testTag("cluster-indicator-diagnostics"),horizontalAlignment=Alignment.CenterHorizontally,
        verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text("Самодиагностика ПП",Modifier.testTag("cluster-self-test-title"),color=colors.text,fontSize=20.sp)
        val phaseLabel=when(phase) {
            0->"Показания и информационное сообщение"
            1->"Критическое предупреждение"
            else->"Навигация и дорожное уведомление"
        }
        Text(phaseLabel,color=colors.muted,fontSize=14.sp)
        ClusterArtwork(sample,design,dark,"12:00",Modifier.fillMaxWidth().aspectRatio(1920f/720f)
            .testTag("cluster-self-test-phase-$phase"),accent=accent,startupAt=startedAt,roadAlert=road,
            navigationMode=ClusterNavigationMode.GUIDANCE)
    }
}
