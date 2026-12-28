package ru.jeland.os.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.jeland.os.BuildConfig
import ru.jeland.os.core.*
import ru.jeland.os.navigation.StrelkaRoadAlertsSettings
import ru.jeland.os.navigation.CarPlayMapSettings
import ru.jeland.os.ui.cluster.AccentColorPicker
import ru.jeland.os.ui.cluster.ClusterColorSettings
import ru.jeland.os.ui.cluster.ClusterDesignSettings
import ru.jeland.os.ui.cluster.ClusterTools
import ru.jeland.os.ui.theme.Jeland
import ru.jeland.os.ui.theme.jelandPalette

private enum class SettingsTab(val title:String) {
    SYSTEM("Система"), APPEARANCE("Оформление"), NAVIGATION("Навигация"),
    CLUSTER("Приборная панель"), DEVELOPMENT("Разработка")
}

@Composable fun SettingsScreen(s:UiState,model:MainViewModel,show:(Popup)->Unit,onClusterPreview:()->Unit={},onDemoVehicle:()->Unit={}) {
    var selected by rememberSaveable {mutableStateOf(SettingsTab.SYSTEM)}
    val tabs=SettingsTab.entries.filter {it!=SettingsTab.DEVELOPMENT||BuildConfig.DEMO_FEATURES}
    val scrollStates=rememberSaveableStateHolder()
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        SectionTitle("Настройки")
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup().testTag("settings-tabs"),
            horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            for(tab in tabs)Control(tab.title,Modifier.height(48.dp).testTag("settings-tab-${tab.name.lowercase()}"),
                selected=selected==tab){selected=tab}
        }
        scrollStates.SaveableStateProvider(selected.name) {
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                .testTag("settings-scroll").padding(bottom=Jeland.space.large),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                when(selected) {
                    SettingsTab.SYSTEM->SystemSettings(model)
                    SettingsTab.APPEARANCE->AppearanceSettings(s,model,onClusterPreview)
                    SettingsTab.NAVIGATION-> {
                        CarPlayMapSettings(model.dependencies.navigation)
                        Panel(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(22.dp)){StrelkaRoadAlertsSettings(model.dependencies.navigation.roadAlerts)}
                        }
                    }
                    SettingsTab.CLUSTER-> {
                        ClusterDesignSettings(s,onClusterPreview)
                        ClusterTools(s,model)
                    }
                    SettingsTab.DEVELOPMENT->if(BuildConfig.DEMO_FEATURES)Panel(Modifier.fillMaxWidth()) {Column(Modifier.padding(22.dp)) {
                        VehicleConnectionPanel(s,model)
                        Control("Симулятор автомобиля",Modifier.testTag("settings-debug")){show(Popup.DEBUG)}
                        if(s.car.demo)Control("DEMO-панель автомобиля",Modifier.testTag("open-demo-car"),onClick=onDemoVehicle)
                    }}
                }
            }
        }
    }
}

