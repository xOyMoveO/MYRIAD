# 风部·素岚（`sulan`）音效重做清单与生成提示词

本文档汇总了角色 **风部·素岚（`sulan`）** 在 `MYRIAD` 中的全部 **28 个音效事件、共 56 个 `.ogg` 音频文件**（注册于 `ModSounds.java` 与 `sounds.json`，存放于 `src/main/resources/assets/myriad/sounds/skill/sulan/`），不含任何语音内容。按技能模块分组，并为每条音效提供可直接用于音效生成模型（ElevenLabs SFX、Stable Audio、MMAudio、AudioGen 等）的英文提示词与时长参考。

---

## 全局音色与导出规范

### 1. 角色声学定位（Sonic Identity）
- **核心材质**：青瓷羽刃（celadon glazed porcelain blades & thin ceramic chimes）、清冽疾风（crisp razor-sharp wind cuts, aerodynamic air sweeps）、青绸衣袂（light silk ribbon & cloth flutter）、气压聚散（tight air-pressure bursts & vacuum hush）。
- **风格边界**：清逸利落的东方风系决斗者质感，强调**通透清脆的薄瓷泛音 + 干净迅捷的破风瞬态**；避免重金属钢铁砸击、工业机械液压、厚重魔法轰鸣、玻璃碎渣杂音或明显音乐旋律。
- **混响控制**：所有提示词默认要求 `dry, clean studio foley, no music, no background ambience`，避免混入过大空间混响导致 Minecraft 世界音频发糊。

### 2. 导出与替换要求
- **路径与格式**：覆盖至 `src/main/resources/assets/myriad/sounds/skill/sulan/<文件名>.ogg`，编码为 OGG Vorbis，`44100 Hz`、**单声道（Mono）**。
- **起音与尾音**：快节奏连招与打击瞬态开头静音控制在 `< 15 ms`，结尾自然衰减干净无爆音（`prepare_sulan.py` 校验要求尾段 RMS 极低，避免截断咔嗒声）。
- **双变体文件（`_1` / `_2`）**：素岚全部 28 个事件均配置了 `_1.ogg` 与 `_2.ogg` 两个随机池文件。用同一提示词更换 seed 生成两版，或按括号内的微调方向略微区分音高/明暗度，避免高频连招时出现机械重复感。

---

## 一、普攻、瓷羽剑本体与检视（8 个事件 / 16 个文件）

### 1. `sulan_swing1` · 普攻一段挥砍
- **文件**：`swing1_1.ogg`（0.19s）、`swing1_2.ogg`（0.19s）
- **类型**：世界音 · 单次
- **触发**：普攻三连第一段斜切挥刃（强化普攻时音高与音量微升）
- **提示词**：
  > Agile wind duelist slashing with a thin glazed celadon porcelain blade, crisp fast upward wind whoosh layered with a delicate airy ceramic edge whistle, nimble and sharp, no impact hit, dry combat foley, no music, 0.2 seconds.
- **变体微调**：`_1` 偏清冽疾风感，`_2` 瓷刃切风高频略亮。

### 2. `sulan_swing2` · 普攻二段反手挥砍
- **文件**：`swing2_1.ogg`（0.20s）、`swing2_2.ogg`（0.20s）
- **类型**：世界音 · 单次
- **触发**：普攻三连第二段反手快斩
- **提示词**：
  > Swift reverse backhand slash with a slender porcelain wind sword, slightly higher-pitched slicing air gust tapering down with a sleek ceramic breeze sheen, light agile motion, no hit impact, dry combat foley, no music, 0.2 seconds.
- **变体微调**：`_1` 切风更紧促，`_2` 收尾气流略柔和。

### 3. `sulan_swing3` · 普攻三段收尾横斩
- **文件**：`swing3_1.ogg`（0.24s）、`swing3_2.ogg`（0.24s）
- **类型**：世界音 · 单次
- **触发**：普攻三连第三段大弧度收尾斩
- **提示词**：
  > Sweeping wide finishing wind slash with a celadon ceramic blade, fuller lower-mid rushing air arc building into a sharp crisp wind whip and bright resonant porcelain edge ring, decisive agile finisher, dry foley, no music, 0.24 seconds.
- **变体微调**：`_1` 偏重风弧厚度，`_2` 瓷刃余韵更清亮。

