# 铆钉（`rivet`）音效重做清单与生成提示词

本文档汇总了角色 **铆钉（`rivet`）** 在 `MYRIAD` 中的全部 **46 个音效事件、共 59 个 `.ogg` 音频文件**（注册于 `ModSounds.java` 与 `sounds.json`，存放于 `src/main/resources/assets/myriad/sounds/rivet/`），按技能模块分组，并为每条音效提供可直接用于音效生成模型（ElevenLabs SFX、Stable Audio、MMAudio、AudioGen 等）的英文提示词与时长参考。

---

## 全局音色与导出规范

### 1. 角色声学定位（Sonic Identity）
- **核心材质**：重型锻钢、液压/气动活塞、电磁锁扣（磁能卡榫）、高张力钢索卷扬机、工业安全警报蜂鸣。
- **风格边界**：硬核近未来工业工程感，强调**厚重低频冲击、清晰金属瞬态、真实气压泄放与机械阻尼**；避免奇幻魔法音效、清脆冷兵器剑鸣、轻飘科幻激光音或多余音乐旋律。
- **混响控制**：所有提示词默认要求 `dry, clean studio foley, no music, no background ambience`，避免混入过大空间混响导致 Minecraft 世界音频发糊。

### 2. 导出与替换要求
- **路径与格式**：覆盖至 `src/main/resources/assets/myriad/sounds/rivet/<文件名>.ogg`，编码为 OGG Vorbis，`44100 Hz`。
- **声道建议**：世界空间播报音（`RivetAudio` 触发）建议导出 **单声道（Mono）** 以获得正确的 3D 距离衰减与方位感；客户端本人提示音（`tone_*`、`callout_*`、`mech_inspect`、`mech_cancel`）及 `relative = true` 的 4 条循环音可保留单声道或立体声。
- **起音与尾音**：打击/机械瞬态音效开头静音控制在 `< 15 ms` 以防手感延迟；4 条 `*_loop` 音效需在 DAW 或音频工具中做首尾交叉淡化（crossfade）以确保无缝循环。
- **多变体文件（`_0` / `_1` / `_2`）**：同事件下有多个文件时，用同一提示词生成多次（不同 seed）或按括号内微调词生成轻微音高/质感差异，避免连放时产生机械重复感。
- **语音短报（`callout_*`）**：第 9 节的 4 条属于中文战术语音短报（非纯 SFX），建议使用 TTS / 语音模型生成低沉干练的成年男声后再叠加对讲机带通滤波（300 Hz–3.2 kHz）。

---

## 一、冲击锤与通用机械反馈（8 个事件 / 13 个文件）

### 1. `rivet_hammer_lift` · 冲击锤蓄压起手
- **文件**：`hammer_lift_0.ogg`（0.28s）、`hammer_lift_1.ogg`（0.30s）
- **类型**：世界音 · 单次
- **触发**：Q 技能「冲击锤」蓄压起手抬锤
- **提示词**：
  > Heavy industrial pneumatic warhammer lifting and priming, brief metallic counterweight shift followed by a pressurized hydraulic piston hiss and tight steel lock-in click, weighty mechanical readiness, punchy short onset, dry foley, no music, 0.3 seconds.
- **变体微调**：`_0` 偏重金属配重上提，`_1` 气压抽吸感略明显。

### 2. `rivet_hammer_swing` · 冲击锤挥击
- **文件**：`swing_0.ogg`（0.28s）、`swing_1.ogg`（0.28s）、`swing_2.ogg`（0.30s）
- **类型**：世界音 / 本地挥击 · 单次
- **触发**：普攻与 Q 技能常规挥锤（第一、二段或无惯性快挥）
- **提示词**：
  > Heavy steel industrial hammer swinging fast through air, dense low-mid wind whoosh layered with subtle hydraulic servo whirr and solid metal inertia, crisp kinetic weight, no impact hit, dry game combat foley, no music, 0.3 seconds.
- **变体微调**：`_0` 标准平挥，`_1` 音高略快略脆（对应二段连击），`_2` 低频风声略沉。

