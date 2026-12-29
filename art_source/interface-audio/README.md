# 万象界面音乐与角色语音

## 试听与覆盖

运行 `python tools/audio/voice_review.py` 后，用支持 Ogg Vorbis 的浏览器打开 `outputs/voice-review.html`。页面内嵌游戏使用的录音和头像，可按角色跳转、对照同一句的两种演绎。此页仅供本地试听，不随模组发行。

20 个角色席位、21 位说话者。每种语言 86 个事件，共 172 个单声道文件。声音设置中的「语音语言」可固定中文或英文。默认跟随界面，仅 `en_*` 自动选英文。英文解析 `dialogue_en/` 下的同名资源。试听使用未保存的选择，应用后才切换游戏中的配音，字幕跟随界面。英文事件缺失或无有效权重时保留原事件。语言选择只发生在客户端声音实例解析时，原始事件键、字幕键、音量、停止和抢占规则不变。

| 场景 | 每种语言 | 事件和播放范围 |
| --- | ---: | --- |
| 选中、锁定、MVP | 60 | 每席 `voice_<id>_select`、`_lock`、`_mvp`，双生的三句均由胡作说 |
| 界 | 5 | `jie_` 的 select、pass、miss、harvest、alone。选人耳语与界面选中句为不同事件 |
| 奇诺 | 6 | `qinuo_` 的 angle、zero、expensive、full、air、three。three 已注册，未发现生产触发调用；猎隼 chirp 为电子提示音 |
| 诡戏双生 | 11 | `opera_` 的 debut、to_wei、to_zuo、double、danger、fallen_zuo、fallen_wei、reunion、finale、qinuo、yinzhe。胡作倒下时由胡为说，胡为倒下时由胡作说 |
| 铆钉 | 4 | `rivet_callout_` 的 anchor_ready、crush_ready、fortified、protocol。受个人短报开关控制，独立于电子提示音 |

战局播报、战术信号和仅见于设计稿的未来对白不计入角色录音。缺录音的信号沿用提示音回退。

## 双语战局司仪

[常规局与共用剪辑表](announcer.json)和[母版](announcer.flac)收录 33 组双语短句。另有下方星穹斗场原有的 13 组，合计 46 组、92 条。沿用同一个北京区音色，将金石般的清亮高音留给团灭、连杀和告急，损失与战败用短促低收的语气。全程使用文字设计和演绎指令。游戏和构建均离线读取资源。

- 常规局用开场、倒数、出战、首杀、敌我击杀、二至五杀、终结、敌我团灭、守塔和水晶告急、双方破塔、双方占领灵脉、五种首领增益及胜负平局。首领增益只通知实际获得增益的队员。
- 星穹斗场复用三声倒数，补充第二回合、重赛准备、暂停和恢复交锋。首次快照不追播历史事件。每个倒数片段不超过 0.85 秒，结束后等待服务器确认开战。
- `InterfaceAudio` 同时只保留一条语音，紧急播报可抢占，过期消息不补播。常规局先报胜负，再按水晶、丢塔、塔警、团灭和一般战报分级。相同水晶警报间隔至少 5 秒，塔警至少 7 秒。语音降低背景音乐，保留攻击及技能音量。常规与竞技场音量独立。静音时按字幕设置及竞技场原有规则显示。
- 中英文分别使用 `announcement/` 和 `dialogue_en/announcement/`。原五个击杀注册名保留资源别名，两种界面的正式触发都走双语事件。剪辑表中的 `source_start`、`source_end` 是原片采样位置，`tempo` 是不变调变速倍率。

## 星穹斗场司仪

「星穹斗场司仪 / Star Arena Announcer」采用与常规局一致的中低女声，发音庄重、清晰，短句收尾干脆。使用北京区阿里云百炼 `qwen-audio-3.1-tts-plus`，通过 `voice-enrollment` 的 `create_voice` 以文字设计原创音色，注册前缀为 `myrxingyi`。13 个事件共 26 条中英文录音，共用同一司仪音色。英文配音选择 `duel_en_*`，中文配音选择 `duel_zh_*`。设置中心和竞技场面板可单独调整司仪音量，静音时关键字幕仍由对局状态触发。

[剪辑表](duel_voice.json)对应 [48 kHz 单声道母版](duel_voice.flac)。每个事件记录原文、指令、种子、语速、音高、音量、原片截取样本和剪辑后的不变调变速倍率。最长一句适配 53 刻字幕窗。看台环境、欢呼和星环提示音分别使用 `duel_stands`、`duel_cheer`、`duel_ring`，见[声音来源](../../src/main/resources/META-INF/licenses/duel-audio-sources.txt)。

## 母版和来源

- 角色语音于 2026-12-28 使用阿里云百炼华北 2（北京）`qwen-audio-3.1-tts-plus` 离线合成。基于角色档案、原有导演描述和字幕设计原创音色，没有上传参考录音、复刻声线或指定真人模仿对象。角色和音色的对应关系见 [voices](voices/)。
- 每席一个 48 kHz、16 位单声道 FLAC 编辑母版。配套 JSON 在 `speakers` 记录音色 ID、设计描述、注册前缀和预览文本。注册使用 `voice-enrollment` 的 `create_voice`、中文预览及 48 kHz WAV。中英文共享每位说话者的固定 ID，双生分开合成，按对话顺序剪入同一事件。
- `clips` 按语言和原事件键组织。合成使用 WAV、48 kHz，语言提示为 `zh` 或 `en`。`takes` 保存说话者、原请求文本、单句指令、种子、速度、音高、音量、按需发音修正和服务返回的计费字符数。字符数只覆盖入选片段，不能据此还原账单。采样位置为母版内左闭右开区间。`cuts` 依次为入点、出点、淡入和淡出秒数。重新导出只依赖母版，无需密钥或在线服务。
- `music.flac` 保存 146 秒组曲，分标题、大厅、选角、匹配、开场、胜利、失败、MVP、结算九段。大厅首曲《玉阙星河》结束后接入原三曲轮播。`sfx.flac` 保存晶体聚合、悬停、确认、展开、匹配和结局声音。`heart.flac` 的心跳在生命值低于 15% 时跟随屏幕边缘脉冲。音乐和界面效果沿用 OpenAI Sound 原作。
- 工程内非代码素材的范围见[许可说明](../../src/main/resources/META-INF/LICENSE-SCOPE.txt)和[声音来源](../../src/main/resources/META-INF/licenses/interface-audio-sources.txt)。

