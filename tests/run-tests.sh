#!/usr/bin/env bash
# Golden tests（兼容脚本）：examples/*.z 的输出与 tests/golden/<name>.expected 比对
# 推荐的测试入口是 Maven：./mvnw test
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BUILD="$ROOT/build"
GOLDEN="$ROOT/tests/golden"

if [ -f "$ROOT/zc/target/zc.jar" ] && [ -f "$ROOT/zvm/target/zvm.jar" ]; then
  ZC_JAR="$ROOT/zc/target/zc.jar"
  ZVM_JAR="$ROOT/zvm/target/zvm.jar"
elif [ -f "$BUILD/zc.jar" ] && [ -f "$BUILD/zvm.jar" ]; then
  ZC_JAR="$BUILD/zc.jar"
  ZVM_JAR="$BUILD/zvm.jar"
else
  echo "请先运行 ./mvnw package（或 ./build.sh）" >&2
  exit 1
fi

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

  if ! java -jar "$ZC_JAR" "$src" -o "$zbc" > "$BUILD/test-out/$name.compile.log" 2>&1; then
    echo "FAIL $name: 编译失败"
    cat "$BUILD/test-out/$name.compile.log"
    fail=$((fail + 1))
    continue
  fi

  if ! java -jar "$ZVM_JAR" "$zbc" > "$actual" 2> "$BUILD/test-out/$name.runtime.log"; then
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
