# 万象 Fabric 26.3 客户端验证工具

当前目标为 MC 26.3 / Fabric Loader 0.20.1 / Fabric API 0.166.2+26.3、Java 25。MCPFabric 使用官方 0.10.0+26.3 Fabric JAR，大小与 SHA512 固定在 `installation.json`。先核对已有文件；仅缺少这个测试模组时，从其中的官方 URL 下载并核验，不重下共享游戏资源。

`myriad.state` 与逐帧采集记录含 `frameTimeNs`（引擎上报的最近一帧时间）、`fps` 和 `particles`（原版粒子档位）。按客户端刻去重，区分采样值和全帧统计。做性能对照时保持画质与场景一致，避免同时录屏。

## 一键会话编排（`dev-session.py`）

后台游戏验收统一通过 `tools/mcpfabric/dev-session.py` 拉起、操控和清理隔离测试环境（完整参数见 `--help`）：

```bash
# 有限任务结束自动回收
python tools/mcpfabric/dev-session.py check
python tools/mcpfabric/dev-session.py smoke
python tools/mcpfabric/dev-session.py capture-lobby

# 1) 单人预览（1 个 JVM，最快）：通过 --preview 启动任意 `/myriad preview <lane|mobs|supplies>` 场景
python tools/mcpfabric/dev-session.py up --mode single --arena 3v3 --preview lane
python tools/mcpfabric/dev-session.py up --mode single --arena 5v5 --fresh --preview lane:tower --restart
python tools/mcpfabric/dev-session.py up --mode single --preview supplies --restart
python tools/mcpfabric/dev-session.py cmd "execute as MyriadPilot at @s run myriad preview lane static"   # 切换静态陈列
python tools/mcpfabric/dev-session.py shot --out outputs/dev-session/preview.png
python tools/mcpfabric/dev-session.py down

# 2) 真实双端联机（独立服 + pilot + observer）：在 3v3 地图每边一席建房、开局并快进至第 3 波兵线
python tools/mcpfabric/dev-session.py up --mode duo --arena 3v3
python tools/mcpfabric/dev-session.py start-match --wave 3
python tools/mcpfabric/dev-session.py cmd "tp MyriadPilot 336 64 82 180 0"
python tools/mcpfabric/dev-session.py shot --out outputs/dev-session/match.png
python tools/mcpfabric/dev-session.py down
```

