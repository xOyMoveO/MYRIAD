package com.myriad.character.skills.yunsheng;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.effect.DeathRecaps;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.combat.SkillTargets;
import com.myriad.game.arena.MatchAssists;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.NetworkSetup;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.Packets;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * 灵契·云笙核心战场引擎：灵契双源（18 格激活 / 超距暂休 / 铃台兜底）、
 * 双铃共振（1.0s 双源命中爆伤 + 0.7s 沉默 + 5s 沉默免疫转减速）、
 * U-B 0.4s 云光同舟牵引与 HUD 状态同步。
 */
public final class CovenantLink {
    public static final double LINK_RANGE = 18.0;
    public static final double BEACON_ECHO_RANGE = 12.0;
    public static final int RESONANCE_WINDOW_TICKS = 20;
    public static final int SILENCE_TICKS = 12;
    public static final int ARTIFICIAL_SILENCE_TICKS = 6;
    public static final float ARTIFICIAL_RESONANCE_RATIO = .35f;
    public static final int SILENCE_IMMUNE_TICKS = 120;
    public static final float IMMUNE_SLOW = 0.30f;
    public static final int IMMUNE_SLOW_TICKS = 20;
    public static final int TEMP_BELL_TICKS = 120;
    public static final double TEMP_BELL_OFFSET = 3.0;
    public static final int PULL_TICKS = 8;
    public static final double PULL_ARRIVAL_DISTANCE = 1.5;

    public static final float RESONANCE_BASE_DAMAGE = 22.0f;
    public static final float RESONANCE_LEVEL_GROWTH = 1.8f;
    public static final float RESONANCE_SPELL_SCALE = 0.15f;

    public static final String BUFF_STATE = "g2_yunsheng_covenant_state";
    public static final String BUFF_TEMP = "g2_yunsheng_temp_bell";
    public static final String BUFF_BEACON = "g2_yunsheng_beacon";
    public static final String BUFF_UB_RECAST = "g2_yunsheng_ub_recast";

    public static final int STATE_NONE = 0;
    public static final int STATE_LINKED = 1;
    public static final int STATE_DORMANT = 2;
    public static final int STATE_BELL_READY = 3;

    /** MIRROR includes a real covenant ally and the third-corner echo it enables. */
    public enum SourceKind { SELF, MIRROR, ARTIFICIAL_MIRROR }

    public enum SecondaryType { ALLY, BEACON, TEMP_BELL }

    public record SecondarySource(SecondaryType type, Vec3 position, ServerPlayer ally) {}

    private static final class HitRecord {
        long lastSelfHit = Long.MIN_VALUE / 4;
        long lastMirrorHit = Long.MIN_VALUE / 4;
        boolean artificialMirror;
        long silenceImmuneUntil = Long.MIN_VALUE / 4;
    }

    private static final class PullTask {
        final UUID allyId;
        final Vec3 origin;
        final Vec3 destination;
        final float shieldAmount;
        final int shieldTicks;
        final AbilitySkill skill;
        int elapsed;

        PullTask(UUID allyId, Vec3 origin, Vec3 destination, float shieldAmount, int shieldTicks, AbilitySkill skill) {
            this.allyId = allyId;
            this.origin = origin;
            this.destination = destination;
            this.shieldAmount = shieldAmount;
            this.shieldTicks = shieldTicks;
            this.skill = skill;
        }
    }

    private static final class State {
        UUID allyId;
        Vec3 beaconPos;
        long beaconUntil;
        Vec3 tempBellPos;
        long tempBellUntil;
        long castingUntil;
        long rescueUntil;
        float rescueShieldAmount;
        int rescueShieldTicks;
        PullTask activePull;
        final Map<UUID, HitRecord> hits = new HashMap<>();
        int syncedState = -1;
        int syncedBeacon = -1;
        int syncedRecast = -1;
    }

    private static final Map<UUID, State> STATES = new HashMap<>();

    private CovenantLink() {}

    private static State state(ServerPlayer owner) {
        return STATES.computeIfAbsent(owner.getUUID(), id -> new State());
    }

    /** 与指定友方英雄缔结或无缝切换灵契（上限 1 名）。 */
    public static boolean bind(ServerPlayer owner, ServerPlayer ally) {
        if (owner == null || ally == null || owner == ally || !ally.isAlive() || ally.isSpectator()
                || ally.level() != owner.level() || !SkillTargets.ally(owner, ally)) {
            return false;
        }
        State s = state(owner);
        s.allyId = ally.getUUID();
        syncHud(owner, s, DuelClock.now(owner));
        return true;
    }

