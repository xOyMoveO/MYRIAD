# 万象大厅（#143 / #149）实机多机位截图采集与人工验收移交

- **对应任务**：`xOyMoveO/MYRIAD#149`（父规格 `#143`）
- **基线与分支**：基于 `feat/myriad-lobby`（`4b120667`），本轮交付位于 `feat/lobby-149`
- **客户端与桥接**：Minecraft `26.3` / Fabric Loader `0.20.1` / Fabric API `0.166.2+26.3` / Java `25` / MCPFabric `0.10.0+26.3`（`enableWorldWrite=false`）
- **实机采集入口**：

```sh
python tools/mcpfabric/capture-lobby.py --bridge-jar /path/to/mcpfabric-0.10.0+26.3.jar
```

> **验收边界声明**：本文档中的所有自动化回归、实机状态读回与原始截图仅构成**客观证据**，用于协助人工审阅；**截图、数据读回或日志均不代签主观视觉、比例、光影、构图、手感或听感通过**。所有视觉与交互体验项仍标记为**人工待验**，须由人实际审阅与体验后签发。

---

## 1. 实机发现并已修复的阻塞缺陷（#148 渲染通道时序）

首次通过真实 Fabric 26.3 客户端进入 `myriad:lobby` 时，客户端在首帧渲染抛出崩溃：

- **现象**：`net.minecraft.ReportedException: Uploading texture` → `Caused by: java.lang.IllegalStateException: Close the existing render pass before performing additional commands`（`FrontendCommandEncoder.writeToTexture`）。
- **根因**：[`LobbyNebulaSky.java`](../../src/main/java/com/myriad/client/LobbyNebulaSky.java) 在 `SkyRenderer.renderEndSky` 已开启的 `RenderPass` 内部首次调用 `TextureManager.getTexture(NEBULA_DOME_TEXTURE)`，触发纹理向 GPU 写入，违反 RenderPearl 不允许在活跃 `RenderPass` 内执行纹理上传命令的约束。
- **修复**：新增 `LobbyNebulaSky.preload()` 预加载顶点缓冲、顺序索引缓冲与 `lobby_nebula_dome.png` 纹理，并在 [`LobbySkyRendererMixin.java`](../../src/main/java/com/myriad/mixin/LobbySkyRendererMixin.java) 的 `<init>` 与 `extractRenderState`（`RenderPass` 开启前）调用预加载。修复后重新完成全部实机采集、客户端检查与服务端回归。

---

## 2. 客观通过项（Objective Pass）

### 2.1 真实 Fabric 26.3 客户端交互与状态证据（`enableWorldWrite=false`）

以下各项均由 [`capture-lobby.py`](../../tools/mcpfabric/capture-lobby.py) 在独立单人世界 `lobby-acceptance`（`1280×720`、`renderDistance=10`、`lang=zh_cn`）中通过真实按键/鼠标输入与 `myriad.state` 读回验证，完整结构化证据见采集输出目录中的 `manifest.json`（已采集轮次：`outputs/lobby-acceptance/20261201-191150/`）：

