# WhaleHand 🐋

> 一只住在 Android 手机里的 AI 鲸鱼：你说人话，它替你点屏幕。

<p align="left">
  <img alt="license" src="https://img.shields.io/badge/license-GPLv3-blue.svg">
  <img alt="android" src="https://img.shields.io/badge/Android-14%2B-3DDC84?logo=android&logoColor=white">
  <img alt="kotlin" src="https://img.shields.io/badge/Kotlin-2.3-7F52FF?logo=kotlin&logoColor=white">
  <img alt="version" src="https://img.shields.io/badge/version-2.16.6-%2300d4ff">
</p>

WhaleHand 是一个开源的 Android AI Agent 客户端。你不需要记按钮在哪、也不需要写自动化脚本——在聊天框里说一句「打开设置看看蓝牙连没连」，它会自己拆步骤，**真的去点你的手机屏幕**；做完回来告诉你结果。

它不是套壳聊天 App：底层通过 `AccessibilityService` 读取界面节点、模拟点击 / 滑动 / 输入，每一步由大模型决策，卡住了会自己复盘换路。

## ✨ 特性

- 🗣 **聊天即入口** —— 会话列表、气泡、流式输出；AI 判断你是想聊天还是想让它动手，动手前弹「发起任务」卡片，目标还能改。
- 🖐 **真的会点屏幕** —— 节点树 dump（最多 900 个节点 / 40 层）+ 坐标兜底；支持 tap / swipe / scroll / input / back / home / wait，H5 和游戏读不到节点时走视觉描述。
- 🧠 **三层记忆 + 记忆中心** —— 任务内工作记忆 → 长期记忆（按应用隔离、经验分级）→ 经验卡片 / 技能；设置里的「记忆中心」可逐条查看 / 编辑 / 分类 / 校正等级，案例、技能、过程记录同页管理。设计见 [docs/MEMORY.md](docs/MEMORY.md)。
- 🗂 **整包备份 / 迁移** —— 把记忆、案例、技能、日志、会话和配置打成一个 `.whbak`（可加密），换机或开发版 / 使用版之间直接搬。
- 📹 **视频理解** —— 聊天里直接发视频 / 录屏：本地两阶段处理（顺序解码 + 去重 → 精确帧交模型描述），按段落打时间戳写分段摘要，能答「第 26 分 52 秒在讲什么」；内嵌字幕轨会一起读。
- ⏸ **人工介入** —— 任务中途可暂停 / 接管 / 继续，悬浮条一键恢复；暂停期间不调模型、不烧 token，长任务不用干等。
- 🔍 **OCR 兜底** —— 控件树连续读空时切 ML Kit 中文离线识别补文字（约 2MB 模型内置），拿到就继续跑，拿不到才中止。
- 🧪 **开发版 / 使用版双渠道** —— 一套源码出两个包，各自独立版本号（使用版 2.8.0 / 开发版 2.16.6）：`prod` 给日常用，`dev` 带开发者操作台，两个包可共存。
- 🛠 **开发工具操作台（仅 dev）** —— 数据总览、实时状态、日志查看 / 抓取、Prompt 注入预览、动作测试台、页面快照与自动抓取。
- 📦 **包体系统（dev，实验）** —— 录制页面 → 编辑器框选 / 改草稿 → 模拟器快照试跑 → 运行时截图匹配，命中包体可跳过 LLM 导航。
- 🧪 **实验开关** —— 页面树裁剪、页面结构摘要、循环检测、本地 / API 小模型单步决策都按开关灰度，默认关；dev 操作台里可视化逐条开。
- 🌊 **流式思考** —— SSE 实时显示推理过程，结束后折叠成「已深度思考 · N 字」，可展开、可复制；思考强度 5 档可调。
- 🎛 **模型档案** —— 任意 OpenAI 兼容接口；默认 DeepSeek，可建多个档案（文本 / 视觉）随时切换。
- 👁 **视觉外挂（可选）** —— 控件树不可靠时，用多模态模型描述截图，默认智谱 `glm-4v-flash`。
- 🐚 **Termux 工具通道（可选）** —— 必要时执行 shell 命令，带命令黑名单、路径白名单、20 秒超时、输出截断。
- 🛡 **安全阀** —— 支付 / 验证码 / 指纹页面自动暂停等你接手；应用黑名单；完成判定必须引用屏幕原文。
- 🔒 **本地优先** —— 配置、聊天、记忆、日志都存 App 私有目录，无账号体系、无遥测。

