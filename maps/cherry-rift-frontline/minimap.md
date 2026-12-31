# 樱隙前线 3v3 战术小地图

底图只包含静态地表。英雄、建筑状态、营地符号、信号、迷雾和敌情由战斗界面按服务端授权叠加。旧建筑展示图的 `preview.jpg` 不参与渲染。

| 地形版本 | 小地图配置 | PNG 尺寸 | 标定跨度（X × Z） |
| --- | --- | --- | --- |
| 原三成平地 3v3 | [3v3-flat](3v3-flat/myriad_arenas/3v3/myriad_minimap.json) | 1024 × 781 | 324 × 247 格 |
| 三成平地 3v3 整图缩小版 | [3v3-scaled](3v3-scaled/myriad_arenas/3v3/myriad_minimap.json) | 1024 × 782 | 292 × 223 格 |
| 双桥与八草版 | [3v3-frontline](3v3-frontline/myriad_arenas/3v3/myriad_minimap.json) | 2044 × 1561 | 292 × 223 格 |

## 地图与底图配对

在该地图的 `myriad_arenas/3v3/myriad_minimap.json` 写入 `backdrop`，保留匹配存档的角点。[双桥版](3v3-frontline/README.md)用 `myriad:minimap/maps/cherry_rift_frontline_3v3_cove`。原八草版沿用 `cherry_rift_frontline_3v3_gates`，原六草版沿用 `cherry_rift_frontline_3v3_v3`。旧缩小版和原平地版分别用 `_v2` 和 `_v1`。后缀表示地形修订，比赛节奏由 `myriad_match_tempo.json` 单独选择。

自定义地图可用可信资源包提供 `assets/<命名空间>/textures/gui/minimap/maps/<地图版本>.png`，并将 `backdrop` 写成 `<命名空间>:minimap/maps/<地图版本>`。缺配置或客户端缺纹理会回到原示意底。不同地形修订使用不同 ID，不按世界名猜测。通过设施编辑器移动标定角点的 X/Z 会解除绑定，须重新导出后显式绑定。客户端和服务端须使用匹配的构建。

## 从存档重现 PNG

1–4 号角点依次是左上、右上、右下、左下，投影锚在方块中心，X 向右、Z 向下。双桥版西北角中心为 (−145.5, −112.5)，东南角中心为 (146.5, 110.5)。每格对应 7 个纹素，首末格各保留半格。底图在常驻槽和展开面板内按标定比例居中，点选只接受实际地图区域。

### 双桥与八草版

`WORLD` 指解包后的双桥版存档目录。使用[专用导出器](../../tools/arena-check/frontline_minimap.py)读取主世界地形与[施工坐标](../../tools/arena-check/cherry_frontline.json)。通过树冠或门楣的步道优先画脚下路面，岩脊、平台、双樱、断碑与实体外沿取自地表。亮绿叶丛对应八片战术草丛的实际方块范围。普通植被不提供同类标记。外围高处的浮岛在底图上压低亮度，和可步行的庭园、双桥区分。

```bash
uv run tools/arena-check/frontline_minimap.py --world "$WORLD" --check
```

检查会核对[发行标识](3v3-frontline/release.json)、六份配置、桥面、断崖、草区与设施，并将生成内容和[模组内的底图](../../src/main/resources/assets/myriad/textures/gui/minimap/maps/cherry_rift_frontline_3v3_cove.png)逐像素比较。重制时先用 `--output <预览PNG>` 替代 `--check` 生成样稿，核对通过后省略这两个参数写入模组资源。世界目录全程只读。

### 原平地版与缩小版

导出器使用与运行时相同的对边平均投影。从 Y=78 起取可见地表，以免悬岛底部的零碎岩层扰乱 HUD。

```text
python -m pip install nbtlib Pillow
python tools/arena-check/export_minimap.py <3v3存档目录> <该版本的myriad_minimap.json> <目标PNG路径> --min-surface-y 78
```

## 验证入口

```bash
python tools/mcpfabric/dev-session.py check
MYRIAD_FRONTLINE_MINIMAP=1 python tools/mcpfabric/dev-session.py smoke
```

第一条命令的 `tactical_map` 专项覆盖五档头像间距和四种面板宽度。相邻爪印分开显示，光标提示和点选使用同一位置，发出的信号仍指向对应的原始刷新点。

第二条命令在隔离合成平地中加载双桥版标定、兵线、设施配置和正式底图，复核 11 个兵线点和 23 个静态标记。六人靠近时分别以 GUI 缩放 2、3、4 采样 80 刻，记录队友和可见敌人头像的逐帧位移。再以 GUI 缩放 3 分散站位采样 80 刻，对照客户端已获准的插值坐标和头像实际绘制中心，检查失视后撤下头像。另查蟹岛信号、移动后的 HUD 槽位、旋转和按键展开。

截图保存在 `run-fabric-client-render-smoke/screenshots/*frontline-*.png`，日志检索 `[frontline-map]` 和 `[map-probe]`。合成场地不用于验证实图阻挡或对局平衡。

原缩小版运动采样使用 `MYRIAD_MAP_PROBE=1`。旧版资源缺失回退、重载与断连清理使用 `runGameTestClient -PmyriadGameTests -PmyriadMinimapClientTest`。编辑器预览使用示例数据。实际地图还须换边核对水晶台、草边、双桥和蟹岛的底图位置以及迷雾、信号、图标在常驻和展开两种尺寸下的可读性。
