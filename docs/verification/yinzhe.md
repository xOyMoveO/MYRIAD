# 万蛊之主 · 殷蛰（`yinzhe`）开发精修与交付验收

对应角色策划规格 [docs/design/殷蛰.md](../design/殷蛰.md)（v1.0 · 26 章开发规格，Issue `#382`），在分支 `feat/382-yinzhe` 完成机制补全、模型零共面重建、ADR 0009 第一人称运动学升级、5 张专属高清分层特效贴图与空间几何、HUD/头顶血条/悬停卡完善及全链路自动化与隔离双端采集，正式接入 19 英雄 / 152 候选技能阵容（联机协议 `56`）。

## 子母连心回归

运行 `python tools/fabric/run-ci-gametests.py --offline yinzhe_arts`。检查 5、10、15 层的扩散顺序、隔墙阻挡、净化后的分档冷却、禁止递归与 14 层上限。检查单人回复、四人毒发按三人封顶、朝宗的范围和回春加成、普攻与技能共用共鸣冷却，以及噬心锁定后受控仍能引爆母蛊并额外传播 2 层。普通和减动效分支都需产生有效几何。实机另查感染计数、三虫环绕、传毒与回春方向。

## 本轮精修与问题闭环

- **机制与策划规则对齐（`GuState`、`Venom`、`YinzheRework`、`GuBeetle`）**：
  - **待蜕触发覆盖全主动命中**：抽取 `consumeReadyTransform(...)`，修复此前仅普攻/Q/E₁ 触发变身、W 点按抽取与 R₁ 万蛊噬心无法消耗 100 蛊化待蜕态的缺口；保留「达到 100 的那一击不自触发」。
  - **W 驭蛊（点按 / 长按 0.35 秒 / 潜行）**：修正长按蛊索弹道速度为精确 `20 格/秒`（`1.0 / HeroProjectileTuning.SPEED`），发射时支持实时瞄准合法 ≥10 层目标；牵引改为 4 刻墙体碰撞步进（`noCollision`），尊重 `g1_unstoppable` / `g1_control_immune` / `KnockbackBuffer.allow` 且距施法者 1.35 格处止步零越位；补齐潜行点按母蛊宿主查看剩余秒数（不耗蓝、不进冷却）。
  - **R₁ 万蛊噬心与战斗蛊虫**：起手检查 5 格距离、视野和至少 5 层毒。成功锁定后立即扣蓝、进入正常冷却并消耗毒层，9 个行动刻后按锁定层数引爆原宿主。净化、离开视野、超出距离或施法者受控均无法取消引爆。`GuBeetle` 升级为固定朝向 `1.55×` 缩放母蛊模型并朝猎物转向扑咬，击杀原宿主返主回血 15% 已损生命并绘金丝回流线。
  - **R₂ 万蛊朝宗与被动Ⅱ 子母连心**：按第 10、13 节实现虫群每轮快照（`preInfected` + `roundSpreadReceivers`）禁止同轮递归传播，独立维护每宿主 2 秒（40 刻）朝宗传播冷却；R₂ 已变身开大按 `剩余秒数 / 6` 折算入场蛊化比例；修复被动Ⅱ 多目标持续产能加成（按多余英雄数 +10%/名，上限 +20%）；区分玩家直击、朝宗直击与子蛊传染的母蛊成熟上限。
  - **E₂ 蜕壳与全技能动作同步**：破盾散蛊补齐 `hasLineOfSight` 与子蛊轨迹线及爆裂音效；普攻四连与全技能接入 `WeaponPosePayload` 动作关键帧与命中 `MARK_TICK` 顿挫回执，同步驱动第一与第三人称挥击姿态。