- `MYRIAD_SHOWCASE_MATRIX=1 MYRIAD_WORLD_UI_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke` 用隔离客户端循环切换二十位展示角色，逐人采图并检查默认角色复原，另采集抽屉、4:3 与 32:9 大厅。
- `MYRIAD_AI_ENCOUNTERS=1 python tools/mcpfabric/dev-session.py smoke` 在新建的内置双桥樱隙前线进行四轮交锋。每轮一个脚本控制的玩家席、五个普通／困难／简单混编 AI。按正式经验规则提供八级所需经验，预留自主学习时间后设置中路起点，清理传送前的移动与观测，随后由 AI 自行行动。只统计摆位后的输入。查看 `[ai-encounter]` 的角色、阵营、等级、输入与两张截图。脚本负责锁定、布置和返厅，单人客户端只证明观察者视角与服务器实收，不能替代真人配合和全局平衡判断。
- `MYRIAD_AI_ENCOUNTERS=1 MYRIAD_REALMFALL=cherry python tools/mcpfabric/dev-session.py smoke` 在内置樱隙前线检查两侧登岛、蟹岛上层双桥与复原。
- `MYRIAD_CLOUDFORGE=1 MYRIAD_REALMFALL=1 python tools/mcpfabric/dev-session.py smoke` 在新建的内置场地运行[诸界降临登岛专项](../../docs/design/realmfall/verification/p0.md)，核对前进输入、服务端脚点、风场起飞和收翼落地、三环各三次战场交互、翼扫预警、破壳、争核、中路部署、五野实体现身、AI 从梯脚进入神殿和返厅复原。启动前还检查标题页万界之门的六个页签。追加 `MYRIAD_SKY_MEMORY=1` 可检查天庭、返回、复苏与堡垒。通过场地切换接口配置云铸峡，固定站位采集，使用战场键点碑、入殿、返回和重启。
- 在上述两条诸界命令前附加 `MYRIAD_REALMFALL_SCENE=all` 可在所选地图依次进入其余十界试验。也可将 `all` 换成 `convergence,whalesea` 等名称列表。可选 `MYRIAD_REALMFALL_EN=1` 使用英文。详见[隔离场景与证据边界](../../docs/design/realmfall/verification/trials.md)。
- `MYRIAD_CLOUDFORGE=1 MYRIAD_REALMFALL=1 MYRIAD_SKY_EPILOGUE=1 python tools/mcpfabric/dev-session.py smoke` 以云笙在云铸峡固定站位，用战场键点碑、入庭、解封、改站、开风场和返岛。跳时到完整一轮事件牌组，逐张核对南北岸的箱灯。巡灯取经过外梯后的第三次扫掠，在同一张牌上关闭试验对比两套外观。脚本复原地图并返厅。
- `MYRIAD_AI_ENCOUNTERS=1 MYRIAD_REALMFALL=cherry MYRIAD_REALMFALL_ROLES=all python tools/mcpfabric/dev-session.py smoke` 按阵容依次重开，使用真实选角与客户端按键，逐人交替左右主手。设为逗号分隔的角色内部 ID 可单独重现。只在樱隙运行，每人使用一个指定试验场景。
- `MYRIAD_DUEL_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke` 验证星穹斗场。使用隔离空白世界，放置同版结构。经过 H 面板、约战、挑战 AI、盲选、重配与撤销、视野、认输和结算。换成 `MYRIAD_DUEL_PHASES=1` 走镜像约战，完整观察 90 秒交锋、星环扣血、换边与场景全景。约战对手为合成席位。默认简体中文，可追加 `MYRIAD_DUEL_LANG=en_us`。画面在 `run-fabric-client-render-smoke/screenshots/*_duel-*.png`，核对日志 `[MYRIAD-DUEL] PASS`。
- `MYRIAD_PANEL_GALLERY=1 python tools/mcpfabric/dev-session.py smoke` 采集控件样张，覆盖中文 4:3、英文低配减动 32:9、资源重载、焦点返回、键鼠切换。仅 GameTest 包含样张。
- `MYRIAD_PANEL_BENCH=1 MYRIAD_WORLD_UI_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke` 在统一合成大厅内测主页面打开、预热 30 帧后的 120 帧 CPU 提取与引擎帧时。日志筛选 `[panel-bench]`。打开计时到控件注册完成，不含首帧呈现；切换观测为 GC 前的堆占用，需另测长期增长。
- `MYRIAD_WORLD_UI_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke` 选择界面专项采集，单独运行普通 `smoke` 可核对全部维度。专项使用独立合成世界，依次记录暂停、生存背包、物品提示、箱子转移前后、普通 TAB、聊天输入、创造物品栏、训练返厅和 H 面板。箱子由测试服打开，Shift 单击后核验服务端背包与光标。普通 TAB 使用集成服临时生命值计分目标，聊天只输入命令前缀，不发送。截图位于 `run-fabric-client-render-smoke/screenshots/interface-world-*.png`，日志 `[MYRIAD-WORLD-UI]` 记录界面、维度、实际分辨率、GUI 缩放和客户端刻。多人战绩 TAB 和正式地图另验。
- 设置 `MYRIAD_LINGYUAN_CAPTURE=1` 后运行 `python tools/mcpfabric/dev-session.py smoke`，由 `LingyuanCapture` 在隔离训练场自动施法，`LingyuanCameraMixin` 仅在采集时固定第三人称机位。每刻采集两帧，PNG 和声音事件 `events.csv` 写入 `build/lingyuan-film/final/`。同时设置 `MYRIAD_LINGYUAN_ULTIMATE_ONLY=1` 可单独采集一剑开天，输出到 `build/lingyuan-film/ultimate/`。采集帧率不代表实际游戏性能。
- `MYRIAD_QINGLUO_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke` 在合成训练场设置青萝的多株灵苞、绽放、牵丝自救、借命庇护与透支状态。单客户端从正面、侧上方与背侧采集连续帧，输出到 `build/qingluo-frames/`。只用于检查渲染和 HUD，敌方可见性和多人配合另验。
- 丹心·青萝的一三人称全姿态与全技能采帧用 `MYRIAD_QINGLUO_POSE_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`（可选 `MYRIAD_QINGLUO_POSE_CAPTURE_DIR` 指定输出目录，默认 `build/qingluo-pose-film/`），在合成训练场依次采集右/左主手第一人称、第三人称多视角与拳握特写、三段普攻、Q（催苞/疗友/自愈）、W、E-A 选点与落阵、E-B 牵丝与维系、R-A 选点/一段春林/二段连爆、R-B 悬壶借命及四拍武器检视，仅用于渲染与姿态对比，不代签主观手感验收。
- `MYRIAD_KEHENG_CAPTURE=1` 后运行 `runClientRenderSmoke -PmyriadGameTests`（或 `dev-session.py smoke`）由 `KehengVfxCapture` 在合成训练场采集刻衡左右主手细剑四阶段、Q 扇面与 HUD、千瞬、逆时归零、时隙与独立时间，输出到 `build/keheng-frames/`。只用于检查渲染与构图，不替代双端实录或主观手感验收。
- `MYRIAD_XUANCHEN_CAPTURE=1 ./gradlew --offline runClientRenderSmoke -PmyriadGameTests`（或 `dev-session.py smoke`）在合成训练场依次采集墨尘右/左主手第一人称普攻、第三人称手势、双向墨门、穿门 Q 折射、E-B 宽窄双阵、R-B 封界与 R-A 周天覆阵的 33 帧实机渲染 PNG，输出到 `build/xuanchen-frames/`。只用于检查客户端网格与 HUD，双端视野与听感另验。
- 设置 `MYRIAD_HANZE_CAPTURE=1` 后运行 `runClientRenderSmoke -PmyriadGameTests`（或 `dev-session.py smoke`），由 `HanzeCapture` 在隔离训练场自动施放寒泽全套技能并复用 `LingyuanCameraMixin` 固定机位，PNG 与 `events.csv` 写入 `build/hanze-film/final/`。采集帧率不代表实际游戏性能。
- 在 macOS 或 Linux 运行 `MYRIAD_CHIXIAO_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke` 可额外采集赤霄训练场的 49、50、99、100 势第一及第三人称定帧、断岳斩预警和横刀镇岳期间的消费反馈。截图位于 `run-fabric-client-render-smoke/screenshots/`。该场景由测试服设置技能与势值，仅检查本机渲染和状态同步，双端体验仍需单独验收。
- 默认在创建 SDL 窗口时即隐藏，禁用置顶和系统鼠标抓取，仍可从游戏帧缓冲截图。`up --visible` 显示窗口并保留自由鼠标，`up --grab-mouse` 显示窗口并恢复手动视角控制。调整现有窗口模式时加 `--restart`。
- 赤霄的动态取景用 `MYRIAD_CHIXIAO_VFX=1 python tools/mcpfabric/dev-session.py smoke`。在合成训练场依次采集普攻、半势与满势 Q、W、E-A、E-B、R-A 和 R-B，服务端设置构筑、假人和势值。每刻渲染两个子帧，按 40 fps 播放，输出到 `build/chixiao-film/`。例如 `ffmpeg -framerate 40 -i build/chixiao-film/q-full-%03d.png -pix_fmt yuv420p build/q-full.mp4`。这一组使用测试相机和服务端触发，不含音轨，原生输入和双端同步另用下方场景核对。
- 听虚·界的一三人称全姿态与全技能采帧用 `MYRIAD_JIE_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`（可选 `MYRIAD_JIE_CAPTURE_DIR` 指定输出目录，默认 `build/jie-film/`），在合成训练场依次采集右/左主手第一人称与第三人称静帧、疾跑、三段普攻、破界强化斩、Q/W/E1/E2/R1/R2 及武器检视。另有 `tp-hush-hit`、`tp-stage-hit`、`tp-trip-hit` 和 `tp-transfer` 用于检查沉默、二拍定身、触线与超远换身。仅用于渲染与姿态对比，不代签主观手感验收。
- 殷蛰的一三人称全姿态与全技能采帧用 `MYRIAD_YINZHE_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`（可选 `MYRIAD_YINZHE_CAPTURE_DIR` 指定输出目录，默认 `build/yinzhe-film/`），在合成训练场依次采集右/左主手第一人称与第三人称待机、冲刺、四段普攻、Q 蚀髓横扫/突刺、W 驭蛊长按拉回/抽取、E1 蛊行、E2 蜕壳、R1 万蛊噬心、R2 万蛊朝宗蛊化及四拍武器检视，仅用于渲染与姿态对比，不代签主观手感验收。
- 天穹武装·奇诺的一三人称全姿态与全动作采帧用 `MYRIAD_QINUO_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`（可选 `MYRIAD_QINUO_CAPTURE_DIR` 指定输出目录，默认 `build/qinuo-film/`），在合成训练场依次采集右/左主手第一人称与第三人称静帧、疾跑、四枪形态、射击后坐、换弹、武器检视、Q/W/E1 技能及 R1 天穹武装变身/待机/普攻/Q/W/R 全套序列，仅用于渲染与姿态对比，不代签主观手感验收。
- 诡戏双生（胡作、胡为）的双形态一三人称全姿态与全技能采帧用 `MYRIAD_HUZUO_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`（可选 `MYRIAD_HUZUO_CAPTURE_DIR` 指定输出目录，默认 `build/huzuo-film/`），在合成训练场依次采集胡作（红线绳镖）与胡为（长短双刃）右/左主手第一人称、第三人称、双生同台、疾跑、换身、三段普攻、Q/W/E1/E2/R1/R2 及武器检视，仅用于渲染与姿态对比，不代签主观手感验收。
- 霜部·寒泽的一三人称全姿态与全技能采帧用 `MYRIAD_HANZE_POSE_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`（可选 `MYRIAD_HANZE_POSE_CAPTURE_DIR` 指定输出目录，默认 `build/hanze-pose-film/`），在合成训练场依次采集右/左主手第一人称与第三人称待机、冲刺、三段普攻、Q 三连冰锥、W 选点与玄霜冰墙、E-A 选点/蓄力/绝对零度、E-B 裂冰长棱、U-A 选点/千里冰封/二段引爆、U-B 玄冬壁垒及四拍武器检视，仅用于渲染与姿态对比，不代签主观手感验收。
- 灵契·云笙的一三人称全姿态与全技能采帧用 `MYRIAD_YUNSHENG_POSE_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`（可选 `MYRIAD_YUNSHENG_POSE_CAPTURE_DIR` 指定输出目录，默认 `build/yunsheng-pose-film/current/`），在合成训练场依次采集右/左主手第一人称与第三人称静帧、提梁握持特写（`tp-grip-closeup`）、疾跑、三段普攻、Q 敌/友、W 定契索与收索、E-A 界标、E-B 云梭滑行与落地、R-A 摇铃引导与爆发、R-B 灵契同舟与二段牵引及武器检视，仅用于渲染与姿态对比，不代签主观手感验收。
- 御剑宗师·凌渊的一三人称全姿态与全技能采帧用 `MYRIAD_LINGYUAN_POSE_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`（可选 `MYRIAD_LINGYUAN_POSE_CAPTURE_DIR` 指定输出目录，默认 `build/lingyuan-pose-film/current/`），在合成训练场依次采集右/左主手第一人称与第三人称静帧、竖刃握柄特写（`tp-grip-closeup`）、疾跑与疾跑切攻、三段普攻、Q 破云式、W 归剑化甲、E-A 万剑诀、E-B 定岳剑阵、R-A 三千归宗及二段归宗、R-B 一剑开天聚势斩落及武器检视，仅用于渲染与姿态对比，不代签主观手感验收。
- 影刹·夜影的一三人称全姿态与全技能连续采帧用 `MYRIAD_YINGXIAO_POSE_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`（可选 `MYRIAD_YINGXIAO_POSE_CAPTURE_DIR` 指定输出目录，默认 `build/yingxiao-pose-film/current/`），在合成训练场依次采集右/左主手第一人称与第三人称静帧、拳心反手握持特写（`tp-grip-closeup`）、疾跑与疾跑切攻、三段普攻及命中后收招、Q 影杀、W 化影、E-A 影袭、E-B 回影及二段回影、R-A 绝影追击蓄势/背刺/二段回影、R-B 换影绝尘及机制联动检视，仅用于渲染与姿态对比，不代签主观手感验收。
- 雷部·天刑的一三人称全姿态与全技能连续采帧用 `MYRIAD_TIANXING_POSE_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`（可选 `MYRIAD_TIANXING_POSE_CAPTURE_DIR` 指定输出目录，默认 `build/tianxing-pose-film/current/`），在合成训练场依次采集右/左主手第一人称与第三人称静帧、拳心立刃握持特写（`tp-grip-closeup`）、疾跑与疾跑切攻、三段普攻及命中后收招、Q 闪雷、W 雷电劫蓄力与释放、E-A 天雷护体、E-B 斩雷蓄力与剑波劈斩、R-A 九天神雷选点与唤雷、R-B 雷霆裁决蓄力与 120° 横斩及机制联动检视，仅用于渲染与姿态对比，不代签主观手感验收。
- 落霞的一三人称全姿态与全技能连续采帧用 `MYRIAD_LUOXIA_POSE_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`（可选 `MYRIAD_LUOXIA_POSE_CAPTURE_DIR` 指定输出目录，默认 `build/luoxia-pose-film/current/`），在合成训练场依次采集右/左主手第一人称与第三人称静帧、拳心持弓特写（`tp-grip-closeup`）、疾跑与疾跑切拉弓、追霞续弦 P-A / 凝霞满弓 P-B 蓄力放箭与收招、Q 雁过霞痕、W 拉弓中斜照撤步、E-A 飞羽连弦、E-B 一点残阳、R-A 千羽照野、R-B 霞沉一线及一三人称「拨弦听羽」机制联动检视，仅用于渲染与姿态对比，不代签主观手感验收。
- 伊珂的一三人称全姿态与全技能连续采帧用 `MYRIAD_YIKE_POSE_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`（可选 `MYRIAD_YIKE_POSE_CAPTURE_DIR` 指定输出目录，默认 `build/yike-pose-film/current/`），在合成训练场依次采集右/左主手第一人称与第三人称静帧、拳心端炮与腰腿特写（`tp-grip-closeup`、`tp-ea-waist-closeup`）、疾跑与疾跑切普攻、普攻连拍、Q 虹轨弹、W 折光棱镜、E-A 定轨炮台、E-B 游走阵列、R-A 远界重轰、R-B 贯虹阵列及一三人称「虹轨 · 三瓣校谱」机制联动检视，仅用于渲染与姿态对比，不代签主观手感验收。
- 赤霄的一三人称全姿态与全技能连续采帧用 `MYRIAD_CHIXIAO_POSE_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`（可选 `MYRIAD_CHIXIAO_POSE_CAPTURE_DIR` 指定输出目录，默认 `build/chixiao-pose-film/current/`），在合成训练场依次采集右/左主手第一人称与第三人称静帧、拳心持刀与横刀架势腰腿特写（`tp-grip-closeup`、`tp-ea-waist-closeup`）、疾跑与疾跑切普攻、三段重刀普攻连斩、Q 断岳斩、W 追魂踏、E-A 赤霄反锋、E-B 裂阵刀罡、R-A 破军无回、R-B 横刀镇岳及一三人称「点兵 · 逐格燃势」机制联动检视，仅用于渲染与姿态对比，不代签主观手感验收。
- 焚诀的一三人称全姿态与全技能连续采帧用 `MYRIAD_FENJUE_POSE_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`（可选 `MYRIAD_FENJUE_POSE_CAPTURE_DIR` 指定输出目录，默认 `build/fenjue-pose-film/current/`），在合成训练场依次采集右/左主手常态/红刃/过热一三人称静帧、拳心持刀与疾跑腰腿特写（`tp-grip-closeup`、`tp-sprint-waist-closeup`）、疾跑与疾跑切普攻、三段烈焰长刀连斩、Q 烈焰斩、W 炎步、E-A 熔岩牢笼、E-B 焚诀爆发、R-A 焚天火海、R-B 赤焰战甲及一三人称「试炉 · 刮锋引焰」机制联动检视，仅用于渲染与姿态对比，不代签主观手感验收。
- 玄阵·墨尘的一三人称全姿态与全技能连续采帧用 `MYRIAD_XUANCHEN_POSE_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`（可选 `MYRIAD_XUANCHEN_POSE_CAPTURE_DIR` 指定输出目录，默认 `build/xuanchen-pose-film/current/`），在合成训练场依次采集右/左主手待机与墨门态一三人称静帧、拳心立幡握持与疾跑腰腿特写（`tp-grip-closeup`、`tp-sprint-waist-closeup`）、疾跑与疾跑切普攻、三段点符连射、Q 灵符束缚、W 双向墨门、E-A 连发符矢、E-B 墨障护阵、R-A 周天覆阵、R-B 墨境封界及一三人称「玄阵 · 展幡点印」机制联动检视，仅用于渲染与姿态对比，不代签主观手感验收。
- 时律·刻衡的一三人称全姿态与全技能连续采帧用 `MYRIAD_KEHENG_POSE_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`（可选 `MYRIAD_KEHENG_POSE_CAPTURE_DIR` 指定输出目录，默认 `build/keheng-pose-film/current/`），在合成训练场依次采集右/左主手待机与时律态一三人称静帧、拳心擒纵细剑握持与疾跑腰腿特写（`tp-grip-closeup`、`tp-sprint-waist-closeup`）、疾跑与疾跑切突刺、二段普攻、Q 时间剥离、W 瞬隙、E-A 千瞬、E-B 时隙、R-A 逆时归零、R-B 独立时间及一三人称「时间重构」机制联动检视，仅用于渲染与姿态对比，不代签主观手感验收。
- 居合·朔的一三人称全姿态与双态技能连续采帧用 `MYRIAD_SHUO_POSE_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`（可选 `MYRIAD_SHUO_POSE_CAPTURE_DIR` 指定输出目录，默认 `build/shuo-pose-film/current/`），在合成训练场依次采集收鞘/出鞘右左主手待机、腰鞘与拔刀握柄/奔跑腰腿特写（`tp-hip-closeup`、`tp-grip-closeup`、`tp-sprint-waist-closeup`）、双态奔跑与奔跑切拔刀/普攻、三连普攻与归鞘、W 鞘返格挡、E-A 一闪、R-A 无声一线、R-B 残月三式以及收鞘「鲤口切」与出鞘「审刃」双态一三人称机制联动检视，仅用于渲染与姿态对比，不代签主观手感验收。
- `MYRIAD_ROSTER_MOTION=1 python tools/mcpfabric/dev-session.py smoke` 在合成训练场逐人记录待机、起跑、转向、攻击输入和停步。每名角色采 16 组第一人称和侧视图，默认输出到 `build/roster-motion/`，可用 `MYRIAD_ROSTER_MOTION_DIR` 改目录。日志 `[roster-run]` 为第 8 刻的躯干前倾和两腿俯仰差的一半，单位为弧度。客户端交替视角检查近战对空连点。远程角色按各自机制触发。双端用 `myriad.state` 的 `observedPlayers[].swinging`、`sprinting` 对照玩家与观察者的原版状态，专属动作和握位还需查看画面。
- 渡卫·岑渡的一三人称全姿态与全技能连续采帧用 `MYRIAD_CENDU_POSE_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`（可选 `MYRIAD_CENDU_POSE_CAPTURE_DIR` 指定输出目录，默认 `build/cendu-pose-film/current/`），在合成训练场依次采集右/左主手待机、双掌量潮枪握持特写（`tp-grip-closeup`）、疾跑腰腿连接特写（`tp-sprint-waist-closeup`）、背部披风与满潮纹特写（`tp-cloak-back-closeup`）、疾跑与疾跑切突刺、四段普攻与近距短枪格突、Q 逐潮刺、W 让岸、E-A 架渡、E-B 量潮、R-A 闭渡、R-B 破潮及一三人称「量潮 · 观锋」机制联动检视，仅用于渲染与姿态对比，不代签主观手感验收。

