package com.myriad.client.input;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.InputConstants.Key;
import com.myriad.MyriadClient;
import com.myriad.client.state.ClientPreferences.Option;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Vanilla owns both bindings. Never infer consent to replace an old zoom key from a missing line. */
public final class TacticalMapKeys {
    private static final Key M = InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_M);
    private static boolean offered;

    private TacticalMapKeys() {}

    public static void registerDefaults() {
        var file = FabricLoader.getInstance().getGameDir().resolve("options.txt");
        if (!Files.exists(file)) return;
        try {
            var lines = Files.readAllLines(file);
            if ((lines.contains("key_key.myriad.map_zoom:" + M.getName())
                    || lines.contains("key_key.myriad.map_zoom:" + InputConstants.UNKNOWN.getName()))
                    && lines.stream().noneMatch(s -> s.startsWith("key_key.myriad.tactical_map:"))) {
                MyriadClient.KEY_TACTICAL_MAP.setKey(InputConstants.UNKNOWN);
            }
        } catch (IOException error) {
            com.mojang.logging.LogUtils.getLogger().warn("Cannot inspect legacy map keys", error);
        }
    }

    public static KeyMapping conflict(Options options, Key key, boolean replacingZoom) {
        if (key.equals(InputConstants.UNKNOWN)) return null;
        for (var binding : options.keyMappings) {
            if (binding == MyriadClient.KEY_TACTICAL_MAP || replacingZoom && binding == BattleControls.MAP) continue;
            if (binding.matches(key) && !Arrays.asList(options.debugKeys).contains(binding)) return binding;
        }
        return null;
    }

    public static boolean legacy() {
        return MyriadClient.KEY_TACTICAL_MAP.isUnbound() && BattleControls.MAP.matches(M);
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("myriad.options.map_" + key, args);
    }

    public static Component warning(Options options) {
        var key = legacy() ? M : KeyMappingHelper.getBoundKeyOf(MyriadClient.KEY_TACTICAL_MAP);
        var other = conflict(options, key, legacy());
        if (other == null) return null;
        var next = TacticalMapInput.recommend(options);
        return text("conflict", key.getDisplayName(), Component.translatable(other.getName()),
                next == null ? Component.translatable("myriad.options.manual") : next.getDisplayName());
    }

    public static void offerOnce(Screen parent) {
        if (offered || !TacticalMapInput.enabled() || Option.MAP_OFFERED.on()
                || Boolean.getBoolean("myriad.acceptance") && !Boolean.getBoolean("myriad.showHints")) return;
        if (legacy() || warning(Minecraft.getInstance().options) != null) prompt(parent);
    }

    public static void prompt(Screen parent) {
        var mc = Minecraft.getInstance();
        var warning = warning(mc.options);
        boolean upgrade = legacy() && warning == null;
        Key key = upgrade ? M : TacticalMapInput.recommend(mc.options);
        var previous = KeyMappingHelper.getBoundKeyOf(MyriadClient.KEY_TACTICAL_MAP);
        offered = true;
        mc.gui.setScreen(new ConfirmScreen(yes -> {
            if (yes && key != null && previous.equals(KeyMappingHelper.getBoundKeyOf(MyriadClient.KEY_TACTICAL_MAP))
                    && (!upgrade || legacy()) && conflict(mc.options, key, upgrade) == null) {
                if (upgrade) BattleControls.MAP.setKey(InputConstants.UNKNOWN);
                MyriadClient.KEY_TACTICAL_MAP.setKey(key);
                KeyMapping.resetMapping();
                mc.options.save();
            }
            Option.MAP_OFFERED.set(1);
            mc.gui.setScreen(yes && key == null
                    ? new net.minecraft.client.gui.screens.options.controls.KeyBindsScreen(parent, mc.options) : parent);
        }, text("title"), warning == null ? text("upgrade_hint") : warning,
                upgrade ? text("upgrade") : key == null ? Component.translatable("myriad.options.manual")
                        : Component.translatable("myriad.options.recommend_map", key.getDisplayName()),
                text(upgrade ? "keep" : "unchanged")));
    }
}
