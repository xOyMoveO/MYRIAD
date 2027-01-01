---
name: myriad-realmfall
description: 诸界降临资料片总控，启动或交接 Realmfall 阶段时使用。
---

# 诸界降临资料片总控

从仓库根读 AGENTS.md 和 [对应规格](../../../docs/design/realmfall/README.md)，再按本轮范围查[工作项](../../../docs/design/realmfall/roadmap/work.tsv)。本技能不授予发布或外发权限。

从 roadmap/work.tsv 找阶段或原型。按 Q 编号检索 decisions/index.tsv，联读世界 25 节与 production/status.tsv。分清当前实现、下一件可验证成果、外部动作授权。新功能隔离，验收前不入正式池。多个分工只安排互不重叠的任务，汇合后重验共享接口。

用任务编号、Q 编号与证据位置交接。改台账后从仓库根运行 `python tools/realmfall/rebuild.py` 并复核派生差异。
