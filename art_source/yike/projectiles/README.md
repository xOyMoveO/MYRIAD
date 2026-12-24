# 虹轨·伊珂的独立模型

[模型总览](projectile_models_preview.png)中每格左侧是完整模型，右侧以较小比例展示低细节模型。两档都有独立的 `*.spec.json`、可编辑的 `*.bbmodel` 和逐面 UV，共用 256×256 材质图集，含陶瓷、钛合金、蓝宝石、金色束环、散热片与导光晶面。

| 模型 | 造型与触发条件 | 完整 / 低细节方块数 |
| --- | --- | --- |
| `basic` | 普攻的双尾短针 | 65 / 10 |
| `shell` | 常态虹轨弹的三翼和青色导光片 | 73 / 11 |
| `fixed` | 定轨炮台的四块钴蓝装甲和白色长条 | 80 / 12 |
| `mobile` | 游走阵列的双侧大后掠翼 | 67 / 10 |
| `refract_one` | 首次折射后展开青色三翼和紫色光路 | 76 / 11 |
| `refract_two` | 二次折射后展开紫红四翼和白色冠片 | 80 / 12 |
| `heavy` | 远界重轰的四组分段外甲和蓝色电容 | 80 / 12 |
| `shrapnel` | 重轰碎弹的分叉晶刺 | 57 / 8 |
| `prism` | 折光棱镜的底座、菱形框架和中央晶核 | 119 / 9 |

完整模型在弹头外层增加分瓣整流罩，尾端分为喷口、压圈与隔热套，稳定翼上有独立卡箍、散热槽和发光嵌条。棱镜在内外框之间留出镂空，正反面分别嵌入镜片和轴承。距离超过 20 格或渲染预算不足时，客户端改用低细节模型。

用 Python、Pillow 和仓库内的模型技能运行 `python tools/assets/weapons/generate_yike_projectiles.py`。生成器从规格构建模型，调用 `tools/assets/models/render_bbmodel.py` 渲染预览，再由 `tools/vfx/models/compile_roster_projectiles.py` 输出网格。运行时读取 `assets/myriad/vfx/yike_projectiles_mesh.json` 与 `assets/myriad/textures/particle/vfx/yike_projectiles_atlas.png`。

弹体局部 +Y 对准实际运动方向，前端为第 64 个源单位。普攻、炮弹、重轰和碎弹的基础长度分别为 0.22、0.62、1.20 和 0.42 格，再应用公共弹体缩放。出膛时记录姿态，进入下一段折射轨迹时切换模型。每个运动样本只显示一刻，尾迹独立消散。

棱镜的 +Y 竖直向上，+Z 指向水平出射方向。底座锚定放置点，高 1.88 格。晶核前方的箭头、扫描光和首击裂纹由分层特效绘制。降低粒子档位后仍保留实体框架、方向标记和受损提示。
