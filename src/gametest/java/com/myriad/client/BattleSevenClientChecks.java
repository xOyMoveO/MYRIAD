package com.myriad.client;

import com.myriad.client.state.DeathRecapStore;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.arena.MapSystem;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.ModState;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.overlay.MatchTabOverlay;
import com.myriad.player.PlayerDataProvider;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Physical client, integrated server, and an isolated generated world. */
public final class BattleSevenClientChecks implements FabricClientGameTest {
    private static final boolean CAPTURE_LAYOUT = "1".equals(System.getenv("MYRIAD_HUD_LAYOUT_CAPTURE"));

    @Override public void runTest(ClientGameTestContext client) {
        if (System.getenv("MYRIAD_TRIAL_SMOKE") != null) return;
        if (Boolean.getBoolean("myriad.keyHintClientTest") || Boolean.getBoolean("myriad.minimapClientTest")
                || Boolean.getBoolean("myriad.fenjueClientTest")
                || Boolean.getBoolean("myriad.cenduClientTest")) return;
        try (var world = client.worldBuilder().setUseConsistentSettings(true).create()) {
            var server = world.getServer();
            Vec3 origin = server.computeOnServer(BattleSevenClientChecks::setup);
            client.waitFor(mc -> mc.player != null && mc.player.position().distanceToSqr(origin) < .1
                    && ClientDataHolder.phase() == GameManager.Phase.PLAYING
                    && MatchTabOverlay.players().stream().anyMatch(row -> row.respawnTick() >= 0));
            client.runOnClient(mc -> mc.options.hideLightningFlash().set(true));
            client.getInput().holdKey(options -> options.keyPlayerList);
            client.waitFor(mc -> MatchTabOverlay.active());
            client.takeScreenshot("battle-seven-tab");
            client.getInput().resizeWindow(480, 320);
            client.waitTicks(3);
            client.takeScreenshot("battle-seven-tab-narrow");
            client.getInput().releaseKey(options -> options.keyPlayerList);
            client.getInput().resizeWindow(854, 480);

            // A natural food pulse between two frames can replace the exact 200 or 50 HP snapshot.
            // Limit the freeze to the two HUD captures in this disposable world.
            var regeneration = server.computeOnServer(mc -> {
                var rules = mc.overworld().getGameRules();
                boolean prior = rules.get(GameRules.NATURAL_HEALTH_REGENERATION);
                rules.set(GameRules.NATURAL_HEALTH_REGENERATION, false, mc);
                return prior;
            });
            try {
                server.runOnServer(mc -> setHealth(mc, 200));
                client.waitFor(mc -> ClientDataHolder.get() != null && ClientDataHolder.get().health() == 200);
                client.takeScreenshot("battle-seven-health-20");
                if (CAPTURE_LAYOUT) captureLayout(client, server);
                HudCostCapture.record(client);
                if (HudCostCapture.ENABLED) {
                    client.runOnClient(mc -> mc.gui.setScreen(new com.myriad.client.gui.lobby.HeroArchiveScreen(null)));
                    client.waitForScreen(com.myriad.client.gui.lobby.HeroArchiveScreen.class);
                    client.waitTicks(5);
                    client.takeScreenshot("hud-battle-archive");
                    client.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE);
                    client.waitFor(mc -> mc.gui.screen()==null, 60);
                }
                server.runOnServer(mc -> setHealth(mc, 50));
                client.waitFor(mc -> ClientDataHolder.get() != null && ClientDataHolder.get().health() == 50);
                client.takeScreenshot("battle-seven-health-5");
            } finally {
                server.runOnServer(mc -> mc.overworld().getGameRules().set(
                        GameRules.NATURAL_HEALTH_REGENERATION, regeneration, mc));
            }

            leap(client, server, origin, "fenjue", origin.add(0, 0, 14), false);
            leap(client, server, origin, "fenjue", origin.add(0, 0, 3), true);
            leap(client, server, origin, "chixiao", origin.add(0, 0, 12), false);
            leap(client, server, origin, "chixiao", origin.add(0, 0, 3), true);
            server.runOnServer(mc -> {
                var base = BlockPos.containing(origin);
                for (int x = -2; x <= 2; x++) for (int z = 6; z <= 10; z++)
                    mc.overworld().setBlockAndUpdate(base.offset(x, 0, z), Blocks.STONE.defaultBlockState());
            });
            leap(client, server, origin, "fenjue", origin.add(0, 1, 8), true);
            fallAndRespawn(client, server);
            server.runOnServer(mc -> GameManager.get().endMatch(null));
            client.waitFor(mc -> ClientDataHolder.phase() != GameManager.Phase.PLAYING
                    && MatchTabOverlay.players().stream().noneMatch(row -> row.respawnTick() >= 0));
            System.out.println("[MYRIAD-BATTLE-CLIENT] PASS: Tab, screen edges, short/full/uphill flights, actual void spectating, recap and state cleared on respawn and end");
        }
    }

    private static Vec3 setup(MinecraftServer server) {
        ServerPlayer p = server.getPlayerList().getPlayers().getFirst();
        BlockPos floor = BlockPos.containing(p.getX(), 289, p.getZ());
        for (int x = -5; x <= 5; x++) for (int z = -4; z <= 17; z++) {
            server.overworld().setBlockAndUpdate(floor.offset(x, 0, z), Blocks.STONE.defaultBlockState());
        }
        ModState.setEnabled(true);
        var snapshot = MatchProgress.JSON.toJsonTree(new GameManager()).getAsJsonObject();
        long now = server.overworld().getGameTime();
        snapshot.addProperty("phase", "PLAYING");
        snapshot.addProperty("matchStartTime", now);
        UUID offline = UUID.randomUUID();
        snapshot.getAsJsonObject("factions").addProperty(p.getUUID().toString(), Faction.GUARDIAN.getName());
        snapshot.getAsJsonObject("factions").addProperty(offline.toString(), Faction.DESTRUCTION.getName());
        snapshot.getAsJsonObject("queueNames").addProperty(offline.toString(), "给窄窗口测试的长角色名字");
        snapshot.getAsJsonObject("charPicks").addProperty("hanze", offline.toString());
        snapshot.getAsJsonArray("queueRoster").add(p.getUUID().toString());
        snapshot.getAsJsonArray("queueRoster").add(offline.toString());
        snapshot.getAsJsonArray("pickOrder").add(p.getUUID().toString());
        snapshot.getAsJsonArray("pickOrder").add(offline.toString());
        if (CAPTURE_LAYOUT) {
            var ally = new UUID(0, 81);
            snapshot.getAsJsonObject("factions").addProperty(ally.toString(), Faction.GUARDIAN.getName());
            snapshot.getAsJsonObject("queueNames").addProperty(ally.toString(), "Qinghe");
            snapshot.getAsJsonObject("charPicks").addProperty("yunsheng", ally.toString());
            snapshot.getAsJsonArray("queueRoster").add(ally.toString());
            snapshot.getAsJsonArray("pickOrder").add(ally.toString());
        }
        GameManager.restore(snapshot, server);
        var waiting = new com.google.gson.JsonObject();
        var row = new com.google.gson.JsonObject();
        row.addProperty("until", now + 1200);
        waiting.add(offline.toString(), row);
        HeroRespawnSystem.restore(waiting);
        PlayerDataProvider.get(p).setFaction(Faction.GUARDIAN);
        PlayerDataProvider.get(p).setCharacterId("fenjue");
        p.setGameMode(GameType.ADVENTURE);
        Vec3 origin = Vec3.atBottomCenterOf(floor.above());
        p.teleportTo(origin.x, origin.y, origin.z);
        setHealth(server, 200);
        return origin;
    }

    /** Real integrated-server snapshots, with an offline ally and a synthetic square arena. */
    private static void captureLayout(ClientGameTestContext client, TestServerContext server) {
        var input = client.getInput();
        int scale = client.computeOnClient(mc -> mc.options.guiScale().get());
        input.resizeWindow(1920, 1080);
        client.runOnClient(mc -> {
            mc.options.guiScale().set(3);
            mc.resizeGui();
        });
        server.runOnServer(mc -> {
            var player = mc.getPlayerList().getPlayers().getFirst();
            var floor = player.blockPosition();
            MapSystem.activate(new MapSystem.Layout(java.util.Map.of(
                    1, floor.offset(-48, 0, -48), 2, floor.offset(48, 0, -48),
                    3, floor.offset(48, 0, 48), 4, floor.offset(-48, 0, 48)), null));
            MapSystem.tick(mc.overworld());
            com.myriad.network.payload.TeamStatusPayload.sync(mc);
            var data = PlayerDataProvider.get(player);
            data.setCharacterId("tianxing");
            for (int i : new int[]{0, 2, 3, 4, 6}) data.setSkillLevel(FirstGroupSkills.node("tianxing", i).getId(), 1);
            data.setMana(150);
            setHealth(mc, 680);
        });
        client.waitFor(mc -> com.myriad.client.state.MinimapClientState.configured()
                && com.myriad.client.hud.TeamHudOverlay.visibleNow()
                && "tianxing".equals(ClientDataHolder.characterId()) && mc.gui.screen() == null, 100);
        client.waitTicks(6);
        client.takeScreenshot("layout-battle");
        client.runOnClient(mc -> mc.gui.setScreen(new com.myriad.client.gui.HudEditorScreen(null)));
        client.waitTicks(5);
        client.takeScreenshot("layout-editor");
        client.runOnClient(mc -> mc.gui.screen().onClose());
        input.resizeWindow(1280, 960);
        client.runOnClient(mc -> { mc.options.guiScale().set(4); mc.resizeGui(); });
        client.waitTicks(5);
        client.takeScreenshot("layout-small");
        server.runOnServer(mc -> {
            var player = mc.getPlayerList().getPlayers().getFirst();
            PlayerDataProvider.get(player).setCharacterId("fenjue");
            setHealth(mc, 200);
        });
        client.waitFor(mc -> "fenjue".equals(ClientDataHolder.characterId()), 60);
        client.waitTicks(4);
        client.takeScreenshot("layout-heat");
        client.runOnClient(mc -> { mc.options.guiScale().set(scale); mc.resizeGui(); });
        input.resizeWindow(854, 480);
    }

    private static void setHealth(MinecraftServer server, float health) {
        ServerPlayer p = server.getPlayerList().getPlayers().getFirst();
        p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000);
        var data = PlayerDataProvider.get(p);
        data.setModMaxHealth(1000);
        data.setModHealthInitialized(true);
        p.setHealth(health);
        PlayerDataProvider.syncToClient(p);
    }

    private static void leap(ClientGameTestContext client, TestServerContext server, Vec3 origin,
                             String role, Vec3 target, boolean aimAtGround) {
        server.runOnServer(mc -> {
            var p = mc.getPlayerList().getPlayers().getFirst();
            AbilityRuntime.clear(p);
            PlayerDataProvider.get(p).setCharacterId(role);
            p.teleportTo(origin.x, origin.y, origin.z);
            PlayerDataProvider.syncToClient(p);
        });
        client.waitFor(mc -> mc.player.position().distanceToSqr(origin) < .1 && role.equals(ClientDataHolder.characterId()));
        server.runOnServer(mc -> {
            var p = mc.getPlayerList().getPlayers().getFirst();
            var data = PlayerDataProvider.get(p);
            var skill = FirstGroupSkills.node(role, 6);
            data.setSkillLevel(skill.getId(), 1);
            data.setMana(1000);
            data.setCooldown(skill.getId(), 0);
            p.setYRot(0);
            p.setXRot(aimAtGround ? (float) Math.toDegrees(Math.atan2(p.getEyeY() - target.y, target.z - origin.z)) : 0);
            SkillSystem.cast(p, skill.slot());
            AbilityRuntime.confirm(p);
            if (!AbilityRuntime.moving(p)) throw new AssertionError(role + " confirmation did not start a leap");
        });
        var trace = new java.util.ArrayList<Vec3>();
        var camera = new java.util.ArrayList<Vec3>();
        client.waitFor(mc -> {
            trace.add(mc.player.position());
            camera.add(mc.gameRenderer.mainCamera().position());
            return mc.player.position().distanceToSqr(target) < .01;
        }, 70);
        for (int i = 1; i < trace.size(); i++) {
            if (trace.get(i).z < trace.get(i - 1).z - .01) throw new AssertionError(role + " moved backward during flight: " + trace);
        }
        Vec3 actual = server.computeOnServer(mc -> mc.getPlayerList().getPlayers().getFirst().position());
        if (actual.distanceToSqr(target) >= .01) throw new AssertionError(role + " server/client endpoint mismatch: " + actual);
        client.waitTicks(3);
        if (client.computeOnClient(mc -> mc.player.position().distanceToSqr(actual)) >= .02) {
            throw new AssertionError(role + " rubber-banded after the actual arrival");
        }
        System.out.println("[MYRIAD-BATTLE-CLIENT] " + role + " reached " + actual + " using " + trace.size() + " client samples");
        System.out.println("MYRIAD_LEAP_TRACE " + new com.google.gson.Gson().toJson(
                java.util.Map.of("role", role, "body", trace, "camera", camera, "serverEnd", actual)));
    }

    private static void fallAndRespawn(ClientGameTestContext client, TestServerContext server) {
        UUID local = server.computeOnServer(mc -> {
            var p = mc.getPlayerList().getPlayers().getFirst();
            p.setHealth(100);
            p.heal(30);
            com.myriad.player.ModShieldSystem.grant(p, "recap", 12, 30);
            p.damageCooldownTime = 0;
            com.myriad.combat.NpcCombat.environmentHit(p, 27, com.myriad.combat.DamageCalc.Kind.TRUE);
            p.setPos(p.getX(), p.level().getMinY() - 65, p.getZ());
            p.checkBelowWorld();
            return p.getUUID();
        });
        client.waitFor(mc -> mc.player.isSpectator() && MatchTabOverlay.players().stream()
                .anyMatch(row -> row.id().equals(local) && row.respawnTick() >= 0));
        client.waitFor(mc -> {
            var recap = com.myriad.client.state.DeathRecapStore.latest();
            return recap != null && "".equals(recap.voidKiller());
        });
        if (HudCostCapture.ENABLED) {
            client.waitTicks(4);
            client.takeScreenshot("hud-respawn");
        }
        client.runOnClient(mc -> DeathRecapStore.open());
        client.waitForScreen(com.myriad.client.gui.DeathRecapScreen.class);
        client.waitTicks(3);
        client.takeScreenshot("battle-seven-private-recap");
        server.runOnServer(mc -> {
            var waiting = HeroRespawnSystem.snapshot().getAsJsonObject();
            waiting.getAsJsonObject(local.toString()).addProperty("until", mc.overworld().getGameTime());
            HeroRespawnSystem.restore(waiting);
        });
        client.waitFor(mc -> mc.gui.screen() == null && !mc.player.isSpectator() && MatchTabOverlay.players().stream()
                .anyMatch(row -> row.id().equals(local) && row.respawnTick() < 0));
    }
}
