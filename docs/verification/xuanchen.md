# 玄阵·墨尘的双向墨门、穿门折射与镜像阵验收

对应 [#262](https://github.com/xOyMoveO/MYRIAD/issues/262)。保持现行数值、资源、命中、视野与控制规则。墨门保持立起门框与成对门冠印记，两端无永久入/出口偏向；穿门传送改用脚下符扣，穿门折射在入门处收束、在出口门心沿实际出射方向展开笔锋；E-B / R-B 主阵采用完整宽边，最远门镜像子阵采用窄边；P-B 普通印一圈、强效印双圈且仅引爆散墨；R-B 预警增加内收环且脚下束缚随 `g1_root` 结束先退、残阵减速边界到期再退。

## 自动化复测

运行 `python tools/fabric/run-ci-gametests.py --offline xuanchen_ink_portals xuanchen_acceptance ink_cast_animation roster_a vfx_lifecycle_visibility hero_action_time`。全部 6 项独立专项通过，同时执行 `python tools/fabric/verify-fast.py` 与 `gradlew --offline exportBalanceSnapshot build`。

- `xuanchen_ink_portals`：保留既有 5 条车道，覆盖 W 墨门双端下蹲穿行、护盾/加速/4 秒复用与 8 秒到期、Q 14 格/穿门刷新与风墙/近门防循环、E-A 穿兵/递减/撞墙爆裂/齐中减速、P-A/P-B 基础联动、E-B/R-A/R-B 镜像子阵及换角清理。
- `xuanchen_acceptance`（新增 6 条车道，覆盖三段精修目标与 8 套构筑矩阵）：
  - **Lane 0（音画与双被动）**：普攻与直射 Q 绑定纸响（`BOOK_PAGE_TURN`）且不带出门破空声；穿门 Q 区分入门低音（`AMETHYST_BLOCK_RESONATE`，低音高）与出门破空（`TRIDENT_THROW`）；P-A 跳过墙后低血友军、无可见友军回落自身、单次 3 枚穿门 E-A 仅缩 1 次内置冷却；P-B 普通印单圈（`angle=1`）、同技穿门升级强效印双圈（`angle=2`）、3 枚 E-A 不重复响印、普攻引爆强效印散墨但不返 W 冷却、自然到期不散墨、双目标独立冷却与穿门引爆返 2 秒 W 冷却。
  - **Lane 1（墨门地形与双向通行）**：半砖合法、低顶与水域拒放且不扣蓝不进冷却；1.65 格门外不触发、1.35 格门缘可触发；两位友军同时反向下蹲穿行各自获盾并发送出发/抵达脚下符扣；重布门立即清空复用间隔；门间竖墙时观察者不收到穿墙连线（`TRAIL angle=43`）。
  - **Lane 2（折射边界与防泄密）**：反端射入（远门进近门出）分段飞行（双 `instance`，无跨门伤害线）并发送入门收束与出门笔锋；墙后遮挡目标不被吸附、仅吸附 12 格 ±30° 内可见目标；超距与超角不吸附；入口前挡（实体墙阻断）不再穿墙折射；出口后挡正常截停；飞行途中墨门自然到期时弹体直飞不异常。
  - **Lane 3（E-A 连射与 E-B 锚点）**：逐发转准星实现 1 穿门 + 2 直击（不触发齐中减速）；同点连爆音量递减合并；敌方风墙消散 E-A 不触发溅射；E-B 主阵宽边（`360`）与镜像子阵窄边（`358`）区分；改换瞄准点切换最远门时警告、阵体与服务端锚点一致；圈外与墙后友军不享护盾和减伤。
  - **Lane 4（R-A / R-B 与刻衡缓时）**：R-A 引导受眩晕打断不展开且不延寿墨门；主阵单区 100%、单门 60%、双门重叠 90%、主阵+单门 130%、主阵+双门三叠 160% 五区脉冲核验且不触发 P-B；R-B 脚下束缚实例随 `g1_root` 结束先注销，残阵减速边界维持至 80 刻后再退；刻衡局部缓时延长 E-A 前摇而 W 墨门按真实刻递减。
  - **Lane 5 & 6（八构筑矩阵）**：Lv4（S=87，0 魔抗）下逐套执行 `W → 穿门 Q → E → R`（`P-B/E-B` 补普攻引爆强效墨印），记录客观伤害与联动结果：

| P | E | R | 自动化连招总伤（Lv4, 0 魔抗） | 关键联动核验 | 真人 3v3 |
|---|---|---|---:|---|---|
| A | A | A | 449.0 | 灵枢护盾 + 穿门 Q/E-A + 周天覆阵延寿脉冲 | 待测 |
| A | A | B | 572.5 | 灵枢护盾 + 穿门 Q/E-A + 封界符牢镜像爆发 | 待测 |
| A | B | A | 258.3 | 灵枢护盾 + 墨灵护阵宽窄双阵 + 周天覆阵 | 待测 |
| A | B | B | 381.8 | 灵枢护盾 + 墨灵护阵宽窄双阵 + 封界符牢 | 待测 |
| B | A | A | 543.4 | 穿门 E-A 引爆墨印（+94.4 额外伤与返 W）+ R-A | 待测 |
| B | A | B | 666.9 | 穿门 E-A 引爆墨印（+94.4 额外伤与返 W）+ R-B | 待测 |
| B | B | A | 427.3 | 穿门 Q 挂强效印 + 普攻引爆 + E-B + R-A | 待测 |
| B | B | B | 550.8 | 穿门 Q 挂强效印 + 普攻引爆 + E-B + R-B | 待测 |

- `ink_cast_animation`（含 `InkHandChecks`）：验证普攻提笔→送符→收势三段轨迹、30/60/120 fps 下中心门心瞄准区留白与近裁剪安全距、左主手矢状面镜像、第三人称 `InkHeldPose` 抬手/送符/减动效衰减，以及普通与 `reduced=true` 模式下单双圈墨印、立起门框、脚下符扣、出入笔锋、宽窄阵边与过期零面片。
- 关联回归备注：`--hero xuanchen` 中的 `first_group` 当前因主干既有凌渊提示文案测试（`HeavenSwordChecks` 校验 `g2_lingyuan_ub` 的 `670魔法伤害`）失败，与本次玄阵·墨尘改动无关，未越界修改凌渊用例。

## 机制分歧记录（未改现行规则）

- **灵枢守护（P-A）主动施法时的远端墨门选取**：`first_group.json` 描述为「检测自身周围 12 格与远端墨门出口 8 格」，`en_us.json` 写为 `either Ink Portal`，而实装 `ArrayGuardianSkill.onCast` 固定读取 `InkPortals.activeExit(player)`（部署时的第二端 `pair.exit`）。若墨尘自行走向或穿行至 `pair.exit` 附近，此时距本人较远的是 `pair.entry` 而非 `pair.exit`，`onCast` 仍只检测 `pair.exit` 周边 8 格（`onPortalTravel` 侧则按实际穿出端 `to` 检测，两端一致）。按本次精修「保留现行数值、资源、命中、视野和控制规则」原则，未改动 `ArrayGuardianSkill` 选取规则，已将 `pair.entry` 场景与实测行为记录备查，是否改为按 `fartherPortal` 或两端同时检测待另行决策。

## 客户端渲染烟测与离线采帧

运行 `MYRIAD_XUANCHEN_CAPTURE=1 ./gradlew --offline runClientRenderSmoke -PmyriadGameTests`：

- 通过全维度实机 OpenGL 渲染烟测（`minecraft:overworld`、`myriad:arena_3v3`、`myriad:lobby`、`myriad:training_ground`）。
- 通过 `XuanchenVfxCapture` 采集 33 帧训练场实机渲染 PNG（`build/xuanchen-frames/xuanchen-*.png`），覆盖右/左主手第一人称普攻、第三人称持旗手势、双向墨门、穿门 Q、E-B 宽窄双阵、R-B 与 R-A。单客户端合成采帧不替代双端实机录像与人工观感/听感/手感验收。

## 待实战核验

- **双视角同步带声实录**：在隔离训练场与双端联机下，逐段录制施法者与对手（含静音判读与听声辨别）以及最低粒子/明暗/远近对照，确认对手在侧巷出口能否提前读出笔锋方向、近身连爆叠音听感及头顶血条/遮挡可读性。
- **樱隙前线真人 3v3 对照**：按 [#92](https://github.com/xOyMoveO/MYRIAD/issues/92) 使用配对版本同机同画质记录帧时间、友方有效通行、直射与穿门命中、各阵重叠后的实际减伤/控制/伤害，区分爆发、持续输出、控制与有效支援，汇总归入 [#198](https://github.com/xOyMoveO/MYRIAD/issues/198)。
