package ru.jeland.os.ui.cluster

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import ru.jeland.os.core.*
import ru.jeland.os.data.cluster.CLUSTER_SELF_TEST_MILLIS
import ru.jeland.os.data.cluster.ClusterSelfTest
import ru.jeland.os.localization.LocalAppLanguage
import ru.jeland.os.localization.localized
import ru.jeland.os.localization.LocalizedText as Text
import androidx.compose.ui.unit.sp
import ru.jeland.os.ui.theme.JIcons

private val selfTestCommonIndicators=setOf(2,3,7,8,17,21,22,23,27,32,84,107,123,137)
private val selfTestIndicators=listOf(
    setOf(4,18,20,24,26,36,38,42,45,50,58,70),
    setOf(5,19,37,39,41,44,52,60,71,104,145,151,216),
    setOf(6,18,34,35,36,38,40,43,54,59,72,140,152,217),
).map {phase->ClusterIndicatorCatalog.definitions.filter {it.bit in selfTestCommonIndicators||it.bit in phase}}
private val selfTestCatalog=ClusterIndicatorCatalog.definitions.distinctBy {it.key}

/** The complete catalog stays visible while the preview cycles through representative states. */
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
    val tint=if(dark)0xFFF5FAFF.toInt()else 0xFF0D1D2A.toInt()
    val background=if(dark)Color(0xFF0A1A28)else Color(0xFFF0F6FB)
    Column(modifier.background(background,RoundedCornerShape(8.dp)).padding(8.dp)
        .testTag("cluster-indicator-diagnostics"),horizontalAlignment=Alignment.CenterHorizontally) {
        Text("Самодиагностика ПП",Modifier.testTag("cluster-self-test-title"),color=Color(tint),fontSize=16.sp)
        Text("Каталог значков · ${selfTestCatalog.size} штатных состояний",Modifier.testTag("cluster-self-test-catalog-title"),
            color=Color(tint),fontSize=12.sp)
        ClusterSelfTestIndicators(tint,Modifier.weight(1.4f).fillMaxWidth())
        Text("Пример приборки",color=Color(tint),fontSize=12.sp)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().testTag("cluster-self-test-phase-$phase")) {
            val width=minOf(maxWidth,maxHeight*(1920f/720f))
            ClusterArtwork(sample,design,dark,"12:00",Modifier.width(width).aspectRatio(1920f/720f).align(Alignment.TopCenter),
                accent=accent,startupAt=startedAt,roadAlert=road,navigationMode=ClusterNavigationMode.GUIDANCE)
        }
    }
}

/** Draw the catalog directly so mutually exclusive indicator states each get their own cell. */
@Composable private fun ClusterSelfTestIndicators(tint:Int,modifier:Modifier) {
    val resources=LocalContext.current.resources
    val assets=remember(resources){ClusterOemAssets(resources)}
    DisposableEffect(assets){onDispose {assets.close()}}
    val english=LocalAppLanguage.current=="en"
    val indicators=selfTestCatalog
    val otherIcons=remember {
        val paths=indicators.mapNotNull {it.asset}.toSet()
        ClusterOemIcon.entries.filter {it.assetPath !in paths}
    }
    val roadIcons=remember {listOf(JIcons.SpeedCamera,JIcons.Warning,JIcons.TurnRight,JIcons.Destination)}
    Canvas(modifier.clip(RoundedCornerShape(8.dp)).testTag("cluster-diagnostics-icons")) {
        val count=indicators.size+otherIcons.size+roadIcons.size
        val columns=kotlin.math.sqrt(count*size.width/size.height.coerceAtLeast(1f)).toInt().coerceIn(8,32)
        val rows=(count+columns-1)/columns
        val width=size.width/columns
        val height=size.height/rows
        val iconSize=minOf(width,height)*.73f
        drawIntoCanvas {canvas->
            indicators.forEachIndexed {index,indicator->
                val x=(index%columns+.5f)*width-iconSize/2
                val y=(index/columns+.5f)*height-iconSize/2
                assets.drawNative(canvas.nativeCanvas,indicator,x,y,iconSize,english,tint,fitVisible=true)
            }
            otherIcons.forEachIndexed {offset,icon->
                val index=indicators.size+offset
                val x=(index%columns+.5f)*width-iconSize/2
                val y=(index/columns+.5f)*height-iconSize/2
                assets.draw(canvas.nativeCanvas,icon,x,y,iconSize,neutralTint=tint,fitVisible=true)
            }
            roadIcons.forEachIndexed {offset,icon->
                val index=indicators.size+otherIcons.size+offset
                val x=(index%columns+.5f)*width-iconSize/2
                val y=(index/columns+.5f)*height-iconSize/2
                assets.drawIcon(canvas.nativeCanvas,icon,x,y,iconSize,tint)
            }
        }
    }
}
