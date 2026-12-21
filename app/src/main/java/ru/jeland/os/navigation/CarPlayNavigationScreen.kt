package ru.jeland.os.navigation

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PatternMatcher
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import ru.jeland.os.data.JEPLAY_PACKAGES
import ru.jeland.os.ui.Control
import ru.jeland.os.ui.Label

@Composable
internal fun rememberJePlayMapService(): ComponentName? {
    val context = LocalContext.current
    var service by remember(context) { mutableStateOf(findJePlayMapService(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { service = findJePlayMapService(context) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_PACKAGE_REMOVED && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                service = findJePlayMapService(context)
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
            JEPLAY_PACKAGES.forEach { addDataSchemeSpecificPart(it, PatternMatcher.PATTERN_LITERAL) }
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    return service
}

@Composable
internal fun CarPlayNavigationScreen(mapService: ComponentName, mapVisible: Boolean) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if (!mapVisible || !lifecycle.isAtLeast(Lifecycle.State.RESUMED)) return

    val context = LocalContext.current
    val launchJePlay = remember(context, mapService) { context.packageManager.getLaunchIntentForPackage(mapService.packageName) }
    var status by remember(mapService) { mutableStateOf(JePlayMapStatus.CONNECTING) }
    var surfaceGeneration by remember(mapService) { mutableIntStateOf(0) }
    var launchFailed by remember { mutableStateOf(false) }
    val streaming = status == JePlayMapStatus.STREAMING

    Box(Modifier.fillMaxSize().testTag("carplay-navigation-screen"), contentAlignment = Alignment.Center) {
        if (status != JePlayMapStatus.SHARING_DISABLED && status != JePlayMapStatus.FAILED) {
            key(mapService, surfaceGeneration) {
                AndroidView(
                    factory = { context ->
                        JePlayMapView(context, mapService) { next ->
                            if (status == JePlayMapStatus.STREAMING && next == JePlayMapStatus.WAITING) {
                                surfaceGeneration++
                            }
                            status = next
                        }
                    },
                    modifier = Modifier.matchParentSize().then(if (streaming) Modifier.testTag("carplay-map-viewport") else Modifier),
                    onRelease = { it.close() },
                    update = {}
                )
            }
        }
        if (!streaming) {
            Column(
                Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                when (status) {
                    JePlayMapStatus.CONNECTING -> Label("Подключаем карту CarPlay…", small = true)
                    JePlayMapStatus.WAITING -> Label(
                        "Ожидаем карту от JePlay. Проверьте подключение iPhone.",
                        Modifier.testTag("carplay-map-waiting"),
                        small = true
                    )
                    JePlayMapStatus.SHARING_DISABLED -> Label(
                        "Разрешите передачу карты сторонним лаунчерам в настройках JePlay.",
                        Modifier.testTag("carplay-sharing-disabled")
                    )
                    JePlayMapStatus.FAILED -> {
                        Label("Не удалось подключить карту CarPlay.")
                        Control("Повторить подключение") { status = JePlayMapStatus.CONNECTING }
                    }
                    JePlayMapStatus.STREAMING -> Unit
                }
                if (launchJePlay != null) {
                    Control("Открыть JePlay") {
                        launchFailed = runCatching { context.startActivity(launchJePlay) }.isFailure
                    }
                    if (launchFailed) Label("Не удалось открыть JePlay.", small = true)
                }
            }
        }
    }
}
