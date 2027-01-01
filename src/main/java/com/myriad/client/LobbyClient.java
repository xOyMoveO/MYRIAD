package com.myriad.client;

import com.myriad.client.gui.lobby.AiInvitation;
import com.myriad.client.gui.lobby.LobbyNotices;
import com.myriad.client.gui.lobby.HeroArchiveScreen;
import com.myriad.client.gui.lobby.HeroJournal;
import com.myriad.client.gui.lobby.MatchOfferScreen;
import com.myriad.client.gui.lobby.PartyScreen;
import com.myriad.network.payload.PartyStatePayload;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.MyriadClient;
import com.myriad.client.gui.lobby.AiLobbyScreen;
import com.myriad.client.gui.lobby.DraftScreen;
import com.myriad.client.gui.choice.CharacterGuideScreen;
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
    private static long practiceUntil;
    private static int practiceTicks;
    private static void resumePractice(Minecraft mc) {
        if (practiceUntil==0) return;
        if (net.minecraft.util.Util.getMillis()>practiceUntil || current!=null
                && (current.participant() || current.voteSeconds()>=0 || party.offer()!=0)) {
            practiceUntil=0;
            return;
        }
        if (!com.myriad.client.gui.lobby.TrainingConsole.available() || mc.gui.overlay()!=null) return;
        var screen=mc.gui.screen();
        if(screen instanceof com.myriad.client.gui.lobby.TrainingConsole){practiceUntil=0;return;}
        if(screen!=null && !(screen instanceof LobbyScreen))return;
        // Wait for the respawn screen to release the GUI before presenting a requested visit.
        if(++practiceTicks<4)return;
        practiceUntil=0;
        mc.gui.setScreen(new com.myriad.client.gui.lobby.TrainingConsole(screen,false));
    }
    private static long displayedOffer;
    private static boolean openDraftWhenReady;
    private static String lastConflict;
    private static int keyCheckTicks;

    private LobbyClient() {}

    public static PartyStatePayload party() { return party; }
    public static void invite(java.util.UUID id) { if (id != null) send("party_invite", id.toString()); }

    public static void dismissInvitation(long token) {
        if(party.invitation()==token) party=party.withoutInvitation();
    }

    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(com.myriad.network.payload.PracticeReport.TYPE,
                (report,context)->com.myriad.client.gui.lobby.StudyScreen.receive(report));
        LobbyNotices.register();
        AiInvitation.register();
        ClientPlayNetworking.registerGlobalReceiver(com.myriad.network.payload.LobbyPeople.TYPE, (payload,context)->{
            if(context.client().gui.screen() instanceof com.myriad.client.gui.lobby.ProfileScreen page) page.receive(payload);
            else if(context.client().gui.screen() instanceof com.myriad.client.duel.DuelLobby page) page.receive(payload);
        });
        ClientPlayNetworking.registerGlobalReceiver(LobbyNetworking.WatchInfo.TYPE, (payload, context) -> {
            if (context.client().gui.screen() instanceof com.myriad.client.gui.lobby.WatchScreen page)
                page.receive(payload);
        });
        ClientPlayNetworking.registerGlobalReceiver(LobbyNetworking.JoinResult.TYPE,
                (reply, context) -> AiInvitation.receive(reply));
        ClientPlayNetworking.registerGlobalReceiver(PartyStatePayload.TYPE, (state, context) -> {
            boolean joined = party.members().isEmpty() && !state.members().isEmpty();
            party = LobbyNotices.filter(party,state);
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
            AiInvitation.update(snapshot);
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
                com.myriad.client.duel.DuelClient.reset();
                MatchBgm.reset();
                com.myriad.client.state.MatchResultsStore.clear();
                clear();
                if (com.myriad.client.duel.DuelClient.owns(screen) || screen instanceof LobbyScreen || screen instanceof AiLobbyScreen
                        || screen instanceof HeroArchiveScreen || screen instanceof PartyScreen
                        || screen instanceof com.myriad.client.gui.realm.RealmJournalScreen
                        || screen instanceof DraftScreen || screen instanceof MatchOfferScreen
                        || screen instanceof com.myriad.client.gui.lobby.TrainScreen) {
                    mc.setScreenAndShow(null);
                }
                return;
            }
            boolean wasDraft = drafting();
            if(current!=null&&(current.participant()!=snapshot.participant() || current.training()!=snapshot.training()))
                com.myriad.client.gui.choice.HubOrder.clear();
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
        return !com.myriad.client.duel.DuelClient.active() && current != null && current.participant() && !current.picker().isEmpty();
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
        AiInvitation.tick(mc);
        resumePractice(mc);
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
        practiceUntil=0;
        com.myriad.client.gui.lobby.StudyScreen.clear();
        com.myriad.client.gui.choice.HubOrder.clear();
        AiInvitation.clear();
        LobbyNotices.clear();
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
        if(action.equals("train") && current!=null && !current.training()){
            practiceUntil=net.minecraft.util.Util.getMillis()+10000;
            practiceTicks=0;
        }
        if(action.equals("return"))practiceUntil=0;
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
            if (com.myriad.character.FirstGroupSkills.active(ClientDataHolder.characterId()))
                mc.setScreenAndShow(com.myriad.client.gui.choice.FirstGroupScreen.openSmart());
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
