#!/usr/bin/env bash
# Shell-issued debug harness for DateCloak (debug builds only).
# Never opens the UI and never requests Shizuku permission. Restricts every
# path to /storage/emulated/0/Temp/_timestamp_proof/.
set -euo pipefail
export ANDROID_HOME=${ANDROID_HOME:-$HOME/Android/Sdk}
export PATH="$ANDROID_HOME/platform-tools:$PATH"
PKG=com.datecloak.app
RECEIVER="$PKG/.debug.DebugCommandReceiver"
CMD=${1:-info}
case "$CMD" in
  info)
    adb shell am broadcast --receiver-foreground -n "$RECEIVER" -a "$PKG.debug.INFO" >/dev/null
    ;;
  list)
    PATH_ARG=${2:?usage: device_harness.sh list <path>}
    adb shell am broadcast --receiver-foreground -n "$RECEIVER" -a "$PKG.debug.LIST" --es path "$PATH_ARG" >/dev/null
    ;;
  scan|apply)
    PATH_ARG=${2:?usage: device_harness.sh scan|apply <path> [targetEpoch]}
    EPOCH=${3:-1797519899}
    ACTION=$([ "$CMD" = scan ] && echo SCAN || echo APPLY)
    adb shell am broadcast --receiver-foreground -n "$RECEIVER" -a "$PKG.debug.$ACTION" --es path "$PATH_ARG" --el targetEpoch "$EPOCH" >/dev/null
    ;;
  *)
    echo "usage: $0 info|list|scan|apply ..." >&2
    exit 2
    ;;
esac
sleep 1
adb logcat -d -s DateCloakHarness:I | tail -80