    /** 若当前尚无有效契约队友，则自动绑定该友方英雄（供 E-B / U-B 保护友军时使用）。 */
    public static boolean bindIfAbsent(ServerPlayer owner, ServerPlayer ally) {
        if (linkedAllyAnyRange(owner) != null) return false;
        return bind(owner, ally);
    }

    /** 若当前尚无有效契约队友，则从候选友军中自动绑定距参考点最近的一名非自身友方英雄。 */
    public static boolean bindNearestIfAbsent(ServerPlayer owner, java.util.List<ServerPlayer> allies, Vec3 origin) {
        if (linkedAllyAnyRange(owner) != null) return false;
        return allies.stream()
                .filter(a -> a != owner)
                .min(java.util.Comparator.comparingDouble(a -> a.position().distanceToSqr(origin)))
                .map(a -> bind(owner, a))
                .orElse(false);
    }

    /** 返回当前已绑定且存活同维度的契约队友（不限 18 格，用于判断暂休态）。 */
    public static ServerPlayer linkedAllyAnyRange(ServerPlayer owner) {
        State s = STATES.get(owner.getUUID());
        if (s == null || s.allyId == null) return null;
        ServerPlayer ally = com.myriad.game.ai.AiMatchRuntime.resolveHero(owner.level().getServer(), s.allyId);
        if (ally == null || !ally.isAlive() || ally.isRemoved() || ally.isSpectator()
                || ally.level() != owner.level() || !SkillTargets.ally(owner, ally)) {
            s.allyId = null;
            return null;
        }
        return ally;
    }

    /** 返回 18 格内活跃的契约队友；超距或无效返回 null。 */
    public static ServerPlayer activeAlly(ServerPlayer owner) {
        ServerPlayer ally = linkedAllyAnyRange(owner);
        if (ally == null) return null;
        return ally.distanceToSqr(owner) <= LINK_RANGE * LINK_RANGE ? ally : null;
    }

    /** 注册 E-A 回音界标（8 秒空中铃台）。 */
    public static void placeBeacon(ServerPlayer owner, Vec3 center, int durationTicks) {
        State s = state(owner);
        long now = DuelClock.now(owner);
        s.beaconPos = center;
        s.beaconUntil = now + durationTicks;
        s.syncedBeacon = -1;
        syncHud(owner, s, now);
    }

    /** 返回当前存活的 E-A 回音界标位置，否则 null。 */
    public static Vec3 activeBeacon(ServerPlayer owner) {
        State s = STATES.get(owner.getUUID());
        if (s == null || s.beaconPos == null) return null;
        if (DuelClock.now(owner) >= s.beaconUntil) {
            s.beaconPos = null;
            s.beaconUntil = 0;
            return null;
        }
        return s.beaconPos;
    }

    /** W 单人兜底：若当前无活跃契约队友且场上无 E-A 铃台，在目标侧 3 格生成 6 秒临时回音小铃。 */
    public static Vec3 placeTempBellIfNeeded(ServerPlayer owner, Vec3 targetPos) {
        if (activeAlly(owner) != null || activeBeacon(owner) != null) return null;
        Vec3 origin = owner.position();
        Vec3 delta = targetPos.subtract(origin).multiply(1, 0, 1);
        Vec3 pos;
        if (delta.lengthSqr() < 0.04) {
            pos = origin.add(owner.getLookAngle().multiply(1, 0, 1).normalize().scale(TEMP_BELL_OFFSET));
        } else {
            double dist = Math.min(TEMP_BELL_OFFSET, delta.length() * 0.6);
            pos = origin.add(delta.normalize().scale(dist));
        }
        State s = state(owner);
        long now = DuelClock.now(owner);
        s.tempBellPos = pos;
        s.tempBellUntil = now + TEMP_BELL_TICKS;
        PlayerDataProvider.get(owner).setBuff(BUFF_TEMP, TEMP_BELL_TICKS);
        s.syncedState = -1;
        syncHud(owner, s, now);
        return pos;
    }

