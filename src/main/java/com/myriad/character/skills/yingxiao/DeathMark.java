package com.myriad.character.skills.yingxiao;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.DamageCalc;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.Packets;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModSounds.Night;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static com.myriad.character.ability.AbilityVfxGeometry.BURST;
import static com.myriad.character.ability.AbilityVfxGeometry.SEAL;

/**
 * R-A「绝影追击」死影印记引擎：
 * - 3 秒（60 真实刻）持续标记目标，蓄积夜影本体与影分身对其造成的直接物理伤害（28%/34%/40%）
 * - 印记期间触发过 ≥1 次背击则蓄伤系数额外 +15%
 * - 到期瞬间爆裂结算额外物理伤害（带清晰倒计时音效与视觉标记），并在死亡/换角/清理时安全撤除。
 */
public final class DeathMark {
    public static final int DURATION_TICKS = 60;
    public static final float BASE_STORE_RATIO = 0.28f;
    public static final float RANK_STORE_STEP = 0.06f;
    public static final float BACKSTAB_BONUS_RATIO = 0.15f;

    public static final String BUFF_TTL = "g1_yingxiao_mark_ttl";
    public static final String BUFF_STORED = "g1_yingxiao_mark_stored";
    public static final String BUFF_BACKSTAB = "g1_yingxiao_mark_backstab";

    private static final class Mark {
        final UUID ownerId;
        final UUID targetId;
        final ServerLevel level;
        final int rank;
        final long startedAt;
        final long expiresAt;
        float storedPreMitigation;
        boolean backstabbed;
        int lastCountdownBeep = -1;
        int syncedStored = -1;
        int syncedBackstab = -1;
        int syncedTtl = -1;

        Mark(UUID ownerId, UUID targetId, ServerLevel level, int rank, long startedAt) {
            this.ownerId = ownerId;
            this.targetId = targetId;
            this.level = level;
            this.rank = Math.clamp(rank, 1, 3);
            this.startedAt = startedAt;
            this.expiresAt = startedAt + DURATION_TICKS;
        }

        float storeRatio() {
            return BASE_STORE_RATIO + RANK_STORE_STEP * (rank - 1) + (backstabbed ? BACKSTAB_BONUS_RATIO : 0.0f);
        }

        float pendingDamage() {
            return storedPreMitigation * storeRatio();
        }
    }

    private static final Map<UUID, Mark> MARKS = new HashMap<>();

    private DeathMark() {}

    public static float storeRatio(int rank, boolean backstabbed) {
        int clamped = Math.clamp(rank, 1, 3);
        return BASE_STORE_RATIO + RANK_STORE_STEP * (clamped - 1) + (backstabbed ? BACKSTAB_BONUS_RATIO : 0.0f);
    }

    public static void apply(ServerPlayer owner, LivingEntity target, int rank) {
        if (owner == null || target == null || !target.isAlive() || owner.level() != target.level()) return;
        if (!AbilityRuntime.valid(owner) || !"yingxiao".equals(PlayerDataProvider.get(owner).getCharacterId())) return;
        ServerLevel level = owner.level();
        long now = DuelClock.now(owner);
        Mark mark = new Mark(owner.getUUID(), target.getUUID(), level, rank, now);
        MARKS.put(owner.getUUID(), mark);
        syncHud(owner, PlayerDataProvider.get(owner), mark, now);
        Cast uaCast = uaCast(owner);
        if (uaCast != null) pulse(uaCast, target, mark, now);
    }

    public static boolean isActive(ServerPlayer owner, LivingEntity target) {
        if (owner == null || target == null) return false;
        Mark mark = MARKS.get(owner.getUUID());
        return mark != null && mark.targetId.equals(target.getUUID())
                && mark.level == owner.level() && target.isAlive()
                && DuelClock.now(owner) < mark.expiresAt;
    }

    public static void recordDirectPhysicalHit(ServerPlayer owner, LivingEntity target, float actualDamage, boolean backstab) {
        if (owner == null || target == null || actualDamage <= 0) return;
        Mark mark = MARKS.get(owner.getUUID());
        if (mark == null || !mark.targetId.equals(target.getUUID()) || mark.level != owner.level()) return;
        long now = DuelClock.now(owner);
        if (now >= mark.expiresAt) return;

        float mitigation = Math.max(0.05f, DamageCalc.applyMitigation(owner, target, 1.0f, DamageCalc.Kind.PHYSICAL));
        mark.storedPreMitigation += actualDamage / mitigation;
        if (backstab) mark.backstabbed = true;
        syncHud(owner, PlayerDataProvider.get(owner), mark, now);
    }

