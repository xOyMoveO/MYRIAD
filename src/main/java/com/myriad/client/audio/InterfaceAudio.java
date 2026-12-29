package com.myriad.client.audio;

import com.myriad.character.CharacterType;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.MatchBgm;
import com.myriad.client.audio.AudioOutput.Effect;
import com.myriad.client.audio.AudioPolicy.Cue;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.UiSounds;
import com.myriad.client.overlay.LowHealthVignette;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.payload.KillAnnouncementPayload;
import com.myriad.network.payload.MatchScenePayload;
import net.minecraft.sounds.SoundEvent;
import java.util.Locale;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;

/** One interruptible voice channel for announcements and character lines. Invoked only on the client. */
public final class InterfaceAudio {
    private static final AudioPolicy POLICY = new AudioPolicy();
    private static final AudioOutput OUTPUT = new AudioOutput();
    private static LobbyNetworking.Snapshot previous;
    private static String caption, mvpRole;
    private static long pulse;

    private InterfaceAudio() {}

    public static void register() {
        UiSounds.hover = InterfaceAudio::hover;
        UiSounds.confirm = InterfaceAudio::confirm;
        UiSounds.open = InterfaceAudio::open;
        UiSounds.crystal = InterfaceAudio::crystal;
        UiSounds.skip = () -> {
            OUTPUT.stop(Effect.CRYSTAL);
            OUTPUT.stop(Effect.OPEN);
        };
        ClientReceiveMessageEvents.GAME.register(InterfaceAudio::message);
        HudElementRegistry.addLast(Identifier.parse("myriad:voice_caption"), (gui, delta) -> {
            if (Minecraft.getInstance().gui.screen() == null) render(gui);
        });
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) ->
                ScreenEvents.afterExtract(screen).register((owner, gui, x, y, delta) -> {
                    if (client.gui.screen() == owner) render(gui);
                }));
    }

    public static void hover() {
        if (Astral.enabled() && POLICY.hover(MenuMotion.nowMs())) OUTPUT.effect(Effect.HOVER);
    }

    public static void confirm() {
        if (Astral.enabled() && POLICY.click(MenuMotion.nowMs())) OUTPUT.effect(Effect.CONFIRM);
    }

    public static void crystal() { if (Astral.enabled()) OUTPUT.effect(Effect.CRYSTAL); }
    public static void open() { if (Astral.enabled()) OUTPUT.effect(Effect.OPEN); }

    public static void tick(Minecraft client) {
        PanelAudio.tick(client);
        OUTPUT.tick();
        if (caption != null && POLICY.active(MenuMotion.nowMs()) == null) clearVoice();
        if (!Astral.enabled()) {
            skipHero();
            if (pulse != 0) OUTPUT.stop(Effect.HEARTBEAT);
            pulse = 0;
            previous = null;
            return;
        }
        double ratio = Option.HEARTBEAT.on() && client.player != null && !client.isPaused()
                ? LowHealthVignette.currentRatio() : -1;
        if (ratio >= 0 && ratio < .15) {
            if (MenuMotion.nowMs() >= pulse) {
                pulse = MenuMotion.nowMs() + 1000 + Math.round(7500 * ratio);
                OUTPUT.effect(Effect.HEARTBEAT);
            }
        } else if (pulse != 0) {
            pulse = 0;
            OUTPUT.stop(Effect.HEARTBEAT);
        }
        var state = LobbyClient.snapshot();
        if (state == previous || client.player == null) return;
        var old = previous;
        previous = state;
        if (state == null || !state.participant() || state.training()) return;
        if (old == null) return; // The initial snapshot may be a reconnect with an existing seat.
        var id = client.player.getUUID();
        if (LobbyClient.drafting() && !old.participant()) {
            clearVoice();
            OUTPUT.effect(Effect.MATCH);
            MatchBgm.matched();
        }
        if (!old.participant() || old.picker().isEmpty()) return;
        var self = state.seats().stream().filter(s -> s.id().equals(id)).findFirst().orElse(null);
        if (self == null) return;
        if (!self.role().isEmpty()) {
            if (old.seats().stream().anyMatch(s -> s.id().equals(id) && s.role().isEmpty()))
                hero(Cue.LOCK, self.role());
        } else if (!state.preselected().equals(old.preselected())) {
            if (state.preselected().isEmpty()) skipHero();
            else hero(Cue.SELECT, state.preselected());
        }
    }

    /** Only the local presentation stage opts in, without changing a draft or triggering gameplay. */
    public static void showcase(String role) {
        skipHero();
        if (Astral.enabled() && Option.HERO_VOLUME.on()) hero(Cue.SELECT, role);
    }

    public static void skipHero() {
        Cue cue = POLICY.active(MenuMotion.nowMs());
        if (cue != null && cue.hero()) clearVoice();
    }

    public static void mvp(String role) {
        if (Astral.enabled() && (MatchBgm.showMvp() || !java.util.Objects.equals(role, mvpRole))) {
            mvpRole = role;
            clearVoice();
            hero(Cue.MVP, role);
        }
    }

    public static void results() {
        if (Astral.enabled() && MatchBgm.showResults()) skipHero();
    }

    public static void dismissResults() {
        if (MatchBgm.dismissResults()) clearVoice();
    }

    public static void scene(MatchScenePayload sample, boolean entering) {
        if (sample.stage() == MatchScenePayload.Stage.OPENING && entering && sample.remainingTicks() >= 90) {
            POLICY.reset();
            announce(Cue.OPENING);
        } else if (sample.stage() == MatchScenePayload.Stage.PREPARATION) {
            countdown(sample.remainingTicks(), false);
        }
    }

    public static void countdown(int ticks, boolean duel) {
        String digit = AudioPolicy.count(ticks);
        if (digit != null) say(duel ? Cue.DUEL_COUNT : Cue.COUNT, digit);
    }

    public static void duel(String event, boolean arenaClip) {
        if (arenaClip) {
            speak(Cue.DUEL, event, "myriad.duel.voice." + event,
                    com.myriad.client.duel.DuelAudio.announcement(event));
        } else say(Cue.DUEL, event);
    }

    public static Component duelCaption() {
        Cue cue = POLICY.active(MenuMotion.nowMs());
        return cue != null && cue.duel() ? Component.translatable(caption) : null;
    }

    public static void stopDuel() {
        if (duelCaption() != null) clearVoice();
    }

    public static boolean speaking() { return OUTPUT.speaking(); }

    public static void start() {
        announce(Cue.START);
    }

    public static void outcome(MatchBgm.Track outcome) {
        if (Astral.enabled()) OUTPUT.effect(Effect.ENDING);
        announce(outcome == MatchBgm.Track.VICTORY ? Cue.VICTORY :
                outcome == MatchBgm.Track.DEFEAT ? Cue.DEFEAT : Cue.DRAW);
    }

    /** Only stop our previous kill. A tower, crystal or outcome keeps the channel. */
    public static void stopKill() {
        Cue active = POLICY.active(MenuMotion.nowMs());
        if (active != null && active.killNotice()) clearVoice();
    }

    public static void kill(KillAnnouncementPayload kill, int faction) {
        if (!ClientDataHolder.modEnabled() || !Option.KILL_SOUND.on()) return;
        announce(AudioPolicy.kill(kill.multiKill(), kill.firstBlood(),
                (kill.flags() & KillAnnouncementPayload.SHUTDOWN) != 0,
                (kill.flags() & KillAnnouncementPayload.WIPE) != 0, kill.killerFaction() == faction));
    }

    private static boolean ownSide(TranslatableContents text, int index) {
        var side = ClientDataHolder.faction();
        return side != null && text.getArgs().length > index && text.getArgs()[index] instanceof Component team
                && team.getContents() instanceof TranslatableContents name
                && name.getKey().equals("faction.myriad." + side.getName());
    }

    private static void message(Component message, boolean overlay) {
        if (!ClientDataHolder.modEnabled() || ClientDataHolder.isTraining()) return;
        com.myriad.client.overlay.KillAnnouncementOverlay.onMessage(message, overlay);
        // MatchMessages.style wraps the translated message in an empty component.
        if (message.getSiblings().size() == 1) message = message.getSiblings().getFirst();
        if (!(message.getContents() instanceof TranslatableContents text)) return;
        if (overlay && (text.getKey().equals("message.myriad.crystal_under_attack")
                || text.getKey().equals("message.myriad.tower_under_attack"))) SignalAudio.alarm();
        if (ClientDataHolder.faction() == null || ClientDataHolder.phase() != com.myriad.game.GameManager.Phase.PLAYING
                || com.myriad.client.duel.DuelClient.active()) return;
        switch (text.getKey()) {
            case "message.myriad.crystal_under_attack" -> { if (overlay) announce(Cue.CRYSTAL); }
            case "message.myriad.tower_under_attack" -> { if (overlay) announce(Cue.TOWER); }
            case "message.myriad.tower_destroyed" -> { if (!overlay) announce(ownSide(text, 0) ? Cue.FALL : Cue.PUSH); }
            case "message.myriad.vein_captured" -> say(Cue.OBJECTIVE, ownSide(text, 1) ? "vein" : "vein_lost");
            case "message.myriad.cherry_rift_crab_buff", "message.myriad.buff_rift_siege" -> say(Cue.OBJECTIVE, "crab");
            case "message.myriad.buff_azure_attack" -> say(Cue.OBJECTIVE, "azure");
            case "message.myriad.buff_vermilion_spell" -> say(Cue.OBJECTIVE, "vermilion");
            case "message.myriad.buff_gale_haste" -> say(Cue.OBJECTIVE, "gale");
            case "message.myriad.buff_obsidian_guard" -> say(Cue.OBJECTIVE, "guard");
        }
    }

    private static void hero(Cue cue, String role) {
        var type = CharacterType.byId(role);
        if (type != null) say(cue, type.getId() + "_" + cue.name().toLowerCase(Locale.ROOT));
    }

    private static void announce(Cue cue) { say(cue, cue.name().toLowerCase(Locale.ROOT)); }

    private static void say(Cue cue, String event) {
        speak(cue, event, "voice.myriad." + event,
                SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("myriad", "voice_" + event)));
    }

    private static void speak(Cue cue, String event, String key, SoundEvent sound) {
        long now = MenuMotion.nowMs();
        if (!POLICY.offer(cue, event, now, now)) return;
        caption = key;
        OUTPUT.say(cue, sound);
    }

    private static void render(GuiGraphicsExtractor gui) {
        if (caption == null) return;
        Cue active = POLICY.active(MenuMotion.nowMs());
        if (active != null && !active.duel()) AudioCaption.draw(gui, caption, active == Cue.CRYSTAL || active == Cue.TOWER);
    }

    private static void clearVoice() {
        caption = null;
        POLICY.clearVoice();
        OUTPUT.stopVoice();
    }

    public static void reset() {
        mvpRole = null;
        PanelAudio.reset();
        pulse = 0;
        caption = null;
        previous = null;
        POLICY.reset();
        OUTPUT.stopVoice();
        OUTPUT.stopEffects();
    }
}
