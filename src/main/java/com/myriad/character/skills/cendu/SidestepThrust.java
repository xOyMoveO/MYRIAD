package com.myriad.character.skills.cendu;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.SkillTargets;
import com.myriad.game.lane.DefenseTowerEntity;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Q 技能【逐潮刺】（原错身刺重做）：可充能 2 次，向前冲刺 6 格并在停步后攻击范围内锁定一名敌方英雄造成伤害；学习留距时按距离判定留距增伤。 */
public final class SidestepThrust extends CenduSkill {
    public static final String ID = "cendu_sidestep_thrust";
    public static final String CHARGE_KEY = "skill_charge_" + ID;
    public static final String REMAINING_KEY = CHARGE_KEY + "_remaining";
    public static final String TOTAL_KEY = CHARGE_KEY + "_total";
    public static final int MAX_CHARGES = 2;
    public static final double DASH_RANGE = 6.0, STRIKE_RANGE = TideRange.REACH;
    public static final int DASH_TICKS = 6, CREST_GAIN = 1;
    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.bonusPhysical(95, 20, .45f);

    private static final class ChargeState {
        int charges = MAX_CHARGES;
        long nextChargeAt = 0;
        int totalTicks = 0;
        int syncedCharges = -1;
        int syncedRemaining = -1;
        int syncedTotal = -1;
    }

    private static final Map<UUID, ChargeState> CHARGES = new HashMap<>();

