package com.myriad.character.skills.luoxia;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityRuntime.Hit;
import com.myriad.registry.ModAttributes;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;

final class ChaseDusk extends LuoxiaSkill {
    static final int DURATION_TICKS = 80;
    private static final Identifier ATTACK_SPEED_MODIFIER =
            Identifier.fromNamespaceAndPath("myriad", "luoxia_chase_dusk_as");

    ChaseDusk(Definition definition) { super(definition); }

    static int maxStacks(int rank) {
        return 3 + (Math.clamp(rank, 1, 5) - 1) / 2;
    }

    static double attackSpeedPerStack(int rank) {
        return .15 + .05 * (Math.clamp(rank, 1, 5) - 1);
    }

    @Override public void release(Cast c) {}

    @Override public void onHit(Hit hit) {
        if (!hit.basic()) return;
        Cast c = hit.passiveContext();
        if (c == null || hit.target() == null) return;
        var mem = c.memory("chase");
        long now = c.now();
        var targetId = hit.target().getUUID();
        int cap = maxStacks(c.rank);
        if (mem.until > now && targetId.equals(mem.target)) {
            mem.count = Math.min(cap, mem.count + 1);
        } else {
            mem.target = targetId;
            mem.count = 1;
        }
        mem.until = now + DURATION_TICKS;
        applyAttackSpeed(c.player, mem.count * attackSpeedPerStack(c.rank));
        LuoxiaBow.refreshChain(c.player, DURATION_TICKS);
    }

    @Override public void tickPassive(Cast c) {
        var mem = c.memory("chase");
        if (mem.count <= 0) return;
        if (c.now() >= mem.until) {
            mem.count = 0;
            mem.target = null;
            mem.until = 0;
            clear(c.player);
            LuoxiaBow.refreshChain(c.player, 0);
            return;
        }
        mem.count = Math.min(mem.count, maxStacks(c.rank));
        applyAttackSpeed(c.player, mem.count * attackSpeedPerStack(c.rank));
    }

    static void clear(ServerPlayer player) {
        var attr = player.getAttribute(ModAttributes.ATTACK_SPEED);
        if (attr != null) attr.removeModifier(ATTACK_SPEED_MODIFIER);
    }

    private static void applyAttackSpeed(ServerPlayer player, double bonus) {
        var attr = player.getAttribute(ModAttributes.ATTACK_SPEED);
        if (attr == null) return;
        if (bonus <= 0) {
            attr.removeModifier(ATTACK_SPEED_MODIFIER);
            return;
        }
        var current = attr.getModifier(ATTACK_SPEED_MODIFIER);
        if (current == null || Math.abs(current.amount() - bonus) >= 1E-9) {
            attr.addOrUpdateTransientModifier(new AttributeModifier(
                    ATTACK_SPEED_MODIFIER, bonus, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
    }
}
