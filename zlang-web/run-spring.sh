#!/usr/bin/env bash
# Spring 兼容入口：Spring 仅作宿主，业务与 HTTP 全部交由 src/main/z 的 Z 引擎（默认以 z 为主）
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"

if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  JAVA="$JAVA_HOME/bin/java"
else
  JAVA="java"
fi

JAR="$ROOT/target/dev.zlang-zlang-web-demo-0.9.2-beta.jar"
if [ -n "${JAVA_HOME:-}" ]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
"$ROOT/../mvnw" -q -f "$ROOT/../pom.xml" -pl zlang-web -am package -DskipTests

exec "$JAVA" -Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8 -Dsun.stderr.encoding=UTF-8 -jar "$JAR"
