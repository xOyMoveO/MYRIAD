# 渡卫 · 岑渡

## 模型与材质

- `liangchao_spear.spec.json` 定义 84 个方块和逐面 UV。运行 `python tools/assets/weapons/generate_cendu_spear.py` 重建可编辑模型、嵌入材质、物品纹理与模型。握心在 (8, 8, 8)，矛尖 Y 为 31.625，配重末端 Y 为 -14.5。
- 第三人称用两掌间距和动作滑握量计算矛杆位置。前手掌心最远到模型 Y=11.5，与 Y=15.875 的矛颈之间留出拳宽。检查时将两掌反变换到模型空间，覆盖左右主手、两种臂宽和各招式。
- 物品栏展示静态双穗。持矛时用 72 块近景模型与按水势细节四档（低/中/高/极高）缩放至每束 1/3/5/7 段的动态双穗，超过 14 格上限 3 段（45 块模型），超过 28 格上限 1 段（23 块模型）。所有档位均检查连接、UV 与握点。
- `python tools/assets/weapons/generate_cendu_mantle.py` 重建肩甲、腰带、绳结、短披风与分片战裙。整套附件以原版角色各骨骼为枢轴拆分。两种臂宽分别调整偏移与宽度。
- 材质在 `src/main/resources/assets/myriad/textures/item/`。源文件和预览均在本目录。

## 离线预览

[正面](front.png) · [背面](rear.png) · [侧面](side.png) · [斜视](isometric.png) · [服饰](mantle.png) · [动作对照](cendu_spear_motion.png) · [投影指标](metrics.json)

静态图可用 `python tools/assets/models/render_bbmodel.py art_source/cendu/liangchao_spear.bbmodel art_source/cendu/isometric.png --view isometric` 复现。动作对照使用 `tools/firstperson/heroes/CenduSpearPreview.java` 在 70 度视场投影静态模型，展示休息位、四刺、短握、架渡和技能极限姿态。动态穗、微动和水光需查看客户端。

## 实机抓拍

[左主手](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/cendu/client/0001_cendu-rest-LEFT.png) · [右主手](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/cendu/client/0002_cendu-rest-RIGHT.png) · [第三人称正面](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/cendu/client/0003_cendu-THIRD_PERSON_FRONT.png) · [背面](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/cendu/client/0004_cendu-THIRD_PERSON_BACK.png) · [满峰观潮](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/cendu/client/0010_cendu-watch-water.png) · [四刺空挥循环](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/cendu/client/cendu-cycle.mp4)

