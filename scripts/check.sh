#!/usr/bin/env bash
set -euo pipefail
if [ -z "${JAVA_HOME:-}" ]; then
  for jdk in "$HOME"/opt/android-build/jdk-17*; do
    if [ -x "$jdk/bin/java" ]; then
      export JAVA_HOME="$jdk"
      break
    fi
  done
fi
: "${JAVA_HOME:?Set JAVA_HOME to a JDK 17 installation}"
export ANDROID_HOME=${ANDROID_HOME:-$HOME/Android/Sdk}
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
cd "$(dirname "$0")/.."
./gradlew :engine:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --console=plain
