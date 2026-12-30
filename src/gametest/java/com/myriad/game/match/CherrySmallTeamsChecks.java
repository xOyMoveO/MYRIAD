package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.combat.DamageCalc;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.arena.MatchBalance;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.network.payload.UseSupplyPayload;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Queued ServerPlayer fixtures only. Import mode never installs or repairs the arena under test. */
public final class CherrySmallTeamsChecks {
    private static final List<String> ROLES = List.of("shuo", "tianxing", "qingluo", "chixiao");
    private static final List<String> BRUSHES = List.of("west_fork", "east_fork", "west_foundry",
            "east_foundry", "west_grove", "east_grove", "west_gate", "east_gate");

    public static void run(GameTestHelper helper) {
        var suite = new ArenaFixtureChecks.Suite(helper.getLevel().getServer());
        String run = System.getProperty("myriad.aiMapRun");
        try {
            if (run == null) suite.install();
            suite.command("myriad mod on");
            suite.check(suite.command("myriad arena 3v3") == 1, "selected single lane");
            if (run != null) suite.check(AiMapFixture.verify(suite, run, System.getProperty("myriad.aiScenario"))
                    == MatchTempo.CHERRY_V3, "imported frontline uses V3");
            for (int i = 0; i < 4; i++) suite.player(i);
            for (int size : List.of(2, 4)) {
                var roster = suite.players.subList(0, size);
                play(suite, roster, run != null);
                GameManager.get().resetToLobby(suite.server, true);
            }
            helper.succeed();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            if (GameManager.get().getPhase() != GameManager.Phase.WAITING)
                GameManager.get().resetToLobby(suite.server, false);
            suite.removePlayers();
        }
    }

    private static void play(ArenaFixtureChecks.Suite suite, List<ServerPlayer> roster, boolean imported) throws Exception {
        var match = GameManager.get();
        var scout = roster.getFirst();
        for (var p : roster) suite.lobby(p, "join", "");
        suite.lobby(scout, "propose", "");
        suite.check(QueueLobby.snapshot(scout).voteSeconds() == 15, "real small-team proposal");
        suite.clock(scout.level().getGameTime() + 300);
        QueueLobby.tick(suite.server);
        var order = match.queuePickOrder();
        suite.check(order.size() == roster.size() && roster.stream().allMatch(p -> order.contains(p.getUUID())),
                "only proposed seats draft");
        for (int i = 0; i < order.size(); i++)
            suite.lobby(suite.server.getPlayerList().getPlayer(order.get(i)), "lock", ROLES.get(i));
        long start = match.queuePreparationDeadline();
        suite.clock(start);
        suite.tick();
        suite.check(match.getPhase() == GameManager.Phase.PLAYING && match.isQueuedMatch()
                && !match.isAiMatch() && match.participantCount() == roster.size()
                && (!imported || GameManager.combatTempo() == MatchTempo.CHERRY_V3), "human-seat match without fill");
        for (var side : Faction.values()) {
            suite.check(roster.stream().filter(p -> match.factionOf(p) == side).count() == roster.size() / 2
                    && suite.units("TOWER", side).size() == 2 && suite.units("CRYSTAL", side).size() == 1,
                    "equal teams and complete defenses for " + side);
        }
        suite.check(roster.stream().allMatch(p -> VisionSystem.tactical(p) && match.hasCurrentQueueSeat(p)
                && PlayerDataProvider.get(p).getGold() == PlayerData.OPENING_PURSE_GOLD), "opening purse per seat");
        suite.check(TacticalSupplySystem.buy(scout, "true_sight_charm"), "buy detection in own fountain");
        suite.clock(start + GameManager.PASSIVE_GOLD_INTERVAL_TICKS);
        suite.tick();
        for (var p : roster) suite.check(PlayerDataProvider.get(p).getGold() == PlayerData.OPENING_PURSE_GOLD
                + MatchBalance.passiveGoldReward(p) - (p == scout ? 300 : 0), "one wage and one purchase");
        var patches = VisionSystem.brushInfos();
        suite.check(imported ? patches.size() == BRUSHES.size() && patches.stream().map(VisionSystem.BrushInfo::id).toList()
                .containsAll(BRUSHES) : patches.size() == 1, "expected brush set");
        var target = suite.opponent(scout);
        for (var patch : patches) checkExits(suite, target, scout, patch, imported);
        var observer = roster.stream().filter(p -> p != scout && match.factionOf(p) == match.factionOf(scout))
                .findFirst().orElse(scout);
        if (observer != scout) observer.setPos(scout.position());
        target.setInvisible(true);
        suite.check(!VisionSystem.canLock(observer, target) && TacticalSupplySystem.consumeBeltSlot(
                scout, UseSupplyPayload.ITEM_TRUE_SIGHT_CHARM) && VisionSystem.canLock(observer, target)
                && target.isInvisible(), "paid detection lets the local seat or teammate lock without dispelling");
        target.setInvisible(false);
        float before = target.getHealth();
        target.damageCooldownTime = 0;
        DamageCalc.dealBasicDamage(observer, target, 20, DamageCalc.Kind.TRUE);
        suite.check(target.getHealth() < before && VisionSystem.revealed(target), "real damage exposes the victim");
        Myriad.LOGGER.info("[cherry-small] side={} imported={} tempo={} AI=0 patches={} loss={} scoutGold={}",
                roster.size() / 2, imported, GameManager.combatTempo(), patches.size(), before - target.getHealth(),
                PlayerDataProvider.get(scout).getGold());
    }

