---
name: jeland-release
description: Подготовка и публикация новой версии JelandOS в GitHub Releases, создание PR и проверка публичного скачивания ZIP и APK. Используй при выпуске версии и проверке релиза.
---

# Выпуск JelandOS

## Версия и обязательный PR

1. Сверь изменения с предыдущим тегом в mrRadik/jeland-os. В отдельной ветке обнови versionName и увеличь versionCode в app/build.gradle.kts. Подготовь заметки app/src/main/assets/updates/<versionCode>.md и описание выпуска.
2. Выполни тесты и сборку через `./gradlew.bat :app:testReleaseUnitTest :app:assembleRelease`. Проверь подпись тем же ключом, что у предыдущей версии, по docs/GITHUB-UPDATES.md.
3. Отправь релизный коммит в origin. Для **каждой новой версии обязательно открой PR** в основную ветку или проверь существующий PR этой версии. Включи версию, изменения и результаты тестов. Сохрани URL PR. Без PR выпускать нельзя.
4. Можно публиковать сразу после открытия PR, не дожидаясь ревью и слияния. Используй полный SHA проверенного коммита из удалённой ветки PR. При изменении кода повтори сборку и проверки для нового SHA.

## Артефакты и публикация

- Подготовь отдельный каталог с JelandOS-<versionName>.apk, release-notes.md, LICENSE и THIRD_PARTY_NOTICES.md. Создай jelandos-update.json и SHA256SUMS.txt по docs/GITHUB-UPDATES.md.
- **ZIP обязателен для каждой новой версии**, включая предварительную. Собери установщик из текущей сборки через tools/windows-installer/make_bundle.py. Скопируй версионный архив под именем JelandOS-Windows-Installer.zip. Для stable также подготовь JelandOS-Strelka-setup.zip и JelandOS-macOS-Installer.zip. Для macOS используй tools/macos-installer/make_bundle.py с распакованным Windows-комплектом. Сверь имена со ссылками в README.md и документации.
- Проверь каталог командой `python tools/publish-release.py --directory <каталог> --commit <полный-SHA> --branch <ветка-PR>`. Сверь тег v<versionName>, канал и состав файлов. Повтори с --publish. Скрипт пропускает ZIP для предварительных версий и не включает macOS в стандартный список. Загрузить каждый пропущенный ZIP обязательно через `gh release upload <тег> <путь-к-ZIP>`. При повторном запуске сначала сверь существующие файлы по SHA-256.
- Убедись, что тег указывает на проверенный SHA. Для stable проверь, что latest указывает на этот выпуск.

## Проверка после публикации

1. Получи assets конкретного тега через `gh release view <тег> --json url,assets`. Найди APK из манифеста и каждый обязательный ZIP по точному имени. Проверь публичные URL вида `https://github.com/mrRadik/jeland-os/releases/download/<тег>/<имя>`. Для stable также проверь все опубликованные ссылки вида `releases/latest/download/<имя>` и ссылку на APK из манифеста, если она задана.
2. Скачай **каждый файл целиком** без авторизации в новый временный каталог. Для каждой ссылки выполни в PowerShell:

   ```powershell
   curl.exe --fail --location --retry 3 --output $downloadPath --write-out '%{http_code}' $url
   if ($LASTEXITCODE -ne 0) { throw "Ошибка скачивания $url" }
   Get-Item -LiteralPath $downloadPath | Select-Object Length
   Get-FileHash -LiteralPath $downloadPath -Algorithm SHA256
   ```

3. Требуй итоговый HTTP 200, ненулевой размер и совпадение размера и SHA-256 с локальным файлом. Для APK сверь также данные с опубликованным jelandos-update.json. Проверь каждый ZIP через `python -m zipfile -t <файл>`. Проверь обновление поверх предыдущей версии с сохранением настроек по docs/GITHUB-UPDATES.md.
4. При сбое исправь причину и повтори проверку. До успешного скачивания всех обязательных файлов считай выпуск незавершённым. Сообщи версию, SHA, ссылки на PR и релиз, прямые ссылки на APK и ZIP с результатами скачивания и проверки. Явно укажи любые непроверенные шаги.
