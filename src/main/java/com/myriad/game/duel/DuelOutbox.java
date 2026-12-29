package com.myriad.game.duel;

import com.google.gson.Gson;
import com.myriad.Myriad;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

/** One atomic checkpoint per finished match. The receiving client acknowledges only after archival. */
public final class DuelOutbox {
    private static final Gson JSON = new Gson();
    private static final int MAX_CHARS = 16384;
    private static final Map<MinecraftServer, DuelOutbox> servers = new WeakHashMap<>();
    private final Path directory;
    private final Map<UUID, Pending> pending = new HashMap<>();
    private UUID latest;

    private record Pending(DuelReport report, List<UUID> waiting) {
        Pending {
            waiting = List.copyOf(waiting);
            if (waiting.isEmpty() || waiting.size() > 2 || waiting.stream().anyMatch(id -> report.seat(id) < 0))
                throw new IllegalArgumentException("Invalid duel delivery targets");
        }
    }

    public record Delivery(DuelReport report, boolean live) {
        public static Delivery decode(String json) {
            if (json == null || json.length() > MAX_CHARS) return null;
            try {
                var value = JSON.fromJson(json, Delivery.class);
                return value != null && value.report != null ? value : null;
            } catch (RuntimeException e) { return null; }
        }
    }

    static DuelOutbox of(MinecraftServer server) {
        return servers.computeIfAbsent(server, s -> new DuelOutbox(s.getWorldPath(LevelResource.ROOT)
                .resolve("myriad_duel_reports")));
    }

    public DuelOutbox(Path directory) {
        this.directory = directory;
        if (!Files.isDirectory(directory)) return;
        try (var files = Files.newDirectoryStream(directory, "*.json")) {
            for (Path file : files) {
                try {
                    if (Files.size(file) > MAX_CHARS * 4L) continue;
                    var item = JSON.fromJson(Files.readString(file), Pending.class);
                    if (file.equals(path(item.report.id()))) pending.put(item.report.id(), item);
                } catch (IOException | RuntimeException ex) {
                    Myriad.LOGGER.warn("Unreadable duel checkpoint {}", file, ex);
                }
            }
        } catch (IOException ex) {
            Myriad.LOGGER.warn("Cannot read pending duel reports", ex);
        }
    }

    private Path path(UUID id) { return directory.resolve(id + ".json"); }
    private void update(UUID id, Pending item) {
        // Keep in-memory delivery available even when the host has run out of disk space.
        if (item == null) pending.remove(id);
        else pending.put(id, item);
        try {
            if (item == null) {
                Files.deleteIfExists(path(id));
                return;
            }
            Files.createDirectories(directory);
            Path temp = Files.createTempFile(directory, "result", ".tmp");
            try {
                Files.writeString(temp, JSON.toJson(item));
                Files.move(temp, path(id), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException ex) {
            Myriad.LOGGER.warn("Cannot persist duel report {}", id, ex);
        }
    }

    public void freeze(DuelReport report) {
        if (pending.containsKey(report.id()) || report.id().equals(latest)) return;
        latest = report.id();
        var recipients = report.seats().stream().filter(s -> !s.ai()).map(DuelReport.Seat::id).toList();
        update(latest, new Pending(report, recipients));
    }
    public void deliver(UUID player, boolean live, Consumer<String> send) {
        for (var entry : List.copyOf(pending.values())) {
            if (!entry.waiting.contains(player)) continue;
            boolean current = live && entry.report.id().equals(latest);
            if (!live || current) send.accept(JSON.toJson(new Delivery(entry.report, current)));
        }
    }
    public void ack(UUID player, UUID id) {
        var entry = pending.get(id);
        if (entry == null || !entry.waiting.contains(player)) return;
        var rest = entry.waiting.stream().filter(member -> !member.equals(player)).toList();
        update(id, rest.isEmpty() ? null : new Pending(entry.report, rest));
    }
}
