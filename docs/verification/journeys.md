# 按改动复测玩家操作

在仓库根目录运行。默认只列出命中的文件、要运行的检查和人工复核项。比较范围从目标分支的共同祖先到当前工作区，包括暂存、未暂存和未忽略的新文件。重命名会同时检查原路径和新路径。

```sh
python tools/fabric/journeys.py --base origin/main
python tools/fabric/journeys.py --base origin/main --run
python tools/fabric/journeys.py --case client --case editor --run
```

用 `--case` 可以指定一项或多项，替代按差异选择。未映射主程序文件列为 `Unmapped`。排队超时或取消记作 `not_started`，可重提。计划没有匹配项只表示本工具未覆盖这些路径。执行前按 [MCPFabric 准备说明](../../tools/mcpfabric/README.md) 配好客户端，服务器专项还需具备离线构建条件。

| 选项 | 常见触发改动 | 客观检查 | 仍需核对 |
|---|---|---|---|
| `results` + `client` | 战报、历史、地图 | 遍历 ARENAS 做编解码与历史重读 | 各图正式结算、原世界返厅、再开 |
| `room` + `client` + `editor` | 房间、接管、观战、投票 | 房间请求、席位与权限 | 房主和旁观者首次操作、重连、取消再开、拒绝旧排队请求 |
| `realm`、`terrain` | 世界、地形 | 诸界、双图专项 | 双图 6000 刻下限、持核可见性、中断与恢复 |
| `combat`、`hero-<id>` | 战斗、角色绑定 | 共享与角色专项 | 界的空挥冷却、半格台阶等实际输入 |
| `client` | 第一人称、衣装、图鉴、共享控件 | 客户端报告中必须存在有断言的图鉴、武器和饰品专项。奇诺在 30、60、120 fps 下提前换弹，中断、重置后再换弹。检查重复取样和下一次动作 | 奔跑切招、早换弹、披挂与腰带遮挡的实际观感和手感 |
| `editor` | AI 编辑页、大厅、下拉框、共享控件 | 从大厅创建房间，单邀、筛选群邀、管理选择与回填，填满阵容后取消 AI 编辑并核对席位 | 另行开局后，核对服务端两席实际配置 |
| `archive` | 图鉴、技能示意、语言、共享控件 | 简中和英文各三组窗口与缩放，检查概览、暂停、静态、重播和返回。额外覆盖演示结束与减动效 | 看图能否说出六维含义、当前技能步骤、阶级和返回目标，窄窗是否有截字 |
| `ai` | AI、兵线、营地、樱隙地形 | 串行运行合成场 `ai_fair_vision_micro` 和 `ai_frontline`，复用服务端 XML 核验 | 合成判断不包含实地栏杆、回线与绕桥，按下文复核 |
| `spawn` | 双桥发行地图、打包程序、出生入口 | 核对发行 ZIP，在传送和启用玩法前验证首次进入、死亡重生和重新读档，再进入对局 | 检查自然出生与进入实战画面 |

`spawn` 使用仓库双桥发行包的隔离副本。只有获授权验收该发行包时才运行 `python tools/fabric/journeys.py --case spawn --run --allow-release`。它不接受个人存档路径。没有该参数时，其他选中项照常执行，出生专项写为 `deferred`，退出码 2。

每个客户端专项单独交给 `dev-session.py`，不继承其他采集开关。检查命令结果和按顺序出现的专属日志。服务端专项另比对所选过滤器、本轮运行编号和 XML 用例数。每轮的来源版本、选择原因、状态、日志及各项检查报告保存在 `build/reports/journeys/<运行编号>/`。失败返回 1，后续项保留为 `pending`。通过只代表该列客观检查完成。离线回归用 `python -m unittest discover -s tools/fabric -p 'test_retro_journeys.py'`，不启动游戏。

技能文案或术语悬停有变动时，可单独运行以下两次采集。检查角色图鉴、界枢选中项和三种窗口布局下的技能浮窗。按住 Alt 以后，把鼠标从技能卡移到「灵苞」上，核对释义，再松开并移走。英文窄窗还要检查能否滚到最后一条限制。

