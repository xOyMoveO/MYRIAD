# 万象 MYRIAD 文档索引

[诸界降临设计与制作总索引](design/realmfall/README.md) · 设计台账、世界规格、验收与原型路线。

本目录按**严格区 + 命名自由区**两层治理，完整规则与自我演化约定见 [.agents/skills/myriad-docs/SKILL.md](../.agents/skills/myriad-docs/SKILL.md)，确定性校验脚本为 `python .agents/skills/myriad-docs/scripts/validate_docs.py`（同时已接入 `python tools/fabric/verify-fast.py`）。

## 根目录固定文档

| 文件 | 职责 |
| --- | --- |
| [README.md](../README.md) | 面向玩家与贡献者的公开入口 |
| [AGENTS.md](../AGENTS.md) | Agent 协作约定、分支流程与导航指针 |
| [GLOSSARY.md](../GLOSSARY.md) | 万象游戏领域术语表（单上下文，仅收录游戏领域概念） |
| [CODING_STANDARDS.md](../CODING_STANDARDS.md) | `/code-review` 审阅标准（仅记录无法机械化的判断准则） |

## `docs/` 顶层固定入口

- [协作开发与内部命名.md](协作开发与内部命名.md)：Fabric ID、资源命名空间与联机协议来源（校验脚本同步核对 README 与源码）、工具链、源码入口、20 名现役角色显示名与内部 ID 对照及协作边界。

