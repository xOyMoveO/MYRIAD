package com.myriad.game.intro;

import com.google.gson.Gson;
import com.myriad.Myriad;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.UUID;
import net.minecraft.util.DirectoryLock;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/** Only a freshly minted directory below the profile root can be opened as a world. */
public final class TrialStore {
    private static final Gson JSON = new Gson();
    private final Path home;
    private final UUID owner;

    public TrialStore(Path game, UUID owner) throws IOException {
        this.owner = owner;
        home = folder(folder(game.toRealPath(), "myriad-intro"), owner.toString());
    }

    private static Path folder(Path base, String name) throws IOException {
        Path dir = base.resolve(name);
        try { Files.createDirectory(dir); } catch (FileAlreadyExistsException ignored) {}
        requireDirectory(dir);
        return dir;
    }

    private static void requireDirectory(Path path) throws IOException {
        if (!Files.isDirectory(path, NOFOLLOW_LINKS) || !path.toRealPath().equals(path))
            throw new IOException("Unsafe trial directory " + path);
    }

    public static final class Progress {
        public int version = 1;
        public int offers;
        public boolean skipped, started, completed;
        public String checkpoint = "";
        public int courseVersion=1;
        public java.util.Map<String,String> checkpoints=new java.util.HashMap<>();
        public String course = "intro.thunder", hero = "tianxing";
        public Exercise.Mode mode=Exercise.Mode.STANDARD;
        public RecordBook book=new RecordBook();
        public java.util.Set<String> practised = new java.util.HashSet<>();
        public boolean ask() { return !started && !skipped && !completed && offers < 3; }
    }

    public Progress read() throws IOException {
        requireDirectory(home);
        Path file = home.resolve("progress.json");
        if (Files.notExists(file, NOFOLLOW_LINKS)) return new Progress();
        return readFile(file);
    }