```sh
MYRIAD_BUILD_LANG=zh_cn MYRIAD_SKILL_READABILITY_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke
MYRIAD_BUILD_LANG=en_us MYRIAD_SKILL_READABILITY_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke
```

## 界枢、训练与设置

合成世界中的界面回归按场景单独运行。每条命令都会在结束后回收测试实例。

```sh
MYRIAD_WORLD_UI_CAPTURE=1 MYRIAD_HUB_MATRIX=1 python tools/mcpfabric/dev-session.py smoke
MYRIAD_WORLD_UI_CAPTURE=1 MYRIAD_UI_REVIEW=1 python tools/mcpfabric/dev-session.py smoke
MYRIAD_WORLD_UI_CAPTURE=1 MYRIAD_SETTINGS_MATRIX=1 python tools/mcpfabric/dev-session.py smoke
MYRIAD_WORLD_UI_CAPTURE=1 MYRIAD_RESULTS_MATRIX=1 python tools/mcpfabric/dev-session.py smoke
```

- 对比同一技能的 `hub-cooldown-*` 截图。跨过整秒、十秒和归零时，固定栏允许倒计时变化，正文首行、技能说明、滚动条和确认键应保持位置。
- 训练场检查物防填 150、法防空白的错误焦点，再填 80 并核对服务端双防。使用合成设施数据检查非法 ID、删除确认的默认取消及草稿。高级方案分别核对清除、撤销、Esc 和再次打开同槽。
- 人工补测低血受控、复活跟随与塔警同帧、队长确认中成员变化、同色敌我头像、按键交换和取消、个人战报与导出路径。联机两端需使用同版本。

## 对局房间与控制权

对照[房间规范](../design/match-rooms.md)分开记录以下结果。服务器专项使用独立的合成世界，每次只运行一个过滤器，并检查 XML 用例名和实际断言。

- `myriad:ai_lobby_arbitration` 和 `myriad:match_rooms` 走真实房间接收器。覆盖不同模式竞争、席位请求过期与撤回、准备、逐席倍率、轮选、恢复等待、交还和战报分项。用 `myriad:match_assists`、`myriad:early_remake` 复核助攻和无责重开。
- `myriad:duel_lobby`、`myriad:match_spectators` 和 `myriad:ai_foundation` 分别核对观战许可、跟随、自由视角与计分板隔离。专服跨进程恢复按[合成地图复现](../fabric/arena-fixture.md)执行。
- `MYRIAD_WORLD_UI_CAPTURE=1 MYRIAD_AI_EDITOR=1 python tools/mcpfabric/dev-session.py smoke` 在集成服用两名模拟玩家检查下拉选人、单邀、带搜索词群邀、管理页补全与取消确认后的回填，再检查逐席 AI 编辑。多人回归另核对超过 32 人、忽略、移出限制、抢最后一席及房满失效。
- 双端分别按 H 建房、加入和准备。申请调位后双方先返回、再从大厅进房，核对剩余秒数、撤回和过期后的迟到同意。重新申请并同意，核对阵营与准备。拖动带点名与独立倍率的 AI，复核两端状态。满房点击填充仍应看到覆盖确认。
- 开始后测试让位、最后一位限制、补选与超时。过开局缺员窗口后，分别在界枢和战场停止操作，核对预警、接管、恢复输入被消费及第二次按键生效。掉线超过 5 秒后重连，核对同一角色和进度。增加第三名观众核对视野、最后离场与提前终止。
- 人工核对双地图、局域网和托管环境下的整局体验、键盘顺序、窄窗口、多语言、减弱动效、误判及操作手感。单张静帧不能证明动态效果。

## 清野与回线的实图证据

