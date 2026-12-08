#!/usr/bin/env bash
# 动态渲染演示：按目录加载 .z 源码 -> 运行 -> 热重载 render.z -> 再次运行
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ENGINE_JAR="$ROOT/zengine/target/zengine.jar"
[ -f "$ENGINE_JAR" ] || { echo "请先运行 ./mvnw package" >&2; exit 1; }

if [[ "$OSTYPE" == msys* || "$OSTYPE" == cygwin* ]]; then SEP=';'; else SEP=':'; fi
OUT="$ROOT/build/demo-classes"
DEMO_DIR="$ROOT/demos/dynamic-render"
mkdir -p "$OUT"

# Git Bash 的 /d/... 路径需转换为 Windows 路径，否则 JVM 无法识别 classpath。
if command -v cygpath >/dev/null 2>&1; then
  ENGINE_JAR="$(cygpath -w "$ENGINE_JAR")"
  OUT="$(cygpath -w "$OUT")"
  DEMO_DIR="$(cygpath -w "$DEMO_DIR")"
  DEMO_JAVA="$(cygpath -w "$ROOT/demos/DynamicRenderDemo.java")"
else
  DEMO_JAVA="$ROOT/demos/DynamicRenderDemo.java"
fi

javac -encoding UTF-8 -cp "$ENGINE_JAR" -d "$OUT" "$DEMO_JAVA"
java -cp "$ENGINE_JAR$SEP$OUT" DynamicRenderDemo "$DEMO_DIR"
