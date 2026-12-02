#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"

if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ] && "$JAVA_HOME/bin/java" -version 2>&1 | head -1 | grep -q '"21[.]'; then
    jdk_home="$JAVA_HOME"
elif jdk_home="$(/usr/libexec/java_home -v 21 2>/dev/null)"; then
    :
elif [ -x /opt/homebrew/opt/openjdk@21/bin/java ]; then
    jdk_home=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home
elif [ -x /usr/local/opt/openjdk@21/bin/java ]; then
    jdk_home=/usr/local/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home
else
    echo 'JDK 21 is required. Set JAVA_HOME to a JDK 21 installation.' >&2
    exit 1
fi
export JAVA_HOME="$jdk_home"
export PATH="$JAVA_HOME/bin:$PATH"

case "${1:-run}" in
    run) [ "$#" -eq 0 ] || shift; set -- :fabric:runClient "$@" ;;
    debug) shift; set -- :fabric:runClient --debug-jvm "$@" ;;
    test) shift; set -- :fabric:test "$@" ;;
    build) shift; set -- :fabric:build :neoforge:build "$@" ;;
esac
exec bash ./gradlew "-Dorg.gradle.java.home=$JAVA_HOME" "$@"
