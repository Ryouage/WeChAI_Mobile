# WeChatAI · 微信个人 AI 智能体

> 基于开源 LSPosed 模块 **WAuxiliary** 的微信 AI 智能体：接入任意大模型 API，在安卓手机上**后台运行**，按设定的人格自主回复微信消息，并拥有**分层记忆**、**有限工具权限**与**可演化的人格/关系态度**。

## 两个组成部分

| 组件 | 说明 |
|---|---|
| **WeChatAI App**（本仓库 `app/`，Kotlin/Compose） | 大脑：大模型接入、分层记忆（SQLite）、人格与关系演化、工具权限、配置与调试界面、本机桥接服务 |
| **WeChatAI 插件**（本仓库 `plugin/WeChatAI/`，WAuxiliary 插件） | 手脚：运行在微信进程内，负责消息触发/过滤、把消息发给 App、把回复发到微信 |

两者通过 `127.0.0.1` 本机 HTTP 桥接通信（默认端口 18765，令牌鉴权），协议见 [docs/02-bridge-protocol.md](docs/02-bridge-protocol.md)。

```
微信消息 ──> WAuxiliary 插件 ──HTTP──> WeChatAI App（LLM + 分层记忆 + 人格 + 工具）
                 ▲                          │
                 └──────── 回复文本 ─────────┘
```

## 功能

- **自主回复微信消息**：私聊/群聊触发规则、黑白名单、@我、关键词/前缀、静默时段、限频、会话级暂停
- **分层记忆**：
  - L0 工作记忆：最近对话窗口
  - L1 情景记忆：从聊天中提取的事实/偏好/事件/约定，按相关度+时间+重要性检索
  - L2 关系摘要：每个联系人的滚动摘要与话题
  - L3 人格与关系状态：自我叙事、性格向量、对每个联系人的态度向量
  - L4 演化历史：可解释、可回滚的成长记录
