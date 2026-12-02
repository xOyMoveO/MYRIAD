---
name: myriad-firstperson-animation
description: >
  Design, implement, polish, and verify weapon-only first-person weapon animations and combat game
  feel in the 万象（MYRIAD） Fabric mod (com.myriad.client.firstperson, ADR 0009). Synthesizes
  MYRIAD camera-space kinematics (+X/+Y/-Z, quaternion trajectories, sagittal left-hand mirroring,
  second-order springs, local hit-stop, procedural micro-motion) with tiered game-feel feedback
  and numbered combat-animation rules, 30/60/120 fps quantitative gates, and blind A/B visual
  review. Use when creating, upgrading, or fixing first-person weapon poses, swings, thrusts,
  bows, hit-stop, camera feedback, or left-hand mirroring in MYRIAD.
---

# 万象第一人称武器动画 · MYRIAD First-Person Weapon Animation

面向《万象（MYRIAD）》Fabric 客户端纯无手第一人称武器管线（`src/main/java/com/myriad/client/firstperson/`，契约见项目 `docs/adr/0009-first-person-weapon-kinematics.md`）。它将 **ADR 0009 运动学架构**、**`game-feel` 分级打击感与实时衰减原则**、以及 **`game-dev-combat-animation` 编号标准、数值先行门禁与盲审对比闭环**整合为一套可直接落地的工程流程。

## 核心架构：四阶段只读单帧合成

同一渲染帧只推进并结算一次状态；主副手、伴生件（弦/鞘/法器）、贴刃光效与镜头反馈必须读取同一份只读帧结果。绘制顺序或重复采样均不得改变弹簧、连段或顿挫进度。

| 阶段 | 输入与职责 | 关键约束 |
| --- | --- | --- |
| 1. 待机（Idle） | 模型握点放入相机空间待机位姿 | 纳入原版切换抬手与副手避让；副手非空沿用原版绘制 |
| 2. 主动动作（Primary Action） | 一把武器同一时刻仅由一个主动作驱动握柄 | 归一化阶段进度求位移与转角；接招继承前姿线速度与角速度；主动期锁定换手抬手高度 |
| 3. 接触与回弹（Contact & Springs） | 可靠命中触发顿挫/微振；弓按确认放箭触发前释回弹 | 过冲用欠阻尼弹簧，归位/打断用临界阻尼；绝不因迟到回执触发下一刀顿挫 |
| 4. 程序化微动态（Micro-Motion） | 按重量叠加呼吸、移步、转头滞后与起落惯性 | 接管原版重复摇晃；主动期平滑衰减（`activityWeight → 0.19`）并遵守原版视角摇晃设置 |

## 编号规范（实施前须全部满足）

1. **相机坐标系与右手 authoring**：相机空间固定 **+X 右、+Y 上、−Z 前**。所有原始握点、肩侧支点 `SHOULDER`、挥砍平面正交基、主轴与刃向均在右主手下编写。
2. **矢状面左主手镜像**：左主手统一在输出矩阵层关于矢状面镜像（平移 `x` 取反；旋转四元数按 `(w, x, y, z) -> (w, x, -y, -z)`，若存在模型非对称打击面需同步 `rotateY(PI)`）。伴生件、刃尖、特效（`HandedView.effects`）必须遵循同一变换。
3. **准星留白与防穿面**：待机与主动收招不得在准星正中持续遮挡视线；低位收招插值必须显式插值刀杆轴方向（`toward()`），禁止单纯四元数 `slerp` 滚转将刃身抬扫过准星或切入近裁剪面。
4. **单帧幂等与零状态污染**：`sample(now)` 与微动态权重衰减必须只依赖单调时间戳与增量，支持同一渲染帧多次查询；真实游戏暂停时冻结表现时钟，恢复首帧无缝续接。
5. **实机时间顿挫与镜头衰减**：命中顿挫（Hit-stop）仅扭曲该武器的视觉时间采样，不得阻塞输入或改写服务端判定；顿挫时长控制在 `<= 150 ms`（默认 `1.5` ticks = `75 ms`）；镜头反馈（如 `RivetImpactCamera`）仅作用于世界视觉矩阵，幅度克制（`<= 0.72°`），采用实时衰减并暴露客户端禁用参数（如 `-Dmyriad.<role>CameraStrength=0..1`）。
6. **陈旧回执围栏（Stale Receipt Fence）**：`BASIC_CONTACT` 等命中回执必须严格归属当前挥击窗口 `[contactOpen, contactClose]`；早到暂存至开窗，闭窗、打断或取消后提升 `previousLatestStamp` 围栏并丢弃，防止上一刀迟到回执污染下一刀。
7. **生命周期即时清理**：切换角色、切换世界、死亡、进入旁观或被强控（`g1_stun`）时，立即重置主动作、速度残差、弹簧、待处理回执与本地蓄力态。

