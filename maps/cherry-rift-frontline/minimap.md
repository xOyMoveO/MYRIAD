# 樱隙前线 3v3 战术小地图

两张底图均从实际对局版存档读盘导出，只包含静态地表。区块实体、英雄、塔模型、营地符号、标签和敌情没有烘进 PNG。旧建筑展示图的 `preview.jpg` 不参与渲染。

| 地形版本 | 小地图配置示例 | PNG 尺寸 | 标定跨度（X × Z） |
| --- | --- | --- | --- |
| 原三成平地 3v3 | [3v3-flat](3v3-flat/myriad_arenas/3v3/myriad_minimap.json) | 1024 × 781 | 324 × 247 格 |
| 三成平地 3v3 整图缩小版 | [3v3-scaled](3v3-scaled/myriad_arenas/3v3/myriad_minimap.json) | 1024 × 782 | 292 × 223 格 |

## 给竞技场绑定底图

在该地图的 `myriad_arenas/3v3/myriad_minimap.json` 增加可选的 `backdrop`，不要改动已经和存档匹配的角点。[缩小版对局包](3v3-scaled/README.md)已绑定 `myriad:minimap/maps/cherry_rift_frontline_3v3_v2`；原三成平地版才用 `_v1`。

自定义地图可以用可信资源包提供 `assets/<命名空间>/textures/gui/minimap/maps/<地图版本>.png`，并将 `backdrop` 写成 `<命名空间>:minimap/maps/<地图版本>`。缺配置或客户端缺纹理会回到原示意底。不同地形修订使用不同的 ID，不按世界名猜测。通过设施编辑器移动标定角点的 X/Z 会解除绑定，须重新导出后显式绑定。客户端和服务端须使用协议 36 的同一构建。

## 从存档重现 PNG

从对应竞技场的备份或解包副本读盘。配置的 1–4 号角点依次是左上、右上、右下、左下，投影锚在方块中心。这里两个版本都是 X 向右、Z 向下；导出器也使用与运行时相同的对边平均投影。樱隙前线的主活动层在 Y=80，从 Y=78 起取可见地表，以免悬岛底部的零碎岩层扰乱 HUD。

```text
python -m pip install nbtlib Pillow
python tools/arena-check/export_minimap.py <3v3存档目录> <该版本的myriad_minimap.json> <目标PNG路径> --min-surface-y 78
```

模组随包资源位于 `src/main/resources/assets/myriad/textures/gui/minimap/maps/`。重新制作时核对至少两端水晶台、两处首领桥、首领岛和野区入口，再以 154 逻辑像素的小地图尺寸检查可读性。不要把这些验证锚点写进底图。

## 验证入口

```text
gradlew.bat --offline build
gradlew.bat --offline runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:rift_crab_minimap
gradlew.bat --offline runGameTestClient -PmyriadGameTests -PmyriadMinimapClientTest
```

服务端专项检查两阵营的接收端，当前英雄标记仅对自身和队友公开；即使靠近，敌人也没有收到对方的坐标或朝向。客户端专项在独立合成世界使用正式纹理和现有小地图位置编辑界面，生成正常、缺图、重载后窄窗口三张截图，保存在 `run-fabric-gametest-client/screenshots/`。正式场地双人双机视野、移动手感与大厅换图仍需人工验收。
