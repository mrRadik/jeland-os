#!/bin/bash

set -o pipefail
export LC_ALL=C
root=$(cd -P -- "$(dirname -- "$0")" && pwd) || exit 1
adb="$root/tools/adb"
os_package=ru.jeland.os
voice_package=ru.kost.ruvoice
strelka_package=com.ivolk.StrelkaGPS
listener="$os_package/ru.jeland.os.data.roadalerts.StrelkaNotificationListener"
assist="$os_package/ru.jeland.os.data.updates.UpdateInstallAssistService"

fail() {
    printf '%s\n' "$*" >&2
    exit 1
}

confirm() {
    local answer
    IFS= read -r -p "$1 [Y/N] " answer || return 1
    case "$answer" in Y|y|Д|д) return 0 ;; esac
    return 1
}

verify_bundle() {
    printf '\nПроверяем файлы комплекта…\n'
    local report
    if ! report=$(cd "$root" && shasum -a 256 -c SHA256SUMS.txt 2>&1); then
        printf '%s\n' "$report" >&2
        fail 'Комплект повреждён или распакован не полностью.'
    fi
    [[ -x "$adb" ]] || fail 'Файл tools/adb не исполняемый. Распакуйте ZIP через Finder.'
}

run_adb() {
    local status=0
    reply=$("$adb" "$@" 2>&1) || status=$?
    reply=${reply//$'\r'/}
    if [[ -n "$log" ]]; then
        {
            printf 'adb'
            printf ' %q' "$@"
            printf '\nEXIT=%s\n%s\n\n' "$status" "$reply"
        } >> "$log/adb.log"
    fi
    return "$status"
}

device() {
    if ! run_adb -s "$serial" "$@" ||
        grep -Eiq '^[[:space:]]*(error([:[:space:]]|$)|[[:alnum:].]*exception([:[:space:]]|$)|permission deni|unknown (command|option))' <<< "$reply"; then
        fail "Команда ADB не выполнена: $*${reply:+$'\n'$reply}"
    fi
}

select_device() {
    local ready=() id state details choice index
    if ! run_adb devices -l; then
        fail "Не удалось запустить ADB: $reply"
    fi
    printf '%s\n' "$reply"
    while read -r id state details; do
        [[ "$state" == device ]] && ready+=("$id")
    done <<< "$reply"
    case ${#ready[@]} in
        0) fail 'Нет авторизованного ГУ. Проверьте USB-кабель и подтвердите запрос отладки на экране ГУ.' ;;
        1) serial=${ready[0]} ;;
        *)
            for index in "${!ready[@]}"; do
                printf '%s. %s\n' "$((index + 1))" "${ready[index]}"
            done
            IFS= read -r -p 'Номер ГУ: ' choice || return 2
            for index in "${!ready[@]}"; do
                if [[ "$choice" == "$((index + 1))" ]]; then
                    serial=${ready[index]}
                    break
                fi
            done
            [[ -n "$serial" ]] || return 2
            ;;
    esac
    device shell am get-current-user
    [[ "$reply" == 0 ]] || fail 'Поддерживается основной пользователь Android (0).'
    device shell getprop ro.build.version.sdk
    [[ "$reply" =~ ^[1-9][0-9]{0,2}$ ]] && (( reply >= 30 )) || fail 'Требуется Android 11 или новее.'
    sdk=$reply
    device shell getprop ro.product.model
    printf 'Выбранное устройство: %s (%s), API %s\n' "$reply" "$serial" "$sdk"
}

cleanup() {
    if [[ -n "$remote_dir" ]]; then
        if (( install_in_progress )); then
            printf 'Результат установки неизвестен. Проверьте версии на ГУ перед повтором.\n' >&2
        else
            run_adb -s "$serial" shell rm -f "$remote_dir/helper.dex" "$remote_dir/input.apk" || true
            run_adb -s "$serial" shell rmdir "$remote_dir" || true
        fi
    fi
    [[ -z "$download" ]] || rm -f -- "$download"
    printf 'Журнал: %s\n' "$log"
}

