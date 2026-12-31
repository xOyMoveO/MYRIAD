---
name: myriad-realm-acceptance
description: 诸界降临版本验证、复现实验、发布证据与验收缺口追踪。
---

# 诸界降临版本验证、复现实验、发布证据与验收缺口追踪。

从仓库根读 AGENTS.md 和 [对应规格](../../../docs/design/realmfall/verification/README.md)，再按本轮范围查[工作项](../../../docs/design/realmfall/roadmap/work.tsv)。本技能不授予发布或外发权限。

按 L1–L6 记录同一提交、硬件、种子、场地、实际跑到的测试数。实图捕获先读 mcpfabric-client-acceptance，用独立世界并关闭后台会话。明确自动结果、真人观察与未覆盖项，按 Q425 列出证据。

用任务编号、Q 编号与证据位置交接。改台账后从仓库根运行 `python tools/realmfall/rebuild.py` 并复核派生差异。
