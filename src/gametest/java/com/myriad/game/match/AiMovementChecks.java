package com.myriad.game.match;

import com.mojang.authlib.GameProfile;
import com.myriad.game.Faction;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.ai.engine.AiNavigator;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiPerceptionBuilder;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.tactics.AiBrainFactory;
import com.myriad.game.ai.tactics.AiMacroPlanner;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.signal.TeamSignalKind;
import com.myriad.game.signal.TeamSignals.MapOrder;
import com.myriad.registry.ModItems;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Checks the handoff from tactical goals to actual server movement. */
public final class AiMovementChecks {
    private AiMovementChecks() {}

    /** Exercise perception, reaction delay and actual movement from the fixture's small camp. */
    static void leaveOpeningCamp(ArenaFixtureChecks.Suite suite, AiHeroPlayer support, ServerPlayer teammate, long now) {
        var seat = AiMatchRuntime.seat(support.getUUID());
        var brain = (AiTacticalBrain) AiBrainFactory.createWithBuild(seat, false);
        var macro = (AiMacroPlanner) brain.macroAdvisor();
        var start = new Vec3(336.5, 64, 36.5);
        var original = teammate.position();
        var home = support.position();
        float yaw = support.getYRot();
        AiArenaNavGrid.clear();
        support.motion().clearLifeState();
        place(support, start, 180);
        try {
            boolean sawArrival = false;
            for (int i = 1; i <= 48; i++) {
                suite.clock(now + i);
                if (i == 10) teammate.teleportTo(start.x + 2, start.y, start.z);
                brain.tick(support, seat, support.motion(), AiActionGateway.INSTANCE, now + i);
                support.tickAuthoritative(now + i);
                var obs = brain.reactionBuffer().latestAvailable();
                if (obs != null && obs.allies().stream().anyMatch(a -> a.id().equals(teammate.getUUID())
                        && a.pos().distanceToSqr(start) < 9)) sawArrival = true;
            }
            var lane = brain.reactionBuffer().latestAvailable().arena().laneWaypoints();
            double before = AiMacroPlanner.distanceToLane(lane, start);
            double after = AiMacroPlanner.distanceToLane(lane, support.position());
            com.myriad.Myriad.LOGGER.info("[support-return] sawAlly={} laneDistance={} -> {} plan={}",
                    sawArrival, before, after, macro.lastPlan());
            suite.check(sawArrival && macro.lastPlan().directive() == AiMacroPlanner.Directive.HOLD_MID_LANE
                            && AiMacroPlanner.distanceToLane(lane, macro.lastPlan().goal()) < 5 && before - after > 6,
                    "Qingluo walks back toward mid after a healthy teammate arrives at the camp");
        } finally {
            brain.onCleanup(support, seat);
            support.motion().clearLifeState();
            place(support, home, yaw);
            teammate.teleportTo(original.x, original.y, original.z);
            AiArenaNavGrid.clear();
        }
    }

    private enum Obstacle { NONE, AHEAD, FLANK, PROJECTILE, LOW_CEILING }

    /** Use registered seats for skill ownership, actual movement attributes and server physics. */
    static void retreat(ArenaFixtureChecks.Suite suite, AiHeroPlayer archer, AiHeroPlayer melee,
            ServerPlayer pursuer, long now) {
        AiArenaNavGrid.clear();
        for (var hero : List.of(archer, melee)) {
            var seat = AiMatchRuntime.seat(hero.getUUID());
            for (var tier : AiDifficulty.values()) {
                var variant = new MatchSeat(seat.matchId(), seat.seatIndex(), seat.type(), seat.playerId(),
                        seat.profileName(), seat.displayName(), seat.faction(), seat.lockedCharacterId(),
                        tier, seat.statAssist());
                for (var reason : List.of("fountain_recovery_latch", "ally_warning", "map_warning")) {
                    retreatStep(suite, hero, variant, now += 20, reason, Obstacle.NONE);
                }
            }
        }
        var seat = AiMatchRuntime.seat(archer.getUUID());
        for (var obstacle : Obstacle.values()) {
            retreatStep(suite, archer, seat, now += 20, "ally_warning", obstacle);
        }
        AiArenaNavGrid.clear();
        sustainedRetreat(suite, archer, seat, pursuer, now + 20);
    }

