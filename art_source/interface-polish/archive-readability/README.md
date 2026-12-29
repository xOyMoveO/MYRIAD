# 图鉴与 AI 阵容 · 实机对照

缩图来自隔离的 Minecraft 26.3 客户端，原尺寸 PNG 转为 WebP，均在 JAR 外。改前以 `dd343df1` 为基线，只在采集路径上加入相应脚本。AI 改前采集时图鉴代码已经调整，AI 编辑器仍为原实现。改后游戏和测试为 `f0e0621e`。

| 场景 | 改前 | 改后 |
|---|---|---|
| 中文 1920×1080，GUI 3 | [只有序号的雷达图和被遮挡的阶级](zh_cn-3-paused-before.webp) | [轴名、分档、阶级和演示步骤](zh_cn-3-paused-after.webp) |
| 英文 1280×960，GUI 4 | [页签残缺](en_us-4-paused-before.webp) | [完整页签与纵向步骤](en_us-4-paused-after.webp) |
| 从 H 进入，编辑单席并完成 | [退到 H 面板](ai-done-before.webp) | [保留第一席与全局难度](ai-done-after.webp) |
| 无父页面入口 | [直接退回三维世界](ai-parentless-done-before.webp) | [回到阵容配置](ai-parentless-done-after.webp) |

- [中文减动模式](zh_cn-4-reduced-after.webp) 用静态图示保留触发顺序。编号表示步骤，未计量技能耗时。
- [继续编辑第二席](ai-second-after.webp) 来自只测编辑器的合成世界，地图不满足开局条件。无父页面复用与赛后相同的构造方式，未伪造正式战绩。
- [实际单人 3v3 配置](two-bots.webp) 与 [点击开局后进入选角](draft.webp) 来自另一处具备开局条件的合成场。全局困难，赤霄简单，焚诀继承困难。

复现入口见[客户端验收说明](../../../tools/mcpfabric/README.md)，分别运行 MYRIAD_ARCHIVE_LABELS 与 MYRIAD_AI_EDITOR。测试场景保留默认语言字体，账号名、悬停位置和动画帧可能变化。
