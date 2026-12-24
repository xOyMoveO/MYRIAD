# Minecraft 26.3 无客户端英雄的参赛与行动条件

[核实 Minecraft 26.3 无客户端参赛条件并给出 AI 技术方案](https://github.com/xOyMoveO/MYRIAD/issues/343) · 仅静态核查，未运行游戏。**现有队列只接受已登记的 `ServerPlayer`。能加入世界、能随对局推进、能被真人看见和伤害，是四件需要分别证明的事。** 本文记录静态证据，技术选型见议题决议。

| 路径 | 已有能力 | 仍需解决（推断） |
| --- | --- | --- |
| 服务端玩家实体 | 可满足下文的对象身份检查，沿用英雄技能、经济和玩家模型 | 需要独立身份、受控连接、移动与逐刻驱动。登记进原版玩家表会影响在线统计和保存，另建索引则须逐处适配查找 |
| 独立参赛实体，例如自定义 `PathfinderMob` | 可按普通实体注册、跟踪、碰撞和移除，无需占玩家连接 | 需要将参赛席位、战斗主体与联网观察者分开，补齐阵营、战雾、奖励、死亡、存取及显示，现有玩家专用入口不能直接调用 |

**证据版本**　MYRIAD `d7df712c3e13`，见 [版本锁定](../../gradle.properties#L5-L7)、[依赖与测试源集](../../build.gradle#L5-L26) 和 [运行时约束](../../src/main/resources/fabric.mod.json#L17-L23)。Minecraft 26.3，Fabric Loader 0.20.1，Fabric API 0.166.2+26.3，Loom 1.18.4，JDK 25。原版行号指 Loom 生成的合并源码，按类名、方法定位，可用 [code-nav mc](../fabric/mc26-3-gotchas.md#L78-L80) 复查；反编译器可能改变行号。Fabric 行号指该 API 所含模块的同版源码包，交互、实体事件、网络分别为 `fabric-events-interaction-v0 5.3.10+b9b88df45d`、`fabric-entity-events-v1 6.0.4+3434d6d95d`、`fabric-networking-api-v1 6.4.1+c58129785d`。另用 `javap -p -c` 复核原版服务端连接的回写顺序及 Fabric 假玩家覆盖的方法。

## 一、正式对局实际检查什么

- [排队规则](../adr/0003-queue-match-roster.md)以锁定参赛名单为界。[QueueLobby.tryStart](../../src/main/java/com/myriad/game/lobby/QueueLobby.java#L260-L289) 按票逐个从 `PlayerList` 取对象，失联即退队。[GameManager.startQueuedMatch](../../src/main/java/com/myriad/game/GameManager.java#L521-L558) 要求等待中、玩法开启、偶数且不超容量、5v5 满员、UUID 唯一且反查为**同一对象**，再核角色池和场地、离开训练、锁名单、随机分队、选角。[准备和开战](../../src/main/java/com/myriad/game/GameManager.java#L724-L746) 使用在线参赛者，不能只写阵营表。
- [isParticipant](../../src/main/java/com/myriad/game/GameManager.java#L297-L301) 只查阶段和阵营表。[isMatchHero / matchPlayers](../../src/main/java/com/myriad/game/GameManager.java#L359-L381) 分别检查正式战斗资格、枚举在线参赛者。前者要求战斗中、当前[战区](../../src/main/java/com/myriad/game/arena/MatchArena.java#L78-L98)、非训练及现役角色，未单独判断存活或在线。[TrainingGround.canFight / mayInteract](../../src/main/java/com/myriad/game/training/TrainingGround.java#L88-L110) 另分大厅、训练及交互双方，[ModState.isActiveFor](../../src/main/java/com/myriad/game/ModState.java#L29-L33) 在次元之界托管时还要求成员身份。
- [refreshRemake / requestRemake](../../src/main/java/com/myriad/game/GameManager.java#L319-L345) 以 UUID 能查到玩家为在线，[EarlyRemake.evaluate](../../src/main/java/com/myriad/game/EarlyRemake.java#L51-L81) 据此算人数和全员离线。[战绩表](../../src/main/java/com/myriad/network/payload/MatchTabPayload.java#L36-L57) 也依此选在线或离线数据。[补刀与附近经验](../../src/main/java/com/myriad/game/lane/LaneSystem.java#L1483-L1507) 还要求当前世界玩家表和服务器索引一致。**推断**　把机器人等同于真人连接会掩盖缺员，仅写名单又可能产生假离线和漏奖；真人在线、席位是否有人操控和实体是否存在应分别核实。

## 二、普通服登记与观察者下行

1. 原版 `ServerConfigurationPacketListenerImpl.handleConfigurationFinished` 165–184 查重、准入。按 `PrepareSpawnTask` 85、172–181 建玩家、读档，`PlayerList.placeNewPlayer` 147–163、202–217 建游戏监听器、配置入站协议、发初始传送及玩家资料、写列表和 UUID 索引、广播资料，再调 `ServerLevel.addNewPlayer`。它会新建监听器，不能假定保留预装的空发送器。Fabric 实体事件 `PlayerListMixin` 46–53 在登记返回和移除开头触发 JOIN、LEAVE，分别接到[玩家生命周期](../../src/main/java/com/myriad/ServerCallbacks.java#L43-L50)和[队列](../../src/main/java/com/myriad/game/lobby/QueueLobby.java#L83-L87)。直接写集合会漏掉这些事件。
2. `ServerLevel.addPlayer / EntityCallbacks.onTrackingStart` 978–995、2018–2027 把玩家纳入实体管理、区块跟踪和世界玩家表，重复 UUID 可移除旧实体。`ChunkMap.addEntity / TrackedEntity.updatePlayer` 1130–1154、1371–1389 按距离、`broadcastToPlayer` 和**观察者**已跟踪的区块配对，`ServerEntity.addPairing / sendChanges` 288–325、98–213 发送生成、装备及后续运动。客户端 `ClientPacketListener.createEntityFromPacket` 595–606 查不到该 UUID 的 `PlayerInfo` 会放弃生成玩家。已有观察者、迟到者和重新进视距都要核对资料顺序。[战雾与血条](../../src/main/java/com/myriad/game/lane/VisionSystem.java#L105-L142) 另按世界玩家表同步。
3. **AI 的连接**也不能简单置空。[Packets.sendToPlayer](../../src/main/java/com/myriad/network/Packets.java#L13-L17) 经 Fabric 网络 `ServerPlayNetworking.send` 287–292 调 `player.connection.send`。原版 `MinecraftServer` 1127–1132 还逐玩家发区块并恢复刷新，`PlayerChunkSender` 29–34、50–69、114–125 初始只容一批未确认区块。无确认会停在首批，影响的是该接收者的跟踪（`ChunkMap.isChunkTracked` 226–228）。若走普通连接循环，`ServerCommonPacketListenerImpl.keepConnectionAlive` 119–134 会对未回应的非房主连接发起超时断开。

### 自带假玩家和夹具能证明多少

- **Fabric 普通运行时有 `net.fabricmc.fabric.api.entity.FakePlayer`**。交互模块 `FakePlayer.get` 65–112 按世界和档案复用，默认 UUID 共用，构造只配置虚连接，未登记。112–133 的 `tick` 为空，`isInvulnerableTo` 恒真，`getTeam` 返回空。`FakePlayerPacketListener` 31–45 共享无通道连接并吞掉发送，网络模块 `ServerGamePacketListenerImplMixin` 53–60 跳过跟踪初始化。**推断**　原样登记还可能积压刷新请求，因 `ServerCommonPacketListenerImpl.resumeFlushing` 152–154 直调 `Connection.flushChannel` 316–323、518–520，未连通时会排队。不能把默认实例当多个可受伤英雄。
- **原版测试工具** `GameTestHelper.makeMockServerPlayer` 372–388 改为非客户端权威，未接连接或入服；已标记待移除的 `makeMockServerPlayerInLevel` 395–408 用创造模式、内嵌通道和 `placeNewPlayer`。两者均未给出持续移动控制器。
- **万象测试源集** [ArenaFixtureChecks.Suite.player / receive / removePlayers](../../src/gametest/java/com/myriad/game/match/ArenaFixtureChecks.java#L401-L442) 自建内嵌通道和监听器，置空单参数发送、手动确认加载、关重力、改两张表、加世界，按分支手调登录或入局；可走载荷编解码。移除时手删集合、丢弃实体、释放通道。[clock / tick](../../src/gametest/java/com/myriad/game/match/ArenaFixtureChecks.java#L457-L458) 改时间并调用全服回调，[场景](../../src/gametest/java/com/myriad/game/match/ArenaFixtureChecks.java#L824-L842) 直接摆位。未接普通连接循环，也没有真人验证生成顺序。[GameTest 与隔离专服](../../build.gradle#L101-L119) 分开启动，前者设 `myriad.combatTests`，后者另有[存取场景](../../src/gametest/java/com/myriad/game/match/ArenaFixtureChecks.java#L150-L158)。测试代码存在不代表这些场景本轮已通过。

## 三、普通服每刻怎样移动

下文的“监听器”指原版 `ServerGamePacketListenerImpl`。

| 已证实的调用顺序 | 对无客户端英雄的含义（推断） |
| --- | --- |
| `MinecraftServer` 1091–1113 先世界、后连接。世界经 `ServerLevel.tickNonPassenger` 829–835 调 `Entity.commonTick` 523–534 和 `ServerPlayer.tick` 581 起。另一条链为 `ServerConnectionListener.tick` 140–150 → `Connection.tick` 343–347 → 监听器 `tick / tickPlayer` 301–330 → `ServerPlayer.doTick` 651–660 → `Player.tick`。随后监听器用 `absSnapTo` 恢复模拟前坐标 | 世界登记不能代替连接驱动。单独设置速度再走原连接刻可能被拉回，单独调 `doTick` 又漏掉下列注入。必须核对每刻的位置提交点和执行次数 |
| [Player.tick 头部](../../src/main/java/com/myriad/mixin/common/ServerPlayerTickMixin.java#L10-L13) 调[移动前处理](../../src/main/java/com/myriad/ServerCallbacks.java#L77-L81)。[tickPlayer 恢复位置后](../../src/main/java/com/myriad/mixin/common/ServerConnectionTickMixin.java#L19-L33) 才调 [PlayerTickSystem.tick](../../src/main/java/com/myriad/player/PlayerTickSystem.java#L47-L94) 与缓冲近战，推进复活、冷却、效果、技能、弹体及同步 | 要保留两处的次序且各一次，避免既走真实注入又手调。[全服 tick](../../src/main/java/com/myriad/player/PlayerLifecycleSystem.java#L170-L199) 另管对局、兵线和地图，不能替代玩家刻 |
| `Player` 1244–1265 默认为客户端权威但允许服务器模拟。`LivingEntity.aiStep / travel` 3050–3108、2400–2407、2438 起处理输入、跳跃、摩擦和重力，`Entity.move / collide` 737–820、1176 起处理碰撞，落地伤害另看本端权威（3695–3718） | 可利用服务端物理，但需证明位移保留、接地、摔伤、击退及区块中心同步。传送或直接改坐标不能验证这些行为 |
| 监听器 `handlePlayerInput` 430–436 记录输入，`handleMovePlayer / handlePlayerPositionChange` 1062–1096、1167–1222 才处理位置、碰撞拒绝、区块移动、摔伤及已知速度。同一客户端刻第二个位置包会触发断开，标记由 `handleClientTickEnd` 2227–2235 清除 | 输入意图与实际位移应分开验证。例见[落霞斜照撤步](../../src/main/java/com/myriad/character/skills/luoxia/SlantStep.java#L31-L35)读取 `ServerPlayer.getLastClientMoveIntent` 2238–2242。若模拟输入包，还要验证每刻结束和拒绝纠正 |

**加载和传送有两套状态。** 监听器构造 286–294 启动 60 刻计时，`handleAcceptPlayerLoad` 567–570 或 `ServerPlayer.tick` 582 可清零或递减（监听器 2261–2282）。`ServerPlayer.teleport` 1140–1166 跨维度另设换维标志，监听器 `teleport` 1305–1314 记录待确认位置，匹配的 `handleAcceptTeleportPacket` 545–563 才解除等待并调用 `hasChangedDimension`。漏确认可能拦住后续位置输入，换维标志残留还会使一般伤害无效（`ServerPlayer.isInvulnerableTo` 1318–1319，[保护标记](../../src/main/java/com/myriad/game/lane/OverheadSamples.java#L38-L42)）。

**技能位移也有两种依赖。** [sendMotion](../../src/main/java/com/myriad/character/ability/AbilityRuntime.java#L1825-L1835) 设置速度并发包，[客户端](../../src/main/java/com/myriad/network/NetworkClientSetup.java#L189-L206) 另有冲刺和有界移动处理。[moveOwnedMotion / finishOwnedMotion](../../src/main/java/com/myriad/character/ability/AbilityRuntime.java#L1419-L1437) 由服务器实际移动，核对对象后更新区块，结束后最多 40 刻限制位置输入，[acknowledgeLeapStop](../../src/main/java/com/myriad/character/ability/AbilityRuntime.java#L598-L616) 可提前解除。没有客户端时不能假定速度已转成路程或收到落点回执。

## 四、动作从哪里进入

- **近战**　监听器 `handleAttack` 1846–1868 先验加载、边界、距离与武器，再到 `Player.attack` 933。Fabric 交互 `PlayerMixin` 34–40 在攻击头部触发[回调](../../src/main/java/com/myriad/ServerCallbacks.java#L66-L69)，由 [PlayerInteractions.onPlayerAttack](../../src/main/java/com/myriad/combat/PlayerInteractions.java#L87-L103) 和 [VanillaMeleeAttack.prepare](../../src/main/java/com/myriad/combat/VanillaMeleeAttack.java#L152-L174) 检查恢复、敌我、视线、战雾和距离。直接调 `attack` 仍有回调，但少了包入口检查。[缓冲近战](../../src/main/java/com/myriad/combat/VanillaMeleeAttack.java#L75-L131) 还查连接和相机，到期重选目标。
- **远程**　[NetworkSetup](../../src/main/java/com/myriad/network/NetworkSetup.java#L1438-L1457) 分流。[BasicAttackSystem.tryAttack](../../src/main/java/com/myriad/combat/BasicAttackSystem.java#L35-L50) 不能凭目标 ID 给近战或法师结伤；伊珂走专用射击，落霞走弓输入，法师走 [MagicBullet.tryFire](../../src/main/java/com/myriad/combat/MagicBullet.java#L88-L133)，按主手、状态、恢复、眼位与朝向生成弹体。
- **技能**　[槽位请求](../../src/main/java/com/myriad/network/NetworkSetup.java#L1401-L1405) → [SkillSystem.cast](../../src/main/java/com/myriad/character/SkillSystem.java#L29-L72) → [AbilityRuntime.request / confirm](../../src/main/java/com/myriad/character/ability/AbilityRuntime.java#L383-L443) → [Cast.commit](../../src/main/java/com/myriad/character/ability/AbilityRuntime.java#L777-L805)。选点需确认，提交时复核分支、控制、学习、资源和落点，再扣蓝、记冷却。直接调 `release` 会跳过这些检查。
- **购物**　[ProgressAction.handle](../../src/main/java/com/myriad/network/ProgressAction.java#L37-L71) 按连接去重，复核角色、旧阶与报价，再由 [FirstGroupGrowth.buy](../../src/main/java/com/myriad/character/FirstGroupGrowth.java#L263-L274) 核价扣金。直调后者会丢失请求去重与旧报价保护。[补给请求](../../src/main/java/com/myriad/network/NetworkSetup.java#L1505-L1511) 经 [buySupply](../../src/main/java/com/myriad/player/PlayerDataProvider.java#L345-L348) 到 [TacticalSupplySystem.buy](../../src/main/java/com/myriad/game/arena/TacticalSupplySystem.java#L114-L144) 检查品类、限量和余额。按[正式局权限](../../src/main/java/com/myriad/game/BaseRules.java#L27-L39)，死亡等待仍可买属性，买补给须存活、非旁观且在己方泉水范围内。

## 五、死亡、重连和退出

- **英雄死亡**　[DeathEventSystem](../../src/main/java/com/myriad/combat/DeathEventSystem.java#L55-L143) 处理虚空、重复致死和归因。通常正式战斗死亡被 [ALLOW_DEATH](../../src/main/java/com/myriad/ServerCallbacks.java#L66) 取消，[HeroRespawnSystem.begin / onReconnect](../../src/main/java/com/myriad/game/HeroRespawnSystem.java#L115-L164) 保留原对象，置 1 血、旁观并按 UUID 记截止时间，[tick](../../src/main/java/com/myriad/game/HeroRespawnSystem.java#L186-L233) 到期回泉、恢复冒险与血蓝。若真走原版 `ServerPlayer.die` 880–939，则等监听器 `handleClientCommand` 1924–1944 的复活请求，`PlayerList.respawn` 387–429 新建普通玩家并换索引。Fabric 实体事件 `ServerPlayerMixin` 89–91 触发 [COPY_FROM 数据复制](../../src/main/java/com/myriad/player/PlayerLifecycleSystem.java#L382-L406)，不会自动重建自定义子类或控制器。
- **掉线和重连**　[队列退出](../../src/main/java/com/myriad/game/lobby/QueueLobby.java#L139-L153) 清未锁票，[登出](../../src/main/java/com/myriad/player/PlayerLifecycleSystem.java#L312-L326) 清技能、击退等运行状态。[onPlayerQuit](../../src/main/java/com/myriad/game/GameManager.java#L510-L518) 保留已锁席位和战绩，[登录](../../src/main/java/com/myriad/player/PlayerLifecycleSystem.java#L229-L275) 经 [onPlayerJoin](../../src/main/java/com/myriad/game/GameManager.java#L432-L501) 核对局次、角色、初始金币及离线奖励，恢复待复活状态。若同席换控制者，须验证旧输入失效、不会双实体或重复发钱。
- **玩家存档**　`ServerPlayer` 371–380 构造即按 UUID 取统计与进度，`PlayerList` 756–797 还可能迁移同名旧统计。`Player.shouldBeSaved` 1901–1903 只排除普通实体存储。`PlayerList.saveAll / remove / save` 622–625、301–333、288–299 经 `PlayerDataStorage.save` 33–45 写玩家档，并另存统计和进度。[玩家数据](../../src/main/java/com/myriad/player/PlayerDataProvider.java#L48-L56)与[原版会话](../../src/main/java/com/myriad/game/VanillaSession.java#L102-L104)均持久化。登记还影响 `PlayerList.canPlayerLogin / getPlayerCount` 359、668–670 和 `MinecraftServer.tickServer` 944–960 的容量与空服暂停。**推断**　须隔离名字和 UUID，单靠退出前不保存挡不住自动保存和[全量重置保存](../../src/main/java/com/myriad/game/FullGameReset.java#L39-L53)。
- **对局存档和移除**　[MatchProgress](../../src/main/java/com/myriad/game/arena/MatchProgress.java#L24-L104) 单独保存[对局快照](../../src/main/java/com/myriad/game/GameManager.java#L238-L259)和复活表，专服按条件恢复，本地与局域网新会话不续局，测试标志跳过写入。[resetToLobby](../../src/main/java/com/myriad/game/GameManager.java#L1516-L1568) 会清局、标记离线待重置、送在线者回厅，未注销原版玩家。正常断开由监听器 `onDisconnect` 1498–1513 走 `PlayerList.remove`，清世界、索引、进度缓存并广播资料移除；`ServerLevel.onTrackingEnd` 2053–2059 和 `ChunkMap.removeEntity` 1156 起撤跟踪。只 `discard` 会漏玩家表及离服回调，另须核对[按名字绑定的队伍](../../src/main/java/com/myriad/game/lobby/MatchTeams.java#L10-L39)与通道释放。

## 六、独立实体路径的差距

可参照[兵线实体注册](../../src/main/java/com/myriad/registry/ModEntities.java#L23-L28)、[渲染注册](../../src/main/java/com/myriad/MyriadClient.java#L130-L139)和[加入世界](../../src/main/java/com/myriad/game/lane/LaneSystem.java#L718-L732)。普通实体走 `ServerLevel.addFreshEntity` 962–964 和通用跟踪，客户端按类型创建，无需玩家资料。无乘客、启用 AI 的普通 Mob 可在服务端模拟移动（`Entity` 3695–3723，`Mob.isEffectiveAi` 1294–1296）。还受 `ServerLevel` 417–440 的活跃区块、`Mob.checkDespawn` 681 起及 `PersistentEntitySectionManager` 186–198 的区块存储约束。[生成标记](../../src/main/java/com/myriad/game/ModEntityTracker.java#L17-L25) 会拒绝从磁盘重载已标记实体，若走快照恢复需保证只重建一次。

**推断**　独立实体若只挂玩家数据，既过不了上面的开局和动作参数检查，又可能被当成无阵营单位。[factionOf](../../src/main/java/com/myriad/game/lane/LaneSystem.java#L1426-L1433) 对非玩家查兵线单位表，[SkillTargets](../../src/main/java/com/myriad/combat/SkillTargets.java#L21-L47) 依它判敌我，[VisionSystem.canSee](../../src/main/java/com/myriad/game/lane/VisionSystem.java#L195-L200) 对非玩家直接返回可见。必须验证双方视角、伤害归属和英雄奖励，而非只看实体能走。

## 七、最小待验证场景（均未执行）

1. 在隔离普通专服用同一战区做真人基线和无客户端席位对照。已有真人、迟到观察者、出入视距各核对生成、装备、朝向、战雾、血条和移除，持续超过两次保活间隔，检查区块待发、发送积压及在线人数。
2. 逐刻对照行走、撞墙、台阶、下落、击退、跨区块和跨维度回泉，记录物理坐标、恢复后坐标、观察者位置、加载与传送状态。验证普通攻击能受伤、冷却只减一次、冲刺和跳跃实际抵达且可恢复输入。
3. 对照近战、弹体、选点技和购物的成功及拒绝结果，覆盖友军、遮挡、战雾外目标、控制、冷却、旧报价、重复请求、离泉及死亡等待。核对血蓝、金币、补刀收益和死亡归因。
4. 开局掉线、等待复活中重连、仅剩机器人、重开、结算、关玩法及专服保存重启各查一次。比对名单、真人计数、首笔金币、控制权、玩家文件、统计进度、对局快照、实体、队伍、区块票与连接；本地重开世界另验不续局。
