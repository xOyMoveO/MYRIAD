# 樱隙前线 · 双桥与野区

[下载 3v3 对局存档](cherry-rift-frontline-3v3.zip) · [版本与校验值](release.json) · [上一版缩小图](../3v3-scaled/README.md)

中路仍由四座塔和两座水晶把守。双方各有一片庭园和一片工业区。从中路进庭园，先经过草丛和一处独立的小野。再往深处可清一对小野，或沿侧路去高台旁的翡翠兽。塔侧的工业区保留两只侦察机和一只重装步行机。两座桥都通往东南方的裂隙蟹岛。全图有 15 个野怪刷新点和八片战术草丛。

| 区域 | 值得去的时机 | 主要风险 |
| --- | --- | --- |
| 庭园入口 | 队友接线时抢一只小野，或进草观察来人 | 离两队都近，主动出手会暴露位置 |
| 庭园内侧 | 有时间清双小野，或从后门切入取中野 | 小野与中野之间有遮挡，先看退路 |
| 工业区 | 开局发育，或外塔掉后由塔侧短途补经济 | 敌人已护送兵线到塔前时要及时回援 |
| 蟹岛 | 有人接线、队友能跟上时争取攻城增益 | 桥面狭窄，留意另一侧入口和击退 |

两侧庭园的山径从路缘转入樱林。外塔旁的小径通往岔口草丛，双小野旁的坡口通往翡翠兽，外环沿浅潭折回。两座桥在岩岸上汇入同一片沙滩，西桥下桥后可以右转进场。对局中，靠近营地可见贴地浮起的淡金光点。光点只标出刷新位置，野怪是否存活需看视野与战术地图。主路与中央广场用浅色石材铺成，阵营色沿路边延伸。庭园高台旁保留通往泉水的近路。外围的樱树与紫晶浮岛只作远景，岛上没有营地，也没有桥接入。

![庭园回路、主路和双桥蟹岛俯视图](../../../src/main/resources/assets/myriad/textures/gui/minimap/maps/cherry_rift_frontline_3v3_cove.png)

本版使用独立底图 `cherry_rift_frontline_3v3_cove`，地形和配置需要一同安装。旧世界继续读取自己的配置和底图。

## 打开地图

1. 按[安装说明](../../../README.md#安装与版本要求)准备 Minecraft Java 26.3、Fabric API 和万象，联机双方使用同一构建。新版小地图底图由客户端模组提供。
2. 将 ZIP 内的 `Cherry_Rift_3v3_Frontline` 文件夹解压到实例的 `saves/`。专服使用该目录作为独立的世界根目录。保留原存档，避免将新地形叠加到旧对局上。
3. 进入新世界后执行 `/myriad mod on`，用 `/myriad arena` 核对当前模式为 3v3。按默认键 **H** 从大厅排队。六人满员时全员确认，恰有两人或四人时也可提议少人对局。单人可以使用 AI 补位。

本图使用 `cherry_v3`。正式开战后，首波兵线在 0:35 从两端出发，此后每 40 秒一波。小野、中野和裂隙蟹分别在 0:20、0:40、4:00 首刷，死亡后各等 75、100、240 秒重生。摧毁敌方水晶获胜。

## 首次进入与旧档

单人首次进入时，角色应站在广场的磨制闪长岩路面上，脚下坐标为 `(-6.5, 81, 7.5)`。地图保留冒险模式和零重生半径，主世界会预加载出生所在的一个区块 `(-1, 0)`。

如果已用旧版打开过存档并掉入虚空，先退出世界并备份旧档。把新版解压到一个新的存档目录，例如 `saves/Cherry_Rift_3v3_Frontline_Fixed/`，确认 `level.dat` 就在该目录下。不要把旧档的 `players/` 复制过来，已保存的玩家坐标优先于世界出生点。无需重装模组。

## 核对发行版本

[根目录模式](myriad_arena_selection.json)和[六份场地配置](myriad_arenas/3v3/)与发行存档配套。ZIP 只含主世界地形、必要的世界文件、地图资源包和场地配置，不含玩家档案、实体存档或历史检查点。

从仓库根目录运行下面的命令。`WORLD` 指向刚解包、尚未进游戏的世界目录。第一条命令返回的完整 `mapSha256` 应与 [release.json](release.json) 相同。它覆盖六份规范化配置和地图范围内的 374 个区块。整个下载文件用 `zipSha256` 校验，存档内的 `resourcepacks/resources.zip` 用 `resourcePackSha256` 校验。

```sh
uv run tools/arena-check/prepare_ai_map.py --world "$WORLD" --inspect
uv run tools/arena-check/frontline_minimap.py --world "$WORLD" --check
uv run tools/arena-check/test_package_cherry_scaled.py
```

第二条命令把[新版底图](../../../src/main/resources/assets/myriad/textures/gui/minimap/maps/cherry_rift_frontline_3v3_cove.png)逐像素对照地形和配置。第三条检查主路铺装、两翼步行距离、双桥与崖口、浅潭、草区、1,064 处兵线净空、营地、建筑攻击视线及重新打包后的导入指纹。实际对局还要检查两座桥的通行与撤退、草丛视野和兵线交战。

## 重制与复验

[地形制作脚本](../../../tools/arena-check/build_cherry_frontline.py)读取支持的原版缩小图，在新目录生成施工副本。[路线与设施坐标](../../../tools/arena-check/cherry_frontline.json)和六份配置须对应同一版地形。以下命令中的 `SOURCE` 指原始缩小图，`STAGING`、`OUTPUT` 和 `MANIFEST` 分别指尚不存在的施工目录、输出 ZIP 和校验文件，均放在源世界以外。

```sh
uv run --python 3.12 --with nbtlib==2.0.4 --with "numpy>=2" tools/arena-check/build_cherry_frontline.py "$SOURCE" "$STAGING"
uv run tools/arena-check/package_cherry_scaled.py --frontline "$STAGING" "$OUTPUT" --manifest "$MANIFEST"
```

若修改地形，先同步场地配置，再用 `uv run tools/arena-check/frontline_minimap.py --world "$STAGING"` 重新导出底图。发行时将新 ZIP 和对应的 `release.json` 一起更新，重新解包后再按上节核对指纹与底图。新旧世界的区块状态编码可能不同，重新制作的副本应以实际生成的指纹配对。打包器会再次解包比对施工副本和发行包的地图指纹。

导出本图[平衡快照](../../../docs/balance/snapshot.md)时使用 `./gradlew exportBalanceSnapshot -PbalanceMap=3v3-frontline`，配套构建和成对测试沿用同一参数。经济回放指定 `--arena-3v3 "$WORLD/myriad_arenas/3v3"`。防御塔画面复验使用 `MYRIAD_TOWER_CAPTURE=frontline python tools/mcpfabric/dev-session.py smoke`，从本目录 ZIP 解包到一次性世界。旧图复验仍可用 `MYRIAD_TOWER_CAPTURE=1`。
