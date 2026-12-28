# 火部·焚诀资产与模型说明

## 武器与第三人称象征性服饰

- **火焰长刀**：`fenjue_flame_changdao.spec.json` + `tools/assets/weapons/generate_fenjue_changdao.py` 生成可编辑 `fenjue_flame_changdao.bbmodel` 与 `lieyanjian` 武器模型。
- **第三人称可隐藏服饰（`fenjue_garb`）**：`fenjue_garb.spec.json` 定义 71 块零共面方块，运行 `python tools/assets/weapons/generate_fenjue_garb.py` 生成 `fenjue_garb.bbmodel`、`textures/item/fenjue_garb.png` 及 5 组骨骼挂件：
  - `fenjue_garb_crown`：玄铁额冠与古铜火印（挂 `head`，佩戴头盔时自动隐藏）。
  - `fenjue_garb_furnace`：背负玄铁熔炉核心匣、双排气烟囱、胸甲绑带与锻铁古铜腰带扣（挂 `body`）；炉芯格栅随可见炉温四态发光（常态休眠、红刃橘红、锁温 75 稳金、过热白热脉动并自双烟囱喷焰），遵守现有可见性不穿透墙体暴露。
  - `fenjue_garb_shoulder_l` / `fenjue_garb_shoulder_r`：不对称重型左肩锻铁铜绿熔纹铠 + 轻型右肩刀手护膊与双腕护腕（兼容宽/细臂 `WIDE`/`SLIM`）。
  - `fenjue_garb_cloak`：焦边暗红不对称半披风（挂 `body`，随移速与步态产生自然摆动，受减动效选项控制）。
  - 客户端设置项「焚诀服饰外观」（`ClientPreferences.Option.FENJUE_COSMETICS`）支持一键显示或隐藏。

## 离线多角度与实机预览

- 离线模型预览：[背面（炉匣）](garb_front.png) · [正面（胸甲/额冠）](garb_rear.png) · [斜视](garb_isometric.png)
- 实机客户端对照：[过热正面](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/fenjue/client/garb-molten-front.png) · [过热背面（炉芯与排气焰）](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/fenjue/client/garb-molten-back.png) · [隐藏开关关闭](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/fenjue/client/garb-hidden.png)
- 复现命令：`python tools/assets/models/render_bbmodel.py art_source/fenjue/fenjue_garb.bbmodel art_source/fenjue/garb_isometric.png --view isometric`

## 像素火焰图集

在仓库根目录运行 `java tools/vfx/textures/FenjuePixels.java` 可从零生成 11 张运行时图集与 `build/fenjue-pixels.png` 预览。原有高清素材和生成脚本保留作历史参考，重新导入旧图集会覆盖当前像素画。

[逐帧预览](pixels.png) 从上到下依次是主火焰、小火苗、流焰、短刀光、双斩刀弧、余烬、命中、爆发、火圈、地面边界和熔裂纹。每行 8 帧，运行时按 4 列 2 行打包。颜色共用 8 个色阶，另有完全透明的留白。主火焰每 2 tick 切换一帧，单次冲击沿用各自的技能时长。

普通图案在 32×32 格上绘制，双斩和地面图案在 64×64 格上绘制。每格等比展开成 8×8 个同色纹素以兼容刀弧轮廓和既有采样坐标。`fenjue_hd_fire` 保留旧资源名，主焰现在与流焰共用 `FlameFlipbook`。刀刃高温线采样流焰首帧的亮芯。

## 场景火焰

- 刀弧只绘制一层主刃，沿挥动方向衰减。命中碎火沿受击面飞散后下坠，余烬与直接命中共用较小的接触范围。
- 双斩沿刃口剥离金色火星，重劈和落地爆发向外抛出逐渐冷却的碎火。火牢用交错的高低火柱标记边界。火海在圈内错开喷发，爆发沿外沿推开，护甲环绕身体上升。预警期只绘制地面标记。低粒子模式保留技能边界和主体，省去额外的金色火星。
- 地面图集控制热度。着色器按世界坐标生成固定熔裂纹，用 1/16 格颗粒衔接方块。地火、明火的方块光下限分别为 8 和 12，保留实际天空光与更亮的局部光照，不改世界光源。
- 地表网格的两个 UV2 分量各自保留低字节给原版光照。高字节传递格点索引加一，横向索引另加 64 标识环形，纵向索引加 64 标识火根光斑。普通路径线的高字节为零。调整网格时须同时检查 `AbilityMeshState.groundLight` 与 `fenjue_fire.vsh`。
