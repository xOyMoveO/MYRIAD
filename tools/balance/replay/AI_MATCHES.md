# 双图 AI 整局实验

本工具比较同一场地里的 AI 决策、发育和推进。默认使用合成场地，也可以显式导入获授权的樱隙或云铸峡地形。只接收六个 AI 席位自然打到水晶摧毁的 3v3 摘要。真人混编、实图体验及正式角色平衡分别按[实战验收](../../../docs/verification/ai-match-v1.md)和[全阵容与模式验证](../../../docs/balance/roster-modes.md)记录。

## 从一局开始

在仓库根目录使用 JDK 25 和 Python 3.10 或更高版本。运行器使用离线 Gradle，需已有构建依赖。每个场次使用独立 GameTest JVM 和报告文件。避免同一检出同时运行其他 GameTest。

```sh
python tools/balance/replay/run_ai_matches.py --panel single --seed 371 \
  --blue normal --red hard --lineup 012345 --scenario mirrored-mid-v1 \
  --output build/balance/ai-trial
python -m unittest tools.balance.replay.test_ai_matches
```

`--blue` 指守护，`--red` 指毁灭，可选 `easy`、`normal`、`hard`。角色数字依次为 0 赤霄、1 寒泽、2 青萝、3 焚诀、4 落霞、5 天刑。`--lineup` 要求每位角色恰好一次，前三位守护，后三位毁灭。`--swap` 交换两组三人并保留各队内顺序，难度仍跟阵营。如果要连同难度一起换边，需同时交换 blue 和 red。

### 按 ID 选角与全角色回归

`--panel single --heroes` 接受六个用英文逗号分隔的[角色 ID](../../../docs/协作开发与内部命名.md)。每个 ID 只能出现一次，前三人守护，后三人毁灭。它与数字参数 `--lineup` 互斥。GameTest 会核对所选角色是否在实际 AI 池中。以下命令让铆钉、伊珂、云笙换到毁灭侧，保留原先指定的 A、B、A 构筑。

```sh
python tools/balance/replay/run_ai_matches.py --panel single --seed 371 \
  --heroes rivet,yike,yunsheng,cendu,xuanchen,qingluo --builds ABABAB --swap \
  --blue normal --red hard --output build/balance/ai-custom
python tools/balance/replay/run_ai_matches.py --panel roster --seed 371 --tier normal \
  --world "$MYRIAD_WORLD" --output build/balance/ai-roster --dry-run
```

`roster` 为四组双边对照。每侧配前排、远程输出和一名辅助或刺客。默认每组在全 A、全 B 下各打两局，第二局交换阵营，所有角色都在两边使用两套构筑。加 `--builds` 可只跑一个指定组合，共 8 局。用 `--tier` 切换双方共同难度。该批次用于检查可玩性，双方同时切换构筑，无法单独识别某个构筑的强弱。

| 换边前的守护 | 换边前的毁灭 |
| --- | --- |
| 铆钉、伊珂、云笙 | 岑渡、墨尘、青萝 |
| 凌渊、寒泽、夜影 | 素岚、伊珂、朔 |
| 殷蛰、奇诺、界 | 刻衡、落霞、胡作与胡为 |
| 赤霄、奇诺、天刑 | 焚诀、落霞、朔 |

`ai-matches.md` 为按 ID 选角的完局列出逐局拆晶时间、AI 开销和每席的普攻、Q/W/E/R 接受及拒绝次数、发育、主要指令、撤退与卡住比例。分槽读数是操作回执，无法证明命中或时机正确。遇到零次时还应从原始摘要的 `skillsLearned` 核对是否解锁，并对照对局时长、技能触发条件与时间线。全部指令持续刻数见 `ai-matches.json` 的 `candidate.matches[].seats[].directiveTicks`。

### 固定种子比较一名英雄的两套构筑

`--panel single`、`--panel roster` 和 `--panel budget` 支持 `--builds`。数字阵容的六个大写 A 或 B 始终对应英雄 012345，按 ID 选角时则对应换边前的输入顺序。A、B 分别选 [AiProgressionManager.buildFor](../../../src/main/java/com/myriad/game/ai/tactics/AiProgressionManager.java) 的第一、第二套，涵盖技能分支、升级与购点计划。单局默认按种子选择。以下两场仅将青萝从第一套换到第二套。

```sh
python tools/balance/replay/run_ai_matches.py --panel single --seed 371 --builds ABABBB --output build/balance/ai-q-a
python tools/balance/replay/run_ai_matches.py --panel single --seed 371 --builds ABBBBB --output build/balance/ai-q-b
python tools/balance/replay/ai_matches.py --inputs 'build/balance/ai-q-a/summaries/*.json' \
  'build/balance/ai-q-b/summaries/*.json' --output build/balance/ai-q-comparison
```

运行器传入 `-PaiBuilds`，核对 JVM 的 `[ai-full-builds]` 标记和六席实际 `buildName`。指定构筑时，批次清单与 `summaries/` 中的分析副本带 `forcedBuilds`。多构筑批次在清单的 `cases[].builds` 分局标记。按 ID 选角时，分析副本的 `buildOptions` 取自 JVM 输出的六组三元组，每组依次是角色 ID、A 套名、B 套名。以上实验均在 `runs/<场次>/runtime-summary.json` 保留原始字节。两个摘要的 SHA-256 分别见清单的 `sha256`、`runtimeSha256`。不要把同一局的两份摘要同时送入分析器。

分析器会把构筑码按角色归一，便于配对换边局。旧六人组合沿用 012345 顺序，其他组合按角色 ID 升序排列。比较单个英雄时，可在 `buildContrasts[].heroOrder` 核对顺序。

同一批分析输入中有显式选择的对局时，查看 `buildContrasts`。每组固定源码标识、规则摘要、场景、节奏、种子、席位、英雄、阵营、难度与另外五人的实际构筑。当前英雄的 B 套均值减 A 套均值，星号标出改变的英雄。换边后另成一组。可与实际构筑名称可识别的默认局配对。固定控制器种子无法消除独立世界随机性。两套构筑可能同时改动多项，差值不能单独归因于其中一个技能。

换边、档位互换和常规版本差值分别按相同的显式选择记录配对，未指定的历史局仍按原有条件比较。整体描述统计包含所有已纳入构筑。只想观察一套构筑时分别指定对应的摘要目录。团队配合工具核对清单与摘要的显式选择，再按六席实际构筑和选择方式严格配对。即使实际构筑相同，也不会把显式指定局和默认局混在同一对内。

### 批次

`--output` 指向新目录或空目录。`--dry-run` 只将计划写到标准输出。`--timeout` 为每个 JVM 的墙钟秒数，默认 600 秒。AI 座席的反应种子受控，世界、实体及并发调度仍有随机性。