### 3. `rivet_swing_heavy` · 冲击锤重砸
- **文件**：`swing_heavy_0.ogg`（0.38s）、`swing_heavy_1.ogg`（0.40s）
- **类型**：世界音 / 本地挥击 · 单次
- **触发**：普攻第三段重砸、Q 技能蓄满或惯性状态下挥锤
- **提示词**：
  > Massive pressurized hydraulic hammer heavy power swing, deep forceful low-end air whoosh combined with pneumatic thruster burst and heavy forged steel momentum, powerful industrial weight, no wall impact, dry foley, no music, 0.4 seconds.
- **变体微调**：`_0` 强调气动推力爆发，`_1` 强调低频重锤下砸惯性。

### 4. `rivet_charge_loop` · 冲击锤蓄压运转
- **文件**：`charge_loop.ogg`（0.86s）
- **类型**：客户端循环音（`LoopKind.Q_CHARGE`）· **需无缝循环**
- **触发**：长按 Q 技能持续蓄压期间循环播放
- **提示词**：
  > Seamless looping sound of an industrial hydraulic hammer holding high pressure, steady low mechanical compressor hum, subtle pressurized steam hiss, and rhythmic metallic tension vibration, building industrial energy, clean seamless loop, no music, 1.0 second.

### 5. `rivet_mech_latch` · 磁能卡榫锁定
- **文件**：`mech_latch_0.ogg`（0.18s）、`mech_latch_1.ogg`（0.18s）
- **类型**：世界音 · 单次
- **触发**：驻地装甲回充卡扣、应急撑架冷却返还、机械部件扣合
- **提示词**：
  > Crisp industrial electromagnetic latch snapping shut, sharp heavy steel bolt click with brief magnetic relay clack, tight mechanical precision, very short and clean, dry foley, no music, 0.2 seconds.
- **变体微调**：`_0` 清脆金属卡榫，`_1` 略低沉的电磁继电器咬合声。

### 6. `rivet_mech_valve` · 液压阀泄压
- **文件**：`mech_valve.ogg`（0.24s）
- **类型**：世界音 · 单次
- **触发**：钢钉路障自然到期消散、牵引索中途主动断索
- **提示词**：
  > Short industrial pneumatic pressure relief valve venting, sharp metallic pop followed by a quick clean burst of compressed air hiss, crisp mechanical release, dry foley, no music, 0.25 seconds.

### 7. `rivet_mech_inspect` · 冲击锤机械检视
- **文件**：`mech_inspect.ogg`（0.45s）
- **类型**：客户端本人音 · 单次
- **触发**：第一人称检视武器动作
- **提示词**：
  > Close-up mechanical inspection of a heavy industrial impact hammer, rapid sequence of steel latch click, small hydraulic piston check hiss, and solid metal handle grip thud, tactile gunsmithing-style tool foley, dry studio recording, no music, 0.45 seconds.

### 8. `rivet_mech_cancel` · 装置取消泄压
- **文件**：`mech_cancel.ogg`（0.22s）
- **类型**：客户端本人音 · 单次
- **触发**：右键取消战术锚点/路障布置预览
- **提示词**：
  > Subtle mechanical cancel sound, brief downward hydraulic depressurization puff with a soft damped metal switch disengagement click, understated UI-friendly mechanical feedback, dry foley, no music, 0.22 seconds.

---

## 二、被动 · 驻地装甲与应急撑架（5 个事件 / 6 个文件）

### 9. `rivet_armor_lock` · 驻地装甲合拢
- **文件**：`armor_lock.ogg`（0.34s）
- **类型**：世界音 · 单次
- **触发**：被动「驻地装甲」站稳 2 秒生成护盾
- **提示词**：
  > Heavy industrial steel armor plates sliding and locking into place, solid pneumatic clamp followed by a warm low metallic resonance thud, protective fortified weight, dry foley, no music, 0.35 seconds.

### 10. `rivet_armor_fortify` · 完全驻防锁定
- **文件**：`armor_fortify.ogg`（0.46s）
- **类型**：世界音 · 单次
- **触发**：同阵地连续接地 4 秒进入「完全驻防」（击退减免 30%）
- **提示词**：
  > Heavy mechanical fortification lock-down, twin hydraulic stabilizers slamming into ground and clamping tight with a deep steel anchor bolt thud and brief low electromagnetic hum, immovable industrial stability, dry foley, no music, 0.45 seconds.