    private static void checkExits(ArenaFixtureChecks.Suite suite, ServerPlayer target, ServerPlayer scout,
                                   VisionSystem.BrushInfo patch, boolean imported) {
        var level = scout.level();
        int dx = (patch.max().getX() - patch.min().getX()) / 2;
        int dz = (patch.max().getZ() - patch.min().getZ()) / 2;
        var middle = patch.min().offset(dx, 0, dz);
        var center = Vec3.atBottomCenterOf(middle);
        CombatChunks.prepare(level, middle);
        if (imported) {
            suite.check(patch.max().equals(patch.min().offset(4, 2, 2)) && patch.min().getY() == 81,
                    patch.id() + " 5 by 3 ground with three vertical blocks");
            for (var pos : BlockPos.betweenClosed(patch.min(), patch.min().offset(4, 0, 2))) {
                var plant = level.getBlockState(pos);
                suite.check((plant.is(Blocks.FERN) || plant.is(Blocks.SHORT_GRASS))
                        && AbilityTargeting.canStand(target, Vec3.atBottomCenterOf(pos)), patch.id() + " planted and passable");
            }
        }
        var exits = new ArrayList<Vec3>();
        for (var dir : Direction.Plane.HORIZONTAL) {
            var end = middle.relative(dir, (dir.getStepX() == 0 ? dz : dx) + 1);
            CombatChunks.prepare(level, end);
            var point = Vec3.atBottomCenterOf(end);
            if (VisionSystem.brushAt(point) == null && AbilityTargeting.canStand(target, point)
                    && VisionSystem.clearSight(level, center.add(0, 1, 0), point.add(0, 1, 0))) exits.add(point);
        }
        suite.check(exits.size() >= 2, patch.id() + " at least two clear exits");
        scout.setPos(exits.getFirst());
        target.setPos(center);
        suite.check(!VisionSystem.canSee(scout, target) && VisionSystem.canSee(target, scout), patch.id() + " concealment");
        Vec3 out = exits.getLast();
        target.move(MoverType.SELF, out.subtract(center));
        suite.check(target.position().distanceToSqr(out) < .01 && VisionSystem.canLock(scout, target),
                patch.id() + " walk out and become visible");
        target.move(MoverType.SELF, center.subtract(out));
        suite.check(target.position().distanceToSqr(center) < .01 && !VisionSystem.canLock(scout, target),
                patch.id() + " return to cover");
    }
}