| `--panel` | 默认场次 | 对照条件 |
| --- | ---: | --- |
| `single` | 1 | 自定义档位、排列、换边和 `--seed`，省略时为双普通、012345、原边、371 |
| [`budget`](#调度预算对照) | 3 | 沿用 `single` 的参数，固定双方条件，只切换模拟的服务端负载输入。可用 `--budget-profile` 单独复跑一项 |
| `roster` | 16 | 四组阵容 × 原边和换边 × 全 A 和全 B，默认双方普通、种子 371，支持 `--seed`、`--builds` 和 `--tier` |
| `smoke`（默认） | 2 | 012345、种子 371、双方普通，原边与换边各一场 |
| `baseline` | 11 | 三种排列各做一次简单对困难和困难对简单。012345 另加三档同档对局、换边双普通、换边困难对简单 |
| `swaps` | 6 | 双方普通。以 012345 为参照，每次只交换一对同位置的角色，312045、042315、015342 分别原边与换边。共同种子默认 371，可用 `--seed` 覆盖 |
| `ladder` | 8 | 固定 024315、015324 及共同种子 847，每套阵容将简单与普通、普通与困难分别双向互换。可用 `--seed` 覆盖共同种子 |
| `full` | 54 | 三种排列 × 原边和换边 × 守护三档 × 毁灭三档。可用 `--seeds` 指定所有排列共用的一组种子，每种子 54 局 |

`baseline` 和 `full` 的三种排列及默认种子为 `012345 / 371`、`024315 / 517`、`015324 / 953`。默认配置的种子与阵容相互关联。比较阵容效应时，优先对所有阵容重复使用同一组种子。

用 `swaps` 与 `smoke` 或 `baseline` 中同种子的双普通原边和换边两局对照。三组依次交换赤霄与焚诀、寒泽与落霞、青萝与天刑。每组都同步改变两队构成，结果可提示阵容克制或协同效应，不能单独归因于某名角色的强度。

```sh
python tools/balance/replay/run_ai_matches.py --panel swaps --seed 371 --output build/balance/ai-swaps
python tools/balance/replay/run_ai_matches.py --panel ladder --seed 847 --output build/balance/ai-ladder
python tools/balance/replay/run_ai_matches.py --panel full --seeds 371 517 953 \
  --output build/balance/ai-matrix --dry-run
python tools/balance/replay/run_ai_matches.py --panel baseline \
  --scenario close-mid-v1 --output build/balance/ai-close
```

### 合成场地与版本

- `mirrored-mid-v1` 为默认场地。以中线为参照，双方外塔间距 56 格，内塔间距 98 格。两侧布置对称营地，另设裂隙蟹点。
- `close-mid-v1` 使用相同营地和裂隙蟹点，保留合成夹具的近距离塔位。
- `fixture-v1` 保留合成夹具的原塔位和营地。三种场景均为 `CHERRY_V4`，均不读取原始实图。
- `sourceId` 默认取源码指纹，亦可用 `--source-id` 传入短标识。无论是否指定，批次清单均记录构建配置、主代码与测试 Java、主数据、测试资源和快照导出工具的内容指纹。计算时跳过系统写入的 `.DS_Store`，仍计入未提交和新增的源文件。旧版指纹不回写。该指纹用于发现批内变化。正式发行的规则版本应另存[配对快照](../../../docs/balance/snapshot.md)和构建来源。

### 使用指定地图

仅在已获授权时把 `MYRIAD_WORLD` 设为存档根目录。该目录下应有 `myriad_arenas/3v3` 及主世界地形。输出目录放在存档外。`--world` 与合成场地选项 `--scenario` 互斥，可配合全部批次。导入器使用 `uv run --offline`，需本机已有 `nbtlib==2.0.4` 及依赖。先核对预检输出的场景、节奏和区块数，预检不建世界、不启动 Gradle。

```sh
python tools/balance/replay/run_ai_matches.py --world "$MYRIAD_WORLD" --panel single \
  --output build/balance/ai-map --dry-run
python tools/balance/replay/run_ai_matches.py --world "$MYRIAD_WORLD" --panel single \
  --output build/balance/ai-map
```

- [导入器](../../arena-check/prepare_ai_map.py)只读 3v3 的路线、迷你地图、节奏、草丛、灵脉与野怪六份 JSON，以及迷你地图范围向外多一圈区块的主世界地形。支持双方各两塔、单中路且明确配置 `cherry_v3` 或 `cherry_v4` 的樱隙布局，以及 `cloudforge_v1` 的[云铸峡](../../../maps/cloudforge/README.md)。云铸峡用单图包新解压的主世界，正式导入会核对六配置及闭闸地形指纹。仅保留区块方块与群系数据及必要的版本和坐标字段，不加载 `level.dat`，不复制玩家、实体、容器内容、计划刻或对局存档。
- 每局使用全新的 `run-fabric-gametest/map-<runId>` 实例，原存档路径不交给 Gradle。实例只启动一次，`arena-map.json` 保存配置和地形文件摘要及采样点。GameTest 按服务器实际载入的泉水、水晶、塔、路线和营地下方的方块核验地形。核对日志中的 `[ai-map]` 和场次 `runId`，排查地图或实例错配。
- `scenarioId` 为 `imported-3v3-` 加地图 SHA-256 的前 16 位。完整摘要由规范化的六份配置和保留地形共同决定，见批次 `manifest.json` 与报告。节奏按游戏开战后的实测值记录，避免在结算阶段读到默认值。跨批次复核还需核对两边的完整地图摘要。导入与合成场景、不同地图或不同节奏不能配对。
- 配对导出时，Gradle 从隔离副本读取六份配置，逐份核对[双桥版](../../../maps/cherry-rift-frontline/3v3-frontline/README.md)。全部一致时自动选用 `3v3-frontline`，启动前复核快照为 `CHERRY_V3` 且含六片完整草区。相同规则下的不同地形仍用 `mapSha256` 区分。若传入的 `-PbalanceMap` 与双桥版配置冲突，先撤掉该覆盖再运行。其他实图沿用原有的 `3v3-flat` 参考快照，开战节奏与设施归属按该局实际地图记录核对。手动导出双桥版时传入 `-PbalanceMap=3v3-frontline`。
- 实图侧重看高地塔和水晶受掩护时是否可见、能否触及，检查桥头绕行与近战接近。导入局不能验证正式客户端呈现、联机延迟或真人在场的配合感受。

### 脚本真人席位

混队是单独的 GameTest 路径。准备新地图实例后，使用返回的 `runId` 和 `scenarioId`。使用 `-PaiMixedSeats=1` 或 `2` 只替换守护方最后一席或两席，保持默认阵营顺序。这个参数只供独立的 `ai_full_match` 使用。

```sh
uv run --offline tools/arena-check/prepare_ai_map.py --world "$MYRIAD_WORLD" > build/mixed-map.json
run=$(python -c 'import json; print(json.load(open("build/mixed-map.json"))["runId"])')
scene=$(python -c 'import json; print(json.load(open("build/mixed-map.json"))["scenarioId"])')
bash ./gradlew --offline --no-watch-fs runGameTestServer -PmyriadGameTests \
  -PgameTestFilter=myriad:ai_full_match -PgameTestReport="$PWD/build/mixed.xml" \
  -PaiMapRun="$run" -PaiScenario="$scene" -PaiBlue=normal -PaiRed=hard -PaiMixedSeats=1
```

脚本席位以 `HUMAN` 身份完成选角，通过正式地图发送集合或危险信号，无战斗操作。日志 `[macro-mixed]` 按信号序号去重。`signals` 为服务端接受的标记，`replied` 包括拒绝或知悉，`followed` 为进入地图信号行动的标记，`arrived` 要求发出前往承诺并在标记有效时进到目标八格内。至少一次回复、采纳与到达且自然拆晶才能通过。没有真实参战者，不能用于评价混队胜率或合作体验。混队报告不并入六 AI 批次。

### 宏观分工

十秒时间线的 `macro` 是每阵营最近的匿名候选与选择，`heroes` 中记录各自的 `assignment`、`returnSlackTicks` 和 `assignmentAge`。对照实际 `directive`、营地结算和回线结果。复核命令与统计分母见[联合决策与复验](../../../docs/design/joint-macro.md)。用作训练时只许提取合法样本字段，完整时间线含双方真值。

### 草丛

`brushZones` 是地图载入的战术草区数。`brushEntries` 按存活时从草外进入草区或切换到另一片草计数，`brushInsideTicks` 是实际在草内的刻数。两项均包含路过。结合 `directiveTicks.BRUSH_AMBUSH`（下达进草或等待任务）、`brushHoldTicks`（在草里有效等待）、`concealedRetreatTicks`（撤退时保护隐蔽）判断用途。旧摘要缺项时按未知处理，不能从未等待推断从未进草。

### 小野和中野

逐席摘要中的 `wingHits` 和 `wingDamage` 来自野怪实际扣除的生命，`firstWingHitTick` 是第一笔有效伤害的开战后刻数，未命中记为 `-1`。`wingKills` 按怪物类型累计实收奖励的击杀，`wingGold` 和 `wingXp` 记录到账总额。只统计小野和中野，裂隙蟹仍用单独的 `crabKills`。

导出时 `wingEvents` 按击杀列出刷新点、类型、规模、时间、金币和经验。每只野怪一条，同一趟双野可能共用回线时间。`outcome` 记录最先发生的结果，`lane` 表示活着进入距中路折线 12 格内，`death` 为阵亡，`fountain` 为先回泉，`pending` 表示尚无结果。`outcomeTick` 记录发生时刻，未决为 `-1`。回线位置不能证明已补刀或支援成功。

比较时固定地图、规则、难度、阵容和种子。分别列开局 75 秒内和之后的击杀，并按对局实际时长折算频率。旧版摘要缺少这些字段时应标记未测，不能把清野指令的持续时间换算为击杀数。

### 调度预算对照

先跑普通局看真实采样，再用相同条件检查 AI 调度器的降级和恢复。下例使用[指定地图](#使用指定地图)。删去两行中的 `--world "$MYRIAD_WORLD"` 可改用合成场地。

```sh
python tools/balance/replay/run_ai_matches.py --panel single --seed 371 --world "$MYRIAD_WORLD" --output build/balance/ai-live
python tools/balance/replay/run_ai_matches.py --panel budget --seed 371 --world "$MYRIAD_WORLD" --output build/balance/ai-budget
python tools/balance/replay/ai_budget.py build/balance/ai-budget
python -m unittest tools.balance.replay.test_ai_budget
```

普通局用上一完整刻的服务器工作时间。摘要和时间线中的 `aiBudget.serverSamples` 只统计有效输入。开战首刻可能还没有上一刻的读数，仍计入分档停留时间。`normalTicks`、`busyTicks`、`criticalTicks` 分别统计三档刻数。`planningDeferrals` 和 `fairGrants` 分别记录推迟规划、超出软预算后仍按席放行的次数。

只有独立的 `myriad:ai_full_match` GameTest 接收 `-PaiBudgetProfile`。三局的目标刻时长均为 50 毫秒。`control` 每刻输入 20 毫秒，`sustained` 每刻输入 60 毫秒，`recovery` 前 2400 刻输入 60 毫秒，之后输入 20 毫秒。运行器另支持 `--panel budget --budget-profile recovery` 等单项复跑。测试保持 AI 实际计时和自然对局进程，机器繁忙时对照组也可能升压，应核对实际分档占比。这里仅验证调度响应，无法据此推断低配置机器上的吞吐、整服流畅度或胜率。

三种输入均把 `budgetProfile` 写入原始摘要与每帧时间线，另存分析副本到 `budget-summaries/`。常规分析器排除这些局。上面的 `ai_budget.py` 只读复核清单、快照、日志、XML、摘要、实际构筑和时间线，重新输出与 `ai-budget.json` 同口径的逐局结果。核对 `lastWorkNanos`、`targetNanos`、分档占比与 `matchAiPerf`。`firstNormalObservationAfterRelease` 是缓解后首次观察到正常档的开战相对刻数。时间线每 200 刻采样，实际回落可能更早。

### 产物与故障

运行器为每场自动传入 `-PpairBalanceSnapshot=true`。从当次 `build/balance/balance-snapshot.json` 的 `rules` 重算 SHA-256，核对快照、摘要与本批首个有效场次的一致性。首份有效快照存入输出目录，`manifest.json` 的 `snapshot` 保存来源和规则摘要，各场记录摘要文件、规则和快照文件的散列。直接运行 Gradle 时可单独传该属性。

```sh
bash ./gradlew --offline runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:ai_full_match \
  -PpairBalanceSnapshot=true -PaiScenario=mirrored-mid-v1 -PaiSeed=371
```

- `manifest.json` 记录场地、源码、所有计划、退出状态、耗时、失败原因和有效摘要 SHA-256。单场对局失败时继续运行后续场次。地图准备失败、实例复用、批内地图、源码或规则变化时终止批次，保留尚未执行的场次。需要重测时为失败参数指定新目录。
- `runs/<场次>/game.log` 和 `report.xml` 记录实际执行。运行器检查本轮新生成的 XML，仅接受恰好一项 `myriad:ai_full_match` 且无跳过、错误或失败的结果，并核对日志中的匹配数、完成数、胜方、水晶时刻及本轮导出的摘要。可用时复制对应 `timeline.jsonl`。
- 常规批次的 `summaries/` 只保留上述检测通过且种子、来源、阵容、档位、场地和节奏与计划一致的摘要。`ai-matches.md` 和 `ai-matches.json` 汇总纳入局。没有通过的场次时仍保留故障记录。运行器仅在全部计划有效完成时返回 0，胜率或经济读数均不影响返回值。

### 单个刷新点

`campActivity` 按刷新点汇总自主或受令前往己方营地的次数 `trips`、实际命中 `hits`、有效伤害 `damage`、首末命中时刻 `firstHit` 和 `lastHit`、结算次数 `receipts` 和离开当前指令时改做的事 `exits`。命中与到账也覆盖对方营地和额外波及的邻怪。空记录和旧版本缺字段分开处理。工业区一组有两个 `industry_scout` 点，重装步行机是独立营地。远端中野为两侧的 `garden_jade_beast`。按同一席位、同一组及相同回线时刻核对是否两只都清完，避免把两名队员两趟击杀当成一次双清。

## 反野事件

导出整局时，`seats[].raids` 每次探营或直接反野记一行。用 `point` 核对同一营地。时间是从开战起计算的游戏刻，−1 表示未发生。按阵营和难度分组时，已结束的旧版本可能缺少这些字段，需另用 `wingEvents` 的位置和奖励核对。

| 字段 | 记录内容 |
| --- | --- |
| `start`、`arrival` | 开始行动、接近观察点或当前目标 2.5 格 |
| `sight`、`permit` | 本席延迟观测确认活怪、开始正式清营 |
| `firstHit` | 该席对分配营地产生首笔有效伤害。远程命中可早于到场 |
| `receipt`、`gold`、`xp` | 本席实际击杀奖励，允许已发出的弹道在离开后 20 刻内完成结算 |
| `end`、`next`、`decision` | 原指令结束的时刻、该席接下来的行动及当时团队计划的诊断记录。后两项可不同 |

对照 `wingEvents` 中同点同刻的击杀与回线，区分短暂探营、已进攻后撤退、实际抢到野怪及回线。一次短暂的改令可能产生多段行动，不能直接把段数当成独立的反野机会数。团队检查按 `raidDecisions` 计次，单个时点只记录先触发的限制。

## 用十秒时间线复核团队配合

[ai_coordination.py](ai_coordination.py) 读取运行器生成的批次根目录。可将同一版本的原边、换边等多个批次一同传入。省略 `--baseline` 可单独描述候选组。脚本只读已保存的数据，不启动游戏。

```sh
python tools/balance/replay/ai_coordination.py \
  --inputs build/balance/ai-current build/balance/ai-current-swaps \
  --baseline build/balance/ai-reference build/balance/ai-reference-swaps \
  --output build/balance/ai-coordination
python -m unittest tools.balance.replay.test_ai_coordination tools.balance.replay.test_ai_matches
```

先看 `ai-coordination.md` 的收录数、各项分母和排除原因，再从 `ai-coordination.json` 的 `rows` 核对每局条件、构筑、文件摘要和原始次数。每行先列候选，有配对时第二项为基线。每个比例先在一局内合并两队的分子和分母，再对有机会的局等权平均。表中括号给出可比局累计次数，直接相除可能不同于等权均值。只在双方均有读数的配对上计算该项差值，百分数之差用百分点。没有机会的指标记为 `null`，实测零值保留。

| 指标 | 观察方法 |
| --- | --- |
| 近两敌与脱节 | 每 10 秒每队贡献一个队帧。英雄 16 格内有至少两名存活敌人算近两敌。另有存活队友且 18 格内无人接应算脱节。既看全部队帧中是否有人近两敌、是否有人脱节近两敌，也看尚有队友的近两敌英雄帧中脱节占比。另列存活不足两人的队帧占比 |
| 多人推进 | 至少两名存活队员的指令为 `PUSH_TOWER` 或 `PUSH_CRYSTAL`。没有任何一对推进者相距 18 格以内算脱节。在首次满足多人推进的帧起算 20 秒，核对敌方建筑总生命是否下降 |
| 新人数优势 | 己方至少两人存活、敌方至多一人存活，上一帧未满足。观察其后 20、30 秒内敌建筑是否掉血，另看 20 秒内是否少了建筑。结算前不足观察时长时取水晶结算的剩余建筑 |
| 实际活动 | 英雄伤害、被接受的普攻和技能按每席每游戏分钟统计，无战斗停留占存活刻。沿用下文的逐席口径，六席齐全才给出该项局均值。减少接战、少发令或少出手都可能让脱节比例下降 |

从第 30 秒开始取窗口，距离按水平直线计算。`--scope even` 只保留双方建筑数量相同且队伍平均等级相差至多一级的起点。段首仍看前一帧，整局活动指标始终覆盖全场。十秒采样会漏掉短暂会合与撤退，不能还原视线、攻击时兵线、伤害来源或主动意图。建筑也会被小兵打掉。不同策略发出推进指令的时机可能不同，比较时优先交叉检查不依赖指令的接敌、人数优势和拆除结果。

团队工具核对 `manifest.json`、首份 `balance-snapshot.json`、通过局摘要及 `runs/<场次>/timeline.jsonl`。时间线须包含开局、连续 200 刻的活动帧及一致的结算帧。报告记录本次读取的时间线散列，旧批次没有运行时的时间线散列，仍需保留原始证据。中断、失败、缺文件、错配和重复项列在 `excluded`。无有效局或配对时仍写报告并返回 2，部分缺样时检查排除清单。

每侧限定同一源码指纹、规则、场景、完整地图摘要与节奏。版本间进一步固定种子、阵营、席位、英雄、难度和实际构筑。此处要求一对一配对，同条件有多局时单独传入对应批次。共用对局 ID 的两侧均排除。控制器种子相同仍有世界随机性，帧数不能当作独立对局数。自动局不能替代真人操作与配合验收。

## 比较两版

```sh
python tools/balance/replay/ai_matches.py \
  --inputs 'build/balance/candidate/summaries/*.json' \
  --baseline 'build/balance/reference/summaries/*.json' \
  --output build/balance/ai-compare
```

`--inputs` 和可选的 `--baseline` 接收多个路径或通配表达式。用引号保留通配符，避免 shell 对空匹配直接报错。只传摘要，勿传时间线、清单或已生成的统计报告。统一入口 `tools/balance/evaluate.py` 可把当前与基线各自的快照摘要传入分析器，已声明但不相符的局按 `rules_mismatch` 排除。旧局缺失规则摘要时单列场数。分析器不启动游戏，无法独立证明 XML 已通过。审查外部摘要需同时检查上游清单及实际日志。

| 问题 | 固定条件与读法 |
| --- | --- |
| 提高难度改变了什么 | 在同一版本、场地、节奏、种子、双方角色及席次下互换两边难度。`difficultyEffects` 给出配对条件数、高档胜率及行为差。两队档位同时改变，结果包含对手响应 |
| 胜负是否跟着出生侧走 | `sideCrossovers` 要求阵容和档位一起换边，保留队内顺序。看守护胜率并核对同一阵容在两侧的表现 |
| 阵容是否存在克制 | `byLineup` 区分双方构成和难度。优先检查同档、换边和共用种子。仅同一三人组重复获胜时，无法从中分离某名角色的贡献 |
| 角色是否需要改数 | `byHero` 记录所在队胜负、队友组合数、发育与单位时间输出。与同等级、同预算、相同构筑的技能复算和引擎对照交叉验证，另收集真人反馈 |
| 场地影响多大 | `byMap` 按场地、场景和节奏列出时间与阵营分布。改变场地要重跑相同阵容和种子，跨场景样本不进入版本差值 |
| 版本前后有何变化 | `comparison` 按场地、场景、节奏、种子、阵营及六席有序角色和难度精确配对。重复试验先在条件内平均，求候选减基线，再等权汇总条件。单侧同条件版本混杂时排除该组 |

### 收录与分母

1. 水晶结算须有胜方、首塔时刻及一致的完局时间。核对六位不同角色、每边三席、有效档位与生死时间。六席的 `assistPercent` 格式必须一致，伤害、承伤、金币和经验四项必须全部为 100。旧局的经验沿用金币倍率，仍接受全员三项均为 100 的记录。缺席、不完整结算、混编、缺字段和不匹配输入见 `coverage.excluded`。
2. `matchId` 相同且统计内容相同只算一次。有效摘要内容冲突时该 ID 整组排除。两批出现同一 ID 时两边均排除。
3. 历史摘要只有在六席均未记录辅助且已从实验配置确认关闭时才可显式使用 `--assume-default-assist`。旧局没有场地与种子时，指定 `--legacy-fixture 3v3 mirrored-mid-v1` 需要另行核实场地。工具从同名 `.log` 校验完成标志、胜方、水晶时刻和 ID 前缀，读取唯一实验种子。不会从文件名猜测种子。两种假设的场数分别列出。
4. 每个行为指标先按席归一，再在同场相关席位中取均值，最后按场等权。胜率只按整局计数。异档胜率只计双方各自统一且不同档的局。缺条件的局只进入描述统计。Wilson 95% 区间按独立二项试验计算，仅展示小样本不确定性。重复种子、共用阵容和同策略会削弱独立性。互换档位后的非平局方向区间仅描述条件结果倾向。
5. 未测量或分母为零记为 JSON 的 `null`、表中的破折号。实测 0 保留。每项汇总均有自己的 `n`。不要把旧的滚动 512 刻性能读数与新全场直方图相减。

### 指标定义

- 等级、属性购点、手头金币取终局读数。每分钟金币使用含初始金的累计收入，短局读数会受初始金影响。对英雄伤害、承伤、受疗、阵亡按完整对局分钟归一，受疗不代表该角色提供的治疗。
- 普攻与技能按网关接受数计，拒绝率分母为接受加拒绝。接受动作不保证命中或造成有效伤害。查原因时回看每席摘要中的 `topRejectReasons` 和技能分槽计数。
- 旧版在打开选点预览时就增加 `skillAccepted`，随后取消也保留该次计数。自 AI 角色池扩至二十人起，选点技能只在服务端确认成功后计入，预览和主动取消均不计。跨版本比较时先核对 `placementConfirmed` 和 `placementCancelled`，不要把每分钟技能次数或拒绝率的差异直接归因于操作变化。
- 撤退、泉水、低位移和导航第 2／3 阶段占比的分母均为存活刻。低位移包括站定作战等情形。短回摆为切换 10 刻内回到前一姿态，按存活分钟统计。更换敌方目标在前后可直视目标相隔不超过 20 刻时计数，按可直视目标存在的分钟归一。
- `matchAiPerf` 按每场全程分位数汇总。P95 表格以各场 P95 的中位数呈现，不能解释成并接全部原始 tick 后的分位数。直方图以 0.01 毫秒分桶到 50 毫秒，最大值另行记录。AI 决策模块开销、整服刻耗和客户端流畅度分开检查。

### 低位移与无出手时间

以每名角色连续存活的 20 刻为窗口，比较首尾位置。净位移小于 0.2 格，且结束时不在泉水补给区、没有引导回城，才计入低位移。下列三项互斥，分母均为该席存活刻。

| 指标 | 窗口判定 |
| --- | --- |
| `lowMotionCombatPct` | 窗内有普攻、技能或选点确认被接受 |
| `lowMotionReturnPct` | 没有上述动作，但实际累计路程至少 0.5 格 |
| `stationaryNoCombatPct` | 以上都没有，需结合阵地和指令判读 |

`longestStationaryNoCombatSeconds` 是每席上述第三类最长连续时间。分档表的 `longestQuietSeconds` 取该档所有席位最大值。版本配对则按每场各席最长时间的均值比较。每席 `stationaryStances` 记录这些窗口所处姿态的刻数。旧版缺少分项、分项合计与总数不符时，拆分指标显示为未测。只有部分局带新字段时，总低位移和分项均值的样本范围可能不同。

守线、等兵、等野怪和敌人在掩体后都可能出现无出手停留。先查附近威胁、目标血量、经济变化、进攻/回防指令与导航受阻阶段。十秒时间线只能定位疑点，不足以还原每秒动作，不能仅凭停留判定停摆。

## 十种三人对阵

此专项仅接收原六名 AI 的数字阵容。将这六人分成两队，忽略队内顺序和阵营后有十种对阵。每种安排两场，次场交换阵营并保留队内次序。先用 `--plan` 列出 20 条 `run_ai_matches.py --panel single` 的参数数组。此步骤只打印 JSON，不读取地图、不创建目录或启动游戏。下例使用同一随机种子、普通难度和按角色 0–5 排列的构筑码。不传 `--world` 时，列出的命令使用默认合成场地。

```sh
python tools/balance/replay/lineup_audit.py --plan --seed 371 --tier normal --builds BAABBB \
  --world "$MYRIAD_WORLD" --output build/balance/lineups
# 在同一源码状态下依次完成列出的单局后，读取对应的批次目录
python tools/balance/replay/lineup_audit.py --inputs build/balance/lineups/robin-* \
  --output build/balance/lineup-report
```

读取时核对来源、地图完整摘要、场景、节奏、规则快照、种子、同档难度、全员默认辅助及每名角色的实际构筑。指定构筑的实验还核对运行时原始摘要。条件混杂时分批重算。只有完整换边组进入 `lineup-audit.md` 和 `lineup-audit.json` 的对照表。相同比赛副本只算一次。同一方向出现多场不同比赛时不擅自选择。任何缺失、失败、重复或无法配对的例外都会列入报告，命令以状态码 2 退出。

胜局分母是每组两局，换边后两次获胜或各胜一场按组统计。首塔只计首次掉塔的采样中能判明归属的局。180 秒金币差和等级差按两队各三席合计，在组内两场都仍进行、有相应字段时才取均值。开野仅表示第 10–70 秒有存活队员接到清营任务，不说明已经拿到奖励。败方未拆塔指胜方两座塔都还在。相同三人组的换边两局、同局六个席位以及多行共现条件都有关联，不能据此单独判定英雄或技能强度。

## 翡翠兽的三因素对照

用三个开关区分 AI 的整套策略、翡翠兽经验和刷新点位置。每个开关取两档，保留全部八格。少跑一半时，单项变化可能和另外两项的交互混在一起，见 [NIST 的完整设计](https://www.itl.nist.gov/div898/handbook/pri/section3/pri333.htm)与[半分数设计](https://www.itl.nist.gov/div898/handbook/pri/section3/pri3341.htm)。参考[多人游戏平衡的策略目标](https://arxiv.org/abs/2006.04419)，同时看能否到营、是否实收及安全回线。击杀多寡不直接决定角色或阵容强弱。

先按[指定地图](#使用指定地图)建立独立批次。每份地图副本只替换两侧翡翠兽的坐标，先检查站立空间、实际地形、营地距离和通路。不能把位置变化仅解释成距离变化，视野、坡度和敌我接近路线也可能改变。对每套 AI 代码分别测试原始经验和调整后的经验，保持所有其他战场规则不变。逐一核对两套源码的差异和两份地图的差异。使用独立试验工作树，在该树的双桥平衡导出配置与导入副本中应用同一份营地点位变体。保留原发行包、原始摘要和试验地图指纹，不发布试验地图。仅替换导入副本会触发参考快照回退，运行时虽为 V3，导出规则可能是平地 V4，不能纳入对照。

```sh
python tools/balance/replay/jade_factorial.py \
  --cell 000 batches/000 --cell 001 batches/001 \
  --cell 010 batches/010 --cell 011 batches/011 \
  --cell 100 batches/100 --cell 101 batches/101 \
  --cell 110 batches/110 --cell 111 batches/111 \
  --output build/balance/jade-study
```

从左至右分别是 AI、经验、点位。0 代表原方案，1 代表试验方案。经验档 1 须高于档 0。可重复传入同一编号的不同批次。一个组固定种子、英雄和席位、阵营、难度、数值辅助和指定构筑。自主分支选择作为 AI 行为的一部分，可能不同。换边与新种子各自组成新组，每组都要凑齐八格。工具逐场检查原始摘要、时间线、地图与源码指纹、规则快照和回执。每套策略与经验组合在两张图上必须使用同一份源码，只允许翡翠兽基础经验和两处翡翠兽的 X、Z 坐标随相应因素改变。地图或模式快照不是 V3、其他规则变动、重复比赛和缺格都会报错。

`jade.md` 列出逐场结果，`jade.json` 保留各组指纹、对局 ID 和变化量。每场双方合计的实收笔数除以比赛时长，折算为每十分钟实收。对每组先计算切换某一因素的平均变化、两项的差中之差和三项交互，再让各组等权。正负方向只描述这些样本。一格一局不能估计格内波动，碰到稀少击杀时还要查看每个点位的任务、命中及回线结果，并在其他种子和换边组中复现。

## 区域与实伤对照

[区域复核工具](ai_regions.py)比较樱隙前线同一条中路的两批实图整局。每批独立核对完整时间线、源码、规则、阵容与地形指纹。两批需有完全相同的阵容、种子、换边、难度和指定构筑条件。自主选择的构筑分列。缺场、重放同一局或混入不同版本时停止，避免只比较成功的场次。

```sh
python tools/balance/replay/ai_regions.py --before old-a old-b --after new-a new-b --output regions.json
python -m unittest tools.balance.replay.test_ai_regions
```

- `areas.alive` 从第 20 秒起每 10 秒取一次存活席位，去掉结束帧。先排除泉水中心 23 格内的基地，再取距 11 点兵线路径不超过 15 格的中路、距蟹心不超过 26 格的蟹岛，余下按固定区域统计。营地迁移不会改变区域边界。
- 两侧以地图中心镜像划分。西南和东北工业区在横向 45 格以外、越过塔侧兵线的外侧。剩余区域按横向距离划为路口（小于 36 格）、庭园（36 至 68 格之间）及纵深（至少 68 格）。这些是分析区域，包含通路。它们不代表草丛视野或野怪仇恨范围。
- `areas.near` 只表示同帧水平距离 20 格内有存活对手。隔墙、不同高度和失视都可能计入。实际英雄伤害单独汇总到 `areas.damage`，按结算瞬间受击者所在的 4×4 格中心归区，含持续伤害。每席合计须与整局英雄伤害在四舍五入后相符。旧战报没有此字段时标明 `damageRecorded=false`，不能当作零伤害。
- `cells` 可绘热图，键为向下取整的 `x/4,z/4`。比较不同局长时用同一指标的总量归一化，另列逐局与合计分母。仅对局战报导出受击格，决策和客户端没有该信息。
- `macroReasonTicks` 按最终采纳的行动原因累计。普通与困难可以在出兵前守入口。己方双小野和入口单怪分别计收益。浅侧探查 `edge_scout` 只允许走向标记，确认后 `edge_invade` 才能向该点出手。两者共用 12 秒上限，遇险、失视或塔前兵线已经能转成推进时让位。深营短暂失视后最多沿原标记重新观察 36 刻，超过 16 刻还须已经缩短距离，期间不能攻击野怪。
- `counts.enemy` 是所有敌侧野怪收益，可能有技能波及。只有 `raids` 中同点获准、命中并入账才算主动反野。辅助席分别核对 `supportFarmTicks`、`supportAimTicks` 与 `supportHits`。选定目标的采样不能替代命中记录，范围伤害也可能打中未选中的怪。

区域利用、接敌、清营回线与塔损需合看。全 AI 对局不能证明真人体验、地图公平性或最佳数值。

## 侧翼截击与命中角度

每张图分别准备新的实图实例。沿用[脚本真人席位](#脚本真人席位)中的地图准备和 `run`、`scene` 取值，在每次准备后单独启动一次。正反例选用困难档夜影，只有牵制者的位置或经过草口的行进方向改变。

```sh
bash ./gradlew --offline --no-watch-fs runGameTestServer -PmyriadGameTests \
  -PgameTestFilter=myriad:ai_interception -PgameTestReport="$PWD/build/interception.xml" \
  -PaiMapRun="$run" -PaiScenario="$scene" -PaiBlue=hard
```

查看 `[angle]` 的出发、隐蔽等待、交接、首次伤害和取消刻。`SIDE` 要求先切入再出手，首次伤害发生时夹角至少 60 度。`NO_PIN` 移走牵制者，`WITHDRAW` 在第 22 刻移走，要求及时解除绕行。取消后仍可正常攻击。`PASS` 要求本人在草内等待且对手看不见，随后实际造成伤害。`AWAY` 反向行走，不应无效蹲守。合成场地另测同一时间只选一个截击者，以及牵制者不能同时出发清营。

自然整局按[双图复跑配置](../../../docs/design/joint-macro.md#两张地图的整局对照)各跑四个单场。基线须有相同的伤害统计，旧记录缺少 `angles` 时不能以零补齐。两版输出按 `before-ch`、`before-cf`、`before-ch2`、`before-cf2` 和对应的 `after-` 目录命名，后缀依次为樱隙 371、云铸峡 371、樱隙 847、云铸峡 517。

```sh
python tools/balance/macro/angles.py build/evidence > build/angles.json
```

- `entries` 是同一 AI 对同一对手超过 60 刻没有造成英雄伤害后的首个伤害回执，含整局第一次。`near` 限攻击者到目标的水平距离 1–30 格。`rear` 在该距离内还要求攻击者位于受击者朝向的背后 120 度以上。方向在伤害结算时测量，远程移动、召唤物与持续伤害都可能改变读数。
- `crossfire` 需要另一名同队 AI 在此前 40 刻内伤过同一目标，其出手方位与本次方位相差至少 60 度。`opposed` 要求至少 120 度。用前一名队员上次造成伤害时的位置，相对于本次受击点计算。比较发生率用 `entries` 作分母，同时列出原始次数。正面吸引火力但没造成伤害不会计入。
- `decisions` 统计规划复核次数。`window` 是某席对某个可见目标有牵制且初步安全的检查次数，`proposed_*`、`selected_*`、`renewed` 和 `alternative_won` 分别是新候选、选中、续行与其他方案胜出。拒绝项含不可达、敌人数、守塔、健康、距离、塔区及缺乏牵制等。同一机会可能在多次复核中出现，各计数不能当作独立对局。
- `journeys` 逐次记录已由本人接手的团队路线。`side` 为短侧切，`cut` 为截退路，`hide` 为草口伏击，`corner` 为经过坡脊遮挡处拦截。`reached` 是靠近终点、达到有效侧击角度或实际进入预订草丛。`waiting` 记录本席执行等待的刻数。草口等待要求脚点确在草内，转角等待另计。两种等待都用 `concealed` 单列目标所属团队无法看见截击者的刻数，不包含单纯通过、借草回线和反野站岗。`release` 是把接战交回角色策略，`stop` 是没有正常交接的结束原因。`contact` 还要求交接后有成功的普攻或技能输入，并在 50 刻内对原目标实际造成伤害。即时近战伤害可能先于输入回执，同一刻结束再核对尚未匹配的伤害。它是时间关联，不能排除更早施放的延迟伤害。
- `angled` 复查命中时仍存活且在 18 格内的牵制者与本席夹角。`assisted` 表示指定牵制者在最近 40 刻有相同受击者的伤害回执。`behind` 和 `crossed` 分别按背后和交叉射击口径复核这次伤害。个人草口应对与团队路线分开，角色实际行动、契约、草内等待和命中不可互相替代。
- 只有显式导出时才收集。实际命中角度、双方真值和后续结果不能进入规划、微观或训练输入。

## 困难档接战对照

`ai_interception` 还会让 8 级夜影面对 12 级落霞。`OUTMATCHED` 中无人接应，检查能否先远程消耗，起步后保持距离并在结束时与目标相距 8 格以上。`BACKUP` 只把牵制者移到位，要求在 80 刻内实际命中。查看 `[trade]` 的最小距离与最终距离。`ai_strategy` 另测公开战绩、支援距离、各档位能否识别出手后的空窗、遮挡与复活后的记录重置。兵线旁 21 格的射击正例要求困难落霞有满蓄力被动和本人视线，同时测试普通弓、遮挡与普通难度。

`trades.py` 读取同一对照集的十秒时间线，先由 `review.compare` 校验自然拆晶、地图、角色构筑、阵营、难度、数值辅助与种子。对照两边均为困难的阵容时，要分开比较两个阵营，同时升级双方不能直接测出胜率收益。

```sh
python tools/balance/macro/trades.py build/evidence --before before --after after
python -m unittest tools.balance.macro.test_trades tools.balance.macro.test_angles
```

- `nearLeader` 统计与[高威胁对手](../../../docs/design/joint-macro.md#困难档接战与退守)相距 16 格以内的存活席位样本。`alone` 再要求该对手 16 格内没有本席的其他存活队友。`lossNearLeader`、`lossAlone` 记录上述样本中本席在接下来十秒内死亡的次数。
- `successive` 统计连续两个十秒区间都有己方成员阵亡，且后一区间有不同成员阵亡、两区间都没有本方击杀的情形。只计后一区间。`behind` 统计敌方有存活成员领先本席至少两级的样本，`incomeBehind` 和 `lossBehind` 是这些样本随后十秒的总经济增量和阵亡次数。
- 同时提供两队与全困难阵营的累计值。排除前 20 秒和不满十秒的尾段。空间统计使用回放中的全图坐标，不代表双方当时可见或实际来得及接应，也无法归因到某个击杀者。完整回放只做离线分析。

## 连续反野与野区经济

仅在已导入实图的独立 `ai_full_match` 中使用。`--economy` 启用额外的赛后统计。`--raider` 指定一个参赛角色改由独立的反野脚本控制，同时自动启用统计。常规六 AI 验收省去 `--raider`。每局用新的空输出目录。

```sh
python tools/balance/replay/run_ai_matches.py --panel single --world "$MYRIAD_WORLD" \
  --heroes sulan,hanze,qingluo,chixiao,luoxia,tianxing --builds AAAAAA \
  --seed 991 --blue hard --red hard --raider sulan --output build/pressure/after
python tools/balance/macro/jungle.py build/pressure/before build/pressure/after > build/pressure/pair.json
python -m unittest tools.balance.macro.test_jungle
```

反野脚本保留角色技能、反应延迟、视野、碰撞、复活和实际奖励。它先找容易接近的己方野怪，从 3 级或第 85 秒起更看重对方半场，探索未见点位，遇多名对手或打空后暂时避开。濒危时回泉，守家告急时撤离。它使用普通自动席位，不发布分工报告。其余席位只按到场和可见信息判断。无传送、指定伤害和额外发钱。脚本不会模仿所有真人策略，也不能用作玩家水平标签。

- 使用两个不同对局。核对摘要与单场清单的对局 ID、构建来源、规则和摘要文件哈希。地图、规则摘要、六个角色、构筑及指定方式、数值辅助、阵营、难度、种子、脚本角色及自然拆晶都必须匹配。工具不补齐旧版没有的 `jungle` 字段。`--swap` 交换两支队伍的阵营，脚本跟随角色。
- `lives` 为实际生成的固定小野和中野，`wingEvents` 给出游戏结算。按单只、单次刷新去重。`home45 / eligible` 是存在至少 45 秒观察窗口的刷新中，45 秒内由己方拿到的比例。包含首刷，`respawnHome45 / respawnEligible` 只计再刷。`stockTicks` 合计各野怪从生成到领取或截止的时间。`home` 与 `lost` 分别为己方和对面拿到的数量，未被拿到的部分保留。
- `samples` 每秒记录各席实际位置、生命、等级、累计收入、累计经验、当时已释放的敌情、任务和目标。`gap_gold` 和 `gap_xp` 以脚本席减去防守方人均。金币含初始款，经验为各次升级消耗加当前经验，满级后不再折算为新增战力。`towerLossBy` 取十秒时间线最早确认失守的时刻。
- `hits` 在每个一秒区间内按攻击者和目标保留第一笔实际伤害。一次入侵从反野者打到对方野怪开始，相邻伤害间隔不超过 8 秒合并，末次伤害后留 4 秒响应。`seen` 指其间至少一个活着的防守者接到过目标位置报告。`ordered`、`executed` 和 `arrived` 依次要求收到守野任务、正在执行对应指令、执行时进入被打营地 16 格。每秒采样会漏记短暂动作。`fought` 要求在受侵营地 25 格内有命中该反野者的回执，`contested` 为防守方实际打到被争夺的野怪，两者取并集为 `foughtOrContested`，不要求由明确派工触发。
- `secured` 是同窗夺下被打目标，`parallel` 是同窗拿到别处的己方野怪，`counter` 是同窗收下对方野怪。只有 `exchangePaid` 要求结算前 3 秒内出现该点位的换资源指令。同期收入不能都归因于响应。`choices` 统计解算复核，`late_contest`、`unsafe_contest`、`fight`、`return`、`lost_to_LINE` 等分别解释来不及、战力不足、队战、返程与输给留线。按点位筛选和按席位选择的次数不能相除。
- `opening` 按秒检查首刷前两席是否同时执行相隔不超过 13 格的 `CAMP`。每个连续段记录席位、点位与秒数。`hitters` 取该段开始至首刷后 30 秒确有当地命中的席位。`unpaidApproaches` 只取至少连续两次采样，向第一目标靠近 8 格却没有当地命中的席位。它是折返排查线索，不能排除主动撤离和援护。反野与协同掩护不计入此项。
- `pressure10` 只看前十分钟可还原首击、由脚本从防守方抢走的野怪。`within2s` 与 `within4s` 分别统计首击后 2、4 秒内到账。`fresh` 统计首击时怪物生成不超过 30 秒。`preparing` 检查首击前 8 秒清同点或执行针对该脚本的守野分工，`presentEarly` 还要求在对应任务下距野点不超过 16 格。只看已丢失的目标会漏掉事先拿走或成功逼退的情况，需要合看总刷新、己方实际收入及入侵窗口中的接战。
- `conversion` 取第 4 分钟后完整十秒区间。分别统计期初全队累计金领先至少 300 金的区间和有存活成员被分派 `PUSH` 的区间。`Progress` 后缀表示对方建筑净掉血的区间数，`Damage` 为净掉血总量。两类区间可能重叠，兵线也能造成建筑伤害。
- `JungleLedger` 仅记录隔离 GameTest。完整坐标、刷新事实、命中和未来到账不用于线上派工、微操或训练输入。诊断参照[野区经济与连续反野](../../../docs/verification/ai-match-v1.md#野区经济与连续反野)。

自然对局日志同时记录 `[ai-server-work]` 两段整服工作时间，分别覆盖前 270 个有效样本和后续。与 `matchAiPerf` 的控制器合计耗时分开解读。合成压力运行不输出实测行。统计边界见[五席性能诊断](../../../docs/verification/ai-match-v1.md#五席性能诊断)。

## 六席同角色对照

[运行器](run_mirror.py)只启动导入正式地形的隔离 `ai_full_match`。默认六名 8 级素岚，困难档、固定 A 构筑、各项数值辅助 100%。可用 `--role` 和 `--tier` 选择另一组统一条件。只在测试源集里，`AiMirrorFixture` 在生成实体前把六席统一到同一个角色，准备阶段设置相同等级、技能点和等级属性。三项测试 Mixin 分别负责角色绑定、等级上限和冻结可消费余额。不会向正式游戏添加重复选角或冻结成长的入口。

- **开局**　`--opening` 固定 1 级观察 70 秒，不启用脚本。检查首刷前的路程、成组预约以及首刷后是否实际出手。
- **战场**　默认固定 8 级观察 600 秒，保留兵线、野怪、建筑、击杀、死亡、移动、技能及其消耗和冷却。照常结算金币与经验，比较相对开局的增量。冻结消费与升级使先发育者不会因这笔收入获得额外战力。阵营增益、地形和世界事件依然按实际对局生效。
- **反野**　指定 `--raider-seat 0` 或 `--raider-seat 3`，仅该席替换路线决策，角色微操仍与其他席位相同。用席位区分同角色。两种策略的对照必须使用相同反野席，换边另作一对。
- **核验**　要求六席出生角色、实际构筑、已学技能和初始属性一致，固定等级并检查零购点、零补给购买、普攻回执及每秒完整样本。`mirror_window` 是截止记录，胜方为空。不得和自然拆晶结果合并统计。固定 AI 种子无法固定所有世界随机事件，单对结果不能外推胜率。

```sh
python tools/balance/replay/run_mirror.py --world "$MYRIAD_WORLD" --output build/equal/open --opening
python tools/balance/replay/run_mirror.py --world "$MYRIAD_WORLD" --output build/equal/after --raider-seat 0
python tools/balance/macro/mirror.py build/equal/before build/equal/after > build/equal/pair.json
```

上例的 `before` 来自另一版本在相同条件下的输出。单一版本默认使用当前检出的团队策略，不内置历史决策器。对照同一场内的新旧队伍时，需在独立实验构建中按阵营选择估值和分配代码，互换策略所属阵营。保留微操、等级、场景和对手控制不变。分析脚本核对不同对局、构筑、角色、反野席位、种子、地形、规则摘要和时间范围。
