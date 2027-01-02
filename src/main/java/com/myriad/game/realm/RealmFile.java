package com.myriad.game.realm;

import com.google.gson.JsonParser;
import com.myriad.game.arena.MatchProgress;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import static java.nio.file.StandardCopyOption.*;
import static java.nio.file.StandardOpenOption.*;

/** Server-thread boundary checkpoint. Never replace a broken record with a fresh draw. */
final class RealmFile {
    private RealmFile() {}

    static <T> T read(Path file, Class<T> type) throws IOException {
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Missing realm checkpoint " + file.getFileName());
            var root = JsonParser.parseString(Files.readString(file));
            var result = MatchProgress.JSON.fromJson(root, type);
            // Gson defaults missing primitive record components to zero, which can reopen a draft.
            if (result == null || !root.equals(MatchProgress.JSON.toJsonTree(result)))
                throw new IOException("Incomplete realm checkpoint " + file.getFileName());
            return result;
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid realm checkpoint", invalid);
        }
    }

    static String fingerprint(Object value) {
        try {
            var bytes = MatchProgress.JSON.toJson(value).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static void write(Path target, Object value) throws IOException {
        if (Files.isSymbolicLink(target)) throw new IOException("Linked realm checkpoint");
        Path dir = target.toAbsolutePath().getParent();
        Path temp = Files.createTempFile(dir, "realm-", ".tmp");
        try {
            try (var out = FileChannel.open(temp, WRITE)) {
                var data = ByteBuffer.wrap(MatchProgress.JSON.toJson(value)
                        .getBytes(StandardCharsets.UTF_8));
                while (data.hasRemaining()) out.write(data);
                out.force(true);
            }
            Files.move(temp, target, ATOMIC_MOVE, REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