    public static void tick(ServerPlayer owner) {
        if (owner == null) return;
        Mark mark = MARKS.get(owner.getUUID());
        if (mark == null) return;
        PlayerData data = PlayerDataProvider.get(owner);
        if (!"yingxiao".equals(data.getCharacterId()) || !AbilityRuntime.valid(owner) || mark.level != owner.level()) {
            clear(owner);
            return;
        }
        var entity = mark.level.getEntity(mark.targetId);
        if (!(entity instanceof LivingEntity target) || !target.isAlive() || target.isRemoved()) {
            clear(owner);
            return;
        }
        long now = DuelClock.now(owner);
        if (now >= mark.expiresAt) {
            MARKS.remove(owner.getUUID());
            clearHud(owner, data);
            detonate(owner, target, mark);
            return;
        }
        syncHud(owner, data, mark, now);
        long elapsed = now - mark.startedAt;
        Cast uaCast = uaCast(owner);
        if (uaCast != null) {
            if (elapsed > 0 && elapsed % 5 == 0) {
                pulse(uaCast, target, mark, now);
            }
            int beep = (int) (elapsed / 20);
            if (beep >= 1 && beep <= 2 && beep != mark.lastCountdownBeep) {
                mark.lastCountdownBeep = beep;
                NightAudio.impact(uaCast, target, Night.HIT);
            }
        }
    }

    private static void pulse(Cast c, LivingEntity target, Mark mark, long now) {
        int remaining = (int) (mark.expiresAt - now);
        float signal = NightVfxGeometry.markSignal(remaining, mark.pendingDamage());
        var feet = target.position();
        int life = Math.min(5, remaining);
        var packet = new AbilityVfxPayload(c.player.getId(), target.getId(), 0, 6, SEAL,
                feet, feet.add(0, 0, 1), .78f, signal, life, c.wallTime(), false);
        AbilityVisuals.broadcast(c.player, packet, viewer -> viewer != target
                && VisionSystem.canSee(viewer, target) && viewer.hasLineOfSight(target));
        if (target instanceof ServerPlayer victim) {
            // Remain readable after a return or concealment without sending the attacker's position or heading.
            Packets.sendToPlayer(victim, new AbilityVfxPayload(victim.getId(), victim.getId(), 0, 6, SEAL,
                    feet, feet.add(0, 0, 1), .78f, signal, life, c.wallTime(), true));
        }
    }

    private static void detonate(ServerPlayer owner, LivingEntity target, Mark mark) {
        float damage = mark.pendingDamage();
        Cast uaCast = uaCast(owner);
        if (uaCast == null) return;
        if (damage <= 0.0f) {
            AbilityVisuals.following(uaCast, BURST, target, .3, 1, 6);
            return;
        }
        if (uaCast.damage(target, damage, DamageCalc.Kind.PHYSICAL, false)) {
            NightAudio.impact(uaCast, target, Night.CONTACT);
        }
        var center = target.getBoundingBox().getCenter();
        AbilityVisuals.emit(uaCast, BURST, center, center.add(0, 1, 0), 0.95, 0, 10, false);
        NightVisuals.executionHit(uaCast, target);
    }

    public static void clear(ServerPlayer owner) {
        if (owner == null) return;
        Mark removed = MARKS.remove(owner.getUUID());
        PlayerData data = PlayerDataProvider.get(owner);
        if (removed != null || (data != null && (data.getBuff(BUFF_TTL) > 0
                || data.getBuff(BUFF_STORED) > 0 || data.getBuff(BUFF_BACKSTAB) > 0))) {
            clearHud(owner, data);
        }
    }

    public static void clearAll() {
        MARKS.clear();
    }

    private static void clearHud(ServerPlayer owner, PlayerData data) {
        if (data == null) return;
        boolean changed = data.getBuff(BUFF_TTL) > 0 || data.getBuff(BUFF_STORED) > 0 || data.getBuff(BUFF_BACKSTAB) > 0;
        data.setBuff(BUFF_TTL, 0);
        data.setBuff(BUFF_STORED, 0);
        data.setBuff(BUFF_BACKSTAB, 0);
        if (changed) PlayerDataProvider.syncToClient(owner);
    }

    private static void syncHud(ServerPlayer owner, PlayerData data, Mark mark, long now) {
        int ttl = (int) Math.max(0L, mark.expiresAt - now);
        int stored = Math.max(0, Math.round(mark.pendingDamage()));
        int backstab = mark.backstabbed ? 1 : 0;
        boolean changed = false;
        if (mark.syncedTtl != ttl) {
            mark.syncedTtl = ttl;
            data.setBuff(BUFF_TTL, ttl);
            changed = true;
        }
        if (mark.syncedStored != stored) {
            mark.syncedStored = stored;
            data.setBuff(BUFF_STORED, stored);
            changed = true;
        }
        if (mark.syncedBackstab != backstab) {
            mark.syncedBackstab = backstab;
            data.setBuff(BUFF_BACKSTAB, backstab);
            changed = true;
        }
        if (changed) PlayerDataProvider.syncToClient(owner);
    }

    private static Cast uaCast(ServerPlayer owner) {
        AbilitySkill skill = FirstGroupSkills.node("yingxiao", 6);
        return skill == null ? null : AbilityRuntime.context(owner, skill);
    }
}
