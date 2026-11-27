# 记忆系统

> 对应 **2.2.0**。本文按手机上的实际代码整理，改记忆相关代码前先读一遍。

## 1. 为什么需要

模型每次决策都是全新的：它不记得上次怎么点开的蓝牙，也不知道哪个按钮点不动。记忆要解决三件事：**记得住、查得准、不会越用越乱**。

> 先说实话：换数据库不会让模型变聪明。真正让体感变好的是「检索方式 + 学习闭环 + 人为校正」，记忆库只是地基。

## 2. 数据地图

| 数据 | 文件 | 上限 / 保留 | 写入 → 读取 |
|---|---|---|---|
| L1 任务工作记忆 | 内存（不落盘） | 本局有效 | 模型每步返回 memory/plan → 下一步原样带回 |
| L2 过程记录 Episode | `files/episodes/yyyyMMdd.jsonl` | 30 天（可调）+ 回收站 7 天 | EpisodeRecorder 每步写 → 案例/技能学习读 |
| L3 长期记忆 | `files/memory.jsonl` | 200 条 / 每条 80 字 / 30 天淘汰 | 模型 remember → 局末 commit；案例印证加分 → 注入 |
| 案例卡 | `files/cases.json` | 50 张（70% 已验证保底） | 任务结束复盘写入 → 任务开始召回 Top3 |
| 技能库 | `files/skills.json` | 30 条 | 成功轨迹抽取写入 → 只做匹配日志 |
| 任务日志 | `files/tasklogs/<id>.jsonl` | 10 份 | 任务运行写 → 历史 + 满意/不满意，verdict 回灌案例卡 |
| 分类表 | `files/categories.json` | 20 个（5 个内置） | AI 候选 / 人工新建 → 记忆与案例引用 |
| 黑名单 | SharedPreferences | — | 设置里改 → 执行前过滤 |

## 3. L1 任务工作记忆

- `AgentLoop` 里三个字符串：`memory`（模型每步整份重写）、`plan`（接下来 1~3 步）、历史动作/结果。
- 每步把 memory / plan 原样塞回 prompt；任务结束即丢。
- 它只影响本局，不当证据用。

## 4. L2 过程记录（Episode）

- 开关：设置 → 行为 → 过程记录。关掉后完全不记录，案例/技能学习也失效。
- 一行一条 JSON：`start` / `step` / `end`；step 里存 `tree` 前 200 字、动作、结果、耗时。
- 读取：按 ep 关联，扫最近 3 个日期文件（兼容跨零点）。
- 清理：超期日文件移到 `episodes_trash/`，回收站 7 天后彻底删；任务结束学习后 + App 启动时自动跑。
- 删除单局：先把当天文件快照到 `memory_backup/`，再从所有日期文件剔除该 ep 的行。

## 5. L3 长期记忆（MemoryStore）

一条记录：

```json
{"scope":"com.android.settings","text":"蓝牙开关在「已连接的设备」页","hits":2,"cat":"path","updatedAt":1794...,"ep":"ep_..."}
```

- `scope`：`global` 或来源应用包名；`remember` 写 `global:` / `通用：` 前缀可切到通用作用域。
- `hits`：跨任务印证次数。同 scope + 归一化文本 = 同一条；同一局内重复只更新时间，换任务才 +1（封顶 9）。
- `cat`：分类 id（见第 9 节）。
- 等级由代码判定：1 = 假设、2 = 观察、≥3 = 已验证。**只有「已验证」能当证据。**

写入只有两条路径：

1. 任务中模型返回 `remember` → sanitize → 本局 notes（每局最多 6 条）→ 任务结束 commit。
   - sanitize：去换行、<3 字丢弃、含 `id=数字` / `(x,y)` 坐标 / `#数字` 整条丢、截 80 字。
2. 案例卡生成后印证：done 任务 → 案例卡 → path + pitfall 的 2-gram Jaccard ≥0.2 命中现有记忆 → `hits+1`。

注入：

- 任务：`promptBlock` = 通用 + 当前应用，hits↓ updatedAt↓，默认最多 24 条，带 `[已验证·路径]` 标签。
- 聊天：`chatPromptBlock` = 通用 + 已验证应用条目（hits ≥ 3），默认最多 16 条。
- 条数 / 标签开关在 记忆中心 → ⋯ → 记忆注入设置，可预览聊天注入。

