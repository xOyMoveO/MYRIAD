# 星穹斗场与樱隙前线

[下载双地图存档](https://github.com/xOyMoveO/MYRIAD/releases/download/map-duel-1v1-cherry-3v3-20261229/star-dome-3v3-1v1.zip) · [仓库副本](star-dome-3v3-1v1.zip) · [核对版本与校验值](release.json) · [查看竞技场玩法](../../docs/design/duel-arena.md)

![星穹斗场全景，蓝红两座入口分列星盘两端](panorama.jpg)

## 安装新世界

### 单人游戏和局域网房主

安装配套模组后，在万象主菜单选择 **单人游戏 → 创建世界 → 万象体验**。保留默认世界名或自行命名，选择 **创建并进入**。模组自带本页的双地图包，可以离线创建。新世界采用冒险模式并允许命令。每次创建都会分配独立目录，旧世界不会随模组更新。

### 专服或使用原版列表的玩家

1. 按[安装说明](../../README.md#安装与版本要求)准备 Minecraft Java 26.3、Fabric API 与配套万象模组。联机双方使用同一构建。
2. 将 ZIP 内的 `MYRIAD_Star_Dome` **完整解压到一个新目录**。单人和局域网房主放在实例的 `saves/` 下，专服将该目录设为世界根目录。确认进入目录即可看到 `level.dat`。请保留旧档和原来的模组版本，便于回退。

### 首次进入

两种方式都会在樱隙前线广场的磨制闪长岩路面出生。执行 `/myriad mod on` 后按 **H** 打开大厅面板。选择「1v1 竞技场」挑战 AI，或联机进行随机匹配、指定约战。使用 3v3 队列仍可玩原有的双桥推塔模式。

同一主世界里，星穹斗场中心在 `(0.5, 81, 1024.5)`，比樱隙前线向南偏移 1024 格。守护与毁灭分别从场心以西、以东 18 格处出发。战斗半径 24 格，观战锚点为 `(0.5, 95, 1060.5)`。两片 6 × 4 格的战术草丛分列南北。

## 星环收缩

交锋第 50 秒出现预警，第 60 秒起安全半径从 24 格逐步缩至 6 格。红色区域会持续扣除生命。下图是两名选手在中央星盘交锋时的实机画面，使用同版结构与测试俯视机位拍摄。

![星环半径缩至约 15 格时的战斗界面](ring.jpg)

## 验证与恢复

[双桥与八草版](../cherry-rift-frontline/3v3-frontline/README.md)的八个主世界区域、六份战区配置、资源包、世界出生点和出生区块预加载保持原样。新增四个区域与 `myriad_arenas/duel/arena.json`。场地版本、范围、区域文件哈希及两图检查结果见 [release.json](release.json)。

若大厅提示竞技场缺失，先检查 ZIP 是否完整，再确认场地配置和地形属于同一版，且位于正确的世界根目录和维度。加载旧世界不会自动建图。建议通过「万象体验」新建世界，或将双地图存档解压到新目录。不要把区域文件直接叠加到旧档，也不要复制旧档中的玩家档案或检查点。

服主可在隔离的空白测试世界中执行 `/myriad duel create`，显式放置模组内的[同版结构](../../src/main/resources/data/myriad/structure/star_dome.nbt)。已有竞技场配置或施工范围内有任何方块时拒绝创建。该命令只创建斗场，不会安装樱隙前线。

## 次元之界

按[维度与存档契约](../../docs/notes/zero-realm-integration.md)使用 `myriad:arena_3v3`。导出工具可在全新暂存目录中准备两个地图的 12 个区域文件、场地配置和模式选择。它只写入暂存目录的 `dimensions/myriad/arena_3v3/region/`、`myriad_arenas/` 与 `myriad_arena_selection.json`。联动主世界、主大厅、玩家档案与持久化会话由联动服维护。先在新的兼容测试副本中核对进退、重启、两图地形和战斗入口。回退时使用之前备份的整套模组和世界。

## 离线复核和重制

在仓库根目录运行以下命令。第一条从双图包回读原图指纹与 1,064 个兵线采样点，核对新增地形和模组结构，并检查出生点、短墙、两片草区、周边连续围墙与步行连通性。第二条另测异常输入和联动暂存目录。

```sh
uv run tools/arena-check/package_duel.py --check
uv run tools/arena-check/test_package_duel.py -v
```

[方块生成器](../../tools/arena-check/duel_terrain.py)与服务端使用同一份[场地定义](../../src/main/resources/data/myriad/duel/arena.json)。以下输出路径均须尚不存在。改图时先生成、核对并更新结构，再制作候选双图包。联动导出读取仓库中已通过检查的双图包。

```sh
uv run tools/arena-check/package_duel.py --template build/candidate-star-dome.nbt
uv run tools/arena-check/package_duel.py --output build/dual-world
uv run tools/arena-check/package_duel.py --check build/dual-world
uv run tools/arena-check/package_duel.py --realm build/realm-staging
```

离线结果只覆盖地图文件和几何条件。实际观战权限、战斗手感、角色通行能力与联动服兼容性需在相应环境中复核。