install_apk() {
    local apk=$1 package=$2 expected=${3:-} bytes status=0
    printf 'Устанавливаем %s…\n' "$package"
    if [[ -z "$remote_dir" ]]; then
        device shell mktemp -d /data/local/tmp/jeland_macos.XXXXXXXX
        [[ "$reply" =~ ^/data/local/tmp/jeland_macos\.[A-Za-z0-9]+$ ]] || fail 'Не получен путь временной папки на ГУ.'
        remote_dir=$reply
        device push "$root/install-helper/helper.dex" "$remote_dir/helper.dex"
        device shell chmod 444 "$remote_dir/helper.dex"
    fi
    bytes=$(wc -c < "$apk") || fail 'Не удалось прочитать APK.'
    bytes=${bytes//[[:space:]]/}
    device push "$apk" "$remote_dir/input.apk"
    device shell stat -c%s "$remote_dir/input.apk"
    [[ "$reply" == "$bytes" ]] || fail 'Размер APK на ГУ не совпал.'

    install_in_progress=1
    run_adb -s "$serial" shell "CLASSPATH=$remote_dir/helper.dex /system/bin/app_process /system/bin ru.jeland.installer.InstallVariants api $remote_dir/input.apk 180 $package" || status=$?
    if (( status != 0 )) || ! grep -Fxq 'JELAND_RESULT=SUCCESS' <<< "$reply"; then
        if ! grep -Fxq 'JELAND_RESULT=UNKNOWN_TIMEOUT' <<< "$reply" &&
            grep -Exq 'JELAND_RESULT=(FAIL|NEEDS_CONFIRMATION)' <<< "$reply" &&
            { ! grep -Fxq 'JELAND_PHASE=COMMIT' <<< "$reply" || grep -Exq 'JELAND_FINAL_STATUS=(-1|[1-8])' <<< "$reply"; }; then
            install_in_progress=0
        fi
        printf '%s\n' "$reply" >&2
        fail "Установка $package не подтверждена. Следующие действия остановлены."
    fi
    grep -Fxq "JELAND_PACKAGE=$package" <<< "$reply" || fail 'ГУ сообщило неожиданный пакет.'
    installed_version=$(sed -n 's/^JELAND_INSTALLED_VERSION=\([0-9][0-9]*\)$/\1/p' <<< "$reply")
    [[ "$installed_version" =~ ^[1-9][0-9]*$ ]] || fail 'ГУ не сообщило версию установленного APK.'
    [[ -z "$expected" || "$installed_version" == "$expected" ]] || fail 'Версия не совпала с версией комплекта.'
    device shell dumpsys package "$package"
    grep -Eq "^[[:space:]]*versionCode=$installed_version([[:space:]]|$)" <<< "$reply" || fail "Не подтверждена версия $package."
    grep -Eq '^[[:space:]]+User 0:.*[[:space:]]installed=true([[:space:]]|$)' <<< "$reply" || fail "Пакет $package отсутствует у пользователя 0."
    install_in_progress=0
    printf 'Версия %s подтверждена (%s).\n' "$package" "$installed_version"
}

grant_permissions() {
    local package=$1 permission grants
    shift
    for permission in "$@"; do
        device shell pm grant --user 0 "$package" "android.permission.$permission"
    done
    device shell dumpsys package "$package"
    grants=$(awk '/^[[:space:]]+User [0-9]+:/ { user0 = ($2 == "0:") } user0' <<< "$reply")
    for permission in "$@"; do
        grep -Eq "^[[:space:]]*android\.permission\.$permission:[[:space:]]*granted=true([[:space:],]|$)" <<< "$grants" ||
            fail "Android не подтвердил разрешение $permission для $package."
    done
}

allow_appops() {
    local package=$1 op
    shift
    for op in "$@"; do
        device shell cmd appops set --user 0 "$package" "$op" allow
        device shell cmd appops get --user 0 "$package" "$op"
        grep -Eq "^[[:space:]]*$op:[[:space:]]*allow([[:space:];,]|$)" <<< "$reply" ||
            fail "Android не подтвердил разрешение $op для $package."
    done
}

install_jeland() {
    local version os_code voice_code extra permissions=(ACCESS_COARSE_LOCATION ACCESS_FINE_LOCATION READ_PHONE_STATE)
    IFS=' ' read -r version os_code voice_code extra < "$root/packages/versions.txt" || fail 'Не удалось прочитать версии комплекта.'
    [[ "$version" =~ ^[0-9]+(\.[0-9]+){1,3}([.-][A-Za-z0-9]+)*$ && "$os_code" =~ ^[1-9][0-9]*$ && "$voice_code" =~ ^[1-9][0-9]*$ && -z "$extra" ]] ||
        fail 'Некорректное описание версий комплекта.'
    printf 'Jeland OS %s + RuVoice 1.1.1. Данные приложений сохраняются.\n' "$version"
    printf 'Разрешения Jeland OS: GPS, состояние связи, Bluetooth, уведомления, автозапуск и обновления.\n'
    printf 'RuVoice получает разрешение на уведомления. Лицензия RuVoice: CC BY-NC-SA 4.0.\n'
    confirm 'Автомобиль на стоянке. Установить комплект и выдать права?' || return 2

    install_apk "$root/packages/ruvoice-tts-1.1.1.apk" "$voice_package" "$voice_code"
    install_apk "$root/packages/JelandOS-$version.apk" "$os_package" "$os_code"
    printf 'Выдаём и проверяем разрешения…\n'
    allow_appops "$os_package" SYSTEM_ALERT_WINDOW REQUEST_INSTALL_PACKAGES
    if (( sdk >= 31 )); then permissions+=(BLUETOOTH_CONNECT); fi
    if (( sdk >= 33 )); then permissions+=(POST_NOTIFICATIONS); fi
    grant_permissions "$os_package" "${permissions[@]}"
    if (( sdk >= 33 )); then grant_permissions "$voice_package" POST_NOTIFICATIONS; fi
    device shell am start --user 0 -n ru.jeland.os/.MainActivity
    printf 'Готово. Пройдите мастер первого запуска. Автозапуск включается в Jeland OS.\n'
}

has_permission() {
    grep -Eq "^[[:space:]]*android\.permission\.$1([[:space:]:]|$)" <<< "$strelka_info"
}

install_strelka() {
    local apk="$root/Strelka.apk" permission version strelka_info
    local permissions=(ACCESS_COARSE_LOCATION ACCESS_FINE_LOCATION READ_PHONE_STATE)
    local ops=(POST_NOTIFICATION RUN_IN_BACKGROUND RUN_ANY_IN_BACKGROUND)
    device shell dumpsys package "$os_package"
    version=$(sed -n 's/^[[:space:]]*versionCode=\([0-9][0-9]*\).*/\1/p' <<< "$reply")
    if [[ ! "$version" =~ ^[0-9]+$ ]] || (( version < 125 )) ||
        ! grep -Eq 'ru\.jeland\.os/(ru\.jeland\.os)?\.data\.roadalerts\.StrelkaNotificationListener([[:space:]]|$)' <<< "$reply"; then
        fail 'Сначала установите Jeland OS 125 или новее с поддержкой Стрелки.'
    fi
    printf 'Стрелка получит GPS, фоновый доступ, состояние телефона, Bluetooth и уведомления при наличии этих разрешений.\n'
    printf 'Будут настроены фоновые процессы, исключение из энергосбережения и доступ Jeland OS к системным уведомлениям для предупреждений Стрелки.\n'
    confirm 'Автомобиль на стоянке. Установить обычную Стрелку и выдать права?' || return 2
    if [[ ! -f "$apk" ]]; then
        download=$(mktemp "$log/Strelka.XXXXXXXX") || fail 'Не удалось создать временный файл.'
        printf 'Скачиваем Стрелку с официального сайта…\n'
        curl --fail --location --show-error --proto '=https' --proto-redir '=https' --max-time 120 \
            --output "$download" 'https://www.ivolk.ru/getfile.php?fid=1' || fail 'Не удалось скачать Стрелку. Можно положить Strelka.apk рядом со START.command.'
        apk=$download
    fi
    install_apk "$apk" "$strelka_package"
    strelka_info=$reply
    for permission in "${permissions[@]}"; do
        has_permission "$permission" || fail "Стрелка не запрашивает обязательное разрешение $permission."
    done
    if has_permission ACCESS_BACKGROUND_LOCATION; then permissions+=(ACCESS_BACKGROUND_LOCATION); fi
    if (( sdk >= 31 )) && has_permission BLUETOOTH_CONNECT; then permissions+=(BLUETOOTH_CONNECT); fi
    if (( sdk >= 33 )) && has_permission POST_NOTIFICATIONS; then permissions+=(POST_NOTIFICATIONS); fi
    if has_permission SYSTEM_ALERT_WINDOW; then ops+=(SYSTEM_ALERT_WINDOW); fi
    if has_permission REQUEST_INSTALL_PACKAGES; then ops+=(REQUEST_INSTALL_PACKAGES); fi
    grant_permissions "$strelka_package" "${permissions[@]}"
    allow_appops "$strelka_package" "${ops[@]}"
    device shell dumpsys deviceidle whitelist "+$strelka_package"
    device shell dumpsys deviceidle whitelist
    grep -Eq '^(user|system(-excidle)?),com\.ivolk\.StrelkaGPS,[0-9]+[[:space:]]*$' <<< "$reply" ||
        fail 'Не подтверждено исключение Стрелки из энергосбережения.'
    device shell cmd notification allow_listener "$listener" 0
    device shell settings --user 0 get secure enabled_notification_listeners
    case ":$reply:" in
        *":$listener:"*|*":$os_package/.data.roadalerts.StrelkaNotificationListener:"*) ;;
        *) fail 'Android не подтвердил доступ Jeland OS к уведомлениям.' ;;
    esac
    device shell am start --user 0 -a android.intent.action.VIEW -n com.ivolk.StrelkaGPS/.MainActivity --ei scut_main 1
    printf 'Стрелка установлена, разрешения проверены. Настройте предупреждения в обоих приложениях.\n'
}

