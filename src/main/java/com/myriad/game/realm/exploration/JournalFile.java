package com.myriad.game.realm.exploration;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;
import java.util.zip.CRC32;

/** Bounded, private, canonical JSON. The checksum detects damage, not authorship. Never used by a server. */
public final class JournalFile {
    private static final int MAX = 64 * 1024;
    private static final Gson JSON = new Gson();
    private final Path path;
    private final UUID owner;
    private RealmJournal journal;
    private boolean readOnly;

    public JournalFile(Path root, UUID owner) {
        this.owner = owner;
        path = root.resolve("config/myriad-journeys").resolve(owner + ".json");
        journal = new RealmJournal(owner);
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return;
        try {
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException();
            byte[] bytes;
            try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                bytes = input.readNBytes(MAX + 1);
            }
            if (bytes.length > MAX) throw new IOException();
            String raw = new String(bytes, StandardCharsets.UTF_8);
            int end = raw.indexOf('\n');
            if (end <= 0 || end > 8) throw new IOException();
            String body = raw.substring(end + 1);
            if (!raw.equals(pack(body))) throw new IOException();
            var data = JSON.fromJson(body, RealmJournal.Save.class);
            if (!body.equals(JSON.toJson(data))) throw new IOException();
            journal = RealmJournal.restore(owner, data);
        } catch (IOException | RuntimeException ex) {
            readOnly = true;
        }
    }

    private static String pack(String body) {
        var check = new CRC32();
        check.update(body.getBytes(StandardCharsets.UTF_8));
        return Long.toHexString(check.getValue()) + "\n" + body;
    }

    public RealmJournal journal() { return journal; }
    public boolean readOnly() { return readOnly; }

    public boolean save() {
        if (readOnly) return false;
        try {
            var data = journal.snapshot();
            RealmJournal.restore(owner, data);
            byte[] raw = pack(JSON.toJson(data)).getBytes(StandardCharsets.UTF_8);
            if (raw.length > MAX) throw new IOException();
            Files.createDirectories(path.getParent());
            Path temp = Files.createTempFile(path.getParent(), "atlas-", ".tmp");
            try {
                Files.write(temp, raw);
                Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(temp); }
            return true;
        } catch (IOException | RuntimeException ex) {
            readOnly = true;
            return false;
        }
    }
}