    private static AiObservation.EnemyHeroView enemy(int id, Vec3 pos, long tick) {
        return new AiObservation.EnemyHeroView(new UUID(4, id), "chixiao", AiHeroPool.Role.BRUISER,
                pos, Vec3.ZERO, -90, 100, 100, 0, false, false, null, tick);
    }

    private static void retreatStep(ArenaFixtureChecks.Suite suite, AiHeroPlayer hero, MatchSeat seat,
            long now, String reason, Obstacle obstacle) {
        var start = new Vec3(321.5, 64, 98.5);
        var level = hero.level();
        suite.clock(now - 1);
        hero.motion().clearLifeState();
        hero.tickAuthoritative(now - 1); // Release the previous jump before setting up this takeoff.
        suite.clock(now);
        place(hero, start, -90);
        hero.setHealth(hero.getMaxHealth() * (reason.equals("fountain_recovery_latch") ? .2f : 1));
        var brain = (AiTacticalBrain) AiBrainFactory.createWithBuild(seat, false);
        var arena = new AiObservation.ArenaContext(now, MatchTempo.CHERRY_V4,
                start.add(22, 0, 0), start.add(-40, 0, 0), start.add(18, 0, 0), start.add(-32, 0, 0),
                List.of(start.add(10, 0, 0), start, start.add(-12, 0, 0)), false, false, false, 1, 0);
        long seen = now - 15;
        var rear = enemy(1, start.add(-9, 0, 0), seen);
        var enemies = switch (obstacle) {
            case FLANK -> List.of(rear, enemy(3, start.add(0, 0, 8), seen));
            case AHEAD -> List.of(rear, enemy(3, start.add(8, 0, 0), seen));
            default -> List.of(rear);
        };
        var ping = new AiObservation.SignalView(31, new UUID(4, 2), TeamSignalKind.RETREAT, rear.pos(), 100, seen);
        var order = new MapOrder(1, now, ping.senderId(), ping.kind().ordinal(), rear.pos().x, rear.pos().z, now + 85);
        var shot = new AiObservation.HazardView(start.add(-6, 0, 0), new Vec3(1, 0, 0), 1, seen);
        var self = AiPerceptionBuilder.observe(level, hero, seat, now).self();
        var frame = new AiObservation(seen, self, List.of(), enemies, List.of(), List.of(), List.of(),
                obstacle == Obstacle.PROJECTILE ? List.of(shot) : List.of(),
                reason.equals("ally_warning") ? List.of(ping) : List.of(), arena,
                List.of(), AiObservation.OwnerHints.NONE, List.of(), List.of(),
                reason.equals("map_warning") ? List.of(order) : List.of());
        var beam = BlockPos.containing(start).offset(3, 3, 0);
        var prior = level.getBlockState(beam);
        if (obstacle == Obstacle.LOW_CEILING) level.setBlockAndUpdate(beam, Blocks.STONE.defaultBlockState());
        try {
            if (obstacle == Obstacle.NONE) {
                var travel = new AiNavigator().step(level, hero, frame, arena.ownFountain(), true, true, now).move();
                suite.check(travel.sprint() && !travel.jump(), "ordinary travel stays grounded beside a fight");
            }
            brain.reactionBuffer().ingest(frame, now);
            brain.tick(hero, seat, hero.motion(), AiActionGateway.INSTANCE, now);
            hero.tickAuthoritative(now);
            var plan = ((AiMacroPlanner) brain.macroAdvisor()).lastPlan();
            var keys = hero.getLastClientInput();
            boolean jump = obstacle == Obstacle.NONE;
            boolean moving = obstacle == Obstacle.PROJECTILE ? Math.abs(hero.getZ() - start.z) > .01
                    : keys.sprint() && hero.getX() > start.x;
            suite.check(reason.equals(plan.reason()) && brain.lastMicroDecision().stance() == AiMicroEngine.Stance.RETREAT
                            && moving && keys.jump() == jump && (hero.getY() > start.y) == jump,
                    self.characterId() + " " + seat.difficulty() + " " + reason + " " + obstacle
                            + " plan=" + plan.reason() + " keys=" + keys + " delta=" + hero.position().subtract(start));
        } finally {
            if (obstacle == Obstacle.LOW_CEILING) level.setBlockAndUpdate(beam, prior);
            brain.onCleanup(hero, seat);
        }
    }

