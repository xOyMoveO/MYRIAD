---
name: myriad-realm-terrain
description: 制作万象次元模板、动态地图布局，测试跨局复原或升级时使用。
---

# 制作万象次元模板、动态地图布局

从仓库根读 AGENTS.md 和 [对应规格](../../../docs/design/realmfall/systems/README.md)，再按本轮范围查[工作项](../../../docs/design/realmfall/roadmap/work.tsv)。本技能不授予发布或外发权限。

对照地图指纹、落点、保护区和两个阵营的撤离通路。先离线跑越界、外来方块、半写失败；实图只用隔离副本。保存修改前像、进行中意图与关闭校验。失败隔离，不能用无条件填充清图。

用任务编号、Q 编号与证据位置交接。改台账后从仓库根运行 `python tools/realmfall/rebuild.py` 并复核派生差异。
