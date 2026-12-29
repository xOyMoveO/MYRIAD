package com.myriad.client.hud;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.hud.HudLayoutConfig.State;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;

/** Portable, client-only positions. Never import unrelated settings from the source instance. */
public final class HudProfiles {
    public enum Preset { CLASSIC, COMPETITIVE, MINIMAL, LARGE, WIDE, SMALL, IMMERSIVE }
    private static final Gson JSON = new Gson();
    private HudProfiles() {}

    public static Map<Element, State> preset(Preset preset) {
        var next = new EnumMap<Element, State>(Element.class);
        for (var element : Element.values()) {
            if (element == Element.WORLD_BARS) continue;
            var state = HudLayoutConfig.defaults(element);
            float scale = switch (preset) {
                case SMALL -> element == Element.COMBAT ? .96f : .76f;
                case COMPETITIVE -> element == Element.COMBAT || element == Element.MINIMAP ? 1.08f : .9f;
                case MINIMAL, IMMERSIVE -> .88f;
                case LARGE -> element == Element.MINIMAP ? 1.1f : 1.32f;
                case CLASSIC, WIDE -> 1f;
            };
            boolean visible = state.visible() && (preset != Preset.IMMERSIVE && preset != Preset.MINIMAL || switch (element) {
                case INFO, TEAM, DPS, KILL_FEED, ANNOUNCEMENTS, FLOATERS -> false;
                default -> true;
            });
            float x = preset == Preset.WIDE ? switch (element) {
                case TEAM, INFO, BELT, DPS -> state.x() + .15f;
                case MINIMAP, BUFFS, COMBAT_STATS -> state.x() - .15f;
                case KILL_FEED -> .72f;
                default -> state.x();
            } : state.x();
            next.put(element, new State(x, state.y(), scale, visible));
        }
        return Map.copyOf(next);
    }

    public static void save(Path file, Map<Element, State> layout) throws IOException {
        write(file, encode(layout), null, false);
    }

    static byte[] encode(Map<Element, State> layout) {
        var root = new JsonObject();
        var hud = new JsonObject();
        layout.forEach((element, state) -> {
            hud.add(element.id(), JSON.toJsonTree(state));
        });
        root.addProperty("hudVersion", 2);
        root.add("hud", hud);
        return JSON.toJson(root).getBytes(StandardCharsets.UTF_8);
    }

    /** Keep the exact previous bytes, including unknown fields, while preferences are being committed. */
    static byte[] previous(Path file) throws IOException {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return null;
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 65536)
            throw new IOException("Invalid HUD backup");
        return Files.readAllBytes(file);
    }

    static void replaceBackup(Path file, byte[] expected, byte[] replacement) throws IOException {
        if (replacement == null) {
            if (Arrays.equals(previous(file), expected)) Files.deleteIfExists(file);
        } else write(file, replacement, expected, true);
    }

    private static void write(Path file, byte[] bytes, byte[] expected, boolean check) throws IOException {
        Files.createDirectories(file.getParent());
        Path tmp = Files.createTempFile(file.getParent(), "myriad-layout-", ".tmp");
        try {
            Files.write(tmp, bytes);
            if (check && !Arrays.equals(previous(file), expected)) throw new IOException("HUD backup changed externally");
            try { Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (java.nio.file.AtomicMoveNotSupportedException ex) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally { Files.deleteIfExists(tmp); }
    }

    /** Read all fields before changing the editor. Old flat layout JSON remains accepted. */
    public static Map<Element, State> load(Path file) throws IOException {
        if (Files.size(file) > 65536 || Files.isSymbolicLink(file)) throw new IOException("Invalid HUD file");
        try {
            var root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            var hud = root.has("hud") ? root.getAsJsonObject("hud") : root;
            var next = new EnumMap<Element, State>(Element.class);
            for (var element : Element.values()) {
                if (!hud.has(element.id())) continue;
                var row = hud.getAsJsonObject(element.id());
                if (!row.has("x") || !row.has("y")) throw new IOException("Missing HUD position");
                for (String key : new String[]{"x","y","scale"}) {
                    if (row.has(key) && !row.getAsJsonPrimitive(key).isNumber()) throw new IOException("Invalid HUD number");
                }
                if (row.has("visible") && !row.getAsJsonPrimitive("visible").isBoolean())
                    throw new IOException("Invalid visibility");
                var state = HudLayoutConfig.stateFrom(hud, element);
                next.put(element, element == Element.WORLD_BARS ? new State(.5f,.5f,1,state.visible()) : state);
            }
            if (next.isEmpty()) throw new IOException("No recognized HUD elements");
            if (!next.containsKey(Element.KILL_FEED) && next.containsKey(Element.ANNOUNCEMENTS))
                next.put(Element.KILL_FEED, HudLayoutConfig.inheritedKillFeed(next.get(Element.ANNOUNCEMENTS)));
            return Map.copyOf(next);
        } catch (RuntimeException ex) { throw new IOException("Malformed HUD layout", ex); }
    }
}
