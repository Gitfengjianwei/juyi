#!/system/bin/sh
set -eu
package=dev.codex.pickup
if ! apk=$(pm path "$package" | sed -n 's/^package://p' | head -n 1) || [ -z "$apk" ]; then
    echo 'Install the Pickup Inbox APK first.' >&2
    exit 1
fi
response=$(content call --uri content://dev.codex.pickup.bootstrap --method activation_token)
token=$(printf '%s\n' "$response" | sed -n 's/^.*activation=\([A-Za-z0-9_-]*\).*$/\1/p')
if [ "${#token}" != 43 ]; then
    echo 'Could not activate the installed copy.' >&2
    exit 1
fi
printf '%s\n' "$token" | CLASSPATH="$apk" nohup app_process /system/bin --nice-name=pickup-inbox-helper dev.codex.pickup.ShellHelper >/data/local/tmp/pickup-inbox.log 2>&1 &
echo 'Pickup Inbox helper launch requested.'
