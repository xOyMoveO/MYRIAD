# 万象 MYRIAD 文档索引

本目录按**严格区 + 命名自由区**两层治理，完整规则与自我演化约定见 [.agents/skills/myriad-docs/SKILL.md](../.agents/skills/myriad-docs/SKILL.md)，确定性校验脚本为 `python .agents/skills/myriad-docs/scripts/validate_docs.py`（同时已接入 `python tools/fabric/verify-fast.py`）。

## 根目录固定文档

| 文件 | 职责 |
| --- | --- |
| [README.md](../README.md) | 面向玩家与贡献者的公开入口 |
| [AGENTS.md](../AGENTS.md) | Agent 协作约定、分支流程与导航指针 |
| [GLOSSARY.md](../GLOSSARY.md) | 万象游戏领域术语表（单上下文，仅收录游戏领域概念） |
| [CODING_STANDARDS.md](../CODING_STANDARDS.md) | `/code-review` 审阅标准（仅记录无法机械化的判断准则） |
| [CHANGELOG.md](../CHANGELOG.md) | 面向玩家与维护者的更新记录 |

## `docs/` 顶层固定入口

- [协作开发与内部命名.md](协作开发与内部命名.md)：模组身份、工具链、源码入口、16 名现役角色显示名与内部 ID 对照及协作边界。

## 严格约束子目录

| 目录 | 定位 | 规则摘要 |
| --- | --- | --- |
| `docs/agents/` | Agent 工作流配置 | 固定保留 `domain.md`、`issue-tracker.md`、`triage-labels.md` |
| `docs/adr/` | 架构决策记录 | 必须为 `NNNN-<slug>.md`、四位序号唯一且含一级标题 |
| `docs/fabric/` | Fabric 26.3 工程常青手册 | 固定保留 `README.md`、`codebase-map.md`、`mc26-3-gotchas.md`、`arena-fixture.md`、`character-touchpoints.md` |
| `docs/balance/` | 数值平衡契约与快照（半严格） | 必须保留 7 份核心契约文档，其余平衡专题 `.md` 可按需增删 |

## 命名自由子目录

以下 5 个子目录名称固定，内部可自由新建、命名与嵌套（仅做断链、本机路径等基础卫生校验；空目录按需懒建，不提交占位文件）：

| 目录 | 用途 |
| --- | --- |
| `docs/design/` | 角色策划、系统设计稿、美术来源记录（如 `luoxia-art.md`） |
| `docs/prompts/` | AI 美术、动作、特效与头像提示词 |
| `docs/research/` | 面向一手资料的专题调研笔记（兼容 `research` 技能） |
| `docs/verification/` | 按需留存的实机验收与原型对照说明 |
| `docs/notes/` | 备忘、草稿、专题说明与其他未归类文档 |
