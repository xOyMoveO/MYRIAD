# 万象·诸界降临

**MYRIAD — Convergence of Realms**　/　Realmfall　/　「每一场战斗，都是一个世界的降临。」

一生万物，万物有灵。诸界殊途，终可相逢。

21 轮、427 项已确认设计。玩家在选角前知道两个候选，开战后根据预告决定接线、转场或改造路线。争夺改变下一次攻防的团队能力，始终保留水晶胜负与原有竞技结算。所有内容按计划分批实现。本文不表示新世界已进入发行版。

[交互总览（本地浏览器打开）](overview.html) · [完整决策台账](decisions/index.tsv) · [抽取、异象与平衡](rules.md) · [技术与故障边界](systems/README.md) · [探索、收藏及剧情](exploration/README.md)

## 十界与归墟

- P1 [倒悬天都](realms/01-skycity/README.md) · 天穹守望者 / 天穹坠临 / 天城复苏
- P2 [鲸落海](realms/02-whale-sea/README.md) · 深渊噬鲸者 / 深海葬歌 / 鲸歌万里
- P3 [万门驿](realms/03-gate-station/README.md) · 千面守门人 / 万象通途 / 万界同归
- P4 [千机城](realms/04-machine-city/README.md) · 万机之主 / 战争协议 / 停战之日
- P5 [永夜鬼市](realms/05-ghost-market/README.md) · 无相城隍 / 冥夜封城 / 天亮了
- P6 [逆时废都](realms/06-time-ruins/README.md) · 末代守时者 / 时序重构 / 明日终于到来
- P7 [万生母巢](realms/07-mother-tree/README.md) · 荒古树神 / 森罗降诞 / 世界开花
- P8 [星陨荒原](realms/08-starfall/README.md) · 吞星巨兽 / 天体裁决 / 再造星辰
- P9 [天地倾覆](realms/09-inversion/README.md) · 两仪镇界神 / 天地易位 / 天地相见
- P10 [荒神过境](realms/10-worldbearer/README.md) · 蚀界魔 / 号令荒神 / 神明回首
- P11 [万界归墟](realms/11-convergence/README.md) · 归墟之主 / 万象重构 / 万象新生

## 制作入口

[P0 技术交接与回退](verification/handoff.md) · [双图试验依赖与验证记录](verification/trials.md) · [P0 原型实图结果与重跑方法](verification/p0.md) · [GitHub 总任务](https://github.com/xOyMoveO/MYRIAD/issues/562) · [P0 阶段](https://github.com/xOyMoveO/MYRIAD/issues/563)

- [阶段与原型](roadmap/work.tsv) · [GitHub编号](roadmap/issues.tsv) · [各世界实施分解](roadmap/modules.tsv) · [分工与提示词](production/prompts.md)
- [世界表、英雄、伙伴、强化与分镜](content/worlds.tsv) · [十种异象](balance/anomalies.tsv) · [20×11兼容矩阵](balance/heroes.tsv)
- [美术与音频计划](production/assets.tsv) · [制作规格、变更与分镜](production/README.md) · [验证与发布](verification/README.md) · [实施状态与证据](production/status.tsv)
- [基础决策](decisions/foundation.tsv)及各世界目录 decisions.tsv、[整合与交付决策](decisions/delivery.tsv)为访谈来源。综合表与离线页由仓库根运行 `python tools/realmfall/rebuild.py` 重建。实施状态、任务编号和原始决策独立保存。手工证据不要直接写入派生文件。
- 已有项目约束见[协作说明](../../协作开发与内部命名.md)、[目录索引](../../fabric/codebase-map.md)、[专服与托管](../../notes/zero-realm-integration.md)。离线总览可检索任务、Q编号、世界名与机制。
