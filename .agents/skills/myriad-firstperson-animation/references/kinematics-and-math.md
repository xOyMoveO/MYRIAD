# 万象第一人称运动学与数学公式参考

本文整理 `com.myriad.client.firstperson` 已验证的数学实现，并融合 `game-feel` 打击感曲线原则。

---

## 1. 相机空间与正交基构造

- **相机坐标系**：右 `+X`、上 `+Y`、前 `−Z`（`FORWARD = (0, 0, -1)`）。
- **相机世界剥离**：绘制前用 `camera.viewRotationMatrix.invert()` 抵消世界旋转，使武器握点与路径纯粹留在相机空间内。
- **正交刃面/主轴基**（参考 `TianxingSwordPrototype.orientation` / `RivetHammerPrototype.guard`）：
  ```java
  var y = new Vector3f(shaft).normalize();
  var x = new Vector3f(edgeOrStrikeDir).fma(-edgeOrStrikeDir.dot(y), y).normalize();
  var z = new Vector3f(x).cross(y);
  Quaternionf q = new Matrix3f().setColumn(0, x).setColumn(1, y).setColumn(2, z)
          .getNormalizedRotation(new Quaternionf());
  ```
  - 当模型有非对称打击面（例如铆钉重锤钢模位于模型 `-X`）时，在构造 `x` 时先取反或显式对齐切线，确保打击面始终面向挥击方向。

## 2. 肩肘支点轨道与分段挥砍加速

- **挥砍平面**：由屏幕投影斜率 `slope` 与纵深倾角 `depth` 定义正交基 `(across, up)`，挥砍角度 `theta` 从 `from` 扫至 `to`，刃向 `tangent` 始终沿角速度切线方向。
- **肩侧圆弧握点轨道**：以右肩下方隐含支点 `SHOULDER` 为中心，对首/中/末三个控制点向量做归一化半径插值 + 线性半径插值：
  ```java
  var r0 = new Vector3f(initial).sub(SHOULDER);
  var r1 = new Vector3f(control).sub(SHOULDER);
  var r2 = new Vector3f(finish).sub(SHOULDER);
  float radius = a * r0.length() + b * r1.length() + c * r2.length();
  var grip = r0.normalize().mul(a).fma(b, r1.normalize()).fma(c, r2.normalize())
          .normalize(radius).add(SHOULDER);
  ```
  其中 `(a, b, c) = ((1-t)^2, 2t(1-t), t^2)`。重型武器可叠加入轨延迟（如 `t = phase + 0.12 * sin(PI * phase)`）以体现“握柄先动、锤头后甩”的重量滞后。
- **分段二次加速（Anticipation → Burst → Follow-through）**：
  在 `sweep` 阶段按 `split`（剑取 `0.58`、重锤取 `0.62`）拼接两段二次曲线，前段蓄能加速，过中点后减速收势：
  ```java
  double phase = u < split
      ? (u * u) / split
      : 1.0 - ((1.0 - u) * (1.0 - u)) / (1.0 - split);
  ```
- **通用近战时间映射（`MeleeStrokeTiming`）**：
  以客户端 ticks 为基准，`HIT = 0.85`、`END_OF_CUT = 2.35`，可按攻速 `cadence` 自适应压缩起手/扫掠时长（`compression = min(1, cadence / 4.0)` 或 `cadence / 7.0`），确保高攻速下仍保持完整弧线与反手护手位。

## 3. 防遮挡插值与连招 Hermite 速度继承

- **显式轴向校正 `toward()`**（禁止裸用 `slerp` 做低位收招）：
  ```java
  var blend = new Quaternionf(rotation).slerp(other.rotation, t);
  var axis = rotation.transformPositiveY(new Vector3f())
          .lerp(other.rotation.transformPositiveY(new Vector3f()), t).normalize();
  var adjust = new Quaternionf().rotationTo(blend.transformPositiveY(new Vector3f()), axis);
  Quaternionf result = adjust.mul(blend);
  ```