- 每个检出同时管理一个会话。验收命令使用 `--no-daemon`，Gradle 可能为每个启动任务创建一个一次性 JVM，任务结束后自行退出。双端运行期间最多可同时看到三组启动器、Gradle 和游戏 Java 进程。启动器为本轮 Gradle 和游戏 JVM 标记随机会话 ID。`status` 的 `ownedPids` 只列本轮进程。启动失败、启动器中断、子进程意外退出时回收本轮实例。退出优先释放输入，联机模式先通知独立服保存关机。无法确认退出时保留状态供再次执行 `down`。
- `up` 返回后游戏仍在运行，结束工作立即执行 `down`。隐藏会话默认在 30 分钟没有编排命令或适配器 RPC 活动后自动回收，长时间无人操作时用 `--idle-seconds <秒>` 设置时限。显式显示的窗口不做空闲回收。`check`、`smoke` 和自建会话的采集命令执行结束即回收。`capture-match` 使用已经运行的双端会话，保留结果页供复查。日志与证据保留，复用的合成存档不会随进程删除。
- `up` 和 `launch-client.sh` 通过 `-PmyriadAcceptance` 启用验收配置。启动器检查原有模组的 ID 与 Mixin 名称，在 `build/mcpfabric-adapter/mods/` 只加载核验过的桥接与当前适配器，原 `mods/` 文件保留。游戏主模组来自当前检出源码。切换版本、预览选项或世界时用 `--restart`。
- 验收默认保留系统鼠标位置，游戏内的逻辑点击和界面切换照常工作。手动试玩加 `--grab-mouse`。要检查按键指引与未绑定提示，加 `--show-hints`。两个开关可组合，普通 `runClient` 保留原行为。
- 单人只对本次指定、已识别的合成存档自动继续实验性世界提示。旧夹具须与仓库战区配置匹配，其他存档请保留并改用新的 `--world` 名称。遇到升级、损坏或其他确认页时检查报错中的界面名称。
- `status` 显示版本、世界刻、焦点、暂停、教程、提示开关、游戏内鼠标状态与 SDL 相对模式。验收时检查 `freeCursor=true`、`relativeMouse=false`。`windowHidden`、`windowFocused`、`windowOnTop` 反映真实窗口状态。`gameFocused` 是游戏内部的输入状态，隐藏时也可能为真。
- `prepare-fabric-client.py` 预配 `pilot` / `observer` 时会自动写入非暂停、无新手引导且缩放一致的 `options.txt`（`pauseOnLostFocus:false`、`onboardAccessibility:false`、`tutorialStep:none`、`guiScale:3`），并在 `servers.dat` 中将本轮回环测试服置于可见列表首位（默认 `127.0.0.1:25643`）；验收适配器同时屏蔽本地离线测试服的「无法验证聊天消息」弹窗。
- `dev-session.py` 进程状态与回环 RCON 凭据仅保存在被忽略的 `outputs/dev-session/state.json`（`0600`），不会输出到日志或跟踪文件；`down` 先释放持有输入，再仅停止本脚本启动的进程。
- 独立服首次创建仍要求已明确接受的 `run-fabric-server/eula.txt`（或显式传入 `--accept-eula`），不会静默代签。

