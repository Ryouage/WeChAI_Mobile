# 测试验收归档：2026-12（§18.10–§18.45）

> 冷归档：自原 `docs/06-testing.md` 第 1320–1908 行无损迁出。后续新真机验收请按月追加至 `docs/archive/testing/YYYY-MM-acceptance.md`。
> 仅在明确溯源时阅读。[返回测试运行手册](../../06-testing.md) · [2026-11 归档](2026-11-phase-a-to-c4.md)

### 18.10 2026-12-04 审查遗留修复离线验证

起点为 `c1af236`，附带报告为 `reports/code-review-20261203.md`。本次设备离线，源码插件为 1.4.4、协议 v1、DB v2。此前的设备部署和 P1 验收见 [归档 §0.0-5](../../handover/history-2026-11-to-12.md#5-代码审查-p1-修复2026-12-03本轮) 与 [§0.0-6](../../handover/history-2026-11-to-12.md#6-真机部署与-voicewav-instrumented-验证2026-12-04)。当前交付另见 [交接首页](../../../HANDOVER_NEXT.md)。

| 验证 | 覆盖 |
| --- | --- |
| App JVM 自动化 | 同文不同 ID／发送者、未知时间、旧库混合单位截窗，SQLite 精确前缀删除，缓存原子并发发布，语音转写只在用户角色，回复和工具请求总字符预算，备份规则，鉴权前置、半包拒绝、停机回收和媒体／文本池隔离 |
| 网络测试 | 只在主机回环使用合成 ASR 端点，验证 multipart、拒绝自动重定向、超长和慢速响应降级。表情下载使用模拟 DNS 和受控传输断言地址校验、分块字节预算与总期限 |
| 插件 JVM 仿真 | 主用户／分身目录和内容归属，缩略图与原图独立分支，语音精确路径、缺失／歧义、大小门槛、失败清理、XML 属性、队列老化、停用及慢唤醒 |
| 变异 | 在四份临时副本分别破坏 Context 取根、缩略图、原图和精确语音路径。四份均触发对应失败断言 |
| Android 用例 | `ReviewRegressionInstrumentedTest` 使用测试 APK 的私有数据库，包含暂停与静默、并发重复投递、删除期间的巩固取消、Android SQLite 删除计数、敏感路由和唤醒组件可见性 |

最终强制重跑 JVM **342/342**（30 个套件），插件 **134/134**。四组变异在独立副本触发预期断言。`assembleDebug` 和 `assembleDebugAndroidTest` 构建成功，APK 内置插件的 9 个文件逐字节匹配 1.4.4 源码。AAPT 确认 `WakeService` 非导出及两套备份规则。Python 脚本语法检查及主用户拒绝路径通过。Android 测试 APK 已构建，设备用例未执行。本地 App 和测试 APK 的证书一致。该证书与上次 `dist` 交付的 APK 证书不同，本次构建用于本地验证。

设备端仍需验证 WA 宿主兼容、MediaCodec、ColorOS 唤醒、真实腾讯 CDN 以及 OEM 备份和迁移。语音没有可靠 bufid 的设备仍使用 `[语音]` 占位。

E2E 脚本要求提前在独立测试用户安装 debug App，并设置专用桥接端口。脚本拒绝主用户和已有用户数据，申请不会覆盖现有条目的 ADB 转发，退出时清理本次映射。以下为参数示例。

```bash
python tools/e2e_test.py --serial TEST_SERIAL --user 110 \
  --device-bridge-port 18776 --host-bridge-port 28776 \
  --device-llm-port 19091 --host-llm-port 29091
```

### 18.11 2026-12-04 至 12-05 分身真机回归

ColorOS PJZ110，分身 user 999。同签名覆盖安装 App 1.8.1（31）和分身测试 APK。安装前后比对两套用户的 App 设置、桥接令牌、插件配置摘要和原数据库文件标识，均一致。机主测试前未发现 App 数据库，安装后同样未发现。分身插件 1.4.4 的九个文件使用原始字节流核对一致。机主插件和 `dist/` 保留 1.4.3。

| 验证 | 结果 |
| --- | --- |
| 本地自动化 | App JVM 343 项通过，插件仿真 134 项通过 |
| 分身 Android 用例 | 15 项通过，1 项跳过。含原生 SQLite、并发去重、暂停与静默、清理期间的巩固保护、敏感路由及服务可见性、设备上的 MediaCodec、ASR 模拟接口和腾讯公网 CDN |
| 分身真实模型 | 合成文本 953 ms，图像 2,531 ms，重复图像 625 ms。真实视觉调用 1 次，重复图像命中缓存 1 次，重复文本事件被跳过。测试直接调用 App 桥接，未向微信会话发送消息 |
| 本机 HTTP | 动态 ADB 转发端口可访问，缺少令牌返回 401，超限返回 413。截断正文的 TCP 半关闭经过 ADB 转发时未收到状态行，JVM 本地套接字用例通过 |
| WAuxiliary | 1.4.4 在分身宿主加载，12-05 12:39（北京时间）日志记录配置同步成功 |
| ColorOS 后台 | 切到分身微信后，内核显示 App 进入 `do_freezer_trap`，桥接多次超时。主动发送同一唤醒 action 后仍未及时恢复。正常后台自动回复验收未通过 |

分身 Android 回归为每个用例分配独立的临时设置和数据库名。真实模型烟测另用一个合成会话 `wxid_review_device_cf740cfa4203`，该会话由分身 App 保存。

12-04 首次验收期间，ADB 列表显示设备在线，设备端命令却无响应。定向重建 ADB 会话后，列表曾短暂没有设备，后续 ADB 命令恢复。用户确认线缆未断开，手机在超时期间仍显示 USB 调试已打开。插件文件的首次字节比较受 `adb shell` 换行转换影响，改用原始字节输出后确认一致。12-05 后台观察的 0、15、30、50、70 秒检查点均显示 App 冻结且请求超时，之后 ADB 文件读取、shell 和前台启动命令陆续超时。

公网 CDN 用例下载的是公开图片。实际微信表情、当前版本的真实微信收发、真实微信语音与 ASR 服务商全链路、OEM 备份和迁移均待验证。语音用例跳过的原因是缺少真实 MP3 样本，分身 ASR 当前关闭。

#### ADB 命令恢复后的复核

- 手动拉回分身 App 后，桥接立即返回 HTTP 200，确认收到过分身插件心跳。控制连接保留不足长度的正文时返回 408，非本机 Host 返回 400。ADB 半关闭仍未返回状态行。
- 两套 App 的设置、桥接令牌和数据库文件标识再次核对一致，机主插件配置摘要也一致。分身插件配置在同步后写回，记录了北京时间 12:39:15 的同步时间，配置文件摘要随之变化。当前桥接地址、端口和令牌匹配，同时比对的 16 项 App 下发配置全部一致。同步前只保存了文件摘要，无法核对改写涉及的每一个字段。
- 第二次切到分身微信的瞬间桥接仍返回 200。8、16、26 秒复测均超时，同期 ADB 的进程查询也超时。这一轮无法判定唤醒广播是否送达，也无法单凭这组结果确认进程何时再次冻结。此前已有 ADB 仍能读取内核状态时观测到的冻结证据。

#### 手机本地探针复测

手机上的临时脚本独立完成切换、HTTP 探测、内核等待状态读取和前台恢复。探针使用无令牌的本地请求，正常的 401 表示服务器可达且鉴权仍生效。

| 分身状态 | 手机上直接访问桥接 | App 内核状态 |
| --- | --- | --- |
| App 前台及刚切到分身微信 | 401 | 正常等待网络事件 |
| 切换后约 8 秒及 16 秒 | 无响应 | `do_freezer_trap` |
| 发出测试唤醒广播及 3 秒后 | 无响应 | `do_freezer_trap` |
| 脚本将同一进程的 App 界面带回前台 | 401 | 正常等待网络事件 |

同一时段电脑端 `adb get-state` 一直返回 `device`，普通 shell 和端口转发都曾超时。手机本地探针在此期间继续记录，证明 App 后台冻结和本地桥接无响应在手机上真实发生。电脑端命令后来自行恢复，物理 USB 断开没有证据。测试广播的 shell 完成回执只表明广播命令结束，未证实接收器执行。

分身又运行了完整 Android 回归，16 项通过，1 项缺真实微信语音样本跳过。新增用例在手机内部建立本地 TCP 连接，声明 5 字节正文，只发 2 字节后关闭发送方向。桥接服务器返回 HTTP 400，业务路由零次调用。该用例只更新了分身测试 APK。最终 App 前台已启动，带令牌的桥接请求通过，分身插件最新同步时间为北京时间 13:35:43，地址、令牌和 16 项下发配置重新比对一致。

### 18.12 12-05 晚间 ADB 对照与真实消息验收

ColorOS PJZ110，Android 17，Windows ADB 37.0.3。使用手机本地脚本记录桥接、进程、USB 配置及手机 `adbd` 日志，同时在电脑侧采集 USB 后端日志，并测试普通 shell、exec-out 和桥接转发。

| 条件 | 手机桥接与进程 | 电脑 ADB |
| --- | --- | --- |
| 分身微信前台，Windows 默认 LIBADBUSB | App 冻结，本机桥接超时。拉回 App 前台后恢复 | 12 轮 shell、exec-out、转发均超时，设备状态始终为 `device` |
| 分身微信前台，Windows NATIVE 后端 | 相同行为 | 同样 12 轮超时。21:43:06–21:43:38 持续有 USB 写入完成记录，没有成功的 USB 读取，约 21:43:40 恢复 |
| 系统设置页前台，Windows NATIVE 后端 | 手机约 29 秒内持续返回 401，App 未冻结 | 20 轮 shell、exec-out、转发全部正常 |
| 真实消息验收后退出分屏，再切到分身微信，Windows NATIVE 后端 | 两轮均未冻结，延长轮持续观察约 49 秒 | 短轮 20 次和延长轮 64 次探测全部正常 |

两次故障窗口，手机端 USB 功能为 `mtp,adb`、控制器为 `configured`，手机 `adbd` PID 不变。手机日志在故障窗口没有记录到新探测的服务打开请求。可定位到 ADB 的 USB 数据交换停滞，Windows 的写入完成记录无法证明手机应用层收到命令。尚无充分证据确认是手机 USB 驱动、手机 ADB 内部等待，还是 Windows 侧共用的 USB 路径。

用户补充说明，在查找分身 WeChatAI 的独立耗电设置时，已将系统列表中唯一显示的 WeChatAI 的后台行为设为「完全允许」。该设置是否同时作用于机主和分身，以及保存时间相对 21:45 系统设置页对照轮的先后，均未核实。两条正常对照不能用于单独判断前台应用的影响。若此设置覆盖分身，它可以解释后两轮 App 未被冻结。ADB 同期恢复是否受该设置影响，尚未做只改变这一项的前后对照。

用 `bmgr` 只读检查，分身 Android 用户 999 未启用 Backup Manager；机主有本地、设备迁移和 Google 传输组件。当前没有独立目标设备，也未对机主执行实际备份或还原。

用户找不到分身 App 的独立耗电设置，随后用分屏或小窗同时保持分身 WeChatAI 与分身微信可见。从白名单中的主微信账号发送四个明确的测试样本，用户确认均收到真实自动回复。App 日志与缓存记录交叉核对如下。

| 真实消息 | App 侧结果 | App 回复处理耗时 |
| --- | --- | --- |
| 文本 | 收到文本事件，生成回复 | 793 ms |
| 普通表情包 | 收到表情事件，下载和缓存真实媒体，视觉识别成功 | 4,565 ms |
| 图片 | 收到图片事件，缓存微信插件传来的图片，视觉识别成功 | 4,400 ms |
| 语音 | 收到语音事件并回复，分身 ASR 未开启，按占位处理 | 382 ms |

真实语音服务商转写及 OEM 整机迁移仍未验证。该消息批次证明两个分身界面同时保持可见时的主账号到分身端到端链路。仅微信前台的冻结在本轮前半段两次复现，后半段两次未复现，尚不能判定已经消除。

两轮正常对照中，手机日志首次拉取早于日志文件写完，稍后均补齐。Windows 事件通道没有命中故障窗口内的相关事件。测试结束后删除手机上的临时探针，清理 ADB 转发，将电脑 ADB 恢复到默认 LIBADBUSB 且关闭跟踪，设备端 shell 验证可用。分身 App 停在前台。

保留「完全允许后台行为」后，北京时间 21:59:01 至 22:02:26 的 42 次探测中，ADB shell 和带令牌的桥接请求全部成功。监测后段确认分身微信在前台，当时尚未发送测试消息。

用户随后按全屏场景补测，确认分身微信收到真实自动回复，体感基本无等待。当前设置下的后台自动回复用例通过。该条消息没有单独记录精确端到端耗时，也未同步采集 ADB 跟踪，既往 ADB 超时的根因仍待定位。

### 18.13 12-05 分身真实语音归属及单样本验收

主账号向分身 user 999 的白名单私聊发送一条专用录音。临时 WAuxiliary 插件在收信阶段采样，用户随后长按同一条录音，探针通过正消息 ID 确认是同一消息。两次检查均从当前微信进程打开的 `EnMicroMsg.db` 唯一确定活动账号目录，只检查由消息字段推导的精确 `voice2` 路径。

| 验证项 | 结果 |
| --- | --- |
| WAuxiliary 语音访问器与 XML | `getVoiceMsg()`、`getVoicePath()`、`getVoiceFilePath()` 和 `getBufId()` 均未暴露。正文长 4 字符，消息来源长 133 字符，均未找到 `bufid` 属性 |
| WAuxiliary 消息路径 | `getImgPath()` 两次均有 26 字符，按 `voice2` 路径规则唯一命中当前账号的同一个 2,775 字节文件，头部匹配有效音频格式 |
| 本机 WAV 解码 | 用工作区插件的精确定位和 WA `silkToMp3` 转码得到 14,016 字节的 MP3。分身 `VoiceWavInstrumentedTest` 9 项全部通过，含历史缺样本跳过的真实产物解码用例 |
| 插件 JVM 仿真 | 改动前 134 项通过，改动后 140 项通过。覆盖无 XML 的 `getImgPath()`、当前账号不明、仅其他账号命中、宿主标识与 XML 冲突、越界输入。原有多账号歧义、缺文件和无标识用例继续通过 |
| 真实 ASR | 用户保存服务配置、关闭自动 ASR，并授权转写同一条专用录音。分身一次性测试通过 `VoiceWav` 将 14,016 字节的 MP3 解码为 84,140 字节 WAV，经 `AsrClient` 发给配置的服务。返回 7 字符，匹配预期测试短语，1 项通过 |

首次测试构建证书与设备安装证书不同，安装前检查拦截。用现有 debug 签名对临时测试 APK 重签并校验后，只覆盖安装分身测试包。首次解码夹具经 ADB 输入时被截断，修正为设备内字节传输，核对源文件与 App 私有夹具的摘要一致后重跑通过。App 正式包和分身常驻插件未替换。

一次性 ASR 验收通过后，覆盖恢复分身原测试 APK，经摘要确认与验证前一致。App 安装包及保存后的设置均经复核保持一致，临时插件和测试音频缓存已清理。单样本验收期间自动 ASR 保持关闭，常驻插件的闭环验收见 §18.14。

诊断目录为 `.gradle/review-user/voice-ownership-999/`。归属、转码、Android 解码和插件仿真分别见 `device-match.log`、`device-conversion.log`、`android-voice-regression.log` 和 `plugin-harness-updated.log`，真实转写及清理见 `asr-single-sample.log` 和 `asr-cleanup.log`。真机探针和转写结果仅记录字段是否存在、长度和匹配结论，语音原件保存在微信会话中。

### 18.14 12-05 分身真实语音自动回复闭环

备份 user 999 常驻插件后，只覆盖入口和 `src/Service.java`。复核九个文件与工作区一致，覆盖未改写分身 App 设置或插件配置。分身重新加载构建 `20261205-voice-owner` 并成功同步。验收前，机主插件为关闭状态，机主 App 自动回复仍开启。用户暂停机主 App，复核机主 App 与插件两侧状态后开始测试。

用户在分身临时开启 ASR，用白名单内的主微信账号录制并发送一条专用语音，口头要求回复三个阿拉伯数字。用户授权该录音交给已配置的 ASR 服务，以及将转写交给主语言模型用于本条回复。

| 阶段 | 结果 |
| --- | --- |
| 收信与归属 | 一条语音事件，原事件占位 4 字符。常驻插件记录一次 `getImgPath()` 精确匹配后的转码，Base64 长 48,128 字符，App 缓存 MP3 36,096 字节 |
| 真实转写 | 一次成功，23 字符，耗时 1,077 ms |
| 生成与回送 | App 生成一段回复，处理 1,805 ms。插件记录发送一段，桥接耗时 1,828 ms。用户确认原会话只收到一条预期数字回复 |
| 失败与回退 | 真机样本无 ASR、桥接、发送失败。插件仿真 140 项通过、0 失败，覆盖归属不明、无标识、缺文件、冲突、其他账号及歧义时的占位回退 |

验收后复核分身 ASR 开关关闭、服务配置保留、更新版插件仍在运行。机主 App 保持暂停，机主插件保持停用。本轮只更新分身插件，未安装 App 或执行设备端 Android 回归，上一轮分身语音解码 9 项通过仍保留。

证据目录为 `.gradle/review-user/voice-auto-reply-999/`。`deployment.log` 记录部署核对，`device-closed-loop.json` 记录阶段计数、长度及耗时，`final-state.json` 记录结果确认和开关状态，`plugin-harness.log` 记录仿真结果。原插件的九个文件保存在 `plugin-before/`。

### 18.15 12-05 提交前语音归属回归

- 工作区 App JVM **343 项通过**，插件仿真 **143 项通过**。从 `c1af236` 只应用语音改动的独立副本，插件仿真 **123 项通过**。同名文件同时存在于两个账号目录、宿主标识与 XML `bufid` 冲突时，继续回落为 `[语音]`。补测入队账号与当前账号不一致，以及转码期间切换账号后丢弃已生成的音频。
- App JVM 首轮使用默认主机临时目录，缓存相关用例及其依赖用例共 34 项失败。将 JVM 临时目录设为工作区内可写目录并禁用构建缓存后，30 个套件重新运行，0 失败、0 跳过。回归日志保存在本机 `.gradle/review-user/voice-commit-review/`。
- 设备语音闭环证据仍以 §18.14 为准。提交前补充的账号切换护栏仅做 JVM 仿真，尚未覆盖安装分身插件。当前自动 ASR 关闭，机主自动回复暂停。继续排除 P1-R1，release 暂缓。

### 18.16 12-05 审查遗留改动的分批回归

每批从上一提交导出独立快照，只应用该批补丁，禁用 Gradle 构建缓存后执行 App JVM 用例。各批均为 0 失败、0 跳过。

| 批次 | App JVM | 验证范围 |
| --- | --- | --- |
| 桥接与鉴权 `5e7e80d` | 328 项 | 含鉴权 9 项、HTTP 桥接 15 项，覆盖读正文前拒绝未授权请求、合法回环转发、正文边界、慢连接释放和事件工作池隔离。唤醒服务改为非导出，保留受频率限制的插件广播入口 |
| 媒体与模型传输 `c6235a1` | 335 项 | 覆盖媒体内容寻址、缓存原子发布、CDN 下载校验、ASR multipart 和响应边界。Android 测试 APK 构建成功 |
| 事件与记忆一致性 | 343 项 | 覆盖会话内事件去重、历史时间归一化、提示词预算、真实 SQLite 清理计数及记忆写入规则。Android 测试 APK 构建成功，包含删除联系人的在途巩固用例 |

日志和测试计数在本机 `.gradle/review-user/split/`，按批次命名。仅执行离线测试和 debug 测试 APK 构建。现有设备未操作，待验证的设备侧边界仍见 §18.11–18.15。插件传输与队列、备份规则、E2E 工具及相关文档改动仍保存在工作区。P1-R1 继续排除，release 暂缓。

### 18.17 12-06 插件 1.4.4 与已提交 App 桥接的离线回归

插件批次 `6f44ccb` 的 App 基线为 `85f5aa8`。基于 Git 导出构建独立快照，App JVM 使用 Gradle 离线模式并禁用构建缓存。插件仿真和回环协议夹具均使用本机回环、合成数据和 WAuxiliary 桩。

| 测试 | 结果 | 核对点 |
| --- | --- | --- |
| App JVM | 343 通过，0 失败，0 跳过 | 含真实 socket HTTP 桥接 15 项 |
| 插件仿真 | 150 通过，0 失败 | 慢速分块时总期限生效；失败 POST 不重试；回复分段受配置限制；本地队列最多 64 项，满队列及过期任务不发往 App；停用取消旧在途、排队及剩余媒体发送；超限或归属不明时保留 `[语音]` |
| 插件到 App 回环夹具 | 1 通过，0 失败，0 跳过 | 插件 socket 实际连接已提交的 `LocalHttpServer`，由 `BridgeAuth` 检查测试令牌，由 `BridgeJson` 解码请求、编码回复。App 接收 2,097,152 字节，插件在发送前拒绝 2,097,153 字节。1,600,000 字符附件可解析，事件超限去附件后仍保留 `[语音]`、语音时长和历史 `msg_id` |

新增快速停用再启用用例在修复前唯一失败，旧队列或在途回复仍能继续。停用作废先前事件后复跑通过。回环夹具覆盖协议层，回复来自本地夹具。WAuxiliary 真机回调、Android instrumented 测试、ASR 与主模型实调、设备 E2E 和 OEM 迁移均未运行。

证据目录为 `.gradle/review-user/plugin-20261206/`。计数见 `summary.json`，修复前故障见 `plugin-regression-before.log`，最终仿真见 `plugin-committed.log`，App 结果见 `app-jvm.log` 和 `app-jvm-xml/`，回环结果见 `wire-gradle.log` 与 `wire-requests.log`。

### 18.18 12-06 备份排除离线回归

`c92c029` 独立快照在补齐已提交插件目录后，App JVM **343 项通过，0 失败，0 跳过**，包含备份规则 7 项。debug APK 构建成功。AAPT2 确认清单引用两套规则，旧版、云备份、设备迁移各有 9 项排除，包含设置文件及其 `.bak`、主数据库及其 WAL、SHM、journal、缓存目录和媒体目录。仅从设备迁移段删去 WAL 排除的快照有 1 项预期失败，定位到 `device-transfer`，恢复后提交的文件与已验证快照一致。

首轮快照漏带构建需要的已提交插件目录，导致插件打包版本守护用例失败。补齐后复跑全绿。实际 OEM 备份、迁移和还原未运行。证据见 `.gradle/review-user/backup-e2e-20261206/` 下的 `backup-summary.json`、`backup-build.log`、`backup-jvm-xml/`、`backup-mutation.log` 及 `apk-*.log`。

### 18.19 12-06 隔离 E2E 主机验证

`c41e687` 两份 Python 脚本语法检查通过；主机 **14 项通过，0 失败**。使用模拟 ADB 与桥接响应检查设备及用户选择、目标拒绝、鉴权、空库识别、写入前设置复核、端口冲突和异常释放。另使用真实 Python mock 进程验证本机回环监听、就绪通知和端口独占。当时的日志和临时夹具见同一证据目录的 `e2e-offline.log`、`e2e-offline.py`、`e2e-summary.json`。仓库内复跑入口见 §18.20。

设备 E2E 和实际 Android ADB 映射未运行。执行前需要一个不含现有资料、无微信的独立 Android 次用户，预装 debug App 并启用桥接鉴权。脚本会写入测试设置和合成测试资料，测试结束会释放本次主机 mock 和 ADB 映射。现有手机不用于此流程。参数见交接 §3。

### 18.20 12-06 隔离 E2E 主机测试纳入仓库

在仓库根目录执行：

```bash
python -m unittest discover -s test/e2e-host -v
```

14 项通过。前 13 项替换 ADB 与 App HTTP，覆盖设备选择、写入前检查和映射清理。最后 1 项启动真实 Python mock，使用系统分配的回环端口检查就绪、HTTP 响应及重复绑定拒绝。分别在临时副本中移除错误令牌守卫、反向映射清理，两项针对性检查均按预期失败。

离线核对了 `dist/` 四个历史产物的 SHA-256。App 1.8.1 APK 内的 9 个插件文件与 1.4.3 ZIP 逐字节一致。版本和校验值见 `docs/03-installation.md` §2.1。证据在 `.gradle/review-user/offline-closeout-20261206/` 的 `e2e-host.log`、`artifact-inventory.json` 和 `*-mutation.log`。设备 E2E 与 OEM 备份还原仍待独立目标。

### 18.21 12-06 三项审查修复的离线回归

| 测试 | 结果 |
| --- | --- |
| App JVM | 346 通过，0 失败，0 跳过。覆盖 debug 路由鉴权矩阵、两联系人的反思隔离和在途反思失效 |
| WAuxiliary 插件仿真 | 修复前 150 通过、3 失败。修复后 153 通过、0 失败 |
| E2E 主机 | 14 通过，0 失败 |
| Android 测试源码 | 编译通过。覆盖真实控制器的私有读取、模型调用和持久化副作用，以及删除联系人时取消在途反思 |

插件仿真用固定时钟跨入配置的静默区间，三个用例分别验证模型等待后的首段、分段等待后的余段、媒体等待后的图片。修复前仅这三个用例失败。日志位于 `.gradle/review-user/three-fixes-20261206/`。本轮只运行离线验证，Android instrumented 测试、设备 E2E 和实际插件部署待独立目标。

### 18.22 12-06 加固后离线终态与分身真机部署验收

加固轮（H-1~H-4）后总指挥独立复跑：App JVM **349 通过、0 失败、0 跳过**（新增 parseEvolution 拒绝/限幅 3 项）；插件仿真 **154 通过、0 失败**（新增静默解除恢复显式断言，端点包含变异 153/1 证明非空转）；E2E 主机 **14 OK**。mock 反思响应恢复叙事/风格/理由字段作为对抗探针，临时恢复生产叙事追加的变异在 JVM 与 e2e 断言均 FAIL，恢复后全绿。证据在 `.gradle/review-user/orchestration-20261206/harden/` 与 `post-harden/`。

原设备（8d70e509）接入后按既有保护流程完成分身真机验收：

| 步骤 | 结果 |
| --- | --- |
| 签名核对 | 新 debug APK 与 androidTest APK 证书 SHA-256 均与设备已安装一致（a49d3249…f85aee），同签名覆盖安装，未卸载、未清数据 |
| 数据保留 | user0 与 user999 设置 SHA-256 安装前后完全一致；DB 尺寸不变（73728B / 90112B） |
| instrumented 回归（am instrument --user 999） | 20 项：18 通过、0 失败、2 假设跳过（CDN 验收地址未显式提供；真实语音夹具初缺）。新增 `sharedMemoriesSqliteFiltersNullContactOrdersAndLimits` 真机 PASS（NULL 过滤、DESC 排序、limit 0/1/2/4/10 边界、与 memoriesFor(null) 语义对照） |
| VoiceWav 专项 | 以已验收专用录音的既有转码产物（good.mp3，11-29 探针）经 root 拷入分身私有 filesDir 并 chown 后重跑，**9/9 通过、0 跳过**；临时夹具用后清理 |
| 插件 1.4.5 部署 | 逐文件覆盖 8 个差异文件，config.prop 未触碰（md5 前后一致）；9 文件与工作区 md5 逐一相同；重启分身微信后 `v1.4.5 已加载 · 构建 20261206a · 桥接 127.0.0.1:18766` + 「已从 App 同步配置」；18766 LISTEN，/v1/ping = 1.8.1/ready，plugin_last_seen_at 非 0 |
| 构建标记修正 | Service.java 日志构建串同步为 20261206a（原遗漏仍显示 20261205-voice-owner），重推该文件并重启分身微信，17:02:07 日志确认新构建串加载+同步成功；修正后仿真 154/0 复跑留档 `harness-after-buildfix.log`。修正后设备 9 文件 md5 与工作区逐一相同（`device-plugin-md5-final.txt`）；config.prop 仅 `wcai_last_sync_at` 时间戳随运行同步写回，token 与全部配置键不变 |
| 最终状态 | 分身设置摘要与部署前一致；机主 App paused=true、机主插件 wcai_enabled=false 双关红线保持；分身自动回复沿用启用状态 |

证据目录 `.gradle/review-user/device-999-20261206/`（设置快照与摘要、插件备份 `plugin-999-before/`、instrument 日志、构建日志、设备插件 md5 清单）。未运行设备 E2E 与 OEM 迁移（仍待独立目标）。

### 18.23 12-06 真实消息闭环与账号切换护栏部分验证

- **真实消息闭环 PASS（用户确认）**：主账号→分身真实文本两条，插件 17:14:01 / 17:14:30 回复「樱尾羽希」各 1 段（989ms / 867ms），App `replies_today=2`、`last_event_at` 非 0。1.4.5 全链路真机验证通过。证据 `plugin-closed-loop.log`。
- **账号切换尝试（用户操作）**：切换账号时新账号因微信版本限制登录失败，原账号已登出——17:18:40 插件重载日志登录 wxid 为空。登出态下语音归属护栏 `wcaiSameVoiceAccount`（入队账号==当前登录账号）必然不匹配，在途语音回落 `[语音]` 占位（fail-closed，代码级确认 + 日志佐证）。**账号替换分支**（转码期间活动消息库换账号）需另一账号成功登录，本次未触发，仍仅仿真覆盖；不绕过版本限制强行登录。
- **恢复过程观察**：同进程重新登录不触发 onLoad，worker 心跳停滞约 5 分钟（plugin_last_seen 停在 17:18）；期间 App 被 ColorOS 冻结（18766 在 tcp6 LISTEN 但进程后台）。拉 App 前台 + 重启分身微信后 17:24:07 恢复：登录 wxid_lj6mn43zqmhi29、配置同步、心跳 age 27s、engine ready。证据 `plugin-account-switch-episode.log`。
- 最终状态：分身自动回复启用、ASR 关闭、机主双关保持。护栏专项结论：**登出分支真机佐证，账号替换分支待自然场景或维持仿真**。

### 18.24 12-06 模拟器设备 E2E 首次完整跑通

环境：用户启用 WHPX 后，sdkmanager 安装 emulator 37.3.10 + `system-images;android-34;google_apis;x86_64`；AVD `wcai_e2e_test`（pixel_6  profile，4GB RAM，8GB 数据分区）。`emulator -accel-check` = WHPX(10.0.22621) installed and usable；引导约 40 秒。模拟器序列号 emulator-5554，与手机 8d70e509 互不影响。

隔离用户准备（脚本要求 user>0、已装 App、无微信、设置/资料全空）：`pm create-user` → `am start-user` → `am switch-user`（**必须切前台用户，否则 Activity 不启动**）→ 装 App → `pm grant POST_NOTIFICATIONS`（**Android 13+ 通知权限弹窗会阻塞 FGS 启动，须先授权**）→ 启动 App 生成默认设置 → run-as 写入桥接端口 18776/随机令牌/鉴权开（cp 方式，临时文件用后即删）→ 重启 App。

| 轮次 | 用户 | 结果 |
| --- | --- | --- |
| 首跑 | 10 | 28 项业务断言 PASS；末项打印时 Windows GBK 控制台编码崩溃（`↔` 字符），非功能失败 |
| 二跑 | 11 | 30 项 PASS（含插件↔App 联调），同编码崩溃；`-I` 隔离模式忽略 PYTHONIOENCODING |
| 终跑 | 12 | **30 通过、0 失败，exit 0**（`python -X utf8` 强制 UTF-8 模式） |

终跑覆盖：桥接鉴权（无令牌/错误令牌 401）、消息回复/延迟分段、工具调用与审计、重复去重、记忆巩固/摘要/长期记忆/态度落库、人格反思（版本递增、仅结构化性格、有界 0.05、演化历史）、暂停跳过、插件心跳与在线状态、媒体历史/重识别边界（视觉未配置 400）、**插件↔App 真实桥接联调（harness real 模式全部通过）**。

清理与后续：测试用户 10/11/12 均已删除，模拟器仅剩 Owner；脚本自清理 forward/reverse 映射。bmgr 已启用并选择 LocalTransport（`bmgr enable true` + `bmgr transport com.android.localtransport/.LocalTransport`），**OEM 备份/还原测试在模拟器上具备执行条件**（待安排哨兵数据验证）。

已知坑（供复跑）：① 次用户 Activity 需 `am switch-user` 切前台；② POST_NOTIFICATIONS 须 adb 预授权；③ run-as 写入用 cp 绝对路径（sh -c 多词命令在 subprocess 下参数传递异常）；④ Windows 控制台须 `-X utf8`（`-I` 会忽略 PYTHONIOENCODING）；⑤ 每轮 E2E 须全新空白用户（脚本守卫拒绝已有资料）。

证据：`.gradle/review-user/emulator-feasibility-20261206/`（accel-check/avd-create/emulator/sdkmanager 日志、三轮 e2e 日志、初始化脚本）。

### 18.25 12-06 OEM 备份/还原哨兵测试（模拟器 LocalTransport）

目标：验证 `backup_rules.xml` / `data_extraction_rules.xml` 的隐私排除在**真实 Android 14 备份/还原管线**生效（此前仅有 XML/AAPT2 契约与变异测试）。

环境：emulator-5554（API 34 google_apis），隔离用户 13，bmgr LocalTransport。先决条件（踩坑记录）：① 次用户须 `settings --user N put secure user_setup_complete 1`（否则备份/Activity 被拒）；② App 须非 stopped 态（force-stop 后 `PACKAGE_STOPPED` 拒备份，须先 am start）；③ 每用户独立 `bmgr enable true` + `activate true` + `transport com.android.localtransport/.LocalTransport`。

哨兵设计：
- **应排除**：wechatai_settings.xml（注入哨兵 Key `SENTINEL_KEY_MUST_NOT_BACKUP_7f3a`）、.bak、wechatai.db（kv 注入哨兵行）、-wal/-shm（注入哨兵内容）、cache/media/sentinel_cache.bin。
- **阳性对照（应备份+还原）**：files/sentinel_keep.txt、shared_prefs/sentinel_prefs.xml（证明备份机制本身工作，排除"全没备份"的假阴性）。

流程：植入哨兵 → `bmgr --user 13 backupnow com.wechatai.app` = Success（5120B）→ 记录 md5 → 删除全部哨兵文件（.bak/WAL/SHM 曾被 App 启动覆盖/清理，还原前重新注入确保验证完整）→ `bmgr --user 13 restore 1 com.wechatai.app` → restoreFinished: 0 → 逐项核验。

| 项目 | 预期 | 还原后 | 判定 |
| --- | --- | --- | --- |
| wechatai_settings.xml（含哨兵 Key） | 排除 | ABSENT | ✅ |
| wechatai_settings.xml.bak | 排除 | ABSENT | ✅ |
| wechatai.db（含哨兵行） | 排除 | ABSENT | ✅ |
| wechatai.db-wal / -shm | 排除 | ABSENT | ✅ |
| cache/media/sentinel_cache.bin | 排除 | ABSENT | ✅ |
| sentinel_prefs.xml（阳性对照） | 还原 | md5 552d9832… 与备份前一致 | ✅ |
| sentinel_keep.txt（阳性对照） | 还原 | md5 200c43a5… 内容一致 | ✅ |

**结论：隐私排除规则在真实备份/还原管线生效**——凭证（settings/Key/token）、用户 DB 及侧车、媒体缓存均不会被备份带出；非排除数据正常备份还原。db-journal 为 0 字节空文件未单独注入（规则已覆盖，契约测试锁定）。

清理：用户 13 已删除，模拟器仅剩 Owner。证据：`.gradle/review-user/oem-backup-sentinel-20261206/`（pre/post-restore-md5.txt、verdict.txt）。

局限：LocalTransport 为本地磁盘传输，验证的是 FullBackup 排除管线；OEM 云传输（如 GMS BackupTransportService）与真实设备迁移（device-transfer 段）的传输层行为仍需相应环境，但排除规则由同一 FullBackup 引擎执行，本测试已覆盖规则生效性。

### 18.26 P2-C 隔离 E2E 首写保护与退出恢复

- 首写在 App 内同时检查设置修订号与消息、记忆、联系人数。409 `settings_conflict` 表示设置已变化，409 `data_not_empty` 表示已有资料。两种情况均立即中止，释放本次映射和 mock。只有收到首写成功响应才会注册退出恢复。
- 默认退出时，在撤销映射与停止 mock 前调用 `/v1/debug/reset`，清空本轮测试资料并恢复原设置，以便复跑。业务断言失败时也会尝试恢复。输出的测试实例行包含用户、序列号及恢复结果。恢复失败会告警并以非零状态退出，复跑前需手工清理或新建用户。
- `--keep-data` 保留测试资料和测试设置，供人工检查现场。旧 debug App 若缺少修订号，脚本会省略 `expect_revision`。自动恢复需要支持 `settings_restored` 的 debug App，使用旧版人工留档时可显式传入 `--keep-data`。
- 本轮验证在主机离线执行。设备 E2E 待模拟器窗口，仅限预装 debug App、无微信且设置和资料为空白的独立次用户。现有手机的 user 0 和 user 999 不参与。

### 18.27 12-07 P2-B/C/E 与 P3-A/B 修复批次

| 批次 | 提交或状态 | 验收范围 |
| --- | --- | --- |
| 1 | `3089c81` | P2-B 插件写请求总期限及后续文本派发。P2-E 缺宿主标识的 XML-only 语音回落占位。 |
| 2 | `efc110f` | P3-A 提示词预算地板与视觉数据围栏。P3-B 解码收尾先限时等待回调，再释放 codec。 |
| 3 | `58191ce` | P2-C 设置首写 CAS、空资料准入及退出恢复合同。 |
| 返工 1 | `7cc6889` | 补齐引擎级预算与视觉转义、CAS 参数类型校验、解码线程中断位恢复和 worker 跳过诊断。插件构建标识为 `20261207b`。 |

离线回归证据集中在 `.gradle/review-user/p2bce-p3-20261207/`。插件 mock harness 全新编译后 169 通过、0 失败（`rework1-harness.log`）。App JVM 从 370 增至 377 项，使用 `--rerun-tasks --no-daemon` 强制重跑后 377 通过、0 失败、0 跳过（`rework1-jvm.log`）。主机 E2E 重新运行，22 项通过（`rework1-host.log`）。历次变异对照见 `mutation-manifest.md`。临时降低引擎预算下限和绕过用户消息视觉转义各触发 1 项预期失败，恢复后全量 JVM 通过（`rework1-mutation.log`）。

待设备验证

1. **P2-B** 在真机核验 `SocketChannel` 非阻塞分块写、回环缓冲区行为、写超时后 worker 继续派发。harness 仅覆盖对端停止读取的主机夹具。
2. **P3-B** 在厂商 codec 上核验先 `join` 再释放的收尾顺序，并执行 `VoiceWavInstrumentedTest` 的同一静音夹具连续快速解码三次用例。
3. **P2-C** 在模拟器空白独立次用户复跑设备 E2E。该用户需预装 debug App、无微信、设置和资料为空。核验首写 CAS、空资料准入及退出清理并恢复原设置。
4. **插件 1.4.6** 获批后部署真机。版本升至 `1.4.6`，`main.java` 与 onLoad 构建串均为 `20261207b`。备份后整目录重推并保留设备上的 `config.prop`，重启微信使 WAuxiliary 重新加载脚本，再核对加载日志。

现有手机继续遵守 [归档 §0.0-9](../../handover/history-2026-11-to-12.md#9-接续范围与保留现场) 的数据保护约束。设备 E2E 仅使用模拟器，现有手机禁止运行 `connectedDebugAndroidTest`、卸载或清空数据。获批执行分身插桩时，仅同签名覆盖测试 APK，并使用 `am instrument --user 999` 和独立夹具。

### 18.28 12-07 真机设备验证（OnePlus 8d70e509，§18.27 待验证项 1/2/4 完成）

- **同签名覆盖安装**：master `400c054` 构建 App APK 与 androidTest APK，apksigner 证书 SHA-256 `a49d3249…f85aee` 与设备已装指纹一致；`adb install -r` 双 APK 成功。安装前后双用户 settings SHA-256 与 DB 尺寸完全一致（`pre/post-install-state.txt`），instrumented 跑完后复核仍一致。全程未运行 connectedDebugAndroidTest、未卸载、未清数据。
- **instrumented 22 项（am instrument --user 999）**：20 通过、0 失败、2 假设跳过（真实语音夹具缺失——12-06 验收后已按隐私红线清理；公网腾讯 CDN DNS/TLS 用例按既有假设条件跳过）。**P3-B 新用例「同一静音夹具连续快速解码三次」真机 PASS**（厂商 codec 上 join 先行释放顺序无崩溃、无回归）；VoiceWav 其余 8 项合成夹具用例全过。证据 `instrument-999-full.log`。
- **分身插件 1.4.6 部署**：设备侧 cp 备份 9 文件（md5 8/8 核对一致，`plugin-999-before-bin/`；`adb shell su cat` 文本模式会破坏字节，备份必须走设备侧 cp + adb pull），逐文件覆盖 5 个差异文件（main.java/info.prop/Bridge/Http/Service），config.prop 未触碰（mtime 保持运行时同步值）。部署后 9/9 md5 与工作区一致。root `am force-stop --user 999 com.tencent.mm` + `am start --user 999 LauncherUI` 重启分身微信（shell 身份 monkey/am 默认作用 user0，分身操作必须 su 且显式 --user 999），plugin.log 出现 **`v1.4.6 已加载 · 构建 20261207b · 桥接 127.0.0.1:18766`**。
- **P2-B 真机业务验证（新 SocketChannel 写路径）**：加载后心跳经新写路径成功（App `收到插件心跳`，plugin_last_seen 非 0）；**真实文本闭环 PASS（用户确认）**——主账号→分身一条文本，App `收到消息 type=text·3字` → 真实模型 914ms → 插件 `已回复 樱尾羽希 · 1 段 · 947ms`，用户确认微信收到预期回复且仅一条。replies_today=1。证据 `heartbeat-verified.txt`、`plugin-closed-loop.log`、`closed-loop-state.txt`。
- **观察（非缺陷，与 §0.0-19 既往一致）**：① 分身 App 被 ColorOS 冻结时 18766 无监听、插件 ConnectException，拉前台即恢复；② 微信进程 cgrp 退到 h-background 后 worker poll tick 延迟（线程栈证实 worker 存活于 LinkedBlockingQueue.poll，两次 kill -3 dump schedstat 有增量），微信回前台后心跳即达——心跳/配置同步依赖宿主前台调度，属 ColorOS 后台管控既有行为。
- **清理**：临时 forward tcp:28766 已撤；设备 /data/local/tmp 备份副本已删（本地 `.gradle/review-user/device-20261207/plugin-999-before-bin/` 保留可恢复原插件）；未触碰机主 user0 插件（仍 1.4.3 停用）与双关红线。
- **仍待验证**：§18.27 第 3 项设备 E2E 新合同复跑（模拟器空白次用户）；P2-B 停读对端的最坏情形真机复现（本轮为正常业务路径验证，harness 已覆盖停读夹具）；真实语音夹具 instrumented 用例（需用户另行授权专用录音）。

### 18.29 12-07 待办全量收口（dist 刷新 / P2-B 停读真机复现 / 设备 E2E 新合同 / 语音夹具）

- **dist 刷新**：`WeChatAI-App-1.8.1-debug.apk` 重构建（sha256 `134495ca4f709c5c189b1225dc4feab6ccb1a6ea8beaba3545d4aa8b013ae4b2`，内置插件 1.4.6/20261207b）；`WeChatAI-Plugin-1.4.6.zip`（sha256 `e5192aee93c16bf15040c96cd862f78cb6928e16a82cefc4f221b8f5bbb5276e`）。APK 内置插件与 ZIP 9 文件逐字节一致。历史 1.7.12/1.4.2/1.4.3 产物保留。
- **P2-B 停读最坏情形真机复现 PASS**（OnePlus user999）：设备侧 app_process 停读服务器（18799，accept 后不读，rcvbuf 内核调优 2304）+ 临时探针插件（worker 线程内一次性执行，不新增线程）。2,000,026 字节 POST 对停读对端 **1574ms 按 1500ms 总期限退出**（多轮 1558–1632ms）；停读超时后对真实桥接 GET **59ms 内 200**，worker 完全恢复。验后设备恢复净 1.4.6（8/8 md5 与工作区一致，v1.4.6·20261207b 加载日志核对），config.prop trace 临时开启已按备份还原，探针文件/设备临时目录/Cache 结果全部清理。证据与排查记录（含中间轮次时序错配的 epoch 对齐归因）见 `.gradle/review-user/device-20261207/stall-probe/VERDICT.md`。
- **设备 E2E 新合同复跑 30/0（exit 0）**：模拟器 wcai_e2e_test 全新次用户 10（无微信、空白资料），新 App APK 预装。首写走服务端 CAS（expect_revision）+ require_empty_data；业务断言全过（含插件↔App 真实桥接联调 169 项）；**退出恢复=成功**（reset 带原 settings，跑后用户回到空白态：setupCompleted=false、modelProfiles=[]、provider 恢复原值），ADB 映射全撤，可复跑合同生效。user 10 验后删除，模拟器已关闭。证据 `e2e-emulator-run.log`、`emu-user10-settings{,-after}.xml`（掩码核对，无凭据回显）。
- **语音夹具 instrumented 10/10（0 跳过）**：用户授权新录专用语音，主账号→分身真实发送，1.4.6 精确匹配+转码（b64Len=26368，P2-E 新守卫下真机语音路径回归通过）；取 App 媒体缓存的转码 mp3（19,776B，MPEG-2 低采样率）作夹具，`am instrument --user 999` VoiceWav 套件 **10/10 全过**（含「真实微信语音转码产物解码成功」与「连续快速解码三次」）。夹具验后从设备 filesDir 与本地证据目录删除（未发 ASR、未交主模型）。证据 `instrument-voicewav-fixture.log`。
- **踩坑**：模拟器次用户须先 `am start-user -w <id>` 再 `am switch-user`（直接 switch 未启动用户报 Failed to switch）；停读探针服务器与插件的时序须 epoch 对齐归因，避免把服务器侧延迟误判为插件缺陷。
- 至此 §18.27 待设备验证四项全部完成。剩余遗留：OEM 云传输/真实设备迁移（需相应环境）、护栏账号替换分支（待自然场景）、P3 观察项（escapeVisionData 标签名前空白变体、debug/settings 维护池等）。

### 18.30 12-07 账号好友通讯录同步离线验证

- App JVM 使用 `gradlew :app:testDebugUnitTest --rerun-tasks --no-daemon` 全量重编译，398 通过、0 失败、0 跳过。新增 SQLite v2 → v3 迁移契约、重复执行和旧数据保留测试，并验证批次写入、同账号快照替换、跨账号清理、并集计数、显示名和通讯录标记、按联系人和全量清理、路由鉴权与字段边界以及调试状态。
- 插件使用 `bash test/plugin-harness/run.sh mock`，186 通过、0 失败。新增首次心跳同步、分批请求体、好友过滤、异常项跳过、停用和登出、读取及上传期间切换账号、404 后消息回归以及 24 小时节流验证。
- E2E 主机使用 `python -X utf8 -m unittest discover -s test/e2e-host -v`，现有 22 项主机检查全通过。
- 变异验证入口由总指挥执行并记录在 mutation-manifest。禁用 `wcaiSyncContactsAt` 发请求前的账号核对应使 harness 的「读取好友期间切换账号时整次丢弃」失败。禁用 `ContactsBatch.startsSnapshot` 应使 `completeFirstBatchReplacesSnapshotAndLaterBatchesAppend` 和 `sqliteUsesSnapshotAndOwnerPredicatesAndCountsTheUnion` 失败。

**R1 变异入口（由总指挥执行）**

- 删除 `BridgeController.handle` 将 `POST /v1/contacts` 交给 `ContactsSyncRoute` 的分发分支，`bridgeDispatchesContactsAndReportsActualStoredCount` 应失败。该夹具调用实际控制器的 `handle`，并检查底层存储行与响应计数。
- 在生产 `ContactsSql.applyBatch` 中禁用快照删除或单行写入，`sqliteUsesSnapshotAndOwnerPredicatesAndCountsTheUnion` 应失败。从 `DbSchema.CLEAR_ALL_TABLES` 移除 `contacts`，`sqliteClearAllTableListDeletesContacts` 应失败。两项均使用真实 SQLite。
- 禁用 `ContactsSync.invalidateOnClear` 的代次递增，或禁用 `ContactsSync.storeBatch` 对后续批次的代次检查，`clearAllRejectsAnInFlightBatchAndAllowsAFreshSnapshot` 和 `clearContactDataAlsoRejectsAnInFlightBatchWithoutPurgingOtherContacts` 均应失败。用例检查 409、零写入及新代次。删掉插件后续批次的 `sync_generation` 或继续发送 409 后的批次，应使 harness 的代次透传或停止上传断言失败。
- harness 通过 `wcaiSyncContactsAt(now)` 注入时间。禁用 `wcaiContactsBackoffUntil` 的检查，应使 404 或 401 退避期内跳过读取、上传和日志的断言失败。
- R1 返工后独立复跑基线为 App JVM 406/0/0（`--rerun-tasks`，25 个任务执行）、harness 198/0、E2E 主机 22 OK。变异 M3（禁用 `generation++`）捕获 2 项失败，M4（从 `CLEAR_ALL_TABLES` 移除 `contacts`）捕获 1 项失败，恢复后全绿，证据见 `mutation-manifest.md`。

### 18.31 12-08 通讯录同步真机验收（用户确认 PASS）

- App v2→v3 迁移：同签名覆盖安装（证书与已装一致），双用户 settings SHA 不变；双库 user_version=3、contacts 表建立，8 张旧表行数相等且 messages/memories/kv/attitudes 逐行内容一致（安装前 DB 已备份）。
- 分身插件 1.4.7（20261207c）：cp 备份→6 文件覆盖→9/9 md5 与工作区一致，config.prop 未碰；重启后加载+配置同步成功。
- getFriendList() 专项与闭环：首次同步 `n=3 batches=1 ok=1 cost=111`（0 WARN）；contacts 3 行（昵称/真实备注可读，本人/公众号/系统账号过滤）；attitudes/messages 零污染；stats.contacts=4=UNION 去重；UI 联系人页 2 互动档案+2「通讯录」徽标好友，用户确认。
- 红线：机主双关保持、分身 ASR 关闭、无卸载/清数据；临时 forward 与设备临时文件已清理。dist 已刷新（APK `c358a7b6…` + 1.4.7 ZIP `12232e7f…`，9 文件逐字节一致）。
- 踩坑：Activity 为 `.ui.MainActivity`；`monkey --user 999` 拉起 user0 微信，分身须显式 `am start --user 999`；ADB 瞬时 offline 用 `adb reconnect offline` 恢复。
- 证据：`.gradle/review-user/contact-sync-device-20261208/`（VERDICT.md、DB 副本、plugin-999-before/、UI dump、md5 清单）。

### 18.32 12-12 分身后台恢复与真实消息冷启动

**结论**　2026-12-12，用户开启 ColorOS 的 WeChatAI 自启动并重启手机后，首次解锁、前台服务重启、微信心跳唤醒和首条真实私聊文本唤醒均通过。连续结束进程会延长恢复时间。沿用现有前台服务和插件，未引入额外守护进程。

设备为 OnePlus PJZ110，Android 17，USB 供电。仓库基线为 `57b2c3b`，沿用 12-10 原签名 App 1.8.1 和分身插件 1.4.7（`20261207c`）。分身使用 user 999、端口 18766，机主使用 user 0、端口 18765。时间均为北京时间。无令牌 ping 返回 401 仅表示桥接可达且鉴权生效。分身恢复还需带令牌 ping 返回 200、引擎为 `ready`，并核对前台服务和监听端口。

#### 启动拦截与恢复

| 场景 | 实测结果 |
|---|---|
| 开启系统自启动前 | App 内「开机自动启动」已开启，电池允许列表已有 WeChatAI。首次解锁后结束分身 App 进程，系统记录 `prevent restart service`。11:07:28 分身微信心跳触发的 WAKE 也被跳过，原因为 `oplus startup`。当时两个用户均已解锁，分身包状态为 `stopped=false` |
| 开启系统自启动后重启手机 | 首次解锁前两个用户均为 `RUNNING_LOCKED`，桥接不可达。约 11:21:00 用户首次解锁，系统随后为两个用户的 BootReceiver 创建进程。11:21:12 分身桥接启动并收到插件心跳。未手动打开 App 或微信 |
| 切入分身微信 | 系统温启动微信时冻结分身 App 约 3 秒。探测脚本首次鉴权 ping 在 2.5 秒后超时，等待 0.5 秒重试，约 7.7 ms 返回 200，PID 未变。此项未验证冻结时的真实消息送达 |
| 前台服务运行时结束进程 | 11:30:15.668 进程退出，系统安排重启。11:30:16.835 桥接启动，耗时 1.167 秒，早于下一次微信心跳 |
| 前台服务和进程均已退出 | 先单独停止分身服务，再结束分身 App 进程，保留分身微信运行。11:31:12.949 微信自然心跳发出 WAKE。广播入队后 163 ms 桥接启动，535 ms 收到真实心跳 |

#### 10 轮进程恢复压力测试

每轮只结束已核实的分身 WeChatAI 进程（SIGKILL），保留已启动服务的系统重启机制。全程未对应用包执行强行停止。下表按系统记录进程死亡至 App 记录桥接启动计算，数值按各组内执行顺序排列。

| 轮次 | 系统安排的等待（秒） | 实测桥接恢复（秒） |
|---|---|---|
| 1–4 | 1、4、16、64 | 1.226、4.185、16.221、64.153 |
| 5–7 | 1、4、16 | 1.174、4.139、16.119 |
| 8–10 | 1、4、16 | 1.217、4.194、16.208 |

**10/10 轮由系统自动恢复。** 每轮均记录 `restartService` 和新 PID，恢复后仅一个分身前台服务、一个 18766 监听，两次鉴权探测均为 `ready`。首组等待增至 64 秒后，为缩短离线时间，第 5、8 轮前分别让服务稳定运行超过 60 秒，两次等待均重置为 1 秒。未测试无间隔连续结束 10 次。系统等待重启时可能在两个列表重复展示同一个 ServiceRecord，需结合 PID 和端口确认实际运行状态。

#### 首条真实消息冷启动

先确认分身 App 进程、服务和端口监听均不存在，微信仍在运行。第一轮由 12:01 的定时心跳提前唤醒，不计入消息验收。第二轮在 12:02:01 确认分身 App 已退出，约 3 分 12 秒后用户从机主微信发出一条私聊文本。

| 时间 | 证据 |
|---|---|
| 12:05:12.868 | 分身微信发出 WAKE，系统记录 `DELIVERED` |
| 12:05:12.887 | 系统为分身 WakeReceiver 创建新进程 |
| 12:05:12.987 | 桥接启动，距广播入队 119 ms |
| 12:05:13.521 | App 收到一条文本消息 |
| 12:05:14.101 | App 生成一段回复，记录处理耗时 579 ms。插件记录已回复一段，用户确认即时收到 |

**首条消息唤醒并送达通过。** 广播入队至回复生成耗时 **1.233 秒**，不含此前的微信收信时间和此后的投递时间。新进程截至 12:06:05 未收到心跳，回复计数由 0 增至 1。未见重复回复，未核验回复是否逐字等于指定数字。

#### 现场保留与未验证范围

- 两用户 App 设置摘要未变，插件配置仅同步时间更新。机主 App 仍暂停，插件 1.4.3 停用。机主插件令牌与 App 不匹配，插件请求返回 401，本次保留原配置。分身自动回复开启、自动 ASR 关闭。用户设置的系统自启动保持开启。
- USB 供电息屏 410 秒的 5 次探测均可达，期间收到一次自然心跳。设备空闲状态在首尾检查时均为 `ACTIVE`。后续拔线待机与自然深度休眠验收见 [§18.33](#1833-12-12-拔线待机与深度休眠消息验收)。
- 本机报告 `reports/background-reliability-20261212.md` 和证据目录 `.gradle/review-user/bg-20261212/` 不随 Git 分发。启动与恢复可查 `retest-wake.log`、`boot-routing.log`、`boot-check.log`、`enabled-freeze.log`、`enabled-wake.log`。压力测试见 `stress/times.txt` 和逐轮 JSON（第 3 轮补查见 `stress/r03-final.json`），真实消息见 `stress/cold2-prepare.log`、`stress/cold2-watch.log`、`stress/cold2-final.log`。

### 18.33 12-12 拔线待机与深度休眠消息验收

**通过（1 轮）。** 分身在 Android 自然深度空闲（Doze）期间收到一条真实私聊文本并回复。用户确认即时收到且内容正确。收信和生成回复时屏幕均关闭，系统已结束维护窗口，USB 尚未接回。

2026-12-12，仓库基线 `4ab8d99`。沿用 §18.32 的 OnePlus PJZ110、Android 17、App 1.8.1 和分身插件 1.4.7。设备保留系统自启动和后台运行设置。用户拔线、锁屏后静置手机，60 分钟计时结束后从另一台设备发送测试消息。手机端脚本未强制进入空闲、未持有唤醒锁，也未定时访问桥接。

| 北京时间 | 设备记录 |
|---|---|
| 12:39:21.470 | 手机停止充电，12:39:45 再次息屏。从停止充电到 USB 恢复供电共约 67 分 43 秒 |
| 12:41:46 至 12:43:56 | 系统先进入轻度空闲，随后转入深度空闲 |
| 12:43:56.509 至 13:43:57.493 | 首段深度空闲持续 60 分 0.984 秒。13:16 和 13:29 各有一次短暂亮屏，分别约 1.8 秒和 13.9 秒。系统未记录因此退出深度空闲，不能据此认定屏幕连续关闭满一小时 |
| 13:43:57.493 至 13:44:27.541 | 系统进入约 30 秒的维护窗口，随后再次进入深度空闲 |
| 13:46:23.681 | 维护窗口结束约 116 秒后，分身 App 收到文本消息 |
| 13:46:24.187 | App 生成一段回复，耗时 506 ms。插件记录事件 HTTP 请求耗时 517 ms，已回复一段 |
| 13:47:04.956 至 13:47:04.999 | USB 恢复供电，系统因充电退出深度空闲，距回复生成约 41 秒 |

**证据与边界**

- 拔线后四次本机快照均显示锁屏、未充电、`mForceIdle=false`、`mState=IDLE`，分身端口 18766 只有一个监听。最后一次快照在 13:36:07。收发时的状态由系统事件、DeviceIdle 历史和电池历史交叉核对。506 ms 和 517 ms 的测量区间重叠，微信端到端耗时未单独计时。
- 分身 App 和分身微信的 PID 在拔线前、四次快照及复连后保持一致。复连后鉴权通过，引擎为 `ready`，回复计数从 1 增至 2。机主微信进程自行退出后重启，导致脚本的其他进程检查返回 `other_ok=false`。两用户 App 设置及插件配置摘要不变，仅分身配置同步时间更新。
- 多次心跳间隔超过 15 分钟。跨拔线前后的最长间隔约 21 分 27 秒。当时版本可能显示「未连接」，本次未直接观察到误报。后续状态优化见 [§18.34](#1834-12-12-插件在线状态与真机覆盖安装)。仅验证本机一次自然深度空闲中的真实消息，未覆盖整夜、多机型或长时间进程冻结。
- 手机端临时文件已校验并清理。本机证据位于 `.gradle/review-user/bg-20261212/idle60/`。时间线见 `timeline.log`，休眠与电源记录见 `phone-samples.log`、`after-events.log`、`idle-history.log` 和 `after-history.log`，进程与回复见 `before.log`、`processes.log`、`probe-check.log`、`after-app.log` 和 `retrieved.log`。原始记录不随 Git 分发。

### 18.34 12-12 插件在线状态与真机覆盖安装

**首次心跳前的真实消息验收通过。** 新 App 依据最近有效通信更新状态，保留独立的心跳时间。2026-12-12 在 `eb35861` 基础上修改 App，沿用 1.8.1（versionCode 31）、协议 v1 和 DB v3。未改插件源码、版本或 ZIP。交付包、校验值和状态含义见[安装说明 §2.1–2.3](../../03-installation.md#21-交付物与-sha256-校验)。

#### 回归结果

| 范围 | 结果与覆盖 |
|---|---|
| App JVM | 全量 416 项通过，0 失败、0 跳过。新增 8 项，覆盖 15 和 30 分钟边界、约 21 分 27 秒心跳间隔、恢复前台时重算、通信和心跳分离、刷新周期及无效心跳 |
| Android 14 隔离模拟器 | 新建次用户，31 项中 29 项通过、0 失败、2 项跳过。缺少外部腾讯 CDN 验收地址和真实语音夹具。同日稍后的审查记录为 31 项通过，夹具来源未核实。新增 5 项覆盖首次消息、鉴权和诊断请求、通讯录写入、暂停期间通信及原心跳字段语义 |
| 页面与通知 | 模拟器验证等待连接、在线、长时间未通信、桥接停止、重启后等待连接及通讯录同步恢复在线。有效消息先于心跳时，最近心跳保持「暂无记录」 |
| 主机 E2E | 22 项通过。插件仿真和隔离设备 E2E 的历史基线另见[交接首页](../../../HANDOVER_NEXT.md)，本次未复跑这两套测试 |

最终构建执行 `:app:testDebugUnitTest`、`:app:assembleDebug` 和 `:app:assembleDebugAndroidTest`，使用 `--rerun-tasks`。本地打包前核对源码与 1.4.7 ZIP 的文件内容，仅部分换行符不同。通过临时 Gradle 初始化脚本指定原调试签名和 ZIP 中的原始插件文件，最终 APK 内置 9 个文件与 ZIP 逐字节一致。

#### 真机验收

OnePlus PJZ110，Android 17，分身 user 999。以下为北京时间。

| 时间 | 现场结果 |
|---|---|
| 17:31:42–17:31:44 | 校验加密备份和原签名后仅覆盖安装 App，手机 APK 的 SHA-256 与本次 `dist/` 交付包一致。安装前后立即比对，两用户 App 设置、数据库文件、各库 11 张表及插件配置均一致 |
| 17:32:05 | 分身引擎已就绪。首页和通知显示「等待连接」，读取 ping 和调试日志未建立在线状态 |
| 17:32:39–17:34:16 | 白名单私聊触发一段回复，App 处理 898 ms，用户确认收到正确回复。首页、插件页及通知均显示「在线」。最近通信从「刚刚」变为「1 分钟前」，最近心跳仍为「暂无记录」 |
| 17:34:31–17:57:13 | 拔线约 22 分 42 秒。17:40:15.318 自然进入深度空闲，17:57:13.451 因充电退出，持续约 16 分 58 秒。17:46:40.478 收到首个心跳，距消息约 14 分 01 秒 |
| 17:57:16–17:58:57 | 接回时距心跳约 10 分 36 秒，用户、首页与通知均确认「在线」。下一次心跳刷新两项时间，页面随后显示「1 分钟前」 |

**范围与保留情况。** 休眠时长超过 15 分钟，但中途收到了自然心跳，真机未形成连续 15 分钟无通信的窗口。临时通知采样只留下拔线前两次记录，断电期间依据系统事件、电池历史和 App 心跳核对，未验证全过程通知显示。分身原 52 条消息均保留，新增测试收发各一条，联系人及媒体保留，记忆仅访问时间和次数更新。机主插件 1.4.3 停用、自动回复暂停，分身插件 1.4.7 启用、自动 ASR 关闭。两用户配置未变，临时监测文件已清理。

本机报告位于 `reports/plugin-presence-device-20261212.md`。构建和回归记录在 `.gradle/review-user/plugin-presence-20261212/` 的 `final-build.log`、`instrument.log`、`final-ui.log`、`host-check.log`，真机证据在其 `phone/` 下的 `install.log`、`watch.log`、`plugin-page.log`、`wake2-events.log`、`wake2.log` 和 `verified.log`。原始日志和备份仅本机保留。

### 18.35 12-13 通讯录审查修复

本轮针对 `71c8ecd` 的审查报告修改源码。仅在主机和隔离的 Android 14 模拟器验证，未操作真机、上传语音、修改版本或刷新交付包。协议 v1 与 DB v3 保持不变。

| 项目 | 验证内容 |
|---|---|
| P2-1、P2-2 | JVM 覆盖跨账号尾批、无首批的尾批、清理全部或单人数据后迟到的首批、旧进程代次、旧插件兼容。Android 测试从真实回环 HTTP 心跳取代次，验证 401、清理后 409、正常重试和空快照 |
| P2-3、P3-1 | 205 人分批写入使独立通讯录状态更新两次，引擎状态对象保持不变。检查关闭、开启、跟随全局三态。另用 2,000 人比较批量读取和列表绘制 |
| P3-2、P3-3 | 阻塞写入时四个并发请求中三个可处理，一个返回 503，事件和心跳仍可用。仿真覆盖 401、404、409、429、连续 500、超时、读取失败、切号及成功重置 |
| P3-4、P3-5 | 单批同 ID 最后一项生效，响应和调试计数一致。显示名、昵称、备注的普通空格、全角空格、不间断空格与连续空格可匹配 |
| 补充测试 | 在独立库创建 v1、v2 结构，经生产 SQLiteOpenHelper 升级到 v3，核对旧消息、媒体列、元数据和通讯录。Compose 测试控制状态面板生命周期和时钟，分别校验两个面板与未暂停时通知文案的在线、15 分钟、30 分钟、停止状态。未模拟系统通知栏实屏或物理休眠 |

**构建环境**　Linux、JDK 21、Gradle 8.9、compileSdk 34。原工作区的 SDK 路径指向 Windows，在临时副本指定 Linux Build Tools 35.0.0 和本地 aapt2。强制执行 `:app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest --rerun-tasks`，72 个任务实际执行，临时 APK 内置插件 9 个文件与源码逐字节一致。未使用 `resume.sh`。

**主机回归**　JVM 424 项、插件仿真 207 项、主机 E2E 22 项全部通过。`bash test/plugin-harness/run.sh mock` 支持 Linux 与 Windows。Linux 下使用 JVM 的符号链接读取实现模拟 Android 的 `Os.readlink`。

**隔离设备 E2E**　临时 Linux 模拟器 `wcai_e2e_test`，Android 14 x86_64，软件模拟，独立 ADB 服务，空白次用户 10。首次 29/30，配置写入时间早于心跳和通讯录上传结束，私聊等待超时后下一条群聊检查也失败。仿真增加首次通讯录同步成功断言后才开始计时，保留原有 8 秒私聊时限。复跑 **30/30**，含插件与 App 联调，脚本报告恢复成功。

**性能解读**　JVM 内存 SQLite 的 2,000 次单条查询与 1 次批量查询均找出 500 个关闭项，一轮分别约 18.45 ms、1.37 ms。该数字只反映合成查询。Compose 的 LazyColumn 只组合首屏可见行。三次软件模拟测量中，首屏逐行查询从 8 次变为 0 次。旧路径和新路径首绘分别约 4.50/6.58 秒、6.17/5.81 秒、5.24/6.27 秒。KVM 复测时约为 121/177 毫秒，查询仍从 8 次降至 0 次。测试从设置内容开始计到首次绘制，排除数据准备和排序。软件模拟波动较大，不能据此认定真机首帧提速。

**Android 集成复测**　首次纯软件模拟出现 System UI 无响应，切换前台超时。改用独立的面板生命周期驱动 Compose 测试后通过。纯软件模拟还多次在并发去重测试的首次请求到达模拟模型前超时。增加第二条请求的启动同步和首次到达计时，显式传入 `-e wcaiSoftwareEmulator true` 时仅前置等待延长到 30 秒，并发阶段仍限 5 秒。重启前的最后一轮软件模拟未留下完整结果。

12-13 上午在新建的 Android 14 KVM 模拟器次用户 10 上重新构建和验证。未传入软件模拟参数，使用默认 5 秒。**36 项中 34 项通过、0 失败、2 项因夹具缺失跳过**。并发去重用例的首次请求约 138 毫秒到达模拟模型。跳过项为外部腾讯 CDN 地址和真实微信语音夹具。未进行真机测试。设备 E2E 再次 **30/30**，设置恢复成功，切回模拟器主用户后确认临时用户已移除。JVM 424 项再次全通过。证据见原仓库的 `.gradle/review-user/contacts-review-20261213/` 下的 `build.log`、`testDebugUnitTest/`、`instrument-kvm.log`、`draw-kvm.log`、`e2e-kvm.log`、`harness-final.log` 和 `host`。

### 18.36 12-13 真机覆盖安装与分身插件更新

用户授权后，在 PJZ110（Android 17）保留数据更新 App 和分身插件。12-13 的修复已同步回原仓库 `476939d`。App 版本调整为 1.8.2（32），插件为 1.4.8（`20261213a`）。协议 v1、DB v3 不变。版本调整后再次构建，JVM 424 项与插件仿真 207 项全部通过。模拟器和主机 E2E 数字见 §18.35。

- 原签名 APK 的证书 SHA-256 为 `a49d3249df5d979b5503835c5ba77df887a0f5a252a7a96acd87837740f85aee`。覆盖安装前设备 APK 与上版交付物一致，安装后 APK 与新版交付物一致。安装前后 user 0、999 各自的设置文件 SHA-256、数据库 inode 和大小均未改变。未卸载、未清理数据、未运行真机 instrumentation 或重置设置脚本。
- 仅逐文件更新分身插件。部署前备份旧版代码，写入 5 个不同文件后核实全部 9 个文件与源码、ZIP 和 APK 内置副本一致。覆盖阶段 `config.prop` 摘要不变。仅重启分身微信，机主微信进程未变。
- 机主 18765 与分身 18766 均通过鉴权，两个前台服务运行。机主保留原有的暂停和未配置模型状态，机主插件未改。分身引擎 ready，自动 ASR 关闭，令牌匹配。11:16:41 首次心跳，好友 3 人，1 批成功，插件记录 70 ms，通讯录存储 3 人，与互动档案合并后 4 人。
- 用户发送白名单私聊文字后确认延迟收到回复。11:17:21.179 App 收到文本，11:17:36.804 生成一段回复。App 处理 15,625 ms，插件请求 15,640 ms，消息数从 54 增至 56。链路可用，尚未确定模型调用和本地处理各自耗时，不能据此判断日常延迟。未采集聊天正文。未实测真实切号或清空操作。

本机验收记录在 `.gradle/review-user/deploy-20261213/`，包括 `build.log`、`harness.log`、`before.txt`、`after-install.txt`、`plugin-update.log`、`reload.log`、`reply-check.log` 和旧插件代码。交付包哈希见[安装文档 §2.1](../../03-installation.md#21-交付物与-sha256-校验)。

### 18.37 12-13 回复分段计时真机验收

计时版沿用 App 1.8.2（32）和插件 1.4.8（`20261213a`）。原签名覆盖安装后，两侧设置文件 SHA-256、数据库 inode 和大小与安装前一致。仅覆盖分身插件的 `Bridge.java` 和 `Service.java`，最终 9 个文件都与 APK 内置副本一致，`config.prop` 摘要一致。仅重启分身微信，机主微信进程保持原 PID。分身首次同步 3 位好友，耗时 72 ms。诊断 APK SHA-256 为 `b1cd445b5da30b4ec7fb9e2797bc4ad7d8113631ea4e966bce04cb5fc0cac69b`。

| 私聊样本 | App 总耗时 | 主模型 | 插件桥接 | 发送前等待 | 插件各段合计 |
|---|---:|---:|---:|---:|---:|
| 用户确认收到的验收样本 | 694 ms | 649 ms | 706 ms | 909 ms | 1,767 ms |
| 后续样本 | 620 ms | 603 ms | 627 ms | 989 ms | 1,780 ms |

每条样本的插件、App、模型 HTTP 日志使用同一请求 ID。验收样本的模型 HTTP 发送、等待响应头、读取响应体分别为 179、132、330 ms。插件桥接包含 App 耗时，App 总耗时包含模型耗时。两条样本都小于本次观察阈值 10 秒，原有 15 秒长延迟未重现。

JVM 427、插件仿真 209、主机测试 22 项通过，App 和测试 APK 已构建。HTTP 夹具注入的 110 ms 响应头等待、180 ms 正文等待分别测得 110、180 ms。证据目录为 `.gradle/review-user/reply-timing-20261213/`，含 `live-samples.jsonl`、计时安装包和回退文件。诊断构建未写入 `dist/`。实时观察已结束，ADB 转发已清理。后续出现长延迟时，应尽快按请求 ID 取 App 日志和插件日志。App 日志只保留本进程最近的记录。计时字段见[桥接协议 §3](../../02-bridge-protocol.md#3-post-v1event-核心)。

### 18.38 12-14 暮光深色界面重构

沿用固定深色模式，背景为 `#05050A`，卡片为 `#151422`。底部顺序为首页、模型、记忆、人格、设置。首页「触发规则」打开设置首项，「模拟聊天」移至快捷入口。首页和插件页共用插件在线状态与时间计算。未改桥接、计时、存储或插件逻辑。

本地离线执行 `:app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest` 成功。JVM 429 项通过，0 失败、0 跳过，包含两项新增的主题对比度测试。构建日志在 `.gradle/twilight/build.log`，测试报告在 `app/build/reports/tests/testDebugUnitTest/index.html`。本次调试包证书 SHA-256 为 `eab9612dad18d536b214293824978964bd4127205f8d93655f60c900ca10b3a7`，与 §18.36 真机证书不同。未更新 dist 或真机，部署前需使用原签名重新打包并校验。

构建时未提供 /dev/kvm，未运行模拟器测试。待隔离模拟器复核首页状态与开关、底栏和系统栏、横向筛选、长文本及大字体下的按钮和弹窗。

### 18.39 12-14 暮光真机覆盖安装

对 §18.38 的 App APK 用原调试签名重签，证书与 §18.36 一致。PJZ110 上原 APK 与 §18.37 计时版哈希一致，已备份。执行保留数据覆盖安装，设备 APK SHA-256 与暮光包相同，均为 `da6b78aa68fa25fbfe022bca03509c17ba66f35819e40e0b50e6acbeb1560474`。App 沿用 1.8.2（32），安装时未重启微信，也未更改手机上的插件。

机主和分身设置摘要、数据库 inode 和大小、分身插件 config.prop 摘要均未变。两个前台服务运行，机主保持暂停且未配置模型，分身引擎 ready，自动 ASR 关闭。用户操作分身 App，实测 1080×2376、420 dpi 下首页渐变、四格状态、统计、底部导航和记忆页筛选及卡片，未见文字重叠。安装后首次截图为「等待连接」。14:55:00.281 分身插件自然心跳到达，复查前台首页显示「在线」，引擎保持 ready。证据见 `heartbeat.log`、`online.png` 和 `final.json`。本轮未发真实消息。

本机证据在 `.gradle/twilight/`，包括 `WeChatAI-1.8.2-twilight.apk`、`rollback.apk`、`before.json`、`after.json`、`home.png` 和 `memory.png`。截图仅供本机复核。

12-14 验收后将上述原签名 APK 同步到 `dist/`，沿用原文件名。插件 ZIP 同步了分段计时涉及的 `Bridge.java` 和 `Service.java`，9 个文件与 APK 内置副本及源码逐字节一致。校验值见[安装文档 §2.1](../../03-installation.md#21-交付物与-sha256-校验)。更新交付物未再次操作真机。

### 18.40 12-14 初始人格编辑、锁定和重置真机验收

本次沿用 App 1.8.2（32）、DB v3 和插件 1.4.8。离线 Gradle 构建通过，JVM 432 项、主机 E2E 22 项通过。PJZ110 原包为 §18.39 暮光版，同签名覆盖安装后设备 APK SHA-256 为 `23ad880a043b8b74bbb345bc47d43dcffad1c461ba1d7ecf23edd84408192ffa`，与本次安装包一致。未改插件、未卸载、未清空应用数据，未在真机执行仪器测试。

分身初始为「待保存」。经用户同意，使用虚构图书管理员提示词调用一次已配置的模型。自动输入的英文因输入法改写被验收脚本拦截，未提交。用户手动填写中文后继续。

| 维度 | 提取结果 | 拖动后保存并锁定 | 重置后 |
|---|---:|---:|---:|
| 温暖 | 60 | 61 | 55 |
| 好奇 | 50 | 50 | 55 |
| 幽默 | 15 | 15 | 45 |
| 共情 | 90 | 90 | 60 |
| 主见 | 30 | 30 | 45 |
| 坦诚 | 50 | 50 | 70 |
| 活泼 | 20 | 20 | 45 |
| 精力 | 30 | 30 | 50 |

保存后顶部显示「初始人设 · 已锁定」，八项分数区无滑块，提示词无编辑框。点击重置后出现取消与确认选项，确认后提示词保留为可编辑草稿，页面显示「待保存」。调试接口复核人格版本 1、八项默认值、人格演化历史 0 条。本次未预置非空历史，未做杀进程重启验证。安装前后和重置后的双用户设置摘要、数据库 inode 及大小、分身插件配置摘要一致。机主保持暂停，分身自动 ASR 关闭。未发微信消息。

本机证据位于 `.gradle/persona-1214/`。安装包为 `WeChatAI-1.8.2-persona.apk`，回退包为 `rollback.apk`。UI 控件核对见 `modelresult.json`、`drag.json`、`scroll0.json`、`scroll1.json`、`locked.json`、`dialog.json`、`unlocked.json`，重置结果见 `reset-check.json`。本轮未覆盖 dist。

17:36:03.987 分身插件恢复自然通信，桥接返回引擎 ready，见同目录 `heartbeat.log`。

### 18.41 12-14 跨群个人关系、非好友转好友继承与私聊闭环真机验收

在 PJZ110（`8d70e509`）分身 user 999（App 1.8.2、DB v4、插件 1.4.9）完成全链路真机验收，未卸载、未清空数据、未重启微信，全程保持机主 user 0 后台服务停止/暂停、分身自动回复与群聊回复启用、自动 ASR 关闭、全局 `memory_save` 关闭与原有特殊绑定不变。

1. **群 A（`7316` 与 `8427`）**：绑定主账号（`7316`）在群 A 触发回复 1 条，群 A 独立建档，主账号沿用原个人档案且分数未变；另一位非好友（`8427`）在群 A 触发回复 1 条，独立新建普通个人档案（亲近 15% / 信任 20% / 熟悉 0% / 耐心 50% / 忠诚 0%，`interaction_count = 0`，`updated_at = 1797254415250`，`special_state` 与 `last_private_owner` 均为空），不在通讯录（`contacts` 共 3 人）。
2. **跨群共享个人关系（`9538`）**：同一非好友在另一测试群 B 触发回复 1 条（关联同一 `event_id`）。核对发言者与 `8427` 一致、群 B 与群 A 不同；群档案从 1 份增至 2 份，个人档案总数保持 3 份不变；该成员仍仅 1 份个人档案，五维分数、`interaction_count`、`updated_at`、`special_state` 与事前基线逐字段一致（因全局 `memory_save` 关闭未触发演化，连续性由唯一行与 `updated_at` 未重建确认）。
3. **非好友转好友继承关系（通讯录同步）**：用户互加好友并在分身 App 执行「记忆 → 联系人 → 从当前通讯录同步」（插件日志记录 `n=4 batches=1 ok=1 cost=52`）。核对同一 ID 写入 `contacts`（`contacts` 总数 3 → 4），`attitudes` 中仍为 1 份记录（总计 5 份：个人 3 份、群 2 份），五维分数、`interaction_count`、`updated_at`、`special_state` 与同步前逐字段一致，仅通讯录归属变化、关系未重置。
4. **私聊闭环与三方隔离（`1649`）**：经用户明确授权，通过 `/v1/debug/settings` 临时将该好友加入分身 `whitelist_users`（1 → 2）并同步至插件后，好友发送私聊并收到 1 条回复（关联同一 `event_id`）。核对 `talker == sender` 且与 `8427`/`9538` 同人；个人档案仍为同一份（总计 5 份：个人 3 份、群 2 份），五维分数、`interaction_count = 0`、`updated_at = 1797254415250`、`special_state` 均未重置，`last_private_owner` 由空更新为非空，证实私聊命中既有个人档案。四组标记（`7316`、`8427`、`9538`、`1649`）在非所属会话的消息、记忆、摘要中全部为 `0/0/0`，主账号绑定分数全程未变。
5. **白名单恢复与复核**：测后立即通过 `/v1/debug/settings` 将分身 App `whitelist_users` 恢复为仅主账号 1 人，复核落盘 `settings_json` SHA-256 与放行前完全一致；用户执行 `/ai sync` 后，分身插件 `plugin.log` 记录 `23:59:15 WeChatAI 已从 App 同步配置`，`config.prop` 中 `wcai_whitelist_users` 恢复为 1 人（`wcai_last_sync_at = 1797263955130`）。机主保持暂停、分身服务 PID 未变。

去标识化验收证据与分阶段基线保存在本机 `.gradle/live-group-check/`（`result.txt`、`post8427_base.json`、`post9538_base.json`、`post_sync_base.json`、`pre1649_settings_hash.txt`）。验收通过后已将真机同款原签名 APK（SHA-256 `40a73f92116584d3a42592fe0435782569a4bda08c8873fd5fca53d33a3dd910`）与插件 1.4.9 ZIP（SHA-256 `7d05ffad6f22b8ac9417dc18220675dbd7ce79272c3137a8202398cd98767895`）同步至 `dist/`，9 个内置插件文件与 ZIP 及源码逐字节一致。

### 18.42 12-15 DeepSeek 原生联网/读链接、微信链接卡片与真机稳定性验收

在 PJZ110（`8d70e509`）分身 user 999 完成原生联网、链接卡片解析及真机稳定性闭环验收，全程保持机主 user 0 后台服务停止/暂停、插件 `1.4.3` 停用、分身自动 ASR 关闭与双用户设置/数据库/微信数据完整。

1. **DeepSeek 原生联网与读链接（App 1.8.2）**：在 `ProviderConfig` 与 `ModelProfileEntry` 新增独立开关 `webSearch`（`deepseek_web_search`）与 `readUrl`（`deepseek_read_url`），均默认关闭（关闭时请求体零改动、视觉/ASR/记忆巩固绝不注入），开启后 `OpenAiCompatibleClient` 将只读超时下限抬至 120s（受 150s `RequestBudget` 约束），移除本地 `web_search` 文档避免冲突，并在 `ReplySanitizer` 清洗引用标注/Markdown 链接。分身启用 `DeepSeek_Flash`（`webSearch=true`、`readUrl=true`）实测，日志确认多次触发 `模型原生联网工具调用: 5 次` / `1 次`。
2. **微信链接卡片与 `notify()` 崩溃修复（插件 `1.4.9 → 1.4.10 → 1.4.11` / `20261215b`）**：`Service.java` 与 `Bridge.java` 新增微信链接卡片（`isLink()` 及网页类 `isApp()` type `5/4/3/76`，排除小程序/文件/引用/转账/红包等并拦截 `<!DOCTYPE`/`<!ENTITY`）标题、摘要与链接提取及历史同步，真机实测发送链接卡片后经 `deepseek_read_url` 读取并准确回复。另通过 `logcat -b crash` 与 `dumpsys activity exit-info` 定位分身微信当日 6 次意外退出的根因——WAuxiliary `1.2.7.r1499.4dcd678` 内置 `notify()` 缺 `smallIcon` 会直接抛裸 `IllegalArgumentException` 并穿透 BeanShell `try/catch`；插件 `1.4.11`（`20261215b`）移除 `wcaiNotifyErrorThrottled` 中的 `notify()` 与后台 `toast()`（改写日志），并为 `wcaiWorkerThread` 挂载 `Thread.UncaughtExceptionHandler`，更新后 0 崩溃。
3. **非 2xx 脱敏日志、429/5xx 重试与「发两条才回一条」根因修复**：`UrlConnectionTransport` 改为在非 2xx 时读取有界 `errorStream`（≤4KB）并提取脱敏分类/结构化错误码（绝不回显原始 `error.message` 或密钥），`AgentEngine` 在主模型遇到瞬时 `429`/`5xx` 时按剩余预算与暂停状态执行最多 1 次重试，并在 `AppContainer` 记录 `WARN` 日志。借助该日志与分身数据库排查出「发两条才回一条」真因：16 条历史窗口开头恰好落在 `assistant` 上时（含多段回复与本机时钟微弱滞后导致的时间戳倒挂），DeepSeek `deepseek-flash` 按首条非 system 消息必须为 `user` 的规则秒拒 `HTTP 400 invalid_request_error`；修复 `OpenAiCompatibleClient` 剥离开头 `assistant` 及 `AgentEngine` 回复落库时间取 `maxOf(clock.now(), eventTime + 1L)` 后，原签名覆盖安装至 PJZ110，用户实机连续对话确认通过。
4. **回归与交付同步**：App JVM 单测 **475** 项（42 suites，0 失败 0 跳过）、插件仿真 **216** 项（0 失败）、`:app:assembleDebug` 与 `:app:compileDebugAndroidTestKotlin` 通过；本机保留证据目录 `.gradle/native-web-1215/`、`.gradle/plugin-link-1215/`、`.gradle/llm-retry-1215/`、`.gradle/plugin-1411-1215/`、`.gradle/history-order-1215/`。`dist/` 已同步真机同款原签名 APK（SHA-256 `144de69fd031b4a63c1bf2a6cfff9b42b12268485db4f4b49d1d94a99b4526a9`）与插件 `1.4.11` ZIP（SHA-256 `122acd9d48de271c8831ce55b910bc0ca103670b8582ed30bd7a2edadd0b4280`），9 个插件文件逐字节一致。

### 18.43 12-16 初始人设省略默认名「小满」修复与真机覆盖安装

1. **问题与修复**：`PromptBuilder.buildSystem` 原在系统提示词最开头固定注入默认名 `你叫「{agentName}」`（未改过时为「小满」），导致即使在「初始人设」写了自定义名字，模型仍易在对话中自称「小满」。现改为仅在 `persona.activePrompt(config.basePersona)` 为空且 `agentName` 非空时注入默认名；配置了有效初始人设时开头使用中性身份句（含紧凑预算兜底分支），并在初始人设标题明确「优先级高于上面的默认身份与性格倾向，姓名与角色设定以此为准」，同时保留普通联系人非主人边界；未配置有效初始人设或处于重置编辑草稿态时仍保留默认名。
2. **单测与构建**：App JVM 单测 **477/477**（42 suites，0 失败 0 跳过；在 `PromptBuilderTest` 新增 `initialPersonaOmitsDefaultAgentNameAndElevatesPriority`、`blankOrEditingInitialPersonaKeepsDefaultAgentName` 并更新超长截断断言），`:app:assembleDebug` 通过。
3. **真机原签名覆盖安装（PJZ110 `8d70e509`）**：原签名证书 SHA-256 `a49d3249df5d979b5503835c5ba77df887a0f5a252a7a96acd87837740f85aee`，新 APK SHA-256 `9a5a3c4ebef444ceb87c9fd9dda1f0399433d18bdda0bedad716fc628f4ee75e`。通过 `snapshot.py` 核对安装前后 `before.json`/`after.json`：双用户设置哈希（user 0 `a6701ed9137d` / user 999 `db5a0e502794`）、SQLite 表行数与内容哈希（user 0 DB v3 `3745831:81920` / user 999 DB v4 `3649011:167936`）、微信 PID 与分身插件 `config.prop`（`580a2d9e…`）全部一致；user 0 保持停止，user 999 桥接 `ready`（`1.8.2`、`paused=false`、`provider_web_search=true`、`provider_read_url=true`、`api_key_redacted=true`）。
4. **证据与交付**：本机证据与回退包（`rollback.apk`，SHA-256 `144de69fd031b4a63c1bf2a6cfff9b42b12268485db4f4b49d1d94a99b4526a9`）保存在 `.gradle/persona-name-1216/`；已同步 `dist/WeChatAI-App-1.8.2-debug.apk`，内置 9 个插件文件与 `dist/WeChatAI-Plugin-1.4.11.zip` 及源码逐字节一致。

### 18.44 12-16 L1/L2 确定主语、笔记归一化与私聊别名映射（源码基线）

1. **改动内容（纯 App 侧；DB 保持 v4、插件 `1.4.11` 与桥接协议 v1 不变）**：
   - `MemorySubject`：新增主语解析与模糊代词归一化工具（私聊按传入显示名 > 通讯录 > 态度 > 消息发言名解析，群聊仅用群内 `senderName`/`sender` 不读私聊备注；替换句首/句中「对方 / 用户 / TA」并转义特殊字符，多人群聊归属不明的模糊主语条目丢弃）。
   - `Consolidator`：私聊/群聊 L1 情景记忆与 L2 关系摘要提取提示词均要求使用具体联系人或群成员名称为主语（群聊带成员列表与 `speaker` 归属），落库阶段执行 `MemorySubject` 归一化并在同批提取中实时更新去重候选。
   - `MemorySaveTool`、`NoteAddTool`、`PersonaNoteTool`：接入 `ToolContext.subjectName` 并做模糊代词归一化（`memory_save` 私聊补全主语前缀，`note_add`/`persona_note` 仅替换模糊代词以保留普通备忘原文）。
   - `MemoryRetrieval` 与 `MemoryScreen`：相似记忆去重合并时优先保留不含模糊主语的新文本；「记忆 → 情景记忆」列表展示来源联系人/群聊（或「共享」）并支持按来源名称搜索。
   - `PromptBuilder`、`AgentEngine` 与 `AgentStore.listContactsWithOwner()`：群聊在提示词中将摘要与往事分别标注为「本群聊天摘要」和「本群相关往事」，避免与个人关系混用；私聊在存在不同备注/微信昵称/历史态度名称时注明别名映射，群聊不注入私聊别名，并通过 `listContactsWithOwner()` 按 `ownerWxid` 隔离不同登录账号的通讯录条目。
2. **验证结果**：
   - `./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon`：`BUILD SUCCESSFUL`，App JVM 单测 **491/491**（43 suites，0 失败 0 跳过；新增 `MemorySubjectTest` 5 项、`ConsolidatorTest` 5 项、`MemoryPolicyTest` 2 项、`PromptBuilderTest` 1 项、`AgentEngineTest` 1 项），`:app:assembleDebug` 编译通过。
3. **部署状态**：本轮为源码基线提交，尚未刷新 `dist/` 或覆盖安装到真机 PJZ110（真机与 `dist/` 仍为 §18.43 的 `9a5a3c4e…` 包）。

### 18.45 12-17 代码审查（d444658）24 项全量修复、回归验证与真机部署验收

1. **修复与配对入口补全**：针对 `reports/code-review-20261217.md` 完成全量 24 项（P0–P3）及测试/文档/超时一致性修复，并补齐预升级遗留数据库（`LEGACY_UNBOUND`）的显式配对确认入口：`AppContainer` 冷启动预加载已配对状态并在 `resetAllData()` 清零、`HomeScreens`「连接详情」展示配对状态/告警与「确认绑定当前账号」按钮、`MainViewModel.confirmLegacyPairing` 与 debug 接口 `POST /v1/debug/pair`（受 token 鉴权且 Release 隐藏）。
2. **全量自动化验证**：
   - `./gradlew :app:testDebugUnitTest --rerun-tasks :app:assembleDebug :app:compileDebugAndroidTestKotlin --no-daemon`：`BUILD SUCCESSFUL`，App JVM 单测 **515/515**（48 suites，0 失败 0 跳过，覆盖 `AgentEngineAccountIsolationTest`、`ToolWritePolicyTest`、`EndpointAndRedactionTest`、`ContactDetailCoordinatorTest`、`AgentStoreContractTest` 及扩充的 12 个测试套件）；`:app:assembleDebug` 与 Android 测试源码均编译通过。
   - `bash test/plugin-harness/run.sh mock`：插件仿真 **237/237** 全部通过（0 失败）。
3. **原签名打包与 9 文件逐字节校对**：
   - 原签名证书 SHA-256 为 `a49d3249df5d979b5503835c5ba77df887a0f5a252a7a96acd87837740f85aee`。
   - `dist/WeChatAI-App-1.8.2-debug.apk`（`10,377,846` B）SHA-256 为 `264e5636d671a87c636cf0f20b8667fe854204f53b4aeac707567431c4d40d2f`；`dist/WeChatAI-Plugin-1.4.12.zip`（`37,487` B）SHA-256 为 `3772686264eac7af5a5bd1005d745922b09d74e20ef6f43b6374f3cca542844a`。
   - 核对插件 9 个源文件、App `assets/waplugin/WeChatAI/`、APK 内置 `assets/waplugin/WeChatAI/` 与 `WeChatAI-Plugin-1.4.12.zip` 四方 SHA-256 逐文件完全一致。
4. **PJZ110（`8d70e509`）真机保留数据部署与迁移验收**：
   - 部署前运行 `snapshot.py before` 备份 `rollback.apk`（12-16 版 `9a5a3c4e…`）及全套 user 999 插件 `1.4.11` 备份（含 `config.prop`）。
   - 执行 `adb install -r` 覆盖安装新 APK（`Success`），user 999 `AgentService` 自动恢复并监听 `127.0.0.1:18766`；随后仅推送 9 个插件文件更新分身插件至 `1.4.12 / 20261217a`（不覆盖 `config.prop`）并仅重启 user 999 微信，`plugin.log` 记录 `WeChatAI 微信智能体 v1.4.12 已加载 · 构建 20261217a` 及「已从 App 同步配置」。
   - **桥接鉴权与遗留账号确认**：无令牌请求 `/v1/ping` 返回 `401 unauthorized`，带令牌返回 `200`（`version=1.8.2`、`engine=ready`、`paused=false`、`token_required=true`）；确认绑定前 `/v1/debug/state` 正确拦截 `LEGACY_UNBOUND`（`paired_login_wxid=""`、`account_mismatch=true`），调用带令牌 `POST /v1/debug/pair` 返回 `200 ok=true` 后复查 `paired_login_wxid` 非空、`account_mismatch=false`、`plugin_ver=1.4.12`，全部密钥/令牌字段保持掩码脱敏。
   - **部署前后状态核对**：installed APK 与 `dist/WeChatAI-App-1.8.2-debug.apk` 逐字节一致；user 0 设置（`a6701ed9137d`）、DB 表数据（升级至 v4，全表 0 行）、后台停止态（`RemoteDisconnected`）及机主微信主/push 进程 PID（`9486` / `25219`）全部未动；user 999 设置（`db5a0e502794`）、DB v4 全部业务表行数与内容 SHA-256（`messages=161`、`memories=20`、`summaries=1`、`attitudes=4`、`contacts=4`）安装前后逐字节完全一致，`config.prop` 全文 28 键除插件运行时写入的 `wcai_last_sync_at` 外无任何改动。本轮证据与回退包保存在 `.gradle/review-fix-1217/`。

### 18.46 PJZ110 原签名覆盖部署

2026-12-20。版本、当前 APK 与回退包摘要见 [交接看板](../../../HANDOVER_NEXT.md#1-当前基线快照)。

- 安装前从设备提取原 APK，确认与上次交付物一致。发现分身自动语音识别已开启，按用户明确选择在分身模型页关闭。核对仅 ASR 的 enabled、consent 变为 false，模型配置、其他设置和机主配置未变。
- 强制重跑 App JVM 全量回归和 Debug 构建通过。使用原调试证书签名，核对签名、程序载荷和内置插件。指定分身用户保留数据覆盖安装，机主和分身共用更新后的 APK。未推送插件、未重启微信。
- 回读已安装 APK 哈希与本地交付包一致。两用户配置与关闭 ASR 后的快照相同。分身消息、记忆、联系人及人格版本安装前后均为 161、20、6、3。机主暂停，分身自动回复开启，分身首页显示、前台服务运行、桥接 ready，未鉴权返回 401，鉴权后返回 200，账号已绑定且无错配。观察到更新后微信插件自然上报心跳。
- 在设备独立进程中加载已安装 APK，用虚构文本检查翻译路由、缺省语言追问、引用隔离、标识符还原、真实指令识别及撤回。临时测试文件已移除。未向真实会话注入事件，未发微信消息，未上传语音；双模型对话结果来自隔离模拟器。
