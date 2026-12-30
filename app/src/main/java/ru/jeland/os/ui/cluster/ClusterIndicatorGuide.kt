package ru.jeland.os.ui.cluster

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ru.jeland.os.core.ClusterIndicatorCatalog
import ru.jeland.os.localization.LocalAppLanguage
import ru.jeland.os.localization.LocalizedText as Text
import ru.jeland.os.ui.Panel
import ru.jeland.os.ui.RoundControl
import ru.jeland.os.ui.SectionTitle
import ru.jeland.os.ui.theme.Jeland
import ru.jeland.os.ui.theme.JIcons

private data class GuideEntry(val meaning:String,val bits:List<Int>,val icons:List<ClusterOemIcon>)
private fun entry(meaning:String,vararg bits:Int)=GuideEntry(meaning,bits.toList(),emptyList())
private fun entry(meaning:String,vararg icons:ClusterOemIcon)=GuideEntry(meaning,emptyList(),icons.toList())

private val guideSections=linkedMapOf(
    "Освещение и сигналы" to listOf(
        entry("Указатели левого и правого поворота. При аварийной сигнализации мигают оба.",ClusterOemIcon.LEFT,ClusterOemIcon.RIGHT),
        entry("Включены габаритные огни.",2),
        entry("Ближний свет. Красный значок предупреждает о неполадке.",123),
        entry("Включён ближний свет.",ClusterOemIcon.LOW_BEAM),
        entry("Включён дальний свет.",3),
        entry("Автоматический дальний свет (HMA). Серый, белый и жёлтый обозначают разные состояния системы.",4,5,6),
        entry("Включены передние противотуманные фары.",84),
        entry("Включены задние противотуманные фонари.",7),
        entry("Включены дневные ходовые огни.",8),
        entry("Неисправность наружного освещения.",216),
        entry("Подключён прицеп.",210),
    ),
    "Безопасность и тормоза" to listOf(
        entry("Ремни безопасности. Красный — ремень не пристёгнут, зелёный — пристёгнут, серый — нет активного предупреждения для места.",107,108,200,9,10,11,124,12,13,125,14,15,126),
        entry("Показаны открытые двери, капот или багажник.",ClusterOemIcon.BODY),
        entry("Стояночный тормоз (EPB). Красный — тормоз включён, жёлтый — неисправность.",18,19),
        entry("Auto Hold. Белый — готовность, зелёный — удержание автомобиля, жёлтый — неисправность.",151,20,152),
        entry("Предупреждение тормозной системы или низкого уровня тормозной жидкости.",22),
        entry("Неисправность антиблокировочной системы (ABS).",23),
        entry("Система стабилизации (ESP). Мигание — вмешательство, постоянный сигнал — предупреждение системы, OFF — система отключена.",24,25),
        entry("Неисправность системы подушек безопасности (SRS).",26),
        entry("Предупреждение системы контроля давления в шинах (TPMS).",27),
        entry("Электронная блокировка рулевой колонки. Цвет показывает состояние или предупреждение.",70,71,72),
        entry("Предупреждение электроусилителя рулевого управления (EPS).",29,145),
        entry("Возможен гололёд.",137),
    ),
    "Двигатель и обслуживание" to listOf(
        entry("Неисправность электронного управления двигателем (EPC).",16),
        entry("Check Engine. Предупреждение системы управления двигателем или контроля выбросов.",17),
        entry("Проблема с зарядкой аккумулятора 12 В.",21),
        entry("Температура охлаждающей жидкости. Синий — двигатель холодный, нейтральный — нормальный режим, красный — перегрев.",31,75,30),
        entry("Низкое давление моторного масла.",32),
        entry("Уровень топлива. Жёлтый показывает низкий остаток.",76,33),
        entry("Предупреждение о неисправности коробки передач.",28,104),
        entry("Предупреждение о температуре коробки передач.",105,106),
        entry("Режимы движения. Эко, Стандарт, Спорт, Снег, Грязь, Песок, Бездорожье и Эко+.",61,82,62,132,133,134,150,205),
        entry("Предупреждение системы полного привода (AWD).",135,136),
        entry("Автоматический старт-стоп. Зелёный показывает рабочее состояние, жёлтый предупреждает о недоступности или неисправности.",36,37),
        entry("Автоматический старт-стоп в режиме ожидания.",ClusterOemIcon.START_STOP_WHITE),
        entry("Сажевый фильтр бензинового двигателя (GPF). Зелёный — очистка, жёлтый — предупреждение.",95,103),
        entry("Низкий уровень жидкости омывателя.",140),
        entry("Напоминание о техническом обслуживании.",65),
        entry("Общее предупреждение. Уточнение выводится текстом на приборной панели.",66),
    ),
    "Помощники водителя" to listOf(
        entry("Круиз-контроль и ограничитель скорости. Рядом может отображаться заданная скорость.",ClusterOemIcon.CRUISE,ClusterOemIcon.LIMITER),
        entry("Адаптивный круиз-контроль (ACC). Варианты показывают готовность, активную работу, обнаружение автомобиля впереди и предупреждение системы.",50,51,52,53,54,73),
        entry("Система контроля ограничения скорости. Отображает состояние системы, её отключение или неисправность.",46,47,48,63),
        entry("Интеллектуальный помощник скорости (ISA). Значки звукового предупреждения.",206,207),
        entry("Помощник спуска (HDC). Зелёный — работа, жёлтый — предупреждение системы.",34,35),
        entry("Контроль слепых зон (BSD). Цвет отражает состояние или предупреждение системы.",38,39),
        entry("Предупреждение о выходе из полосы (LDW). Значки показывают готовность, активность, предупреждение или отключение.",40,41,42,204),
        entry("Удержание в полосе. Значки показывают готовность, активность, предупреждение, вмешательство или отключение.",43,44,45,143,203),
        entry("Автоматическое экстренное торможение (AEB). Красный — вмешательство, жёлтый — предупреждение системы.",55,56),
        entry("Предупреждение системы контроля фронтального столкновения (FCW).",57),
        entry("Помощник движения в пробке (TJA). Цвет показывает готовность, активность или предупреждение.",58,59,60,148),
        entry("Интеллектуальный помощник движения. Серый — ожидание, зелёный — активен, жёлтый — предупреждение.",146,147,149),
        entry("Система наблюдения за водителем (DMS). Цвет показывает состояние системы, значок с восклицательным знаком — неисправность.",156,157,158),
        entry("Напоминание об усталости водителя.",64,159),
        entry("Направление следующего манёвра по маршруту.",ClusterOemIcon.NAV_LEFT,ClusterOemIcon.NAV_STRAIGHT,ClusterOemIcon.NAV_RIGHT),
    ),
    "Гибридные комплектации" to listOf(
        entry("Состояние и предупреждения тяговой батареи.",160,161,162),
        entry("Гибридная система готова к движению (READY).",164),
        entry("Электрический и гибридный режимы движения.",165,166,199),
        entry("Дополнительный индикатор гибридной установки. Точное состояние зависит от комплектации.",172),
        entry("Предупреждение системы звукового оповещения пешеходов (AVAS).",173),
        entry("Предупреждение высоковольтной системы.",174,175,176),
        entry("Состояние процесса зарядки тяговой батареи.",177,178,179),
        entry("Неисправность силовой установки.",197),
        entry("Состояние системы электрического привода (EDS). Цвет показывает состояние или предупреждение.",217,218,219),
    ),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun ClusterIndicatorGuide(onClose:()->Unit) {
    val resources=LocalContext.current.resources
    val assets=remember(resources){ClusterOemAssets(resources)}
    DisposableEffect(assets){onDispose {assets.close()}}
    val english=LocalAppLanguage.current=="en"
    val c=Jeland.colors
    val tint=c.text.toArgb()
    Dialog(onDismissRequest=onClose,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Panel(Modifier.padding(16.dp).widthIn(max=820.dp).fillMaxWidth().fillMaxHeight(.9f).testTag("cluster-indicator-guide")) {
            Row(Modifier.fillMaxWidth().padding(16.dp),verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.weight(1f)){SectionTitle("Значки приборной панели")}
                RoundControl(JIcons.Close,"Закрыть справочник",Modifier.size(48.dp),onClick=onClose)
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f),contentPadding=PaddingValues(horizontal=18.dp,vertical=6.dp),
                verticalArrangement=Arrangement.spacedBy(14.dp)) {
                for((section,entries) in guideSections) {
                    item {Text(section,color=c.accent,fontSize=Jeland.type.title)}
                    items(entries) {entry->
                        val variants=remember(entry){entry.bits.map {bit->ClusterIndicatorCatalog.definitions.first {it.bit==bit}}.distinctBy {it.key}}
                        Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                                for(icon in variants)Canvas(Modifier.size(40.dp)) {
                                    drawIntoCanvas {assets.drawNative(it.nativeCanvas,icon,0f,0f,size.width,english,tint,fitVisible=true)}
                                }
                                for(icon in entry.icons)Canvas(Modifier.size(40.dp)) {
                                    drawIntoCanvas {assets.draw(it.nativeCanvas,icon,0f,0f,size.width,neutralTint=tint,fitVisible=true)}
                                }
                            }
                            Text(entry.meaning,color=c.text,fontSize=Jeland.type.caption)
                        }
                    }
                }
            }
        }
    }
}
