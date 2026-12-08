#!/usr/bin/env bash
# Maven Wrapper：无需全局安装 mvn，首次运行自动下载 Maven 3.9.11
set -euo pipefail

BASE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
JAR="$BASE_DIR/.mvn/wrapper/maven-wrapper.jar"

if [ ! -f "$JAR" ]; then
  echo "缺少 $JAR" >&2
  exit 1
fi

exec java "-Dmaven.multiModuleProjectDirectory=$BASE_DIR" -cp "$JAR" org.apache.maven.wrapper.MavenWrapperMain "$@"
