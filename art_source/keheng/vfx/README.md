# 刻衡动态特效预览

- `keheng_mesh_dark.png`、`keheng_mesh_grass.png`：普攻及八个候选技能的实际生产网格，分别在暗底、草地色底上离线投影。
- `keheng_dynamic_preview.gif`：40 帧、每帧 60ms；各技能采用独立阶段时间轴，长领域加速展示，保留节点、连接、生效、脉冲和结束的先后关系。
- `keheng_phase_steps.png`：迟界的节点到薄层阶段，以及随行域自然收针、打断散开的对照。
- `keheng_projectile_model_meshes.png`：水平、竖直向上、斜向下降和 LOD 的实际迟针模型面，使用运行时模型 atlas。
- `keheng_penetration_peak.png`：终刻贯穿的准备、实际出剑峰值及末端纹理放大图，区分窄实体针芯与两侧切片。

帧源为 `KehengVfx.build`，经生产 `AbilityVfxGeometry.build` 调用；共用预览器实际采样生产 PNG、每面的 UV、乘色与 alpha。预览以可复现的示例场景参数驱动实际网格，不是手绘示意或游戏截图。客户端训练场采帧由 `MYRIAD_KEHENG_CAPTURE=1` 配合 `python tools/mcpfabric/dev-session.py smoke` 生成，见 `build/keheng-frames/`。

在仓库根目录运行 `java tools/vfx/textures/DrawKeheng.java` 可重新生成八张运行时贴图。`hd/` 仅保存旧版素材，旧导出器会覆盖运行时文件。

地印采用十二主刻、六十分刻的青金表盘。外缘按可见像素限定在判定半径内，内圈反转，秒针每五刻跳一次。迟界升起三枚针标，随行秒域沿两条倾斜轨道运行，一秒之外从边缘向穹顶合拢。终刻贯穿蓄力时刻度和开口弧倒流，释放后沿针轴正向消散。曲面分段共用连续 UV，降低动效时减少分段和装饰。

迟针主体来自 `../projectiles/` 中的独立规格和带内嵌贴图模型，通过真实模型面生成。正常档 78 面、LOD 42 面；实体样本到 1 tick 后不再留下悬停本体，旧段尾光维持原 4 tick。终刻贯穿只沿轴向拉长针芯，横截面保持细窄。

预览入口：`tools/vfx/preview/PreviewKehengVfx.java`，共用投影器为 `tools/vfx/preview/PreviewRoleMeshes.java`。先编译项目，再以项目 `sourceSets.main.runtimeClasspath` 编译这两个入口；运行 `com.myriad.tools.PreviewKehengVfx art_source/keheng/vfx` 可重新输出上述文件。

运行时短刷新包只延续有限寿命，循环动画取连续世界时间；领域实例、警示已完成时间、针体端点、命中和结束均由相应生产事件提供。预览用于检查这些网格的形状和阶段，不替代客户端视角、多人延迟或真实场景可读性验收。

训练场实机截图 · [一秒之外](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/keheng/vfx/tp-ra-open.png) · [随行秒域](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/keheng/vfx/tp-eb-follow.png) · [终刻贯穿蓄力](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/keheng/vfx/tp-rb-corridor.png) · [出剑](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/keheng/vfx/tp-rb-slash.png)
