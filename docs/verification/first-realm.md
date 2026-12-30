# 万象初境 · 本地实操与验收

## B1 · 本地世界

主菜单或离线万象设置 → 新手教程 → 按键确认。每次进程按身份最多询问一次，累计三次。跳过与已读指南均不结业。实际键表沿用当前实例，只有主动应用才会写入。多人连接中仅可手动查看万象指南或进入原训练场。

通过原版 `WorldOpenFlows` 传入独立 `LevelStorageSource`，在游戏目录的 `myriad-intro/<UUID>/sessions/<随机 UUID>/trial` 创建临时世界。仅接受本进程发起、所有者和路径相符的集成服。禁止发布到局域网，排除最近世界和封面记录。退出后释放租约，校验路径、标记、独占锁、原版存档锁和整棵目录树，再回收。异常退出在下一次同身份返回标题后检查。无法确认的目录保留。档案 `progress.json` 原子替换，不读写普通 saves。

- 在专用测试实例执行 `MYRIAD_TRIAL_SMOKE=1 python tools/mcpfabric/dev-session.py smoke`，数字指定循环数。用 `python tools/mcpfabric/dev-session.py check` 检查身份、提示上限、跳过、损坏标记、锁和符号链接。
- 发现存档异常时使用 `-Dmyriad.disableIntro=true` 关闭教学入口与自动回收，保留手动指南。先备份异常档案再分析。
- B1 实测两轮独立创建、进场、暂停、退出、回到标题。暂停期间服务端 tick 保持不变，两轮服务器均停止且临时目录消失。隔离测试实例普通 saves 目录的 3006 个文件路径、大小、修改时间及 level.dat 摘要一致。客户端断言 56,383 项通过。首次调试发现 Fabric 延迟启动和保存画面覆盖标题的问题，已按实际服务器关闭状态回收并恢复标题。独立测试模式跳过另行建档的角色位移夹具。

## B2 · 天刑单关

`data/myriad/intro/courses.json` 声明有限顺序、英雄、技能和版本。课程绑定本地服务器、本人及本次人偶。沿用角色实装、级别与技能点校验，成功提交和正伤害分开结算，同一施法编号才能确认命中。重置清空施法与旧目标。只有集成服拥有教学会话，普通世界、局域网来客和服务器不能通过数据包启动。正式匹配管理、玩家选角、排队、正式断点及训练场入口在本地试炼隔离。

- `MYRIAD_TRIAL_PLAY=1 MYRIAD_TRIAL_SMOKE=1 python tools/mcpfabric/dev-session.py smoke` 在真实客户端和集成服驱动服务端动作，检查移动、权威近战、亲学雷电劫、提交、命中、重建、暂停及退出。B2 单关通过，另测错序、旧实例和重放。此夹具直接定位角色并调用实装动作，不代表新手键鼠计时。
- 加 `-Dmyriad.introDev=true` 才启用本地 `/trial anchor|validate|skip|reset|restart`。跳步标记调试，禁止写入进度。课程异常可从暂停菜单重建或退出。下一段接补给、集合和推进。

## B3 · 连续首课

主轴采用缩短的浮台白盒，沿正 Z 布置人偶、青旗、遭遇点、单塔与水晶。沿用真实商店扣款、腰带消耗、近距信号距离与视线校验、无客户端英雄、兵线移动和塔锁定。仅教学实例调整建筑耐久和波次，学员亲自完成最后一击。队友受阻可重发，学员倒下从集合点前重建。实操目标约两分钟，超时不自动通过。

- B3 实机脚本从 MOVE 到 DONE 逐步通过，包括 POWER 断点重建、购买、消耗、集合接单、物理到场、九天神雷选点命中、拆塔和破晶，退出后临时目录消失。场景按测试点定位，未测真人节奏与完整录像。
- 恢复点只认已完成边界，不存世界坐标、镜头和飞行物。重试可重建本地角色，正式对局数值表和地图文件未调整。后续接星璃代理、表现选项及结业页。

## B4 · 星璃代理与指引

