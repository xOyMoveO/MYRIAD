package com.myriad.character.skills.luoxia;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.DamageCalc;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

final class ThousandFeathers extends LuoxiaSkill {
    static final double ARROW_SPEED = 2.65;
    private static final float RICOCHET_ARROW_SCALE = 0.60f;
    private static final float FOLLOWUP_MARKED_MULTIPLIER = 1.15f;

    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.bonusPhysical(70, 5.75f, .60f)
            .segment("skill.myriad.damage.per_round", 3);

    private static final class CastState {
        final Cast cast;
        final Set<UUID> empoweredTargets = new HashSet<>();
        CastState(Cast cast) { this.cast = cast; }
    }

    private static final Map<ServerPlayer, CastState> ACTIVE = new WeakHashMap<>();

    @Override public String singleTargetTotalKey() { return "skill.myriad.damage.full_total"; }

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }


    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("ricochet_blocks", DuskMark.RICOCHET_RADIUS, "ricochet_targets", DuskMark.RICOCHET_MAX_TARGETS,
                "ricochet_arrow_share", RICOCHET_ARROW_SCALE, "followup_damage_multiplier", FOLLOWUP_MARKED_MULTIPLIER,
                "instant_sweet_ticks", LuoxiaBow.INSTANT_SWEET_TICKS);
    }

    ThousandFeathers(Definition definition) { super(definition); }

    static void reconnect(ServerPlayer previous, ServerPlayer player) {
        LuoxiaBow.moveState(ACTIVE, previous, player);
    }

    static void clear(ServerPlayer player) {
        if (player != null) ACTIVE.remove(player);
    }

    static void onDuskMarkDetonated(ServerPlayer archer, LivingEntity target) {
        CastState state = ACTIVE.get(archer);
        if (state == null || target == null) return;
        state.empoweredTargets.add(target.getUUID());
        DuskMark.ricochetFrom(state.cast, target, DAMAGE.value(state.cast) * RICOCHET_ARROW_SCALE);
    }

    @Override public int commitWindupTicks() { return 7; }
    @Override public float windupWalkFactor(Cast c) { return .8f; }
    @Override public void windupPose(Cast c, boolean winding) {
        LuoxiaBowPose.windup(c, winding, null);
        if (winding) LuoxiaVfx.charge(c, false);
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        var initial = c.player.getLookAngle().normalize();
        var state = new CastState(c);
        ACTIVE.put(c.player, state);
        LuoxiaBow.volley(c, 3, 12, 0, round -> {
            var rawLook = c.player.getLookAngle();
            var center = rawLook.lengthSqr() < 1.0E-8 ? initial : rawLook.normalize();
            var roundHits = new HashSet<UUID>();
            LuoxiaBowPose.skill(c, com.myriad.network.payload.LuoxiaBowPosePayload.Phase.RELEASE, round + 1, center);
            LuoxiaVfx.shot(c, false, 1f + .09f * round, center, round + 1);
            for (int lane = -1; lane <= 1; lane++) {
                LuoxiaArrow.launchResolved(c, center.yRot((float)Math.toRadians(lane * 8)), 22, ARROW_SPEED,
                        LuoxiaArrow.Shape.VOLLEY, false, lane, false, target -> {
                            if (!roundHits.add(target.getUUID())) return new LuoxiaArrow.Impact(true, LuoxiaArrow.Feedback.NONE);
                            float damage = DAMAGE.value(c);
                            if (state.empoweredTargets.contains(target.getUUID())) {
                                damage *= FOLLOWUP_MARKED_MULTIPLIER;
                            }
                            boolean hit = c.damageRapid(target, damage, DamageCalc.Kind.PHYSICAL);
                            return new LuoxiaArrow.Impact(true, hit ? LuoxiaArrow.Feedback.HIT : LuoxiaArrow.Feedback.GRAZE);
                        });
            }
            if (round == 2) {
                LuoxiaBow.grantInstantSweetSpot(c.player, LuoxiaBow.INSTANT_SWEET_TICKS);
            }
        });
    }
}
