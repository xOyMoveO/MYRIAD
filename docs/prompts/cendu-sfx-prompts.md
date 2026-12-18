# 渡卫·岑渡（`cendu`）音效重做清单与生成提示词

本文档汇总了角色 **渡卫·岑渡（`cendu`）** 在 `MYRIAD` 中的全部 **24 个音效事件、共 48 个 `.ogg` 音频文件**（注册于 `ModSounds.java` 与 `sounds.json`，存放于 `src/main/resources/assets/myriad/sounds/skill/cendu/`），不含任何语音内容。按技能模块分组，并为每条音效提供可直接用于音效生成模型（ElevenLabs SFX、Stable Audio、MMAudio、AudioGen 等）的英文提示词与时长参考。

---

## 全局音色与导出规范

### 1. 角色声学定位（Sonic Identity）
- **核心材质**：白蜡硬木长矛杆（dense seasoned ash-wood spear shaft knock & grip）、精锻钢矛尖（forged steel spearhead thrust & clear metallic ring）、江河潮水与破浪水汽（river tide surge, cresting water swell, crisp crashing spray）、素绸衣袖掠风（light woven silk & cloth whip）。
- **核心听觉区分**：岑渡的核心机制是**距离区间判定**与**潮峰层数**：
  - 命中反馈必须听觉分明：**近身矛杆（`wood`）= 沉实木杆闷击**；**矛尖（`ring`）= 清亮精钢颤鸣**；**4–6 格完美甜区（`perfect`）= 清越通透的水钢共鸣**。
  - 潮峰提示必须逐级上扬：**`crest1` → `crest2` → `crest3`** 音高与浪势逐层增强，退潮 `ebb` 明显下行回落。
- **风格边界**：沉稳大气的东方江渡长枪卫士质感；避免轻飘魔法水泡音、工业机械音、刀剑切风式细碎高音或明显音乐旋律。
- **混响控制**：所有提示词默认要求 `dry, clean studio foley, no music, no background ambience`，避免混入过大空间混响导致 Minecraft 世界音频发糊。

### 2. 导出与替换要求
- **路径与格式**：覆盖至 `src/main/resources/assets/myriad/sounds/skill/cendu/<文件名>.ogg`，编码为 OGG Vorbis，`44100 Hz`、**单声道（Mono）**。
- **起音与尾音**：普攻刺击、三区间命中与截停音效开头静音控制在 `< 15 ms`，尾段衰减平滑无爆音。
- **双变体文件（`_1` / `_2`）**：岑渡全部 24 个事件均配置了 `_1.ogg` 与 `_2.ogg` 两个随机池文件。用同一提示词更换 seed 或按微调方向略微区分质感，避免高频连刺与叠层时产生机械重复感。

---

## 一、长矛普攻四连与三区间命中反馈（8 个事件 / 16 个文件）

### 1. `cendu_jab1` · 普攻一段直刺
- **文件**：`jab1_1.ogg`（0.18s）、`jab1_2.ogg`（0.18s）
- **类型**：世界音 · 单次
- **触发**：长矛 7 格贯穿普攻第一段直刺
- **提示词**：
  > Crisp forward long-spear thrust cutting through air, brisk wooden shaft slide with a focused steel spearhead whoosh and faint river-spray mist whisper, disciplined martial polearm jab, no hit impact, dry foley, no music, 0.18 seconds.
- **变体微调**：`_1` 偏矛尖破空，`_2` 略带木杆滑动感。

### 2. `cendu_jab2` · 普攻二段回挑直刺
- **文件**：`jab2_1.ogg`（0.19s）、`jab2_2.ogg`（0.19s）
- **类型**：世界音 · 单次
- **触发**：长矛普攻第二段衔接突刺
- **提示词**：
  > Agile second consecutive long-spear thrust, slightly brighter faster air-piercing whoosh with crisp polearm whip and light water-droplet breeze hiss, fluid polearm combo, no hit impact, dry foley, no music, 0.19 seconds.
- **变体微调**：`_1` 破空更紧促，`_2` 尾段水汽感稍明显。

### 3. `cendu_jab3` · 普攻三段疾刺
- **文件**：`jab3_1.ogg`（0.21s）、`jab3_2.ogg`（0.21s）
- **类型**：世界音 · 单次
- **触发**：长矛普攻第三段高速直刺
- **提示词**：
  > High-speed third long-spear lunging thrust, sharp elevated whistling air cut and taut steel spearhead zip carrying a brisk spray of tidal air, escalating spear combo, no hit impact, dry foley, no music, 0.21 seconds.
- **变体微调**：`_1` 高频刺风更锐，`_2` 略带清脆水花甩动。

