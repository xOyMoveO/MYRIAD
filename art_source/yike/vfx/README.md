# 虹轨·伊珂的分光特效

[光学原画](prism-optics.png)按从左到右、从上到下排列瞄环、弧刃、光轨和命中闪光。[晶面原画](prism-facets.png)对应晶束、盾面、碎片和星芒。运行时素材在 `assets/myriad/textures/particle/vfx/yike_hd_*.png`。碎片与星芒为 256×256，其余为 512×512，全部保留透明通道。

白芯与青蓝切面贯穿八种弹体，粉金色集中在折射边缘。瞄环的三个星点向内收束，范围外沿固定。重轰命中后先闪白，六枚晶束交错抬升并向外退散。贯虹光束保留连续光芯，棱面向终点收窄，流光沿三条边线通过分光点。低粒子档位省略环绕光带，保留弹体、棱镜、出射方向、危险边界和光芯。

查看[训练场六帧采集](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/yike/vfx/prism-training.png)、[独立模型](../projectiles/README.md)和[实机验收说明](../../../docs/verification/yike.md)。

## 历史网格预览

以下文件记录早期版本的网格结构，当前样式请以新素材和客户端采集为准。

- `yike_vfx_meshes_dark.png`、`yike_vfx_meshes_grass.png`：普攻、八候选及准备／出膛／结束阶段的生产网格总览。
- `yike_vfx_stages.png`：光子冲击、重轰切面展开与光束收束的逐阶段图。
- `yike_vfx_size_hierarchy.png`：同视角、同缩放和同采样线段下的普攻、Q、重轰体量对比；总览中的各格另有各自的放大比例。
- `yike_vfx_preview.gif`：84 帧、每帧 50ms，固定视角和比例。
- `yike_vfx_frame_*.png`：GIF 关键帧，方便单独检查。

轮廓采用短鼻棱柱光子弹、固定三翼准直片、直角测距标记、分段电子环及透明钴蓝盾板。真实相邻端点尾流、已截断光束长度、原阶段时序和实例生命周期由原生产链继续提供。

预览入口为 `tools/vfx/preview/PreviewYikeVfx.java`，调用生产 `YikeVfxGeometry.build`，通过 `PreviewRoleMeshes` 离线投影。它使用可复现的示例参数展示实际网格，不是游戏截图。以项目 `sourceSets.main.runtimeClasspath` 编译两个预览入口，再运行 `com.myriad.tools.PreviewYikeVfx art_source/yike/vfx` 即可重新生成。