首次非战斗开场使用独立客户端镜头，每刻保留前后两个位置和俯角，按渲染帧插值。飞越期间丢弃转向和移动输入，按键或点击可跳过，结束即恢复练习操作。用 `MYRIAD_CAMERA_INPUT=1 MYRIAD_TRIAL_SMOKE=1 MYRIAD_TRIAL_PLAY=1 python tools/mcpfabric/dev-session.py smoke` 对照静置与持续转向的轨迹，检查跳过、自然结束和对局校时。正式对局开场和结局由服务端固定位置，客户端暂停重力预测。初境飞越仅接管输入，保留正常落地。减少动态或复练直接进入。人形使用客户端原版盔甲架标记，星灵用粒子环，均不加入服务器实体名单。角色视角、路径、任务键帽、星璃字幕与结业读档互相独立。暂停页可重播、重建、重开、改键、退出。

- 声音入口按步骤查找 `myriad:intro/xingli/<小写步骤名>`。缺少录音时沿用界面反馈和中文台词，角色与界面音量分别生效。关闭声音仍保留任务文字。
- G01–G10 设计评审、星璃正式模型、动作表情、配音、原创主题分轨、独立星空和最终场景均未签收。代理截图只用于检查界面与流程。
- 真实客户端开启代理后跑通首课，捕获[任务与代理](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/experience/intro/guide.png)和[已保存结业页](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/experience/intro/result.png)。测试检查开场后的相机、结业、暂停和回收。一次提前越过兵线的测试触发阵亡并退回集合，此后夹具等待兵线再推进。链接已更新至集成复测帧。

## B5 · 重练与帮助

- 落霞的近远靶、甜区、横移靶只接流霞箭实际伤害。箭矢使用实装的蓄力、甜区和碰撞数据，初境内关闭该角色的额外辅助瞄准。撤步要拉开距离，远程击败要求本人箭矢。青萝的青藤玉露和灵苞绽放分开检查指定 AI 生命增量，再换目标救援、集合保护。
- 5、10、15、25 秒分别亮键、解释、提示示范和提供帮助。Esc → 示范 / 帮助，三维演示在暂停的世界中使用独立客户端标记，空格暂停、S 慢放、R 重播、Esc 接管。演示为通用姿态和文字代理，未录制最终逐技能轨迹。降低压力缩短教学冷却或放慢人偶，跳步后不再计入完成。
- `MYRIAD_TRIAL_ROUTES=1 MYRIAD_TRIAL_PLAY=1 MYRIAD_TRIAL_SMOKE=2 python tools/mcpfabric/dev-session.py smoke` 依次打开两局。落霞取消蓄力未推进，按实际甜区松弦后近远与甜区通过。青萝直疗、布阵、触发实装绽放并换目标救援通过。夹具可设置位置、缩短冷却、调用绽放和预置残血，真人操作仍待验证。
- 扩展整段后，两轮分别验证横移命中、集合、撤步、远程击败和集合、保护、反击，均达到 DONE 并退出回收。

## B6 · 进阶、专项与试炼档案

从课程选择进入「进阶与专项」，切换进阶八章或八专项。章节可选角色，射击专项指定落霞，救援专项指定青萝。引导、标准、挑战采用不同时间窗或压力，减压单独记。基础不评级。每个专项有 20 个得分项，必要终局缺失最高 59 分。60、70、80、90、95、100 依次为 C、B、A、S、SS、SSS。退出与跳步不发奖。

| 范围 | 当前规则 |
| --- | --- |
| P01–P04 | 真实队友补刀共享和个人补刀回执，购买力量与四阶专精、八阶强化，外塔锁定撤离和双塔推进，草区视野、图腾、真视灵佩 |
| P05–P08 | 近场营地争夺、队友集合撤退、安全回城与本次死亡回顾、临时双人小队对两名 AI。P06 先练近距，再跨线集合、回应 AI 求援并确认回撤 |
| S1–S4 | 二十只补刀目标、二十次移动规避、十发箭矢按发射实例关联甜区、五轮普攻与技能提交顺序 |
| S5–S8 | 十次救援窗口、五轮残血反杀、五次等待兵线无伤拆塔、五个近距指挥题。塔击在护盾结算前标记 |
| 档案 | 课程、角色、模式、规则版本与辅助状态分开。最佳同分先看耗时再看连续成功，保留最近十次与首次满分日。七档荣誉均为本地纪念，无属性、货币和竞技权限 |

