package com.myriad.client;

import com.myriad.client.gui.lobby.HeroArchiveScreen;
import com.myriad.client.gui.ClientOptionsScreen;
import com.myriad.client.gui.astral.AstralButton;
import com.myriad.client.gui.astral.ThemeScreen;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import com.myriad.client.gui.lobby.HeroJournal;
import com.myriad.client.gui.lobby.MatchOfferScreen;
import com.myriad.client.gui.lobby.PartyScreen;
import com.myriad.network.payload.PartyStatePayload;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.MyriadClient;
import com.myriad.client.gui.lobby.AiLobbyScreen;
import com.myriad.client.gui.lobby.DraftScreen;
import com.myriad.client.gui.choice.CharacterGuideScreen;
import com.myriad.client.gui.InfoScreen;
import com.myriad.client.gui.lobby.LobbyScreen;
import com.myriad.client.gui.lobby.PickScreen;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.Packets;
import com.myriad.network.payload.AiLobbyActionPayload;
import com.myriad.network.payload.AiLobbySnapshotPayload;
import java.util.Arrays;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** The client displays the server's most recent lobby snapshot and sends intents. */
public final class LobbyClient {
    private static LobbyNetworking.Snapshot current;
    private static AiLobbySnapshotPayload currentAi;
    private static PartyStatePayload party = PartyStatePayload.EMPTY;
    private static boolean proposalShown;
    private static long displayedOffer;
    private static boolean openDraftWhenReady;
    private static String lastConflict;
    private static int keyCheckTicks;

    private LobbyClient() {}

    public static PartyStatePayload party() { return party; }
    public static void invite(java.util.UUID id) { if (id != null) send("party_invite", id.toString()); }

    /** Keep cancellation available when browsing without covering native controls or intercepting shortcuts. */
    private static void registerQueueStrip() {
        ScreenEvents.AFTER_INIT.register((mc, screen, width, height) -> {
            if (mc.player == null || current == null || current.position() <= 0) return;
            boolean archive = screen instanceof HeroArchiveScreen;
            if (!archive && !(screen instanceof ThemeScreen) && !(screen instanceof ClientOptionsScreen)) return;
            float scale = Math.clamp(Math.min(width / 658f, height / 380f), 1f, 2.5f);
            int h = Math.round(18 * scale);
            int right = archive ? width - Math.round(164 * scale) : width - 10;
            int w = Math.min(Math.round(175 * scale), archive ? right - Math.round(225 * scale) : width / 3);
            if (w < 86 || screen instanceof ClientOptionsScreen && height < 335) return;
            var button = new AstralButton(right - w, 7, w, h, Component.translatable("lobby.myriad.leave"),
                    false, () -> { if (current != null && current.position() > 0) send("leave", ""); });
            ScreenEvents.afterTick(screen).register(owner -> {
                button.visible = button.active = current != null && current.position() > 0;
                if (owner instanceof ThemeScreen theme) theme.reserveQueueStrip(button.active ? button.getX() : width);
                if (!button.active) return;
                if (!owner.children().contains(button)) Screens.getWidgets(owner).add(button);
                int seconds = current.waitedSeconds();
                button.setMessage(Component.literal(current.queuedArena() + "  " + (seconds / 60) + ":"
                        + (seconds % 60 < 10 ? "0" : "") + seconds % 60 + "   ·   ")
                        .append(Component.translatable("lobby.myriad.leave")));
            });
        });
    }