    /** No injected frame here. Keep a hostile seat in vision and count actual consecutive takeoffs. */
    private static void sustainedRetreat(ArenaFixtureChecks.Suite suite, AiHeroPlayer hero, MatchSeat seat,
            ServerPlayer pursuer, long now) {
        var start = Vec3.atBottomCenterOf(LaneSystem.fountainPoint(seat.faction())).add(0, 0, 40);
        place(hero, start, 180);
        hero.setHealth(hero.getMaxHealth() * .2f);
        var brain = (AiTacticalBrain) AiBrainFactory.createWithBuild(seat, false);
        int jumps = 0;
        for (int i = 0; i < 40; i++) {
            suite.clock(++now);
            pursuer.teleportTo(hero.getX(), start.y, hero.getZ() + 8);
            boolean grounded = hero.onGround();
            brain.tick(hero, seat, hero.motion(), AiActionGateway.INSTANCE, now);
            hero.tickAuthoritative(now);
            var obs = brain.reactionBuffer().latestAvailable();
            var keys = hero.getLastClientInput();
            if (grounded && !hero.onGround() && hero.getY() > start.y && keys.jump() && keys.sprint()
                    && obs != null && brain.lastMicroDecision().stance() == AiMicroEngine.Stance.RETREAT
                    && obs.visibleEnemies().stream().anyMatch(e -> e.id().equals(pursuer.getUUID())
                            && e.pos().z > hero.getZ() && e.pos().distanceToSqr(hero.position()) < 14 * 14)) jumps++;
        }
        brain.onCleanup(hero, seat);
        suite.check(jumps >= 2 && hero.getZ() < start.z - 8, "continuous retreat jumps=" + jumps + " pos=" + hero.position());
    }

    public static void run(ArenaFixtureChecks.Suite suite, MinecraftServer server) {
        var level = server.overworld();
        BlockPos origin = new BlockPos(720, 64, 140);
        for (int x = -6; x <= 15; x++) {
            for (int z = -3; z <= 3; z++) {
                level.setBlockAndUpdate(origin.offset(x, -1, z), Blocks.STONE.defaultBlockState());
                for (int y = 0; y <= 4; y++) {
                    level.setBlockAndUpdate(origin.offset(x, y, z), Blocks.AIR.defaultBlockState());
                }
            }
        }
        Vec3 start = Vec3.atBottomCenterOf(origin);
        var hero = new AiHeroPlayer(server, level, new GameProfile(UUID.randomUUID(), "ai_motion"),
                UUID.randomUUID(), 0, "[AI] 移动验证");
        AiArenaNavGrid.clear();
        try {
            place(hero, start, 0);
            var motion = hero.motion();
            var forward = new MoveInput(1, 0, false, false, false);
            suite.check(motion.submitNavigation(forward, hero.getYRot(), 100)
                            && !motion.submitMove(MoveInput.NONE, 100),
                    "navigation and relative keys share one movement slot");
            motion.submitAim(-120, 0, 40, 100);
            hero.tickAuthoritative(100);
            Vec3 delta = hero.position().subtract(start);
            suite.check(hero.getYRot() == -40 && delta.z > 0.01 && Math.abs(delta.x) < 0.001,
                    "bounded camera turn preserves world-space route, displacement " + delta);

            place(hero, start, 0);
            motion.submitMove(forward, 101);
            motion.submitAim(-90, 0, 40, 101);
            hero.tickAuthoritative(101);
            suite.check(hero.getX() > start.x + 0.01 && hero.getZ() > start.z,
                    "explicit movement keys remain relative to the turning camera");

            place(hero, start, -90);
            var nav = new AiNavigator();
            var obs = observe(hero, false, false, List.of());
            Vec3 east = start.add(12, 0, 0);
            var transit = nav.step(level, hero, obs, east, true, true, 200).move();
            suite.check(transit.sprint() && transit.jump(), "clear transit permits a running jump");
            var reverse = nav.step(level, hero, obs, start.add(-4, 0, 0), true, false, 201).move();
            suite.check(reverse.forward() < -0.9 && !reverse.sprint(),
                    "a retreat reverses the old route even when replanning is deferred");
            nav.reset();
            nav.step(level, hero, obs, start.add(3, 0, 0), true, true, 210);
            var adjust = nav.step(level, hero, obs, start.add(3, 0, 1), true, true, 211).move();
            suite.check(adjust.strafe() < -0.25, "one-block lateral goal update reaches the movement keys");
            nav.step(level, hero, obs, start, true, true, 212);
            nav.step(level, hero, obs, east, true, true, 240);
            suite.check(nav.stuckStage() == 0, "standing at a completed goal does not count as a wall stall");

            var silence = observe(hero, true, false, List.of());
            var root = observe(hero, false, true, List.of());
            suite.check(nav.step(level, hero, silence, east, true, true, 241).move().forward() > 0.9
                            && nav.step(level, hero, root, east, true, true, 242).move().equals(MoveInput.NONE),
                    "silence allows movement, root suppresses it");

            nav.reset();
            var hazard = new AiObservation.HazardView(start.add(6, 0, 0), new Vec3(-1, 0, 0), 1, 260);
            var danger = observe(hero, false, false, List.of(hazard));
            var dodge = nav.step(level, hero, danger, east, true, true, 260).move();
            suite.check(dodge.sprint() && !dodge.jump(), "incoming attack preserves grounded strafing");
            nav.reset();
            level.setBlockAndUpdate(origin.offset(3, 3, 0), Blocks.OAK_LOG.defaultBlockState());
            var overhang = nav.step(level, hero, obs, east, true, true, 261).move();
            suite.check(overhang.sprint() && !overhang.jump(),
                    "travel jump checks overhead clearance between takeoff and landing");
            level.setBlockAndUpdate(origin.offset(3, 3, 0), Blocks.AIR.defaultBlockState());

            double walk = drawingTravel(hero, nav, start, Items.BOW, 300);
            suite.check(hero.isUsingItem() && !hero.isSprinting() && walk > 0.1 && walk < 0.8 && nav.stuckStage() == 0,
                    "vanilla bow allows slow travel without triggering a false escape, advance " + walk);
            hero.stopUsingItem();
            double guixia = drawingTravel(hero, nav, start, ModItems.GUIXIA_BOW.get(), 320);
            suite.check(hero.isUsingItem() && hero.isSprinting() && guixia > 3 * walk && nav.stuckStage() == 0,
                    "Guixia bow preserves its use-effects sprint and draw speed, advance " + guixia);
            hero.stopUsingItem();
            checkUnevenRoute(suite, hero);
            checkGuardedOpening(suite, hero);
            checkBridge(suite, hero);
        } finally {
            hero.discardEphemeralResources();
            hero.discard();
            AiArenaNavGrid.clear();
        }
    }

