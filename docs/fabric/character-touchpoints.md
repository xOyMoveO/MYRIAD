# 角色开发与修改触点速查

本手册同时适用于**新增可玩角色**与**修改 / 重做现有角色**。先按下方触点清单和符号索引定位，再按需分段读取源码，避免整本通读共享大文件（如 `AbilityRuntime.java`、`PlayerDataProvider.java`、`zh_cn.json`）或无关汇总测试。

## 1. 两条任务路径与必检触点

### 路径 A：修改 / 重做现有角色（必查 8 处）

| # | 触点 | 权威路径 | 关键约束 |
| --- | --- | --- | --- |
| 1 | 技能实现与私有状态 | `src/main/java/com/myriad/character/skills/<id>/` | 角色私有运行态（分身、印记、门、棱镜、领域等）放角色包独立类，不在 `PlayerData` / `AbilityRuntime` 堆叠角色专属字段与大分支；并在 `AbilityRuntime.clear(ServerPlayer)` / `clearAll()` 挂接清理 |
| 2 | 技能注册与数据定义 | `src/main/resources/data/myriad/role_rework/*.json`、`FirstGroupSkills.java`、`FirstGroupGrowth.java` | 8 候选技能（Q/W 固定，被动/E/R 二选一）ID、消耗、冷却与服务端实现严格同源 |
| 3 | HUD 副资源状态栏 | `src/main/java/com/myriad/client/hud/CombatHudRoleStatus.java` | 通过注册表按角色 ID 接入，仅展示本角色相关实时状态，避免在无关状态外溢 |
| 4 | 技能文案与介绍卡 | `src/main/resources/assets/myriad/lang/zh_cn.json`、`en_us.json`、`SkillTooltipDescriptions.java`、`assets/myriad/skill_choice/metrics.json` | 数值、冷却与条件与服务端结算公式同源，清干净旧技能文案与 `GLOSSARY.md` 禁用旧术语 |
| 5 | 视觉与减动效兼容 | `src/main/java/com/myriad/client/particle/AbilityMeshParticle.java`、`AbilityVfxGeometry.java` | 所有角色粒子主题默认响应 `LobbyClient.reducedMotion()`；自定义渲染与几何路径须覆盖 `reduced=true` 简化分支 |
| 6 | 网络包与协议版本 | `PayloadTypeRegistry` 双向 Play 注册、消息定义与 `NetworkProtocol.java` | 新增、删除或改变通道、方向、字段或编解码时递增 `NetworkProtocol.VERSION`，同步 `README.md` 和双端回归。快检覆盖内嵌消息、请求和回执 |
| 7 | 数值平衡快照导出 | `tools/balance/java/com/myriad/game/SkillEffects.java`、`*SkillEffects.java`、`RosterSnapshot.java` | 角色技能或核心机制变更后同步平衡导出实现，并跑 `bash ./gradlew --offline exportBalanceSnapshot` 核对输出 |
| 8 | 专项与汇总 GameTest | `src/gametest/java/com/myriad/game/`、`src/gametest/resources/data/myriad/test_instance/*.json` | 补齐角色机制专项（覆盖正反例 + 风墙/刻衡缓时/墙体/死亡换角重开断线清理），行为断言复用 `BehaviorAssertions`，长场景/跨区块多场地复用 `GameTestArena`（自动区块续期与逐跳诊断），再按第 3 节按需同步受影响的汇总回归测试 |

### 路径 B：新增可玩角色（路径 A 全部 + 以下 4 处）