    public static void register() {
        registerQueueStrip();
        ClientPlayNetworking.registerGlobalReceiver(PartyStatePayload.TYPE, (state, context) -> {
            boolean joined = party.members().isEmpty() && !state.members().isEmpty();
            party = state;
            if (joined) send("showcase", HeroJournal.get().showcase().getId());
            if (state.offer() == 0) displayedOffer = 0;
        });
        ClientPlayNetworking.registerGlobalReceiver(com.myriad.network.payload.RemadePayload.TYPE, (payload, context) -> {
            com.myriad.client.overlay.KillAnnouncementOverlay.clear();
            MatchBgm.fadeOutAndClear();
            context.client().setScreenAndShow(new LobbyScreen(true));
        });
        ClientPlayNetworking.registerGlobalReceiver(LobbyNetworking.OpenUiPayload.TYPE, (payload, context) -> {
            if (payload.mode() == LobbyNetworking.OpenUiPayload.MODE_COMPENDIUM) {
                context.client().setScreenAndShow(new HeroArchiveScreen(null));
            } else {
                open();
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(AiLobbySnapshotPayload.TYPE, (snapshot, context) -> {
            currentAi = snapshot;
            var screen = context.client().gui.screen();
            if (screen instanceof AiLobbyScreen aiScreen) {
                aiScreen.update();
            } else if (screen instanceof LobbyScreen lobby) {
                lobby.update();
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(LobbyNetworking.Snapshot.TYPE, (snapshot, context) -> {
            var mc = context.client();
            var screen = mc.gui.screen();
            if ("realm_clear".equals(snapshot.reason())) {
                MatchBgm.reset();
                com.myriad.client.state.MatchResultsStore.clear();
                clear();
                if (screen instanceof LobbyScreen || screen instanceof AiLobbyScreen
                        || screen instanceof HeroArchiveScreen || screen instanceof PartyScreen
                        || screen instanceof DraftScreen || screen instanceof MatchOfferScreen
                        || screen instanceof com.myriad.client.gui.lobby.TrainScreen) {
                    mc.setScreenAndShow(null);
                }
                return;
            }
            boolean wasDraft = drafting();
            current = snapshot;
            if (snapshot.voteSeconds() < 0) proposalShown = false;
            if (snapshot.participant() && mc.player != null) {
                for (var member : snapshot.seats()) {
                    if (member.id().equals(mc.player.getUUID()) && !member.role().isEmpty())
                        HeroJournal.get().remember(member.role());
                }
            }
            if (drafting() && !wasDraft) {
                openDraftWhenReady = true;
                openDraftIfReady(mc);
            } else if (wasDraft && !drafting() && (screen instanceof DraftScreen
                    || screen instanceof HeroArchiveScreen archive && archive.inDraft()
                    || screen instanceof CharacterGuideScreen guide && guide.isQueueDraft())) {
                mc.setScreenAndShow(null);
            } else if (screen instanceof LobbyScreen lobby) {
                lobby.update();
            } else if (screen instanceof AiLobbyScreen aiScreen) {
                aiScreen.update();
            }
        });
    }

    public static Component remakeNotice(LobbyNetworking.Snapshot state) {
        if (state == null) return null;
        if (state.remakeOfferSeconds() >= 0) {
            if (state.remakeOfferId().isEmpty())
                return Component.translatable("lobby.myriad.remake.other", state.remakeOfferSeconds());
            return Component.translatable("lobby.myriad.remake.available", state.remakeOfferSeconds(),
                    MyriadClient.KEY_LOBBY.getTranslatedKeyMessage());
        }
        return state.remakeWaitSeconds() < 0 ? null
                : Component.translatable("lobby.myriad.remake.wait", state.remakeWaitSeconds());
    }

    public static LobbyNetworking.Snapshot snapshot() { return current; }
    public static AiLobbySnapshotPayload aiSnapshot() { return currentAi; }

    public static void sendAiAction(String action, long token, String splitMode, String configJson) {
        Packets.sendToServer(new AiLobbyActionPayload(action, token, splitMode, configJson));
    }
    public static boolean drafting() {
        return current != null && current.participant() && !current.picker().isEmpty();
    }

    public static int preparationSeconds() {
        return current != null && current.participant() ? current.preparationSeconds() : -1;
    }

    private static void openDraftIfReady(Minecraft mc) {
        if (openDraftWhenReady && drafting() && mc.player != null) {
            openDraftWhenReady = false;
            mc.setScreenAndShow(new DraftScreen());
        }
    }

    public static void tick(Minecraft mc) {
        openDraftIfReady(mc);
        if (mc.player == null) return;
        if (current != null && current.position() > 0 && !current.participant()
                && !(mc.gui.screen() instanceof MatchOfferScreen)) {
            if (party.offer() != 0 && displayedOffer != party.offer() && !party.confirmed()) {
                displayedOffer = party.offer();
                mc.setScreenAndShow(new MatchOfferScreen(mc.gui.screen(), party.offer()));
            } else if (current.voteSeconds() >= 0 && !proposalShown) {
                proposalShown = true;
                mc.setScreenAndShow(new MatchOfferScreen(mc.gui.screen(), 0));
            }
        }
        if (++keyCheckTicks % 20 != 0) return;
        var conflict = conflict();
        String text = conflict == null ? null : conflict.getString();
        if (conflict != null && !text.equals(lastConflict)) mc.player.sendSystemMessage(conflict);
        lastConflict = text;
    }

    public static void clear() {
        party = PartyStatePayload.EMPTY;
        displayedOffer = 0;
        proposalShown = false;
        current = null;
        currentAi = null;
        openDraftWhenReady = false;
        lastConflict = null;
        keyCheckTicks = 0;
    }
    public static boolean reducedMotion() { return !HudLayoutConfig.menuAnimations(); }

    public static void send(String action, String value) {
        boolean refresh = action.equals("refresh");
        if (current == null && !refresh) return;
        long token = switch (action) {
            case "refresh" -> 0;
            case "lock", "preselect", "show_pick" -> current.pickToken();
            case "propose" -> current.proposalToken();
            case "accept_match", "decline_match" -> party.offer();
            case "party_accept", "party_decline" -> party.invitation();
            default -> current.queueToken();
        };
        Packets.sendToServer(new LobbyNetworking.Action(action, value, token));
    }

    public static void open() {
        var mc = Minecraft.getInstance();
        if (mc.player == null) return;
        if (drafting()) {
            mc.setScreenAndShow(new DraftScreen());
            send("refresh", "");
            return;
        }
        var pick = ClientDataHolder.pickState();
        boolean hasLegacySeat = pick != null && pick.myFaction() != null && !pick.myFaction().isBlank();
        if (hasLegacySeat && pick.state() == 0) {
            mc.setScreenAndShow(new PickScreen());
            send("refresh", "");
            return;
        }
        if (preparationSeconds() >= 0 || hasLegacySeat && pick.countdownTick() >= 0) {
            mc.setScreenAndShow(new InfoScreen());
            return;
        }
        openLobby();
    }

    public static void openLobby() {
        Minecraft.getInstance().setScreenAndShow(new LobbyScreen());
        send("refresh", "");
    }

    public static Component conflict() {
        var options = Minecraft.getInstance().options;
        if (MyriadClient.KEY_LOBBY.isUnbound()) return null;
        for (var key : options.keyMappings) {
            if (key != MyriadClient.KEY_LOBBY && MyriadClient.KEY_LOBBY.same(key)
                    && !Arrays.asList(options.debugKeys).contains(key)) {
                return Component.translatable("lobby.myriad.key_conflict", Component.translatable(key.getName()));
            }
        }
        return null;
    }
}