| 检查项 | 操作路径（真实客户端） | 实测客观状态读回 | 结论 |
|---|---|---|---|
| 大厅 HUD 隐藏策略 | 冒险模式进入 `myriad:lobby` 出生点 | `dimension="myriad:lobby"`、`combatHudHidden=true`、`vanillaStatusSuppressed=true`、`combatHudActive=false` | **客观通过** |
| 万象枢右键 & 队列提示条 | 对准 `(0.5, 65.0, 0.5)` `minecraft:interaction` 右键；在 `LobbyScreen` 点击「加入对局」并关闭面板 | 打开 `LobbyScreen`；入队后 `position=1`、`count=1/10`；关闭面板后 `lobbyNotice="排队中 · 5v5 · 三路阵营峡谷 (1/10) · 按 H 打开大厅"`，`combatHudHidden=true`、`vanillaStatusSuppressed=true` | **客观通过** |
| 减少动效开关前后状态 | 先采样正常动效 0.8s 累积角，再打开 `LobbyScreen` 点击「界面动效」并关闭面板，再采样 0.8s | 开启前：`reducedMotion=false`、`astrolabeSpinRadPerTick=0.0085`、`nebulaDriftRadPerTick=0.00038`、`particleDensityScale=1.0`，观测变化 `Δyaw=0.14450 rad`、`Δdrift=0.00646 rad`；开启后：`reducedMotion=true`、两项角速度均为 `0.0`、`particleDensityScale=0.15`，观测变化均冻结为 `0.0` | **客观通过** |
| 东南角色图鉴入口 | 站立 `(19.0, 65.0, 19.0)` 对准 `(21.5, 65.0, 21.5)` `minecraft:interaction` 右键 | 准心命中 `minecraft:interaction`，客户端打开浏览模式 `CharacterSelectScreen` | **客观通过** |
| 西南训练场入口直达 | 站立 `(-18.2, 65.0, 19.2)`（2.0 格地面光环外）对准 `(-20.5, 65.0, 21.5)` `minecraft:interaction` 右键；随后 `/myriad train leave` | 准心命中 `minecraft:interaction`，传送进入 `myriad:training_ground`（`training=true`、`combatHudHidden=false`）；离场后返回 `myriad:lobby` | **客观通过** |

### 2.2 全量客观构建与自动化回归

以下检查均在修复 `LobbyNebulaSky` 后的当前分支工作树执行并通过：

| 检查项目 | 执行命令 | 实测输出与断言数 | 结论 |
|---|---|---|---|
| 离线完整构建 | `bash ./gradlew --offline build` | `BUILD SUCCESSFUL`（主 JAR、源码包、平衡快照导出与 `compileGametestJava` 全过） | **客观通过** |
| 资源与音频完整性审计 | `python tools/fabric/audit-resources.py --output build/reports/resource-audit.json` | `passed: true`，`errors: []`（164 模型、46 物品定义、6 粒子、105 音效事件、133/133 音频解码通过） | **客观通过** |
| 独立服务器大厅专项 | `bash ./gradlew --offline runArenaFixtureServer -PmyriadGameTests -ParenaFixtureStage=lobby -ParenaFixtureMode=3v3` | `ARENA_FIXTURE_PASS: stage=lobby assertions=126`（覆盖世界/保护/交互/结构断言） | **客观通过** |
| 独立服务器训练场专项 | `bash ./gradlew --offline runArenaFixtureServer -PmyriadGameTests -ParenaFixtureStage=training -ParenaFixtureMode=3v3` | `ARENA_FIXTURE_PASS: stage=training assertions=80`（覆盖训练场与大厅联动检查） | **客观通过** |
| 物理客户端客观检查 | `bash ./gradlew --offline runGameTestClient -PmyriadGameTests` | `[MYRIAD-CLIENT-CHECKS] PASS: 2754 assertions`（其中 `lobby_visuals` 27 项全部通过，见 `build/reports/fabric-client-checks.json`） | **客观通过** |
| 竞技场核心夹具 GameTest | `python tools/fabric/run-ci-gametests.py --offline arena_fixture` | `ARENA_FIXTURE_PASS: stage=gametest assertions=511`（1/1 通过） | **客观通过** |
| 提前重开专项 GameTest | `bash ./gradlew --offline runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:early_remake` | `ARENA_FIXTURE_PASS: stage=early-remake assertions=191`（1/1 通过） | **客观通过** |

---

## 3. 实机多机位原始截图清单（1280×720，FOV 70°）

所有图片均为游戏原帧直出 PNG（未裁切、未修图），对应坐标与状态均记录于同目录 `manifest.json`：

