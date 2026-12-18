---
name: myriad-docs
description: 在《万象 MYRIAD》仓库中新增、移动、重命名、清理或同步项目文档，以及校验文档结构、ADR 编号、内部链接与角色事实一致性时使用。
---

# 万象 MYRIAD 文档治理与校验

本技能定义仓库文档的单一结构契约：用**严格区**守住核心入口与工具契约，用**命名自由区**承接日常设计与专题记录，并用确定性脚本防止散放、重号、断链和事实漂移。

## 1. 选位规则：严格区 vs 命名自由区

落笔前先按文档职责定位目标位置，再写入：

### 严格区（固定文件名或固定格式，脚本强制把关）

- **仓库根目录 `*.md`**（仅允许以下 4 个固定入口）：
  - `README.md`：面向公开玩家与贡献者的入口（不含本机路径或临时 PR 状态）。
  - `AGENTS.md`：Agent 协作约定与导航指针。
  - `GLOSSARY.md`：单上下文游戏领域术语表（仅收录游戏领域语言，不混入仓库工程词）。
  - `CODING_STANDARDS.md`：`/code-review` 审阅标准（仅记录无法机械化的判断准则）。
- **`docs/` 顶层**：仅允许 `docs/README.md`（总索引）与 `docs/协作开发与内部命名.md`（开发者总入口），以及下文列出的 9 个命名子目录。
- **`docs/agents/`**（Matt skills 契约，禁止增删或改名）：固定保留 `domain.md`、`issue-tracker.md`、`triage-labels.md`。
- **`docs/adr/`**（Matt `domain-modeling` 架构决策记录）：文件名必须为 `NNNN-<kebab-case>.md`，四位序号全局唯一且文件含一级标题 `# ...`；遵循极简 `ADR-FORMAT`，仅在满足“改造成本高 + 缺上下文易困惑 + 存在真实权衡”三条件时新增。
- **`docs/fabric/`**：固定保留 `README.md`、`codebase-map.md`、`mc26-3-gotchas.md`、`arena-fixture.md`、`character-touchpoints.md` 五份常青工程手册。
- **`docs/balance/`**（半严格区）：必须保留 7 份核心契约（`snapshot.md`、`roster-modes.md`、`combat-rules.md`、`economy-runtime.md`、`role-stat-growth.md`、`calibration-3v3.md`、`implementation-handoff.md`）；其余平衡专题 `.md` 可按需增删，禁止在其中放非 Markdown 文件或日期化交接流水。

### 命名自由区（目录名固定，内部自由放置）

以下 5 个目录名称固定，内部可自由新建、命名、分层嵌套（允许放专题草稿、带日期的过程记录或阶段交接）；当前无文件的目录**按需懒建**，不提交空 `.gitkeep`：

| 目录 | 适用内容 |
| --- | --- |
| `docs/design/` | 角色策划、系统设计稿、美术来源记录 |
| `docs/prompts/` | 美术、动作、特效、头像等 AI 提示词 |
| `docs/research/` | 面向一手资料的调研笔记（兼容 `research` 技能） |
| `docs/verification/` | 按需留存的实机验收与原型对照说明 |
| `docs/notes/` | 备忘、草稿、专题说明与其他未归类文档 |

## 2. 同步与清理纪律

- **代码变更同步**：新增/调整角色、技能定义（`data/myriad/role_rework/*.json`）、命令、目录结构、工具链版本或玩法入口时，按实际源码同步 `README.md`、`docs/协作开发与内部命名.md`、`docs/fabric/codebase-map.md` 与受影响文档；术语变更同步 `GLOSSARY.md`。
- **过时内容清理**：已完成阶段的交接文档、一次性 PR 验收流水与大型录屏默认删除，由 Git 历史追溯；需要保留给测试脚本读取的图片/夹具应放入 `tools/`，不借放 `docs/`。
- **零本机路径泄漏**：公开与仓库文档中不写入个人本机绝对路径；描述规则示例时使用占位符（如 `<user>`）。

## 3. 确定性校验闭环

每次新增、移动、重命名、删除或同步文档后，必须运行校验脚本直至全部 `ERROR` 清零：

```sh
python .agents/skills/myriad-docs/scripts/validate_docs.py
```

该脚本同时已接入 `python tools/fabric/verify-fast.py`。检查范围：
- **ERROR（阻断）**：根目录与 `docs/` 顶层白名单、严格子目录固定文件与命名、ADR 序号唯一性与标题、半严格区 `docs/balance/` 核心文件与交接名约束、全仓 Markdown 相对链接完整性、`docs/fabric/codebase-map.md` 目录路径真实性、`docs/协作开发与内部命名.md` 与 `CharacterType.java`/`role_rework/*.json` 角色事实一致性、公开网络协议与发行包名、Fabric ID 与资源命名空间、个人本机路径泄漏。
- **WARN（提示）**：自由区/平衡区出现带日期的疑似一次性过程文件名、`docs/` 单文件超过 10 MB、ADR 序号跳号。收到 `WARN` 时逐条核对是否应清理或瘦身，再决定留存。

## 4. 主动演进本技能

若在开发或文档整理中认为本技能有需要修改之处——例如出现新的高频文档类型、需要新增固定锚点文件、需要增设/调整命名自由目录、或校验脚本存在过严误报与漏检盲区——**必须主动向用户提出修改本技能（`SKILL.md`）及 `scripts/validate_docs.py` 的具体方案**，待确认后同步更新规范、索引（`docs/README.md`）与校验脚本，不得静默绕过规则或将文档塞入不匹配的目录。