    /** 返回当前存活的 W 临时回音小铃位置，否则 null。 */
    public static Vec3 activeTempBell(ServerPlayer owner) {
        State s = STATES.get(owner.getUUID());
        if (s == null || s.tempBellPos == null) return null;
        if (DuelClock.now(owner) >= s.tempBellUntil) {
            s.tempBellPos = null;
            s.tempBellUntil = 0;
            return null;
        }
        return s.tempBellPos;
    }

    /** 解析第二施法源：优先 18 格内活跃契约队友，其次 E-A 铃台，最后 W 临时小铃。 */
    public static SecondarySource secondarySource(ServerPlayer owner) {
        ServerPlayer ally = activeAlly(owner);
        if (ally != null) {
            return new SecondarySource(SecondaryType.ALLY, ally.position(), ally);
        }
        Vec3 beacon = activeBeacon(owner);
        if (beacon != null) {
            return new SecondarySource(SecondaryType.BEACON, beacon, null);
        }
        Vec3 tempBell = activeTempBell(owner);
        if (tempBell != null) {
            return new SecondarySource(SecondaryType.TEMP_BELL, tempBell, null);
        }
        return null;
    }

    /** 若已有活跃契约队友在场且 E-A 铃台距目标 <= 12 格，返回该铃台位置作为第三角回响余波源。 */
    public static Vec3 thirdCornerBeacon(ServerPlayer owner, Vec3 targetPos) {
        if (activeAlly(owner) == null) return null;
        Vec3 beacon = activeBeacon(owner);
        if (beacon == null) return null;
        return beacon.distanceToSqr(targetPos) <= BEACON_ECHO_RANGE * BEACON_ECHO_RANGE ? beacon : null;
    }

    /** 返回当前灵契 HUD 状态码（STATE_NONE / STATE_LINKED / STATE_DORMANT / STATE_BELL_READY）。 */
    public static int hudState(ServerPlayer owner) {
        ServerPlayer ally = linkedAllyAnyRange(owner);
        if (ally != null) {
            return ally.distanceToSqr(owner) <= LINK_RANGE * LINK_RANGE ? STATE_LINKED : STATE_DORMANT;
        }
        if (activeBeacon(owner) != null || activeTempBell(owner) != null) {
            return STATE_BELL_READY;
        }
        return STATE_NONE;
    }

    /** 记录本体或镜像源命中，若 1.0 秒（20 刻）内两源均命中同一目标，立即触发「双铃共振」。 */
    public static boolean recordHit(Cast cast, LivingEntity enemy, SourceKind source) {
        if (enemy == null || !enemy.isAlive() || !SkillTargets.enemy(cast.player, enemy)) return false;
        State s = state(cast.player);
        long now = cast.now();
        HitRecord rec = s.hits.computeIfAbsent(enemy.getUUID(), id -> new HitRecord());
        if (source == SourceKind.SELF) {
            rec.lastSelfHit = now;
        } else {
            rec.lastMirrorHit = now;
            rec.artificialMirror = source == SourceKind.ARTIFICIAL_MIRROR;
        }
        if (Math.abs(rec.lastSelfHit - rec.lastMirrorHit) <= RESONANCE_WINDOW_TICKS
                && now - Math.min(rec.lastSelfHit, rec.lastMirrorHit) <= RESONANCE_WINDOW_TICKS) {
            rec.lastSelfHit = Long.MIN_VALUE / 4;
            rec.lastMirrorHit = Long.MIN_VALUE / 4;
            triggerDualResonance(cast, enemy, rec.artificialMirror);
            return true;
        }
        return false;
    }

