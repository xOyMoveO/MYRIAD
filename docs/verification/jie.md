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

## 待人工试玩与观感确认

> 以下主观体验项依项目规范须由真人实机试玩确认，自动化测试与截图不替代人工签发：

- 第一人称长镰三段挥击、命中顿帧（40–120 ms）、左主手镜像与「掌中乾坤」检视的手感、节奏与舒适度。
- 17 条自定义音效与语音在连招、连续击杀回转与多人团战叠播下的听感与响度平衡。
- 樱隙前线 3v3 / 5v5 真人对局中的八套构筑强度、留白银环与听骨回转的实战压迫感及反制可读性。