    /** A narrow stepped plinth has a short level bypass. Beyond it a second
     * walkable island is separated by a gap, including on a deferred planning tick. */
    private static void checkUnevenRoute(ArenaFixtureChecks.Suite suite, AiHeroPlayer hero) {
        var level = hero.level();
        BlockPos origin = new BlockPos(-96, 81, 160);
        for (int x = -3; x <= 22; x++) {
            if (x == 17 || x == 18) continue;
            int rise = Math.max(0, 4 - Math.abs(x - 7));
            for (int z = -5; z <= 5; z++) {
                int top = Math.abs(z) <= 1 ? rise : 0;
                for (int y = -1; y < top; y++) {
                    level.setBlockAndUpdate(origin.offset(x, y, z), Blocks.STONE.defaultBlockState());
                }
            }
        }
        Vec3 start = Vec3.atBottomCenterOf(origin);
        Vec3 goal = start.add(14, 0, 0);
        place(hero, start, -90);
        AiArenaNavGrid.clear();
        var obs = observe(hero, false, false, List.of());
        var grid = AiArenaNavGrid.ensureReady(level, obs, 400);
        var route = grid.planMacroPath(start, goal, obs, false);
        suite.check(!route.isEmpty() && route.getLast().distanceTo(goal) < 1
                        && route.stream().allMatch(p -> p.y <= start.y + 1),
                "a short flat bypass avoids four consecutive jumps on a plinth, route " + route);

        var nav = new AiNavigator();
        int travel = 0;
        while (travel < 100 && hero.position().distanceToSqr(goal) > 1.0) {
            long tick = 401L + travel++;
            var next = nav.step(level, hero, observe(hero, false, false, List.of()), goal, false, true, tick);
            hero.motion().submitNavigation(next.move(), hero.getYRot(), tick);
            hero.motion().submitAim(next.desiredYaw(), 0, 32, tick);
            hero.tickAuthoritative(tick);
        }
        suite.check(hero.position().distanceToSqr(goal) <= 1.0 && nav.stuckStage() < 2,
                "bounded turn and player physics reach the far side in " + travel + " ticks at " + hero.position());

        Vec3 edge = start.add(16, 0, 0);
        Vec3 island = start.add(20, 0, 0);
        var projected = grid.planFinePath(goal, island, obs, false, 450);
        suite.check(grid.isFineTileWalkable(island) && !grid.isPointFineConnected(edge, island)
                        && !projected.isEmpty() && projected.getLast().distanceTo(edge) < 0.1,
                "a reachable endpoint is not replaced by coordinates on an isolated island");
        place(hero, edge, -90);
        nav.reset();
        obs = observe(hero, false, false, List.of());
        suite.check(nav.step(level, hero, obs, island, false, false, 510).move().equals(MoveInput.NONE)
                        && nav.step(level, hero, obs, island, false, true, 511).move().equals(MoveInput.NONE),
                "an open gap stops both deferred travel and a projected in-place route");
    }

