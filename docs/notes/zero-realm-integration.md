# 万象接入次元之界：维度契约、存档兼容与交付验收

本规范为 `6_myriad.jar`（Fabric ID: `six_myriad`，Minecraft Java 26.3 / Fabric）在次元之界（Zero Realm）环境下与现有正式存档长期兼容的单一事实来源。后续源码构建、维度改动与交付均以本文为准；旧版将地图放进 `minecraft` 命名空间的方案已废止。

## 1. 维度、元数据与注册资源契约

| 项目 | 值 | 约束说明 |
|---|---|---|
| Fabric Mod ID / Name | `six_myriad` / `6_myriad` | 保持不变，交付包为 `build/libs/6_myriad.jar` |
| 内部资产与注册命名空间 | `myriad` | 物品、方块、实体、结构模板、网络通道、属性、音效、语言、玩家附件保持不变 |
| 地图游戏编号 | `6` | 主大厅通过 `realm.GameCore` 管理存档的 `zero_realm:game_core`，空闲值为 `0` |
| 万象主准备区维度 | `myriad:lobby` | 注册资源 `data/myriad/dimension/lobby.json`；`type` 保留 `myriad:lobby`（`data/myriad/dimension_type/lobby.json`）；存档目录 `dimensions/myriad/lobby/` |
| 3v3 对战地图维度 | `myriad:arena_3v3` | 注册资源 `data/myriad/dimension/arena_3v3.json`；`type` 保留 `minecraft:overworld`；存档目录 `dimensions/myriad/arena_3v3/` |
| 训练场维度 | `myriad:training_ground` | 注册资源 `data/myriad/dimension/training_ground.json`；`type` 保留 `minecraft:overworld`；存档目录 `dimensions/myriad/training_ground/` |

- 维度类型与维度本身分属不同注册表：保留 `src/main/resources/data/myriad/dimension_type/lobby.json`，三张地图均使用 `src/main/resources/data/myriad/dimension/` 下的静态 JSON。
- 严禁在 `src/main/resources/` 或交付 JAR 中残存 `data/minecraft/dimension/{myriad,arena_3v3,training_ground}.json` 或 `data/six_myriad/dimension/{arena_3v3,training_ground}.json`（由 `tools/fabric/check_namespace.py --jar` 强制校验）。

## 2. Java 源码不变量与旧配置兼容

- **维度常量**（分别位于 `com.myriad.game.lobby.LobbyMap`、`com.myriad.game.arena.MatchArena`、`com.myriad.game.training.TrainingGroundMap`）：
  - `LobbyMap.ID = Identifier.fromNamespaceAndPath("myriad", "lobby")`
  - `MatchArena.ARENA_3V3_ID = Identifier.fromNamespaceAndPath("myriad", "arena_3v3")`
  - `TrainingGroundMap.ID = Identifier.fromNamespaceAndPath("myriad", "training_ground")`
- **大厅 `SavedData` 键必须独立保留为 `minecraft:myriad`**：
  - `LobbyMap.DATA_ID = Identifier.withDefaultNamespace("myriad")`，并传入 `LobbyMap.DATA_TYPE`。
  - 这样在 `dimensions/myriad/lobby/` 中仍通过 `data/minecraft/myriad.dat` 读写大厅结构版本，而不会触碰同目录下可能共存的 `data/myriad/lobby.dat`。**两份文件必须各自保留，禁止合并或互相覆盖。**
  - 禁止全局替换 `minecraft:myriad`，禁止改动 `STRUCTURE_ID`、结构模板、网络通道或物品注册名。
