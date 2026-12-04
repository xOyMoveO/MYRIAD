package com.myriad.character.skills.luoxia;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityRuntime.Hit;
import com.myriad.character.rework.FirstGroupSkills;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.Map;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;

final class ChaseDusk extends LuoxiaSkill {
    static final int DURATION_TICKS = 80;
    private static final int SWEET_SPOT_STACKS = 2;
    private static final Identifier ATTACK_SPEED_MODIFIER =
            Identifier.fromNamespaceAndPath("myriad", "luoxia_chase_dusk_as");

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("max_stacks", maxStacks(rank), "stack_ticks", DURATION_TICKS,
                "speed_per_stack", attackSpeedPerStack(rank), "sweet_spot_stacks", SWEET_SPOT_STACKS);
    }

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
        int gain = LuoxiaBow.currentShot().sweetSpot() ? SWEET_SPOT_STACKS : 1;
        if (mem.until > now && targetId.equals(mem.target)) {
            mem.count = Math.min(cap, mem.count + gain);
        } else {
            mem.target = targetId;
            mem.count = Math.min(cap, gain);
        }
        mem.until = now + DURATION_TICKS;
        syncState(c.player, mem.count, c.rank, DURATION_TICKS);
        LuoxiaBow.refreshChain(c.player, DURATION_TICKS);
    }

    static void grantSingleStack(ServerPlayer player) {
        if (player == null || !LuoxiaRework.ID.equals(PlayerDataProvider.get(player).getCharacterId())) return;
        int passiveRank = LuoxiaRework.rank(player, 0);
        if (passiveRank > 0) {
            Cast c = AbilityRuntime.context(player, FirstGroupSkills.node(LuoxiaRework.ID, 0));
            var mem = c.memory("chase");
            long now = c.now();
            int cap = maxStacks(c.rank);
            mem.count = mem.until > now ? Math.min(cap, mem.count + 1) : 1;
            mem.until = now + DURATION_TICKS;
            syncState(player, mem.count, c.rank, DURATION_TICKS);
            LuoxiaBow.refreshChain(player, DURATION_TICKS);
            return;
        }
        LuoxiaBow.grantTempAttackSpeed(player, .15, DURATION_TICKS);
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

    private static void syncState(ServerPlayer player, int stacks, int rank, int ticks) {
        applyAttackSpeed(player, stacks * attackSpeedPerStack(rank));
        PlayerData data = PlayerDataProvider.get(player);
        data.setBuff("g1_luoxia_chase_stacks", stacks);
        data.setBuff("g1_luoxia_chase_ticks", ticks);
    }

    static void clear(ServerPlayer player) {
        var attr = player.getAttribute(ModAttributes.ATTACK_SPEED);
        if (attr != null) attr.removeModifier(ATTACK_SPEED_MODIFIER);
        PlayerData data = PlayerDataProvider.get(player);
        data.setBuff("g1_luoxia_chase_stacks", 0);
        data.setBuff("g1_luoxia_chase_ticks", 0);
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
