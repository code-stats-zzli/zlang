#!/usr/bin/env bash
# Z 语言构建脚本：无需 Maven/Gradle，仅依赖 JDK（javac / jar）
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

rm -rf "$BUILD"
mkdir -p "$BUILD/zc-classes" "$BUILD/zvm-classes"

echo "[1/4] 编译 zc 编译器..."
javac -encoding UTF-8 -d "$BUILD/zc-classes" $(find zc/src/main/java -name "*.java")

echo "[2/4] 编译 zvm 运行时..."
javac -encoding UTF-8 -d "$BUILD/zvm-classes" $(find zvm/src/main/java -name "*.java")

echo "[3/4] 打包 zc.jar / zvm.jar..."
"$JAR" cfe "$BUILD/zc.jar"  zc.Main  -C "$BUILD/zc-classes"  .
"$JAR" cfe "$BUILD/zvm.jar" zvm.Main -C "$BUILD/zvm-classes" .

echo "[4/4] 完成"
echo "  $BUILD/zc.jar"
echo "  $BUILD/zvm.jar"