@Composable private fun SystemSettings(model:MainViewModel) {
    val startup by model.startup.collectAsStateWithLifecycle()
    LanguageSettings(model)
    Control("Подключение телефона",Modifier.fillMaxWidth().testTag("settings-phone-connection"),
        onClick=model::openPhoneConnection)
    SystemStartupSettings(startup,model::setSystemStartup,model::openStartupPermission)
    AppUpdateSettings(model.dependencies.updates)
    if(!BuildConfig.DEMO_FEATURES)Panel(Modifier.fillMaxWidth()) {
        Box(Modifier.padding(22.dp)){LogExportPanel(model)}
    }
    Panel(Modifier.fillMaxWidth()) {Column(Modifier.padding(22.dp)){PermissionSettings(model)}}
    Panel(Modifier.fillMaxWidth()) {Column(Modifier.padding(22.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        SectionTitle("Jeland OS",BuildConfig.VERSION_NAME)
        Control("Повторить начальную настройку",Modifier.fillMaxWidth().testTag("repeat-setup")){model.dependencies.firstRun.reopen()}
    }}
}

@Composable private fun AppearanceSettings(s:UiState,model:MainViewModel,onClusterPreview:()->Unit) {
    val preferences=model.dependencies.preferences
    val prefs=s.preferences
    val clusterColors:@Composable (Modifier)->Unit={modifier->
        Column(modifier,verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Label("Палитра приборной панели")
            if(prefs.clusterDesign!=ClusterDesign.ORIGINAL) {
                ClusterColorSettings(prefs,ClusterDriveMode.read(s.car,SystemClock.elapsedRealtime()),preferences::change)
            }else Label("Цвет можно выбрать для оформления Jeland OS.",small=true,muted=true)
        }
    }
    ClusterDesignSettings(s,onClusterPreview)
    Panel(Modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(20.dp)) {
            if(maxWidth>=650.dp)Row(horizontalArrangement=Arrangement.spacedBy(22.dp)) {
                HeadUnitPalette(s,model,Modifier.weight(1f))
                clusterColors(Modifier.weight(1f))
            }else Column(verticalArrangement=Arrangement.spacedBy(16.dp)) {
                HeadUnitPalette(s,model,Modifier.fillMaxWidth())
                clusterColors(Modifier.fillMaxWidth())
            }
        }
    }
    Panel(Modifier.fillMaxWidth()) {Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        SectionTitle("Оформление ГУ")
        AppearancePicker(s,model)
    }}
    if(prefs.style!=DashboardStyle.FREE)Panel(Modifier.fillMaxWidth()) {Column(Modifier.padding(24.dp)) {
        SectionTitle("Главный экран")
        SettingsToggle("Топливо","Уровень и объём до полного бака",prefs.showFuel,Modifier.testTag("setting-fuel")){
            preferences.change(preferences.state.value.let {it.copy(showFuel=!it.showFuel)})
        }
        SettingsToggle("Состояние автомобиля","Кузов и давление в шинах",prefs.showTires,Modifier.testTag("setting-tires")){
            preferences.change(preferences.state.value.let {it.copy(showTires=!it.showTires)})
        }
        SettingsToggle("Избранные приложения","Четыре ярлыка на главной",prefs.showFavorites,Modifier.testTag("setting-favorites")){
            preferences.change(preferences.state.value.let {it.copy(showFavorites=!it.showFavorites)})
        }
    }}
}

@Composable private fun HeadUnitPalette(state:UiState,model:MainViewModel,modifier:Modifier) {
    val prefs=state.preferences
    val repo=model.dependencies.preferences
    val color=prefs.headUnitAccent?.let {Color(if(state.dark)it.darkArgb else it.lightArgb)}
        ?:jelandPalette(state.dark,prefs.style).accent
    var picker by rememberSaveable {mutableStateOf(false)}
    Column(modifier,verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Label("Палитра ГУ")
        SettingsToggle("Синхронизировать палитры","ГУ использует цвет приборной панели",prefs.synchronizePalettes,
            Modifier.testTag("head-unit-palette-sync")){
            repo.change(repo.state.value.let {it.copy(synchronizePalettes=!it.synchronizePalettes)})
        }
        if(!prefs.synchronizePalettes) {
            Box(Modifier.fillMaxWidth()) {
                Control("Выбрать цвет",Modifier.fillMaxWidth().testTag("head-unit-color-open")){picker=true}
                Box(Modifier.align(Alignment.CenterEnd).padding(end=14.dp).size(22.dp).background(color,CircleShape)
                    .border(1.dp,Jeland.colors.outline,CircleShape))
            }
            if(prefs.headUnitAccent!=null)Control("Цвет по умолчанию",Modifier.fillMaxWidth().testTag("head-unit-color-reset")){
                repo.change(repo.state.value.copy(headUnitAccent=null))
            }
        }
    }
    if(picker&&!prefs.synchronizePalettes)AccentColorPicker(prefs.headUnitAccent?.darkArgb?:ClusterAccent.CYAN.darkArgb,
        "Цвет головного устройства","head-unit",onDismiss={picker=false}) {argb->
        repo.change(repo.state.value.copy(headUnitAccent=ClusterAccent.custom(argb)))
        picker=false
    }
}
