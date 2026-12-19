# 居合·朔（`shuo`）音效重做清单与生成提示词

本文档汇总了角色 **居合·朔（`shuo`）** 在 `MYRIAD` 中的全部 **27 个音效事件、共 41 个 `.ogg` 音频文件**（注册于 `ModSounds.java` 与 `sounds.json`，存放于 `src/main/resources/assets/myriad/sounds/skill/shuo/`），不含任何语音内容。按技能模块分组，并为每条音效提供可直接用于音效生成模型（ElevenLabs SFX、Stable Audio、MMAudio、AudioGen 等）的英文提示词与时长参考。

---

## 全局音色与导出规范

### 1. 角色声学定位（Sonic Identity）
- **核心材质**：冷锻薄刃长刀（razor-thin high-carbon steel katana blade）、黑漆木鞘与金属口金落锁（dark lacquered wooden scabbard & crisp metal koiguchi lock-click）、冷夜劲风与紧身武服掠动（sharp cold air slice & restrained dark cloth）、精炼金铁格挡鸣响（clean high-tension steel clash）。
- **风格边界**：冷峻克制的月夜居合决斗者质感，强调**极短极利的瞬态切风、清晰的出鞘/归鞘落锁机械感、干脆利落的冷钢泛音**；避免奇幻魔法光束声、厚重战锤钝击、拖泥带水的大混响或多余音乐旋律。
- **混响控制**：所有提示词默认要求 `dry, clean studio foley, no music, no background ambience`，避免混入过大空间混响导致 Minecraft 世界音频发糊。

### 2. 导出与替换要求
- **路径与格式**：覆盖至 `src/main/resources/assets/myriad/sounds/skill/shuo/<文件名>.ogg`，编码为 OGG Vorbis，`48000 Hz`（或 `44100 Hz`）、**单声道（Mono）**。
- **起音与尾音**：拔刀、格挡、斩箭等瞬间反馈音效开头静音控制在 `< 10 ms`，尾音自然衰减无截断咔嗒声。
- **多变体文件（`_1` / `_2` / `_3`）**：同事件下有 2–3 个变体文件时，用同一提示词更换 seed 或按微调提示生成轻微音高/质感差异，避免连斩或连续踏步时产生机械重复感。

---

## 一、基础拔刀、归鞘与蓄势（6 个事件 / 6 个文件）

### 1. `shuo_draw` · 拔刀出鞘
- **文件**：`draw.ogg`（0.26s）
- **类型**：世界音 · 单次
- **触发**：从收鞘态拔刀起手（普攻月闪、回风纳刀、拔刀技能释放）
- **提示词**：
  > Crisp cold-steel katana drawn swiftly from a dark lacquered wooden scabbard, tight metallic slide ring accelerating into a razor-sharp breath of air, restrained iaido draw, clean instant attack, dry foley, no music, 0.26 seconds.

### 2. `shuo_sheathe` · 归鞘落锁
- **文件**：`sheathe.ogg`（0.24s）
- **类型**：世界音 · 单次（音量较高 0.58，与刀痕引爆同拍）
- **触发**：主动归鞘、回风纳刀落锁、鞘返反击瞬归
- **提示词**：
  > Decisive katana sheathing lock-in click, brief sleek steel slide snapping firmly into a lacquered wooden scabbard with a crisp authoritative metallic tsuba-latch clack, iconic iaido finale lock, dry foley, no music, 0.24 seconds.

### 3. `shuo_friction` · 纳刀滑鞘摩擦
- **文件**：`friction_1.ogg`（0.35s）
- **类型**：世界音 · 单次
- **触发**：出鞘态按右键原地归鞘或技能后段归鞘滑入过程
- **提示词**：
  > Controlled steel katana spine gliding smoothly back into a lacquered wooden scabbard, subtle whispering metal-on-wood friction scrape with restrained tension, quiet deliberate iaido recovery, dry close-up foley, no music, 0.35 seconds.

### 4. `shuo_charge` · 收鞘拔刀蓄势
- **文件**：`charge.ogg`（0.38s）
- **类型**：世界音 · 单次
- **触发**：一闪、断流等收鞘技能前摇蓄势
- **提示词**：
  > Tense iaido stance charging before an unsheathe strike, slight thumb-pop loosening a steel sword guard from its lacquered sheath, subtle tight metallic friction and hushed drawing-in air tension, restrained lethal readiness, dry foley, no music, 0.38 seconds.