## 📸 界面

| 聊天 | 任务台 |
|:---:|:---:|
| <img src="docs/screenshots/chat.png" width="300" alt="聊天"> | <img src="docs/screenshots/task.png" width="300" alt="任务台"> |

| 设置 | 抽屉 |
|:---:|:---:|
| <img src="docs/screenshots/settings.png" width="300" alt="设置"> | <img src="docs/screenshots/drawer.png" width="300" alt="抽屉"> |

> 截图取自作者自用机（Android 17 / OriginOS），2.0「深海极光」时期；2.2 之后未再更新截图，新增的记忆中心 / 视频分析 / 开发版操作台暂未入镜。

## 🔧 它是怎么工作的

```mermaid
flowchart TD
    U[你] -->|说一句话| C[ChatActivity]
    C --> B[ChatBrain<br/>聊天 / 判断要不要动手]
    B -->|只是聊天| C
    B -->|需要动手| T[任务确认卡]
    T --> R[TaskRunner]
    R --> L[AgentLoop]
    L -->|目标 + 记忆 + 界面节点| M[LLM decide]
    M -->|action JSON| L
    L -->|tap / swipe / input / back| A[AccessibilityService]
    L -->|shell（可选）| X[Termux]
    A -->|节点树 / 截图| L
    L <--> S[(分层记忆<br/>memory / cases / skills)]
```

一次任务就是不停重复：**dump 当前界面 → 拼 prompt → 模型给一个动作 → 执行 → 判断界面有没有变化**。卡住了会触发一次「复盘」prompt，换一条路。系统级细节见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)。

## 🚀 快速开始

### 1. 环境

| 项 | 版本 |
|---|---|
| JDK | 17+（开发时用 21） |
| Android SDK Platform | 36 |
| Gradle | 9.6.x（仓库自带 wrapper） |
| AGP / Kotlin | 9.3.1 / 2.3.21 |
| 最低运行版本 | Android 14（API 34） |

### 2. 构建

工程有 `prod` / `dev` 两个渠道（flavor），构建时带上前缀：

```bash
# Linux / macOS（仓库自带 wrapper）
./gradlew assembleProdDebug     # 日常调试包（默认 debug 签名）
./gradlew assembleDevDebug      # 开发版调试包（包名 .dev，可共存）
./gradlew assembleProdRelease   # 正式包（需要 release 签名材料）
./gradlew assembleDevRelease    # 开发版正式包（需要 dev 签名材料）

# Windows：Android Studio 打开根目录 Run；或装好 Gradle 9.6 后
gradle assembleProdDebug
```

> ⚠️ Windows 下工程路径不要含中文/非 ASCII 字符，AGP 会拒绝构建（报 `project path contains non-ASCII characters`）。克隆到纯英文路径即可。

产物（AGP 9 路径带 flavor 目录）：

- `app/build/outputs/apk/prod/debug/app-prod-debug.apk`
- `app/build/outputs/apk/dev/release/app-dev-release.apk`
- 正式包：`app/build/outputs/apk/prod/release/app-prod-release.apk`

签名材料不在仓库里，本地自行准备（两份模板都在根目录）：

- `release.properties.example` → `release.properties`（使用版签名，建议用你自己的 keystore）
- `dev.properties.example` → `dev.properties`（开发版签名，另生成一把开发钥匙）

没有签名材料也能构建，只是产物未签名；`debug` 会自动退回 Android 默认 debug 签名。

版本号分区：`defaultConfig` 与 `dev` flavor 是开发版 **2.16.6 / code 99**，`prod` flavor 覆盖为使用版 **2.8.0 / code 40**——使用版只收验证过的稳定功能，开发版永远超前一个版本。

### 3. 安装与首次配置

```bash
adb install -r app/build/outputs/apk/prod/debug/app-prod-debug.apk
# 开发版（另一个包名，可同时装）
adb install -r app/build/outputs/apk/dev/debug/app-dev-debug.apk
```

1. 打开 WhaleHand →「设置」→「模型档案」→ 新建一个文本模型档案，填 API Key（默认地址指向 DeepSeek；其他 OpenAI 兼容服务同理）。
2. 「设置」→「数据与工具」→ 授予**无障碍权限**（系统设置里找到 WhaleHand 并开启）。
3. 建议再授予**悬浮窗权限**：任务运行时能看到状态条、随时点停止。
4. 回到聊天页，说一句「打开设置，看看蓝牙」。