### 11. `rivet_armor_break` · 驻地装甲破盾
- **文件**：`armor_break.ogg`（0.42s）
- **类型**：世界音 · 单次
- **触发**：驻地护盾被击破（进入 10 秒锁定）
- **提示词**：
  > Industrial armored shield breaking under pressure, sharp metallic plate crack and snapping bolts followed by sudden pneumatic pressure blow-off and brief electrical power-down buzz, dry foley, no music, 0.42 seconds.

### 12. `rivet_strut` · 应急撑架展开
- **文件**：`strut_brace_0.ogg`（0.38s）、`strut_brace_1.ogg`（0.38s）
- **类型**：世界音 · 单次
- **触发**：E 技能「应急撑架」为自身与周围友军展开护盾与抗击退支撑
- **提示词**：
  > Industrial hydraulic support struts rapidly extending and bracing into locked position, crisp telescoping steel snap with pressurized air burst and firm metallic reinforcement clank, sturdy protective foley, dry, no music, 0.38 seconds.
- **变体微调**：`_0` 偏重金属套管弹出锁死，`_1` 气压脉冲护盾感略强。

### 13. `rivet_strut_crush_ready` · 护盾重压蓄能
- **文件**：`strut_crush_ready.ogg`（0.19s）
- **类型**：世界音 / 客户端提示 · 单次
- **触发**：施放应急撑架后进入 6 秒「护盾重压」蓄能窗口
- **提示词**：
  > Short high-pressure hydraulic charge-ready cue, rapid rising metallic pressure whine snapping into a crisp electromagnetic lock ping, industrial weapon overpressure armed, dry foley, no music, 0.2 seconds.

---

## 三、被动 · 破阵节拍（3 个事件 / 4 个文件）

### 14. `rivet_overload_prime` · 破阵节拍就绪
- **文件**：`overload_prime.ogg`（0.16s）
- **类型**：客户端本人音 · 单次
- **触发**：撞墙后触发被动「破阵节拍」，下一次普攻进入强化窗口
- **提示词**：
  > Very short crisp industrial capacitor prime sound, quick mechanical ratchet click with a tight rising metallic charge ping, agile rhythm-ready combat cue, dry, no music, 0.16 seconds.

### 15. `rivet_overload_hit` · 破阵节拍重击
- **文件**：`overload_hit_0.ogg`（0.30s）、`overload_hit_1.ogg`（0.30s）
- **类型**：世界音 · 单次
- **触发**：打出强化普攻命中敌人（追加物理伤害并返还 E/W 冷却）
- **提示词**：
  > Heavy pneumatic piston hammer strike delivering an overloaded impact, punchy forged steel crunch layered with a sharp high-pressure steam snap and tight low-end thump, satisfying industrial melee hit, dry foley, no music, 0.3 seconds.
- **变体微调**：`_0` 偏重钢锤脆裂冲击，`_1` 偏重气压爆破感。

### 16. `rivet_overload_precision` · 精准破阵爆裂
- **文件**：`overload_precision.ogg`（0.45s）
- **类型**：世界音 · 单次
- **触发**：路障锚击触发的升级版「精准破阵」普攻命中（附带 2 格范围溅射）
- **提示词**：
  > Overpressured industrial precision hammer detonation hit, explosive forged steel impact with a resonant harmonic anvil ring, violent compressed-air shockwave burst, and metallic shrapnel crackle, powerful clean transient, dry foley, no music, 0.45 seconds.

---

## 四、六类材质撞墙与锚击共鸣（8 个事件 / 13 个文件）

> 注：代码中 `RivetAudio.wallHit()` 会先播放对应材质撞墙音，若触发锚击/完美锚击，会**同时叠加** `rivet_anchor_hit` 或 `rivet_anchor_perfect`。因此材质撞墙音应以中低频物理撞击为主，锚击音以高频金属共鸣/电磁锁扣为主，避免频段互相打架。

### 17. `rivet_wall_hit` · 石墙撞击（默认）
- **文件**：`wall_stone_0.ogg`（0.34s）、`wall_stone_1.ogg`（0.34s）
- **类型**：世界音 · 单次
- **触发**：将敌人撞上石头/砖块等常规硬质墙体
- **提示词**：
  > Heavy body slammed violently into a solid concrete and stone wall, deep bassy structural thud with crisp cracking rock debris and short gravel scatter, raw visceral combat impact, dry foley, no music, 0.34 seconds.
- **变体微调**：`_0` 偏重厚实岩石闷响，`_1` 碎石崩裂细节稍多。

