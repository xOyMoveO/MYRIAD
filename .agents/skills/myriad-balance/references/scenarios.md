# 场景选择与复算入口

## 按玩家问题固定对照条件

| 玩家问题 | 固定条件 | 观察量 |
| --- | --- | --- |
| 一套技能能否收尾 | 模式、对局时刻、双方等级与可花金币、属性购点与专精、分支、朝向、距目标距离、起手资源 | 从第一次输入到命中逐刻记账，报告首套末和每次补 A 后的剩余生命 |
| 四项极值由哪种分支产生 | 零预置下的八套合法终局组合，另列绕背、叠层、靠墙或受击等专属前提 | 分别找 1.5 秒爆发、6 秒平均输出、6 秒有效盾疗与控制覆盖的极值，列出各自组合 |
| 支援或范围效果值多少 | 同一攻击序列、队友先控和地形，一次加入、一次移除待估技能 | 实际吸收、有效补血、净多出的命中或控制；1／2／3 名英雄分别报收益，再按条件命中率求期望 |
| 这套配点何时买得到 | 收入与购买的实际时刻、逐项报价（含时段切换或专精解锁点）、补刀／团队赏金归属 | 终点预算下的最优配点，以及沿时间轴能真正购得的点数、下一点缺金和买到的时间 |
| 3v3 / 5v5 发育节奏如何 | 同一套英雄定义，分别取单人路、野区游走、双人路或支援位及灵脉控制量 | 等级、购点、主动收入占比、灵脉份额与终局复活时间；1v1／2v2 另查规则可用性 |

**同一场景复算。** 纯调参冻结场景版本。机制变化使旧动作不再合法时，保留旧版本和失效原因，在新场景版本报告合法动作。独自出手与队友先控分别展示，目标先控带来的伤害机会只归因一次。

## 当前工具入口

在仓库根目录执行。导出和引擎试验用 JDK 25，离线脚本用 Python 3.10 或更高版本。先保存基线快照，再导出当前版本，避免同名文件被覆盖。

| 问题 | 选择的入口 | 读数边界 |
| --- | --- | --- |
| 从一次评估找最值得查的分支 | [统一入口与实验参数](../../../../docs/balance/ai-and-roster-evaluation.md)，运行 `tools/balance/evaluate.py` | `index.html` 引用同目录报告。交付整个目录，单独分享构筑选择时可用 `roster/roster.html` 的保存视图功能。 |
| 调整角色数值草稿 | [角色数值编辑器](../../../../tools/balance/calibration/role-balance-editor.html)，用 `python tools/balance/calibration/build_role_editor.py --check` 对照快照与中文卡面 | 先导出当前快照。需要刷新内置数据时去掉 `--check`。跨版本草稿保留原件，核对规则差异后再迁移。游戏以服务端实现为准。 |
| 查两版规则与配对制品 | [快照契约](../../../../docs/balance/snapshot.md)，`./gradlew exportBalanceSnapshot`。准备发行时构建并运行 `python tools/fabric/prepare-ci-release.py` | 提交相同仍需比对规则摘要。角色名录、可计算效果和已实测机制分别计数。 |
| 逐分支核对成长和连招 | [阵容场景](../../../../docs/balance/roster-modes.md)，`python tools/balance/calibration/evaluate_roster.py --snapshot build/balance/balance-snapshot.json --out build/balance/roster` | 逐案看起始距离、技能阶数、实际购点、时间轴及缺口。4、12、20 级分开，预算购点不含专精。单项极值不能拼成一套连招。 |
| 独立核对报价、专精和发育 | `python tools/balance/replay/economy_audit.py --snapshot build/balance/balance-snapshot.json --out build/balance/economy-audit` | 从 `economics.json` 对照不同模式与脚本，在零开销和预留补给两种条件下读达成时刻和分母。未达成保持空值。统一入口也会生成这两份经济报告。 |
| 对照实际伤害、控制、吸盾和专精 | [受压试验步骤](../../../../docs/balance/ai-and-roster-evaluation.md)，过滤器 `myriad:roster_pressure`，分析器 `tools/balance/replay/roster_pressure.py` | 起手回执与真实命中分开。记录首命截断、完整窗口、目标移动及外压时点。单项专精对零购还含购点收益。 |
| 看三档难度、胜负归因和服务器耗时 | [自动整局面板](../../../../tools/balance/replay/AI_MATCHES.md) | 保持三项辅助 100%，对调难度、换边、换阵容使用不同配对键。报告有效局分母、未完赛原因、每席行为和全场性能。 |
| 核对脱节、接应和推塔 | [团队决策对照](../../../../docs/research/ai-team-decision.md)，运行 `python tools/balance/replay/ai_coordination.py --inputs "$NEW" --baseline "$REF" --output build/reports/coordination` | 两版都传含清单、摘要与时间线的整局批次目录。先核对配对数、机会分母与排除项，再用 `--scope even` 复核均势窗口。同步看接战、有效动作和停留，避免把减少参战误判为协作改善。 |
| 拆分阵容与构筑影响 | [整局实验](../../../../tools/balance/replay/AI_MATCHES.md)的 `lineup_audit.py --plan` 和 `run_ai_matches.py --panel single --builds` | 固定六人的构筑、难度与操作种子，十组对阵分别换边。单英雄分支对照只改一位的构筑，其余五人保持不变。相同构筑另做重复，观察世界随机性。 |
| 查公共结算或历史案例 | [公共战斗规则](../../../../docs/balance/combat-rules.md)、[首轮四人标杆](../../../../docs/balance/calibration-3v3.md) | #105 历史期望和 #114 旧名录须用对应归档复现，不能据此回调当前版本。 |