- [临时工作树与交付文件](notes/task-worktrees.md)说明创建、借用、导出和回收。堆叠提交见[合入核对](agents/issue-tracker.md#堆叠-pr-合入核对)。
- [Mod 体积审计与资源优化指南](notes/mod-size-optimization.md)提供发行 JAR 与贴图/音频的体积预算、幂等优化工具和质量护栏，供新增内容复用。
- [按改动复测玩家操作](verification/journeys.md)涵盖界面、连续动作、AI 行为和发行地图入口。

## 操作与战斗体验

- [对局房间与 AI 接管](design/match-rooms.md)给出公开房间、接管交接、专服恢复和观战的目标规则、界面参考与验收场景，供重构实施使用。

- [双图 AI 宏观决策与复验](design/joint-macro.md)说明联合分工、[侧击与伏击](design/joint-macro.md#侧击包抄与伏击)、[困难档接战](design/joint-macro.md#困难档接战与退守)、[营地预约、野区收益与推进](design/joint-macro.md#野区收益和守塔代价)、回线时窗、视野边界、混队信号、抽象反例、[同角色换边试验](verification/ai-match-v1.md#开局分工与反野换边试验)与无渲染整局复跑。另见[信息边界决定](adr/0018-macro-information-boundary.md)。

- [星穹斗场 1v1 竞技场设计](design/duel-arena.md)与[分阶段开发及验收计划](design/duel-arena-plan.md)，另见[同世界双地图安装与校验](../maps/duel-arena/README.md)。
- [双岸 · 云铸峡三维实施规格](design/cloudforge.md)收录 3v3 候选场地的施工定位、概念视角、开山、补给与巡灯规则，以及从灰盒到真人对照的验收步骤。
- [樱隙前线的草丛、真视与排眼](design/cherry-brush.md)说明隐蔽、显形、反侦查及队友视野的边界。
- [樱隙前线的实装与验证](verification/cherry-frontline.md)记录双桥、八片草、小地图和 AI 的复验方式。

- [万象五项体验精修方案](design/万象五项体验精修方案.md)涵盖快捷绑键、命中反馈、受击方向、击杀播报和小地图指挥，附实现边界与验收用例。

- [二十角色战斗特效与双生轮盘](verification/roster-vfx.md)记录分支取样、续播节奏和指令操作。
- [世界观与全角色档案](design/hero-lore.md)收录万象世界观总览及全部 20 名现役角色的出处、执器、语录、生平、技艺与轶事，与游戏内图鉴故事同步。

## AI 对局与角色平衡

- [樱隙前线 AI 团队决策与执行](research/ai-team-decision.md)比较队令同步、个人效用、联合分工和到场时间估计，说明受控反例、指定地图整局与服务器开销的复核方法。
- [樱隙 · 双岸](design/cherry-banks.md)提供单线三人的二维地图、随机山口、补给与巡灯、跑跳行程及[星落环境对照](design/cherry-banks.md#为什么先保留两次巡灯)。
- [单线三人战场的二维推演](research/arena-simulation.md)比较主路、两翼、阵容、兵线与经济，说明旧图回测偏差与实图证据边界。
- [AI 整局与全阵容评估](balance/ai-and-roster-evaluation.md)列出合成战场、难度互换、全角色构筑与服务端受压试验的复跑入口。指定六席或检查全部二十名 AI 时见[按 ID 选角与全角色回归](../tools/balance/replay/AI_MATCHES.md#按-id-选角与全角色回归)。
- [全角色默认构筑明细](balance/default-builds.md)列出每个角色的三套团队和 1v1 属性采购、专精、循环与原技能顺序。
- [角色固有属性与技能调整](balance/role-stat-growth.md)记录赤霄、寒泽、青萝的生效条件、对照数据与回归检查。
- [平衡快照](balance/snapshot.md)说明导出规则和覆盖范围。[全阵容与对局模式](balance/roster-modes.md)区分角色平衡、地图供给与真人整局证据。
- [战斗帧时间和网络复测](verification/battle-performance.md)记录合成双端、限速、五席 AI 与导航网格的可比范围。
- [AI 补位首版验收记录](verification/ai-match-v1.md)保留初版测试与人工核对项。当前难度和行为以现行实现及评估说明为准。
- [AI 利用友方技能与侧翼野区](verification/ai-ally-benefits.md)列出二十名角色提供的效果、受益方行为与清野回线的实图复验方式。
- [AI 技能规避与回春丹](verification/ai-skill-avoidance.md)逐项列出二十名角色的可见预警、反应边界、用药条件与服务端复测结果。

## 严格约束子目录

| 目录 | 定位 | 规则摘要 |
| --- | --- | --- |
| `docs/agents/` | Agent 工作流配置 | 固定保留 `domain.md`、`issue-tracker.md`、`triage-labels.md` |
| `docs/adr/` | 架构决策记录 | 必须为 `NNNN-<slug>.md`、四位序号唯一且含一级标题 |
| `docs/fabric/` | Fabric 26.3 工程常青手册 | 固定保留 `README.md`、`codebase-map.md`、`mc26-3-gotchas.md`、`arena-fixture.md`、`character-touchpoints.md` |
| `docs/balance/` | 数值平衡契约与快照（半严格） | 必须保留 7 份核心契约文档，其余平衡专题 `.md` 可按需增删 |

## 界面与联机验证

[战术地图与团队信号验收](verification/tactical-signals.md)记录双入口基线、键位迁移、情境指令、回应与状态分享。

[原生界面需求与验收对照](verification/interface-coverage.md)按画面、服务端能力、自动检查、实机和人工体验分别追踪。

## 命名自由子目录

以下 5 个子目录名称固定，内部可自由新建、命名与嵌套（仅做断链、本机路径等基础卫生校验；空目录按需懒建，不提交占位文件）：

| 目录 | 用途 |
| --- | --- |
| `docs/design/` | 角色策划、系统设计稿、美术来源记录（如 `luoxia-art.md`） |
| `docs/prompts/` | AI 美术、动作、特效与头像提示词 |
| `docs/research/` | 面向一手资料的专题调研笔记（兼容 `research` 技能） |
| `docs/verification/` | 按需留存的实机验收与原型对照说明 |
| `docs/notes/` | 备忘、草稿、专题说明与其他未归类文档 |