    /** A nearby goal across a wall. The short way around passes through hostile tower
     * fire. Following the safe route temporarily moves us more than ten blocks away. */
    private static void checkGuardedOpening(ArenaFixtureChecks.Suite suite, AiHeroPlayer hero) {
        var level = hero.level();
        var origin = new BlockPos(848, 81, 212);
        for (int x = -12; x < 20; x++) {
            for (int z = -10; z <= 38; z++) {
                level.setBlockAndUpdate(origin.offset(x, -1, z), Blocks.STONE.defaultBlockState());
                if (x == 0 && z >= -5 && z <= 33) {
                    level.setBlockAndUpdate(origin.offset(x, 0, z), Blocks.STONE.defaultBlockState());
                    level.setBlockAndUpdate(origin.offset(x, 1, z), Blocks.STONE.defaultBlockState());
                }
            }
        }
        Vec3 center = Vec3.atBottomCenterOf(origin);
        Vec3 start = center.add(1, 0, 0);
        Vec3 goal = center.add(-5, 0, 0);
        var tower = new AiObservation.ObjectiveView(UUID.randomUUID(), "TOWER", Faction.DESTRUCTION,
                1, center.add(0, 0, -21), 6000, 6000, null, 16);
        var arena = new AiObservation.ArenaContext(200, MatchTempo.CHERRY_V3,
                center.add(0, 0, 48), center.add(0, 0, -48), center.add(0, 0, 40), center.add(0, 0, -40),
                List.of(center.add(-12, 0, 0), center.add(19, 0, 0)), false, false, false, 3, 0);
        place(hero, start, 0);
        AiArenaNavGrid.clear();
        var obs = new AiObservation(600, observe(hero, false, false, List.of()).self(), List.of(), List.of(),
                List.of(tower), List.of(), List.of(), List.of(), List.of(), arena);
        var grid = AiArenaNavGrid.ensureReady(level, obs, 600);
        AiSkirmishChecks.recoverySteps(suite, center.add(9, 0, 8));
        var route = grid.planFinePath(start, goal, obs, true, 450);
        suite.check(route.isEmpty() || grid.hasSweptClearLine(start, route.getFirst(), obs, true, null, 600),
                "a truncated search must never expose an unverified step through the wall, route " + route);

        var nav = new AiNavigator();
        boolean enteredTower = false;
        int ticks = 0;
        while (ticks < 480 && hero.position().distanceToSqr(goal) > 1.44) {
            long now = 601L + ticks++;
            var live = obs.withSelf(observe(hero, false, false, List.of()).self());
            var next = nav.step(level, hero, live, goal, true, true, now);
            hero.motion().submitNavigation(next.move(), hero.getYRot(), now);
            hero.motion().submitAim(next.desiredYaw(), 0, 32, now);
            hero.tickAuthoritative(now);
            enteredTower |= hero.position().subtract(tower.pos()).horizontalDistanceSqr() <= 16 * 16;
        }
        suite.check(!enteredTower && hero.position().distanceToSqr(goal) <= 1.44,
                "safe detour survives the change in planning distance, ticks=" + ticks + " pos=" + hero.position());
    }

