# 万象（MYRIAD）

- **诸界降临**：先读 [myriad-realmfall](.agents/skills/myriad-realmfall/SKILL.md)，按[设计入口](docs/design/realmfall/README.md)的任务、决策和验收边界执行。

- 对外名「万象 / MYRIAD」，新角色题材不限于修仙；模组身份、20 角色 ID 对照、旧版《仙凡劫》/ NeoForge 隔离与开发边界见 `docs/协作开发与内部命名.md`。

## 分支、PR 与文档同步

- 每项更改先新建并切换到独立工作分支，所有合入远端 `main` 的改动统一通过 GitHub PR，不在 `main` 上直接修改或直推。
- **临时工作树**创建或借用前读[工作树与交付](docs/notes/task-worktrees.md)，用 `task_tree.py` 登记。先导出交付物再发链接，暂停时预览，结束时执行 `finish` 回收本任务的树并回读保留原因。
- **堆叠 PR** 在父分支合入后和最终交付前按[合入核对](docs/agents/issue-tracker.md#堆叠-pr-合入核对)检查目标和主线实际内容。
- 创建或更新 PR 前，按实际变更同步所有受影响文档（`README.md`、`docs/fabric/codebase-map.md`、`docs/协作开发与内部命名.md`、`GLOSSARY.md` 及相关 `docs/`；公开文档不写个人环境、本机路径或临时 PR 状态），并运行 `python .agents/skills/myriad-docs/scripts/validate_docs.py`。

## 导航指针

- **Fabric 平台接入**：调整加载器依赖、初始化、注册、网络或 Mixin 时，先读 [myriad-fabric](.agents/skills/myriad-fabric/SKILL.md)。
- **Issue tracker**：需求、规格和实施任务记录在 `xOyMoveO/MYRIAD` 的 GitHub Issues；读取、发布或更新任务前，先读 `docs/agents/issue-tracker.md`。
- **Triage labels**：使用五个默认分流标签；应用或变更分流状态前，先读 `docs/agents/triage-labels.md`。
- **Domain docs**：采用 single-context 布局（根目录 `GLOSSARY.md` 与 `docs/adr/`）；探索代码、讨论领域术语或提出设计决策前，先读 `docs/agents/domain.md`。
- **数值平衡与快照**：涉及角色数值、购点与专精、经济或战场节奏变更时，使用 `myriad-balance` 技能，入口见 `docs/balance/snapshot.md` 与 `docs/balance/roster-modes.md`。
- **代码目录索引**定位源码、测试和工具前查[对应目录](docs/fabric/codebase-map.md)。新增、迁移或调整目录职责时同步索引，功能细节写入对应手册。
- **3D 模型与第一人称动作**：新增或重制任何 3D 手持/道具/建筑/实体模型前，先读 `minecraft-ai-generate-bbmodel` 技能（落盘 `art_source/` `.spec.json` + `.bbmodel` 并用 `tools/assets/models/render_bbmodel.py` 或 Blockbench MCP 验收）；新增或调整第一人称武器/补给姿态与使用动作前，先读 `myriad-firstperson-animation` 技能。
- **角色特色表现**：第一人称武器检视必须联动角色独有的机制或主题。每位新角色必须制作专属第三人称动态装饰，可进一步联动技能。制作与验收见[角色开发手册](docs/fabric/character-touchpoints.md#角色特色表现)。
- **战斗特效**：新增或重制角色普攻、技能特效时，按 [角色开发手册](docs/fabric/character-touchpoints.md) 的「战斗特效规范」执行。将多个高清、华丽的 2D 特效叠加在三维空间中，让各层随同一动作、轨迹或命中事件联动，形成连贯的动态效果。
- **角色开发与修改触点**：角色精修从 `myriad-character` 按本轮阶段选专项，单独采集直接用 `mcpfabric-client-acceptance`。新增可玩角色或修改/重做现有角色技能、HUD、文案、网络包或平衡导出前，先读 `docs/fabric/character-touchpoints.md`。
- **后台游戏验收**按[工具说明](tools/mcpfabric/README.md)用 `python tools/mcpfabric/dev-session.py`，按变更选[玩家操作回归](docs/verification/journeys.md)。默认隐藏并释放鼠标，用户需操作时才显示或抓鼠标。`up` 后执行 `down` 并用 `status` 核对无残留。
- **MC 26.3 平台陷阱与本地快检**：涉及自定义维度、渲染／天空／HUD Mixin、客户端命令拦截、超 48³ 结构或跑本地快速检查前，先读 `docs/fabric/mc26-3-gotchas.md`。
- **次元之界与维度契约**：涉及维度注册（`myriad:lobby` / `myriad:arena_3v3` / `myriad:training_ground`）、大厅 `SavedData` 键（保持 `minecraft:myriad`）、存档兼容或交付 `6_myriad.jar` 前，先读 `docs/notes/zero-realm-integration.md`。
- **Java 导航**优先用 `uv run tools/fabric/code-nav.py`。角色用 `hero`，长文件先 `outline` 再 `symbol`，跨类用 `batch`，原版用 `mc`。缓存受限用 `python -B tools/fabric/code-nav.py locate` 或 `text`，见[用法](docs/fabric/mc26-3-gotchas.md)。
- **文档治理**：新增、移动、重命名或清理 `docs/` 文档时，使用 `myriad-docs` 技能（总索引见 `docs/README.md`）。
- **代码审查标准**：代码审查（`/code-review`）时读取根目录 `CODING_STANDARDS.md`。