### 4. 关于成本（重要）

每一步决策都要调一次模型，一次任务 = 几十次请求，长任务很烧 token。作者实测一个月能烧掉几十块——这是真实教训，不是吓唬你。想省钱：用便宜模型、把任务目标写具体、少用视觉外挂、别跑长任务。

## 📦 获取与支持

- **源码**：本仓库，以 GPL-3.0 开放。
- **安装包**：作者在社区渠道（QQ 群文件）分发，本仓库不提供公开下载入口。
- **校验**：每次发版会在渠道里给出 APK 的 SHA256 与官方签名指纹，只认公告里的校验值；来源不明的包不要装。
- **更新**：跟随渠道公告；同签名可直接覆盖安装，跨签名需要先备份数据再卸载重装。
- **反馈**：使用问题优先在社区反馈，日志和截图记得脱敏；确认是源码问题再开 GitHub Issue。
- **打赏**：纯自愿，渠道只在社区内公布；不影响授权，也不承诺任何功能或更新。

## 🛡 权限与隐私（请认真看）

| 权限 | 用途 | 说明 |
|---|---|---|
| `INTERNET` | 调你配置的模型 API | 只连你填的地址 |
| 无障碍服务 | 读界面、点击、滑动、输入、截图 | 能看到屏幕上的文字，**这部分会发给模型服务** |
| 悬浮窗 | 状态条、停止按钮、悬浮输入 | 可关闭 |
| 通知 / 前台服务 | 任务运行时保持存活 | 可点通知停止任务 |
| Termux `RUN_COMMAND` | 可选的 shell 通道 | 需手动开启，默认不可用 |

- 无遥测、无账号、无云端日志；聊天 / 记忆 / 任务日志都在 App 私有目录。
- API Key 存在私有 SharedPreferences（**明文**），Root 或备份外泄风险自负；导出配置支持脱敏。
- **不要**用它操作支付、银行、密码、验证码。App 内置检测会暂停，但不保证 100% 拦住，风险自负。

更多见 [SECURITY.md](SECURITY.md)。

## 🧯 安全阀一览（代码里真实存在）

| 机制 | 位置 / 行为 |
|---|---|
| 应用黑名单 | 黑名单应用内不执行任何操作 |
| 验证页检测 | 指纹 / 密码 / 人脸 / 验证码页面自动暂停，等你接手 |
| 支付页检测 | 支付、转账相关页面暂停 |
| 步数上限 | 常规 30 步；硬上限 120 步 / 150 个动作；无限制模式（root）才放开到 999 |
| 完成判定 | 必须从当前屏幕抄一段原文当证据，连续失败会终止 |
| shell 约束 | 命令黑名单 + 路径白名单 + 20 秒超时 + 输出截断 1200 字 |
| 配置导出 | 可选脱敏（不包含 API Key） |
| 整包备份 | `.whbak` 可设密码（AES-256）；不设密码时会提示文件里含 Key |

## ⚠️ 已知限制

- **只支持 Android 14+**（`minSdk 34`）。Android 11 的 a30 变体已封存，本仓库不含；以后如需要会合并成 `device` flavor 维度。
- 依赖界面可达性：H5、游戏、自绘界面的控件树经常不可靠，只能靠视觉描述凑合。
- 每步一次模型调用：**慢且贵**，20 步以上的任务体验一般。
- 单步决策，没有全局规划器；复杂任务容易在中间迷路。
- 厂商系统差异大（后台保活、悬浮窗、无障碍限制），作者只在 vivo X200 / OriginOS 上长期验证。
- 无限制模式需要 root，且依赖明口令，**不建议日常开**。
- 本仓库不含签名材料，自己构建的包与官方包签名不同，互相不能覆盖安装（需先备份数据并卸载）。
- 开发版与使用版不要同时开无障碍服务（会互相抢点击）；日常只开使用版。
- **本地小模型目前不可用**：MediaPipe LLM Inference 在自用机上 native 崩溃 / 兼容性不过关，`local_llm` 开关留着但跑不通；想省 token 试 `small_model_api`（便宜 API 小模型）。
- 实验功能（页面树裁剪 / 页面摘要 / 包体运行时 / 循环检测 / 桌面快捷方式）默认全关，要开得进开发版操作台的开关页。

