# 万象面板按钮 · 玉扣与潮纹

[按钮母版](buttons.svg) 与 [大厅徽记](emblems.svg) 是本项目原创矢量图形。图形只负责材质、轮廓和嵌件，文字由当前语言的游戏字体绘制。运行时只用两张带透明通道的 PNG。原有图标库继续提供设置、关闭、通知等通用图标。

## 制作与重建

在仓库根目录使用 Node.js 和 librsvg 的 rsvg-convert 执行 `node art_source/interface-polish/buttons/build.mjs`。主图的可编辑路径、配色、波纹与各态生成逻辑在 [build.mjs](build.mjs)。它会重写 buttons.svg 和两张运行图。大厅徽记在 emblems.svg 直接编辑。

- 按钮图集为 2000 × 1344。每格 400 × 96，横向五列依次为常态、悬停、选中、按下、禁用。键盘焦点由 ButtonAccent 绘制四段亮色短角。悬停出现上缘反光，按下反转上缘明暗，选中出现底边刻度或行首指针。减动时直接切换到对应状态。
- 纵向顺序与 ButtonSkin.Face 对齐。主操作、次操作、危险、返回、页签、图标、紧凑键帽、列表行、卡片、下拉框、开关、技能格、侧栏入口、窄版主操作共十四类。列表行和开关保留大面积透明留白。
- 通常保留两端各 84 像素，横向伸展中段。高卡片另保留上下各 28 像素。图标底座只采样左侧 96 × 96 的正方形。大厅徽记每格 64 × 64，依次为换人、展示、档案、人机、训练、观战、最近队友和教学。
- 在同一逻辑按钮中改变选中、禁用和焦点。原有矩形热区、旁白与事件分发保持独立。文字拥挤时先舍弃可选徽记，再简化端饰。切换页面和资源重载后由游戏管理纹理。
- 运行时目录为 `src/main/resources/assets/myriad/textures/gui/polish`。用 `MYRIAD_PANEL_GALLERY=1 python tools/mcpfabric/dev-session.py smoke` 查看中文及英文样张。按下等短时状态在样张上冻结展示，按键激活、悬停、焦点恢复与重载另用真实控件检查。

美术许可遵循仓库的 [资源许可说明](../../../src/main/resources/META-INF/LICENSE-SCOPE.txt)。

## 实机对照

[评审缩图](review/) 由实机 PNG 按原尺寸转为 WebP，供代码评审使用。改前为开工版本 `303737c4`，改后为 `28a341e3`。两轮使用相同场景、窗口、语言与 GUI 缩放。测试账号、时辰、鼠标位置和动画帧可能不同。合成战绩仅用于检查界面。图像均留在发行包之外。

| 文件前缀 | 内容 |
|---|---|
| lobby、first | 大厅与角色收藏墙 |
| english、quote | 英文窄窗训练台与完整界枢报价 |
| options、history、score | 设置、战绩与赛后总览 |
| return、draft、discard、retry | 返回原卡片、训练等级草稿、设置放弃确认和收藏备注写入失败 |
| states-0、states-1 | 在游戏内固定六种绘制输入，展示 14 类控件 |

两轮可比较的文件以 before 和 after 区分。键盘返回路径用 `MYRIAD_WORLD_UI_CAPTURE=1 MYRIAD_INTERACTION_MATRIX=1 python tools/mcpfabric/dev-session.py smoke` 复测。其他入口见 [客户端验收说明](../../../tools/mcpfabric/README.md)。
