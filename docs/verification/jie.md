# 听虚·界（`jie`）三轮开发与交付验收

对应角色设计规格 [art_source/jie-rift/design.md](../../art_source/jie-rift/design.md)（v2.0 六轮评审确认稿），在分支 `feat/jie-three-rounds` 完成全套三轮制作并正式接入 17 英雄 / 136 候选技能阵容（角色接入时联机协议 `52`）。

## 三轮交付摘要

| 轮次 | 交付内容 | 关键实现 |
| --- | --- | --- |
| 规格归档 | 听虚·界 v2.0 规格与缺月概念参考 | `art_source/jie-rift/design.md`、`reference.png` |
| 第一轮（#369） | 训练原型、面板成长、长镰普攻、钩月、入隙双层可见性与听声 | `JieBlade`、`MoonHook`、`RiftWalk`、`JieHearing`、`JieBlockOverlayMixin`、`JieEntityVisibilityMixin`、`JieSoundMixin`、`JiePickupMixin` |
| 第二轮（#370） | 全套八条候选技能、双被动、跨层嵌套孤天/隙中隙与合缝共振 | `BoneEcho`、`SilverWake`、`MoonHunt`、`RiftBarrier`、`SolitarySky`、`FoldHeavens`、`JieState`、`JieCombat`、`EnemyHealthBars` |
| 第三轮（本轮收口） | 模型零共面重建、双面分层特效、第一/第三人称动作与法轮装饰、17 条音效/台词、HUD 状态栏与悬停卡/底图、正式服 17 英雄转正 | `generate_jie.py`、`JieView`、`JieGeometry`、`JieAudio`、`HeroGarbRenderer`、`CombatHudRoleStatus`、`ClientPreferences.JIE_COSMETICS`、`SkillHoverDetails` / `metrics.json`、`tooltip/scene/jie.png`、`GameManager` |

## 第三轮精修与问题闭环

- **模型零共面与轮廓精修**：修复 `queyue`、`queyue_haft`、`jie_garb_tail`、`jie_garb_grip` 共 630 处共面 Z-fighting，全库 352 个模型 `check_coplanar.py` 0 重叠；细化 6 片悬浮镰背、加长额前白发覆尽发际线、加厚右肩旧蓑与 3 枚稻穗、收窄 6 片残界法轮保持独立悬浮间隙、优化「掌中乾坤」空间球自发光。
- **第一/第三人称动作与左主手镜像**：`JieView` 将缺月收至右下 3/4 纵深构图，确保准星、敌方血条名牌与顶部孤天倒计时零遮挡；左主手采用无负缩放矢状面旋转镜像（`PI - yaw`），保留正向面绕序；补齐命中顿帧过期围栏（`<= 150 ms`）与 `HIT_STOP` 开关响应；`HeroGarbRenderer` 接入 `JIE_COSMETICS` 开关并将 6 片残界法轮居中对称分布于背部两侧。
- **双面分层三维特效与跨层预警**：`JieGeometry` 全部平面改为双面绕序输出，清除 `FoldHeavens`/`RiftWalk`/`SilverWake`/`SolitarySky` 中的白色 `END_ROD` 刷屏粒子；在 `AbilityMeshParticle` 为世界锚定的界归界/合缝预警包放行雾外渲染，确保对手端能清晰读取 W 归界银环与裂隙预警。
- **试玩六项实机调优（本轮追加）**：
  - **特效朝向与普攻攻速指针**：修正 `JieGeometry` `ARC` 深度轴为 `+forward`（弧形锋刃朝向目标）、`BEAM` 改用纵向 `JIE_RIFT` 空间裂痕；将 `JieBlade.remaining/total` 接入 `BasicAttackSystem` 并同步原版攻速指针。
  - **天地合缝双侧同步**：`FoldHeavens` 改为单包双侧渲染（`JieGeometry` `WALL` 同刻对称绘制左右两道合拢空间断面与中线），消除同刻双包冲突导致仅显示单侧的问题。
  - **第三人称持镰与第一人称衔接**：`queyue` 第三人称 Y 旋转修正为 `-90°`（镰刃朝前、右手握柄居中）；`JieView` 重构为 6-DOF 连续位姿插值（3.2 刻 Hermite 过渡消除连段/技能切换瞬跳）并修正横月/逆月/坠月挥向。
  - **入隙穿墙零掉血与顺滑通行**：新增 `JieWallPhase`、`JieWallPhaseMixin`（覆盖 `isInWall` 防窒息、`collide` 保留地板支撑与 0.70× 墙内阻尼）与 `JieServerMoveMixin`（服务端放行合法穿墙步进），并在 `ServerCallbacks` 拦截 `IN_WALL` 伤害，移除 20Hz `teleportTo` 抖动。
  - **横关（E2）重做**：释放后 5 秒内立即刷新普攻并将普攻化作 11 格穿透远程「弯刃镰气」（`TRAIL` 双面银紫弯刃弧 + 沿途撕空裂痕 `PILLAR`），第三击附带 30% 减速，可与破界一击叠加增宽与增伤，残留空间裂痕仍可与天地合缝触发空间共振。
