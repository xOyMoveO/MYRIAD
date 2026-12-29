package com.myriad.client.gui.lobby;

import com.google.gson.Gson;
import com.myriad.game.lobby.AiLobbyConfig;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/** Local data only. Validate the entire replacement before moving it over a known version. */
final class AiPlans {
    private static final Gson JSON = new Gson();
    static final int LIMIT = 10;
    record Plan(String name, String split, String config) {
        AiLobbyConfig validated(boolean solo) {
            if (config == null || config.isBlank() || config.length() > 4096
                    || !("manual".equals(split) || "random".equals(split))) return null;
            var result = AiLobbyConfig.parseStrict(config);
            return result != null && result.validate(solo).valid() ? result : null;
        }
    }
    private record FileData(int version, List<Plan> plans) {}
    private final Path path;
    private final List<Plan> items = new ArrayList<>();
    private boolean damaged;

    AiPlans(Path path) {
        this.path = path;
        try {
            if (Files.exists(path)) items.addAll(read(path));
        } catch (IOException | RuntimeException badFile) {
            damaged = true;
        }
    }

    private static List<Plan> read(Path path) throws IOException {
        if (Files.size(path)>131072) throw new IOException("oversized AI preset file");
        var file = JSON.fromJson(Files.readString(path),FileData.class);
        if (file.version != 1 || file.plans.size()>LIMIT || file.plans.stream().anyMatch(p -> !valid(p)))
            throw new IOException("invalid AI presets");
        return List.copyOf(file.plans);
    }

    private static boolean valid(Plan p) {
        return p != null && p.name != null && !p.name.isBlank() && p.name.length() <= 32
                && p.name.chars().noneMatch(Character::isISOControl) && p.validated(true) != null;
    }

    boolean damaged() { return damaged; }
    List<Plan> items() { return List.copyOf(items); }

    boolean change(int index, Plan value) {
        if (damaged || index < 0 || index > items.size() || index >= LIMIT || value != null && !valid(value)) return false;
        var next = new ArrayList<>(items);
        if (value == null) {
            if (index == items.size()) return false;
            next.remove(index);
        } else if (index == items.size()) next.add(value);
        else next.set(index,value);
        try {
            Files.createDirectories(path.getParent());
            if (Files.exists(path) && !read(path).equals(items)) return false;
            var temp = Files.createTempFile(path.getParent(),"ai-plans-", ".tmp");
            try {
                Files.writeString(temp,JSON.toJson(new FileData(1,next)));
                if (!read(temp).equals(next)) return false;
                Files.move(temp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                items.clear();
                items.addAll(next);
                return true;
            } finally { Files.deleteIfExists(temp); }
        } catch (IOException | RuntimeException failure) { return false; }
    }
}