### 4. `sulan_hit` · 普攻近战命中
- **文件**：`hit_1.ogg`（0.17s）、`hit_2.ogg`（0.17s）
- **类型**：世界音 · 单次
- **触发**：普攻或强化普攻命中敌人（同时对本人叠加 `porcelain_snap`）
- **提示词**：
  > Crisp high-speed melee impact of a razor-edged porcelain wind blade striking a target, tight percussive air-cut snap layered with a sharp clean glazed ceramic strike ping and compact low-mid punch, nimble martial combat hit, dry foley, no music, 0.17 seconds.
- **变体微调**：`_1` 偏清脆切肉/破风感，`_2` 薄瓷撞击瞬态略突出。

### 5. `sulan_porcelain_snap` · 瓷羽扣合脆响
- **文件**：`porcelain_snap_1.ogg`（0.22s）、`porcelain_snap_2.ogg`（0.22s）
- **类型**：本人提示音 / 第一人称武器音 · 单次
- **触发**：普攻命中本人叠加反馈、第一人称双瓷羽合拢复位
- **提示词**：
  > Crisp double-click clink of two thin glazed celadon porcelain feather blades snapping neatly together, two rapid bright ceramic taps spaced 40 milliseconds apart with a clean delicate bell-like ring, tactile close-up foley, dry, no music, 0.22 seconds.
- **变体微调**：`_1` 两声敲击音程略宽，`_2` 略紧致偏清亮。

### 6. `sulan_porcelain_peel` · 瓷羽剥离滑鸣
- **文件**：`porcelain_peel_1.ogg`（0.21s）、`porcelain_peel_2.ogg`（0.21s）
- **类型**：武器机械/材质音 · 单次（已注册预留事件）
- **触发**：瓷羽剑片分离/起鞘滑开质感
- **提示词**：
  > Smooth quick sliding separation of glazed porcelain feather plates peeling apart, delicate airy friction glide rising into a light high ceramic chime and subtle breath of wind, refined weapon foley, dry, no music, 0.21 seconds.
- **变体微调**：`_1` 滑动摩擦略明显，`_2` 偏轻盈风鸣与瓷声。

### 7. `sulan_cloth` · 青绸衣袂掠风
- **文件**：`cloth_1.ogg`（0.22s）、`cloth_2.ogg`（0.22s）
- **类型**：本人叠加音 · 单次
- **触发**：普攻挥刃时本人叠加的轻盈衣袂翻飞声（音量较低 0.22）
- **提示词**：
  > Light silk martial robe and long celadon ribbon snapping swiftly through a breeze, soft crisp fabric whip and airy cloth flutter, subtle close-up movement foley, no metallic sound, dry, no music, 0.22 seconds.
- **变体微调**：`_1` 绸带甩动略脆，`_2` 衣袖拂风更柔和。

### 8. `sulan_inspect` · 第一人称瓷刃检视
- **文件**：`inspect_1.ogg`（0.42s）、`inspect_2.ogg`（0.42s）
- **类型**：客户端本人音 · 单次
- **触发**：第一人称检视青瓷风刃动作
- **提示词**：
  > Close-up weapon inspection of a lightweight celadon porcelain feather sword, graceful flick of silk ribbon, gentle swirling miniature breeze, and two crisp refined ceramic chimes resonating cleanly as the blade settles, dry studio foley, no music, 0.42 seconds.
- **变体微调**：`_1` 偏重轻拂与瓷鸣收尾，`_2` 气流旋绕感略明显。

---

## 二、风眼体系与 W · 灵风掷刃（4 个事件 / 8 个文件）

### 9. `sulan_eye_form` · 风眼凝结生成
- **文件**：`eye_form_1.ogg`（0.32s）、`eye_form_2.ogg`（0.32s）
- **类型**：世界音（受视野过滤）· 单次
- **触发**：在场上落点凝结一枚「风眼」（场上最多保留 3 枚）
- **提示词**：
  > Ethereal yet crisp localized wind vortex condensing in mid-air, swift inward spiral of clean cool breeze locking into a clear luminous celadon porcelain harmonic chime, agile spatial marker forming, dry foley, no music, 0.32 seconds.
- **变体微调**：`_1` 偏旋风收束感，`_2` 尾段青瓷共鸣略亮。

### 10. `sulan_eye_fade` · 风眼消散
- **文件**：`eye_fade_1.ogg`（0.34s）、`eye_fade_2.ogg`（0.34s）
- **类型**：世界音（受视野过滤）· 单次
- **触发**：风眼自然过期或超出上限被顶替消散
- **提示词**：
  > Small suspended wind vortex gently unwinding and dispersing into calm air, soft descending airy exhale and fading silk-like breeze whisper with a barely audible dying ceramic overtone, light and clean, dry foley, no music, 0.34 seconds.
