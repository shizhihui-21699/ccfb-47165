#!/usr/bin/env bash
# 编译无线电竞赛战术助手（纯 JDK，无第三方依赖，无需联网）
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"

# 定位 JDK 17+：优先 JAVA_HOME，其次 macOS java_home，再找 Homebrew openjdk
if [ -z "${JAVA_HOME:-}" ]; then
  if [ -x /usr/libexec/java_home ]; then
    JH="$(/usr/libexec/java_home -v 17+ 2>/dev/null || true)"
    [ -n "$JH" ] && export JAVA_HOME="$JH"
  fi
fi
if [ -z "${JAVA_HOME:-}" ] || [ ! -x "${JAVA_HOME}/bin/javac" ]; then
  for c in /opt/homebrew/opt/openjdk@21 /opt/homebrew/opt/openjdk@17 /opt/homebrew/opt/openjdk; do
    if [ -x "$c/bin/javac" ]; then export JAVA_HOME="$c"; break; fi
  done
fi
if [ -z "${JAVA_HOME:-}" ] || [ ! -x "${JAVA_HOME}/bin/javac" ]; then
  echo "找不到 JDK 17+，请安装 JDK 或设置 JAVA_HOME" >&2
  exit 1
fi
echo "使用 JDK: $JAVA_HOME ($("$JAVA_HOME/bin/javac" -version 2>&1))"

rm -rf out
mkdir -p out
find src/main/java src/test/java -name '*.java' > /tmp/tac-sources.txt
"$JAVA_HOME/bin/javac" -encoding UTF-8 --release 17 -d out @/tmp/tac-sources.txt
echo "编译完成 -> out/"
