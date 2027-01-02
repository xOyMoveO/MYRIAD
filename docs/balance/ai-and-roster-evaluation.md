# 从 AI 对局定位角色平衡问题

同一方连续获胜时，先看强势跟随哪一项条件。它可能跟随玩家水平、组合、出生侧、地形，或一条技能结算规则。这里用樱隙前线 3v3 的一次评估展示如何分开验证。各项读数用于协助选参，不构成构建或发行门槛。

逐角色筛选可先做[受控交锋和构筑对照](../../tools/balance/replay/EXPERIMENTS.md)，再用未参与筛选的条件复验。

## 复算步骤

1. 按[快照契约](snapshot.md)导出两版数据。保留每版的规则摘要、源码状态和完整快照。测试代码可借给旧版本使用，避免把新版战斗规则一起带回基线。
2. 用[全阵容回放](roster-modes.md)核对成长、购点和连招。区分零购与同金，分别看 1.5 秒爆发、6 秒持续压制、控制覆盖、位移、实际盾疗和自身生存。固定目标与起步距离后再横向比较。名义盾量只能描述上限。
3. 运行服务器受压试验。双方用相同的输入脚本，固定首个目标、起点、等级和外部压力。复核技能是否真正施放、效果是否击中和观察是否被死亡截断。别把没有触发机制的样本解释成角色没有该能力。
4. 按[整局实验说明](../../tools/balance/replay/AI_MATCHES.md)改变难度、换边、换阵容和场地。只比较辅助比例一致的对局。AI 个人种子按英雄固定，世界随机数和对局实例仍各自独立。增加重复时，应让每套阵容使用同一组种子。同规则下比较 AI 算法时，用 [`ai_coordination.py` 复算团队决策表现](../research/ai-team-decision.md#复验与取舍)，核对接战人数、脱节和取得人数优势后的建筑变化。
5. 在[客户端和真人验收](../verification/ai-match-v1.md)中分别检查网络呈现、可反制性与体感。自动化数据不能代替真人对手的判断。在取得真人样本前，按可观察的反应时延、失误、视野、团队协作和卡顿诊断。

20 人快照下，服务端 `full` 面板枚举 3,680 组。奇诺 20 级选攻速专精 `flurry` 时，第七点已达每秒 2 次上限，正式购买会拒绝第八点。八套分支的这项组合列在记录首行的 `exclusions`，其余 3,672 组按原预算执行。`range` 面板有 480 组。分析器用配对快照逐点核实上限，无法验证的排除项不计为完整覆盖。

一次完整的近距与远距对照需要两次独立的服务器运行。测试会在下一轮覆盖同名 JSONL 和 XML，每次完成后都应保存两个文件。下面以类 Unix 终端为例，`OUT` 指向本版本的独立空目录。

```sh
OUT=build/reports/roster-candidate
mkdir -p "$OUT"
./gradlew exportBalanceSnapshot
cp build/balance/balance-snapshot.json "$OUT/snapshot.json"
SOURCE_ID=$(python -c 'import json,sys; print(json.load(open(sys.argv[1]))["rulesSha256"])' "$OUT/snapshot.json")
for profile in full range; do
  ./gradlew runGameTestServer -PmyriadGameTests -PpairBalanceSnapshot=true -PgameTestFilter=myriad:roster_pressure \
    -PaiSourceId="$SOURCE_ID" -ProsterPressureProfile="$profile" -PgameTestReport="$OUT/$profile.xml" || exit 1
  cp build/reports/roster-pressure.jsonl "$OUT/$profile.jsonl" || exit 1
done
```

## 分析入口

在另一版本保存对应的 `snapshot.json`、`full.jsonl`、`range.jsonl` 和 XML 后，可以用下列命令合并证据。两个版本的整局目录都要来自相同的试验面板。省略可选输入时只运行有材料的部分。单份快照也能生成离线分支对照。

```sh
BASE=build/reports/roster-reference
OUT=build/reports/roster-candidate
python tools/balance/replay/run_ai_matches.py --panel baseline --output "$OUT/ai"
python tools/balance/replay/run_ai_matches.py --panel ladder --seed 847 --output "$OUT/ladder"
python tools/balance/evaluate.py --snapshot "$OUT/snapshot.json" --baseline "$BASE/snapshot.json" \
  --pressure "$OUT/full.jsonl" --pressure-range "$OUT/range.jsonl" \
  --pressure-baseline "$BASE/full.jsonl" --pressure-baseline-range "$BASE/range.jsonl" \
  --ai "$OUT/ai/summaries/*.json" "$OUT/ladder/summaries/*.json" \
  --ai-baseline "$BASE/ai/summaries/*.json" \
  --out build/reports/balance-review
```

打开 `build/reports/balance-review/index.html`。先看证据覆盖范围与版本，再在角色表中切换等级、预算、控制和延迟，选择两个只相差一项的分支，或切到「跨定位六维总览」横向对照六类子原型与全部 20 名角色。快照含 20 名角色，已全部纳入 L3 连招模型，常规面板共 20 × 8 × 3 × 2 × 2 × 2 = 3,840 条轨迹。首轮比较保留角色的默认起手距离。需要比较同距离表现时，额外用 `--distance 2.5` 或 `--distance 7.5` 输出到另一目录。建模缺口、未验证条件和首次致死读数与实际零值分开处理。

按[自选阵容与全角色回归](../../tools/balance/replay/AI_MATCHES.md#按-id-选角与全角色回归)运行 `--panel roster`，可分别核对二十名 AI 的两套构筑、逐席回执和换边表现。该批次的四组对阵无法分离个人强度与队伍构成。原六人的数字面板保留给旧版对照。

`baseline` 的 11 局用于同条件版本比较。`ladder` 的 8 局把简单、普通和困难按相邻档互换，使用相同的新种子和两套非默认阵容。如果旧版没有这一组，额外场次只用于本版的难度分析。用 `--combat-logs` 传入 `balance_damage_support`、`balance_control_supply`、`balance_haste` 的日志与 XML 所在目录，可同时比对受击、护盾和急速。可选 `--human` 与[匿名真人结算说明](../../tools/balance/replay/HUMAN_REFERENCE.md)配合使用。

若更改大脑和角色数值，分别保留原版、只改 AI、两者都改三组对局。第一组和第二组之间看行为，第二组和第三组之间看角色变动后的整体响应。由于 AI 会改变走位、购点和施法，单个技能的数值效应仍需同初态的引擎对照。

### 为 AI 基线单独指定快照

默认用 `--baseline` 核对旧 AI 的整局摘要。若为隔离策略差异，旧 AI 也在新版角色规则上运行，则将 `AI_REF` 指向该次运行保留的目录，传入它自己的配对快照。

```sh
AI_REF=build/reports/previous-ai-current-rules
python tools/balance/evaluate.py --snapshot "$OUT/snapshot.json" --baseline "$BASE/snapshot.json" \
  --ai "$OUT/ai/summaries/*.json" --ai-baseline "$AI_REF/summaries/*.json" \
  --ai-baseline-snapshot "$AI_REF/balance-snapshot.json" --out build/reports/ai-isolation
```

`--ai-baseline-snapshot` 仅用于核对 `--ai-baseline` 的规则摘要。连招、收入和压力试验仍按两版数值快照比较。首页与 `manifest.json` 的 `sections.matches.baselineSnapshotOverride` 会单列 AI 基线快照。规则摘要相同只说明已导出的规则一致，仍需核对批次源码、地图、阵容和种子。仅配对场景、节奏、种子及六席角色、阵营与难度一致的完整局。

如需在指定樱隙地图上跑六席整局或按其配置核算收入，见[使用指定地图](#使用指定地图)。

## 如何解读证据

| 问题 | 对照条件 | 容易误判的信号 |
| --- | --- | --- |
| 难度是否生效 | 同阵容、同侧、同种子，只对调难度 | 强势组合可能让较弱一方也获胜 |
| 地图是否偏向一侧 | 双方连同档位换边，另设只改变塔距的场景 | 两队同时换英雄或种子会混入构筑差异 |
| 某个角色是否过强 | 等级、金钱、压力时点相同，逐分支改变初态 | 站桩靶高命中率和训练复原会放大输出 |
| 某条专精是否占优 | 同角色、同技能、同购点数、同属性的可选项互比 | 与零购相减还包括购点本身的收益 |
| 卡顿是否影响整局 | 分离选角预热、六席控制器合计开销与完整服务器刻，核对[负载档位与采样](../verification/ai-match-v1.md#按服务器负载调节规划) | 末尾 512 刻可能漏掉开局峰值。模拟负载批次只用于调度复验 |

方法上参考了 [Riot 的分层平衡评估](https://www.leagueoflegends.com/en-us/news/dev/dev-balance-framework-update/)与[机器人开发经验](https://www.leagueoflegends.com/en-us/news/dev/dev-leveling-up-bots/)，以及[分层战术决策研究](https://arxiv.org/abs/1812.07887)。本项目的难度、时间窗和对照条件由自己的规则与实验确定，未套用其他游戏的胜率阈值。

### 同预算与千里冰封

在 `4795efc4` 与 `8becfc9c` 上用相同的受压夹具复跑。基线仅借用新的 `RosterPressureChecks` 枚举合法购点，规则仍为 `306706ffe01b`。新版规则为 `c15151119d91`。近距 3,672 对的目标首命累计损血均相同，远距 480 对中 464 对相同，其余 16 对来自奇诺。寒泽收阵的变动只在多目标结算中体现，见[碎冰顺序与反向生成验证](role-stat-growth.md#寒泽的成长与碎冰)。

| 20 级首命损血中位数，两个版本相同 | 零购 2.5 格，8 分支 | 零购 7.5 格，8 分支 | 5,936 金、单项八点 2.5 格，80 组 |
| --- | ---: | ---: | ---: |
| 寒泽 | 1,549.67 | 1,451.63 | 1,724.83 |
| 诡戏双生 | 414.50 | 292.95 | 460.63 |

目标首次阵亡就停止计伤。固定脚本没有衡量双生主动换身、救援和诱骗带来的团队收益。刻衡两条旧中文长说明中的 12 和 18 属于历史文案。两个版本的实际每阶成长均为 16 和 22.5，保留[归档对照提醒](snapshot.md)。

## 可复验的数值案例

下面的历史读数来自界加入前的 16 人版本，当时反锋盾持续 50 刻。当前版本的反锋盾在 40 刻内线性衰减，防御购点、前四波小兵与防御塔规则也有调整。复测时应按当前快照重新生成各阶段样本。

在同一套 16 人样本中，4、12、20 级分别测试每人 8 套合法分支。2.5 格零购共 384 组，12 级追加四阶、20 级追加八阶的 10 个单项专精，近距合计 2,944 组。7.5 格再测 384 组零购，前后合计 6,656 组。近距独立重跑零购 384 组的爆发、首命累计损血和终结判断均一致。全量对照的目标首命损血没有明显变化，改动集中在生存与多目标结算，需再做专项压力验证。

| 机制 | 决策依据 | 可独立运行的 GameTest |
| --- | --- | --- |
| 赤霄反锋 | 旧值让 100 势单凭比例就产生 180% 最大生命的盾。调至 30%，保留固定与成长部分。10 级样本与其他来源叠盾后，实际抵挡 250 仍剩 947.7 | `myriad:chixiao_valor` |
| 寒泽生命与破冰 | 保留一级 740 生命，每级增量从 115 调到 85，20 级零购 2,925 → 2,355。E-A 同批破冰不再让同一受击者重复承受溅射。反转目标生成顺序时，主目标、双层霜目标与圈外目标仍分别受伤 281、190、54.6，Q、W 各只返还 40 刻 | `myriad:hanze_barriers`、`myriad:hanze_shatter` |
| 青萝护心丹阵 | 初次全额，四次续盾各取 60%。20 级五次压力下，单人实际吸收 1,130.5 → 851.9，三人合计 3,588.0 → 2,720.2。同条件单体分支有效盾疗 879.5。四级与十二级也保留了单人救援和群体覆盖的取舍 | `myriad:qingluo_shield_budget` |

合成试验中的单位会受到固定时点外压。首命累计损血包含期间回过的血，可能略高于起始生命。实际吸盾只计算被消耗的部分。局部护盾改动在低压力场景中可能没有任何读数变化，尤其不能把每次刷新量直接相加。

## 敏感性示例与复跑

落霞对静止目标的六秒终结率很高。要判断这是否值得调低伤害，可以先只改变目标的移动、瞄准信息的新鲜度和松弦时机。判断续盾效果时，另改来伤节奏，保留总伤害、物理与魔法的比例和施法次序。以下样本来自同一候选规则快照，`rulesSha256` 为 `1f8539c167e7b92555c2b00b34ec79ade1fb7c775f0cc349a6d126d8b2838cf8`。这是一个固定条件下的比较例，后续版本复跑应使用该版快照。

每种额外条件都覆盖 16 人、4／12／20 级、八套分支、零购，共 384 组。主动阶数按 Q、W、E、R 顺序依次为 1/1/1/1、3/3/4/2、5/5/7/3，被动按等级自动升阶。测试中的玩家实体采用冒险模式，保留蓝耗、冷却、伤害减免和位移，使用固定脚本。施法者从 80% 生命开局，敌方与友方都用同级零购落霞，分别从满血和 65% 生命开局。首个致死事件即停止该组采样，避免训练模式回满后重复累计。控制覆盖取眩晕、禁锢和沉默的并集，局部缓时损失单列。有效吸盾统计每次来伤前后的盾量差，回血观察含自然回复。

| 场景参数 | 受控条件 | 用途 |
| --- | --- | --- |
| `basic` | 2.5 格，只普攻，保留被动和自然恢复，落霞观察到甜区即松弦 | 识别完整脚本里被施法挤掉的普攻。例如伊珂在炮台轮转中没有普通炮击机会 |
| `strafe` | 7.5 格，目标每 20 刻反向横移，施法者瞄向 5 刻前的位置，不做弹道预判 | 与 `range` 的静止靶对比。移动与瞄准滞后共同变化，不能单独归因 |
| `late` | 沿用 `strafe`，仅落霞在观察到甜区后再等 8 刻松弦 | 比较整段射击节奏，其他 15 人作阴性对照 |
| `burst` | 2.5 格，第 8、48、88 刻各打入一次物理和一次魔法伤害。常规组从第 8 刻开始每 20 刻一击，物魔交替 | 两种节奏都向施法者和队友分别施压，每击为同级落霞最大生命的 15%，未计减免。只比较双方都完成观察的受援窗口 |

**射击示例。** 落霞静止近靶仅普攻即有 20/24 组终结。完整轮转在 7.5 格静止靶有 23/24 组终结，横移加滞后后为 0/24，首命累计损血中位从 1,248 降至 327。该横移组 108 次松弦都处于甜区。延后松弦后有 66 次出手，甜区为零，累计损血中位为 229。等待同时影响射速、箭速、命中时点与增伤，不能把两组差值全计为甜区倍率。静止靶和不预判的横移靶分别暴露输出上限和失手风险，尚不足以代表玩家实际命中率。

**续盾示例。** 分析 E-A 阵地分支时，限定同一分支在两种来伤节奏下都存活满 120 刻。云笙 10 组中，均匀压力下受援者全部未掉血，集中压力下为 8 组。两种节奏下受援者末血比例中位均为 85.8%。青萝 12 组对应为 92.2% 和 100%。均匀压力下，云笙与青萝施法者的净耗蓝比例中位分别为 27.8% 与 23.8%。云笙与队友同处界标内的收益很高。将这 10 组与 7.5 格下的相同组合配对，远距摆阵让自己离圈时，施法者损血中位从 0 升至约 117。连续吸收、救急后的末血和站位成本给出的排序不完全相同。这组证据支持保留两者的阵地与急救差异。

**阴性对照。** 除落霞外，`strafe` 和 `late` 的其他 360 组使用相同脚本。首轮有 3 组首命累计损血差超过 0.01，涉及寒泽、伊珂、焚诀。随运行记录规则摘要后复验，有 8 组越过相同的观察线，终结与否都没有改变。以下列出复验中的逐组差值，正数表示 `late` 损血更多。三个字母依次代表被动、主要和终极分支。

| 角色 | 等级和分支 | 首命损血差 |
| --- | --- | ---: |
| 赤霄 | 4 级 AAA、4 级 ABA、12 级 AAA | +25.24、−25.24、+147.94 |
| 焚诀 | 4 级 ABB、12 级 ABB | −13.40、+23.44 |
| 天刑 | 20 级 AAB | +1.00 |
| 伊珂 | 20 级 ABB | −150.55 |
| 夜影 | 20 级 BAA | −5.00 |

**重复性。** 基线与候选共 8,192 条正式记录的规则摘要均与各自的快照一致。与首轮同条件记录逐条对照，7,424 条非横移样本的 30 刻和 120 刻累计损血均一致。两组横移分别有 5/384 和 6/384 条首命损血差超过 0.01。全部 8,192 条的终结与否一致。落霞射击、云笙与青萝受援的上述结论均复现。首轮只核对了开场面板与购点相容性。横移中的个别命中与控制时点仍有波动，不能归因于松弦策略。

复用上面的 `OUT`、同版快照、`full.jsonl` 和 `range.jsonl`。同一批次如设置了 `-PaiSourceId`，所有候选运行应传相同的标识。基线若可用，可在分析命令追加 `--baseline`、`--baseline-range`、`--baseline-snapshot`，分别传入基线近距、远距和快照文件。

```sh
for profile in strafe late basic burst; do
  ./gradlew runGameTestServer -PmyriadGameTests -PpairBalanceSnapshot=true -PgameTestFilter=myriad:roster_pressure \
    -PaiSourceId="$SOURCE_ID" -ProsterPressureProfile="$profile" -PgameTestReport="$OUT/$profile.xml" || exit 1
  cp build/reports/roster-pressure.jsonl "$OUT/$profile.jsonl" || exit 1
done
python tools/balance/replay/roster_pressure.py "$OUT/full.jsonl" \
  --snapshot "$OUT/snapshot.json" --range "$OUT/range.jsonl" \
  --strafe "$OUT/strafe.jsonl" --late "$OUT/late.jsonl" \
  --basic "$OUT/basic.jsonl" --burst "$OUT/burst.jsonl" --output "$OUT/analysis"
```

先核对各 XML 的实际用例数与结果，再看 `summary.json` 中的缺失、重复与异常行。近距逐案数据见 `trials.csv`，其余候选条件见 `conditions.csv`。在 `pairs.csv` 中选 `fullWindows`、`equalPressure` 和 `equalTarget` 可复核同目标、同来伤总量的完整窗口。另用 `samePressureTiming` 区分来伤节奏。对照 `actions.csv` 与输入轨迹时，应区分收到起手回执、记录到损血和消耗了专精收益。某组没有触发某项机制，不能据此把它的实际强度记成零。

如果已有六名真人完整结算，可按[真人结算对照说明](../../tools/balance/replay/HUMAN_REFERENCE.md)填写匿名 CSV，并将 `--human` 加入综合评估。实图与合成场景分列，不能据此反推玩家反应时延。

## 使用指定地图

只使用本次由提供者明确指定、允许分析的地图。未指定时，六席 AI 整局使用合成场地，经济复演使用规则快照内的地图。两项工具各自接收输入，不搜索其他存档。

| 目的 | 参数 | 读取范围 |
| --- | --- | --- |
| 在实际地形上跑六席 AI | `run_ai_matches.py --world` | 世界根目录内的 3v3 配置及指定范围的主世界地形 |
| 按点位和节奏复算收入 | `evaluate.py --arena-3v3` 或 `economy_audit.py --arena-3v3` | 直接放置配置文件的 `myriad_arenas/3v3` 子目录，不读世界区块 |

### 地形与节奏分别核对

[樱隙缩小版](../../maps/cherry-rift-frontline/3v3-scaled/README.md)与[三成平地版](../../maps/cherry-rift-frontline/3v3-flat/README.md)都设一条中路，每侧两座塔，使用第 1、3 档属性。每侧 4 个小野点、2 个中野点，另有 1 个固定裂隙蟹点。两张图均未启用灵脉。下表列出各自分发配置，地图作者可以单独改变节奏。

| 对照项 | 缩小版 | 三成平地版 |
| --- | ---: | ---: |
| 11 点兵线的水平折线长度 | 262.4 格 | 287.8 格 |
| 同侧前后塔中心距 | 45 格 | 35 格 |
| 分发配置声明 | `cherry_v3` | `cherry_v4` |
| 首波 / 波次间隔 | 35 / 40 秒 | 25 / 30 秒 |
| 小野、中野、蟹首刷 | 20、40、240 秒 | 20、35、180 秒 |
| 小野、中野、蟹击杀后重生 | 75、100、240 秒 | 60、85、180 秒 |
| 兵线 / 野区经验倍率 | 360% / 320% | 260% / 105% |
| 队友补刀时，附近英雄获得的经验 / 金币份额 | 80% / 25% | 75% / 25% |

[服务器开战时](../../src/main/java/com/myriad/game/arena/MatchArena.java)读取地图声明，明确指定的 V3 不会自动升级为 V4。缺少节奏文件或 `profile` 时，[当前版本](../../src/main/java/com/myriad/game/arena/MatchTempo.java)新开的 3v3 局默认使用 V4。恢复对局时沿用检查点规则。核对实际日志中的 `[cherry-tempo] profile` 与结算摘要的 `tempo`，有冲突时单列排查，不按文件夹名称配对。

### 在隔离副本里跑 AI 整局

将 `WORLD` 替换为明确提供的世界目录。输出目录放在原图外，使用空目录或新路径。`--world` 与合成场地参数 `--scenario` 互斥。导入器要求六份配置齐全，且显式提供 `cherry_v3` 或 `cherry_v4`。离线环境需有 `uv` 和可供其使用的 `nbtlib==2.0.4`。

```sh
WORLD=inputs/cherry-world
BATCH=build/reports/ai-cherry
python tools/balance/replay/run_ai_matches.py --world "$WORLD" --panel single --output "$BATCH" --dry-run
python tools/balance/replay/run_ai_matches.py --world "$WORLD" --panel single --output "$BATCH"
```

预检只输出地图摘要、节奏、区块数和计划。正式运行时，[导入器](../../tools/arena-check/prepare_ai_map.py)从小地图边界向外多取一圈区块，仅保留地形方块和群系，不加载原图 `level.dat`，不导入玩家、实体、容器内容、命令、计划刻、数据包或旧对局。每局使用独立的 `run-fabric-gametest/map-<编号>`。Gradle 接收副本编号，不接收原图路径。

在批次 `manifest.json` 核对 `mapSha256`、`scenarioId`、`tempo` 和各局执行状态。场景标识采用 `imported-3v3-` 加地图摘要前 16 位。只有通过日志、XML、阵容与快照核对的场次才进入 `summaries/`。同批输入变化时保留已完成记录，另建批次复测。检查固定阵容换边可将 `single` 改为 `smoke`，详见[整局实验说明](../../tools/balance/replay/AI_MATCHES.md)。

### 按地图配置复算 3v3 收入

复用上面的 `WORLD`、`BATCH` 和基线目录 `BASE`。下例同时读取已完成的 AI 场次，只有经济输入时可改用独立快照并省略 `--ai`。已有对局与本次配置须分别核实来源。

```sh
python tools/balance/evaluate.py --snapshot "$BATCH/balance-snapshot.json" --baseline "$BASE/snapshot.json" \
  --arena-3v3 "$WORLD/myriad_arenas/3v3" --ai "$BATCH/summaries/*.json" \
  --out build/reports/balance-map-review
```

经济工具读取 `myriad_lane_layout.json`、`myriad_monster_spawns.json`、`myriad_match_tempo.json`、`myriad_vein_spawns.json`、`myriad_brush_zones.json` 和 `myriad_minimap.json`。使用普通文件，报告目录放在原图外。支持符合樱隙脚本布局的 V3 与 V4，缺少节奏声明时按新局默认值处理。查看分析目录 `manifest.json` 中的 `sections.economy.tempo` 与 `sections.economy.arena3v3`，核对节奏、倍率来源和各配置文件摘要。配置文件摘要、整图摘要和规则摘要分别计算，不可互换。

两版 **L2 的 3v3 收入脚本**共用这套配置。游走路线按营地坐标估算。清兵沿用出兵后 15 秒结算的固定假设，清营、破塔和补给时点由脚本给定。核对 `economy/economics.md` 中各场景实际结算的小野、中野和首领次数，再看 `economy/economics.json` 的逐席金币、经验、补给支出与购点时刻。举例来说，缩小版均势脚本的游走窗口只结算小野，不能代表控蟹或连刷中野的收益。实际兵线行进、地形绕行和战斗时间需另看整局轨迹。

### 先用二维模型筛选战场设计

[战场推演](../../tools/balance/arena_sim/README.md)用抽象能力和二维路网比较地图、波次、经济与分工，可在启动服务端前验证假设。离线过程只写实验输出目录。参考[复验和局限](../research/arena-simulation.md)分开解释模型与实图的区域时间、交战、争夺和漏线。

### 分开记录对局与推演

`--arena-3v3` 不改写规则快照，也不改变 5v5 收入、L3 连招、引擎压力记录或任何已完成的整局。AI 版本对照要保持地图、节奏、阵容、难度、辅助倍率和种子一致。地形与节奏一起改变时，不能把收益差单独归因于其中一项。

六席自动局、真人与 AI 混编体验、六人纯真人结算分开统计。只有记录者明确提供的六人纯真人水晶结算可按[匿名 CSV 说明](../../tools/balance/replay/HUMAN_REFERENCE.md)另传 `--human`。记录者核对批次清单的完整 `mapSha256`、节奏和规则版本后，才可用 `imported` 与对应的 `scenarioId` 配对。只有同名地图时用 `real` 单独描述。单局摘要中的场景标识只含地图摘要前缀，不能代替完整核对。

比较时还要核对构建来源、阵容和局长分组。缺少同条件真人样本时只报告 AI 观察结果，不能据此推断真人水平或操作体验。