    /** 统一结算「双铃共振」：真实契友完整爆伤与 0.7s 沉默；人工镜像半伤与 0.4s 沉默（5s 沉默免疫窗内转 1.0s 30% 减速）+ 被动回调。 */
    public static void triggerDualResonance(Cast cast, LivingEntity enemy, boolean artificialMirror) {
        if (enemy == null || !enemy.isAlive() || !SkillTargets.enemy(cast.player, enemy)) return;
        State s = state(cast.player);
        long now = cast.now();
        HitRecord rec = s.hits.computeIfAbsent(enemy.getUUID(), id -> new HitRecord());

        int level = Math.max(1, cast.data.getLevel());
        float damage = RESONANCE_BASE_DAMAGE + RESONANCE_LEVEL_GROWTH * (level - 1)
                + RESONANCE_SPELL_SCALE * cast.totalSpellPower;
        cast.damage(enemy, damage * (artificialMirror ? ARTIFICIAL_RESONANCE_RATIO : 1f), DamageCalc.Kind.MAGIC, false);

        boolean silence = now >= rec.silenceImmuneUntil;
        if (silence) {
            int silenceTicks = artificialMirror ? ARTIFICIAL_SILENCE_TICKS : SILENCE_TICKS;
            SilenceSystem.apply(enemy, silenceTicks);
            if (enemy instanceof ServerPlayer silenced) {
                DeathRecaps.control(cast.player, silenced, cast.skill.getId(), 6, now, silenceTicks);
            }
            MatchAssists.controlled(cast.player, enemy);
            rec.silenceImmuneUntil = now + SILENCE_IMMUNE_TICKS;
        } else {
            cast.slow(enemy, IMMUNE_SLOW, IMMUNE_SLOW_TICKS);
        }

        AbilityVisuals.following(cast, AbilityVfxGeometry.BURST, enemy, 1.35,
                silence ? SpiritCues.SILENCE : SpiritCues.SLOW, 12);
        SpiritCues.tone(cast, enemy.getBoundingBox().getCenter(), enemy,
                silence ? SoundEvents.AMETHYST_BLOCK_CHIME : SoundEvents.AMETHYST_CLUSTER_HIT,
                .9f, silence ? 1.35f : .68f);
        com.myriad.network.payload.WeaponPosePayload.play(cast.player,
                com.myriad.network.payload.WeaponPosePayload.Move.MARK_TICK, 5);

        dispatchPassiveResonance(cast.player, enemy, artificialMirror);
    }

    private static void dispatchPassiveResonance(ServerPlayer owner, LivingEntity enemy, boolean artificialMirror) {
        PlayerData data = PlayerDataProvider.get(owner);
        AbilitySkill passive = FirstGroupSkills.selected(data.getCharacterId(), 0, data.getSkillLevels());
        if (passive == null || data.skillLevel(passive.getId()) <= 0) return;
        Cast passiveCast = AbilityRuntime.context(owner, passive);
        if (passive instanceof SpiritEchoSkill echo) {
            echo.onDualResonance(passiveCast, enemy);
        } else if (passive instanceof SpiritChimeSkill chime) {
            chime.onDualResonance(passiveCast, enemy, artificialMirror);
        }
    }

    /** 开启 U-B 二段「同舟牵引」4 秒窗口。 */
    public static void openRescueWindow(ServerPlayer owner, int windowTicks, float shieldAmount, int shieldTicks) {
        State s = state(owner);
        long now = DuelClock.now(owner);
        s.rescueUntil = now + windowTicks;
        s.rescueShieldAmount = shieldAmount;
        s.rescueShieldTicks = shieldTicks;
        PlayerDataProvider.get(owner).setBuff(BUFF_UB_RECAST, windowTicks);
        syncHud(owner, s, now);
    }

    public static boolean canRecastRescue(ServerPlayer owner) {
        State s = STATES.get(owner.getUUID());
        return s != null && s.rescueUntil > DuelClock.now(owner) && s.activePull == null;
    }

    /** 执行 U-B 二段：优先 0.4s 云光牵引 18 格内契约队友至身旁 1.5 格；否则返回 false 走单人 6 格撤步兜底。 */
    public static boolean tryStartAllyRescue(Cast cast) {
        State s = state(cast.player);
        s.rescueUntil = 0;
        cast.data.setBuff(BUFF_UB_RECAST, 0);

        ServerPlayer ally = activeAlly(cast.player);
        if (ally == null) return false;

        Vec3 dest = findSafeArrivalNear(cast.player, ally);
        if (dest == null) return false;

        s.activePull = new PullTask(ally.getUUID(), ally.position(), dest,
                s.rescueShieldAmount, s.rescueShieldTicks, cast.skill);
        var pullCue = new AbilityVfxPayload(cast.player.getId(), -1, 9, cast.skill.index(), AbilityVfxGeometry.BEAM,
                ally.position().add(0, .9, 0), dest.add(0, .9, 0), .14f, 1, PULL_TICKS, cast.wallTime(), false);
        AbilityVisuals.broadcast(cast.player, pullCue, viewer -> sees(viewer, ally) && SpiritCues.clear(viewer, pullCue.to()));
        cast.player.level().playSound(null, cast.player.getX(), cast.player.getY(), cast.player.getZ(),
                SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 0.85F, 1.4F);
        syncHud(cast.player, s, cast.now());
        return true;
    }

