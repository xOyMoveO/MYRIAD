---
name: myriad-realm-physics
description: 万象的移动平台、滑翔、重力、水体、时间域或空间门原型。
---

# 万象的移动平台、滑翔、重力、水体、时间域或空间门原型。

从仓库根读 AGENTS.md 和 [对应规格](../../../docs/design/realmfall/systems/README.md)，再按本轮范围查[工作项](../../../docs/design/realmfall/roadmap/work.tsv)。本技能不授予发布或外发权限。

记录世界与平台坐标、站立面、权威刻和作用对象。分离比赛时钟与 ActionTime。G1–7、M1–4 分步记录通过边界。复核双端跳离只继承一次平台速度，测碰撞、死亡与重连。涉及接入读 myriad-fabric。

用任务编号、Q 编号与证据位置交接。改台账后从仓库根运行 `python tools/realmfall/rebuild.py` 并复核派生差异。
