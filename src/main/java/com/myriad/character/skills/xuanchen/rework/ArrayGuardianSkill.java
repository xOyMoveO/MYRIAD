package com.myriad.character.skills.xuanchen.rework;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.rework.FirstGroupSkills;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** P-A 灵枢守护：施法或友军穿门时，为 12 格内或任一墨门出口 8 格内生命比例最低的友方英雄提供 3 秒护盾；穿门命中缩短内置冷却 3 秒。 */
public final class ArrayGuardianSkill extends AbilitySkill {
    public static final double ALLY_RANGE = 12.0;
    public static final double PORTAL_ALLY_RANGE = 8.0;
    public static final int SHIELD_TICKS = 60;
    public static final int INTERNAL_COOLDOWN = 200;
    public static final int PORTAL_HIT_ICD_REDUCE_TICKS = 60;

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "allyRange", ALLY_RANGE,
                "portalAllyRange", PORTAL_ALLY_RANGE,
                "shieldSeconds", SHIELD_TICKS / 20.0,
                "procSeconds", INTERNAL_COOLDOWN / 20.0,
                "portalHitReduceSeconds", PORTAL_HIT_ICD_REDUCE_TICKS / 20.0);
    }

    private static final SupportAmount SHIELD =
            new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 40, 18, 0.25f);

    @Override public List<SupportAmount> supportAmounts() { return List.of(SHIELD); }

    public ArrayGuardianSkill(Definition definition) {
        super(definition);
    }

    @Override
    public void onCast(Cast released) {
        triggerShield(AbilityRuntime.context(released.player, this));
    }

    /** 友军英雄穿行「墨门」时调用，若 P-A 就绪则触发护盾。 */
    public static void onPortalTravel(ServerPlayer owner) {
        if (owner == null) return;
        PlayerData data = PlayerDataProvider.get(owner);
        var selected = FirstGroupSkills.selected(data.getCharacterId(), 0, data.getSkillLevels());
        if (selected instanceof ArrayGuardianSkill pa && data.skillLevel(pa.getId()) > 0) {
            triggerShield(AbilityRuntime.context(owner, pa));
        }
    }

    private static void triggerShield(Cast c) {
        var m = c.memory();
        if (m.cooldown > c.now()) return;
        Set<ServerPlayer> candidates = new LinkedHashSet<>(c.allies(c.player.position(), ALLY_RANGE));
        for (Vec3 endpoint : InkPortals.activeEndpoints(c.player)) {
            candidates.addAll(InkPortals.alliesVisibleFrom(c, endpoint, PORTAL_ALLY_RANGE));
        }
        ServerPlayer target = candidates.stream()
                .filter(p -> p != c.player)
                .min(Comparator.comparingDouble(p -> p.getHealth() / p.getMaxHealth()))
                .orElse(c.player);
        m.cooldown = c.now() + INTERNAL_COOLDOWN;
        c.data.setBuff(InkPortals.BUFF_PA_CD, INTERNAL_COOLDOWN);
        PlayerDataProvider.syncToClient(c.player);
        c.shield(target, SHIELD.value(c), SHIELD_TICKS, () -> InkVisuals.deliver(c, target, 0.48));
    }

    @Override
    public void onHit(AbilityRuntime.Hit h) {
        if (h.basic() || !InkPortals.isCurrentHitPortaled()) return;
        Cast c = AbilityRuntime.context(h.player(), this);
        if (!c.hero(h.target())) return;
        var m = c.memory();
        if (m.cooldown <= c.now()) return;
        int castToken = AbilityRuntime.sourceCast();
        if (castToken != 0) {
            if (m.castTokens == null) m.castTokens = new HashSet<>();
            if (m.castTokens.size() > 16) m.castTokens.clear();
            if (!m.castTokens.add(castToken)) return;
        }
        m.cooldown = Math.max(c.now(), m.cooldown - PORTAL_HIT_ICD_REDUCE_TICKS);
        int remaining = (int) Math.max(0L, m.cooldown - c.now());
        c.data.setBuff(InkPortals.BUFF_PA_CD, remaining);
        PlayerDataProvider.syncToClient(c.player);
    }

    @Override public void release(Cast cast) {} // Passive: event hooks above own the effect.
}