    /** 消耗 U-B 二段窗口（单人撤步分支）。 */
    public static float consumeRescueWindow(ServerPlayer owner) {
        State s = STATES.get(owner.getUUID());
        if (s != null) {
            s.rescueUntil = 0;
            syncHud(owner, s, DuelClock.now(owner));
        }
        PlayerDataProvider.get(owner).setBuff(BUFF_UB_RECAST, 0);
        return s != null ? s.rescueShieldAmount : 0f;
    }

    /** 在云笙身旁 1.5 格处寻找契约队友可站立的安全落点。 */
    private static Vec3 findSafeArrivalNear(ServerPlayer owner, ServerPlayer ally) {
        Vec3 ownerPos = owner.position();
        Vec3 toAlly = ally.position().subtract(ownerPos).multiply(1, 0, 1);
        Vec3 dir = toAlly.lengthSqr() > 0.01 ? toAlly.normalize() : owner.getLookAngle().multiply(1, 0, 1).normalize();
        if (dir.lengthSqr() < 0.01) dir = new Vec3(0, 0, 1);

        Vec3 primary = ownerPos.add(dir.scale(PULL_ARRIVAL_DISTANCE));
        if (AbilityTargeting.canStand(ally, primary)) return primary;

        for (int i = 0; i < 8; i++) {
            double angle = i * Math.PI / 4.0;
            Vec3 candidate = ownerPos.add(Math.cos(angle) * PULL_ARRIVAL_DISTANCE, 0, Math.sin(angle) * PULL_ARRIVAL_DISTANCE);
            if (AbilityTargeting.canStand(ally, candidate)) return candidate;
        }
        return AbilityTargeting.canStand(ally, ownerPos) ? ownerPos : null;
    }

