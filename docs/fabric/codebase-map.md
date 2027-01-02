# 万象 MYRIAD 目录索引与组织规范

[诸界降临制作索引](../design/realmfall/README.md)的守望者、巨型天穹神像、五野、浮星石与远城钟楼资产由 [build_sky_belfry.py](../../tools/assets/models/build_sky_belfry.py)、 [build_sky_warden.py](../../tools/assets/models/build_sky_warden.py)、[build_sky_statue.py](../../tools/assets/models/build_sky_statue.py)、[build_sky_camps.py](../../tools/assets/models/build_sky_camps.py) 和 [build_sky_stone.py](../../tools/assets/models/build_sky_stone.py) 生成，离线资料生成器位于 [tools/realmfall/](../../tools/realmfall/)，duo.py 运行双端独立服试验，skyline.py 核验四档预警与重连，dive.py 核对鲸落海潜水与减压，aperture.py 验证驿门视窗与射击，role_samples.py 核对导入日志、配对战报和客户端主手记录，rebuild.py 汇总决策、角色、资产和任务。matches.py 用两图发行包复跑隔离六 AI 换边面板，audit_matches.py 离线交叉核对。

先按目录名或入口类搜索本页。例如 `rg 'game/ai/|AiMacroPlanner' docs/fabric/codebase-map.md`。按角色查技能、网络包和专项用 `python -B tools/fabric/code-nav.py hero <id>`。另见 [Java 导航与只读查找](mc26-3-gotchas.md) 和 [角色开发手册](character-touchpoints.md)。

---

## 1. 主源码目录（`src/main/java/com/myriad/`）

