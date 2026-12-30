package ru.jeland.os.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.jeland.os.localization.localized
import ru.jeland.os.ui.Control
import ru.jeland.os.ui.JelandSlider
import ru.jeland.os.ui.Label
import ru.jeland.os.ui.Panel
import ru.jeland.os.ui.SectionTitle
import kotlin.math.roundToInt

@Composable internal fun CarPlayMapSettings(repository:OfflineNavigationRepository) {
    val service=rememberJePlayMapService()?:return
    val context=LocalContext.current
    val supported=remember(service,context){supportsCarPlayStreamConfig(context,service)}
    var expanded by remember(service) { mutableStateOf(false) }
    var showWarning by remember(service) { mutableStateOf(false) }
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionTitle("Карта CarPlay")
            Control(if (expanded) "Скрыть настройки" else "Расширенные настройки",
                Modifier.fillMaxWidth().testTag("carplay-advanced")) {
                if (expanded) expanded = false else showWarning = true
            }
        }
    }
    if (showWarning) AlertDialog(
        onDismissRequest = { showWarning = false },
        title = { SectionTitle("Настройки карты CarPlay") },
        text = { Label("Карта уже настроена для автомобиля. Если она отображается правильно, оставьте текущие значения. Изменения могут сместить курсор или обрезать карту.") },
        confirmButton = {
            Control("Открыть настройки", Modifier.testTag("carplay-advanced-confirm")) {
                showWarning = false
                expanded = true
            }
        },
        dismissButton = { Control("Отмена",Modifier.testTag("carplay-advanced-cancel")) { showWarning = false } },
        containerColor = ru.jeland.os.ui.theme.Jeland.colors.panel
    )
    if (!expanded) return
    if(supported) CarPlaySourceSettings(repository.carPlay,service)
    val options by repository.carPlay.options.collectAsStateWithLifecycle()
    var target by rememberSaveable {mutableStateOf(CarPlayMapTarget.NAVIGATION.name)}
    val selected=CarPlayMapTarget.valueOf(target)
    val current=options.getValue(selected)
    fun change(value:CarPlayFrameOptions)=repository.carPlay.setOptions(selected,value)
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(22.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            SectionTitle("Кадр на экране")
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                CarPlayMapTarget.entries.forEach {item->
                    Control(item.title,Modifier.weight(1f),selected=item==selected){target=item.name}
                }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Control("Заполнять область",Modifier.weight(1f),selected=current.fill){change(current.copy(fill=true))}
                Control("Весь кадр",Modifier.weight(1f),selected=!current.fill){change(current.copy(fill=false))}
            }
            Label("${localized("Масштаб")} · ${(current.zoom*100).roundToInt()}%")
            JelandSlider(current.zoom,{change(current.copy(zoom=it))},1f..2f,Modifier.fillMaxWidth())
            Label("${localized("Положение по горизонтали")} · ${(current.focusX*100).roundToInt()}%")
            JelandSlider(current.focusX,{change(current.copy(focusX=it))},0f..1f,Modifier.fillMaxWidth())
            Label("${localized("Положение по вертикали")} · ${(current.focusY*100).roundToInt()}%")
            JelandSlider(current.focusY,{change(current.copy(focusY=it))},0f..1f,Modifier.fillMaxWidth())
            Control("Сбросить положение карты",Modifier.fillMaxWidth().testTag("carplay-frame-reset")){change(selected.defaults)}
        }
    }
}

@Composable private fun CarPlaySourceSettings(stream: JePlayMapStream, service: android.content.ComponentName) {
    val stored by stream.sourceConfig.collectAsStateWithLifecycle()
    val result by stream.configResult.collectAsStateWithLifecycle()
    var config by remember(stored, service) { mutableStateOf(stored) }
    val sending = result == JePlayConfigResult.SENDING
    val sizes = listOf(960 to 1280, 720 to 1280, 1280 to 720, 1600 to 600)
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionTitle("Исходная карта")
            Label("Общий поток для навигации, главного экрана и приборной панели.", small = true)
            sizes.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (width, height) ->
                        Control("$width × $height", Modifier.weight(1f).testTag("carplay-source-${width}x$height"),
                            selected = config.widthPixels == width && config.heightPixels == height, enabled = !sending) {
                            config = config.copy(widthPixels = width, heightPixels = height, scalePercent = 100)
                        }
                    }
                }
            }
            Label("${localized("Масштаб потока")} · ${config.scalePercent}% · ${config.width} × ${config.height}")
            JelandSlider(config.scalePercent.toFloat(), { config = config.copy(scalePercent = it.roundToInt()) },
                50f..150f, Modifier.fillMaxWidth(), enabled = !sending)
            Label("${localized("Курсор по горизонтали")} · ${config.markerXPercent}%")
            JelandSlider(config.markerXPercent.toFloat(), { config = config.copy(markerXPercent = it.roundToInt()) },
                5f..95f, Modifier.fillMaxWidth(), enabled = !sending)
            Label("${localized("Курсор по вертикали")} · ${config.markerYPercent}%")
            JelandSlider(config.markerYPercent.toFloat(), { config = config.copy(markerYPercent = it.roundToInt()) },
                5f..95f, Modifier.fillMaxWidth(), enabled = !sending)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Control("Сбросить", Modifier.weight(1f), enabled = !sending) { config = CarPlayStreamConfig() }
                Control("Передать в JePlay", Modifier.weight(1f).testTag("carplay-source-apply"), enabled = !sending) {
                    stream.applySourceConfig(service, config)
                }
            }
            when {
                sending -> Label("Передаём настройки карты…", small = true)
                config != stored || result == JePlayConfigResult.IDLE ->
                    Label("Передайте настройки в JePlay и переподключите iPhone к CarPlay.", small = true)
                result == JePlayConfigResult.ACCEPTED ->
                    Label("JePlay принял настройки. Переподключите iPhone к CarPlay.", Modifier.testTag("carplay-source-accepted"), small = true)
                result == JePlayConfigResult.DISABLED ->
                    Label("Включите передачу карты сторонним лаунчерам в JePlay и повторите отправку.", small = true)
                else -> Label("JePlay не подтвердил настройки. Повторите отправку.", small = true)
            }
        }
    }
}
