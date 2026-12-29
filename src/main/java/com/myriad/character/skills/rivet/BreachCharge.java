package com.myriad.character.skills.rivet;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.combat.DamageCalc;
import net.minecraft.server.level.ServerPlayer;
import java.util.List;

/** Limited-steering fifteen-block charge; the first effective enemy is driven until the charge stops. */
public final class BreachCharge extends RivetSkill {
    private static final AbilityDamageFormula DIRECT = AbilityDamageFormula.bonusPhysical(200, 70, .60f)
            .segment("skill.myriad.damage.direct_hit", 1);
    private static final AbilityDamageFormula WALL = AbilityDamageFormula.bonusPhysical(60, 20, .20f)
            .segment("skill.myriad.damage.wall_collision", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DIRECT, WALL);
    }

    public static final double DISTANCE = 15, CONTACT_RADIUS = .65;
    public static final int WINDUP_TICKS = 14, INERTIA_WINDUP_TICKS = 7, MOTION_TICKS = 20,
            WALL_ROOT_TICKS = 16, ANCHOR_ROOT_TICKS = 20, BARRICADE_ROOT_TICKS = 24;
    public static final int LIGHT_WINDUP = 10, MEDIUM_WINDUP = 8;
    public static final double TURN_PER_TICK = 3, TURN = 30, CARRY_TURN = 18, SIDE_PUSH = .6;

    public static int windup(int tier) {
        return switch (tier) {
            case 1 -> LIGHT_WINDUP;
            case 2 -> MEDIUM_WINDUP;
            case 3 -> INERTIA_WINDUP_TICKS;
            default -> WINDUP_TICKS;
        };
    }

    public BreachCharge(Definition definition) { super(definition); }
    @Override public int commitWindupTicks() { return WINDUP_TICKS; }
    @Override public int commitWindupTicks(ServerPlayer player) {
        return windup(RivetInertia.tier(player));
    }
    @Override public boolean canRelease(AbilityRuntime.Cast c) {
        return c.data.getBuff("g1_root") <= 0 && c.data.getBuff("g1_stun") <= 0;
    }
    @Override public boolean canCastDuringMotion(AbilityRuntime.Cast c) {
        return TowCable.canChain(c);
    }
    @Override public void preparing(AbilityRuntime.Cast c) {
        TowCable.cut(c, false);
        RivetVfx.chargeWindup(c);
    }
    @Override public void release(AbilityRuntime.Cast c) {
        c.offensiveAction();
        var direction = c.forward(1);
        c.actionDashCarrying(direction.scale(DISTANCE), MOTION_TICKS, CONTACT_RADIUS, TURN_PER_TICK, TURN, CARRY_TURN, (target, heading, carrying) -> {
            boolean effective = c.damage(target, DIRECT.value(c), DamageCalc.Kind.PHYSICAL);
            if (carrying) {
                var side = new net.minecraft.world.phys.Vec3(heading.z, 0, -heading.x);
                if (target.position().subtract(c.player.position()).dot(side) < 0) side = side.scale(-1);
                if (effective && target.isAlive()) RivetPush.deflect(c, target, side, SIDE_PUSH);
                return null;
            }
            if (effective) RivetVfx.chargeHit(c, target, heading);
            return effective && target.isAlive()
                    ? RivetPush.escort(c, target, heading, WALL.value(c), WALL_ROOT_TICKS, ANCHOR_ROOT_TICKS, BARRICADE_ROOT_TICKS)
                    : null;
        }, step -> {
            var wall = RivetBarricades.active(c.player);
            var from = c.player.position();
            return wall != null && wall.segmentHit(from, from.add(step), c.player.getBbWidth() * .5) != null;
        }, (heading, left) -> RivetVfx.route(c, heading, left));
        RivetVfx.chargeStart(c);
    }
}
