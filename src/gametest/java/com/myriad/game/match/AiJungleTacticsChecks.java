package com.myriad.game.match;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.myriad.Myriad;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.yingxiao.ShadowDaggerSkill;
import com.myriad.game.BaseRules;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiMatchTelemetry;
import com.myriad.game.ai.AiMotionController;
import com.myriad.game.ai.AiSeatController;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.macro.JointPlanner;
import com.myriad.game.ai.tactics.AiBrainFactory;
import com.myriad.game.ai.tactics.AiMacroPlanner;
import com.myriad.game.ai.tactics.AiProgressionManager;
import com.myriad.game.ai.tactics.AiTeamCoordinator;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lobby.AiLobbyConfig;
import com.myriad.game.lobby.AiLobbyManager;
import com.myriad.game.signal.TeamSignals;
import com.myriad.network.payload.AiLobbyActionPayload;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Each scene starts from a prepared situation. Only the ordinary brain controls the tested hero. */
public final class AiJungleTacticsChecks {
    private static final AiDifficulty TIER = AiDifficulty.byId(System.getProperty("myriad.aiBlue", "hard"));
    private int startGold, startXp, startLevel;
    private float startHealth;
    private enum Raid { SOLO, FAST_PAIR, INTERRUPTED, SCOUT, PAIRED, GATE }
    private static final int RAID_TICKS = 420;
    // Long cross-lane lookout and deliberate brush ambush are HARD-only decisions.
    private static final Raid[] SCENES = TIER == AiDifficulty.HARD ? Raid.values()
            : new Raid[]{Raid.SOLO, Raid.INTERRUPTED, Raid.SCOUT, Raid.GATE};
    private static final int ALL_RAIDS = SCENES.length * RAID_TICKS;
    private static final int AMBUSH_TICKS = 150;
    private final GameTestHelper helper;
    private final ArenaFixtureChecks.Suite suite;
    private final GameManager gm = GameManager.get();
    private final ServerLevel level;
    private final ServerPlayer human;
    private final List<String> failures = new ArrayList<>();
    private AiHeroPlayer bot, runner, guard;
    private AiTacticalBrain brain;
    private AiMacroPlanner planner;
    private AiMacroPlanner lookout;
    private JsonObject lane, camps;
    private List<Mob> targets;
    private AiMatchTelemetry.Actions before;
    private int tick, invade = -1, entered = -1, hit = -1, kill = -1, back = -1, ambush = -1, contact = -1;
    private int lastXp, lastLevel, support, watched, approach, withdrawal;
    private Raid scene;
    private int pressure, closeThreat, guardBack, rangedCast, previousSkills;
    private double furthest;
    private int scout = -1, sight = -1, confirmed = -1, arrived = -1, clear = -1;
    private String site;
    private Vec3 lookoutGoal;
    private double scoutGap, walked;
    private boolean premature;
    private boolean entering;
    private boolean earned, fell;
    private String lastReason;
    private float runnerHealth;

    private AiJungleTacticsChecks(GameTestHelper helper) {
        this.helper = helper;
        suite = new ArenaFixtureChecks.Suite(helper.getLevel().getServer());
        level = suite.server.overworld();
        human = suite.player(71);
    }

    public static void run(GameTestHelper helper) {
        if (System.getProperty("myriad.aiMapRun") == null) {
            AiStrategyChecks.invasion(helper);
            AiBrushAmbushChecks.verify();
            Myriad.LOGGER.info("[jungle] synthetic only; no imported terrain, navigation or combat evidence");
            helper.succeed();
            return;
        }
        var test = new AiJungleTacticsChecks(helper);
        try {
            test.start(false);
        } catch (Exception | AssertionError ex) {
            test.fail(ex);
        }
    }

    private static AiTacticalBrain controller(MatchSeat seat) {
        var seeded = new MatchSeat(new UUID(1, 71), seat.seatIndex(), seat.type(), seat.playerId(), seat.profileName(),
                seat.displayName(), seat.faction(), seat.lockedCharacterId(), seat.difficulty(), seat.statAssist(),
                seat.pinnedCharacterId());
        return (AiTacticalBrain) AiBrainFactory.createWithBuild(seeded, false);
    }

