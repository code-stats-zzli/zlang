#!/usr/bin/env bash
# zlib 单独 z 入口：提取内嵌标准库 + 编译 z 类库后独立运行 zlib/main.z
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"

if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  JAVA="$JAVA_HOME/bin/java"
else
  JAVA="java"
fi

JAR="$ROOT/../zlang-core/target/z.jar"
LIB="$ROOT/.zrun/lib"
mkdir -p "$LIB"

CMD_PREFIX=""
if command -v cygpath >/dev/null 2>&1; then
  CMD_PREFIX="chcp 65001 >nul && "
fi
if command -v cygpath >/dev/null 2>&1 && [[ "$JAVA" = /* ]]; then
  JAVA_FOR_Z="$(cygpath -w "$JAVA.exe")"
else
  JAVA_FOR_Z="$JAVA"
fi

python -c "import zipfile,sys; z=zipfile.ZipFile(sys.argv[1]); open(sys.argv[2],'wb').write(z.read('z/stdlib/stdlib.zbc'))" "$JAR" "$LIB/stdlib.zbc"
"$JAVA" -Dfile.encoding=UTF-8 -cp "$JAR" z.compiler.ZbcMain "$ROOT/src/main/z/z" \
  --out-dir "$LIB" --lib "$LIB" --stdlib --keep-going
exec "$JAVA" -cp "$JAR" z.engine.Main zlib/main.z --lib "$LIB" \
  --net --process --fs-root . --args "$JAVA_FOR_Z" "$CMD_PREFIX"
