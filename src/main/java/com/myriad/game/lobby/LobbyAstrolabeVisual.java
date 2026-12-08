package com.myriad.game.lobby;

import com.mojang.math.Transformation;
import com.myriad.registry.ModItems;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Brightness;
import net.minecraft.world.entity.Display.BillboardConstraints;
import net.minecraft.world.entity.Display.ItemDisplay;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Spawns the custom Blockbench "万象枢" astrolabe centerpiece ItemDisplay in myriad:lobby. */
public final class LobbyAstrolabeVisual {
    /**
     * Item model spans 17 px vertically (-0.5..16.5 around Y=8.0), so scale 4.2F gives a ~4.46-block
     * centerpiece centered at ASTROLABE_VISUAL_POS (Y=68.5): lower tip hovers cleanly above the
     * glowing teal lens at (0, 65, 0), while upper crown stays below ASTROLABE_HOLOGRAM_POS (Y=71.5).
     */
    public static final float SCALE = 4.2F;

    private static boolean initialized;

    private LobbyAstrolabeVisual() {}

    public static void initialize() {
        if (initialized) return;
        initialized = true;
        LobbyEntities.setAstrolabeVisualSpawner(LobbyAstrolabeVisual::spawn);
    }

    public static Entity spawn(ServerLevel level) {
        ItemDisplay display = EntityTypes.ITEM_DISPLAY.create(level, EntitySpawnReason.MOB_SUMMONED);
        if (display == null) return null;
        display.getSlot(0).set(new ItemStack(ModItems.LOBBY_ASTROLABE.get()));
        display.setItemTransform(ItemDisplayContext.FIXED);
        display.setBillboardConstraints(BillboardConstraints.FIXED);
        display.setTransformation(new Transformation(
                new Vector3f(0.0F, 0.0F, 0.0F),
                new Quaternionf(),
                new Vector3f(SCALE, SCALE, SCALE),
                new Quaternionf()));
        display.setBrightnessOverride(Brightness.FULL_BRIGHT);
        display.setGlowColorOverride(0xFF7BE7FF);
        display.setWidth(6.5F);
        display.setHeight(6.5F);
        display.setViewRange(4.0F);
        display.setPos(
                LobbyMap.ASTROLABE_VISUAL_POS.x,
                LobbyMap.ASTROLABE_VISUAL_POS.y,
                LobbyMap.ASTROLABE_VISUAL_POS.z);
        return display;
    }
}
