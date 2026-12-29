# 万象界面翻新 · 需求与验收对照

范围取自 [总任务 #393](https://github.com/xOyMoveO/MYRIAD/issues/393) 与 [b8f1a2ef 固定设计稿](https://github.com/xOyMoveO/MYRIAD/tree/b8f1a2ef49dda7bc6c938c30376730807893569f/art_source/interface)。需求确认、视觉评审、代码落地与人工体验分别记录。原型及示例数据仅用于比对。每个 Q 的主责票按正文归属，跨票协作列在依赖栏。共 121 项及 Q66.1、Q66.2 两个细项。

- 画面编号对应 [交接画板](https://github.com/xOyMoveO/MYRIAD/blob/b8f1a2ef49dda7bc6c938c30376730807893569f/art_source/interface/README.md) 的 01 主菜单、02 暂停、03 设置、04 大厅、05 选角、06 战斗、07 界枢及备战、08 赛后。没有独立稿的页面注明最近入口。
- “复用、改造、新增、另期”描述相对原有能力的工作类型。“已接入”只表示存在对应运行路径。“部分”列明剩余实现或规格差异。“待做”仍有功能缺口。Q97 的三维回放和视频导出另行排期。
- 自动、实机、人工各列独立。待验表示尚无足够证据。部分通过仅限括号内的证据范围。自动化或单帧截图不能代签人工体验。
- 在仓库根目录执行 `python tools/ui/check_interface_coverage.py`。另有完整设计检出时追加 `--design "<设计检出>/docs/design/万象界面翻新"`。脚本仅核对编号、归属、字段、类名和证据标记。
- [性能与验收原文](https://github.com/xOyMoveO/MYRIAD/blob/b8f1a2ef49dda7bc6c938c30376730807893569f/docs/design/万象界面翻新/13-性能指标与验收清单.md) 要求比较同设备、同画质和同负载的热稳态。战斗 HUD 额外平均帧时目标 ≤ 1 ms，静态界面 ≤ 2 ms，战斗平均帧率降幅 ≤ 5%，首次可操作 ≤ 100 ms，重复开关后资源占用应趋于稳定。

## 当前集成版

### 防御塔与经典血条

对照 [d4b29dc5](https://github.com/xOyMoveO/MYRIAD/tree/d4b29dc524af263232e35f181a63222524158a83/src/main/java/com/myriad/client/render)。英雄、兵线、野怪、首领仍走经典皮肤和分段绘制。准星攻击目标方法、队友卡、英雄快照、姓名解析、护盾及主资源绘制、残影、控制提示和首领顶栏画法保持一致。保留瞄准可见首领时的空闲栏预览与授权校验。防御塔的生命数字和条长共用当前观察者收到的快照。

[专项采集](../../tools/mcpfabric/README.md#防御塔实景采集)使用仓库樱隙前线 3v3 缩小版，1920×1080、GUI 3，英文客户端与集成服，单人补位加五个 AI，经过轮选和十秒准备进入战斗。前后为独立对局，比较同一塔位和观察角度，阵容与局内时刻会变化。改前 `9e08d16f` 相对 `549d7c25` 只增加测试，改后为 `5ba727d7`。

| 观察点 | 修改前 | 修改后 |
| --- | --- | --- |
| 己方一塔，4 格 | [塔顶出屏后无血条](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/towers/before-close.jpg) | [塔身可见时保留](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/towers/close.jpg) · [准星指地](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/towers/close-free.jpg) |
| 己方一塔，15 格 | [原版模式只有名牌](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/towers/before-vanilla.jpg) | [原版模式](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/towers/vanilla.jpg) · [完整模式](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/towers/ally.jpg) |
| 敌方一塔，15 格 | [塔名和锁定警告重叠](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/towers/before-enemy.jpg) | [避开预警](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/towers/enemy.jpg) · [受伤](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/towers/damage.jpg) · [摧毁](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/towers/destroyed.jpg) |
| 视线与回归 | 同轮在独立副本中临时加墙 | [墙后隐藏](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/towers/wall.jpg) · [水晶](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/towers/crystal.jpg) · [队友](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/towers/team.jpg) |

- **樱隙塔血**的 15 格观察点准星未命中实体。4 格的原对照角度碰到塔的判定箱，另拍准星指地画面确认不要求瞄准。测试用指定伤害量调用服务端伤害流程，双方记录从 6000/6000 变为 3900/6000，摧毁后收起。插入石墙后服务端快照不含该塔，客户端已加载的实体也无法获得有效血条。水晶仍显示 14000/14000。
- 初次使用普通近战事件未能打掉塔，改用测试指定的伤害量并检查是否真的摧毁。另一次选角时随机出生点落在虚空，改用地图中路起点。定点采图、人工造墙和加速打塔只核验显示与同步。56,379 项客户端断言通过。未在此轮采齐小兵、野怪、首领、英雄带盾、六真人联机、5v5 和拥挤视野的画面，人工验收待定。

### 经典对局 HUD

画面 06 的对局布局与外观已按后续要求恢复为 [d4b29dc5 的实际界面](https://github.com/xOyMoveO/MYRIAD/tree/d4b29dc524af263232e35f181a63222524158a83/src/main/java/com/myriad/client/hud)。下面的 Q67–Q73、Q78、Q81 以经典样式为准。旧图与原性能采样仅保留版本记录。其余界面、技能绑定、战术地图与信号、命中、来袭方向、击杀和信息权限保持独立。

| 相同场地和窗口 | 恢复前 | 恢复后 |
| --- | --- | --- |
| 天刑 · 1920×1080，GUI 3 | [顶部比分、左侧地图](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/classic-hud/before-battle.jpg) | [左上阵营队友、右上地图、圆形头像](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/classic-hud/after-battle.jpg) |
| 天刑 · 1280×960，GUI 4 | [窄屏技能在下](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/classic-hud/before-small.jpg) | [窄屏技能在上](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/classic-hud/after-small.jpg) |
| 焚诀 · 1280×960，GUI 4 | [原主题热量条](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/classic-hud/before-heat.jpg) | [经典热量条与低血边框](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/classic-hud/after-heat.jpg) |

- **经典对照**使用[同一采集程序](../../tools/mcpfabric/README.md#战斗-hud-取样)。改前源码对应 `62593602`（在 `70a56829` 上只加测试），改后对应 `5b2dc665`。默认完整主题、装饰开启、底板不透明度 100%，首次迁移沿用第一轮生成的隔离实例配置，整理绘制类后再次启动，恢复后图取自重启复测。恢复前、首次迁移和重启复测均通过 56,373 项客户端断言、战斗和四个维度渲染烟测。配置变更只涉及版本号与四组默认坐标。
- 图中为真实客户端与测试集成服，角色和离线席位为合成夹具。未布置兵线和塔，聊天区可见设施提示。测试包含编辑器入口，未覆盖全部拖动与语言组合。另按 XML 核对 `training_ui`、`team_hud`、`tactical_belt_and_hub`、`hud_sync`。正式多人团战、可读性与人工手感待验。

### 对局信息与技能状态核对

对照 `70a56829` 与 `549d7c25`。保留经典两行信息区、圆形头像、技能槽和右上角小地图。摧晶取 `MatchTabPayload` 中服务端公布的战斗时间与各阵营席位击杀，含 AI 和离线席位，排除无阵营项。计时取 `PlayerDataPayload` 的剩余刻数与两队积分。开局前、训练和结局不套用正在进行的正式对局计分。无有效战况时不填示例分数。

| 对局与证据 | 实测结果 |
| --- | --- |
| [摧晶开战](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/score/crystal-start.jpg) · [首杀后](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/score/crystal-kill.jpg) · [小窗](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/score/crystal-narrow.jpg) | 樱隙前线 3v3 发行地图，单人补位与五个 AI。开战后时间递增，服务端登记一次英雄击杀，击杀总数加一。 |
| [计时开战](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/score/timed-start.jpg) · [首杀后](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/score/timed-kill.jpg) · [小窗](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/score/timed-narrow.jpg) | 5v5 无水晶规则，单客户端与九个测试席位。剩余时间递减。服务端击杀发生变化，积分仍为 0 比 0。现有 `addTeamScore` 未找到调用点，不把击杀替代为胜负分。非零积分经 `battle_tuning` 检查。 |
| [冷却末秒](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/score/crystal-skill.jpg) · [就绪](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/score/crystal-refresh.jpg) | 服务端设置技能等级、可用点和冷却，观察天刑可学、升级、未绑键槽号和冷却结束短亮。 |
| [橙色](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/score/crystal-hp45.jpg) · [低血](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/score/crystal-hp24.jpg) · [危险](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/score/crystal-hp10.jpg) · [关闭](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/score/crystal-hidden.jpg) | 服务端分档调整生命。关闭对局信息、红晕、心跳和掉血动画后仍有静态危险提示。仅核验画面，心跳听感未验。 |

两局均经集成服轮选、统一备战、开战与结束。1920×1080、GUI 3 和 1280×720、GUI 2/3，窄屏另测 90% 信息缩放并恢复。3v3 校验要求双方水晶，不能直接删掉进入计时。计时场地取同一地形副本和泉水配置，按 5v5 根配置加载、移除水晶，再用十席服务端入口开局。两局都通过测试调用 `recordHeroDeath` 登记击杀。未进行自然完整局、十真人联机或定时局积分来源验收。

- Q68–Q77 保留经典边框与经验环、血盾和专属资源。升级修饰键、分支选择、完整和快捷界枢、双击、交易等待与回执、六类属性报价仍走原有输入和服务端规则。未逐一实拍全角色分支与特殊形态。
- Q78–Q84、Q86 保留地图授权、放大和信号轮盘、队友与首领血条、控制状态、飘字、击杀及建筑告警、四预设和布局编辑。战雾、完整状态种类及高频飘字见下表，不将历史部分项视为验收完成。
- [五项体验](https://github.com/xOyMoveO/MYRIAD/issues/404)的快捷绑键、命中和护盾反馈、八向受击、击杀播报与战术地图指挥入口均保留。此次核对代码及相邻专项，不替代多端、重连、性能或人工体验验收。

### 暂停、设置、排队、目标栏与战报 · 协议 69

本轮以 #420 合入后的 `34edce5e` 为基线，运行代码为 `1c6bc3ce`。沿用协议 69，未改动服务端、存档、AI、技能按键或战绩格式。强调色缺省青玉，控制界面焦点、选择和进度等，战场敌我标色独立。当前主责项与未覆盖范围见下表。

| 路径 | 原生截图 | 结果与限制 |
| --- | --- | --- |
| 战斗暂停 | [本人及武器](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/closeout/pause.jpg) | 首次用 `9b6a6128` 采到右侧人物空白。战场视野过滤误伤了界面自建模型。改为只识别 `HeroStage` 的私有预览类型，未按负编号放行世界实体。复测四帧均见本人皮肤、伊珂武器、已学分支、1v1、计时和 140 金币。 |
| 主题和布局 | [天青与预览](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/closeout/accent.jpg) · [窄屏入口](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/closeout/small-theme.jpg) | 设置、撤销、打开 HUD 编辑器与返回。1920×1080、GUI 3 和 1280×960、GUI 4。按钮音量与实际听感另验。 |
| 整队浏览 | [设置](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/closeout/queue.jpg) · [图鉴](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/closeout/archive.jpg) | 两端先后打开设置、主题和图鉴。位置分别保持 1、2。第二人点击图鉴排队条，条目在回执后收起。第一人仍在首位，随后从主题页退排，队列归零。 |
| 结算分析 | [技能对英雄伤害](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/closeout/skill.jpg) · [首杀展开](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/closeout/first.jpg) · [实得零金币](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/closeout/small-event.jpg) | 六席合成记录，不写入个人历史。切换普攻和技能总量，展开和返回首杀、营地奖励，缺数据保留缺失标记。未证明自然长局统计及评级。 |

- **收尾客户端**执行 `MYRIAD_INTERFACE_FINISH=1 python tools/mcpfabric/dev-session.py check`。通过 56,373 项断言，其中界面 279、排队状态及令牌 7、首领指向与建筑边界和图标 16、贡献与战报 19。10 帧单客户端截图只覆盖对应操作。该轮未覆盖建筑与首领的实际战场表现，防御塔后续取证见上。
- **收尾双端**在[独立合成场地](../../tools/mcpfabric/README.md)执行 `MYRIAD_INTERFACE_FINISH=1 python tools/mcpfabric/dev-session.py capture-match --party`，采集号 `20261227-150214-4d44a2b9`。独服与两个隔离客户端在 3v3 场地走少人 1v1。开场、备战、开战的服务端包时间分别为 603、703、803 刻。主端学习伊珂 Q、购点，余额 500→140，尝试传送 20 格未能离泉。开战首个采样均已收起快捷页。用服务端指令对塔和水晶施加伤害，878 刻冻结、978 刻返厅。双方输入均已释放。168 张采样帧和两段无声视频只证明本次操作，不代表满员局、连续帧性能、正式镜头或人工体验。

### 子任务与证据边界

按下方 123 行统计，64 项已接入，58 项部分实现，Q115 的第三方组合待做。总任务另有 10 项，表内三列仅统计各子任务主责的运行路径，不代表人工签收。Q31 和 Q65 按列表实际行为、模式与地图身份的区别改为部分。Q97 的立体回放与视频导出仍另期。

| 子票 | 已接入 | 部分 | 待做 | 代码来源与当前能力 | 自动化与实机记录 | 仍需实现或验证 |
| --- | ---: | ---: | ---: | --- | --- | --- |
| [#394](https://github.com/xOyMoveO/MYRIAD/issues/394) | 2 | 12 | 0 | [#411](https://github.com/xOyMoveO/MYRIAD/pull/411)、[#419](https://github.com/xOyMoveO/MYRIAD/pull/419) 原生标志、字体子集、九宫格控件、时间轴、焦点和减动。 | InterfaceChecks 与[素材和预览](../../art_source/ui/README.md)。 | 场景源图 1672×941，部分人物与背景合成。独立分层、完整控件状态、铆钉锤柄角度与间距需审稿。 |
| [#395](https://github.com/xOyMoveO/MYRIAD/issues/395) | 13 | 4 | 0 | [#411](https://github.com/xOyMoveO/MYRIAD/pull/411)、[#412](https://github.com/xOyMoveO/MYRIAD/pull/412)、[#417](https://github.com/xOyMoveO/MYRIAD/pull/417)、[#419](https://github.com/xOyMoveO/MYRIAD/pull/419) 覆盖启动、原生存档、服务器浏览、状态探测和断线恢复。 | WorldLibraryChecks、ServerScan、协议 69 回环取消与重试。 | 分类和排序依次定位候选。建档及备份恢复、慢网络、外服和 Realms 需专项验证。 |
| [#396](https://github.com/xOyMoveO/MYRIAD/issues/396) | 5 | 8 | 0 | [#411](https://github.com/xOyMoveO/MYRIAD/pull/411)、[#412](https://github.com/xOyMoveO/MYRIAD/pull/412)、[#417](https://github.com/xOyMoveO/MYRIAD/pull/417)、[#419](https://github.com/xOyMoveO/MYRIAD/pull/419)、[#420](https://github.com/xOyMoveO/MYRIAD/pull/420) 与本轮暂停战况、强调色、HUD 预览。保留 [#413](https://github.com/xOyMoveO/MYRIAD/pull/413) 技能键入口。 | 单机验证背包、箱子转移、TAB、死亡和重生。本轮另测联机暂停和设置。 | 复杂工作站、创造页、模组设置检索、频道和极限死亡等仍需补全或复测。 |
| [#397](https://github.com/xOyMoveO/MYRIAD/issues/397) | 8 | 0 | 0 | [#417](https://github.com/xOyMoveO/MYRIAD/pull/417)、[#419](https://github.com/xOyMoveO/MYRIAD/pull/419)、[#420](https://github.com/xOyMoveO/MYRIAD/pull/420) 与本轮状态条。满员 15 秒确认，组队不拆分，退排保序。 | QueueProof、arena_fixture、ai_lobby_arbitration。双端实测少人提议、组队和跨页退排。 | 满员 6/10 端确认、拒绝或超时、掉线与沟通待测。少人提议不覆盖满员确认。 |
| [#398](https://github.com/xOyMoveO/MYRIAD/issues/398) | 8 | 2 | 0 | [#411](https://github.com/xOyMoveO/MYRIAD/pull/411)、[#417](https://github.com/xOyMoveO/MYRIAD/pull/417)、[#420](https://github.com/xOyMoveO/MYRIAD/pull/420) 图鉴、构筑、亮选、轮选和静态图解。对峙显示模式和实有席位。 | 20 角 160 候选、阵容断言与 1v1 双端。 | 缺高清原画和同模式实际地图身份。跨阵营亮选需至少三席验证。构筑只推荐，不含技能演示。 |
| [#399](https://github.com/xOyMoveO/MYRIAD/issues/399) | 13 | 6 | 0 | [#417](https://github.com/xOyMoveO/MYRIAD/pull/417)、[#420](https://github.com/xOyMoveO/MYRIAD/pull/420) 与本轮首领和建筑反馈。保留 [#413](https://github.com/xOyMoveO/MYRIAD/pull/413)、[#414](https://github.com/xOyMoveO/MYRIAD/pull/414)、[#415](https://github.com/xOyMoveO/MYRIAD/pull/415)、[#416](https://github.com/xOyMoveO/MYRIAD/pull/416)、[#418](https://github.com/xOyMoveO/MYRIAD/pull/418) 的键位、命中、击杀、地图和来袭方向。 | 协议 69 战斗夹具与本轮目标栏断言。早期[回应](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/experience/map/ack-pilot-00.png)和[三杀](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/experience/kills/triple-pilot.png)来自各自版本。 | 塔和水晶另有樱隙实测，首领遮挡与远距细节待验。全角色状态、雾罩与团战信息密度需复核。 |
| [#400](https://github.com/xOyMoveO/MYRIAD/issues/400) | 4 | 3 | 0 | [#417](https://github.com/xOyMoveO/MYRIAD/pull/417)、[#419](https://github.com/xOyMoveO/MYRIAD/pull/419)、[#420](https://github.com/xOyMoveO/MYRIAD/pull/420) 开场 100 刻，六席 3v3 泉水备战 200 刻，其余常规局 100 刻，胜负冻结后 100 刻返厅。 | arena_fixture、match_assists、双端少人实机，含备战回执和离泉拦截。 | 正式地图镜头、实机重连、平局、无责重开和管理员终止的收益核对待补。 |
| [#401](https://github.com/xOyMoveO/MYRIAD/issues/401) | 7 | 5 | 0 | [#417](https://github.com/xOyMoveO/MYRIAD/pull/417)、[#420](https://github.com/xOyMoveO/MYRIAD/pull/420) 与本轮伤害来源对比、事件详情。提供荣誉、历史、导出、点赞、再排。 | match_assists、ResultArchiveChecks、ResultMetricsChecks。短局与六席合成战报分开。 | 缺按技能拆分的伤害。自然长局评级、点赞、再组队和导出隐私需人验。 |
| [#402](https://github.com/xOyMoveO/MYRIAD/issues/402) | 0 | 4 | 0 | [#417](https://github.com/xOyMoveO/MYRIAD/pull/417)、[#415](https://github.com/xOyMoveO/MYRIAD/pull/415)、[#420](https://github.com/xOyMoveO/MYRIAD/pull/420) 原创音乐、音效、角色语音、抢占与字幕。 | [声音清单](../../art_source/interface-audio/README.md)含 9 段音乐、7 个音效、20 席的 60 个界面事件均有中英文录音与字幕。 | 缺中文战局播报，部分击杀保留英文。音色、混音、连续操作和静音需听审。 |
| [#403](https://github.com/xOyMoveO/MYRIAD/issues/403) | 2 | 6 | 1 | [#411](https://github.com/xOyMoveO/MYRIAD/pull/411)、[#412](https://github.com/xOyMoveO/MYRIAD/pull/412)、[#417](https://github.com/xOyMoveO/MYRIAD/pull/417)、[#419](https://github.com/xOyMoveO/MYRIAD/pull/419)、[#420](https://github.com/xOyMoveO/MYRIAD/pull/420) 原生接入、协议协商、参与范围、旧偏好迁移与回退。 | 早期普通服与联动夹具、标题和设置多比例、协议 69 局部 CPU 采样。 | 正式团战 CPU/GPU、整帧对照、输入响应、长期资源稳定性、低配、真实次元之界和第三方组合待验。 |

### 协议 69 · #420 集成基线

`ef4b37bc` 以 `38306f6f` 为基线，保留技能键位、命中反馈、击杀记录、战术地图和受击方向。未改变服务端、协议或角色数值。当时 123 项中 61 项已接入，61 项部分实现，Q115 第三方组合待做。此统计不表示人工通过率。

| 入口 | 取证 | 边界 |
| --- | --- | --- |
| 图鉴 | [双生基础技能](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/heroes/twins.jpg) · [战斗简版](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/heroes/archive.jpg) | 标题冷启动离线预览和集成服中本人状态分别采集。两个身体各用自身基础消耗和冷却。 |
| 选角 | [共享角色池](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/heroes/draft.jpg) | `e903b807` 双端合成 1v1，字幕移到候选卡上方。控制项来自候选技能标识，非已学习证明。 |
| 战斗 | [低血站立](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/heroes/combat.jpg) · [阵亡等待](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/heroes/recap.jpg) | 单机集成服合成战斗，含离线席位。未投入正式地图。 |
| MVP | [贡献展示](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/heroes/mvp.jpg) | 六席合成记录，只核对展示与跳转，不产生真人评价。 |

- 客户端通过 56,340 项断言，其中双语技能图解及携带状态 7,387 项、阵容 22 项、MVP 与赛后组队资格 12 项。界面 276 项包含重连提示和顶部比分牌避让。技能图解按 20 个角色各八项候选核对，具体机制和数值仍以完整说明为准。
- 标题 4K、GUI 3，CPU 提取 120 帧平均 0.333 ms。设置首次同步初始化 3.389 ms，100 次重复初始化 P95 为 1.154 ms。堆占用从 549 MB 到 598 MB。未独立测量垃圾回收和热稳态。
- 使用 `MYRIAD_HUD_CAPTURE=1 MYRIAD_WORLD_UI_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`。焚诀在合成战斗中低血站立，1920×1080、GUI 3。经典、完整、完整、经典四段分别预热 16 帧再提取 60 帧，均值依次为 0.701、0.609、0.583、0.649 ms。两段完整模式 P95 为 0.755、0.752 ms。计时只覆盖 `HudOverlay` 的 CPU 提取。缺少原始版本的正式团战对照、GPU 与整帧分布，不判定 Q113 达标。
- 首轮回环检测因连接线程晚于固定采集时刻而中断。改为限时等待断线页。双生技能先验证原始消耗，再等语言资源生效后核对实际展示。重跑通过取消、拒绝、重试、小窗长错误恢复、1–8 键技能切换和合成合影到 MVP 的跳转。单机检查保留服务器核准的箱子移动，并增加模式卡焦点探针。悬停或键盘经过训练卡不改变实际操作目标。
- 独立串行 GameTest 按 XML 核对。通过 `tactical_map`、`kill_announcements`、`combat_feedback`、`hud_sync`、`team_hud`、`tactical_belt_and_hub`、`match_assists`、`ai_lobby_arbitration`、`ai_draft_lifecycle`、`arena_fixture`、`training_ui`、`tianxing_circuit`。
- 双端采集号 `20261227-142726-411d639c`。隔离合成 3v3 场地使用少人 1v1，以服务端指令向两塔及水晶施加伤害来验证决胜。两端实测在第 668 刻进入开场，第 768 刻开放备战，第 868 刻开战。主端首次采到快捷页为 771 刻，另一端为 769 刻。开战首个采样两端均已收起面板。主端学习与购点收到回执，余额 500→140。尝试传送 20 格后服务端坐标不变。第 923 刻冻结结果，第 1023 刻返厅。邀请、接受、准备、整队入队、单方退出保序及双方输入释放通过。没有实际 6 人或 10 人自然完赛。
- AI 沿用队列互斥、真人优先、服务端锁定和结局清理。准备期会生成 AI 并预热导航。[泉水备战](ai-match-v1.md#泉水备战与结局冻结)期间 AI 通过服务端学习和购买，不操作玩家快捷页。近距轮盘保留原有信号响应，该基线未接入远程指令。后续的独立意图通道见[战术地图与团队信号验收](tactical-signals.md)。

字幕避让修订后，`e903b807` 重新构建并通过带包快检，再次用双端采集 `20261227-143032-3581cedd`。选角字幕位于模型下沿，不遮挡候选头像。两端实测在第 624 刻进入开场，第 724 刻开放备战，第 824 刻开战。主端首次采到快捷页为 730 刻，另一端为 728 刻。开战首个采样两端均已收起面板。主端学习与购点收到回执，余额 500→140。尝试传送 20 格后服务端坐标不变。第 877 刻冻结结果，第 977 刻返厅。邀请、接受、准备、整队入队、单方退出保序及双方输入释放通过。 这是采样所见的时间，未测量精确输入到呈现延迟。合影字幕仍待有实际 MVP 语音的足时对局验收。

### 早期界面与协议 59

协议 59 以 `49c5e1c6` 的运行代码为准。下表保留各阶段的真实客户端截图。较早的协议 58 样本只用于版本追溯。

- 新版构建、带发行包的快速检查和文档检查通过。独立客户端通过 47,841 项断言，其中界面 207 项、世界库 48 项、历史 11 项、命中提示 5 项。4K、GUI 3 的标题 CPU 提取采样 120 帧，平均 0.105 ms。设置同步初始化 3.325 ms，100 次开关初始化 P95 为 1.059 ms。以上没有测到 GPU 呈现时间。
- 独立串行 GameTest 逐份核对 XML，`ai_integration_perf`、`combat_feedback`、`ai_lobby_arbitration`、`ai_draft_lifecycle`、`arena_fixture`、`match_assists`、`tactical_belt_and_hub` 均通过。五席 AI 在旧版两次超标，主线合流后限制 JVM 可用处理器为 2，低负载下增量 P95 0.954 ms、P99 2.635 ms。这是服务端的一次复测，不能证明 HUD 帧时达标。

| 入口 | 实机预览 | 数据与版本 |
| --- | --- | --- |
| 界面设置、多人、图鉴 | [设置](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/integrated-settings.jpg) · [多人](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/integrated-servers.jpg) · [离线皮肤](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/integrated-cold-model.jpg) | `e92551ca` 4K、GUI 3，离线与空列表 |
| 暂停、物品、返厅 | [暂停](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/world-pause.jpg) · [物品](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/world-tooltip.jpg) · [大厅](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/world-lobby.jpg) | 合成单人世界，集成前开发快照，1080p、GUI 3 |
| 组队、轮选、开场 | [组队](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/duo-party-000.jpg) · [轮选](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/duo-draft-000.jpg) · [缺块回退](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/duo-opening-012.jpg) | `4614431f` 双端合成战场 |
| 泉水、界枢、开战 | [快捷备战](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/duo-opening-019.jpg) · [详细界枢](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/duo-opening-022.jpg) · [开战](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/duo-opening-037.jpg) | `4614431f` 真实界面与服务器回执 |
| 合影与战绩 | [实测合影](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/duo-ending-027.jpg) · [六席版式](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/integrated-results.jpg) | 合影来自双端 1v1。六席战绩是 `e92551ca` 的测试数据，不计入真实历史。 |

`e92551ca` 实机检查通过 47,836 项断言，含 207 项界面、48 项存档、11 项历史。标题与设置重跑七种尺寸和 100 次开关，标题 CPU 提取平均 0.343 ms，首次设置同步初始化 9.49 ms，重复 P95 0.543 ms。世界渲染烟测覆盖主世界、大厅、训练场和 3v3 维度。隔离客户端没有真实 Realms 授权，烟测新世界无正式 3v3 地图配置，日志有相应提示。

此版本的隔离测试 `ai_draft_lifecycle`、`ai_lobby_arbitration`、`match_assists`、`arena_fixture`、`arena_tower_5v5`、`arena_tower_3v3` 均逐份核对 XML 通过。`arena_fixture` 完成 815 项断言。结算归属、死亡等待、存档恢复和屏外服务器查找还需补充现场条件。

关窗修订后，`e92551ca` 另跑合成双端 1v1（`20261227-132328-2322d83a`）。两端开场、备战、开战分别对应 783、883、983 刻。主端 033 帧、另一端 034 帧均为首个开战采样，快捷界枢均已关闭。决胜和返厅为 1059、1159 刻，学习与购买仍有两份成功回执。整队报名和退排保序复测通过。

以上客户端和双端取证早于主线二十人 AI 合入。整合后保留七种既有 AI 战术信号，前往与防守仍只供玩家沟通。AI 按当前技能和训练免蓝权限校验法力，准备期没有铆钉主动 W 例外。集成新主线命中反馈后，联机双方统一使用协议 59。此前协议 58 实测仅用于追溯。

### 启动与恢复页

`75e244d9` 的[分镜与恢复页预览](../../art_source/ui/README.md#动效和连接页核对)来自独立中文客户端。47,858 项断言包括启动时长规则、跳过输入、进度异常值和配置写入恢复。重播采集七个时间点。设置页切换轻量再撤销。回环端点先保持握手供原生取消，关闭后重连，拒绝后点重试再次取得真实失败原因。另以 35 行合成文字核对小窗中可滚动的错误区和两个可见操作。

4K、GUI 3 的标题 CPU 提取 120 帧平均 0.289 ms，设置首次同步初始化 3.524 ms。100 次重复初始化的 P95 为 1.146 ms。该轮堆占用从 367,001,600 字节变为 413,138,944 字节，未结合垃圾回收及稳态记录，资源释放仍待评估。

### 协议 59 双端取证

`3db604f1` 的运行代码同 `49c5e1c6`，采集器增加服务器坐标核对。实测为回环合成 3v3 场地、两位真实客户端、少人 1v1，采集号 `20261227-134234-cd3c3580`。用 `capture-match --party` 重现。首次启动的隔离端口不符，工具在入局前拒绝采集。后两次的客户端重力预测与落地高度差影响位移检查。现改在输入前后核对服务器三轴位置，另查客户端前进方向。

- 开场第 643 刻，前进输入前后服务端位置均为 (264.5, 65, 72.5)。备战第 743 刻，另一端同刻见快捷页，主端第 745 刻首次采到。学习及属性回执后余额从 500 降到 140。指令尝试横移 20 格，传送前后服务端仍为 (264.5, 64, 72.5)。
- 第 843 刻统一开战。双方首个战斗采样均已关窗，编号 034 的双端画面也未残留快捷界枢。用伤害指令触发两塔和水晶的正常判定，第 895 刻冻结胜负，995 刻返厅。检查相机恢复、整队排队和退出保序，结束时两端输入均已释放。未覆盖正式地图自然完赛。

## 复测与使用范围

- **双端复测**用 `4614431f` 的专用服务器和两个隐藏的真实客户端运行 `python tools/mcpfabric/dev-session.py capture-match --party`。采集号为 `20261227-130530-1accd188`。只使用合成 3v3 场地上的 1v1，服务端伤害指令用于触发两座塔与水晶的正常决胜判定。没有进行正式地图自然完赛。
- 开场、泉水备战、开战分别为服务端第 615、715、815 刻。夜影学习 Q，力量首购后余额从 500 变为 140，两次请求均有成功回执。向外传送 20 格后，服务端确认位置仍在己方泉水。第 869 刻冻结胜负，第 969 刻清场并回厅。双方最终均无残留输入。已实测邀请、接受、准备、整队报名、禁止拆队打 1v1，并在成员退排后核对剩余首位。
- 首次录制的远景出现空天。复测时双方开场及胜方结局使用未加载区块的等时星轨构图，败方结局保留场景。开场样本 034 已收到开战包，界枢在下一帧收起。后续改为在包到达时收起快捷页。完整地图运镜、遮挡与最终手感仍待人验。
- **普通服**使用同一 `4614431f` 的客户端，在独立测试工作树将测试服务器启动命令改为已校验的原版 26.3 独立服务端。两端成功进入主世界。普通服的状态查询无万象字段，万象服实测协议 58、3v3、两名候场、零场比赛。均为本地回环环境，未使用 Realms 账号。自定义大厅未配置区域时统计符合条件的候场玩家。
- **联动夹具**用 `e92551ca` 的独立服务器执行 `runArenaFixtureServer -PmyriadGameTests -ParenaFixtureStage=zero-realm`，46 项断言通过。覆盖强制结局期间禁止提前退出、移除参与状态后不重发结算。真实次元之界模组组合与正式存档不在此测试内。
- **比例复测**在 `4614431f` 上只更新采集程序，标题与设置采到了 1280×960、1920×1200、1920×1080、2560×1440、3840×2160、2520×1080 与 3200×900，共三档 GUI 缩放。120 帧标题 CPU 提取均值 0.210 ms，最早基线 0.196 ms。首次设置同步初始化 8.58 ms，100 次打开的中位数 0.46 ms、P95 0.69 ms。前后 JVM 已用堆增加约 44 MiB，未控制垃圾回收，不能判定是否泄漏。语言、缓存与并发负载不同，尚无同条件整帧或战斗性能达标结论。
- `ai_integration_perf` 在较早版本曾通过。后续两次五席 AI 增量 P95 分别为 3.73 和 4.24 ms，超过既定 2 ms，保留失败记录。此指标是服务端 AI 耗时，不能代替客户端 HUD 性能。未修改 AI 决策或放宽判据。

## 证据口径

- **世界实测**用 `MYRIAD_WORLD_UI_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke` 在隔离的单机集成服运行。中文界面 1920×1080，GUI 3，逻辑尺寸 640×360。首轮测试写入只读计分项时中断。复跑 `WorldInterfaceCapture` 完成 10 帧，依次为暂停、生存背包、物品提示、箱子操作前后、普通 TAB、聊天、创造物品栏、训练返厅、H 大厅面板。Shift 单击后服务端核对箱槽为空、光标无物品、背包收到绿宝石，日志为 `serverConfirmedQuickMove=true`。截图名含 `interface-world-`。聊天只输入命令前缀，未发送消息。
- **战斗客户端**与世界实测同轮运行，`MYRIAD-BATTLE-CLIENT` 记录了对局 TAB、边界、虚空死亡旁观、死亡回顾、重生和结束清理检查通过，不覆盖所有正式地图或整局。

- **集成客户端**由 `InterfaceCapture` 驱动，4K 中文环境完成冷启动模型预览、标题、系统页、图鉴与战绩页采集，另有 1280×960 的标题与设置小窗截图。47,833 项客户端断言包含 207 项界面、48 项世界库和 8 项本地历史检查。标题 CPU 提取采样 120 帧，平均约 0.184 ms。战绩总览 `interface-results` 与个人页 `interface-results-personal` 使用六席合成数据驱动真实界面，仅验证绘制和切页，未在真实 3v3 中获得荣誉。总览大尺寸下方留白偏多。

- **系统页**对应 `02394fab` 的开发路径。参照[世界库](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/worlds.jpg)、[预设](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/presets.jpg)、[服务器](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/servers.jpg)与[小窗设置](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/small-settings.jpg)。4K 中文客户端实测打开 `WorldBrowser`、`WorldPresets`、多人安全页和服务器列表，保留了 `interface-worlds`、`interface-presets` 和 `interface-servers` 截图。该轮稍后在图鉴触发离线物品组件未绑定异常。修订后标题只显示玩家皮肤，持械预览移到世界内，`cc0f6bc1` 冷启动直接打开模型页和二次进入均已复测。兼容服徽章、实际时延及重试还需独立联网核对。

- 以下记录分版本列出。复跑真客户端用 `MYRIAD_INTERFACE_CAPTURE=1 python tools/mcpfabric/dev-session.py check`，联机试验见 [MCPFabric 说明](../../tools/mcpfabric/README.md)。功能分支改动后，上轮实机截图仅代表其对应的版本。
- 独立验证记录包括 `WorldLibraryChecks` 的 48 项世界布局与标注检查、`QueueProof` 的 8,000 组固定种子队列样本、`ArchiveProof` 的 20 名角色与 160 个候选技能的 801 次等级预览、`BuildProof` 的分支合法性、`HeroJournal` 的 80 个命名方案本地读写。服务器状态探针 `ServerPresenceChecks` 覆盖 49 项状态检查，`ServerPane` 对照 1,750,821 种布局尺寸。战斗布局与输入探针 `BattleProbe` 核对 7,725 个布局、1,600 次单笔提交、9 个信号扇区、10,201 次地图反投影、4 档预设和 36 项聊天避让断言。独立探针属于开发期抽查，不等于交付包完整联机验证。

- **菜单**指 `079d1d2f` 的隔离中文客户端，3840×2160、GUI 3。对照[原版标题](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/vanilla.jpg)、[主题标题](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/title.jpg)、[设置](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/settings.jpg)与[技能页](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/skills.jpg)。客户端通过 47,777 项断言，其中 `InterfaceChecks` 207 项针对标题几何、时间轴和偏好。菜单录到创建世界与多人安全提示，未进入真实远程服务器。预热后 120 帧标题 CPU 提取平均约 0.180 ms，采样时 60 FPS。未测完整 GPU 帧耗、战斗增量或低帧。
- **双端**指 `db0e8251` 的 `scene:match-clock`，采集编号 `20261227-125344-25b6c0af`，双客户端各 1708×960、GUI 3。使用合成地图完成 1v1 提议、轮选、准备和开战。主控端收到两次交易成功回执，尝试传送离泉后位置回到原范围。战斗约两秒，服务端用伤害命令摧毁两塔和水晶，双方分别收到胜、负演出并返厅。两端各写入一局、两席、四条事件的历史，短局没有评级。尚缺自然决胜、长局和断线完整验证。部分开场镜头只能看到天空，需在正式地图复测。
- **双端·赛后**对应同轮的 `party/table-*`、`compare-pilot`、`personal-pilot`、`events-pilot` 与 `history-observer` 截图。旧版个人页将零经验图例显示为 1，已分离绘图除数与显示值。合影底图、遮挡、战绩布局和组队按钮后续已调整，需重采。**双端·组队**记录大厅邀请、接受、准备、整队报名及退出。两名测试玩家原为对手，未验证从结算直接邀请上局队友。
- 自动列中的短测试名对应 `myriad:<测试名>`。可用 `python tools/fabric/run-ci-gametests.py --offline <测试名>` 独立复跑，以 XML 与执行日志核对用例数。早期 `arena_fixture` 的刷新时间断言和 `rivet`、`combat_feedback` 的编译中断在复跑通过。早期 `battle_tuning` 在本分支及基线均触发殷蛰技能消耗断言，按殷蛰技能真实逐阶消耗修订测试后，复跑 `battle_tuning`、`arena_fixture`、`combat_feedback`、`rift_crab_minimap` 四项全通过。
- **声音检查**指 [音频母版与导出清单](../../art_source/interface-audio/README.md) 中的离线检查，核对 188 个 Ogg 文件及 18 项事件策略。角色语音含双语界面 120 条、专属对白与短报 52 条。声音尚待真人在游戏中审听。

- `ResultArchiveChecks` 用临时目录及合成记录独立验证重复包、服务器与账号隔离、重连后读取、筛选、101 场轮转、匿名 CSV 和清除。未连接真实服务器。
- `ResultCard` 的离线导出检查使用两名角色的合成战绩，核对 900×1600、1600×900 PNG 可读及排版。导出只含本机角色、结果、地图、时长、荣誉及贡献字段，不含名称、地址或私人评级。
- 赛后评价为初版，仅在有明确胜方、时长不少于 120 秒、所有席位至少两次采样且全场对英雄伤害合计不少于 1,000 时评级。治疗与护盾贡献只计记录到的有效队友治疗和护盾吸收，不将受到治疗当成提供治疗。评级不发奖、不修改战斗属性。采样与事件分别限每席 120 个、每局 256 个，长局定期压缩历史采样，事件截断有提示且保留结局。
- 战绩自动存入实例的 `myriad/history/v1`，以世界或服务器和玩家分区。战绩卡和筛选结果写入 `myriad/exports`，游戏截图由原版写入截图目录。清除仅作用于本账号本服的本地战绩，已导出的文件独立保留。

## [#393 总交接](https://github.com/xOyMoveO/MYRIAD/issues/393)

| Q | 主责 | 画面 | 能力 | 实现 | 当前路径及缺口 | 依赖 | 复测场景 | 自动 | 实机 | 人工 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Q1 | #393 | 全流程 | 改造 | 部分 | `AstralTitleMixin`、`LobbyScreen` 与 `MatchBgm` 贯通入口，仍有原生页面沿用旧外观 | #394–#403 | 从主菜单进服，对局结束后回到标题 | 待验 | 部分（菜单·标题） | 待验 |
| Q2 | #393 | 01、04、05、08 | 改造 | 部分 | `Opening` 绘星轨，`LobbyScreen` 与 `VersusCard` 复用晶体，角色专属环境仍有缺口 | 品牌与角色素材 | 对照大厅、选角和合影的晶体与角色轮廓 | 待验 | 部分（菜单·标题） | 待验 |
| Q3 | #393 | 01、04、05 | 改造 | 部分 | `HeroStage` 使用方块模型与实装武器，场景仍有合成原画 | #394、#398 | 放大武器握柄并与铆钉母版对照 | 待验 | 部分（菜单·标题） | 待验 |
| Q4 | #393 | 全流程 | 改造 | 部分 | 从 `Opening` 到 `MatchResultsScreen` 分段接入，跨场景联调未闭环 | 十张子票 | 冷启动、进世界、选角、战斗、再排 | 待验 | 部分（双端） | 待验 |
| Q5 | #393 | 01、06、08 | 改造 | 部分 | `Timeline` 控制装饰，`MatchSequence` 与 `MatchScene` 共享强制时钟，菜单景深未齐 | #394、#400 | 连按跳过，确认开场和结局仍按服务端计时 | 待验 | 部分（双端） | 待验 |
| Q6 | #393 | 01 | 改造 | 已接入 | `TitleLayout` 与 `AstralTitleMixin` 沿用左侧操作区及独立场景图 | #394、#395 | 键盘焦点依次进入多人、单人和图鉴 | 部分（InterfaceChecks） | 部分（菜单·标题） | 待验 |
| Q102 | #393 | 全流程 | 改造 | 部分 | 八阶段工作以功能分支和可构建版本推进，逐阶段交付与验收记录仍需补全 | 可安装制品与提交 | 按交付版本分别核对改动、安装和回退 | 待验 | 待验 | 待验 |
| Q103 | #393 | 01–08、07 备战 | 复用 | 部分 | 交接含八张核心稿和备战稿，设计确认与人工签收分别追踪 | 固定设计版本 | 切换九个画板，对照相同分辨率实机图 | 待验 | 部分（菜单·标题） | 待验 |
| Q118 | #393 | 全流程 | 复用 | 已接入 | 交接 15 份策划对应本表，check_interface_coverage.py 校验编号、归属与结构 | 交接固定版 | 用设计目录复核 Q1–Q121 及 Q66 两个细项 | 通过（123 项结构校验） | 待验 | 待验 |
| Q121 | #393 | 全流程 | 改造 | 部分 | 设计交接、核心代码和完整体验分开记录，尚未全量人工签收 | #393 与全部子任务 | 逐里程碑核对视觉、技术、联机和人工结论 | 待验 | 待验 | 待验 |

## [#394 品牌、控件与美术母版](https://github.com/xOyMoveO/MYRIAD/issues/394)

| Q | 主责 | 画面 | 能力 | 实现 | 当前路径及缺口 | 依赖 | 复测场景 | 自动 | 实机 | 人工 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Q7 | #394 | 01、03 | 新增 | 已接入 | brand.svg、mark.svg 与 export_astral.py 生成组合标、图形标及简标 | 原画与字体许可 | 比对大标题、缩小按钮及资源包重载 | 待验 | 部分（菜单·标题） | 待验 |
| Q8 | #394 | 全流程 | 改造 | 部分 | `Astral` 定义主题色，`Faction` 保留敌我色，跨页状态色尚需逐屏核对 | 主题、阵营 | 检查选中、警告和敌我同屏时能否辨认 | 待验 | 部分（菜单·标题） | 待验 |
| Q9 | #394 | 全流程 | 改造 | 部分 | `Astral`、`BattleHub` 和 `CombatChat` 分层绘制，五级装饰密度未逐页统一 | #396、#399 | 对照选角与战斗，检查准星留白 | 待验 | 部分（菜单·标题） | 待验 |
| Q10 | #394 | 01、03、06、08 | 新增 | 部分 | `Astral` 提供宋体、黑体、数字和原生回退，OFL 来源见 astral-sources.txt，专用字形未铺满所有页 | 字体子集与资源包 | 切换中英文、像素字和长昵称，核对缺字 | 待验 | 部分（菜单·标题） | 待验 |
| Q23 | #394 | 01、03 | 新增 | 已接入 | `AstralButton` 共用九宫格、六态和键盘焦点，按下下沉，双侧波纹裁切在玉石内 | controls.svg、键盘焦点 | 依次悬停、按下、禁用、选中并 Tab 导航 | 待验 | 部分（菜单·标题） | 待验 |
| Q36 | #394 | 03、07 | 改造 | 部分 | `AstralButton` 与 `ThemeScreen` 复用控件，输入框和弹窗仍有原生样式，五态未全覆盖 | 控件母版、旁白 | 用键盘完成搜索、调节、分页和取消确认 | 待验 | 部分（菜单·设置） | 待验 |
| Q47 | #394 | 01、05、07 | 新增 | 部分 | `Timeline` 支持取消回调，`MatchSequence` 按服务端时钟推进，跨页面中断待遍历 | #400 时序 | 切页过程中迅速返回，确认无延迟点击和遗留声音 | 部分（InterfaceChecks） | 待验 | 待验 |
| Q104 | #394 | 全流程 | 新增 | 部分 | 已导出控件和四张场景源图，交接场景低于 4K，不能视作全套高清分层母版 | 原始素材和多档导出 | 逐图检查原始像素、运行尺寸和显存占用 | 待验 | 待验 | 待验 |
| Q105 | #394 | 01、03、04 | 新增 | 部分 | controls.svg、icons.svg 与 mark.svg 保留矢量源，云层和角色未全部独立拆分 | 美术源文件与导出工具 | 核对透明边缘、九宫格拉伸及完整交互态 | 待验 | 部分（菜单·标题） | 待验 |
| Q106 | #394 | 01、06、07 | 改造 | 部分 | `Opening` 提供星轨，`MatchSceneOverlay` 提供裂纹，云纹和转场碎片仍未全覆盖 | 装饰素材、动态开关 | 连续进出菜单、加载和强化，辨认各类纹样 | 待验 | 待验 | 待验 |
| Q107 | #394 | 01、04、05、08 | 改造 | 部分 | `HeroStage` 按角色使用实装武器，天刑有独立场景图，其余完整方块原画与动作仍缺 | 角色母版与现役模型 | 核对铆钉水平短接头、活塞笼、指示灯和锤头与菜单间距 | 待验 | 部分（菜单·标题） | 待验 |
| Q108 | #394 | 01、04、05、08 | 新增 | 部分 | `Timeline` 提供实时时钟、缓动、事件及取消，模型和相机另行取样，未统一全类轨道 | 渲染时钟与退出事件 | 变速、关闭动画、提前离页，排查重复回调 | 部分（InterfaceChecks） | 待验 | 待验 |
| Q111 | #394 | 01、03、05、06 | 改造 | 部分 | `Astral` 与 `ClientPreferences` 控制部分动态、粒子和减闪，虚化、扭曲、溶解与光照降级未齐 | 渲染能力与用户偏好 | 逐档关闭动态、震动和粒子，确认关键提示保留 | 待验 | 待验 | 待验 |
| Q119 | #394 | 全流程 | 新增 | 部分 | art_source/ui 与 art_source/interface-audio 保存源文件，字体有许可说明，完整模型动画与独立镜头母版待齐 | 美术、音频及许可证 | 比对导出记录、授权来源与 JAR 内容 | 待验 | 待验 | 待验 |

## [#395 启动、主菜单、存档与服务器](https://github.com/xOyMoveO/MYRIAD/issues/395)

| Q | 主责 | 画面 | 能力 | 实现 | 当前路径及缺口 | 依赖 | 复测场景 | 自动 | 实机 | 人工 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Q11 | #395 | 01 | 新增 | 部分 | `AstralTitleMixin` 叠加高清场景与动态星点，未分离三维近景、云层和浮块 | #394 素材 | 完整与轻量模式各停留三十秒观察图层 | 待验 | 部分（菜单·标题） | 待验 |
| Q12 | #395 | 01 | 新增 | 部分 | `Opening` 采用初启主题，其余主题未制作 | #394 主题源图 | 重播初启并核对主题可选项 | 待验 | 部分（菜单·标题） | 待验 |
| Q17 | #395 | 01 启动 | 新增 | 已接入 | `Opening` 与 `AstralLoadingMixin` 共用七秒时钟，按星辰、方块、晶体、世界、书法、回拉推进，慢加载停在晶体 | 资源重载、品牌 | 冷启中尝试跳过，确认未提前进入未加载场景 | 部分（InterfaceChecks） | 部分（集成客户端·重播分镜） | 待验 |
| Q18 | #395 | 01 启动 | 新增 | 已接入 | `Opening` 首访完整、再访两秒，支持精简、关闭与重播，拦截跳过用的按键重复与双击 | ClientPreferences | 全新配置与二次启动比较，再切关闭和重播 | 部分（InterfaceChecks） | 部分（集成客户端·重播分镜） | 待验 |
| Q19 | #395 | 01 启动 | 改造 | 已接入 | `Opening` 按实际资源进度绘制晶体、星轨与进度条，字体就绪后可轮播六条角色语录，进度异常时只提示阶段 | 原版重载进度 | 慢速资源包加载，核对进度条与完成时机 | 部分（InterfaceChecks） | 待验 | 待验 |
| Q20 | #395 | 01 | 新增 | 已接入 | `TitleLayout` 保护左侧操作，`Astral`.scene 裁切背景并在窄屏加遮罩 | GUI 缩放 | 拖拽窗口，检查按钮边界与标题 | 部分（InterfaceChecks） | 部分（菜单·标题） | 待验 |
| Q21 | #395 | 01 | 改造 | 已接入 | `AstralTitleMixin` 复用原版可用性和按钮回调，键盘初始焦点优先多人，鼠标移到其他按钮时高亮跟随 | 正版登录与 Realms 条件 | 允许及禁用多人两种环境核对导航和快捷键 | 待验 | 部分（菜单·标题） | 待验 |
| Q22 | #395 | 01 | 新增 | 已接入 | `ReturnTargets` 仅记录成功进入的世界或已保存服务器，校验目标再继续 | 存档与原生服务器列表 | 移除上次目标，检查快捷入口和地址隐私 | 待验 | 待验 | 待验 |
| Q24 | #395 | 01 | 新增 | 部分 | 标题使用交接原画，尚无三位独立可动角色及其武器光效 | 角色评审、#394 | 按原画核对天刑、青萝和铆钉，检查锤头与菜单间距 | 待验 | 部分（菜单·标题） | 待验 |
| Q25 | #395 | 01 单人 | 改造 | 已接入 | `WorldBrowser` 由 `WorldLibrary` 按宽度排 2–5 列卡片，也可切换单列紧凑列表 | 原版存档扫描 | 用空列表及十个存档，缩放后翻页并打开 | 部分（WorldLibraryChecks） | 部分（系统页） | 待验 |
| Q26 | #395 | 01 单人 | 新增 | 已接入 | `WorldCovers` 按拖入 PNG、可选退出截图、原图标、标题插画顺序选图，并回收离页纹理 | 可写目录、截图时机 | 手选封面后移除，逐级回退并检查聊天未入图 | 待验 | 待验 | 待验 |
| Q27 | #395 | 01 单人 | 改造 | 已接入 | `WorldLibrary` 与 `WorldBrowser` 支持搜索、收藏、大小和兼容提示，删除走原版确认，备份和目录沿用编辑页 | 原版校验与删除确认 | 用隔离存档测置顶、重建、备份及取消删除 | 部分（WorldLibraryChecks） | 待验 | 待验 |
| Q28 | #395 | 01 创建世界 | 改造 | 已接入 | `WorldPresets` 把普通、体验引导和自定义种子接到原生创建表单，保留权限和高级选项 | 世界创建与命令权限 | 三种入口分别核对高级选项与出生后状态 | 待验 | 部分（系统页） | 待验 |
| Q29 | #395 | 01 多人 | 改造 | 已接入 | `AstralServersMixin` 保留原生列表，显示选中服图标、公告、版本、延迟、在线状态和加入条件 | 原生探测和发现 | 空列表、在线、离线及版本不符逐项切换 | 部分（ServerPane） | 部分（系统页） | 待验 |
| Q30 | #395 | 01 多人 | 新增 | 已接入 | `ServerPresence` 扩展原版状态探测，校验协议并尊重隐藏设置，成功时才显示徽章、模式、人数和主题背景 | 服务端发现协议 | 普通服与兼容服并列，核对不虚构徽章或人数 | 部分（ServerPresenceChecks） | 部分（普通服和万象服原生状态查询） | 待验 |
| Q31 | #395 | 01 多人 | 改造 | 部分 | `ServerBookmarks` 与 `AstralServersMixin` 依分类和名称或延迟顺序定位候选，可拖动和置顶，未生成单独的排序过滤列表 | 服务器列表和能力探测 | 按名称和延迟查找，检查局域网发现与持久顺序 | 部分（ServerScan、ServerPane） | 部分（系统页） | 待验 |
| Q32 | #395 | 01 连接 | 改造 | 已接入 | `ScreenDecorations` 连接裂隙与原生取消，`AstralRetryMixin` 与 `ReturnTargets` 保留真实原因与重试 | 网络环境 | 分别立即连接、取消连接和访问离线服 | 待验 | 部分（集成客户端·回环取消与拒绝重试） | 待验 |

## [#396 暂停、设置、容器与世界加载](https://github.com/xOyMoveO/MYRIAD/issues/396)

| Q | 主责 | 画面 | 能力 | 实现 | 当前路径及缺口 | 依赖 | 复测场景 | 自动 | 实机 | 人工 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Q33 | #396 | 02 | 改造 | 已接入 | `AstralPauseMixin` 复用原版操作，右侧显示世界与维度，区分单机暂停和联机运行 | 原生暂停按钮 | 单机、开放局域网和多人服分别 Esc | 部分（WorldInterfaceCapture） | 部分（世界实测·暂停） | 待验 |
| Q34 | #396 | 02 | 改造 | 已接入 | `AstralPauseMixin` 展示本人模型、已选分支、等级、模式与人数、时间和比分、击杀/死亡/助攻、余额及生命，缺席位数据时用缺失标记 | PlayerDataPayload 与计分板 | 对局暂停时交叉核对 TAB、角色和计时 | 待验 | 部分（收尾双端·战斗暂停） | 待验 |
| Q35 | #396 | 03 | 改造 | 部分 | `ThemeScreen` 提供分类、主题项搜索、重置与原生选项入口，第三方选项未全量索引 | 原版设置、模组扩展 | 搜索并还原主题，进入视频、按键和模组选项 | 待验 | 部分（菜单及集成客户端） | 待验 |
| Q37 | #396 | 03 | 改造 | 已接入 | `ThemeScreen` 即时预览三色控件、战斗底板透明度与保存的 HUD 位置，保留字体、动效、模糊与音量，窄屏直达编辑器 | HUD 编辑器 | 调低动态、音量及透明度，撤销后重启 | 部分（InterfaceChecks、InterfaceCapture） | 部分（收尾客户端·宽窄设置） | 待验 |
| Q38 | #396 | 03 背包、07 | 改造 | 已接入 | `AstralInventoryMixin` 在人物模型前绘制装备、合成、快捷栏和槽位，`TacticalBeltClient` 负责 E 键路由 | 生存与创造规则 | 生存、训练、观战和创造分别开背包及交换主副手 | 部分（tactical_belt_and_hub） | 部分（世界实测·生存与创造） | 待验 |
| Q39 | #396 | 03 容器 | 改造 | 部分 | `InventorySkin` 重绘箱类、工作台等普通面板，`AstralContainerMixin` 为复杂工作站保留原生进度与内部控件，创造页沿用原版 | 原版容器与扩展 | 遍历工具台、炉、箱、铁砧、交易、信标、马匹与创造页，测 Shift 转移 | 部分（WorldInterfaceCapture） | 部分（世界实测·箱子快移） | 待验 |
| Q40 | #396 | 03 物品说明 | 改造 | 部分 | `InventorySkin` 为四档原版品质和万象物品选用提示底板，保留原生与模组信息，属性、附魔等内容尚未独立分区 | 高级提示及第三方文本 | 比较不同品质和耐久，切高级提示 | 待验 | 部分（世界实测·物品提示） | 待验 |
| Q41 | #396 | 06 聊天 | 改造 | 部分 | `ScreenDecorations`、`CombatChat` 和 `PartyLobby` 提供输入底板、战斗避让与队聊，角色身份与频道显示仍待核对 | 聊天策略与模组频道 | 公共、队伍、系统各发一条，核对补全与可点击文本 | 部分（BattleProbe） | 部分（世界实测·聊天输入） | 待验 |
| Q42 | #396 | 06 TAB | 改造 | 已接入 | `MatchTabOverlay` 使用 `MatchTabPayload`，普通环境保留原生列表 | 服务端席位快照 | 比较普通服、3v3、5v5 的比分、复活和 AI 辅助 | 部分（战斗客户端） | 部分（普通、对局及窄屏 TAB） | 待验 |
| Q43 | #396 | 02 普通死亡 | 改造 | 部分 | `ScreenDecorations` 使用暗红晶片、褪色和现有标题字体，保留原版按钮时序及极限规则，待定制书法 | 原版死亡处理 | 普通与极限存档分别核对原因、按钮和等待时间 | 待验 | 待验 | 待验 |
| Q44 | #396 | 06 对局死亡 | 复用 | 部分 | `RespawnSpectatorView` 使用本次死亡的回顾、观战目标和晶体聚合提示，排除上一条死亡回顾，旁观切换仍需多端验证 | 服务端复活与死因 | 阵亡后切换队友，检查倒计时和回顾 | 部分（集成服阵亡及重生） | 部分（阵亡等待） | 待验 |
| Q45 | #396 | 01、04、05 加载 | 改造 | 部分 | `ScreenDecorations` 使用通用星幕，`VersusCard` 显示阵容，分维度原画未齐 | 原版加载与地图状态 | 主世界、下界、末地、大厅、训练和未知维度依次切换 | 待验 | 待验 | 待验 |
| Q46 | #396 | 05 图鉴、加载 | 新增 | 部分 | `CharacterPortrait`、`HeroStage` 与 `HeroArchiveScreen` 共享角色数据和武器，专属加载语录与全套分层场景未齐 | 二十名角色美术 | 逐人核对立绘、武器、提示和加载回退 | 待验 | 待验 | 待验 |

## [#397 大厅、组队与匹配](https://github.com/xOyMoveO/MYRIAD/issues/397)

| Q | 主责 | 画面 | 能力 | 实现 | 当前路径及缺口 | 依赖 | 复测场景 | 自动 | 实机 | 人工 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Q48 | #397 | 04 | 改造 | 已接入 | `LobbyScreen` 与 `QueueLobby` 共用快照、队列令牌和实体入口 | 万象枢、H 键 | 两种入口入队后关窗重开，核对同一顺位 | 部分（arena_fixture） | 部分（世界实测·训练返厅及双端） | 待验 |
| Q49 | #397 | 04 | 新增 | 已接入 | `HeroJournal` 保存展示角色和时段，`HeroStage` 在本次展示中支持旋转、动作，独立于选角 | 角色武器与本地偏好 | 换人拖动并重启，确认不会自动锁人 | 待验 | 待验 | 待验 |
| Q50 | #397 | 04 | 新增 | 已接入 | `LobbyScreen` 同一背景轮换或锁定四种时段氛围，流星、裂隙、花瓣和星轨随动效降级 | 动态开关 | 轮换并锁定夜晚，减动后重进 | 待验 | 待验 | 待验 |
| Q51 | #397 | 04 | 改造 | 已接入 | `LobbyScreen` 三张模式卡均可悬停和键盘聚焦预览，说明禁用原因，按服务端状态开放入口 | 服主地图配置 | 轮换服主选择并尝试进入未选中模式 | 部分（WorldInterfaceCapture） | 部分（模式卡焦点与操作目标） | 待验 |
| Q52 | #397 | 04 | 复用 | 已接入 | `MatchArena` 与 `QueueLobby` 保持服主指定模式，训练独立 | 场地就绪与维度 | 3v3 排队期间切换 5v5，返回后核顺位 | 部分（arena_fixture） | 部分（世界实测·训练返厅） | 待验 |
| Q53 | #397 | 04 | 新增 | 已接入 | `PartyLobby`、`PartyScreen` 和 `PartyStatePayload` 管理邀请、转让、准备、聊天与整队提交 | 服务端队列和成员权限 | 组队、转让、踢出、重邀、取消准备并尝试越权排队 | 部分（QueueProof） | 部分（双端·组队） | 待验 |
| Q54 | #397 | 04、05 | 改造 | 已接入 | `QueueStrip` 按服务端回执刷新图鉴、训练和设置的模式、等待与退出，校验当前队列令牌，`LobbyClient` 优先弹出确认和少人提议 | 服务端队列令牌 | 排队后打开图鉴和设置，触发匹配再取消 | 部分（QueueStripChecks） | 部分（收尾双端·图鉴和设置退排保序） | 待验 |
| Q55 | #397 | 04 | 新增 | 已接入 | `MatchOffer` 与 `MatchOfferScreen` 用服务端回执逐席点亮，红蓝能量汇合时仍可直接接受或拒绝 | 满员与少人规则 | 满员后多人同时接受、拒绝、断线和超时 | 部分（arena_fixture） | 部分（少人提议，满员待验） | 待验 |

## [#398 选角、图鉴与构筑规划](https://github.com/xOyMoveO/MYRIAD/issues/398)

| Q | 主责 | 画面 | 能力 | 实现 | 当前路径及缺口 | 依赖 | 复测场景 | 自动 | 实机 | 人工 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Q56 | #398 | 05 | 改造 | 已接入 | `DraftScreen` 依席位、轮次与候选池分页，锁定依赖当前令牌 | 实时选角快照 | 1v1、2v2、3v3、5v5 各翻至末页核对锁定权 | 部分（arena_fixture） | 部分（双端） | 待验 |
| Q57 | #398 | 05 | 改造 | 部分 | `HeroStageArt` 向实装模型和持械预览添加各角色纹样与姿态，独立高清角色原画未齐 | 角色装备与皮肤 | 逐一预览近战与远程武器，观察待机遮挡 | 待验 | 部分（菜单·图鉴） | 待验 |
| Q58 | #398 | 05 | 新增 | 已接入 | `DraftScreen` 和 `HeroStage` 以确认包触发选中和锁定，统一处理跳过、速度与减动 | 服务器锁定与音频 | 连续切人、跳过和锁定，验证动作不阻塞确认 | 待验 | 部分（双端选角、合成合影） | 待验 |
| Q59 | #398 | 05 | 新增 | 已接入 | `HeroFilters` 组合定位、难度、伤害、收藏、最近、名称与拼音别名，`DraftScreen` 禁用已锁角色 | 角色元数据和偏好 | 检索夜影、墨尘、铆钉别名，检查被抢占状态 | 待验 | 部分（双端） | 待验 |
| Q60 | #398 | 05 | 复用 | 已接入 | `GameManager` 与 `LobbyClient` 区分个人预选、队内亮选和全局锁定 | 3v3 与 5v5 队内权限 | 三端查看预选、亮选、撤回、冲突与超时 | 部分（arena_fixture） | 待验 | 待验 |
| Q61 | #398 | 05 | 新增 | 已接入 | `DraftComposition` 按定位和实际候选技能标识展示五项能力，区分锁定与本人预选或队内亮选，不限制合法选角 | 共享角色池和可见信息 | 单一定位阵容关闭建议后继续锁定 | 通过（DraftCompositionChecks） | 部分（双端选角） | 待验 |
| Q62 | #398 | 01、04、05 | 新增 | 已接入 | `HeroArchiveScreen` 提供五类档案，离线展示皮肤、世界内持械，战斗简版定位本人已学或免费技能 | 图鉴资料和训练权限 | 主菜单断网浏览，再从大厅、对局和选角打开 | 部分（ArchiveDiagramChecks） | 部分（离线图鉴与集成服简版） | 待验 |
| Q63 | #398 | 05 图鉴 | 改造 | 已接入 | `SkillDiagram` 为 160 个候选提供中英文静态三步图解，区分已学、免费和互斥，保留成长预览，不提供技能演示 | 技能定义、公式与语言 | 逐阶切换八候选，对照四主动和被动实际携带值 | 部分（ArchiveDiagramChecks） | 部分（双生与铆钉档案） | 待验 |
| Q64 | #398 | 05、07 | 新增 | 已接入 | `HeroJournal` 保存命名构筑，`BattleHub` 仅标记建议项 | 本地文件、服务端交易 | 保存两套互斥规划，重启并确认未自动花费 | 部分（BuildProof） | 部分（双端·构筑页） | 待验 |
| Q65 | #398 | 05、07 备战 | 新增 | 部分 | `VersusCard` 用首秒展示实有席位、头像和模式，不增加时间。模式快照不区分同规格地图，缺实际地图与全套原画 | #400 同一时钟 | 锁定最后一席后同步记录对峙、5 秒与 10 秒边界 | 待验 | 部分（双端） | 待验 |

## [#399 战斗 HUD、界枢、商店与信号](https://github.com/xOyMoveO/MYRIAD/issues/399)

| Q | 主责 | 画面 | 能力 | 实现 | 当前路径及缺口 | 依赖 | 复测场景 | 自动 | 实机 | 人工 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Q67 | #399 | 06 | 改造 | 部分 | `BattleScore` 复用左上对局信息。摧晶显示已用时间和双方英雄击杀，计时显示剩余时间和判胜积分。队友在下、地图在右。开战学习与购物提醒避让角色资源行 | 战斗快照、布局 | 多人团战叠加长聊天、击杀与小地图，测准星留白 | 部分（battle_tuning、team_hud） | 部分（摧晶与计时） | 待验 |
| Q68 | #399 | 06 | 改造 | 已接入 | `CombatHudOverlay` 恢复经典圆形头像与经验外环。界面主题和边框装饰均不会切回方形头像布局 | HUD 装饰选项 | 数个角色互换，比较槽位坐标和旧皮肤 | 部分（training_ui） | 部分（经典对照） | 待验 |
| Q69 | #399 | 06 | 改造 | 已接入 | `CombatHudState` 和 `CombatHudOverlay` 汇总血盾、经验、被动、主动与受击残影 | PlayerDataPayload | 连续受伤、破盾、升级并核对实时数值 | 待验 | 部分（经典对照） | 待验 |
| Q70 | #399 | 06 | 改造 | 已接入 | 生命 30%–50% 橙色，低于 30% 红色及边缘提示，低于 15% 危险标记和独立心跳。掉血动画、心跳、红晕分别可关 | 生命同步与减闪 | 分别穿越 50%、30% 与 15% 阈值，测减闪、边框与心跳 | 待验 | 部分（血条、红晕与关闭） | 待验 |
| Q71 | #399 | 06 | 复用 | 已接入 | `CombatHudRoleStatus` 与 `CombatHudOverlay` 显示角色副资源和热量。主资源上限明确为零时收起该行 | 角色状态与充能同步 | 切焚诀、伊珂、无蓝角色，核对资源条和分段 | 待验 | 部分（经典对照） | 待验 |
| Q72 | #399 | 06 | 改造 | 已接入 | `CombatHudOverlay` 使用经典被动、四主动槽、技能等级点和实时绑定键，保留大招框 | 技能图标与等级 | 对比普通槽、大招就绪及低缩放下的可辨性 | 部分（training_ui） | 部分（经典对照） | 待验 |
| Q73 | #399 | 06 | 改造 | 部分 | `CombatHudOverlay` 标记可学、升级、蓄力、沉默、眩晕，保留冷却小数、缺蓝、充能与二段。就绪短亮遵循减闪，特殊二段仍需逐一核验 | 技能、按键与控制快照 | 逐一触发未学、缺蓝、引导、沉默、二段和末秒冷却 | 部分（battle_tuning、training_ui） | 部分（天刑冷却、可学和升级） | 待验 |
| Q74 | #399 | 06、07 | 新增 | 已接入 | `BattleControls` 注册可改键修饰键，`FirstGroupScreen` 打开升级和分支入口 | #400 阶段、服务端资格 | 改绑后升级两种分支，检查拒绝和回执 | 待验 | 待验 | 待验 |
| Q75 | #399 | 07 | 改造 | 已接入 | `BattleHub` 与 `NexusLayout` 展示角色、技能、属性、补给及确认目标预览 | 服务端报价与技能定义 | 选中目标后移开鼠标，核对确认及下级预览仍对应 | 部分（BattleProbe） | 部分（协议 69·备战转详细页） | 待验 |
| Q76 | #399 | 07 备战 | 新增 | 已接入 | `BattleHub` 快捷页并列技能、属性和倒计时，`HeroJournal` 仅高亮推荐 | #400 阶段与交易令牌 | 连点购买、切完整页、关窗重开，跨开战时刻核账 | 部分（BattleProbe、arena_fixture） | 部分（双端） | 待验 |
| Q77 | #399 | 07 | 改造 | 已接入 | `BattleHub` 显示六类属性图形、等级、前后收益和报价，沿用价格与资格校验 | 属性规则与专精互斥 | 六项各购一点，再测试专精与封顶 | 部分（arena_fixture） | 部分（双端） | 待验 |
| Q78 | #399 | 06 | 改造 | 部分 | `MinimapOverlay` 默认右上金边，保留地图投影、裁切、信号与缺图回退，多地图组合待验 | 地图标定和底图 | 有图、缺图、不同长宽比各测投影 | 部分（rift_crab_minimap） | 部分（经典对照） | 待验 |
| Q79 | #399 | 06 | 改造 | 部分 | `MinimapProjection` 与 `MinimapOverlay` 依授权数据绘制，阵亡显示己方泉水，不下发敌方英雄位置，缺完整雾罩 | 战雾及已知刷新 | 失去视野后放大地图，检查敌方坐标和野怪刷新 | 部分（rift_crab_minimap） | 待验 | 待验 |
| Q80 | #399 | 06 | 改造 | 已接入 | `SignalChoice` 扩展前往和防守，`TeamSignals` 校验视线、范围、队伍和频率，`TeamSignalClient` 可屏蔽 | 队友范围与限频 | 中键及地图连续标点，旁观和敌方端核对不可见 | 部分（combat_feedback、tactical_map） | 部分（#416·双端回应） | 待验 |
| Q81 | #399 | 06 | 改造 | 已接入 | `HealthPlate` 恢复本人和友方绿色，保留护盾、补刀、塔垛与晶面。`EnemyHealthBars` 复用顶部空闲目标栏预览 20 格内指向的可见首领 | 观察者授权状态 | 测英雄、补刀单位、野怪、首领与远距离简化 | 部分（combat_feedback、ObjectivePlateChecks） | 部分（樱隙塔血、队友及水晶） | 待验 |
| Q82 | #399 | 06 | 改造 | 部分 | `ControlStatusOverlay` 增加末秒环、可见减速、免控和护盾等，层数限有可靠来源的角色状态，完整矩阵待核 | 状态公开范围 | 连续减速、眩晕、免疫与护盾，比较自己和旁观视角 | 部分（combat_feedback） | 待验 | 待验 |
| Q83 | #399 | 06 | 复用 | 部分 | `DamageFloater`、`HealFloater` 和 `RewardFloater` 区分来源、暴击、吸收与收益，可过滤，密集叠加仍需实测 | 真实伤害与奖励事件 | 连续多段暴击、治疗、吸收、金币和经验同屏 | 部分（combat_feedback） | 待验 | 待验 |
| Q84 | #399 | 06 | 改造 | 已接入 | `KillAnnouncementOverlay` 和 `KillAnnouncementPayload` 处理首杀、连杀、终结和团灭，建筑告警走现有事件 | 服务端事件顺序 | 首杀至五杀叠加建筑告警，检查优先级与归属 | 部分（kill_announcements、kill_feed） | 部分（#415·双端三杀） | 待验 |
| Q86 | #399 | 03、06 | 改造 | 已接入 | `HudProfiles`、`HudProfilesScreen` 与 `HudEditorScreen` 管理四预设、导入导出、撤销和透明度 | 旧 HUD 偏好文件 | 加载旧布局，拖动缩放后导出、还原、撤销和重做 | 部分（training_ui、BattleProbe） | 部分（经典对照·配置迁移） | 待验 |

## [#400 五秒运镜、泉水备战与结局](https://github.com/xOyMoveO/MYRIAD/issues/400)

| Q | 主责 | 画面 | 能力 | 实现 | 当前路径及缺口 | 依赖 | 复测场景 | 自动 | 实机 | 人工 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Q66 | #400 | 05、07 备战 | 改造 | 已接入 | `GameManager` 与 `MatchSequence` 管理强制观看和泉水行动各百刻，`MatchScene` 同步 | 队列锁定与重连 | 重连前后在第 99、100、199、200 刻检查权限 | 部分（arena_fixture） | 部分（双端） | 待验 |
| Q66.1 | #400 | 07 备战 | 新增 | 已接入 | `MatchSequence` 第 5 秒开放备战，可操作且无其他界面占用时自动打开 `FirstGroupScreen`，可关闭和重开，服务端不等待客户端 | #399 备战 UI | 第 5 秒自动打开，关窗后重开并等到开战 | 部分（arena_fixture） | 部分（双端） | 待验 |
| Q66.2 | #400 | 07 备战 | 新增 | 已接入 | `MatchMoveMixin`、`MatchTeleportMixin` 和 `ProgressAction` 校验位置、阶段与交易 | 泉水锚点与服务端权限 | 分别尝试移动、转向、学习、购物、普攻、技能、传送离泉 | 部分（arena_fixture） | 部分（双端） | 待验 |
| Q87 | #400 | 06、08 | 改造 | 部分 | `GameManager` 与 `MatchReport` 冻结结果后延迟清理，`MatchSceneOverlay` 绘裂纹和碎片，终局收益需双端核账 | 水晶决胜、服务端阶段 | 水晶致命一击后继续攻击与交易，满五秒核对清场 | 部分（arena_fixture） | 部分（双端） | 待验 |
| Q88 | #400 | 06、08 | 改造 | 部分 | `MatchScene` 与 `MatchSceneOverlay` 区分胜败平，重开与强制终止另走复位，分支视觉未逐项核验 | 真实胜负及重开规则 | 无水晶超时、平局、重开和管理员终止各执行一次 | 部分（arena_fixture） | 部分（双端） | 待验 |
| Q89 | #400 | 08 | 新增 | 已接入 | `MatchResultsScreen` 以 `HeroStage` 绘胜方姿态，MVP 居中，保留跳过与匿名截图 | #401 结果与角色模型 | 双方跳过或保存合影，核对少人局与无 MVP 阵容 | 待验 | 部分（双端和合成合影） | 待验 |
| Q110 | #400 | 05、07 备战 | 新增 | 部分 | `MatchScene` 按地图锚点更新相机，缺区块时使用星轨回退，正式地图待验 | 地图、区块与客户端相机 | 两阵营、缺锚点、区块未加载及减动各核对五秒恢复 | 待验 | 部分（双端复测·等时回退） | 待验 |

## [#401 MVP、结算、历史与回顾](https://github.com/xOyMoveO/MYRIAD/issues/401)

| Q | 主责 | 画面 | 能力 | 实现 | 当前路径及缺口 | 依赖 | 复测场景 | 自动 | 实机 | 人工 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Q90 | #401 | 08 | 新增 | 部分 | `MatchHonors` 按输出、参团、承伤、生存、保护、控制、推进、资源和经济效率加权，权重待校准 | 有效贡献与职业定位 | 比较高承伤前排与治疗辅助，核对零有效治疗 | 部分（match_assists） | 部分（双端·赛后） | 待验 |
| Q91 | #401 | 08 | 新增 | 已接入 | `HeroStage` 可跳过独立 MVP 动作，`ResultMetrics` 按各项真实贡献的队内占比选至多三项，数据不齐时跳过 | #400 合影和 #402 语音 | 点击查看 MVP 后立刻跳过，再等一次自动切场 | 通过（ResultMetricsChecks） | 部分（合成 MVP、窄窗跳过） | 待验 |
| Q92 | #401 | 08 | 新增 | 部分 | `MatchHonors` 以最低样本、贡献和唯一领先者判定正向头衔，阈值为初版 | 服务器战绩与经济采样 | 检查平局、并列、逆风翻盘及短局不滥发 | 部分（match_assists） | 部分（集成客户端·合成荣誉） | 待验 |
| Q93 | #401 | 08 | 新增 | 已接入 | `MatchReport` 仅向本人发送评级，AI 不授予真人称号，战绩按是否含 AI 区分 | 逐席结算包 | 双端核对他人无评级、没有属性变化 | 部分（match_assists） | 部分（双端与合成评级） | 待验 |
| Q94 | #401 | 08 | 改造 | 已接入 | `MatchResultsScreen` 提供总览、对比、个人与回顾四页，沿用权威战绩和人机再排条件 | #397、#400 返厅后同步 | 五人阵营翻页、检查 AI 辅助、返回大厅并合法再排 | 部分（match_assists） | 部分（双端及集成客户端） | 待验 |
| Q95 | #401 | 08 | 新增 | 部分 | `MatchReport`、`ResultCharts` 记录金钱与累计经验并展示曲线、雷达。`ResultMetrics` 可对比普攻和技能对英雄伤害合计，缺逐技能伤害 | 实际伤害、队友治疗与护盾吸收 | 对照连续施法、承伤、治疗、拆塔和间断采样 | 部分（match_assists、ResultMetricsChecks） | 部分（收尾客户端·合成战报） | 待验 |
| Q96 | #401 | 08 | 新增 | 已接入 | `MatchResultsScreen` 可展开首杀、击杀、拆塔、资源与团灭，展示已记录的参与人、位置、技能和实付金额。开战与终局标出时间、战场或结果 | 击杀归属、兵线与营地 | 逐事件核对坐标、参与人、营地实付金币和时间 | 部分（ResultMetricsChecks） | 部分（收尾客户端·合成详情及返回） | 待验 |
| Q97 | #401 | 06、08 | 另期 | 部分 | `DeathRecapScreen` 和战绩时间轴已接，三维回放、慢放、精彩片段与视频导出另期 | 本人回顾包与已记录事件 | 死亡后核对伤害和控制，再从本地历史重开 | 部分（战斗客户端） | 部分（死亡回顾及双端·赛后） | 待验 |
| Q98 | #401 | 04、08 | 新增 | 已接入 | `MatchHistory` 按服务器与玩家分区，存最近百场，提供模式、角色、日期筛选、汇总、详情、清除和匿名 CSV | 本地可写目录、稳定对局标识 | 同号换服、异号同服、重复包、断线、101 场轮转 | 部分（ResultArchiveChecks） | 部分（双端·赛后） | 待验 |
| Q99 | #401 | 08 | 新增 | 部分 | `ResultCard` 仅导出本地横竖 PNG，隐藏全部名称、地址和评级，非天刑角色沿用现有头像 | 角色资源与字体 | 选两名角色分别保存两种卡片，核查标识和文字裁切 | 部分（ResultCard 离线导出） | 待验 | 待验 |
| Q100 | #401 | 08 | 新增 | 已接入 | `MatchReport` 校验本局、真人、非本人和单向唯一性，`MatchResultsStore` 收到回执后标记 | 服务端冻结名单 | 赞队友和对手，重复投票、跨局、本人及 AI 均应拒绝 | 部分（match_assists） | 待验 | 待验 |
| Q101 | #401 | 04、08 | 改造 | 已接入 | `MatchResultsScreen` 复用 `PartyLobby` 邀请及 `QueueLobby` 再排，不授予原参赛者插队权 | #397 组队和候场令牌 | 赛前已有候场者，赛后单排、组队未准备及人机再战各试一次 | 部分（arena_fixture） | 待验 | 待验 |

## [#402 原创音乐、角色声音与播报](https://github.com/xOyMoveO/MYRIAD/issues/402)

| Q | 主责 | 画面 | 能力 | 实现 | 当前路径及缺口 | 依赖 | 复测场景 | 自动 | 实机 | 人工 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Q13 | #402 | 01、03、04、08 | 新增 | 部分 | `InterfaceAudio` 与 `AudioPolicy` 限制扫过叠音，部分控件仍沿用原声 | 声音母版与音量设置 | 连续横扫按钮、连点确认并切静音 | 部分（声音检查） | 待验 | 待验 |
| Q85 | #402 | 06、08 | 新增 | 部分 | `InterfaceAudio` 与 `AudioPolicy` 处理字幕、过期和抢占。双语司仪覆盖常规局及星穹斗场，静音时按字幕规则显示 | 音源、音量与公开事件 | 首杀和水晶警报相继发生，静音后复核字幕 | 部分（声音检查） | 待验 | 待验 |
| Q116 | #402 | 全流程 | 新增 | 部分 | `MatchBgm` 统一场景曲目与切场，主题变体和重复进入的听感待验 | 原创音频母版与分类音量 | 标题到赛后连续切场，检查主曲重复、淡入淡出和静音 | 部分（声音检查） | 待验 | 待验 |
| Q117 | #402 | 05、08 | 新增 | 部分 | `InterfaceAudio` 支持选中、锁定和 MVP 语音与双语字幕，20 席三类事件均有双语录音，实际切场与连续操作待验 | 角色语音与本地语言 | 快速换人、跳过、断线再进，核对角色和字幕 | 部分（声音检查） | 待验 | 待验 |

## [#403 原生接入、兼容回退与性能验收](https://github.com/xOyMoveO/MYRIAD/issues/403)

| Q | 主责 | 画面 | 能力 | 实现 | 当前路径及缺口 | 依赖 | 复测场景 | 自动 | 实机 | 人工 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Q14 | #403 | 03、全流程 | 改造 | 已接入 | `ClientPreferences` 与 `Astral` 区分完整、轻量及原版，玩法面板仍可打开 | 旧配置迁移 | 三种模式各进一次大厅和设置，重启核对 | 部分（InterfaceChecks） | 部分（菜单·设置） | 待验 |
| Q15 | #403 | 全流程 | 改造 | 部分 | `RealmClientParticipation` 与 `Astral` 按参与状态控制接管，跨模组退出恢复待联调 | 次元之界联动环境 | 从公共大厅进退万象再重连 | 部分（联动夹具） | 待验 | 待验 |
| Q16 | #403 | 全流程 | 改造 | 部分 | `TitleLayout`、`NexusLayout` 依据逻辑尺寸布局，键盘与减动有入口，色觉和比例矩阵不完整 | 分辨率、语言、辅助选项 | 测 4:3、16:10、16:9、21:9、32:9 与小窗到 4K | 部分（InterfaceChecks） | 部分（比例复测） | 待验 |
| Q109 | #403 | 全流程 | 改造 | 已接入 | `MyriadClient` 使用原生 Java GUI、渲染与客户端注入，网络注册由 `NetworkSetup` 负责 | Minecraft 26.3、Fabric、Java 25 | 构建后分别启动独立客户端和专服，确认无网页依赖 | 部分（Fabric 构建） | 部分（菜单及双端） | 待验 |
| Q112 | #403 | 03 | 改造 | 部分 | `ClientPreferences` 拆分界面模式和画质，逐项覆盖尚待核实 | 旧偏好、默认配置 | 新实例首启、修改质量再切模式，核对战斗信息一致 | 部分（InterfaceChecks） | 部分（菜单·设置） | 待验 |
| Q113 | #403 | 全流程 | 新增 | 部分 | `InterfaceCapture` 和 `HudCostCapture` 可分别采集标题、设置与合成战斗 CPU 时间，正式团战整帧、GPU 和稳态内存仍待验 | 同机基线及固定负载 | 同图同人数预热后比对平均帧、低帧、首开与百次开关 | 部分（HudCostCapture） | 部分（焚诀站立与设置采样） | 待验 |
| Q114 | #403 | 全流程 | 改造 | 部分 | `Astral` 和 `ClientPreferences` 支持逐项原版回退及素材缺失保护，第三方异常路径待补验 | 依赖能力、服务端类加载 | 缺纹理、禁用菜单和容器、普通服以及专服分别验证 | 待验 | 部分（普通服和双端复测） | 待验 |
| Q115 | #403 | 全流程 | 新增 | 待做 | 尚无覆盖所列第三方模组与光影组合的完整兼容记录 | 确切模组版本与联动实例 | 逐个启用光影、优化、配方、背包、地图、字体和次元之界 | 待验 | 待验 | 待验 |
| Q120 | #403 | 全流程 | 改造 | 部分 | `InterfaceCapture` 和 MCPFabric 采集路径已建，跨环境与全状态证据尚不完整 | 分阶段版本与采集环境 | 逐阶段存同尺度截图、键盘焦点、错误恢复和性能记录 | 待验 | 部分（世界实测、双端及集成客户端） | 待验 |
