# Fabric 26.3 开发与复现

本目录保存万象（MYRIAD）Fabric 26.3 工程开发的常青手册：本页汇总构建、快检、GameTest 与离线工具入口，新增/修改角色触点见 [character-touchpoints.md](character-touchpoints.md)，双模式合成地图复现见 [arena-fixture.md](arena-fixture.md)，平台渲染与维度陷阱见 [mc26-3-gotchas.md](mc26-3-gotchas.md)。

固定工具链：Minecraft **26.3**、Fabric Loader **0.20.1**、Fabric API **0.166.2+26.3**、Loom **1.18.4**、Gradle Wrapper **9.7.0**、Java **25**（版本以根目录 `gradle.properties` 为准）。官方参考见 [Fabric 26.3 示例](https://github.com/FabricMC/fabric-example-mod/tree/26.3) 与 [Loom 1.18.4 元数据](https://maven.fabricmc.net/net/fabricmc/fabric-loom/1.18.4/fabric-loom-1.18.4.module)。

以下为按改动范围选用的复现入口。GitHub CI 的检查范围见下方「GitHub Build CI 与本地提交前护栏」。

```sh
java -version
bash ./gradlew build
python tools/fabric/verify-fast.py
bash ./gradlew runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:melee_arc
bash ./gradlew runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:first_group
bash ./gradlew runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:shuo_pilot
bash ./gradlew runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:shuo_iaido_rework
bash ./gradlew runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:shuo_eclipse
bash ./gradlew runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:shuo_sequences
bash ./gradlew runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:roster_b
bash ./gradlew runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:yike
bash ./gradlew runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:rivet
bash ./gradlew runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:cendu
python tools/mcpfabric/dev-session.py check
python tools/mcpfabric/dev-session.py smoke
```

朔的 `shuo_pilot` 覆盖协议和实际请求，`shuo_iaido_rework` 覆盖刀痕、预输入和收招时序，`shuo_eclipse` 独立运行双形态、世界特效、擦身、斩弹、斩越、破招和月圆回归。`shuo_sequences` 复核跨形态连招、格挡角度、迟到手势和取消、死亡及换角清理。擦身用合成轨迹，斩弹用登记弹体，破招用模拟玩家的可中断前摇。渲染烟测在隔离训练场保存左右手、副手持物、腰挂、归鞘和月蚀截图。`build/reports/shuo-frame-samples.csv` 按客户端刻记录请求帧率上限、实际报告帧率和帧耗时，不能作为稳定帧率或真人对局结论。

录制朔的五组隔离演示时，在运行渲染烟测的进程设置环境变量 `MYRIAD_SHUO_CAPTURE=1`。完成后用 `python tools/firstperson/shuo/assemble_capture.py` 将 300 张客户端帧与该次选中的技能音效合成为 `build/reports/shuo-showcase.mp4`。合成需要带 drawtext 和 H.264 编码器的 FFmpeg 及支持中文的微软雅黑字体。视频每秒播放 20 幅采样画面，截图过程可能跨过游戏刻。音轨按客户端音效事件重混，不含游戏外声音。六人演示在训练场以两侧观察机位依次复现固定动作，使用脚本分配的敌我预警颜色，不用于判定真实组队、联机时延或团队强度。

`build` 编译主源码和所有保留GameTest源。测试mod仅在 `-PmyriadGameTests` 启用，独立目录 `run-fabric-gametest`，XML报告为 `build/reports/fabric-gametest.xml`。筛选项来自 Fabric 的 `fabric-api.gametest.filter`；默认只运行隔离的`myriad:first_group`。旧专项会修改共同训练/对局状态，逐专项显式filter、在新进程运行，不能并发聚合后宣称等价覆盖。物理客户端`runGameTestClient`启动后运行原管线/模型客观断言，报告`build/reports/fabric-client-checks.json`，不产生视觉通过结论。`arena_switch` 保留历史人工fixture入口并标为manual_only；按用户补充，实际地图及原地图整局由人验收。技术侧使用仓库内 `arena_fixture`、`arena_tower_5v5`、`arena_tower_3v3` 合成专项与独立服务器重启入口验证两模式，不索取或加载原地图。详见[双模式复现说明](arena-fixture.md)。

## 界面客观检查

`python tools/mcpfabric/dev-session.py check` 覆盖界面布局边界、时间轴中断和本机偏好。附加环境变量 `MYRIAD_INTERFACE_CAPTURE=1` 时，会在隔离客户端切到标题、设置、单人、多人、离线图鉴和持械模型页。输出为 `run-fabric-gametest-client/screenshots/interface-*.png` 和日志中的 `[UI-PROBE]`。仅操作合成测试实例。采集还包括标题和设置的多档 GUI 与宽高比、合成战绩页及百次设置开关。多人页可能显示安全提示，实际页名以日志为准。

使用 `MYRIAD_WORLD_UI_CAPTURE=1 python tools/mcpfabric/dev-session.py smoke` 进入合成单人场景，采集暂停、物品栏和提示、容器及快速转移、普通 TAB、聊天、创造、返厅和大厅。该分支替代本轮常规烟测。另行运行不带变量的 `smoke` 核对全部注册维度。

同设备相同缩放下记录 120 次标题页 CPU 提取耗时，独立记录帧缓冲尺寸、逻辑 GUI 尺寸及采样帧率。该局部指标不覆盖 GPU 呈现、整帧增量、战斗 HUD、低帧或内存稳定性，不能替代人工体验。

## 已有资源与隔离运行

Minecraft资源固定复用 `~/.local/share/minecraft/assets`，26.3索引为34，SHA1 `e99f9973047785b5a9d52eaf72020b97545053c9`。Loom使用索引别名`26.3-34`。先运行只读完整性检查；`--prepare-loom`仅在验证通过后补别名/兼容链接，不下载、不删除已有资源。

```sh
python tools/fabric/verify-assets.py
python tools/fabric/audit-resources.py
python tools/fabric/verify-assets.py --prepare-loom
bash ./gradlew runClient
bash ./gradlew runObserver
bash ./gradlew runServer
```

不同入口分别使用 `run-fabric-client`、`run-fabric-observer`、`run-fabric-server`。新测试服务器必须使用独立目录、新世界，回环地址和未占用端口；首次启动按Minecraft要求设置EULA/服务器配置。26.3默认白名单可能阻止测试账号加入，请用服务器console明确添加测试账号。不要打开或覆盖正式存档。交互运行支持 `stop` 正常保存退出，不停止用户自己的游戏。

若校验指出缺项，先检查索引、路径、链接、权限和可恢复副本，再按打印的 hash 仅补缺失对象；未经完整校验不使用 `-x downloadAssets`。

本分支的无手臂发行包位于 `build/libs/`（文件名以 `gradle.properties` 中的 `mod_name` 为准），仅包含主源码与运行资源；独立 GameTest 源码、测试实例、MCP 工具/adapter、配置、凭据及世界不打入主 JAR。部署正式实例受身份迁移保护，不自动覆盖旧版本存档。

图形、模型观感、动作观感、听感、手感、流畅性与平衡判断全部待人验收；日志、GameTest和工具状态只支持客观结果。

## GitHub Build CI 与本地提交前护栏

PR 和推送到 `main` 时，`.github/workflows/build.yml` 并行运行两个任务。同一 PR 有新运行时自动取消旧运行，`main` 上的运行互不取消。

- `build` 使用 JDK 25 执行 `bash ./gradlew build`，保留 Gradle 默认检查和 GameTest 编译，不启动测试服。
- `Quick Checks` 对 PR 合并候选和主线运行全量共面检测，并检查模型、物品、粒子、音效引用、语言键和技能命名参数。未解析的字段会报错，合法的双语字段差异仅列入复核。离线测试覆盖角色索引、测试证据、协议、导航、工作树、交付、堆叠 PR、玩家操作及本机调度。文档失败只告警。
- PR 以 GitHub 合并候选的两个父提交核对目标和头提交，再用 `verify-fast.py --protocol-only --base <目标提交>` 比较目标到候选 HEAD 的 Play 注册与编解码。缺少基准或必要的版本递增时失败。此入口不读取未提交的源码。

本地提交前可通过仓库自带的 `.githooks/pre-commit` 自动执行约 3–4 秒的 `python3 tools/fabric/verify-fast.py`：

```sh
git config core.hooksPath .githooks
```

## 客户端检查与实机预览

`dev-session.py check` 调用 Gradle 的 `runGameTestClient -PmyriadGameTests -PmyriadClientChecksOnly` 执行标题页断言。重建本轮 JSON 后正常退出，Gradle 核验各组结果与断言总数，超时上限为三分钟。手动留在标题页可省略该参数。进入世界的客户端专项和 `runClientRenderSmoke` 使用各自的入口，自动运行时不抓取桌面鼠标。

[实机验收工具](../../tools/mcpfabric/README.md) 提供合成世界单人预览、双端联机和场景采集：

- **最短场景采集示例**：`python tools/mcpfabric/dev-session.py capture-scene chixiao-q`（或 `--file case.json`，按失败项重跑加 `--case <名称>`），产物位于 `outputs/scenes/<运行目录>/`（含 `contact.png`、`duo.mp4`、双端原帧、`report.json` 与 `evidence.json`）。
- **后台停止方式**：隐藏长驻 `up` 在有桌面的 macOS/Windows 上只显示“停止游戏”小窗，点按钮或关窗即回收本轮进程；无桌面或需命令行停止时执行 `python tools/mcpfabric/dev-session.py down`，用 `status --passive` 查询剩余空闲时间与 `ownedPids=[]`。
- **已知限制**：双端采集使用合成训练场与本地回环服，不代签视觉/音效/手感/平衡结论；当前 `audio.track=none`（只记声音提交 `events_only` 或无声 `silent`，不合成实录音轨）；正式/原始地图整局由人工验收。

## 本地整合验证与交付

临时目录由[任务工作树工具](../notes/task-worktrees.md)登记和回收。先将需要的产物与依赖导出到工作树之外，再交付链接。批量 PR 按[堆叠 PR 合入核对](../agents/issue-tracker.md#堆叠-pr-合入核对)检查。用 `python tools/fabric/journeys.py --base origin/main` 选择[玩家操作专项](../verification/journeys.md)，默认只预览。

完整历史下用 `python tools/fabric/test_workflow.py` 跑离线回归。浅克隆用 `python tools/fabric/test_workflow.py DiscoveryTests EvidenceBatchTests ProtocolTests`。另外运行 `python -m unittest discover -s tools/fabric -p "test_retro_*.py"` 和 `python -m unittest discover -s tools/mcpfabric -p "test_capacity.py"`。

```sh
python tools/fabric/prepare-ci-release.py
python tools/fabric/run-ci-gametests.py
# 本地已有缓存时，也可只复核指定入口：
python tools/fabric/run-ci-gametests.py --offline roster_a roster_b arena_fixture
python tools/fabric/run-ci-gametests.py --list --hero sulan
python tools/fabric/run-ci-gametests.py --offline --hero rivet --repeat 2
python tools/fabric/run-ci-gametests.py --group arena --timeout 300
python tools/fabric/evidence.py diff --manifest build/reports/fabric-ci/evidence-latest.json
python tools/fabric/sync_progress.py --issue <编号> --manifest build/reports/fabric-ci/evidence-latest.json
```

`prepare-ci-release.py` 审计单一 Fabric 主 JAR 的版本、加载器身份、ZIP 和发行排除项，将 JAR、同名 `.sha256` 与 `release.json`（源码 SHA、版本、大小和摘要）写入 `build/ci-release/`。

`run-ci-gametests.py` 默认运行核心集合，并在每次运行后将统一版本证据归档到 `build/reports/fabric-ci/runs/<run_id>/evidence.json` 与 `evidence-latest.json`。长耗时/多场地 GameTest 统一复用 `GameTestArena`（自动准备参测区块、按 ≤20 刻续期 60 刻加载票、校验跨场地无重叠、逐跳断言并保留首次失败，组合基准见 `myriad:long_arena_stability`）。`evidence.py diff/rerun` 按自动化、离线材料、实机证据、跳过与人工确认五类比对版本差异并支持仅重跑受影响项；`sync_progress.py` 默认只生成父子票、原生依赖、关联 PR 与待勾选预览，显式 `--publish --target <编号>` 才写远端且带写前冲突检测与写后回读。`--list` 从 `src/gametest/resources/data/myriad/test_instance/` 动态列出可用实例。可合并精确 ID、`--hero` 和按名称前缀分组的 `--group`，同一轮去重。角色集合包括同名专项、名称含角色 ID 的共享测试、历史别名、技能定义组与 `hero_index.py` 中列出的跨角色回归。用 `--list` 预览实际范围。

每项独立 JVM 串行运行，终端输出摘要。日志与 XML 在 `build/reports/fabric-ci/<filter>/`，多轮执行各自放在 `run-<轮次>/`。总表为 `build/reports/fabric-ci/results.json`。成功要求本次 Gradle 正常退出、实际匹配并完成一个指定测试，且 XML 仅含该用例并通过。普通失败保留证据后继续，超时终止本批，任一失败均返回非零状态。默认每项 300 秒。

同一 `run_id` 内按过滤器汇总所有轮次，任一轮失败即要求复测。清单先记录计划测试与轮数，超时未运行的测试标为缺失。后续独立批次可覆盖该过滤器先前的结论，原始归档保留。合并清单时按从旧到新的顺序提供。旧清单沿用已记录的轮次并标注计划轮数未知。人工和跳过项目单列。

`hero_index.py` 为导航、选测和证据过期检查提供同一组关联。它读取技能定义组、别名、共享回归、测试注册和委托的检查类，兼容旧版逗号分隔的角色字段。新增间接注册后运行 `python tools/fabric/test_workflow.py`，核对过滤器能反查到实际断言。未知注册保留待核对状态。AI 生产实现和邀约机制变化使关联的 AI 自动化记录过期，导入地图夹具变化也会触发对应复测。只改说明文档不会单独导致过期。

`verify-fast.py --base <ref>` 的协议检查比对基线和工作区的 Play 注册与编码，报告 `changed_codecs` 中列出方向、消息和文件。仅调整接收逻辑无需升版。静态快检识别现有 Java 注册写法，涉及字段含义、单位或读写顺序时仍需双端回归。

这些服务端自动化不替代真实独立服务器/双客户端联验，也不运行正式/原始地图，不给任何视觉或主观项目签通过。

## 本地发行核对

需要发行审计时，可在构建成功后运行 `python tools/fabric/prepare-ci-release.py`，仅在本机 `build/ci-release/` 生成生产 JAR、同名 SHA256 与 `release.json`，不上传或发布。该脚本名称保留既有兼容入口；CI 不执行发行审计。资源引用、语言占位符与全部音频解码审计使用 `python tools/fabric/audit-resources.py`（需要已有 ffmpeg）。


## 可选离线开发工具

这些工具供模型、动作或地图配置修改时按需使用，不加入普通 `build` 或 CI，也不代表客户端视觉验收：

```sh
# 从本次 Fabric/Loom 运行类路径验证 Minecraft 版本、纹理和 hook 字节码
bash ./gradlew -I tools/firstperson/preview.gradle runPreviewTool
# 当前生产模型与变换的 CPU 预览，输出到 build/previews/ShuoHeldPreview/
bash ./gradlew -I tools/firstperson/preview.gradle runPreviewTool -PpreviewTool=ShuoHeldPreview
# 只读仓库合成配置，校验模式、单路兵线、防御塔解锁与数据包编解码
bash ./gradlew -I tools/arena-check/verify-arena.gradle verifyArenaModes
```

`compilePreviewTools` 同时编译 `tools/firstperson/` 与 `tools/model-check/` 的 Java 工具，使用当前主源码及 Fabric 依赖；原版模型解析走公开 `CuboidModel.fromStream`，不依赖旧平台放宽访问的内部字段。不同工具需要专用输入时，通过 `-PpreviewArgs='["参数一","参数二"]'` 传入 JSON 参数列表；例如模型来源比对需提供素材目录，`ShuoBrightnessCompare` 需提供对应的历史基线 JAR。未传专用参数的普通预览默认接收当前仓库与自己的输出目录。铆钉工具保留原有显式客户端 JAR 参数，省略时使用当前 Fabric 类路径。

地图工具默认只使用 `src/gametest/resources/arena-fixture/`，不读世界地形、不启动服务器。旧地图的专用地形解码比较保留为显式 `-ParenaCheckWorld=<目录> -ParenaCheckTerrain` 输入；该分支只适用于原有固定布局，不作为通用地图验证，原图及其副本仍按人工移交处理，本轮不运行。

`tools/model-check/verify_shuo_package.py`、`verify_shuo_no_elbow.py`、`verify_shuo_upright.py` 和 `verify_shuo_left_scabbard.py` 保留 2026-11-11 各次特定修改的历史差异断言，全部要求显式传入 `--baseline <旧包> --candidate <对应新包> --output <报告目录>`；首个脚本另需 Pillow。这些历史对比不接受当前 Fabric 包作为自动默认值。当前发行核对使用上面的 `prepare-ci-release.py`、资源审计和按需客户端客观检查，不以历史包差异代替。