淘汰：hits < 2 且 30 天未更新 → 删；超 200 条按 hits / 新鲜度取前 200。

手工编辑：整段 `scope :: 内容` 覆盖保存；同文本保留原 hits / ep / 时间，新条目 hits=1。导出 JSON / Markdown；导入兼容 V1.5 entries / 旧 `{memory}` / 纯文本，三模式（覆盖 / 合并 / 追加）。旧版 `AgentMemory.txt` 首次启动自动迁移。

## 6. 案例卡（ExperienceStore）

- 触发：任务结束且 exitReason ≠ manual_stop / unknown（失败也生成，verified=false）。
- 生成：读 Episode → 压缩轨迹（首步 + 每 3 步 + 全部 noChange + 最后 3 步，≤25 行）→ 模型输出 `{goal, doneWhen, path, pitfall}` → 清洗 → 合并。
- 合并：goal 归一化相同算一张；pitfall 用「；」拼接；成功时 successCount+1、verified=true。
- 召回：只读 verified；Jaccard × (1+0.1×successCount) ≥0.15，Top3；注入「目标｜路径｜坑」。
- 淘汰：50 张上限，保留最新 70% verified + 剩余给草稿。

## 7. 技能库（SkillStore）

- 只有 done 且步骤 ≥2 才抽；同 goal + 同动作序列 successCount+1，否则新建。
- successCount 到 3 只打 Log；match 只按 keywords 子串打日志，**不注入、不执行**（怕旧界面毒）。
- 上限 30。

## 8. 任务日志与 verdict 回灌

- `tasklogs/<id>.jsonl`：头行 JSON（id / goal / 起止 / 步数 / exitReason / verdict / ep）+ 每行人类可读日志。
- 任务台历史里点「满意 / 不满意」：`setVerdict` 若头行有 ep → `ExperienceStore.markVerdict`（满意确认 / 不满意降草稿 + humanBad）。
- 失败时最后 6 行日志会写回聊天。

## 9. 记忆中心与分类（2.1.0）

- 入口：设置 → 数据与工具 → 记忆中心（单 Activity，四页签）。
- 长期记忆：列表（等级 / 作用范围 / 分类 / 时间）+ 搜索 + 分类 / 等级 / 应用筛选 + 分页；详情改文本、范围、分类、人工校正等级、删除。
- 案例卡 / 技能库：查看、编辑、切已验证、删除、复制。
- 过程记录：按日期分组、步骤时间线、删单局、保留期清理（7 / 14 / 30 / 90 / 永久 + 回收站）。
- ⋯ 更多：导出 / 导入、注入设置、备份与恢复、分类管理、黑名单、清空。
- 分类：内置 5 个（路径 / 事实 / 风险 / 偏好 / 其他）；AI 随案例新增候选，第 2 次命中转正，封顶 20；人工可合并 / 改名 / 删除；「让 AI 整理分类」只给建议，确认后才落盘。

## 10. 备份

- `MemoryBackup`：memory / cases / skills / categories 每类写前自动备份 5 份；恢复前再备份当前版本。
- `BackupBundle`（2.2.0）：整个数据目录 + 6 个 SharedPreferences 打成 `.whbak`，可 AES-256 加密；导入前自动备份到 `whbak_auto`（2 份）。详见 [ARCHITECTURE.md](ARCHITECTURE.md)。

## 11. 设计原则（三条）

1. **模型的自述不算证据。** 等级、遗忘、上限、完成判定都由系统掌握。
2. **记忆会污染，所以要能忘、能改。** 30 天淘汰 + 上限 + 分级 + 人工校正 + 写前备份。
3. **记忆是上下文预算的一部分。** 注入条数、字数都有硬上限。

## 12. 已知残留 / 下一步

- 「AI 整理分类」、导出 / 导入、过程记录清理、任务后案例分类与候选转正还没做完整真机回归（需真实模型调用 / 用户点击）。
- 备份恢复对 Episode 按文件名映射，高频删除可能挤掉早期备份。
- 记忆库 SQLite 化（索引 + 2-gram 检索 + 学习闭环）在方案里，先在开发版演练迁移，再合入使用版。
