package ru.jeland.os.ui

import ru.jeland.os.localization.LocalizedIcon as Icon

import ru.jeland.os.localization.LocalizedText as Text

import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.window.Popup as WindowPopup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.*
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.lifecycle.viewmodel.compose.viewModel
import ru.jeland.os.ui.automation.*
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import ru.jeland.os.core.*
import ru.jeland.os.ui.theme.*

enum class Popup(val wheel:Wheel?=null) {
    DRIVER,PASSENGER,CLIMATE,SHADE,WEATHER,APPS,DEBUG,FUEL,BATTERY,VEHICLE,DRIVER_TEMPERATURE,PASSENGER_TEMPERATURE,
    TIRE_FRONT_LEFT(Wheel.FRONT_LEFT),TIRE_FRONT_RIGHT(Wheel.FRONT_RIGHT),TIRE_REAR_LEFT(Wheel.REAR_LEFT),TIRE_REAR_RIGHT(Wheel.REAR_RIGHT);
    companion object {fun tire(wheel:Wheel)=entries.first {it.wheel==wheel}}
}
private data class Destination(val route:String,val title:String,val icon:ru.jeland.os.ui.theme.AppIcon)
private val destinations=listOf(
    Destination("home","Главная",JIcons.Home),Destination("music","Музыка",JIcons.MusicNote),Destination("navigation","Навигация",JIcons.Navigation),
    Destination("car","Автомобиль",JIcons.DirectionsCar),Destination("automations","Автоматизации",JIcons.Automations),
    Destination("trips","Поездки",JIcons.Trips),Destination("apps","Приложения",JIcons.Apps),Destination("settings","Настройки",JIcons.Settings))

private fun NavGraphBuilder.page(route:String,content:@Composable (NavBackStackEntry)->Unit) {
    composable(route) {entry->
        // An outgoing destination can stay composed briefly while Navigation saves its state.
        Box(Modifier.fillMaxSize().background(Jeland.colors.background)) {content(entry)}
    }
}

