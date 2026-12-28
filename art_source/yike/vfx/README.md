# 虹轨·伊珂的分光特效

[光学原画](prism-optics.png)按从左到右、从上到下排列瞄环、弧刃、光轨和命中闪光。[晶面原画](prism-facets.png)对应晶束、盾面、碎片和星芒。运行时素材在 `assets/myriad/textures/particle/vfx/yike_hd_*.png`。碎片与星芒为 256×256，其余为 512×512，全部保留透明通道。

白芯与青蓝切面贯穿八种弹体，粉金色集中在折射边缘。瞄环的三个星点向内收束，范围外沿固定。重轰命中后先闪白，六枚晶束交错抬升并向外退散。贯虹光束保留连续光芯，棱面向终点收窄，流光沿三条边线通过分光点。低粒子档位省略环绕光带，保留弹体、棱镜、出射方向、危险边界和光芯。

查看[训练场六帧采集](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/yike/vfx/prism-training.png)、[独立模型](../projectiles/README.md)和[实机验收说明](../../../docs/verification/yike.md)。

## 离线预览

用项目的 `sourceSets.main.runtimeClasspath` 编译 `tools/vfx/preview/PreviewYikeVfx.java` 和同目录的 `PreviewRoleMeshes.java`，运行 `com.myriad.tools.PreviewYikeVfx outputs/yike-vfx`。预览器调用 `YikeVfxGeometry.build`，将当前网格投影到示例场景。
