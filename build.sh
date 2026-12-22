#!/usr/bin/env bash
# Z 语言构建脚本（兼容路径）：无需 Maven，仅用 JDK 直接编译单模块源码到 build/classes。
# 推荐入口仍是 ./mvnw clean verify（含测试与 fat jar）。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
BUILD="$ROOT/build"
cd "$ROOT"

# 某些环境 PATH 只有 java/javac 的 shim，没有 jar；这里主动定位。
find_jar() {
  local candidate
  if command -v jar >/dev/null 2>&1 && jar --version >/dev/null 2>&1; then
    command -v jar; return 0
  fi
  for candidate in /c/Program\ Files/Java/*/bin/jar /c/Program\ Files/Eclipse\ Adoptium/*/bin/jar; do
    if [ -x "$candidate" ] && "$candidate" --version >/dev/null 2>&1; then
      printf '%s\n' "$candidate"; return 0
    fi
  done
  if [ -n "${JAVA_HOME:-}" ]; then
    local jhome
    jhome="$(cygpath -u "$JAVA_HOME" 2>/dev/null || printf '%s' "$JAVA_HOME")"
    candidate="$jhome/bin/jar"
    if [ -x "$candidate" ] && "$candidate" --version >/dev/null 2>&1; then
      printf '%s\n' "$candidate"; return 0
    fi
  fi
  candidate="$(dirname "$(command -v javac)")/jar"
  if [ -x "$candidate" ] && "$candidate" --version >/dev/null 2>&1; then
    printf '%s\n' "$candidate"; return 0
  fi
  return 1
}

JAR="$(find_jar)" || { echo "找不到 JDK 的 jar 工具"; exit 1; }

echo "[1/2] 编译 zlang-core 全部源码..."
rm -rf "$BUILD/classes"
mkdir -p "$BUILD/classes"
javac -encoding UTF-8 -d "$BUILD/classes" $(find "$ROOT/zlang-core/src/main/java" -name "*.java")

echo "[2/2] 打包 zlang.jar..."
"$JAR" cfe "$BUILD/zlang.jar" z.Launcher -C "$BUILD/classes" .

echo "完成: $BUILD/zlang.jar"
