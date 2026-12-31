package com.myriad.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;
import com.myriad.Myriad;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.LobbyClient;
import com.myriad.client.state.LobbyHudPolicy;
import com.myriad.client.render.LobbyNebulaSky;
import com.myriad.client.LobbyVisuals;
import com.myriad.network.LobbyNetworking;
import com.myriad.registry.ModItems;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

/** Objective physical-client assertions for #148: astrolabe model resources, lobby HUD policy, and reduced motion. */
public final class LobbyVisualsClientChecks {
    private LobbyVisualsClientChecks() {}

    public static void verify(ClientAssertions h) {
        verifyAstrolabeAndSkyResources(h);
        verifyNonCharacterVisualAssets(h);
        verifyLobbyBgmAssetsAndRotation(h);
        verifyLobbyHudPolicy(h);
        verifyReducedMotionPolicy(h);
    }

    private static void verifyAstrolabeAndSkyResources(ClientAssertions h) {
        Identifier itemId = Identifier.fromNamespaceAndPath(Myriad.MODID, "lobby_astrolabe");
        h.assertTrue(BuiltInRegistries.ITEM.getValue(itemId) == ModItems.LOBBY_ASTROLABE.get(),
                "myriad:lobby_astrolabe item is registered in BuiltInRegistries.ITEM");

        ResourceManager resources = Minecraft.getInstance().getResourceManager();

        // 1. MC 26.3 item definition JSON
        Identifier itemDefId = Identifier.fromNamespaceAndPath(Myriad.MODID, "items/lobby_astrolabe.json");
        var itemDefRes = resources.getResource(itemDefId);
        h.assertTrue(itemDefRes.isPresent(), "items/lobby_astrolabe.json resource exists");
        JsonObject itemDef = readJson(itemDefRes.orElseThrow());
        h.assertTrue(itemDef.has("model") && itemDef.get("model").isJsonObject(),
                "items/lobby_astrolabe.json defines a valid model object");
        JsonObject modelRef = itemDef.getAsJsonObject("model");
        h.assertTrue("minecraft:model".equals(modelRef.get("type").getAsString())
                        && "myriad:item/lobby_astrolabe".equals(modelRef.get("model").getAsString()),
                "items/lobby_astrolabe.json binds minecraft:model -> myriad:item/lobby_astrolabe");

        // 2. Item model JSON: valid non-empty cuboid elements + texture binding
        Identifier modelId = Identifier.fromNamespaceAndPath(Myriad.MODID, "models/item/lobby_astrolabe.json");
        var modelRes = resources.getResource(modelId);
        h.assertTrue(modelRes.isPresent(), "models/item/lobby_astrolabe.json resource exists");
        JsonObject model = readJson(modelRes.orElseThrow());
        h.assertTrue(model.has("textures") && model.get("textures").isJsonObject()
                        && "myriad:item/lobby_astrolabe".equals(model.getAsJsonObject("textures").get("0").getAsString()),
                "models/item/lobby_astrolabe.json binds texture #0 to myriad:item/lobby_astrolabe");
        h.assertTrue(model.has("elements") && model.get("elements").isJsonArray(),
                "models/item/lobby_astrolabe.json has elements array");
        var elements = model.getAsJsonArray("elements");
        h.assertTrue(elements.size() >= 20,
                "models/item/lobby_astrolabe.json contains full multi-part crystal + dual-ring geometry");
        boolean allValidCuboids = true;
        for (JsonElement elem : elements) {
            JsonObject cube = elem.getAsJsonObject();
            var from = cube.getAsJsonArray("from");
            var to = cube.getAsJsonArray("to");
            var faces = cube.getAsJsonObject("faces");
            if (from == null || to == null || from.size() != 3 || to.size() != 3
                    || faces == null || faces.isEmpty()) {
                allValidCuboids = false;
                break;
            }
            for (int i = 0; i < 3; i++) {
                double f = from.get(i).getAsDouble();
                double t = to.get(i).getAsDouble();
                if (f < -16.0 || f > 32.0 || t < -16.0 || t > 32.0 || t < f) {
                    allValidCuboids = false;
                    break;
                }
            }
        }
        h.assertTrue(allValidCuboids,
                "All cuboid elements in models/item/lobby_astrolabe.json have valid bounds and face bindings");

        // 3. Astrolabe texture PNG decodes cleanly
        Identifier texId = Identifier.fromNamespaceAndPath(Myriad.MODID, "textures/item/lobby_astrolabe.png");
        var texRes = resources.getResource(texId);
        h.assertTrue(texRes.isPresent(), "textures/item/lobby_astrolabe.png resource exists");
        try (var stream = texRes.orElseThrow().open();
             NativeImage img = NativeImage.read(stream)) {
            h.assertTrue(img.getWidth() > 0 && img.getHeight() > 0,
                    "textures/item/lobby_astrolabe.png decodes cleanly with positive dimensions");
        } catch (Exception e) {
            throw new AssertionError("Failed to decode lobby_astrolabe.png", e);
        }

        // 4. Deep-space nebula dome texture PNG decodes cleanly
        var nebulaRes = resources.getResource(LobbyNebulaSky.NEBULA_DOME_TEXTURE);
        h.assertTrue(nebulaRes.isPresent(), "textures/environment/lobby_nebula_dome.png resource exists");
        try (var stream = nebulaRes.orElseThrow().open();
             NativeImage img = NativeImage.read(stream)) {
            h.assertTrue(img.getWidth() >= 256 && img.getHeight() >= 128,
                    "textures/environment/lobby_nebula_dome.png decodes cleanly with sky-dome resolution");
        } catch (Exception e) {
            throw new AssertionError("Failed to decode lobby_nebula_dome.png", e);
        }
    }