### 4. `cendu_jab4` · 普攻四段沉力贯穿刺
- **文件**：`jab4_1.ogg`（0.26s）、`jab4_2.ogg`（0.26s）
- **类型**：世界音 · 单次
- **触发**：长矛普攻第四段收尾重刺
- **提示词**：
  > Heavy full-extension finishing long-spear thrust, deep forceful low-mid air punch driven by a solid hardwood shaft with a weighty rushing tidal-current surge and resolute spearhead snap, dry combat foley, no music, 0.26 seconds.
- **变体微调**：`_1` 偏重低频推风感，`_2` 尾段潮涌水声略厚。

### 5. `cendu_silk` · 素绸衣袂掠风
- **文件**：`silk_1.ogg`（0.24s）、`silk_2.ogg`（0.24s）
- **类型**：本人叠加音 / 逐潮刺起势 · 单次
- **触发**：普攻挥刺时本人叠加的衣袂/枪缨拂风声，以及「逐潮刺」冲刺起势
- **提示词**：
  > Crisp silk spear-tassel and martial robe sleeve snapping swiftly through damp river air, clean soft cloth whip and light fluttering fabric rustle, no metallic ring, dry close-up foley, no music, 0.24 seconds.
- **变体微调**：`_1` 枪缨甩动更脆，`_2` 衣袖拂风更柔和。

### 6. `cendu_wood` · 近身矛杆闷击（< 2.5 格）
- **文件**：`wood_1.ogg`（0.18s）、`wood_2.ogg`（0.18s）
- **类型**：世界音 · 单次
- **触发**：普攻或技能以近身矛杆区间命中目标（90% 伤害，触发「撑岸」）
- **提示词**：
  > Solid close-range blunt hit with a dense seasoned hardwood spear shaft, punchy dry low-mid wooden knock and firm staff thud against armor, clearly wooden and un-metallic to distinguish shaft hits from spearhead hits, dry foley, no music, 0.18 seconds.
- **变体微调**：`_1` 偏沉实硬木闷响，`_2` 敲击瞬态略脆。

### 7. `cendu_ring` · 矛尖精钢命中（6–7 格）
- **文件**：`ring_1.ogg`（0.51s）、`ring_2.ogg`（0.51s）
- **类型**：世界音 · 单次
- **触发**：普攻或技能以矛尖区间命中目标（115% 伤害，叠加潮峰）
- **提示词**：
  > Precise steel spearhead piercing impact at long reach, sharp clean metallic puncture immediately blooming into a clear sustained high-steel tuning-fork ring, unmistakable tip-hit reward cue, dry foley, no music, 0.50 seconds.
- **变体微调**：`_1` 钢鸣清亮悠长，`_2` 刺中瞬态更干脆。

### 8. `cendu_perfect` · 完美距离甜区共鸣（4–6 格）
- **文件**：`perfect_1.ogg`（0.49s）、`perfect_2.ogg`（0.49s）
- **类型**：世界音 · 单次
- **触发**：普攻或技能以 4–6 格完美距离命中目标（最高增伤 + 移速 + 冷却返还）
- **提示词**：
  > Masterful sweet-spot spear strike resonance, crisp pinpoint forged-steel hit harmonizing cleanly with a pure bright resonant bell-like ring and subtle shimmering river-water splash burst, deeply satisfying precision reward feedback, dry foley, no music, 0.49 seconds.
- **变体微调**：`_1` 偏清越金属共鸣，`_2` 尾段水光溅鸣略明显。

---

## 二、潮峰层数与被动 · 留距 / 撑岸（6 个事件 / 12 个文件）

### 9. `cendu_crest1` · 潮峰一层
- **文件**：`crest1_1.ogg`（0.28s）、`crest1_2.ogg`（0.28s）
- **类型**：本人提示音 · 单次
- **触发**：潮峰叠至 1 层
- **提示词**：
  > Subtle rising river-tide charge cue stage one, gentle low-mid swelling water rush layered with a warm soft resonant wood-and-water chime, calm initial momentum building, dry foley, no music, 0.28 seconds.
- **变体微调**：`_1` 偏温润水流涌起，`_2` 共鸣音略清晰。

### 10. `cendu_crest2` · 潮峰二层
- **文件**：`crest2_1.ogg`（0.34s）、`crest2_2.ogg`（0.34s）
- **类型**：本人提示音 · 单次
- **触发**：潮峰叠至 2 层（音高与浪势较一层明显上扬）
- **提示词**：
  > Rising river-tide charge cue stage two, stronger mid-pitched cresting wave surge layered with a clearer ascending resonant steel-and-water harmonic chime, heightened tidal momentum, dry foley, no music, 0.34 seconds.
- **变体微调**：`_1` 浪涌推进感更强，`_2` 上扬清鸣更亮。

