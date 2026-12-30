# 现行平衡快照

`./gradlew build` 和 `./gradlew exportBalanceSnapshot` 共用导出入口。产物在 `build/balance/`，包括 `balance-snapshot.json`、逐字段覆盖报告 `balance-coverage.json` 和摘要 `balance-coverage.md`。发行时运行 `python tools/fabric/prepare-ci-release.py`。脚本验证 JAR 内绑定的快照 SHA-256，将 JAR 和快照并列写入 `build/ci-release/`，再按 `release.json` 回读两份文件。

## 当前使用入口

```sh
./gradlew exportBalanceSnapshot
python tools/balance/evaluate.py --snapshot build/balance/balance-snapshot.json --out build/balance/evaluation
```

[全阵容与对局模式](roster-modes.md)说明如何比较两个快照、复核场景假设和读取交互报告。当前快照登记 20 名角色、160 个候选技能及 160 套合法终局分支。L3 连招模型覆盖其中 16 人，界、奇诺、殷蛰、诡戏双生的连招效果尚未建模。可计算性逐字段判断，具体角色机制还需查[受压试验与整局复核](ai-and-roster-evaluation.md)。

诡戏双生的 `basicAttack.forms` 分开列出两人的普攻系数、胡为的攻防成长、生命购点倍率及换身时间。技能的 `twins` 逐阶记录胡为的独立冷却与蓝耗、合印和独演派生规则。

奇诺的 `basicAttack.forms` 按随身、左驻、右驻、双驻导出弹量、权重、射程与换弹窗口。技能的 `orbit` 规则按阶排列，时间单位为刻。射击、飞行与蓄力受局部缓时影响，冷却、维修与展开后的存续时间按真实时间推进。

归档时分别保存源码提交、工作区状态、快照文件 SHA-256、规则摘要与场景摘要。相同提交也可能带有不同的未提交改动。两版对照应保留各自快照，并用相同场景与计算模型重跑。共享输出目录会被下一次导出覆盖。

## 运行规则配对

新增 `myriad:roster_pressure` 受压试验或直接运行 `myriad:ai_full_match` 时，给 `runGameTestServer` 加 `-PpairBalanceSnapshot=true`。Gradle 从本次编译产物导出规则快照，将 `rulesSha256` 注入试验。受压试验把该值写在 JSONL 首条记录中，AI 整局写在摘要中。[AI 批次运行器](../../tools/balance/replay/AI_MATCHES.md)自动开启配对并校验本次快照。每次试验归档同版本快照、日志、XML 和原始记录。

`-PaiSourceId` 是运行来源标签。即使标签相同，也要分别核对实际规则摘要、代码和场景版本。受压报告的 `rulesVerified` 标明是否核实配对。历史记录没有运行摘要时，核对开局面板、技能和报价只能证明这些输入相容。规则摘要不匹配时排查交叉引用的快照或旧报告，再按需要复跑。

## 读取规则