## 跨工作树调度与回环端口

同机同用户的工作树共用一个重任务名额。`dev-session.py up`、`check`、`smoke`、自建会话的采集命令、`tools/fabric/run-ci-gametests.py` 和 `tools/balance/replay/run_ai_matches.py` 自动等待前一轮结束。整局与性能对照按批次独占，防止两次采样之间插入另一轮游戏。`--list`、`--dry-run`、普通静态检查以及已启动会话的 `capture-match`、`status`、`down` 不重复申请。直接调用 Gradle 和手工启动的游戏未接入此调度。

- 默认最多等 120 秒。用环境变量 `MYRIAD_CAPACITY_WAIT` 设置秒数，设为 0 可立即返回占用信息。等待超时不会停止原任务。`python tools/mcpfabric/dev-session.py status --passive` 的 `validation` 列出正在使用名额的会话 ID、工作树、进程、启动时间和端口。当前工作树为空时仍能看到其他工作树的占用。
- 登记文件位于用户主目录的 `.cache/myriad/validation/`，只有任务元数据，不含桥接或 RCON 凭据。受限环境可将 `MYRIAD_CAPACITY_DIR` 设为所有检出都能写入的同一绝对路径。长驻会话由守护进程接管名额。进程异常退出后，下一轮先检查带本次标记的 JVM 和启动器，确认无残留才复用名额。
- 双端默认从 25643 起选取连续两个空闲端口，依次给服务器与 RCON。`up --mode duo --port 25749` 或 `capture-scene chixiao-q --port 25749` 明确指定时要求 25749 与 25750 同时空闲。pilot、observer 优先用现有桥接配置，默认 25599、25600。占用时尝试其他回环端口，停止会话后恢复本轮改动的端口。托管任务之间通过登记互斥，外部程序仍可能在 JVM 绑定前抢占端口。

### AI 专用皮肤

