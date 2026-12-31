package com.myriad.game.match;

import com.google.gson.JsonParser;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.huzuo.ActorEntity;
import com.myriad.character.skills.huzuo.TwinControls;
import com.myriad.character.skills.huzuo.TwinState;
import com.myriad.character.skills.qinuo.QinuoControls;
import com.myriad.character.skills.qinuo.QinuoState;
import com.myriad.combat.BasicAttackAssist;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiPerceptionBuilder;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.tactics.AiHeroCombatRouter;
import com.myriad.game.ai.tactics.AiMacroPlanner;
import com.myriad.game.ai.tactics.AiTeamCoordinator;
import com.myriad.game.ai.tactics.AiProgressionManager;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Exercise the production observation boundary with actual combatants and physical cover. */
public final class AiPerceptionChecks {
    private AiPerceptionChecks() {}

    public static void run(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var suite = new ArenaFixtureChecks.Suite(server);
        var crab = new BlockPos(336, 64, 112);
        try {
            suite.install();
            suite.command("myriad mod on");
            suite.command("myriad arena 3v3");
            suite.check(MonsterManager.setSpawnPoint("3_boss", crab, MonsterType.CHERRY_RIFT_CRAB, false),
                    "synthetic crab site");
            var gm = GameManager.get();
            suite.check(gm.startSeatedMatch(server, List.of(), List.of(
                    MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.EASY, AiStatAssist.NONE, "chixiao"),
                    MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.NORMAL, AiStatAssist.NONE, "fenjue"),
                    MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.HARD, AiStatAssist.NONE, "lingyuan"),
                    MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE, "luoxia"),
                    MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE, "huzuo"),
                    MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE, "qinuo"))),
                    "three difficulties share one team view");
            long now = server.overworld().getGameTime();
            for (int i = 0; i < 750 && gm.getPhase() != GameManager.Phase.PLAYING; i++) {
                suite.clock(++now);
                gm.tick(server, now);
                AiMatchRuntime.tickServer(server, now);
            }
            suite.check(gm.getPhase() == GameManager.Phase.PLAYING, "six-seat live arena");
            var viewers = AiMatchRuntime.aiPlayers().stream().filter(ai -> gm.factionOf(ai) == Faction.GUARDIAN).toList();
            var target = AiMatchRuntime.aiPlayers().stream()
                    .filter(ai -> "luoxia".equals(AiMatchRuntime.seat(ai.getUUID()).lockedCharacterId())).findFirst().orElseThrow();
            suite.check(viewers.size() == 3 && !viewers.contains(target), "observer and opposing seats");
            // The fixture installs the floor only. Establish an open sightline before testing cover.
            var arena = target.level();
            for (BlockPos p : BlockPos.betweenClosed(324, 64, 90, 350, 66, 95)) {
                arena.setBlockAndUpdate(p, Blocks.AIR.defaultBlockState());
            }
            for (var ai : AiMatchRuntime.aiPlayers()) ai.setPos(403.5, 64, 92.5);
            for (var viewer : viewers) viewer.setPos(324.5, 64, 92.5);
            checkHidden(suite, viewers, "outside vision");
            target.setPos(336.5, 64, 92.5);
            checkVisibleCues(suite, viewers, target);
            checkPhysicalCover(suite, viewers, target);
            checkDeviceResponse(suite, viewers, target);
            checkCampKnowledge(suite, viewers, target, crab);
            for (var viewer : viewers) {
                if (AiMatchRuntime.seat(viewer.getUUID()).difficulty() == AiDifficulty.EASY) continue;
                for (var ai : AiMatchRuntime.aiPlayers()) {
                    ai.setPos(viewers.contains(ai) ? 270.5 : 403.5, 64, 92.5);
                }
                checkActors(suite, viewer);
                checkEmplacement(suite, viewer);
            }
            checkAutonomousWarding(suite, viewers, target);
            helper.succeed();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            AiMatchRuntime.cleanup(server);
            if (GameManager.get() != null) GameManager.get().resetToLobby(server, false);
            QueueLobby.reset(server);
            suite.removePlayers();
        }
    }

    private static AiObservation observe(AiHeroPlayer viewer) {
        return AiPerceptionBuilder.observe(viewer.level(), viewer, AiMatchRuntime.seat(viewer.getUUID()),
                viewer.level().getGameTime());
    }

    private static AiHeroPlayer owner(String id) {
        var owner = AiMatchRuntime.aiPlayers().stream()
                .filter(ai -> id.equals(AiMatchRuntime.seat(ai.getUUID()).lockedCharacterId())).findFirst().orElseThrow();
        AbilityRuntime.clear(owner);
        var data = PlayerDataProvider.get(owner);
        data.setSkillLevel(FirstGroupSkills.node(id, 3).getId(), 1);
        data.clearSkillCooldowns();
        data.setMana(200);
        return owner;
    }

    private static void face(AiHeroPlayer viewer, Vec3 aim) {
        var delta = aim.subtract(viewer.getEyePosition());
        viewer.setYRot((float) Math.toDegrees(Math.atan2(-delta.x, delta.z)));
        viewer.setXRot((float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())));
    }

    /** Hold the scene still for one reaction interval. Only recovery and turn completion
     * are scripted. Both old and expanded policies have to choose and submit the attack. */
    private static AiReactionBuffer shoot(ArenaFixtureChecks.Suite suite, AiHeroPlayer viewer, Vec3 expected) {
        var seat = AiMatchRuntime.seat(viewer.getUUID());
        var type = CharacterType.byId(seat.lockedCharacterId());
        var router = new AiHeroCombatRouter(type, new AiProgressionManager(type, false), null, null);
        var memory = new AiReactionBuffer(seat.difficulty(), 379);
        var obs = observe(viewer);
        long now = obs.tick();
        memory.ingest(obs, now);
        memory.flushAvailable(now + memory.profile().minDelayTicks() - 1);
        suite.check(memory.latestAvailable() == null, seat.difficulty() + " no early target");
        now += memory.profile().maxDelayTicks();
        suite.clock(now);
        memory.flushAvailable(now);
        var delayed = memory.latestAvailable().withSelf(observe(viewer).self());
        var micro = new AiMicroEngine.Decision(AiMicroEngine.Stance.POKE, null, null,
                viewer.position(), null, Vec3.ZERO, false, false);
        VanillaMeleeAttack.resetAttackRecovery(viewer);
        var choice = router.prepareAimAndMove(viewer, seat, delayed, memory, micro, now);
        suite.check(expected.equals(choice.aimPoint()), seat.difficulty() + " aims at " + expected + " got " + choice.aimPoint());
        face(viewer, choice.aimPoint());
        router.onTickCombat(viewer, seat, delayed, memory, micro, viewer.motion(), AiActionGateway.INSTANCE, now);
        return memory;
    }

    private static void rejected(ArenaFixtureChecks.Suite suite, AiHeroPlayer viewer, Vec3 aim) {
        face(viewer, aim);
        VanillaMeleeAttack.resetAttackRecovery(viewer);
        var result = AiActionGateway.INSTANCE.meleeAttackBuffered(viewer);
        suite.check(!result.accepted() && "attack_target".equals(result.reason()), "stale or blocked target " + result);
    }

    private static void checkActors(ArenaFixtureChecks.Suite suite, AiHeroPlayer viewer) {
        var twins = owner("huzuo");
        twins.setPos(332.5, 64, 92.5);
        twins.setYRot(90);
        TwinState.tick(twins);
        suite.check(AiActionGateway.INSTANCE.twinInput(twins, 1), "stand-in W creates a paper actor");
        for (int i = 0; i < 3; i++) {
            suite.clock(twins.level().getGameTime() + 1);
            TwinState.tick(twins);
        }
        var bodies = twins.level().getEntitiesOfClass(ActorEntity.class, twins.getBoundingBox().inflate(6));
        var paper = bodies.stream().filter(ActorEntity::paper).findFirst().orElseThrow();
        var reserve = bodies.stream().filter(b -> !b.paper()).findFirst().orElseThrow();
        var point = paper.getBoundingBox().getCenter();
        var partner = reserve.getBoundingBox().getCenter();
        twins.setPos(403.5, 64, 92.5);
        viewer.setPos(329.8, 64, 92.5);
        var controls = TwinControls.read(twins);
        var original = controls.reserve();
        var visible = observe(viewer);
        suite.check(visible.visibleActors().size() == 2 && visible.visibleActors().containsAll(List.of(point, partner))
                && visible.visibleEnemies().isEmpty() && !BasicAttackAssist.canAssist(viewer, paper)
                && !BasicAttackAssist.canAssist(viewer, reserve), "costumes " + visible.visibleActors()
                        + " expected " + List.of(point, partner) + " enemies " + visible.visibleEnemies());
        wall(viewer.level(), true);
        suite.check(observe(viewer).visibleActors().isEmpty(), "wall hides both actors");
        rejected(suite, viewer, point);
        wall(viewer.level(), false);
        var memory = shoot(suite, viewer, point);
        suite.check(paper.isRemoved() && controls.reserve() == original, "nearer paper fools both difficulties");
        var lost = observe(viewer);
        memory.ingest(lost, lost.tick());
        suite.check(memory.latestAvailable().withSelf(lost.self()).visibleActors().contains(point)
                && !lost.visibleActors().contains(point), "self refresh cannot announce a shattered paper");
        rejected(suite, viewer, point);
        memory.flushAvailable(lost.tick() + memory.profile().maxDelayTicks());
        suite.check(memory.latestAvailable().visibleActors().equals(List.of(partner)), "loss reaches delayed frame");
        viewer.setPos(reserve.position().add(-2.3, 0, 0));
        shoot(suite, viewer, partner);
        suite.check(controls.reserve() < original, "direct reserve contact deals real damage");
        TwinState.clear(twins);
    }

    private static void checkEmplacement(ArenaFixtureChecks.Suite suite, AiHeroPlayer viewer) {
        var owner = owner("qinuo");
        owner.setPos(338.5, 64, 92.5);
        viewer.setPos(324.5, 64, 92.5);
        face(owner, new Vec3(332, 64, 92.5));
        QinuoState.tick(owner);
        var guns = QinuoControls.read(owner);
        suite.check(observe(viewer).visibleEmplacements().isEmpty() && AiActionGateway.INSTANCE.qinuoInput(owner, 1),
                "escorts cannot be selected, W deploys a real Falcon");
        suite.check(observe(viewer).visibleEmplacements().isEmpty(), "outbound flight is not a stationary target");
        for (int i = 0; i < 12 && guns.placed(0) == null; i++) {
            suite.clock(owner.level().getGameTime() + 1);
            QinuoState.tick(owner);
        }
        var point = guns.placed(0);
        suite.check(point != null && observe(viewer).visibleEmplacements().equals(List.of(point)), "deployed cannon");
        viewer.setPos(point.x - 2.3, 64, point.z);
        owner.setPos(336.5, 64, 52.5);
        var isolatedGun = observe(viewer);
        suite.check(isolatedGun.visibleEmplacements().equals(List.of(point))
                        && isolatedGun.cueFor(owner.getUUID()) == null,
                "exposed emplacement never identifies a hidden operator");
        owner.setPos(338.5, 64, 92.5);
        wall(viewer.level(), true);
        suite.check(observe(viewer).visibleEmplacements().isEmpty(), "wall hides the gun");
        rejected(suite, viewer, point);
        wall(viewer.level(), false);
        for (int i = 1; i <= 3; i++) {
            shoot(suite, viewer, point);
            suite.check((guns.placed(0) == null) == (i == 3), "Falcon hit " + i);
        }
        suite.check(guns.usable() == 1 && observe(viewer).visibleEmplacements().isEmpty(), "broken cannon removed");
        rejected(suite, viewer, point);
        QinuoState.clear(owner);
    }

    private static void checkHidden(ArenaFixtureChecks.Suite suite, List<AiHeroPlayer> viewers, String label) {
        for (var viewer : viewers) {
            var obs = observe(viewer);
            suite.check(obs.visibleEnemies().isEmpty() && obs.enemyCues().isEmpty()
                            && obs.visibleHazards().isEmpty(),
                    AiMatchRuntime.seat(viewer.getUUID()).difficulty() + " no enemy cues " + label);
        }
    }

    private static void checkVisibleCues(ArenaFixtureChecks.Suite suite, List<AiHeroPlayer> viewers, AiHeroPlayer target) {
        var data = PlayerDataProvider.get(target);
        var id = target.getUUID();
        var escape = FirstGroupSkills.node("luoxia", 3).getId();
        var ult = FirstGroupSkills.node("luoxia", 6).getId();
        for (var viewer : viewers) {
            data.setFirstGroupAttribute("strength", 0);
            data.setCooldown(escape, 0);
            data.setCooldown(ult, 0);
            var cue = observe(viewer).cueFor(id);
            suite.check(cue != null && viewer.hasLineOfSight(target), "visible control target in open corridor");
            data.setFirstGroupAttribute("strength", 6);
            data.setCooldown(escape, 120);
            data.setCooldown(ult, 600);
            suite.check(cue.equals(observe(viewer).cueFor(id)),
                    "public tactics unchanged by private cooldowns and purchases");
        }
        data.setBuff("g1_root", 40);
        suite.check(observe(viewers.getFirst()).cueFor(id).crowdControlled(), "nearby visible control icon");
        target.setPos(350.5, 64, 92.5);
        suite.check(!observe(viewers.getFirst()).cueFor(id).crowdControlled(), "control icon withheld beyond 20 blocks");
        data.setBuff("g1_root", 0);
        target.setInvisible(true);
        checkHidden(suite, viewers, "during stealth");
        target.setGlowingTag(true);
        checkHidden(suite, viewers, "glow cannot override skill stealth");
        target.setGlowingTag(false);
        target.setInvisible(false);
        target.setPos(336.5, 64, 52.5);
        for (var viewer : viewers) viewer.setPos(324.5, 64, 52.5);
        suite.check(VisionSystem.brushAt(target.position()) != null, "fixture brush exists");
        checkHidden(suite, viewers, "inside another brush");
        var stop = hiddenTrace(suite, viewers, target, Vec3.ZERO);
        var reverse = hiddenTrace(suite, viewers, target, new Vec3(-.12, 0, 0));
        var turn = hiddenTrace(suite, viewers, target, new Vec3(0, 0, .12));
        suite.check(stop.equals(reverse) && stop.equals(turn),
                "mixed-tier team calls, aim, blind casts and movement ignore hidden changes inside a real brush");
        target.setPos(336.5, 64, 52.5);
        target.setDeltaMovement(Vec3.ZERO);
        checkBrushVision(suite, viewers, target);
        for (var viewer : viewers) viewer.setPos(324.5, 64, 92.5);
    }

    private record Sample(AiTeamCoordinator.TeamPlan team, AiMacroPlanner.Plan route,
                          AiMicroEngine.Decision action, AiReactionBuffer.AimAngles aim) {}

    /** Rebuild the mixed team from a common seed. The target really moves in
     * the fixture; only the AI inputs are replayed against a fixed world clock. */
    private static List<Sample> hiddenTrace(ArenaFixtureChecks.Suite suite, List<AiHeroPlayer> viewers,
                                             AiHeroPlayer target, Vec3 hiddenVelocity) {
        AiTeamCoordinator.clearGlobal();
        var seats = viewers.stream().map(p -> AiMatchRuntime.seat(p.getUUID())).toList();
        var memories = seats.stream().map(s -> new AiReactionBuffer(s.difficulty(), 304)).toList();
        var planners = seats.stream().map(s -> new AiMacroPlanner(null)).toList();
        var controls = seats.stream().map(s -> new AiMicroEngine()).toList();
        List<Sample> trace = new ArrayList<>();
        try {
            for (int i = 0; i < 47; i++) {
                long now = target.level().getGameTime() + i;
                Vec3 velocity = i < 19 ? new Vec3(.25, 0, 0) : hiddenVelocity;
                target.setPos(i < 19 ? new Vec3(329.5 + i * .25, 64, 52.5)
                        : new Vec3(334.25, 64, 52.5).add(velocity.scale(Math.min(16, i - 19))));
                target.setDeltaMovement(velocity);
                for (int j = 0; j < seats.size(); j++) {
                    var viewer = viewers.get(j);
                    var seat = seats.get(j);
                    var memory = memories.get(j);
                    var planner = planners.get(j);
                    var raw = AiPerceptionBuilder.observe(target.level(), viewer, seat, now);
                    suite.check((raw.cueFor(target.getUUID()) != null) == (i < 10),
                            seat.difficulty() + " contact changes exactly at the brush edge " + i);
                    memory.ingest(raw, now);
                    var delayed = memory.latestAvailable();
                    if (delayed == null) continue;
                    planner.observe(delayed, seat, now);
                    var frame = delayed.withSelf(raw.self());
                    var plan = planner.evaluate(frame, memory, seat, now);
                    var action = controls.get(j).evaluate(frame, memory, plan.goal(), false, false, planner.teamPlan(), now);
                    var aim = action.aimPoint() == null ? null : memory.computeAim(action.focusEnemyId(),
                            viewer.getEyePosition(), action.aimPoint(), action.aimVelocity(), 1.4);
                    trace.add(new Sample(planner.teamPlan(), plan, action, aim));
                }
            }
            suite.check(trace.stream().anyMatch(s -> s.action().blindCastOpportunity()),
                    "hidden trace must actually exercise a blind cast window");
            return trace;
        } finally {
            AiTeamCoordinator.clearGlobal();
        }
    }

    private static void checkBrushVision(ArenaFixtureChecks.Suite suite, List<AiHeroPlayer> viewers, AiHeroPlayer target) {
        var scout = viewers.getFirst();
        var viewer = viewers.getLast();
        var level = target.level();
        suite.check("3_brush".equals(VisionSystem.brushAt(new Vec3(332, 64, 48)))
                        && "3_brush".equals(VisionSystem.brushAt(new Vec3(340.99, 68.99, 56.99)))
                        && VisionSystem.brushAt(new Vec3(341, 64, 52)) == null,
                "brush contains both corner blocks and excludes the next block");
        try {
            scout.setPos(321.5, 64, 52.5);
            TacticalSupplySystem.tryUse(scout, new ItemStack(ModItems.TRUE_SIGHT_CHARM.get()), InteractionHand.OFF_HAND);
            checkTeamVision(suite, viewer, target, true, "true sight at its exact radius");
            target.setInvisible(true);
            for (var seat : viewers) {
                var body = observe(seat).visibleEnemies().getFirst();
                suite.check(body.id().equals(target.getUUID()) && body.lineOfSight()
                                && AiPerceptionBuilder.mayCommitTarget(seat, body.id()),
                        "team true sight and a personal clear shot authorize the same contact on each difficulty");
            }
            var released = observe(viewer);
            scout.setPos(321.49, 64, 52.5);
            suite.check(!AiPerceptionBuilder.mayCommitTarget(viewer, released.visibleEnemies().getFirst().id()),
                    "final action cannot renew a stale lock after the only source leaves");
            checkHidden(suite, viewers, "team sight revoked");
            target.setInvisible(false);
            checkTeamVision(suite, viewer, target, false, "just beyond true sight");
            scout.setXRot(86);
            for (int x : new int[]{330, 334}) {
                TacticalSupplySystem.clearFor(List.of(scout.getUUID()));
                scout.setPos(x + 0.5, 64, 52.5);
                TacticalSupplySystem.tryUse(scout, new ItemStack(ModItems.SCOUT_TOTEM.get()), InteractionHand.OFF_HAND);
                var wards = TacticalSupplySystem.wardPositions(level, Faction.GUARDIAN);
                suite.check(wards.size() == 1 && wards.getFirst().x == x + 0.5, "ward planted at " + x);
                scout.setPos(viewer.position());
                checkTeamVision(suite, viewer, target, x == 334, "ward must occupy the target brush");
                suite.clock(level.getGameTime() + 10);
                TacticalSupplySystem.tick(level);
                checkTeamVision(suite, viewer, target, x == 334, "ward pulse cannot bypass the brush");
                target.setInvisible(true);
                checkHidden(suite, viewers, "ordinary totems never pierce skill stealth");
                target.setInvisible(false);
            }
            for (var ally : viewers) ally.setPos(270.5, 64, 52.5);
            checkTeamVision(suite, viewer, target, true, "ward beyond player vision");
        } finally {
            TacticalSupplySystem.clearFor(List.of(scout.getUUID()));
        }
        checkTeamVision(suite, viewer, target, false, "same-tick ward removal");
    }

    private static void checkTeamVision(ArenaFixtureChecks.Suite suite, AiHeroPlayer viewer, AiHeroPlayer target,
            boolean expected, String label) {
        suite.check(VisionSystem.canSee(viewer, target) == expected
                && VisionSystem.canSeePosition(viewer, target.position()) == expected, label);
    }

    private static void checkPhysicalCover(ArenaFixtureChecks.Suite suite, List<AiHeroPlayer> viewers, AiHeroPlayer target) {
        ServerLevel level = target.level();
        UUID flight = UUID.randomUUID();
        wall(level, true);
        try {
            target.setPos(336.5, 64, 92.5);
            AbilityRuntime.registerProjectile(flight, target, level, new Vec3(336, 65, 92.5), null);
            AbilityRuntime.updateProjectilePosition(flight, new Vec3(335, 65, 92.5));
            checkHidden(suite, viewers, "behind a solid wall");
            target.setPos(339.5, 64, 93.5);
            target.setDeltaMovement(0.2, 0, -0.1);
            checkHidden(suite, viewers, "after a hidden direction change");
            var scout = viewers.getFirst();
            scout.setPos(343.5, 64, 92.5);
            var shared = observe(viewers.getLast()).visibleEnemies();
            suite.check(shared.size() == 1 && shared.getFirst().id().equals(target.getUUID())
                    && !shared.getFirst().lineOfSight(), "scout reports opponent without opening a firing lane");
            suite.check(observe(scout).visibleEnemies().getFirst().lineOfSight(), "direct sight for the scout");
            suite.check(!AiPerceptionBuilder.mayCommitTarget(viewers.getLast(), target.getUUID()),
                    "team contact cannot authorize a new lock through a wall");
            checkLocationOnly(suite, viewers.getLast(), target, "teammate behind cover");
            scout.setXRot(86);
            TacticalSupplySystem.tryUse(scout, new ItemStack(ModItems.SCOUT_TOTEM.get()), InteractionHand.OFF_HAND);
            suite.check(!TacticalSupplySystem.wardPositions(level, Faction.GUARDIAN).isEmpty(), "scout ward planted");
            scout.setPos(viewers.getLast().position());
            checkLocationOnly(suite, viewers.getLast(), target, "ward alone behind cover");
            TacticalSupplySystem.clearFor(List.of(scout.getUUID()));
            checkHidden(suite, viewers, "after removal of the sole vision source");
            wall(level, false);
            var hazards = observe(viewers.getLast()).visibleHazards();
            suite.check(hazards.size() == 1 && Math.abs(hazards.getFirst().speed() - 1.0) < 1e-5,
                    "incoming flight visible at observed speed once cover is gone");
        } finally {
            wall(level, false);
            AbilityRuntime.untrackProjectile(flight);
        }
    }

    /** Reproduce the frontline's 5 x 3 x 3 grass on the fixture's approach.
     * Give each seat a shop budget and initial pose. The actual planner buys
     * the ward and the brain must turn, aim and spend the belt item itself. */
    private static void checkAutonomousWarding(ArenaFixtureChecks.Suite suite, List<AiHeroPlayer> viewers,
            AiHeroPlayer target) throws Exception {
        var level = target.level();
        var original = VisionSystem.decodeBrushes(suite.config("myriad_brush_zones.json"));
        var zone = JsonParser.parseString("""
                {"brushes":[{"id":"west_fork","x1":334,"y1":81,"z1":51,"x2":338,"y2":83,"z2":53}]}
                """).getAsJsonObject();
        var floor = new Vec3(336.5, 81, 52.5);
        var saved = new java.util.LinkedHashMap<BlockPos, net.minecraft.world.level.block.state.BlockState>();
        try {
            VisionSystem.activateBrushes(VisionSystem.decodeBrushes(zone));
            for (var p : BlockPos.betweenClosed(327, 80, 50, 340, 84, 54)) {
                saved.put(p.immutable(), level.getBlockState(p));
                var block = p.getY() == 80 ? Blocks.MOSS_BLOCK
                        : p.getY() == 81 && VisionSystem.tacticalFoliage(level, p) ? Blocks.FERN : Blocks.AIR;
                level.setBlockAndUpdate(p, block.defaultBlockState());
            }
            for (var ai : AiMatchRuntime.aiPlayers()) ai.setPos(viewers.contains(ai) ? 270.5 : 403.5, 64, 92.5);
            suite.clock(Math.max(level.getGameTime(), GameManager.get().getMatchStartTime() + 3800));
            for (var scout : viewers) {
                var seat = AiMatchRuntime.seat(scout.getUUID());
                var tier = seat.difficulty();
                var shopping = new AiProgressionManager(CharacterType.byId(seat.lockedCharacterId()), false);
                var data = PlayerDataProvider.get(scout);
                for (var key : shopping.build().attributePriority()) data.setFirstGroupAttribute(key, 1);
                data.setFirstGroupAttribute(shopping.build().attributePriority().getFirst(), 4);
                data.resetMatchGoldEarned(3000);
                shop(suite, scout, shopping, 220, "scout_totem");
                // The middle is beyond cast range for this seat. Only the near edge works.
                boolean edge = tier == AiDifficulty.NORMAL;
                scout.setPos(floor.add(edge ? -7 : -4, 0, 0));
                scout.setOnGround(true);
                scout.setDeltaMovement(Vec3.ZERO);
                scout.motion().clearLifeState();
                scout.setYRot(90);
                scout.setXRot(0);
                var initial = observe(scout);
                suite.check(initial.self().hasWardItem() && initial.scouting().wards().isEmpty()
                        && initial.visibleEnemies().isEmpty() && initial.scouting().brushes().size() == 1
                        && AiObservation.Scouting.center(initial.scouting().brushes().getFirst()).y == 82
                        && TacticalSupplySystem.resolveTotemPlacement(level, scout) == null, tier + " starts facing away");
                var brain = new AiTacticalBrain(seat, 431).withMacroAdvisor((obs, memory, s, t) -> obs.self().pos());
                long start = level.getGameTime();
                int placed = -1;
                for (int i = 1; i <= 58; i++) {
                    long t = start + i;
                    suite.clock(t);
                    brain.tick(scout, seat, scout.motion(), AiActionGateway.INSTANCE, t);
                    scout.tickAuthoritative(t);
                    TacticalSupplySystem.tick(level);
                    var wards = TacticalSupplySystem.wardPositions(level, Faction.GUARDIAN);
                    if (placed < 0 && !wards.isEmpty()) {
                        placed = i;
                        var at = wards.getFirst();
                        suite.check(i > brain.reactionBuffer().profile().minDelayTicks()
                                && scout.getLookAngle().x > .7 && scout.getXRot() > 0 && !observe(scout).self().hasWardItem()
                                && at.y == 81 && "west_fork".equals(VisionSystem.brushAt(at))
                                && (edge ? at.x == 334.5 : at.equals(floor)), tier + " aimed and planted at " + at);
                        scout.getInventory().setItem(11, new ItemStack(ModItems.SCOUT_TOTEM.get()));
                    }
                }
                suite.check(placed > 0 && observe(scout).self().hasWardItem()
                        && TacticalSupplySystem.wardPositions(level, Faction.GUARDIAN).size() == 1,
                        tier + " must spend one ward and retain the spare after cooldown, planted tick " + placed);
                scout.getInventory().setItem(11, ItemStack.EMPTY);
                if (tier == AiDifficulty.HARD) checkSweep(suite, scout, target, floor, shopping);
                TacticalSupplySystem.clearPlayer(scout);
                scout.setPos(270.5, 64, 92.5);
            }
        } finally {
            for (var scout : viewers) TacticalSupplySystem.clearPlayer(scout);
            VisionSystem.activateBrushes(original);
            saved.forEach(level::setBlockAndUpdate);
        }
    }

    private static void shop(ArenaFixtureChecks.Suite suite, AiHeroPlayer scout, AiProgressionManager shopping,
            int budget, String expected) {
        var seat = AiMatchRuntime.seat(scout.getUUID());
        scout.setPos(observe(scout).arena().ownFountain());
        var data = PlayerDataProvider.get(scout);
        data.setGold(budget);
        long now = scout.level().getGameTime();
        suite.clock(now + 10 + Math.floorMod(seat.seatIndex() - now, 10));
        var shop = observe(scout);
        suite.check(shop.self().inOwnFountain() && !shop.self().hasWardItem() && !shop.self().hasTrueSightItem(),
                "empty trinket slot at the fountain");
        shopping.tickProgression(scout, seat, shop, AiActionGateway.INSTANCE, shop.tick());
        suite.check(data.getGold() == budget - TacticalSupplySystem.supplyPrice(expected),
                seat.difficulty() + " purchases " + expected + " inside the supply allowance, remaining " + data.getGold());
    }

    private static void checkSweep(ArenaFixtureChecks.Suite suite, AiHeroPlayer scout, AiHeroPlayer target, Vec3 floor,
            AiProgressionManager manager) {
        shop(suite, scout, manager, TacticalSupplySystem.supplyPrice("true_sight_charm"), "true_sight_charm");
        scout.setPos(floor.add(-5, 0, 0));
        target.setPos(floor.add(-3, 0, 0));
        long t = scout.level().getGameTime();
        manager.tickSupplies(scout, observe(scout), AiActionGateway.INSTANCE, t);
        suite.check(observe(scout).self().hasTrueSightItem(), "do not sweep a warded entrance");
        TacticalSupplySystem.clearPlayer(scout);
        target.setPos(floor);
        suite.clock(t + 10);
        var lost = observe(scout);
        suite.check(lost.visibleEnemies().isEmpty(), "last visible contact is now hidden");
        manager.tickSupplies(scout, lost, AiActionGateway.INSTANCE, t + 10);
        suite.check(TacticalSupplySystem.hasActiveTrueSight(scout) && !observe(scout).self().hasTrueSightItem()
                && !observe(scout).visibleEnemies().isEmpty(), "spend a charm on the lost contact at the unguarded approach");
        target.setPos(403.5, 64, 92.5);
    }

    /** Put the owner out of sight. Only the released display point may trigger
     * the real bounded turn, crouch and server-side dismantle channel. */
    private static void checkDeviceResponse(ArenaFixtureChecks.Suite suite, List<AiHeroPlayer> viewers,
            AiHeroPlayer owner) {
        var level = owner.level();
        var scout = viewers.stream().filter(p -> AiMatchRuntime.seat(p.getUUID()).difficulty() == AiDifficulty.HARD)
                .findFirst().orElseThrow();
        var seat = AiMatchRuntime.seat(scout.getUUID());
        for (var ally : viewers) ally.setPos(310.5, 64, 92.5);
        owner.setPos(336.5, 64, 92.5);
        owner.setXRot(86);
        scout.setPos(333.5, 64, 92.5);
        scout.setDeltaMovement(Vec3.ZERO);
        scout.motion().clearLifeState();
        try {
            TacticalSupplySystem.tryUse(owner, new ItemStack(ModItems.SCOUT_TOTEM.get()), InteractionHand.OFF_HAND);
            owner.setPos(403.5, 64, 92.5);
            var frame = observe(scout);
            suite.check(frame.visibleEnemies().isEmpty() && frame.scouting().devices().size() == 1
                    && observe(viewers.stream().filter(p -> p != scout).findFirst().orElseThrow())
                            .scouting().devices().isEmpty(), "personal device discovery cannot reveal owner or inform distant ally");
            var brain = new AiTacticalBrain(seat, 223).withMacroAdvisor((obs, memory, s, t) -> obs.self().pos());
            int first = -1;
            long start = level.getGameTime();
            for (int i = 1; i < 50; i++) {
                long t = start + i;
                suite.clock(t);
                brain.tick(scout, seat, scout.motion(), AiActionGateway.INSTANCE, t);
                scout.tickAuthoritative(t);
                if (scout.isShiftKeyDown() && first < 0) first = i;
                TacticalSupplySystem.tick(level);
                if (TacticalSupplySystem.wardPositions(level, Faction.DESTRUCTION).isEmpty()) {
                    suite.check(first > brain.reactionBuffer().profile().minDelayTicks()
                                    && i - first >= TacticalSupplySystem.DISMANTLE_TICKS,
                            "no early reaction or shortened channel");
                    return;
                }
            }
            suite.check(false, "hard scout must dismantle a nearby exposed ward");
        } finally {
            scout.setShiftKeyDown(false);
            scout.motion().clearLifeState();
            TacticalSupplySystem.clearFor(List.of(owner.getUUID()));
        }
    }

    private static void checkLocationOnly(ArenaFixtureChecks.Suite suite, AiHeroPlayer viewer,
            AiHeroPlayer target, String label) {
        var before = observe(viewer);
        var health = target.getHealth();
        float yaw = target.getYRot();
        Vec3 velocity = target.getDeltaMovement();
        target.setHealth(health * 0.45f);
        target.setYRot(yaw + 117);
        target.setDeltaMovement(.46, .12, -.23);
        PlayerDataProvider.get(target).setBuff("g1_stun", 30);
        ModShieldSystem.grant(target, "perception_probe", 80f, 60);
        var after = observe(viewer);
        suite.check(before.visibleEnemies().size() == 1 && before.visibleEnemies().equals(after.visibleEnemies())
                        && before.enemyCues().equals(after.enemyCues()), label + " ignores private state changes");
        var contact = after.visibleEnemies().getFirst();
        suite.check(!contact.lineOfSight() && contact.hpRatio() == 1 && contact.shield() == 0
                        && !contact.crowdControlled() && contact.velocity().equals(Vec3.ZERO)
                        && contact.pos().equals(Vec3.atBottomCenterOf(target.blockPosition())),
                label + " reports only the occupied block and public identity");
        ModShieldSystem.removeSource(target, "perception_probe");
        PlayerDataProvider.get(target).setBuff("g1_stun", 0);
        target.setHealth(health);
        target.setYRot(yaw);
        target.setDeltaMovement(velocity);
    }

    private static void wall(ServerLevel level, boolean raised) {
        for (int y = 64; y <= 66; y++) {
            for (int z = 90; z <= 95; z++) {
                level.setBlockAndUpdate(new BlockPos(330, y, z), (raised ? Blocks.STONE : Blocks.AIR).defaultBlockState());
            }
        }
    }

    private static AiObservation.CampView crab(AiHeroPlayer viewer) {
        return observe(viewer).camps().stream().filter(AiObservation.CampView::riftCrab).findFirst().orElseThrow();
    }

    private static void checkCampKnowledge(ArenaFixtureChecks.Suite suite, List<AiHeroPlayer> viewers,
            AiHeroPlayer killer, BlockPos camp) {
        var level = killer.level();
        for (var viewer : viewers) viewer.setPos(270.5, 64, 92.5);
        killer.setPos(Vec3.atBottomCenterOf(camp).add(0, 0, 5));
        MonsterManager.tick(level);
        long first = GameManager.get().getMatchStartTime() + GameManager.combatTempo().firstSpawnTicks(MonsterType.CHERRY_RIFT_CRAB);
        suite.check(crab(viewers.getFirst()).respawnAtTick() == first, "public first spawn");
        suite.check(observe(viewers.getFirst()).camps().stream()
                .anyMatch(c -> !c.riftCrab() && c.respawnAtTick() > level.getGameTime()),
                "public opening route available before any vision of wing camps");
        suite.clock(first);
        MonsterManager.tick(level);
        var hidden = crab(viewers.getFirst());
        var known = crab(killer);
        suite.check(hidden.unscouted() && hidden.entityId() == null && known.alive(), "unseen camp retains only the map site");
        var stock = observe(viewers.getFirst()).arena().neutral().get(hidden.spawnPointId());
        suite.check(stock != null && stock.ready() == 0 && stock.type().equals(known.typeId()),
                "macro sees only stock and public camp type");
        String prior = System.setProperty("myriad.playerViewMacro", "true");
        try {
            suite.check(observe(viewers.getFirst()).arena().neutral().isEmpty(), "strict player-view ablation");
        } finally {
            if (prior == null) System.clearProperty("myriad.playerViewMacro");
            else System.setProperty("myriad.playerViewMacro", prior);
        }
        LivingEntity monster = (LivingEntity) level.getEntity(known.entityId());
        MonsterManager.onDeath(monster, killer);
        monster.discard();
        long deadline = crab(killer).respawnAtTick();
        suite.check(deadline > first, "killer sees the timer");
        for (var viewer : viewers) suite.check(hidden.equals(crab(viewer)), "hidden crab death changes no map cue");
        suite.clock(first + 20);
        var restock = observe(viewers.getFirst()).arena().neutral().get(hidden.spawnPointId());
        suite.check(restock != null && restock.ready() >= deadline && restock.ready() < deadline + 20
                && crab(viewers.getFirst()).equals(hidden), "offscreen stock never yields a map target");
        viewers.getFirst().setPos(Vec3.atBottomCenterOf(camp).add(0, 0, -5));
        suite.clock((first / 20 + 2) * 20);
        MonsterManager.tick(level);
        suite.check(crab(viewers.getLast()).respawnAtTick() == deadline, "scouting the timer informs teammates");
    }
}
