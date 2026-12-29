package com.myriad.client.input;

import com.google.gson.Gson;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.InputConstants.Key;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import static com.mojang.blaze3d.platform.InputConstants.*;

/** Fixed local slots plus one rollback record. Clipboard input is data, never a key name lookup or a path. */
public final class BindingProfiles {
    public static final int LIMIT = 10;
    private static final int MAX_LENGTH = 8192;
    private static final String PREFIX = "MYRIAD-KEYS-1 ";
    private static final Map<String, Key> KEYS = keys();
    private static final Gson JSON = new Gson();
    private final Path dir;

    public BindingProfiles(Path config) { dir = config.resolve("myriad-keys"); }

    private static Map<String, Key> keys() {
        Map<String, Key> names = new HashMap<>();
        names.put(InputConstants.UNKNOWN.getName(), InputConstants.UNKNOWN);
        for (int i = MOUSE_BUTTON_LEFT; i <= MOUSE_BUTTON_8; i++) {
            var key = InputConstants.Type.MOUSE.getOrCreate(i);
            names.put(key.getName(), key);
        }
        // 26.3 uses SDL scancodes. Keep the named keyboard ranges only and reserve Escape for cancellation.
        for (int[] range : new int[][]{{KEY_A, KEY_RETURN}, {KEY_BACKSPACE, KEY_BACKSLASH},
                {KEY_SEMICOLON, KEY_NUMPAD0}, {KEY_NUMPADEQUALS, KEY_F24},
                {KEY_NUMPADCOMMA, KEY_NUMPADCOMMA}, {KEY_LCONTROL, KEY_RGUI}}) {
            for (int i = range[0]; i <= range[1]; i++) {
                var key = InputConstants.Type.KEYBOARD.getOrCreate(i);
                names.put(key.getName(), key);
            }
        }
        return Map.copyOf(names);
    }

    public static boolean supported(Key key) { return key.equals(KEYS.get(key.getName())); }

    public static String encode(Map<String, Key> bindings) {
        var names = new LinkedHashMap<String, String>();
        bindings.forEach((name, key) -> {
            if (!supported(key)) throw new IllegalArgumentException("Unsupported binding");
            names.put(name, key.getName());
        });
        return PREFIX + JSON.toJson(names);
    }

    /** Validate the complete flat object (including duplicate fields) before the caller changes its draft. */
    public static Map<String, Key> decode(String text, Set<String> actions) throws IOException {
        if (text == null || text.length() > MAX_LENGTH || !text.startsWith(PREFIX))
            throw new IOException("Invalid key preset");
        var result = new LinkedHashMap<String, Key>();
        try (var json = new JsonReader(new StringReader(text.substring(PREFIX.length())))) {
            json.beginObject();
            while (json.hasNext()) {
                String action = json.nextName();
                if (!actions.contains(action) || result.containsKey(action) || json.peek() != JsonToken.STRING)
                    throw new IOException("Unknown or repeated action");
                Key key = KEYS.get(json.nextString());
                if (key == null) throw new IOException("Unknown key");
                result.put(action, key);
            }
            json.endObject();
            if (result.isEmpty() || json.peek() != JsonToken.END_DOCUMENT) throw new IOException("Invalid preset");
        } catch (RuntimeException ex) {
            throw new IOException("Malformed key preset", ex);
        }
        return Map.copyOf(result);
    }

    private Path path(int slot) {
        if (slot < 0 || slot > LIMIT) throw new IllegalArgumentException("Bad slot");
        return dir.resolve(slot == 0 ? "previous.txt" : slot + ".txt");
    }

    public boolean exists(int slot) { return Files.exists(path(slot)); }

    public Map<String, Key> load(int slot, Set<String> actions) throws IOException {
        Path file = path(slot);
        if (Files.isSymbolicLink(file) || Files.size(file) > MAX_LENGTH) throw new IOException("Invalid key file");
        return decode(Files.readString(file), actions);
    }

    public void save(int slot, Map<String, Key> bindings) throws IOException {
        Path target = path(slot);
        Files.createDirectories(dir);
        Path temp = Files.createTempFile(dir, "keys-", ".tmp");
        try {
            Files.writeString(temp, encode(bindings));
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException ex) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally { Files.deleteIfExists(temp); }
    }
}
