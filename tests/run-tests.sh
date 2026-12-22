#!/usr/bin/env bash
# Golden tests（兼容脚本）：examples/*.z 的输出与 tests/golden/<name>.expected 比对
# 推荐的测试入口是 Maven：./mvnw test
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BUILD="$ROOT/build"
GOLDEN="$ROOT/tests/golden"
JAR="$ROOT/zlang-core/target/z.jar"

if [ ! -f "$JAR" ]; then
  echo "请先运行 ./mvnw clean package" >&2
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

  if ! java -cp "$JAR" z.compiler.Main "$src" -o "$zbc" > "$BUILD/test-out/$name.compile.log" 2>&1; then
    echo "FAIL $name: 编译失败"
    cat "$BUILD/test-out/$name.compile.log"
    fail=$((fail + 1))
    continue
  fi

  if ! java -cp "$JAR" z.runtime.Main "$zbc" > "$actual" 2> "$BUILD/test-out/$name.runtime.log"; then
    echo "FAIL $name: 运行失败"
    cat "$BUILD/test-out/$name.runtime.log"
    fail=$((fail + 1))
    continue
  fi

  # Windows JVM 的 println 输出 CRLF，golden 为 LF；归一化行尾后比对。
  tr -d '\r' < "$actual" > "$BUILD/test-out/$name.norm"

  if diff -u "$expected" "$BUILD/test-out/$name.norm" > "$BUILD/test-out/$name.diff"; then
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
