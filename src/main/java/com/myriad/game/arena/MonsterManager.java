package com.myriad.game.arena;

import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.realm.SkyCamps;
import com.myriad.game.GlobalBalance;
import com.myriad.game.ModEntityTracker;
import com.myriad.game.ModState;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchTelemetry;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.lane.NpcNavigation;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.signal.MatchMessages;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec3;

import net.minecraft.world.entity.player.Player;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.keheng.KehengTimeFields;
import com.myriad.combat.NpcCombat;
import com.myriad.network.RiftCrabMarker;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;

/**
 * 野怪系统（服务端）：
 * 寻敌半径 = 召唤点 10 格；攻击者超出 10 格后启动仇恨值系统（每秒 -20，总仇恨每野怪不同），
 * 仇恨归零后不断回血并返回召唤点；击杀后召唤点上方显示刷新倒计时（ArmorStand）。
 */
public final class MonsterManager {
    private MonsterManager() {}

    public static com.google.gson.JsonObject snapshot() {
        var root=new com.google.gson.JsonObject();
        root.addProperty("start",activeMatchStart);root.addProperty("nextBoss",nextBossSpawnAt);
        root.add("generations",MatchProgress.JSON.toJsonTree(SPAWN_GENERATIONS));
        root.add("initial",MatchProgress.JSON.toJsonTree(INITIAL_SPAWNED_POINTS));
        var alive=new com.google.gson.JsonArray();
        for(State state:STATES.values())if(state.entity!=null&&state.entity.isAlive()) {
            var row=MatchProgress.JSON.toJsonTree(state).getAsJsonObject();
            // A test-only deck is never assumed to exist across a normal arena restart.
            var feet=state.sky==null ? state.entity.position() : Vec3.atBottomCenterOf(state.spawnPos);
            if (state.sky != null) {
                row.add("damageTable", new com.google.gson.JsonObject());
                row.remove("target");
                row.addProperty("returning", false);
            }
            row.add("position",MatchProgress.JSON.toJsonTree(feet));alive.add(row);
        }
        root.add("alive",alive);
        var respawns=new com.google.gson.JsonArray();
        RESPAWN.forEach((pos,pending)->{var row=MatchProgress.JSON.toJsonTree(pending).getAsJsonObject();
            row.add("position",MatchProgress.JSON.toJsonTree(pos));respawns.add(row);});
        root.add("respawns",respawns);return root;
    }
    public static void restore(ServerLevel level,com.google.gson.JsonObject root) {
        if (GameManager.skyCamps() != null) GameManager.get().stopSkyCamps();
        clearRuntime(level);activeMatchStart=root.get("start").getAsLong();nextBossSpawnAt=root.get("nextBoss").getAsLong();
        SPAWN_GENERATIONS.clear();SPAWN_GENERATIONS.putAll(MatchProgress.JSON.fromJson(root.get("generations"),
                new com.google.gson.reflect.TypeToken<Map<String,Integer>>(){}.getType()));
        INITIAL_SPAWNED_POINTS.clear();INITIAL_SPAWNED_POINTS.addAll(MatchProgress.JSON.fromJson(root.get("initial"),
                new com.google.gson.reflect.TypeToken<Set<String>>(){}.getType()));
        for(var row:root.getAsJsonArray("alive")) {
            State saved=MatchProgress.JSON.fromJson(row,State.class);
            Vec3 position=MatchProgress.JSON.fromJson(row.getAsJsonObject().get("position"),Vec3.class);
            Set<UUID> before=Set.copyOf(STATES.keySet());
            spawnInternal(level,saved.spawnPos,saved.type,saved.spawnPointId,saved.randomBoss,saved.respawnGeneration);
            for(var entry:STATES.entrySet())if(!before.contains(entry.getKey())) {
                State live=entry.getValue();live.modHealth=live.modMaxHealth*Math.max(0,Math.min(1,saved.modHealth/saved.modMaxHealth));
                live.entity.setPos(position.x,position.y,position.z);live.returning=position.distanceToSqr(Vec3.atBottomCenterOf(saved.spawnPos))>4;
                if (GameManager.combatTempo() == MatchTempo.CLOUDFORGE_V1) {
                    live.damageTable.putAll(saved.damageTable);
                    live.target = saved.target;
                    live.returning = saved.returning;
                    live.lastDamage = saved.lastDamage;
                }
                live.lastAttackTick=saved.lastAttackTick;live.attackRecovery=saved.attackRecovery;CombatChunks.prepare(level,BlockPos.containing(position));
            }
        }
        for(var row:root.getAsJsonArray("respawns")) {
            BlockPos pos=MatchProgress.JSON.fromJson(row.getAsJsonObject().get("position"),BlockPos.class);
            RESPAWN.put(pos,MatchProgress.JSON.fromJson(row,PendingRespawn.class));
        }
    }

    public static final double HEALTH_RESPAWN_GROWTH_RATE = 0.25;
    public static final double RIFT_CRAB_RESPAWN_HEALTH_BONUS = 500.0;

    public static double growthMultiplier(int generation) { return 1.0 + Math.max(0,generation-2)*.03; }
    /** 普通/中型野怪从第 3 次复活（generation >= 3）起，每次增加初始血量的 25%。 */
    public static double healthGrowthMultiplier(int generation) {
        return 1.0 + Math.max(0, generation - 2) * HEALTH_RESPAWN_GROWTH_RATE;
    }
    public static double initialHealth(MonsterType type, int generation) {
        return initialHealth(type, generation, GameManager.combatTempo());
    }
    public static double initialHealth(MonsterType type, int generation, MatchTempo tempo) {
        double base = type.healthFor(tempo);
        if (type.guardian()) return base;
        if (type == MonsterType.CHERRY_RIFT_CRAB) {
            return base + Math.max(0, generation) * (tempo == MatchTempo.CLOUDFORGE_V1 ? 300 : RIFT_CRAB_RESPAWN_HEALTH_BONUS);
        }
        return base * healthGrowthMultiplier(generation);
    }
    public static final long FIRST_BOSS_SPAWN_TICKS = 8L * 60L * 20L;
    public static final long BOSS_SPAWN_INTERVAL_TICKS = 5L * 60L * 20L;
    public static final List<MonsterType> LARGE_BOSSES = List.of(
            MonsterType.AZURE_HORN_GUARDIAN, MonsterType.VERMILION_FLAME_TYRANT,
            MonsterType.GALE_ROC_MATRIARCH, MonsterType.OBSIDIAN_TORTOISE_WARDEN
    );
    public static final long BOSS_BUFF_TICKS = 90L * 20L;

    /** 写入存档配置文件的刷新点。type=null 表示大型随机刷新点。 */
    public record SpawnPoint(String id, BlockPos pos, MonsterType type) {
        public boolean largeRandom() { return type == null; }
    }

    public record SpawnPointInfo(String id, BlockPos pos, String typeId, boolean largeRandom) {
        public boolean boss() {
            MonsterType type = MonsterType.byId(typeId);
            return largeRandom || (type != null && type.isLargeBoss());
        }
    }

    private record PendingRespawn(MonsterType type, long at, String pointId, Set<Faction> seenBy) {
        private PendingRespawn {
            // Saves written before team knowledge existed may only reveal this timer upon observation.
            seenBy = seenBy == null ? new HashSet<>() : new HashSet<>(seenBy);
        }

        boolean isFixedCrab() {
            return pointId != null && type == MonsterType.CHERRY_RIFT_CRAB;
        }
    }

    private record CherryStrike(UUID target, CherryRiftAttackTiming timing, ActionTime.Progress progress) {}

    /** 野怪状态 */
    private static final class State {
        transient Mob entity;
        transient SkyCamps.Spawn sky;
        transient long skyBirth;
        transient Vec3 pursuit=Vec3.ZERO;
        transient boolean paid;
        final transient NpcNavigation.Route navigation = new NpcNavigation.Route();
        long nextTargetScan;
        BlockPos spawnPos;
        MonsterType type;
        /** 仇恨表：玩家 UUID -> 累计造成伤害（仇恨 = 伤害量） */
        Map<UUID, Double> damageTable = new HashMap<>();
        /** 当前目标（仇恨最高玩家） */
        UUID target;
        long lastHatredTick;
        long lastDamage = -1;
        boolean returning;
        double regenPerTick;
        long lastAttackTick;
        double attackRecovery = 20;
        transient long lastRecoveryTick = Long.MIN_VALUE;
        transient CherryStrike cherryStrike;
        String spawnPointId;
        boolean randomBoss;
        int respawnGeneration;
        /** 独立模组生命池，不受原版 MAX_HEALTH 1024 上限影响。 */
        float modHealth;
        final float modMaxHealth;
        final transient double rawAttack;

