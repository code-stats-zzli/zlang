#!/usr/bin/env bash
# 运行 zlib Z 源码级启动与日志测试（编译 src/z -> ZBC3 类库，再用 ZTestMain 执行 tests/）
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"

if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  JAVA="$JAVA_HOME/bin/java"
else
  JAVA="java"
fi

OUT="${ZLIB_TEST_OUT:-$ROOT/.zrun-test/lib}"
mkdir -p "$OUT"

EXPECTED=$(find "$ROOT/src/main/z/z" -type f -name '*.z' | wc -l)
# ZbcMain 目录模式单次 JVM 编译全部源码；--keep-going 写出已成功单元，类间签名来自 --lib，多轮直至收敛。
for pass in 1 2 3 4 5; do
  if LOG=$("$JAVA" -Dfile.encoding=UTF-8 -cp ../zlang-core/target/z.jar z.compiler.ZbcMain "$ROOT/src/main/z/z" \
      --out-dir "$OUT" --lib "$OUT" --stdlib --keep-going 2>&1); then
    RC=0
  else
    RC=$?
  fi
  COUNT=$(find "$OUT" -name '*.zbc' | wc -l)
  echo "[test.sh] 第 $pass 轮编译完成：$COUNT / $EXPECTED 个类库单元"
  if [ "$RC" -eq 0 ] && [ "$COUNT" -ge "$EXPECTED" ]; then
    break
  fi
  if [ "$pass" -eq 5 ]; then
    echo "$LOG" | grep -v "^编译成功" || true
    echo "[test.sh] 类库编译未收敛" >&2
    exit 1
  fi
done

exec "$JAVA" -Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8 -Dsun.stderr.encoding=UTF-8 \
  -cp ../zlang-core/target/z.jar z.engine.ZTestMain "$ROOT/tests" --stdlib --net --lib "$OUT" --fs-root "$ROOT"