enable_updates() {
    local services enabled before service short="$os_package/.data.updates.UpdateInstallAssistService"
    printf 'Служба нажимает «Установить» для обновления Jeland OS, которое вы запустили и подтвердили.\n'
    confirm 'Подключить альтернативный вариант установки обновлений?' || return 2
    device shell dumpsys package "$os_package"
    grep -Fq 'UpdateInstallAssistService' <<< "$reply" || fail 'На ГУ требуется версия Jeland OS со службой установки обновлений.'
    device shell settings --user 0 get secure enabled_accessibility_services
    services=$reply
    if [[ "$services" == null ]]; then services=; fi
    if [[ -n "$services" && ! "$services" =~ ^[A-Za-z][A-Za-z0-9_.]*/\.?[A-Za-z][A-Za-z0-9_.]*(:[A-Za-z][A-Za-z0-9_.]*/\.?[A-Za-z][A-Za-z0-9_.]*)*$ ]]; then
        fail 'Неизвестный формат списка служб специальных возможностей.'
    fi
    device shell settings --user 0 get secure accessibility_enabled
    enabled=$reply
    case "$enabled" in 0|1|null) ;; *) fail 'Неизвестное состояние специальных возможностей.' ;; esac
    if [[ "$enabled" != 1 && -n "$services" && "$services" != "$assist" && "$services" != "$short" ]]; then
        fail 'Общий переключатель специальных возможностей выключен, а в списке есть другие службы. Включение отменено.'
    fi
    before=$services
    case ":$services:" in
        *":$assist:"*|*":$short:"*) ;;
        *)
            services=${services:+$services:}$assist
            device shell settings --user 0 put secure enabled_accessibility_services "$services"
            ;;
    esac
    if [[ "$enabled" != 1 ]]; then
        device shell settings --user 0 put secure accessibility_enabled 1
    fi
    device shell settings --user 0 get secure accessibility_enabled
    [[ "$reply" == 1 ]] || fail 'Android не подтвердил включение специальных возможностей.'
    device shell settings --user 0 get secure enabled_accessibility_services
    case ":$reply:" in
        *":$assist:"*|*":$short:"*) ;;
        *) fail 'Android не подтвердил подключение службы Jeland OS.' ;;
    esac
    local saved_services=()
    IFS=: read -r -a saved_services <<< "$before"
    for service in "${saved_services[@]}"; do
        case ":$reply:" in *":$service:"*) ;; *) fail 'Список других служб изменился. Проверьте журнал.' ;; esac
    done
    printf 'Альтернативная установка обновлений подключена.\n'
}