        State(BlockPos spawnPos, MonsterType type, String spawnPointId, boolean randomBoss,
                int respawnGeneration) {
            this.spawnPos = spawnPos;
            this.type = type;
            this.spawnPointId = spawnPointId;
            this.randomBoss = randomBoss;
            this.respawnGeneration = respawnGeneration;
            this.lastHatredTick = 0;
            this.returning = false;
            double scaledHealth = initialHealth(type,respawnGeneration);
            this.regenPerTick = scaledHealth * 0.001; // 每秒回 2% 最大生命
            this.lastAttackTick = 0;
            this.modMaxHealth = (float) scaledHealth;
            this.modHealth = this.modMaxHealth;
            this.rawAttack = type.attackFor(GameManager.combatTempo()) * growthMultiplier(respawnGeneration);
        }

        /** 当前仇恨值（最高玩家的累计伤害） */
        double currentHatred() {
            double max = 0;
            for (double d : damageTable.values()) {
                max = Math.max(max, d);
            }
            return max;
        }
    }

    private static final Map<UUID, State> STATES = new HashMap<>();
    // Death removes the reward entry immediately, but the vanilla body still occupies the deck
    // until its death animation ends. A same-tick teardown owns these exact entities only.
    private static final Set<LivingEntity> SKY_DEATHS = new HashSet<>();
    /** 待重生（位置 -> 类型、时间、配置点 ID）。 */
    private static final Map<BlockPos, PendingRespawn> RESPAWN = new HashMap<>();
    /** 重生倒计时显示（位置 -> ArmorStand） */
    private static final Map<BlockPos, ArmorStand> RESPAWN_DISPLAY = new HashMap<>();
    private static final Map<String, SpawnPoint> SPAWN_POINTS = new LinkedHashMap<>();
    /** 首刷为 0；第 3 次重生起，每次战斗属性增加基础值的 3%。 */
    private static final Map<String, Integer> SPAWN_GENERATIONS = new HashMap<>();
    /** 本局已经完成首次生成的普通/中型刷新点。 */
    private static final Set<String> INITIAL_SPAWNED_POINTS = new HashSet<>();
    private static net.minecraft.server.MinecraftServer server;
    private static long activeMatchStart = Long.MIN_VALUE;
    private static long nextBossSpawnAt = Long.MAX_VALUE;

    public record CampSnapshot(
            UUID entityId,
            String spawnPointId,
            String typeId,
            boolean riftCrab,
            Vec3 pos,
            boolean alive,
            float health,
            float maxHealth,
            long respawnAtTick, Vec3 marker) {}

    /** Optional macro-only feed. No combat body, attack flag, damage, claimant or live position.
     * Zero means occupied, positive values are availability ticks rounded up to a second. */
    public record Availability(String type, long ready) {}
    private static long sampledAt = Long.MIN_VALUE;
    private static Map<String, Availability> availability = Map.of();

    public static Map<String, Availability> availabilityForPlanning(ServerLevel level) {
        long now = level.getGameTime();
        if (activeMatchStart < 0 || !MatchArena.isArenaLevel(level)) return Map.of();
        // Align to the public match clock. A sample at 259.95s must not hide the adult spawn at 260s.
        if (sampledAt >= activeMatchStart && sampledAt <= now
                && (sampledAt - activeMatchStart) / 20 == (now - activeMatchStart) / 20) return availability;
        var next = new java.util.HashMap<String, Availability>();
        for (var point : SPAWN_POINTS.values()) {
            if (point.largeRandom() || point.type == null) continue;
            long at = activeMatchStart + firstSpawnDelay(point.type);
            var respawn = RESPAWN.get(point.pos());
            if (respawn != null) at = respawn.at;
            if (at > now) next.put(point.id, new Availability(point.type.getId(), now + 20 * Math.ceilDiv(at - now, 20)));
        }
        for (var state : STATES.values()) {
            if (state.spawnPointId != null && !state.randomBoss && state.entity != null
                    && state.entity.level() == level && state.entity.isAlive() && state.modHealth > 0)
                next.put(state.spawnPointId, new Availability(state.type.getId(), 0));
        }
        sampledAt = now;
        return availability = Map.copyOf(next);
    }

    /**
     * AI map view. A fixed site stays on the map even in fog, with no entity, health or timer.
     * Only a witnessed crab kill, visible countdown stand or public first spawn supplies a timer.
     */
    public static List<CampSnapshot> campSnapshotsFor(ServerLevel level, Faction team) {
        if (level == null || team == null) return List.of();
        List<CampSnapshot> out = new ArrayList<>();
        Set<String> reportedPointIds = new HashSet<>();
        for (var entry : STATES.entrySet()) {
            State s = entry.getValue();
            if (s.entity == null || !s.entity.isAlive() || s.modHealth <= 0f) continue;
            if (s.entity.level() != level || !VisionSystem.seesObjective(level, team, s.entity.getEyePosition())) continue;
            if (s.spawnPointId != null) reportedPointIds.add(s.spawnPointId);
            Vec3 pos = s.entity.position();
            boolean crab = s.type == MonsterType.CHERRY_RIFT_CRAB;
            out.add(new CampSnapshot(entry.getKey(), s.spawnPointId, s.type.getId(), crab,
                    pos, true, s.modHealth, s.modMaxHealth, -1L,
                    s.sky == null ? campMarker(s.spawnPointId, pos) : s.sky.feet()));
        }
        for (var entry : RESPAWN.entrySet()) {
            PendingRespawn p = entry.getValue();
            boolean crab = p.type == MonsterType.CHERRY_RIFT_CRAB;
            var stand = RESPAWN_DISPLAY.get(entry.getKey());
            boolean visibleTimer = crab ? p.seenBy.contains(team)
                    : stand != null && stand.level() == level && stand.isAlive()
                            && VisionSystem.seesObjective(level, team, stand.position());
            if (visibleTimer) {
                if (p.pointId != null) reportedPointIds.add(p.pointId);
                out.add(new CampSnapshot(null, p.pointId, p.type.getId(), crab,
                        Vec3.atCenterOf(entry.getKey()), false, 0f, 0f, p.at, Vec3.atBottomCenterOf(entry.getKey())));
            }
        }
        long matchStart = activeMatchStart;
        if (matchStart == Long.MIN_VALUE) {
            GameManager gm = GameManager.get();
            if (gm != null && gm.getMatchStartTime() >= 0) {
                matchStart = gm.getMatchStartTime();
            }
        }
        if (matchStart != Long.MIN_VALUE) {
            var skyCamps = GameManager.skyCamps();
            long elapsed = Math.max(0L, level.getGameTime() - matchStart);
            for (SpawnPoint point : SPAWN_POINTS.values()) {
                if (point.largeRandom() || point.type == null) continue;
                if (reportedPointIds.contains(point.id)) continue;
                boolean crab = point.type == MonsterType.CHERRY_RIFT_CRAB;
                long spawnAt = matchStart + firstSpawnDelay(point.type);
                // Do not branch on INITIAL_SPAWNED_POINTS here. A hidden live monster and a
                // hidden recently cleared camp must yield exactly the same map marker.
                if (spawnAt <= level.getGameTime()) spawnAt = -1L;
                Vec3 sitePos = skyCamps != null ? skyCamps.publicSitePos(point.id, elapsed) : null;
                if (sitePos == null) sitePos = Vec3.atBottomCenterOf(point.pos);
                out.add(new CampSnapshot(null, point.id, point.type.getId(), crab,
                        sitePos, false, 0f, 0f, spawnAt, sitePos));
            }
        }
        return List.copyOf(out);
    }

    /** For damage receipts only. Selection and navigation consume fog-filtered camp snapshots. */
    public static String hitPointId(LivingEntity entity) {
        State state = STATES.get(entity.getUUID());
        return state == null ? null : state.spawnPointId;
    }

    public static MonsterType typeOf(LivingEntity entity) {
        State s = STATES.get(entity.getUUID());
        return s == null ? null : s.type;
    }

    public static boolean isMonster(LivingEntity entity) {
        return STATES.containsKey(entity.getUUID());
    }

    /** 生成野怪：记录召唤点与状态 */
    public static void spawn(ServerLevel level, BlockPos pos, MonsterType type) {
        if (TrainingGround.isTraining(level)) return;
        spawnInternal(level, pos, type, null, false, 0);
    }