需要核对实图行为时，由获授权的测试者按照[双桥版实图复验](cherry-frontline.md#自动复验)单独运行导入版 `ai_frontline`。按源码提交和运行编号分别保留两版的完整标准输出、错误输出及 XML，失败局也要保留。确认日志里出现 `[ai-map]`，只有 `synthetic decisions only` 的记录不能参与实图对照。

1. 先比对地图摘要、节奏和 `[wing-start]` 中的阵容、种子、起点、生命、等级、经验和营地。双桥版西侧困难赤霄的清野轮为第 0 至 819 刻，东侧普通寒泽为第 0 至 639 刻。两边的应急轮均为第 0 至 359 刻，第 65 刻出现高地威胁，须在第 95 刻或之前转入回防。余下时间观察绕坡或回城后的折返，不得再打伤侦察机。按阵营和难度分开比较。
2. `[wing-step]` 每 30 刻及指令变化时记录坐标、目标点、指令、原因和寻路受阻阶段。`[wing-loop]` 记录每个完整 40 刻窗口中水平路程至少 4 格、终点距起点至多 1 格的位置。绕行或拉扯也会满足条件，需结合轨迹判读。
3. 用 `[wing-route]` 对照首次命中、首次击杀、实际经验收益、回线时刻及紧急折返，同时看二至三级受阻刻数、闭合路径窗口数，以及 20 刻内具备视线的可见敌方目标切换次数。保留中断前最后一条坐标，缺失终点时按未完成处理。对照[六席整局记录](../../tools/balance/replay/AI_MATCHES.md)时，单独报告胜负与击杀，不能据此认定决策已改善。

## 星穹斗场

按[场景清单](../design/duel-arena-plan.md#验收方法与场景)分项核对。使用隔离空白世界，每项 GameTest 独占服务端进程。逐份核对过滤器匹配数、结束标志和 XML 中的用例名与失败项。

| 入口 | 覆盖内容 |
| --- | --- |
| `myriad:duel_series` | 赛制、计时、精度、预算、构筑、战报与网络往返 |
| `myriad:duel_lobby` | 三个模拟连接的统一房间、退役入口拒绝、镜像盲选、观战授权、投降、同场次双人再战的先后点击、建房权限、邀请与过期、手动开局，以及双 AI 展示局 |
| `myriad:duel_arena` | 空白场地建图、拒绝覆盖、短墙和柱顶、草丛与场地复核 |
| `myriad:duel_combat` | 双生与青萝、星环、局部暂停、在途弹体、清场 |
| `myriad:duel_pursuit` | 普通焚诀对站桩落霞，记录换边、绕墙、首次视野、首次命中和自然终局 |
| `myriad:duel_journey` | AI 控制器、预算、超时、换边、平局重赛、战报与再战。以注入正式阵亡控制赛果 |
| `myriad:ai_foundation`、`myriad:ai_lobby_arbitration` | 三档 AI、全角色构筑与多名单开局优先级 |
| `MYRIAD_LOBBY_MODELS=1 python tools/mcpfabric/dev-session.py smoke` | 合成大厅中按 H，切换两种皮肤与全部角色，点击模型后重新打开菜单。逐角色画面仍需人工核对 |
| `MYRIAD_DUEL_CAPTURE=tips python tools/mcpfabric/dev-session.py smoke` | 合成 1v1 房间，悬停凌渊头像和归剑化甲，核对盲选、构筑和准备状态未被悬停改变。查看 `duel-role-hover` 和 `duel-skill-hover` 截图。 |
| `MYRIAD_DUEL_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke` | 合成世界的真实客户端入口、备战、遮挡与恢复、战斗及赛后界面。约战接收方为模拟连接 |
| `MYRIAD_DUEL_PHASES=1 python tools/mcpfabric/dev-session.py smoke` | 约战镜像对手，按正常战斗时间检查缩圈、扣血、回合结算与换边。使用专用测试相机采集全景 |
| `uv run --offline tools/arena-check/test_package_duel.py -v` | 原图和双图包离线回读、错误配置与次元之界目录布局 |

用匹配版本的两端和第三名观众单独核对实战、断线与重启。再在局域网、专服与次元之界的隔离副本确认返厅、原背包和模式切换。请玩家分别评估地形与视线、语音和特效提示、低画质表现及公平性。
