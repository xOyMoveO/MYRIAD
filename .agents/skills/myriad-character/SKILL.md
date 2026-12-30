---
name: myriad-character
description: 万象 MYRIAD 角色精修、局部机制修改、角色制作和整合验收入口。按当前工作阶段选择专项。
---

# 万象角色制作

以仓库当前分支的配置、角色定义和测试入口为准。在改动前按项目协作约定建立独立分支。按需求从相应阶段开始，完成用户指定的阶段。只给出策划时，交付角色方案即可；制作完整角色时，走到游戏内验收与交付。[协作约定](../../../AGENTS.md) · [内部命名与代码入口](../../../docs/协作开发与内部命名.md) · [角色术语](../../../GLOSSARY.md)

## 先按本次交付选入口

- **局部修改**。改角色机制先读[角色触点](../../../docs/fabric/character-touchpoints.md)，用 `uv run tools/fabric/code-nav.py hero <id>` 核对实际绑定、调用链和关联测试。按需看下方第 2、3、5 节。变更涉及共享存储、网络或跨系统边界时再查[综合开发](../myriad-dev/SKILL.md)对应段落。
- **整套制作**。从第 1 节起，按阶段进入专项。开始改模型用 `minecraft-ai-generate-bbmodel`，生成图像用 `game-image-generation-rules`，调整第一人称动作先用 [myriad-firstperson-animation](../myriad-firstperson-animation/SKILL.md)，制作或修改技能特效先读[分层特效规范](../myriad-fabric/references/layered-vfx.md)。按实际变更分别选音效、图标、数值或文档治理。
- **整合验收**。从第 5 节开始。只做实机采集可直接用 [mcpfabric-client-acceptance](../mcpfabric-client-acceptance/SKILL.md)，复用已有验收和版本信息，注明需复测项。仅观察动作、声音或模型时无需加载对应制作技能。

同一会话切换子票时先核对差异，已读且仍适用的规则直接沿用。用户点名的技能和 `AGENTS.md` 必读条件始终保留。不要把链接列表当作开工阅读清单。

## 1. 定义角色与首测规则

- 先写清角色的定位、最常用的一套操作、敌方应对方式和适用战场，再围绕这些决策设计题材、武器和声画。
- 定义普攻和八个候选技能。Q、W 都可学习，被动、E、R 分别二选一，并支持交叉搭配。被动选定后随英雄等级升阶，主动技能按现行规则投点。列出每项的命中范围、目标阻挡、伤害或增益、冷却、资源和可打断时机。
- 标出原型数值与关键试验。涉及成长、伤害预算或数值平衡时，用项目的 `myriad-balance` 核对当前公式、同定位角色与樱隙前线 3v3 基准。注明伤害在何处取总物攻、额外物攻或法强。[平衡专项](../myriad-balance/SKILL.md) · [固有属性成长](../../../docs/adr/0012-role-stat-growth-budget.md)

## 2. 用占位资源做可玩原型

- 从一个操作循环着手。在隔离测试世界用训练场选到角色，以最低限度的模型和反馈跑通输入、服务端判定、状态同步和本地表现。先用真实输入验证核心手感，再大量制作专属资源。
- 位移参数同时设计距离、用时、起停和接招窗口。分别试玩开阔地、贴身和墙边，确认目标距离或落点可达，撞墙和受控时能正确停止。需要接下一招时，检查停步是否及时交还输入、预输入是否执行一次、位移中断时是否清理。
- 复用服务端的目标校验、施法、伤害、护盾与扫掠碰撞链路。客户端按同步状态表现。把局部缓时纳入适用的起手、位移和弹体进度，冷却和已经生效的效果按真实时间结算。[局部行动进度](../../../docs/adr/0001-local-action-time.md)

## 3. 补全候选技能和玩家入口

- 核对 `CharacterType`、`FirstGroupSkills`、`FirstGroupGrowth` 和 `data/myriad/role_rework/` 的现行入口。角色绑定负责候选、成长和资源，具体机制归属该角色的技能类。共用运行时复用已有的选点、效果和位移操作。[角色触点速查](../../../docs/fabric/character-touchpoints.md) · [万象开发架构与索引](../myriad-dev/references/architecture.md)
- 按交付范围接入训练场、正式选角、图鉴、界枢、HUD 和语言资源。验收被动升阶、分支互斥、可混搭组合、蓝耗和冷却，以及说明数值与实际结算一致。角色离场、死亡、换角或重连时，逐项核对需结束的施法、位移及临时状态。
- 扩充正式角色池时，同步根目录 README 中受影响的阵容信息。在限制为训练原型的范围内，按该范围验收选角入口与状态清理。

