package com.myriad.character.skills.rivet;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.SkillTargets;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Its reward is consumed only by a real basic-attack damage event, after the ordinary critical. */
public final class BreachRhythm extends RivetSkill {
    public static final int WINDOW_TICKS = 80, PRECISION_WINDOW_TICKS = 100, RECOVERY_TICKS = 100,
            MAJOR_REFUND_TICKS = 40, ANCHOR_REFUND_TICKS = 30,
            PRECISION_MAJOR_REFUND_TICKS = 50, PRECISION_ANCHOR_REFUND_TICKS = 40;
    public static final double PRECISION_WAVE_RADIUS = 2.5;
    public static final float PRECISION_WAVE_RATIO = 0.50f;
    public static final String BUFF_RHYTHM = "g1_rivet_rhythm";
    public static final String BUFF_PRECISION = "g1_rivet_precision_rhythm";

    private static final Map<UUID, Boolean> PRECISION = new HashMap<>();
    private static final AbilityDamageFormula BONUS = AbilityDamageFormula.physicalFromSpell(22.5f, 9.6f, .25f, .25f);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(BONUS);
    }

    public BreachRhythm(Definition definition) { super(definition); }
    @Override public void release(AbilityRuntime.Cast c) { }

    public static void wallHit(ServerPlayer player) {
        wallHit(player, false, false);
    }

    public static void wallHit(ServerPlayer player, boolean ownBarricade, boolean anchored) {
        var skill = FirstGroupSkills.node("rivet", 1);
        var data = PlayerDataProvider.get(player);
        if (skill == null || data.skillLevel(skill.getId()) <= 0) return;
        var c = AbilityRuntime.context(player, skill);
        if (c.now() < c.memory().cooldown) return;
        boolean precision = ownBarricade && anchored;
        int window = precision ? PRECISION_WINDOW_TICKS : WINDOW_TICKS;
        c.memory().cooldown = c.now() + RECOVERY_TICKS;
        c.memory().until = c.now() + window;
        PRECISION.put(player.getUUID(), precision);
        c.buff(BUFF_RHYTHM, window);
        c.buff(BUFF_PRECISION, precision ? window : 0);
        if (player.connection != null) PlayerDataProvider.syncToClient(player);
    }

    public static void tick(ServerPlayer player) {
        if (player == null) return;
        var skill = FirstGroupSkills.node("rivet", 1);
        var data = PlayerDataProvider.get(player);
        if (skill == null || data.skillLevel(skill.getId()) <= 0) return;
        var c = AbilityRuntime.context(player, skill);
        long until = c.memory().until;
        if (until <= 0) return;
        long now = c.now();
        if (now >= until) {
            c.memory().until = 0;
            PRECISION.remove(player.getUUID());
            c.buff(BUFF_RHYTHM, 0);
            c.buff(BUFF_PRECISION, 0);
            if (player.connection != null) PlayerDataProvider.syncToClient(player);
            return;
        }
        int rem = (int) Math.max(1, until - now);
        boolean precision = Boolean.TRUE.equals(PRECISION.get(player.getUUID()));
        c.buff(BUFF_RHYTHM, rem);
        c.buff(BUFF_PRECISION, precision ? rem : 0);
    }

    public static void clear(ServerPlayer player) {
        if (player == null) return;
        PRECISION.remove(player.getUUID());
        var data = PlayerDataProvider.get(player);
        data.setBuff(BUFF_RHYTHM, 0);
        data.setBuff(BUFF_PRECISION, 0);
    }

    @Override public void onHit(AbilityRuntime.Hit hit) {
        if (!hit.basic() || !hit.direct() || hit.amount() <= 0) return;
        var c = AbilityRuntime.context(hit.player(), this);
        if (c.memory().until <= c.now()) {
            if (c.memory().until > 0) {
                c.memory().until = 0;
                PRECISION.remove(c.player.getUUID());
                c.buff(BUFF_RHYTHM, 0);
                c.buff(BUFF_PRECISION, 0);
            }
            return;
        }
        c.memory().until = 0;
        boolean precision = Boolean.TRUE.equals(PRECISION.remove(c.player.getUUID()));
        c.buff(BUFF_RHYTHM, 0);
        c.buff(BUFF_PRECISION, 0);

        float bonus = BONUS.value(c);
        // direct=false selects the uncritical skill path and cannot dispatch this passive again.
        c.damage(hit.target(), bonus, DamageCalc.Kind.PHYSICAL, false);

        if (precision) {
            float splashDamage = bonus * PRECISION_WAVE_RATIO;
            Vec3 originPos = hit.target().position();
            Vec3 sightFrom = hit.target().getBoundingBox().getCenter();
            double r2 = PRECISION_WAVE_RADIUS * PRECISION_WAVE_RADIUS + 1e-6;
            for (LivingEntity other : c.player.level().getEntitiesOfClass(
                    LivingEntity.class,
                    new AABB(originPos, originPos).inflate(PRECISION_WAVE_RADIUS + 0.5),
                    e -> e != hit.target() && SkillTargets.enemy(c.player, e))) {
                if (other.position().distanceToSqr(originPos) > r2
                        && other.getBoundingBox().distanceToSqr(originPos) > r2) {
                    continue;
                }
                Vec3 sightTo = other.getBoundingBox().getCenter();
                var clip = c.player.level().clip(new ClipContext(
                        sightFrom, sightTo, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, c.player));
                if (clip.getType() != HitResult.Type.MISS) continue;
                // No control, no crit, no recursion, no extra cooldown refund.
                c.damage(other, splashDamage, DamageCalc.Kind.PHYSICAL, false);
            }
        }

        RivetVfx.rhythmHit(c, hit.target(), precision);
        int majorRefund = precision ? PRECISION_MAJOR_REFUND_TICKS : MAJOR_REFUND_TICKS;
        int anchorRefund = precision ? PRECISION_ANCHOR_REFUND_TICKS : ANCHOR_REFUND_TICKS;
        var major = FirstGroupSkills.resolve(CharacterType.byId(c.data.getCharacterId()), 2, c.data.getSkillLevels());
        if (major != null) c.data.setCooldown(major.getId(), Math.max(0, c.data.getCooldown(major.getId()) - majorRefund));
        var anchor = FirstGroupSkills.node("rivet", 3);
        if (anchor != null) c.data.setCooldown(anchor.getId(), Math.max(0, c.data.getCooldown(anchor.getId()) - anchorRefund));
        if (c.player.connection != null) PlayerDataProvider.syncToClient(c.player);
    }
}
