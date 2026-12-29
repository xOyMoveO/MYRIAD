package com.myriad.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.client.gui.MatchHistoryScreen;
import com.myriad.client.gui.astral.Dropdown;
import com.myriad.client.state.MatchHistory;
import com.myriad.network.payload.MatchReportPayload;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.contents.TranslatableContents;

/** Exercise the real history worker and screen exclusively against synthetic local records. */
public final class HistoryInteractionChecks {
    private HistoryInteractionChecks() {}

    @FunctionalInterface private interface Scenario { void run(MatchHistory archive) throws IOException; }

    private static void isolated(Scenario scenario) {
        try {
            Path root = Files.createTempDirectory("myriad-history-ux-");
            try { scenario.run(ResultArchiveChecks.sampleArchive(root)); }
            finally {
                try (var paths = Files.walk(root)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
                }
            }
        } catch (IOException failure) { throw new AssertionError(failure); }
    }

    /** Register alongside ResultArchiveChecks in the client-only objective checks. */
    public static void verify(ClientAssertions test) {
        isolated(archive -> {
            var original = archive.read().join().getFirst();
            var report = original.report();
            test.assertTrue(archive.star(original, true, "kept").join(), "Independent favorite saved");
            var preview = archive.library().join();
            var another = new MatchReportPayload(UUID.randomUUID(), report.sheetHash(), report.arena(), report.self(),
                    report.privateGrade(), report.seats(), report.events(), report.truncated());
            test.assertTrue(archive.save(new MatchHistory.Game(original.received()+1, original.sheet(), another, null)).join(),
                    "A round arrived while the confirmation was open");
            test.assertTrue(!archive.clear(preview).join() && archive.read().join().size() == preview.ordinary().size()+1,
                    "The stale clear preview deleted neither the old nor the incoming games");
            var fresh = archive.library().join();
            Path damaged = archive.contactFile().resolveSibling(UUID.randomUUID() + ".json");
            Files.writeString(damaged, "broken");
            test.assertTrue(archive.clear(fresh).join() && archive.read().join().isEmpty() && Files.exists(damaged),
                    "Clear touches only the validated ordinary games shown in the preview");
            var kept = archive.library().join();
            test.assertTrue(kept.games().equals(List.of(original)) && "kept".equals(kept.notes().get(report.round())),
                    "Clearing ordinary games preserves the favorite and its note");
        });
    }

