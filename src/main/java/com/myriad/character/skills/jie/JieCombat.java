package com.myriad.character.skills.jie;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class JieCombat {
    private JieCombat() {}

    static boolean hit(Cast c, LivingEntity target, float damage) {
        float before = target.getHealth();
        return c.damageRapid(target, damage, DamageCalc.Kind.PHYSICAL) || target.getHealth() < before;
    }

    static boolean immune(LivingEntity target) {
        if (!(target instanceof ServerPlayer p)) return false;
        var d = PlayerDataProvider.get(p);
        return d.getBuff("g1_unstoppable") > 0 || d.getBuff("g1_control_immune") > 0;
    }

    static boolean sight(ServerPlayer p, Vec3 from, Vec3 to) {
        return p.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, p)).getType() == HitResult.Type.MISS;
    }

    static boolean move(LivingEntity target, Vec3 delta) {
        Vec3 destination = target.position().add(delta);
        var box = target.getBoundingBox().move(delta).deflate(.001);
        if (target.level().getBlockCollisions(target, box).iterator().hasNext()
                || !target.level().getWorldBorder().isWithinBounds(box)
                || !SolitarySky.inside(target, destination)) return false;
        target.teleportTo(destination.x, destination.y, destination.z);
        return true;
    }

    static Vec3 side(Vec3 dir) { return new Vec3(dir.z, 0, -dir.x); }

    static Vec3 input(Cast c) {
        var keys = c.player.getLastClientInput();
        var forward = c.forward(1);
        var move = forward.scale((keys.forward()?1:0) - (keys.backward()?1:0))
                .add(side(forward).scale((keys.left()?1:0) - (keys.right()?1:0)));
        return move.lengthSqr() < .001 ? forward : move.normalize();
    }

    static void push(net.minecraft.server.level.ServerPlayer owner, LivingEntity t, Vec3 step) {
        if (immune(t)) return;
        var before=t.position();
        KnockbackBuffer.beginIndependent(t);
        int pieces = Math.max(1, (int)Math.ceil(step.length() * 5));
        for (int i = 0; i < pieces; i++) if (!move(t, step.scale(1.0 / pieces))) break;
        if (before.distanceToSqr(t.position())>.0001) com.myriad.game.realm.SkyDescent.displaced(owner,t);
    }

    static boolean inArc(Vec3 delta, Vec3 forward, double halfAngle) {
        var flat = delta.multiply(1, 0, 1);
        return flat.lengthSqr() < .001 || flat.normalize().dot(forward) >= Math.cos(Math.toRadians(halfAngle));
    }
}
