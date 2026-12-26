---
name: myriad-balance
description: 在万象 MYRIAD 中评估角色数值、技能分支、购点专精和战场经济，导出或对照快照，复核离线模型、引擎受压试验及 AI 整局证据，或整理平衡评审时使用。
---

# 万象数值平衡

先明确玩家遇到的现象和要改变的变量。保留当前与基线的源码状态、规则快照、场景和相应日志。固定地图节奏、等级、可用金币、购点与专精、技能分支、距离、朝向、目标状态及受压时点。只需查一条公式时直接追踪服务端定义与导出字段。

## 当前入口

- **读快照或定位实改。** 按[快照契约](../../../docs/balance/snapshot.md)核对生效定义、技能介绍卡与导出。用 `python .agents/skills/myriad-balance/scripts/diff_snapshots.py <基线> <候选>` 比较两个 JSON 文件或包含快照的目录。对照表用于初筛。只有两版都导出且口径可比的字段才可直接量化。新增、移除或缺输入转为有值的字段，需回查前后服务端实现，确认是新登记的旧规则还是实际机制变动。
- **评估当前阵容。** 先保存基线，运行 `./gradlew exportBalanceSnapshot` 后用下方命令生成离线报告。已有对应快照时可直接分析。可选 `--baseline` 接收基线快照文件。当前快照含 17 人。离线连招覆盖其中 16 人、128 套分支，界的未建模项单列。[全阵容与对局模式](../../../docs/balance/roster-modes.md)中的 #114 为历史 15 人样本。
- **复核技能、专精、经济或 AI 表现。** 用[场景选择与复算入口](references/scenarios.md)选择需要的实验。先隔离构筑、难度、阵营和地图效应。自动局和固定目标的引擎试验各自保留，不能代替正式地图真人判断。
- **交付评估。** 见[证据记录与报告格式](references/evidence.md)的分层读数和评审卡。预算口径见 [ADR 0011](../../../docs/adr/0011-balance-budget-and-evidence.md) 和[术语表](../../../GLOSSARY.md)。

```sh
python tools/balance/evaluate.py --snapshot build/balance/balance-snapshot.json --out build/balance/evaluation
```

打开 `index.html` 并核对 `manifest.json` 中各类材料是否可用、部分覆盖、未提供或输入异常。入口只读已有材料，不启动游戏。需要新增受压样本时给 `runGameTestServer` 传 `-PpairBalanceSnapshot=true`，核对日志中的规则摘要与同轮快照。缺少服务器实测、AI 对局或真人反馈时保留缺口。

## 读数与结论

1. 分别记录源码提交、是否含未提交改动、`rulesSha256` 和场景摘要。配对发行另外核对 JAR 和快照文件摘要。
2. 先说影响玩家的变化，再列正式实改、仅核对未变的汇总、试改未采纳的方案。合成结果只描述该输入下的效果，将预测与已确认的玩家体验分开。
3. 分清 L1 静态、L2 经济、L3 连招、L4 服务端和真人证据。实测零值保留，未测或未建模记 `null` 并说明影响。GameTest 逐项核对过滤器、实际匹配数、完成标记和本轮 XML。
4. 技术故障与平衡提醒分开。设计范围、胜率或强度预算仅供人工复核，不限制保存、构建、试玩、合并或发布。