[其余客户端截图](https://github.com/xOyMoveO/MYRIAD/tree/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/cendu/client)包含四刺与技能节点。视频将隔离世界的 28 张无声截图以每秒 10 帧播放三遍，供对比动作阶段。截图可能跨越多个游戏刻。

## 实机复验

1. `./gradlew runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:cendu` 覆盖镜像、动作打断、接触窗口、服务端技能与消耗。
2. `./gradlew runGameTestClient -PmyriadGameTests -PmyriadCenduClientTest` 在隔离世界中拍摄左右主手、第三人称前后、四刺、满峰观潮、退步接刺、横江和突进。客户端断言同时采样宽臂和细臂的双掌。截图在 `run-fabric-gametest-client/screenshots/`，报告在 `build/reports/`。
3. 连刺的 `cycle` 序列为客户端预测动作，每式采 7 帧，无伪造命中。W、Q 和 R 使用集成服事件。观潮在静止约 6 秒后开始，持续约 3 秒。角色转向与服务端判定不跟随姿态变化。
4. 多人视角下，满峰姿态复用已有可见性过滤并短时刷新。真人对战还需关注交错时的轮廓、遮挡、延迟与舒适度。

## 控距与量潮

`TideRange` 按角色眼位或矛身起点到碰撞箱表面的接触距离分区。射线擦边时允许扩展碰撞箱，仍需检查原始表面、遮挡及最大距离。完美区包含两端，强制矛尖不改变完美区。

| 招式 | 近段 | 矛尖 | 完美 |
| --- | --- | --- | --- |
| 普攻 | 低于 2.5 格为 90%，从 2.5 格到不足 3.2 格为 100% | 3.2–4.2 格为 115% | 3.6–4.0 格 |
| 量潮 | 低于 3.4 格为杆击 | 3.4–4.8 格为 140% | 3.9–4.4 格 |
| 错身刺 | 低于 3.1 格为杆击 | 3.1–4.5 格 | 3.6–4.1 格 |

量潮按下时开始前摇，松开后锁方向，右键取消。满峰准备量潮或终极技时保留资格，出手才消耗。若取消，沿用原退潮时钟。首层在 120 刻后退去，其余每 40 刻退一层。普攻尖与留距返还共用 30 刻间隔，撑岸的普攻杆击与技能杆击共用 40 刻叠层间隔。

运行 `./gradlew runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:cendu_tide`。在日志中过滤 `TIDE-RANGE`、`TIDE-REWARD`、`TIDE-BLOCK`、`TIDE-PIERCE`、`TIDE-MULTI` 可核对边界、扣费、返还和前排截停。每次运行后单独留存 `build/reports/fabric-gametest.xml`。客户端专项的 `tide-range-*` 和 `tide-hold` 展示准星与持矛预览。

## 退潮定距与架渡

让岸时，第一行准星显示当前分区，第二行预测停步后的量潮分区。预测沿后撤方向检查支撑、半砖、头顶净空、冰墙和敌方路障，只考虑当前可见的敌方英雄与训练假人。敌人移动、提前制动和转向会改变结果。在客户端选项中可关闭「退潮定距」。

架渡用双侧水纹和中线标示方向。准备 5 行动刻后固定，接下来的 15 行动刻只拦首人。前 4 行动刻成功时出现铜金半环。转动视角可以观察侧面，移动或再按技能结束架势。

| 退潮定距 | 架渡生效 |
| --- | --- |
| ![预计量潮分区](https://raw.githubusercontent.com/xOyMoveO/MYRIAD/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/cendu/client/retreat-preview.png) | ![双侧水纹与中线](https://raw.githubusercontent.com/xOyMoveO/MYRIAD/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/cendu/client/bridge-guard.png) |

服务端专项 `./gradlew runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:cendu_motion` 覆盖二按制动、预输入迟包、侧移反刺、半速架渡、并发冲锋、追斩中断及携带释放。客户端用 `./gradlew runGameTestClient -PmyriadGameTests -PmyriadCenduClientTest` 在隔离世界复验。

## 横江断潮与裂潮贯江

| 满峰招式 | 预警 | 释放 |
| --- | --- | --- |
| 闭渡 | ![140 度扇区与定距线](https://raw.githubusercontent.com/xOyMoveO/MYRIAD/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/cendu/client/sweep-telegraph.png) | ![白沫与铜金浪脊](https://raw.githubusercontent.com/xOyMoveO/MYRIAD/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/cendu/client/full-sweep.png) |
| 破潮 | ![收束水环与冲锋方向](https://raw.githubusercontent.com/xOyMoveO/MYRIAD/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/cendu/client/rush-telegraph.png) | ![夜间贯穿波](https://raw.githubusercontent.com/xOyMoveO/MYRIAD/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/cendu/client/full-rush.png) |

两招均在最后 5 行动刻锁方向。闭渡以各目标碰撞箱表面校准下一次量潮的接触距离，4 格为无阻挡时的目标值。破潮沿[冲锋尾迹](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/cendu/client/rush-wake.png)前进，在首名英雄或障碍物处提前停步。贯穿波从实际停点发出，风墙只拦水波。

运行 `./gradlew runGameTestServer -PmyriadGameTests -PgameTestFilter=myriad:cendu_ultimate`，检查日志中的 `[CENDU-R]`。一级量潮完整冷却 110 刻，剩余 90 刻时，满峰闭渡多目标命中后剩余 45 刻。满峰破潮按直刺与波命中的不同英雄数计算，命中一、二、三名英雄时分别剩余 35、18、2 刻。测试使用零购点角色与训练假人。真人联机需要另验延迟、双方视角和障碍边缘。

## 距离训练与操作

在训练模式选择岑渡并手持量潮矛，使用 `/myriad jiaren tide` 的下列子命令。建议在平地前方留出至少 7 格，每次更换项目先用 `/myriad jiaren clear` 清理自己的假人。刻度粒子每格一个，最多显示 30 秒。假人命中后，聊天栏记录分区、接触距离、潮峰与量潮剩余冷却。闭渡后第 12 刻按当前站位复测距离误差，测试期间保持站位。

| 子命令示例 | 用途 |
| --- | --- |
| `range 3.9 1.5` | 在 3.9 格接触距离放置 1.5 倍体型的假人，支持 0.25–6 格和 0.6–1.6 倍 |
| `strafe 3.8 1` | 假人横移练习跟瞄 |
| `charge` | 架渡生效后延迟 5 刻发起冲锋 |
| `perfect` | 架渡生效即冲入，检验完美截流 |
| `group` | 三个不同半径和角度的目标，练习闭渡定距 |

客户端选项可关闭距离辅助、退潮预览、江雾或单独打开距离数字；准星提示跟随 HUD 布局编辑器的反馈锚点并在脱战后渐隐。岑渡水势细节有四档，叠加原版粒子限制和远距离降级。低档保留命中分区、架渡边界、破甲与潮峰。近距显示铜色箭头，常规白线，矛尖青弧，完美金菱，超距灰线。反刺与满峰同时就绪时，量潮图标有金外青内两重描边；各槽位按自身状态独立着色，不跨槽位串色。

| 短握近距刺与杆击提示 | 满峰、反刺、预输入与八槽位状态 |
| --- | --- |
| ![短握刺与近距铜色箭头](https://raw.githubusercontent.com/xOyMoveO/MYRIAD/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/cendu/client/short-jab.png) | ![满峰三潮峰、退潮条与技能状态描边](https://raw.githubusercontent.com/xOyMoveO/MYRIAD/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/cendu/client/hud-states.png) |

八枚[技能图标](../../src/main/resources/assets/myriad/textures/gui/sprites/skill_icons/generated/cendu/)分别对应留距、撑岸、量潮、让岸、架渡、错身刺、闭渡和破潮。

运行 `python tools/audio/prepare_cendu.py` 用 NumPy 与 FFmpeg 重建 24 组、每组两个变体的非循环单声道音效。脚本中的 BANK 记录秒数、音高、滑音与噪声参数，输出前逐个解码检查峰值、能量、长度和尾声。音效为程序合成。潮峰和退潮提示仅本人听到，公共动作对可见的旁观者随距离衰减。