## 区分已有材料与新试验

- 统一分析器只处理文件。`--snapshot`、`--baseline` 传快照 JSON，`--pressure` 传近距 JSONL，`--pressure-range` 传同版本远距 JSONL，`--ai` 传完整对局摘要文件或带引号的通配路径。`--combat-logs` 读取 `balance_haste`、`balance_damage_support`、`balance_control_supply` 的日志和 XML 目录。`--human` 只读匿名六人纯真人 3v3 水晶结算 CSV，空表可用 `python tools/balance/replay/human_reference.py --template build/balance/human.csv` 新建。版本配对参数见 `python tools/balance/evaluate.py --help`。缺少可选材料时看对应一栏，不能从生成页面推断覆盖完整。
- 启动服务端试验前按场景选过滤器。常用列表见 `python tools/fabric/run-ci-gametests.py --list`，新专项可直接运行 `./gradlew runGameTestServer -PmyriadGameTests -PpairBalanceSnapshot=true -PgameTestFilter=myriad:roster_pressure -ProsterPressureProfile=smoke`。每项独立 JVM 串行执行，及时复制本轮 `build/reports/roster-pressure.jsonl` 和 `build/reports/fabric-gametest.xml`。可指定 `-PgameTestReport` 独立命名 XML。`-PpairBalanceSnapshot=true` 让同一批编译产物先导出规则快照，并将 `rulesSha256` 传给试验。按版本分别保存快照和 JSONL。同版本近距、远距与条件变体采用相同的 `-PaiSourceId` 标识，另核对规则摘要。手填来源标签和面板相符均不足以证明规则配对。
- 新 AI 整局先用 `python tools/balance/replay/run_ai_matches.py --panel smoke --output build/balance/ai-smoke --dry-run` 预览。实际运行去掉 `--dry-run`，使用新目录或空目录。AI 运行器自动启用规则配对，批次中断后保留原清单。只复核已有对局时用 `tools/balance/replay/ai_matches.py`。
- 判断某个数值是否有因果作用时，尽量保留只变 AI、只变数值或只变输入条件的中间版本。对比相同英雄、分支、距离、场地、节奏和资源条件。真人反馈另记版本、实图和体验者判断。
