---
name: myriad-realm-art
description: 诸界降临场景、建筑、模型、动作、画面、声音资产制作与验收。
---

# 诸界降临场景、建筑、模型、动作、画面、声音资产制作与验收。

从仓库根读 AGENTS.md 和 [对应规格](../../../docs/design/realmfall/production/README.md)，再按本轮范围查[工作项](../../../docs/design/realmfall/roadmap/work.tsv)。本技能不授予发布或外发权限。

先核对资产编号和镜次。模型按 minecraft-ai-generate-bbmodel，持械按 myriad-firstperson-animation，声音按 myriad-audio。纯无手，左右镜像。分别提交可编辑源、低动效预警与实机对照。不可把概念图登记为入包资源。

用任务编号、Q 编号与证据位置交接。改台账后从仓库根运行 `python tools/realmfall/rebuild.py` 并复核派生差异。
