#!/usr/bin/env bash
# 运行战术助手。用法: ./run.sh [demo|ask|plan|prop|serve-model|gen-data] [参数...]
# 例: ./run.sh demo
#     ./run.sh ask "现在该去哪个波段？"
#     ./run.sh plan --hours 4 --mc 20000
#     ./run.sh serve-model --port 8787
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"
./build.sh

if [ -z "${JAVA_HOME:-}" ]; then
  if [ -x /usr/libexec/java_home ]; then
    JH="$(/usr/libexec/java_home -v 17+ 2>/dev/null || true)"
    [ -n "$JH" ] && export JAVA_HOME="$JH"
  fi
fi
[ -z "${JAVA_HOME:-}" ] && for c in /opt/homebrew/opt/openjdk@21 /opt/homebrew/opt/openjdk@17 /opt/homebrew/opt/openjdk; do
  [ -x "$c/bin/java" ] && export JAVA_HOME="$c" && break
done

exec "$JAVA_HOME/bin/java" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 \
  -cp out rc.tac.Main "$@"