    private static boolean spawnConfigured(ServerLevel level, SpawnPoint point, MonsterType type,
            boolean randomBoss) {
        int generation = SPAWN_GENERATIONS.getOrDefault(point.id(), 0);
        var camps = GameManager.skyCamps();
        SkyCamps.Spawn allocation = null;
        if (camps != null && !randomBoss && MatchArena.isArenaLevel(level)
                && camps.tracks(point.id())) {
            long elapsed = GameManager.get().getMatchElapsedTicks(level.getGameTime());
            allocation = camps.spawn(point.id(), generation, elapsed);
            if (allocation == null) return false;
        }
        // An occupied or missing deck leaves this life at the original ground camp. The same
        // generation must not spawn again when the platform becomes free.
        var sky = allocation != null && allocation.form() != null && skyRoom(level, allocation) ? allocation : null;
        if (!spawnInternal(level, point.pos(), type, point.id(), randomBoss, generation, sky)) {
            if (allocation != null) camps.abort(allocation);
            return false;
        }
        if (allocation != null && sky == null) camps.finish(allocation);
        SPAWN_GENERATIONS.put(point.id(), generation + 1);
        return true;
    }

    private static boolean spawnInternal(ServerLevel level, BlockPos pos, MonsterType type,
            String pointId, boolean randomBoss, int generation) {
        return spawnInternal(level,pos,type,pointId,randomBoss,generation,null);
    }

    private static boolean skyRoom(ServerLevel level,SkyCamps.Spawn slot) {
        Vec3 feet=slot.feet();
        var p=BlockPos.containing(feet);
        if (!level.isLoaded(p) || !level.getBlockState(p.below()).isCollisionShapeFullBlock(level,p.below())) return false;
        var model=slot.form().body();
        double r=model.width()*.5;
        var volume=new net.minecraft.world.phys.AABB(feet.x-r,feet.y,feet.z-r,feet.x+r,
                feet.y+model.height()+3,feet.z+r);
        return level.noCollision(volume) && level.getEntitiesOfClass(LivingEntity.class,volume).isEmpty();
    }

    private static boolean spawnInternal(ServerLevel level,BlockPos pos,MonsterType type,
            String pointId,boolean randomBoss,int generation,SkyCamps.Spawn sky) {
        BlockPos site=sky==null?pos:BlockPos.containing(sky.feet());
        CombatChunks.prepare(level, site);
        // 26.2 rejects hostile entity creation itself on peaceful, before checkDespawn runs.
        net.minecraft.world.entity.Entity e = type.getEntityType().create(level,
                new net.minecraft.world.entity.EntitySpawnRequest(EntitySpawnReason.MOB_SUMMONED, true));
        if (!(e instanceof Mob mob)) {
            return false;
        }
        if (mob instanceof CherryRiftMonsterEntity cherry) {
            cherry.configure(type);
            if (sky!=null) cherry.skyForm(sky.form());
        }
        mob.setPos(Vec3.atBottomCenterOf(site));
        if (type == MonsterType.CLOUDFORGE_FORGE) {
            mob.setYRot(180);
            mob.setYBodyRot(180);
            mob.setYHeadRot(180);
        }
        // 原版生命仅作为存活代理；真实生命由 State.modHealth 管理。
        State state = new State(pos, type, pointId, randomBoss, generation);
        state.sky=sky;
        state.skyBirth=level.getGameTime();
        double growth = growthMultiplier(generation);
        float proxyHealth = Math.min(1024.0F, state.modMaxHealth);
        AttributeInstance hp = mob.getAttribute(Attributes.MAX_HEALTH);
        if (hp != null) {
            hp.setBaseValue(proxyHealth);
        }
        AttributeInstance atk = mob.getAttribute(Attributes.ATTACK_DAMAGE);
        if (atk != null) {
            atk.setBaseValue(state.rawAttack);
        }
        AttributeInstance scale = mob.getAttribute(Attributes.SCALE);
        if (scale != null && type.isLargeBoss() && type.cherryModel() == null) scale.setBaseValue(1.35);
        AttributeInstance physicalDefense = mob.getAttribute(com.myriad.registry.ModAttributes.PHYSICAL_DEFENSE);
        if (physicalDefense != null) physicalDefense.setBaseValue(type.getPhysicalDefense()*growth);
        AttributeInstance magicDefense = mob.getAttribute(com.myriad.registry.ModAttributes.MAGIC_RESISTANCE);
        if (magicDefense != null) magicDefense.setBaseValue(type.getMagicDefense()*growth);
        mob.setHealth(proxyHealth);
        mob.setCustomName(Component.translatable(sky==null?type.getNameKey():"realmfall.camp."+sky.form().model));
        mob.setCustomNameVisible(true);
        // 禁用原版 AI（不乱跑、不逃跑），移动由本模组手动控制
        mob.setNoAi(true);
        if (ignoresSunlightFire(type)) mob.clearFire();
        mob.setPersistenceRequired();
        if (!level.addFreshEntity(ModEntityTracker.markGenerated(mob))) {
            com.myriad.Myriad.LOGGER.error("[monster] failed to spawn {} at {}", type, pos);
            return false;
        }
        state.entity = mob;
        STATES.put(mob.getUUID(), state);
        com.myriad.game.ai.JungleLedger.spawn(pointId, type, site, level.getGameTime());
        // 移除重生倒计时显示
        ArmorStand stand = RESPAWN_DISPLAY.remove(pos);
        if (stand != null) {
            stand.discard();
        }
        return true;
    }

