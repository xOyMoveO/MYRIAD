package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilitySkill;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import net.minecraft.server.level.ServerPlayer;

public final class CenduRework {
    public static final String ID = "cendu";
    public static final int INITIAL_HEALTH = 680;
    public static final int HEALTH_PER_LEVEL = 96;

    private CenduRework() {}

    public static boolean holdsSpear(ServerPlayer player) {
        return ID.equals(PlayerDataProvider.get(player).getCharacterId())
                && player.getMainHandItem().is(ModItems.LIANGCHAO_SPEAR.get());
    }

    public static AbilitySkill bind(AbilitySkill.Definition definition) {
        return switch (definition.index()) {
            case 0 -> new KeepDistance(definition);
            case 1 -> new BraceShore(definition);
            case 2 -> new MeasureTide(definition);
            case 3 -> new YieldShore(definition);
            case 4 -> new BridgeGuard(definition);
            case 5 -> new SidestepThrust(definition);
            case 6 -> new CloseCrossing(definition);
            case 7 -> new BreakTide(definition);
            default -> throw new IllegalArgumentException("Unknown Cendu candidate " + definition.index());
        };
    }
}
