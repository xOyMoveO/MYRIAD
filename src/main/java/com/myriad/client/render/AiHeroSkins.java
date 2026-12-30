package com.myriad.client.render;

import com.myriad.Myriad;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.network.payload.HeroSkinPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.player.AbstractClientPlayer;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.overlay.MatchTabOverlay;
import com.myriad.client.state.TwinClient;
import com.myriad.game.GameManager.Phase;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.payload.MatchTabPayload;
import com.myriad.network.payload.TwinPosePayload;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;

/** AI appearance belongs to a synchronized match seat. Human skin choices are per body. */
public final class AiHeroSkins {
    private AiHeroSkins() {}

    private static final Map<RemotePlayer, String> HUMAN = new java.util.WeakHashMap<>();
    private static Boolean sent;

    public static void sync(Minecraft mc) {
        if (mc.getConnection() == null || mc.player == null) return;
        boolean hero = Option.HERO_SKIN.on();
        if (sent != null && sent == hero || !ClientPlayNetworking.canSend(HeroSkinPayload.Choice.TYPE)) return;
        ClientPlayNetworking.send(new HeroSkinPayload.Choice(hero));
        sent = hero;
    }

    public static void reset() {
        HUMAN.clear();
        sent = null;
    }

    public static void receive(HeroSkinPayload payload) {
        var level = Minecraft.getInstance().level;
        if (level == null || !(level.getEntity(payload.entity()) instanceof RemotePlayer actor)
                || !actor.getUUID().equals(payload.player())) return;
        if (payload.role().isEmpty()) HUMAN.remove(actor);
        else HUMAN.put(actor, payload.role());
    }

    public static PlayerSkin body(AbstractClientPlayer actor) {
        var mc = Minecraft.getInstance();
        var owner = ClientDataHolder.appearanceSnapshot(mc);
        if (owner == null || !owner.modEnabled() || actor.level() != mc.level) return null;
        if (actor == mc.player)
            return Option.HERO_SKIN.on() ? skin(owner.characterId(), actor.getId(), TwinClient.pose(actor.getId())) : null;
        if (!(actor instanceof RemotePlayer remote) || mc.level.getEntity(actor.getId()) != actor) return null;
        String role = HUMAN.get(remote);
        return role == null ? resolve(remote) : skin(role, remote.getId(), TwinClient.pose(remote.getId()));
    }

    public static PlayerSkin withBody(PlayerSkin profile, PlayerSkin body) {
        if (body == null) return profile;
        if (profile.elytra() == null) return body;
        return new PlayerSkin(body.body(), null, profile.elytra(), body.model(), profile.secure());
    }

    public static PlayerSkin preview(PlayerSkin profile, String role, boolean heroSkin) {
        return heroSkin ? withBody(profile, skin(role, -1, null)) : profile;
    }

    private static final class Catalog {
        static final Map<String, PlayerSkin> SKINS = load();

        private static Map<String, PlayerSkin> load() {
            var skins = new HashMap<String, PlayerSkin>();
            for (var type : AiHeroPool.POOL) add(skins, type.getId());
            add(skins, "huzuo_wei");
            return Map.copyOf(skins);
        }

        private static void add(Map<String, PlayerSkin> skins, String role) {
            var texture = new ClientAsset.ResourceTexture(
                    Identifier.fromNamespaceAndPath(Myriad.MODID, "entity/ai/" + role));
            if (AiHeroSkins.class.getResource("/assets/" + Myriad.MODID + "/" + texture.texturePath().getPath()) != null)
                skins.put(role, new PlayerSkin(texture, null, null, PlayerModelType.WIDE, true));
        }
    }

    /** A null result leaves the vanilla profile lookup, skin and model untouched. */
    public static PlayerSkin resolve(RemotePlayer actor) {
        var mc = Minecraft.getInstance();
        var owner = ClientDataHolder.appearanceSnapshot(mc);
        if (owner == null || !owner.modEnabled() || owner.training() || actor.level() != mc.level
                || mc.level.getEntity(actor.getId()) != actor) return null;
        var duel = com.myriad.client.duel.DuelClient.view();
        if (com.myriad.client.duel.DuelClient.active() && duel.ai() && duel.rival().id().equals(actor.getUUID()))
            return skin(duel.rival().hero(), actor.getId(), TwinClient.pose(actor.getId()));
        // Non-roster viewers normally receive WAITING, never a scoreboard. A respawning
        // participant in spectator mode still follows the normal match roster.
        if (mc.player.isSpectator()) {
            var lobby = LobbyClient.snapshot();
            if (lobby != null && "watching".equals(lobby.reason()))
                return spectatorSkin(actor.getUUID(), actor.getId(), lobby, TwinClient.pose(actor.getId()));
        }
        if (!active(owner.modEnabled(), owner.training(), ClientDataHolder.phase(), owner.combatPreparing())) return null;
        return resolve(actor.getUUID(), actor.getId(), MatchTabOverlay.players(), TwinClient.pose(actor.getId()));
    }

    /** Locked AI bodies spawn in the preparation countdown, while the network phase still reads WAITING. */
    public static boolean active(boolean enabled, boolean training, Phase phase, boolean preparing) {
        return enabled && !training && (preparing || phase == Phase.PLAYING || phase == Phase.ENDED);
    }

    public static PlayerSkin resolve(UUID id, int entityId, List<MatchTabPayload.Entry> seats, TwinPosePayload costume) {
        if (id == null) return null;
        MatchTabPayload.Entry found = null;
        for (var seat : seats) {
            if (!id.equals(seat.id())) continue;
            if (!seat.ai() || found != null) return null;
            found = seat;
        }
        return found == null ? null : skin(found.character(), entityId, costume);
    }

    public static PlayerSkin spectatorSkin(UUID id, int entityId, LobbyNetworking.Snapshot lobby, TwinPosePayload costume) {
        if (lobby == null || lobby.participant() || lobby.training() || !"watching".equals(lobby.reason())) return null;
        String role = null;
        for (var seat : lobby.seats()) {
            if (!seat.id().equals(id)) continue;
            if (!seat.ai() || role != null) return null;
            role = seat.role();
        }
        return skin(role, entityId, costume);
    }

    private static PlayerSkin skin(String role, int entityId, TwinPosePayload costume) {
        if (role == null) return null;
        // Only the public, viewer-specific costume may switch bodies. The alternate is not a playable id.
        if ("huzuo_wei".equals(role)) return null;
        if ("huzuo".equals(role) && costume != null && costume.entity() == entityId && costume.wei())
            role = "huzuo_wei";
        return Catalog.SKINS.get(role);
    }

    public static void showLayers(AvatarRenderState state, PlayerSkin resolved) {
        if (resolved == null || state.skin == null || state.skin.body() != resolved.body()) return;
        state.showHat = state.showJacket = state.showLeftSleeve = state.showRightSleeve = true;
        state.showLeftPants = state.showRightPants = true;
    }
}