### 5. `shuo_slash` · 通用居合斩击
- **文件**：`slash.ogg`（0.30s）
- **类型**：世界音 · 单次
- **触发**：回风纳刀、出鞘追风、出鞘空破等常规技能斩击
- **提示词**：
  > Sharp disciplined katana sword slash slicing cleanly through cold night air, sleek narrow steel whoosh paired with a subtle crisp coat fabric flick, precise martial cut without impact hit, dry foley, no music, 0.30 seconds.

### 6. `shuo_ready` · 藏锋满势就绪
- **文件**：`ready_1.ogg`（0.30s）
- **类型**：世界音 · 单次
- **触发**：被动「藏锋」刀势蓄满至 100 点瞬间
- **提示词**：
  > Subtle crisp high-tension steel resonance cue indicating full iaido sword focus, brief sleek blade shimmer rising into a pure restrained cold-iron chime, minimal poised readiness signal, dry foley, no music, 0.30 seconds.

---

## 二、出鞘四段普攻斩击（4 个事件 / 12 个文件）

### 7. `shuo_cut_down` · 出鞘下劈斩
- **文件**：`cut_down_1.ogg`（0.26s）、`cut_down_2.ogg`（0.26s）、`cut_down_3.ogg`（0.26s）
- **类型**：世界音 · 单次
- **触发**：出鞘态普攻下劈动作
- **提示词**：
  > Crisp downward katana cleave cutting cleanly through air, focused mid-low steel slice with sharp edge whistle and subtle downward gravity weight, disciplined swordsmanship, no hit impact, dry foley, no music, 0.26 seconds.
- **变体微调**：`_1` 标准下劈，`_2` 略快略脆，`_3` 刃风略沉。

### 8. `shuo_cut_rise` · 出鞘上挑斩
- **文件**：`cut_rise_1.ogg`（0.21s）、`cut_rise_2.ogg`（0.21s）、`cut_rise_3.ogg`（0.21s）
- **类型**：世界音 · 单次
- **触发**：出鞘态普攻快速上挑斩
- **提示词**：
  > Quick ascending diagonal katana upward cut, brighter higher-pitched slicing air whip with agile thin steel ring, swift crisp martial motion, no hit impact, dry foley, no music, 0.21 seconds.
- **变体微调**：`_1` 清脆快挑，`_2` 高频刃风更尖锐，`_3` 收尾更短促。

### 9. `shuo_cut_sweep` · 出鞘横扫斩
- **文件**：`cut_sweep_1.ogg`（0.29s）、`cut_sweep_2.ogg`（0.29s）、`cut_sweep_3.ogg`（0.29s）
- **类型**：世界音 · 单次
- **触发**：出鞘态大弧度横向扫斩
- **提示词**：
  > Wide horizontal sweeping katana slash, broader low-mid rushing blade arc cutting smoothly across air with a keen steel whistle and quiet dark fabric flutter, clean controlled sweep, dry foley, no music, 0.29 seconds.
- **变体微调**：`_1` 标准横扫，`_2` 弧风略宽厚，`_3` 金属切风泛音更亮。

### 10. `shuo_cut_return` · 出鞘回斩收势
- **文件**：`cut_return_1.ogg`（0.24s）、`cut_return_2.ogg`（0.24s）、`cut_return_3.ogg`（0.24s）
- **类型**：世界音 · 单次
- **触发**：出鞘态反手回切收势斩
- **提示词**：
  > Snappy reverse backhand katana return cut, tight whistling steel flick snapping sharply back into guard position, nimble precise swordsmanship, no hit impact, dry foley, no music, 0.24 seconds.
- **变体微调**：`_1` 利落回切，`_2` 音高略高，`_3` 收刀顿挫感略强。

---

## 三、身法、鞘返格挡与见切追拔（6 个事件 / 10 个文件）

### 11. `shuo_step` · 纳刀·踏月步
- **文件**：`step_1.ogg`（0.18s）、`step_2.ogg`（0.18s）
- **类型**：世界音 · 单次
- **触发**：收鞘态「纳刀·踏月步」撤步或侧向/前踏闪避
- **提示词**：
  > Swift silent martial arts sidestep dash, quick crisp cloth coat snap and brief agile rush of cold air with a faint light boot scuff, nimble evasive footwork, dry foley, no music, 0.18 seconds.
- **变体微调**：`_1` 偏衣袂疾风，`_2` 略带轻巧踏地蹬步感。

