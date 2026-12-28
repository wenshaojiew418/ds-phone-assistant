#!/bin/sh
set -e
APP_HOME=$(cd "$(dirname "$0")" && pwd)
GRADLE_USER_HOME="${GRADLE_USER_HOME:-$HOME/.gradle}"
# Use the wrapper-installed Gradle distribution directly when available.
for GRADLE_BIN in "$GRADLE_USER_HOME"/wrapper/dists/gradle-8.7-bin/*/gradle-8.7/bin/gradle; do
  if [ -x "$GRADLE_BIN" ]; then
    exec "$GRADLE_BIN" "$@"
  fi
done
if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  JAVACMD="$JAVA_HOME/bin/java"
elif [ -x "/c/Program Files/Android/Android Studio/jbr/bin/java.exe" ]; then
  JAVACMD="/c/Program Files/Android/Android Studio/jbr/bin/java.exe"
else
  JAVACMD=java
fi
if [ -z "$ANDROID_HOME" ] && [ -d "/d/Android/Sdk" ]; then
  ANDROID_HOME="/d/Android/Sdk"
  export ANDROID_HOME
fi
exec "$JAVACMD" -Xmx64m -Xms64m -classpath "$APP_HOME/gradle/wrapper/gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain "$@"