| # | 触点 | 权威路径 | 关键约束 |
| --- | --- | --- | --- |
| 9 | 角色枚举与选角入口 | `src/main/java/com/myriad/character/CharacterType.java`、`CharacterActions.java` | 注册唯一内部 ID、显示名、成长配置与技能槽绑定；确认选角、训练场、图鉴、界枢均可见且离场清理完整 |
| 10 | 模型、贴图、图标与音效 | `src/main/resources/assets/myriad/`（`models/`、`items/`、`textures/`、`sounds.json`） | 参考 `.agents/skills/myriad-character/SKILL.md` 及建模、图标、音效、纯无手第一人称专项技能；交付前过 `audit-resources.py`，并对新增贴图/音频按[体积优化指南](../notes/mod-size-optimization.md)运行 `uv run tools/fabric/mod_size.py optimize-png` / `optimize-ogg` 与 `check` |
| 11 | 平衡注册覆盖 | `tools/balance/java/com/myriad/game/SkillEffects.java` | 新增角色必须有显式效果导出覆盖（由 `verify-fast.py` 校验） |
| 12 | 公开文档与阵容同步 | `README.md`、`docs/协作开发与内部命名.md`、`RosterRetirementChecks.java` | 同步现役名单、简要特性和独立的保留角色测试样本。运行 `validate_docs.py` 和 `python tools/fabric/check_retired_roster.py`，同时检查发行包时追加 `--jar <jar>` |

每个候选技能用自身 ID 作为 `iconAlias`，在 `SkillIcon` 直接映射至 `textures/gui/skill_icons/` 下独立的 256×256 PNG（与 `textures/gui/portraits/` 头像及 `textures/vfx/` 大型角色翻书一致，独立按需加载、不进入全局图集）。二段与拔刀状态保留独立路径。运行 `python tools/ui/check_skill_icons.py` 核对。

### 刻衡的延迟伤害

[刻衡验证](../verification/keheng.md)列出候选兼容键、伤害时序、预输入、构筑及人工体验项。修改共享伤害入口时，同时检查独立时间记录时不扣盾、结算时不重算防御和致命伤害规避。新增多段伤害时区分真实刻和局部行动刻。

### 原地蓄力与移动

使用 `Cast.windup` 时，移动系数为零表示原地蓄力。客户端屏蔽方向键和跳跃，服务端通过 `AbilityRuntime.locksWindupMovement` 拦住延迟到达的走位和起跳，保留转向与自然下落。眩晕、沉默、击退和实际离开原地的判定仍由施法逻辑处理。允许走动的前摇使用正的移动系数。岑渡「架渡」完成准备后的架矛阶段另有移动收招规则。

回归时向 `handleMovePlayer` 发送带转向的移动包，核对原地出手与最终方向。直接用 `setPos` 改变坐标只覆盖外力移位，无法模拟玩家走位。

### 双语技能审阅

写悬停摘要时，先说玩家如何操作、命中谁、会发生什么。限制行解释免疫、打断、重复命中等例外。玩家可见的说明写本地化技能名，涉及可选分支时写技能类别。操作提示读取实际绑定，未绑定时在完整说明中提示未绑定，在紧凑标签中显示槽位。构筑码沿用内部槽位编码。技能文案不列举其他角色的专属技能或装置名称；需要说明交互时，使用投射物拦截、实体障碍、可破坏障碍物等通用机制，并保留拦截后是否爆炸、落点是否生成等本技能自身效果。带独立效果的机制在 `TermHints` 登记中英文名称，用 `myriad.term.*` 提供双语解释。单纯计数用名称区分即可。角色、技能和道具完整译名优先于其中偶然包含的术语片段；独立机制词仍提供释义。角色图鉴和 1v1 盲选的角色悬浮窗共用名称、定位、难度、伤害类型及两项技能侧重。图鉴另显示收藏和个人记录。入门要点放在角色详情页，按操作顺序写出起手、时机和后续动作。图鉴与界枢共用默认字体。英文详解优先读取 `.desc`，部分角色沿用 `.description`。

从服务端结算找出受影响的目标、触发条件、失败与反制路径、特殊豁免和结束状态。对照技能定义里的默认说明、简体中文与英文的实际显示文案，核对各项信息。以青萝借命为例，治疗量和护盾量相同，仍需说明谁能得到致命伤保护、保护怎样消耗、透支结束时会发生什么。