run_action() (
    serial= remote_dir= download= install_in_progress=0
    verify_bundle
    mkdir -p "$root/logs" || fail 'Не удалось создать папку журналов.'
    log=$(mktemp -d "$root/logs/Setup_$(date +%Y%m%d_%H%M%S).XXXXXXXX") || fail 'Не удалось создать журнал.'
    trap cleanup EXIT
    trap 'exit 130' INT
    trap 'exit 143' TERM
    select_device || exit $?
    case "$1" in
        1) install_jeland ;;
        2) install_strelka ;;
        3) enable_updates ;;
    esac
)

if [[ "${1:-}" == --verify ]]; then
    verify_bundle
    printf 'Файлы комплекта проверены.\n'
    exit 0
fi

while true; do
    printf '\nJeland OS — установка и настройка\n'
    printf '%s\n' '1 — Установить / обновить Jeland OS и RuVoice' \
        '2 — Установить / обновить Стрелку и выдать права' \
        '3 — Подключить альтернативный вариант установки обновлений' '0 — Выход'
    IFS= read -r -p 'Выберите пункт: ' choice || exit 0
    case "$choice" in
        0) exit 0 ;;
        1|2|3)
            run_action "$choice"
            case $? in
                2) printf 'Отменено.\n' ;;
                130|143) exit 1 ;;
            esac
            ;;
        *) printf 'Выберите 1, 2, 3 или 0.\n' ;;
    esac
done
