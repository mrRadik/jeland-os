# JePlay Mock для BlueStacks

Для локальной проверки нужны два debug-приложения. У них собственные имена пакетов, поэтому установленный JePlay и основная Jeland OS сохраняются вместе с данными.

| Приложение | Пакет |
| --- | --- |
| JePlay Mock | `ru.jeland.jeplaymock` |
| Jeland OS · JePlay Test | `ru.jeland.os.jeplaytest` |

## Сборка и установка

Запустите BlueStacks с Android 11 или новее и включённым локальным ADB. Из корня проекта в PowerShell выполните команды ниже. Укажите порт нужного экземпляра.

```powershell
.\gradlew.bat -PjePlayMock=true -PlocalDemoAbi=x86_64 :app:assembleDebug :jeplay-mock:assembleDebug
$serial = '127.0.0.1:5555'
adb connect $serial
adb -s $serial install -r .\jeplay-mock\build\outputs\apk\debug\jeplay-mock-debug.apk
adb -s $serial install -r .\build\jePlayMockClient\outputs\apk\debug\app-debug.apk
adb -s $serial shell am start -n ru.jeland.jeplaymock/.PanelActivity
```

Для музыки Android требует доступ ко всем уведомлениям экземпляра. Выдать его тестовому клиенту и позже отозвать можно по отдельности.

```powershell
$listener = 'ru.jeland.os.jeplaytest/ru.jeland.os.data.roadalerts.StrelkaNotificationListener'
adb -s $serial shell cmd notification allow_listener $listener
# После теста при необходимости
adb -s $serial shell cmd notification disallow_listener $listener
```

## Проверка

1. Откройте JePlay Mock, подключите телефон и выберите «Карта». Нажмите «Открыть Jeland OS · JePlay Test». В разделе «Навигация» выберите CarPlay. На карте движется тестовый маршрут.
2. На главной проверьте обложку, прогресс, переключение треков и паузу. Сессия имитирует воспроизведение без звука. Кнопка «Отключить» в панели останавливает фоновую медиасессию.
3. Нажмите на карту в разделе «Навигация», чтобы вернуться в панель. «Разрыв через 5 с» открывает клиент, через пять секунд отключает телефон и ещё через пять секунд восстанавливает связь.
4. Режимы «Запрет» и «Ошибка» проверяют разные ответы сервиса. Для восстановления выберите «Карта» и при необходимости нажмите «Повторить подключение» в клиенте. Режим карты сохраняется между запусками.

Только debug-клиент с параметром `-PjePlayMock=true` выбирает пакет заглушки. Он запускается в DEMO, не опрашивает штатные источники музыки и направляет команды только в тестовую MediaSession. Заглушка принимает сообщения карты только от тестового клиента. Протокол использует действие `com.shihab.diplay.action.EMBED_MAP`, Messenger и SurfaceControlViewHost. Проверка с реальным телефоном и головным устройством остаётся отдельной.