`python tools/fabric/audit-resources.py --quick` 按技能绑定检查说明中的命名字段和治疗、护盾序号。完整说明可用 `{support0}` 等序号，悬停参数和限制行仅展开 `descriptionFields`，摘要直接显示。报告的 `skill_text.review_differences` 只列出各语言独有的字段，供审查固定数字或不同表述。未知字段和残缺花括号会导致参数检查失败。改动动态字段来源后同步检查 `tools/fabric/skill_text.py` 的识别规则，并用 `python tools/fabric/run-ci-gametests.py --offline training_ui` 逐阶运行实际解析器，确认没有残留模板。

### AI 补位适配

- 角色修改涉及施法条件、资源、移动或技能选择时，同步核对 `game/ai/tactics/` 的出手与养成。原六人的策略在 `AiHeroCombatRouter` 内。其余角色从 `AiBrainFactory.policyFor` 定位到对应的 `AiHeroPolicy` 子类。
- 新适配为两套构筑分别指定分支、学习次序和购点，按本人状态及已释放的可见观测决策。由 `AiPolicyExecutor` 提交动作，特殊输入复用玩家的服务端校验。选点在服务端接受预览时开始计时。两条路径共用 13° 转向要求、6 刻落点宽限、15 刻超时和取消后 14 刻退避。冰墙仍单独检查队友安全，青萝可重选受援人。动作被接受后才推进连招。核对 `AiHeroPool` 定位、自动选角及单人点名。
- 适配可攻击的替身或装置时，按玩家可见范围采样，随延迟观测交给 `AiFarmTarget`。双生副身和纸人只传本席可见、视线畅通的位置，按坐标排序，不标真假。驻地炮还要求奇诺对本方可见、炮位已公开且本席能直视炮位。界和双生的普攻不选炮。用 `ai_perception` 分别检查遮挡、消失和真实命中。
- 通过 `AiPolicyFixture` 为核心动作和取消条件构造受控场景。同步 `ai_matches.py` 的 `HERO_NAMES` 和 `run_ai_matches.py` 的 `ROSTER`，按[整局实验说明](../../tools/balance/replay/AI_MATCHES.md#按-id-选角与全角色回归)检查换边、分槽回执和自然拆晶。

### 武器与随身装置的模型精度

- 新做或重制武器时，先从听虚·界之前的角色中挑同类实物对照。近战看夜影的影刺、朔的刀鞘、焚诀的长刀和天刑的雷剑，机械分件看铆钉的冲击锤和伊珂的虹轨。对照可编辑模型、侧面轮廓与游戏内握持画面。
- 让结构体现材料与用途。刀刃分开做刃口、斜面、刀脊、护手和缠柄。枪械分开做机匣、枪管、枪口内膛、瞄具、供弹和枪托。装置的光学组件、推进器、武器挂点要有厚度和遮挡。多形态在相同机位也应能靠剪影认出。
- 按实物尺寸展开 UV，长刃纹样或机匣接缝在相邻分件上连续。用纹理表现拉丝、漆面、刻纹、织物和磨边，避免大块纯色、粗像素阶梯和重复拉伸的小色块。模型精度以实际画面判断，方块数与贴图尺寸仅作排查依据。
- 保留可编辑规格、Blockbench 源文件与可复现的生成入口。检查正侧斜视图、第一人称待机和检视、旁观视角与运动过程。近景要看得清结构，远景保留轮廓、发射方向和状态提示。随身装置按每帧的角色位置和朝向取样，部署后固定在世界坐标，检查移动、转身、召回时的跳动与重影。

### 模型导出与遮挡检查

1. 从各自的规格和 Blockbench 源模型生成原生物品与战斗网格。武器使用浮雕材质时先运行 `python tools/assets/weapons/finish_weapons.py`，在删面前收集完整 UV。小面片按覆盖范围采样浮雕，透明度沿用底图。
2. 在仓库根目录运行 `python tools/model-check/separate_surfaces.py`（需要 Pillow）。它按实际支点旋转，错开同向重合面，保持网格相邻面的公共顶点。原生模型只删整面被同一刚性分件内封闭、不透明方块完全遮挡的面。保留可编辑源稿，供拆件与改动作后重新导出。
3. 樱隙野怪的整模保留与源稿一一对应的方块，用 `python tools/arena-check/export_cherry_rift_animations.py` 按骨骼分件后删面，用 `--check` 核对。云铸峡的对应流程已集成在 `tools/assets/models/build_cloudforge.py`。
4. 运行 `python tools/model-check/check_coplanar.py --strict` 和 `python -m unittest discover -s tools/model-check`。检查范围包括原生方块模型与战斗网格。另在游戏里检查转身、疾跑、分件相交和半透明材质。腰带随躯干固定，后摆从腰带下缘绕轴摆动，漂浮物应给手臂和头饰留出活动空间。

### 角色特色表现

**新增可玩角色时，必须同时制作完整的第一人称武器动作和第三人称全身动作。** 每个动作都要能从实际操作进入，按角色机制衔接、取消或收招。逐项核对本人和可见观察者的表现。

| 动作 | 第一人称 | 第三人称与观察者 |
|---|---|---|
| 待机与移动 | 持握、呼吸、起步、转向、疾跑、停步及跑动接招 | 协调躯干重心、双臂、握点和步幅，区分正常奔跑与技能突进 |
| 普攻 | 每一段及强化普攻，覆盖真实攻速下的起手、出手、命中反馈和恢复 | 同步出手与连段次序，保留每一段的轮廓，空挥不触发挥手 |
| 技能与形态 | Q、W、E 和 R 的全部分支、续段、被动触发动作和形态切换，按机制补齐蓄放、持续攻击、换弹等动作 | 同步可见的前摇、释放、持续、打断和结束，动作方向对应实际轨迹，隐藏私有信息 |
| 检视与复位 | 专属检视、左右主手、检视中接招与回握 | 本地第三人称可见完整检视，武器、身体和装饰协调复位。仅向观察者展示已公开的动作 |

随角色提交 30、60、120 fps 运动学检查和可复现的实机连续采帧入口。检查镜像、近裁剪、准星留白、重复采样、命中顿挫与握点。保留各招式的第一人称、第三人称正侧面样张，并在双端检查可见战斗动作。分别记录实现、自动化、实机证据和人工体验结论。

- **普攻与跑姿**。近战先解析辅助选取，再决定是否预测出手。空挥不抬手，不中断已有动作。实际发射的弹体和已经开始的攻击保留完整动作。奔跑时保留各自的持械方向与重心，步幅跟随原版步相。技能突进使用各自的姿态。双手长兵要按实际掌距和滑握量检查两掌到刃根和杆尾的净空。
- **第一人称武器检视**。为角色设计专属检视动作，明确展示哪个武器细节、如何触发角色特色表现、怎样回到持握姿态。例如检视机械锤时侧转锤身，露出压力表，表针随当前蓄压摆动，活塞随之回落。通用翻转或换色无法单独满足要求。检视只读战斗状态，不消耗资源或触发技能。左右主手都要检查完整播放和攻击打断，确保立即接招。
- **第三人称动态装饰**。每位新角色都要制作符合自身轮廓、材质与机制的专属装饰。参考素岚的分羽设计，为新角色单独设计活动部件和运动方式。常态下也要能看见装饰自身的动态，例如悬环缓转、披带随步伐摆动。仅随人物骨架整体移动的静态挂件不合格。
- **可选的技能联动**。装饰可随蓄力、技能释放或资源变化展开、变形或收束。联动时以可见的同步状态为准，打断或结束后回到对应常态。用第三人称和其他玩家视角检查待机、跑动、转身及施法，确认装饰不穿身、不遮挡预警，换角后无残留。

### 战斗特效规范

撤销包由 `AbilityVisualLifetime` 按施法者、主题和技能分组。单实例结束保留迟到帧保护，清除角色时不影响其他角色。粒子入队、更新、提交绘制和测试回放共用存活条件。角色自行决定预警、弹道、护盾和场地的几何替换规则。

所有角色新增或重制普攻、技能特效时，**将多个高清、华丽的 2D 特效叠加在三维空间中，让各层随同一动作、轨迹或命中事件联动，形成连贯的动态效果**。

- **层间联动**：说明各层由什么带动、在哪里衔接、何时消散。例如挥刀时刃光贴着刀锋推进，拖尾沿刀锋走过的弧线展开，命中时冲击环从实际接触点扩散，余辉沿原轨迹依次熄灭。已出手后落空时保留刀光和拖尾，省去命中冲击。重复叠亮同一张图或多层各自循环都不满足联动要求。
- **清晰度与层次**：按实际显示尺寸制作高清素材，近看轮廓和纹理清晰。主效果、流光和余辉沿武器、弹道或作用范围布置，错开前后位置、高度和朝向，转动镜头时仍能看清方向和边界。
- **动画与时序**：用序列帧、沿路径流动的高光或动态几何表现变化。起手、释放、命中与消散跟随实际技能时序。循环和连续同步时保持相位衔接，避免跳帧、闪烁或反复从首帧开始。
- **配色与可读性**：同一角色沿用统一的主色和纹样，亮色突出关键动作。通过层次和节奏表现华丽感，避免杂色、密集碎光或多层纹样争抢视线。保留目标轮廓、危险范围和反制提示。
- **实机检查**：从正面、侧面和斜上方观察完整施法，检查连续施放、打断和结束时的衔接与清理。低粒子或减少动效时优先精简装饰层，保留关键提示。判断连贯性时查看实机动态画面，单帧截图只用于检查构图与细节。

## 2. 共享大文件按需定位索引（先 `rg -n`，勿整本通读）

- **`AbilityRuntime.java`（~1,500 行）**：
  - 冷却与技能急速：`rg -n "effectiveCooldownTicks|GUARD_" src/main/java/com/myriad/character/ability/AbilityRuntime.java`
  - 状态清理与重置：`rg -n "public static void clear" src/main/java/com/myriad/character/ability/AbilityRuntime.java`
  - 独立弹体追踪/缓时/擦弹：`rg -n "registerProjectile|trackArrow|projectileRate|shatterProjectile" src/main/java/com/myriad/character/ability/AbilityRuntime.java`
  - 控制/净化/施法态：`rg -n "cleanseControls|cleanseSlows|winding\(|moving\(|controlled\(" src/main/java/com/myriad/character/ability/AbilityRuntime.java`
  - 命中与伤害回调：`rg -n "modifyDamage|public static void hit\(|onDamageTaken|onHeroKilled" src/main/java/com/myriad/character/ability/AbilityRuntime.java`
- **玩家数据、选角和生命周期**：
  - 状态与 HUD 同步：`PlayerData`、`BattleSnapshots`
  - 选角与升级：`CharacterActions.chooseCharacter`、`CharacterActions.upgradeSkill`
  - 对局状态清理与退出：`PlayerLifecycleSystem.clearMatchPlayerState`、`PlayerLifecycleSystem.onPlayerLoggedOut`
- **`zh_cn.json` / `en_us.json`（各 ~2,000 行）**：始终先 `rg -n "<hero_id>|<skill_prefix>" src/main/resources/assets/myriad/lang/` 获取精确行号，再分段读写。

## 3. 受影响汇总 GameTest 快速定位

先用 `uv run tools/fabric/code-nav.py hero <id>` 查看角色枚举、技能 JSON、八个绑定、直接引用或同名前缀的网络包与测试注册。共享快照、间接引用和跨角色回归还需结合实际调用链核对。

导航与 `run-ci-gametests.py --list --hero` 共用 `tools/fabric/hero_index.py`。例如凌渊的一剑开天还挂在 `first_group`，凌渊和寒泽共用 `balance_roster_sword_frost`。新增间接依赖时维护 `RELATED`，历史命名放在 `ALIASES`。再用角色 ID 或旧技能 ID 补查未登记的测试。

[场景采集](../../tools/mcpfabric/README.md) 支持赤霄 Q 命中与挥空、E-B 风墙对照、一级 R 拒绝和凌渊四剑融剑（最短命令：`python tools/mcpfabric/dev-session.py capture-scene chixiao-q`，产物归档于 `outputs/scenes/<运行目录>/`；后台长驻会话可通过“停止游戏”小窗或 `dev-session.py down` 结束）。双方的事件和视频供人工验收，不替代人工观感/听感/手感确认。

```sh
rg -n "<hero_id>|<old_skill_id>" src/gametest/java/com/myriad/game/
```

常见跨角色汇总专项（在 `CombatRegressionTests.java` 按分组注册）：
- **角色组回归**：`myriad:first_group`、`myriad:roster_a`、`myriad:roster_b`、`myriad:roster_delivery`
- **战斗、特效与长场地基线**：`myriad:combat_regression`、`myriad:hero_action_time`、`myriad:combat_feedback`、`myriad:vfx_lifecycle_visibility`、`myriad:long_arena_stability`
- **UI 与成长/伤害公式**：`myriad:training_ui`、`myriad:damage_growth`、`myriad:balance_calibration_damage`、`myriad:cherry_first_ten_damage`

## 4. 精确验证命令与批量 TDD 节奏

`runGameTestServer` 每次需冷启动 Fabric 服务端。开发期间先用秒级编译过完一整个机制模块或 2–3 个联动技能，再按阶段里程碑批量跑 GameTest，并将长日志落盘后只抽摘要：

```sh
# 1) 秒级编译快检（主源码 + GameTest 源码）
bash ./gradlew --offline compileJava compileGametestJava

# 2) 按角色查看并执行。也可直接传单个或多个测试 ID
python tools/fabric/run-ci-gametests.py --list --hero sulan
python tools/fabric/run-ci-gametests.py --offline --hero sulan
python tools/fabric/run-ci-gametests.py --offline rivet_integration

# 焚诀专用客户端检查，独立世界内验证炉温倒计时、过热拒招、重劈与空挥、泄压回血、85 温 Q 裂地波及左右手截图，不运行跨维度烟测
bash ./gradlew --offline runGameTestClient -PmyriadGameTests -PmyriadFenjueClientTest

# 焚诀对练取证，双方各 88 帧。独立复测并记录实际音效事件，生成带声短片需要 FFmpeg、中文字体和本地游戏音效缓存
bash ./gradlew --offline runGameTestClient -PmyriadGameTests -PmyriadFenjueClientTest -PmyriadFenjueCapture
python tools/firstperson/assemble_fenjue_duel.py

# 焚诀 W→Q 焦径导火取证（25 温流焰导火 + 50 温低粒子横移避开 + 撞墙短停/过期）
bash ./gradlew --offline runGameTestClient -PmyriadGameTests -PmyriadFenjueClientTest -PmyriadFenjueRoutes
python tools/firstperson/assemble_fenjue_duel.py --routes

# 焚诀实跳落地，草地、石砖、半砖和深板岩砖上的同机位昼夜火海
bash ./gradlew --offline runGameTestClient -PmyriadGameTests -PmyriadFenjueClientTest -PmyriadFenjueLighting

# 焚诀八构筑双方取证与明暗/低粒子/3v3 重叠压测（4 组 E/R × 双被动 × 成功/反制 × 攻防双方）
bash ./gradlew --offline runGameTestClient -PmyriadGameTests -PmyriadFenjueClientTest -PmyriadFenjueBuilds
python tools/firstperson/assemble_fenjue_builds.py

# 3) 本地 3–4 秒确定性快检（资源、命名空间、文档、术语、平衡覆盖、协议版本）
python3 tools/fabric/verify-fast.py

# 4) 平衡快照导出与完整构建
bash ./gradlew --offline exportBalanceSnapshot build

# 5) 版本证据比对、局部重跑与 Issue 进度同步预览（默认只读预览，写入需显式 --publish --target）
python tools/fabric/evidence.py diff --manifest build/reports/fabric-ci/evidence-latest.json
python tools/fabric/sync_progress.py --issue <编号> --manifest build/reports/fabric-ci/evidence-latest.json
```
