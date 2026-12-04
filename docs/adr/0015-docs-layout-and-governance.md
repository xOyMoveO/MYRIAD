# 采用严格区与命名自由区两层文档治理，清理历史流水而非建归档目录

Status: accepted

2026-12-04 确认。随着 16 名角色开发与 Fabric 26.3 迁移推进，`docs/` 顶层散落了旧策划、提示词与阶段交接，`docs/fabric/` 与 `docs/verification/` 积累了 300 余份一次性流水和上百 MB 媒体，导致核心入口与源码事实漂移、ADR 出现 `0009` 重号、链接失效难以察觉。

决定将仓库文档划分为**严格区**（根目录 5 份固定文档、`docs/` 顶层白名单、`docs/agents/`、`docs/adr/`、`docs/fabric/` 及半严格的 `docs/balance/`）与 **5 个命名自由子目录**（`docs/design/`、`docs/prompts/`、`docs/research/`、`docs/verification/`、`docs/notes/`，空目录按需懒建），由 `.agents/skills/myriad-docs/scripts/validate_docs.py` 在 `tools/fabric/verify-fast.py` 中强制校验。

已完成阶段的交接文档、迁移流水与一次性验收媒体直接删除并由 Git 历史追溯，不另建 `docs/archive/`；自由子目录内允许保留用户显式需要的阶段或过程文档，但工具测试夹具归回 `tools/`（不再借放 `docs/verification/`）。当未来出现新的高频文档类型或结构需求时，通过主动演进 `myriad-docs` 技能与校验脚本扩展白名单，而非绕过规则在顶层散放。
