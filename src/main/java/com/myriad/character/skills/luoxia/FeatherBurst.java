package com.myriad.character.skills.luoxia;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.DamageCalc;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

final class FeatherBurst extends LuoxiaSkill {
    static final double ARROW_SPEED = 2.50;
    private static final float RICOCHET_ARROW_SCALE = 0.60f;
    private static final float RICOCHET_MARK_SCALE = 0.50f;
    private static final int W_COOLDOWN_REFUND_TICKS = 20;

    private static final AbilityDamageFormula FIRST_TWO = AbilityDamageFormula.bonusPhysical(50, 18f, .20f)
            .segment("skill.myriad.damage.first_two_arrows", 2);
    private static final AbilityDamageFormula THIRD = AbilityDamageFormula.bonusPhysical(25, 9f, .10f)
            .segment("skill.myriad.damage.third_arrow", 1);

    private static final class CastState {
        final Cast cast;
        boolean rewarded;
        CastState(Cast cast) { this.cast = cast; }
    }

    private static final Map<ServerPlayer, CastState> ACTIVE = new WeakHashMap<>();

    @Override public String singleTargetTotalKey() { return "skill.myriad.damage.full_total"; }

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(FIRST_TWO, THIRD);
    }


    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("ricochet_blocks", DuskMark.RICOCHET_RADIUS, "ricochet_targets", DuskMark.RICOCHET_MAX_TARGETS,
                "ricochet_arrow_share", RICOCHET_ARROW_SCALE, "ricochet_mark_share", RICOCHET_MARK_SCALE,
                "w_refund_ticks", W_COOLDOWN_REFUND_TICKS);
    }

    FeatherBurst(Definition definition) { super(definition); }

    static void reconnect(ServerPlayer previous, ServerPlayer player) {
        LuoxiaBow.moveState(ACTIVE, previous, player);
    }

    static void clear(ServerPlayer player) {
        if (player != null) ACTIVE.remove(player);
    }

    private static void grantRewardOnce(CastState state) {
        if (state == null || state.rewarded) return;
        state.rewarded = true;
        ChaseDusk.grantSingleStack(state.cast.player);
        LuoxiaBow.reduceCooldown(state.cast.player, "luoxia_slant_step", W_COOLDOWN_REFUND_TICKS);
    }

    static void onDuskMarkDetonated(ServerPlayer archer, LivingEntity target, float markDamage) {
        CastState state = ACTIVE.get(archer);
        if (state == null) return;
        float ricochetDamage = FIRST_TWO.value(state.cast) * RICOCHET_ARROW_SCALE + markDamage * RICOCHET_MARK_SCALE;
        DuskMark.ricochetFrom(state.cast, target, ricochetDamage);
        grantRewardOnce(state);
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        var contacts = new HashMap<UUID, Integer>();
        var state = new CastState(c);
        ACTIVE.put(c.player, state);
        LuoxiaBow.volley(c, 3, 5, 0, shot -> {
            LuoxiaBowPose.skill(c, com.myriad.network.payload.LuoxiaBowPosePayload.Phase.RELEASE, shot + 1, c.player.getLookAngle());
            LuoxiaVfx.shot(c, false, 1.20f + .09f * shot);
            LuoxiaArrow.launch(c, c.player.getLookAngle(), 19, ARROW_SPEED, LuoxiaArrow.Shape.BURST, false, target -> {
                int count = contacts.merge(target.getUUID(), 1, Integer::sum);
                float amount = (count == 3 ? THIRD : FIRST_TWO).value(c);
                boolean hit = c.damageRapid(target, amount, DamageCalc.Kind.PHYSICAL);
                if (hit && count == 3 && c.hero(target)) {
                    grantRewardOnce(state);
                }
                return true;
            });
        });
    }
}
