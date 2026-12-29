package com.myriad.character.skills.yinzhe;

import com.mojang.math.Transformation;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.DamageCalc.Kind;
import com.myriad.combat.SkillTargets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.*;
import org.joml.Quaternionf;
import org.joml.Vector3f;

public final class GuBeetle {
    private static final Map<UUID, GuBeetle> LIVE = new HashMap<>();
    private final Cast cast;
    private int hp = 2;
    private GuBeetle(Cast c) { cast = c; }

    public static boolean allied(ServerPlayer caster, Entity t) {
        var bug = LIVE.get(t.getUUID());
        return bug != null && (bug.cast.player == caster || SkillTargets.sameTeam(caster, bug.cast.player));
    }
    public static boolean hit(LivingEntity t, Entity attacker) {
        var beetle = LIVE.get(t.getUUID());
        if (beetle == null) return false;
        if (attacker instanceof ServerPlayer p && SkillTargets.enemy(beetle.cast.player, p) && --beetle.hp <= 0) {
            LIVE.remove(t.getUUID());
            t.discard();
        }
        return true;
    }

    static void hatch(Cast c, LivingEntity host) {
        var bug = EntityTypes.BEE.create(c.player.level(), EntitySpawnReason.MOB_SUMMONED);
        if (bug == null) return;
        var origin = host.position();
        bug.setPos(origin.add(0, .45, 0));
        bug.setNoGravity(true);
        bug.setInvisible(true);
        bug.setNoAi(true);
        bug.setSilent(true);
        var world = c.player.level();
        var display = EntityTypes.ITEM_DISPLAY.create(world, EntitySpawnReason.MOB_SUMMONED);
        if (display == null || !world.addFreshEntity(com.myriad.game.ModEntityTracker.markGenerated(bug, c.player.getUUID()))) return;
        var shell = com.myriad.registry.ModItems.QIANYA.get().getDefaultInstance();
        shell.set(net.minecraft.core.component.DataComponents.ITEM_MODEL,
                net.minecraft.resources.Identifier.parse("myriad:yinzhe_garb_mother"));
        display.getSlot(0).set(shell);
        display.setBillboardConstraints(Display.BillboardConstraints.FIXED);
        display.setTransformationInterpolationDuration(2);
        display.setTransformation(new Transformation(new Vector3f(),
                new Quaternionf().rotateX((float) (Math.PI * 0.45)),
                new Vector3f(1.55f, 1.55f, 1.55f), new Quaternionf()));
        display.setPos(bug.position().add(0, .35, 0));
        if (!world.addFreshEntity(com.myriad.game.ModEntityTracker.markGenerated(display, c.player.getUUID()))) {
            bug.discard();
            return;
        }
        LIVE.put(bug.getUUID(), new GuBeetle(c));
        Runnable cleanup = () -> { LIVE.remove(bug.getUUID()); bug.discard(); display.discard(); };
        c.whileActive(101, age -> {
            if (!bug.isAlive() || age > 100) { cleanup.run(); return false; }
            var t = GuState.alive(host) && c.canAcquire(host) ? host : c.enemies(origin, 12).stream()
                    .filter(c::canAcquire)
                    .filter(e -> GuState.of(c.player).layers(e) > 0 && e != bug)
                    .min(java.util.Comparator.comparingDouble(e -> e.distanceToSqr(bug))).orElse(null);
            if (t == null || t.level() != bug.level() || t.position().distanceToSqr(origin) > 144) return true;
            var delta = t.position().add(0, .55, 0).subtract(bug.position());
            double dist = delta.length();
            if (dist > 1.0) bug.move(MoverType.SELF, delta.scale(.32 / dist));
            float yaw = (float) Math.atan2(delta.x, delta.z);
            float flutter = (float) Math.sin(age * .58) * .18f;
            display.setPos(bug.position().add(0, .35 + .10 * Math.sin(age * .45), 0));
            display.setTransformation(new Transformation(new Vector3f(),
                    new Quaternionf().rotateY(yaw).rotateX((float) (Math.PI * 0.42) + flutter),
                    new Vector3f(1.55f, 1.55f, 1.55f), new Quaternionf()));
            if (age > 0 && age % 20 == 0 && dist <= 2.2 && bug.hasLineOfSight(t)) {
                GuVisuals.sound(c, "bite", 1.24f);
                c.trail(bug.position().add(0, .35, 0), t.getEyePosition());
                AbilityVisuals.burst(c, t.position().add(0, .7, 0), .85);
                c.damage(t, 5 + 10 * c.rank + .2f * c.bonusPhysicalAttack, Kind.MAGIC, false);
                if (t == host && !GuState.alive(host)) {
                    c.trail(bug.position().add(0, .4, 0), c.player.getEyePosition());
                    c.heal(c.player, .15f * (c.player.getMaxHealth() - c.player.getHealth()));
                    GuState.of(c.player).line("recall");
                    cleanup.run();
                    return false;
                }
            }
            return true;
        }, cleanup);
    }
}
