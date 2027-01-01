package com.myriad.game.realm;

import com.myriad.game.arena.MatchProgress;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;

import static java.nio.file.StandardCopyOption.*;
import static java.nio.file.StandardOpenOption.*;

/** Server-thread boundary checkpoint. Never replace a broken record with a fresh draw. */
final class RealmFile {
    private RealmFile() {}

    static <T> T read(Path file, Class<T> type) throws IOException {
        try {
            var result = MatchProgress.JSON.fromJson(Files.readString(file), type);
            if (result == null) throw new IOException("Empty realm checkpoint");
            return result;
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid realm checkpoint", invalid);
        }
    }

    static void write(Path target, Object value) throws IOException {
        Path dir = target.toAbsolutePath().getParent();
        Path temp = Files.createTempFile(dir, "realm-", ".tmp");
        try {
            try (var out = FileChannel.open(temp, WRITE)) {
                var data = ByteBuffer.wrap(MatchProgress.JSON.toJson(value)
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                while (data.hasRemaining()) out.write(data);
                out.force(true);
            }
            Files.move(temp, target, ATOMIC_MOVE, REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