    private static void verifyNonCharacterVisualAssets(ClientAssertions h) {
        ResourceManager resources = Minecraft.getInstance().getResourceManager();

        // 1. Custom gameplay item/block definitions (no vanilla placeholders)
        for (String id : List.of("spirit_crystal", "spirit_core", "delivery_portal",
                "training_dummy", "training_dummy_friendly")) {
            Identifier defId = Identifier.fromNamespaceAndPath(Myriad.MODID, "items/" + id + ".json");
            h.assertTrue(resources.getResource(defId).isPresent(), "MC 26.3 item definition exists: " + defId);
        }
        verifyPng(h, resources, "textures/item/spirit_crystal.png", 64, 64);
        verifyPng(h, resources, "textures/item/spirit_crystal_3d.png", 64, 64);
        verifyPng(h, resources, "textures/block/spirit_core.png", 128, 128);
        verifyPng(h, resources, "textures/block/delivery_portal.png", 128, 128);
        verifyPng(h, resources, "textures/item/training_dummy.png", 128, 128);
        verifyPng(h, resources, "textures/item/training_dummy_friendly.png", 128, 128);

        for (var type : com.myriad.game.arena.MonsterType.values()) {
            if (type.cherryModel() != null) continue;
            String path = "classic/" + type.getId();
            for (String prefix : List.of("items/", "models/item/")) {
                var id = Identifier.fromNamespaceAndPath(Myriad.MODID, prefix + path + ".json");
                h.assertTrue(resources.getResource(id).isPresent(), "Classic monster resource: " + id);
            }
            verifyPng(h, resources, "textures/item/" + path + ".png", 256, 128);
        }

        // 2. Lobby map preview banners used by LobbyScreen.drawMap()
        verifyPng(h, resources, "textures/gui/lobby/map_3v3.png", 480, 160);
        verifyPng(h, resources, "textures/gui/lobby/map_5v5.png", 480, 160);

        // 3. Upgraded Xianxia UI & combat chat skins
        verifyPng(h, resources, "textures/gui/sprites/xianxia/pick_background.png", 960, 540);
        verifyPng(h, resources, "textures/gui/sprites/xianxia/tab_panel.png", 512, 256);
        verifyPng(h, resources, "textures/gui/combat_chat.png", 192, 72);
    }

