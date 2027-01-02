# 时律·刻衡

刻衡是中近距离法师刺客。八个候选沿用原技能键。被动在 1、4、7、10、13 级自动升阶，主动按[默认构筑](../balance/default-builds.md#时律刻衡)分配 20 点。等级 1 到 20 零购买时生命从 550 到 1975，法强从 45 到 425，物攻从 55 到 74，双抗从 35 / 40 到 111 / 135。初始法力 750，攻速 0.75，移速 0.105。

## 施法与反制

| 输入 | 技能键后缀 | 规则与反制 |
| --- | --- | --- |
| 普攻 · 碎刻 | 无 | 5.5 格单体，前摇 3 行动刻，60 + 50% 总法强。目标失效或墙体遮挡时落空 |
| 被动 A · 昨日回响 | `kehen` | Q 和 E 释放后第 12 真实刻从原位置复现 30% 至 50% 伤害，不复控 |
| 被动 B · 未来预演 | `hengbu` | 规避致命伤害时立即刷新已学的 Q、W 和所选 E，补满两次瞬隙并清除使用间隔。保留被动和 R 的冷却。消失 7 刻，重现后加速 35% 持续 30 刻。泉水、强制死亡除外 |
| Q · 时间剥离 | `chizhen` | 3 行动刻后横扫 100°、7 格，先伤害后挂 30 刻缓时。已有敌弹独立采样 |
| W · 瞬隙 | `cuopaibu` | 两次充能依次恢复，间隔 8 刻。瞄准英雄绕后，潜行强制自由瞬移。最多 6 格，路径行动减速 60% 持续 12 刻 |
| E-A · 千瞬 | `chijie` | 第 0、2、4、6、8、15 行动刻切割。超过 8 格、失去视线或受到硬控中止本体。可接 W 或逆时归零 |
| E-B · 时隙 | `suixing` | 13 格选点，三道长 8 格宽 1.2 格的裂缝在第 8、12、16 刻分别命中。离开交点可以躲开 |
| R-A · 逆时归零 | `yimiao` | 就绪时仅本人可见最近 60 刻的回溯曲线。施放后沿途留下 20 刻的可见警示，不重复造成伤害。施放时对轨迹 1.25 格内的敌人各造成一次 300 / 400 / 500 + 120% 总法强的魔法伤害，随后行动速度降至 40%，持续 30 刻。同维度回退 8 刻，恢复净损失的 50% / 60% / 70%。旧落点不可用时在附近寻找合法点 |
| R-B · 独立时间 | `zhongke` | 启动 8 刻，半径 7 格，持续 40 真实刻。眩晕、沉默或击退可打断启动。区域内受影响敌人和独立弹体仅保留 5% 速度 |

服务端读取[技能配置](../../src/main/resources/data/myriad/role_rework/keheng.json)和[角色实现](../../src/main/java/com/myriad/character/skills/keheng)。技能卡与导出使用同一份分段公式。每段伤害乘以 1 + min(20%, 本人最强缓时的减速比例 × 25%)。开局 Q 不自增伤。净化立即解除并提供 15 刻免疫。多位刻衡重叠时各自记录本人的命中，队友半伤只生效一次。

独立时间在防御和数值辅助之后、消费护盾之前保留每笔命中。区域结束或施法者死亡时，按先后顺序使用当时的护盾和生命。目标提前死亡会移除旧记录。预计数值只显示给有视野的施法者，不能作为击杀依据。

## 细剑与怀表

第三人称的表壳、指针和表盖跟随持表侧手臂的拳心，切换左右主手时一起换边。副手有物品时两种视角都给实际物品让位。时间剥离横扫，千瞬的两种视角共用五次短切、回拉与第六击下劈的动作节奏。独立时间启动时抬表，时间区展开后收剑回到常态。以目标处实际命中特效判断是否击中。

| 千瞬旧绑定 | 改为跟随副手 |
| --- | --- |
| ![旧版固定在身侧](../../art_source/keheng/client/watch-before.png) | ![新版随手前伸](../../art_source/keheng/client/watch-cuts.png) |

用 `MYRIAD_KEHENG_POSE_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke` 在隔离训练场采集一、三人称序列。按同一招式对照 `fp-` 和 `tp-` 前缀，重点看快速连斩时副手的位置、左右主手镜像、回溯抬表时的准星留白和收势。每次连续采帧有额外开销，不能用它判断正常帧率。

## 命中画面

时间剥离、千瞬和时隙按实际扣血、吸盾或独立时间新增记账，在目标朝向来袭位置的一面闪光。短暂的斩痕留在接触位置。回响沿原施法位置取向。时间恢复时不重复播放切割。

- 千瞬首击时虚影从施法处飞出，随后随命中闪至目标周身，刃尖亮点沿斩线移动。第六击从目标正面贯穿至背后并展开表盘。昨日回响的斩线镜向、颜色偏冷。打断本体后检查后续本体斩痕停止，已安排的回响仍按自身条件判定。
- 逆时归零沿弯道和折返移动，核对本人预览连续，落点虚影不覆盖曲线。施放后在对手视角检查整条路径，包含刻衡消失的 8 刻。
- 时隙以选点为交点向两端各延伸 4 格。两端流光向中间靠拢，抵达时沿全长裂开，弧光沿裂缝向上挑起。走出裂缝仍能看到地面开裂，只有命中目标才出现竖直斩痕。
- 在 `build/keheng-frames/` 对照 `tp-ea-front`、`tp-ea-side`、`tp-ea-cuts`、`tp-ea-finale` 和 `tp-ea-low`。低粒子保留斩线、侧弧和终击表盘。用下方双端场景查看受击者近镜头，核对 `report.json` 的 `cutsByView` 与动态画面。

训练场对照图中，千瞬与时隙按技能阶段对照，逆时归零用同一机位对照施放前后。

| 技能 | 对照 | 当前表现 |
| --- | --- | --- |
| 千瞬 | [原有斩痕](../../art_source/keheng/client/phantom-before.png) | [虚影闪击](../../art_source/keheng/client/phantom-after.png) |
| 时隙 | [原有裂缝](../../art_source/keheng/client/rift-before.png) | [八格裂缝与弧光](../../art_source/keheng/client/rift-after.png) |
| 逆时归零 | [施放前的私人预览](../../art_source/keheng/client/rewind-preview.png) | [施放后的沿途警示](../../art_source/keheng/client/rewind-cast.png) |

[旧版实机](../../art_source/keheng/client/cuts-before.png)和[终击表盘](../../art_source/keheng/client/cuts-finale.png)取自同一双端训练预设，均为本体第六击后三刻的施法者视角。两次输入节奏有差异，以千瞬自身的时刻对齐。

## 连招对照

在同一服务端运行 `keheng`。固定 20 级、400 总法强、昨日回响满阶、无额外专精、目标初始 10000 生命且零双抗、距离 4 格、静止。A 表示一次碎刻，R 表示独立时间。比较第 65 刻的实际生命差，以下结果四舍五入到 0.1。每套只输入一次普攻。

| 顺序 | 千瞬 | 时隙 | 剩余 W |
| --- | ---: | ---: | ---: |
| R Q E A | 2877 | 2691.6 | 2 |
| R Q A E | 2877 | 2691.6 | 2 |
| R A Q E | 2877 | 2691.6 | 2 |
| R W Q E A | 2877 | 2691.6 | 1 |
| Q E A | 2753 | 2567.6 | 2 |
| Q A E | 2726.5 | 2544.2 | 2 |
| A Q E | 2701 | 2515.6 | 2 |
| W Q E A | 2846 | 2660.6 | 1 |

千瞬满阶为 5 × (56 + 13% × 400) + 125 + 35% × 400 = 805。独立时间内整套为 (260 + 1.5 × (620 + 805)) × 1.2 = 2877。不开大时先用 Q 可以让后续切割和回响吃到时差优势。W 起手多消耗 36 法力和一次充能。已经在攻击距离内时，AI 优先保留撤退手段。实战需要同时考虑起手被打断、敌人离场、额外普攻时机和队友伤害折减。

## 复跑和体验

```sh
python tools/fabric/run-ci-gametests.py --offline --hero keheng
python tools/fabric/run-ci-gametests.py --offline world_time hero_action_time damage_growth cherry_hero_damage balance_damage_support training_ui yike_refraction_prisms ai_foundation
bash ./gradlew --offline exportBalanceSnapshot build
MYRIAD_KEHENG_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke
python tools/mcpfabric/dev-session.py capture-scene keheng-time --case burst
python tools/mcpfabric/dev-session.py capture-scene keheng-q
```

- `keheng_rewind` 检查弯道与折返的单次命中、缓时到期、回溯回血，以及未来预演对两个 E 分支和瞬隙充能的刷新。
- `keheng_time_theft` 保留历史过滤名，现核对八套技能、成长和法强系数。`keheng_acceptance` 检查充能、一至三格墙体、预输入、受控、回响、启动退款、回溯、预计伤害、后加盾、离场、净化、重叠区域各自结算、队友半伤和死亡清理。
- `keheng_duel` 在星穹斗场以同档困难 AI、15 级、6500 金及无数值辅助，分别对落霞、焚诀和寒泽打三局两胜。每小局交换出生侧。查看日志中的 `[K-DUEL]`，伤害为系列累计，双方生命为该小局结束时比例。
- [3v3 整局](../../tools/balance/replay/AI_MATCHES.md)使用 `--panel single --heroes keheng,rivet,luoxia,yingxiao,cendu,yike --seed 610 --builds AAAAAA --blue hard --red hard`，再用不同输出目录加 `--swap`。合成战场只用于比较指定阵容。
- [怀表源与预览](../../art_source/keheng/watch/)由 `python tools/assets/models/build_keheng_watch.py` 生成。修改衡刻后重新导出检视分件。八个图标的[母图](../../art_source/keheng/skills-v2.png)按被动 A、被动 B、Q、W、E-A、E-B、R-A、R-B 逐行排列。
- 人工复核左右手、检视中断、鼠标接管、F5 和可见观察者动作。对手分别试离场、净化、打断和躲避裂缝。队友在恢复时间前治疗或加盾，核对视野、预测、实际扣血和击杀归属。多人压测另记客户端帧时、服务端耗时和流量，真人判断操作手感、反制可读性及正式地图强度。
