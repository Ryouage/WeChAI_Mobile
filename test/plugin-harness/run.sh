#!/usr/bin/env bash
# WeChatAI WAuxiliary 插件 JVM 仿真测试
# 用法: bash run.sh [mock|real] [port] [token]
set -e
cd "$(dirname "$0")"
JH="${JAVA_HOME:-/c/Program Files/HBuilderX.4.76.2025082103/HBuilderX/plugins/amazon-corretto}"
JAVA="$JH/bin/java.exe"
JAVAC="$JH/bin/javac.exe"
MODE="${1:-mock}"
PORT="${2:-18777}"
TOKEN="${3:-${WCAI_HARNESS_TOKEN:-test-token}}"
rm -rf out && mkdir -p out
"$JAVAC" -encoding UTF-8 -cp "lib/bsh-2.0b5.jar;lib/json-20240303.jar" -d out $(find src -name '*.java')
"$JAVA" -Dfile.encoding=UTF-8 -cp "lib/bsh-2.0b5.jar;lib/json-20240303.jar;out" harness.Harness ../../plugin/WeChatAI mock_prelude.bsh "$MODE" "$PORT" "$TOKEN"
