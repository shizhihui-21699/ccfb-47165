#!/usr/bin/env bash
# 运行内置自检（传播公式、约束、DP、Agent 工具回路）
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"
./build.sh
if [ -z "${JAVA_HOME:-}" ]; then
  for c in /opt/homebrew/opt/openjdk@21 /opt/homebrew/opt/openjdk@17 /opt/homebrew/opt/openjdk; do
    [ -x "$c/bin/java" ] && export JAVA_HOME="$c" && break
  done
fi
exec "$JAVA_HOME/bin/java" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp out rc.tac.Tests "$@"
