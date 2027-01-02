# Mod 体积审计与资源优化指南

本手册用于长期控制发行包 `6_myriad.jar` 的体积。每当新增可玩角色、皮肤/武器贴图、战斗特效、界面底画、小地图或音频资源时，按本指南执行审计与优化，避免包体回弹，同时保证画质、听感、玩法与所有 GameTest 断言不受影响。

相关工具与配置：

- 统一入口：[mod_size.py](../../tools/fabric/mod_size.py)（PEP 723 脚本，使用 `uv run` 自动拉起依赖，无需手动装系统二进制）
- 声明式策略与预算：[mod_size_policy.json](../../tools/fabric/mod_size_policy.json)
- 离线单元测试：[test_mod_size.py](../../tools/fabric/test_mod_size.py)
- 界面与语音母版导出：[prepare_interface.py](../../tools/audio/prepare_interface.py)、[export_astral.py](../../tools/ui/export_astral.py)、[frontline_minimap.py](../../tools/arena-check/frontline_minimap.py)

---

## 1. 常用命令（新增内容标准工作流）

### 1.1 审计当前包体与基线对比

```sh
# 1. 构建最新发行 JAR
bash ./gradlew jar

# 2. 查看按扩展名、目录、重复文件与源码卫生汇总（可导出 JSON 供前后对照）
uv run tools/fabric/mod_size.py audit --jar build/libs/6_myriad.jar --source --json build/reports/mod-size.json

# 3. 与旧基线对比体积变化
uv run tools/fabric/mod_size.py audit --jar build/libs/6_myriad.jar --compare <baseline.json>

# 4. 校验体积与资源卫生预算（不透明 RGBA、冗余元数据、超大图标/卡片、未引用音频、高码率 BGM、残留源稿）
uv run tools/fabric/mod_size.py check --jar build/libs/6_myriad.jar
```

### 1.2 优化新增或修改的贴图（PNG）

```sh
# 仅针对本次新增/改动的目录或文件先试跑并生成 1:1 + 8x 放大差异对照图
uv run tools/fabric/mod_size.py optimize-png --dry-run \
  --visual-diff build/reports/png-diff \
  src/main/resources/assets/myriad/textures/<新增目录或文件>

# 视觉与 PSNR/SSIM 指标无异常后写回（幂等：重复运行不会对已量化 PNG8 二次有损编码）
uv run tools/fabric/mod_size.py optimize-png \
  src/main/resources/assets/myriad/textures/<新增目录或文件>

# 若只需要 100% 比特无损（剥离无用元数据 + Opaque RGBA 转 RGB + OxiPNG）
uv run tools/fabric/mod_size.py optimize-png --lossless-only <路径>
```

### 1.3 优化新增或修改的音频（OGG）

- **有 FLAC 无损母版的界面音乐、司仪播报与双语角色语音**：优先修改 `art_source/interface-audio/` 母版后运行 `uv run tools/audio/prepare_interface.py`（直接从无损 FLAC 按 48 kHz 导出，零二次转码损失），再用 `--check` 校验时长、峰值、RMS 与事件映射。
- **独立 BGM 或高码率音效**：

```sh
# 试跑查看拟优化文件与响度偏差
uv run tools/fabric/mod_size.py optimize-ogg --dry-run src/main/resources/assets/myriad/sounds/<路径>

# 执行写回（幂等：已低于码率门槛的文件自动跳过，不会重复有损转码）
uv run tools/fabric/mod_size.py optimize-ogg src/main/resources/assets/myriad/sounds/<路径>
```

### 1.4 配套资产导出脚本同步

以下导出工具已接入同一体积策略，重新生成对应资产时会自动保持压缩与校验一致：

- 界面底画与 SVG 控件：`python tools/ui/export_astral.py --check`（从 `art_source/interface/art/` 还原并重新压缩时附加 `--art art_source/interface/art`）
- 樱隙前线小地图底图：`uv run tools/arena-check/frontline_minimap.py --world <只读存档> [--check]`
- 技能图标与头像审核：`tools/ui/package_branch_skill_icons.py`、`tools/ui/package_character_portraits.py`、`python tools/ui/check_skill_icons.py`