    private static void verifyLobbyBgmAssetsAndRotation(ClientAssertions h) {
        ResourceManager resources = Minecraft.getInstance().getResourceManager();
        var tracks = MatchBgm.lobbyTracks();
        h.assertTrue(tracks.size() == 3, "Lobby BGM playlist contains exactly 3 tracks");

        Identifier soundsJsonId = Identifier.fromNamespaceAndPath(Myriad.MODID, "sounds.json");
        var soundsJsonRes = resources.getResource(soundsJsonId);
        h.assertTrue(soundsJsonRes.isPresent(), "assets/myriad/sounds.json exists");
        JsonObject soundsJson = readJson(soundsJsonRes.orElseThrow());

        for (MatchBgm.Track track : tracks) {
            h.assertTrue(track.isLobby() && track.titleKey() != null && !track.titleKey().isBlank(),
                    "Lobby BGM track defines lobby flag and title translation key: " + track);
            Identifier eventId = track.soundEvent().location();
            h.assertTrue(BuiltInRegistries.SOUND_EVENT.containsKey(eventId),
                    "Lobby BGM SoundEvent is registered: " + eventId);
            String eventPath = eventId.getPath();
            h.assertTrue(soundsJson.has(eventPath), "sounds.json defines event: " + eventPath);
            var soundEntries = soundsJson.getAsJsonObject(eventPath).getAsJsonArray("sounds");
            h.assertTrue(soundEntries != null && soundEntries.size() == 1,
                    "sounds.json lobby BGM event has 1 sound entry: " + eventPath);
            JsonObject entry = soundEntries.get(0).getAsJsonObject();
            h.assertTrue(entry.has("stream") && entry.get("stream").getAsBoolean(),
                    "Lobby BGM sound entry is streamed: " + eventPath);
            String soundRef = entry.get("name").getAsString();
            Identifier oggId = Identifier.fromNamespaceAndPath(Myriad.MODID,
                    "sounds/" + soundRef.substring((Myriad.MODID + ":").length()) + ".ogg");
            h.assertTrue(resources.getResource(oggId).isPresent(),
                    "Lobby BGM audio resource exists: " + oggId);

            Component banner = LobbyHudPolicy.resolveLobbyBgmBanner(track);
            h.assertTrue(matchesTranslatable(banner, "hud.myriad.lobby_bgm.now_playing"),
                    "Lobby BGM HUD banner resolves translatable now-playing label for " + track);
        }
        h.assertTrue(LobbyHudPolicy.resolveLobbyBgmBanner(null) == null
                        && LobbyHudPolicy.resolveLobbyBgmBanner(MatchBgm.Track.HERO_SELECT) == null,
                "Non-lobby tracks do not produce a lobby BGM HUD banner");

        var queue = new java.util.ArrayList<MatchBgm.Track>();
        var random = net.minecraft.util.RandomSource.create(20261221L);
        MatchBgm.Track prev = null;
        for (int cycle = 0; cycle < 4; cycle++) {
            var seen = new java.util.HashSet<MatchBgm.Track>();
            for (int i = 0; i < tracks.size(); i++) {
                MatchBgm.Track next = MatchBgm.nextLobbyTrack(queue, prev, random);
                h.assertTrue(next != prev, "Lobby BGM rotation never plays the same track twice in a row");
                h.assertTrue(seen.add(next), "Lobby BGM rotation covers each track once per cycle");
                prev = next;
            }
        }
    }

    private static void verifyPng(ClientAssertions h, ResourceManager resources, String path, int w, int hgt) {
        Identifier id = Identifier.fromNamespaceAndPath(Myriad.MODID, path);
        var res = resources.getResource(id);
        h.assertTrue(res.isPresent(), "Resource exists: " + id);
        try (var stream = res.orElseThrow().open();
             NativeImage img = NativeImage.read(stream)) {
            h.assertTrue(img.getWidth() == w && img.getHeight() == hgt,
                    path + " matches expected dimensions " + w + "x" + hgt + " (got "
                            + img.getWidth() + "x" + img.getHeight() + ")");
        } catch (Exception e) {
            throw new AssertionError("Failed to decode " + path, e);
        }
    }

