# 全阵容与对局模式验证

樱隙前线 3v3 是万象的角色平衡基准。5v5 使用相同的角色、技能、购点与购物规则，另外锁定三路地图的供给版本。1v1 和 2v2 使用所选单线地图，按规则可用性验证。

## 当前全阵容复算

先用 [平衡快照](snapshot.md) 锁定版本。当前入口读取格式版本 3 的快照、[角色模型登记表](../../tools/balance/calibration/replay_registry.py)和[连招场景](../../tools/balance/scenarios/combos/)。在仓库根目录用 JDK 25 和 Python 3.10 或更高版本运行。导出前把要保留的基线快照另存到独立目录。

```sh
./gradlew exportBalanceSnapshot
python tools/balance/evaluate.py --snapshot build/balance/balance-snapshot.json --out build/balance/evaluation
```

打开 `build/balance/evaluation/index.html`，先读 `manifest.json` 的版本、工具摘要与分项状态。统一入口同时生成阵容和经济报告，需要加入引擎受压与整局样本时参见[联合分析命令](ai-and-roster-evaluation.md#分析入口)。入口只读已有材料，不会启动游戏。另有[公共战斗规则](combat-rules.md)的三组日志和 XML 时，用 `--combat-logs` 指向所在目录。三项过滤器为 `balance_haste`、`balance_damage_support` 和 `balance_control_supply`。没有提供的记录保留为空，输入异常会单列。整包交付保留相对目录。

加上 `--baseline "$BASELINE_SNAPSHOT"` 比较两个版本，参数指向快照 JSON 文件。默认沿用每个角色自己的起始距离。跨角色比较近身与远距时，可分别用 `--distance 2.5`、`--distance 7.5` 复算到两个目录。核对 `snapshot`、`baseline` 和 `scenarioSha256`，避免把不同规则、不同距离或不同动作模型的结果混在一起。

当前 20 名角色各有 8 个候选技能和 8 套互斥分支。L3 连招复算已覆盖全部 20 名角色（含界、奇诺、殷蛰、诡戏双生）的 160 套终局分支，按[阶段定义](../../tools/balance/scenarios/combos/roster-114-stages.json)跑 4、12、20 级，分别取零购买和预算购点、独自出手和队友先控、默认反应和零额外延迟，共 3,840 案。分支码三位依次表示被动、主要技能 E、终极技能 R，Q、W 保留。预算分别为 500、3,600、4,885 金，先买主攻属性再买防御，按快照逐档报价，保留余额，未选专精。实际对局能否在相应等级攒到这些钱要另查经济记录。

统一报告中的 `roster/` 包含下列文件。只复算阵容时也可直接运行 `python tools/balance/calibration/evaluate_roster.py --snapshot build/balance/balance-snapshot.json --out build/balance/roster`。

| 产物 | 适合复核的问题 |
| --- | --- |
| `roster.html` | 在支持 `DecompressionStream` 的现代浏览器离线打开。可在「角色分支矩阵」与「跨定位六维总览」间切换；矩阵支持当前值、较基线、同定位差与全阵容差四种口径，总览支持按原始中位数、参考脆皮预算点/生存倍率及全阵容百分位横向比较 6 类子原型与全部 20 名角色。点选矩阵读数或用方向键切换，可只替换一个技能分支，查看技能阶数、事件、成长曲线和覆盖缺口。保存视图会连同完整数据和筛选条件一起打包。 |
| `roster.json` | 读单案初态、命中时刻、资源、缺口和同输入差额。看 `levelStats` 可核对逐级固有属性。 |
| `roster.csv` | 每案一行，可按条件分组或与其他表格核对。事件明细保留在 JSON 中。 |
| `roster.md` | 速览各角色终局分支极值、三阶段预算变化和提醒。 |

1.5 秒伤害、6 秒均伤、净行动损失、有效支援和位移分别核对。首次致死在 JSON 中为空时先确认目标是否存活。已复算且目标存活的案例在当前值中显示“未致死”，不纳入致死时刻的中位数或时间差。真实的 0 按原值保留，缺值与不可比项在页面显示为斜线格。较基线的差额等于当前值减基线值。同定位差以其他同定位角色、同分支码、同场景的中位数为参照。技能条件与站位仍可能不同，单项偏差只提示复核。

## 引擎、经济与整局对照

- **L4 受压试验**按[合成场地复算步骤](ai-and-roster-evaluation.md)运行 `myriad:roster_pressure`，加 `-PpairBalanceSnapshot=true` [绑定运行规则](snapshot.md#运行规则配对)。分别保存当前与基线的近距、远距 JSONL、XML 和对应快照。近距 `full` 包含零购买和单项专精，`core` 只取近距零购买，`range` 为远距零购买。分支数字的低三位依次对应被动、E、R，例如编号 1 对应 `BAA`。以真实生命变化和实际吸收为准，区分首次致死截断与完整窗口。
- **六席 AI 整局**按[整局实验说明](../../tools/balance/replay/AI_MATCHES.md)在合成战场或[明确指定的隔离地图](ai-and-roster-evaluation.md#使用指定地图)上复跑，分别比较同档、对调档位、换边与换阵容。输入延迟场景与简单、普通、困难的含义不同。AI 可操作全部 20 名角色。`--panel roster` 按两套构筑和双方换边分 16 局检查，另可用 `--heroes` 指定单局六人。旧数字面板只覆盖原六名角色，结果按实际参赛名单解读。
- **地图供给**按快照记录的地图、节奏和模式配对。三成平地版分发配置采用 `CHERRY_V4`，缩小版和双桥与八草版采用 `CHERRY_V3`。实际以开战时锁定的版本为准。补刀、附近分成、营地、工资和复活下限分开核对，时点参见[地图节奏决议](../adr/0008-map-match-tempo.md)。

### 购点、专精与收入

兵线与营地先取基础经验，再按地图节奏和追赶规则结算。每只小兵死亡时，服务端和离线模拟先按本次发放前的队伍收入计算每个人的追赶奖励，再发放补刀与附近份额。同一刻若有第二只小兵死亡，按更新后的收入重新计算。5v5 离线复算读取对应快照中的队友补刀共享金币开关。近战兵基础经验为 19，远程兵和法师兵为 25，攻城兵为 53。野怪基础经验见 [MonsterType](../../src/main/java/com/myriad/game/arena/MonsterType.java)，例如樱隙霜兔为 60、翡翠兽为 109、裂隙蟹为 189。

统一报告的 `economy/economics.md` 给出报价与达成人数，`economy/economics.json` 保留逐席轨迹和收入来源。也可单独运行 `python tools/balance/replay/economy_audit.py --snapshot build/balance/balance-snapshot.json --out build/balance/economy-audit`，可选 `--baseline` 传基线快照文件。按[指定地图的点位与节奏](ai-and-roster-evaluation.md#按地图配置复算-3v3-收入)复算时，两个入口都支持 `--arena-3v3`。

- L1 将每个角色在 4、12、20 级单项投入 4 或 8 点，比较 10 项专精的对应面板。穿透以同级零购落霞为参照，追击只计一次生效，祝福按队友名义额外盾疗估算。低级高投入只作压力输入。实际轮转和吸收量另查引擎数据。
- L2 在 3v3 运行均势、受压防守、反打和单边四条 20 分钟脚本，5v5 运行四条 28 分钟脚本并增加两组控脉对照。按实际报价检查集中投入一项、两项四阶和移速购点，分别观察无其他支出与预留全部脚本补给的可达时刻。分散购点另计。未达成的席位不计入时刻中位数，需同时看达成人数。
- 取数来自 `CHERRY_V4` 或 `CHERRY_V3` 与 `RIFT_V1` 的规则快照。路线、清营用时和破塔事件是固定假设，不能由此断定真实击杀率、实图移动耗时或对局时长。

## 5v5 与少人开局

新开局的三路地图使用 `RIFT_V1`。规则快照的 `modeProfiles.rift_5v5` 登记兵线、营地、金钱猪、塔赏、工资及属性灵脉。属性灵脉提供 5% 对应属性、每脉每 5 秒向在线队员各发 1 金和 1 经验。检查点保存开战时的供给版本。缺少版本的早期检查点按旧标准供给解读。

5v5 的独立经济报告比较单人对线、打野／游走、双人路／支援及顺逆风。0／1.5／3 条属性灵脉用作控脉敏感度，地图点位、路径和对局结果依据随报告提供。22–28 分钟完局及 22–26 分钟发育目标用于观察。合成服务端的结算证据和 L2 逐笔复演随配对发行保存。

少人局走队列、15 秒提议、选角、准备、开战和重开的实际服务端路径。少人专项记录每局人数和锁定席位、500 初始金、买入时的报价、Lv20 上限、零助攻单杀、离线席位的分母及回归后的状态。强度参考取樱隙六人对局，少人局采用规则可用性豁免。

## 真人验收记录

六人纯真人平衡样本从正式开战打到水晶被毁，归档配对制品、地图配置、双方角色、分支与购点、重要团战、兵线与营地归属、等级和完局时间。含 AI 的真人体验另记难度、数值辅助、是否看得懂和能否反制，按[实战验收清单](../verification/ai-match-v1.md)复核。自动场景、真人混编和六人纯真人三类结论分开记录。

用 `python tools/balance/replay/human_reference.py --template build/balance/human.csv` 新建匿名模板，填入经记录者确认的六人纯真人 3v3 水晶结算，每席一行。`gold` 为累计获得的金币。不要写玩家昵称、账号或 UUID。在统一入口追加 `--human build/balance/human.csv`，需要 AI 参照再传 `--ai`。只有同条件下的有效记录能进入配对，查看匹配数和排除原因。空模板不能作为真人样本。

## 历史样本 · #114 的 15 人与樱隙 V3

[#114](https://github.com/xOyMoveO/MYRIAD/issues/114) 的四批样本汇齐 15 名角色、120 个唯一候选技能及 120 套合法终局分支。该版早于岑渡加入和后续角色重做。零预置固定正向起手、默认姿态与各角色的冻结配点。每套在独自交锋和队友先控、常规延迟和零额外延迟下重跑。每个角色分别记录 1.5 秒伤害、6 秒均伤、净行动损失、实际有效盾疗的最小值、最大值、对应分支和动作轨迹。分阶段场景另测 Lv4、Lv12、Lv20 交锋，队友先控与独自出手分别取数。强制等级及预算是场景条件，真实购买时点见经济账本。

本地 Fabric 服务端用实际战场实体取样。先以同预算的 Q／普攻复跑全员清线，再用合法的分支、技能轮转、力量或智慧购点及有／无己方兵线进一步观察主清线位。清营与推塔同时记录角色、目标、发生条件及逐项生效的结算。地图表用配对快照列出各类型生效值、队伍奖励和选择理由。外塔、高地塔与水晶对应樱隙前线配置，中塔是三档建筑合成对照。

冻结账本的 14 案按 V2 与 V3 配对重跑。四条全程脚本再用记录的营地坐标、实际合成清营用时、首刷重生和路线时间重新取样。回城、清营、补刀、击杀、助攻、塔赏、补给与购点分别记录。本次历史样本的樱隙前线配置使用 V3，兵线原经验份额乘 3.6，野区原基础经验乘 3.2，金币与工资沿用 V2。主动收入占比仍待实图观测及后续选值。对线空间、回城选择、兵线控制和对局策略由真人补充。

### 复现历史数据

请检出与归档匹配的场景、脚本和源码，使用 JDK 25。`replay-roster-114.py` 会主动拒绝非该批 15 人的名录。将环境变量指向各次归档目录。阵容基线目录保存 #105 发行，`CHERRY_V2_RELEASE` 指向此前的联合正式发行，冻结战场目录保存 #109 联合发行和同版战场报告。

```sh
bash ./gradlew build
python tools/fabric/prepare-ci-release.py
python tools/fabric/run-ci-gametests.py balance_roster_114_lane balance_roster_114_camps \
  balance_roster_114_towers mode_supply_rift mode_supply_cherry balance_small_modes
python tools/balance/replay/replay-roster-114.py --baseline "$ROSTER_BASELINE" \
  --release build/ci-release --output build/balance/roster-114
python tools/balance/replay/replay-battlefield-114.py --baseline "$CHERRY_V2_RELEASE" \
  --release build/ci-release --engine build/reports/fabric-ci --output build/balance/battlefield
python tools/balance/replay/replay-cherry-114.py --release build/ci-release \
  --previous-release "$CHERRY_V2_RELEASE" \
  --frozen-battlefield-release "$BATTLEFIELD_BASELINE/paired" \
  --frozen-battlefield "$BATTLEFIELD_BASELINE/battlefield-report.json" \
  --lane-engine build/reports/fabric-ci/balance_roster_114_lane --output build/balance/cherry
python tools/balance/replay/replay-mode-economy.py --mode 5v5 --baseline "$CHERRY_V2_RELEASE" \
  --candidate build/ci-release --output build/balance/rift
```

报告里的 L1 静态、L2 经济、L3 连招、L4 引擎和真人来源分别给出适用条件。已测的引擎专项同时保留匹配记录、stdout 及用例 XML。一级确定差异、二级参考偏离、三级试测与覆盖缺口都可随人工数值保存、构建、试玩、合并和发布。

当时的六人实图观察参考为 16–20 分钟完局，18 和 20 分钟记录各席成长，观察 Lv18–20、12–16 点购点、60%–70% 主动收入占比及 42–45 秒终局复活时间。后续地图节奏有独立版本，复核时需重新确认适用条件。