---

## 2. 策略规则与安全不变量

[mod_size_policy.json](../../tools/fabric/mod_size_policy.json) 按路径自上而下匹配，所有优化受以下硬不变量保护：

| 维度 | 强制护栏 | 原因 |
| --- | --- | --- |
| PNG 色彩通道数 | OxiPNG 固定 `grayscale_reduction=False` | 防止灰度图降为单通道导致 Java `ImageIO.getColorModel().getNumColorComponents() == 3` 断言失败 |
| Alpha 通道契约 | 校验精确 PNG `IHDR`/`tRNS` 块；全不透明（`min_alpha == 255`）转不透明 RGB/PNG8，含透明像素必须保留透明通道；`particle/vfx/*.png` 另启用 `preserve_alpha_channel: true` 以保留原本含 Alpha 通道的不透明粒子模型图 | 满足 `ShuoChecks`、`HanzeFlipbookChecks`、`ElementVfxChecks`、`PolishControlChecks` 等测试对 `hasAlpha()` 的双向断言 |
| 透明边缘防黑边 | OxiPNG 固定 `optimize_alpha=False`；VFX 与物品图集开启 `protect_alpha_bleed`，若邻接可见像素的 `alpha==0` 像素 RGB P95 > 16（存在刻意溢色防双线性黑边），自动跳过 PNG8 并回退纯无损 | 保护 `yike_hd_*`、`jie_*`、`sky_helios.png` 等半透明边缘双线性采样无暗边 |
| PNG8 质量与收益门槛 | `libimagequant` 量化后在黑/白双底合成下同时计算 PSNR、平均 SSIM 与 Alpha SSIM；未达标或相对无损版节省不足 15% 时自动回退无损 | 避免为微小收益牺牲视觉平滑度，杜绝明显色带 |
| 幂等性 | PNG8 对已是调色板模式（`mode == "P"`）的文件仅做无损优化；OGG 仅处理高于码率门槛且节省 ≥15% 的文件 | 反复执行不会触发多代有损劣化 |
| 音频采样率与响度 | 保留原始 48 kHz / 44.1 kHz 与声道数；分块写入 `SoundFile` 避免长曲目 `libsndfile` 缓冲区溢出；校验时长偏差 ≤0.02s、峰值 <0.98、`|ΔRMS| ≤ 0.5 dB` | 保持语音高频齿音与既有 48 kHz GameTest 断言 |
| 构建期 JSON 精简 | `build.gradle` 在 `processResources` 阶段剥离 `assets/**/*.json` 与 `data/**/*.json` 字符串外空白，排除 `**/blockbench/**` 与 `**/*.spec.json`，不动 `myriad/worlds/*.json` 与仓库源码 | 保持 Git 源码可读与中文原样 UTF-8，同时减少打包体积与运行时解析开销 |

---

## 3. 首批优化实测记录（Issue #654）

基线版本：`origin/main`（`de39151e`），工具链 Java 25 / Fabric Loom `1.18.4` / MC `26.3`。

### 3.1 `build/libs/6_myriad.jar` 前后对照

