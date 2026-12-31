package com.myriad.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.myriad.client.render.AiHeroSkins;
import com.myriad.game.GameManager.Phase;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.payload.MatchTabPayload.Entry;
import com.myriad.network.payload.TwinPosePayload;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;

final class AiHeroSkinChecks {
    private static final UUID AI = new UUID(2, 1), HUMAN = new UUID(2, 2);
    private static final int ENTITY = 19;

    private AiHeroSkinChecks() {}

    static void verify(ClientAssertions h) {
        h.assertTrue(AiHeroPool.POOL.size() == 20, "AI skin roster has twenty playable characters");
        for (var hero : AiHeroPool.POOL) {
            var id = hero.getId();
            var seats = List.of(entry(HUMAN, id, false), entry(AI, id, true));
            checkSkin(h, lookup(seats, null), id);
            h.assertTrue(AiHeroSkins.resolve(HUMAN, ENTITY, seats, null) == null,
                    "Human with the same character and AI-like display name keeps profile: " + id);
        }
        var twins = List.of(entry(AI, "huzuo", true));
        var wei = new TwinPosePayload(ENTITY, true, false, false);
        checkSkin(h, lookup(twins, wei), "huzuo_wei");
        h.assertTrue(lookup(twins, new TwinPosePayload(ENTITY + 1, true, false, false)) == lookup(twins, null),
                "Costume for a different entity never switches the visible twin");
        var blade = List.of(entry(AI, "chixiao", true));
        var watching = observer("watching", true);
        h.assertTrue(AiHeroSkins.spectatorSkin(AI, ENTITY, watching, null) == lookup(blade, null)
                && AiHeroSkins.spectatorSkin(HUMAN, ENTITY, watching, null) == null
                && AiHeroSkins.spectatorSkin(AI, ENTITY, observer("occupied", true), null) == null
                && AiHeroSkins.spectatorSkin(AI, ENTITY, observer("watching", false), null) == null,
                "Only a matching AI appearance from an admitted spectator snapshot is applied");
        h.assertTrue(lookup(blade, wei) == lookup(blade, null), "Unrelated role ignores a previous costume");
        h.assertTrue(lookup(List.of(), null) == null && lookup(List.of(entry(HUMAN, "chixiao", true)), null) == null
                && lookup(List.of(entry(AI, "", true)), null) == null
                && lookup(List.of(entry(AI, "huzuo_wei", true)), null) == null
                && lookup(List.of(entry(AI, "../unknown", true)), null) == null
                && lookup(List.of(entry(AI, "chixiao", true), entry(AI, "chixiao", false)), null) == null,
                "Missing, ambiguous or unrecognized seats retain vanilla skins");
        h.assertTrue(!AiHeroSkins.active(false, false, Phase.PLAYING, false)
                && !AiHeroSkins.active(true, true, Phase.PLAYING, false)
                && !AiHeroSkins.active(true, false, Phase.WAITING, false)
                && !AiHeroSkins.active(true, false, Phase.PICKING, false),
                "No skin override during training, disabled sessions or an unfinished draft");
        h.assertTrue(AiHeroSkins.active(true, false, Phase.WAITING, true)
                && AiHeroSkins.active(true, false, Phase.PLAYING, false),
                "Locked AI heroes use the same skins from preparation through battle");
        var body = lookup(blade, null);
        var slim = new PlayerSkin(body.body(), body.body(), body.body(), PlayerModelType.SLIM, false);
        var dressed = AiHeroSkins.withBody(slim, lookup(twins, wei));
        h.assertTrue(AiHeroSkins.withBody(slim, null) == slim && dressed.model() == PlayerModelType.WIDE
                && dressed.body() == lookup(twins, wei).body() && dressed.cape() == null
                && dressed.elytra() == slim.elytra(), "Hide personal cape only on a role body and preserve elytra");
        for (var hero : AiHeroPool.POOL) {
            checkSkin(h, AiHeroSkins.preview(slim, hero.getId(), true), hero.getId());
            h.assertTrue(AiHeroSkins.preview(slim, hero.getId(), false) == slim, "Profile unchanged");
        }
        var state = new AvatarRenderState();
        state.skin = lookup(blade, null);
        state.showHat = state.showJacket = state.showLeftSleeve = state.showRightSleeve = false;
        state.showLeftPants = state.showRightPants = state.showCape = false;
        AiHeroSkins.showLayers(state, null);
        AiHeroSkins.showLayers(state, lookup(twins, wei));
        h.assertTrue(!state.showHat && !state.showJacket && !state.showLeftSleeve, "No change on absent or mismatched skin");
        AiHeroSkins.showLayers(state, state.skin);
        h.assertTrue(state.showHat && state.showJacket && state.showLeftSleeve && state.showRightSleeve
                && state.showLeftPants && state.showRightPants && !state.showCape, "Six outer layers, no forced cape");
    }

    private static LobbyNetworking.Snapshot observer(String reason, boolean ai) {
        var seat = new LobbyNetworking.Seat(AI, "", "", "chixiao", "", ai, "");
        return new LobbyNetworking.Snapshot("3v3", "", 0, 6, 0, 0, -1, reason, false, false, false,
                1L, 0L, "", false, false, 0L, List.of(seat), "", -1, -1, -1, -1, "", false, false, false);
    }

    private static Entry entry(UUID id, String role, boolean ai) {
        return new Entry(id, "myriad_ai_same_name", role, 1, 1, 0, 0, 0, 0, -1, ai, "");
    }

    private static PlayerSkin lookup(List<Entry> seats, TwinPosePayload pose) {
        return AiHeroSkins.resolve(AI, ENTITY, seats, pose);
    }

    private static void checkSkin(ClientAssertions h, PlayerSkin skin, String role) {
        var texture = Identifier.parse("myriad:textures/entity/ai/" + role + ".png");
        h.assertTrue(skin != null && skin.model() == PlayerModelType.WIDE && texture.equals(skin.body().texturePath()),
                "Classic arm model and exact bundled AI skin for " + role);
        try (var stream = Minecraft.getInstance().getResourceManager().getResource(texture).orElseThrow().open();
             var image = NativeImage.read(stream)) {
            h.assertTrue(image.getWidth() == 64 && image.getHeight() == 64, "64 by 64 AI skin for " + role);
        } catch (IOException ex) {
            throw new AssertionError("Unreadable AI skin " + role, ex);
        }
    }
}
