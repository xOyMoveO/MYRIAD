package com.myriad.network;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.protocol.status.ServerStatus;

/** Standalone against the project's compile classpath. No game, world, server list or sockets. */
public final class ServerPresenceChecks {
    private static final Codec<ServerStatus> CODEC = ServerStatus.CODEC.mapResult(new ServerPresence.Extension());
    private static int checks;

    private static void check(boolean ok, String message) {
        checks++;
        if (!ok) throw new AssertionError(message);
    }

    private static ServerStatus status(ServerStatus.Players players, String version) {
        return new ServerStatus(CommonComponents.EMPTY, Optional.of(players),
                Optional.of(new ServerStatus.Version(version, 10)), Optional.empty(), true);
    }

    private static JsonObject encode(ServerStatus status) {
        return CODEC.encodeStart(JsonOps.INSTANCE, status).getOrThrow().getAsJsonObject();
    }

    private static ServerStatus decode(JsonObject json) {
        var incoming = JsonParser.parseString(json.toString());
        var result = CODEC.parse(JsonOps.INSTANCE, incoming).getOrThrow();
        check(ServerStatus.CODEC.parse(JsonOps.INSTANCE, incoming).getOrThrow().equals(result),
                "vanilla data changed");
        return result;
    }

    public static void main(String[] args) {
        var players = new ServerStatus.Players(20, 5, List.of());
        var status = status(players, "MYRIAD");
        var vanilla = ServerStatus.CODEC.encodeStart(JsonOps.INSTANCE, status).getOrThrow();
        check(encode(status).equals(vanilla), "unmodified vanilla response");
        check(ServerPresence.get(decode(encode(status)).players().orElseThrow()) == null, "brand spoof");
        for (var mode : List.of("3v3", "5v5", "unavailable")) {
            var snapshot = new ServerPresence(mode, 3, 1);
            snapshot.attach(players);
            var wire = encode(status);
            var received = decode(wire).players().orElseThrow();
            check(snapshot.equals(ServerPresence.get(received)), "round trip " + mode);
            check(ServerPresence.get(new ServerStatus.Players(20, 5, List.of())) == null,
                    "equal vanilla counts leaked a badge to another server");
            ServerPresence.forget(received);
            check(ServerPresence.get(received) == null, "edited server retained presence");
            check(snapshot.equals(ServerPresence.get(players)), "another response was invalidated");
            wire.remove("players");
            check(ServerPresence.get(decode(wire).players().orElse(null)) == null, "missing player section");
        }
        var zero = new ServerPresence("3v3", 0, 0);
        zero.attach(players);
        check(zero.equals(ServerPresence.get(decode(encode(status)).players().orElseThrow())), "zero values");
        for (var change : List.of("protocol:0", "lobby:-1", "lobby:6", "lobby:1.2", "lobby:4294967296",
                "lobby:\"1\"", "matches:true", "matches:2", "mode:[]", "mode:\"unknown\"", "matches:null")) {
            var data = encode(status);
            var parts = change.split(":", 2);
            data.getAsJsonObject("myriad:presence").add(parts[0], JsonParser.parseString(parts[1]));
            check(ServerPresence.get(decode(data).players().orElseThrow()) == null, "accepted " + change);
        }
        var oversized = status(players, "v".repeat(32640));
        var plain = ServerStatus.CODEC.encodeStart(JsonOps.INSTANCE, oversized).getOrThrow();
        check(plain.toString().length() <= 32767 && encode(oversized).equals(plain), "overflow fallback");
        System.out.println("ServerPresenceChecks passed " + checks + " checks");
    }
}