| 序号 | 文件名 | 模式 | 机位坐标 `(x, y, z)` | 朝向 `(yaw, pitch)` | 拍摄内容 |
|---|---|---|---|---|---|
| 01 | `01_spawn_panoramic_vista.png` | Adventure | `(0.5, 65.0, 13.5)` | `(-180.0°, -5.0°)` | 出生点正北第一眼全景（中央万象枢与远景裂隙） |
| 02 | `02_high_altitude_overview.png` | Spectator | `(-16.0, 95.0, 52.0)` | `(-162.18°, 27.02°)` | 高空斜向全景（主浮岛、四角水池、四向断桥与三道裂隙） |
| 03 | `03_astrolabe_closeup.png` | Spectator | `(4.8, 68.5, 5.6)` | `(139.86°, -5.99°)` | 中央「万象枢」星盘晶体模型与全息队列信息牌特写 |
| 04 | `04_rift_xianxia_west.png` | Spectator | `(-9.0, 69.0, 0.5)` | `(90.0°, -5.12°)` | 西侧仙侠裂隙视角（金辉云巅、翠峰与飞檐楼阁） |
| 05 | `05_rift_steampunk_ne.png` | Spectator | `(10.5, 70.0, -10.5)` | `(-133.67°, -5.63°)` | 东北侧蒸汽朋克裂隙视角（巨型铜齿轮与工业栈桥） |
| 06 | `06_rift_scifi_east.png` | Spectator | `(9.0, 69.0, 0.5)` | `(-90.0°, -6.61°)` | 东侧紫白霓虹科幻裂隙视角（未来尖塔与全息能量环） |
| 07 | `07_south_banner_underside.png` | Spectator | `(0.5, 50.0, 34.0)` | `(-180.0°, -17.10°)` | 浮岛底部倒锥岩体与南向垂挂旗帜视角 |
| 08 | `08_astrolabe_lobby_screen.png` | Adventure | `(0.5, 65.0, 3.0)` | `(-180.0°, 2.75°)` | 右键万象枢打开 2D 大厅面板（`LobbyScreen`） |
| 09 | `09_lobby_queue_hud_banner.png` | Adventure | `(0.5, 65.0, 3.0)` | `(-180.0°, 2.75°)` | 大厅队列中实机 HUD（顶部队列提示条可见，战斗与原版状态栏隐藏） |
| 10 | `10_reduced_motion_before.png` | Spectator | `(4.8, 68.5, 5.6)` | `(139.86°, -5.99°)` | 关闭「减少动效」对比图（正常星盘星云旋转与全量粒子） |
| 11 | `11_reduced_motion_after.png` | Spectator | `(4.8, 68.5, 5.6)` | `(139.86°, -5.99°)` | 开启「减少动效」对比图（动画冻结、粒子密度降至 15%） |
| 12 | `12_compendium_browse_screen.png` | Adventure | `(19.0, 65.0, 19.0)` | `(-45.0°, 1.94°)` | 右键东南角色图鉴入口打开浏览模式（`CharacterSelectScreen`） |
| 13 | `13_training_ground_arrival.png` | Adventure | `(0.5, 65.0, 0.5)` | `(0.0°, 0.0°)` | 经西南训练场入口直达 `myriad:training_ground` 实机画面 |

---

## 4. 人工待验项（Pending Manual Sign-off）

请验收人审阅上述 13 张原始截图并进入实机体验后，逐项勾选确认：

- [ ] **整体构图与概念还原**（出生点第一眼视线引导、主岛体量、四角浅水池、四向断桥及浮空碎石分布）
- [ ] **三大万象裂隙视觉与远近关系**（西仙侠云巅、东北蒸汽齿轮与栈桥、东紫白科幻尖塔的材质、发光与纵深感）
- [ ] **中央「万象枢」星盘模型观感**（星晶几何切面、双斜交铜环比例、纹理细节、全息字牌可读性与居中关系）
- [ ] **深空星云穹顶与粒子氛围**（星云色阶过渡、星点密度，以及开启「减少动效」后的静帧舒适度）
- [ ] **大厅流转与边界手感**（实际走入训练场光环/右键各锚点、悬崖虚空瞬回、队列提示条与面板切换响应）
- [ ] **音效听感**（万象枢/图鉴晶石清脆提示音、训练场传送与虚空瞬回提示音在实机中的音量与听感；本轮仅确保音频解码通过，未做听感签发）

**人工验收结论**：
- [ ] 人工已确认（可推进 `#143` 整体验收）
- [ ] 差异待确认 / 需调整（请附具体截图编号与修改意见）
