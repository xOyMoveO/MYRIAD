package com.myriad.client;

import com.myriad.Myriad;
import com.myriad.client.gui.lobby.TutorialPromptScreen;
import com.myriad.client.gui.lobby.TutorialScreen;
import com.myriad.game.TutorialHostStore;
import com.myriad.network.payload.TutorialActionPayload;
import com.myriad.network.payload.TutorialPromptPayload;
import io.netty.buffer.Unpooled;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.Identifier;

/** Objective client + persistence assertions for the MYRIAD illustrated onboarding tutorial. */
public final class TutorialClientChecks {
    private TutorialClientChecks() {}

    public static void verify(ClientAssertions check) {
        TrialStoreChecks.verify(check);
        var resources = Minecraft.getInstance().getResourceManager();
        for (String name : List.of("welcome", "page_lobby", "page_training", "page_supplies", "page_combat", "page_match")) {
            Identifier id = Identifier.fromNamespaceAndPath(Myriad.MODID, "textures/gui/tutorial/" + name + ".png");
            check.assertTrue(resources.getResource(id).isPresent(), "Tutorial artwork resource exists: " + id);
        }

        // Codec round-trips
        var promptBuf = new FriendlyByteBuf(Unpooled.buffer());
        TutorialPromptPayload.CODEC.encode(promptBuf, new TutorialPromptPayload(TutorialPromptPayload.MODE_PROMPT, true));
        var decodedPrompt = TutorialPromptPayload.CODEC.decode(promptBuf);
        check.assertTrue(decodedPrompt.mode() == TutorialPromptPayload.MODE_PROMPT && decodedPrompt.isNewPlayer()
                && !promptBuf.isReadable(), "TutorialPromptPayload codec round-trips cleanly");

        var actionBuf = new FriendlyByteBuf(Unpooled.buffer());
        TutorialActionPayload.CODEC.encode(actionBuf, new TutorialActionPayload(TutorialActionPayload.ACTION_SKIP));
        var decodedAction = TutorialActionPayload.CODEC.decode(actionBuf);
        check.assertTrue(decodedAction.action() == TutorialActionPayload.ACTION_SKIP && !actionBuf.isReadable(),
                "TutorialActionPayload codec round-trips cleanly");

        // Host-local JSON store persistence, per-player isolation, reload, and reset
        Path tempFile = null;
        try {
            tempFile = Files.createTempFile("myriad-tutorial-host-check-", ".json");
            Files.deleteIfExists(tempFile);
            TutorialHostStore.useTestStoragePath(tempFile);

            UUID alice = UUID.randomUUID();
            UUID bob = UUID.randomUUID();
            check.assertTrue(TutorialHostStore.isNewPlayer(alice), "Unknown player defaults to newPlayer=true");
            check.assertTrue(TutorialHostStore.STATUS_NEW.equals(TutorialHostStore.statusOf(alice)), "Default status is new");

            TutorialHostStore.markNonNewPlayer(alice, "Alice", TutorialHostStore.STATUS_SKIPPED);
            check.assertTrue(Files.isRegularFile(tempFile), "Skipping writes host-local JSON file to disk");
            check.assertTrue(!TutorialHostStore.isNewPlayer(alice), "Skipped player marked non-new immediately");
            check.assertTrue(TutorialHostStore.isNewPlayer(bob), "Other players remain new players");

            // Reload from disk to confirm true persistence
            TutorialHostStore.load();
            check.assertTrue(!TutorialHostStore.isNewPlayer(alice), "Reloading host JSON preserves non-new status");
            check.assertTrue(TutorialHostStore.STATUS_SKIPPED.equals(TutorialHostStore.statusOf(alice)),
                    "Reloading host JSON preserves skipped status");
            var record = TutorialHostStore.recordOf(alice);
            check.assertTrue(record != null && "Alice".equals(record.name()) && !record.newPlayer(),
                    "Persisted record stores player name and newPlayer=false");

            check.assertTrue(TutorialHostStore.resetPlayer(alice), "Resetting player removes host-local non-new mark");
            TutorialHostStore.load();
            check.assertTrue(TutorialHostStore.isNewPlayer(alice), "Reset persists across disk reload");
        } catch (Exception e) {
            throw new IllegalStateException("TutorialHostStore persistence check failed", e);
        } finally {
            TutorialHostStore.resetTestStorage();
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (Exception ignored) {}
            }
        }

        // Screen construction and chapter switching sanity
        var promptScreen = new TutorialPromptScreen(true);
        check.assertTrue(!promptScreen.isPauseScreen(), "TutorialPromptScreen does not pause multiplayer");
        var tutorialScreen = new TutorialScreen(null, true);
        check.assertTrue(tutorialScreen.currentChapter() == 0, "TutorialScreen opens at chapter 0");
        for (int i = 0; i < 5; i++) {
            tutorialScreen.selectChapter(i);
            check.assertTrue(tutorialScreen.currentChapter() == i, "TutorialScreen navigates to chapter " + i);
        }
    }
}
