# 万象初启 · 原生界面素材

运行纹理位于 `assets/myriad/textures/gui/astral/`。源件使用 SVG 或透明 PNG，透明区域采用普通 Alpha 混合。字号、文本、悬停、焦点和点击区域由原生控件管理。

| 母版 | 导出内容 | 使用尺寸与定位 |
| --- | --- | --- |
| [brand.svg](brand.svg) | `logo.png` 1024 × 768、`sigil.png` 512 × 512 | 组合标在 1920 × 1080 参考画面占约 480 × 360。星轨、晶体和书法可独立修改。 |
| [加载晶徽](../../src/main/resources/assets/myriad/textures/gui/astral/loading_crystal.png) | `loading_crystal.png` 1408 × 1408 | 内置图像生成工具制作的青晶与金色星轨，透明画布含安全边距。启动和加载地形共用，文字与进度由客户端绘制。 |
| [mark.svg](mark.svg) | `mark.png` 128 × 128 | 小尺寸仅保留方环与晶体负形。 |
| [controls.svg](controls.svg) | `button_{normal,hover,pressed,disabled,selected,focus}.png` 256 × 96、`panel.png` 128 × 128 | 按钮左右各切 64，上下各切 36。目标边角宽不超过按钮宽的 1/4、高的 2/3，边角高取按钮高的 3/8。面板四边各切 48。 |
| [icons.svg](icons.svg) | `icons/*.png` 19 张 128 × 128 图标 | 以图层 ID 命名，独立方形透明画布。 |
| [raster/stats_sheet_master.png](raster/stats_sheet_master.png) | `stats/*.png` 6 张 128 × 128 属性图标 | 厚涂浮雕玄铁古金材质：力量战剑红晶、智慧星轨紫晶、攻速三连疾刃、防御玄铁棱盾、急速古铜沙漏、移速玄银翼刃（原矢量稿保留于 `stats.svg`）。 |
| [inventory.svg](inventory.svg) | `inventory/*.png`、`../sprites/tooltip/astral/*` | 槽位 18 × 18、人物台 28 × 40，均以 4 倍导出。物品提示采用原版九宫格，逻辑宽高 48，左右切 12、上切 23、下切 11，保留文字四周原有 12 单位边距。 |
| [raster/starfield_master.png](raster/starfield_master.png) | `starfield.png` 1920 × 1080 | 厚涂星穹观测台与悬浮仙阁场景底画，用于加载页、连服页及角色舞台陈列台（原矢量稿保留于 `starfield.svg`）。 |

## 场景底画

[美术交接原图](https://github.com/xOyMoveO/MYRIAD/tree/b8f1a2ef49dda7bc6c938c30376730807893569f/art_source/interface/art)中的 `title`、`lobby`、`lane`、`thunder` 各为 1672 × 941，原文件兼作运行资源。它们仅包含场景美术。主菜单与大厅的三人和环境已合成，独立角色与环境的 3840 × 2160 母版仍待制作。主菜单窄窗优先保留右缘，大厅锤头占至宽 74%，右侧菜单应尽量从 75% 开始。

## 字体

完整版权声明、来源版本及各家族 OFL 1.1 见[资源许可记录](../../src/main/resources/META-INF/licenses/astral-sources.txt)。字标中的「万象」采用 Ma Shan Zheng，英文采用 Cinzel 550，轮廓已保存在 SVG 中。制作字标的两个上游 TTF 文件 SHA-256 分别为 `6d2546bb189c732a8ca29af9e22457b152387d158aa459e4ac2ce1e51788b7fb`、`f4d83d34d1f6c741193e4acf4b3dff9531e5a67b6aa65228d00a7db72a4e0f34`。

界面标题、正文、数字与提示沿用当前游戏语言默认字体。静态字体子集仅供离线素材和结算卡图片导出，中文清单见 [characters.txt](characters.txt)。

## 复现

仓库根目录执行。SVG 导出使用 librsvg 的 `rsvg-convert`，基于 2.63.4 生成。渲染库或编码版本不同可能改变 PNG 字节。可用 `--art <art_source/interface/art>` 从无损交接母版重新核对并导出底画（脚本会自动调用 `uv run tools/fabric/mod_size.py optimize-png` 生成运行版 PNG8），未指定时核对当前运行资源的固定摘要。

```sh
python tools/ui/export_astral.py
python tools/ui/export_astral.py --check
uv run tools/ui/prepare_astral_fonts.py --download
```

字体脚本只在传入 `--download` 且缺少对应文件时下载上游字体。也可按脚本列明的文件名自行放入本目录下的 `build/`，随后离线生成。新增文案后可用 `--refresh-characters` 从语言资源、角色定义和客户端源码刷新字表。生成后应复核新增的汉字、备用字体、浅色和深色背景以及缩放后的界面。

## 界面实机对照

以下为合成世界中的开发客户端画面。尺寸以帧缓冲像素计，GUI 数字为游戏内界面缩放。

| 入口 | 简体中文 | English |
| --- | --- | --- |
| 启动与地形 | [启动](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/interface/startup.jpg) · [区块加载](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/interface/terrain.jpg)（1708 × 960，GUI 3） | — |
| 训练场选择朔，按 C 后悬停肖像 | 1708 × 960，[GUI 2](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/interface/zh-shuo-2.jpg) · [GUI 3](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/interface/zh-shuo-3.jpg) | [1920 × 1080，GUI 2](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/interface/en-shuo-2.jpg) |
| 暂停菜单 | [1708 × 960，GUI 2](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/interface/zh-pause.jpg) | [1920 × 1080，GUI 2](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/interface/en-pause.jpg) |
| 直接选择 | [界面画质，GUI 3](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/interface/theme-zh.jpg) | [图鉴筛选，GUI 2](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/interface/archive-en.jpg) |

## 动效和连接页核对

[聚合](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/motion/opening-51.jpg) · [标题过渡](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/motion/opening-150.jpg) · [轻量设置](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/motion/settings-lite.jpg) · [正在连接](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/motion/connecting.jpg) · [连接被拒](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/motion/failure.jpg) · [长文本布局](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/motion/long-error.jpg)

以上为原生客户端截图的缩小预览，不在运行包内。片头取自重播。连接页由本机回环端点保持握手，关闭端点后连接会被拒绝。最后一张用 35 行测试文字验证 320×240 逻辑尺寸下的滚动区域和返回、重试入口。真实拒绝信息与合成布局分别取证。

## 菜单控件核对

[鼠标悬停单人](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/menu/hover.jpg) · [键盘聚焦多人](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/menu/focus.jpg) · [多人安全提示](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/menu/multiplayer.jpg) · [服务器列表](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/menu/servers.jpg) · [单人暂停](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/ui/preview/menu/pause.jpg)

主菜单的两个输入状态均在 1920 × 1080、GUI 3 下采集。多人页使用空服务器列表，暂停页使用合成单人世界，举报入口因没有其他玩家而禁用。