## 4. 制作并接入角色资源

**每位新可玩角色必须交付全套专属第一人称和第三人称动作。** 制作前按[角色特色表现](../../../docs/fabric/character-touchpoints.md#角色特色表现)逐项列出待机、移动与疾跑、各段普攻、全部主动技能及分支、角色特有形态和武器检视。两种视角都要做起手、衔接、打断与收招。第三人称包含全身骨架、持械和可见观察者同步。缺少任一视角或招式时，在交付清单中保留缺项。

- **第一人称武器检视与第三人称装饰。** 检视时让武器动作与角色独有的机制或主题联动。每位新角色必须制作专属第三人称动态装饰，参考素岚的分羽，常态有动态，可额外联动技能。按[角色特色表现](../../../docs/fabric/character-touchpoints.md#角色特色表现)检查完整检视、打断接招、装饰运动和复位。
- **技能特效。** 普攻与技能都要将多个高清、华丽的 2D 特效叠加在三维空间中，让各层随同一动作、轨迹或命中事件联动，形成连贯的动态效果。先核对服务端命中形状、实际端点与时序，再规划像素动画在空间中的朝向、遮挡和消散。遇到贴纸感、特效暗示错误范围或模型违和时，参照[分层特效规范](../myriad-fabric/references/layered-vfx.md)和[天刑图例](../myriad-fabric/references/tianxing-vfx.md)。
- **模型与外观。** 用 `minecraft-ai-generate-bbmodel` 制作适合立方体的 Blockbench 模型，保存可编辑源文件，并验证运行模型的握点、朝向、纹理与所需的视角。用 `game-image-generation-rules` 制作和检查头像、技能说明场景或特效贴图。[建模专项](../minecraft-ai-generate-bbmodel/SKILL.md) · [图像资产专项](../game-image-generation-rules/SKILL.md)
- **动作与战斗反馈。** 沿用纯无手第一人称管线，以真实握点定义轨迹，检查左右主手、准星留白、接招和取消。预警对齐服务端的锁向和范围，出手、命中与中断反馈跟随各自事件。可对照天刑的挥砍、铆钉的重量反馈和落霞的释放时点。[第一人称运动学](../../../docs/adr/0009-first-person-weapon-kinematics.md) · [落霞美术实例](../../../docs/design/luoxia-art.md)
- **图标与音效。** 用仓库的 `myriad-skill-icons` 处理八个候选图标，并在实际界面大小检查辨识度。用 `myriad-audio` 接入声音，按实际触发事件试听起手、释放和命中，在连发或多人同时出手时检查叠播。[图标专项](../myriad-skill-icons/SKILL.md) · [音效专项](../myriad-audio/SKILL.md)

## 5. 验证与交付

- 新角色逐招核对第一人称、本地第三人称和可见观察者视角。提交运动学检查与可复现的实机采帧入口，分别记录自动化结果、实机证据和待人工验收项。

- 构建并按角色专项、共用战斗和玩家入口的受影响范围运行 GameTest（`python tools/fabric/run-ci-gametests.py --offline --hero <id>`）。行为断言复用 `BehaviorAssertions`，长时间/跨区块多场地复用 `GameTestArena`。有共享状态的专项用独立进程逐项运行，核对报告中的实际匹配与通过用例。检查发行包内的模型、贴图、声音、语言和技能绑定。[Fabric 构建与测试入口](../../../docs/fabric/README.md)
- 用独立客户端测试实例复核键鼠输入、视角、可读预警、碰撞与连招（最短采集示例：`python tools/mcpfabric/dev-session.py capture-scene chixiao-q`，结果在 `outputs/scenes/<运行目录>/`；后台会话由“停止游戏”小窗或 `dev-session.py down` 回收）。改动网络或跨玩家表现时，验证施放者和观察者两端。用实机录像核对检视联动、第三人称装饰常态运动及多层特效在命中、挥空和打断时的衔接。用客观测试记录判定与同步，用人工试玩判断手感、视觉、听感及对抗平衡。[客户端验收专项](../mcpfabric-client-acceptance/SKILL.md)
- 交付时用 `tools/fabric/evidence.py diff` 与 `tools/fabric/sync_progress.py`（默认仅预览）核对源码提交、构建产物、自动验证、实机证据、跳过项与待人工项，按仓库协作约定更新受影响的说明并提交 PR。