    private static void checkBridge(ArenaFixtureChecks.Suite suite, AiHeroPlayer hero) {
        var level = hero.level();
        var origin = new BlockPos(848, 81, 296);
        for (int x = -2; x <= 14; x++) {
            int halfWidth = x <= 1 || x >= 11 ? 2 : 0;
            for (int z = -halfWidth; z <= halfWidth; z++) {
                level.setBlockAndUpdate(origin.offset(x, -1, z), Blocks.STONE.defaultBlockState());
            }
        }
        var center = Vec3.atBottomCenterOf(origin.east(6));
        for (int direction : new int[]{1, -1}) {
            var start = center.add(-6 * direction, 0, 0);
            var goal = center.add(6 * direction, 0, 0);
            place(hero, start, -90 * direction);
            AiArenaNavGrid.clear();
            var base = observe(hero, false, false, List.of());
            long first = direction == 1 ? 1200 : 1400;
            AiArenaNavGrid.ensureReady(level, base, first);
            var wall = new AiObservation.BarrierView(7, false, center, new Vec3(1, 0, 0), 2, .65, 28);
            var blocked = new AiObservation(first, base.self(), List.of(), List.of(), List.of(), List.of(),
                    List.of(wall), List.of(), List.of(), base.arena());
            var nav = new AiNavigator();
            int ticks = 0;
            while (ticks < 140 && hero.position().distanceToSqr(goal) > 1) {
                long now = first + ticks++;
                boolean ice = ticks > 4 && ticks <= 32;
                var obs = (ice ? blocked : base).withSelf(observe(hero, false, false, List.of()).self());
                var step = nav.step(level, hero, obs, goal, false, ticks % 3 != 0, now);
                hero.motion().submitNavigation(step.move(), hero.getYRot(), now);
                hero.motion().submitAim(step.desiredYaw(), 0, 32, now);
                hero.tickAuthoritative(now);
                suite.check(hero.getY() >= start.y && (!ice || (hero.getX() - center.x) * direction < 0),
                        "a visible wall across the only bridge cannot be crossed or bypassed over the void");
            }
            suite.check(ticks > 32 && hero.position().distanceToSqr(goal) <= 1 && nav.stuckStage() < 2,
                    "resume across the one-block bridge after thaw, direction " + direction
                            + " ticks " + ticks + " position " + hero.position());
        }
    }

    private static double drawingTravel(AiHeroPlayer hero, AiNavigator nav, Vec3 start, Item bow, int tick) {
        place(hero, start, -90);
        nav.reset();
        hero.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(bow));
        hero.startUsingItem(InteractionHand.MAIN_HAND);
        for (int t = tick; t <= tick + 10; t++) {
            var obs = observe(hero, false, false, List.of());
            var step = nav.step(hero.level(), hero, obs, start.add(6, 0, 0), true, true, t);
            hero.motion().submitNavigation(step.move(), hero.getYRot(), t);
            hero.tickAuthoritative(t);
        }
        return hero.getX() - start.x;
    }

    private static void place(AiHeroPlayer hero, Vec3 pos, float yaw) {
        hero.setPos(pos.x, pos.y, pos.z);
        hero.setDeltaMovement(Vec3.ZERO);
        hero.setOnGround(true);
        hero.setYRot(yaw);
    }

    private static AiObservation observe(AiHeroPlayer hero, boolean silenced, boolean rooted,
            List<AiObservation.HazardView> hazards) {
        Vec3 pos = hero.position();
        var self = new AiObservation.SelfState(hero.getUUID(), Faction.GUARDIAN, "luoxia",
                AiHeroPool.Role.RANGED_DPS, pos, hero.getEyePosition(), Vec3.ZERO, hero.getYRot(), 0,
                100, 100, 0, 100, 100, 1, 0, 0, true, false, null,
                false, silenced, rooted, false, false, false, false, false, false, false, false,
                new int[5], new int[5]);
        var arena = new AiObservation.ArenaContext(200, MatchTempo.CHERRY_V4,
                pos.add(-22, 0, 0), pos.add(40, 0, 0), pos.add(-16, 0, 0), pos.add(32, 0, 0),
                List.of(pos, pos.add(12, 0, 0)), false, false, false, 3, 0);
        return new AiObservation(200, self, List.of(), List.of(), List.of(), List.of(), List.of(),
                hazards, List.of(), arena);
    }
}
