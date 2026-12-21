# 寒泽 · 高清三维叠层 2D 技能特效（7 套 4×2 序列帧）

遵循《战斗特效规范》（`docs/fabric/character-touchpoints.md`）与《分层特效规范》（`.agents/skills/myriad-neoforge/references/layered-vfx.md`），统一寒泽的玄霜冰晶视觉语言（雪白亮芯 `#F2FDFF`、冰青主光 `#5CE4FF`、深穹蓝结晶边 `#247CE0`、冰蓝紫棱光 `#B8D8FF`）。

## 游戏素材与播放架构

- **7 套 1536×768 RGBA 图集**（`src/main/resources/assets/myriad/textures/particle/vfx/hanze_anim_*.png`），均为 4 列 × 2 行共 8 帧，单格 384×384，中心支点 `(0.5, 0.5)`，全格保留 `>= 16px` 纯透明留白边，共 56 张独立绘制帧：
  - `hanze_anim_stream`（材质 139，`TRANSLUCENT`，1.5 tick/帧循环）：冰流彗尾，右端冰棱箭头、左端交织流光；用于普攻、冰锥术（含重型第三发）、裂冰长棱尾迹、碎冰连线、60° 扇面与穿墙矩形弹幕。
  - `hanze_anim_ring`（材质 140，`TRANSLUCENT`，3.0 tick/帧循环）：镂空八角玄霜符阵环，流光沿环顺时针推进；用于绝对零度预警/落点、千里冰封 7 格外沿、玄冬壁垒与护盾基环。
  - `hanze_anim_fissure`（材质 141，`TRANSLUCENT`，2.5 tick/帧循环或按寿命推进）：径向冰裂霜纹网；用于地面冰柱裂口、绝对零度/千里冰封爆裂、脆化躯干裂纹（`211`）与禁锢脚铐（`210`）。
  - `hanze_anim_impact`（材质 142，`TRANSLUCENT`，一次性映射实际寿命 `0..1`）：点亮 → 六角冰星 → 尖棱爆发 → 结晶花瓣张开 → 碎冰飞散 → 消散，尾帧收敛不回卷。
  - `hanze_anim_veil`（材质 143，`TRANSLUCENT`，2.5 tick/帧循环）：雕琢折面玄霜晶幕；用于 W 玄霜冰墙、R-B 玄冬壁垒三段弧墙、P-B/W/R-B 曲屏霜盾、脚铐冰扣与碎冰晶柱。
  - `hanze_anim_aurora`（材质 144，`CenduGlowLayer` 深度测试加法发光，2.0 tick/帧循环）：镂空流转极光冰丝环；用于重锥/长棱随行光环、冰柱攀升光圈、冲击波与霜盾外辉。
  - `hanze_anim_motes`（材质 145，`CenduGlowLayer` 深度测试加法发光，3.5 tick/帧循环）：漂浮冰晶星芒与细雪星座；用于 1–2 层寒霜环绕计数、暴风雪飘晶、碎冰余辉与自然融雪。
- **三维立体叠层与无缝插值**：
  - `FrostFlipbook` 实现逐实例精确 UV 采样、跨短包世界相位连续（过 240/8000 tick 无跳帧）与相邻帧平滑插值混合（减动效/低粒子时退化为单帧以节省填充率）。
  - `FrostLayers` 在三维空间中错开交叉平面、倾角、高度与相位偏移；`FrostInlay` 提供清晰边界硬边与沿圈滑移高光；弹体与冰柱簇继续保留既有闭合 3D Blockbench 模型（`FrostHerbModels`）。
- **确定性打包与验收**：
  - 打包脚本：`tools/vfx/textures/prepare_hanze_flipbooks.py`（从 `raw/` 经无黑边反预乘抠像与统一缩放居中生成 `accepted/` 帧、GIF、四底检查板及游戏图集）。
  - 自动化核验：`HanzeFlipbookChecks`、`HanzeBarrierZoneChecks`、`HanzeShatterChecks`、`StaffHandChecks`、`VfxLifecycleAndVisibilityChecks`、`ElementVfxChecks`、`SecondGroupChecks` 与 `HanzeCapture` 训练场实机采集。
