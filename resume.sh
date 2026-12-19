#!/usr/bin/env bash
# WeChatAI 断点恢复脚本：一条命令重建并验证当前状态
# 用法: bash resume.sh            （构建+单测+打包）
#       DEVICE_E2E=1 bash resume.sh（额外跑真机 E2E，需设备在线）
set -u
cd "$(dirname "$0")"
ROOT="$(pwd)"

echo "==== WeChatAI resume ===="
echo "root: $ROOT"

# ---------- 1. 工具链环境 ----------
DEFAULT_JAVA="/c/Program Files/HBuilderX.4.76.2025082103/HBuilderX/plugins/amazon-corretto"
if [ -z "${JAVA_HOME:-}" ] || [ ! -x "${JAVA_HOME}/bin/java.exe" ]; then
  export JAVA_HOME="$DEFAULT_JAVA"
fi
if [ ! -x "${JAVA_HOME}/bin/java.exe" ] && [ ! -x "${JAVA_HOME}/bin/java" ]; then
  echo "!! 未找到 JDK17，请设置 JAVA_HOME"; exit 1
fi
export ANDROID_HOME="${ANDROID_HOME:-$ROOT/toolchain/android-sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
if [ ! -d "$ANDROID_HOME/platforms/android-34" ]; then
  echo "!! 未找到 Android SDK platform-34（$ANDROID_HOME），请检查 toolchain/android-sdk"; exit 1
fi
echo "JAVA_HOME=$JAVA_HOME"
echo "ANDROID_HOME=$ANDROID_HOME"

# ---------- 2. local.properties ----------
if [ ! -f local.properties ]; then
  SDK_WIN="$(cygpath -w "$ANDROID_HOME" 2>/dev/null || echo "$ANDROID_HOME")"
  SDK_ESC="$(printf '%s' "$SDK_WIN" | sed 's/\\/\\\\/g')"
  printf 'sdk.dir=%s\n' "$SDK_ESC" > local.properties
  echo "已创建 local.properties: sdk.dir=$SDK_ESC"
fi

# ---------- 3. 清理可能残留的 adb 端口映射 ----------
if command -v adb >/dev/null 2>&1; then
  adb forward --remove-all >/dev/null 2>&1 || true
  adb reverse --remove-all >/dev/null 2>&1 || true
  if adb devices 2>/dev/null | grep -q "\tdevice$"; then
    echo "设备在线: $(adb devices | grep '\tdevice$' | head -1 | cut -f1)"
  else
    echo "提示: 当前没有在线 Android 设备；Build/单测/插件打包仍可继续。"
  fi
fi

# ---------- 4. 构建 + 单元测试 ----------
echo "\n[1/3] 构建 APK + 单元测试 ..."
./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon || { echo "!! 构建失败，请查看上方 Gradle 输出"; exit 1; }

# ---------- 5. 插件打包（同步到 assets 由 preBuild 自动完成） ----------
echo "\n[2/3] 打包 WAuxiliary 插件 ..."
python tools/build_plugin.py || { echo "!! 插件打包失败"; exit 1; }
mkdir -p dist
APP_VER=$(grep -m1 'versionName' app/build.gradle.kts | sed -E 's/.*"([^"]+)".*/\1/')
PLUGIN_VER=$(grep -m1 '^version' plugin/WeChatAI/info.prop | sed -E 's/.*= *//')
cp -f app/build/outputs/apk/debug/app-debug.apk "dist/WeChatAI-App-${APP_VER}-debug.apk" 2>/dev/null || true

# ---------- 6. 状态汇总 ----------
echo "\n[3/3] 交付物："
ls -la dist/ 2>/dev/null || true
echo "APK   : $ROOT/app/build/outputs/apk/debug/app-debug.apk"
echo "插件  : $ROOT/dist/WeChatAI-Plugin-${PLUGIN_VER}.zip"
echo "\n当前 git 状态："
git status --short 2>/dev/null | head -20 || echo "（未初始化 git）"

# ---------- 7. 可选真机 E2E ----------
if [ "${DEVICE_E2E:-0}" = "1" ]; then
  echo "\n[E2E] 运行真机端到端测试（如首次安装，请先在桌面手动点开一次 App）..."
  python tools/e2e_test.py || echo "!! E2E 未全绿（按 AGENTS.md 与 docs/06-testing.md 排查）"
fi

echo "\n==== 恢复完成 ===="
echo "下一步请阅读 AGENTS.md 与 HANDOVER_NEXT.md（唯一实时交接看板），按路由表按需读取专题文档与测试手册 docs/06-testing.md。"