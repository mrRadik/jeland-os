# Run on the head unit. Send only the outcome back to the computer.
package=${JEPLAY_IMPORT_PACKAGE:-ru.jeplay.app}
case "$package" in ru.jeplay.app|ru.jeplay.app.jeland) ;; *) exit 1 ;; esac
apk=$(pm path --user 0 "$package" | sed -n 's/^package://p' | head -n 1)
[ -n "$apk" ] && [ -f "$apk" ] || exit 1
line=$(
    CLASSPATH="$apk" /system/bin/app_process /system/bin \
        com.shilapi.xcertplay.network.CarHotspotStartMain apconfig-read 2>/dev/null |
        grep '^DIPLAY_HOTSPOT_APCONFIG_READ_V1|ok|' | tail -n 1
)
IFS='|' read -r marker status ssid pass security extra <<EOF
$line
EOF
[ "$marker" = DIPLAY_HOTSPOT_APCONFIG_READ_V1 ] && [ "$status" = ok ] && [ -z "$extra" ] || exit 1
case "$ssid" in ''|*[!a-zA-Z0-9+/=]*) exit 1;; esac
case "$pass" in ''|*[!a-zA-Z0-9+/=]*) exit 1;; esac
case "$security" in ''|*[!0-9]*) exit 1;; esac

destination=/data/local/tmp/ru.jeplay.app-softap-import
umask 077
temporary=$(mktemp "$destination.XXXXXX") || exit 1
trap 'rm -f "$temporary"' 0
printf 'DIPLAY_SOFTAP_IMPORT_V1\nssid_b64=%s\npass_b64=%s\nsecurity=%s\n' \
    "$ssid" "$pass" "$security" > "$temporary" &&
    chmod 644 "$temporary" &&
    mv -f "$temporary" "$destination" || exit 1
printf 'JEPLAY_SOFTAP=IMPORTED\n'