    private void start(boolean angle) throws Exception {
        suite.command("myriad mod on");
        suite.command("myriad arena 3v3");
        var tempo = AiMapFixture.verify(suite, System.getProperty("myriad.aiMapRun"), System.getProperty("myriad.aiScenario"));
        suite.check((tempo == MatchTempo.CHERRY_V3 || angle && tempo == MatchTempo.CLOUDFORGE_V1)
                && VisionSystem.brushInfos().size() == 8, "eight-brush tactical map");
        AiLobbyManager.setSoloModeOverrideForTest(true);
        AiLobbyManager.setRngForTest(new Random(71));
        AiMatchRuntime.setDefaultControllerFactory(AiJungleTacticsChecks::controller);
        var cfg = AiLobbyConfig.defaults().setGlobalDifficulty(TIER)
                .setSlotPinnedRole(1, "yingxiao").setSlotPinnedRole(2, "rivet")
                .setSlotPinnedRole(3, "luoxia").setSlotPinnedRole(4, "hanze").setSlotPinnedRole(5, "qinuo");
        suite.receive(human, new AiLobbyActionPayload("solo_start", 0L, "", cfg.toJsonString()));
        suite.check(gm.getPhase() == GameManager.Phase.PICKING && gm.factionOf(human) == Faction.GUARDIAN, "guardian draft");
        helper.startSequence().thenWaitUntil(() -> {
            if (human.getUUID().equals(gm.queueCurrentPicker())) suite.lobby(human, "lock", "qingluo");
            helper.assertTrue(gm.getPhase() == GameManager.Phase.PLAYING, "waiting for draft");
        }).thenExecuteFor(angle ? PERIOD * Angle.values().length : ALL_RAIDS + (TIER == AiDifficulty.HARD ? 2 * AMBUSH_TICKS : 0), () -> {
            try {
                if (angle) {
                    angle(tick, tempo == MatchTempo.CLOUDFORGE_V1);
                } else if (tick < ALL_RAIDS) {
                    if (tick % RAID_TICKS == 0) setupRaid(SCENES[tick / RAID_TICKS]);
                    raid(tick % RAID_TICKS);
                } else {
                    int local = tick - ALL_RAIDS;
                    if (local % AMBUSH_TICKS == 0) setupAmbush(local != 0);
                    ambush(local % AMBUSH_TICKS);
                }
                tick++;
            } catch (Exception | AssertionError ex) {
                fail(ex);
            }
        }).thenExecute(() -> {
            try {
                if (!angle) receipts();
            } finally {
                cleanup();
            }
            helper.assertTrue(failures.isEmpty(), "jungle failures: " + failures);
            helper.succeed();
        });
    }

