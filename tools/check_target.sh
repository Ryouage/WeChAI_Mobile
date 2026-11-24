#!/usr/bin/env bash
# 目标设备（root + Zygisk）部署前只读检查：不修改设备任何内容
# 用法: bash tools/check_target.sh
set -u
export MSYS_NO_PATHCONV=1
PASS=0; WARN=0; FAIL=0
ok()   { PASS=$((PASS+1)); echo "PASS  $*"; }
warn() { WARN=$((WARN+1)); echo "WARN  $*"; }
bad()  { FAIL=$((FAIL+1)); echo "FAIL  $*"; }

echo "==== WeChatAI 目标设备检查（只读） ===="
if ! adb get-state >/dev/null 2>&1; then
  bad "未检测到 adb 设备"; exit 1
fi
SERIAL=$(adb devices | grep '\tdevice$' | head -1 | cut -f1)
MODEL=$(adb shell getprop ro.product.model 2>/dev/null | tr -d '\r')
BRAND=$(adb shell getprop ro.product.brand 2>/dev/null | tr -d '\r')
REL=$(adb shell getprop ro.build.version.release 2>/dev/null | tr -d '\r')
SDK=$(adb shell getprop ro.build.version.sdk 2>/dev/null | tr -d '\r')
ok "设备已连接: $SERIAL $BRAND $MODEL / Android $REL (SDK $SDK)"

ROOTID=$(adb shell 'su -c id' 2>/dev/null | tr -d '\r')
if echo "$ROOTID" | grep -q "uid=0(root)"; then ok "root 可用: $(echo "$ROOTID" | cut -c1-60)"; else bad "root 不可用（su -c id 失败）"; fi

ZMODS=$(adb shell 'su -c "ls /data/adb/modules 2>/dev/null"' 2>/dev/null | tr -d '\r')
if echo "$ZMODS" | grep -qiE 'zygisk|lsposed'; then
  ok "Zygisk/LSPosed 模块: $(echo "$ZMODS" | grep -iE 'zygisk|lsposed' | tr '\n' ' ')"
else
  bad "未发现 Zygisk/LSPosed 模块"
fi

WAUXLOG=$(adb shell 'su -c "grep -h -i wauxv /data/adb/lspd/log/modules_*.log 2>/dev/null | tail -3"' 2>/dev/null | tr -d '\r')
if echo "$WAUXLOG" | grep -qi "loading module: WAuxiliary"; then
  ok "WAuxiliary 已注入微信进程: $(echo "$WAUXLOG" | grep -o 'WAuxiliary1[^ ]*' | head -1)"
else
  warn "未在 LSPosed 日志中找到 WAuxiliary 注入记录；请确认 LSPosed 作用域含微信并重启微信"
fi

WXVER=$(adb shell dumpsys package com.tencent.mm 2>/dev/null | grep -m1 versionName | sed 's/.*versionName=//' | tr -d '\r')
if [ -n "$WXVER" ]; then ok "微信版本: $WXVER（WAuxiliary 官方适配 8.0.44~8.0.65，请核对）"; else bad "未安装微信 com.tencent.mm"; fi

for pkg in io.github.wauxv.v1 me.hd.wauxv; do
  v=$(adb shell dumpsys package $pkg 2>/dev/null | grep -m1 versionName | sed 's/.*versionName=//' | tr -d '\r')
  if [ -n "$v" ]; then ok "WAuxiliary 包 $pkg: $v"; fi
done

PLUGIN_DIR="/sdcard/Android/media/com.tencent.mm/WAuxiliary/Plugin"
if adb shell "test -d $PLUGIN_DIR" >/dev/null 2>&1; then
  ok "插件目录存在: $PLUGIN_DIR"
  LIST=$(adb shell "ls $PLUGIN_DIR" 2>/dev/null | tr -d '\r' | tr '\n' ' ')
  echo "      现有内容: $LIST"
  if adb shell "test -d $PLUGIN_DIR/WeChatAI" >/dev/null 2>&1; then ok "WeChatAI 插件已存在"; else warn "WeChatAI 插件尚未部署"; fi
else
  bad "插件目录不存在（需先在微信中启用 WAuxiliary 并打开一次）"
fi

APPV=$(adb shell dumpsys package com.wechatai.app 2>/dev/null | grep -m1 versionName | sed 's/.*versionName=//' | tr -d '\r')
if [ -n "$APPV" ]; then ok "WeChatAI App 已安装: $APPV"; else warn "WeChatAI App 尚未安装"; fi

PAGESIZE=$(adb shell getconf PAGE_SIZE 2>/dev/null | tr -d '\r')
if [ "$PAGESIZE" = "16384" ]; then
  warn "设备页大小 16KB：需确认 APK native 库 16KB 对齐（当前构建为 4KB 打包）"
else
  ok "设备页大小: ${PAGESIZE:-未知}（4KB，无 16KB 对齐要求）"
fi
ok "ABI: $(adb shell getprop ro.product.cpu.abilist 2>/dev/null | tr -d '\r')"

echo
echo "结果: PASS=$PASS WARN=$WARN FAIL=$FAIL"
echo "下一步（需用户批准后执行）:"
echo "  1) adb install -r dist/WeChatAI-App-1.0.0-debug.apk"
echo "  2) bash tools/install_on_target.sh   # 会把插件推到 $PLUGIN_DIR/WeChatAI"
echo "  3) 重启微信使插件加载，然后用 App 调试接口验证插件心跳与配置同步"
[ $FAIL -eq 0 ]