- **变体微调**：`_1` 气流散开略慢，`_2` 音高下滑更轻柔。

### 11. `sulan_eye_detonate` · 风眼引爆（旋风环斩）
- **文件**：`eye_detonate_1.ogg`（0.36s）、`eye_detonate_2.ogg`（0.36s）
- **类型**：世界音 · 单次
- **触发**：疾风突刺穿眼或大招引爆风眼，炸开旋风环斩
- **提示词**：
  > Sharp concentrated wind vortex detonating into a circular slicing gale burst, punchy compressed-air pop with tight low-end pressure thump immediately blooming into a rapid whirling razor-wind slash and bright shattering-clean porcelain bell ring, crisp combat payoff, dry foley, no music, 0.36 seconds.
- **变体微调**：`_1` 气压爆开更有力，`_2` 环斩高频风啸与瓷鸣更锐利。

### 12. `sulan_throw` · W「灵风掷刃」掷出
- **文件**：`throw_1.ogg`（0.24s）、`throw_2.ogg`（0.24s）
- **类型**：世界音 · 单次
- **触发**：W 技能朝准星高速掷出 14 格穿透风刃
- **提示词**：
  > High-velocity throwing of a slender porcelain wind-feather projectile, snappy whip-like air release layered with a rising whistling wind streak and crisp ceramic flick, agile ranged cast, dry foley, no music, 0.24 seconds.
- **变体微调**：`_1` 破空哨音略明显，`_2` 甩手瓷片弹射感更脆。

---

## 三、被动 · 风行蓄刃与掠风连刃（1 个事件 / 2 个文件）

### 13. `sulan_passive_return` · 掠风连刃就绪
- **文件**：`passive_return_1.ogg`（0.24s）、`passive_return_2.ogg`（0.24s）
- **类型**：本人提示音 · 单次
- **触发**：引爆风眼触发被动「掠风连刃」，获得移速并刷新 3 秒内强化普攻
- **提示词**：
  > Crisp ascending wind-chime ready cue for a wind swordswoman, quick inward rush of cool air snapping into a bright pure two-note celadon porcelain chime indicating empowered blade readiness, clean nimble feedback, dry, no music, 0.24 seconds.
- **变体微调**：`_1` 上扬清脆瓷鸣，`_2` 伴随略轻快的微风回卷。

---

## 四、Q · 疾风突刺三段穿眼（3 个事件 / 6 个文件）

> 注：三段突刺在音色上应呈现由**沉稳切入 → 轻快连穿 → 高亮极速终突**的递进层次（音高与瓷羽高频泛音逐段抬升），玩家仅靠听觉就能清晰分辨当前处于第几段穿眼续突。

### 14. `sulan_dash1` · 一段疾风突刺
- **文件**：`dash1_1.ogg`（0.24s）、`dash1_2.ogg`（0.24s）
- **类型**：世界音 · 单次
- **触发**：Q 技能第一段突进（或御风千里首段）
- **提示词**：
  > Fast grounded wind dash stage one, forceful low-mid burst of rushing air propulsion with a swift slicing gale trail and subtle warm porcelain chime undertone, agile kinetic launch, dry combat foley, no music, 0.24 seconds.
- **变体微调**：`_1` 偏重起步风压爆发，`_2` 滑行风尾略清亮。

### 15. `sulan_dash2` · 二段穿眼续突
- **文件**：`dash2_1.ogg`（0.23s）、`dash2_2.ogg`（0.23s）
- **类型**：世界音 · 单次
- **触发**：Q 技能穿眼后的第二段续突（音高与瓷鸣较一段上扬）
- **提示词**：
  > Lighter faster chained wind dash stage two, brisk mid-high aerodynamic whoosh slicing cleanly through air with a clearer sparkling celadon porcelain overtone, escalating momentum and agility, dry combat foley, no music, 0.23 seconds.
- **变体微调**：`_1` 速度感更紧凑，`_2` 瓷羽清鸣略突出。

### 16. `sulan_dash3` · 三段极速终突
- **文件**：`dash3_1.ogg`（0.25s）、`dash3_2.ogg`（0.25s）
- **类型**：世界音 · 单次
- **触发**：Q 技能第三段终结穿眼突进（最高频清亮泛音与凌厉风刃）
- **提示词**：
  > Peak-velocity climactic wind dash stage three, razor-sharp high-pitched gale slipstream cutting through air with a bright radiant celadon porcelain harmonic ring and crisp kinetic snap, exhilarating agile crescendo, dry combat foley, no music, 0.25 seconds.
