# 万象 · 十一类页面底图

[打开离线画板](index.html)可切换十一类主题、单人天刑、轻量与缺图。画板采用 3840 × 2160 的可编辑 SVG 图层，直接引用仓库内的 PNG。改动画板的配色、纹理、装饰或透明度时，同步 [PageArt](../../../src/main/java/com/myriad/client/gui/polish/PageArt.java)。画板按固定比例预览，游戏随实际窗口裁切。底画按下表原始尺寸复用，4K 指合成画布尺寸。独立角色原稿和分享图输出分别由角色档案与分享功能提供。

## 图层与裁切

由后向前绘制墨青底、场景、分主题遮罩、装饰和四边阅读区。页面在最前方绘制人员、数据和控件。16∶9 参考画面中，顶部 25% 压暗，底部从 55% 高度向下渐暗，两侧各占 38% 的渐变区。数据页的整幅遮罩至少 80% 不透明。宽屏的操作区保持居中，背景按原比例延展。4∶3 窗口从两侧等量裁切，地台锚定在高度 72%。人物原画在超宽屏保持全高，向两侧过渡至深靛底。动态人物及文字由页面另行布局，重要读数放在有实底的面板上。

| 页面 | 高清图层与装饰 | 轻量静态图 |
| --- | --- | --- |
| 大厅 LOBBY | 浮城星台，中央开放给真实队伍。单人展示可指定天刑 | 浮城、墨青遮罩 |
| 档案 ARCHIVE | 星阁、青玉装订线 | 浮城、靛紫遮罩 |
| 角色 HERO | 星台与角色层分开。单人展示可指定天刑 | 浮城、紫色遮罩 |
| 人机 AI | 星台叠透视沙盘网格，无席位、标记或地图数据 | 浮城、深青遮罩 |
| 训练 TRAINING | 兵线远景与低亮度演武晶徽 | 浮城、深青遮罩 |
| 完整界枢 HUB | 星轨、灵能晶徽 | 浮城、墨青遮罩 |
| 设置 SETTINGS | 深色玻璃，遮罩约 89%，无叠加装饰 | 同高清 |
| 战绩 REPORT | 暮色廊桥、卷宗装订线 | 浮城、深靛遮罩 |
| 胜利 VICTORY | 星河、金色地平线 | 浮城、暖金遮罩 |
| 失败 DEFEAT | 暮色廊桥、深蓝遮罩 | 浮城、深蓝遮罩 |
| 最佳 HONORS | 星台、淡金舞台光，单人展示可指定天刑 | 浮城、暖靛遮罩 |

## 素材与授权

底画由万象项目提供，新增遮罩、裁切参数和构图图层由本项目制作。[项目许可范围](../../../src/main/resources/META-INF/LICENSE-SCOPE.txt)保留原创美术权利。[美术来源记录](../../../src/main/resources/META-INF/licenses/astral-sources.txt)和[星穹素材说明](../../ui/README.md)列出原始交接信息。以下运行路径均相对 [textures/gui](../../../src/main/resources/assets/myriad/textures/gui/)，沿用同一资源文件，不另存运行副本。

| 运行路径 | 尺寸 | 源稿及用途 |
| --- | --- | --- |
| [astral/starfield.png](../../../src/main/resources/assets/myriad/textures/gui/astral/starfield.png) | 1920 × 1080 | [浮城星台母版](../../ui/raster/starfield_master.png)，默认底景与轻量底图 |
| [astral/loading_crystal.png](../../../src/main/resources/assets/myriad/textures/gui/astral/loading_crystal.png) | 1408 × 1408 | 透明晶徽原件，训练与完整界枢的低亮度装饰 |
| [astral/thunder.png](../../../src/main/resources/assets/myriad/textures/gui/astral/thunder.png) | 1672 × 941 | [交接原件](https://github.com/xOyMoveO/MYRIAD/tree/b8f1a2ef49dda7bc6c938c30376730807893569f/art_source/interface/art)，仅限主动指定单人天刑 |
| [astral/lane.png](../../../src/main/resources/assets/myriad/textures/gui/astral/lane.png) | 1672 × 941 | 同批兵线原件，用于训练背景 |
| [lobby/background.png](../../../src/main/resources/assets/myriad/textures/gui/lobby/background.png) | 960 × 540 | [廊桥运行原件](https://github.com/xOyMoveO/MYRIAD/blob/e0cde428ae02a5044b2b83b45ee025dd11ca32a6/src/main/resources/assets/myriad/textures/gui/lobby/background.png)，用于战绩、失败背景 |

[设计参考 01–12](https://github.com/xOyMoveO/MYRIAD/tree/61dea8c17f324160cb954e8b429213b4cb2350cc/art_source/interface-polish)仅供核对布局与层次。多人稿里的三名角色已合在底画中，实际展示共用无人星台。原稿、离线画板、评审图和实机截图均留在发行包外。

## 接入与回退

- 页面显式持有一个 `PageArt`，绘制时先调用 `draw`，在 `removed()` 调用 `close()`。单人专属原画通过 `drawHero` 显式选用，返回 `false` 时由页面绘制模型或立绘。多人始终使用 `draw`。
- 轻量万象、原版模式或极简画质只用已载入的静态星台。星台不可用则保留不透明渐变和四边遮罩。缺失的晶徽直接跳过。背景层不控制输入、动作或资格。
- [PageTexture](../../../src/main/java/com/myriad/client/gui/polish/PageTexture.java)仅异步读取当前候选底画。载入期间及出错时使用星台。同页最多持有一张额外纹理，取帧时上传，切图、关闭、转轻量或资源重载时释放。启动页持有的星台和晶徽始终由游戏纹理管理器负责。
- [PageArtChecks](../../../src/gametest/java/com/myriad/client/gui/polish/PageArtChecks.java)验证素材头、裁切、轻量分支和过期工作。另在实际客户端开启两个使用不同底图的页面，分别切换轻量、窗口宽高及资源重载，核对前景读数、人物完整性和显存释放。移除页面对 `PageArt` 的调用可单独回退底图，不涉及协议、存档或偏好迁移。
