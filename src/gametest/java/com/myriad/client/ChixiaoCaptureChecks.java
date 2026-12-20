package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.SkillSystem;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.client.hud.CombatHudOverlay;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;

/** Opt-in, server-set Valor snapshots in the disposable training world. */
@SuppressWarnings("UnstableApiUsage")
final class ChixiaoCaptureChecks {
    private ChixiaoCaptureChecks() {}

    static void record(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
        var server = singleplayer.getServer();
        server.runOnServer(s -> {
            var player = s.getPlayerList().getPlayers().getFirst();
            CharacterActions.chooseCharacter(player, CharacterType.CHIXIAO);
            var data = PlayerDataProvider.get(player);
            data.setLevel(6);
            data.setSkillLevel("g2_chixiao_pa", 1);
            data.setSkillLevel("g2_chixiao_n1", 1);
            data.setSkillLevel("g2_chixiao_mb", 1);
            data.setSkillLevel("g2_chixiao_ub", 1);
            data.setMana(700);
            PlayerDataProvider.syncToClient(player);
        });
        context.waitFor(mc -> mc.player != null && "chixiao".equals(ClientDataHolder.characterId())
                && mc.player.getMainHandItem().is(ModItems.CHIXIAO_BLADE.get()));
        context.runOnClient(mc -> mc.setScreenAndShow(null));
        context.waitTicks(24);
        try {
            for (int valor : new int[]{49, 50, 99, 100}) {
                server.runOnServer(s -> ChixiaoValor.setValor(s.getPlayerList().getPlayers().getFirst(), valor));
                context.waitFor(mc -> ClientDataHolder.syncedCounter(ChixiaoValor.COUNTER_VALOR) == valor);
                for (var camera : new CameraType[]{CameraType.FIRST_PERSON, CameraType.THIRD_PERSON_FRONT}) {
                    context.runOnClient(mc -> {
                        mc.options.setCameraType(camera);
                        if (mc.gui.hud.isHidden() != (camera == CameraType.THIRD_PERSON_FRONT)) mc.gui.hud.toggle();
                    });
                    context.waitTicks(4);
                    context.takeScreenshot("chixiao-" + camera.name().toLowerCase(java.util.Locale.ROOT) + "-" + valor);
                }
            }
            context.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                mc.player.setXRot(32);
            });
            context.waitTicks(4);
            server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), CharacterType.SLOT_Q));
            context.waitTicks(2);
            context.takeScreenshot("chixiao-cleave-ready");
            context.waitTicks(4);
            context.takeScreenshot("chixiao-cleave");
            context.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                if (mc.gui.hud.isHidden()) mc.gui.hud.toggle();
                mc.player.setXRot(0);
            });
            context.waitTicks(24);
            server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), CharacterType.SLOT_R));
            context.waitTicks(10);
            context.runOnClient(mc -> {
                if (ClientDataHolder.syncedCounter(ChixiaoValor.COUNTER_UB_CLEAVES) != 4)
                    throw new AssertionError("Missing War Blade stacks");
            });
            context.takeScreenshot("chixiao-war-blade");
            server.runOnServer(s -> SkillSystem.cast(s.getPlayerList().getPlayers().getFirst(), CharacterType.SLOT_E));
            context.waitTicks(6);
            context.runOnClient(mc -> {
                var panel = CombatHudOverlay.preview(427, 239);
                var burst = CombatHudOverlay.label("chixiao_pa_burst", 100, 20, CombatHudOverlay.secondsWithUnit(59));
                if (mc.font.width(burst) > com.myriad.client.hud.CombatHudLayout.COMPACT_WIDTH - 16)
                    throw new AssertionError("Compact HUD truncates " + burst.getString());
                if (ClientDataHolder.buffTicks(ChixiaoValor.BUFF_UB_FORM) <= 0
                        || ClientDataHolder.buffTicks(ChixiaoValor.BUFF_PA_BURST) <= 0
                        || ClientDataHolder.syncedCounter(ChixiaoValor.COUNTER_LAST_VENT) != 100
                        || ClientDataHolder.syncedCounter(ChixiaoValor.COUNTER_LAST_RETAINED) != 20
                        || panel == null || panel.controlTop() - panel.roleTop() != 4 * 11)
                    throw new AssertionError("Expected Valor, cleaves, retained Valor with haste, and shield together");
            });
            context.takeScreenshot("chixiao-war-blade-vent");
        } finally {
            context.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                if (mc.gui.hud.isHidden()) mc.gui.hud.toggle();
                mc.player.setXRot(0);
            });
        }
    }
}