    /** Isolate payouts from the route tests. Same wave, hero levels, clock, finisher,
     * no deaths or tower contact. A denied camp is an opportunity, never a second payout. */
    private void receipts() {
        resetSeats();
        suite.clock(gm.getMatchStartTime() + 10 * 60 * 20);
        var team = List.<ServerPlayer>of(human, guard, bot);
        var totals = new int[3][4];
        for (int variant = 0; variant < 3; variant++) {
            MonsterManager.restore(level, camps.deepCopy());
            var snapshot = lane.deepCopy();
            snapshot.addProperty("active", false);
            int index = 0;
            for (var value : snapshot.getAsJsonArray("units")) {
                var row = value.getAsJsonObject();
                if (!row.get("faction").getAsString().equals("destruction")
                        || !List.of("MELEE", "RANGED").contains(row.get("kind").getAsString())) continue;
                row.add("position", MatchProgress.JSON.toJsonTree(new Vec3(11.5 + index++, 81, -10.5)));
            }
            LaneSystem.restore(level, snapshot);
            for (var seat : AiMatchRuntime.seats()) {
                var p = AiMatchRuntime.resolveHero(suite.server, seat.playerId());
                var d = PlayerDataProvider.get(p);
                d.setLevel(10);
                d.setXp(0);
                d.setGold(0);
                d.resetMatchGoldEarned(0);
            }
            place(human, 11.5, -9.5);
            place(guard, 9.5, -11.5);
            place(bot, 12.5, -10.5);
            var garden = new ArrayList<Mob>();
            if (variant > 0) {
                for (var entity : level.getAllEntities()) {
                    if (!(entity instanceof Mob mob) || !mob.isAlive() || (mob.getX() > 0) != (variant == 2)) continue;
                    var id = MonsterManager.hitPointId(mob);
                    if (variant == 1 ? "west_garden_hare_1".equals(id) || "west_garden_hare_2".equals(id)
                            : "east_garden_hare".equals(id)) garden.add(mob);
                }
                suite.check(garden.size() == (variant == 1 ? 2 : 1), "matched garden payouts " + garden.size());
                bot.setPos(garden.getFirst().position());
            }
            var wave = level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,
                    new AABB(9, 78, -13, 17, 86, -8), e -> LaneSystem.isManaged(e) && !LaneSystem.isBuilding(e)
                            && LaneSystem.factionOf(e) == Faction.DESTRUCTION);
            suite.check(index == 4 && wave.size() == 4, "one complete wave for the payout test");
            for (var minion : wave) {
                LaneSystem.onDeath(minion, human);
                minion.discard();
            }
            for (var mob : garden) {
                MonsterManager.onKill(bot, mob);
                MonsterManager.onDeath(mob, bot);
                mob.discard();
            }
            int[] result = totals[variant];
            for (var p : team) {
                var d = PlayerDataProvider.get(p);
                int xp = d.getXp();
                for (int l = 10; l < d.getLevel(); l++) xp += com.myriad.player.LevelSystem.xpToNext(l);
                result[0] += d.getMatchGoldEarned();
                result[1] += xp;
                if (p == bot) {
                    result[2] = d.getMatchGoldEarned();
                    result[3] = xp;
                }
            }
            Myriad.LOGGER.info("[lane-receipts] route={} teamGold={} teamXp={} roamerGold={} roamerXp={}",
                    List.of("lane", "own_pair", "enemy_hare").get(variant), result[0], result[1], result[2], result[3]);
            suite.check(result[0] > result[2] && result[1] > result[3] && result[3] > 0, "credited team and roamer");
        }
        suite.check(totals[1][0] > totals[0][0] && totals[1][1] >= totals[0][1]
                && totals[2][3] < totals[0][3], "a covered pair pays for a missed wave, a single hare costs XP");
    }

    private AiHeroPlayer hero(String role) {
        return AiMatchRuntime.aiPlayers().stream().filter(p -> role.equals(
                AiMatchRuntime.seat(p.getUUID()).lockedCharacterId())).findFirst().orElseThrow();
    }

    private void place(ServerPlayer p, double x, double z) {
        var pos = new Vec3(x, 81, z);
        CombatChunks.prepare(level, BlockPos.containing(pos));
        p.snapTo(pos, -90, 0);
        p.setDeltaMovement(Vec3.ZERO);
        p.setOnGround(true);
        suite.check(level.noCollision(p, p.getBoundingBox()), "clear starting position " + pos);
    }

    private void resetSeats() {
        HeroRespawnSystem.reset(suite.server);
        AiTeamCoordinator.clearGlobal();
        TeamSignals.clear();
        for (MatchSeat seat : AiMatchRuntime.seats()) {
            var p = AiMatchRuntime.resolveHero(suite.server, seat.playerId());
            if (p instanceof AiHeroPlayer ai) {
                AiMatchRuntime.setController(ai.getUUID(), AiSeatController.IDLE);
                ai.motion().clearLifeState();
            }
            AbilityRuntime.clear(p);
            BaseRules.logout(p);
            VisionSystem.clearPlayer(p);
            var data = PlayerDataProvider.get(p);
            data.clearSkillCooldowns();
            data.setLevel(8);
            data.refundAllSkillPointsForTraining();
            FirstGroupGrowth.initialize(p, data);
            var build = AiProgressionManager.buildFor(CharacterType.byId(seat.lockedCharacterId()), false);
            for (String skill : List.of(build.passiveId(), build.normal1Id(), build.normal2Id(), build.majorId()))
                data.setSkillLevel(skill, 2);
            data.setSkillPoints(0);
            data.setMana((float) p.getAttributeValue(ModAttributes.MAX_MANA));
            p.setHealth(p.getMaxHealth());
            p.damageCooldownTime = 0;
        }
        bot = hero("yingxiao");
        runner = hero("luoxia");
        guard = hero("rivet");
        suite.check(gm.factionOf(bot) == Faction.GUARDIAN && gm.factionOf(runner) == Faction.DESTRUCTION,
                "expected opposing seats");
        before = AiMatchTelemetry.actions(bot.getUUID());
        previousSkills = before.skills();
        fell = false;
        lastReason = "";
    }

    private AiMacroPlanner startBrain(AiHeroPlayer player) {
        var brain = controller(AiMatchRuntime.seat(player.getUUID()));
        if (player == bot) this.brain = brain;
        AiMatchRuntime.setController(player.getUUID(), brain);
        return (AiMacroPlanner) brain.macroAdvisor();
    }

    private void setWave(boolean pushed) {
        var snapshot = lane.deepCopy();
        snapshot.addProperty("active", false);
        var units = new JsonArray();
        int melee = 0;
        for (var value : snapshot.getAsJsonArray("units")) {
            var row = value.getAsJsonObject();
            String kind = row.get("kind").getAsString();
            if (kind.equals("TOWER") || kind.equals("CRYSTAL")) units.add(row);
            else if (pushed && kind.equals("MELEE") && row.get("faction").getAsString().equals("guardian")) {
                row.addProperty("waypointIndex", 6);
                row.add("position", MatchProgress.JSON.toJsonTree(new Vec3(12.5 - melee++, 81, -10.5)));
                units.add(row);
            }
        }
        suite.check(!pushed || melee == 2, "two independent friendly melee minions across mid");
        snapshot.add("units", units);
        LaneSystem.restore(level, snapshot);
    }

    private void setupRaid(Raid variant) throws Exception {
        scene = variant;
        boolean paired = scene == Raid.PAIRED || scene == Raid.FAST_PAIR;
        pressure = closeThreat = guardBack = rangedCast = -1;
        furthest = 0;
        invade = entered = hit = kill = back = support = watched = withdrawal = -1;
        earned = false;
        resetSeats();
        if (lane == null) {
            suite.clock(gm.getMatchStartTime() + GameManager.combatTempo().firstWaveTicks());
            LaneSystem.tick(level);
            lane = LaneSystem.snapshot();
            suite.clock(gm.getMatchStartTime() + 90 * 20L);
            MonsterManager.tick(level);
            camps = MonsterManager.snapshot();
        } else {
            MonsterManager.restore(level, camps.deepCopy());
        }
        setWave(true);
        place(human, 11.5, -9.5);
        if (paired) place(guard, 19.5, -8.5);
        else place(guard, 9.5, -11.5);
        if (scene == Raid.SCOUT) place(bot, 6.5, 2.5);
        else place(bot, 21.5, 9.5);
        place(runner, paired ? 32.5 : 27.5, paired ? -28.5 : -24.5);
        place(hero("hanze"), paired ? 34.5 : 29.5, paired ? -30.5 : -26.5);
        place(hero("qinuo"), 115.5, -38.5);
        HeroRespawnSystem.begin(hero("qinuo"));
        // The only difference from SOLO: this opposing laner walks down mid toward the cover player.
        if (scene == Raid.INTERRUPTED) {
            long advanceAt = level.getGameTime() + 35;
            AiMatchRuntime.setController(runner.getUUID(), (p, slot, motion, actions, now) -> {
                if (now >= advanceAt && p.getX() > 17)
                    motion.submitNavigation(new AiMotionController.MoveInput(1, 0, false, false, false), 47, now);
            });
        }
        targets = level.getEntitiesOfClass(Mob.class, new AABB(43, 79, 14, 55, 86, 27),
                p -> MonsterManager.typeOf(p) == MonsterType.CHERRY_FROST_HARE
                        || MonsterManager.typeOf(p) == MonsterType.CHERRY_DUSK_FOX);
        suite.check(targets.size() == 2, "opposing east garden pair spawned");
        var gate = level.getEntitiesOfClass(Mob.class, new AABB(20, 79, 11, 31, 86, 22),
                p -> "east_gate_fox".equals(MonsterManager.hitPointId(p)));
        suite.check(gate.size() == 1, "one independent crossing camp");
        if (scene == Raid.GATE) {
            targets = gate;
        } else {
            // A short clear is preferable when both are live. Recreate the
            // deeper scenarios after the exposed camp has already been taken.
            MonsterManager.onDeath(gate.getFirst(), null);
            gate.getFirst().discard();
        }
        var data = PlayerDataProvider.get(bot);
        // From the same start, a ready dagger can end the clear while the
        // lookout is en route. Also exercise a full lookout with Q on cooldown.
        if (scene == Raid.PAIRED)
            data.setCooldown(AiProgressionManager.buildFor(CharacterType.YINGXIAO, false).normal1Id(), 120);
        lastXp = data.getXp();
        lastLevel = data.getLevel();
        startGold = data.getMatchGoldEarned();
        startXp = lastXp;
        startLevel = lastLevel;
        startHealth = bot.getHealth();
        var garden = MonsterManager.campSnapshotsFor(level, Faction.GUARDIAN).stream()
                .filter(c -> gardenPair(c.spawnPointId())).toList();
        if (scene == Raid.SCOUT) {
            suite.check(garden.size() == 2 && garden.stream().allMatch(c -> !c.alive() && c.entityId() == null
                            && c.health() == 0 && c.respawnAtTick() <= 0 && c.pos().distanceTo(bot.position()) > 40),
                    "both east garden sites unknown beyond sight");
            Myriad.LOGGER.info("[jungle-scout] start={} unknown={}", bot.position(), garden);
        } else {
            suite.check(garden.stream().anyMatch(c -> c.alive()), "real team vision on opposing garden before raid");
        }
        planner = startBrain(bot);
        lookout = paired ? startBrain(guard) : null;
    }

    private static boolean gardenPair(String id) {
        return "east_garden_hare".equals(id) || "east_garden_fox".equals(id);
    }

    private void observeScouting(int i) {
        var plan = planner.lastPlan();
        var order = planner.teamPlan();
        var frame = brain.reactionBuffer().latestAvailable();
        if (frame == null || clear >= 0) return;
        if (scout < 0 && "scout_invade".equals(plan.reason()) && gardenPair(order.junglerCampId())
                && frame.camps().stream().anyMatch(c -> order.junglerCampId().equals(c.spawnPointId())
                        && c.unscouted() && c.entityId() == null)) {
            scout = i;
            site = order.junglerCampId();
            lookoutGoal = plan.goal();
            scoutGap = bot.position().distanceTo(lookoutGoal);
        }
        if (scout >= 0 && sight < 0) {
            walked = Math.max(walked, scoutGap - bot.position().distanceTo(lookoutGoal));
            if (MonsterManager.campSnapshotsFor(level, Faction.GUARDIAN).stream()
                    .anyMatch(c -> site.equals(c.spawnPointId()) && c.alive() && c.entityId() != null)) sight = i;
        }
        boolean visible = scout >= 0 && frame.camps().stream()
                .anyMatch(c -> site.equals(c.spawnPointId()) && c.alive() && c.entityId() != null);
        if (visible && confirmed < 0) confirmed = i;
        if (scout >= 0 && arrived < 0 && bot.position().distanceToSqr(lookoutGoal) <= 2.5 * 2.5) arrived = i;
        if ("invade_camp".equals(plan.reason()) && order.junglerCampId() != null && order.junglerCampId().equals(site))
            clear = i;
        if ((!visible && plan.directive() == AiMacroPlanner.Directive.CLEAR_WING_CAMP) || (clear < 0 && attacks() > 0))
            premature = true;
        if (i == scout || i == sight || i == confirmed || i == arrived || i == clear || i % 20 == 0)
            Myriad.LOGGER.info("[jungle-scout] t={} at={} site={} lookout={} closedBeforeSight={} sight={} frame={} arrived={} "
                            + "clear={} earlyAttack={} reason={}", i, bot.position(), site, lookoutGoal, walked, sight,
                    confirmed, arrived, clear, premature, plan.reason());
    }

    private void raid(int i) {
        var team = AiTeamCoordinator.latestFor(Faction.GUARDIAN);
        if (invade < 0 && team.call() == AiTeamCoordinator.PlayCall.INVADE_CAMP && bot.getUUID().equals(team.junglerId())
                && (scene == Raid.GATE ? "edge_invade".equals(team.focusReason()) && "east_gate_fox".equals(team.junglerCampId())
                        : "invade_camp".equals(team.focusReason()) && gardenPair(team.junglerCampId()))) invade = i;
        if (scene == Raid.SCOUT) observeScouting(i);
        // Shadow Dagger can hit from outside the garden. Require an actual
        // cast with a visible, in-range target in the released observation.
        var frame = brain.reactionBuffer().latestAvailable();
        int skills = AiMatchTelemetry.actions(bot.getUUID()).skills();
        if (skills > previousSkills && rangedCast < 0 && hit < 0 && invade >= 0 && frame != null
                && "invade_camp".equals(planner.lastPlan().reason())
                && frame.camps().stream().anyMatch(c -> gardenPair(c.spawnPointId()) && c.alive()
                    && c.entityId() != null && bot.position().distanceTo(c.pos()) <= ShadowDaggerSkill.RANGE))
            rangedCast = i;
        previousSkills = skills;
        if (lookout != null) {
            var plan = lookout.lastPlan();
            if (support < 0 && "brush_support".equals(plan.reason()) && guard.getUUID().equals(team.flankerId())) support = i;
            String patch = VisionSystem.brushAt(guard.position());
            if (support >= 0 && watched < 0 && ("east_fork".equals(patch) || "east_gate".equals(patch))
                    && team.flankWaypoint() != null && patch.equals(VisionSystem.brushAt(team.flankWaypoint()))
                    && lookout.holdingBrush()) watched = i;
            if (support >= 0 && kill >= 0 && guardBack < 0 && guard.getX() < 35 && guard.getZ() < -8
                    && !"brush_support".equals(plan.reason())) guardBack = i;
            fell |= guard.getY() < 78 || !guard.isAlive() || HeroRespawnSystem.isWaiting(guard);
            if (i == support || i == watched || i == guardBack || i % 80 == 0)
                Myriad.LOGGER.info("[jungle-lookout] t={} pos={} reason={} hold={} side={}",
                        i, guard.position(), plan.reason(), lookout.holdingBrush(), team.call());
        }
        observe(scene.name(), i);
        if (scene == Raid.INTERRUPTED && closeThreat < 0 && VisionSystem.canSee(bot, runner)) {
            // AiArrival.regroup can respond before the 14-block hard stop. The ranged laner can trade
            // from ten blocks after a two-second walk, while a second opponent backs the advance.
            double tradeRange = 10 + 2 * 5.4;
            double gap = runner.distanceToSqr(human);
            if (pressure < 0 && gap <= tradeRange * tradeRange && runner.distanceToSqr(hero("hanze")) <= 20 * 20)
                pressure = i;
            if (gap < 14 * 14) closeThreat = i;
        }
        if (withdrawal < 0) furthest = Math.max(furthest, bot.getX());
        var data = PlayerDataProvider.get(bot);
        if (entered < 0 && bot.getX() >= 39 && bot.getZ() >= 12) entered = i;
        for (var mob : targets) {
            if (hit < 0 && mob.isAlive() && MonsterManager.modHealth(mob) < MonsterManager.modMaxHealth(mob)) hit = i;
            if (kill < 0 && !mob.isAlive()) {
                kill = i;
                earned = data.getLevel() > lastLevel || data.getXp() > lastXp;
            }
        }
        lastXp = data.getXp();
        lastLevel = data.getLevel();
        if (withdrawal < 0 && invade >= 0 && "leave_invasion".equals(planner.lastPlan().reason())) withdrawal = i;
        boolean leaving = scene == Raid.INTERRUPTED ? pressure >= 0 : kill >= 0;
        boolean backInLane = frame != null && frame.arena().laneWaypoints().size() >= 2
                && AiMacroPlanner.distanceToLane(frame.arena().laneWaypoints(), bot.position()) < 12;
        if (back < 0 && leaving && backInLane && (lookout != null
                ? bot.distanceToSqr(guard) < 18 * 18 : bot.distanceToSqr(human) < 18 * 18)) back = i;
        if (i + 1 == RAID_TICKS) {
            int gainedXp = data.getXp() - startXp;
            for (int l = startLevel; l < data.getLevel(); l++) gainedXp += com.myriad.player.LevelSystem.xpToNext(l);
            Myriad.LOGGER.info("[raid-income] tier={} scene={} window={} gold={} xp={} hpDelta={} return={}",
                    TIER, scene, RAID_TICKS, data.getMatchGoldEarned() - startGold, gainedXp,
                    bot.getHealth() - startHealth, back);
            Myriad.LOGGER.info("[jungle-raid] scene={} call={} entered={} cast={} hit={} kill={} reward={} withdrawal={} return={} "
                            + "support={} watched={} guardBack={} pressure={} closeThreat={} furthestX={} "
                            + "fell={} actions={} end={}",
                    scene, invade, entered, rangedCast, hit, kill, earned, withdrawal, back, support, watched, guardBack, pressure, closeThreat,
                    furthest, fell, attacks(), bot.position());
            if (scene == Raid.GATE) {
                if (invade < 0 || hit <= invade || kill <= hit || !earned || back <= kill || fell || entered >= 0)
                    failures.add("single visible crossing, reward and return");
            } else if (scene == Raid.INTERRUPTED) {
                if (invade < 0 || pressure <= invade || closeThreat < pressure || withdrawal < pressure
                        || furthest < 26 || back <= withdrawal || hit >= 0 || kill >= 0 || fell)
                    failures.add("retreat under pressure");
            } else if (invade < 0 || entered <= invade || hit <= invade || kill < entered || kill <= hit
                    || (hit < entered && (rangedCast < invade || rangedCast > hit)) || !earned || attacks() == 0
                    || fell || withdrawal < kill || back <= withdrawal) failures.add(scene.name());
            if (scene == Raid.FAST_PAIR && (support < 0 || support >= kill || guardBack <= kill))
                failures.add("cancel lookout after fast clear");
            if (scene == Raid.PAIRED && (support < 0 || watched < support || watched >= kill || guardBack <= watched))
                failures.add("lookout");
            if (scene == Raid.SCOUT && (scout < 0 || sight <= scout || sight > scout + 6 * 20 || walked < 3
                    || confirmed <= sight || arrived <= scout || invade < arrived || invade < confirmed
                    || clear < invade || hit <= clear || premature))
                failures.add("hidden garden scouting");
        }
    }

    private void setupAmbush(boolean walkIn) {
        entering = walkIn;
        approach = ambush = contact = -1;
        resetSeats();
        setWave(false);
        place(human, -22.5, 20.5);
        place(hero("rivet"), -14.5, 12.5);
        place(bot, entering ? -48.5 : -51.5, entering ? 5.5 : 6.5);
        place(runner, entering ? -63.5 : -60.5, 5.5);
        suite.check((VisionSystem.brushAt(bot.position()) == null) == entering, "ambush starting side");
        place(hero("hanze"), 115.5, -38.5);
        place(hero("qinuo"), 112.5, -39.5);
        runnerHealth = runner.getHealth();
        // Only the opposing passer-by has a scripted walking input. It cannot attack or move the tested seat.
        AiMatchRuntime.setController(runner.getUUID(), (p, slot, motion, actions, now) -> {
            if (p.getX() < -49) motion.submitMove(new AiMotionController.MoveInput(1, 0, false, false, false), now);
        });
        planner = startBrain(bot);
    }

    private void ambush(int i) {
        observe(entering ? "walk_in" : "ambush", i);
        var plan = planner.lastPlan();
        if (plan.directive() == AiMacroPlanner.Directive.BRUSH_AMBUSH) {
            if (approach < 0 && VisionSystem.brushAt(bot.position()) == null) approach = i;
            if (ambush < 0 && planner.holdingBrush() && "west_fork".equals(VisionSystem.brushAt(bot.position()))
                    && !VisionSystem.canSee(runner, bot)) ambush = i;
        }
        if (contact < 0 && runner.getHealth() < runnerHealth) contact = i;
        if (i + 1 == AMBUSH_TICKS) {
            Myriad.LOGGER.info("[jungle-ambush] walk_in={} approach={} concealed={} contact={} damage={} actions={} fell={} end={}",
                    entering, approach, ambush, contact, runnerHealth - runner.getHealth(), attacks(), fell, bot.position());
            if (ambush < 0 || contact <= ambush || attacks() == 0 || fell
                    || entering && (approach < 0 || approach >= ambush)) failures.add(entering ? "enter brush" : "brush ambush");
        }
    }

    private int attacks() {
        var actions = AiMatchTelemetry.actions(bot.getUUID());
        return actions.basics() + actions.skills() - before.basics() - before.skills();
    }

    private void observe(String scene, int i) {
        var plan = planner.lastPlan();
        fell |= bot.getY() < 78 || !bot.isAlive() || HeroRespawnSystem.isWaiting(bot);
        if (i % 80 == 0 || (!lastReason.equals(plan.reason()) && (tick >= ALL_RAIDS || back < 0))) {
            Myriad.LOGGER.info("[jungle-step] {} t={} at={} order={} goal={} reason={} enemy={} hp={} raid={}",
                    scene, i, bot.position(), plan.directive(), plan.goal(), plan.reason(), runner.position(), bot.getHealth(),
                    AiTeamCoordinator.raidReason(Faction.GUARDIAN));
            if (plan.reason().equals("leave_invasion")) {
                var frame = brain.reactionBuffer().latestAvailable();
                Myriad.LOGGER.info("[raid-exit] t={} enemies={} alive={} camp={} queued={} observed={}", i,
                        frame.enemyCues().stream().filter(e -> e.alive() && e.visibleToTeam()).count(),
                        frame.arena().aliveEnemyHeroCount(), frame.camps().stream()
                                .filter(c -> gardenPair(c.spawnPointId())).map(c -> c.alive() ? "live" : c.unscouted() ? "fog" : "empty").toList(),
                        AiTeamCoordinator.latestFor(Faction.GUARDIAN).computedTick(), frame.tick());
            }
            lastReason = plan.reason();
        }
    }

    /** Paired checks share the same imported world. Only the lane holder changes
     * between pressure, missing pressure and a retreat during the approach. */
    public static void interception(GameTestHelper helper) {
        if (System.getProperty("myriad.aiMapRun") == null) {
            var lane = new JointPlanner.Bid(JointPlanner.Job.LINE, "front", 0, 0, 0, 0, 300, 0, 0, 1, false);
            var camp = new JointPlanner.Bid(JointPlanner.Job.CAMP, "wild", 5, 0, 20, 5, 300, 70, 0, 1, false);
            var cut = new JointPlanner.Bid(JointPlanner.Job.INTERCEPT, "intercept", 23, 0, 0, 0, 80, 180, 20, .9, false);
            var w = new JointPlanner.Window(200, 800, 80, 100, 120, 0, 0, 0, 1, .25);
            var result = JointPlanner.solve(w, List.of(List.of(lane, camp), List.of(lane, cut),
                    List.of(lane, cut)), 8, JointPlanner.RULES, new int[]{-1, 0, 0});
            var pick = result.winner().orders();
            helper.assertTrue(pick.getFirst().equals(lane) && pick.stream().filter(cut::equals).count() == 1,
                    "one cutter, its anchor cannot also clear a camp");
            helper.succeed();
            return;
        }
        var test = new AiJungleTacticsChecks(helper);
        try {
            test.start(true);
        } catch (Exception | AssertionError ex) {
            test.fail(ex);
        }
    }

    private enum Angle { SIDE, NO_PIN, WITHDRAW, PASS, AWAY, OUTMATCHED, BACKUP }
    private static final int PERIOD = 180;
    private int firstCut, release, firstHit, waitStart, aborted;
    private double minDot;
    private Vec3 pinStart;
    private boolean wasHidden;
    private double closestLeader;

    private void angle(int step, boolean cloud) throws Exception {
        var scene = Angle.values()[step / PERIOD];
        int i = step % PERIOD;
        boolean brush = scene == Angle.PASS || scene == Angle.AWAY;
        boolean leader = scene == Angle.OUTMATCHED || scene == Angle.BACKUP;
        if (i == 0) {
            suite.clock(gm.getMatchStartTime() + 90 * 20L + step);
            resetSeats();
            if (lane == null) lane = LaneSystem.snapshot();
            setWave(false);
            for (var idle : List.of(hero("hanze"), hero("qinuo"), guard)) {
                var base = LaneSystem.orderedPath(LaneSystem.Lane.MID, gm.factionOf(idle)).getFirst();
                idle.snapTo(Vec3.atBottomCenterOf(base), 0, 0);
            }
            if (brush) {
                var patch = VisionSystem.brushInfos().stream().filter(b -> b.id().equals(cloud ? "w_s_inner" : "west_fork"))
                        .findFirst().orElseThrow();
                Vec3 centre = AiObservation.Scouting.ground(patch);
                var approach = cloud ? new Vec3(0, 0, 1) : new Vec3(1, 0, 0);
                at(bot, centre.add(approach.scale(4)));
                at(runner, centre.subtract(approach.scale(11)));
                at(human, centre.subtract(approach.scale(17)));
                if (cloud) runner.snapTo(runner.position(), 0, 0);
                AiMatchRuntime.setController(runner.getUUID(), (p, slot, motion, actions, now) -> {
                    double direction = scene == Angle.PASS ? 1 : -1;
                    if (p.position().subtract(centre).dot(approach) < -.7)
                        motion.submitMove(new AiMotionController.MoveInput((float) direction, 0, false, false, false), now);
                });
            } else {
                if (leader) {
                    var d = PlayerDataProvider.get(runner);
                    d.setLevel(12);
                    FirstGroupGrowth.initialize(runner, d);
                    runner.setHealth(runner.getMaxHealth());
                }
                at(runner, new Vec3(1.5, 81, .5));
                at(bot, new Vec3(-8.5, 81, 5.5));
                at(human, new Vec3(scene == Angle.NO_PIN || scene == Angle.OUTMATCHED ? -34.5 : -4.5, 81, .5));
            }
            pinStart = human.position();
            runnerHealth = runner.getHealth();
            firstCut = release = firstHit = waitStart = aborted = -1;
            minDot = 1;
            wasHidden = false;
            closestLeader = Double.POSITIVE_INFINITY;
            planner = startBrain(bot);
        }
        if (leader && i > 12) closestLeader = Math.min(closestLeader, bot.distanceTo(runner));
        if (scene == Angle.WITHDRAW && i == 22) at(human, new Vec3(-34.5, 81, .5));
        var plan = planner.lastPlan();
        if (firstCut < 0 && plan.directive() == AiMacroPlanner.Directive.INTERCEPT) firstCut = i;
        if (release < 0 && plan.reason().equals("intercept_contact")) release = i;
        if (firstCut >= 0 && i > 22 && aborted < 0 && plan.directive() != AiMacroPlanner.Directive.INTERCEPT
                && release < 0) aborted = i;
        if (planner.holdingBrush() && !VisionSystem.canSee(runner, bot)) {
            if (waitStart < 0) waitStart = i;
            wasHidden = true;
        }
        if (runner.getHealth() < runnerHealth && firstHit < 0) {
            firstHit = i;
            minDot = bot.position().subtract(runner.position()).multiply(1,0,1).normalize()
                    .dot(pinStart.subtract(runner.position()).multiply(1,0,1).normalize());
        }
        if (i + 1 == PERIOD) {
            boolean ok = switch (scene) {
                case SIDE -> firstCut >= 0 && release > firstCut && firstHit >= release && minDot <= .5;
                case NO_PIN -> firstCut < 0;
                case WITHDRAW -> firstCut >= 0 && firstCut < 22 && aborted >= 22 && aborted < 48 && release < 0;
                case PASS -> wasHidden && waitStart > 0 && firstHit > waitStart;
                case AWAY -> !wasHidden;
                case OUTMATCHED -> firstCut < 0 && firstHit > 0 && bot.distanceTo(runner) > 8 && closestLeader > 5;
                case BACKUP -> firstHit > 0 && firstHit < 80;
            };
            Myriad.LOGGER.info("[angle] scenario={} ok={} start={} wait={} contact={} hit={} cosine={} cancel={} end={}",
                    scene, ok, firstCut, waitStart, release, firstHit, minDot, aborted, plan.reason());
            if (leader) Myriad.LOGGER.info("[trade] scenario={} closest={} last={} firstHit={}",
                    scene, closestLeader, bot.distanceTo(runner), firstHit);
            if (!ok) failures.add(scene.name());
        }
    }

    private void at(ServerPlayer p, Vec3 proposed) {
        var grid = com.myriad.game.ai.engine.AiArenaNavGrid.active();
        Vec3 pos = grid == null ? proposed : grid.snapToWalkable(proposed);
        CombatChunks.prepare(level, BlockPos.containing(pos));
        p.snapTo(pos, -90, 0);
        p.setDeltaMovement(Vec3.ZERO);
        p.setOnGround(true);
        suite.check(level.noCollision(p, p.getBoundingBox()), "free test cell " + pos);
    }

    private void cleanup() {
        AiLobbyManager.setRngForTest(null);
        AiLobbyManager.setSoloModeOverrideForTest(null);
        AiMatchRuntime.setDefaultControllerFactory(null);
        gm.resetToLobby(suite.server, false);
        suite.removePlayers();
    }

    private void fail(Throwable error) {
        Myriad.LOGGER.error("AI jungle tactics test failed", error);
        cleanup();
        helper.fail(error.toString());
    }
}
