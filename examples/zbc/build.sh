#!/usr/bin/env bash
# 独立类库示例：先由 stdlib/build.sh 构建标准库，再无源码编译 app，最后挂载 .zbc 运行。
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
JAR="$ROOT/zlang-core/target/z.jar"
OUT="${1:-$ROOT/build/zbc-example}"

bash "$ROOT/stdlib/build.sh" "$OUT/lib"
java -cp "$JAR" z.compiler.Main "$ROOT/examples/zbc/app/Main.z" -o "$OUT/app.zbc2" --lib "$OUT/lib"
java -cp "$JAR" z.vm.Main "$OUT/app.zbc2" --lib "$OUT/lib"