| 子目录 | 职责 |
| --- | --- |
| `.` | 模组入口与配置（`Myriad`、`MyriadClient`、`Config`、`ServerCallbacks`） |
| `character/` | 角色枚举、技能注册/分支/成长与专精定义，逐点构筑 `BuildOrder` 与推荐表 `HeroProgression` |
| `character/ability/` | 通用施法运行时、特效撤销与到期（`AbilityVisualLifetime`）、选点、局部缓时 `ActionTime`、充能、通用模型/材质原语 |
| `character/skills/<id>/` | 各角色技能、专属状态与特效，入口为各包的 `*Rework.bind`。双生副身寻路和跑跳见 `huzuo/PartnerRoute`、`PartnerStride`。ID 见[角色对照](../协作开发与内部命名.md#角色显示名与内部-id) |
| `combat/` | 普攻、弹体、命中与结算。棱镜与路障按攻击来源累计等效次数见 `DeviceDurability`。查 `DamageCalc`、`DamageEventSystem`、`IncomingDamage`、`CombatImpactFeedback` |
| `combat/effect/` | 控制状态、沉默、冰冻、击退缓冲、风墙、吸血、死亡回放 |
| `player/` | `PlayerCues` 按观察权限分发用药与回城声画。玩家数据与附件、生命周期编排、逐刻更新、生命/护盾、升级与初始构筑 |
| `game/duel/` | 星穹斗场。已锁定的房间名单接入 `DuelLobby`，整场与回合 `Duels`、`DuelSeries`，场地、构筑、局部时钟、战斗、AI、战报与离线补发 |
| `game/` | 离线结算补发 `ReportOutbox`、对局总控、活局与冻结席位同步（`GameManager.rosterView`）、规则、队伍、节奏、全局平衡、助攻、提醒与原版会话恢复 |
| `game/ai/` | 真人控制权和恢复等待 `MatchControl`、AI 席位、选角、请求、生命周期与遥测。侧击计划和命中角度的离线记录见 `FlankTelemetry`。隔离整局的刷新、接敌与经济回执见 `JungleLedger`。分支选择见 `tactics/AiBranches`，局部配合及信号见 `tactics/AiIntent`。查 `AiHeroPool`、`AiActionGateway`、`AiMatchRuntime` 和 [AI 整局记录](../../tools/balance/replay/AI_MATCHES.md#小野和中野) `AiMatchTelemetry` |
| `game/ai/engine/` | 感知、导航与微操。清野走位见 `AiCampFootwork`，查 `AiPerceptionBuilder`、`AiNavigator`、`AiBrushRoutes`、`AiScouting`、`AiMicroEngine`、友方效果与拾取 `AiAllyEffects` 和 `AiBenefitMovement`、回城和守塔判断 `AiDefense` 及 `AiSchedulerBudget` |
| `game/ai/macro/` | 不依赖游戏对象的[团队联合决策](../design/joint-macro.md)。`JointPlanner` 枚举席位组合，按时窗复核收益、风险和替代行动，`Value` 为可替换的估值接口，`ObjectiveTiming` 比较抢野和推进双方的到达时间 |
| `game/ai/tactics/` | 分工与角色策略。查 `AiTeamOrders` 的延迟观测、`AiAllocation` 的候选、`AiEngagement` 的局部交战与到场预测、`AiCampPressure` 的营地时间预测、交换与推进、`MacroSamples` 的训练样本、`AiMacroPlanner` 的执行、`AiTeamCoordinator` 的战况、`AiInterception` 的侧翼截击、`AiHardTrade` 的困难档接战、`AiInvasion`、`AiBrushAmbush`、`AiPressureShot`、双生指令 `AiTwinOrders`、`AiHuzuoPolicy`、`AiHeroCombatRouter`、`AiProgressionManager` 与 `BuildAdaptation` |
| `game/realm/worlds/` | 诸界隔离场景契约 RealmScene，TrialGround 安装双图场地，RealmTrial 校验席位、交互与实体跟踪权限，TrialPilot 处理导航，鲸海至归墟各自实现机关。WorldbearerCrossing 处理苍夔前足的原比例接触、升降和背城交接。入口见[试验记录](../design/realmfall/verification/trials.md) |
| `game/realm/exploration/` | 个人图鉴进度 RealmJournal 与本地文件 JournalFile |
| `client/gui/realm/` | 标题与大厅可开的 RealmJournalScreen、星图 RealmChart、试验见闻 RealmJournalClient |
| `game/realm/` | 诸界降临运行时和场地恢复，入口 `SkyLiveSession`。倒悬天都的房间变体、分批开放、强化岛群、天庭探索分别见 `RealmWorldChoice`、`SkyAccess`、`SkyAwakening`、`SkyCourt`。个人对白见 `SkyStory`，分层弹道见 `SkyGravity` 和 `SkyProjectileGravityMixin`。时序与双图回归见[验证手册](../design/realmfall/verification/trials.md) |
| `game/arena/` | `MapSight` 与 `MapFog` 分别负责战术地图收件权限和地形采样。云铸峡地形契约 `CloudforgeLayout`、开山与事件 `CloudforgeEvents`。战区配置、地图/设施编辑、区块管理、视野、野怪、补给、防御塔视野与建筑方块 |
| `game/lane/` | 兵线与防御塔 `LaneSystem`、实体区块 `CombatChunks`、寻路 `NpcNavigation`、视野 `VisionSystem` 和 `BrushSight` |
| `game/lobby/` | 房间服务 `MatchRooms`、席位及请求 `WaitingRoom`、房主资格 `RoomPolicy`、大厅导航和选角同步 `QueueLobby`、观战与返回大厅（`MatchSpectators`）、分模式回城引导（`RecallSystem`）、安全区、大厅实体/星盘、早退重开与全量重置 |
| `game/intro/`、`client/intro/` | [万象初境](../verification/first-realm.md)的临时世界、课程、协作、试炼档案和本地界面。内置数据位于 `data/myriad/intro/` |
| `game/training/` | 训练场地图、模式、动作、假人与指南 |
| `game/signal/` | [团队信号](../verification/tactical-signals.md)、轮盘与战术地图。查 `SignalChoice`、`SignalWheelGeometry`、`TeamSignals` |
| `integration/` | 次元之界（Zero Realm）的 Java 核心接口（`RealmGameCore`）、逐人接入、会话归属、重连与退出恢复（`RealmSession`） |
| `command/` | `/myriad` 命令树（地图配置、对局管理、玩家动作） |
| `item/` | 自定义武器物品类（`GuixiaBowItem`、`ShuoSwordItem` 等） |
| `registry/` | 物品、方块、实体、属性、粒子、音效与创造标签注册 |
| `network/` | 房间请求和快照 `RoomProtocol`、联机协议版本、编解码、收发通道与战斗快照构造，`BattleSnapshots` 控制每位观察者的同步与心跳，`HudAttributeKeys` 编解码属性，`HeroSkinSync` 同步真人角色皮肤，`MinimapProjection` 负责四角标定的正反投影 |
| `network/payload/` | 全部 C2S/S2C `*Payload` 与请求载体（同质内聚包） |
| `mixin/common/` | 服务端/双端通用 Mixin，含大厅与训练场空刷怪表检查 `EmptySpawnMixin`（对应 `myriad.mixins.json` 的 `mixins`） |
| `mixin/client/` | 客户端 Mixin，对应 `myriad.mixins.json` 的 `client`。过场转向拦截见 `ScriptedTurnMixin` 和 `client/input/ScriptedView`。原生控件外观查 `Astral*Mixin`。界面术语的光标定位与文本标记见 `TermScreenMixin` 和 `TermLineMixin` |
| `client/duel/` | 1v1 入口、盲选、观战、HUD、看台、司仪和战报。备战页见 `client/gui/lobby/DuelBuildScreen` |
| `client/` | 客户端全局状态、准星反馈 `HitFeedback`、对局音乐 `MatchBgm`、皮肤与信号 |
| `client/audio/` | 双语司仪与抢占规则 `InterfaceAudio`、`AudioPolicy`，界面与场景声音 `PanelAudio`、信号音与字幕 `SignalAudio`。[音频制作与验收](../../art_source/interface-audio/README.md) |
| `client/integration/` | 次元之界客户端参与态入口与设置可见性（仅客户端环境加载） |
| `client/hud/` | 技能分行与术语解释见 `SkillTextFormatter`、`TermHints`。战斗 HUD 与布局查 `HudOverlay`、`BattleScore`、`HurtArcs`、`TacticalBeltOverlay`、`RealmLocationHud` |
| `client/overlay/` | 战术地图 `TacticalMapOverlay`、信号 `SignalGuidance`、击杀播报 `KillAnnouncementOverlay`（横幅与书法标题见 `KillBannerArt`）与战绩 `MatchTabOverlay` |
| `client/gui/` | 训练、补给、个人设置 `ClientOptionsScreen`、地图设置 `MapOptionsScreen` 与赛后结算 `MatchResultsScreen` |
| `client/gui/astral/` | 原生界面接管、九宫格、启动与重载界面。查 `Astral`、`Opening`、`Dropdown`。单人存档与内置地图创建查 `WorldBrowser`、`WorldPresets` 和 `BundledWorld` |
| `client/gui/polish/` | 万象面板 `PanelScreen`、确认层 `ActionReview`、控件 `PolishControls` 和 [ButtonSkin 图集](../../art_source/interface-polish/buttons/README.md) |
| `client/gui/lobby/` | 大厅、组队、邀约与训练。战术腰带与双生轮盘见 `TacticalSupplyWheel` 和 `TwinWheel`。查 组队 `PartyScreen`、房间 `RoomScreen`、邀请与管理的玩家名选择 `RoomPlayerPicker`、席位图标 `SeatMarks`、逐席配置 `RoomEditor`、个人方案 `RoomPresets`、回执与唤醒 `RoomClient`、`TrainingConsole` 和 `HeroArchiveScreen`。三套推荐及逐级路线见 `HeroPlans`，个人槽见 `HeroJournal` |
| `client/gui/choice/` | 界枢与备战。查 `FirstGroupScreen`、`HubOrder`、`StructuredDetailView` 和 `BattleHub`。本局构筑选择见 `BuildPanel`，报价见 `BuildSteps`，逐笔执行见 `BuildApplication`，单按打开与双击直接应用见 `HubBinding` |
| `client/input/` | 冲刺、跳跃、普攻缓冲、角色输入、地图手势 `TacticalMapInput` 与按键向导 `SkillKeyGuide` |
| `client/render/` | 异化补给与巡灯见 `CloudforgeOverlay` 和[舱灯模型生成器](../../tools/assets/models/build_sky_events.py)，天都预警与分层标记 `SkyView`、天庭与复苏演出 `SkyMemoryView`、天都分层特效 `SkyEffects` 与[图集生成器](../../tools/assets/vfx/generate_sky_vfx.py)，鲸落海潮位和个人压力 `TideView`，万门驿的定向视窗 `GateWindow`，天地倾覆的支撑面镜头 `InversionView`，苍夔逐件裁剪 `WorldbearerRender`，巡天岛插值、可见持核者标识、守望者交互和预警 `SkyBattleView` 与 `RealmFramePayload`，`RealmWire` 和 `RealmReceiver` 复核提示顺序，`RealmMapLayer` 做分层投影，云铸峡闸门、事件和留影 `CloudforgeOverlay`，常驻小地图头像与人数 `MapPortraits`、投影布局 `MapLayout`、地图绘制 `MapDetails` 与 `MinimapOverlay`、营地微光 `CampMotes`、战雾与草丛 `MapFogLayer`、`TacticalBrushRenderer`，[头顶血条](../design/overhead-health-bars.md)、第三人称装饰 `HeroGarbRenderer`、大厅展示 `HeroStageGarb`（骨架来源见 `HeroStage`） 和玩家及 AI 皮肤 `AiHeroSkins` |
| `client/state/` | 视野与插值 `MapKnowledge`、`MapMotion`，个人设置 `ClientPreferences`、击杀播报 `KillFeed` 和角色状态 |
| `client/particle/` | 通用网格粒子、轨迹、材质与动画；`VfxSheetLayers` 负责大型角色专属翻书与复用物品贴图的独立懒加载层。角色特效从对应技能包追踪 |
| `client/platform/` | 客户端输入/视角/渲染适配薄层 |
| `client/firstperson/` | [第一人称公共运动学](../adr/0009-first-person-weapon-kinematics.md)、握点与镜像。地面步幅与第三人称持械分派见 `WeaponBodyPose`。听虚·界查 `JieView`，殷蛰查 `QianyaView` |
| `client/firstperson/blade/` | 刀剑动作。凌渊查 `JadeSwordView`；居合·朔一三人称带鞘/出鞘运动学、实时三轴镜头反馈、双态机制检视、12 px 腰枢轴骨骼绑定、腰焊佩鞘与拳心持刀查 `ShuoBladeCamera`、`ShuoBladePoseTracker`、`ShuoMotion`、`ShuoRig`、`ShuoView`、`ShuoHeldView`、`ShuoHeldLight`（`ShuoBladeMotionChecks`，`ShuoSheathedGripChecks` / `ShuoScabbardChecks` / `ShuoBladeFollowChecks` 保留兼容）；天刑一三人称共享姿态与持握查 `ThunderBladePoseTracker`、`ThunderBladeKinematics`、`ThunderBladeView`、`ThunderBladeHeldView`（`ThunderBladeMotionChecks`，旧原型 `TianxingSwordPrototype` 保留兼容）；赤霄一三人称重刀运动学、世界镜头反馈与 12 px 骨骼持刀查 `WarBladeCamera`、`WarBladePoseTracker`、`WarBladeKinematics`、`WarBladeHeldView`、`WarBladeView`（`WarBladeMotionChecks`，旧入口 `WarSpiritHandView` 保留兼容路由） |
| `client/firstperson/dagger/` | 夜影一三人称共享姿态与持握查 `ShadowDaggerPoseTracker`、`ShadowDaggerKinematics`、`ShadowDaggerView`、`ShadowDaggerHeldView`（`ShadowDaggerMotionChecks`）；渡卫·岑渡量潮枪一三人称奔跑低持、实时世界镜头反馈、全技能姿态、12 px 精确腰枢双持骨骼与披风绳穗联动及 F5 检视查 `CenduSpearCamera`、`CenduSpearPrototype`、`CenduSpearContact`、`CenduMotion`、`CenduSpearView`、`CenduHeldView`、`CenduDetails`（`CenduSpearMotionChecks`，`CenduSpearViewChecks` 与 `CenduGripChecks` 保留兼容）；双生一三人称查 `OperaView`、`OperaPoseTracker`、`OperaKinematics`、`OperaHeldView`，副身查 `client/render/OperaRenderer`，实际判定和特效查 `huzuo/OperaCues`、`OperaGeometry`（`OperaMotionChecks`、`TwinChecks`） |
| `client/firstperson/heavy/` | 重武与长兵。铆钉查 `RivetWeaponView`；焚诀一三人称重刀奔跑低持、实时镜头反馈、12 px 腰部骨骼持刀与炉铠装饰联动查 `FlameDaoCamera`、`FlameDaoPoseTracker`、`FlameDaoView`、`FlameHeldView`（`FlameDaoMotionChecks`，旧 `FlameDaoMotion`/`FlameDaoRig`/`FlameDaoContact`/`FlameSlashMotion`/`FlameStepMotion`/`FlameSkillMotion` 保留兼容） |
| `client/firstperson/ranged/` | 落霞弓、伊珂、刻衡、天刑雷剑和奇诺步枪。落霞一三人称运动学、世界镜头反馈与 12 px 骨骼持弓查 `LuoxiaBowPrototype`、`LuoxiaBowCamera`、`LuoxiaBowPoseTracker`、`LuoxiaBowHeldView`、`LuoxiaBowView`（`LuoxiaBowMotionChecks`）；伊珂一三人称光轨炮运动学、世界镜头反馈与 12 px 骨骼端炮查 `YikeCannonCamera`、`YikeCannonPoseTracker`、`YikeCannonHeldView`、`YikeWeaponView`（`YikeCannonMotionChecks`）；时律·刻衡细剑一三人称奔跑低持、实时镜头反馈、全技能姿态、12 px 腰部击剑骨骼握持、F5 检视与擒纵服饰联动查 `KehengRapierCamera`、`KehengRapierPoseTracker`、`KehengRapierPose`、`KehengView`、`KehengHeldView`（`KehengRapierMotionChecks`，`KehengViewChecks` 保留兼容）；另查 `ThunderSwordView`、`OrbitRifleView`。奇诺操控终端动作见 `OrbitHeldView`，接管视角与本体输入见 `client/state/RemotePilot` |
| `client/firstperson/hand/` | 法器、阵旗、手势与补给。查 `FrostStaffView`、`HerbStaffView`、`SpiritBellView`、`WarSpiritHandView`；玄阵·墨尘阵旗一三人称奔跑低持、实时镜头反馈、12 px 腰部立幡骨骼握持、F5 检视与符幡服饰联动查 `InkBannerCamera`、`InkBannerPoseTracker`、`InkFlagView`、`InkHeldView`（`InkBannerMotionChecks`，旧 `InkHandMotion`/`InkHandRig`/`InkHeldPose`/`InkHandEffects` 保留兼容） |

---

刻衡的战斗状态、区域计时和技能判定见 `character/skills/keheng/`。怀表由 `client/firstperson/ranged/KehengWatch` 绘制，第一人称取 `KehengRapierPose.watchFrame`，第三人称取 `KehengHeldView.watchArmLocalMatrix`，生成入口为 `tools/assets/models/build_keheng_watch.py`。静态目标回放见 `tools/balance/calibration/keheng_calibration.py`，双 AI 换边见 `game/duel/KehengDuelChecks`。

## 2. GameTest 目录（`src/gametest/java/com/myriad/`）

| 子目录 | 职责 |
| --- | --- |
| `game/` | GameTest 总入口与通用测试辅助（`MyriadGameTests`、`GameTestArena`、`GameTestTicks`、`GameTestSounds`） |
| `game/ai/engine/` | `AiCampFootworkChecks` 验证躲前摇、近远程间距和回营边界。 |
| `game/ai/tactics/` | `RaidOpponent` 模拟持续反野，`AiCampPressureChecks` 验证拦截、换野与撤销，`AiAllocationChecks` 验证补给窗口、观察权限与估值接口。`AiLaneEconomyChecks` 核对 AI 在升级阶段和满级后对兵线和营地收入的估算，与 `ai_strategy` 同跑 |
| `game/duel/` | 1v1 赛制、房间准入、局部暂停与整场集成测试。双 AI 三局两胜及回合重配见 `DuelExperiment`。场地、构筑、AI 和战报的专项检查见 `game/match/Duel*Checks` |
| `game/match/` | 房间准入、接管与恢复见 `MatchRoomChecks`、`AiLobbyArbitrationChecks`。诸界降临隔离验证见 RealmfallChecks、RealmRunChecks、RealmLifecycleChecks、RealmSeatChecks、RealmDuoChecks、RealmCrossingChecks、WorldbearerStrip、RealmTerrainChecks、SkyApproachChecks、SkyShuttleChecks、SkyWindChecks、SkyCampChecks、SkyCityChecks、SkyGardenChecks、SkySightChecks、SkyEncounterChecks、SkyBattleChecks、SkyDropChecks、RealmSpaceChecks、RealmControlChecks、RealmTransitChecks、RealmRecoveryChecks、RealmWireChecks、RealmHeroChecks、RealmHeroActionChecks、RealmJournalChecks、SkyHuntChecks、SkyAwakeningChecks、SkyPilotChecks、RealmMatchTrial、TrialGroundChecks、TrialRetreatChecks 及分世界专项。对局、大厅、训练与 AI 回归。角色分支与正式输入检查见 `AiPolicyFixture`，双生固定靶连招、构筑和难度对照见 `TwinRotationChecks`，手动两营转场、结算与控制反制见 `TwinControlChecks`。查 `TeamExperiment` 的六席构筑和投入节点、`AiFullMatchChecks` 的自然整局及整服逐刻统计、`AiMirrorFixture` 的六席等值对照、`AiMixedFixture` 的真人席位脚本、`AiFoundationChecks`、`AiPerceptionChecks`、`AiStrategyChecks`、`AiFrontlineChecks`、`AiJungleTacticsChecks` 的反野与双图截击、[樱隙兵线](mc26-3-gotchas.md#樱隙兵线回归) |
| `game/battlefield/` | 兵线、防御塔、野怪、樱谷地图与建筑检查 |
| `game/combat/` | 通用战斗、控制、普攻、弹体、技能框架与特效回归。`combat_feedback` 中的 `HitFeedbackChecks` 验证盾血归集、可见性、优先级、编解码与回退 |
| `game/balance/` | 伤害、成长、经济与阵容受压。查 `RosterPressureChecks`、`PressureTrial`、`PressureRotation` |
| `game/hero/fenjue/`、`shuo/`、`tianxing/`、`yingxiao/` | 测试文件 ≥5 个的角色独立专项目录 |
| `game/hero/casters/`、`ranged/`、`vanguard/`、`roster/` | 按定位或批次归组的专项与阵容回归。`casters/QingluoPressureChecks` 在 `qingluo_zone_ult` 内比较持续集火和借命透支，`game/balance/QingluoPressure` 比较 12、20 级同预算的 40 组受压场景 |
| `client/` | 客户端检查与渲染烟测。界面分行、输入校验及布局文件见 `gui/UiReviewChecks`，合成训练交互见 `gui/lobby/UiReviewCapture`，动态冷却见 `FullHubCapture`。全员跑姿与对空攻击采样查 `RosterMotionCapture`。另查 `MyriadClientChecks`、`BattleSevenClientChecks`、`TowerHudCapture`、`InteractionCapture` 和各角色 `*VfxCapture` |
| `client/gui/polish/` | 面板、主题与异步操作检查。控件样张见上级目录 `PanelGallery` |
| `client/gui/lobby/` | AI 席位编辑与图鉴检查，查 `AiEditorCapture`、`ArchiveDiagramChecks`。大厅展示首帧与换角见 `LobbyModelChecks` |
| `client/hud/` | `XpArcChecks` 核对经验弧批处理的顶点、颜色和绘制次序 |
| `client/audio/` | `PanelAudioChecks` 核对显式界面声音路由、优先级和去重 |
| `client/gui/astral/` | 原生存档列表、封面、搜索与旧配置检查（`WorldLibraryChecks`），樱隙双梯、云铸峡登岛与破环实测（`AiEncounterCapture`），十界客户端提示和输入复测（`RealmSceneCapture`），内置地图、同名创建与异常归档检查（`BundledWorldChecks`） |
| `client/firstperson/` | 第一人称武器姿态、轨迹、接触与手势检查。长矛双掌净空查 `CenduGripChecks`，听虚·界一三人称 30/60/120 fps 运动学、连续性、镜像与顿挫围栏见 `JieMotionChecks` |
| `gametest/mixin/` | 测试专用 Mixin。`MirrorRosterMixin`、`MirrorLevelMixin`、`MirrorWalletMixin` 仅为隔离对照统一出生角色、等级上限和可消费余额 |

---

### 按场景查验收记录

- AI [友方增益](../verification/ai-ally-benefits.md)、[技能规避](../verification/ai-skill-avoidance.md)、[实图短场景](../verification/ai-match-v1.md#樱隙前线短场景)、[性能诊断](../verification/ai-match-v1.md#五席性能诊断)与[预算调节](../verification/ai-match-v1.md#按服务器负载调节规划)。
- 对局[接敌与脱节](../research/ai-team-decision.md#复验与取舍)、[阵容对照](../../tools/balance/replay/AI_MATCHES.md#十种三人对阵)。
- 角色专项见[夜影](../verification/yingxiao.md)、[墨尘](../verification/xuanchen.md)、[云笙](../verification/yunsheng.md)、[刻衡](../verification/keheng.md)、[伊珂](../verification/yike.md)、[落霞](../verification/luoxia.md)、[界](../verification/jie.md)、[殷蛰](../verification/yinzhe.md)。

## 3. 工具目录（`tools/`）

| 子目录 | 职责 |
| --- | --- |
| `fabric/` | [快检与代码导航](mc26-3-gotchas.md)、测试发现 `hero_index.py`、执行 `run-ci-gametests.py`、证据 `evidence.py`、[体积审计与优化](../notes/mod-size-optimization.md) `mod_size.py`（策略 `mod_size_policy.json`）与[任务同步](../agents/issue-tracker.md) |
| `balance/` | `evaluate.py` 读取快照与可选的受压记录、AI 对局摘要，生成本地评估首页、来源清单与分项报告 |
| `balance/java/` | 平衡快照导出 Java 源码（Gradle `balanceSnapshot` sourceSet） |
| `balance/archived/` | 历史快照比对基线（`zh_cn.json`） |
| `balance/arena_sim/` | [轻量二维战场推演](../../tools/balance/arena_sim/README.md)。查路网 `terrain.py`、分工 `choose.py`、结算 `engine.py`、批次 `experiment.py` 和 `placement.py`、复算 `audit.py` 和交互报告 `report.py`。校准对照见 `replication.py`、`last_hits.py` 与 `crossover.py`，按 `check_study.py` 复算。[灰盒样本离线复核](../../tools/balance/arena_sim/README.md#灰盒样本的离线复核)查 `window_study.py`、`approaches.py`、`entrances.py`、`contest.py` 和 `holdout.py`。[玩家路线与转线](../../tools/balance/arena_sim/README.md#从玩家选择复核入口与转线)查 `access.py`、`field_choice.py`、`long_check.py`、`same_tick.py` 和 `mirror_study.py`。[开局分工与换翼](../../tools/balance/arena_sim/README.md#比较开局分工与换翼时机)查 `team_plan.py`、`allocation_study.py` 与 `wing_options.py`。[双岸设计核对](../../tools/balance/arena_sim/README.md#双岸设计核对)查 `banks.py`、`banks_rules.json`、`banks_passes.py`、`banks_trips.py` 与 `banks_budget.py`。持续疾跑跳核对用 `banks_movement.py` 与 `banks_sprint.py`。[独立事件对照](../../tools/balance/arena_sim/README.md#常规事件与星落对照)用 `banks_events.json`、`banks_starfall.json`、`banks_event_study.py`、`banks_cadence.py`、`banks_impact.py`、`banks_encounters.py` |
| `balance/calibration/` | 连招、阵容评估与角色编辑器。查 `replay_registry.py`、`evaluate_roster.py` 和 `build_role_editor.py` |
| `balance/macro/` | 使用线上求解器的无游戏依赖原型 `PairedWindows.java`，双图整局的独立分区与配对核对 `review.py`，侧击命中与中断汇总 `angles.py`，高威胁遭遇和连续阵亡复盘 `trades.py`，开局同路、野区经济、反野回应和推进回执 `jungle.py`，同角色试验的成对核验 `mirror.py` |
| `balance/replay/` | [角色 AI 对照实验](../../tools/balance/replay/EXPERIMENTS.md) `experiments.py`，受控交锋见 `CandidateChecks`，共用构筑与实际投入见 `Experiment`。单挑与双图对照见 `arena_experiments.py`，归档复核用 `check_experiments.py`。[六席同角色对照](../../tools/balance/replay/AI_MATCHES.md#六席同角色对照) `run_mirror.py`、[六席 AI 对局](../../tools/balance/replay/AI_MATCHES.md)、[区域与实伤对照](../../tools/balance/replay/AI_MATCHES.md#区域与实伤对照) `ai_regions.py`、[策略与战场交叉对照](../../tools/balance/replay/AI_MATCHES.md#翡翠兽的三因素对照)、[匿名真人样本](../../tools/balance/replay/HUMAN_REFERENCE.md)、阵容与受压复测 |
| `balance/scenarios/` | 平衡测试场景与连招定义（含 `combos/`） |
| `arena-check/` | [云铸峡](../../maps/cloudforge/README.md)建图、测距、合包与底图 `cloudforge.py`。[星穹斗场双地图](../../maps/duel-arena/README.md)建图 `duel_terrain.py`、合包与复核 `package_duel.py`。[樱隙前线](../verification/cherry-frontline.md)、大厅与训练场。樱隙建图 `build_cherry_frontline.py`、底图 `frontline_minimap.py`、打包 `package_cherry_scaled.py`、两翼步行距离 `test_package_cherry_scaled.py` 和[实图准备](../../tools/balance/replay/AI_MATCHES.md#使用指定地图) |
| `assets/models/` | 角色、小兵、特效资产。查 `render_bbmodel.py`、`atlas_pack.py`（MaxRects 二次幂图集打包）、`build_classic_monsters.py` 与各角色 `build_*.py` |
| `assets/weapons/` | 武器与弹体模型生成、材质烘焙和 GUI 物品定义。查 `finish_weapons.py` |
| `model-check/` | 模型朝向与缩放校验、原生模型和战斗网格的共面检查 `check_coplanar.py`、[导出后分离重叠面与剔除隐藏面](character-touchpoints.md#模型导出与遮挡检查) `separate_surfaces.py` |
| `firstperson/` | 第一人称离线预览。按角色查 `heroes/` 和 `shuo/` |
| `vfx/models/`、`vfx/preview/`、`vfx/textures/` | 特效网格、离线预览与像素图集。公共材质入口 `DrawCombatMaterials.java`，双生和奇诺分别查 `OperaLayers.java` 与 `OrbitLayers.java` |
| `audio/` | 音效源拉取、分层合成与音频准备脚本。`prepare_interface.py` 从双语台词母版导出角色语音并检查事件、字幕和时长，`voice_review.py` 生成离线试听页 |
| `ui/` | UI 切图、头像/界面打包、小地图图标与界面预览工具 |
| `mcpfabric/` | [后台游戏与双端采集](../../tools/mcpfabric/README.md)。查 `dev-session.py`、`session_control.py`、`session_panel.py`、`capture_scene.py`、`roster-vfx.py` |

### 按任务查工程工具

- 术语和文档同步提示用 [doc_scope.py](../../tools/fabric/doc_scope.py)，阶段证据用 [phase_checks.py](../../tools/fabric/phase_checks.py)，PR 写前核对用 [pr_guard.py](../../tools/fabric/pr_guard.py)。
- 按改动选择实机场景用 [journeys.py](../../tools/fabric/journeys.py)。
- 审计和优化新增贴图/音频体积及包体预算用 [mod_size.py](../../tools/fabric/mod_size.py)（说明见[体积优化指南](../notes/mod-size-optimization.md)）。
- 核对[堆叠 PR](../agents/issue-tracker.md#堆叠-pr-合入核对)用 `pr_stack.py`。
- 回收工作树用 [task_tree.py](../../tools/fabric/task_tree.py)，保全交付文件用 [delivery.py](../../tools/fabric/delivery.py)。

---

## 4. 资源与文档顶层入口

- `src/main/resources/assets/myriad/`：客户端模型、贴图、物品定义、语言文件（`lang/`）、音效（`sounds.json`）与技能选单指标（路径受 MC/Fabric 规范约束）。
- `src/main/resources/data/myriad/`：服务端数据与 20 名角色的技能定义（`role_rework/*.json`）。
- `src/main/resources/myriad.mixins.json` / `src/gametest/resources/fabric.mod.json`：Mixin 与 GameTest 入口清单，迁移类后同步更新。
- `docs/`：文档总索引见 [docs/README.md](../README.md)；设计、调研与草稿按自由区规则归位。

---

## 5. 目录组织与新增文件落位规范

1. **目录规模目标**：业务子目录保持在 **5–15 个文件**。目录超过 ~20 个文件且内部出现清晰子职责时按子域拆分；不足 5 个文件的零散目录归并进相邻职责包。
2. **明确允许的例外**：
   - **高度内聚的同质包**：如 `network/payload/`、`character/ability/`、单角色技能包（`character/skills/<id>/`）可超过 15 个而不机械硬拆（单角色超大时可拆 `vfx/`）。
   - **可扩展或受框架约束的少量文件目录**：如 `item/`、`command/`、`gametest/mixin/`、`tools/balance/archived/` 可少于 5 个。
3. **固定结构约定**：
   - 角色技能统一平铺在 `character/skills/<id>/`，不再新建 `rework/` 子包。
   - 第一人称视图公共底座留在 `client/firstperson/`，角色专属视图按武器/骨架家族放入对应子包（`blade/`、`dagger/`、`heavy/`、`ranged/`、`hand/`）。
   - Mixin 按运行端分入 `mixin/common/` 与 `mixin/client/`，与 `myriad.mixins.json` 保持一一对应。
   - GameTest 角色专项按「单角色 ≥5 个文件独立、其余按定位/批次归组」组织，避免 1–2 文件碎片目录。
   - 工程脚本统一放入 `tools/` 对应子目录，不在仓库根新建 `scripts/`，也不在 `tools/` 根散放脚本。
4. **演进同步**：新增、移动、删除目录，或变更职责及关键入口时更新对应行。同目录下的功能细节、采集命令和验收结果写入相应专题，索引只保留路径和入口。`validate_docs.py` 会核对表中列出的目录。
