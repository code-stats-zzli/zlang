#!/usr/bin/env bash
# 默认 z main 入口（z 为主）：直接以 Z 引擎运行 zlang-web 前端与全部 Z 业务
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"

if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  JAVA="$JAVA_HOME/bin/java"
else
  JAVA="java"
fi

# 把当前 JVM 绝对路径与 Windows UTF-8 代码页前缀注入 Z 后端
CMD_PREFIX=""
if command -v cygpath >/dev/null 2>&1; then
  CMD_PREFIX="chcp 65001 >nul && "
fi
if command -v cygpath >/dev/null 2>&1 && [[ "$JAVA" = /* ]]; then
  JAVA_FOR_Z="$(cygpath -w "$JAVA.exe")"
else
  JAVA_FOR_Z="$JAVA"
fi

JAR="$ROOT/../zlang-core/target/z.jar"
exec "$JAVA" -cp "$JAR" z.engine.Main src/main/z --stdlib --net --process --fs-root . --args "$JAVA_FOR_Z" "$CMD_PREFIX"
