package com.myriad.character.skills.sulan;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.player.PlayerDataProvider;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Passive A: 风行蓄刃 — 24 qualified grounded horizontal blocks prime one bonus basic hit, slow, and an ICD-gated Wind Eye on hero hit. */
public final class WindWalkingBladeSkill extends AbilitySkill {
    public static final double CHARGE_DISTANCE = 24, STEP_LIMIT = 2, EYE_SPAWN_OFFSET = 1;
    public static final int SLOW_TICKS = 40, EYE_COOLDOWN_TICKS = 160, MAX_PROGRESS = 240;
    public static final String PROGRESS_BUFF = "g1_sulan_pa_progress", ICD_BUFF = "g1_sulan_pa_icd",
            READY_BUFF = "sulan_passive_ready";
    public static float slowRate(int rank) { return .20f + .02f * (Math.max(1, rank) - 1); }

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.bonusPhysical(35, 15f, .60f).segment("skill.myriad.damage.segment.bonus_basic", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override public java.util.Map<String, Number> descriptionFields(int rank) {
        return java.util.Map.of(
                "slowPercent", Math.round(slowRate(rank) * 100),
                "maxSlowPercent", Math.round(slowRate(maxRank()) * 100),
                "slowSeconds", SLOW_TICKS / 20.0,
                "chargeDistance", CHARGE_DISTANCE,
                "eyeCooldownSeconds", EYE_COOLDOWN_TICKS / 20.0);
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

    /** Clears this passive's state while the opposite passive branch owns the player. */
    static void clearInactiveState(ServerPlayer player) {
        if (player == null) return;
        var data = PlayerDataProvider.get(player);
        if (data.getBuff(PROGRESS_BUFF) != 0) data.setBuff(PROGRESS_BUFF, 0);
        if (data.getBuff(ICD_BUFF) != 0) data.setBuff(ICD_BUFF, 0);
        var passive = FirstGroupSkills.node("sulan", 0);
        if (passive == null) return;
        Cast c = AbilityRuntime.context(player, passive);
        var memory = c.memory();
        if (memory.count != 0 || memory.distance != 0 || memory.cooldown != 0 || memory.lastPosition != null) {
            memory.count = 0;
            memory.distance = 0;
            memory.cooldown = 0;
            memory.lastPosition = null;
        }
        var dash = c.memory("skill_motion");
        if (dash.point != null) dash.point = null;
    }

    @Override public void tickPassive(Cast c) {
        WindComboBladeSkill.clearInactiveState(c.player);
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
        int previousReady = c.data.getBuff(READY_BUFF);
        if (memory.count == 0 && memory.distance >= CHARGE_DISTANCE - 1.0E-6) {
            memory.distance = 0;
            memory.count = 1;
        }
        int ready = memory.count > 0 ? 1 : 0;
        if (previousReady != ready) {
            c.data.setBuff(READY_BUFF, ready);
            if (c.player.connection != null) PlayerDataProvider.syncToClient(c.player);
        }
        if (memory.count > 0) AbilityVisuals.ready(c);
        syncState(c);
    }

    private static void syncState(Cast c) {
        var memory = c.memory();
        int progress = memory.count > 0
                ? MAX_PROGRESS
                : (int) Math.round(Math.clamp(memory.distance, 0.0, CHARGE_DISTANCE) * 10);
        int icd = (int) Math.max(0L, memory.cooldown - c.now());
        c.data.setBuff(PROGRESS_BUFF, Math.clamp(progress, 0, MAX_PROGRESS));
        c.data.setBuff(ICD_BUFF, Math.max(0, icd));
    }

    @Override public void onHit(AbilityRuntime.Hit hit) {
        if (!hit.basic()) return;
        Cast c = AbilityRuntime.context(hit.player(), this);
        var memory = c.memory();
        if (memory.count == 0) return;
        memory.count = 0;
        memory.distance = 0;
        WindVisuals.cut(c, hit.target(), .85, 145);
        c.data.setBuff(READY_BUFF, 0);
        c.damage(hit.target(), DAMAGE.value(c), DAMAGE.kind(), false);
        if (c.hero(hit.target())) {
            c.slow(hit.target(), slowRate(c.rank), SLOW_TICKS);
            if (memory.cooldown <= c.now()) {
                memory.cooldown = c.now() + EYE_COOLDOWN_TICKS;
                Vec3 away = hit.target().position().subtract(c.player.position()).multiply(1, 0, 1);
                Vec3 desired = away.lengthSqr() > 1.0E-4
                        ? hit.target().position().add(away.normalize().scale(EYE_SPAWN_OFFSET))
                        : hit.target().position();
                WindEyes.spawn(c.player, desired, hit.target().position());
            }
        }
        syncState(c);
        if (c.player.connection != null) PlayerDataProvider.syncToClient(c.player);
    }

    @Override public void release(Cast cast) {} // Passive: event hooks above own the effect.
}
