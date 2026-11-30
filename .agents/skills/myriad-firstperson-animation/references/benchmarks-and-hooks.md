# 万象标杆武器对照与服务端同步契约

在为万象角色新建或重构第一人称武器动画时，优先按武器动力学类型对齐仓库现有标杆，而非重复造轮子。

## 1. 四类武器标杆对照

| 武器原型 | 仓库标杆类 | 核心机制特征 | 适用新角色 |
| --- | --- | --- | --- |
| **连续挥砍近战** | `TianxingSwordPrototype` + `ThunderSwordView` + `ThunderSwordMotion` | 三段交叉弧面、连续接招保留相反护手位、单次切手抬手继承、无顿挫连续低弧归位 | 剑、刀、风刃、多段横扫近战 |
| **重型顿挫近战** | `RivetHammerPrototype` + `RivetHammerContact` + `RivetImpactCamera` + `RivetWeaponView` | 锤头滞后轨道、非对称打击面镜像、专属 `BASIC_CONTACT` 75ms 局部顿挫+高频微振+第三击世界镜头微滚转（带 `-Dmyriad.rivetCameraStrength` 开关） | 重锤、重斧、蓄力重击 |
| **蓄力释放远程** | `LuoxiaBowPrototype` + `LuoxiaBowView` + `LuoxiaBowMotion` + `LuoxiaBowDeformation` | 服务端 `work/maximum` 驱动拉弓形变、`readyAnchor()` 满弓提示、`RELEASE` 确认才触发前释回弹、提前松手直接收弓、`replacesWorldCharge` 本地替代世界蓄力光效 | 弓、弩、蓄力投掷/发射器 |
| **技能主导长兵** | `CenduSpearView` | 当前为轻量级脉冲插值原型（`THRUST / BRACE / INTERCEPT / STEP / SWEEP / CHARGE`），可按本技能逐项升级接入 `WeaponMicroMotion`、`HandedView`、Hermite 接招与矛尖命中顿挫 | 长矛、戟、法杖、技能驱动型近战 |

### `CenduSpearView` 升级路线参考（如需进一步精修）
1. 将手写线性欧拉角 `pulse()` 替换为 `Matrix3f / Quaternionf` 正交基（区分直刺前伸、架渡横平、闭渡大弧扫掠），并以矢状面四元数镜像统一左右主手。
2. 接入 `WeaponMicroMotion.apply()`（呼吸、走动、转头弹簧滞后，主动期权重要素压低至 `0.19`）。
3. 为「量潮」Q 矛尖命中与「破潮」R-B 撞停接入类似 `RivetHammerContact` 的短时局部顿挫（`1.0–1.5` ticks）与微振；普通挥空保留顺势收矛。
4. 用 Hermite 切线残差平滑「让岸 W → 量潮 Q」预输入接招衔接，避免突兀跳变。

## 2. 共用组件与不可违背边界

- **纯客户端组件（`com.myriad.client.firstperson`）**：
  - `FirstPersonArmVisibility`：控制隐藏原版第一人称手臂（仅渲染武器及伴生件）。
  - `WeaponMicroMotion`：每客户端 tick 采样一次（`tick(LocalPlayer)`），`apply(HandRenderContext, amplitude, active)` 写入相机空间基础位姿并应用 `MeleeAttackBuffer.preparation`。
  - `WeaponHands` / `HandedView`：左右手镜像与伴生件变换工具。
  - `MeleeStrokeTiming`：通用近战攻速自适应节拍映射。
  - `WeaponBodyPose`：第三人称及局部共享姿态采样（第一人称本地有专属原型时可屏蔽重叠动作通道，例如 `firstPersonCannon` 屏蔽重复后坐）。
- **同步消息（只读消费，不回写逻辑）**：
  - `WeaponPosePayload`：动作枚举 `Move`、起始时刻、局部进度、行动倍率 `rate`。
  - `ShuoViewPayload`：朔收拔刀、各段斩击与令牌取消。
  - `LuoxiaBowPosePayload`：弓弦阶段（`DRAW / WINDUP / LOCK / RELOAD / RELEASE / EARLY / CANCEL / RESET`）与工作量 `work / maximum`。
  - `AbilityVfxPayload`：技能释放与 `BASIC_CONTACT` / `CANCEL` 信号。**禁止**仅凭通用 `BURST`、伤害飘字或限频音效推断当前挥击命中。
- **局部行动时间（`docs/adr/0001-local-action-time.md`）**：
  - 服务端同步的行动倍率只应用一次；武器自身的命中顿挫只改写该武器的表现采样进度，不改变准星、视角转动与服务端冷却/伤害计算。
