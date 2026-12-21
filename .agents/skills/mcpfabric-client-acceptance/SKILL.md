---
name: mcpfabric-client-acceptance
description: 在万象 Fabric 项目中启动隔离测试游戏（单人模型/兵线预览或双端联机对局）、操作真实 Minecraft 客户端、验证原生输入、权威状态和联机同步，或采集截图、音频触发与性能材料供人验收时使用。
---

# 万象 Fabric 客户端客观验证与人工移交

先读根目录 `AGENTS.md`、`docs/agents/domain.md` 及 `tools/mcpfabric/README.md`。以当前 `gradle.properties`、启动配置和实际连接状态确认版本；目标为 Fabric / Minecraft 26.3。

## 准备与连接

后台启动统一使用 `tools/mcpfabric/dev-session.py`（参数见 `--help`），默认隐藏窗口。标题页断言用 `check`，渲染烟测用 `smoke`，双端场景最短入口为 `capture-scene chixiao-q` 或 `capture-scene --file case.json`，结果与统一版本证据 `evidence.json` 归档在 `outputs/scenes/<运行目录>/`，失败时加 `--case <名称>` 单独重跑；版本差异比对与局部重跑见 `tools/fabric/evidence.py`。静态持握和大厅分别用 `capture-firstperson`、`capture-lobby`。隐藏长驻会话的独立小窗可一键停止，关闭小窗也会停止游戏；无桌面或重试时执行 `dev-session.py down`，观察空闲倒计时与 `ownedPids` 用 `status --passive`。持续会话用以下两种模式，结束时用 `down`，再核对 `status` 中 `ownedPids` 为空。

1. **单人展示 / 模型・特效・兵线・补给预览（1 个 JVM，最快）**：
   ```sh
   python tools/mcpfabric/dev-session.py up --mode single --arena 3v3 --preview lane
   python tools/mcpfabric/dev-session.py up --mode single --arena 5v5 --fresh --preview lane:tower --restart
   python tools/mcpfabric/dev-session.py up --mode single --preview supplies --restart
   ```
   自动复用或初始化合成单人世界、核验共享资源、编译适配、禁用失焦暂停与新手教程，并运行对应的 `/myriad preview <lane|mobs|supplies>` 场景（`lane:tower` 在中路各阶塔与水晶前放静止耐打标靶演示塔攻；`supplies` 进入训练场并给齐 5 种可直接使用的补给；切 `--arena` 时加 `--fresh` 清旧存档残留；迭代看效果直接走 `up --restart` 复用内置编译，交付或 PR 前再跑完整 `./gradlew build`）。不要为了看模型、动画或单人效果去拉起 3 个 JVM。
2. **真实联机 / 完整对局验收（独立服 + `pilot` + `observer`）**：
   ```sh
   python tools/mcpfabric/dev-session.py up --mode duo --arena 3v3
   python tools/mcpfabric/dev-session.py start-match --wave 3
   ```
   自动准备合成服与回环 RCON、为双端写入一致的未隐藏 `servers.dat` 与非暂停 `options.txt`、轮询三端就绪并按各自独立的 `worldId` 进服；`start-match` 在 `3v3` 下走完 H 大厅面板排队→1v1 提议→`PLAYING`→指定波次。

- 自动验收默认隔离旧模组、保留桌面鼠标、隐藏按键教学和未绑定提示。测试按键提示时用 `up --restart --show-hints`，用户要看窗口时加 `--visible`，手动控制视角时加 `--grab-mouse`。用 `status` 查看实际版本、暂停、焦点、教程和鼠标相对模式。仅本轮合成测试世界可自动继续实验性提示。
- 常用后续命令：`dev-session.py status`、`dev-session.py cmd "<server cmd>"`、`dev-session.py shot --out <png>`、`dev-session.py down`。
- 需手工单启客户端时用 `bash tools/mcpfabric/launch-client.sh pilot|observer <mcpfabric-0.10.0+26.3.jar>`；第三方测试模组来源与 SHA512 在 `tools/mcpfabric/installation.json`。共享资源 `~/.local/share/minecraft/assets` 先校验完整后才跳过下载，保留共享库不清空。
- 仅操作新建、可复现的合成测试世界/fixture。正式/原始地图及其备份实图副本、原图 3v3/5v5 整局全部由人操作验收；提供操作清单和可选证据，不索取、读取、导入、运行或代验原图。当前 fixture 和人工步骤见 `docs/fabric/arena-fixture.md`。

## 原生输入与权威结果

1. 先以 `get_status` / `myriad_state` 确认实例、版本、世界与 `aiPaused=false`（暂停时停止输入），再读回界面、窗口/GUI 尺寸、玩家位置、角色、已学技能和冷却。场景准备与正式输入分别记录。
2. `myriad_input({kind:"key",key:"key.myriad.skill_e"})` 经真实 `KeyboardHandler.keyPress`；`holdTicks` 为 1–20，临时借用空闲 SDL 键后自动恢复。`kind:"mouse"` 的 0/1/2 为左/右/中键；GUI 同时传缩放后的 `x`、`y`。原始键可用 `key.keyboard.escape`，视角映射为 `key.togglePerspective`。以当前适配能力列表为准，不把不存在的方法当作已执行。
3. 自绘界面没有控件树时，依据实际布局和当前尺寸确定坐标；单击/双击、按钮、滚动、重绑、确认/取消、二段和充能分别验证。输入回调计数只能证明处理函数被调用；再次读回服务端认可的学习、点数、法力、CD、位置、命中与阶段。
4. 真实联机使用独立服务器及至少两个真实客户端，记录版本/协议一致性、生产请求、双端状态、新观察者、合法目标过滤、重连、死亡复活、跨维度、新局及关闭清理。多人客户端不可用 `command.run`（会返回 `no_server`），服务端命令走 `dev-session.py cmd`。
5. 操作结束调用 `myriad_release_inputs`（或 `dev-session.py down`）并确认 `heldInputs=0`。只正常停止本轮明确创建的实例，不关闭用户自己的游戏。

单次底层 RPC / MCP 入口：

```sh
node tools/mcpfabric/check-connection.mjs
node tools/mcpfabric/call-tool.mjs myriad_state
python tools/mcpfabric/call-rpc.py myriad.state --run-dir run-fabric-observer
python tools/mcpfabric/call-rpc.py myriad.presentation --record /path/evidence.jsonl
```

`myriad.presentation` 是只读生产表现/声音提交观测，实际事件接收与 SoundManager 返回值不表示听感通过。适配只编入独立测试 JAR，发行主 JAR 排除它和 MCPFabric；`unknown_method` 时检查实际加载和版本，不绕过服务端规则。

## 材料与结论

截图/连拍只用于向人提供可比较材料。按明确要求采集 `dev-session.py shot`、`myriad_capture` 或输入的 `captureFrames`；短暂效果记录多帧及 `clientTick`，保存原始文件供人查看。截图、离线渲染、自动比较和模型评分均不能签发视觉通过。全部 GUI/HUD、模型、持握、第一/第三人称动作、相机、VFX、遮挡/可读性、音效听感、手感、流畅性和平衡由人确认；没有人的结论就写“人工待验/差异待确认”。

按本次授权场景验证核心链路；性能及边缘态仅在任务要求时展开。区分“客观通过”“客观失败/受阻”“人工待验”“人工已确认”“差异待确认”，保留失败及重跑，技术交付与父规格整体验收分别声明。

来源：上游 [MCPFabric](https://github.com/denfry/mcpfabric)；本技能和测试适配由万象项目维护，上游自主任务/记忆运行时未启用。