- **Hermite 切线残差继承（连招无缝接续）**：
  切入新动作时在 `now - delta` 与 `now`（`delta = 0.04` tick）采样当前位姿，求出入段线速度 `entryVelocity` 与角速度向量 `angularVelocity`。在抬手/蓄势期 `t = age / windup` 内用衰减包络 `carry = age * (1 - t)^2`（`t=1` 时残差严格归零）外推前段惯性再向新起手过渡，避免换招生硬折角。

## 4. 矢状面左主手镜像规范

- **标准对称武器**（剑、长矛等）：
  - 平移：`grip.x = -grip.x`
  - 四元数：`q.set(q.x, -q.y, -q.z, q.w)`（即分量顺序 `(w, x, y, z) -> (w, x, -y, -z)`，保留手性而不翻转模型绕序）。
- **非对称单面武器**（如铆钉重锤 `-X` 打击面）：
  - 镜像平移 `grip.x = -grip.x` 后，需 `q.set(q.x, -q.y, -q.z, q.w).rotateY((float) Math.PI)` 并结合模型自身居中偏移，确保打击面依然朝向目标。
- **第一人称贴刃面片 / 刀光**（`HandedView.effects`）：
  - 若由右主手 authored 的面片需渲染到左主手，不仅点坐标取 `(-x, y, z)`，还必须翻转顶点序与 `U` 区间：`(b, a, d, c)` 且交换 `startU <-> endU`，保证背面剔除与切锋方向一致。

## 5. 弹簧、命中顿挫与镜头反馈

- **二阶解析阻尼弹簧（帧率无关）**：
  - **临界阻尼归位 / 视角滞后**（参考 `WeaponMicroMotion`，`FREQUENCY = 0.64`）：
    ```java
    double decay = Math.exp(-FREQUENCY);
    Vec3 error = position.subtract(target);
    Vec3 step = velocity.add(error.scale(FREQUENCY));
    position = target.add(error.add(step).scale(decay));
    velocity = velocity.subtract(step.scale(FREQUENCY)).scale(decay);
    ```
  - **欠阻尼过冲弹簧**（扫掠末段弹回护手位）：
    `overshoot = A * Math.exp(-damping * age) * Math.sin(freq * age)`（如剑取 `A=0.033, damping=0.56, freq=1.1`；重锤取 `A=0.085, damping=0.50, freq=0.98` 并叠加 `y` 向下沉降）。
- **局部时间扭曲顿挫（`RivetHammerContact`）**：
  - 命中窗口 `[contactOpen, contactClose]` 内收到归属本次挥击的 `BASIC_CONTACT` 后触发冻结：
    - `HOLD_TICKS = 1.5`（20 TPS 下即 `75 ms`），`HOLD_RATE = 0.10`（冻结期武器视觉采样速度降为 `10%`）。
    - `animationTime(now)` 仅压缩命中后最多 `HOLD_TICKS` 的视觉时间流逝：`now - min(now - impact, HOLD_TICKS) * (1 - HOLD_RATE)`。
    - 叠加衰减高频微振：`vibration = sin(4 * PI * f) * (1 - f)^2`，映射到武器微滚转（如 `.027 * vibration` rad）。
- **分级打击感与仅作用于世界的镜头微反馈（`game-feel` + `RivetImpactCamera`）**：
  - 轻击（普攻挥砍）：`0` 镜头震动或微弱手部微振，依赖刃光与音效区分。
  - 中击（矛尖命中 / 技能释放）：短促顿挫（`40–75 ms`）+ 握柄瞬时压低/回弹 + 接触点粒子爆发。
  - 重击（终结重砸 / 破潮冲撞）：`75–150 ms` 顿挫 + 世界镜头滚转（严格封顶 `<= 0.72°` 并按 `smoothstep` 上升与回正，使用真实表现时钟且通过 `-Dmyriad.<role>CameraStrength=0` 支持一键关闭）。
  - 严禁：对地面/空气空挥触发顿挫；或用缩放后游戏时钟衰减镜头震动导致顿挫期镜头歪斜卡死。