- **UI/HUD 与平衡全触点**：补齐 `CombatHudRoleStatus` 界主/横关镰气/破界一击/存刀/界灭状态与槽位叠层（听骨回转闪白、W 槽余时与最后 2 秒刻度、E 槽探月续按条/横关镰气条）、8 个技能悬停卡文案与 `metrics.json`、`character.myriad.jie.desc`、512×256 技能说明底图 `tooltip/scene/jie.png` 以及 17 角色平衡快照导出。

## 近战空挥与入隙上阶

- `jie_arts` 中背对目标普攻，再立刻转身出手。空挥不启动攻速条，转身后打出第一镰，不亮第三镰提示。横关仍在镰气发射时开始恢复。
- `jie_rift` 中归界后先朝空处普攻，随后攻击 4 格外的目标。该距离超过普通外刃的 3.5 格，只有保留下来的破界一击能命中。双端复测时，关闭训练免冷却，在一个普攻间隔内完成两次点击，核对服务端目标生命和攻击者的攻速条。
- 入隙后关闭自动跳跃，只按前进，分别走过下半砖接整砖和正向石楼梯。脚底应连续上升两次，每次半格，停稳后可原地归界。直接遇到整格高差时仍按墙内 70% 速度穿行，特殊屏障仍阻挡通行。

## 探月与入隙交错

在 `jie_rift` 中复跑探月第一段后接入隙。探月的续按窗口恰好在入隙起手期间关闭，此时再次按 W，应只扣一次法力、保留一次移速加成。归界预警结束后才撤销加速并开始冷却。再次合法入隙后，前一段的期限不能清除新效果。此场景也覆盖六席 AI 对局曾触发的重复添加移速属性异常。

## 推荐构筑和 AI 决策

团队和单挑内置方案共用分支，按各自预算购点。玩家保存槽和导入码保持原有选择。

| 方案 | 被动、E、R | 前三项购点 | 关键动作 |
| --- | --- | --- | --- |
| 新手 | 留白、探月、孤天 | 力量、防御、再补力量（单挑第三项为冷却） | 归界留人，探月三段追击 |
| 主流 | 听骨、探月、孤天 | 力量、冷却、再补力量（单挑第三项为防御） | 钩月背刺后隔离目标，利用听骨收割 |
| 特色 | 留白、横关、天地合缝 | 力量、攻速、冷却 | 横关后先打出镰气，再用合缝终斩引爆最近一道裂痕 |

三套力量专精都选破甲。单挑 AI 仍会根据来伤调整防御。横关生效时拉开到约 7.5 格，常态以 2.85 格为走位目标。混搭孤天时保留当前镰气，避免换层提前清除强化。探月二段同时检查预计截停点和未截停时的完整路径。

三档沿用相同的视野规则。用无塔、无其他威胁、界满血且携带听骨和探月、对手剩余四分之一生命的接战场景检查入隙决策。