## 制作与打磨七步闭环

1. **先立编号动作标准**：改动代码前，明确该武器的重量分级、待机握姿、每段招式或蓄放动作的阶段时长（蓄势 / 爆发 / 接触窗 / 守势 / 收招）、接招窗口、镜头可读目标与对应可量化规则。
2. **基线留档（Baseline First）**：调整已有动作前，先用项目预览工具或客户端测试保存当前第一人称截图/关键帧作为 A/B 对照基线。
3. **以肩肘支点与正交基 authoring**：先定肩侧支点、二次贝塞尔握点轨道与正交 `(edge, shaft)` 朝向，再配分段加速曲线（蓄势慢、爆发快）与 Hermite 接招残差。数学公式见 [references/kinematics-and-math.md](references/kinematics-and-math.md)。
4. **数值先于肉眼（Measure Before Looking）**：先在 30 / 60 / 120 fps 采样下验证矩阵有限性、近裁剪安全距、准星留白包络、连段切线连续性、左右手镜像一致性与回执围栏，全绿后再开客户端渲染。细则见 [references/verification-and-review.md](references/verification-and-review.md)。
5. **对齐项目标杆与服务端同步**：按武器原型选择对应标杆架构与同步消息（`WeaponPosePayload` / `ShuoViewPayload` / `LuoxiaBowPosePayload` / `AbilityVfxPayload`），严禁客户端伪造或提前结算伤害/消耗。对照表见 [references/benchmarks-and-hooks.md](references/benchmarks-and-hooks.md)。
6. **多视角抓拍与盲审对比**：在全分辨率截图上检查待机、蓄势、接触帧、连招切入、左主手与收招；对照基线按 5 项评分（轮廓构图、节奏重量、命中反馈、连段连续性、镜头/左主手舒适度）逐项复核，每条视觉结论必须用实时矩阵数值反证。
7. **客观与主观分离交付**：GameTest、预览工具、资源审计与构建日志仅证明客观契约通过；手感、重量感、节奏、听感与晃动舒适度必须明确交由真人试玩验收。

## 常见陷阱速查（Traps）

| 症状 | 根因 | 修复方式 |
| --- | --- | --- |
| 刚切换武器/挥砍时模型抽搐下落 | 持续叠加原版 `equipProgress`，或长过动作本身 | 仅在切入首帧继承一次原版抬手高度，主动期锁定（参考 `TianxingSwordPrototype.equip`） |
| 低位收招扫过准星中央 | 直接对起止旋转做 `slerp`，滚转把长轴绕过上方 | 显式插值刀杆轴方向后再纠正转角（参考 `TianxingSwordPrototype.toward`） |
| 挥空顿挫或下一刀莫名顿住 | 用通用伤害飘字/音效触发顿挫，或未设陈旧戳围栏 | 仅接受专属 `BASIC_CONTACT` 且在 `[contactOpen, contactClose]` 校验 `serverTick` 递增 |
| 左主手贴图/刃向反转或面片剔除 | 仅对位置 `X` 取反，或镜像后未修正旋转/面片绕序 | 旋转按 `(w,x,-y,-z)`，非对称模型加 `rotateY(PI)`，伴生面片走 `HandedView.effects` |
| 命中顿挫时微动态/镜头晃动卡死 | 弹簧或 `trauma` 使用缩放后时间步 | 镜头衰减与呼吸微动态使用未冻结的表现时钟（真实 `dt`），武器进度单独扭曲 |
| 常规动作晃动过大引起眩晕 | 未在主动期衰减微动态、或未设强度选项 | 主动期将微动态权重压低（`0.19`），镜头偏移封顶并提供客户端强度开关 |

## 延伸参考（按需读取）

- 数学模型、坐标系、贝塞尔轨道、弹簧与顿挫时间轴：[references/kinematics-and-math.md](references/kinematics-and-math.md)
- 仓库四大标杆武器对照（天刑 / 铆钉 / 落霞 / 岑渡）与同步契约：[references/benchmarks-and-hooks.md](references/benchmarks-and-hooks.md)
- 数值门禁断言、Gradle 预览/GameTest 命令与 5 维盲审清单：[references/verification-and-review.md](references/verification-and-review.md)
