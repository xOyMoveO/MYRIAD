# 真人结算对照

`human_reference.py` 在本地读取匿名 CSV 和已经生成的 [AI 整局摘要](AI_MATCHES.md)。它不启动游戏，不读取存档，不连接服务器，也不记录输入。没有真人数据时，报告明确标为“真人表现尚未验证”。

## 准备与运行

在仓库根目录创建空白表头。若指定文件已存在，工具会保留原件并报错。

```sh
python tools/balance/replay/human_reference.py --template build/balance/human.csv
```

每名参赛者一行，每局六行。使用“本局数据统计”完整面板，按下表记录字段，保存为 UTF-8 CSV。不填写昵称、账号、UUID、聊天内容或存档路径。不接受额外列。只填经记录者确认由六名真人参加、正常打至水晶摧毁的 3v3。结算数据本身不能证明身份、技能熟练度和中途在线时长。

| 栏目 | 填写方式 |
| --- | --- |
| `game` | 自编正整数局号，同一局全部行共用，仅用于同一份 CSV 内分组 |
| `sourceId`、`rulesSha256` | 构建标识与[规则快照](../../../docs/balance/snapshot.md)摘要，至少一项。两边提供的字段必须完全对应。勿用相同标签标记不同规则 |
| `mapKind`、`scenarioId` | 未核对导入场地的原图用 `real` 和地图版本标识，核对过的导入场地用 `imported` 和批次场景标识，合成场地用 `fixture` 和实际场景标识。现有合成场景为 `mirrored-mid-v1`、`close-mid-v1` 和 `fixture-v1` |
| `tempo` | 开战时锁定的节奏枚举名，和测试摘要保持相同大小写 |
| `endReason`、`winner`、`durationSeconds` | 正常拆水晶填 `crystal`，胜方填 `guardian` 或 `destruction`，面板分钟乘 60 加秒数，必须为正整数 |
| `ai`、`faction`、`character` | 真人每席明确填 `false`，守护填 `guardian`、毁灭填 `destruction`，角色填[英文 ID](../../../docs/协作开发与内部命名.md) |
| `level`、`kills`、`deaths`、`assists` | 结算等级 1–20 与 K/D/A 三项整数 |
| `gold` | 面板“本局总经济”，包含开局 500 金，不能用剩余钱包代替 |
| `heroDamage`、`damageTaken`、`healingReceived` | 面板给出的对英雄伤害、抗伤和受到治疗。受疗表示该角色得到的回复 |

局号、版本、地图、节奏、结束原因需要记录者从实验条件确认。面板字段以 [MatchResultEntry](../../../src/main/java/com/myriad/network/NetworkSetup.java) 和 [GameManager](../../../src/main/java/com/myriad/game/GameManager.java) 的实际结算为准。每个局号须有六位不同角色，双方各三人，同局条件列保持一致。允许防御塔、野怪等造成无玩家击杀的阵亡。填写不全、混编、某方击杀大于对面阵亡、完全重复抄录的记录会被排除。字段结构损坏或存在未归属行时拒绝整份 CSV。

使用[实图导入批次](AI_MATCHES.md)对照时，先核对真人场地与批次 `manifest.json` 中完整的 `mapSha256`、节奏和规则版本。只有明确对应同一导入场地时才填写 `imported`，并逐字抄录清单中的 `scenarioId`。其格式为 `imported-3v3-` 加地图 SHA-256 前 16 个小写十六进制字符。单局 AI 摘要仅提供这个场景标识，工具不读取相邻清单，也不替记录者验证完整地图摘要。只有地图名或同名目录时填 `real`，保留真人描述统计。

```sh
python tools/balance/replay/human_reference.py \
  --human build/balance/human.csv \
  --ai 'build/balance/ai-trial/summaries/*.json' \
  --output build/reports/human-reference
python -m unittest tools.balance.replay.test_human_reference
```

也可给[综合评估](../../../docs/balance/ai-and-roster-evaluation.md)的 `tools/balance/evaluate.py` 命令增加 `--human build/balance/human.csv`。综合评估会过滤与本轮快照声明的规则摘要冲突的 AI 场次。

## 如何看结果

- `human-reference.md` 先列真人中位数，再列相同条件下分档位的 AI 减真人差值。`human-reference.json` 保留各组胜方分布、实际中位用时、每项样本量、未配原因与排除计数。它不包含输入局号和玩家身份。
- AI 输入经过 `ai_matches.load` 过滤和去重，仅接受六 AI、三项辅助均为 100%、正常拆水晶且时钟完整的摘要。这里不借用相邻日志补条件。AI 对照接受已知 3v3 合成场景和有明确标识的导入场地，两类分别统计。`live`、未标明场景的摘要及无同条件对象的场次都不会产生差值。
- 对照要求版本标识和已声明的规则摘要对应、地图类别和具体场景一致、节奏一致、两边各自的三名角色一致、用时落在同一时间段。组内不要求 CSV 行序一致。默认按 120 秒划分左闭右开的时长区间，可用 `--duration-band` 调整，不把不同区间的结果混合。按时长分组只能比较相近局长的表现，无法单独判断某种策略是否缩短对局。
- 先按每局完整分钟数换算各经济与战斗指标，再按角色求中位数，等级用终局值。每个 AI 难度组合分别对照。相同的真人组可与多个 AI 难度组合比较，`matchedPairs` 是条件与难度的组合数，`matchedHuman` 是去重后的真人局数。无法测量的指标保留空值，实际零值单列。
- 少量局数、重复玩家与同一阵容下的多次试验不保证样本独立。结算数据没有反应时延、准星修正、视野遵从和移动过程，不能从这些数字推导统一的拟人程度。