档案管理可导出至身份目录 `export.json`。导入只读取同目录 `import.json`，检查版本、大小、顶层字段、已知课程、成绩与奖励 ID，确认后将当前档案备份至 `backup.json`，再原子替换。可恢复备份并分别重置断点、成绩、荣誉、询问或全部。只读展示本地纪念，不向服务器发送档案。

### 验证边界

- 客户端检查覆盖 16 张课程卡与 20 名角色的映射、59/60、89/90、94/95、99/100 边界、必要终局封顶、辅助隔离、重复解锁、十次历史、导入损坏和恢复。
- 用 `MYRIAD_TRIAL_LIST=p01,p02,p03,p04 MYRIAD_TRIAL_PLAY=1 MYRIAD_TRIAL_SMOKE=4 python tools/mcpfabric/dev-session.py smoke` 逐世界运行，每个编号一个新会话。P01、P02 和 P04 达到结算，P03 锁定后退到第二段。初测图腾被误判为无阵营，修复后复测通过。
- 后续一轮串行 P05–P08、S1–S8 共 12 次实际启动、暂停与退出，测试普通存档清单不变。P06 近距练习、P07 回城、死亡回顾和返程达成。P08 检查四席。另用真实战斗结算入口和放大的夹具伤害，跑通 P03 双塔、P05 营地和 P08 破晶。并非 2v2 完整局平衡验证。
- 八专项均进场并观测部分回合。补刀 1 项、闪避 1 项、强化箭 2 项、连招前两节点、救援 2 项、反杀首轮距离项、拆塔 4 项、指挥 4 项。未全量穷举 16 课与各英雄、难度、辅助、跳步的全部组合。仍需校准超时、难度、经济节奏与真实按键可达性。

## B7 · 集成复核

- 启动状态跟随实际本地服和场景进度。加载时 Esc 发出取消请求，等连接可安全断开后再回收。角色初始化成功后写入开始状态，三条基础路线分别保留断点。暂停中可重练、慢放示范或切入独立辅助场次。退回标题后才开放档案替换。主菜单和本地设置提供入口，临时世界不进入万象最近列表、封面或原版快速启动日志。
- 本地音乐通道预留 `myriad:bgm_astral_intro_welcome`、`_explore`、`_battle`、`_end` 四种切换事件。录音播放时压低该通道。没有可用资源时保留文字提示与界面提示音。尚未交付同步分轨或正式录音。
- [首课](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/experience/intro/guide.png) · [结业页](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/experience/intro/result.png) · [试炼档案](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/experience/intro/journal.png) · [课程目录](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/experience/intro/catalogue.png) 均为隔离实例实机帧。保留原始分辨率。星璃与浮台均为代理。

### 实机与性能

