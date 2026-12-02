package com.myriad.character.skills.sulan.rework;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.rework.FirstGroupSkills;
import com.myriad.combat.KnockbackBuffer;
import java.util.List;
import net.minecraft.world.phys.Vec3;

/** Passive A:的风行蓄刃 — walk 24 grounded horizontal blocks to prime a bonus basic hit + slow + Wind Eye on hero hit. */
public final class WindWalkingBladeSkill extends AbilitySkill {
    public static final double CHARGE_DISTANCE = 24, STEP_LIMIT = 2;
    public static final int SLOW_TICKS = 40, EYE_COOLDOWN_TICKS = 160;
    public static float slowRate(int rank) { return .20f + .02f * (Math.max(1, rank) - 1); }

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.bonusPhysical(35, 15f, .60f).segment("skill.myriad.damage.segment.bonus_basic", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    public WindWalkingBladeSkill(Definition definition) {
        super(definition);
    }

    static void trackSkillDash(Cast source, DashPose phase) {
        if (phase == DashPose.MOVING) return;
        var passive = FirstGroupSkills.node("sulan", 0);
        if (source.data.skillLevel(passive.getId()) <= 0) return;
        var movement = AbilityRuntime.context(source.player, passive);
        var dash = movement.memory("skill_motion");
        if (phase == DashPose.START) {
            dash.point = source.player.position();
        } else if (dash.point != null) {
            // Motion tasks finish before the passive samples current position.
            // The final short step still belongs to the dash.
            movement.memory().lastPosition = source.player.position();
            dash.point = null;
        }
    }

    @Override public void tickPassive(Cast c) {
        var memory = c.memory();
        var dash = c.memory("skill_motion");
        Vec3 pos = c.player.position();
        if (memory.lastPosition != null && dash.point == null && c.player.onGround()
                && !AbilityRuntime.channeling(c.player) && !AbilityRuntime.moving(c.player)
                && !KnockbackBuffer.recentlyForced(c.player)) {
            double moved = pos.subtract(memory.lastPosition).multiply(1, 0, 1).length();
            if (moved <= STEP_LIMIT && memory.count == 0) memory.distance += moved;
        }
        memory.lastPosition = pos;
        if (memory.distance >= CHARGE_DISTANCE) {
            memory.distance = 0;
            memory.count = 1;
            c.data.setBuff("sulan_passive_ready", 1);
        }
        if (memory.count > 0) com.myriad.character.ability.AbilityVisuals.ready(c);
    }

    @Override public void onHit(AbilityRuntime.Hit hit) {
        if (!hit.basic()) return;
        Cast c = AbilityRuntime.context(hit.player(), this);
        var memory = c.memory();
        if (memory.count == 0) return;
        memory.count = 0;
        WindVisuals.cut(c, hit.target(), .85, 145);
        c.data.setBuff("sulan_passive_ready", 0);
        c.damage(hit.target(), DAMAGE.value(c), DAMAGE.kind(), false);
        if (c.hero(hit.target())) {
            c.slow(hit.target(), slowRate(c.rank), SLOW_TICKS);
            if (memory.cooldown <= c.now()) {
                memory.cooldown = c.now() + EYE_COOLDOWN_TICKS;
                Vec3 away = hit.target().position().subtract(c.player.position()).multiply(1, 0, 1);
                Vec3 desired = away.lengthSqr() > 1.0E-4
                        ? hit.target().position().add(away.normalize().scale(1.0))
                        : hit.target().position();
                WindEyes.spawn(c.player, desired, hit.target().position());
            }
        }
    }

    @Override public void release(Cast cast) {} // Passive: event hooks above own the effect.
}