- **变体微调**：`_1` 偏凌厉高空破风，`_2` 瓷鸣尾韵更具终结感。

---

## 五、E-A · 风墙（3 个事件 / 6 个文件）

### 17. `sulan_wall_open` · 风墙展开
- **文件**：`wall_open_1.ogg`（0.38s）、`wall_open_2.ogg`（0.38s）
- **类型**：世界音 · 单次
- **触发**：E-A「风墙」在身前 2 格升起 6×4 格挡风墙
- **提示词**：
  > Wide vertical curtain of high-pressure wind surging upward to form a defensive wind barrier, sweeping deep airy swell expanding rapidly with a crisp horizontal shear whoosh and stabilizing celadon ceramic resonance, clean protective wall deploy, dry foley, no music, 0.38 seconds.
- **变体微调**：`_1` 气流升腾更厚实，`_2` 边沿风带高频切风略清晰。

### 18. `sulan_wall_intercept_eye` · 风墙截弹生眼
- **文件**：`wall_intercept_eye_1.ogg`（0.35s）、`wall_intercept_eye_2.ogg`（0.35s）
- **类型**：世界音 · 单次
- **触发**：每面风墙首次拦截敌方英雄投射物并原地凝结风眼（高价值奖励反馈）
- **提示词**：
  > Incoming projectile cleanly deflected and absorbed by a wind barrier, crisp aerodynamic parry snap instantly flowering into a bright crystalline celadon porcelain chime and tight swirling air lock-in, rewarding defensive counter cue, dry foley, no music, 0.35 seconds.
- **变体微调**：`_1` 弹反脆响更突出，`_2` 生眼瓷鸣更通透。

### 19. `sulan_wall_ripple` · 风墙格挡波纹
- **文件**：`wall_ripple_1.ogg`（0.20s）、`wall_ripple_2.ogg`（0.20s）
- **类型**：世界音 · 单次
- **触发**：风墙拦截后续普通投射物时的风幕震颤
- **提示词**：
  > Light airy deflection ripple across a wind wall, brief fluttering gust of redirected air with a soft quick ceramic shimmer, understated non-fatiguing block feedback, dry foley, no music, 0.2 seconds.
- **变体微调**：`_1` 气流偏折声更明显，`_2` 轻柔瓷颤略多。

---

## 六、E-B · 回旋风刃（3 个事件 / 6 个文件）

### 20. `sulan_return_throw` · 回旋风刃甩出
- **文件**：`return_throw_1.ogg`（0.27s）、`return_throw_2.ogg`（0.27s）
- **类型**：世界音 · 单次
- **触发**：E-B「回旋风刃」向前甩出 12 格贯穿回旋刃
- **提示词**：
  > Spinning porcelain boomerang wind blade launched forward, energetic rotating air-blade whirr and swift sweeping wind release with a bright glazed ceramic spin hum, agile curved projectile cast, dry foley, no music, 0.27 seconds.
- **变体微调**：`_1` 旋转风声更饱满，`_2` 出手甩刃瞬态更脆。

### 21. `sulan_return_boost` · 回程借风增幅
- **文件**：`return_boost_1.ogg`（0.32s）、`return_boost_2.ogg`（0.32s）
- **类型**：世界音 · 单次
- **触发**：风刃回程扫过场上其他风眼触发「借风」加速与增伤
- **提示词**：
  > Returning wind blade sweeping through a wind vortex and accelerating violently, rising swirling jet of compressed wind surging upward in pitch with a vivid resonant celadon porcelain harmonic chime, empowering speed boost cue, dry foley, no music, 0.32 seconds.
- **变体微调**：`_1` 气流提速哨音更强，`_2` 瓷器共鸣更清越。

### 22. `sulan_return_catch` · 回旋接刃归手
- **文件**：`return_catch_1.ogg`（0.22s）、`return_catch_2.ogg`（0.22s）
- **类型**：本人提示音 · 单次
- **触发**：回旋风刃飞回自身手中接住收刃
- **提示词**：
  > Nimble catching of a returning porcelain wind blade back into hand, brief inward breeze stop followed immediately by a crisp clean celadon ceramic lock-in click and tiny settling chime, satisfying close-up catch foley, dry, no music, 0.22 seconds.
- **变体微调**：`_1` 接手脆响更利落，`_2` 轻微风尾收束感略多。