| 难度 | 7.5 格 | 9 格 | 其他判断 |
| --- | --- | --- | --- |
| 简单 | 保留 | 保留 | 优先基础连招，延后续按钩月和探月 |
| 普通 | 入隙 | 保留 | 依据已延迟的波纹和喘息调整走位，横关命中路线接合缝 |
| 困难 | 入隙 | 入隙 | 也会利用可见动作后的空隙和队友接应，预判合缝方向 |

波纹只保留采样位置，喘息只保留八方向的声音标记。两者都不能用于锁定、读取血量或补全敌方轨迹。撤退优先于追击。用 `ai_blade_policies` 检查三档输入和续招，`ai_blade_branches` 检查八套分支，`ai_foundation` 检查单挑购点和银环规避。

## 自动化验证（客观通过）

| 检查项 | 命令 | 结果 |
| --- | --- | --- |
| 确定性快检与发行包校验（9 项） | `python tools/fabric/verify-fast.py --jar build/libs/6_myriad.jar` | 9/9 PASS（资源、技能图标 136/150、命名空间、文档、352 模型 0 共面、术语、脚本路径、平衡覆盖、协议 `52`） |
| 平衡快照与正式构建 | `gradlew --offline exportBalanceSnapshot build` | PASS（17 角色、136 候选技能，`6_myriad.jar`） |
| 界专项同服并行回归 | `gradlew.bat runGameTestServer -PmyriadGameTests "-PgameTestFilter=myriad:jie_*" --offline` | 3/3 PASS。最后一个用例结束后才恢复训练模式，避免先结束的用例打断孤天和入隙。 |
| 界专项 GameTest | `python tools/fabric/run-ci-gametests.py --offline jie_rift jie_arts jie_duel` | 3/3 PASS（入隙时长/穿墙回退/归界预警/钩月；八套构筑 20 点/探月三段伤害/横关镰气与共振/留白真伤/听骨 90% 减 CD 复利、首钩击杀、短闪越线、归界抢招、月楔末刻续按；三阶孤天/竞争拒绝/10 格边界/隙中隙独立不重置原 W） |
| 阵容、UI 与特效生命周期回归 | `python tools/fabric/run-ci-gametests.py --offline roster_delivery first_group training_ui vfx_lifecycle_visibility` | 4/4 PASS（17 角色正式选角与 BP、自定义普攻路由、136 技能悬停卡与 512×256 底图、特效生命周期） |

## 隔离双端实机采集（供人工复核）

通过 `tools/mcpfabric/dev-session.py up --mode duo --arena 3v3` 驱动独立服 + `pilot` + `observer` 双真实客户端执行原生键鼠输入，完成后执行 `dev-session.py down` 确认无残留进程：

- **入隙听声与钩月**（`tools/mcpfabric/jie-rift-check.py`）：`outputs/jie-rift/20261225-155431/` — 验证 W 耗蓝入隙、对手移动脚步方位弧、观察者端归界银环/裂隙预警、同位归界破界横斩与 Q 牵引至 2.5 格外刃区。
- **双路线连招采样**（`tools/mcpfabric/jie-combat-check.py`）：`outputs/jie-combat/20261225-155442/` — 验证路线一（听骨 + 探月 + 孤天 + 隙中隙）与路线二（留白 + 横关 + 天地合缝 + 空间共振）双端冷却、位移、特效与 HUD。
- **专属检视「掌中乾坤」**：`outputs/jie-inspect/20261225-155506/` — 采集 `idle` / `raise` / `orb` / `absorb` / `redraw` 五帧序列。

## 技能范围提示与连招复测

- 探月起手显示 85° 扇面，金色刻线标出尖端增伤区。续按窗口内，移动键决定踏隙方向，无输入时沿准星水平朝向。青色箭头与法印显示轨迹和落点，橙色表示位移受限。落点周围标出近身圈和正面挥斩扇区，收月改为 3.8 格半圆。
- 横关预览随准星俯仰，射程与镰气共用障碍和孤天边界检测。天地合缝的两道金线标出终斩中线宽度。钩月起手显示月链方向，孤天举镰显示 4 格选取边界。个人预览仅发给施法者，最终伤害仍由服务端在命中时判定。
- 挂楔入隙后，在归界预警内再次输入钩月，检查已提交的探月、横关或天地合缝正常结算。月楔最后几刻提交背刺，预警不重启，到达时仍检查目标与控制状态。