用 `MYRIAD_AI_SKIN_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke` 在合成场地采集四组角色正背面、同角色非 AI 远端对照和本机玩家。检查日志 `[ai-skins]` 与 `run-fabric-client-render-smoke/screenshots/*ai-skins-*.png`。各角色由对局席位锁定。测试固定站位与展示朝向，拍照时清除本地受击红闪，避免奇诺的浮游炮持续遮住服装。服务端照常结算伤害。身份、换身与贴图检查见[AI 补位对局验收](../../docs/verification/ai-match-v1.md#ai-席位外观与行动验收)。

## 一键停止与被动查询

隐藏的 `up` 在有桌面的 macOS 和 Windows 上默认只显示一个“停止游戏”小窗。点击按钮或关闭小窗都会结束本轮会话。正常退出、启动失败、会话替换或空闲回收时小窗自动消失。窗口不显示日志或结果。用 `up --no-panel` 关闭此功能。有限任务默认不开窗，可加 `--panel`。小窗随监护程序启动，首次显示需要等待 JDK 初始化。

- 小窗用项目已有的 JDK 25，不需要额外安装 GUI 库。Windows 使用无控制台进程。远程无桌面、窗口启动失败或需要重试时，在同一检出目录执行 `python tools/mcpfabric/dev-session.py down`，再执行 `python tools/mcpfabric/dev-session.py status` 核对 `ownedPids` 为空。启动及停止异常查 `outputs/dev-session/watch.log` 和各端日志。
- `status --passive` 只读启动阶段、运行时长、桥接与采集进度、剩余空闲秒数，不续期。普通 `status` 会读取完整游戏状态，计入 RPC 活动。小窗绑定本次检出和会话，旧窗口无法结束新会话。

### 受击方向观测

`myriad.presentation` 的 `hurt_feedback` 记录本端实际解码的 `healthDamage`、`maxHealth`、`playSound`、`flags`、`direction`、`source`、`weight` 和接收后的 `arcs`。`myriad.state.hurtArcs` 是当前可显示的弧，`angleDegrees` 以屏幕正上方为 0、顺时针为正，`x`、`y` 是 GUI 像素，`remainingMs` 是余时。适配器不查找攻击实体。未知来向没有方向字段以外的位置提示，检查时还需确认既有弧未被未知事件覆盖。

## 双端开场、备战和结局

`up --mode duo` 先编译主代码与适配器，检查入口、资源和每个 Mixin，再由三个进程共用此次编译结果。加 `--skip-prepare` 仍会单独编译一次主代码。启动与采集期间请将其他 Gradle 编译安排在独立检出，避免覆盖本次正在加载的类。游戏代码变化后用 `up --restart` 重新编译。

```sh
python tools/mcpfabric/dev-session.py up --mode duo --arena 3v3
python tools/mcpfabric/dev-session.py capture-match
python tools/mcpfabric/dev-session.py down
python tools/mcpfabric/dev-session.py status --passive
```

`capture-match` 只连接当前检出的回环合成服，验证场地清单和坐标后，通过 H 面板创建 3v3 房间，调整到每边一席，另一端加入准备，房主开始，走过两次选角、五秒开场和五秒泉水备战。检查服务端阶段时间戳、快捷界枢自动打开和重开、学技能及购属性回执，尝试按键移动、施法和越界传送。传送前后均回读服务器坐标，核对己方泉水范围与位移，避免把解锁时客户端落地的高度差当作越界。重复使用合成场地时沿用场地清单中的端口。开战后通过服务端 `damage` 指令依次对合成地图的两座敌塔及水晶施加伤害，核对真实胜负判定、五秒冻结和返厅结果页。此触发方式只验证结局流程，完整对局和人机平衡另行验收。加 `--party` 可在结算后继续验证真实邀请、接受、队长整队建房、同侧入座、准备、单人退出与解散。若测试中断后双方仍在战斗，`capture-match --ending-only` 可单独重测结局。

可选用 `MYRIAD_INTERFACE_FINISH=1 python tools/mcpfabric/dev-session.py check` 单独采集主题强调色、撤销、宽窄布局入口和合成战报对比与事件详情。该检查使用隔离客户端，未进入正式对局。随后在上述独立双端场地执行 `MYRIAD_INTERFACE_FINISH=1 python tools/mcpfabric/dev-session.py capture-match --party`，增加战斗暂停和恢复、组队后分别打开设置和图鉴、跨页顺位及状态条退排检查。结束后照常执行 `down` 和 `status`。

`outputs/matches/<运行目录>/` 保留双方原始 PNG、命令、采样、时间戳和 `evidence.json`。检测到 FFmpeg 时还会导出无声双视角 MP4，按两端首次观察到阶段的客户端刻对齐，帧间沿用上次截图。用 `--png-only` 跳过编码。画面和操作手感仍由人验收。

## 双端场景采集

依赖真实测试客户端和独立服。需先接受测试服 EULA，使用 Python 3.11+、Pillow（拼图）与 PATH 上的 FFmpeg（H.264 视频）。从仓库根目录运行，Windows PowerShell 也可将 `python` 换为 `py -3.12`。使用空闲检出，无需事先 `up`。自动进入合成训练场，选角、调级、加点、开启切磋、站位并发送原生输入。训练菜单最小 GUI 为 380×240，界面布局有变动时先检查 `scene_setup.py`。

```sh
python tools/mcpfabric/dev-session.py capture-scene chixiao-q
python tools/mcpfabric/dev-session.py capture-scene chixiao-wave --case blocked
python tools/mcpfabric/dev-session.py capture-scene chixiao-locked
python tools/mcpfabric/dev-session.py capture-scene lingyuan-fusion
python tools/mcpfabric/dev-session.py capture-scene --file case.json
```

| 预设 | 可用场景 | 距离（格） |
| --- | --- | --- |
| `keheng-q` | `hit` 扇面命中、`miss` 侧向挥空 | 2–7 |
| `keheng-time` | `burst` 独立时间内接时间剥离和千瞬，检查结算前后目标生命及双端本体六击、回响六击的阶段与时刻 | 3–5 |
| `chixiao-q` | `hit` 命中、`miss` 朝侧面挥空 | 2–5 |
| `chixiao-wave` | `hit` 刀罡直击、`blocked` 同坐标素岚风墙拦截 | 6–12 |
| `chixiao-locked` | `locked` 一级按 R，检查没有施放、扣蓝、冷却或伤害 | 2–5 |
| `lingyuan-fusion` | `fusion` 定岳剑阵接一剑开天，核对双方四道融剑事件 | 8–12 |

`case.json` 是 UTF-8 文件，仅 `preset` 必填。当前固定双视角，省略 `cases` 会运行预设全部场景。只需图片时设 `"formats":["png"]`。视频始终保留原始帧。

```json
{"preset":"chixiao-q","views":["pilot","observer"],"distance":3,"cases":["hit","miss"],"formats":["png","mp4"]}
```

结果在 `outputs/scenes/<运行目录>/<场景>/`。查看 `contact.png`、`duo.mp4`、两端 PNG、`report.json` 与运行目录根下的统一版本证据清单 `evidence.json`。重跑使用 `capture-scene --file "outputs/scenes/<运行目录>/case.json" --case miss`，新目录保留原记录。缺事件、缺帧、同刻取消乱序或编码失败会返回非零。复杂连招可用额外脚本，按动作分段，每段至多 40 帧，定期用 `drain` 核对各端最近 128 条事件的序号连续性。

- 对齐使用双方共同收到的施法者、技能、表现类别、角度与服务端起始刻，再按各自接收时的世界刻计算偏移。客户端刻单独保留，GPU 读回间隙延用上一帧，视频按每秒 20 刻播放。预期拒绝没有施法事件，按输入世界刻对齐。凌渊 `lingyuan-fusion` 会额外校验两端同刻 `cancelSkill` 与后续四道融剑的到达顺序并写入 `report.json` 的 `sameTickCancel`。
- `audio.track=none` 表示没有音轨。仅记录声音提交时标为 `events_only`，无事件为 `silent`。工具不生成实录或重建音轨。另加 `--performance` 仅按客户端刻采集帧耗时样本，不截图、不编码。自动化状态不代签人工观感、听感和流畅性。
- 统一版本与证据比对：`run-ci-gametests.py`（归档于 `build/reports/fabric-ci/runs/<run_id>/evidence.json`）与 `capture-scene`（归档于 `outputs/scenes/<run_id>/evidence.json`）使用同一套 `myriad.evidence.v1` 结构。运行 `python tools/fabric/evidence.py diff --manifest <evidence.json>...` 可按自动化、离线材料、实机证据、跳过与人工确认五类比对当前提交与历史证据差异；运行 `python tools/fabric/evidence.py rerun --manifest <evidence.json>...`（或 `run-ci-gametests.py --stale-from <evidence.json>`）仅重跑受影响或缺失项，历史归档原样保留。

### 已知限制

- 后台采集与预览均基于合成测试世界与回环独立服，不替代原图 3v3/5v5 整局体验，也不代签视觉、听感、手感或平衡结论。
- 场景短片目前仅记录声音提交事件（`audio.track=none`，证据标记为 `events_only` 或 `silent`），不录制系统音频也不合成重建音轨。
- 一键停止小窗依赖本地桌面图形环境（macOS / Windows）；远程无桌面或小窗启动异常时须通过 `python tools/mcpfabric/dev-session.py down` 回收并用 `status --passive` 核对 `ownedPids=[]`。
- 训练场菜单自动点击要求最小 GUI 逻辑尺寸 `380×240`（默认 `1708×960` + `guiScale:3` 即 `569×320`），若训练 UI 布局调整需同步核对 `scene_setup.py`。

## Windows 与 macOS

两端统一使用 Python 3.11+、JDK 25 和上面的 `dev-session.py`。在 Windows PowerShell 中也可以将 `python` 替换为 `py -3.12`。Windows 自动调用 `gradlew.bat`，适配器用 Gradle 的 `myriadAdapter` 编译打包，无需 Git Bash。后台子进程不创建控制台窗口，通过 PowerShell 的 `Get-CimInstance Win32_Process` 匹配本轮标记并用 `taskkill /T` 回收。

Windows 优先读取现有 Loom 资源，再查用户共享库和 `%APPDATA%\.minecraft\assets`。也可在 PowerShell 设置 `$env:MYRIAD_ASSETS_DIR = 'D:\Minecraft Assets'` 指向已有资源目录。核验索引和全部对象后才关联 Loom。缺少符号链接权限时尝试本地目录联接，已有不同资源目录保留并提示人工核对。

## 联机 RPC 非显然约束

- `session.join` 仅接受 `session.worlds` 返回的 `worldId`（不接受裸 `address`）。
- `pilot` 与 `observer` 的 `worldIdKey` 各自独立随机，同一台 `127.0.0.1:25643` 在两端对应的 `mp:*` 哈希不同，必须分别查询。
- 原版多人服务器列表界面默认被 MCPFabric 拦截（`ui_refused`），应预先通过 `prepare-fabric-client.py` 写入未隐藏的 `servers.dat` 后调用 `session.join`。
- 多人服客户端调用 `command.run` 会返回 `no_server`；联机服务端命令需通过回环 RCON（`dev-session.py cmd`）或服务端控制台发送。
- 双客户端的 `start-match` 使用 `3v3` 每边一席的房间。5v5 仅保留合成服回归入口。

## 架构与手工启动入口

`client-adapter/` 是独立 Fabric 客户端测试模组，复用上游认证桥接及能力开关。通过 `KeyboardHandler.keyPress`、`MouseHandler.onButton` 发送真实 SDL 输入；技能、GUI 加点等仍由生产包和服务端校验。观察计数由测试 mixin 在真实处理函数入口采集。临时绑定使用未占用的 SDL F13–F24，1–20 tick 后恢复；鼠标 API 为 0 左、1 右、2 中、3 和 4 分别对应侧键 4 和 5，内部映射到 SDL 常量。切世界、打开界面或玩家 STOP 会释放持有输入。

以下底层脚本只供前台手动启动独立客户端。后台验收、自动化采集和清理均使用上述统一入口。

```bash
bash tools/mcpfabric/launch-client.sh pilot /path/to/mcpfabric-0.10.0+26.3.jar
bash tools/mcpfabric/launch-client.sh observer /path/to/mcpfabric-0.10.0+26.3.jar
```

分别运行 `runClient` / `runObserver`，目录 `run-fabric-client/` / `run-fabric-observer/`，后者用户名为 `MyriadObserver`。桥接固定回环地址，端口为 25599 / 25600，令牌由各测试目录独立保存；关闭全局发现。启动入口先完整核验 `~/.local/share/minecraft/assets` 的索引 34、5149 项资源及 Loom 别名 `26.3-34`，成功后才跳过 `downloadAssets`；存在不完整资源时停止并报告，不清空缓存。

适配只单独输出到 `build/mcpfabric-adapter/myriad-acceptance-fabric26.3.jar`，验收时复制到隔离目录。普通发行包 不包含适配、MCPFabric、令牌、fixture 或世界。可单独重建：

```bash
bash tools/mcpfabric/build-fabric-adapter.sh /path/to/mcpfabric-0.10.0+26.3.jar
```

## 项目专用工具与底层调用

Node 连接服务使用锁定的 0.10.0 协议（无依赖时在 `tools/mcpfabric/` 运行 `npm ci --ignore-scripts`），默认连接 pilot，observer 通过 `MYRIAD_MCP_RUN_DIR=run-fabric-observer` 选择：

| 工具 | 用途 |
|---|---|
| `myriad_state` | 读取角色、技能等级、法力、冷却、坐标、大厅快照和实际输入事件计数 |
| `myriad_input` | 经 Minecraft 原生处理函数发送技能按键、鼠标或 GUI 坐标点击；可同时开始特效连拍 |
| `myriad_release_inputs` | 释放适配持有的输入，恢复临时借用的按键绑定 |
| `myriad_capture` | 开始有限数量（1–40 帧，`intervalTicks` 1–10）的 PNG 连拍 |
| `myriad_capture_status` | 读取连拍进度、每帧状态和图片路径 |

```bash
node tools/mcpfabric/check-connection.mjs
node tools/mcpfabric/call-tool.mjs myriad_state
MYRIAD_MCP_RUN_DIR=run-fabric-observer node tools/mcpfabric/call-tool.mjs myriad_state
node tools/mcpfabric/call-tool.mjs myriad_input '{"kind":"key","key":"key.myriad.skill_e"}'
node tools/mcpfabric/call-tool.mjs myriad_release_inputs
```

也可不启动 Node 服务，直接调用同一认证桥接（`--record /path/evidence.jsonl` 追加时间、实例、参数与响应，凭据不入记录）：

```bash
python tools/mcpfabric/call-rpc.py info.status
python tools/mcpfabric/call-rpc.py myriad.presentation
python tools/mcpfabric/call-rpc.py myriad.state --run-dir run-fabric-observer
```

击杀观测事件 `kill_accepted` 在去重并调用岑渡和铆钉动作后记录。双端按 `round` 和 `killSequence` 核对同一条事件，`flags`（首杀 1、终结 2、团灭 4）、`firstBlood`、`multiKill`、`killerName` 和 `victimName` 来自击杀包。紧急提示进入仲裁时记录 `kill_interrupted`。按客户端刻和 `sound_submission` 核对播报是否提交，动作回调执行不代表持械动画可见。

先读 `get_status` / `myriad_state` 并确认 `aiPaused=false`；操作结束读回 `heldInputs=0`。`myriad.presentation` 为只读生产表现/声音提交观测，不作画面或听感评价；全部画面、音效听感、手感、流畅性和平衡结论由人验收。

## 战术地图输入与观测

正式比赛开战后，使用 `myriad.input` 发送 `{"kind":"key","key":"key.myriad.tactical_map","holdTicks":20}`。先检查 `myriad.state` 的 `mapVersion`、`tacticalMapOpen` 与实际 GUI 像素区域 `tacticalMapView`，再按该区域计算位置。`{"kind":"map_move","x":120,"y":100}` 仅在战术图打开时向原生鼠标处理器提交移动，`tacticalMapX`、`tacticalMapY` 为实际光标位置，`tacticalMapTargetSerial` 为所选信号序号（无信号时为 0）。按下鼠标左键后移动再松开可核对拖动，或用原生方向键、Tab、数字键和回车。移动和点击均需玩家控制权限，地图移动还需界面操作及观察权限。

`mapIntel` 与 `mapMemory` 只读客户端已获准的地形差异、接触点、设施、计时和最后位置。切换跟随者后先核对 `session` 与 `eye`。缺字段时不推断世界状态。开图过渡结束后再操作，读取光标结果确认落点。双端分别回读 `mapSignals` 中的队内二维标记、序号和 `acknowledgements`。用 `replies` 核对三个类别及本人选择，用 `mapStatuses` 核对分类、服务端剩余刻和到期。实测绑定用原始 `key.keyboard.m` 或已绑定的鼠标侧键，命名映射借用临时键，只能验证输入流程。重试时保持发送间隔，并核对过期、取消和松键后的状态。验收适配器不直接提交标记或回应。

## 第一人称固定机位截图

在仓库根目录运行以下命令。每次都把当前工作树编译为新的 JAR，启动一个独立的本地 Fabric 单人客户端，由游戏实际渲染十个角色并拍摄。朔另拍出鞘，夜影另拍午夜待机。

```sh
python tools/mcpfabric/dev-session.py capture-firstperson
python tools/mcpfabric/dev-session.py capture-firstperson --roles yingxiao,fenjue,shuo --motion
python tools/mcpfabric/dev-session.py capture-firstperson --roles fenjue --reference-run "outputs/firstperson/上一轮目录名"
```

- 默认输出在 `outputs/firstperson/<时间戳>/`。轮次目录的 `overview-*.jpg` 按基线顺序汇总新版。每个角色目录含原始 PNG、实机帧状态和与 #68 固定基线的左右对照 JPG。夜影午夜图单列。要改变输出位置，用 `--output <父目录>`；每轮各有目录。
- 使用 `--reference-run` 可将指定的已完成轮次作为第二个基线，同时保留 #68 的对照。每个静帧目录额外生成 `previous-comparison.jpg`，包括所选角色对应的午夜或出鞘图。脚本读取并核对两个轮次的角色、取景、FOV、光照、皮肤与实际像素尺寸，将参考轮次的清单与 JAR 摘要及逐图结果写入本轮清单。
- `--motion` 同时采集 26 帧原生普攻与收势。按帧的 `clientTick` 查看实际采样时刻。已安装 ffmpeg 时，会按此时间轴生成各角色的 `motion.mp4`。拔刀需要朔打中本人的训练假人，脚本会创建、移除假人并核对已同步的出鞘状态。
- 运行需要桌面图形环境、Python 3.11+、JDK 25，以及上文的完整共享游戏资源、离线 Gradle 缓存和已验证的 MCPFabric 测试模组。测试模组默认复用 pilot 的副本，亦可传 `--bridge-jar <文件>`。脚本使用本轮 JAR 快照、单独的回环端口和临时测试目录，可与既有 pilot、observer 实例并存。
- 截图基线采用仓库内 `tools/mcpfabric/firstperson/references/closer-grip-{1,2}.jpg`。新画面固定训练场坐标 `(0.5, 65, 0.5)`、水平朝南、70° FOV、Kai 皮肤、右主手和空副手。脚本逐帧核对这些条件以及实际武器、皮肤和光照，将游戏版本、提交和被测 JAR 的 SHA256 记入 `manifest.json`。失败时已采材料和 `client.log` 保留在本轮目录。
- 临时世界重用仓库 26.3 合成平地 fixture 的两个小型启动文件及测试地图配置，进场后由万象生成训练场。启动文件在 `firstperson/seed/`，只含世界头和固定生成设置。脚本退出时释放输入并关闭自己启动的游戏。

### 奇诺双端练习

使用已启动的隔离双端训练环境。执行 `python tools/mcpfabric/qinuo-combat-check.py`，依次采集伴飞集火、重明接管、合体与终焉、主炮齐射、屏障正背面与拆炮。可用 `--case armor`、`--case fort` 或 `--case counter` 单独重跑。工具通过训练界面选技能，按真实按键施放，输出到 `outputs/qinuo-383/`。每段保留双方帧、按键计数、视角序号、炮体与弹匣状态和静音合成片。结束后运行 `python tools/mcpfabric/dev-session.py down`，用 `status` 确认进程回收。

用上面的 `up --mode duo --arena 3v3` 启动双端，等双方进服后执行 `python tools/mcpfabric/qinuo-combat-check.py --case pilot`。两个客户端在训练场开启切磋。主端部署双炮，接管重明后用鼠标转向，长按前进、连按侧移、切换视角、开火、施放 Q 并解除接管。核对两端采样帧中的本体位置、朝向、腕部操作姿势和炮位。结束后执行 `down`，再用 `status --passive` 检查会话。测试适配器的 `look` 只在游戏内使用有界的相对鼠标增量。


### 防御塔实景采集

仅在获授权验证仓库发行地图时运行 `MYRIAD_TOWER_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`。此专项固定读取仓库的[樱隙前线 3v3 缩小版](../../maps/cherry-rift-frontline/3v3-scaled/README.md)，核对 ZIP 摘要后解包到本工作树测试实例的全新目录。不接受个人存档路径，不覆盖原世界，不用于平衡验收。

单个隔离客户端在集成服通过单人补位入口开局，服务端完成轮选和十秒准备后，移动观察者检查己方塔、近距塔身、原版模式和敌塔。使用测试伤害值调用正式伤害结算，检查扣血和摧毁。在独立副本中加墙，核对双方视野过滤，再查看水晶。取证在 `run-fabric-client-render-smoke/screenshots/`，文件名含 `tower-`，日志以 `[TOWER]` 标记。一次运行不能代替正式多端联机或完整对局验收。

### 战斗 HUD 取样

`MYRIAD_HUD_LAYOUT_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke` 在隔离单人世界运行 `BattleSevenClientChecks`。集成服配置方形小地图边界和一名离线队友，同步天刑技能、生命与法力。按 `layout-battle`、`layout-editor`、`layout-small`、`layout-heat` 采集 1920×1080（GUI 3）对局和编辑器、1280×960（GUI 4）对局及焚诀热量。使用相同的默认设置做前后对照。测试平台未配置塔和完整兵线，预期出现设施提示。旧版配置迁移可在同一隔离实例按顺序运行两个版本验证，勿覆盖个人配置。

在隔离的客户端测试目录中运行 `MYRIAD_HUD_CAPTURE=1 MYRIAD_WORLD_UI_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke`。此选项仅用于本地 GameTest。开发机负载偏高时先等待资源空闲。测试会保留原配置并在采样结束后恢复界面模式、装饰和缩放值。

- 使用既有 BattleSevenClientChecks 的合成战斗，焚诀站立、固定低血量。两种模式均使用同一地图和镜头。依次切至原版、完整、完整、原版。日志的 `classic` 表示原版界面模式，现在两种模式均使用经典战斗布局。每段丢弃 16 帧，记录 60 帧，输出 `[MYRIAD-HUD]`。每种模式取一次截图。另检查战斗图鉴与坠入虚空后的阵亡等待。
- 时间取自 `HudOverlay.extractRenderState` 的入口和返回，包含该层内部的同步处理。没有计入其他独立图层、GPU、呈现和输入延迟。此处比较同一提交中的两种显示模式。正式团战与改造前版本的热稳态对照、平均帧率和低帧仍需另测。

设置 `MYRIAD_WORLD_UI_CAPTURE=1 MYRIAD_INTERACTION_MATRIX=1` 运行 `dev-session.py smoke`，在合成大厅通过真实键鼠事件验证预览退出、直接查看档案、筛选、焦点与返回路径，检查浏览不会改变默认角色或报名状态。

设置 `MYRIAD_WORLD_UI_CAPTURE=1 MYRIAD_ARCHIVE_MATRIX=1` 运行 `dev-session.py smoke`，将依次检查从大厅进入图鉴、七页导航、返回收藏墙和 4:3 缩放。

设置 `MYRIAD_WORLD_UI_CAPTURE=1 MYRIAD_AI_EDITOR=1` 运行 smoke，在合成房间验证邀请名单、搜索过滤、管理确认取消后的回填、填充阵容和取消编辑后 AI 英雄不变。实际开局需在可用的 3v3 合成场中另行验证，并回读开局后的队伍配置。

设置 `MYRIAD_WORLD_UI_CAPTURE=1 MYRIAD_ARCHIVE_LABELS=1` 运行 smoke，对同一角色采集简中和英文的图鉴概览、演示播放、暂停、结束、静态与阶级调整。覆盖 1920×1080 GUI 3、1280×960 GUI 4 和 854×480 GUI 2。检查六维名称与分档、加减键之间的阶级、当前步骤及窄窗页签。静态示意不显示当前播放步骤。

设置 `MYRIAD_WORLD_UI_CAPTURE=1 MYRIAD_LAB_MATRIX=1` 后运行 smoke，可从图鉴入场检查当前角色、训练七页、降级与清除操作的确认和取消、服务端结果及退出恢复。

用 `MYRIAD_BUILD_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke` 检查合成 3v3 的泉水备战和开战后一键应用。核对两种入口保持原页面、推荐方案首笔消费、重复点击、手动购买补给、切换本机槽、分支保留及客户端和服务端余额，查看 `[build-match]` 和 `build-*.png`。

设置 `MYRIAD_WORLD_UI_CAPTURE=1 MYRIAD_HUB_MATRIX=1` 运行 smoke，测试完整界枢的取消、预览、报价失效重取、待回执时返回与单笔及批量回执。用 `[training-build]` 核对无限金币下只学习技能、已有属性不变，关闭后恢复逐档计价和指定专精。另采集英文小窗和宽屏。

设置 `MYRIAD_WORLD_UI_CAPTURE=1 MYRIAD_RESULTS_MATRIX=1` 运行 smoke，可在合成场景检查双方最佳、荣誉与赛后导航，并以临时归档验证筛选、收藏草稿、清除范围与读写失败恢复。Fixture_ 数据只用于渲染测试，不写玩家战绩。

设置 `MYRIAD_WORLD_UI_CAPTURE=1 MYRIAD_SETTINGS_MATRIX=1` 运行 smoke，按中英文、4:3、16:9 和 32:9 核对设置搜索跳转、单项撤销、草稿放弃与继续、试听入口、绑定预设和模拟 HUD。日志记录页面初始化及检索调用耗时，不包含等待实际呈现的帧。

赛后矩阵还会在隔离客户端目录的 `myriad/exports` 写入三张合成 PNG，检查最长边 3840、姓名和贡献开关、切换格式与 4:3 英文小窗。不会打开系统文件管理器或发送图片。战斗采样日志 `[combat-sample]` 用首尾时钟差计算合成场景的帧率，保留帧率限制，不能代签满员战斗体验。

设置矩阵另外以中文、低配、减动和限闪检查 854×480、16:10、21:9、1440p 和 2160p，结束时还原相关选项。面板基准的 `[panel-retained]` 按每批 50 次开关记录请求回收后堆占用，仅在测试中使用。

按钮外观复测用 `MYRIAD_PANEL_GALLERY=1 python tools/mcpfabric/dev-session.py smoke`。button-surfaces 两页固定显示常态、悬停、键盘焦点、按下、选中、禁用六种绘制输入。controls 和 controls-hover 另走实际键鼠与重载。中文 1280×960 和英文低配 2560×720 默认 GUI 3。可用世界矩阵比较不同缩放下的大厅、档案、训练台、完整界枢、设置与赛后。

## 角色战斗特效与时钟

使用已启动的合成双端训练环境，每次指定一个新的输出目录名。运行期间保持两端在当前会话内，结束按上文关闭并检查状态。

```sh
python tools/mcpfabric/roster-vfx.py twin-review wheel huzuo yinzhe
python tools/mcpfabric/roster-vfx.py clocks time-yunsheng time-fenjue
python tools/mcpfabric/roster-vfx.py ground-review time-ground
python tools/mcpfabric/roster-vfx.py q-motion pairs
python tools/mcpfabric/roster-vfx.py builds all
```

- `wheel` 通过原生移动、专属键和鼠标增量验证五项指令、无效前往、回中、Esc、右键和短按换身，保留 GUI 缩放 2、3、4 的实机帧。`pairs` 在 20 级重置并学习 1 阶 Q，分别在静止和按住横移键时施放。位移技能会自行改变位置，要结合实际轨迹判断。
- `all` 或指定角色 ID 使用两套技能构筑，逐项记录按键、画面、冷却、表现事件和网格。条件大招、二段或特殊被动需核对触发前提，不能凭采集进程退出码宣布技能通过。详见[全角色复测](../../docs/verification/roster-vfx.md)。
- `time-ground` 单独检查焚天火海落地后的 80 刻场地，记录双端静止、横移、疾跑、转向和不同镜头的网格与画面，另采寒泽、云笙的 R-A 选点与施放。用 `personal`、`radius` 区分选点和正式预警，`alpha` 和 `firstVertexRadius` 记录首面透明度及首顶点水平半径，`anchorOffset` 在世界刻护盾上表示相对锚点的偏移。首顶点半径受贴图外边距影响，不能推断真实伤害半径。
- `time-yunsheng` 和 `time-fenjue` 在同等级同阶的定契索和赤焰战甲上切换限帧、镜头、移动和移速。只有合成测试实例会改变画面选项。每次采样上限 10 秒、4096 行，满额丢样时脚本报错。限帧值与实际帧率分别记录。
- 输出位于 `outputs/vfx533/<目录名>/`。每段的 `samples.json` 以 `columns` 标明行格式。`ms` 来自单调时钟，`started` 来自服务端包，`age` 是进入实际网格构造的插值年龄，`material/u/v` 来自首个面。`rows` 不计网格之后的透明排序、深度测试或屏幕遮挡。适配器只放在合成验收实例中。

### 诸界双端隔离场景

使用 [duo.py](../realmfall/duo.py) 启动带试验源集的本地独立服和两个后台客户端。仅接受新的发行图导入，绑定回环地址。仅测试程序可触发阶段和断线，常规 `up`、`runServer` 与正式包没有该试验。需要已经接受许可的项目测试配置。过程和结果口径见[双端验证记录](../../docs/design/realmfall/verification/trials.md)。

`--control` 检查离线接管、唤醒和交还后的首次机关操作，`--aperture` 验证本人获准的门窗、光束和失视撤销，`--gates` 在 150 毫秒本机往返下检查换线与镜里界，`--dive` 在满潮验证潜水、断线与个人压力，`--shuttle` 检查巡天岛航行，`--chart` 使用同队席位检查四档 GUI 信号，`--skyline` 在同一设备上比较正常和低动效的四档预警。后者只在隔离验收客户端中调用 `myriad.skySamples`。该接口须通过观察及界面控制权限，在收到天都战斗帧后暂时调整试验实例的动效档和静音状态，结束恢复原值。每次最多 45 秒、8,192 个帧间隔，渲染时不读写文件。样本依次为相邻天空提交间隔（纳秒）、公开战斗刻、攻击序号、距命中刻、画质档、低动效标志和客户端报告的帧时（纳秒）。

## 排队和采集收尾

`python tools/mcpfabric/session_capacity.py` 列出占用、下一张票及等待顺序。等待按入队顺序，票据不跨进程转让。取消本任务等待用 `--cancel <票号>`，沿用 CODEX_THREAD_ID 与 MYRIAD_TASK_OWNER。非 Codex 任务预先设置独立 MYRIAD_TASK_OWNER。超时、取消、排队期间版本变化均属未启动，重新提交排队。进程死亡或心跳过期的票跳过，运行中任务仍由原管理器释放。GameTest 的 evidence-latest.json 含已完成数和首个失败的归档日志，用 `run-ci-gametests.py --stale-from <evidence.json> --offline` 按版本补测，完整对照批次内保持独占。

场景、双端和第一人称采集在每轮写 retention.json，登记生成入口、用途、文件大小、引用和回收量。视频经解码检查。报告使用的原始逐帧图片和时间戳始终保留。成功时仅回收采集桥本次生成且与已存档副本逐字节一致的临时帧。失败样本保留，基线或用户指定原始素材设置 `MYRIAD_KEEP_RAW=1`。跨检出的只读统计见[工作树与交付](../../docs/notes/task-worktrees.md)。
