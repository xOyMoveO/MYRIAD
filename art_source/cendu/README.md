# 渡卫 · 岑渡

## 模型与材质

- `liangchao_spear.spec.json` 定义 84 个方块和逐面 UV。运行 `python tools/assets/weapons/generate_cendu_spear.py` 重建可编辑模型、嵌入材质、物品纹理与模型。握心在 (8, 8, 8)，矛尖 Y 为 31.625，配重末端 Y 为 -14.5。
- 物品栏展示静态双穗。持矛时用 72 块近景模型与每束 5 段的动态双穗，超过 14 格切到 45 块与 3 段，超过 28 格切到 23 块与 1 段。所有档位均检查连接、UV 与握点。
- `python tools/assets/weapons/generate_cendu_mantle.py` 重建肩甲、腰带、绳结、短披风与分片战裙。整套附件以原版角色各骨骼为枢轴拆分。两种臂宽分别调整偏移与宽度。
- 材质在 `src/main/resources/assets/myriad/textures/item/`。源文件和预览均在本目录。

## 离线预览

[正面](front.png) · [背面](rear.png) · [侧面](side.png) · [斜视](isometric.png) · [服饰](mantle.png) · [动作对照](cendu_spear_motion.png) · [投影指标](metrics.json)

静态图可用 `python tools/assets/models/render_bbmodel.py art_source/cendu/liangchao_spear.bbmodel art_source/cendu/isometric.png --view isometric` 复现。动作对照使用 `tools/firstperson/heroes/CenduSpearPreview.java` 在 70 度视场投影静态模型，展示休息位、四刺、短握、架渡和技能极限姿态。动态穗、微动和水光需查看客户端。

## 实机抓拍

[左主手](client/0001_cendu-rest-LEFT.png) · [右主手](client/0002_cendu-rest-RIGHT.png) · [第三人称正面](client/0003_cendu-THIRD_PERSON_FRONT.png) · [背面](client/0004_cendu-THIRD_PERSON_BACK.png) · [满峰观潮](client/0010_cendu-watch-water.png) · [四刺空挥循环](client/cendu-cycle.mp4)

[其余客户端截图](client/)包含四刺与技能节点。视频将隔离世界的 28 张无声截图以每秒 10 帧播放三遍，供对比动作阶段。截图可能跨越多个游戏刻。

## 实机复验

1. `./gradlew runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:cendu` 覆盖镜像、动作打断、接触窗口、服务端技能与消耗。
2. `./gradlew runGameTestClient -PmyriadGameTests -PmyriadCenduClientTest` 在隔离世界中拍摄左右主手、第三人称前后、四刺、满峰观潮、退步接刺、横江和突进。客户端断言同时采样宽臂和细臂的双掌。截图在 `run-fabric-gametest-client/screenshots/`，报告在 `build/reports/`。
3. 连刺的 `cycle` 序列为客户端预测动作，每式采 7 帧，无伪造命中。W、Q 和 R 使用集成服事件。观潮在静止约 6 秒后开始，持续约 3 秒。角色转向与服务端判定不跟随姿态变化。
4. 多人视角下，满峰姿态复用已有可见性过滤并短时刷新。真人对战还需关注交错时的轮廓、遮挡、延迟与舒适度。
