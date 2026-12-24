# 落霞·满弓甜区、撤步瞬弦与霞痕追击验收

对应 [#263](https://github.com/xOyMoveO/MYRIAD/issues/263)（隶属 [#198](https://github.com/xOyMoveO/MYRIAD/issues/198)，机制来源 [#163](https://github.com/xOyMoveO/MYRIAD/issues/163)）。保持现行数值、资源、命中、视野与控制规则不变，聚焦甜区精确同步与声画分离、撤步回稳与瞬弦三事件拆分、霞痕旧印立即退出、E-B 标记后 8 格穿透段亮起、R-B 锁线提示以及 `#198` 离线回放同步。

## 精修改动摘要（保留现行数值与判定规则）

| 维度 | 精修前基线（`5e46bf80`） | 本分支精修 |
| --- | --- | --- |
| 高攻速甜区关闭同步 | `LuoxiaBow.tick` 用当前刻判断 `wasSweet != isSweet`，满攻速 6 真实刻保底到期当刻两者均为 `false`，关闭包最多滞后 10 刻（0.5 秒） | 按 `lastSentFlags != poseFlags(state, now)` 差分发包，进入与离开甜区均在当刻 0 刻延迟同步至客户端 |
| 滑步防误播松弦声与瞬弦三事件 | 凝霞满弓进入满蓄播放 `ARROW_SHOOT`（半弓滑步跨满弓时误播松弦声）；取得瞬弦无独立提示；瞬弦消费与过期未即时同步 HUD | 满蓄锁弦改用 `CROSSBOW_LOADING_END`；拆分为三独立事件：取得瞬弦（`AMETHYST_BLOCK_CHIME`）、进入甜区（`EXPERIENCE_ORB_PICKUP` + 立即清空瞬弦 HUD）、实际射出（`ARROW_SHOOT`，区分轻/轻流霞/重/重流霞）；确认命中（`ARROW_HIT` / `ARROW_HIT_PLAYER`）、霞痕引爆（`AMETHYST_CLUSTER_BREAK`）、W 冷却返还（`CROSSBOW_QUICK_CHARGE_1`）各自独立发声 |
| 第一人称撤步回稳与 HUD | `LuoxiaBowPrototype` 对 `stepping` 采用布尔瞬切（硬跳 `±0.045`）；HUD 未独立显示斜照撤步移速收益，且 P-B 下 E-A 临时攻速上限误显 `1/5` | 接入 `Phase.STEP` 起止时刻做单帧幂等平滑下沉与 4.2 刻回稳曲线；新增 `g1_luoxia_step_haste` 同步与独立 HUD 行「斜照加速」，与「瞬弦流霞」并行显示，P-B 临时攻速上限修正为 `1/1` |
| Q 霞痕旧印退出 | `LuoxiaVfx.mark` 未分配 `instanceId`，改标乙或引爆/死亡后甲处旧印最多残留 5 刻 | 分配持久实例 ID 并接入 `LuoxiaGeometry.persistent` 与 `AbilityVisualLifetime`，改标、引爆、过期或目标阵亡时当刻发送 `CANCEL(instance)` 立刻退场 |
| E-B 穿透段与 R-B 锁线 | E-B 标记后 8 格穿透段沿用普通重箭尾迹；R-B 第 10 刻锁线缺少独立锁线音 | E-B 仅在命中带霞痕目标进入 8 格穿透段时亮起金红贯穿尾迹（`TRAIL detail=5`）并伴随 `AMETHYST_BLOCK_RESONATE`；R-B 满 10 刻进入锁线预警当刻播放一次 `CROSSBOW_LOADING_MIDDLE` |
| `#198` 离线回放 | `combo_calibration.py` 仍停留在旧版 60 刻霞痕与 `quick_until` 速射模型，缺少 `press/release/cancel/slant_step` 与逐箭明细 | 同步为 80 刻单目标霞痕、7 行动刻/保底 6 真实刻甜区、追霞 3–5 层与 2.0 攻速上限、W 保进度赋瞬弦、`bow_press/bow_release/bow_cancel` 输入及 `luoxiaArrows` 逐箭可达窗口/有效命中/攻速层数/出手间隔记录 |

## 自动化复测

运行 `python tools/fabric/run-ci-gametests.py --offline luoxia luoxia_sweet_spot luoxia_acceptance combat_feedback vfx_lifecycle_visibility hero_action_time`、全量构建 `gradlew --offline exportBalanceSnapshot build` 与 `python tools/fabric/verify-fast.py`。

- `luoxia`（含 `LuoxiaBowPrototypeChecks`）：覆盖 30/60/120 fps 多帧率采样、拉弓途中攻速切换保持弦与箭尾锁定（误差 `< 1e-4`）、取消拉弓仅卸力无发射回弹、左右手矢状面镜像、P-A/P-B 双被动亮弦珠与持满珠准星留白与近裁剪安全距、甜区过窗弦光退下但保持满弓、W 半弓滑步平滑回稳与幂等性、以及第三人称 `LuoxiaBowMotion` 弓臂四态形变与轻/重箭肩线区分。
- `luoxia_sweet_spot`：保留既有 8 路甜区、双被动、W 瞬弦、Q/E-A/E-B/R-A/R-B 与风墙/缓时/清理回归。
- `luoxia_acceptance`（新增 5 路全项精修验收）：
  - **Lane 0（第一段）**：0.7 攻速 7 刻甜区（`open-1` 早松无箭、`open` 首刻与 `close-1` 末刻流霞箭 `118` 伤并返 W 2 秒、`close` 过窗 `100` 伤无惩罚）、2.0 封顶攻速 6 真实刻保底且关闭当刻 0 刻延迟同步、0.5× 缓时拉长至 14 真实刻、四段声音分离（甜区鸣响 / 射出 / 命中 / W 返还）、凝霞满弓 `-20%` 移速与 25.5 格远距 75%/25% 缺血斩杀梯度。
  - **Lane 1（第二段）**：Q 4 秒计时、标甲再标乙立即发送旧印 `CANCEL(instance)` 及 `AbilityVisualLifetime` 剔除核验、普通箭不返 Q / 流霞箭返 Q 1.5 秒、同刻双箭与在途过期仅结算一次；W 无输入后撤与撞墙早停、P-B 半弓跨满弓滑步期间零 `ARROW_SHOOT` 误播且并行授予移速与瞬弦；瞬弦 4 场景（已有拉弓保留、撤步后新拉、末刻 `+49` 有效、过期 `+50` 失效）与双被动实测，取得瞬弦 / 进入甜区 / 实际射出三事件严格分离。
  - **Lane 2（第三段）**：E-A 0.5 秒三向转准星命中三目标；E-B 未标停于首目标且零 `detail=5` 尾迹、标记后亮起 `detail=5` 8 格穿透段并命中后排；R-A 受眩晕打断不授予瞬弦；R-B 第 10 刻前仅 `WINDUP`、第 10 刻切 `LOCK` 并播锁线音，横移躲避、实体墙截停、穿非英雄目标、第 1/2/3 英雄递减（`175 / 121.15 / 84.13`）且第 4 英雄 `0` 伤。
  - **Lane 3（最高攻速引擎抽检与异常清理）**：在引擎内按 `luoxia.high_as_sequence` 实测 Lv20 满阶追霞按下/甜区松弦/取消/半弓撤步/瞬弦连射，并核验墙角阻挡、阶梯撤步与换角全状态清理。
  - **Lane 4（八构筑矩阵）**：Lv10（0 物防参考靶）下逐套执行完整 `Q → W → 瞬弦流霞箭 → E → R`：

| P | E | R | 自动化连招总伤（Lv10, 0 物防） | 关键联动核验 | 真人 3v3 |
|---|---|---|---:|---|---|
| A | A | A | 1336.4 | 追霞甜区 + 霞痕引爆 + E-A 轻箭连射 + R-A 三轮箭幕与末轮瞬弦 | 待测 |
| A | A | B | 1121.4 | 追霞甜区 + 霞痕引爆 + E-A 轻箭连射 + R-B 锁线穿心 | 待测 |
| A | B | A | 1361.4 | 追霞甜区 + 霞痕引爆 + E-B 残阳重箭 + R-A 三轮箭幕 | 待测 |
| A | B | B | 1146.4 | 追霞甜区 + 霞痕引爆 + E-B 残阳重箭 + R-B 锁线穿心 | 待测 |
| B | A | A | 1463.8 | 凝霞满弓瞬弦斩杀 + E-A 临时攻速 + R-A 三轮箭幕 | 待测 |
| B | A | B | 1248.8 | 凝霞满弓瞬弦斩杀 + E-A 临时攻速 + R-B 锁线穿心 | 待测 |
| B | B | A | 1488.8 | 凝霞满弓瞬弦斩杀 + E-B 残阳重箭 + R-A 三轮箭幕 | 待测 |
| B | B | B | 1273.8 | 凝霞满弓瞬弦斩杀 + E-B 残阳重箭 + R-B 锁线穿心 | 待测 |

## `#198` 离线回放与最高攻速引擎抽检对照

在 `tools/balance/calibration/combo_calibration.py` 与 `tools/balance/scenarios/combos/luoxia.json` 新增 `luoxia.high_as_sequence`（Lv20，追霞 5 阶，3 力量 + 5 攻速，初始攻速 `1.655`，首箭流霞命中即达 `2.0` 封顶攻速）：

| 箭次 | 输入动作 | 可达甜区窗（刻） | 释放刻 | 攻速层数（前→后） | 有效攻速（前→后） | 下次出手间隔 | 离线有效命中 | 引擎抽检 |
|---|---|---|---:|---|---|---:|---|---|
| 1 | `a1_sweet`（按下→甜区松弦） | `[5, 10]`（6 真实刻） | 5 | 0 → 2 | 1.655 → 2.000 | 8 刻 | 是（230.30 HP） | 命中（`sweet=true`） |
| — | `a2_cancel`（拉 2 刻取消） | — | — | 2 → 2 | 2.000 → 2.000 | — | 无出箭 | 无出箭 |
| 2 | `a3_step_sweet`（半弓撤步→甜区松弦） | `[13, 18]`（6 真实刻） | 13 | 2 → 4 | 2.000 → 2.000 | 5 刻 | 是（230.30 HP） | 命中（`sweet=true`） |
| 3 | `a4_instant_sweet`（撤步落地前起拉→甜区松弦） | `[18, 23]`（6 真实刻） | 18 | 4 → 5 | 2.000 → 2.000 | 2 刻 | 是（230.30 HP） | 命中（`sweet=true`） |
| 4 | `a5_max_as_sweet`（消费瞬弦→隔 1 刻松弦） | `[19, 24]`（6 真实刻） | 20 | 5 → 5 | 2.000 → 2.000 | — | 否（受 3 刻受击无敌帧过滤） | 命中（`hits=4`；距靶 12.5 格） |

> 口径说明：离线模型按保守的 3 刻通用受击间隔在 `a4 → a5`（间隔 2 刻）触发 `hurt_recovery` 过滤，避免把极限瞬弦理论射速直接等价为有效伤害；真实引擎中该序列共命中 4 箭，两者差异已留档备查。

## 客户端渲染烟测与训练场实机采帧

运行 `MYRIAD_LUOXIA_CAPTURE=1 ./gradlew --offline runClientRenderSmoke -PmyriadGameTests`：

- 通过四维度 OpenGL 渲染烟测（`minecraft:overworld`、`myriad:arena_3v3`、`myriad:lobby`、`myriad:training_ground`）。
- 通过 `LuoxiaVfxCapture` 采集 87 帧训练场实机 PNG（`build/luoxia-frames/luoxia-*.png`），覆盖右/左主手待机、半拉、甜区亮弦、过窗持满退光、松弦回弹、半弓撤步、第三人称侧/正面满弓、Q 霞痕、E-B 穿透段、R-B 锁线预警与 R-A 扇形箭幕。其中 E-B、R-B、R-A 分别逐刻记录 21、17、36 帧，第三人称采集期间隐藏 HUD，结束后恢复。贴图重建方式与分层见[落霞美术说明](../design/luoxia-art.md)。单客户端合成采帧不替代双端实机录像与人工观感/听感/手感验收。

## 待实战核验

- **同步带声双视角实录**：在隔离训练场与双端联机下，逐段录制施放者与对手双视角（含静音对手判读、听声分出空放与命中、最低粒子/明暗/远近对照、头顶血条与近身准星遮挡）。
- **樱隙前线真人 3v3 对照**：按 [#92](https://github.com/xOyMoveO/MYRIAD/issues/92) 使用配对版本同机同画质记录帧时间、可用甜区次数、甜区松弦率、命中返还、霞痕引爆方式、真实普攻间隔与持续输出，按爆发、持续输出、控制与有效支援分类，全阵容汇总归入 [#198](https://github.com/xOyMoveO/MYRIAD/issues/198)。
