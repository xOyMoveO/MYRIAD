package com.myriad.client.state;

import com.google.gson.Gson;
import com.myriad.network.NetworkSetup.MatchResultEntry;
import com.myriad.network.NetworkSetup.MatchResultsPayload;
import com.myriad.network.payload.DeathRecapPayload;
import com.myriad.network.payload.MatchReportPayload;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** Local results only. One immutable file per round so a damaged file cannot erase the other 99.
 * The server address and local world path are never included in a result or export. */
public final class MatchHistory {
    public static final int LIMIT = 100;
    private static final Gson JSON = new Gson();
    private static final Executor IO = Executors.newSingleThreadExecutor(Thread.ofPlatform()
            .daemon().name("myriad-result-io").factory());

    public record Game(long received, MatchResultsPayload sheet, MatchReportPayload report, DeathRecapPayload recap) {
        public Game {
            if (received <= 0 || report == null || report.round() == null || !report.matches(sheet))
                throw new IllegalArgumentException("Invalid local result");
        }
        public MatchResultEntry self() { return sheet.entries().get(report.self()); }
        public boolean victory() { return !sheet.winner().isEmpty() && sheet.winner().equals(self().faction()); }
        public String mode() { return report.arena() + (sheet.hasAi() ? "_ai" : ""); }
        public LocalDate date() { return Instant.ofEpochMilli(received).atZone(ZoneId.systemDefault()).toLocalDate(); }
        public boolean matches(String mode, String hero, LocalDate date) {
            return (mode == null || mode.equals(mode())) && (hero == null || hero.equals(self().character()))
                    && (date == null || date.equals(date()));
        }
    }
    private final Path folder;
    private final Path exports;
    private final UUID owner;

    public MatchHistory(Path root, String server, UUID owner) {
        if (server == null || server.isBlank() || owner == null) throw new IllegalArgumentException();
        this.owner = owner;
        var scope = UUID.nameUUIDFromBytes(server.getBytes(StandardCharsets.UTF_8));
        folder = root.resolve("myriad/history/v1").resolve(scope.toString()).resolve(owner.toString());
        exports = root.resolve("myriad/exports");
    }

    private List<Path> files() throws IOException {
        if (!Files.isDirectory(folder)) return List.of();
        try (var stream = Files.list(folder)) {
            return stream.filter(path -> path.getFileName().toString().matches("[0-9a-f-]{36}\\.json"))
                    .sorted(Comparator.comparingLong((Path p) -> p.toFile().lastModified()).reversed()).toList();
        }
    }

    public CompletableFuture<List<Game>> read() {
        return CompletableFuture.supplyAsync(() -> {
            var games = new ArrayList<Game>();
            try {
                for (Path path : files()) {
                    if (games.size() >= LIMIT) break;
                    try {
                        if (Files.size(path) > 1_048_576L) continue;
                        Game game = JSON.fromJson(Files.readString(path), Game.class);
                        if (game != null && belongs(game) && path.getFileName().toString().equals(game.report().round() + ".json"))
                            games.add(game);
                    } catch (IOException | RuntimeException ignored) { /* Isolate malformed records. */ }
                }
            } catch (IOException ex) { throw new java.io.UncheckedIOException(ex); }
            games.sort(Comparator.comparingLong(Game::received).reversed());
            return List.copyOf(games);
        }, IO);
    }

    private boolean belongs(Game game) {
        return owner.equals(game.report().seats().get(game.report().self()).id());
    }

    public CompletableFuture<Boolean> save(Game game) {
        return CompletableFuture.supplyAsync(() -> {
            if (!belongs(game)) return false;
            try {
                Files.createDirectories(folder);
                Path target = folder.resolve(game.report().round() + ".json");
                if (Files.exists(target)) return false;
                var temp = Files.createTempFile(folder, "result-", ".tmp");
                try {
                    Files.writeString(temp, JSON.toJson(game));
                    try { Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE); }
                    catch (java.nio.file.AtomicMoveNotSupportedException ex) { Files.move(temp, target); }
                } finally { Files.deleteIfExists(temp); }
                for (var path : files().stream().skip(LIMIT).toList()) Files.deleteIfExists(path);
                return true;
            } catch (IOException ex) { throw new java.io.UncheckedIOException(ex); }
        }, IO);
    }

    public CompletableFuture<Void> clear() {
        return CompletableFuture.runAsync(() -> {
            try { for (var path : files()) Files.deleteIfExists(path); }
            catch (IOException ex) { throw new java.io.UncheckedIOException(ex); }
        }, IO);
    }

    /** No usernames, UUIDs, addresses, grades, coordinates or raw text fields in the export. */
    public CompletableFuture<Path> export(List<Game> games) {
        return CompletableFuture.supplyAsync(() -> {
            var text = new StringBuilder("date,arena,ai,hero,seconds,result,kills,deaths,assists,gold,damage,taken,received\n");
            for (var game : games) {
                if (!belongs(game)) continue;
                var r = game.self();
                if (!r.character().matches("[a-z0-9_]+") || !game.report().arena().matches("[a-z0-9_]+")) continue;
                String result = game.sheet().winner().isEmpty() ? "draw" : game.victory() ? "win" : "loss";
                text.append(game.date()).append(',').append(game.report().arena()).append(',')
                        .append(game.sheet().hasAi()).append(',').append(r.character()).append(',')
                        .append(game.sheet().durationSeconds()).append(',').append(result).append(',')
                        .append(r.kills()).append(',').append(r.deaths()).append(',').append(r.assists()).append(',')
                        .append(r.gold()).append(',').append(r.heroDamage()).append(',').append(r.damageTaken())
                        .append(',').append(r.healingReceived()).append('\n');
            }
            try {
                Files.createDirectories(exports);
                var output = Files.createTempFile(exports, "myriad-", ".csv");
                return Files.writeString(output, text);
            } catch (IOException ex) { throw new java.io.UncheckedIOException(ex); }
        }, IO);
    }
}