## 第四轮：一三人称全姿势与全技能动作重制

- **第一人称纯无手运动学重构**：新增 `JieScythePrototype` 与 `JieContact` 并重写 `JieView`。所有动作改为基于肩侧隐含支点、二次贝塞尔握点轨道、正交 `(shaft, bladeDir)` 朝向、Hermite 接招速度继承与 `toward()` 显式柄轴低弧归位；左主手采用正交四元数矢状面镜像并附 `rotateY(PI)` 保持非对称 `-X` 弯月刃与正行列式（`det = +1`）；移除原先第一人称悬浮方块假手与检视缩没武器问题，重做纯无手「听虚 · 碎月聆音」检视（展示 24 块悬浮碎刃分离共鸣、流光与咔哒合锋）；贴刃三层刀光改由真实镰刃锚点采样并补点插值；`JieContact` 引入接触窗 `[contactOpen, contactClose]`、高频微振与陈旧回执围栏（`<= 130 ms`）。
- **第三人称双手长柄 IK 与装饰联动**：新增 `JieThirdPersonPose` 与 `JieHeldView`（接入 `WeaponBodyPose` 与 `ItemInHandLayer`）。以正交基四元数最短路径插值 + 显式柄轴校正消除横扫收势共线翻转，实现双掌贴合缺月上下握环、躯干肩轴耦合、步幅重心、疾跑斜掠拖镰、第三人称同步动态碎刃与同步检视；补齐 `HeroGarbMotion` 对 `QUEYUE` 与 `THEME_JIE = 16` 的追踪，并在 `HeroGarbRenderer.renderJie` 中让发尾、麦穗、衣摆与六片黑曜石浮环联动奔跑、急停、蓄力、爆发与决斗状态。
- **全招式动作区分（零协议变更）**：复用既有 `WeaponPosePayload.Move` 枚举将探月三段（`IAI_LOW` / `IAI_DASH` / `IAI_FINISH`）、横关展开（`BOUNDARY`）及横关远程三连镰气（`IAI_SWEEP` / `IAI_BACK` / `RECAST_LIFT`）与近战普攻、钩月背刺、孤天、天地合缝逐一区分，并将天地合缝终斩动作时序对齐第 12–16 刻空间断面合拢爆发。
- **客观验证**：新增 `JieMotionChecks`（挂载于 `myriad:jie_arts`）以 30/60/120 fps 校验全部 21 项动作矩阵有限性、正行列式、左右矢状面镜像、近裁剪安全距、准星留白、Hermite 接招/检视打断连续性、一三人称逐帧角速度连续性、接触窗与陈旧回执围栏及第三人称地面间隙；`myriad:jie_arts` / `jie_duel` / `jie_rift`、确定性快检 `verify-fast.py`、文档校验 `validate_docs.py` 与完整 `./gradlew build` 均客观通过；隔离训练场 `MYRIAD_JIE_CAPTURE=1` 采集完整一三人称序列帧供人工复核。

## 待人工试玩与观感确认

> 以下主观体验项依项目规范须由真人实机试玩确认，自动化测试与截图不替代人工签发：

- 第一人称长镰三段挥击、全技能差异化动作、贴刃三层刀光、命中顿帧、左主手镜像与「听虚 · 碎月聆音」检视的手感、节奏与舒适度。
- 第三人称双手持镰姿态、疾跑拖镰、全技能动作衔接、动态碎刃与黑曜石浮环装饰联动在多人视角下的观感与可读性。
- 17 条自定义音效与语音在连招、连续击杀回转与多人团战叠播下的听感与响度平衡。
- 樱隙前线 3v3 / 5v5 真人对局中的八套构筑强度、留白银环与听骨回转的实战压迫感及反制可读性。