@Composable fun JelandApp(model:MainViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    val setup by model.dependencies.firstRun.state.collectAsStateWithLifecycle()
    val clusterOutput by model.dependencies.clusterProjection.applied.collectAsStateWithLifecycle()
    val prefs=state.preferences
    val colorMode=clusterOutput?.colorMode?:prefs.clusterColorMode
    val clusterAccent=clusterOutput?.accent?:prefs.clusterAccent
    val driveMode=if(prefs.synchronizePalettes&&colorMode==ClusterColorMode.DRIVE_MODE) {
        val car=state.car
        val mode by produceState(ClusterDriveMode.read(car,android.os.SystemClock.elapsedRealtime()),car) {
            while(true) {
                value=ClusterDriveMode.read(car,android.os.SystemClock.elapsedRealtime())
                delay(500)
            }
        }
        mode
    }else null
    val accent=if(prefs.synchronizePalettes)driveMode?.accent?:clusterAccent else prefs.headUnitAccent
    val owner=LocalLifecycleOwner.current
    DisposableEffect(owner,model) {
        val observer=LifecycleEventObserver {_,event->when(event){Lifecycle.Event.ON_RESUME->model.resume();Lifecycle.Event.ON_PAUSE->model.pause();else->Unit}}
        owner.lifecycle.addObserver(observer)
        if(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))model.resume()
        onDispose {owner.lifecycle.removeObserver(observer);model.pause()}
    }
    val original=LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scale=(maxWidth.value/1000f).coerceIn(.65f,1.8f)
        CompositionLocalProvider(LocalDensity provides Density(original.density*scale,original.fontScale)) {
            ru.jeland.os.localization.AppLocalization(setup.language.tag) {
                JelandTheme(state.dark,prefs.style,accent) {
                    if(setup.complete) {
                        JelandScaffold(state,model)
                        WhatsNewHost(model.dependencies.updateNews)
                    }else FirstRunScreen(state,model)
                }
            }
        }
    }
}
@Composable fun JelandScaffold(state:UiState,model:MainViewModel) {
    val nav=rememberNavController();val entry by nav.currentBackStackEntryAsState()
    val route=entry?.destination?.route?:"home"
    val avatar=model.dependencies.assistantAvatar
    DisposableEffect(nav,avatar) {
        val listener=androidx.navigation.NavController.OnDestinationChangedListener {_,destination,_->
            avatar.setSettingsOpen(destination.route=="settings"||destination.route=="cluster")
        }
        nav.addOnDestinationChangedListener(listener)
        onDispose {nav.removeOnDestinationChangedListener(listener);avatar.setSettingsOpen(false)}
    }
    var popupName by rememberSaveable {mutableStateOf<String?>(null)}
    val popup=popupName?.let(Popup::valueOf)
    val show:(Popup)->Unit={if(it!=Popup.DEBUG||ru.jeland.os.BuildConfig.DEMO_FEATURES)popupName=if(popupName==it.name)null else it.name}
    val navigate:(String)->Unit={to->
        popupName=null
        val closedEditor=route.startsWith("automation-edit/")&&to!="car"&&nav.popBackStack("automations",false)
        if(to=="car")model.openVehicleSettings()
        else if(to!=route&&!(to=="automations"&&closedEditor))
            nav.navigate(to){popUpTo("home"){saveState=true};launchSingleTop=true;restoreState=to!="settings"}
    }
    val c=Jeland.colors
    val home=route=="home"
    val classicHome=home&&state.preferences.style==DashboardStyle.CLASSIC
    val homeHasNativeMap=state.preferences.style!=DashboardStyle.FREE||
        state.preferences.freeLayout.widgets.any {it.kind==DashboardWidgetKind.NAVIGATION}
    val nativeMapPage=route=="navigation"||route=="cluster"||(home&&homeHasNativeMap)
    // Compose-only pages can ease into position. A new map surface needs its final viewport on the first frame.
    val pageMotion=if(nativeMapPage)snap<androidx.compose.ui.unit.Dp>()else tween(320,easing=FastOutSlowInEasing)
    val pageTop=if(classicHome)0.dp else Jeland.headerHeight
    val pageStart=if(home)0.dp else 12.dp
    val pageEnd=if(home)0.dp else 16.dp
    val animatedTop by animateDpAsState(pageTop,pageMotion,label="Page header inset")
    val animatedStart by animateDpAsState(pageStart,pageMotion,label="Page leading inset")
    val animatedEnd by animateDpAsState(pageEnd,pageMotion,label="Page trailing inset")
    val message by model.message.collectAsStateWithLifecycle()
    val vehicleNotices by model.vehicleNotices.collectAsStateWithLifecycle()
    LaunchedEffect(message) {if(message!=null){delay(4500);model.clearMessage()}}
    Column(Modifier.fillMaxSize().imePadding().background(c.background)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Row(Modifier.fillMaxSize()) {
                JelandSidebar(if(popup==Popup.APPS)"apps"else if(route.startsWith("automation-edit/"))"automations"else route,navigate,underHeader=true)
                NavHost(nav,"home",Modifier.weight(1f).fillMaxHeight().padding(
                    top=if(nativeMapPage)pageTop else animatedTop,
                    start=if(nativeMapPage)pageStart else animatedStart,
                    end=if(nativeMapPage)pageEnd else animatedEnd,bottom=10.dp
                ).testTag("screen-content-frame"),
                    enterTransition={EnterTransition.None},exitTransition={ExitTransition.None}) {
                    page("home"){HomeScreen(state,model,show,navigate)}
                    page("music"){MusicScreen(state,model)}
                    page("navigation"){NavigationScreen(state,model,mapVisible=popup==null)}
                    page("car"){VehicleScreen(state,model,show)}
                    page("trips"){TripsScreen(model.dependencies.trips,state.car.demo,model.dependencies::setTripAutoStart)}
                    page("apps"){AppsScreen(state,model)}
                    page("automations") {
                        val automationModel:AutomationViewModel=viewModel(factory=remember {AutomationViewModel.Factory(model.dependencies)})
                        AutomationsScreen(automationModel){id->nav.navigate("automation-edit/${id?:"new"}"){launchSingleTop=true}}
                    }
                    page("automation-edit/{id}") {backStack->
                        val id=checkNotNull(backStack.arguments?.getString("id"))
                        val editor:AutomationEditorViewModel=viewModel(factory=remember(id){AutomationEditorViewModel.Factory(id,model.dependencies.automations)})
                        AutomationEditorScreen(editor){nav.popBackStack()}
                    }
                    page("cluster"){ru.jeland.os.ui.cluster.ClusterPreviewScreen(state,model){
                        if(!nav.popBackStack("settings",false))nav.navigate("settings"){launchSingleTop=true}
                    }}
                    page("settings"){SettingsScreen(state,model,show,onClusterPreview={nav.navigate("cluster"){launchSingleTop=true}}){
                        nav.navigate("car"){popUpTo("home");launchSingleTop=true}
                    }}
                }
            }
            JelandHeader(state.connectivity,state.car,overHero=classicHome,showTime=!home||state.preferences.style==DashboardStyle.CLASSIC)
            if(popup!=null) {
                val inactivity=if(popup.isTransientControl)controlPanelInactivity(popup){popupName=null}else Modifier
                BackHandler {popupName=null}
                Box(Modifier.matchParentSize().background(c.scrim).clickable {popupName=null})
                Panel(Modifier.align(Alignment.BottomCenter).padding(start=Jeland.railWidth+12.dp,end=16.dp,bottom=12.dp)
                    .then(if(popup==Popup.SHADE)Modifier.widthIn(max=560.dp).fillMaxWidth()else Modifier.fillMaxWidth())
                    .heightIn(max=if(popup==Popup.CLIMATE)840.dp else 720.dp).then(inactivity).testTag("popup-${popup.name.lowercase()}")) {
                    if(popup==Popup.DRIVER_TEMPERATURE||popup==Popup.PASSENGER_TEMPERATURE) {
                        TemperatureSliderPanel(popup==Popup.DRIVER_TEMPERATURE,state,model.dependencies.climate){popupName=null}
                    } else {
                    Row(Modifier.fillMaxWidth().padding(20.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text(when(popup){Popup.DRIVER->SeatSide.DRIVER.title;Popup.PASSENGER->SeatSide.PASSENGER.title
                            Popup.CLIMATE->"Климат";Popup.SHADE->"Панорамная шторка";Popup.WEATHER->"Погода"
                            Popup.APPS->"Приложения и избранное";Popup.DEBUG->if(state.car.demo)"Симулятор автомобиля"else"Подключение автомобиля";Popup.FUEL->"Топливо"
                            Popup.BATTERY->"Аккумулятор"
                            Popup.VEHICLE->"Состояние автомобиля"
                            Popup.DRIVER_TEMPERATURE,Popup.PASSENGER_TEMPERATURE->"Температура"
                            Popup.TIRE_FRONT_LEFT,Popup.TIRE_FRONT_RIGHT,Popup.TIRE_REAR_LEFT,Popup.TIRE_REAR_RIGHT->popup.wheel!!.title},color=c.text,style=Jeland.heading,modifier=Modifier.weight(1f))
                        RoundControl(JIcons.Close,"Закрыть панель",Modifier.testTag("close-popup")){popupName=null}
                    }
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(start=22.dp,end=22.dp,bottom=22.dp)) {PopupContent(popup,state,model,show)}
                    }
                }
            }
            Box(Modifier.align(Alignment.TopCenter)
                .padding(start=Jeland.railWidth+24.dp,end=24.dp,top=Jeland.headerHeight+14.dp).fillMaxWidth(),
                contentAlignment=Alignment.TopCenter) {
                val notices: @Composable () -> Unit = {
                    Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        VehicleEventNotifications(vehicleNotices,!state.car.demo)
                        LowFuelNotification(state.vehicle.fuel)
                        if(message!=null)Panel(Modifier.clickable {model.clearMessage()}.testTag("ui-message")) {
                            Label(message!!,Modifier.padding(18.dp),small=true)
                        }
                    }
                }
                // The embedded CarPlay SurfaceView sits above the activity window on Android 11.
                if(route=="navigation")WindowPopup(
                    alignment=Alignment.TopCenter,
                    properties=PopupProperties(focusable=false,dismissOnBackPress=false,dismissOnClickOutside=false),
                    content=notices
                )else notices()
            }
        }
        ClimateBottomBar(state,model,show)
    }
}