    private Progress readFile(Path file) throws IOException {
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS) || Files.size(file) > 1_048_576)
            throw new IOException("Unsafe trial profile");
        try {
            var source=com.google.gson.JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            if (!source.has("version") || !java.util.Set.of("version","offers","started","completed","skipped","checkpoint",
                    "course","hero","practised","mode","book","courseVersion","checkpoints").containsAll(source.keySet()))
                throw new IOException("Unknown trial profile");
            var value = JSON.fromJson(source, Progress.class);
            if (value == null || value.version != 1 || value.offers < 0 || value.offers > 3 || value.checkpoint == null || value.practised == null || value.course == null || value.book == null || value.mode == null)
                throw new IOException("Unsupported trial profile");
            if (!java.util.Set.of("intro.thunder","intro.sunset","intro.dew").containsAll(value.practised)
                    || value.hero==null || value.checkpoint.length()>32 || !value.course.matches("intro\\.(thunder|sunset|dew)|p0[1-8]|s[1-8]"))
                throw new IOException("Invalid trial course");
            if (value.checkpoints==null || value.checkpoints.size()>3 || value.courseVersion<1
                    || value.course.equals("p06") && value.courseVersion > Exercise.all().get("p06").version()
                    || !com.myriad.character.FirstGroupSkills.active(value.hero))
                throw new IOException("Invalid course identity");
            for (var e:value.checkpoints.entrySet()) {
                if (!java.util.Set.of("intro.thunder","intro.sunset","intro.dew").contains(e.getKey())
                        || e.getValue()==null || e.getValue().length()>32) throw new IOException("Invalid checkpoint");
            }
            value.book.validate();
            return value;
        } catch (RuntimeException ex) { throw new IOException("Invalid trial profile", ex); }
    }

    public void save(Progress value) throws IOException { write("progress.json",value); }
    public void exportProfile() throws IOException { write("export.json",read()); }
    public Progress preview(boolean backup) throws IOException {
        requireDirectory(home);
        var next=readFile(home.resolve(backup?"backup.json":"import.json"));
        // A local reset of scores may retain earned honours. An external import cannot mint a bare title.
        if (!backup && next.book.badges.contains(2) && !next.book.eightChapters() && !read().book.badges.contains(2))
            throw new IOException("Missing chapter results");
        return next;
    }
    public void replace(Progress reviewed) throws IOException {
        write("backup.json",read());
        save(reviewed);
    }
    private void write(String name, Progress value) throws IOException {
        requireDirectory(home);
        Path temp = Files.createTempFile(home, "progress", ".tmp");
        try {
            Files.writeString(temp, JSON.toJson(value), WRITE, TRUNCATE_EXISTING, NOFOLLOW_LINKS);
            if (Files.size(temp)>1_048_576) throw new IOException("Trial profile too large");
            Files.move(temp, home.resolve(name), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temp); }
    }

    public record Lease(Path root, FileChannel channel, FileLock lock) implements AutoCloseable {
        public Path world() { return root.resolve("trial"); }
        @Override public void close() throws IOException { channel.close(); }
    }

    private String token(Path path) { return "myriad:trial/1 " + owner + " " + path.getFileName(); }

    public Lease create() throws IOException {
        requireDirectory(home);
        Path dir = Files.createDirectory(folder(home, "sessions").resolve(UUID.randomUUID().toString()));
        var channel = FileChannel.open(dir.resolve("lease"), CREATE_NEW, WRITE, NOFOLLOW_LINKS);
        try {
            FileLock lock = channel.tryLock();
            if (lock == null) throw new IOException("Trial already in use");
            Files.writeString(dir.resolve("owner"), token(dir), CREATE_NEW);
            return new Lease(dir, channel, lock);
        } catch (Exception e) { channel.close(); throw e; }
    }

    public int recover() throws IOException {
        requireDirectory(home);
        int retained = 0;
        try (var entries = Files.newDirectoryStream(folder(home, "sessions"))) {
            for (Path entry : entries) {
                try { reclaim(entry); }
                catch (IOException | IllegalArgumentException | OverlappingFileLockException ex) {
                    Myriad.LOGGER.warn("Retaining unverified or busy trial {} ({})", entry, ex.toString());
                    retained++;
                }
            }
        }
        return retained;
    }

    private void reclaim(Path dir) throws IOException {
        requireDirectory(dir);
        String id = dir.getFileName().toString();
        Path mark = dir.resolve("owner"), lease = dir.resolve("lease"), world = dir.resolve("trial");
        if (!UUID.fromString(id).toString().equals(id) || !Files.isRegularFile(mark, NOFOLLOW_LINKS)
                || Files.size(mark) > 128 || !Files.readString(mark).equals(token(dir)) || !Files.isRegularFile(lease, NOFOLLOW_LINKS))
            throw new IOException("Missing owner");
        try (var channel = FileChannel.open(lease, WRITE, NOFOLLOW_LINKS); var lock = channel.tryLock()) {
            if (lock == null) throw new IOException("Active lease");
            // Validate the entire tree before deleting even one file. Never follow a link.
            Files.walkFileTree(dir, new SimpleFileVisitor<>() {
                private void check(Path p) throws IOException {
                    if (!p.equals(dir) && !p.equals(mark) && !p.equals(lease) && !p.startsWith(world))
                        throw new IOException("Unexpected file " + p);
                }
                @Override public FileVisitResult preVisitDirectory(Path p, BasicFileAttributes attrs) throws IOException {
                    check(p);
                    requireDirectory(p);
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFile(Path p, BasicFileAttributes attrs) throws IOException {
                    check(p);
                    if (!attrs.isRegularFile() || p.equals(world)) throw new IOException("Unsafe file " + p);
                    return FileVisitResult.CONTINUE;
                }
            });
            if (Files.exists(world, NOFOLLOW_LINKS)) {
                if (DirectoryLock.isLocked(world)) throw new IOException("World open");
                Files.walkFileTree(world, new SimpleFileVisitor<>() {
                    @Override public FileVisitResult visitFile(Path p, BasicFileAttributes attrs) throws IOException {
                        Files.delete(p);
                        return FileVisitResult.CONTINUE;
                    }
                    @Override public FileVisitResult postVisitDirectory(Path p, IOException error) throws IOException {
                        if (error != null) throw error;
                        Files.delete(p);
                        return FileVisitResult.CONTINUE;
                    }
                });
            }
            Files.delete(mark);
        }
        Files.delete(lease);
        Files.delete(dir);
    }
}
