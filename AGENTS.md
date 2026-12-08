# 万象（MYRIAD）

- 对外名「万象 / MYRIAD」，新角色题材不限于修仙；模组身份、16 角色 ID 对照、旧版《仙凡劫》/ NeoForge 隔离与开发边界见 `docs/协作开发与内部命名.md`。

## 分支、PR 与文档同步

- 每项更改先新建并切换到独立工作分支，所有合入远端 `main` 的改动统一通过 GitHub PR，不在 `main` 上直接修改或直推。
- 创建或更新 PR 前，按实际变更同步所有受影响文档（`README.md`、`docs/fabric/codebase-map.md`、`docs/协作开发与内部命名.md`、`GLOSSARY.md` 及相关 `docs/`；公开文档不写个人环境、本机路径或临时 PR 状态），并运行 `python .agents/skills/myriad-docs/scripts/validate_docs.py`。

## 导航指针

- **Issue tracker**：需求、规格和实施任务记录在 `xOyMoveO/MYRIAD` 的 GitHub Issues；读取、发布或更新任务前，先读 `docs/agents/issue-tracker.md`。
- **Triage labels**：使用五个默认分流标签；应用或变更分流状态前，先读 `docs/agents/triage-labels.md`。
- **Domain docs**：采用 single-context 布局（根目录 `GLOSSARY.md` 与 `docs/adr/`）；探索代码、讨论领域术语或提出设计决策前，先读 `docs/agents/domain.md`。
- **数值平衡与快照**：涉及角色数值、购点与专精、经济或战场节奏变更时，使用 `myriad-balance` 技能，入口见 `docs/balance/snapshot.md` 与 `docs/balance/roster-modes.md`。
- **代码目录索引与落位规范**：定位功能对应的源码、GameTest 或工具目录，或新增文件、拆分子包前，先读 `docs/fabric/codebase-map.md`。
- **3D 模型与第一人称动作**：新增或重制任何 3D 手持/道具/建筑/实体模型前，先读 `minecraft-ai-generate-bbmodel` 技能（落盘 `art_source/` `.spec.json` + `.bbmodel` 并用 `tools/assets/models/render_bbmodel.py` 或 Blockbench MCP 验收）；新增或调整第一人称武器/补给姿态与使用动作前，先读 `myriad-firstperson-animation` 技能。
- **角色开发与修改触点**：新增可玩角色或修改/重做现有角色技能、HUD、文案、网络包或平衡导出前，先读 `docs/fabric/character-touchpoints.md`。
- **MC 26.3 平台陷阱与本地快检**：涉及自定义维度、渲染／天空／HUD Mixin、客户端命令拦截、超 48³ 结构或跑本地快速检查前，先读 `docs/fabric/mc26-3-gotchas.md`。
- **Java 大文件导航与 MC 源码速查**：浏览超长 Java 文件（如 `AbilityRuntime`、`PlayerDataProvider`、`LaneSystem`）或查 MC 26.3 原版类签名/字节码时，优先用 `uv run tools/fabric/code-nav.py`（`outline` / `symbol` / `find` / `mc`），避免整文件通读或手写 `javap` 拆 jar（用法见 `docs/fabric/mc26-3-gotchas.md`）。
- **文档治理**：新增、移动、重命名或清理 `docs/` 文档时，使用 `myriad-docs` 技能（总索引见 `docs/README.md`）。
- **代码审查标准**：代码审查（`/code-review`）时读取根目录 `CODING_STANDARDS.md`。
