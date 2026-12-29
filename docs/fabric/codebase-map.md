# 万象 MYRIAD 目录索引与组织规范

按功能定位源码、GameTest、工具或资源目录，或决定新增文件与拆分子包位置时查阅本文件。按角色查技能映射、网络包与测试用 `uv run tools/fabric/code-nav.py hero <id>`。大类符号定位用 `uv run tools/fabric/code-nav.py`（见 [mc26-3-gotchas.md](mc26-3-gotchas.md)）；角色修改必检 12 触点见 [character-touchpoints.md](character-touchpoints.md)。

---

## 1. 主源码目录（`src/main/java/com/myriad/`）

| 子目录 | 职责 |
| --- | --- |
| `.` | 模组入口与配置（`Myriad`、`MyriadClient`、`Config`、`ServerCallbacks`） |
| `character/` | 角色枚举、技能注册/分支/成长与专精定义 |
| `character/ability/` | 通用施法运行时、特效撤销与到期（`AbilityVisualLifetime`）、选点、局部缓时 `ActionTime`、充能、通用模型/材质原语 |
| `character/skills/<id>/` | 20 名现役角色独立技能实现。殷蛰的施术者状态、毒层时钟和技能分派分别见 `yinzhe/GuState`、`Venom` 和 `YinzheRework`。诡戏双生的操控、在途攻击和救援见 `huzuo/TwinState`、`huzuo/TwinAttack` 和 `huzuo/Solo`。奇诺的比例弹匣、双炮与接管见 `qinuo/OrbitRules`、`qinuo/Drone` 和 `qinuo/QinuoState`。随身炮逐帧肩位与飞行插值见 `qinuo/OrbitPose`。界的隙天、孤天与跨层判定见 `jie/JieState`、`jie/RiftWalk` 和 `jie/SolitarySky`。各角色源码组织（每角色一层平铺；`fenjue/vfx/` 为焚诀独立特效子包，像素火焰图集由 `tools/vfx/textures/FenjuePixels.java` 生成，地火分块和火舌分别见 `FlameGroundFlipbook`、`FlameMajorVfx`。客户端由 `FlameSurfaceProjection` 贴地，`AbilityMeshState` 传递地表坐标，着色器在 `assets/myriad/shaders/core/fenjue_*`）。云笙的双源起手与合击音效见 `yunsheng/SpiritCues`，纸鹤、索节和领域分层见 `yunsheng/SpiritVfxGeometry`，契约与铃台状态见 `yunsheng/CovenantLink`。夜影的影分身、死影倒计时和受击侧表现见 `yingxiao/ShadowClones`、`DeathMark`、`NightVisuals` 和 `NightVfxGeometry`（[验收与回放](../verification/yingxiao.md)）。天刑的观察者视野过滤见 `tianxing/ThunderSkill`，双端剑尖姿态见 `ThunderSwordKinematics`，雷楔和传导顺序见 `tianxing/ThunderCircuit`，虚线、逐跳电弧、护体脉冲、斩雷引爆、九天神雷圈缘与裁决扇面见 `ThunderVfxGeometry`，绕身电弧、沿路径展开的动画贴图和命中闪光由 `ThunderLayers` 分层绘制，雷楔雷芯与共鸣月牙分别见 `ThunderVfxGeometry.wedgeSpark`、`resonance`。伊珂的独立弹体和棱镜模型、弹体光带、棱镜扫描、预警和贯虹双螺旋见 `yike/YikeVfxGeometry`（[分层与采帧验收](../verification/yike.md)）。寒泽的墙体碰撞和普通崩裂范围由 `hanze/IceBarriers` 判定，`IceBarrierVfxGeometry` 复用该判定绘制地面外沿，`FrostShatter` 分别跟踪施法者的禁锢和脆化；寒泽 7 套 4×2 高清序列帧采样、三维空间叠层与冰晶嵌边分别见 `hanze/FrostFlipbook`、`FrostLayers`、`FrostInlay` |
| `combat/` | 伤害计算与事件、普攻、弹体、目标判定、死亡归因、命中反馈与遥测。`DamageContext.Settlement` 由 `DamageEventSystem.settle` 一次性归集真实盾血损失，并据此记录借命参与。补刀估算见 `LastHitEstimate`，奇诺步枪倍率读取 `QinuoState.previewBasicDamage`。`CombatImpactFeedback.flush` 在服务端刻末选出攻击者主标记，分别控制准星与共享接触音频率。受击者本人视野、投射物入向和八向量化见 `IncomingDamage`、`HurtDirection`。奇诺连射命中玩家时的速度同步规则见 `IncomingDamage.Impact` 与 `DamageCalc`。副身与纸人的近战直接命中判定见 `MeleeAssistTargeting.buffered` |
| `combat/effect/` | 控制状态、沉默、冰冻、击退缓冲、风墙、吸血、死亡回放 |
| `player/` | `PlayerCues` 按观察权限分发用药与回城声画。玩家数据与附件、生命周期编排、逐刻更新、生命/护盾、升级与初始构筑 |
| `game/` | 对局总控、活局与冻结席位同步（`GameManager.rosterView`）、规则、队伍、节奏、全局平衡、助攻、提醒与原版会话恢复 |
| `game/ai/` | 无客户端 AI 参赛席位与二十人角色池（`AiHeroPool`）、选角（`AiDraftSelector`）、玩家实体、原版进度隔离与连接（`AiHeroPlayer`、`AiPacketListener`）、随转向修正的移动输入与物品使用速度（`AiMotionController`）、备战与等待复活时的独立养成入口（`AiSeatController.tickProgressionOnly`）、战斗与养成请求校验（`AiActionGateway`）、独立数值辅助（`AiStatAssist`）、中路预载、对局生命周期与服务端工作计时（`AiMatchRuntime`、`ServerCallbacks`），逐席行为与 `aiBudget` 记录（`AiMatchTelemetry`） |
| `game/ai/engine/` | `AiScouting` 结合延迟观测、实体视线和潜行输入侦查并拆除装置。三档共用的可见信息和本人视线（`AiObservation`、`AiPerceptionBuilder`）、[友方场地识别与受益走位](../verification/ai-ally-benefits.md)（`AiAllyEffects`、`AiBenefitMovement`）、本席可见预警与[技能规避](../verification/ai-skill-avoidance.md)（`AiSkillWarnings`、`AiDangerZone`、`AiAreaAvoidance`）、反应延迟、预判与失联记忆（`AiReactionBuffer`）、目标选择、追击进展、射手脱离劣势交战、撤退绕人和弹道躲避（`AiMicroEngine`、`AiRetreatStep`、`AiCombatFootwork`）、塔区和泉水安全（`AiTerritorySafety`）、近战守晶与拆塔换位（`AiStructureFootwork`）、分刻建图与静态地形流场的有界异步计算（`AiArenaNavGrid`）、主线程复核路段、避塔绕障、脱困及按移速切换疾跑与连跳（`AiNavigator`）、[按负载调节规划预算](../verification/ai-match-v1.md#按服务器负载调节规划)、错峰调度和耗时统计（`AiSchedulerBudget`），宏观与微操的计划交接和安全赶路时的决策频率（`AiTacticalBrain`） |
| `game/ai/tactics/` | `AiBrainFactory` 组装控制器。`AiTeamOrders` 汇合同档已释放的观测，核对其他难度席位在相应时点的参与资格及本席队令时效。`AiTeamCoordinator` 选定职责和接替人，`AiRouteEstimate`、`AiArrival` 估计绕行与到场时机，`AiMapOrders` 按延迟观察决定一名地图指令回应者。`AiMacroPlanner`、`AiTeamSignalCoordinator` 处理队令采纳、紧急中断和队友信号，`Plan.origin` 保留指令来源。进攻信号先按剩余时间筛掉来不及参战的地点，再合并邻近标记，见[团队决策与执行](../research/ai-team-decision.md)。`AiWingRotation` 在已有队友守线时选择清野人选与营地，`AiLaneEconomy` 比较兵线共享和清野收益，`AiFarmTarget` 按本人已见的补刀提示和建筑碰撞箱选取目标。`AiProgressionManager` 负责两套构筑及补给。`AiCombatTiming` 负责出手偏角、连招时机与清线留蓝。`AiHeroCombatRouter` 保留原六名角色的专属出手逻辑。另十四名角色由 `AiBrainFactory.policyFor` 创建逐席 `AiHeroPolicy`，`AiPolicyExecutor` 统一处理瞄准、蓄力、选点与动作回执。`AiFarmTarget` 选择建筑、兵线和野怪，也可就近攻击 `TwinState.visibleActors` 与 `OrbitDevices.visibleEmplacements` 提供的可见目标。`AiSupportPlan` 和 `AiSkillPlacement` 处理支援预判与技能选点，两条出手路径共用 `AiSkillPlacement.Selection` 确认落点 |
| `game/arena/` | `MapSight` 与 `MapFog` 分别负责战术地图收件权限和地形采样。战区配置、地图/设施编辑、区块管理、视野、野怪、补给、防御塔视野与建筑方块 |
| `game/lane/` | `BrushSight` 与 `VisionSystem` 判断团队观察、本人锁定和战术草区。兵线、樱谷野怪实体与灵流。`LaneSystem` 管理小兵、塔和兵线进度，与 `CombatChunks` 维护跨区块实体模拟。`NpcNavigation` 处理 NPC 移动，同高度手绘 3v3 兵线的局部绕障见 `FlatLaneNavigation`。个人与队友共享视野、草丛边界及侦灵图腾判定见 `VisionSystem` |
| `game/lobby/` | 大厅系统、匹配队列、观战与返回大厅（`MatchSpectators`）、分模式回城引导（`RecallSystem`）、安全区、大厅实体/星盘、早退重开与全量重置 |
| `game/intro/`、`client/intro/` | [万象初境](../verification/first-realm.md)的临时世界、课程、章节与专项判定、试炼档案和本地界面。内置数据位于 `data/myriad/intro/`，P06 的临时成员授权和计分见 `Trial`、`Cooperation` 和 `RecordBook`。实机夹具见 `TrialSmoke`、`TrialPlay` 与 `CooperationPlay` |
| `game/training/` | 训练场地图、模式、动作、假人与指南 |
| `game/signal/` | 团队信号规则、目标、轮盘几何与回城。`SignalChoice` 维护九项近距轮盘与扩展地图意图，`SignalWheelGeometry` 解析扇区，`SignalStatus` 核对本人状态。`TacticalMap` 绑定本局标定和指挥权限，`TeamSignals` 处理近距与远程信号、共享限频及队内回应。专项测试见 `game/match/TacticalMapServerChecks` 和 `client/TacticalMapChecks` |
| `integration/` | 次元之界（Zero Realm）的 Java 核心接口（`RealmGameCore`）、逐人接入、会话归属、重连与退出恢复（`RealmSession`） |
| `command/` | `/myriad` 命令树（地图配置、对局管理、玩家动作） |
| `item/` | 自定义武器物品类（`GuixiaBowItem`、`ShuoSwordItem` 等） |
| `registry/` | 物品、方块、实体、属性、粒子、音效与创造标签注册 |
| `network/` | 联机协议版本、编解码、收发通道与战斗快照构造，`MinimapProjection` 负责四角标定的正反投影 |
| `network/payload/` | 全部 C2S/S2C `*Payload` 与请求载体（同质内聚包） |
| `mixin/common/` | 服务端/双端通用 Mixin（对应 `myriad.mixins.json` 的 `mixins`） |
| `mixin/client/` | 客户端专用 Mixin（对应 `myriad.mixins.json` 的 `client`）。主题页与设置页保留原生交互，按钮（含图标）、循环按钮、滑块、复选框、输入框和提示框外观分别见 `AstralButtonMixin`、`AstralCycleButtonMixin`、`AstralSliderMixin`、`AstralCheckboxMixin`、`AstralEditBoxMixin` 和 `AstralMessageMixin`。多人列表外观见 `AstralServerListMixin`，布局和操作见 `AstralServersMixin` |
| `client/` | 客户端全局状态入口、音频/命中/UI 反馈、皮肤、战雾与信号客户端。`HitFeedback.current` 提供当前准星标记，`HudOverlay` 在 HUD 编辑器的 `FEEDBACK` 布局内绘制 |
| `client/audio/` | `PanelAudio` 为主动接入的页面提供场景与控件声音。`SignalAudio` 负责团队信号优先级、静音和字幕。按事件分类的界面音效、字幕、语音优先级与停止策略，场景主曲由 MatchBgm 调度。角色台词在客户端由 `CharacterVoiceMixin` 解析中英文录音 |
| `client/integration/` | 次元之界客户端参与态入口与设置可见性（仅客户端环境加载） |
| `client/hud/` | 次元之界位置牌与避让（`RealmLocationHud`）、主战斗 HUD（`RespawnSpectatorView.combatPanel` 绑定角色、朝向和快照）、角色纹章与技能槽修饰（`CombatHudTrim`）、受击八向短弧与布局避让（`HudOverlay`、`HurtArcs`）、3 格战术腰带（`TacticalBeltOverlay`）、布局边界与编辑历史、角色副资源栏、技能图标/冷却/悬停说明、施法条与控制状态条 |
| `client/overlay/` | 战术地图（`TacticalMapOverlay`）、信号方向与状态展示（`SignalGuidance`）、战斗聊天、飘字、击杀记录与音效播放（`KillAnnouncementOverlay`，声音抢占和小屏避让测试见 `client/KillFeedClientChecks`）、防御塔警戒、Tab 计分板与残血提示 |
| `client/gui/` | 属性/补给规则、训练、万象设置（ClientOptionsScreen、state/SettingsCatalog、SettingsDraft）、图层配色与个人屏蔽（`MapOptionsScreen`）、服务器管理、按键预设（SkillKeyScreen、input/BindingProfiles）、HUD 编辑器（HudEditorScreen、hud/HudEditSession）、历史（MatchHistoryScreen、state/MatchHistory）、结算事件详情（`MatchResultsScreen、HonorGlyphs`）、本机制卡（ShareStudio、ResultCard、CardGlyphs）、伤害来源和队内贡献展示（`ResultMetrics`）、死亡回放、设施编辑与信号轮盘界面 |
| `client/gui/astral/` | 客户端界面接管条件与九宫格（Astral）、启动、重载与地形进度（Opening、AstralLoadingMixin、AstralTerrainMixin），四项以上选项的下拉选择与输入（Dropdown、AstralCycleButtonMixin）、主题设置和 HUD 缩略预览（ThemeScreen，复用 HudEditorScreen 的布局）、原版连接与死亡页装饰（ScreenDecorations）、标题布局和继续游玩目标。离线图鉴及角色规划在相邻的 lobby 包。 |
| `client/gui/polish/` | 显式启用的万象面板。PanelScreen 按操作标识恢复键鼠焦点与编辑光标，PolishControls、PolishButton、PolishDraw 负责控件与状态，[ButtonSkin 图集与徽记](../../art_source/interface-polish/buttons/README.md) 供面板及自绘操作显式接入，ButtonAccent 绘制独立的聚焦与选中标记，PageArt 管理背景，PanelRequest 和 PanelPage 限制重复提交与过期读取 |
| `client/gui/lobby/` | 通用教学与训练记录（StudyScreen、PracticeStats、PracticeReport）、个人训练台（TrainingConsole，服务端生成与清理由 game/training/PracticeLab 负责）、大厅与角色选择抽屉（`ShowcaseDrawer`）、个人资料与同服玩家（`ProfileScreen`、`PlayerContacts`、`LobbyPeople`）、AI 邀约和三维大厅操作卡（`AiInvitation`、`InvitationState`）、人机阵容与编辑副本（`AiLobbyScreen`）、本机方案（`AiPlans`）、选人、BP 禁选、阵容提示（DraftComposition）、队伍管理和邀请隐私（`PartyScreen`、`LobbyNotices`）、图鉴与设置共用的排队条（QueueStrip）、收藏墙、六维雷达图与窄窗分档表（HeroArchiveScreen、HeroCatalog）、本机构筑与连招（HeroPlans、PlanEditor、HeroJournal）、技能等级与互斥对照（SkillComparison）、技能触发顺序与演示状态（SkillDiagram）与三维展示（HeroStage） |
| `client/gui/choice/` | 完整界枢的互斥确认、逐笔报价和本局记录（HubOrder）与快捷页分离。 界枢入口（FirstGroupScreen）、技能选择、提示卡、内嵌结构化详情（`StructuredDetailView`）与首组/分支界面（`BattleHub`）布局与主题 |
| `client/input/` | 冲刺、跳跃、普攻缓冲、近战辅助及角色专属输入控制器。`TacticalMapKeys` 负责地图键位迁移和冲突提示，`TacticalMapInput` 处理输入归属，`TacticalMapGesture` 解析点选、长按、拖动与回应，`TacticalStatus` 预览本人状态。技能按键草稿与冲突检查见 `SkillKeyDraft`，首次提示与施法确认见 `SkillKeyGuide`，对应界面与客户端测试为 `client/gui/SkillKeyScreen`、`client/SkillKeyGuideChecks` |
| `client/render/` | `FogOfWarClient` 接收授权清单和草区，`TacticalBrushRenderer` 根据镜头距离绘制可淡化的近叶。`MapPalette` 提供阵营与指令配色，`MapDetails` 绘制授权情报，`MapFogLayer` 缓存雾层行，`MapLayout` 负责旋转与图标避让。实机对照入口见 `client/MapMotionCapture`。阵营小地图与战术地图共用 `MinimapOverlay`、`MinimapViewport` 的底图、裁切和点击范围。角色全身服饰与舞台预览见 `HeroGarbRenderer`、`HeroStageGarb`。[头顶血条](../design/overhead-health-bars.md)与动态预览（EnemyHealthBars、HealthPlate、HealthBarViewport，首领准星预览和建筑徽记校验见 client/ObjectivePlateChecks）、大厅星盘/星云、小兵、经典野怪（`ClassicMonsterVisual`，按实体类型和翻译键识别）与樱谷野怪渲染器及角色专属客户端视图 |
| `client/state/` | 个人信号过滤和相邻聚合（`SignalFilter`）、地图情报时效（`MapKnowledge`）与常驻头像的授权位置插值（`MapMotion`）、本机偏好与迁移（`ClientPreferences`）、击杀去重、记录与播报优先级（`KillFeed`）、战术腰带与 `E` 键界枢接管策略（`TacticalBeltPolicy`、`TacticalBeltClient`）、客户端状态存储（死亡回放、结算、DPS、充能与角色态） |
| `client/particle/` | 网格粒子、轨迹层、投射与各主题粒子。赤霄的刃弧、扇区和中轴见 `character/skills/chixiao/WarLayers`，冲撞、盾甲、刀罡和落区见同目录的 `WarVfxGeometry`。凌渊流光/碎光与寒泽极光/冰晶碎光的加色绘制见 `AbilityMeshState`，凌渊菱纹、光带与序列帧混合见 `character/skills/lingyuan/JadeInlay`、`SwordFlipbook`，寒泽序列帧混合、叠层与冰晶嵌边见 `character/skills/hanze/FrostFlipbook`、`FrostLayers`、`FrostInlay`。定岳剑阵的圆形边界与脉冲共用实例，插剑连线独立更新 |
| `client/platform/` | 客户端输入/视角/渲染适配薄层 |
| `client/firstperson/` | 纯无手第一人称公共框架（握点、姿态、刀光、轨迹、微动态与镜像），听虚·界长镰一三人称运动学与持握（`JieScythePrototype`、`JieContact`、`JieView`、`JieThirdPersonPose`、`JieHeldView`），以及殷蛰千牙一三人称运动学、共享姿态追踪与第三人称骨骼持握（`QianyaKinematics`、`QianyaPoseTracker`、`QianyaView`、`QianyaHeldView`） |
| `client/firstperson/blade/` | 刀剑类第一人称视图与动作。凌渊归元剑（`LINGYUAN_SWORD`）的新版 ADR 0009 一三人称共享管线见 `JadeSwordPoseTracker`、`JadeSwordKinematics`、`JadeSwordView` 与 `JadeSwordHeldView`（30/60/120 fps 量化检查在 `gametest/.../client/firstperson/blade/JadeSwordMotionChecks` 并挂载于 `MyriadClientChecks`，联动 `HeroGarbRenderer.renderLingyuan` 的背后浮剑、剑盘与仙绶，旧版 `LingyuanHandMotion`、`LingyuanHandRig`、`LingyuanHandView` 保留兼容 `lingyuan_first_person` 回归），普攻飞剑与只读 `WeaponPosePayload` 全视野姿态广播由 `character/skills/lingyuan/LingyuanHandCues` 同步。破云式、万剑诀与定岳剑阵的布剑分别见 `CloudBreakSkill`、`SwordVolleySkill` 和 `SwordArraySkill`，阵缘与结算脉冲分别管理实例，区域伤害走 `AbilityRuntime.Cast.areaDamage`，绘制见 `SwordFormationLayers`，撤阵通过 `character/ability/AbilityVisualLifetime` 区分阵次。三千归宗的固定域心和撤阵见 `ThousandSwordsSkill`，归心路径见 `EmbeddedSwords.convergeToPoint`。一剑开天的锁定条带宽度、可融合预览（`TRAIL`）、升空融剑（`FLIGHT`）与强化眩晕提示（`BURST`）见 `HeavenSwordSkill`、`SwordVisuals` 和 `HeavenSwordVfx`，`LingyuanSwordChecks` 输出 `[LY-UB-CHOP-INT]` 验证进入下劈抽剑且下劈中断不返还，八构筑矩阵 `lingyuan_builds` 见 `LingyuanBuildChecks`，按剑实例统计抵达与穿身，另测实体墙、风墙和三剑开天。归剑化甲逐段追踪见 `EmbeddedSwords.recallToCaster`，一刻内的剑尖插值见 `SwordFormationLayers` 和 `AbilityMeshParticle`。剑锁按目标和剑实例在 `EmbeddedSwords.sweepSwordSegment` 结算，`LingyuanSwordChecks` 输出 `[LY-SEG]` 逐段记录。插点归属见 `EmbeddedSwords` 和 `SwordVisuals`，`client/particle/AbilityMeshParticle` 调用 `SwordVfxGeometry.mergeMarker` 处理插剑续期、撤除与剑柄错位，剑数刻度见 `client/hud/CombatHudRoleStatus`。朔的第三人称腰挂与拔刀矩阵在 `ShuoHeldView`，身体动作在上级目录 `WeaponBodyPose` |
| `client/firstperson/dagger/` | 匕首/刺客类第一人称视图与动作：影刹·夜影（`YINGCI` / `yingxiao_shadow_dagger`）的新版 ADR 0009 一三人称共享管线见 `ShadowDaggerPoseTracker`、`ShadowDaggerKinematics`、`ShadowDaggerView` 与 `ShadowDaggerHeldView`（30/60/120 fps 量化检查在 `gametest/.../client/firstperson/dagger/ShadowDaggerMotionChecks` 并挂载于 `MyriadClientChecks`，联动 `HeroGarbRenderer.renderYingxiao` 的燕尾斗篷与背脊弯月影徽，旧版 `NightDaggerMotion`、`NightDaggerRig`、`NightDaggerView`、`NightSkillMotion` 保留兼容 `NightDaggerViewChecks` / `NightSkillViewChecks` 回归），普攻与技能只读 `WeaponPosePayload` 全视野姿态广播由 `character/skills/yingxiao/NightBasicVisuals` 与 `NightSkillPresentation` 同步；诡戏双生见 `OperaView` / `OperaKinematics` / `OperaPoseTracker` / `OperaHeldView`（定量门禁为 `OperaMotionChecks`）；以及沿用原目录的岑渡量潮矛（`CenduMotion`、`CenduHeldView`、`CenduSpearView`）。分区判定见 `character/skills/cendu/TideRange`，量潮输入与准星见 `client/input/TideInput`。让岸地形预测、避锋轨迹与架渡分别见 `character/skills/cendu/` 下的 `YieldShore`、`TideEvasion` 与 `BridgeGuard`，联测入口为 `myriad:cendu_motion`。终极技的锁向、定距和贯穿结算见 `CrossingUltimate`、`CloseCrossing`、`BreakTide`，专项为 `myriad:cendu_ultimate`。训练假人由 `TideDrill` 管理，`CenduAudio` 调度音效，`tools/audio/prepare_cendu.py` 生成素材。八构筑回归为 `myriad:cendu_builds` |
| `client/firstperson/heavy/` | 重武/长兵类第一人称视图与动作（铆钉冲击锤分件与第三人称背架、焚诀长刀等）。焚诀的 `FlameDaoHeat` 绘制刃线，`FlameHeldView` 按可见的头顶资源数据绘制第三人称刀光与可隐藏玄铁熔炉服饰（`fenjue_garb_*`），`FlameDaoContact` 依据 `character/skills/fenjue/FurnaceFeedback` 的本人普攻回执调整武器采样时间 |
| `client/firstperson/ranged/` | 远程类第一人称视图与动作（落霞弓、伊珂、刻衡等）。刻衡纯运动学细剑轨迹、刃尖停顿、回腕复位与命中顿挫围栏见 `KehengRapierPose` 与 `KehengView`。天刑雷剑的渲染入口为 `ThunderSwordView`，剑尖、剑格与剑脊见 `ThunderSkillHandVfx` 和 `ThunderSkillHandRenderer`，三段斩轨迹见 `blade/TianxingSwordPrototype`，剑尖拖尾见 `ThunderBasicTrail` |
| `client/firstperson/hand/` | 法器/阵旗/手势类第一人称视图与动作（墨尘、凌渊、素岚、云笙、法杖、战魂等）。寒泽（霜冰法杖）已独立拆分一三人称运动学、共享姿态追踪、纯无手第一人称渲染、第三人称全身骨骼与腕部持握（`FrostStaffPoseTracker`、`FrostStaffKinematics`、`FrostStaffView`、`FrostStaffHeldView`，30/60/120 fps 量化检查在 `gametest/.../client/firstperson/hand/FrostStaffMotionChecks` 并挂载于 `MyriadClientChecks`，与 `HeroGarbRenderer` 的浮空冰晶/极光飘带/六角霜环联动）。丹心·青萝灵杖（`QINGLUO_STAFF`）的共享一三人称姿态追踪、6-DOF 相机空间运动学、无手第一人称渲染与承露叶盏光效、第三人称腰部枢轴骨骼与垂直拳握持握及外饰联动见 `HerbStaffPoseTracker`、`HerbStaffKinematics`、`HerbStaffView`、`HerbStaffHeldView`，30/60/120 fps 定量门禁为 `gametest/.../client/firstperson/hand/HerbStaffMotionChecks`（挂载于 `MyriadClientChecks`）。云笙提梁灵铃的一三人称独立管线见 `SpiritBellPoseTracker`、`SpiritBellKinematics`、`SpiritBellView` 与 `SpiritBellHeldView`（30/60/120 fps 定量门禁见 `gametest/.../client/firstperson/hand/SpiritBellMotionChecks`，挂载于 `MyriadClientChecks`，并联动 `HeroGarbRenderer.renderYunsheng` 的悬浮折纸鹤、云蓝飘带与灵契光环；旧版 `WarSpiritHand*` 保持不动供赤霄及 `war_spirit_first_person` 回归）。墨尘第一人称阵旗与施符在 `InkHandMotion`、`InkHandRig`、`InkHandEffects`、`InkFlagView`，第三人称手势与符面朝向在 `InkHeldPose`、`InkHeldView`。赤霄战刃的第一、第三人称嵌金共用 `WarBladeValorGeometry`，第三人称由 `WarBladeHeldView` 读取可见角色的装饰段数。素岚青瓷羽刃与可分羽/可隐藏第三人称服饰在 `WindBladeView`、`SulanBladeDetails`、`SulanBladeContact`、`SulanMotion`、`SulanHeldView`，客户端第三人称持握与骨架自穿模验收在 `gametest/.../client/firstperson/hand/SulanGripChecks`（挂载于 `MyriadClientChecks`），本地预览见 `client/render/SulanWorldPreview`，风眼快照与序列围栏见 `network/payload/SulanEyesPayload` 与 `client/state/SulanClientState`。技能与风眼系统在 `character/skills/sulan/`（`WindEyes`、`GaleThrustSkill`、`SpiritWindMarkSkill`、`WindBarrierSkill`、`ReturningWindBladeSkill`、`ThousandWindDashSkill`、`WindDomainSkill`、`SulanAudio`、`SulanDrill`），音频合成脚本为 `tools/audio/prepare_sulan.py`，专项与八构筑回归为 `myriad:sulan_wind_eye`、`myriad:sulan_passives`、`myriad:sulan_builds` 与 `myriad:wind_cast_animation` |

---

双生换身由 `character/skills/huzuo/TwinState` 结算转场和共享冷却，`Partner` 负责副身落地。`client/hud/TwinHud` 根据 `TwinViewPayload` 显示目标面具和倒计时，`CombatHudLayout.twinSwap` 负责头像旁的定位及腰带避让。

奇诺的组装进度和模型比例见 `client/state/QinuoClient`。第三人称衣装、机甲分件、动态推进翼与尾流见 `client/render/HeroGarbRenderer`、`tools/assets/models/qinuo_armor.py`；一三人称动作追踪、纯数学运动学、第一人称步枪/机甲双臂与第三人称全身骨骼/持握见 `client/firstperson/ranged/OrbitPoseTracker`、`OrbitRifleKinematics`、`OrbitRifleView`、`OrbitHeldView` 及 `client/firstperson/WeaponBodyPose`。

战斗读数从 `client/hud/BattleScore` 追溯。摧晶局汇总 `client/overlay/MatchTabOverlay` 当前世界的席位击杀与对局时间，计时局直接读取个人快照的剩余刻数和胜负积分。

## 2. GameTest 目录（`src/gametest/java/com/myriad/`）

| 子目录 | 职责 |
| --- | --- |
| `game/` | GameTest 总入口与通用测试辅助（`MyriadGameTests`、`GameTestArena`、`GameTestTicks`、`GameTestSounds`） |
| `game/match/` | 对局流程、大厅、训练场、战区夹具、重开、助攻与命令检查。[樱隙兵线移动与实体同步回归](mc26-3-gotchas.md#樱隙兵线回归)见 `CherryMinionRouteChecks`。击杀归属、首杀、连杀和双端编解码专项为 `kill_announcements`（`KillAnnouncementChecks`）。AI 选角与点名替补见 `AiDraftAndLifecycleChecks`，入场隔离和回春丹见 `AiFoundationChecks`，公开预警与实际离场见 `AiWarningChecks`，三档瞄准、集火和进退对照见 `AiDifficultyChecks`，视野与反应见 `AiPerceptionChecks`、`AiFairVisionAndMicroChecks`，走位与导航见 `AiSkirmishChecks`、`AiMovementChecks`、`AiGridWarmupChecks`。`AiAllyBenefitChecks` 检查穿门与友方技能的实际结算，`AiFrontlineChecks` 通过单人开局复验侧翼清野、高地告急折返以及[守晶、接应、合打和拆塔](../verification/ai-match-v1.md#樱隙前线短场景)。`AiStrategyChecks` 检查进攻信号的到场时机，并调用 `AiTeamDecisionChecks` 检查共同观测、岗位接替与紧急回防。争蟹距离和角色操作见 `AiMacroAndHeroRosterChecks`、`AiHeroDecisionsChecks`。`AiPolicyFixture` 复用选角、感知与服务端动作入口，分组运行 `AiCasterPolicyChecks`、`AiBladePolicyChecks`、`AiFrontPolicyChecks`、`AiSpecialPolicyChecks`。五席负载与恢复检查见 `AiLoadPressureChecks`，六席指定构筑完整局和模拟负载对照见 `AiFullMatchChecks`。`AiTacticalBrain` 只在该专项用 `[ai-full-spike]` 标记当刻累计耗时首次超过 40 ms 的席位。`AiIntegrationAndPerfChecks` 分开统计[五席开局与后续诊断窗口](../verification/ai-match-v1.md#五席性能诊断)。导入地图时，`AiMapFixture` 在分配席位前核对独立实例、地图摘要、节奏和服务端地形采样 |
| `game/battlefield/` | 兵线、防御塔、野怪、樱谷地图与建筑检查 |
| `game/combat/` | 通用战斗、控制、普攻、弹体、技能框架与特效回归。`combat_feedback` 中的 `HitFeedbackChecks` 验证盾血归集、可见性、优先级、编解码与回退 |
| `game/balance/` | 数值平衡、伤害公式、成长与经济检查。全角色六秒受压对照见 `RosterPressureChecks`、`PressureTrial` 和 `PressureRotation`，青萝护心丹阵的单人及三人实际吸盾见 `QingluoShieldBudgetChecks` |
| `game/hero/fenjue/`、`shuo/`、`tianxing/`、`yingxiao/` | 测试文件 ≥5 个的角色独立专项目录 |
| `game/hero/casters/`、`ranged/`、`vanguard/`、`roster/` | 其余角色按定位/批次归组的专项与阵容回归。墨尘的墨门与联动见 `casters/XuanchenInkPortalChecks`（`xuanchen_ink_portals`），三段音画/边界/八构筑验收见 `casters/XuanchenAcceptanceChecks`（`xuanchen_acceptance`，[双向墨门与镜像阵验收](../verification/xuanchen.md)）；云笙见 `casters/YunshengCovenantChecks`（[双源施法验收](../verification/yunsheng.md)）；刻衡见 `ranged/KehengChecks`、`ranged/KehengTimeTheftChecks`、`ranged/KehengVisualChecks` 与 `ranged/KehengAcceptanceChecks`（[缓时与擦弹验收](../verification/keheng.md)）；寒泽的状态与弹道见 `casters/HanzeShatterChecks`（`hanze_shatter`），墙体、范围技能与千里冰封收阵顺序见 `casters/HanzeBarrierZoneChecks`（`hanze_barriers`）；青萝的灵苞与 Q/W/E-B 见 `casters/QingluoBudChecks`（`qingluo_buds`），E-A/R-A/R-B 与八套构筑逐刻回归见 `casters/QingluoZoneUltChecks`（`qingluo_zone_ult`），事件核验与异常回归见 `casters/QingluoAcceptanceChecks`（`qingluo_acceptance`）；伊珂的棱镜定向、二折炮路、实时分光与八套构筑回归见 `ranged/YikeAcceptanceChecks`（`yike_acceptance`，[验收记录](../verification/yike.md)）；落霞的弓姿原型、甜区机制与三段全项验收见 `ranged/LuoxiaBowPrototypeChecks`、`ranged/LuoxiaChecks`（`luoxia`）、`ranged/LuoxiaSweetSpotChecks`（`luoxia_sweet_spot`）与 `ranged/LuoxiaAcceptanceChecks`（`luoxia_acceptance`，[满弓甜区与撤步瞬弦验收](../verification/luoxia.md)） |
| `client/` | 客户端 UI、HUD、小地图、按键提示、渲染烟测与客户端入口。`BattleSevenClientChecks` 可在相同场地取样经典 HUD 的天刑、焚诀和编辑器布局。`TowerHudCapture` 使用仓库 3v3 发行地图的独立副本对照塔血、预警和遮挡。HudCostCapture 和测试专用的 HudCostMixin 只在开启采集时记录战斗层 CPU 时间。赤霄连续施法见 `ChixiaoVfxCapture`，青萝灵苞、急救和借命采集见 `QingluoVfxCapture`，墨尘阵旗与墨门双阵采集见 `XuanchenVfxCapture`，伊珂双姿态、转角双镜、重轰与多视角分光逐刻采集见 `YikeVfxCapture`，落霞第一/第三人称拉弓、霞痕、穿透与双终极采帧见 `LuoxiaVfxCapture`，刻衡细剑与八技能采帧见 `KehengVfxCapture`，听虚·界一三人称全姿态与全技能采帧见 `JiePoseCapture`，天穹武装·奇诺一三人称全姿态与机甲战斗采帧见 `QinuoPoseCapture`，殷蛰一三人称全姿态与全技能采帧见 `YinzhePoseCapture`，诡戏双生（胡作、胡为）双形态一三人称全姿态与全技能采帧见 `HuzuoPoseCapture`，霜部·寒泽一三人称全姿态与全技能采帧见 `HanzePoseCapture`，与凌渊共用测试相机 `TrainingCamera` |
| `client/gui/polish/` | 面板控件、主题与异步操作检查，客户端样张入口为上级目录 PanelGallery 和 ButtonExamples，实际导航见 InteractionCapture，AI 席位编辑见 lobby/AiEditorCapture，训练、完整界枢、设置和战绩分别见 TrainingConsoleChecks、FullHubCapture、SettingsMatrix 和 HistoryInteractionChecks，采样对照为 PanelBenchmark |
| `client/audio/` | PanelAudioChecks 核对显式界面声音路由、优先级和去重 |
| `client/gui/astral/` | 原生存档列表、封面、搜索与旧配置检查（WorldLibraryChecks） |
| `client/firstperson/` | 第一人称武器姿态、轨迹、接触与手势检查（听虚·界一三人称 30/60/120 fps 运动学、连续性、镜像与顿挫围栏见 `JieMotionChecks`） |
| `gametest/mixin/` | 测试专用 Mixin（受 Fabric Mixin 隔离规范保留） |

---

## 3. 工具目录（`tools/`）

| 子目录 | 职责 |
| --- | --- |
| `fabric/` | 核心快检与 CI 工具（`verify-fast.py`、Play 注册与编解码比对 `play_protocol.py`、`code-nav.py`、角色与测试索引 `hero_index.py`、版本与验收证据比对 `evidence.py`、Issue/PR 进度同步 `sync_progress.py`、`audit-resources.py`、`check_namespace.py`、`run-ci-gametests.py` 等） |
| `balance/` | `evaluate.py` 读取快照与可选的受压记录、AI 对局摘要，生成本地评估首页、来源清单与分项报告 |
| `balance/java/` | 平衡快照导出 Java 源码（Gradle `balanceSnapshot` sourceSet） |
| `balance/archived/` | 历史快照比对基线（`zh_cn.json`） |
| `balance/calibration/` | 十六名角色的连招模型按 `replay_registry.py` 选择，`combo_calibration.py` 推进动作与事件，`evaluate_roster.py` 对照快照、等级、配点和分支，`roster_view.py` 生成本地交互页面。`build_role_editor.py` 从快照与中文语言文件更新或核对 `role-balance-editor.html` 内嵌数据，回归见 `test_build_role_editor.py`。凌渊与寒泽见 `sword_frost_calibration.py`，千里冰封新旧快照的结算顺序见 `test_frozen_expanse_calibration.py`，夜影单目标影分身模型见 `yingxiao_calibration.py` |
| `balance/replay/` | `run_ai_matches.py` 串行执行[六席 AI 完整局](../../tools/balance/replay/AI_MATCHES.md)，支持按 ID 选角、全角色换边及原六人数字阵容。`ai_budget.py` 独立复核模拟负载批次。`ai_matches.py` 比较逐席行为与指定构筑，`ai_coordination.py` 从批次清单和时间线配对复算[接敌、脱节和建筑变化](../research/ai-team-decision.md#复验与取舍)。`lineup_audit.py` 列出并分析[十种三人对阵](../../tools/balance/replay/AI_MATCHES.md#十种三人对阵)，回归见 `test_lineup_audit.py`。`human_reference.py` 按[匿名真人样本说明](../../tools/balance/replay/HUMAN_REFERENCE.md)比较整局。`roster_pressure.py` 核验引擎受压记录与攻速封顶排除项，回归见 `test_roster_pressure.py`。`economy_audit.py` 检查收入和购点。夜影配对发行包与三路影匕事件对照见 `replay-yingxiao.py` |
| `balance/scenarios/` | 平衡测试场景与连招定义（含 `combos/`） |
| `arena-check/` | 双桥版地形由 `build_cherry_frontline.py` 读取 `cherry_frontline.json`，通过 `cherry_terrain.py` 和 `cherry_plaza.py` 写入隔离副本。用 `frontline_minimap.py` 生成或逐像素复核底图，用 `package_cherry_scaled.py --frontline` 清理和验证发行包。战区、大厅、训练场的结构构建、打包与小地图导出。`prepare_ai_map.py` 从[获授权的樱隙地图](../../tools/balance/replay/AI_MATCHES.md#使用指定地图)只读提取六份 3v3 配置及主世界地形，供 `run_ai_matches.py --world` 建立独立测试实例。导入隔离检查见 `test_prepare_ai_map.py` |
| `assets/models/` | 角色/小兵/特效资产与模型构建脚本。诡戏双生用 `build_twins.py` 重建戏服、武器和飞行网格，`opera_weapons.py` 负责分层开刃和材质。奇诺的四态步枪、弹匣和双炮由 `build_qinuo.py --arsenal-only` 调用 `qinuo_arsenal.py` 重建，近远景共用装置源模型。经典野怪由 `build_classic_monsters.py` 输出规格、可编辑模型、纹理和物品定义。 |
| `assets/weapons/` | 角色武器与弹体模型生成脚本。重建基础模型后运行 `python tools/assets/weapons/finish_weapons.py`，按实际 UV 烘焙材质并恢复 GUI 专用物品定义。刻衡、铆钉、凌渊和伊珂的生成器直接将底图写到 `art_source/weapon-finishes/base/`。其余底图在烘焙前同步到同一目录。 |
| `model-check/` | 模型共面、朝向与缩放校验工具 |
| `firstperson/` | 离线第一人称预览公共框架（`heroes/`、`shuo/` 为分角色预览，`shuo/EclipsePreview.java` 使用无手矩阵投影朔月刀鞘，`shuo/assemble_capture.py` 合成训练场演示） |
| `vfx/models/`、`vfx/preview/`、`vfx/textures/` | 特效网格、离线预览器与像素贴图/序列帧生成工具。基础图集生成后运行 `java tools/vfx/textures/DrawCombatMaterials.java`，生成磁能、辉光、印记和七组四帧纹理。赤霄六组四帧图集用 `java tools/vfx/textures/DrawChixiao.java` 生成，分阶段投影见 `PreviewWarSpiritMeshes.java`。天刑的六组八帧贴图由 `tools/vfx/textures/` 中的 `draw_thunder_pixel_frames.py` 和 `prepare_thunder_pixel_flipbooks.py` 依次生成、打包；`PreviewThunderPixelVfx.java` 可离线预览 |
| `audio/` | 音效源拉取、分层合成与音频准备脚本。`prepare_interface.py` 从双语台词母版导出角色语音并检查事件、字幕和时长，`voice_review.py` 生成离线试听页 |
| `ui/` | UI 切图、头像/界面打包、小地图图标与界面预览工具 |
| `mcpfabric/` | 后台游戏统一入口 `dev-session.py`、进程归属校验 `session_control.py`、停止小窗 `session_panel.py` 与 `StopGame.java`、双端场景 `capture_scene.py`、训练场操作 `scene_setup.py`、视频合成 `scene_media.py`、MCPFabric 验收适配器与 RPC |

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
4. **演进同步**：新增或重命名包/工具子目录后，同步更新本文件；`validate_docs.py` 会确定性校验本文件列出的目录路径是否真实存在。
