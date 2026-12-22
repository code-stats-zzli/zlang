#!/usr/bin/env bash
# 标准类库构建：将 stdlib/ 下全部 .z 按 package 编译为 ZBC3 .zbc
# 用法: bash stdlib/build.sh [输出目录]
# 默认输出: build/stdlib/lib（按 package 分目录，如 std/util/Counter.zbc）
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
JAR="$ROOT/zlang-core/target/z.jar"
OUT="${1:-$ROOT/build/stdlib/lib}"

if [ ! -f "$JAR" ]; then
  echo "请先运行 ./mvnw clean package" >&2
  exit 1
fi

rm -rf "$OUT"
mkdir -p "$OUT"

SOURCES=$(find "$ROOT/stdlib" -path "$ROOT/stdlib/tests" -prune -o -type f -name '*.z' -print | sort)

# 前几遍容忍类间前向引用失败，逐轮产出签名；最后一遍在完整签名表上重新编译全部类。
for pass in 1 2 3 4 5 6; do
  for src in $SOURCES; do
    java -cp "$JAR" z.compiler.ZbcMain "$src" --out-dir "$OUT" --lib "$OUT" 2>/dev/null || true
  done
done
for src in $SOURCES; do
  java -cp "$JAR" z.compiler.ZbcMain "$src" --out-dir "$OUT" --lib "$OUT"
done

if [ -f "$ROOT/stdlib/zlib.json" ]; then
  cp "$ROOT/stdlib/zlib.json" "$OUT/zlib.json"
  java -cp "$JAR" z.compiler.ZbcDocMain "$OUT" -o "$OUT/API.md"
fi

echo "标准类库输出: $OUT"
