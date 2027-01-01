package com.myriad.character.skills.luoxia;

import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.FirstGroupSkills;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import net.minecraft.server.level.ServerPlayer;

public final class LuoxiaRework {
    public static final String ID = "luoxia";
    public static final double STEADY_RANGE = SteadyDusk.RANGE;
    public static final double SLANT_STEP_RANGE = SlantStep.SLIDE_RANGE;
    public static final double DUSK_MARK_SPEED = DuskMark.ARROW_SPEED;
    public static final double FEATHER_BURST_SPEED = FeatherBurst.ARROW_SPEED;
    public static final double LAST_SUN_SPEED = LastSun.BASE_FLIGHT_SPEED;
    public static final double THOUSAND_FEATHERS_SPEED = ThousandFeathers.ARROW_SPEED;
    public static final double SUNSET_LINE_SPEED = SunsetLine.ARROW_SPEED;
    private LuoxiaRework() {}

    public static AbilitySkill bind(AbilitySkill.Definition definition) {
        return switch (definition.index()) {
            case 0 -> new ChaseDusk(definition);
            case 1 -> new SteadyDusk(definition);
            case 2 -> new DuskMark(definition);
            case 3 -> new SlantStep(definition);
            case 4 -> new FeatherBurst(definition);
            case 5 -> new LastSun(definition);
            case 6 -> new ThousandFeathers(definition);
            case 7 -> new SunsetLine(definition);
            default -> throw new IllegalArgumentException("Unknown Luoxia candidate " + definition.index());
        };
    }

    public static boolean holdsBow(ServerPlayer p) {
        return ID.equals(PlayerDataProvider.get(p).getCharacterId()) && p.getMainHandItem().is(ModItems.GUIXIA_BOW.get());
    }

    static int rank(ServerPlayer p, int index) {
        return PlayerDataProvider.get(p).skillLevel(FirstGroupSkills.node(ID, index).getId());
    }
}
