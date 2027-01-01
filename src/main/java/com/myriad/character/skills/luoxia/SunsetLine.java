package com.myriad.character.skills.luoxia;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.DamageCalc;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

public final class SunsetLine extends LuoxiaSkill {
    private static final float MARK_EXECUTE_MULTIPLIER = 1.20f;
    private static final AbilityDamageFormula FIRST = AbilityDamageFormula.bonusPhysical(175, 53.125f, .80f)
            .segment("skill.myriad.damage.hero_first", 1);
    private static final AbilityDamageFormula SECOND = FIRST.scaled(180f / 260)
            .segment("skill.myriad.damage.hero_second", 1);
    private static final AbilityDamageFormula THIRD = FIRST.scaled(125f / 260)
            .segment("skill.myriad.damage.hero_third", 1);
    private static final AbilityDamageFormula NON_HERO = AbilityDamageFormula.bonusPhysical(40, 12.5f, .80f * .20f / 1.05f)
            .segment("skill.myriad.damage.non_hero", 1);

    private static final Map<ServerPlayer, UUID> LAST_REWARDED_VICTIM = new WeakHashMap<>();
    private static final Map<ServerPlayer, Long> LAST_REWARDED_TICK = new WeakHashMap<>();

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(FIRST, SECOND, THIRD, NON_HERO);
    }


    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("range_blocks", RANGE, "mark_damage_multiplier", MARK_EXECUTE_MULTIPLIER,
                "instant_sweet_ticks", LuoxiaBow.INSTANT_SWEET_TICKS);
    }

    SunsetLine(Definition definition) { super(definition); }
    static final double ARROW_SPEED = 3.75;
    private static final int WINDUP = 17, LOCK_AT = 10;
    private static final double RANGE = 32;

    static void clear(ServerPlayer player) {
        if (player != null) {
            LAST_REWARDED_VICTIM.remove(player);
            LAST_REWARDED_TICK.remove(player);
        }
    }

    public static void onHeroKilled(ServerPlayer killer, ServerPlayer victim) {
        if (killer == null || victim == null || killer == victim || !AbilityRuntime.valid(killer)) return;
        if (!LuoxiaRework.ID.equals(PlayerDataProvider.get(killer).getCharacterId())) return;
        if (!"luoxia_sunset_line".equals(AbilityRuntime.sourceSkill())) return;
        grantKillReward(killer, victim);
    }

    private static void grantKillReward(ServerPlayer killer, LivingEntity victim) {
        long now = DuelClock.now(killer);
        if (victim != null && victim.getUUID().equals(LAST_REWARDED_VICTIM.get(killer))
                && Long.valueOf(now).equals(LAST_REWARDED_TICK.get(killer))) {
            return;
        }
        if (victim != null) {
            LAST_REWARDED_VICTIM.put(killer, victim.getUUID());
            LAST_REWARDED_TICK.put(killer, now);
        }
        LuoxiaBow.resetCooldown(killer, "luoxia_slant_step");
        LuoxiaBow.grantInstantSweetSpot(killer, LuoxiaBow.INSTANT_SWEET_TICKS);
    }

    @Override public int commitWindupTicks() { return WINDUP; }
    @Override public void windupPose(Cast c, boolean winding) {
        var aim = c.memory("aim");
        if (!winding) { LuoxiaBowPose.windup(c, false, null); aim.point = null; return; }
        if (c.windupProgress() == 0) aim.point = null;
        if (c.windupProgress() * WINDUP + 1E-5 >= LOCK_AT) {
            if (aim.point == null) {
                aim.point = c.player.getLookAngle().normalize();
                LuoxiaVfx.sound(c.player, net.minecraft.sounds.SoundEvents.CROSSBOW_LOADING_MIDDLE.value(), .52f, 1.28f);
            }
            LuoxiaVfx.warning(c, aim.point, RANGE);
        } else LuoxiaVfx.charge(c, true);
        LuoxiaBowPose.windup(c, true, aim.point);
    }

    private static AbilityDamageFormula heroDamage(int hero) {
        return switch (hero) { case 1 -> FIRST; case 2 -> SECOND; default -> THIRD; };
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        var aim = c.memory("aim");
        Vec3 direction = aim.point == null ? c.player.getLookAngle() : aim.point;
        aim.point = null;
        LuoxiaBowPose.skill(c, com.myriad.network.payload.LuoxiaBowPosePayload.Phase.RELEASE, 1, direction);
        LuoxiaVfx.shot(c, true, .72f, direction, 0);
        int[] heroes = {0};
        LuoxiaArrow.launchResolved(c, direction, RANGE, ARROW_SPEED, LuoxiaArrow.Shape.LANCE, false, 0, false, target -> {
            boolean hero = c.hero(target);
            int heroIndex = hero ? ++heroes[0] : 0;
            boolean marked = hero && DuskMark.hasActiveMark(c.player, target);
            float amount = marked ? FIRST.value(c) * MARK_EXECUTE_MULTIPLIER
                    : (hero ? heroDamage(heroIndex) : NON_HERO).value(c);
            boolean hit = c.damage(target, amount, DamageCalc.Kind.PHYSICAL);
            if (hit && hero && (!target.isAlive() || target.isDeadOrDying())) {
                grantKillReward(c.player, target);
            }
            return new LuoxiaArrow.Impact(hero && heroes[0] == 3,
                    hit ? LuoxiaArrow.Feedback.HIT : LuoxiaArrow.Feedback.GRAZE);
        });
    }
}