| 类别 | 优化前（JAR 占用） | 优化后（JAR 占用） | 变化 | 说明 |
| --- | ---: | ---: | ---: | --- |
| `.png` 贴图 | 93.71 MiB（754 个） | 27.18 MiB（753 个） | **-66.53 MiB（-71.0%）** | 移除废弃 `mode_ai.png`（2.03 MiB）；345 张纯无损（含 13 张保留 Alpha 通道的 `particle/vfx/` 模型图）、304 张过门 PNG8、5 张大厅模式卡按 ≤230px 渲染上限缩至 768px + PNG8 |
| `.ogg` 音频 | 28.66 MiB（720 个） | 20.78 MiB（714 个） | **-7.88 MiB（-27.5%）** | 清理 6 个未引用 `hanze_*.ogg`；280 份界面/双语语音由无损 FLAC 母版按 48 kHz 重导（音乐 `cl=0.70`、语音 `cl=0.80`、UI 音效 `cl=0.65`）；58 份独立 BGM/高码率音效按 `cl=0.70` 优化 |
| `.json` 资源 | 1.76 MiB（原始 18.96 MiB） | 1.58 MiB（原始 10.37 MiB） | **-0.18 MiB（原始 -8.59 MiB）** | `processResources` 构建期去空白 + 排除误打包的 `models/blockbench/hanze_ice_spike.spec.json` |
| `.ttf` 字体 | 0.65 MiB（3 个） | 0.00 MiB（0 个） | **-0.65 MiB（-100%）** | 移除已在 #442 停用的 `astral_{heading,body,digits}.{ttf,json}`（运行期统一继承游戏默认字体） |
| `.class` / 内置世界 `.zip` / `.nbt` / 其它 | 11.80 MiB | 11.79 MiB | -0.01 MiB | 未改逻辑、玩法与内置地图字节契约 |
| **总计 `6_myriad.jar`** | **136.58 MiB（143,210,350 B）** | **61.33 MiB（64,304,938 B）** | **-75.25 MiB（-55.10%）** | **构建、快检、客户端 365,341 项断言与 3D 渲染烟测全通过；二次运行 PNG/OGG 变更数均为 0** |

### 3.2 PNG 分项优化与视觉门禁摘要

| 策略分组 | 数量 | 优化前 | 优化后 | 净节省 | 最低 PSNR / SSIM（量化项） |
| --- | ---: | ---: | ---: | ---: | --- |
| `skill_icons`（256×256 不透明） | 190 | 25.62 MiB | 7.21 MiB | -18.41 MiB | 30.7 dB / 0.9482（高彩棱镜图标；中位 ~39 dB / 0.988） |
| `lobby_mode_cards`（1254→768px） | 5 | 12.76 MiB | 1.58 MiB | -11.18 MiB | 32.7 dB / 0.9526 |
| `astral_scenes`（原分辨率保留） | 5 | 12.92 MiB | 3.69 MiB | -9.23 MiB | 31.2 dB / 0.9161（无损母版保留于 `art_source/`） |
| `large_vfx_atlases`（含溢色与 Alpha 保留保护） | 173 | 14.73 MiB | 5.27 MiB | -9.46 MiB | 37.1 dB / 0.9801（`yike_hd_*`、`jie_*` 保持无损，13 张模型图保留 Alpha） |
| `minimap_maps`（原分辨率保留） | 6 | 7.25 MiB | 2.36 MiB | -4.89 MiB | 40.7 dB / 0.9886 |
| `large_item_atlases` | 117 | 5.74 MiB | 1.84 MiB | -3.90 MiB | 43.5 dB / 0.9952 |
| `skill_choice_tooltips` | 23 | 3.69 MiB | 1.13 MiB | -2.56 MiB | 36.0 dB / 0.9806 |
| `gui_backgrounds_and_tutorials` | 11 | 3.32 MiB | 1.27 MiB | -2.06 MiB | 37.5 dB / 0.9730 |
| `hero_portraits`（256×256 不透明） | 20 | 2.52 MiB | 0.76 MiB | -1.75 MiB | 36.6 dB / 0.9816 |
| `astral_loading_crystal`（1408×1408） | 1 | 1.43 MiB | 0.29 MiB | -1.14 MiB | 39.9 dB / 0.9892 |
| `polish_buttons`（2000×1344） | 1 | 0.83 MiB | 0.26 MiB | -0.57 MiB | 41.4 dB / 0.9831 |
| 其它（`environment`、默认无损、SVG 固定项） | 201 | 1.84 MiB | 1.62 MiB | -0.22 MiB | 纯无损 / 未改 |

### 3.3 经实验放弃或刻意保留的项

