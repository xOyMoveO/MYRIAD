package com.myriad.game.match;

import com.mojang.authlib.GameProfile;
import com.myriad.Myriad;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.realm.RealmTerrain;
import com.myriad.game.realm.worlds.RealmScene;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import com.myriad.game.realm.worlds.RealmTrial;
import com.myriad.game.realm.worlds.TrialGround;
import com.myriad.network.payload.RealmFramePayload;
import com.myriad.network.payload.RealmFramePayload.Press;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Imported-map experiments only. The caller verifies the exact map hash before entering. */
final class TrialGroundChecks {
    private TrialGroundChecks() {}

    @FunctionalInterface
    interface Probe { void run(Site site, List<Member> members) throws Exception; }
    record World(String key, Supplier<RealmScene> factory, Probe probe) {}
    private record Recovery(Path root, TrialGround ground) {}

    static void run(ArenaFixtureChecks.Suite s, boolean cherry, List<World> worlds) throws Exception {
        var level = s.server.overworld();
        var recovered = new ArrayList<Recovery>();
        s.check(s.players.isEmpty() && !worlds.isEmpty(), "fresh trial roster and scene list");
        try {
            CherryMinionRouteChecks.openMatch(s, false);
            for (int x = -9; x <= 8; x++) for (int z = -6; z <= 6; z++) level.getChunk(x, z);
            var gm = GameManager.get();
            var members = s.players.stream().map(p -> new Member(p,
                    gm.queueFaction(p.getUUID()) == Faction.GUARDIAN, true, false))
                    .sorted(Comparator.comparing(m -> !m.guardian())).toList();
            s.check(members.size() == 2 && members.getFirst().guardian() && !members.getLast().guardian(), "opposed seats");
            var baseline = new World("access", Inputs::new, (site, pair) -> {});
            exercise(s, members, cherry, baseline, false, recovered);
            for (var world : worlds) {
                exercise(s, members, cherry, world, false, recovered);
                if (!Set.of("inversion", "colossus", "convergence").contains(world.key()))
                    exercise(s, members, cherry, world, true, recovered);
            }
            // Independent journals, one save barrier. No file can be retired before the last unload check.
            s.check(s.server.saveEverything(true, true, true), "trial terrain save");
            for (var entry : recovered) {
                entry.ground.releaseAfterSave();
                Files.delete(entry.root);
            }
            Myriad.LOGGER.info("[realmfall-trial] map={} verified={} save and release complete",
                    cherry ? "cherry" : "cloudforge", recovered.size() - 1);
        } finally {
            AiArenaNavGrid.clear();
            if (!s.players.isEmpty()) {
                GameManager.get().resetToLobby(s.server, false);
                s.removePlayers();
            }
        }
    }

    private static void exercise(ArenaFixtureChecks.Suite s, List<Member> pair, boolean cherry, World world,
                                 boolean strong, List<Recovery> recovered) throws Exception {
        long begin = System.nanoTime();
        var level = s.server.overworld();
        var site = TrialGround.site(level, UUID.randomUUID(), cherry, strong, 562L);
        var scene = world.factory.get();
        var label = (cherry ? "cherry/" : "cloudforge/") + world.key + (strong ? "/strong" : "/normal");
        var root = Files.createDirectory(s.world.resolve("realm-trial-" + recovered.size()));
        var ground = new TrialGround(root, site, scene);
        var gm = GameManager.get();
        var start = gm.getMatchElapsedTicks(level.getGameTime());
        var trial = new RealmTrial(world.key, scene, site, start, gm.trialSeats());
        for (var c : ground.cells()) level.getChunkAt(c.pos());
        s.check(ground.cells().stream().allMatch(c -> level.getBlockState(c.pos()).is(Blocks.AIR)), label + " baseline");
        if (scene instanceof Inputs) rejectObstacles(s, site, root, ground, pair);
        s.check(ground.install(), label + " install");
        try {
            corridor(s, site, ground);
            if (scene instanceof Inputs input) {
                var other = TrialGround.site(level, UUID.randomUUID(), cherry, strong, site.seed());
                s.check(!new TrialGround(root, other, new Inputs()).restore(), "deny foreign cleanup");
                routes(s, site, ground);
                SkySightChecks.survey(s, ground.cells(), label);
                controls(s, site, trial, input, start, pair);
            } else {
                if (!strong) RealmHeroChecks.run(s, world.key, cherry, site.seed());
                // Exercise the same GameManager attachment as a client trial. The independent
                // world probe then owns a fresh scene on the same installed layout.
                gm.attachRealmTrial(trial);
                try {
                    position(pair, site);
                    trial.tick(level, start);
                    trial.tick(level, start);
                    s.check(trial.tick() == 0, label + " relative origin");
                } finally {
                    gm.attachRealmTrial(null);
                    park(pair);
                }
                world.probe.run(site, pair);
                corridor(s, site, ground);
            }
        } finally {
            if (GameManager.realmTrial() == trial) gm.attachRealmTrial(null);
            trial.close();
            park(pair);
            s.check(ground.restore(), label + " restore");
            s.check(ground.cells().stream().allMatch(c -> level.getBlockState(c.pos()).is(Blocks.AIR)),
                    label + " cell residue");
            recovered.add(new Recovery(root, ground));
        }
        Myriad.LOGGER.info("[realmfall-trial] {} cells={} restored elapsed_ms={}", label,
                ground.cells().size(), (System.nanoTime() - begin) / 1_000_000);
    }

