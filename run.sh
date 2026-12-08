#!/usr/bin/env bash
# 一键编译并运行 Z 程序： ./run.sh examples/factorial.z
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
if [ "$#" -lt 1 ]; then
  echo "用法: ./run.sh <source.z> [output.zbc]"
  exit 1
fi

SRC="$1"
OUT="${2:-$ROOT/build/out.zbc}"

[ -f "$ROOT/build/zc.jar" ]  || { echo "请先运行 ./build.sh"; exit 1; }
[ -f "$ROOT/build/zvm.jar" ] || { echo "请先运行 ./build.sh"; exit 1; }

echo "--- 编译 $SRC ---"
java -jar "$ROOT/build/zc.jar" "$SRC" -o "$OUT"
echo "--- 运行 $OUT ---"
java -jar "$ROOT/build/zvm.jar" "$OUT"