---

## 七、R-A · 御风千里与 R-B · 风域归阵（5 个事件 / 10 个文件）

### 23. `sulan_ult_windup` · 御风千里起手蓄风
- **文件**：`ult_windup_1.ogg`（0.42s）、`ult_windup_2.ogg`（0.42s）
- **类型**：世界音 · 单次
- **触发**：终极技「御风千里」锁定风眼路线、起手蓄势瞬间
- **提示词**：
  > Dramatic wind-duelist ultimate windup, intense rising gale suction pulling air inward with a deep pressure build and tense ascending celadon porcelain resonance ringing cleanly right before an explosive dash, high-stakes agile anticipation, dry foley, no music, 0.42 seconds.
- **变体微调**：`_1` 吸风压力感更重，`_2` 蓄势高频瓷鸣更锐利。

### 24. `sulan_ult_turn` · 御风千里折返转向
- **文件**：`ult_turn_1.ogg`（0.26s）、`ult_turn_2.ogg`（0.26s）
- **类型**：世界音 · 单次
- **触发**：御风千里在多枚风眼之间高速急停折返切换下一段路线
- **提示词**：
  > Instantaneous high-speed mid-air pivot and directional reversal in a windstorm, sharp snapping wind-shear whip paired with a bright cutting celadon ceramic ping, razor-sharp acrobatic rebound, dry combat foley, no music, 0.26 seconds.
- **变体微调**：`_1` 急停切风更脆，`_2` 折返瓷鸣泛音略高。

### 25. `sulan_ult_interrupt` · 御风千里受阻打断
- **文件**：`ult_interrupt_1.ogg`（0.26s）、`ult_interrupt_2.ogg`（0.26s）
- **类型**：世界音 · 单次
- **触发**：御风千里途中受硬控或障碍强行中断
- **提示词**：
  > High-speed wind dash abruptly cut off and stalled, sudden choked downward air-pressure drop with a damped hollow ceramic clack and brief scattered breeze recoil, clear interruption feedback, dry foley, no music, 0.26 seconds.
- **变体微调**：`_1` 气流骤停闷感略强，`_2` 瓷片轻磕收尾略明显。

### 26. `sulan_domain_open` · 风域归阵展开
- **文件**：`domain_open_1.ogg`（0.54s）、`domain_open_2.ogg`（0.54s）
- **类型**：世界音 · 单次
- **触发**：终极技「风域归阵」展开半径 7 格随身风域（持续 5 秒）
- **提示词**：
  > Expansive circular wind domain unfurling outward around a wind master, deep resonant aerodynamic surge sweeping 360 degrees with layered rushing mountain wind, fluttering silk currents, and a dignified clear celadon porcelain chord shimmer, grand yet clean airy deployment, dry foley, no music, 0.54 seconds.
- **变体微调**：`_1` 低频风压铺开更宏大，`_2` 外圈清风与青瓷共鸣更通透。

### 27. `sulan_domain_collapse` · 风域归阵收阵塌缩
- **文件**：`domain_collapse_1.ogg`（0.62s）、`domain_collapse_2.ogg`（0.62s）
- **类型**：世界音 · 单次
- **触发**：风域归阵主动或自动收阵，将阵内气流瞬间向中心聚拢塌缩
- **提示词**：
  > Dramatic wind domain collapsing inward to a single point, swift inward gale pull pausing for a split-second eerie vacuum hush, then slamming together with a deep unified low-frequency air-pressure convergence boom and resonant celadon porcelain harmonic chime, impactful clean finale, dry foley, no music, 0.62 seconds.
- **变体微调**：`_1` 真空顿挫与低频聚风冲击更明显，`_2` 收束后的青瓷余韵更长更清亮。

---

## 八、通用输入拒绝提示（1 个事件 / 2 个文件）

### 28. `sulan_reject` · 施放拒绝提示
- **文件**：`reject_1.ogg`（0.15s）、`reject_2.ogg`（0.15s）
- **类型**：本人提示音 / 世界音 · 单次
- **触发**：Q 方向无风眼/墙体阻挡、R 附近无合法风眼等输入拒绝反馈
- **提示词**：
  > Very short muted rejection cue matching a porcelain-and-wind theme, brief low damped ceramic tap with a tiny soft puff of dead air, understated clean UI-friendly invalid-action feedback, dry, no music, 0.15 seconds.
- **变体微调**：`_1` 略低沉钝瓷轻叩，`_2` 偏极短泄风声。
