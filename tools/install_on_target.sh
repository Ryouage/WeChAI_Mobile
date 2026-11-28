#!/usr/bin/env bash
# 在目标设备（已 root + Zygisk，已安装 LSPosed + WAuxiliary 并启用微信作用域）上安装 WeChatAI
# 用法: bash tools/install_on_target.sh
# 说明: 本脚本在无 root 的本地联调设备上没有做端到端验证；失败时请按 docs/03-installation.md 手动操作。
set -e
export MSYS_NO_PATHCONV=1
cd "$(dirname "$0")/.."
ROOT="$(pwd)"

APK="${APK:-$ROOT/dist/WeChatAI-App-1.7.12-debug.apk}"
PLUGIN_SRC="$ROOT/plugin/WeChatAI"
DST="${PLUGIN_DST:-/sdcard/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI}"

echo "==== WeChatAI 目标设备安装 ===="
if ! adb get-state >/dev/null 2>&1; then
  echo "!! 没有检测到 adb 设备，请连接目标设备并开启 USB 调试"; exit 1
fi
echo "设备: $(adb devices | grep '\tdevice$' | head -1 | cut -f1)"

if [ ! -f "$APK" ]; then
  echo "!! APK 不存在: $APK"
  echo "   请先运行: bash resume.sh   （或改为 APK=... 指定路径）"
  exit 1
fi
echo "[1/4] 安装 App: $APK"
adb install -r "$APK"

echo "[2/4] 准备插件目录: $DST"
adb shell "mkdir -p '$DST' '$DST/src'"

echo "[3/4] 推送插件文件"
adb push "$PLUGIN_SRC/info.prop" "$DST/info.prop"
adb push "$PLUGIN_SRC/main.java" "$DST/main.java"
adb push "$PLUGIN_SRC/readme.md" "$DST/readme.md"
for f in "$PLUGIN_SRC"/src/*.java; do
  adb push "$f" "$DST/src/$(basename "$f")"
done
echo "--- 设备上的插件文件 ---"
adb shell "ls -la '$DST' '$DST/src'"

echo "[4/4] 安装完成，接下来请手动完成："
cat <<'EOF'

  1. 打开一次 WeChatAI App（首次安装必须手动点开一次），授权通知，并在系统设置中允许自启动/后台运行；
  2. 微信 → 设置 → WAuxiliary → 插件管理，启用「WeChatAI 微信智能体」；
  3. 点击插件设置：桥接地址 127.0.0.1:18765、访问令牌（App「设置 → 桥接服务」中复制），点「测试连接」；
  4. App「模型」页配置大模型 API Key / 模型名，点「测试连接」；
  5. 按 docs/06-testing.md §5 做目标设备功能验收（私聊/群聊/白名单/静默/限频/记忆/人格/重启恢复）。

  注意：若插件列表中没有 WeChatAI，确认 LSPosed 作用域含微信、微信版本在 WAuxiliary 适配范围内，
        以及插件目录是否正确（可在 App「设置 → 插件部署」查看目标路径）。
EOF