    private static void verifyLobbyHudPolicy(ClientAssertions h) {
        // Inside myriad:lobby: combat HUD, vanilla status bars, and vanilla armor bar are hidden; notice banner stays visible.
        var lobbyNoCombat = LobbyHudPolicy.evaluate(true, false);
        var lobbyWithCombatFlag = LobbyHudPolicy.evaluate(true, true);
        h.assertTrue(lobbyNoCombat.hideCombatHud()
                        && lobbyNoCombat.suppressVanillaStatusBars()
                        && lobbyNoCombat.suppressVanillaArmorBar()
                        && lobbyNoCombat.showLobbyNoticeBanner(),
                "Inside myriad:lobby, combat HUD, vanilla status bars, and armor bar are hidden while notice banner stays visible");
        h.assertTrue(lobbyWithCombatFlag.hideCombatHud()
                        && lobbyWithCombatFlag.suppressVanillaStatusBars()
                        && lobbyWithCombatFlag.suppressVanillaArmorBar()
                        && lobbyWithCombatFlag.showLobbyNoticeBanner(),
                "Inside myriad:lobby, combat HUD and armor bar stay hidden even if combat eligibility flag is set");

        // Outside myriad:lobby: combat HUD policy is unaffected and vanilla armor bar is never suppressed.
        var outsideIdle = LobbyHudPolicy.evaluate(false, false);
        var outsideCombat = LobbyHudPolicy.evaluate(false, true);
        h.assertTrue(!outsideIdle.hideCombatHud() && !outsideIdle.suppressVanillaStatusBars()
                        && !outsideIdle.suppressVanillaArmorBar()
                        && outsideIdle.showLobbyNoticeBanner(),
                "Outside myriad:lobby when not in combat, combat HUD, vanilla status bars, and armor bar are not suppressed");
        h.assertTrue(!outsideCombat.hideCombatHud() && outsideCombat.suppressVanillaStatusBars()
                        && !outsideCombat.suppressVanillaArmorBar()
                        && outsideCombat.showLobbyNoticeBanner(),
                "Outside myriad:lobby in combat, combat HUD suppresses health/food/xp while vanilla armor bar remains unsuppressed");
        h.assertTrue(!LobbyHudPolicy.suppressesVanillaArmorBar(),
                "LobbyHudPolicy.suppressesVanillaArmorBar() is false outside myriad:lobby");

        // Queue status, 15s short-handed proposal countdown, and early remake notice all resolve cleanly in lobby.
        var queuedSnapshot = new LobbyNetworking.Snapshot(
                "3v3", "3v3", 2, 6, 1, 5, -1, "", true, false, false,
                1L, 0L, "", false, false, 0L, List.of(), "", -1, -1, -1, -1, "", false, false, false);
        Component queuedBanner = LobbyHudPolicy.resolveNotice(true, queuedSnapshot, -1, "");
        h.assertTrue(matchesTranslatable(queuedBanner, "lobby.myriad.queue_hud", 2, 6),
                "Lobby HUD resolves active queue status banner when player is queued in myriad:lobby");

        var proposalSnapshot = new LobbyNetworking.Snapshot(
                "3v3", "3v3", 4, 6, 1, 20, 15, "", true, false, false,
                1L, 0L, "", false, false, 2L, List.of(), "", -1, -1, -1, -1, "", false, false, false);
        Component proposalBanner = LobbyHudPolicy.resolveNotice(true, proposalSnapshot, -1, "");
        h.assertTrue(matchesTranslatable(proposalBanner, "lobby.myriad.proposal_hud", 15),
                "Lobby HUD preserves 15s short-handed start proposal countdown banner");

        var remakeSnapshot = new LobbyNetworking.Snapshot(
                "3v3", "", 0, 6, 0, 0, -1, "", false, false, false,
                1L, 0L, "", false, false, 0L, List.of(), "", -1, -1, -1, 20, "remake-1", false, false, false);
        Component remakeBanner = LobbyHudPolicy.resolveNotice(true, remakeSnapshot, -1, "");
        h.assertTrue(matchesTranslatable(remakeBanner, "lobby.myriad.remake.available", 20),
                "Lobby HUD preserves early remake notice banner");
    }

    private static boolean matchesTranslatable(Component component, String expectedKey, Object... requiredArgs) {
        if (component == null
                || !(component.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents tc)) {
            return false;
        }
        if (!expectedKey.equals(tc.getKey())) {
            return false;
        }
        Object[] args = tc.getArgs();
        for (Object req : requiredArgs) {
            boolean found = false;
            for (Object arg : args) {
                if (req.equals(arg)) {
                    found = true;
                    break;
                }
            }
            if (!found) return false;
        }
        return true;
    }

