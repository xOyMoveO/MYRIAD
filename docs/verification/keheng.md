# 时律·刻衡的缓时边界、擦弹窃时与终刻贯穿验收

对应 [#264](https://github.com/xOyMoveO/MYRIAD/issues/264)（关联 [#164](https://github.com/xOyMoveO/MYRIAD/issues/164)、[#198](https://github.com/xOyMoveO/MYRIAD/issues/198)、[#92](https://github.com/xOyMoveO/MYRIAD/issues/92)）。保留现行数值、法力、冷却、命中、视野与控制规则，平衡快照 `rulesSha256` 与基线 `5e46bf80` 一致（`96d10c93a299ca36b1a8fb6f307ae6f58f9ada4f8d99cff96f414f4ce3a4275b`）。

## 核心精修内容

- **第一段（细剑、窃时与时痕）**：提取纯运动学 `KehengRapierPose`（低位蓄势 → 前刺 → 刃尖停顿 → 低位外展回腕复位），支持 30/60/120fps 采样、准星留白、矢状面左主手镜像与经服务端确认的单次 60ms 命中顿挫围栏；第三人称 `WeaponBodyPose` 补齐 `Move.LINE` 朝向锁定；普攻挥空仅播轻风声并画窄线，命中在目标前表面与剑尖相接并播独立击中声；目标侧以 360° 可读的 3 槽缺口刻度区分 1/2/3 层，5 秒自然到期无爆音与爆裂；本人侧 `CombatHudRoleStatus` 分列「窃时回转」与「移速 +15%」，且不再被随行秒域覆盖。
- **第二段（迟针校准与错拍步擦弹）**：Q 0.20 秒起手增加可按实例取消的发光实体针尖预警；穿己方缓时域时由 `KehengTimeFields.fieldEntryPoint` 精确求交界点并从交界起按校准弹速推进至 15 格；W 起点 2 格残圈改用随 1.5 秒倒计时递减的稀疏刻线且不发伤害脉冲；`AbilityRuntime.ActiveFlight` 按 `lastMoveTick` 保留每刻起止位与飞行朝向，修复 `ArrowActionTimeMixin` 位移后同步与迎面相对扫掠擦弹，缓时弹体改用沿飞行方向变密的连续轨迹，擦弹用贴刃短鸣与侧掠闪光区分于碎弹断轨。
- **第三段（固定域、随行域与终结）**：E-A 0.45 秒四节点预警与外环连线强化，成阵刻发射独立冲击环与持续减速区分；固定域与碎弹音效改用 `KehengAudio.playAt` 落位实际坐标，多弹同碎合并单次复合音效防止重复音；`KehengVisuals.send` 按锚点/世界坐标可见性过滤，保证受标记目标与域边对手可见同时防迷雾泄露；R-B 蓄势通道标出 14×3.6×3 截墙高度与端门，计数碎弹附带 2.5 格原位溅射环。

## 自动化复测

运行以下隔离专项与全仓快检（均核实 `build/reports/fabric-gametest.xml` 匹配数与通过数）：

```sh
python tools/fabric/run-ci-gametests.py --offline --hero keheng
python tools/fabric/run-ci-gametests.py --offline hero_action_time vfx_lifecycle_visibility
python tools/fabric/verify-fast.py
./gradlew --offline exportBalanceSnapshot build
```

- `keheng_acceptance`（9 条验收通道 + `KehengViewChecks` + `KehengVisualChecks`）：
  - **第一人称与特效几何**：30/60/120fps 细剑四阶段、准星留白、矢状面左手镜像、60ms 命中顿挫与陈旧回执围栏、正常/低粒子缺口刻度区分、W 残圈稀疏刻线倒计时、Q 针尖预警取消、方向性缓时轨迹、擦弹/碎弹分离与 R-B 3 格通道高度。
  - **第一段**：挥空/命中分离、剑尖接触点、0.95 格邻近目标零扫击；未缓/己缓/破招双倍、0.5 秒 ICD、5 秒自然到期零爆音与零爆裂、冷却回转与移速分离缓冲；恒步首次入域（156 盾）、与错拍步（39.5 盾）分源核算、2 秒续盾回蓝 ICD、离域前后 50 魔伤等值对照、跨 8 秒（160 刻）真实冷却再入域复触。
  - **第二段**：Q 0.20 秒针尖预警、直射 12 格 vs 穿域 15 格交界校准、针穿域/目标在域内/二者同时三对照、单体缓时不减速已发箭矢；W 残圈零伤害脉冲、1.45 格迎面相对扫掠擦弹、2.05 格与未缓时弹拒绝、擦弹后箭矢继续飞行离域。
  - **第三段与异常**：E-A 成阵冲击环、隔墙/楼上楼下/3.4 格与 3.65 格边缘倍率；E-B 随行平移、禁锢中主动取消、自然收尾 4 弹全毁计 3 盾（60 盾）；R-A 行动 0.35 与弹体 0.40 独立倍率、6 跳与每 2 跳时痕、提前离域箭恢复 1.0；风墙阻 Q、八套构筑全校验与换角清理。
- `keheng`、`keheng_time_theft`、`calibration_keheng`、`roster_a`、`hero_action_time`、`vfx_lifecycle_visibility` 全部通过。

### R-B 终刻贯穿 0 / 1 / 4 / 5 枚弹与时痕对照（Lv20, S=30, R-B 1 阶）

以下数据来自 `keheng_acceptance`（Lane 7）与 `keheng_time_theft`（Lane 7）服务端实测，并已同步更新 [#198](https://github.com/xOyMoveO/MYRIAD/issues/198) 离线回放适配（`tools/balance/scenarios/combos/keheng.json` 与 `tools/balance/calibration/combo_calibration.py`，32 组终局组合与 `penetration_{0,1,4,5}_proj` / `penetration_3_marks` 脚本场景全绿，分别建模主斩增幅上限、实际碎弹事件、逐弹溅射与时痕处决）：

- 服务端实测（基础主斩 `370.5`，每枚增伤 `+15%` 上限 4 枚 `+60%`，原位 2.5 格溅射 `46.0`/枚，时痕处决 `51.6`/层）：

| 场景 | 域内敌弹 | 实际碎弹数 | 计入增幅/溅射数 | 目标预置时痕 | 实测主斩＋处决伤 | 碎弹音效数 | 斩后时痕 |
|---|---:|---:|---:|---:|---:|---:|---:|
| 0 弹常规 | 0 | 0 | 0 | 0 | 370.5 | 0 | 1（窃时补挂） |
| 1 弹破招 | 1 | 1 | 1（+15%） | 0（蓄势中） | 426.08 | 1 | 2（破招双倍） |
| 4 弹满增幅 | 4 | 4 | 4（+60%） | 0 | 592.8 | 1 | 1 |
| 5 弹超上限 | 5 | 5（全销毁） | 4（+60% 上限） | 0 | 592.8（+4 道 2.5 格溅射环） | 1（防重复音） | 1 |
| 纯近战 2 层 | 0 | 0 | 0 | 2 | 473.7 | 0 | 0（已消耗） |
| 纯近战 3 层 | 0 | 0 | 0 | 3 | 525.3 | 0 | 0（已消耗） |

## 八套构筑对照表（Q 迟针 / W 错拍步固定）

| P | E | R | 自动化学习与施法 | 客户端渲染烟测与取景 | 樱隙前线真人 3v3 |
|---|---|---|---|---|---|
| A 窃时错拍 | A 迟界 | A 一秒之外 | `keheng_acceptance` 通过 | `MYRIAD_KEHENG_CAPTURE=1` 已采帧 | 待真人实测 |
| A 窃时错拍 | A 迟界 | B 终刻贯穿 | `keheng_acceptance` 通过 | 共用四维度渲染烟测通过 | 待真人实测 |
| A 窃时错拍 | B 随行秒域 | A 一秒之外 | `keheng_acceptance` 通过 | 共用四维度渲染烟测通过 | 待真人实测 |
| A 窃时错拍 | B 随行秒域 | B 终刻贯穿 | `keheng_acceptance` 通过 | 共用四维度渲染烟测通过 | 待真人实测 |
| B 恒步 | A 迟界 | A 一秒之外 | `keheng_acceptance` 通过 | 共用四维度渲染烟测通过 | 待真人实测 |
| B 恒步 | A 迟界 | B 终刻贯穿 | `keheng_acceptance` 通过 | 共用四维度渲染烟测通过 | 待真人实测 |
| B 恒步 | B 随行秒域 | A 一秒之外 | `keheng_acceptance` 通过 | 共用四维度渲染烟测通过 | 待真人实测 |
| B 恒步 | B 随行秒域 | B 终刻贯穿 | `keheng_acceptance` 通过 | `MYRIAD_KEHENG_CAPTURE=1` 已采帧 | 待真人实测 |

## 客户端渲染烟测与采帧

设置 `MYRIAD_KEHENG_CAPTURE=1` 运行 `runClientRenderSmoke -PmyriadGameTests`（或 `dev-session.py smoke`）：

- 四维度（`minecraft:overworld`、`myriad:arena_3v3`、`myriad:lobby`、`myriad:training_ground`）真实 OpenGL 渲染帧通过，无 `RenderPass` 或着色器异常。
- 在隔离训练场采集 13 帧（输出 `build/keheng-frames/`）：右主手待机/点刺/停顿/回腕复位、真左主手镜像点刺、Q 起手实体针尖与 HUD 分列条、E-A 预警/激活、R-A 穹层展开与合拢、E-B 随行域、R-B 14×3.6×3 通道与贯穿光束。

## 待人工与真人实战验收（客观未代签）

以下条目不以自动化或离线截图代签，需真人实机复核：

- [ ] 樱隙前线配对版本、同机同画质的真人 3v3 实战与帧时间采样（记录域内行动/弹体倍率、窃时次数、冷却回转、碎弹盾、主斩、逐弹溅射与印记追加，按 [#92](https://github.com/xOyMoveO/MYRIAD/issues/92) 区分爆发、持续输出、控制与有效支援，全阵容汇总归 [#198](https://github.com/xOyMoveO/MYRIAD/issues/198)）。
- [ ] 双视角同步带声实录与静音读招：确认对手在静音下可提前识别 Q 针尖、E-A 四节点预警与 R-B 截墙通道，带声时可凭听感区分挥空、命中、贴刃短鸣擦弹与碎弹断轨。
- [ ] 第一人称细剑手感、顿挫节奏、近身准星与头顶血条遮挡观感，以及远近、明暗、低粒子下的视觉舒适度。