- `MYRIAD_TRIAL_FLOW=1 MYRIAD_TRIAL_METRICS=1 MYRIAD_TRIAL_CAPTURE=1 MYRIAD_TRIAL_PLAY=1 MYRIAD_TRIAL_SMOKE=1 python tools/mcpfabric/dev-session.py smoke` 使用独立身份。真实控件进入快捷绑键与首课，示范期间世界停止，Esc 接管，脚本推进天刑实战，结业后从暂停页退出，再从标题打开档案与课程。测试输入经控件回调和服务端动作入口，未替代真人键鼠确认。
- 单次隐藏客户端、854×480、GUI 2 倍。进入至首个场景画面约 2.30 秒，跳过开场。课程调度 `Trial.tick` 554 次，平均 0.456 ms、P95 1.079 ms。任务绘制 `TrialClient.draw` 1733 次，平均 0.037 ms、P95 0.058 ms。数据仅覆盖这两个方法，包含暂停页提前返回的绘制样本。未测全机帧率差、显存、堆长期变化及第三方组合。
- `MYRIAD_TRIAL_RECOVERY=1 MYRIAD_TRIAL_METRICS=1 MYRIAD_TRIAL_SMOKE=2 python tools/mcpfabric/dev-session.py smoke` 触发加载取消后返回标题，再分别用 1.67、1.53 秒重复进入。验证服务器停止、目录消失、会话和战斗状态清空。另建同名普通集成服作为对照，未继承初境或战斗开关。测试实例普通存档清单不变。未在真实用户存档或正式服务器执行。
- 编译和命名空间检查通过，JAR 中的两份课程定义与源文件逐字节一致，未打包实机夹具。客户端 56,727 项断言通过。服务端独立回归通过 `training_ui`、`tactical_belt_and_hub`、`tactical_map`、`ai_perception`、`luoxia_sweet_spot`、`qingluo_buds`。
- `python tools/fabric/run-ci-gametests.py --offline lane_rewards` 在初境分支与单独检出的基础版本 `70a56829` 均失败在 `ArenaFixtureChecks.laneRewards` 的首波补刀 84 经验、共享 66 经验断言。未放宽断言，未调整正式收益。构建保留刻衡既有两条中文成长说明提醒。

### 后续依赖与回退

1. P06 依赖战术地图、服务端视野和 AI 响应。关闭任一依赖后只可完成热身。旧版近距练习没有可补记的远程成绩。S8 仍使用五种近距轮盘语义。
2. 场景为主轴白盒，单一营地和短线 AI 是实操夹具。侧岛、星空、图层美术、星璃资产、逐招精确幽灵轨迹、完整多语言与混音待补齐。荣誉仅在档案内展示，未接外部服务器展示协议。
3. 待五名首次玩家测试时长与误触、术语和引导舒适度，补完整首课录像、长局 AI 调优、灵苞与蓄力手操、不同难度全流程、真实掉电恢复、次元之界回连、画质和第三方组合验证。未签收正式发布。
4. 启动异常使用 `-Dmyriad.disableIntro=true`，保留用户档案。回退至无初境版本前先退出教学世界，原训练场、图文指南与正式存档无需迁移。

### 档案回读复核

`MYRIAD_TRIAL_SCORE=1 MYRIAD_TRIAL_COURSE=s3 MYRIAD_TRIAL_PLAY=1 MYRIAD_TRIAL_SMOKE=1 python tools/mcpfabric/dev-session.py smoke` 连续十发在实际甜区松弦，命中累计 20 项，结算 100 分 SSS。读回档案确认银、金纪念徽章已解锁，未误写天刑首课完成。这里是脚本射击，不能作为玩家精度分布。

## P06 团队协作

进入「进阶与专项 → 团队协作」，先确认信号和战术地图按键。默认按住 M 开图。如果沿用旧版放大键，可在确认页检查原版键位设置。先用近距轮盘在青旗集合，等守星者到旗边，再向来路发撤退并退至起点。热身不加分。

| 操作 | 服务端确认条件 | 进度 |
| --- | --- | --- |
| 在起点开图，点支路金框集合 | 与落点相距超过 18 格。守星者按普通难度延迟观察，判断可达、回复正在赶来，并在指令过期前实际到场 | 30 |
| 在地图点守星者的求援标记 | 守星者经近距信号通道发出求援。本人回应本轮有效序号，过期后等他重发 | 60 |
| 向新的金框下令撤退，跟到路口 | 选撤退再确认，键盘可按 2 和回车。守星者回应并沿回家方向移动。接到回执后本人也须移动，双方到指定路口 | 100 |

守星者不进入敌方泉水防区。收到「无法支援」时，看清原因后改点金框即可，拒绝不扣分。指令和回应沿用服务器权限、坐标、限频和时效校验。地图标记只提供意图，AI 取公开路点，不把标记当成敌方目标。临时队伍只含本人和守星者，镜头、阵营、身份、维度和课程状态均由本地集成服核验。热身以外的步骤依赖 `TacticalMap`、`TeamSignals`、`AiPerceptionBuilder`、`AiReactionBuffer`、`AiMapOrders` 和 `AiActionGateway`。没有正式匹配席位或新网络消息。