### 12. `shuo_graze` · 踏月步擦身闪避
- **文件**：`graze_1.ogg`（0.15s）、`graze_2.ogg`（0.15s）
- **类型**：世界音 · 单次
- **触发**：踏月步惊险擦身避开攻击（返还 20% 冷却并获 15 点刀势）
- **提示词**：
  > Ultra-short razor-close graze dodge cue, sharp high-speed air-zip slicing past a blade edge with a tiny crisp cold-steel glint ping, thrilling narrow-escape feedback, dry foley, no music, 0.15 seconds.
- **变体微调**：`_1` 破空擦风略明显，`_2` 刀锋清鸣闪点更脆。

### 13. `shuo_parry` · 鞘返·普通格挡
- **文件**：`parry.ogg`（0.34s）
- **类型**：世界音 · 单次
- **触发**：收鞘「鞘返」后 4 刻普通格挡成功（获得 30 点刀势）
- **提示词**：
  > Solid katana scabbard and hilt parry deflecting an incoming weapon strike, crisp forged-steel clash with controlled iron vibration and firm lacquered-wood brace thud, decisive defensive block, dry foley, no music, 0.34 seconds.

### 14. `shuo_perfect` · 鞘返·完美格挡
- **文件**：`perfect_1.ogg`（0.20s）、`perfect_2.ogg`（0.20s）
- **类型**：世界音 · 单次
- **触发**：收鞘「鞘返」前 3 刻完美格挡成功（获得 50 点刀势、强化反击）
- **提示词**：
  > Pristine split-second perfect sword parry, razor-sharp ringing high-carbon steel strike instantly locking into a crystalline cold-iron harmonic chime, clean triumphant counter-parry feedback, dry foley, no music, 0.20 seconds.
- **变体微调**：`_1` 偏清越钢鸣，`_2` 撞击瞬态与落锁脆感更紧凑。

### 15. `shuo_pursuit` · 见切·追拔就绪
- **文件**：`pursuit_1.ogg`（0.21s）
- **类型**：世界音 · 单次（触发时常与 `sheathe` 叠加）
- **触发**：被动「见切」赋予或刷新「追拔」（免除下一次拔刀前摇）
- **提示词**：
  > Tight crisp iaido counter-readiness cue, swift sharp steel-latch click rising into a short piercing blade-edge shimmer, lethal instant-draw opportunity armed, dry foley, no music, 0.21 seconds.

### 16. `shuo_break_arrow` · 回月斩斩落投射物
- **文件**：`break_arrow_1.ogg`（0.12s）、`break_arrow_2.ogg`（0.12s）
- **类型**：世界音 · 单次
- **触发**：出鞘「回月斩」横扫斩落范围内敌方箭矢/投射物
- **提示词**：
  > Ultra-short crisp katana slicing cleanly through an incoming projectile in mid-air, sharp high-frequency metallic snip and tiny snapping wooden/metal deflection click, clean surgical intercept, dry foley, no music, 0.12 seconds.
- **变体微调**：`_1` 偏利落钢刃剪断感，`_2` 高频弹开脆响略亮。

---

## 四、刀痕体系、一闪与断流（5 个事件 / 7 个文件）

### 17. `shuo_mark` · 藏锋刀痕刻入
- **文件**：`mark_1.ogg`（0.15s）、`mark_2.ogg`（0.15s）
- **类型**：世界音 · 单次
- **触发**：满势普攻、一闪、回风纳刀、强化残月三式在目标身上刻下刀痕
- **提示词**：
  > Very short surgical steel-mark imprint sound, sharp fine katana edge nicking cleanly with a delicate high-pitched cold metallic sting, subtle delayed-slash mark applied, dry foley, no music, 0.15 seconds.
- **变体微调**：`_1` 偏清细冷钢刻痕，`_2` 音高略亮。

### 18. `shuo_burst` · 刀痕落锁引爆
- **文件**：`burst_1.ogg`（0.26s）、`burst_2.ogg`（0.26s）
- **类型**：世界音 · 单次
- **触发**：归鞘落锁主动引爆 24 格内刀痕或刀痕叠满/到期结算
- **提示词**：
  > Delayed iaido slash mark rupturing cleanly at the instant of sheathing, tight sudden slicing air-rip bursting outward with a sharp resonant steel snap and compact low-mid impact thump, crisp anime-grounded sword finisher payoff, dry foley, no music, 0.26 seconds.
- **变体微调**：`_1` 偏利落空气撕裂感，`_2` 金属爆鸣质感略强。