@Composable fun JelandHeader(connection:ConnectivityState,car:VehicleLinkState=VehicleLinkState(),overHero:Boolean=false,showTime:Boolean=true) {
    val c=Jeland.colors
    var now by remember {mutableStateOf(LocalDateTime.now())}
    LaunchedEffect(Unit) {while(true){now=LocalDateTime.now();delay(1000)}}
    Row(Modifier.fillMaxWidth().height(Jeland.headerHeight).padding(end=20.dp).testTag("jeland-header"),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
        Box(Modifier.width(Jeland.railWidth),contentAlignment=Alignment.Center) {HeroOutlinedText("JELAND",fontSize=Jeland.type.clockSmall,letterSpacing=Jeland.type.trackTight,outlined=overHero)}
        Row(Modifier.weight(1f),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Canvas(Modifier.size(6.dp)){drawCircle(c.accent)}
            HeroOutlinedText(if(!ru.jeland.os.BuildConfig.DEMO_FEATURES){if(car.connected)""else"Подключение к автомобилю…"}else if(car.demo)"DEMO · БЕЗ ПОДКЛЮЧЕНИЯ К АВТО"else if(!car.connected)"ГУ · НЕТ СВЯЗИ"else if(car.writesEnabled)"ГУ · УПРАВЛЕНИЕ РАЗРЕШЕНО"else"ГУ · ТОЛЬКО ЧТЕНИЕ",color=if(overHero)c.text else c.muted,fontSize=Jeland.type.footnote,fontWeight=FontWeight.Medium,outlined=overHero)
        }
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            val signal=when(connection.mobileLevel){1->JIcons.Signal1;2->JIcons.Signal2;3->JIcons.Signal3;4->JIcons.Signal4;else->JIcons.Signal0}
            Icon(signal,if(connection.mobileLevel!=null)"Мобильный сигнал ${connection.mobileLevel} из 4"else"Мобильный сигнал недоступен",
                Modifier.size(25.dp),tint=radioIndicatorColor(c.heroText,connection.mobileLevel!=null))
            HeroOutlinedText(connection.networkType?:if(connection.cellular)"Моб."else"—",color=radioIndicatorColor(c.heroText,connection.cellular),fontSize=Jeland.type.footnote,modifier=Modifier.testTag("mobile-network-type"),outlined=overHero)
        }
        if(connection.wifi)WifiStatusIcon(connection)
        if(connection.bluetoothConnected==true)Icon(JIcons.Bluetooth,"Bluetooth: телефон подключён",
            Modifier.size(24.dp).testTag("bluetooth-indicator"),tint=c.heroText)
        if(showTime)HeroOutlinedText(now.format(DateTimeFormatter.ofPattern("HH:mm")),fontSize=Jeland.type.clockSmall,outlined=overHero)
    }
}
@Composable fun JelandSidebar(selected:String,onNavigate:(String)->Unit,underHeader:Boolean=false) {
    val c=Jeland.colors
    val minimal=Jeland.style==DashboardStyle.MINIMAL
    val itemShape=androidx.compose.foundation.shape.RoundedCornerShape(if(minimal)0.dp else 14.dp)
    Box(Modifier.width(Jeland.railWidth).fillMaxHeight().background(Brush.verticalGradient(listOf(c.rail,c.background)))) {
        val top=if(underHeader)Jeland.headerHeight else 0.dp
        Column(Modifier.fillMaxSize().padding(start=12.dp,end=12.dp,top=top+8.dp,bottom=8.dp)
            .verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            destinations.forEach {item->
                val active=item.route==selected
                Column(Modifier.fillMaxWidth().height(114.dp).clip(itemShape).background(if(active)c.deep.copy(alpha=.3f)else c.rail.copy(alpha=0f))
                    .then(if(active&&minimal)Modifier.drawBehind {drawRect(c.accent,size=Size(3.dp.toPx(),size.height))}else if(active)Modifier.border(1.dp,c.accent,itemShape)else Modifier)
                    .clickable {onNavigate(item.route)}.testTag("nav-${item.route}"),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                    Glyph(item.icon,item.title,Modifier.size(38.dp),active)
                    Text(item.title,color=if(active&&minimal)c.text else if(active)c.accent else c.muted,fontSize=if(item.route=="automations")Jeland.type.footnote else Jeland.type.navigation,
                        textAlign=androidx.compose.ui.text.style.TextAlign.Center,maxLines=if(item.route=="automations")1 else 2,modifier=Modifier.padding(top=10.dp))
                }
            }
        }
    }
}
@Composable fun ClimateBottomBar(s:UiState,model:MainViewModel,show:(Popup)->Unit) {
    val c=Jeland.colors;val r=model.dependencies.climate;val climateOn=s.climate.controlsEnabled
    val shape=androidx.compose.foundation.shape.RoundedCornerShape(if(s.preferences.style==DashboardStyle.MINIMAL)32.dp else 22.dp)
    Row(Modifier.fillMaxWidth().height(Jeland.climateHeight).padding(start=12.dp,end=12.dp,top=2.dp,bottom=14.dp).clip(shape).background(Brush.verticalGradient(listOf(c.rail,c.background))).border(1.4.dp,c.outline,shape).padding(horizontal=10.dp,vertical=10.dp).testTag("climate-bar"),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
        SeatClimateButton(SeatSide.DRIVER,s.seats.driver,heatKnown=s.seats.known(95),ventilationKnown=s.seats.known(93)){show(Popup.DRIVER)}
        Temperature(true,model){show(Popup.DRIVER_TEMPERATURE)}
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                ClimateFanButton(s.climate,Modifier.testTag("expand-climate")){show(Popup.CLIMATE)}
                ClimateBarButton(text="AUTO",description="Автоматический климат",active=s.climate.known(4)&&s.climate.auto,enabled=climateOn&&s.climate.known(4),modifier=Modifier.testTag("bar-auto"),onClick=r::toggleAuto)
                ClimateBarButton(text="A/C",description="Кондиционер",active=s.climate.known(1)&&s.climate.ac,enabled=climateOn&&s.climate.known(1),modifier=Modifier.testTag("bar-ac"),onClick=r::toggleAc)
                ClimateBarButton(icon=JIcons.Loop,description="Рециркуляция",active=s.climate.known(8)&&s.climate.recirculation,enabled=climateOn&&s.climate.known(8),modifier=Modifier.testTag("bar-recirculation"),onClick=r::toggleRecirculation)
                ClimateBarButton(icon=JIcons.Waves,description="Обдув лобового",active=s.climate.known(24)&&s.climate.defrost,enabled=climateOn&&s.climate.known(24),modifier=Modifier.testTag("bar-front-defrost"),onClick=r::toggleDefrost)
                ClimateBarButton(icon=JIcons.RearDefrost,description="Обогрев заднего стекла",active=s.climate.known(80)&&s.climate.rearDefrost,enabled=climateOn&&s.climate.known(80),modifier=Modifier.testTag("bar-rear-defrost"),onClick=r::toggleRearDefrost)
                ClimateBarButton(icon=JIcons.WindshieldHeat,description="Обогрев лобового стекла",active=s.climate.known(65)&&s.climate.windshieldHeat,enabled=climateOn&&s.climate.known(65),modifier=Modifier.testTag("bar-windshield-heat"),onClick=r::toggleWindshieldHeat)
            }
        Temperature(false,model){show(Popup.PASSENGER_TEMPERATURE)}
        SeatClimateButton(SeatSide.PASSENGER,s.seats.passenger,heatKnown=s.seats.known(96),ventilationKnown=s.seats.known(94)){show(Popup.PASSENGER)}
    }
}
@Composable private fun WifiStatusIcon(connection:ConnectivityState) {
    val icon=when(connection.wifiLevel){0,1->JIcons.Wifi1;2->JIcons.Wifi2;3->JIcons.Wifi3;else->JIcons.Wifi4}
    Icon(icon,"Wi-Fi подключён, уровень ${connection.wifiLevel?:"неизвестен"}",
        Modifier.size(27.dp).testTag("wifi-indicator"),tint=Jeland.colors.heroText)
}
@Composable private fun Temperature(driver:Boolean,model:MainViewModel,onClick:()->Unit) {
    val tag=if(driver)"driver"else"passenger"
    val climate=model.state.collectAsStateWithLifecycle().value.climate
    val enabled=climate.controlsEnabled&&climate.known(if(driver)10 else 13)
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
        RoundControl(JIcons.Remove,"Уменьшить температуру ${if(driver)"водителя"else"пассажира"}",Modifier.size(60.dp).testTag("$tag-minus"),enabled=enabled){model.dependencies.climate.adjustTemperature(driver,-.5)}
        val text=climateDockTemperature(climate,driver)
        Text(text,color=if(enabled)Jeland.colors.text else Jeland.colors.unknown,fontSize=Jeland.type.temperature,fontWeight=FontWeight.SemiBold,textAlign=androidx.compose.ui.text.style.TextAlign.Center,maxLines=1,modifier=Modifier.width(54.dp).heightIn(min=60.dp).wrapContentHeight(Alignment.CenterVertically).testTag("$tag-temp")
            .clickable(enabled=enabled,role=androidx.compose.ui.semantics.Role.Button,onClick=onClick))
        RoundControl(JIcons.Add,"Увеличить температуру ${if(driver)"водителя"else"пассажира"}",Modifier.size(60.dp).testTag("$tag-plus"),enabled=enabled){model.dependencies.climate.adjustTemperature(driver,.5)}
    }
}