| 候选项 | 实测结论 | 放弃 / 保留原因 |
| --- | --- | --- |
| 语音降采样至 24 kHz | 相比 48 kHz `cl=0.80` 仅多省 ~1.5 MiB | 24 kHz 奈奎斯特上限 12 kHz，会截断播报与部分角色 12–13 kHz 齿音泛音并打破全项目 48 kHz 统一约束，收益不足以抵消听感风险 |
| 重压缩内置世界 `.zip`（`star-dome-3v3-1v1.zip`、`arena.zip`） | Deflate-9 仅省 <5 KiB | 收益可忽略，且会改动地图发布 SHA-256 校验契约 |
| JAR `.class` 强行 Zopfli / Deflate-9 重打包 | Deflate-9 仅省 20.7 KiB | 相对 61 MiB 包体收益 <0.04%，且会拖慢增量构建 |
| 量化 `sky_helios.png`、`yike_hd_*`、`jie_*` | `alpha==0` 边缘像素 P95 RGB 为 121–255 | 属于刻意溢色防双线性黑边贴图，强制保持纯无损 |
| 重编码 `export_astral.py` 的 50 张小 SVG 导出图 | 总体积仅 0.57 MiB，重压预计仅省 ~60 KiB | 保持 `python tools/ui/export_astral.py --check` 零额外依赖逐字节通过 |
| 缩小 `loading_crystal.png`（1408×1408） | PNG8 已压缩至 292 KiB（-80%） | 保留原生 1408px 清晰度，避免高分屏大尺寸晶徽变糊 |
| 合并跨图集重复文件（如 `item/red_thread.png` 与 `particle/vfx/opera_steel.png`） | 首批未改；第二批通过 `VfxSheetLayers` 解决 | 首批未引入独立粒子层；第二批改为粒子直接按需复用 `textures/item/` 原图后已无重复副本 |

---

## 4. 第二批优化：模型、材质图集与运行时 GPU 显存（Issue #654 D）

### 4.1 关键工程约束与常用工具

1. **MC 26.3 `Stitcher` 填充与二次幂扩容**：MC 26.3 即使在 `mipLevel = 0` 下也固定为每张图集精灵四周加 `padding = 1`（宽高各 `+2 px`），且容器严格按二次幂扩容。大量精确二次幂尺寸（`256×256`、`512×512`、`1024×512`）进入全局图集会因 `+2 px` 边框产生严重碎片与翻倍扩容。
2. **全局图集 vs 独立懒加载**：
   - 高频复用的小控件保留在 `textures/gui/sprites/`，大型按需界面资源（`textures/gui/portraits/`、`textures/gui/skill_icons/`、`textures/gui/skill_choice/tooltip/scene/`、`textures/gui/xianxia/pick_background.png`）与大型角色专属 VFX 翻书（`textures/vfx/*.png`，经 `AbilityVfxMaterials.standaloneTexture` + `VfxSheetLayers` 渲染）使用独立按需贴图，不常驻全局图集。
   - 同时作用于手持模型与粒子网格的贴图（如 `red_thread.png`、`orbit_drones.png`、`opera_silk.png`）通过 `VfxSheetLayers` 直接复用 `textures/item/` 原图，避免双份打包与双重上传。
3. **3D 模型图集打包与隐藏面剔除**：
   - 多模型共享或高留白 3D 贴图生成器统一复用 [atlas_pack.py](../../tools/assets/models/atlas_pack.py) 的 MaxRects 二次幂紧排算法，并同步更新 `.spec.json`、`.bbmodel` 与运行时 JSON。
   - [separate_surfaces.py](../../tools/model-check/separate_surfaces.py) 已内置精确二维不透明并集遮挡隐藏面剔除（同时覆盖方块/物品 JSON 与烘焙 `vfx/*.json` 网格），并接入 `compile_roster_projectiles.py` 与单元测试 [test_surfaces.py](../../tools/model-check/test_surfaces.py)。
4. **实机显存与音频解码基准采样**：

```sh
# 在真实 MC 26.3 客户端采集图集 VRAM、热重载耗时、VFX 面数与 JOrbisAudioStream 解码指标
bash ./gradlew --offline -x downloadAssets runGameTestClient \
  -PmyriadGameTests -PmyriadClientChecksOnly \
  -PmyriadResourceAuditFull \
  -PmyriadResourceAuditOut=build/reports/resource-audit.json
```