## 🗂 目录结构

```text
app/src/main/java/com/whale/hand/
├── ChatActivity.kt          # 聊天主页：会话、流式思考、任务卡、附件
├── MainActivity.kt          # 任务台：目标、运行状态、日志、历史
├── SettingsActivity.kt      # 设置总入口
├── MemoryCenterActivity.kt  # 记忆中心：记忆/案例/技能/过程记录四页签
├── BackupActivity.kt        # 整包备份 / 迁移（.whbak）
├── agent/                   # 核心：决策循环、模型客户端、记忆三件套、备份、配置
│   ├── AgentLoop.kt         #   单步决策循环 + 安全阀
│   ├── LlmClient.kt         #   decide / reflect / chat / chatStream
│   ├── MemoryStore.kt       #   长期记忆（按应用 scope、hits 分级）
│   ├── CategoryStore.kt     #   记忆分类
│   ├── MemoryBackup.kt      #   记忆写前自动备份
│   ├── ExperienceStore.kt   #   经验卡片（任务复盘）
│   ├── SkillStore.kt        #   技能（反复成功的路径）
│   ├── BackupBundle.kt      #   整包备份：zip / AES
│   ├── FeatureFlags.kt      #   开发版实验开关壳
│   ├── ToolBridge.kt        #   Termux shell 通道
│   └── TaskLogStore.kt      #   任务日志
├── chat/                    # ChatBrain（聊天决策）、ChatStore（会话持久化）
├── service/                 # 无障碍服务、悬浮窗、通知、快捷开关
└── ...                      # 各设置子页（模型/视觉/行为/外观/数据）
app/src/dev/                 # 仅 dev flavor 编译：开发者操作台
└── java/com/whale/hand/devtools/   # DevProvider / 数据总览 / Prompt 预览 / 实验开关
docs/                        # 架构、记忆设计、FAQ、截图
```

## 🗺 路线图

- [ ] 记忆库 SQLite 化：索引 + 2-gram 检索 + 学习闭环（先在开发版演练迁移）
- [ ] 开发版操作台第二批：网络 / 耗时日志面板（Key 脱敏）、包工厂 `.whpack`
- [ ] 增量 dump、视觉调用节流、上下文压缩——直接降低单任务成本
- [ ] 多步计划器（现在是一步一决策）
- [ ] 更多模型 provider 预设
- [ ] 无障碍权限的「只读 / 可写」分级开关
- [ ] 英文 README 与界面

## 🤝 贡献

见 [CONTRIBUTING.md](CONTRIBUTING.md) 和 [常见问题](docs/FAQ.md)。特别欢迎：崩溃日志（记得脱敏）、机型适配、降本优化。

使用问题优先在作者社区反馈（QQ 群）；GitHub Issues 更适合源码层面的 bug。

## 📄 License

本项目以 **GPL-3.0** 发布（全文见 [LICENSE](LICENSE)）。你可以自由使用、修改、分发，但修改后的版本必须同样以 GPL-3.0 开源——不能把 WhaleHand 的代码打包进闭源或私有产品里收费发行。

### 名称与官方包

- 「WhaleHand」名称、图标和官方签名指纹只属于本项目发行版；第三方修改版必须改名、换图标，不得冒充官方包。
- 安装包只在作者社区渠道分发，本仓库不提供公开下载；以渠道公告里的 SHA256 与签名指纹为准，其他来源的包一律不认。
- 打赏纯属自愿，不影响授权；渠道只在作者社区内公布。

## 🙏 致谢

- [Termux](https://termux.dev/) —— RUN_COMMAND 工具通道
- [zip4j](https://github.com/srikanth-lingala/zip4j)（Apache-2.0）—— 整包备份 / 加密
- 第三方组件完整清单：[docs/THIRD-PARTY.md](docs/THIRD-PARTY.md)
- AndroidX / Material Components
- DeepSeek / 智谱开放平台 —— 默认模型接口
- 以及所有被这只鲸鱼点过的 App（抱歉）

## ⚠️ 免责声明

本项目仅供学习与研究。让 AI 代替你操作第三方应用，可能违反其用户协议，也可能造成数据或财产损失。请在你能承担后果的设备上使用，**不要用于支付、账号安全等敏感场景**。作者不对任何直接或间接损失负责。
