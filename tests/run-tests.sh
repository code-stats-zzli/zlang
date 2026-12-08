#!/usr/bin/env bash
# Golden tests：examples/*.z 的输出与 tests/golden/<name>.expected 比对
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BUILD="$ROOT/build"
GOLDEN="$ROOT/tests/golden"

[ -f "$BUILD/zc.jar" ]  || { echo "请先运行 ./build.sh"; exit 1; }
[ -f "$BUILD/zvm.jar" ] || { echo "请先运行 ./build.sh"; exit 1; }

mkdir -p "$BUILD/test-out"
pass=0
fail=0

for src in "$ROOT"/examples/*.z; do
  name="$(basename "$src" .z)"
  expected="$GOLDEN/$name.expected"
  actual="$BUILD/test-out/$name.actual"
  zbc="$BUILD/test-out/$name.zbc"

  if [ ! -f "$expected" ]; then
    echo "SKIP $name（无 golden 文件）"
    continue
  fi

  if ! java -jar "$BUILD/zc.jar" "$src" -o "$zbc" > "$BUILD/test-out/$name.compile.log" 2>&1; then
    echo "FAIL $name: 编译失败"
    cat "$BUILD/test-out/$name.compile.log"
    fail=$((fail + 1))
    continue
  fi

  if ! java -jar "$BUILD/zvm.jar" "$zbc" > "$actual" 2> "$BUILD/test-out/$name.runtime.log"; then
    echo "FAIL $name: 运行失败"
    cat "$BUILD/test-out/$name.runtime.log"
    fail=$((fail + 1))
    continue
  fi

  if diff -u "$expected" "$actual" > "$BUILD/test-out/$name.diff"; then
    echo "PASS $name"
    pass=$((pass + 1))
  else
    echo "FAIL $name: 输出不一致"
    cat "$BUILD/test-out/$name.diff"
    fail=$((fail + 1))
  fi
done

echo "------------------------------"
echo "结果: $pass 通过, $fail 失败"
[ "$fail" -eq 0 ]
