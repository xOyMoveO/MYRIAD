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
- 实机客户端对照：[过热正面](client/garb-molten-front.png) · [过热背面（炉芯与排气焰）](client/garb-molten-back.png) · [隐藏开关关闭](client/garb-hidden.png)
- 复现命令：`python tools/assets/models/render_bbmodel.py art_source/fenjue/fenjue_garb.bbmodel art_source/fenjue/garb_isometric.png --view isometric`
