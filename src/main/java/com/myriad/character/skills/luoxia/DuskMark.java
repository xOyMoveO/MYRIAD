package com.myriad.character.skills.luoxia;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityRuntime.Hit;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.ProjectileBasicAttack;
import com.myriad.combat.SkillTargets;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.player.PlayerDataProvider;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class DuskMark extends LuoxiaSkill {
    static final int MARK_TICKS = 80;
    static final double ARROW_SPEED = 2.25;
    static final int SWEET_SPOT_Q_REFUND_TICKS = 30;
    static final double RICOCHET_RADIUS = 5.0;
    static final int RICOCHET_MAX_TARGETS = 2;
    private static final Map<ServerPlayer, Integer> ACTIVE_VISUALS = new WeakHashMap<>();

    private static final AbilityDamageFormula ARROW = AbilityDamageFormula.bonusPhysical(52, 16.75f, .3f)
            .segment("skill.myriad.damage.mark_arrow", 1);
    private static final AbilityDamageFormula MARK = AbilityDamageFormula.bonusPhysical(25, 8.25f, .7f)
            .segment("skill.myriad.damage.mark_pop", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(ARROW, MARK);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("mark_ticks", MARK_TICKS, "sweet_q_refund_ticks", SWEET_SPOT_Q_REFUND_TICKS);
    }

    DuskMark(Definition definition) { super(definition); }

    private static void endMarkVisual(ServerPlayer player) {
        if (player == null) return;
        Integer visualId = ACTIVE_VISUALS.remove(player);
        if (visualId != null && visualId > 0) {
            AbilityVisuals.finishInstance(player, FirstGroupSkills.node(LuoxiaRework.ID, 2), visualId);
        }
    }

    static void reconnect(ServerPlayer previous, ServerPlayer player) {
        LuoxiaBow.moveState(ACTIVE_VISUALS, previous, player);
    }

    static void clearFor(ServerPlayer player) {
        if (player == null) return;
        endMarkVisual(player);
        PlayerDataProvider.get(player).setBuff("g1_luoxia_dusk_mark", 0);
        if (!LuoxiaRework.ID.equals(PlayerDataProvider.get(player).getCharacterId())) return;
        var mark = AbilityRuntime.context(player, FirstGroupSkills.node(LuoxiaRework.ID, 2)).memory("mark");
        mark.target = null;
        mark.until = 0;
        mark.count++;
    }

    static boolean hasActiveMark(ServerPlayer archer, LivingEntity target) {
        if (archer == null || target == null || !target.isAlive()
                || !LuoxiaRework.ID.equals(PlayerDataProvider.get(archer).getCharacterId())) return false;
        var c = AbilityRuntime.context(archer, FirstGroupSkills.node(LuoxiaRework.ID, 2));
        var mark = c.memory("mark");
        return c.now() < mark.until && target.getUUID().equals(mark.target);
    }

    static void ricochetFrom(Cast c, LivingEntity originTarget, float damage) {
        if (c == null || originTarget == null || damage <= 0f) return;
        Vec3 center = originTarget.getBoundingBox().getCenter();
        List<LivingEntity> candidates = c.player.level().getEntitiesOfClass(LivingEntity.class,
                        new AABB(center, center).inflate(RICOCHET_RADIUS),
                        other -> other != originTarget && other.isAlive()
                                && SkillTargets.enemy(c.player, other) && c.canAcquire(other)
                                && !LaneSystem.isBuilding(other)
                                && originTarget.position().distanceToSqr(other.position()) <= RICOCHET_RADIUS * RICOCHET_RADIUS + 1E-4)
                .stream()
                .filter(other -> !ProjectileBasicAttack.clip(c.player, center, other.getBoundingBox().getCenter()).blocked())
                .sorted(Comparator
                        .comparing((LivingEntity e) -> !c.hero(e))
                        .thenComparingDouble(e -> e.position().distanceToSqr(originTarget.position())))
                .limit(RICOCHET_MAX_TARGETS)
                .toList();
        for (LivingEntity next : candidates) {
            Vec3 aim = next.getBoundingBox().getCenter().subtract(center);
            LuoxiaArrow.launchRicochet(c, center, aim, RICOCHET_RADIUS, next,
                    target -> c.damage(target, damage, DamageCalc.Kind.PHYSICAL, false));
        }
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        LuoxiaBowPose.skill(c, com.myriad.network.payload.LuoxiaBowPosePayload.Phase.RELEASE, 1, c.player.getLookAngle());
        LuoxiaVfx.shot(c, false, 1.18f);
        LuoxiaArrow.launch(c, c.player.getLookAngle(), 20, ARROW_SPEED, LuoxiaArrow.Shape.MARK, false,
                target -> { c.damage(target, ARROW.value(c), DamageCalc.Kind.PHYSICAL); return true; });
    }

    @Override public void onHit(Hit hit) {
        var c = AbilityRuntime.context(hit.player(), FirstGroupSkills.node(LuoxiaRework.ID, 2));
        var mark = c.memory("mark");
        LivingEntity target = hit.target();
        if (getId().equals(hit.skillId()) && !hit.basic()) {
            if (!c.hero(target) || !target.isAlive()) return;
            endMarkVisual(c.player);
            mark.target = target.getUUID();
            mark.until = c.now() + MARK_TICKS;
            int version = ++mark.count;
            int visualId = c.newVisualInstance();
            ACTIVE_VISUALS.put(c.player, visualId);
            c.data.setBuff("g1_luoxia_dusk_mark", MARK_TICKS);
            PlayerDataProvider.syncToClient(c.player);
            if (c.player.hasLineOfSight(target) && VisionSystem.canSee(c.player, target)) {
                LuoxiaVfx.mark(c, target, visualId);
            }
            c.whileActive(MARK_TICKS, age -> {
                var marked = target.isRemoved() && mark.target != null
                        ? c.player.level().getEntity(mark.target) : target;
                if (version != mark.count || c.now() >= mark.until || !(marked instanceof LivingEntity live) || !live.isAlive()) {
                    if (version == mark.count) {
                        mark.until = 0;
                        mark.target = null;
                        c.data.setBuff("g1_luoxia_dusk_mark", 0);
                        PlayerDataProvider.syncToClient(c.player);
                        endMarkVisual(c.player);
                    }
                    return false;
                }
                if (age > 0 && age % 4 == 0 && c.player.hasLineOfSight(live) && VisionSystem.canSee(c.player, live))
                    LuoxiaVfx.mark(c, live, visualId);
                return true;
            }, () -> {
                if (version == mark.count) {
                    mark.until = 0;
                    mark.target = null;
                    c.data.setBuff("g1_luoxia_dusk_mark", 0);
                    PlayerDataProvider.syncToClient(c.player);
                    endMarkVisual(c.player);
                }
            });
            return;
        }
        if (!hit.basic() && !LuoxiaArrow.isSkillArrow(hit.skillId())) return;
        if (c.now() >= mark.until || !target.getUUID().equals(mark.target)) return;
        mark.until = 0;
        mark.target = null;
        mark.count++;
        c.data.setBuff("g1_luoxia_dusk_mark", 0);
        PlayerDataProvider.syncToClient(c.player);
        endMarkVisual(c.player);

        float markDamage = MARK.value(c);
        LuoxiaVfx.markPop(c, target.getBoundingBox().getCenter(), target.getLookAngle());
        c.damage(target, markDamage, DamageCalc.Kind.PHYSICAL, false);

        if (hit.basic() && LuoxiaBow.currentShot().sweetSpot()) {
            LuoxiaBow.reduceCooldown(c.player, getId(), SWEET_SPOT_Q_REFUND_TICKS);
        } else if ("luoxia_feather_burst".equals(hit.skillId())) {
            FeatherBurst.onDuskMarkDetonated(c.player, target, markDamage);
        } else if ("luoxia_thousand_feathers".equals(hit.skillId())) {
            ThousandFeathers.onDuskMarkDetonated(c.player, target);
        }
    }
}
