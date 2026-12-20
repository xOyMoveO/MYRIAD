package com.myriad.character.skills.lingyuan;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.SkillTargets;
import com.myriad.player.PlayerDataProvider;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import static com.myriad.combat.DamageCalc.Kind.*;

/**
 * Passive A: 剑心通明 — every valid basic hit stacks Sword Heart (max 1/tick).
 * Every 3rd valid basic fires an 8-block piercing magic sword wave (no recursive passive)
 * and embeds 1 sword ~2 blocks behind the primary hit enemy (wall-clipped).
 */
public final class SwordHeartSkill extends AbilitySkill {
    public static final int HITS_PER_WAVE = 3;
    public static final double WAVE_RANGE = 8.0, WAVE_HALF_WIDTH = 1.3, BEHIND_OFFSET = 2.0;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 34, 12, .32f).segment("skill.myriad.damage.segment.sword", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("basics", HITS_PER_WAVE, "range", WAVE_RANGE, "swords", EmbeddedSwords.BASE_MAX_SWORDS, "behind", BEHIND_OFFSET);
    }

    public SwordHeartSkill(Definition definition) {
        super(definition);
    }

    @Override public void onHit(AbilityRuntime.Hit h) {
        if (!h.basic()) return;
        Cast c = AbilityRuntime.context(h.player(), this);
        var m = c.memory();
        if (m.last == c.now()) return;
        m.last = c.now();
        m.count++;
        SwordVisuals.personal(c, m.count == HITS_PER_WAVE
                ? net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_SWEEP
                : net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_HIT, m.count == 1 ? .95f : 1.28f);
        if (m.count < HITS_PER_WAVE) {
            c.data.setSwordQi(m.count);
            if (c.player.connection != null) PlayerDataProvider.syncToClient(c.player);
            return;
        }
        m.count = 0;
        c.data.setSwordQi(0);
        if (c.player.connection != null) PlayerDataProvider.syncToClient(c.player);

        Vec3 origin = c.player.position();
        Vec3 toTarget = h.target().position().subtract(origin).multiply(1, 0, 1);
        Vec3 dir = toTarget.lengthSqr() > 1.0E-4 ? toTarget.normalize() : c.forward(1);

        ServerLevel level = (ServerLevel) c.player.level();
        Vec3 rayStart = origin.add(0, 0.9, 0);
        Vec3 rayDesired = rayStart.add(dir.scale(WAVE_RANGE));
        var block = level.clip(new ClipContext(rayStart, rayDesired, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, c.player));
        Vec3 rayEnd = block.getType() == HitResult.Type.MISS ? rayDesired : block.getLocation();
        Vec3 groundEnd = new Vec3(rayEnd.x, origin.y, rayEnd.z);
        double length = origin.distanceTo(groundEnd);

        float dmg = DAMAGE.value(c);
        Set<UUID> hit = new HashSet<>();
        if (SkillTargets.enemy(c.player, h.target())) {
            hit.add(h.target().getUUID());
            c.damage(h.target(), dmg, DAMAGE.kind(), false);
        }
        AABB search = new AABB(origin, groundEnd).inflate(WAVE_HALF_WIDTH + 0.5, 2.2, WAVE_HALF_WIDTH + 0.5);
        for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, search,
                e -> !hit.contains(e.getUUID()) && SkillTargets.enemy(c.player, e))) {
            Vec3 rel = target.position().subtract(origin);
            double along = rel.x * dir.x + rel.z * dir.z;
            if (along < -0.5 || along > length + 0.5 || Math.abs(rel.y) > 2.2) continue;
            double side = Math.abs(rel.x * (-dir.z) + rel.z * dir.x);
            if (side > WAVE_HALF_WIDTH + target.getBbWidth() * 0.4) continue;
            if (level.clip(new ClipContext(rayStart, target.getBoundingBox().getCenter(),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, c.player)).getType() != HitResult.Type.MISS) {
                continue;
            }
            if (hit.add(target.getUUID())) {
                c.damage(target, dmg, DAMAGE.kind(), false);
            }
        }

        AbilityVisuals.beam(c, rayStart, rayEnd, .24);
        AbilityVisuals.arc(c, origin, Math.min(4.0, length), 75);

        Vec3 desiredEmbed = h.target().position().add(dir.scale(BEHIND_OFFSET));
        EmbeddedSwords.embed(c.player, desiredEmbed, h.target().position());
    }

    @Override public void tickPassive(Cast c) {
        int stacks = c.memory().count;
        if (c.data.getSwordQi() != stacks) {
            c.data.setSwordQi(stacks);
        }
        SwordVisuals.passiveBlades(c, EmbeddedSwords.count(c.player));
    }

    @Override public void release(Cast c) {}
}
