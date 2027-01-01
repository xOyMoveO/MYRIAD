---
name: myriad-realm-creatures
description: 制作诸界降临生物、载具、首领阶段、掉落及阵营战术奖励。
---

# 制作诸界降临生物、载具、首领阶段、掉落及阵营战术奖励。

从仓库根读 AGENTS.md 和 [对应规格](../../../docs/design/realmfall/content/worlds.tsv)，再按本轮范围查[工作项](../../../docs/design/realmfall/roadmap/work.tsv)。本技能不授予发布或外发权限。

查对应世界的生态与争夺章节，先定义状态转移、仇恨、近战窗口、弱点与中止条件。以角色注册ID关联。双队同时引导、退出、同刻死亡、重连不得多结算。载具控制与本体互斥。

用任务编号、Q 编号与证据位置交接。改台账后从仓库根运行 `python tools/realmfall/rebuild.py` 并复核派生差异。