    /** Run in the isolated client session, e.g. from ResultsMatrix.capture. */
    public static void exercise(ClientGameTestContext client) {
        var previous = client.computeOnClient(mc -> mc.gui.screen());
        isolated(archive -> {
            var first = archive.read().join().getFirst();
            var id = first.report().round();
            if (!archive.star(first, true, "original").join()) throw new AssertionError("Fixture star not saved");
            try {
                client.runOnClient(mc -> mc.gui.setScreen(new MatchHistoryScreen(previous, archive)));
                client.waitForScreen(MatchHistoryScreen.class);
                client.waitFor(mc -> button(mc.gui.screen(), "type0") != null, 200);
                select(client, "mode", InputConstants.KEY_DOWN);
                select(client, "hero", InputConstants.KEY_DOWN);
                select(client, "fromDay", InputConstants.KEY_DOWN);
                select(client, "toDay", InputConstants.KEY_END);
                select(client, "type0", InputConstants.KEY_END);
                client.waitFor(mc -> button(mc.gui.screen(), "type2") != null && button(mc.gui.screen(), "★") == null, 40);
                client.waitTicks(3);
                client.takeScreenshot("history-empty");
                client.runOnClient(mc -> {
                    var screen = mc.gui.screen();
                    if (button(screen, "historyUi.export").active) throw new AssertionError("Empty export enabled");
                    var reset = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                            .filter(b -> named(b, "historyUi.reset") && b.active).max(Comparator.comparingInt(Button::getY)).orElseThrow();
                    if (reset.getY() < 80) throw new AssertionError("Empty results have no recovery action");
                    click(screen, reset);
                });
                client.waitFor(mc -> button(mc.gui.screen(), "★") != null && button(mc.gui.screen(), "type0") != null
                        && !button(mc.gui.screen(), "historyUi.reset").active, 40);

                click(client, "★");
                String draft = "重试 / retry";
                client.runOnClient(mc -> {
                    note(mc.gui.screen()).setValue(draft);
                    mc.resizeGui();
                });
                preserved(client, draft);
                click(client, "unstar");
                client.getInput().pressKey(InputConstants.KEY_ESCAPE);
                preserved(client, draft);
                client.getInput().pressKey(InputConstants.KEY_ESCAPE);
                client.waitFor(mc -> button(mc.gui.screen(), "historyUi.discard") != null, 40);
                click(client, "historyUi.continue");
                preserved(client, draft);

                // Simulate a rejected write through the real metadata version check. This fixture is disposable.
                var settings = archive.contactFile().resolveSibling("library.json");
                String valid = Files.readString(settings);
                Files.writeString(settings, "{\"version\":99}");
                click(client, "keep");
                preserved(client, draft);
                client.waitTicks(3);
                client.takeScreenshot("history-retry");
                if (!Files.readString(settings).equals("{\"version\":99}")) throw new AssertionError("Unsupported file overwritten");
                Files.writeString(settings, valid);
                client.getInput().pressKey(InputConstants.KEY_RETURN);
                client.waitFor(mc -> button(mc.gui.screen(), "★") != null, 200);
                if (!draft.equals(archive.library().join().notes().get(id))) throw new AssertionError("Retry lost the draft");

                click(client, "historyUi.clear");
                client.waitFor(mc -> mc.gui.screen().getFocused() instanceof Button b && named(b, "gui.cancel"), 40);
                client.waitTicks(3);
                client.takeScreenshot("history-cancel");
                client.getInput().pressKey(InputConstants.KEY_RETURN);
                client.waitFor(mc -> button(mc.gui.screen(), "historyUi.clear") != null, 40);
                if (archive.read().join().size() != 4) throw new AssertionError("Default confirmation deleted matches");
                System.out.println("[MYRIAD-HISTORY-UX] PASS dropdown keys, empty reset, draft recovery, safe focus");
            } finally { client.runOnClient(mc -> mc.gui.setScreen(previous)); }
        });
    }

    private static void select(ClientGameTestContext client, String key, int direction) {
        click(client, key);
        client.waitFor(mc -> Dropdown.active(mc.gui.screen()), 40);
        client.getInput().pressKey(direction);
        client.getInput().pressKey(InputConstants.KEY_RETURN);
        client.waitFor(mc -> !Dropdown.active(mc.gui.screen()), 40);
    }

    private static void preserved(ClientGameTestContext client, String expected) {
        client.waitFor(mc -> mc.gui.screen().getFocused() instanceof EditBox field && field.active
                && expected.equals(field.getValue()), 200);
    }
    private static EditBox note(Screen screen) {
        return screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow();
    }
    private static boolean named(Button b, String key) {
        return b.getMessage().getString().equals(key) || b.getMessage().getContents() instanceof TranslatableContents text
                && text.getKey().equals(key.startsWith("gui.") ? key : "screen.myriad.report." + key);
    }
    private static Button button(Screen screen, String key) {
        return screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> named(b, key)).findFirst().orElse(null);
    }
    private static void click(ClientGameTestContext client, String key) {
        client.runOnClient(mc -> {
            var screen = mc.gui.screen();
            var target = button(screen, key);
            if (target == null || !target.active) throw new AssertionError("Missing or disabled control " + key);
            click(screen, target);
        });
        client.waitTicks(1);
    }
    private static void click(Screen screen, Button b) {
        var point = new MouseButtonEvent(b.getX()+b.getWidth()/2d, b.getY()+b.getHeight()/2d,
                new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
        if (!screen.mouseClicked(point, false)) throw new AssertionError("Click missed " + b.getMessage().getString());
        screen.mouseReleased(point);
    }
}