### 19. `shuo_flash` · 收鞘·一闪突进
- **文件**：`flash_1.ogg`（0.31s）
- **类型**：世界音 · 单次
- **触发**：收鞘「一闪」高速穿行 8–10 格居合拔刀突进
- **提示词**：
  > Blindingly fast iaido dash-unsheathe strike, explosive crisp steel draw immediately whipping into a razor-thin supersonic wind-shear streak tearing forward, lethal straight-line lunge, dry foley, no music, 0.31 seconds.

### 20. `shuo_reverse` · 断流反斩 / 回澜双斩
- **文件**：`reverse_1.ogg`（0.24s）
- **类型**：世界音 · 单次
- **触发**：收鞘「断流」沿原线反斩、出鞘「回澜双斩」双段斩击
- **提示词**：
  > Whip-fast reverse counter-slash with a razor katana, tight backward-snapping blade whistle colliding with a crisp metallic edge ring, sudden directional cutback, dry foley, no music, 0.24 seconds.

### 21. `shuo_interrupt` · 强化断流打断施法
- **文件**：`interrupt_1.ogg`（0.35s）
- **类型**：世界音 · 单次
- **触发**：强化「断流」双斩全中沉默并实际打断敌方英雄施法
- **提示词**：
  > Decisive spell-interrupting katana severing strike, sharp forceful steel clash slicing cleanly through tension followed by a damped snapping cutoff and brief cold-iron ring, authoritative silence-break feedback, dry foley, no music, 0.35 seconds.

---

## 五、终极技 · 无声一线、残月三式与斩杀（6 个事件 / 6 个文件）

### 22. `shuo_silent` · 无声一线蓄势
- **文件**：`silent_1.ogg`（0.56s）
- **类型**：世界音 · 单次
- **触发**：终极技「无声一线」收鞘 14 行动刻蓄势前摇
- **提示词**：
  > Ominous restrained ultimate iaido buildup, slow deliberate thumb-release of a steel katana inside a dark lacquered scabbard drawing in a hushed low-frequency air vacuum and taut whispering cold-iron vibration, deadly calm before the flash, dry foley, no music, 0.56 seconds.

### 23. `shuo_finish` · 无声一线落锁终结
- **文件**：`finish_1.ogg`（0.47s）
- **类型**：世界音 · 单次
- **触发**：穿行 15 格停步后 10 行动刻落锁引爆终极斩击
- **提示词**：
  > Climactic ultimate iaido finisher detonation, dead-crisp heavy scabbard lock-click triggering a deep resonant shockwave slash-rip and ringing cold forged-steel harmonic sustain, unforgettable lethal execution payoff, dry foley, no music, 0.47 seconds.

### 24. `shuo_kill` · 斩杀确认清鸣
- **文件**：`kill_1.ogg`（0.42s）
- **类型**：世界音 · 单次
- **触发**：朔完成敌方英雄击杀时的专属收刃清鸣
- **提示词**：
  > Dignified cold-steel kill-confirm resonance for an iaido master, sleek blade-flick shedding air followed by a pure lingering silver-iron bell chime tapering smoothly into stillness, calm lethal finality, dry foley, no music, 0.42 seconds.

### 25. `shuo_moon_1` · 残月三式·第一式
- **文件**：`moon_1_1.ogg`（0.24s）
- **类型**：世界音 · 单次
- **触发**：终极技「残月三式」第一刀收鞘拔斩
- **提示词**：
  > Crescent iaido three-hit combo first strike, crisp swift katana draw sweeping into a tight curved cold-wind slash with bright steel edge focus, poised opening arc, dry foley, no music, 0.24 seconds.

### 26. `shuo_moon_2` · 残月三式·第二式
- **文件**：`moon_2_1.ogg`（0.26s）
- **类型**：世界音 · 单次
- **触发**：终极技「残月三式」第二刀追斩（音高与锐度较第一式抬升）
- **提示词**：
  > Crescent iaido three-hit combo second strike, faster sharper ascending reverse katana arc with heightened ringing steel overtone and brisk rushing air momentum, escalating combo intensity, dry foley, no music, 0.26 seconds.

### 27. `shuo_moon_3` · 残月三式·第三式终斩
- **文件**：`moon_3_1.ogg`（0.35s）
- **类型**：世界音 · 单次
- **触发**：终极技「残月三式」第三刀大范围终结斩（强化留痕）
- **提示词**：
  > Crescent iaido three-hit combo final third strike, full-power sweeping steel crescent cleave with deep rushing wind pressure, authoritative ringing high-carbon blade resonance, and crisp clean cutoff, decisive combo climax, dry foley, no music, 0.35 seconds.