- **零共面模型、服饰外观开关与头像精修（`build_yinzhe.py`、`HeroGarbRenderer`、`ClientPreferences`）**：
  - 修复此前 10 个模型合计 145 处共面重叠，全套 15 个模型（`qianya`、`qianya_open` 及 13 个 `yinzhe_garb_*`）全部通过 `check_coplanar.py --strict`（**0 共面重叠**）；武器 `qianya` / `qianya_open` 独立迁移至 `512×512` 专属各面绘制贴图 `textures/item/qianya.png`（[paint_qianya.py](../../tools/assets/weapons/paint_qianya.py)），13 个服饰部件继续共用 `textures/item/yinzhe_garb.png` 并移除旧 `yinzhe_chitin.png`。
  - 衣装图集改为 256 × 256，同一材料的六个面采样同色区域，按面宽高分配 UV。袖口、裙摆和鞋面补齐覆盖，见[训练场正面截图](https://github.com/xOyMoveO/MYRIAD/blob/8bbd6105992b5365244b1758dfc52e4f5ed2ee4b/art_source/yinzhe-gu/client/robe.png)。
  - 重做头冠发壳、前额发带、两侧垂发与右眼半面具/弯曲头角；四条虫肢模型居中对称重建并移除偏航不对称，蛊化期王蛊悬升至头顶上方，母蛊寄生宿主改附于右肩上方增强正面与背面辨识度。
  - 接入 `ClientPreferences.Option.YINZHE_COSMETICS`（视觉设置第 2 页开关与中英文词条）、`HeroGarbMotion` 移动惯性联动及 `HeroGarbRenderer.yinzheDynamicQuads(...)` 动态光效层。
  - 清理 `textures/gui/sprites/portraits/yinzhe.png` 羊皮纸底色与参考圆线，替换为暗夜南疆青靛渐晕背景以融入圆形金框头像。
- **第一人称千牙运动学重构（`QianyaView`、`WeaponBodyPose`、`RivetWorldRollMixin`）**：
  - 按 ADR 0009 与 `myriad-firstperson-animation` 重构为 6-DOF 连续位姿混合（2.8 刻平滑过渡零瞬跳），为四连击、Q₁/Q₂、W 蓄力/抽取、E₁/E₂、R₁/R₂ 提供独立招式曲线与第一人称虫刃拖尾光带。
  - 接入带陈旧回执围栏（`contactFence`）的本地视觉顿挫（≤150 ms，遵守 `HIT_STOP` 开关）、仅作用于世界的镜头微滚转（≤0.72°，实时衰减，支持 `-Dmyriad.yinzheCameraStrength=0..1` 与 `CAMERA`/`reducedMotion`）、正缩放矢状面左主手镜像（`left.x = -right.x`，四元数 `(w, x, -y, -z)`）以及张口露芯+幼蛊爬脊的 `V` 键专属检视动画。
- **专属高清分层三维特效（`generate_yinzhe_vfx.py`、`GuLayers`、`AbilityVfxMaterials`）**：
  - 新增 5 张 256×256 真透明 2D 特效贴图（`yinzhe_slash`、`yinzhe_thread`、`yinzhe_sigil`、`yinzhe_burst`、`yinzhe_swarm`），注册于 `AbilityVfxMaterials`（索引 156–160）与 `particles/ability_mesh.json`，并将主题 `18` 独立路由至 `GuLayers.build(...)`，移除默认通用几何柱体与占位十字草片回退。
  - 覆盖双面倾斜锯齿刃弧与 Q₁ 外圈提示弧、W 长按 3D 棱面蛊钩弹体与双层金紫蛊丝、E₂ 低挂半透虫甲弧片（零第一人称视角遮挡）、R₁ 收缩品红金巫纹预警与破茧冲击波、R₂ 持续双层南疆巫阵与外环虫群旋涡，全部支持 `reducedMotion` 简化分支。
- **HUD、头顶血条预警与悬停卡完善（`EnemyHealthBars`、`HudOverlay`、`CombatHudRoleStatus`、`metrics.json`）**：
  - `EnemyHealthBars` 为敌方目标头顶绘制彩色毒层徽标（`N/15`、`✦15` 精确位于名称与数值上方无重叠）及 10 层以上致死跳伤双侧亮框；`HudOverlay` 为受毒濒死受害者提供遵守 `VIGNETTE`/`FLASH_LIMIT` 的边缘紫红脉冲提示。
  - `CombatHudRoleStatus` 接入殷蛰 5 技能槽位叠层（Q₂/E₁ 续按条、W 动作指示与长按蓄力条、E₂ 虫甲余时条、R₁ 锁定就绪框）与紧凑单行合并状态栏；`metrics.json` 与双语文案补齐 8 个候选技能的逐阶数值与实算伤害段。

## 自动化验证（客观通过）

| 检查项 | 命令 | 结果 |
| --- | --- | --- |
| 15 模型严格零共面导出 | `python tools/assets/models/build_yinzhe.py` | PASS（15/15 模型 0 共面重叠） |
| 平衡快照与正式发行构建 | `.\gradlew.bat --offline exportBalanceSnapshot build` | PASS（19 角色、152 候选技能，快照 `a9a2f91bbfd8e77753a27b680cf71f4403a9846ee7a01d47fa0ba7ab7d7e2c28`，`6_myriad.jar`） |
| 确定性快检与发行包校验（9 项） | `python tools/fabric/verify-fast.py --jar build/libs/6_myriad.jar` | 9/9 PASS（资源、技能图标、命名空间、文档、全库模型 0 共面、术语、脚本路径、平衡覆盖、协议 `56`） |
| 物理客户端客观断言（含服饰与 30/60/120 fps 门禁） | `.\gradlew.bat --offline runGameTestClient -PmyriadGameTests -PmyriadClientChecksOnly` | PASS（`47,544` 项断言全部通过；其中 `hero_garbs` 含殷蛰 13 部件、外观开关、动态光效与千牙 30/60/120 fps 有限性/近裁剪/准星留白/左主手矢状面镜像/陈旧回执围栏） |
| 殷蛰专项 GameTest | `python tools/fabric/run-ci-gametests.py --offline yinzhe_arts` | PASS（`12.96s`，覆盖八构筑 20 点、Lv20 曲线、毒钟与 2/2/2/3 衰减、9 层留 1 血、双殷蛰隔离与净化 2 秒保护、潜行转移边界、召唤物上限 5、待蜕变身与减伤取高、E₂ 弃盾、R₂ 余时折算与多母蛊、死亡残毒与清理、战斗蛊虫清理、`GuLayers` 几何及实机 Q₁ 外圈三层） |
| 受影响汇总 GameTest 回归 | `python tools/fabric/run-ci-gametests.py --offline roster_delivery first_group training_ui vfx_lifecycle_visibility qinuo_orbit` | 5/5 PASS（19 角色选角与 BP、152 技能悬停卡、成长、特效生命周期及奇诺回归） |

> 注：`myriad:damage_growth` 中 `luoxia_feather_burst segment 1 rank 2` 存在与主干基线 `1ff25d48` 相关的既有断言偏差（`expected 43.0 got 34.0`），与殷蛰改动无关，本轮未改动落霞逻辑。

## 隔离双端实机采集（供人工复核）

通过 `tools/mcpfabric/dev-session.py up --mode duo --arena 3v3` 驱动独立服务端 + `pilot` + `observer` 双真实 Minecraft 26.3 客户端执行 `tools/mcpfabric/yinzhe-combat-check.py` 原生键鼠演练，结束后执行 `dev-session.py down` 并确认 `ownedPids` 与 `heldInputs` 归零：

- **最新采集归档**：`outputs/yinzhe-382/20261227-010223/`（含 `states.json` 与 22 张双端截图：`ready`、`inspect`、`sweep`、`drain`、`shell`、`hive`、`rest`、`mother`、`hook`、`pounce`、`devour`）。
- **客观实测读数**：Lv20 满蓝 `1025.0`、Q/W/E/R 耗蓝与冷却扣减一致、W 长按 11 刻蛊索将观察者由 `z = 3.600` 稳定牵引至 `z = 2.718`（距殷蛰 `z = 1.368` 精确止步 `1.35` 格零越位）、R₁ 扑击后锁定引爆生效、无进程残留。

## 待人工试玩与观感确认

> 以下主观体验与细部观感项依项目规范须由真人实机试玩确认，自动化测试与截图不替代人工签发：

- 第一人称千牙四连击、命中顿挫（45–110 ms）、镜头微滚转、左主手镜像与 `V` 键幼蛊爬脊检视的实际手感、节奏与对比度。
- 第三人称造型细节（含 Alex/Steve 默认测试皮肤下两侧 1px 鬓角边缘的微调需求、E₂ 蜕壳虫甲弧片在第三人称近景下的轮廓亮度，以及战斗动作转身时的四背肢与王蛊观感）。
- 9 条自定义音效在连招、母蛊成熟、抽取与万蛊朝宗叠播下的听感与响度平衡。
- 樱隙前线 3v3 / 5v5 实战中八套构筑的强度曲线（前期 6–8 秒 / 中期 4–6 秒 / 后期 3–5 秒成母蛊节奏、1/2/3 宿主回复上限与反制窗口可读性）。