- **旧维度配置与玩家快照兼容**：
  - `MatchArena.canonicalDimensionId(...)` 精确映射以下历史维度 ID，其他维度原样透传：
    - `minecraft:myriad` → `myriad:lobby`
    - `six_myriad:arena_3v3` / `minecraft:arena_3v3` → `myriad:arena_3v3`
    - `six_myriad:training_ground` / `minecraft:training_ground` → `myriad:training_ground`
  - `MatchArena.initialize` 读取 `myriad_arena_selection.json` 的 `dimension` 字段时按上表转换并写回新值；`VanillaSession.isSpecialDimension` 与 `TrainingGround.restore` 同步兼容历史维度 ID。
  - 修改维度、地图选择、进出场、重连、复活、队伍、区块加载、客户端维度判断或大厅联动时，需核对全部旧 ID、拆分命名空间/路径写法及 `withDefaultNamespace("myriad")` 仅用于大厅 `SavedData` 键。

`RealmSession.onlineParticipants` 统一限定开关玩法、属性同步和管理员观战的在线对象。托管会话仅包含接入成员，普通服沿用全服名单。控制台发起六 AI 对局时仅让符合条件的成员观战，玩家发起时仅处理本人。命令可在六 AI 选角期进入，大厅观战仍要求已开战。两者由 `MatchSpectators` 保存游戏模式、处理传送失败并在离开时恢复。

## 3. 注册入口（`fabric.mod.json`）

- `zero_realm:connect/myriad` → `com.myriad.integration.RealmConnector` (`Consumer<ServerPlayer>`)
- `zero_realm:server_game_active` → `com.myriad.integration.RealmParticipation` (`Predicate<ServerPlayer>`)
- `zero_realm:client_game_active` → `com.myriad.client.integration.RealmClientParticipation` (`BooleanSupplier`，仅客户端)
- `zero_realm:server_game_reconnect` → `com.myriad.integration.RealmReconnect` (`Predicate<ServerPlayer>`)

### 会话与界面

- 房主或管理员选择万象后，主大厅先为发起者调用接入入口。成功后，主大厅为其他符合条件的在线大厅玩家逐人调用同一入口。万象为每名成功进入的玩家登记 UUID，分别保存背包、同步大厅面板和 HUD。重复调用只恢复该成员的去向，避免覆盖原始快照。其他游戏的玩家保持原状。
- `RealmGameCore` 在安装 `zero_realm` 时解析主大厅的 `mode(server)` 和 `setMode(server, mode)`。Java 核心模式无需实体、强加载核心区块、计分板或返回函数。其他游戏占用时拒绝接入，最后一人正常离开时只释放编号 6。选人或对局期间掉线保留重连资格。旧地图缺少 Java 核心时沿用原有实体、`you_xi` 和 `launch_hall` 校验。
- 主大厅在万象的三个维度把管理员 `/reset` 转发给 `/myriad reset`。万象沿用该命令的权限检查和全量重置流程，同步成员的重置代次和界面，保留会话、背包快照和游戏编号。个人退出、管理员关闭及离线恢复共用返厅流程。
- 联动客户端在收到本人参与状态且位于万象维度后显示「万象设置」。位置牌使用主大厅的万象入口图标。阵营、目标和队友卡在位置牌下方排列，窄窗口中的长提示和战绩面板按需避让。主大厅已提供位置牌适配时由它负责绘制。未安装主大厅时保留万象原有设置入口和布局。

## 4. 两类存档兼容与迁移规范

安装[云铸峡托管候选](../../maps/cloudforge/README.md)时，云铸峡与星穹斗场使用 `myriad:arena_3v3`。只向新建、独立的战区目录安装。已有樱隙前线与云铸峡的坐标重叠。

安装[星穹斗场与樱隙前线双地图包](../../maps/duel-arena/README.md)时，两图共用 `myriad:arena_3v3`。星穹斗场以世界根目录的 `myriad_arenas/duel/arena.json` 和对应维度中的地形为准。缺维度或场地时，竞技场入口显示不可用。不会回退到主大厅所在的主世界建图。