    /** 每 tick：野怪仇恨/寻敌/回血回点 + 重生 + 倒计时显示刷新 */
    public static void tick(ServerLevel level) {
        long now = level.getGameTime();
        var camps = GameManager.skyCamps();
        if (camps != null) {
            if (!MatchArena.isArenaLevel(level)) return;
            camps.tick(now);
        }
        SKY_DEATHS.removeIf(LivingEntity::isRemoved);
        tickConfiguredSpawns(level, now);
        // 存活野怪
        for (Map.Entry<UUID, State> entry : new HashMap<>(STATES).entrySet()) {
            net.minecraft.world.entity.Entity e = level.getEntity(entry.getKey());
            if (e == null) e = entry.getValue().entity;
            if (!(e instanceof Mob mob) || !mob.isAlive()) {
                releaseSky(STATES.remove(entry.getKey()));
                continue;
            }
            State s = entry.getValue();
            if (now % 20 == 0) CombatChunks.hold(level, mob.blockPosition());
            // 溺尸与幻翼只是野怪外观载体，不继承原版日照燃烧弱点。
            if (ignoresSunlightFire(s.type)) {
                mob.clearFire();
            }
            tickMonster(level, mob, s, now);
        }
        // CF-1 and active SkyCamps trials respawn on the exact death-relative tick.
        if (now % 20 == 0 || GameManager.combatTempo() == MatchTempo.CLOUDFORGE_V1 || camps != null) {
            java.util.Iterator<Map.Entry<BlockPos, PendingRespawn>> it = RESPAWN.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<BlockPos, PendingRespawn> entry = it.next();
                PendingRespawn pending = entry.getValue();
                if (now >= pending.at()) {
                    if (pending.type() == MonsterType.CHERRY_RIFT_CRAB
                            && skyCrabHandoffActive(Math.max(0, now - activeMatchStart))) {
                        ArmorStand stand = RESPAWN_DISPLAY.remove(entry.getKey());
                        if (stand != null) stand.discard();
                        it.remove();
                        continue;
                    }
                    SpawnPoint point = pending.pointId() == null ? null : SPAWN_POINTS.get(pending.pointId());
                    if (point != null) {
                        boolean spawned = spawnConfigured(level, point, pending.type(), false);
                        if (!spawned && (pending.isFixedCrab() || camps != null)) continue;
                    } else {
                        spawn(level, entry.getKey(), pending.type());
                    }
                    it.remove();
                }
            }
        }
        // 倒计时显示刷新（每秒）
        if (now % 20 == 0) {
            for (Map.Entry<BlockPos, PendingRespawn> entry : RESPAWN.entrySet()) {
                var pending = entry.getValue();
                if (isMatchCrab(pending)) {
                    // Reaching the visible camp timer also reveals the respawn to that team.
                    observeCrab(level, pending, Vec3.atBottomCenterOf(entry.getKey()).add(0, 1.5, 0));
                }
                long at = pending.at();
                int remain = (int) Math.max(0, (at - now + 19) / 20);
                ArmorStand stand = RESPAWN_DISPLAY.get(entry.getKey());
                if (stand == null || !stand.isAlive()) {
                    stand = createRespawnStand(level, entry.getKey(), pending);
                    if (stand == null) continue;
                    RESPAWN_DISPLAY.put(entry.getKey(), stand);
                }
                stand.setCustomName(Component.literal("刷新: " + remain + "s"));
            }
        }
    }

    /** 使用会受日照影响的原版实体作为载体，但玩法上不应在白天自燃的野怪。 */
    public static boolean ignoresSunlightFire(MonsterType type) {
        return type == MonsterType.SPRING_REEF_GUARDIAN
                || type == MonsterType.GALE_ROC_MATRIARCH;
    }

    /** 按当前对局时间驱动地图配置刷新点。 */
    private static void tickConfiguredSpawns(ServerLevel level, long now) {
        GameManager manager = GameManager.get();
        long matchStart = manager == null ? -1 : manager.getMatchStartTime();
        if (matchStart < 0) {
            activeMatchStart = Long.MIN_VALUE;
            return;
        }
        if (activeMatchStart != matchStart) {
            resetForMatch(level, matchStart);
        }
        long elapsed = Math.max(0, now - activeMatchStart);
        boolean banks = GameManager.combatTempo() == MatchTempo.CLOUDFORGE_V1;
        if (banks) {
            var pit = SPAWN_POINTS.get("rift");
            if (pit != null && elapsed >= 3300 && elapsed < 4800 && !INITIAL_SPAWNED_POINTS.contains("young")
                    && isPointFree(pit.id()) && spawnInternal(level,pit.pos(),MonsterType.CLOUDFORGE_YOUNG_CRAB,pit.id(),false,0))
                INITIAL_SPAWNED_POINTS.add("young");
            if (elapsed >= 4800) withdrawYoung();
            if (skyCrabHandoffActive(elapsed)) withdrawIdleAdultCrab();
        }
        spawnInitialConfiguredMonsters(level, elapsed);
        if (banks) return;
        if (now >= nextBossSpawnAt && trySpawnRandomBoss(level)) {
            nextBossSpawnAt = now + BOSS_SPAWN_INTERVAL_TICKS;
        }
    }

    static void withdrawYoung() {
        for (var state : List.copyOf(STATES.values())) if (state.type == MonsterType.CLOUDFORGE_YOUNG_CRAB) {
            STATES.remove(state.entity.getUUID());
            state.entity.discard();
        }
    }

    /** Q84: Once Sky City reaches FULL (Warden awakens), retire unengaged CF-1 Rift Crabs and block respawns.
     * An actively contested crab finishes its fight, then retires without double major-objective rewards. */
    private static boolean skyCrabHandoffActive(long elapsed) {
        return GameManager.combatTempo() == MatchTempo.CLOUDFORGE_V1
                && elapsed >= com.myriad.game.realm.SkyEncounter.AWAKEN
                && (GameManager.skyBattle() != null || GameManager.skyCamps() != null);
    }

    static void withdrawIdleAdultCrab() {
        var battle = GameManager.skyBattle();
        boolean coreTaken = battle != null && battle.coreClaimed();
        for (var state : List.copyOf(STATES.values())) {
            if (state.type != MonsterType.CHERRY_RIFT_CRAB) continue;
            if (coreTaken || state.damageTable.isEmpty()) {
                STATES.remove(state.entity.getUUID());
                endCherryStrike(state);
                state.entity.discard();
            }
        }
        var it = RESPAWN.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            if (e.getValue().type() != MonsterType.CHERRY_RIFT_CRAB) continue;
            ArmorStand stand = RESPAWN_DISPLAY.remove(e.getKey());
            if (stand != null) stand.discard();
            it.remove();
        }
    }

    static boolean youngAlive() {
        return STATES.values().stream().anyMatch(s -> s.type == MonsterType.CLOUDFORGE_YOUNG_CRAB && s.entity.isAlive());
    }

    static long publicTimer(String id, long now, long elapsed) {
        var point = SPAWN_POINTS.get(id);
        if (point == null) return -1;
        var pending = RESPAWN.get(point.pos());
        long left = pending != null ? pending.at - now : firstSpawnDelay(point.type()) - elapsed;
        return left > 0 && left <= (point.type().guardian() ? 200 : 300) ? left : -1;
    }

    /** 首次生成时间按营地类型区分。 */
    private static void spawnInitialConfiguredMonsters(ServerLevel level, long elapsed) {
        for (SpawnPoint point : SPAWN_POINTS.values()) {
            MonsterType type = point.type();
            if (point.largeRandom() || type == null || INITIAL_SPAWNED_POINTS.contains(point.id())) continue;
            if (type == MonsterType.CHERRY_RIFT_CRAB && skyCrabHandoffActive(elapsed)) continue;
            long firstSpawnAt = firstSpawnDelay(type);
            if (elapsed < firstSpawnAt || !isPointFree(point.id())) continue;
            if (spawnConfigured(level, point, type, false)) INITIAL_SPAWNED_POINTS.add(point.id());
        }
    }

    private static long firstSpawnDelay(MonsterType type) {
        return GameManager.combatTempo().firstSpawnTicks(type);
    }

    static boolean observedTimer(ServerLevel level, Faction team, String point) {
        var site = SPAWN_POINTS.get(point);
        if (site == null) return false;
        var stand = RESPAWN_DISPLAY.get(site.pos);
        return stand != null && stand.level() == level && stand.isAlive()
                && VisionSystem.seesObjective(level, team, stand.position());
    }

    static List<RiftCrabMarker> crabMapMarkers(ServerLevel level, Faction team) {
        GameManager manager = GameManager.get();
        if (team == null || manager == null || manager.getPhase() != GameManager.Phase.PLAYING
                || activeMatchStart != manager.getMatchStartTime()) return List.of();
        List<RiftCrabMarker> markers = new ArrayList<>();
        for (SpawnPoint point : SPAWN_POINTS.values()) {
            if (point.type != MonsterType.CHERRY_RIFT_CRAB) continue;
            float x = point.pos.getX() + 0.5F, z = point.pos.getZ() + 0.5F;
            if (!MapSystem.contains(x, z)) continue;
            long spawnAt = 0;
            RiftCrabMarker.Status status = RiftCrabMarker.Status.UNKNOWN;
            if (!INITIAL_SPAWNED_POINTS.contains(point.id)) {
                status = RiftCrabMarker.Status.WAITING;
                spawnAt = activeMatchStart + firstSpawnDelay(point.type);
            } else {
                PendingRespawn pending = RESPAWN.get(point.pos);
                if (pending != null && point.id.equals(pending.pointId) && pending.seenBy.contains(team)) {
                    status = RiftCrabMarker.Status.WAITING;
                    spawnAt = pending.at;
                } else if (pending == null) {
                    for (State state : STATES.values()) {
                        if (point.id.equals(state.spawnPointId) && state.entity != null && state.entity.isAlive()
                                && VisionSystem.seesObjective(level, team, state.entity.getEyePosition())) {
                            status = RiftCrabMarker.Status.ALIVE;
                            break;
                        }
                    }
                }
            }
            markers.add(new RiftCrabMarker(point.id, x, z, status, spawnAt));
        }
        return List.copyOf(markers);
    }

    /** Preview follows normal camp ownership and respawn rules; a real match resets it. */
    public static int previewFixedSpawnPoints(ServerLevel level) {
        GameManager manager = GameManager.get();
        if (!ModState.isEnabled() || !TrainingMode.isEnabled() || manager == null
                || manager.getPhase() != GameManager.Phase.WAITING || !MatchArena.isArenaLevel(level)) return 0;
        int spawned = 0;
        for (SpawnPoint point : SPAWN_POINTS.values()) {
            if (!point.largeRandom() && isPointFree(point.id())
                    && spawnConfigured(level, point, point.type(), false)) spawned++;
        }
        return spawned;
    }

    private static void resetForMatch(ServerLevel level, long matchStart) {
        clearRuntime(level);
        activeMatchStart = matchStart;
        nextBossSpawnAt = matchStart + FIRST_BOSS_SPAWN_TICKS;
        SPAWN_GENERATIONS.clear();
        INITIAL_SPAWNED_POINTS.clear();
    }

    /** 在一个空闲大型点生成一种当前场上不存在的随机首领。 */
    private static boolean trySpawnRandomBoss(ServerLevel level) {
        List<SpawnPoint> freePoints = new ArrayList<>();
        for (SpawnPoint point : SPAWN_POINTS.values()) {
            if (point.largeRandom() && isPointFree(point.id())) freePoints.add(point);
        }
        if (freePoints.isEmpty()) return false;

        Set<MonsterType> activeTypes = new HashSet<>();
        for (State state : STATES.values()) {
            if (state.type.isLargeBoss()) activeTypes.add(state.type);
        }
        List<MonsterType> candidates = new ArrayList<>();
        for (MonsterType type : LARGE_BOSSES) {
            if (!activeTypes.contains(type)) candidates.add(type);
        }
        if (candidates.isEmpty()) return false;
        Collections.shuffle(freePoints);
        Collections.shuffle(candidates);
        return spawnConfigured(level, freePoints.getFirst(), candidates.getFirst(), true);
    }

    private static boolean isPointFree(String pointId) {
        if (pointId == null) return true;
        for (State state : STATES.values()) {
            if (pointId.equals(state.spawnPointId)) return false;
        }
        for (PendingRespawn pending : RESPAWN.values()) {
            if (pointId.equals(pending.pointId())) return false;
        }
        return true;
    }

    /** 野怪受伤：按伤害量累计仇恨（仇恨 = 玩家对其造成的伤害） */
    public static void onAttacked(LivingEntity monster, LivingEntity attacker, float amount) {
        State s = STATES.get(monster.getUUID());
        if (s == null || !(attacker instanceof ServerPlayer sp) || amount <= 0) {
            return;
        }
        s.damageTable.merge(sp.getUUID(), (double) amount, Double::sum);
        s.returning = false;
        if (monster instanceof Mob mob) {
            mob.setTarget(sp);
        }
    }

    /** 扣除真实模组生命；返回 true 表示本次应交给原版完成死亡事件与掉落链路。 */
    public static boolean damageModHealth(LivingEntity monster, float amount) {
        State s = STATES.get(monster.getUUID());
        if (s == null || amount <= 0) return false;
        if (s.type == MonsterType.CLOUDFORGE_YOUNG_CRAB && GameManager.get().getMatchElapsedTicks(monster.level().getGameTime()) >= 4800)
            return false;
        s.lastDamage = monster.level().getGameTime();
        s.modHealth = Math.max(0.0f, s.modHealth - amount);
        return s.modHealth <= 0.0f;
    }

    public static float modHealth(LivingEntity monster) {
        State s = STATES.get(monster.getUUID());
        return s == null ? monster.getHealth() : s.modHealth;
    }

    public static float modMaxHealth(LivingEntity monster) {
        State s = STATES.get(monster.getUUID());
        return s == null ? monster.getMaxHealth() : s.modMaxHealth;
    }

    private static void releaseSky(State state) {
        var camps=GameManager.skyCamps();
        if (state!=null && state.sky!=null && camps!=null) camps.finish(state.sky);
    }

    /** Keep the combat body and the rendered height together. The home anchor remains on the deck. */
    private static boolean skyPatrol(Mob mob,State state,long now) {
        var sky=state.sky;
        var motion=SkyCamps.motion(sky.form(),now-state.skyBirth);
        Vec3 home=sky.feet();
        if (!motion.grounded() && state.cherryStrike==null) {
            double angle=(now-state.skyBirth)*Math.TAU/120;
            double radius=motion.lift()*.22;
            Vec3 next=home.add(Math.sin(angle)*radius,motion.lift(),Math.cos(angle)*radius);
            if (sky.form()==SkyCamps.Form.DRAKE) {
                // Pursue only an attacker in sight on this level. Break away before the
                // dive and return to the original melee pad, never lock onto a lane below.
                long phase=Math.floorMod(now-state.skyBirth,120);
                var target=mob.getTarget();
                var goal=Vec3.ZERO;
                if (phase<95 && target!=null && state.damageTable.containsKey(target.getUUID())
                        && NpcCombat.canTarget(target) && Math.abs(target.getY()-home.y)<=3
                        && target.position().distanceToSqr(home)<=144 && mob.hasLineOfSight(target)) {
                    var delta=target.position().subtract(home).multiply(1,0,1);
                    goal=delta.lengthSqr()>25 ? delta.normalize().scale(5) : delta;
                }
                var step=goal.subtract(state.pursuit);
                if (step.lengthSqr()>.24*.24) step=step.normalize().scale(.24);
                var candidate=state.pursuit.add(step);
                var proposed=next.add(candidate);
                if (mob.level().noCollision(mob,mob.getBoundingBox().expandTowards(proposed.subtract(mob.position()))))
                    state.pursuit=candidate;
                next=next.add(state.pursuit);
            }
            mob.setNoGravity(true);
            mob.setDeltaMovement(Vec3.ZERO);
            mob.setPos(next);
            mob.setYRot((float)Math.toDegrees(-angle));
            return true;
        }
        if (mob.isNoGravity()) {
            state.pursuit=Vec3.ZERO;
            mob.setNoGravity(false);
            mob.setPos(home);
        }
        if (Math.abs(mob.getY()-home.y)>2 || mob.position().subtract(home).horizontalDistanceSqr()>6.25) {
            endCherryStrike(state);
            mob.setPos(home);
            mob.setDeltaMovement(Vec3.ZERO);
            mob.setTarget(null);
            state.target=null;
            state.damageTable.clear();
            state.returning=true;
        }
        return false;
    }

    /** Neutral camps retaliate against valid attackers, with stable threat selection and a hard leash. */
    private static void tickMonster(ServerLevel level, Mob mob, State s, long now) {
        double cooldown=Math.max(1,Math.round(20/growthMultiplier(s.respawnGeneration)));
        double actionRate = KehengTimeFields.managedNpcRate(mob, now);
        if(now>s.lastRecoveryTick){
            s.attackRecovery=Math.min(cooldown,s.attackRecovery+actionRate);
            s.lastRecoveryTick=now;
        }
        mob.setDeltaMovement(0,mob.getDeltaMovement().y,0);
        Vec3 home=s.sky==null ? Vec3.atBottomCenterOf(s.spawnPos) : s.sky.feet();
        if (s.sky!=null && skyPatrol(mob,s,now)) return;
        s.damageTable.entrySet().removeIf(e -> !(level.getEntity(e.getKey()) instanceof LivingEntity target)
                || !NpcCombat.canTarget(target));
        if (s.type.guardian()) {
            if (s.lastDamage >= 0 && now - s.lastDamage >= 160) {
                s.modHealth = s.modMaxHealth;
                s.lastDamage = -1;
                s.returning = true;
                s.damageTable.clear();
                s.target = null;
            }
            if (mob.position().subtract(home).horizontalDistanceSqr() > 25) s.returning = true;
        }
        if(s.returning){
            endCherryStrike(s);
            mob.setTarget(null);
            if (!s.type.guardian()) s.modHealth=Math.min(s.modMaxHealth,s.modHealth+(float)s.regenPerTick);
            NpcNavigation.move(level,mob,s.navigation,home,s.type.moveSpeedFor(GameManager.combatTempo())*growthMultiplier(s.respawnGeneration)/12.0);
            if(mob.position().distanceToSqr(home)<2.25){
                if (s.type.guardian() && s.lastDamage < 0) mob.setPos(home.x,home.y,home.z);
                s.returning=false;s.damageTable.clear();s.target=null;
                if (!s.type.guardian()) s.modHealth=s.modMaxHealth;
            }
            return;
        }
        if (s.cherryStrike != null && tickCherryStrike(level, (CherryRiftMonsterEntity) mob, s, home, now, actionRate)) {
            return;
        }
        if(s.damageTable.isEmpty()){
            mob.setTarget(null);s.target=null;
            if(mob.position().distanceToSqr(home)>4)s.returning=true;
            return;
        }
        LivingEntity target=s.target==null?null:level.getEntity(s.target) instanceof LivingEntity living?living:null;
        if(target==null || now>=s.nextTargetScan){
            s.nextTargetScan=now+5;
            LivingEntity best=null;double score=-1;
            for(var threat:s.damageTable.entrySet()){
                if(!(level.getEntity(threat.getKey()) instanceof LivingEntity candidate))continue;
                if(candidate.position().distanceToSqr(home)>400)continue;
                double value=threat.getValue()+(NpcNavigation.visible(mob,candidate)?5:0);
                if(candidate==target)value*=1.25; // avoids twitching between almost-equal targets
                if(value>score){score=value;best=candidate;}
            }
            target=best;s.target=target==null?null:target.getUUID();
        }
        if(target==null||mob.position().distanceToSqr(home)>400||target.position().distanceToSqr(home)>400
                || s.sky!=null && (Math.abs(target.getY()-home.y)>3 || target.position().distanceToSqr(home)>(s.sky.form()==SkyCamps.Form.DRAKE ? 144 : 36))){
            s.returning=true;s.target=null;s.damageTable.clear();mob.setTarget(null);return;
        }
        mob.setTarget(target);
        boolean crabChasingPlayer = isCrabPlayerPair(s, target);
        Vec3 gap = crabChasingPlayer ? shellGap(mob, target) : Vec3.ZERO;
        if ((!crabChasingPlayer || gap.lengthSqr() <= .55 * .55) && canReachByMelee(mob, s, target)) {
            mob.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,target.getEyePosition());
            if(s.attackRecovery+1E-9>=cooldown){
                s.attackRecovery=0;
                s.lastAttackTick=now;
                if (mob instanceof CherryRiftMonsterEntity cherry) {
                    var timing=s.sky==null?CherryRiftAttackTiming.forType(s.type):s.sky.form().timing();
                    s.cherryStrike = new CherryStrike(target.getUUID(), timing,
                            new ActionTime.Progress(now));
                    cherry.publishAttackProgress(0F);
                } else {
                    mob.swing(net.minecraft.world.InteractionHand.MAIN_HAND, net.minecraft.world.item.component.SwingAnimation.DEFAULT);
                    applyNpcDamage(target, mob, (float) s.rawAttack);
                }
            }
        } else {
            double step = s.type.moveSpeedFor(GameManager.combatTempo()) * growthMultiplier(s.respawnGeneration) / 12.0;
            Vec3 goal = target.position();
            if (s.type.guardian()) {
                Vec3 delta = goal.subtract(home).multiply(1,0,1);
                if (delta.lengthSqr() > 25) goal = home.add(delta.normalize().scale(5));
            }
            if (crabChasingPlayer && gap.lengthSqr() > .55 * .55) {
                double travel = gap.length() - .45;
                Vec3 edge = mob.position().add(gap.normalize().scale(travel));
                goal = new Vec3(edge.x, target.getY(), edge.z);
                step = Math.min(step, travel);
            }
            NpcNavigation.move(level, mob, s.navigation, goal, step);
        }
    }

    private static boolean tickCherryStrike(ServerLevel level, CherryRiftMonsterEntity mob, State state,
            Vec3 home, long now, double rate) {
        CherryStrike strike = state.cherryStrike;
        LivingEntity target = level.getEntity(strike.target()) instanceof LivingEntity living
                && NpcCombat.canTarget(living) ? living : null;
        double previous = strike.progress().completed();
        boolean beforeHit = previous + 1E-9 < strike.timing().hit();
        if (mob.position().distanceToSqr(home) > 400 || (target == null && beforeHit)
                || (target != null && target.position().distanceToSqr(home) > 400)) {
            endCherryStrike(state);
            state.target = null;
            return false;
        }

        mob.setTarget(target);
        // A lethal hit can complete its follow-through even though the target is gone.
        if (target != null) {
            mob.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, target.getEyePosition());
        }
        boolean finished = strike.progress().advance(now, rate, strike.timing().duration());
        double completed = strike.progress().completed();
        mob.publishAttackProgress((float) (completed / strike.timing().duration()));
        if (target != null && beforeHit && completed + 1E-9 >= strike.timing().hit()
                && canReachByMelee(mob, state, target)) {
            applyNpcDamage(target, mob, (float) state.rawAttack);
        }
        if (finished) endCherryStrike(state);
        return !finished;
    }

    private static boolean isCrabPlayerPair(State state, LivingEntity target) {
        return state.type == MonsterType.CHERRY_RIFT_CRAB && target instanceof Player;
    }

    /** Shortest horizontal displacement from the shell box to the player's box. */
    private static Vec3 shellGap(Mob mob, LivingEntity target) {
        var shell = mob.getBoundingBox();
        var body = target.getBoundingBox();
        double x = Math.max(0, body.minX - shell.maxX) - Math.max(0, shell.minX - body.maxX);
        double z = Math.max(0, body.minZ - shell.maxZ) - Math.max(0, shell.minZ - body.maxZ);
        return new Vec3(x, 0, z);
    }

    private static boolean canReachByMelee(Mob mob, State state, LivingEntity target) {
        if (isCrabPlayerPair(state, target)) {
            return crabCanReach(mob, target, state.respawnGeneration);
        }
        double range = state.type.getAttackRange() * growthMultiplier(state.respawnGeneration) + target.getBbWidth() * .25;
        return mob.distanceToSqr(target) <= range * range && NpcNavigation.visible(mob, target);
    }

    public static boolean crabCanReach(Mob mob, LivingEntity target, int generation) {
        // Keep the original range gained by later generations, measured from the calibrated shell edge.
        double reach = .8 + MonsterType.CHERRY_RIFT_CRAB.getAttackRange() * (growthMultiplier(generation) - 1);
        return shellGap(mob, target).lengthSqr() <= reach * reach
                && Math.abs(mob.getY() - target.getY()) <= 1.05
                && NpcNavigation.visible(mob, target) && continuousCrabGround(mob, target);
    }

    /** The wide shell can overhang a bank. Check the ground between the two bodies before striking. */
    private static boolean continuousCrabGround(Mob mob, LivingEntity target) {
        Vec3 from = mob.position(), to = target.position();
        var level = mob.level();
        var lowRay = new net.minecraft.world.level.ClipContext(from.add(0, .65, 0), to.add(0, .65, 0),
                net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, mob);
        if (level.clip(lowRay).getType() != net.minecraft.world.phys.HitResult.Type.MISS) return false;
        int steps = Math.max(1, (int) Math.ceil(from.subtract(to).horizontalDistance() * 2));
        for (int i = 1; i <= steps; i++) {
            Vec3 at = from.lerp(to, (double) i / steps);
            var ground = level.clip(new net.minecraft.world.level.ClipContext(at.add(0, .5, 0), at.add(0, -1.25, 0),
                    net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.ANY, mob));
            if (ground.getType() == net.minecraft.world.phys.HitResult.Type.MISS
                    || !level.getFluidState(ground.getBlockPos()).isEmpty()) return false;
        }
        return true;
    }

    private static void endCherryStrike(State state) {
        if (state.cherryStrike == null) return;
        state.cherryStrike = null;
        ((CherryRiftMonsterEntity) state.entity).publishAttackProgress(-1F);
    }

    /** 野怪伤害使用模组双防/护盾，不受和平难度的原版缩放影响。 */
    private static void applyNpcDamage(LivingEntity target, Mob attacker, float damage) {
        NpcCombat.hit(target, attacker, damage,
                com.myriad.combat.DamageCalc.Kind.PHYSICAL);
    }

    /** 创建隐形倒计时 ArmorStand */
    private static boolean isMatchCrab(PendingRespawn pending) {
        var manager = GameManager.get();
        return pending.isFixedCrab() && manager != null && manager.getPhase() == GameManager.Phase.PLAYING;
    }

    private static void observeCrab(ServerLevel level, PendingRespawn pending, Vec3 position) {
        for (Faction team : Faction.values()) {
            if (!pending.seenBy.contains(team) && VisionSystem.seesObjective(level, team, position)) {
                pending.seenBy.add(team);
            }
        }
    }

    private static ArmorStand createRespawnStand(ServerLevel level, BlockPos pos, PendingRespawn pending) {
        ArmorStand stand = isMatchCrab(pending)
                ? new ArmorStand(EntityTypes.ARMOR_STAND, level) {
                    @Override public boolean broadcastToPlayer(ServerPlayer player) {
                        var manager = GameManager.get();
                        return manager != null && manager.getPhase() == GameManager.Phase.PLAYING
                                && manager.isParticipant(player.getUUID()) && !TrainingMode.isEnabled(player)
                                && pending.seenBy.contains(manager.factionOf(player)) && super.broadcastToPlayer(player);
                    }
                }
                : EntityTypes.ARMOR_STAND.create(level, EntitySpawnReason.MOB_SUMMONED);
        if (stand == null) {
            return null;
        }
        stand.setPos(pos.getX() + 0.5, pos.getY() + 1.5, pos.getZ() + 0.5);
        stand.setNoGravity(true);
        stand.setInvisible(true);
        stand.setPermanentlyInvulnerable(true);
        stand.setCustomNameVisible(true);
        stand.setCustomName(Component.literal("刷新: --s"));
        level.addFreshEntity(ModEntityTracker.markGenerated(stand));
        return stand;
    }

    /** 野怪死亡：清理状态 + 安排重生 + 倒计时显示 */
    public static void onDeath(LivingEntity entity, ServerPlayer killer) {
        State s = STATES.get(entity.getUUID());
        if (s == null || s.sky != null && s.entity != entity) return;
        STATES.remove(entity.getUUID());
        releaseSky(s);
        if (s.sky != null && !entity.isRemoved()) SKY_DEATHS.add(entity);
        endCherryStrike(s);
        // 大型随机首领不在原地点直接复活，由全局 5 分钟轮次重新抽取位置和类型。
        if (!s.randomBoss && s.type.getRespawnSeconds() > 0 && entity.level() instanceof ServerLevel level) {
            int seconds = s.spawnPointId == null ? s.type.getRespawnSeconds() : GameManager.combatTempo().respawnSeconds(s.type);
            long at = level.getGameTime() + seconds * 20L;
            PendingRespawn pending = new PendingRespawn(s.type, at, s.spawnPointId, Set.of());
            if (isMatchCrab(pending)) {
                var manager = GameManager.get();
                manager.recordCrabKill(level.getGameTime());
                if (killer != null && killer.level() == level && manager.isParticipant(killer.getUUID())
                        && !TrainingMode.isEnabled(killer)) {
                    Faction team = manager.factionOf(killer);
                    if (team != null) pending.seenBy.add(team);
                }
                observeCrab(level, pending, entity.getEyePosition());
            }
            RESPAWN.put(s.spawnPos, pending);
            // 立即创建倒计时显示
            ArmorStand stand = createRespawnStand(level, s.spawnPos, pending);
            if (stand != null) {
                stand.setCustomName(Component.literal("刷新: " + seconds + "s"));
                RESPAWN_DISPLAY.put(s.spawnPos, stand);
            }
        }
    }

    /** Detach a deck without resetting unrelated ordinary camps, healing survivors or granting
     * an extra generation. Use the same permanent ground point as normal arena restoration. */
    public static void retireSky(SkyCamps owner) {
        if (owner == null || GameManager.skyCamps() != owner) return;
        clearSkyBodies();
        for (var state : STATES.values()) {
            if (!owner.owns(state.sky) || !(state.entity instanceof CherryRiftMonsterEntity mob)) continue;
            endCherryStrike(state);
            state.target = null;
            state.damageTable.clear();
            state.returning = false;
            state.sky = null;
            mob.setTarget(null);
            mob.skyForm(null);
            mob.setNoGravity(false);
            mob.resetFallDistance();
            mob.setDeltaMovement(Vec3.ZERO);
            mob.setCustomName(Component.translatable(state.type.getNameKey()));
            mob.setPos(Vec3.atBottomCenterOf(state.spawnPos));
        }
    }

    private static void clearSkyBodies() {
        for (var body : SKY_DEATHS) {
            if (!body.isRemoved()) body.discard();
        }
        SKY_DEATHS.clear();
    }

    /** 新一轮模组玩法开启时移除上一轮野怪、刷新倒计时和运行时状态。 */
    public static void clearGenerated(net.minecraft.server.MinecraftServer server) {
        clearSkyBodies();
        for (State state : STATES.values()) if (state.entity != null) state.entity.discard();
        for (ServerLevel level : server.getAllLevels()) {
            for (net.minecraft.world.entity.Entity entity : level.getAllEntities()) {
                if (STATES.containsKey(entity.getUUID())) entity.discard();
            }
        }
        for (ArmorStand stand : RESPAWN_DISPLAY.values()) {
            if (stand.isAlive()) stand.discard();
        }
        STATES.clear();
        RESPAWN.clear();
        RESPAWN_DISPLAY.clear();
        activeMatchStart = Long.MIN_VALUE;
        nextBossSpawnAt = Long.MAX_VALUE;
        SPAWN_GENERATIONS.clear();
        INITIAL_SPAWNED_POINTS.clear();
    }

    private static void clearRuntime(ServerLevel level) {
        availability = Map.of();
        sampledAt = Long.MIN_VALUE;
        clearSkyBodies();
        for (State state : STATES.values()) if (state.entity != null) state.entity.discard();
        for (net.minecraft.world.entity.Entity entity : level.getAllEntities()) {
            if (STATES.containsKey(entity.getUUID())) entity.discard();
        }
        for (ArmorStand stand : RESPAWN_DISPLAY.values()) {
            if (stand.isAlive()) stand.discard();
        }
        STATES.clear();
        RESPAWN.clear();
        RESPAWN_DISPLAY.clear();
    }

    /** 服务端启动时读取世界存档中的野怪刷新点。 */
    public static void initialize(net.minecraft.server.MinecraftServer minecraftServer) {
        server = minecraftServer;
        ArenaConfigFile.readOptional(spawnPointConfigPath(), MonsterManager::decodeSpawns).ifPresent(MonsterManager::activateSpawns);
        activeMatchStart = Long.MIN_VALUE;
    }

    public static void reloadArena(net.minecraft.server.MinecraftServer minecraftServer) {
        resetArenaRuntime(minecraftServer);
        initialize(minecraftServer);
    }

    public static void resetArenaRuntime(net.minecraft.server.MinecraftServer minecraftServer) {
        var arena = MatchArena.arenaLevel(minecraftServer);
        if (arena != null) clearRuntime(arena);
        SPAWN_GENERATIONS.clear();
        INITIAL_SPAWNED_POINTS.clear();
        nextBossSpawnAt = Long.MAX_VALUE;
        activeMatchStart = Long.MIN_VALUE;
    }

    public static void shutdown() {
        server = null;
        SKY_DEATHS.clear();
        STATES.clear();
        RESPAWN.clear();
        RESPAWN_DISPLAY.clear();
        SPAWN_POINTS.clear();
        SPAWN_GENERATIONS.clear();
        INITIAL_SPAWNED_POINTS.clear();
        activeMatchStart = Long.MIN_VALUE;
    }

    public static boolean setSpawnPoint(String id, BlockPos pos, MonsterType type, boolean largeRandom) {
        if (server == null || id == null || !id.matches("[A-Za-z0-9_-]{1,32}") || pos == null) return false;
        if (!largeRandom && (type == null || !type.canUseFixedSpawn())) return false;
        var next = spawnEditBase();
        if (next == null) return false;
        next.put(id, new SpawnPoint(id, pos.immutable(), largeRandom ? null : type));
        return saveSpawnPoints(next);
    }

    public static boolean removeSpawnPoint(String id) {
        if (server == null) return false;
        var next = spawnEditBase();
        if (next == null) return false;
        return next.remove(id) != null && saveSpawnPoints(next);
    }

    private static Map<String, SpawnPoint> spawnEditBase() {
        return ArenaConfigFile.readForEdit(spawnPointConfigPath(), MonsterManager::decodeSpawns,
                () -> new LinkedHashMap<>(SPAWN_POINTS)).orElse(null);
    }

    /** Static marker only. Never exposes a camp's occupant or respawn state. */
    public static Vec3 campMarker(String pointId, Vec3 fallback) {
        var point = SPAWN_POINTS.get(pointId);
        return point == null ? fallback : Vec3.atBottomCenterOf(point.pos());
    }

    public static List<SpawnPointInfo> spawnPointInfos() {
        List<SpawnPointInfo> result = new ArrayList<>();
        for (SpawnPoint point : SPAWN_POINTS.values()) {
            result.add(new SpawnPointInfo(point.id(), point.pos(),
                    point.largeRandom() ? "large_random" : point.type().getId(), point.largeRandom()));
        }
        return List.copyOf(result);
    }

    private static boolean saveSpawnPoints(Map<String, SpawnPoint> next) {
        com.google.gson.JsonArray points = new com.google.gson.JsonArray();
        for (SpawnPoint point : next.values()) {
            com.google.gson.JsonObject value = new com.google.gson.JsonObject();
            value.addProperty("id", point.id());
            value.addProperty("type", point.largeRandom() ? "large_random" : point.type().getId());
            value.addProperty("x", point.pos().getX());
            value.addProperty("y", point.pos().getY());
            value.addProperty("z", point.pos().getZ());
            points.add(value);
        }
        com.google.gson.JsonObject root = new com.google.gson.JsonObject();
        root.add("points", points);
        if (!ArenaConfigFile.save(spawnPointConfigPath(), root)) return false;
        activateSpawns(next);
        return true;
    }

    public static void activateSpawns(Map<String, SpawnPoint> next) {
        SPAWN_POINTS.clear();
        SPAWN_POINTS.putAll(next);
    }

    public static Map<String, SpawnPoint> decodeSpawns(com.google.gson.JsonObject root) {
        var next = new LinkedHashMap<String, SpawnPoint>();
        var points = ArenaConfigFile.array(root, "points");
        for (com.google.gson.JsonElement element : points) {
            com.google.gson.JsonObject value = element.getAsJsonObject();
            String id = value.get("id").getAsString();
            String typeId = value.get("type").getAsString();
            MonsterType type = "large_random".equals(typeId) ? null : MonsterType.byId(typeId);
            if (!id.matches("[A-Za-z0-9_-]{1,32}") || (type == null && !"large_random".equals(typeId))
                    || (type != null && !type.canUseFixedSpawn())) continue;
            BlockPos pos = new BlockPos(value.get("x").getAsInt(), value.get("y").getAsInt(),
                    value.get("z").getAsInt());
            next.put(id, new SpawnPoint(id, pos, type));
        }
        return next;
    }

    private static java.nio.file.Path spawnPointConfigPath() {
        return MatchArena.configPath(server, "myriad_monster_spawns.json");
    }

    /** 击杀奖励：经验/金币（金钱猪为击杀阵营全员金币）/ 掉落 buff */
    public static void onKill(ServerPlayer killer, LivingEntity victim) {
        State s = STATES.get(victim.getUUID());
        if (s == null || killer.level() != victim.level() || !eligibleForReward(killer)) {
            return;
        }
        MonsterType type = s.type;
        PlayerData data = PlayerDataProvider.get(killer);
        if (data == null) {
            return;
        }
        if (s.sky!=null) {
            var camps = GameManager.skyCamps();
            if (s.paid || s.entity != victim || s.modHealth > 0 || camps == null || !camps.owns(s.sky)
                    || !GameManager.get().hasCurrentQueueSeat(killer)) return;
            s.paid = true;
            camps.reward(s.sky, killer);
        }
        String rewardName=s.sky==null ? type.getNameKey() : "realmfall.camp."+s.sky.form().model;
        MatchTempo.Supply supply = GameManager.combatTempo().supply();
        int gold = supply.campGold(type == MonsterType.GOLD_PIG ? MatchBalance.pigGold(MatchBalance.elapsed(killer)) : type.goldFor(GameManager.combatTempo()));
        if(!type.isTeamGold())gold=MatchBalance.farmReward(killer,gold,false);
        gold=GlobalBalance.goldIncome(gold);
        if (type == MonsterType.GOLD_PIG && supply.goldPigTeamGoldCap() != Integer.MAX_VALUE) {
            // Cap the whole five-seat team's actual gold. Disconnected seats do not redistribute their shares.
            gold = Math.min(gold, supply.goldPigTeamGoldCap() / MatchArena.Mode.RIFT.teamSize);
        }
        int xp=MatchBalance.farmReward(killer,supply.campXp(type.xpFor(GameManager.combatTempo())),true);
        int killerPaidGold = gold;
        if (type.isTeamGold()) {
            GameManager manager = GameManager.get();
            Faction killerFaction = manager == null ? null : manager.factionOf(killer);
            long windUntil = victim.level().getGameTime() + 90L * 20L;
            for (ServerPlayer p : killer.level().players()) {
                if (!eligibleForReward(p)) continue;
                if (killerFaction != null && manager.factionOf(p) != killerFaction) continue;
                if (killerFaction == null && p != killer) continue;
                PlayerData pd = PlayerDataProvider.get(p);
                if (pd != null) {
                    int paid = PlayerDataProvider.grantMatchGold(p, pd, gold);
                    if (p == killer) killerPaidGold = paid;
                    if(p != killer) com.myriad.network.payload.RewardFloatPayload.send(p, victim, paid, 0);
                    if (type == MonsterType.GOLD_PIG) {
                        pd.setGoldWindUntil(windUntil);
                    }
                    PlayerDataProvider.syncToClient(p);
                }
            }
            MatchMessages.send(killer, MatchMessages.Tone.OBJECTIVE,
                    Component.translatable("message.myriad.mob_team_gold",
                            Component.translatable(rewardName), killerPaidGold));
            if (type == MonsterType.GOLD_PIG) {
                MatchMessages.send(killer, MatchMessages.Tone.SUCCESS,
                        Component.translatable("message.myriad.buff_gold_wind"));
            }
        } else {
            killerPaidGold = PlayerDataProvider.grantMatchGold(killer, data, gold);
            MatchMessages.send(killer, MatchMessages.Tone.SUCCESS,
                    Component.translatable("message.myriad.mob_kill",
                            Component.translatable(rewardName), xp, killerPaidGold));
        }
        int levelBefore = data.getLevel(), xpBefore = data.getXp();
        com.myriad.player.LevelSystem.addXp(killer, data, xp);
        if (killer instanceof AiHeroPlayer ai) {
            AiMatchTelemetry.recordCampReward(ai, s.spawnPointId, type, killerPaidGold, data, levelBefore, xpBefore);
        }
        com.myriad.network.payload.RewardFloatPayload.send(killer, victim, killerPaidGold, xp);
        com.myriad.game.MatchReport.objective(killer, victim, rewardName, killerPaidGold);
        var event = GameManager.cloudforgeEvents();
        if (event != null) event.onKill(killer, victim, type);
        if (type.getBuff() != null) {
            long now = victim.level().getGameTime();
            if ("spirit".equals(type.getBuff())) {
                data.setSpiritRuneUntil(now + 90L * 20L);
                MatchMessages.send(killer, MatchMessages.Tone.SUCCESS,
                        Component.translatable("message.myriad.buff_spirit"));
            } else if ("spring_mana".equals(type.getBuff())) {
                data.setSpringWellUntil(now + 90L * 20L);
                MatchMessages.send(killer, MatchMessages.Tone.SUCCESS,
                        Component.translatable("message.myriad.buff_spring_mana"));
            } else if ("beast".equals(type.getBuff())) {
                data.setBeastRuneUntil(now + 90L * 20L);
                MatchMessages.send(killer, MatchMessages.Tone.SUCCESS,
                        Component.translatable("message.myriad.buff_beast"));
            } else {
                var battle = GameManager.skyBattle();
                Faction killerTeam = GameManager.get() == null ? null : GameManager.get().factionOf(killer);
                boolean skipDualMajor = type == MonsterType.CHERRY_RIFT_CRAB
                        && GameManager.combatTempo() == MatchTempo.CLOUDFORGE_V1
                        && battle != null && battle.coreClaimedBy(killerTeam);
                if (!skipDualMajor) {
                    if (type == MonsterType.CHERRY_RIFT_CRAB && battle != null
                            && GameManager.get().getMatchElapsedTicks(now) >= com.myriad.game.realm.SkyEncounter.AWAKEN) {
                        battle.recordCrabHandoff(killerTeam);
                    }
                    grantTeamBossBuff(killer, type, now + (event != null && type == MonsterType.CHERRY_RIFT_CRAB ? CloudforgeEvents.SIEGE_TICKS : BOSS_BUFF_TICKS));
                }
            }
        }
        PlayerDataProvider.syncToClient(killer);
    }

    private static boolean eligibleForReward(ServerPlayer player) {
        var match = GameManager.get();
        return !GameManager.restrictsCombat(player) && !TrainingGround.isTraining(player.level())
                && (match == null || match.getPhase() != GameManager.Phase.PLAYING
                || match.isParticipant(player.getUUID()));
    }

    /** 大型野怪奖励只发给击杀者所在阵营；未开对局时仅奖励击杀者。 */
    private static void grantTeamBossBuff(ServerPlayer killer, MonsterType type, long until) {
        String buff = type.getBuff();
        GameManager manager = GameManager.get();
        Faction faction = manager == null ? null : manager.factionOf(killer);
        for (ServerPlayer player : killer.level().players()) {
            if (!eligibleForReward(player)) continue;
            if (faction != null && manager.factionOf(player) != faction) continue;
            if (faction == null && player != killer) continue;
            PlayerData data = PlayerDataProvider.get(player);
            if (data == null) continue;
            switch (buff) {
                case "azure_attack" -> data.setAzureHornUntil(until);
                case "vermilion_spell" -> data.setVermilionFlameUntil(until);
                case "gale_haste" -> data.setGaleRocUntil(until);
                case "obsidian_guard" -> data.setObsidianTortoiseUntil(until);
                case "rift_siege" -> data.setRiftSiegeUntil(until);
                default -> { continue; }
            }
            PlayerDataProvider.syncToClient(player);
            // Notify exactly the recipients of the buff, including human teammates of an AI killer.
            MatchMessages.send(player, MatchMessages.Tone.SUCCESS,
                    Component.translatable(type == MonsterType.CHERRY_RIFT_CRAB
                            ? (GameManager.cloudforgeEvents() != null ? "message.myriad.cloudforge_crab" : "message.myriad.cherry_rift_crab_buff") : "message.myriad.buff_" + buff));
        }
    }
}