    SidestepThrust(Definition definition) { super(definition); }

    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(DAMAGE); }
    @Override public int getMaxCharges() { return MAX_CHARGES; }
    @Override public boolean canRelease(Cast c) { return super.canRelease(c) && c.data.getBuff("g1_root") <= 0; }
    @Override public boolean cooldownReady(Cast c) {
        return TrainingMode.isNoCooldown(c.player) || charges(c.player) > 0;
    }
    @Override public int cooldownTicks(Cast c) { return 0; }

    private static ChargeState state(ServerPlayer player) {
        return CHARGES.computeIfAbsent(player.getUUID(), ignored -> new ChargeState());
    }

    public static int charges(ServerPlayer player) {
        if (player == null) return 0;
        if (TrainingMode.isNoCooldown(player)) return MAX_CHARGES;
        ChargeState s = state(player);
        advance(player, s, player.level().getGameTime());
        return s.charges;
    }

    public static int remainingTicks(ServerPlayer player) {
        if (player == null || TrainingMode.isNoCooldown(player)) return 0;
        ChargeState s = state(player);
        long now = player.level().getGameTime();
        advance(player, s, now);
        return s.charges < MAX_CHARGES && s.nextChargeAt > now ? (int) (s.nextChargeAt - now) : 0;
    }

    private static int rechargeDuration(ServerPlayer player) {
        var skill = FirstGroupSkills.node(CenduRework.ID, 2);
        if (skill == null) return 180;
        PlayerData data = PlayerDataProvider.get(player);
        int rank = Math.clamp(Math.max(1, data.skillLevel(ID)), 1, skill.maxRank());
        return Math.max(1, AbilityRuntime.effectiveCooldownTicks(player, data, skill.getCooldownTicks(rank)));
    }

    private static boolean advance(ServerPlayer player, ChargeState s, long now) {
        boolean changed = false;
        if (TrainingMode.isNoCooldown(player)) {
            if (s.charges != MAX_CHARGES || s.nextChargeAt != 0 || s.totalTicks != 0) {
                s.charges = MAX_CHARGES;
                s.nextChargeAt = 0;
                s.totalTicks = 0;
                changed = true;
            }
            return changed;
        }
        while (s.charges < MAX_CHARGES && s.nextChargeAt > 0 && now >= s.nextChargeAt) {
            s.charges++;
            changed = true;
            if (s.charges < MAX_CHARGES) {
                int total = rechargeDuration(player);
                s.totalTicks = total;
                s.nextChargeAt += total;
            } else {
                s.nextChargeAt = 0;
                s.totalTicks = 0;
            }
        }
        return changed;
    }

    private static void sync(ServerPlayer player, ChargeState s, long now, boolean force) {
        PlayerData data = PlayerDataProvider.get(player);
        if (data == null) return;
        int remaining = s.charges < MAX_CHARGES && s.nextChargeAt > now ? (int) Math.max(1, s.nextChargeAt - now) : 0;
        int total = s.charges < MAX_CHARGES ? Math.max(remaining, s.totalTicks) : 0;
        data.setBuff(CHARGE_KEY, s.charges);
        data.setBuff(REMAINING_KEY, remaining);
        data.setBuff(TOTAL_KEY, total);
        boolean push = force || s.syncedCharges != s.charges || s.syncedTotal != total
                || (remaining == 0 && s.syncedRemaining != 0)
                || (remaining > 0 && s.syncedRemaining == 0);
        if (push) {
            s.syncedCharges = s.charges;
            s.syncedRemaining = remaining;
            s.syncedTotal = total;
            PlayerDataProvider.syncToClient(player);
        }
    }

    public static void tickCharges(ServerPlayer player) {
        if (!CenduTideCrests.isCendu(player)) return;
        ChargeState s = state(player);
        long now = player.level().getGameTime();
        boolean changed = advance(player, s, now);
        sync(player, s, now, changed || s.syncedCharges < 0);
    }

    public static void refillCharges(ServerPlayer player) {
        if (!CenduTideCrests.isCendu(player)) return;
        ChargeState s = state(player);
        s.charges = MAX_CHARGES;
        s.nextChargeAt = 0;
        s.totalTicks = 0;
        sync(player, s, player.level().getGameTime(), true);
    }

    public static void restoreCharge(ServerPlayer player) {
        if (!CenduTideCrests.isCendu(player)) return;
        ChargeState s = state(player);
        long now = player.level().getGameTime();
        advance(player, s, now);
        if (s.charges >= MAX_CHARGES) return;
        s.charges = Math.min(MAX_CHARGES, s.charges + 1);
        if (s.charges >= MAX_CHARGES) {
            s.nextChargeAt = 0;
            s.totalTicks = 0;
        } else {
            int total = rechargeDuration(player);
            s.totalTicks = total;
            s.nextChargeAt = now + total;
        }
        sync(player, s, now, true);
    }

    public static boolean refundCharge(ServerPlayer player, float fullRatio) {
        if (!CenduTideCrests.isCendu(player) || fullRatio <= 0) return false;
        ChargeState s = state(player);
        long now = player.level().getGameTime();
        advance(player, s, now);
        if (s.charges >= MAX_CHARGES || s.nextChargeAt <= now) return false;
        int total = s.totalTicks > 0 ? s.totalTicks : rechargeDuration(player);
        int reduce = Math.max(1, Math.round(total * fullRatio));
        s.nextChargeAt -= reduce;
        advance(player, s, now);
        sync(player, s, now, true);
        return true;
    }

    public static boolean refundRemainingCharge(ServerPlayer player, float remainingRatio) {
        if (!CenduTideCrests.isCendu(player) || remainingRatio <= 0) return false;
        ChargeState s = state(player);
        long now = player.level().getGameTime();
        advance(player, s, now);
        if (s.charges >= MAX_CHARGES || s.nextChargeAt <= now) return false;
        long remaining = s.nextChargeAt - now;
        long reduce = Math.max(1, Math.round(remaining * remainingRatio));
        s.nextChargeAt = Math.max(now, s.nextChargeAt - reduce);
        advance(player, s, now);
        sync(player, s, now, true);
        return true;
    }

    public static void clear(ServerPlayer player) {
        if (player == null) return;
        CHARGES.remove(player.getUUID());
        PlayerData data = PlayerDataProvider.get(player);
        if (data != null) {
            data.setBuff(CHARGE_KEY, 0);
            data.setBuff(REMAINING_KEY, 0);
            data.setBuff(TOTAL_KEY, 0);
        }
    }

    public static void clearAll() {
        CHARGES.clear();
    }

    private void consumeCharge(Cast c) {
        ChargeState s = state(c.player);
        long now = c.now();
        advance(c.player, s, now);
        if (!TrainingMode.isNoCooldown(c.player)) {
            s.charges = Math.max(0, s.charges - 1);
            if (s.charges < MAX_CHARGES && s.nextChargeAt <= now) {
                int total = Math.max(1, AbilityRuntime.effectiveCooldownTicks(c.player, c.data, getCooldownTicks(c.rank)));
                s.totalTicks = total;
                s.nextChargeAt = now + total;
            }
        }
        sync(c.player, s, now, true);
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        consumeCharge(c);
        Vec3 forward = SpearCombat.aimFlat(c);
        CenduAudio.play(c.player, "silk", .62f, false);
        c.actionGroundDash(forward.scale(DASH_RANGE), DASH_TICKS, false, false,
                ignored -> strikeAfterDash(c));
    }

    private void strikeAfterDash(Cast c) {
        if (!canRelease(c) || c.data.getBuff("g1_stun") > 0) return;
        Vec3 from = c.player.getEyePosition().add(0, -.12, 0);
        Vec3 look = c.player.getLookAngle();
        if (look.lengthSqr() < 1e-8) look = SpearCombat.aimFlat(c);
        else look = look.normalize();

        SpearCombat.Contact bestHero = null;
        double bestHeroScore = Double.NEGATIVE_INFINITY;
        SpearCombat.Contact bestOther = null;
        double bestOtherDist = Double.POSITIVE_INFINITY;

        var candidates = c.player.level().getEntitiesOfClass(LivingEntity.class,
                c.player.getBoundingBox().inflate(STRIKE_RANGE + 1.0),
                target -> SkillTargets.enemy(c.player, target)
                        && !(target instanceof DefenseTowerEntity)
                        && (VisionSystem.tactical(c.player) ? VisionSystem.canLock(c.player, target)
                            : !target.isInvisibleTo(c.player) && VisionSystem.canSee(c.player, target)));
        for (var target : candidates) {
            var box = target.getBoundingBox();
            Vec3 point = new Vec3(
                    Math.clamp(from.x, box.minX, box.maxX),
                    Math.clamp(from.y, box.minY, box.maxY),
                    Math.clamp(from.z, box.minZ, box.maxZ));
            double dist = from.distanceTo(point);
            if (dist > STRIKE_RANGE + 1e-6) continue;
            if (!TideRange.clear(c.player, from, point) || SpearCombat.blocker(c.player, from, point, 0) != null) continue;
            var hit = new SpearCombat.Contact(target, point, dist);
            if (c.hero(target)) {
                Vec3 dir = dist > 1e-6 ? point.subtract(from).scale(1.0 / dist) : look;
                double dot = dir.dot(look);
                // Prioritize heroes in front of crosshair; if all heroes are behind after dashing through, hit the nearest.
                double score = dot > 0 ? 10.0 + dot * 4.0 - dist * 0.25 : -dist;
                if (score > bestHeroScore) {
                    bestHeroScore = score;
                    bestHero = hit;
                }
            } else if (dist < bestOtherDist) {
                bestOtherDist = dist;
                bestOther = hit;
            }
        }

        SpearCombat.Contact chosen = bestHero != null ? bestHero : bestOther;
        if (chosen == null) {
            Vec3 end = SpearCombat.limit(c, from, from.add(look.scale(3.5)), .4, false);
            CenduVfx.thrust(c, from, end);
            SpearCombat.sound(c, SoundEvents.TRIDENT_THROW.value(), .48f, 1.34f);
            return;
        }

        boolean forcedTip = c.hero(chosen.target()) && CenduTideCrests.consumeTipWindow(c.player);
        var zone = TideRange.basic(chosen.distance(), forcedTip);
        if (zone == TideRange.Zone.MISS) zone = TideRange.Zone.TIP;
        boolean hitOk = SpearCombat.hit(c, chosen, DAMAGE, zone);
        AbilityRuntime.attackTrace(c.player, from, chosen.point(), .4);
        CenduVfx.thrust(c, from, chosen.point());
        SpearCombat.sound(c, SoundEvents.TRIDENT_THROW.value(), .48f, 1.34f);
        if (!hitOk || !c.hero(chosen.target())) return;
        if (zone == TideRange.Zone.PERFECT || zone == TideRange.Zone.TIP) {
            CenduTideCrests.onTipHit(c, chosen.target(), true, CREST_GAIN, zone == TideRange.Zone.PERFECT);
        } else if (zone == TideRange.Zone.SHAFT) {
            CenduTideCrests.onShaftHit(c, chosen.target(), true);
        }
    }
}
