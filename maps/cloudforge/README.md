# 双岸 · 云铸峡

按[三维规格](../../docs/design/cloudforge.md)和[施工定位表](../../docs/design/cloudforge-layout.json)生成的单中路 3v3 地图，支持两人和四人少人提议。地图标识为 `cloudforge_3v3_v1`，独立节奏为 `cloudforge_v1`。每个存档同时只进行一局。

## 使用

- **内置世界**　新建「万象体验」，启用万象后按 H，在「模式选择」中点云铸峡并确认。默认樱隙前线与星穹斗场保留在主世界。云铸峡的四个区域文件和六份配置从 `arena.zip` 解包至独立战区与 `myriad_arenas/cloudforge/`。切换仅在等待且 3v3 队列和邀约均为空时开放。已在排队的玩家先退队。手动安装旧世界不会自动添加这个入口所需的地形。
- **独立安装**　`cloudforge.zip` 为主世界单图，`cloudforge-dome.zip` 另保留星穹斗场。解压到新存档目录，确认根目录有 `level.dat`、`myriad_arena_selection.json` 和 `myriad_arenas/3v3/`。单图没有樱隙前线可供切回。
- **托管**　`cloudforge-realm.zip` 仅含战区地形、两套对战配置和根选择，按[次元之界契约](../../docs/notes/zero-realm-integration.md)装入独立空战区。禁止覆盖已有战区。客户端与服务器使用同一版本的模组。回退时保留原程序和原存档配对。
- **同服可切换的专服**　将原[双图世界](../duel-arena/README.md)解压到全新目录，首次启动前将此目录的 `arena.zip` 解入该世界根目录，保留原根选择。仅用于独立服务器。托管场地与独立候选使用不同的目录布局。

## AI 补位

选择云铸峡后可从大厅发起 AI 补位。小队比较接线、两岸发育、守卫收益和蟹坑的兑现时机。山口按实际开态通行。AI 可选择领取补给，也会参考公开巡灯时刻和短时留影调整路线风险。固定营地与补给箱的可用性只用于规划，不能拿来隔墙锁定或追踪敌人。详见[团队分工与信息权限](../../docs/design/joint-macro.md)。

## 施工和复核

在仓库根目录运行以下命令。建图脚本复算四种开门状态的摘要和八邻距离，构造全部 220 个区块，生成底图和安装附件。各候选世界在 `build/cloudforge/` 下。读取单图后，用只读导入器计算静态指纹。地图配置以生成的 `contract.json` 为准，修改其中任一地点需要同步重新生成。新版本将护岸、岩肩和固定墙加高到相邻最高脚面以上至少四格，按跳跃峰值眼高复查双向遮挡。动态闸门仍采用每扇 5×3×3 的实体模板。

```sh
uv run tools/arena-check/cloudforge.py
uv run tools/arena-check/test_cloudforge.py -v
python tools/assets/models/build_cloudforge.py
bash ./gradlew --offline --no-watch-fs build
MYRIAD_CLOUDFORGE=1 python tools/mcpfabric/dev-session.py smoke
```

模型源稿在 `art_source/cloudforge/`，生成器制作七套模型、分件贴图和节拍。三种新野怪沿用步行机的攻击时序，第 11 刻命中，19 刻结束。模式选择和大厅预览使用同一套方形插画。樱隙参照岩岸版底图，保留折线主路、环形广场与双桥蟹岛。云铸峡参照实图底图，保留直线主路、北岸泉区与南岸锻炉。卡面只示意地形，通路和视野以实图为准。

实图引擎测试分别使用 `myriad:cloudforge` 和 `myriad:cherry_minion_route`。每次取新的单图解包目录，按[实图准备](../../docs/fabric/mc26-3-gotchas.md#樱隙兵线回归)执行。直接运行 `myriad:cloudforge` 只检查算术和定位。导入后还会检查两侧泉水至兵线、营地的连通性与开闸前后的寻路变化。检查日志中的地图指纹、导入编号、射线计数和本次 XML。客户端专项以新建内置测试世界为起点，按界面控件进行选图、六席短场景和采集，再触发正式结算，核对战报收发、历史记录读回、返厅和切回樱隙。快进时钟仅用于观察目标与事件。多人恢复、性能和六人完整局需另验。