    /** 净化目标当前减速效果（保留其他控制与增益）。 */
    public static void cleanseSlow(LivingEntity target) {
        target.removeEffect(MobEffects.SLOWNESS);
        var speed = target.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            for (AttributeModifier mod : new ArrayList<>(speed.getModifiers())) {
                if (mod.amount() < 0 && (mod.id().getPath().startsWith("ability_slow_")
                        || mod.id().getPath().equals("effect.slowness"))) {
                    speed.removeModifier(mod.id());
                }
            }
        }
    }

    /** 净化目标当前减速与禁锢效果。 */
    public static void cleanseSlowAndRoot(LivingEntity target) {
        cleanseSlow(target);
        if (target instanceof ServerPlayer player) {
            PlayerDataProvider.get(player).setBuff("g1_root", 0);
            PlayerDataProvider.syncToClient(player);
        }
    }

    /** 每 tick 驱动：更新契约连线、铃台光环、U-B 云光牵引位移与 HUD 状态同步。 */
    public static void tick(ServerPlayer player) {
        PlayerData data = PlayerDataProvider.get(player);
        if (!"yunsheng".equals(data.getCharacterId())) {
            if (STATES.containsKey(player.getUUID())) clear(player);
            return;
        }
        State s = STATES.get(player.getUUID());
        long now = DuelClock.now(player);
        if (s == null) {
            if (data.getBuff(BUFF_TEMP) != 0 || data.getBuff(BUFF_STATE) != 0 || data.getBuff(BUFF_BEACON) != 0 || data.getBuff(BUFF_UB_RECAST) != 0) {
                data.setBuff(BUFF_STATE, 0);
                data.setBuff(BUFF_BEACON, 0);
                data.setBuff(BUFF_TEMP, 0);
                data.setBuff(BUFF_UB_RECAST, 0);
            }
            return;
        }

        if (s.beaconPos != null && now >= s.beaconUntil) {
            s.beaconPos = null;
            s.beaconUntil = 0;
        }
        if (s.tempBellPos != null && now >= s.tempBellUntil) {
            s.tempBellPos = null;
            s.tempBellUntil = 0;
        }
        if (s.rescueUntil > 0 && now >= s.rescueUntil) {
            s.rescueUntil = 0;
            data.setBuff(BUFF_UB_RECAST, 0);
        }

        if (now % 40 == 0 && !s.hits.isEmpty()) {
            Iterator<Map.Entry<UUID, HitRecord>> it = s.hits.entrySet().iterator();
            while (it.hasNext()) {
                HitRecord rec = it.next().getValue();
                if (now - rec.lastSelfHit > RESONANCE_WINDOW_TICKS * 2
                        && now - rec.lastMirrorHit > RESONANCE_WINDOW_TICKS * 2
                        && now >= rec.silenceImmuneUntil) {
                    it.remove();
                }
            }
        }

        tickPull(player, s);
        tickVisuals(player, s, now);
        syncHud(player, s, now);
    }

    private static void tickPull(ServerPlayer owner, State s) {
        PullTask pull = s.activePull;
        if (pull == null) return;
        ServerPlayer ally = com.myriad.game.ai.AiMatchRuntime.resolveHero(owner.level().getServer(), pull.allyId);
        if (ally == null || !ally.isAlive() || ally.isRemoved() || ally.level() != owner.level()) {
            s.activePull = null;
            return;
        }
        cleanseSlow(ally);
        pull.elapsed++;
        double progress = Math.min(1.0, pull.elapsed / (double) PULL_TICKS);
        Vec3 from = ally.position();
        Vec3 targetPos = pull.origin.lerp(pull.destination, progress)
                .add(0, Math.sin(Math.PI * progress) * 0.45, 0);

        ServerLevel level = owner.level();
        if (level.hasChunkAt(BlockPos.containing(targetPos))
                && level.getWorldBorder().isWithinBounds(BlockPos.containing(targetPos))) {
            ally.setPos(targetPos.x, targetPos.y, targetPos.z);
            ally.resetFallDistance();
            ally.setDeltaMovement(Vec3.ZERO);
            if (ally.connection != null) ally.connection.resetPosition();
            if (com.myriad.game.ai.AiMatchRuntime.isAuthoritativeInstance(level.getServer(), ally)
                    && level.players().contains(ally)) {
                level.getChunkSource().move(ally);
            }
            Cast visualCast = AbilityRuntime.context(owner, pull.skill);
            AbilityVisuals.motionTrail(visualCast, from, targetPos);
        }

        if (pull.elapsed >= PULL_TICKS) {
            s.activePull = null;
            if (AbilityTargeting.canStand(ally, pull.destination)) {
                ally.setPos(pull.destination.x, pull.destination.y, pull.destination.z);
                if (ally.connection != null) {
                    ally.connection.teleport(pull.destination.x, pull.destination.y, pull.destination.z,
                            ally.getYRot(), ally.getXRot());
                }
            }
            ally.setDeltaMovement(Vec3.ZERO);
            ally.resetFallDistance();
            Packets.sendToPlayer(ally, new NetworkSetup.DashPayload(0, 0, 0, -1));
            cleanseSlowAndRoot(owner);
            cleanseSlowAndRoot(ally);
            Cast shieldCast = AbilityRuntime.context(owner, pull.skill);
            shieldCast.shield(owner, pull.shieldAmount * CovenantShelterSkill.SELF_SHIELD_RATIO, pull.shieldTicks);
            shieldCast.shield(ally, pull.shieldAmount, pull.shieldTicks);
            AbilityVisuals.following(shieldCast, AbilityVfxGeometry.SEAL, owner, .74, SpiritCues.CLEANSE, 12);
            AbilityVisuals.following(shieldCast, AbilityVfxGeometry.SEAL, ally, .74, SpiritCues.CLEANSE, 12);
            AbilityVisuals.burst(shieldCast, ally.position(), 2.0);
        }
    }

    static void casting(Cast c) {
        state(c.player).castingUntil = c.now() + 24;
    }

    private static boolean sees(ServerPlayer viewer, ServerPlayer end) {
        return viewer == end || VisionSystem.canSee(viewer, end) && viewer.hasLineOfSight(end);
    }

    private static void clasp(ServerPlayer owner, ServerPlayer end, int signal, long now) {
        var packet = new AbilityVfxPayload(owner.getId(), end.getId(), 9, 2, AbilityVfxGeometry.SEAL,
                end.position(), end.position().add(0, 0, 1), .48f, signal, 4, owner.level().getGameTime(), false);
        AbilityVisuals.broadcast(owner, packet, viewer -> sees(viewer, end));
    }

    private static void tickVisuals(ServerPlayer owner, State s, long now) {
        AbilitySkill q = FirstGroupSkills.node("yunsheng", 2);
        if (q == null) return;
        if (now % 4 == 0) {
            ServerPlayer ally = linkedAllyAnyRange(owner);
            if (ally != null) {
                boolean active = ally.distanceToSqr(owner) <= LINK_RANGE * LINK_RANGE;
                // Each partner gets only their own clasp through cover. Never send a hidden endpoint.
                int clasp = active ? SpiritVfxGeometry.LINKED : SpiritVfxGeometry.DORMANT;
                clasp(owner, owner, clasp, now);
                clasp(owner, ally, clasp, now);
                if (active && owner.hasLineOfSight(ally)) {
                    var line = new AbilityVfxPayload(owner.getId(), -1, 9, q.index(), AbilityVfxGeometry.BEAM,
                            owner.position().add(0, .85, 0), ally.position().add(0, .85, 0),
                            .04f, now < s.castingUntil ? 2 : 0, 4, owner.level().getGameTime(), false);
                    AbilityVisuals.broadcast(owner, line, viewer -> sees(viewer, owner) && sees(viewer, ally));
                }
            }
        }
        if (now % 10 == 0 && s.tempBellPos != null && now < s.tempBellUntil) {
            Cast c = AbilityRuntime.context(owner, q);
            AbilityVisuals.emit(c, AbilityVfxGeometry.SEAL, s.tempBellPos.add(0, 0.06, 0),
                    s.tempBellPos.add(c.forward(1)).add(0, 0.06, 0), 1.35, SpiritCues.BELL, (int) Math.min(10, s.tempBellUntil - now), false);
        }
    }

    private static void syncHud(ServerPlayer owner, State s, long now) {
        PlayerData data = PlayerDataProvider.get(owner);
        int stateCode = hudState(owner);
        int beaconTicks = s.beaconPos != null && s.beaconUntil > now ? (int) Math.min(Integer.MAX_VALUE, s.beaconUntil - now) : 0;
        int recastTicks = s.rescueUntil > now ? (int) Math.min(Integer.MAX_VALUE, s.rescueUntil - now) : 0;
        boolean changed = false;
        if (s.syncedState != stateCode || data.getDirectBuff(BUFF_STATE) != stateCode) {
            data.setBuff(BUFF_STATE, stateCode);
            s.syncedState = stateCode;
            changed = true;
        }
        if (s.syncedBeacon != beaconTicks && (beaconTicks == 0 || s.syncedBeacon <= 0 || Math.abs(s.syncedBeacon - beaconTicks) >= 10)) {
            data.setBuff(BUFF_BEACON, beaconTicks);
            s.syncedBeacon = beaconTicks;
            changed = true;
        }
        if (s.syncedRecast != recastTicks && (recastTicks == 0 || s.syncedRecast <= 0)) {
            data.setBuff(BUFF_UB_RECAST, recastTicks);
            s.syncedRecast = recastTicks;
            changed = true;
        }
        if (changed) {
            PlayerDataProvider.syncToClient(owner);
        }
    }

    public static void clear(ServerPlayer player) {
        State removed = STATES.remove(player.getUUID());
        if (removed != null && removed.activePull != null) {
            ServerPlayer ally = com.myriad.game.ai.AiMatchRuntime.resolveHero(player.level().getServer(), removed.activePull.allyId);
            if (ally != null) {
                ally.setDeltaMovement(Vec3.ZERO);
                Packets.sendToPlayer(ally, new NetworkSetup.DashPayload(0, 0, 0, -1));
            }
        }
        // 若该玩家是其他云笙的契约队友，解除对应绑定与正在进行的牵引
        for (State other : STATES.values()) {
            if (player.getUUID().equals(other.allyId)) {
                other.allyId = null;
            }
            if (other.activePull != null && player.getUUID().equals(other.activePull.allyId)) {
                other.activePull = null;
            }
        }
        SpiritEchoSkill.clearChaseModifier(player);
        PlayerData data = PlayerDataProvider.get(player);
        data.setBuff(BUFF_STATE, 0);
        data.setBuff(BUFF_BEACON, 0);
        data.setBuff(BUFF_TEMP, 0);
        data.setBuff(BUFF_UB_RECAST, 0);
    }

    public static void clearAll() {
        STATES.clear();
    }
}
