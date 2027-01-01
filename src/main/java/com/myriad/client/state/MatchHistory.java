package com.myriad.client.state;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.myriad.game.duel.DuelReport;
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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** Local results only. One immutable file per round so a damaged file cannot erase its neighbors.
 * The server address and local world path are never included in a result or export. */
public final class MatchHistory {
    public static final int LIMIT = 500;
    public static final int STAR_LIMIT=100;
    private static final int MAX_LIVES = 32;
    // Each bounded life fits in 1 MiB even with six-byte JSON escapes in all source strings.
    // Include the legacy last-recap copy and the frozen gameplay report in the same envelope.
    private static final long MAX_GAME_BYTES = (MAX_LIVES + 2L) * 1_048_576L;
    private static final Gson JSON = new Gson();
    private static final Executor IO = Executors.newSingleThreadExecutor(Thread.ofPlatform()
            .daemon().name("myriad-result-io").factory());

    public record Game(long received, MatchResultsPayload sheet, MatchReportPayload report, DeathRecapPayload recap, String loadout,
                       List<DeathRecapPayload> lives) {
        public Game(long received,MatchResultsPayload sheet,MatchReportPayload report,DeathRecapPayload recap){
            this(received,sheet,report,recap,"",List.of());
        }
        public Game {
            lives=lives==null?List.of():List.copyOf(lives);
            if(lives.size()>MAX_LIVES)throw new IllegalArgumentException("Too many private lives");
            if(loadout==null||loadout.length()>512||loadout.chars().anyMatch(c->c<32||c==167))loadout="";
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

    public Path contactFile() { return folder.resolve("people.json"); }

    private List<Path> files() throws IOException {return files(folder);}
    private List<Path> files(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) return List.of();
        try (var stream = Files.list(dir)) {
            return stream.filter(path -> path.getFileName().toString().matches("[0-9a-f-]{36}\\.json"))
                    .sorted(Comparator.comparingLong((Path p) -> p.toFile().lastModified()).reversed()).toList();
        }
    }
    public record Library(List<Game> games, Set<UUID> stars,Map<UUID,String> notes,int limit,List<UUID> ordinary){}
    private record Preferences(int version,int limit,Map<UUID,String> notes){}
    private Path favorites(){return folder.resolve("favorites");}
    private Path settings(){return folder.resolve("library.json");}
    private static boolean legal(int limit){return limit==100||limit==500||limit==1000;}
    private Preferences preferences() throws IOException {
        if(!Files.exists(settings()))return new Preferences(1,LIMIT,Map.of());
        if(Files.size(settings())>2_000_000)throw new IOException("Large archive metadata");
        var p=JSON.fromJson(Files.readString(settings()),Preferences.class);
        if(p==null||p.version!=1||!legal(p.limit)||p.notes==null)throw new IOException("Unsupported library");
        return p;
    }
    private static void encode(Path temporary, Object value) throws IOException {
        try (var writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
            JSON.toJson(value, writer);
        }
        if (value instanceof Game && Files.size(temporary) > MAX_GAME_BYTES)
            throw new IOException("Oversized private match archive");
    }

    private static void write(Path path,Object value)throws IOException{
        Files.createDirectories(path.getParent());
        Path tmp=Files.createTempFile(path.getParent(),"archive-",".tmp");
        try{
            encode(tmp, value);
            Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(tmp);}
    }
    private List<Game> load(Path dir,int limit)throws IOException{
        var games=new ArrayList<Game>();
        for(Path path:files(dir)){
            if(games.size()>=limit)break;
            try{
                if (Files.size(path) > MAX_GAME_BYTES) continue;
                Game g = decode(path);
                if(g!=null&&belongs(g)&&path.getFileName().toString().equals(g.report().round()+".json"))games.add(g);
            }catch(IOException|RuntimeException ignored){/* One malformed round does not hide other games. */}
        }
        games.sort(Comparator.comparingLong(Game::received).reversed());
        return List.copyOf(games);
    }
    @FunctionalInterface private interface Work<T>{T run()throws IOException;}
    private <T> CompletableFuture<T> async(Work<T> work){
        return CompletableFuture.supplyAsync(()->{
            try{return work.run();}catch(IOException ex){throw new java.io.UncheckedIOException(ex);}
        },IO);
    }
    /** Duels share account/server isolation and the history worker, never the MOBA file list or quota. */
    public CompletableFuture<Boolean> saveDuel(DuelReport result) {
        return async(() -> {
            if (result.seat(owner) < 0) throw new IllegalArgumentException("Wrong duel recipient");
            var dir = folder.resolve("duels");
            var file = dir.resolve(result.id() + ".json");
            if (Files.exists(file) && readDuel(file) != null) return false;
            write(file, result);
            return true;
        });
    }

    private DuelReport readDuel(Path file) {
        try {
            if (Files.size(file) > 65536) return null;
            var result = JSON.fromJson(Files.readString(file), DuelReport.class);
            if (result.seat(owner) >= 0 && file.getFileName().toString().equals(result.id() + ".json")) return result;
        } catch (IOException | RuntimeException ignored) { /* Each match stands alone. */ }
        return null;
    }

    public CompletableFuture<List<DuelReport>> duels() {
        return async(() -> files(folder.resolve("duels")).stream().map(this::readDuel)
                .filter(java.util.Objects::nonNull).sorted(Comparator.comparingLong(DuelReport::endedAt).reversed()).toList());
    }

    public CompletableFuture<List<Game>> read(){return async(()->load(folder,preferences().limit));}
    public CompletableFuture<Library> library(){
        return async(()->{
            var pref=preferences();
            var all=new LinkedHashMap<UUID,Game>();
            var stars=new HashSet<UUID>();
            var normal=load(folder,pref.limit);
            for(var g:normal)all.put(g.report().round(),g);
            var ordinary=List.copyOf(all.keySet());
            for(var g:load(favorites(),STAR_LIMIT)){
                stars.add(g.report().round());all.putIfAbsent(g.report().round(),g);
            }
            return new Library(all.values().stream().sorted(Comparator.comparingLong(Game::received).reversed()).toList(),
                    Set.copyOf(stars),Map.copyOf(pref.notes),pref.limit,ordinary);
        });
    }
    public CompletableFuture<Boolean> star(Game game,boolean value,String note){
        return async(()->{
            if(!belongs(game)||note==null||note.length()>96||note.chars().anyMatch(c->c<32||c==167))return false;
            var id=game.report().round();
            var path=favorites().resolve(id+".json");
            if(value&&!Files.exists(path)&&files(favorites()).size()>=STAR_LIMIT)return false;
            var pref=preferences();
            var notes=new LinkedHashMap<>(pref.notes);
            if(note.isBlank()||!value)notes.remove(id);else notes.put(id,note.strip());
            if(value)write(path,game);
            write(settings(),new Preferences(1,pref.limit,notes));
            if(!value)Files.deleteIfExists(path);
            return true;
        });
    }
    /** The preview owns an exact removal list. An intervening match invalidates it. */
    public CompletableFuture<Boolean> retain(Library preview,int limit){
        return async(()->{
            if(!legal(limit))return false;
            var pref=preferences();
            var current=load(folder,pref.limit).stream().map(g->g.report().round()).toList();
            if(!current.equals(preview.ordinary)||preview.limit!=pref.limit)return false;
            write(settings(),new Preferences(1,limit,pref.notes));
            for(UUID id:current.stream().skip(limit).toList())Files.deleteIfExists(folder.resolve(id+".json"));
            return true;
        });
    }

    // Gson bypasses the wire codecs. Validate only on disk reads, never on receipt of a live result.
    private static Game decode(Path path) throws IOException {
        var root = new JsonObject();
        DeathRecapPayload recap = null;
        var lives = new ArrayList<DeathRecapPayload>();
        // Parse a life at a time. A long match need not materialize a second tree for all its
        // private events, and a damaged optional receipt must not hide the public score sheet.
        try (var input = new JsonReader(Files.newBufferedReader(path, StandardCharsets.UTF_8))) {
            input.beginObject();
            while (input.hasNext()) {
                String key = input.nextName();
                switch (key) {
                    case "recap" -> recap = readRecap(JsonParser.parseReader(input));
                    case "lives" -> {
                        lives.clear();
                        if (input.peek() != JsonToken.BEGIN_ARRAY) {
                            input.skipValue();
                            continue;
                        }
                        int count = 0;
                        input.beginArray();
                        while (input.hasNext()) {
                            if (++count > MAX_LIVES) {
                                input.skipValue();
                                continue;
                            }
                            var life = readRecap(JsonParser.parseReader(input));
                            if (life != null && life.life() != null) lives.add(life);
                        }
                        input.endArray();
                        if (count > MAX_LIVES) lives.clear();
                    }
                    case "received", "sheet", "report", "loadout" -> root.add(key, JsonParser.parseReader(input));
                    default -> input.skipValue();
                }
            }
            input.endObject();
            if (input.peek() != JsonToken.END_DOCUMENT) return null;
        }
        Game game = JSON.fromJson(root, Game.class);
        var sheet = game.sheet();
        var report = game.report();
        int n = report.seats().size();
        if (sheet.durationSeconds() < 0 || !List.of("", "guardian", "destruction").contains(sheet.winner())
                || !bounded(sheet.aiSummary(), 160) || !MatchReportPayload.ARENAS.contains(report.arena())
                || !List.of("", "S+", "S", "A", "B", "C").contains(report.privateGrade())) return null;
        var ids = new HashSet<UUID>();
        for (int i = 0; i < n; i++) {
            var row = sheet.entries().get(i);
            var seat = report.seats().get(i);
            if (row == null || !bounded(row.name(), 64) || !bounded(row.aiTag(), 64)
                    || !bounded(row.character(), 32) || !List.of("guardian", "destruction").contains(row.faction())
                    || row.level() < 0 || row.level() > 20 || row.kills() < 0 || row.assists() < 0 || row.deaths() < 0
                    || row.gold() < 0 || row.heroDamage() < 0 || row.damageTaken() < 0 || row.healingReceived() < 0
                    || seat.id() == null || !ids.add(seat.id()) || seat.healing() < -1 || seat.shielding() < -1
                    || seat.control() < -1 || seat.building() < -1 || seat.camps() < -1 || seat.casts() < -1
                    || seat.skillDamage() < -1 || seat.basicDamage() < -1
                    || seat.honors().stream().anyMatch(h -> h.isBlank() || h.length() > 16)) return null;
            int last = -1;
            for (var sample : seat.samples()) {
                if (sample.second() <= last || sample.second() > sheet.durationSeconds()
                        || sample.gold() < 0 || sample.xp() < 0) return null;
                last = sample.second();
            }
        }
        for (var event : report.events()) {
            if (event.kind() == null || event.second() < 0 || event.second() > sheet.durationSeconds()
                    || event.actor() < -1 || event.actor() >= n || event.victim() < -1 || event.victim() >= n
                    || event.helpers().size() > n || event.helpers().stream().anyMatch(i -> i < 0 || i >= n)
                    || !bounded(event.source(), 80) || event.gold() < -1) return null;
        }
        var self = report.seats().get(report.self()).id();
        if (recap != null && !recap.belongsTo(self)) recap = null;
        lives.removeIf(life -> !life.belongsTo(self));
        return new Game(game.received(), sheet, report, recap, game.loadout(), lives);
    }

    /** A damaged private recap should not cost the player the rest of the match. */
    private static DeathRecapPayload readRecap(JsonElement value) {
        if (value == null || value.isJsonNull()) return null;
        try {
            var recap = JSON.fromJson(value, DeathRecapPayload.class);
            if (!recap.present() || recap.voidKiller() != null && !bounded(recap.voidKiller(), 96)) return null;
            for (var hit : recap.hits()) {
                if (!source(hit.source()) || hit.before() < 0 || hit.before() > DeathRecapPayload.WINDOW
                        || hit.kind() < 0 || hit.kind() > 3 || !Float.isFinite(hit.health()) || hit.health() < 0
                        || !Float.isFinite(hit.shield()) || hit.shield() < 0) return null;
            }
            for (var control : recap.controls()) {
                if (!source(control.source()) || control.before() < 0 || control.before() > DeathRecapPayload.WINDOW
                        || control.ticks() < 1 || control.ticks() > DeathRecapPayload.WINDOW + 1
                        || control.kind() < 1 || control.kind() > 6) return null;
            }
            return recap;
        } catch (RuntimeException malformed) { return null; }
    }

    private static boolean source(DeathRecapPayload.Source source) {
        return source != null && source.id() != null && source.category() >= 0 && source.category() <= 5
                && bounded(source.name(), 96) && bounded(source.role(), 64) && bounded(source.skill(), 128);
    }
    private static boolean bounded(String value, int limit) { return value != null && value.length() <= limit; }

    private boolean belongs(Game game) {
        return owner.equals(game.report().seats().get(game.report().self()).id())
                &&(game.recap()==null||game.recap().belongsTo(owner))
                &&game.lives().stream().allMatch(r->r.belongsTo(owner));
    }

    CompletableFuture<Boolean> containsRound(Game candidate) {
        return CompletableFuture.supplyAsync(()->{
            try {
                var old=decode(folder.resolve(candidate.report().round()+".json"));
                return old!=null && belongs(old) && old.report().round().equals(candidate.report().round())
                        && old.sheet().equals(candidate.sheet());
            } catch (IOException | RuntimeException invalid) { return false; }
        },IO);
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
                    encode(temp, game);
                    try { Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE); }
                    catch (java.nio.file.AtomicMoveNotSupportedException ex) { Files.move(temp, target); }
                } finally { Files.deleteIfExists(temp); }
                int cap=preferences().limit;
                if(files().size()>cap)for(var other:load(folder,Integer.MAX_VALUE).stream().skip(cap).toList())
                    Files.deleteIfExists(folder.resolve(other.report().round()+".json"));
                return true;
            } catch (IOException ex) { throw new java.io.UncheckedIOException(ex); }
        }, IO);
    }

    /** Compare and delete on the same serial history worker. A new round requires a fresh preview. */
    public CompletableFuture<Boolean> clear(Library preview) {
        return async(() -> {
            var pref = preferences();
            if (preview.limit() != pref.limit()) return false;
            var current = load(folder, pref.limit()).stream().map(game -> game.report().round()).toList();
            if (!current.equals(preview.ordinary())) return false;
            for (var round : current) Files.deleteIfExists(folder.resolve(round + ".json"));
            return true;
        });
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
                String result = "interrupted".equals(game.sheet().aiSummary())?"interrupted":game.sheet().winner().isEmpty() ? "draw" : game.victory() ? "win" : "loss";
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