### 18. `rivet_wall_metal` · 金属墙撞击
- **文件**：`wall_metal_0.ogg`（0.44s）、`wall_metal_1.ogg`（0.44s）
- **类型**：世界音 · 单次
- **触发**：将敌人撞上铁块/铜块等金属墙体
- **提示词**：
  > Heavy violent slam against a thick industrial steel bulkhead, massive low-mid metallic boom followed by a ringing sheet-metal clang and short resonant iron rattle, forceful impact, dry foley, no music, 0.44 seconds.
- **变体微调**：`_0` 厚钢板低沉轰鸣，`_1` 偏明亮的铁皮震颤余音。

### 19. `rivet_wall_wood` · 木墙撞击
- **文件**：`wall_wood_0.ogg`（0.28s）、`wall_wood_1.ogg`（0.28s）
- **类型**：世界音 · 单次
- **触发**：将敌人撞上木板/原木墙体
- **提示词**：
  > Heavy impact slamming into thick timber planks, hollow resonant wooden thump with sharp splintering wood crack and creak, punchy dry combat foley, no music, 0.28 seconds.
- **变体微调**：`_0` 厚木板闷震，`_1` 木刺断裂声更清脆。

### 20. `rivet_wall_dirt` · 土墙撞击
- **文件**：`wall_dirt_0.ogg`（0.26s）
- **类型**：世界音 · 单次
- **触发**：将敌人撞上泥土/沙土/草方块墙体
- **提示词**：
  > Heavy dull thud of a body slamming into packed earth and dirt embankment, muffled low-frequency impact with brief loose soil and pebble crumble, dry foley, no music, 0.26 seconds.

### 21. `rivet_wall_ice` · 冰墙撞击
- **文件**：`wall_ice_0.ogg`（0.36s）
- **类型**：世界音 · 单次
- **触发**：将敌人撞上冰/浮冰/蓝冰墙体
- **提示词**：
  > Heavy slam into a thick solid ice wall, punchy frozen impact crunch followed by sharp crystalline ice fractures and brief high-frequency icy shards tinkling, crisp cold combat foley, dry, no music, 0.36 seconds.

### 22. `rivet_wall_barricade` · 钢钉路障撞击
- **文件**：`wall_barricade_0.ogg`（0.42s）、`wall_barricade_1.ogg`（0.42s）
- **类型**：世界音 · 单次
- **触发**：将敌人撞上己方「钢钉路障」或敌方攻击敲击路障
- **提示词**：
  > Heavy impact slamming against a bolted industrial steel barricade with steel spikes, dense metallic plate crunch, rattling heavy rivets and structural steel frame groan, rugged industrial defense impact, dry foley, no music, 0.42 seconds.
- **变体微调**：`_0` 偏重钢板主结构闷撞，`_1` 钢钉与铆钉震颤感更明显。

### 23. `rivet_anchor_hit` · 锚击锁扣生效
- **文件**：`anchor_hit_0.ogg`（0.44s）、`anchor_hit_1.ogg`（0.44s）
- **类型**：世界音（与材质撞墙音叠加）· 单次
- **触发**：敌人在锚点 1.5 格半径内撞墙或撞上固守护栏触发「锚击」
- **提示词**：
  > Industrial tactical anchor magnetic clamp snapping onto an impacted target, sharp high-mid metallic lock-on ring layered with a forceful pneumatic clamping punch and short steel resonance, designed to cut through heavy wall impacts, dry foley, no music, 0.44 seconds.
- **变体微调**：`_0` 偏电磁锁扣清脆卡合，`_1` 偏钢锚共振鸣响。

### 24. `rivet_anchor_perfect` · 完美锚击共鸣
- **文件**：`anchor_perfect.ogg`（0.54s）
- **类型**：世界音（与材质撞墙音叠加）· 单次
- **触发**：撞点距真实锚心 ≤ 0.5 格触发「完美锚击」（+20% 墙伤、恢复缩至 4 秒）
- **提示词**：
  > Ultimate precision industrial anchor strike resonance, crystal-clear forged anvil harmonic chime bursting out of a heavy electromagnetic clamp snap and compressed-air shockwave release, triumphant crisp metallic precision feedback, dry foley, no music, 0.54 seconds.

---

## 五、战术锚点与钢钉路障（6 个事件 / 7 个文件）