P06 按规则版本 2 记分。档案记录三次有效指令的序号、到场、本人回应和会合的教学刻。中间的 60 是步骤进度，未会合时结算最高 59。跳步不记成绩，引导和辅助分开记录，不授予评级奖励或八章称号。八章均有无辅助的标准或挑战通过记录后，才解锁「星途行者」。旧版近距热身不折算。导入会核验版本、步骤顺序与分数，档案仍属本地纪念，不能证明文件未经人为修改。

### 实机复查

在独立 Fabric 客户端及集成服执行以下脚本。普通存档和正式对局不参与。为隔离称号门槛，夹具先写入其余七章的通过记录，银色和金色徽章也随此前置记录解锁。P06 从未完成开始，近距热身用服务端动作入口，远程阶段使用实际战术地图键、指针移动和鼠标点选，撤退用数字键与回车，会合用前进键。没有直接设置 P06 分数或称号。用时仅代表脚本。

```sh
MYRIAD_TRIAL_RECOVERY=1 MYRIAD_TRIAL_COURSE=p06 MYRIAD_TRIAL_PLAY=1 MYRIAD_P06_CAPTURE=1 MYRIAD_TRIAL_SMOKE=1 python tools/mcpfabric/dev-session.py smoke
MYRIAD_P06_ASSIST=1 MYRIAD_TRIAL_COURSE=p06 MYRIAD_TRIAL_PLAY=1 MYRIAD_P06_CAPTURE=1 MYRIAD_TRIAL_SMOKE=1 python tools/mcpfabric/dev-session.py smoke
```

| 1280 × 800 客户端实机 | 结果 |
| --- | --- |
| [防区拒绝](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/experience/intro/p06-declined.png) → [改点](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/experience/intro/p06-gather.png) → [队友出发](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/experience/intro/p06-coming.png) | 先核对客户端收到一项无法支援，改点后收到一项正在赶来。两次回执都没有直接给分 |
| [回应求援](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/experience/intro/p06-reply.png) → [再发撤退](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/experience/intro/p06-retreat.png) | 标准模式指令序号 6、7、8。第 279、297、374 教学刻分别确认到场、回应和双方会合 |
| [标准结算](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/experience/intro/p06-result.png) · [成绩](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/experience/intro/p06-journal.png) · [称号](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/experience/intro/p06-title.png) | 标准 100 分 SSS，仅新增一次成绩，退出后回读含「星途行者」 |
| [辅助结算](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/experience/intro/p06-assist-result.png) · [辅助档案](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/experience/intro/p06-assist-title.png) | 独立辅助场次 100 分，辅助记录单列，称号仍待达成 |

- 两次均先跳步并检查未记分、未授予称号、撤销地图与团队状态，再从头重练。旧地图版本、伪造观察信息、无效回应均被拒绝，重复回应不增加进度。双方会合前没有通过。未创建正式匹配名单、对局检查点或上一局记录。标准场另测取消加载、暂停、退出后清空会话与回收目录，再开同名普通集成世界，未继承初境和战斗开关。
- 客户端 56,850 项断言通过，其中教学组 393 项。覆盖版本 1 的未计分练习、旧版和未来版本记录、缺失会合、重复序号、无依据称号、引导与辅助隔离、缺一章、成绩回读、导入和备份。独立服务端 `tactical_map`、`team_hud`、`ai_strategy`、`ai_perception`、`training_ui` 各一份 XML 通过。构建产物包含课程配置和运行时代码，未打入实机测试脚本。
- 旧版本不能读取含新版 P06 成绩的档案。回退前先退出教学并保留新版导出，旧版使用升级前的档案副本。仅验证本机脚本和上述场景，未进行八章真人完整体验、视觉或听感签收。