- **人格自主演化（可选）**：初始人设可以很轻，AI 在长期聊天中通过"巩固 + 反思"逐步形成性格、改变对不同联系人的态度；所有变化有界（单次性格 ≤0.05、态度 ≤0.08），安全边界不可被改写
- **有限工具权限**：记忆检索/写入、时间、联网搜索、笔记、自我觉察；默认最小权限、可审计、限频
- **后台运行**支持前台服务、开机自启和常驻通知。首页与插件页分别显示最近通信和最近心跳，详见[插件在线状态](docs/03-installation.md#23-查看插件在线状态)。
- **无需微信也能调试**：App 内置「模拟聊天」，完整跑通记忆/人格/工具链路

## 快速开始

### 1. 构建 APK

环境：JDK 17、Android SDK（platform-34、build-tools 34.0.0）、Gradle 8.9（仓库已带 wrapper）。

```bash
./gradlew :app:assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
# 或一键恢复/构建：bash resume.sh
```

Windows 下可使用 `tools/build_apk.bat`（自动设置 JDK/SDK 路径）。

### 2. 安装 App

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

> 部分国产系统（如荣耀/华为）会拦截"从未手动启动过的侧载应用"的 adb 启动；请先在桌面手动点开一次 WeChatAI，之后即可正常使用 adb。

打开 App：
1. 「模型」页填入大模型 API Key / 模型名（支持 OpenAI 兼容、Anthropic、Gemini）；
2. 「人格」页按喜好写一两句初始人设（也可留空），选择是否开启演化；
3. 在「设置 → 后台与通知」启动后台服务并打开「开机自动启动」，按提示允许通知并加入电池白名单。ColorOS 还需在系统设置中允许 WeChatAI 自启动。手机重启后先完成首次解锁，详见[后台服务与系统自启动](docs/03-installation.md#22-后台服务与系统自启动)。

### 3. 部署微信插件

前提：**目标设备已 root + 启用 Zygisk**，安装并启用 **LSPosed（Zygisk 版）** 与 **WAuxiliary**（作用域勾选微信）。详细准备步骤见 [docs/03-installation.md](docs/03-installation.md)。

已实测目标环境：OnePlus PJZ110 / Android 17（SDK 37）/ KernelSU + Zygisk LSPosed / 微信 8.0.65 / WAuxiliary 1.2.7。部署前可运行 `bash tools/check_target.sh` 做只读检查。

- 方式 A：App「插件部署」页授予"所有文件访问权限"后点「部署插件」；
- 方式 B：手动把 `plugin/WeChatAI` 目录复制到
  `/storage/emulated/0/Android/media/com.tencent.mm/WAuxiliary/Plugin/WeChatAI`；
- 方式 C：`python tools/build_plugin.py` 生成 zip，用文件管理器解压到上述目录。

然后：微信 → 设置 → WAuxiliary → 插件管理 → 启用 WeChatAI → 打开插件设置，确认桥接地址（127.0.0.1:18765）与令牌和 App 一致 → 测试连接。

### 4. 验证

```bash
# core 单元测试
./gradlew :app:testDebugUnitTest
# 插件 JVM 仿真（Mock WA API + Mock App 桥接）
bash test/plugin-harness/run.sh
# E2E 主机回归（模拟 ADB 与 App，本机回环）
python -m unittest discover -s test/e2e-host -v
```

设备 E2E 使用没有微信和既有资料的独立 Android 次用户。参数和准备条件见 [测试手册](docs/06-testing.md#6-自动化资产) 与 [2026-12 归档 §18.29](docs/archive/testing/2026-12-acceptance.md#1829-12-07-待办全量收口dist-刷新--p2-b-停读真机复现--设备-e2e-新合同--语音夹具)。

## 仓库结构

```
AGENTS.md / CLAUDE.md    跨 Agent 协作入口与自动加载规范
HANDOVER_NEXT.md         实时单页交接看板（SSOT，≤130 行）
app/                     Android App（Kotlin + Compose）
  src/main/java/com/wechatai/app/core/   纯 JVM 核心：LLM 客户端、记忆、人格、工具、Agent、桥接
  src/main/java/com/wechatai/app/data/   SQLite 实现、设置仓库
  src/main/java/com/wechatai/app/service/ 前台服务、开机自启
  src/main/java/com/wechatai/app/ui/     Compose 控制台
  src/test/              JVM 单元测试
plugin/WeChatAI/         WAuxiliary 插件（info.prop + main.java + src/*.java）
test/plugin-harness/     插件 JVM 仿真测试（BeanShell + Mock WA API）
test/e2e-host/           隔离 E2E 主机回归（Python unittest）
tools/                   构建、Mock LLM、E2E 测试脚本
docs/                    静态红线/架构/协议/安装/记忆人格/工具安全/测试手册/限制
  prompts/               代码审查与新会话接力提示词
  handover/              历史交接归档
  archive/               历史变更日志与按月验收归档
```

## 文档

- [静态工程红线](docs/00-invariants.md)
- [架构设计](docs/01-architecture.md)
- [桥接协议](docs/02-bridge-protocol.md)
- [安装与配置](docs/03-installation.md)
- [分层记忆与人格演化](docs/04-memory-persona.md)
- [工具权限与安全](docs/05-tools-security.md)
- [测试与验证手册](docs/06-testing.md)
- [已知限制](docs/07-limitations.md)

## 安全与合规

- 本项目仅供个人学习与自用；请遵守微信用户协议与当地法律法规，不要用于骚扰、诈骗、自动化营销等用途。
- 大模型 API Key、聊天记录、记忆与人格数据只保存在本机；除你配置的大模型/搜索服务外不会上传。
- 桥接服务仅监听 127.0.0.1 并默认要求令牌；请勿关闭鉴权后在有恶意应用的设备上使用。
- AI 回复仍可能出错，请勿将账号安全、金钱交易等重要事务交给自动回复处理。

> 跨 Agent 入口：[AGENTS.md](AGENTS.md) · 实时交接看板：[HANDOVER_NEXT.md](HANDOVER_NEXT.md) · 新会话提示词：[docs/prompts/new-session.md](docs/prompts/new-session.md) · 代码审查提示词：[docs/prompts/code-review.md](docs/prompts/code-review.md)。