## 导出与验证

从仓库根目录运行。使用 FFmpeg、FFprobe、NumPy 和 SoundFile，策略检查另需 JDK 25。

```sh
uv run tools/audio/prepare_interface.py --voices-only
python tools/audio/prepare_interface.py --check
python tools/fabric/audit-resources.py
MYRIAD_VOICE_CHECKS=1 python tools/mcpfabric/dev-session.py smoke
```

不带参数的导出同时处理音乐及界面音效。语音按 -18 dBFS RMS 目标和 0.72 峰值上限取较小增益，动态较大的句子会低于目标。双生同场对话在整体增益前将较轻的应答补到距最响分句 2 dB 内。最终以 48 kHz Vorbis 编码，音乐为立体声流式，其余单声道。

离线检查覆盖双语台词、分角、事件映射、时长、声道、编码和音频边界。界面选中、锁定、MVP 分别不得超过 2.6、3.1、3.8 秒。客户端专项切换简中、美式英语、英式英语再返回简中，逐项解析两种资源，并向声音引擎提交青萝锁定、团灭、水晶和倒数样本后立即停止。它不模拟整局触发，不能证明扬声器听感。

人工验收时，请对比快速切人、锁定、跳过 MVP、字幕与静音开关、紧急播报抢占，特别关注双生接话、短报与战斗声叠加时的可懂度、术语字音和跨语言声线一致性。

## 大厅面板与扩展页面的复用清单

页面显式实现 `PanelAudio.Page`，相邻页返回同一个 `audioScene()`。离线页不强制启动背景音乐。场景沿用 `MatchBgm` 的唱片分类与 `MATCH_BGM` 音量，常规过渡为 8 刻，减动为 3 刻。大厅沿用原有前奏、轮播与淡入时长。进入正式选角、开局和结局后，原对局时钟与播报优先。MVP 角色短句仍由 `InterfaceAudio.mvp(role)` 按语言播放，跳过时沿用原结算退出流程。

| 场景 | 复用音乐事件 | 处理 |
| --- | --- | --- |
| 大厅 | `bgm_astral_lobby` 和原轮播 | 保留已在播放的大厅曲目 |
| 档案馆 | `bgm_lobby_cloud_flute` | 轻声持续 |
| 人机配置 | `bgm_lobby_starlight_pulse` | 低音量律动 |
| 匹配 | `bgm_astral_match` | 单次短句 |
| 训练 | `bgm_lobby_myriad_horizon` | 仅面板内低音量 |
| 胜利、失败 | `bgm_astral_victory`、`bgm_astral_defeat` | 各播一次 |
| MVP | `bgm_astral_mvp` | 单次，保留角色语音通道 |
| 历史战绩 | `bgm_astral_results` | 轻声短句后静默 |

控件调用 `PanelAudio.play(Cue)`，通知和回执调用 `play(Cue, eventId)`。同一操作只在确定结果后传一次唯一键，如 `ai:<本轮标识>`。最近 256 个键按连接去重，静音或被抢占的事件也会消耗键。悬停间隔至少 140 毫秒，拒绝可打断确认。避免同时触发旧按钮声、原匹配回执声或购买回执声。所有新交互均使用原版 UI 分类和万象 `UI_VOLUME`，主音量与分类系数由游戏应用。

| 用途 | 复用事件 | 工程来源 |
| --- | --- | --- |
| 悬停、确认、匹配成功、荣誉 | `ui_astral_hover`、`ui_astral_confirm`、`ui_astral_match`、`ui_astral_crystal` | 本目录 `sfx.flac` 和 `sfx.json` |
| 点击、组队邀请、AI 邀约、专精 | `cendu_wood`、`cendu_ring`、`cendu_crest3`、`cendu_perfect` | [岑渡原创合成脚本](../../tools/audio/prepare_cendu.py) |
| 返回、标签、弹窗、切换角色 | `sulan_cloth`、`sulan_porcelain_peel`、`sulan_eye_form`、`sulan_return_throw` | [素岚原创合成脚本](../../tools/audio/prepare_sulan.py) |
| 购买、保存、错误 | `sulan_porcelain_snap`、`sulan_return_catch`、`sulan_reject` | 同上 |

音乐来自本目录 `music.flac` 和[项目原有曲目](../../src/main/resources/META-INF/licenses/bgm-sources.txt)。本次直接引用已发行事件，不复制文件或添加录音。试听用 `PanelAudio.preview(Cue)`，离开页面或下一次试听时停止。同页退出试听页签需调用 `stopPreview()`，跳过荣誉或匹配演出需调用 `skip()` 并切换页面场景。

在 `python tools/mcpfabric/dev-session.py check` 的 `panel_audio` 项核对事件与文件、交互互斥、去重、释放与一次性场景。在客户端资源重载完成后用 `PanelAudioChecks.verifyLoaded` 复核声音引擎的事件解析与音量。人工试听还需核对大厅和档案馆快速往返、主音量与分类静音、语言切换、资源重载、跳过演出、低配和减动下的听感。
