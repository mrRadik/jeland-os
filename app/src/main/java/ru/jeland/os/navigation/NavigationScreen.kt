package ru.jeland.os.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.jeland.os.localization.LocalizedIcon as Icon
import ru.jeland.os.localization.LocalizedText as Text
import ru.jeland.os.core.Maneuver
import ru.jeland.os.navigation.comaps.CoMapsScreen
import ru.jeland.os.navigation.comaps.CoMapsClusterSurface
import ru.jeland.os.navigation.comaps.CoMapsWidget
import ru.jeland.os.ui.Control
import ru.jeland.os.ui.Panel
import ru.jeland.os.ui.theme.Jeland
import ru.jeland.os.ui.theme.JIcons

@Composable fun FullNavigationScreen(repository: OfflineNavigationRepository, dark: Boolean, mapVisible: Boolean) {
    val jePlay = rememberJePlayMapService()
    val carPlaySelected by repository.carPlay.selected.collectAsStateWithLifecycle()
    var setup by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    if (setup) CarPlaySetup { setup = false }
    val showCarPlay = jePlay != null && carPlaySelected
    val screenState = rememberSaveableStateHolder()

    BackHandler(showCarPlay) { repository.carPlay.select(false) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (jePlay != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Control("CoMaps", Modifier.weight(1f).testTag("navigation-mode-comaps"), selected = !showCarPlay) {
                    repository.carPlay.select(false)
                }
                Control("CarPlay", Modifier.weight(1f).testTag("navigation-mode-carplay"), selected = showCarPlay) {
                    repository.carPlay.select(true)
                }
                Control("Настройка CarPlay", Modifier.weight(1f)) { setup = true }
            }
        } else {
            Control("Как подключить CarPlay", Modifier.fillMaxWidth()) { setup = true }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (jePlay != null && carPlaySelected) CarPlayNavigationScreen(repository, jePlay, mapVisible)
            else screenState.SaveableStateProvider("comaps") { CoMapsScreen(repository, dark) }
        }
    }
}

@Composable fun OfflineNavigationWidget(repository:OfflineNavigationRepository,dark:Boolean,modifier:Modifier,framed:Boolean=true,onClick:()->Unit) {
    val content: @Composable (Modifier)->Unit = { area ->
        SharedNavigationMap(repository, area, CarPlayMapTarget.HOME, onClick = onClick) {
            CoMapsWidget(repository, dark, it, framed = false, onClick = onClick)
        }
    }
    if (framed) Panel(modifier) { content(Modifier.fillMaxSize()) } else content(modifier)
}

@Composable internal fun NavigationClusterSurface(repository:OfflineNavigationRepository,dark:Boolean,modifier:Modifier,
    guidance:Boolean,mapFirst:Boolean=false,projection:Boolean=false,compact:Boolean=false) {
    SharedNavigationMap(repository,modifier,CarPlayMapTarget.CLUSTER,secondaryDisplay=projection) {
        CoMapsClusterSurface(repository,dark,it,guidance,mapFirst=mapFirst,projection=projection,compact=compact)
    }
}

@Composable internal fun navigationFieldColors()=OutlinedTextFieldDefaults.colors(
    focusedTextColor=Jeland.colors.text,unfocusedTextColor=Jeland.colors.text,cursorColor=Jeland.colors.accent,
    focusedBorderColor=Jeland.colors.accent,unfocusedBorderColor=Jeland.colors.outline,
    focusedLabelColor=Jeland.colors.accent,unfocusedLabelColor=Jeland.colors.muted)

@Composable internal fun navigationManeuverIcon(state:ru.jeland.os.core.NavigationState)=when {
    state.instruction.startsWith("Вы прибыли")||state.instruction=="Место назначения"->JIcons.Destination
    state.instruction.contains("разверн",ignoreCase=true)->JIcons.UTurn
    state.instruction.contains("кругов",ignoreCase=true)||state.instruction.contains("кольц",ignoreCase=true)->JIcons.Roundabout
    state.maneuver==Maneuver.LEFT->JIcons.TurnLeft
    state.maneuver==Maneuver.RIGHT->JIcons.TurnRight
    else->JIcons.Straight
}

@Composable internal fun NavigationManeuverSymbol(state:ru.jeland.os.core.NavigationState,modifier:Modifier=Modifier) {
    BoxWithConstraints(modifier,contentAlignment=Alignment.Center) {
        Icon(navigationManeuverIcon(state),null,Modifier.fillMaxSize(),tint=Jeland.colors.accent)
        state.roundaboutExit?.let {exit->
            Text("$exit",Modifier.background(Jeland.colors.background,CircleShape).padding(horizontal=4.dp,vertical=1.dp)
                .testTag("navigation-roundabout-exit"),color=Jeland.colors.accent,fontSize=(maxWidth.value*.32f).sp)
        }
    }
}

@Composable private fun CarPlaySetup(close: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = close,
        title = { Text("Навигация через JePlay") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("1. Установите JePlay на головное устройство и подключите iPhone к CarPlay.")
                Text("2. В JePlay откройте «Настройки → Дополнительно». Разрешите делиться картой с другими лаунчерами. Отключите собственный вывод JePlay на приборку.")
                Text("3. В Jeland OS выберите «Навигация → CarPlay». Переподключите iPhone для применения настроек карты.")
                androidx.compose.foundation.Image(
                    androidx.compose.ui.res.painterResource(ru.jeland.os.R.drawable.jeplay_site),
                    "Скачать JePlay", Modifier.size(156.dp))
                Text("https://jeplay.ru/")
            }
        },
        confirmButton = { Control("Понятно") { close() } }
    )
}
