#!/usr/bin/env bash
# 运行 stdlib/tests 下的 Z 源码级单元测试（先执行 stdlib/build.sh）
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
JAR="$ROOT/zlang-core/target/z.jar"
LIB="${1:-$ROOT/build/stdlib/lib}"

if [ ! -f "$JAR" ]; then
  echo "请先运行 ./mvnw clean package" >&2
  exit 1
fi
if [ ! -d "$LIB" ]; then
  echo "缺少标准类库产物: $LIB（请先运行 bash stdlib/build.sh）" >&2
  exit 1
fi

java -cp "$JAR" z.engine.ZTestMain "$ROOT/stdlib/tests" --lib "$LIB"
