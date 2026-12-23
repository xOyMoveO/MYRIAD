package com.myriad.client;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.character.skills.lingyuan.EmbeddedSwords;
import com.myriad.character.skills.rivet.StationArmor;
import com.myriad.character.skills.shuo.ShuoWeaponState;
import com.myriad.character.skills.tianxing.ThunderCircuit;
import com.myriad.character.skills.yingxiao.DeathMark;
import com.myriad.character.skills.yingxiao.ShadowClones;
import com.myriad.character.skills.yunsheng.CovenantLink;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.CameraType;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Opt-in real in-game third-person screenshot showcase for Chixiao, Tianxing, Lingyuan, and Hanze cosmetics. */
public final class HeroGarbCaptureChecks implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext client) {
        if (!Boolean.getBoolean("myriad.heroGarbCapture")) return;
        try (var world = client.worldBuilder().setUseConsistentSettings(true).create()) {
            var server = world.getServer();
            var origin = server.computeOnServer(mc -> {
                var p = mc.getPlayerList().getPlayers().getFirst();
                var floor = BlockPos.containing(p.getX(), 200, p.getZ());
                for (int x = -10; x <= 10; x++) {
                    for (int z = -10; z <= 10; z++) {
                        boolean border = Math.abs(x) == 10 || Math.abs(z) == 10;
                        mc.overworld().setBlockAndUpdate(floor.offset(x, 0, z),
                                (border ? Blocks.POLISHED_ANDESITE : Blocks.STONE_BRICKS).defaultBlockState());
                    }
                }
                ModState.setEnabled(true);
                TrainingMode.setEnabled(true);
                var at = Vec3.atBottomCenterOf(floor.above());
                p.teleportTo(at.x, at.y, at.z);
                return at;
            });

            client.runOnClient(mc -> {
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
                mc.gui.hud.getChat().clearMessages(true);
            });

            // 1. CHIXIAO (破军·赤霄)
            equipHero(client, server, origin, CharacterType.CHIXIAO, "chixiao", ModItems.CHIXIAO_BLADE.get(),
                    new int[]{0, 2, 3, 4, 7});
            server.runOnServer(mc -> {
                ServerPlayer p = mc.getPlayerList().getPlayers().getFirst();
                ChixiaoValor.setValor(p, 100);
                PlayerDataProvider.syncToClient(p);
            });
            client.waitTicks(8);
            shot(client, CameraType.THIRD_PERSON_BACK, 0f, 10f, "garb-chixiao-back");
            shot(client, CameraType.THIRD_PERSON_FRONT, 0f, 8f, "garb-chixiao-front");
            server.runOnServer(mc -> {
                ServerPlayer p = mc.getPlayerList().getPlayers().getFirst();
                SkillSystem.cast(p, CharacterType.SLOT_R);
            });
            client.waitTicks(10);
            shot(client, CameraType.THIRD_PERSON_BACK, 18f, 12f, "garb-chixiao-ult");

            // 2. TIANXING (雷部·天刑)
            equipHero(client, server, origin, CharacterType.TIANXING, "tianxing", ModItems.LEITINGJIAN.get(),
                    new int[]{1, 2, 3, 4, 6});
            client.waitTicks(8);
            shot(client, CameraType.THIRD_PERSON_BACK, 0f, 10f, "garb-tianxing-back");
            shot(client, CameraType.THIRD_PERSON_FRONT, 0f, 8f, "garb-tianxing-front");
            server.runOnServer(mc -> {
                ServerPlayer p = mc.getPlayerList().getPlayers().getFirst();
                var data = PlayerDataProvider.get(p);
                data.setBuff(ThunderCircuit.WEDGE_COUNTER_KEY, 2);
                data.setBuff("g1_tianxing_pb", 80);
                PlayerDataProvider.syncToClient(p);
                SkillSystem.cast(p, CharacterType.SLOT_E);
            });
            client.waitTicks(10);
            shot(client, CameraType.THIRD_PERSON_BACK, 16f, 12f, "garb-tianxing-skill");

            // 3. LINGYUAN (御剑·凌渊)
            equipHero(client, server, origin, CharacterType.LINGYUAN, "lingyuan", ModItems.LINGYUAN_SWORD.get(),
                    new int[]{1, 2, 3, 4, 6});
            client.waitTicks(8);
            shot(client, CameraType.THIRD_PERSON_BACK, 0f, 10f, "garb-lingyuan-back");
            shot(client, CameraType.THIRD_PERSON_FRONT, 0f, 8f, "garb-lingyuan-front");
            server.runOnServer(mc -> {
                ServerPlayer p = mc.getPlayerList().getPlayers().getFirst();
                var data = PlayerDataProvider.get(p);
                data.setFlyingSwords(6);
                data.setBuff(EmbeddedSwords.UA_CAP_KEY, 8);
                data.setBuff("g2_lingyuan_ua_recast", 80);
                data.setBuff("g2_lingyuan_pb_ready", 80);
                PlayerDataProvider.syncToClient(p);
            });
            client.waitTicks(10);
            shot(client, CameraType.THIRD_PERSON_BACK, 18f, 12f, "garb-lingyuan-ult");
            server.runOnServer(mc -> {
                ServerPlayer p = mc.getPlayerList().getPlayers().getFirst();
                var data = PlayerDataProvider.get(p);
                data.setBuff(EmbeddedSwords.UA_CAP_KEY, 0);
                data.setBuff("g2_lingyuan_ua_recast", 0);
                ModShieldSystem.grant(p, "garb_preview_ly", 200f, 80);
                PlayerDataProvider.syncToClient(p);
            });
            client.waitTicks(8);
            shot(client, CameraType.THIRD_PERSON_BACK, -18f, 12f, "garb-lingyuan-mantle");

            // 4. HANZE (霜部·寒泽)
            equipHero(client, server, origin, CharacterType.HANZE, "hanze", ModItems.SHUANGBING.get(),
                    new int[]{1, 2, 3, 4, 7});
            client.waitTicks(8);
            shot(client, CameraType.THIRD_PERSON_BACK, 0f, 10f, "garb-hanze-back");
            shot(client, CameraType.THIRD_PERSON_FRONT, 0f, 8f, "garb-hanze-front");
            server.runOnServer(mc -> {
                ServerPlayer p = mc.getPlayerList().getPlayers().getFirst();
                var data = PlayerDataProvider.get(p);
                data.setBuff(IceBarriers.BUFF_BASTION, 100);
                data.setBuff("g2_hanze_ua_recast", 100);
                ModShieldSystem.grant(p, "garb_preview_hz", 240f, 100);
                PlayerDataProvider.syncToClient(p);
            });
            client.waitTicks(10);
            shot(client, CameraType.THIRD_PERSON_BACK, 18f, 12f, "garb-hanze-skill");

            // 5. YUNSHENG (灵契·云笙) — third-person dynamic cranes/sash + first-person bell inspect
            equipHero(client, server, origin, CharacterType.YUNSHENG, "yunsheng", ModItems.YUNSHENG_BELL.get(),
                    new int[]{0, 2, 3, 4, 6});
            client.waitTicks(8);
            shot(client, CameraType.THIRD_PERSON_BACK, 0f, 10f, "garb-yunsheng-back");
            shot(client, CameraType.THIRD_PERSON_FRONT, 0f, 8f, "garb-yunsheng-front");
            server.runOnServer(mc -> {
                ServerPlayer p = mc.getPlayerList().getPlayers().getFirst();
                var data = PlayerDataProvider.get(p);
                data.setBuff(CovenantLink.BUFF_STATE, CovenantLink.STATE_LINKED);
                data.setBuff(CovenantLink.BUFF_BEACON, 100);
                data.setBuff(CovenantLink.BUFF_UB_RECAST, 100);
                ModShieldSystem.grant(p, "garb_preview_ys", 180f, 100);
                PlayerDataProvider.syncToClient(p);
            });
            client.waitTicks(10);
            shot(client, CameraType.THIRD_PERSON_BACK, 18f, 12f, "garb-yunsheng-skill");

            // 6. SHUO (居合·朔) — third-person iaido collar/crescent/haori + drawn full-gauge ult state
            equipHero(client, server, origin, CharacterType.SHUO, "shuo", ModItems.SHUO_SWORD.get(),
                    new int[]{0, 2, 3, 4, 6});
            client.waitTicks(8);
            shot(client, CameraType.THIRD_PERSON_BACK, 0f, 10f, "garb-shuo-back");
            shot(client, CameraType.THIRD_PERSON_FRONT, 0f, 8f, "garb-shuo-front");
            server.runOnServer(mc -> {
                ServerPlayer p = mc.getPlayerList().getPlayers().getFirst();
                ShuoWeaponState.set(p.getMainHandItem(), true);
                PlayerDataProvider.syncToClient(p);
            });
            client.runOnClient(mc -> {
                if (mc.player != null && mc.level != null) {
                    com.myriad.client.render.HeroGarbMotion.receiveVfx(
                            new com.myriad.network.payload.AbilityVfxPayload(
                                    mc.player.getId(), -1, com.myriad.client.render.HeroGarbMotion.THEME_SHUO, 6,
                                    com.myriad.character.ability.AbilityVfxGeometry.ARC,
                                    mc.player.position(), mc.player.position(), 2.0f, 0f, 60,
                                    mc.level.getGameTime(), false));
                }
            });
            client.waitTicks(8);
            shot(client, CameraType.THIRD_PERSON_BACK, 18f, 12f, "garb-shuo-skill");

            // 7. RIVET (铆钉) — third-person goggles/hydraulic exo-pack/coils + fortified hold overload
            equipHero(client, server, origin, CharacterType.RIVET, "rivet", ModItems.RIVET_HAMMER.get(),
                    new int[]{0, 2, 3, 4, 6});
            client.waitTicks(8);
            shot(client, CameraType.THIRD_PERSON_BACK, 0f, 10f, "garb-rivet-back");
            shot(client, CameraType.THIRD_PERSON_FRONT, 0f, 8f, "garb-rivet-front");
            server.runOnServer(mc -> {
                ServerPlayer p = mc.getPlayerList().getPlayers().getFirst();
                var data = PlayerDataProvider.get(p);
                data.setBuff("g1_rivet_anchor_active", 1);
                data.setBuff("g1_rivet_towing", 1);
                data.setBuff("g1_rivet_hold_ticks", 100);
                data.setBuff("g1_rivet_rhythm", 80);
                data.setBuff(StationArmor.Display.KEY, 1504);
                ModShieldSystem.grant(p, "garb_preview_rv", 260f, 100);
                PlayerDataProvider.syncToClient(p);
            });
            client.waitTicks(10);
            shot(client, CameraType.THIRD_PERSON_BACK, 18f, 12f, "garb-rivet-skill");

            // 8. YINGXIAO (夜影) — third-person charcoal hood/cloak/crest + clones/death-mark state
            equipHero(client, server, origin, CharacterType.YINGXIAO, "yingxiao", ModItems.YINGCI.get(),
                    new int[]{0, 2, 3, 4, 6});
            client.waitTicks(8);
            shot(client, CameraType.THIRD_PERSON_BACK, 0f, 10f, "garb-yingxiao-back");
            shot(client, CameraType.THIRD_PERSON_FRONT, 0f, 8f, "garb-yingxiao-front");
            server.runOnServer(mc -> {
                ServerPlayer p = mc.getPlayerList().getPlayers().getFirst();
                var data = PlayerDataProvider.get(p);
                data.setBuff(ShadowClones.BUFF_COUNT, 2);
                data.setBuff(ShadowClones.BUFF_CAP, 2);
                data.setBuff(DeathMark.BUFF_TTL, 100);
                data.setBuff(DeathMark.BUFF_BACKSTAB, 1);
                data.setBuff("g1_yingxiao_ua_recast", 100);
                data.setBuff("g1_yingxiao_ub", 80);
                PlayerDataProvider.syncToClient(p);
            });
            client.runOnClient(mc -> {
                if (mc.player != null && mc.level != null) {
                    com.myriad.client.render.HeroGarbMotion.receiveVfx(
                            new com.myriad.network.payload.AbilityVfxPayload(
                                    mc.player.getId(), -1, com.myriad.client.render.HeroGarbMotion.THEME_YINGXIAO, 6,
                                    com.myriad.character.ability.AbilityVfxGeometry.ARC,
                                    mc.player.position(), mc.player.position(), 2.0f, 0f, 60,
                                    mc.level.getGameTime(), false));
                }
            });
            client.waitTicks(8);
            shot(client, CameraType.THIRD_PERSON_BACK, 18f, 12f, "garb-yingxiao-skill");

            System.out.println("[MYRIAD-HERO-GARB-CAPTURE] Captured all hero garb showcase screenshots");
        }
    }

    private static void equipHero(
            ClientGameTestContext client,
            net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
            Vec3 origin, CharacterType type, String id, Item weapon, int[] skillIndices) {
        server.runOnServer(mc -> {
            ServerPlayer p = mc.getPlayerList().getPlayers().getFirst();
            ModShieldSystem.consume(p, 99999f);
            p.teleportTo(origin.x, origin.y, origin.z);
            PlayerDataProvider.chooseCharacter(p, type);
            var data = PlayerDataProvider.get(p);
            for (int idx : skillIndices) {
                data.setSkillLevel(FirstGroupSkills.node(id, idx).getId(), 1);
            }
            PlayerDataProvider.syncToClient(p);
        });
        client.waitFor(mc -> mc.player != null && ClientDataHolder.modEnabled()
                && id.equals(ClientDataHolder.characterId())
                && mc.player.getMainHandItem().is(weapon), 200);
    }

    private static void shot(ClientGameTestContext client, CameraType cam, float yaw, float pitch, String name) {
        client.runOnClient(mc -> {
            mc.options.setCameraType(cam);
            mc.player.setYRot(yaw);
            mc.player.setYHeadRot(yaw);
            mc.player.yBodyRot = yaw;
            mc.player.setXRot(pitch);
        });
        client.waitTicks(6);
        client.takeScreenshot(name);
    }
}