    private static void verifyReducedMotionPolicy(ClientAssertions h) {
        boolean initialAnimations = HudLayoutConfig.menuAnimations();
        LobbyVisuals.reset();
        try {
            // Start from animations enabled (reducedMotion == false)
            if (!HudLayoutConfig.menuAnimations()) {
                HudLayoutConfig.toggleMenuAnimations();
            }
            h.assertTrue(!LobbyClient.reducedMotion(),
                    "Reduced motion is false when HudLayoutConfig.menuAnimations() is true");
            LobbyVisuals.MotionPolicy active = LobbyVisuals.motionPolicy();
            h.assertTrue(!active.reducedMotion()
                            && active.astrolabeSpinRadPerTick() > 0.0F
                            && active.astrolabeBobAmplitude() > 0.0F
                            && active.nebulaDriftRadPerTick() > 0.0F
                            && active.particleDensityScale() == LobbyVisuals.NORMAL_PARTICLE_DENSITY,
                    "Normal motion policy enables astrolabe spin/bob, nebula drift, and full particle density");

            float yawBefore = LobbyVisuals.astrolabeYawRadians(1.0F);
            float driftBefore = LobbyVisuals.nebulaDriftRadians(1.0F);
            LobbyVisuals.advanceMotion(active);
            h.assertTrue(LobbyVisuals.astrolabeYawRadians(1.0F) > yawBefore
                            && LobbyVisuals.nebulaDriftRadians(1.0F) > driftBefore,
                    "Normal motion policy advances astrolabe yaw and nebula drift smoothly");

            // Toggle reduced motion ON via HudLayoutConfig.toggleMenuAnimations()
            HudLayoutConfig.toggleMenuAnimations();
            h.assertTrue(LobbyClient.reducedMotion(),
                    "Toggling HudLayoutConfig.menuAnimations() switches LobbyClient.reducedMotion() to true");
            LobbyVisuals.MotionPolicy reduced = LobbyVisuals.motionPolicy();
            h.assertTrue(reduced.reducedMotion()
                            && reduced.animationsPaused()
                            && reduced.astrolabeSpinRadPerTick() == 0.0F
                            && reduced.astrolabeBobAmplitude() == 0.0F
                            && reduced.nebulaDriftRadPerTick() == 0.0F
                            && reduced.particleDensityScale() <= 0.20F
                            && reduced.particleDensityScale() < active.particleDensityScale(),
                    "Reduced motion pauses astrolabe spin/bob & nebula drift (0) and reduces particle density by >=80%");

            float frozenYaw = LobbyVisuals.astrolabeYawRadians(1.0F);
            float frozenDrift = LobbyVisuals.nebulaDriftRadians(1.0F);
            LobbyVisuals.advanceMotion(reduced);
            h.assertTrue(LobbyVisuals.astrolabeYawRadians(1.0F) == frozenYaw
                            && LobbyVisuals.nebulaDriftRadians(1.0F) == frozenDrift
                            && LobbyVisuals.astrolabeBobLocalOffset(0.5F) == 0.0F,
                    "Advancing motion under reduced motion keeps astrolabe yaw, bob, and nebula drift completely frozen");

            // Toggle reduced motion back OFF and verify clean restoration
            HudLayoutConfig.toggleMenuAnimations();
            LobbyVisuals.MotionPolicy restored = LobbyVisuals.motionPolicy();
            h.assertTrue(!LobbyClient.reducedMotion()
                            && !restored.reducedMotion()
                            && restored.astrolabeSpinRadPerTick() == active.astrolabeSpinRadPerTick()
                            && restored.nebulaDriftRadPerTick() == active.nebulaDriftRadPerTick()
                            && restored.particleDensityScale() == active.particleDensityScale(),
                    "Toggling HudLayoutConfig.menuAnimations() back restores normal lobby motion policy cleanly");
        } finally {
            if (HudLayoutConfig.menuAnimations() != initialAnimations) {
                HudLayoutConfig.toggleMenuAnimations();
            }
            LobbyVisuals.reset();
        }
    }

    private static JsonObject readJson(net.minecraft.server.packs.resources.Resource resource) {
        try (var reader = new InputStreamReader(resource.open(), StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        } catch (Exception e) {
            throw new AssertionError("Failed to parse JSON resource", e);
        }
    }
}