### 11. `cendu_crest3` · 满三层潮峰就绪
- **文件**：`crest3_1.ogg`（0.52s）、`crest3_2.ogg`（0.52s）
- **类型**：本人提示音 · 单次
- **触发**：潮峰叠满 3 层（下次技能升级为满潮形态）
- **提示词**：
  > Peak full-tide empowerment ready cue stage three, vigorous surging river crest peaking into a radiant sustained forged-steel and crystalline water harmonic chord, authoritative full-charge readiness signal, dry foley, no music, 0.52 seconds.
- **变体微调**：`_1` 满潮水势更饱满，`_2` 钢鸣和声尾韵更通透。

### 12. `cendu_ebb` · 潮峰消退 / 退潮
- **文件**：`ebb_1.ogg`（0.38s）、`ebb_2.ogg`（0.38s）
- **类型**：本人提示音 · 单次
- **触发**：潮峰过期退层或满潮消耗后的退潮反馈
- **提示词**：
  > Gentle receding river tide sound, descending watery sigh and softly falling muted harmonic tone as tidal energy ebbs away, calm clear expiration cue, dry foley, no music, 0.38 seconds.
- **变体微调**：`_1` 退水水流声略明显，`_2` 下行衰减更轻柔。

### 13. `cendu_shield` · 撑岸护盾展开
- **文件**：`shield_1.ogg`（0.28s）、`shield_2.ogg`（0.28s）
- **类型**：世界音 · 单次
- **触发**：被动「撑岸」近身杆击命中敌方英雄获得持续 1.5 秒护盾
- **提示词**：
  > Defensive water-and-wood barrier bracing around a spearman, solid low hardwood staff ground-brace thump wrapped in a tight enveloping surge of dense protective river water, sturdy grounded shield cue, dry foley, no music, 0.28 seconds.
- **变体微调**：`_1` 偏重沉实护盾稳固感，`_2` 水幕包覆感稍明显。

### 14. `cendu_break` · 撑岸护盾击破
- **文件**：`break_1.ogg`（0.43s）、`break_2.ogg`（0.43s）
- **类型**：世界音 · 单次
- **触发**：「撑岸」护盾被敌方击破并减速周围 2.5 格敌人
- **提示词**：
  > Protective water shield shattering outward under impact, crisp cracking pressure pop bursting into a heavy splashing wave scatter and quick downward dampened resonant snap, clear shield-break slow burst, dry foley, no music, 0.43 seconds.
- **变体微调**：`_1` 破盾脆裂感更强，`_2` 溅射水浪减速感更饱满。

---

## 三、机动与架矛 · 逐潮刺 / 让岸 / 架渡（4 个事件 / 8 个文件）

### 15. `cendu_step` · 让岸撤步
- **文件**：`step_1.ogg`（0.24s）、`step_2.ogg`（0.24s）
- **类型**：世界音 / 本人节奏音 · 单次
- **触发**：W「让岸」向后/斜向撤退 4 格，以及满潮移速步伐提示
- **提示词**：
  > Nimble martial retreating footwork across damp river stone, crisp swift backstep push-off with a brisk low-mid water-mist swoosh and taut wooden spear-shaft pull-back, agile spacing reset, dry foley, no music, 0.24 seconds.
- **变体微调**：`_1` 偏轻快蹬地撤步，`_2` 带水汽滑步感。

### 16. `cendu_dodge` · 让岸避招获潮
- **文件**：`dodge_1.ogg`（0.32s）、`dodge_2.ogg`（0.32s）
- **类型**：世界音 · 单次
- **触发**：W「让岸」成功避开原本会命中自身的来招，独立获得 1 层潮峰
- **提示词**：
  > Crisp evasive dodge reward cue with a water-spear theme, swift slipping splash-whoosh rising cleanly into a bright rippling water-chime glint, nimble counter-spacing payoff, dry foley, no music, 0.32 seconds.
- **变体微调**：`_1` 闪避滑风更脆，`_2` 水波清鸣更亮。

### 17. `cendu_guard` · 架渡起势架矛
- **文件**：`guard_1.ogg`（0.29s）、`guard_2.ogg`（0.29s）
- **类型**：世界音 · 单次
- **触发**：E-A「架渡」准备 0.25 秒后定向横枪架矛 0.75 秒
- **提示词**：
  > Resolute spearman planting a heavy hardwood spear butt firmly into stone ground to brace against a charge, deep solid wooden plant thud with a crisp steel spearhead lock-in clack, immovable defensive stance, dry foley, no music, 0.29 seconds.
- **变体微调**：`_1` 偏重矛尾顿地沉响，`_2` 横枪扣锁钢声略明显。

### 18. `cendu_catch` · 架渡截停敌方突进
- **文件**：`catch_1.ogg`（0.36s）、`catch_2.ogg`（0.36s）
- **类型**：世界音 · 单次（音量较高 0.75）
- **触发**：「架渡」成功截停冲入的敌方英雄（0.8 秒眩晕 + 潮峰 + 回潮反刺窗口）
- **提示词**：
  > Authoritative anti-dash spear intercept stopping a charging opponent dead in their tracks, hard solid hardwood-and-steel parry crunch snapping into a commanding resonant metallic bell ring and crashing water recoil, high-impact defensive counter, dry foley, no music, 0.36 seconds.