- `formatVersion` 表示结构与单位版本。版本 2 导出技能急速和购点契约，盾疗字段以 `scaling` 和 `scale` 表示指定的属性与系数。版本 1 的 `spellScale` 表示总法强系数。`sourceSha` 标明构建时检出的提交。`sourceDirty` 标明该工作区还有未提交文件。源码归档可正常构建，未带 Git 元数据时两值分别为 `unknown` 和 `null`。
- 版本 3 将物攻、法强、物防、魔抗、攻速、生命回复和法力回复导出为与生命及法力相同的 Lv1–20 序列。移速与暴击伤害仍为单值。`basicAttack.referenceLevel` 标注基础伤害与恢复读数的零购买参考等级。连招按场景等级读取固有值，额外物攻和魔法弹的法强增量相对同角色 Lv1 计算。
- `rulesSha256` 对 `rules` 的紧凑 UTF-8 JSON 求摘要。对象键按字典序，数组保留其规则顺序。Git 信息、素材资源和文案提醒在摘要范围之外。未导出的机制应结合 `sourceSha`、成品摘要和覆盖报告追查。
- `rules.roles` 通过角色表和已绑定技能生成。每个角色含从一级开始的属性、普攻、分支组合和候选技能。技能的 `ranks` 记录实际调用的逐阶蓝耗与基础冷却。位置无关的效果标识位于 `effects[].id`，取值、本游戏版本的单位、规则来源、条件、取值时点和时基位于 `effects[].rule`。炮台姿态等效果内可以再带分字段。距离和时长统一写作 `blocks`、`ticks`，时基分别为 `real_tick`、`action_tick` 或 `not_timed`。
- 落霞的普通箭用 `basicAttack.physicalScaling` 乘松弦时总物攻。凝霞满弓达到满蓄时改用被动逐阶倍率，甜区再乘 1.18，满弓流霞箭最后添加已损生命伤害。[连续命中与空箭对照](../verification/luoxia.md)
- 法师普攻的 `flightSpeed` 已乘公用英雄投射物速度系数，缓时由飞行事件另行结算。`rules.skillRules.incomingGuardResolution` 登记共享法阵减伤取强、独立减伤相乘，以及真伤和乘数下限。实际盾疗、减伤与净控制须按来伤、有效覆盖和到期前吸收复跑。
- `defined` 与 `zero` 都是可读定义，`zero` 表示该字段的合法数字零。`not_applicable` 和 `missing_input` 使用空值并带理由。伤害公式与名义盾疗可以独立取数。连续有效命中、实际存活、多个技能段能否相加，以及缺条件的几何、触发与 Buff 交互须按场景验证。
- `rules.battlefield` 包含真实规则定义与樱隙前线 3v3 已提交的地图配置。5v5 使用部署时的世界设施及营地配置，未提供的点位在报告中列为缺输入。野怪成长、塔保护、赏金等有明确场景的读数按其输入取样。小兵先按地图的 `tempoProfile` 读取 `minions.types.<兵种>.byTempo` 中对应的基础赏金与时间轴。第 1～4 波期间，场上小兵的生命和攻击均乘以 0.9，第 5 波起恢复原成长曲线。英雄在防御塔射程圈外点塔时，伤害另乘以 0.95，与无兵线和前期保护叠加，水晶不受射程修正。防御塔持续攻击同一英雄时每 25 刻发射一枚追踪弹，命中时结算伤害。水晶激光持续锁定时每 20 刻结算一次伤害。原有 `baseGold`、`growthSamples` 和 `rewardSamplesBeforeCatchUpAndGlobalGold` 保留旧节奏样本。野怪首刷的各版本生命、攻击与零穿透有效生命见 `monsters.types.<种类>.combatStatsByTempo`。
- [双翼灰盒八格对照](../../tools/balance/replay/AI_MATCHES.md#双翼灰盒与八格对照)的试验经济开启时，额外写入 `rules.battlefield.isolatedFieldTrial`。该节记录覆盖原节奏的波次、野外奖励与强化值。单独切换 AI 不改规则摘要，仍须核对运行源码、地图、控制器开关和日志。
- 覆盖报告保留与[刻衡历史中文长说明](../../tools/balance/archived/zh_cn.json)的两条对照。现行「窃时错拍」`keheng_kehen` 与「迟界」`keheng_chijie` 的伤害每阶成长分别为 16 和 22.5，归档说明为 12 和 18。提醒用于追溯历史差异，不据此改回旧值或覆盖归档。

## 历史快照样本 · #105

样本对应 `3cfec8e`，该提交与玩法基线 `bae9d06` 在 `src/main/` 及 `maps/` 的内容相同。

| 场景 | 改前读数 |
| --- | --- |
| 落霞无购买，一级／二十级 | 575／2,000 生命，普通弓基础伤害 100 |
| 落霞一点残阳 | 射程 28 格，提交前起手 10 行动刻 |
| 伊珂虹轨弹一阶，正常付费模式 | 普通形态冷却 120 真实刻。定轨／游走当发冷却为零，出膛后下一发间隔 22／27 真实刻，初始 5／4 弹 |
| 刻衡刻痕回响、迟界 | 每阶伤害成长 14.4／22.5，旧中文图鉴为 12／18 |
| 刻衡三阶一秒之外 | 领域 60 真实刻，圈内适用敌方单位行动倍率 0.25 |
| 铆钉战术锚点 | 零次付费强化时可用，基础冷却 160 真实刻 |
| 樱隙前线 3v3 | 首波 700 真实刻，13 个营地配置点，中路部署一、三塔 |
| 对局基础经济 | 初始金 500，精确一次 |

复核历史期望时，使用归档对应版本的源码、脚本和快照。下列命令使用 JDK 25，在对应检出的仓库根目录执行。

```sh
./gradlew build
python tools/balance/calibration/check-baseline.py
python tools/fabric/prepare-ci-release.py
./gradlew exportBalanceSnapshot --rerun
./gradlew runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:damage_growth
```

`check-baseline.py` 仍含独立的历史期望（如刻衡的 14.4 和落霞的 2,000 生命），不能作为当前数值的通过条件。其可选参数是含快照与覆盖报告的目录。正常 Gradle 构建不运行这份基线脚本。引擎专项使用全阵容逐级面板、技能公式和实际伤害的独立期望，实际用例可从 `build/reports/fabric-gametest.xml` 读回。

## 公共战斗规则对照

[第 3 批专项与离线复算](combat-rules.md)对照两版快照、玩家说明和服务端事件。

## 落霞与伊珂纵向对照

可通过 `tools/balance/scenarios/luoxia-last-sun-range.json` 等固定输入，用同一配对快照、服务端 GameTest 事件和客户端技能介绍卡核对射程及炮台条件值。

## 购物与对局经济

[第 4 批服务端结算与复跑入口](economy-runtime.md)说明分项购物资格、助攻候选池、开局锁定席位及阵亡复活规则。