### 25. `rivet_anchor` · 战术锚定
- **文件**：`anchor_set_0.ogg`（0.28s）、`anchor_set_1.ogg`（0.28s）
- **类型**：世界音 · 单次
- **触发**：W 技能对墙面布置「战术锚点」
- **提示词**：
  > Pneumatic industrial rivet gun driving a heavy steel anchor spike into a solid wall, sharp piston punch followed by a tight mechanical lock click and brief steel ring, crisp engineering foley, dry, no music, 0.28 seconds.
- **变体微调**：`_0` 偏气动打钉脆响，`_1` 偏钢钉吃入墙体的沉实回响。

### 26. `rivet_anchor_reclaim` · 战术装置回收
- **文件**：`anchor_reclaim.ogg`（0.32s）
- **类型**：世界音 · 单次
- **触发**：蹲伏对准己方装置 0.35 秒回收并返还冷却
- **提示词**：
  > Mechanical industrial anchor disengaging and retracting, quick metallic unlatch snap, brief pneumatic suction hiss, and fast steel cable zip back into housing, clean tidy foley, dry, no music, 0.32 seconds.

### 27. `rivet_barricade_deploy` · 钢钉路障展开
- **文件**：`barricade_deploy.ogg`（0.46s）
- **类型**：世界音 · 单次
- **触发**：W 技能对开阔地面立起 3×2.5×0.7 格「钢钉路障」
- **提示词**：
  > Heavy portable steel barricade deploying and slamming into the ground, rapid mechanical unfolding clatter, twin pneumatic steel spikes driving down into pavement, and solid heavy iron lock-in thud, industrial engineering foley, dry, no music, 0.46 seconds.

### 28. `rivet_barricade_repair` · 钢钉路障焊修
- **文件**：`barricade_repair.ogg`（0.34s）
- **类型**：世界音 · 单次
- **触发**：阵内施放「应急撑架」时修满现存路障耐久
- **提示词**：
  > Brief industrial arc-welding spark sizzle combined with a fast pneumatic rivet-tightening ratchet click, instant steel barricade reinforcement and repair foley, crisp high-frequency sparks, dry, no music, 0.34 seconds.

### 29. `rivet_barricade_break` · 钢钉路障损毁
- **文件**：`barricade_break.ogg`（0.48s）
- **类型**：世界音 · 单次
- **触发**：钢钉路障被敌方 3 次攻击拆毁
- **提示词**：
  > Industrial steel barricade collapsing and breaking apart, heavy snapping metal bolts, tearing steel plates, and rattling iron debris hitting the ground, structural destruction foley, dry, no music, 0.48 seconds.

### 30. `rivet_barricade_shatter` · 超压爆裂碎墙
- **文件**：`barricade_shatter.ogg`（0.62s）
- **类型**：世界音 · 单次
- **触发**：R 技能「破城冲击」携敌撞碎己方钢钉路障，触发「超压爆裂」（双倍震波伤害）
- **提示词**：
  > Violent overpressured demolition shattering a heavy steel barricade, massive explosive pneumatic blast layered with shearing steel beams, flying metallic shrapnel, and a deep concussive shockwave thump, dramatic industrial impact, dry foley, no music, 0.62 seconds.

---

## 六、牵引索与惯性坠击（4 个事件 / 4 个文件）

### 31. `rivet_cable` · 牵引索抓钩扣紧
- **文件**：`winch_latch.ogg`（0.24s）
- **类型**：世界音 · 单次
- **触发**：R/F 技能「牵引索」发射抓钩并扣紧己方锚点或路障
- **提示词**：
  > High-speed industrial grappling hook firing and latching onto a steel anchor, quick taut wire zip immediately followed by a sharp metallic clamp bite, crisp mechanical engagement, dry foley, no music, 0.24 seconds.

### 32. `rivet_winch_loop` · 钢索卷扬牵引
- **文件**：`winch_loop.ogg`（0.71s）
- **类型**：客户端循环音（`LoopKind.TOW_WINCH`）· **需无缝循环**
- **触发**：牵引索将角色高速拉向锚点/路障期间持续循环
- **提示词**：
  > Seamless looping sound of a high-torque industrial steel cable winch reeling rapidly under load, continuous electric-mechanical gear whirr, taut braided steel wire zipping, and rushing air movement, clean seamless loop, no music, 0.8 seconds.

