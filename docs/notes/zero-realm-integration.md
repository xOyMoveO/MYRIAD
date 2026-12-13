# 万象接入次元之界部署与迁移指南

本指南说明 `6_myriad.jar`（Fabric ID: `six_myriad`）在次元之界（Zero Realm）环境下的维度分布、入口契约、3v3 地图导入与旧存档迁移步骤。

## 1. 维度与元数据对照

| 项目 | 值 |
|---|---|
| Fabric Mod ID / Name | `six_myriad` / `6_myriad` |
| 交付 JAR | `6_myriad.jar` |
| 内部资产与注册命名空间 | `myriad`（物品、方块、实体、属性、音效、语言、玩家附件保持不变） |
| 地图游戏编号 (`you_xi`) | `6`（位于主世界 `(80.5, 68.5, 16.5)` 带 `game_core` 标签实体的 `you_xi` 计分板） |
| 万象主准备区维度 | `minecraft:myriad`（`dimensions/minecraft/myriad/`，内置 3D 准备区结构自动生成） |
| 训练场维度 | `minecraft:training_ground`（`dimensions/minecraft/training_ground/`，内置训练场结构自动生成） |
| 3v3 对战地图维度 | `minecraft:arena_3v3`（`dimensions/minecraft/arena_3v3/`，由外部存档地图导入） |

## 2. 注册入口（`fabric.mod.json`）

- `zero_realm:connect/myriad` -> `com.myriad.integration.RealmConnector` (`Consumer<ServerPlayer>`)
- `zero_realm:server_game_active` -> `com.myriad.integration.RealmParticipation` (`Predicate<ServerPlayer>`)
- `zero_realm:client_game_active` -> `com.myriad.client.integration.RealmClientParticipation` (`BooleanSupplier`，仅客户端)
- `zero_realm:server_game_reconnect` -> `com.myriad.integration.RealmReconnect` (`Predicate<ServerPlayer>`)

## 3. 3v3 地图与旧训练场存档导入步骤

停服并在源码侧备份旧存档后，对目标次元之界存档执行以下迁移（以本机源存档 `樱隙前线-三成平地版-3v3适配` 为例）：

1. **导入 3v3 战区区块与实体**：
   - 将源存档 `dimensions/minecraft/overworld/` 下的 `region/`、`entities/`、`poi/`、`data/`（或 `樱隙前线-三成平地版-3v3适配` 主世界区块）复制到目标存档 `dimensions/minecraft/arena_3v3/`。
   - **不要**覆盖目标存档的 `dimensions/minecraft/overworld/`（保留次元主大厅与 `game_core`）。
2. **导入 3v3 战区配置文件**：
   - 将源存档 `myriad_arenas/3v3/` 完整复制到目标存档根目录 `myriad_arenas/3v3/`（含 `myriad_lane_layout.json`、`myriad_brush_zones.json`、`myriad_monster_spawns.json`、`myriad_vein_spawns.json`、`myriad_minimap.json`、`myriad_match_tempo.json`）。
   - 将 `myriad_arena_selection.json`（`{"mode":"3v3"}`）放到目标存档根目录。
3. **旧训练场 / 旧战区 / 旧准备区目录与玩家数据迁移（如目标存档存在旧版本目录）**：
   - 若旧存档存在 `dimensions/six_myriad/arena_3v3/`，将其完整的 `region/`、`entities/`、`poi/`、`data/` 迁移至 `dimensions/minecraft/arena_3v3/`。
   - 若旧存档存在 `dimensions/six_myriad/training_ground/` 或 `dimensions/myriad/training_ground/`，迁移至 `dimensions/minecraft/training_ground/`。
   - 若旧存档存在 `dimensions/myriad/lobby/`，迁移至 `dimensions/minecraft/myriad/`。
   - 检查 `players/data/*.dat` 中的 `Dimension`、`respawn` 与插件快照中的 `dimension` 字段，若仍记录 `six_myriad:training_ground` / `six_myriad:arena_3v3` / `myriad:training_ground` / `myriad:lobby`，同步更新为 `minecraft:*` 后再清理旧维度目录。
4. **退出万象的三路入口**：
   - 命令：`/myriad exit`（对局 `PICKING` / `PLAYING` 期间禁止退出，等待结算或重开）。
   - 2D 大厅面板：`返回次元大厅` 按钮（仅次元之界会话显示）。
   - 3D 准备区：`minecraft:myriad` 出生点后方 `(0.5, 65.0, 16.5)` 的全息交互锚点（仅次元之界会话显示）。
   - 所有退出路径均先恢复进入前背包与状态，再将玩家传回 `minecraft:overworld (80.5, 65.0, 31.5)`（朝向 `180°`）并重设个人重生点。
