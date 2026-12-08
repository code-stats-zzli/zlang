#!/usr/bin/env bash
# 一键编译并运行 Z 程序： ./run.sh examples/factorial.z
# 优先使用 Maven 产物（zc/target/zc.jar、zvm/target/zvm.jar），
# 未执行 Maven 构建时回退到旧版 build.sh 产物。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
if [ "$#" -lt 1 ]; then
  echo "用法: ./run.sh <source.z> [output.zbc]"
  exit 1
fi

SRC="$1"
OUT="${2:-$ROOT/build/out.zbc}"

if [ -f "$ROOT/zc/target/zc.jar" ] && [ -f "$ROOT/zvm/target/zvm.jar" ]; then
  ZC_JAR="$ROOT/zc/target/zc.jar"
  ZVM_JAR="$ROOT/zvm/target/zvm.jar"
elif [ -f "$ROOT/build/zc.jar" ] && [ -f "$ROOT/build/zvm.jar" ]; then
  ZC_JAR="$ROOT/build/zc.jar"
  ZVM_JAR="$ROOT/build/zvm.jar"
else
  echo "请先运行 ./mvnw package（或 ./build.sh）" >&2
  exit 1
fi

mkdir -p "$(dirname "$OUT")"
echo "--- 编译 $SRC ---"
java -jar "$ZC_JAR" "$SRC" -o "$OUT"
echo "--- 运行 $OUT ---"
java -jar "$ZVM_JAR" "$OUT"