- **变体微调**：`_1` 截停碰撞更沉重，`_2` 精钢共鸣反制感更清越。

---

## 四、蓄力与终极技 · 量潮 / 闭渡 / 破潮（6 个事件 / 12 个文件）

### 19. `cendu_draw` · 量潮收矛蓄力
- **文件**：`draw_1.ogg`（0.30s）、`draw_2.ogg`（0.30s）
- **类型**：世界音 · 单次
- **触发**：E-B「量潮」拉回长矛蓄力起手（最长蓄力 1.5 秒）
- **提示词**：
  > Long spear drawing back to build thrust tension, taut hardwood shaft sliding briskly through gloved hands accompanied by rising inward air-suction and gathering river-current rumble, focused charged anticipation, dry foley, no music, 0.30 seconds.
- **变体微调**：`_1` 偏木杆抽拉质感，`_2` 聚水蓄压感稍强。

### 20. `cendu_wave` · 满潮贯穿水波
- **文件**：`wave_1.ogg`（0.78s）、`wave_2.ogg`（0.78s）
- **类型**：世界音 · 单次
- **触发**：满 3 层潮峰施放「量潮」或「裂潮贯江」时向前发射的贯穿潮波
- **提示词**：
  > Powerful concentrated river-wave surge shooting forward in a straight line, deep rolling aquatic boom erupting into a roaring pressurized water-jet torrent with crisp foaming spray and resonant low-end current momentum, dry foley, no music, 0.78 seconds.
- **变体微调**：`_1` 低频浪涛推动力更厚，`_2` 水流飞溅与贯穿速度感更强。

### 21. `cendu_sweep` · 闭渡 / 横江断潮横扫
- **文件**：`sweep_1.ogg`（0.88s）、`sweep_2.ogg`（0.88s）
- **类型**：世界音 · 单次
- **触发**：终极技「闭渡」（或满潮「横江断潮」）大范围 110°–140° 横扫断潮
- **提示词**：
  > Massive ultimate polearm tidal sweep clearing a wide arc, deep gathering river-swell erupting into a thunderous broad sweeping water-curtain whoosh, heavy whipping spear shaft momentum, and crashing wave wall breaking outward, grand martial climax, dry foley, no music, 0.88 seconds.
- **变体微调**：`_1` 断江重浪低频更深沉，`_2` 横扫风浪与水幕撕裂感更宽广。

### 22. `cendu_rush` · 破潮 / 裂潮贯江冲锋
- **文件**：`rush_1.ogg`（0.59s）、`rush_2.ogg`（0.59s）
- **类型**：世界音 · 单次
- **触发**：终极技「破潮」（或满潮「裂潮贯江」）持矛向前冲锋 6 格破浪突刺
- **提示词**：
  > Explosive forward spear-charge splitting through roaring river rapids, intense accelerating rush of pressurized water and cutting wind propelled by a heavy polearm lunge, surging unstoppable momentum, dry foley, no music, 0.59 seconds.
- **变体微调**：`_1` 破浪推水轰鸣更重，`_2` 疾冲切风与水花飞溅更锐利。

### 23. `cendu_fracture` · 裂潮破甲冲击
- **文件**：`fracture_1.ogg`（0.26s）、`fracture_2.ogg`（0.26s）
- **类型**：世界音 · 单次
- **触发**：「裂潮贯江」贯穿波命中目标、降低 20% 物理防御
- **提示词**：
  > Sharp armor-shredding tidal spear impact, crisp high-pressure steel-point crack puncturing solid armor plates followed by a brisk pressurized water-burst snap, clear defense-break feedback, dry foley, no music, 0.26 seconds.
- **变体微调**：`_1` 偏脆裂破甲瞬态，`_2` 高压水裂感略强。

### 24. `cendu_flurry` · 余潮连刺 / 满潮加速就绪
- **文件**：`flurry_1.ogg`（0.42s）、`flurry_2.ogg`（0.42s）
- **类型**：本人提示音 · 单次
- **触发**：「裂潮贯江」命中触发 2.5 秒 +20% 攻速「余潮连刺」或「回潮反刺」强化窗口开启
- **提示词**：
  > Invigorating rapid-thrust empowerment cue for a river spearman, quick rhythmic triple ripple of bright shimmering water drops rising into a brisk crisp steel spear-ring flourish, agile attack-speed surge ready, dry foley, no music, 0.42 seconds.
- **变体微调**：`_1` 偏清脆钢鸣与连拍律动，`_2` 水波涟漪上扬感更明显。
