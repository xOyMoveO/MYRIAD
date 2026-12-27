# 万象界面音乐与语音

原始创作使用 OpenAI Sound，未提供外部曲目、人声样本或真人模仿目标。工程内非代码素材的许可范围见 [LICENSE-SCOPE.txt](../../src/main/resources/META-INF/LICENSE-SCOPE.txt) 和[声音来源](../../src/main/resources/META-INF/licenses/interface-audio-sources.txt)。

## 编辑与导出

- `music.flac` 保存 146 秒组曲，按标题、万象大厅、选角、匹配、开场、胜利、失败、MVP、结算划分九段。大厅首曲《玉阙星河》结束后接入原三曲轮播。
- `sfx.flac` 保存晶体聚合、悬停、确认、展开、匹配、结局的原始声音。独立的心跳取自 `heart.flac`，生命值低于 15% 时跟随屏幕边缘脉冲的周期。
- `voices/` 保存角色录音的无损编辑母版和台词。天刑、赤霄分别从同一角色的两次录制中剪出三句。每份 JSON 的 `clips` 只列出实际导出段，按秒记录入点、出点、淡入和淡出。未选中的录音不随模组加载。
- 从仓库根目录运行 `uv run tools/audio/prepare_interface.py`，使用 FFmpeg、FFprobe、NumPy 和 SoundFile。导出时下混声道，按有效值调节增益并限制峰值，音乐使用 48 kHz 立体声流式 Vorbis，其他声音使用 48 kHz 单声道 Vorbis。新增事件需同步维护 `assets/myriad/sounds.json`。
- 运行 `python tools/audio/prepare_interface.py --check` 只读检查导出和音乐、语音状态切换，依赖 JDK 25、FFmpeg 和 FFprobe。还需在真实客户端分别用耳机、扬声器测试切换、静音、连续操作和界面遮挡。

## 当前可播放台词

选中、锁定、MVP 三种事件使用角色内部 ID 和 `select`、`lock`、`mvp` 后缀。20 位角色均有中英字幕，18 位角色有合计 41 条中文录音。下列 19 条仅有字幕，仍需补录。录音中的口音、个别字音与角色音色一致性还需人工审听。

| 缺少录音的角色 | 待补事件 |
| --- | --- |
| 奇诺、诡戏双生 | 选中、锁定、MVP |
| 殷蛰 | 选中、锁定 |
| 寒泽、铆钉、岑渡 | 选中 |
| 落霞 | 锁定、MVP |
| 素岚、凌渊、朔、刻衡、伊珂、界 | MVP |

战局播报使用 `voice.myriad.<事件>` 的字幕。中文播报录音待补，击杀类事件保留原英文声音。声音资源使用 `voice_<事件>` 名称，缺少录音时仍由同一优先级规则显示字幕。字幕开关和两类语音音量相互独立。
