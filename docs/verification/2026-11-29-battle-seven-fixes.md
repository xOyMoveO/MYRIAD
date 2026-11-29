# 万象对战七项修复验证

Fabric 26.3，以主线 `5356f87` 为基线，工作分支为 `codex/battle-seven-fixes`。

| 项目 | 定位与修复 | 主要文件 |
| --- | --- | --- |
| 攻击爱心 | 原版 `Player.damageStatsAndHearts` 发出使用爱心图形的 `DAMAGE_INDICATOR`。拦截对战近战命中时的这次广播，保留生命损失和伤害统计。远程弹体、技能伤害和显式治疗爱心沿用各自的效果入口。 | `PlayerDamageMixin.java` |
| 焚诀大招 | 焚诀第一个终极分支 `HeavenFireSeaSkill` 的选点和确认已能完成。旧方案只给玩家设置速度，原版连接 tick 会恢复上一份接受的客户端坐标。使用恢复后的服务端坐标逐刻执行碰撞位移，确认时与飞行中使用同一碰撞规则，真实到达后结算一次。另一终极分支保留原行为。 | `HeavenFireSeaSkill.java`、`AbilityRuntime.java`、`AbilityTargeting.java`、`ServerConnectionTickMixin.java` |
| 虚空 | 当前竞技场配置没有独立虚空高度。沿用原版 `getMinY() - 64` 判定，在低于该高度时直接进入对局观战与复活流程。实际生命扣除完成后记录最近一笔合格伤害，含第 200 刻，同刻按确认顺序。共用原击杀、助攻、奖励和播报流程，死亡回顾显示虚空和人头归属。 | `ServerDamageMixin.java`、`PlayerDataProvider.java`、`MatchAssists.java`、`GameManager.java`、`HeroRespawnSystem.java`、`DeathRecaps.java`、`DeathRecapPayload.java`、`DeathRecapScreen.java` |
| Tab 复活倒计时 | Tab 快照携带复活等待的结束刻和同一服务端世界时钟。界面按秒向上取整，服务端在数字跨秒或行状态改变时同步。离线仍在计时的席位显示倒计时，截止后的离线席位与局末清除显示。 | `HeroRespawnSystem.java`、`MatchTabPayload.java`、`BattleSnapshots.java`、`MatchTabOverlay.java` |
| Tab 头像 | 直接从行的角色 ID 取现有资源，使用 18×18 头像和同尺寸占位。根据战绩与倒计时的文字宽度截断姓名，等级和金币使用第二行。 | `MatchTabOverlay.java` |
| 残血红边 | 读取 HUD 的实时生命比例。只在对局中的本地存活英雄低于 20% 时绘制；用连续相位调速，周期为 1 到 2.5 秒。开启原版「隐藏闪电闪烁」时改用静态红边。 | `LowHealthVignette.java`、`MyriadClient.java`、`HudOverlay.java`、`ClientDataHolder.java` |
| 赤霄位移 | 「破军无回」原先使用同一套短速度消息，客户端输入和短步目标可能影响每步的实际坐标。现在客户端按顺序应用服务端碰撞后的坐标，已应用终止步才确认归还行走控制。12 格、14 刻与 2 格弧高沿用本分支配置，落地效果由实际到达触发。 | `AbilityRuntime.java`、`ServerConnectionTickMixin.java`、`LeapStepPayload.java`、`LeapMotionClient.java`、`LocalLeapTravelMixin.java`、`WarSpiritHandCues.java` |

联机协议从 34 升到 35。Tab、死亡回顾和跃迁同步均使用新协议，客户端与服务端需要同一构建。

## 复现与验证命令

```powershell
.\gradlew.bat --offline build
foreach ($test in 'combat_feedback','match_void','chixiao_leap','fenjue_leap','match_assists','first_group','war_spirit_first_person','projectile_basic_assist') {
    .\gradlew.bat --offline runGameTestServer -PmyriadGameTests "-PgameTestFilter=myriad:$test"
}
.\gradlew.bat --offline runGameTestClient -PmyriadGameTests -PmyriadBattleClientTest
python tools/check_namespace.py --jar build/libs/myriad-0.1.0-no-arms.jar
```

八个服务端专项各通过 1/1。隔离客户端专项与启动时的 2727 项既有客户端断言全部通过。构建包位于 build/libs/myriad-0.1.0-no-arms.jar。

在未修复的 `5356f87` 上单独运行新版焚诀连接测试，首次连接 tick 后坐标仍在起点，断言失败。测试随后在工作分支通过。

客户端专项使用隔离的生成测试世界和进程内服务器。截图分别覆盖普通及窄窗口中的 Tab，以及 20% 和 5% 生命。测试记录客户端身体与镜头位置，并核对焚诀、赤霄在近距和满距，以及焚诀上坡的真实落点。服务端专项另覆盖焚诀下坡、落地单次伤害与持续区，以及赤霄在收到滞后输入、低顶、临时障碍和控制中断时的结果。测试输出在 `build/battle-seven-*.log`，截图在 `run-fabric-gametest-client/screenshots/`。

待实机验收的场景包括正式地图真人双端和真实网络延迟、30/60/120 FPS 的红光节奏对比，以及同地图同视角的前后录像。此构建留在本地。