### 4.2 实机前后实测对照（相对首批后 `origin/main` 基线）

| 指标 | 优化前 | 优化后 | 变化 | 说明 |
| --- | ---: | ---: | ---: | --- |
| **全局 GPU 图集常驻显存** | **540.03 MiB** | **164.03 MiB** | **-376.00 MiB（-69.63%）** | 实机 MC 26.3 `TextureManager` 实测（含全部 12 张全局图集） |
| `minecraft:particles` 图集 | 8192×8192×1（256.00 MiB） | 4096×4096×1（64.00 MiB） | **-192.00 MiB** | 焚诀 8× 整倍像素表与岑渡 4× 整倍像素表还原原生尺寸、去除 8 张废弃 `frost_hd_*`、战魂 4×1 改 2×2、7 张对称全透明边带裁剪（配合 `vTrimScale`）、33 张大型角色翻书改 `VfxSheetLayers` 独立懒加载、3 份重复模型粒子贴图直接复用 `item/` 原图 |
| `minecraft:gui` 图集 | 8192×4096×1（128.00 MiB） | 2048×1024×1（8.00 MiB） | **-120.00 MiB** | 190 技能图标、20 头像、20 悬停场景与 `pick_background` 迁出 `gui/sprites/` 为独立按需纹理；清理 14 张废弃 UI 切图；`combat_hud.png` 裁掉全透明空白区（`1024×1024 → 768×320`） |
| `minecraft:items` 图集 | 8192×4096×1（128.00 MiB） | 4096×4096×1（64.00 MiB） | **-64.00 MiB** | 奇诺 4 态步枪+弹匣共用 1 张 `512×512` 贴图；双生 `red_thread` 拆带重排至 `1024×512`（零像素差）；云铸峡/天都 18 模型去重紧排；补给 3D 图集缩至 `256×64`；4 把高留白经典武器缩至 `256×256` |
| 热资源重载耗时 | 3,425.12 ms | 3,069.91 ms | **-355.21 ms（-10.4%）** | 实机 `reloadResourcePacks()` 实测 |
| 烘焙 VFX 网格面数 | 14,357 quads | 13,348 quads | **-1,009（-7.03%）** | 精确对向不透明遮挡剔除（JSON 模型面数 `83,751 → 83,714`，零共面重叠） |
| 发行包 `6_myriad.jar` | 61.33 MiB（753 PNG） | 61.18 MiB（723 PNG） | **-0.15 MiB（-30 PNG）** | 清理废弃与跨目录重复贴图后包体继续微降 |
| 音频加载与解码 | 698 静态 + 16 流式 | 698 静态 + 16 流式 | 核验通过 | 0 孤儿/0 缺损；MC 26.3 `SoundBufferLibrary` 在后台 IO 线程池按需异步解码（静态 P50 `0.82 ms` / P95 `2.31 ms`，流式首块 P50 `0.43 ms`，启动仅缓存 1 份 `151 KiB`） |

### 4.3 本批经实验放弃或刻意保留的项

| 候选项 | 实测结论 | 放弃 / 保留原因 |
| --- | --- | --- |
| 将经典武器与樱隙蟹等 10 张 `512×512` 物品贴图缩至非二次幂 `508×508` 以冲刺 `items` `4096×2048` | 可再省 32 MiB | 会破坏既有经典武器与怪物贴图二次幂分辨率及 UV 精度，且 `items` 在严格二次幂下已实现 -64 MiB |
| 将 `duel_stands`（5.30s）或双语角色语音改为 `stream: true` | 可减少进入决斗时 ~497 KiB 静态缓冲 | `PanelAudioChecks` 与 `prepare_interface.py` 明确锁定为 `stream: false` 以避免长期占用 OpenAL 稀缺流式通道，且静态缓冲本身在后台线程异步按需解码 |
| 删除 `gui/minimap/maps/` 下 `_v1` / `_v3` / `_gates` 历史底图 | 可省 1.64 MiB | 已发布旧版樱隙地图存档仍通过 `myriad_minimap.json` 读取对应修订底图，且不进入全局图集（0 常驻 VRAM） |
