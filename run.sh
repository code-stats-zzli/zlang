#!/usr/bin/env bash
# 一键编译并运行 Z 程序： ./run.sh examples/factorial.z
# 使用单模块 Maven 产物 target/zlang.jar。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
if [ "$#" -lt 1 ]; then
  echo "用法: ./run.sh <source.z> [output.zbc]"
  exit 1
fi

SRC="$1"
OUT="${2:-$ROOT/build/out.zbc}"
JAR="$ROOT/zlang-core/target/z.jar"

if [ ! -f "$JAR" ]; then
  echo "请先运行 ./mvnw clean package" >&2
  exit 1
fi

mkdir -p "$(dirname "$OUT")"
echo "--- 编译 $SRC ---"
java -cp "$JAR" z.compiler.Main "$SRC" -o "$OUT"
echo "--- 运行 $OUT ---"
java -cp "$JAR" z.runtime.Main "$OUT"