- **已迁移的次元之界正式存档**：直接对接 `dimensions/myriad/lobby/`、`dimensions/myriad/arena_3v3/`、`dimensions/myriad/training_ground/`。不要重新搬迁，也不要用空白地图或 `world_overlay` 覆盖已有地图；如提供安装脚本，默认保留用户存档。
- **仍持有旧目录结构的历史存档**：先关闭游戏和服务端，在存档外完整备份，先在副本上操作：
  1. 将 `dimensions/minecraft/myriad/`、`dimensions/six_myriad/arena_3v3/`（或 `dimensions/minecraft/arena_3v3/`）、`dimensions/six_myriad/training_ground/`（或 `dimensions/minecraft/training_ground/`）分别完整复制到 `dimensions/myriad/lobby/`、`dimensions/myriad/arena_3v3/`、`dimensions/myriad/training_ground/`，保留 `region/`、`entities/`、`poi/`、`data/` 及其他文件；目标已有数据时先比较并报告冲突，禁止直接覆盖。
  2. 大厅目录 `dimensions/myriad/lobby/` 中若同时存在 `data/minecraft/myriad.dat` 与 `data/myriad/lobby.dat`，两份均原样保留。
  3. 导入 3v3 战区配置时，将 `myriad_arenas/3v3/`（含 `myriad_lane_layout.json`、`myriad_brush_zones.json`、`myriad_monster_spawns.json`、`myriad_vein_spawns.json`、`myriad_minimap.json`、`myriad_match_tempo.json`）及 `myriad_arena_selection.json`（`{"mode":"3v3"}`）放入目标存档根目录，**不要**覆盖 `dimensions/minecraft/overworld/`（保留次元主大厅与 `game_core`）。
  4. 使用适配 MC 26.3 的 NBT 与区域文件工具检查玩家位置（`Dimension`）、重生点（`respawn`）、地图、实体、方块实体、命令及持久化配置，仅精确转换维度引用，禁止对压缩文件做文本替换。若交付包含地图模板、安装脚本或 `world_overlay`，同步更新目录映射。
- **退出万象的三路入口**：
  - 命令：`/myriad exit`（本局参赛者在选角与准备、战斗、五秒结局期间均须等待结算或重开，返厅后可退出）。
  - 2D 大厅面板：`返回次元大厅` 按钮（仅次元之界会话显示）。
  - 3D 准备区：`myriad:lobby` 出生点后方 `(0.5, 65.0, 16.5)` 的全息交互锚点（仅次元之界会话显示）。
  - 所有退出路径均先恢复进入前背包与状态，再将玩家传回 `minecraft:overworld (80.5, 65.0, 31.5)`（朝向 `180°`）并重设个人重生点。

## 5. 验收与交付清单

1. **干净构建与 JAR 校验**：执行干净构建（`./gradlew clean build`），运行 `python tools/fabric/check_namespace.py --jar build/libs/6_myriad.jar`，确认 3 个新维度 JSON 均存在、旧维度 JSON 均不存在且 Fabric ID 保持 `six_myriad`。同一实例不要同时加载两个万象 JAR。
2. **维度注册指令核验**：在存档副本或集成测试中执行以下指令确认三个新维度均已注册（注：MC 26.3 中 `/time query` 使用 `gametime` 或时间线 ID，不再支持旧版 `daytime` 子命令）：
   ```mcfunction
   execute in myriad:lobby run time query gametime
   execute in myriad:arena_3v3 run time query gametime
   execute in myriad:training_ground run time query gametime
   ```
3. **端到端流程核验**：从主大厅进入万象准备区，再进入训练场与 3v3，检查建筑、实体、出生点、返回、重连与重启后数据；确认大厅不重复初始化，`data/minecraft/myriad.dat` 与 `data/myriad/lobby.dat` 各自可读且未重新生成任何旧维度目录。
4. **交付物**：提交 `build/libs/6_myriad.jar`、变更文件清单、SHA-256、测试结果并注明未验证项；验收通过后直接替换本地临时版，不再运行旧版补丁工具。
