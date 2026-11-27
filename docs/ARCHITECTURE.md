# 架构说明

> 对应 **2.2.0**（versionCode 11）。README 是给用户看的，这里讲实现。

## 1. 模块分层

| 层 | 关键类 | 职责 |
|---|---|---|
| UI | `ChatActivity` `MainActivity` `SettingsActivity` `MemoryCenterActivity` `BackupActivity` + 各二级设置页 | 聊天、任务台、设置、记忆中心、整包备份 |
| 聊天决策 | `ChatBrain` `ChatStore` | 组装聊天 prompt、解析 `{reply, task}`、会话持久化 |
| 任务编排 | `TaskRunner` | 不依赖页面的启动 / 停止，持有运行状态 |
| 决策循环 | `AgentLoop` | 单步：dump → prompt → action → 执行 → 判定 |
| 模型 | `LlmClient` `VisionClient` | OpenAI 兼容请求、SSE、动作解析、视觉描述 |
| 设备能力 | `AgentAccessibilityService` `OverlayManager` `FloatingService` | 节点 dump、手势、截图、悬浮状态条、动作预览 |
| 存储 | `MemoryStore` `CategoryStore` `MemoryBackup` `ExperienceStore` `SkillStore` `EpisodeRecorder` `TaskLogStore` `BackupBundle` `ModelStore` `AgentConfig` `AppRules` | 本地数据与备份 |
| 工具通道 | `ToolBridge` | Termux RUN_COMMAND |
| 开发版 | `DevToolsHost`（main 里的壳）+ `app/src/dev/devtools/*` | 仅 dev 渠道编译的开发者操作台 |

## 2. 渠道：一套源码出两个包（2.2.0）

| | 使用版 prod | 开发版 dev |
|---|---|---|
| 变体 | `prodRelease` / `prodDebug` | `devRelease` / `devDebug` |
| 包名 | `com.whale.hand` | `com.whale.hand.dev`（可共存） |
| 版本名 | 2.2.0 | 2.2.0-dev |
| 签名 | `release.properties` 指定的 keystore | `dev.properties` 指定的 dev keystore |
| 额外源码 | 无 | `app/src/dev/`（DevProvider / 数据总览 / Prompt 预览 / 实验开关） |
| 开关 | `BuildConfig.DEV_CHANNEL=false` | `BuildConfig.DEV_CHANNEL=true` |

- 正式包**不编译** `src/dev`：dex 里没有 `Dev*` 类，抽屉里也不会有「开发工具」入口。
- 两个包的签名材料都不入库；仓库只提供 `*.properties.example` 模板。
- 两个包数据独立；需要把使用版数据搬去开发版时走「整包备份 / 迁移」。

## 3. 聊天链路

1. `ChatActivity` 收集最近 20 条消息（含任务汇报），交给 `ChatBrain.replyStreaming`。
2. `ChatBrain` 组装 system prompt：身份 + 设备信息 + 当前模型 + 自定义提示词（只影响语气）+ 记忆注入 + 动手规则 + JSON 输出格式；末尾再次强调输出格式，防止自定义提示词把 JSON 冲掉。
3. 流式返回：正文上屏；`reasoning_content` 进思考卡片，超过 1200 字后做滑动窗口复读检测。
4. 解析出非空 `task` → 弹「发起任务」卡片 → 用户确认 / 改目标 → `TaskRunner.start`。
5. 任务结束把结果写回 `ChatStore`。

聊天侧的硬规则：涉及支付、转账、密码、验证码、指纹的目标，绝不放进 task。

## 4. 任务循环（`AgentLoop`）

```text
step = 0
feedback = null
while step < limit:
    tree = service.dumpStable()                  // 节点树文本，最多 900 节点 / 40 层
    screenDesc = null
    if visionEnabled and tree 的可读文字节点 < 8:
        screenDesc = VisionClient.describe(截图)
    action = LlmClient.decide(goal, history, tree, screenDesc, feedback)
    if action.type == "done":
        校验 action.evidence 是否真的出现在 tree 里
        出现 → 成功结束；连续 3 次不出现 → 终止
    else:
        执行 action（tap / input / swipe / scroll / wait / back / home / shell）
    feedback = 执行结果 + 界面变化描述
    step++
```

### 动作预览（2.0.1 起）

- 预览层是全屏 `TYPE_ACCESSIBILITY_OVERLAY` 窗口，必须 `fitInsetsTypes = 0` + 挖孔区可画，否则会被系统栏下推导致坐标整体偏移。
- 预览点 = `tapNode` 真正会点击的位置（可点击祖先中心），不是子节点中心。
- 滑动预览的终点与实际手势一致（纵向超过 900px 会被截断）。
- 预览层显示坐标数字，三种样式都有；可在「设置 → 外观与主题 → 预览样式」里切换 / 关闭。