### 33. `rivet_winch_release` · 牵引索松索
- **文件**：`winch_release.ogg`（0.24s）
- **类型**：世界音 · 单次
- **触发**：再次按键主动松索滑行，或抵达终点自动脱钩
- **提示词**：
  > Industrial winch cable quick-release mechanism disengaging, crisp metallic clutch pop followed by a fast slack steel wire whip recoil, clean mechanical detachment, dry foley, no music, 0.24 seconds.

### 34. `rivet_plunge_land` · 惯性坠击落地
- **文件**：`plunge_land.ogg`（0.44s）
- **类型**：世界音 · 单次
- **触发**：空中向下挥锤落地，震荡减速周围 2.5 格内敌人
- **提示词**：
  > Heavy armored engineer slamming an industrial hammer straight down into the ground from mid-air, deep seismic bass thud, pneumatic shock-absorber crunch, and concrete ground tremor, weighty slam foley, dry, no music, 0.44 seconds.

---

## 七、终极技能 · 固守协议与破城冲击（5 个事件 / 5 个文件）

### 35. `rivet_protocol` · 固守协议展开
- **文件**：`protocol_deploy.ogg`（0.58s）
- **类型**：世界音 · 单次
- **触发**：终极技能「固守协议」以锚点为中心展开半径 4 格固守阵地（持续 6 秒）
- **提示词**：
  > Heavy industrial perimeter defense zone activating, massive hydraulic lock-down slam followed by an expanding low electromagnetic field hum and synchronized mechanical barrier rail deployment clicks, authoritative tactical fortress deployment, dry foley, no music, 0.58 seconds.

### 36. `rivet_protocol_loop` · 固守阵地运转
- **文件**：`protocol_loop.ogg`（1.06s）
- **类型**：客户端循环音（`LoopKind.PROTOCOL_ZONE`）· **需无缝循环**
- **触发**：固守阵地持续 6 秒期间的背景运转循环音（音量较低 0.34）
- **提示词**：
  > Seamless looping ambient sound of an active industrial electromagnetic defense perimeter, warm steady low generator hum, subtle rhythmic magnetic pulse, and faint pressurized air stability, non-fatiguing background loop, no music, 1.2 seconds.

### 37. `rivet_charge` · 破城冲击蓄势
- **文件**：`charge_windup.ogg`（0.52s）
- **类型**：世界音 · 单次
- **触发**：终极技能「破城冲击」前摇蓄势（0.35s–0.70s）
- **提示词**：
  > Heavy industrial battering-ram thruster spooling up for a charge, rapidly rising hydraulic pressure whine, heavy steel armor bracing clank, and intense compressed-air ignition buildup, urgent kinetic anticipation, dry foley, no music, 0.52 seconds.

### 38. `rivet_charge_run_loop` · 破城冲击突进
- **文件**：`charge_run_loop.ogg`（0.66s）
- **类型**：客户端循环音（`LoopKind.BREACH_RUN`）· **需无缝循环**
- **触发**：破城冲击向前高速冲锋 10 格期间持续循环
- **提示词**：
  > Seamless looping sound of a heavy armored juggernaut sprinting forward with pneumatic thrusters, roaring compressed-air propulsion, rattling heavy steel armor plates, and rapid weighty stomping momentum, clean seamless loop, no music, 0.7 seconds.

### 39. `rivet_charge_release` · 破城冲击撞击
- **文件**：`charge_impact.ogg`（0.48s）
- **类型**：世界音 · 单次
- **触发**：破城冲击夹持敌人撞墙或终点释放的猛烈冲击
- **提示词**：
  > Colossal industrial battering-ram collision impact, earth-shaking sub-bass slam, violent forged steel hammer shockwave release, and explosive hydraulic exhaust roar, devastating heavy melee finisher, dry foley, no music, 0.48 seconds.

---

## 八、本人电子提示音（3 个事件 / 3 个文件）

> 注：仅铆钉本人可听见（`SimpleSoundInstance.forUI`），需极短（0.11s–0.16s）、干净利落、具工业仪表/军用战术设备电子提示质感，不可刺耳。

