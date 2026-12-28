# 万象 · 界面深度精修方向稿

本组用于确认游戏内布局、前后层次与操作优先级。人物、战绩、延时、按钮状态和价格示例均不作为运行数据。十二张稿是静态图，不代表已实现的客户端、已验收的动效或最终高清角色原稿。

下载本目录的 index.html 及 01 至 12 编号目录后双击打开。方向键和下拉框切换，点击「查看 4K 原图」放大。页面离线可用。画板入口为 board.html，排版源码在 boards.js，使用仓库 src/main/resources/assets/myriad/textures/gui/ 的 astral、lobby、sprites/portraits 和技能资源，未引入外部图像。

在有 Edge、Python Playwright 和中文字体的完整检出内运行 python art_source/interface-polish/export.py。1600 × 900 的逻辑画板按 2.4 倍输出 3840 × 2160 JPEG。预览用 --preview。设计参考与验收媒体均不进入游戏发行 JAR。

02 评审站位，04 同时显示邀约入口和人机配置以便审阅，实际入口由服务端资格决定，三维大厅也要收到卡片。05 的匹配确认和少人提议必须区分。09 仅为完整界枢。没有单独出图的页面可沿用相近页面的布局规范，交付时补实机证据。

- [01 大厅主页](01/reference.jpg)
- [02 多人组队大厅](02/reference.jpg)
- [03 模式选择](03/reference.jpg)
- [04 人机对战与快捷加入](04/reference.jpg)
- [05 匹配成功确认](05/reference.jpg)
- [06 角色档案馆](06/reference.jpg)
- [07 角色详情与技能展示](07/reference.jpg)
- [08 训练场控制中心](08/reference.jpg)
- [09 完整界枢](09/reference.jpg)
- [10 万象设置中心](10/reference.jpg)
- [11 MVP与荣誉展示](11/reference.jpg)
- [12 赛后战绩总览](12/reference.jpg)