### 卡住与阻断

- 同一动作 / 路径反复失败 → 触发 `reflect` 复盘 prompt。
- `classifyBlockingPage(tree)` 检测指纹 / 密码 / 人脸 / 验证码 / 支付页面，命中就暂停等用户点继续。

### 步数限制

| 模式 | 上限 |
|---|---|
| 常规 | 30 步（超过后提示，接近硬上限终止） |
| 硬上限 | 120 步 / 150 个动作 |
| 无限制模式（root + 口令） | 999 步 |

## 5. 记忆与数据

记忆系统单独写在 [MEMORY.md](MEMORY.md)。这里只列 2.1.0 / 2.2.0 新增的几块：

- **记忆中心**（`MemoryCenterActivity`）：长期记忆 / 案例卡 / 技能库 / 过程记录四页签，支持搜索、筛选、分页、编辑、人工校正等级、分类管理。
- **分类体系**（`CategoryStore` + `MemoryCategory`）：5 个内置分类 + AI 随案例生长的候选分类（同一候选第 2 次命中转正，封顶 20）。
- **写前自动备份**（`MemoryBackup`）：memory / cases / skills / categories 每类保留 5 份，恢复前再备份当前版本。
- **整包备份**（`BackupBundle` + `BackupActivity`）：见下一节。

## 6. 整包备份 / 迁移（.whbak）

- 打包内容：`memory.jsonl` / `cases.json` / `skills.json` / `categories.json` / `episodes` / `episodes_trash` / `tasklogs` / `chats` + 6 个 SharedPreferences（配置、模型档案、聊天指针、一键配置、黑名单、分类） + manifest（包名、版本、文件 SHA256、条数）。
- 格式：标准 zip；设置密码时 AES-256（WinZip AE-2，电脑 7-Zip / WinRAR 可打开）；密码留空为明文（含 API Key，会弹警告）。
- 导入：校验 manifest → 自动备份当前数据到 `filesDir/whbak_auto`（保留 2 份）→ 覆盖 → 提示重启 → 条数自检；支持跨包名（使用版 ↔ 开发版）。
- 依赖：`app/libs/zip4j-2.11.5.jar`（file dependency，不走在线解析，见 [THIRD-PARTY.md](THIRD-PARTY.md)）。

## 7. 本地存储

| 路径 | 内容 | 上限 |
|---|---|---|
| `filesDir/memory.jsonl` | 长期记忆，一行一条 | 200 条 / 每条 80 字 / 30 天淘汰 |
| `filesDir/cases.json` | 经验卡片 | 50 张（70% 已验证保底） |
| `filesDir/skills.json` | 技能库 | 30 条 |
| `filesDir/categories.json` | 记忆分类 | 20 个（5 个内置） |
| `filesDir/episodes/yyyyMMdd.jsonl` | 过程记录 | 30 天（可调）+ 回收站 7 天 |
| `filesDir/episodes_trash/` | 过程记录回收站 | 7 天 |
| `filesDir/tasklogs/<id>.jsonl` | 任务日志 | 10 份 |
| `filesDir/chats/` | 会话 jsonl + 索引 | 20 个会话 × 200 条 |
| `filesDir/memory_backup/` | 记忆类文件写前备份 | 每类 5 份 |
| `filesDir/whbak_auto/` | 导入前自动备份 | 2 份 |
| `SharedPreferences` | `whale_config` `whale_models` `whale_chat` `app_rules` 等 | — |

## 8. 上下文预算（成本都在这）

单步 prompt 包含：完整节点树、最近动作历史、工作记忆、计划、注入的长期记忆、可选视觉描述。已做的省钱设计：

- 节点树最多 900 个、深度最多 40 层；
- 可读文字节点 ≥ 8 个时跳过视觉调用；
- 任务注入默认 24 条、聊天默认 16 条（记忆中心可调）；
- 聊天历史最多 20 条；
- 思考复读守卫，防止越写越长。

## 9. 扩展点

- **新动作类型**：`LlmClient.parseAction` + `AgentLoop.execute` + prompt 说明，三处一起改。
- **新模型服务商**：OpenAI 兼容接口直接在「模型档案」里加，无需改代码。
- **新记忆层**：参考 `SkillStore` 的加载 / 匹配 / 上限 / 淘汰四点，再接进 prompt。
- **开发版功能**：放 `app/src/dev/`，通过 `DevToolsHost` 注册入口；不编译进正式包。