### 40. `rivet_tone_anchor_ready` · 电子音：锚击就绪
- **文件**：`tone_anchor_ready.ogg`（0.12s）
- **类型**：客户端本人 UI 音 · 单次
- **触发**：锚击恢复时间（5s/4s）结束、场上仍有锚点时提示可再次触发锚击
- **提示词**：
  > Ultra-short crisp industrial tactical HUD ready chime, two quick ascending clean metallic-electronic telemetry beeps, utilitarian engineering instrument tone, sharp and minimal, dry, no music, 0.12 seconds.

### 41. `rivet_tone_fortified` · 电子音：完全驻防
- **文件**：`tone_fortified.ogg`（0.16s）
- **类型**：客户端本人 UI 音 · 单次
- **触发**：进入「完全驻防」状态瞬间
- **提示词**：
  > Short solid industrial status-locked HUD tone, warm low-mid dual electronic confirmation chord with subtle mechanical relay tick, grounded tactical fortification indicator, dry, no music, 0.16 seconds.

### 42. `rivet_tone_perfect` · 电子音：完美触发
- **文件**：`tone_perfect.ogg`（0.11s）
- **类型**：客户端本人 UI 音 · 单次
- **触发**：触发「完美锚击」或「精准破阵」时的本人高光确认音
- **提示词**：
  > Ultra-short bright high-precision tactical hit-confirm ping, crisp harmonic metallic-digital bell glint, clean rewarding sweet-spot feedback for a combat game, dry, no music, 0.11 seconds.

---

## 九、中文战术短报语音（4 个事件 / 4 个文件 · 建议用 TTS / 语音模型）

> 注：在设置开启 `RIVET_CALLOUTS` 时叠加播放，属于**中文人声短报**而非纯器物 SFX。建议使用中文 TTS / 语音生成模型（如 ElevenLabs Multilingual、Fish Audio、CosyVoice、GPT-SoVITS 等），统一声线设定后再用轻度无线电对讲机滤波（高通 300 Hz + 低通 3.2 kHz + 微弱电流底噪与收尾 squelch 哔声）处理。
>
> **统一声线人设**：成年男性重装工业战斗工程师，声线低沉稳重、略带粗粝质感，语速干练果断、不拖泥带水，像实战现场的无线电战术简报，无情绪浮夸。

### 43. `rivet_callout_anchor_ready` · 短报：锚击就绪
- **文件**：`callout_anchor_ready.ogg`（1.12s）
- **类型**：客户端本人语音 · 单次
- **建议台词**：「锚击就绪。」（或「锚点锁扣就绪。」）
- **语音提示词**：
  > Mandarin Chinese male voice, gritty composed industrial combat engineer in his 30s, speaking crisply over a tactical field radio: "锚击就绪。" Firm, steady, concise military-engineering cadence, subtle radio bandpass filter and faint mic click, 1.1 seconds.

### 44. `rivet_callout_crush_ready` · 短报：重压就绪
- **文件**：`callout_crush_ready.ogg`（1.12s）
- **类型**：客户端本人语音 · 单次
- **建议台词**：「重压就绪。」（或「护盾重压就绪。」）
- **语音提示词**：
  > Mandarin Chinese male voice, gritty composed industrial combat engineer in his 30s, speaking crisply over a tactical field radio: "重压就绪。" Confident, weighty, concise delivery ready for heavy impact, subtle radio bandpass filter and faint mic click, 1.1 seconds.

### 45. `rivet_callout_fortified` · 短报：完全驻防
- **文件**：`callout_fortified.ogg`（1.24s）
- **类型**：客户端本人语音 · 单次
- **建议台词**：「完全驻防。」（或「阵地锁死，完全驻防。」）
- **语音提示词**：
  > Mandarin Chinese male voice, gritty composed industrial combat engineer in his 30s, speaking steadily over a tactical field radio: "完全驻防。" Grounded, immovable, reassuring frontline tank cadence, subtle radio bandpass filter and faint mic click, 1.2 seconds.

### 46. `rivet_callout_protocol` · 短报：固守展开
- **文件**：`callout_protocol.ogg`（1.16s）
- **类型**：客户端本人语音 · 单次
- **建议台词**：「固守展开。」（或「固守协议，展开！」）
- **语音提示词**：
  > Mandarin Chinese male voice, gritty composed industrial combat engineer in his 30s, speaking with authoritative command over a tactical field radio: "固守展开。" Decisive, resonant frontline ultimate callout, subtle radio bandpass filter and faint mic click, 1.15 seconds.