    private static void position(List<Member> pair, Site site) {
        for (var m : pair) {
            m.player().setPos(site.center().add(m.guardian() ? -2 : 2, 0, 0));
            m.player().setOnGround(true);
        }
    }

    private static void park(List<Member> pair) {
        for (var m : pair) {
            var player = m.player();
            player.setPos(0, 180, 0);
            player.setOnGround(false);
            player.setNoGravity(true);
            player.setDeltaMovement(Vec3.ZERO);
            player.hurtTime = 0;
            player.damageCooldownTime = 0;
            player.setHealth(player.getMaxHealth());
        }
    }

    private static void rejectObstacles(ArenaFixtureChecks.Suite s, Site site, Path root,
                                        TrialGround ground, List<Member> pair) throws Exception {
        var level = site.level();
        var p = BlockPos.containing(site.center());
        var bad = new Inputs() {
            @Override public List<RealmTerrain.Cell> layout(Site ignored) {
                return List.of(new RealmTerrain.Cell(p.getX(), p.getY(), p.getZ(), RealmTerrain.Tile.LIGHT));
            }
        };
        boolean rejected = false;
        try { new TrialGround(root, site, bad); }
        catch (IllegalArgumentException unsafe) { rejected = true; }
        s.check(rejected, "forbid scene in the escape corridor");
        s.check(level.getBlockState(p).is(Blocks.AIR), "clear trial obstacle slot");
        level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState());
        try {
            s.check(!ground.install() && level.getBlockState(p).is(Blocks.STONE)
                    && level.isEmptyBlock(p.below()), "obstacle preserved before first write");
        } finally {
            level.setBlockAndUpdate(p, Blocks.AIR.defaultBlockState());
        }
        position(pair, site);
        try {
            s.check(!ground.install() && level.isEmptyBlock(p.below()), "occupied trial denied");
        } finally {
            park(pair);
        }
    }

    private static void corridor(ArenaFixtureChecks.Suite s, Site site, TrialGround ground) {
        for (boolean west : List.of(true, false)) for (boolean north : List.of(true, false))
            s.check(ground.passable(west, north), "stair clearance west=" + west + " north=" + north);
        var level = site.level();
        var center = BlockPos.containing(site.center());
        for (var p : BlockPos.betweenClosed(center.offset(-10, -1, -10), center.offset(10, -1, 10))) {
            if (!level.getBlockState(p).isCollisionShapeFullBlock(level, p))
                throw new AssertionError("Trial court hole " + p);
        }
        for (int w = -1; w <= 1; w++) for (int x = -11; x < 11; x++) {
            var a = site.center().add(x, 0, w);
            var b = a.add(1, 0, 0);
            if (!AiArenaNavGrid.isPhysicsSweepClear(level, a, b) || !AiArenaNavGrid.isPhysicsSweepClear(level, b, a)
                    || level.isEmptyBlock(BlockPos.containing(a).below()) || level.isEmptyBlock(BlockPos.containing(b).below()))
                throw new AssertionError("Blocked escape " + a + " to " + b);
        }
        // The new court's closest edge is beyond the 32-block tower sight sample. Existing
        // stair risks are measured separately by the full two-way ray survey.
        for (var faction : Faction.values()) {
            var tower = Vec3.atBottomCenterOf(LaneSystem.towerPoint(faction, LaneSystem.Lane.MID, 1));
            var delta = tower.subtract(site.center());
            double gap = Math.hypot(Math.max(0, Math.abs(delta.x) - 10), Math.max(0, Math.abs(delta.z) - 10));
            s.check(gap > 32, "court outside short tower sight band " + faction + " gap=" + gap);
        }
    }

    private static void routes(ArenaFixtureChecks.Suite s, Site site, TrialGround ground) {
        var level = site.level();
        var obstacle = BlockPos.containing(site.center()).west(6);
        s.check(level.getBlockState(obstacle).is(Blocks.AIR), "west bridge air");
        level.setBlockAndUpdate(obstacle, Blocks.STONE.defaultBlockState());
        try {
            s.check(!ground.passable(true, true) && ground.passable(false, true)
                    && !AiArenaNavGrid.isPhysicsSweepClear(level, site.center().add(-7, 0, 0), site.center().add(-6, 0, 0)),
                    "blocked west, east escape intact");
        } finally {
            level.setBlockAndUpdate(obstacle, Blocks.AIR.defaultBlockState());
        }
        AiArenaNavGrid.clear();
        for (int i = 0; i < 500 && AiArenaNavGrid.active() == null; i++)
            AiArenaNavGrid.prewarm(level, level.getGameTime() + i);
        var grid = AiArenaNavGrid.active();
        s.check(grid != null, "publish trial ground graph");
        for (var team : Faction.values()) {
            var start = Vec3.atBottomCenterOf(LaneSystem.fountainPoint(team));
            for (var p : LaneSystem.orderedPath(LaneSystem.Lane.MID, team))
                s.check(grid.isPointFineConnected(start, Vec3.atBottomCenterOf(p)), "mid " + p);
            for (var camp : MonsterManager.spawnPointInfos())
                s.check(grid.isPointFineConnected(start, Vec3.atBottomCenterOf(camp.pos())), "camp " + camp.id());
            for (boolean west : List.of(true, false)) for (boolean north : List.of(true, false)) {
                if (site.cherry() && !north) continue;
                var foot = TrialGround.route(site.cherry(), west, north).getFirst();
                s.check(grid.isPointFineConnected(start, foot), "stair approach " + team + " to " + foot);
            }
        }
        for (boolean north : List.of(true, false)) {
            if (site.cherry() && !north) continue;
            int west = walk(s, site, true, north);
            int east = walk(s, site, false, north);
            s.check(Math.abs(west - east) <= 20, "mirrored round trips " + west + "/" + east);
        }
    }

    private static int walk(ArenaFixtureChecks.Suite s, Site site, boolean west, boolean north) {
        var path = TrialGround.route(site.cherry(), west, north);
        var profile = new GameProfile(UUID.randomUUID(), "ai_trial");
        var actor = new AiHeroPlayer(s.server, site.level(), profile, site.session(), 0, "[AI] 诸界");
        try {
            actor.setPos(path.getFirst());
            actor.setOnGround(true);
            actor.setYRot(west ? 90 : -90);
            int t = 0;
            for (int i = 1; i < path.size(); i++) t = SkyCityChecks.walk(actor, path.get(i), t);
            int arrival = t;
            for (int i = path.size() - 2; i >= 0; i--) t = SkyCityChecks.walk(actor, path.get(i), t);
            Myriad.LOGGER.info("[realmfall-trial] foot={} arrival={} return={} ticks", path.getFirst(), arrival, t - arrival);
            return t;
        } finally {
            actor.discardEphemeralResources();
            actor.discard();
        }
    }

    private static class Inputs implements RealmScene {
        Frame frame;
        int count;
        int stops;

        @Override public void tick(Frame next) {
            frame = next;
            count += next.presses().size();
        }

        @Override public Hint hint(Member m) {
            var center = frame.site().center();
            if (m.feet().distanceToSqr(center) > 16) return null;
            return new Hint(m.feet().x < center.x ? "test.west" : "test.east", center, 40, true);
        }

        @Override public void close(Site site) { stops++; }
    }

    private static Press press(RealmFramePayload frame) {
        return new Press(frame.scope().session(), frame.scope().view(), frame.sequence(), frame.tick());
    }

    private static void controls(ArenaFixtureChecks.Suite s, Site site, RealmTrial trial, Inputs input,
                                 long start, List<Member> pair) {
        var gm = GameManager.get();
        var packets = new HashMap<UUID, RealmFramePayload>();
        var saved = s.onSend;
        s.onSend = (p, packet) -> {
            if (packet instanceof ClientboundCustomPayloadPacket msg && msg.payload() instanceof RealmFramePayload frame) {
                if (!frame.scope().viewer().equals(p.getUUID())) throw new AssertionError("Foreign trial recipient");
                packets.put(p.getUUID(), frame);
            }
            saved.accept(p, packet);
        };
        var a = pair.getFirst().player();
        var b = pair.getLast().player();
        var level = site.level();
        position(pair, site);
        gm.attachRealmTrial(trial);
        try {
            trial.tick(level, start);
            var first = packets.get(a.getUUID());
            var other = packets.get(b.getUUID());
            s.check(first != null && other != null && first.hint().actionable() && other.hint().actionable()
                    && !first.hint().key().equals(other.hint().key()), "private interaction prompts");
            s.receive(b, press(first));
            RealmTrial.request(a, UUID.randomUUID(), 0);
            trial.tick(level, start + 1);
            s.check(input.count == 0, "session and recipient checks");
            s.receive(a, press(first));
            s.receive(a, press(first));
            s.receive(b, press(other));
            trial.tick(level, start + 2);
            trial.tick(level, start + 2);
            s.check(input.count == 2 && input.frame.presses().size() == 2, "same-tick ownership and deduplication");
            s.check(input.frame.matches(pair.getFirst(),first.hint().key())
                    && !input.frame.matches(pair.getFirst(),other.hint().key())
                    && input.frame.matches(pair.getLast(),other.hint().key()), "preserve the offered verb per recipient");
            s.check(!trial.hint(a.getUUID()).actionable() && !packets.get(a.getUUID()).hint().actionable(),
                    "prompt disabled until the input interval expires");
            for (int i = 3; i <= 4; i++) trial.tick(level, start + i);
            s.receive(a, press(packets.get(a.getUUID())));
            trial.tick(level, start + 5);
            s.check(trial.hint(a.getUUID()).actionable() && packets.get(a.getUUID()).hint().actionable(),
                    "press offered again at the exact deadline");
            RealmTrial.request(a, site.session(), 3);
            RealmTrial.request(a, site.session(), 0);
            for (int i = 6; i <= 8; i++) trial.tick(level, start + i);
            s.check(input.count == 2, "throttle, unsent and replayed ticks");
            s.receive(a, press(packets.get(a.getUUID())));
            a.setPos(site.center());
            for (int i = 9; i <= 12; i++) trial.tick(level, start + i);
            s.check(input.count == 2 && trial.hint(a.getUUID()).key().equals("test.east"), "changed action rejected");
            s.receive(a, press(packets.get(a.getUUID())));
            trial.interrupt(a);
            trial.tick(level, start + 13);
            s.check(input.count == 2 && !trial.hint(a.getUUID()).actionable(), "interrupted press revoked");
            for (int i = 14; i <= 16; i++) trial.tick(level, start + i);
            s.receive(a, press(packets.get(a.getUUID())));
            trial.tick(level, start + 18);
            s.check(input.count == 2, "no queued press across a skipped tick");
            a.setPos(site.center().add(0, -22, 0));
            trial.tick(level, start + 19);
            s.check(trial.hint(a.getUUID()) == null && packets.get(a.getUUID()).kind() == RealmFramePayload.Kind.HIDE,
                    "hide expired interaction");
        } finally {
            gm.attachRealmTrial(null);
            s.onSend = saved;
            park(pair);
        }
        trial.close();
        trial.tick(level, start + 20);
        s.check(input.stops == 1 && trial.hint(b.getUUID()) == null && input.frame.tick() == 19
                && packets.get(b.getUUID()).kind() == RealmFramePayload.Kind.CLEAR, "trial closed once");
    }
}
