package com.myriad.game.match;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.myriad.Myriad;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.LastHitEstimate;
import com.myriad.game.BaseRules;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiMatchTelemetry;
import com.myriad.game.ai.AiSeatController;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import com.myriad.game.ai.engine.AiPerceptionBuilder;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.tactics.AiBrainFactory;
import com.myriad.game.ai.tactics.AiMacroPlanner;
import com.myriad.game.ai.tactics.AiMacroPlanner.Directive;
import com.myriad.game.ai.tactics.AiProgressionManager;
import com.myriad.game.ai.tactics.AiTeamCoordinator;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lobby.AiLobbyConfig;
import com.myriad.game.lobby.AiLobbyManager;
import com.myriad.game.signal.TeamSignalKind;
import com.myriad.game.signal.TeamSignals;
import com.myriad.network.payload.AiLobbyActionPayload;
import com.myriad.network.payload.TeamSignalRequest;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.Random;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Short controlled encounters on the imported Cherry 3v3 layout, through solo draft,
 * production seat ticks, navigation, action gateway and server-authoritative damage. */
public final class AiFrontlineChecks {
    private enum Scene {
        RESCUE, MOVING, RISKY, BOT, NORMAL,
        CRAB, OPPOSITE, ALONE, RALLY, COVERED, UNGUARDED, WOUNDED,
        DEFEND, POKE, SIEGE, LOCK, FARM, PRESSURE
    }

    private static final Scene[] SCENES = Scene.values();
    private static final int LENGTH = 105;
    private static final int TICKS = SCENES.length * LENGTH + 30; // Follow the final exit past the initial commitment.
    private final GameTestHelper helper;
    private final ArenaFixtureChecks.Suite suite;
    private final ServerLevel level;
    private final GameManager gm = GameManager.get();
    private final ServerPlayer human;
    private final List<Scene> failures = new ArrayList<>();
    private JsonObject initial, monsters;
    private Scene scene;
    // Include turns around the two sides of the industrial ramp, both clears and the return.
    // Keep the order deadline at tick 95. A detour around the far side
    // of the ramp may also be followed by an eight-second defensive recall.
    private static final int TRIP = 820, NORMAL_TRIP = 640, ALARM_TRIP = 360;
    private List<Mob> scouts;
    private boolean failedWing, wingReward;
    private int wingTick, assigned, firstHit, firstKill, returned, alarm, startLevel, wingGold;
    private final Set<UUID> clearedScouts = new java.util.HashSet<>();
    private int lastKill, paidScouts;
    private static final int GARDEN_TRIP = 970;
    private int gardenTick;
    private Mob jade;
    private Directive lastWingOrder;
    private WingTrace wingTrace;
    private double furthest;
    private AiHeroPlayer bot, buddy, enemy;
    private ServerPlayer runner;
    private AiTacticalBrain brain;
    private AiMatchTelemetry.Actions actions;
    private Mob target;
    private Vec3 origin, exposedAt;
    private Vec3 crab;
    private List<BlockPos> scoutPoints;
    private int passageTick;
    private BridgePassage passage;
    private float initialHp, contactHp;
    private int tick, peel, retreat, firstRetreat, attacksAtContact, firstChange, startXp, startGold;
    private String change;
    private double shift;
    private int finishingTick, shots, sharedGold, sharedXp;
    private boolean executable;

    private AiFrontlineChecks(GameTestHelper helper) {
        this.helper = helper;
        suite = new ArenaFixtureChecks.Suite(helper.getLevel().getServer());
        level = suite.server.overworld();
        human = suite.player(71);
    }

    public static void run(GameTestHelper helper) {
        AiStrategyChecks.frontline(helper);
        if (System.getProperty("myriad.aiMapRun") == null) {
            Myriad.LOGGER.info("[frontline] synthetic decisions only, no imported map");
            helper.succeed();
            return;
        }
        var test = new AiFrontlineChecks(helper);
        try {
            test.start();
        } catch (Exception | AssertionError ex) {
            test.fail(ex);
        }
    }

    // Keep build, reaction and movement rolls fixed without changing live match IDs.
    private static AiTacticalBrain controller(MatchSeat seat) {
        var seeded = new MatchSeat(new UUID(1, 71), seat.seatIndex(), seat.type(), seat.playerId(), seat.profileName(),
                seat.displayName(), seat.faction(), seat.lockedCharacterId(), seat.difficulty(), seat.statAssist(),
                seat.pinnedCharacterId());
        return (AiTacticalBrain) AiBrainFactory.createWithBuild(seeded, false);
    }

    private void start() throws Exception {
        suite.command("myriad mod on");
        suite.command("myriad arena 3v3");
        AiMapFixture.verify(suite, System.getProperty("myriad.aiMapRun", ""), System.getProperty("myriad.aiScenario"));
        AiLobbyManager.setSoloModeOverrideForTest(true);
        AiLobbyManager.setRngForTest(new Random(71));
        AiMatchRuntime.setDefaultControllerFactory(AiFrontlineChecks::controller);
        var cfg = AiLobbyConfig.defaults().setGlobalDifficulty(AiDifficulty.HARD)
                .setSlotPinnedRole(1, "chixiao").setSlotPinnedRole(2, "rivet").setSlotDifficulty(2, AiDifficulty.NORMAL)
                .setSlotPinnedRole(3, "luoxia").setSlotPinnedRole(4, "hanze").setSlotDifficulty(4, AiDifficulty.NORMAL)
                .setSlotPinnedRole(5, "qinuo");
        suite.receive(human, new AiLobbyActionPayload("solo_start", 0L, "", cfg.toJsonString()));
        suite.check(gm.getPhase() == GameManager.Phase.PICKING && gm.factionOf(human) == Faction.GUARDIAN, "solo draft");
        var points = MonsterManager.spawnPointInfos();
        var island = points.stream().filter(p -> p.typeId().equals(MonsterType.CHERRY_RIFT_CRAB.getId()))
                .findFirst().orElseThrow().pos();
        crab = Vec3.atBottomCenterOf(island);
        boolean dualBridge = island.getX() == 29 && island.getZ() == 46;
        scoutPoints = points.stream().filter(p -> p.typeId().equals(MonsterType.CHERRY_SCOUT_BOT.getId()))
                .map(MonsterManager.SpawnPointInfo::pos).toList();
        for (var point : List.of(new BlockPos(-114, 81, 35), new BlockPos(46, 83, -35), island,
                new BlockPos(0, 81, 0), new BlockPos(-123, 85, 35))) CombatChunks.prepare(level, point);
        helper.startSequence().thenWaitUntil(() -> {
            if (human.getUUID().equals(gm.queueCurrentPicker())) suite.lobby(human, "lock", "qingluo");
            helper.assertTrue(gm.getPhase() == GameManager.Phase.PLAYING, "waiting for the draft");
        }).thenExecuteFor(TRIP + ALARM_TRIP + (dualBridge ? NORMAL_TRIP + ALARM_TRIP : 0), () -> {
            try {
                if (wingTick == 0) initialize();
                wing();
            } catch (Exception | AssertionError ex) {
                fail(ex);
            }
        }).thenExecuteFor(dualBridge ? 2 * GARDEN_TRIP : 0, () -> {
            try {
                garden();
            } catch (Exception | AssertionError ex) {
                fail(ex);
            }
        }).thenExecuteFor(TICKS, () -> {
            try {
                if (tick == 0) {
                    suite.clock(gm.getMatchStartTime() + GameManager.combatTempo().firstSpawnTicks(MonsterType.CHERRY_RIFT_CRAB) + 1);
                    MonsterManager.tick(level);
                    monsters = MonsterManager.snapshot();
                }
                advance();
            } catch (Exception | AssertionError ex) {
                fail(ex);
            }
        }).thenExecuteFor(BridgePassage.DURATION * (dualBridge ? BridgePassage.TRIPS : 0), () -> {
            try {
                passage();
            } catch (Exception | AssertionError ex) {
                fail(ex);
            }
        }).thenExecute(() -> {
            cleanup();
            helper.assertTrue(!failedWing, "covered lane rotation or emergency return failed");
            helper.assertTrue(failures.isEmpty(), "frontline scenarios failed " + failures);
            helper.succeed();
        });
    }

    private AiHeroPlayer hero(String role) {
        return AiMatchRuntime.aiPlayers().stream().filter(p -> role.equals(
                AiMatchRuntime.seat(p.getUUID()).lockedCharacterId())).findFirst().orElseThrow();
    }

    private void initialize() throws Exception {
        enemy = hero("luoxia");
        for (var p : AiMatchRuntime.aiPlayers()) AiMatchRuntime.setController(p.getUUID(), AiSeatController.IDLE);
        suite.clock(gm.getMatchStartTime() + GameManager.combatTempo().firstWaveTicks());
        LaneSystem.tick(level);
        initial = LaneSystem.snapshot();
        suite.clock(gm.getMatchStartTime() + 90 * 20L);
        MonsterManager.tick(level);
        monsters = MonsterManager.snapshot();
    }

    private void place(ServerPlayer p, Vec3 pos) {
        if (p instanceof AiHeroPlayer ai) ai.motion().clearLifeState();
        p.snapTo(pos, -90, 0);
        p.setDeltaMovement(Vec3.ZERO);
        p.setOnGround(true);
    }

    private JsonObject minion(Faction side, Vec3 pos, int index) {
        var row = initial.getAsJsonArray("units").asList().stream().map(v -> v.getAsJsonObject())
                .filter(r -> r.get("kind").getAsString().equals("MELEE") && r.get("faction").getAsString().equals(side.getName()))
                .findFirst().orElseThrow().deepCopy();
        row.addProperty("waypointIndex", index);
        row.add("position", MatchProgress.JSON.toJsonTree(pos));
        return row;
    }

    private void resetSeats(boolean wing) {
        TeamSignals.clear();
        AiTeamCoordinator.clearGlobal();
        if (bot != null) AiMatchRuntime.setController(bot.getUUID(), AiSeatController.IDLE);
        for (var seat : AiMatchRuntime.seats()) {
            var p = AiMatchRuntime.resolveHero(suite.server, seat.playerId());
            AbilityRuntime.clear(p);
            BaseRules.logout(p);
            var data = PlayerDataProvider.get(p);
            data.clearSkillCooldowns();
            data.setBuff("g1_stun", 0);
            data.setLevel(wing ? 3 : 6);
            data.refundAllSkillPointsForTraining();
            FirstGroupGrowth.initialize(p, data);
            var build = AiProgressionManager.buildFor(CharacterType.byId(seat.lockedCharacterId()), false);
            int rank = wing ? 1 : 2;
            data.setSkillLevel(build.passiveId(), rank);
            data.setSkillLevel(build.normal1Id(), rank);
            data.setSkillLevel(build.normal2Id(), rank);
            data.setSkillLevel(build.majorId(), rank);
            data.setSkillPoints(0);
            data.setMana((float) p.getAttributeValue(ModAttributes.MAX_MANA));
            p.setHealth(p.getMaxHealth());
            p.damageCooldownTime = 0;
            if (!wing && (isDefense() || isCrab() || scene == Scene.FARM)) {
                for (var skill : List.of(build.normal1Id(), build.normal2Id(), build.majorId())) data.setCooldown(skill, 145);
            }
            place(p, seat.faction() == Faction.GUARDIAN ? new Vec3(-75.5, 81, 41.5) : new Vec3(75.5, 81, -40.5));
        }
    }

    private boolean isRescue() {
        return switch (scene) {
            case RESCUE, MOVING, RISKY, BOT, NORMAL -> true;
            default -> false;
        };
    }

    private boolean isCrab() {
        return switch (scene) {
            case CRAB, OPPOSITE, ALONE, RALLY, COVERED, UNGUARDED, WOUNDED -> true;
            default -> false;
        };
    }

    private boolean isDefense() { return scene == Scene.DEFEND || scene == Scene.POKE; }

    private void setup() throws Exception {
        resetSeats(false);
        bot = hero(scene == Scene.FARM ? "qinuo" : scene == Scene.NORMAL ? "rivet" : "chixiao");
        buddy = hero(scene == Scene.NORMAL ? "chixiao" : "rivet");
        var lane = initial.deepCopy();
        lane.addProperty("active", false);
        var units = new JsonArray();
        for (var v : initial.getAsJsonArray("units")) {
            var kind = v.getAsJsonObject().get("kind").getAsString();
            if (kind.equals("CRYSTAL") || kind.equals("TOWER") && (!isDefense()
                    || v.getAsJsonObject().get("faction").getAsString().equals(Faction.DESTRUCTION.getName()))) {
                units.add(v.deepCopy());
            }
        }
        lane.add("units", units);
        target = null;
        runner = scene == Scene.BOT ? buddy : human;
        if (isRescue()) {
            origin = scene == Scene.NORMAL ? new Vec3(-3.5, 81, 3.5) : new Vec3(-4.5, 81, 4.5);
            place(runner, new Vec3(.5, 81, .5));
            place(enemy, new Vec3(2.5, 81, -1.5));
            if (scene == Scene.RISKY) {
                place(hero("hanze"), new Vec3(4.5, 81, -4.5));
                place(hero("qinuo"), new Vec3(1.5, 81, 2.5));
            }
            if (runner != human) place(human, new Vec3(-9.5, 81, 8.5));
            suite.check(TeamSignals.request(human, new TeamSignalRequest(TeamSignalKind.RETREAT.ordinal(),
                    runner.getEyePosition().add(0, 0, .2))), "retreat ping");
            if (scene != Scene.MOVING) PlayerDataProvider.get(runner).setBuff("g1_stun", 40);
        } else if (isCrab()) {
            MonsterManager.restore(level, monsters.deepCopy());
            origin = crab.add(-4, 0, -1);
            place(human, crab.add(-17, 0, 0));
            if (scene == Scene.COVERED) place(buddy, new Vec3(-52.5, 81, 41.5));
            target = level.getEntitiesOfClass(Mob.class, AABB.ofSize(crab, 15, 15, 15),
                    m -> MonsterManager.typeOf(m) == MonsterType.CHERRY_RIFT_CRAB).getFirst();
        } else if (isDefense()) {
            origin = new Vec3(-116.5, 84, 35.5);
            place(enemy, new Vec3(-104.5, 81, 36.5));
            if (scene == Scene.DEFEND) {
                units.add(minion(Faction.DESTRUCTION, new Vec3(-113.5, 81, 38.5), 10));
                units.add(minion(Faction.DESTRUCTION, new Vec3(-114.5, 81, 36.5), 10));
            }
        } else if (scene == Scene.FARM) {
            origin = new Vec3(4.5, 81, .5);
            var cannon = minion(Faction.GUARDIAN, new Vec3(-3.5, 81, .5), 6);
            cannon.addProperty("kind", "SIEGE");
            cannon.addProperty("maxHealth", 2000);
            cannon.addProperty("health", 190);
            units.add(cannon);
            place(enemy, new Vec3(-3.5, 81, 18.5));
            startXp = PlayerDataProvider.get(enemy).getXp();
            startGold = PlayerDataProvider.get(enemy).getGold();
        } else {
            origin = new Vec3(41.5, 81, -34.5);
            if (scene != Scene.LOCK) {
                for (int i = 0; i < 3; i++) {
                    var escort = minion(Faction.GUARDIAN, new Vec3(44.5 + i, 81, -40.5), 8);
                    escort.addProperty("attackRecovery", -LENGTH * 2); // Isolate the hero's tower damage.
                    units.add(escort);
                }
            }
        }
        LaneSystem.restore(level, lane);
        if (scene == Scene.DEFEND) target = suite.units("MELEE", Faction.DESTRUCTION).getFirst();
        if (scene == Scene.FARM) target = suite.units("SIEGE", Faction.GUARDIAN).getFirst();
        if (!isRescue() && !isCrab() && !isDefense() && scene != Scene.FARM) {
            target = suite.units("TOWER", Faction.DESTRUCTION).stream().filter(p -> p.getX() < 55).findFirst().orElseThrow();
        }
        place(bot, origin);
        brain = controller(AiMatchRuntime.seat(bot.getUUID()));
        if (scene == Scene.FARM) {
            var frame = AiPerceptionBuilder.observe(level, bot, AiMatchRuntime.seat(bot.getUUID()), level.getGameTime());
            executable = frame.objectives().stream().filter(obj -> target.getUUID().equals(obj.id())).findFirst()
                    .orElseThrow().lastHit();
            suite.check(executable == (hp() <= LastHitEstimate.damage(bot, target)), "local last-hit indicator");
        }
        AiMatchRuntime.setController(bot.getUUID(), brain);
        actions = AiMatchTelemetry.actions(bot.getUUID());
        initialHp = hp();
        peel = retreat = attacksAtContact = 0;
        firstRetreat = firstChange = -1;
        change = "-";
        shift = 0;
        finishingTick = -1;
    }

    private float hp() {
        return target == null ? enemy.getHealth() : isCrab() ? MonsterManager.modHealth(target) : LaneSystem.health(target);
    }

    private void advance() throws Exception {
        int i = tick - Math.min(SCENES.length - 1, tick / LENGTH) * LENGTH;
        if (i == 0) {
            scene = SCENES[tick / LENGTH];
            setup();
        }
        tick++;
        if (isRescue() && (i >= 40 || scene == Scene.MOVING) && i < 78) {
            if (i == 40) PlayerDataProvider.get(runner).setBuff("g1_stun", 0);
            runner.setPos(runner.position().add(-.205, 0, .18));
        }
        if (isCrab()) approach(i);
        if (i == 27) {
            exposedAt = bot.position();
            if (scene == Scene.PRESSURE) place(enemy, new Vec3(38.5, 81, -28.5));
        }
        // Controlled poke, only in range with sight. The tower keeps its own aggro and damage.
        if ((scene == Scene.PRESSURE || scene == Scene.POKE) && i >= 27 && i % 12 == 3
                && enemy.distanceTo(bot) < 16 && enemy.hasLineOfSight(bot)) {
            DamageCalc.dealBasicDamage(enemy, bot, bot.getMaxHealth() * .065f, DamageCalc.Kind.TRUE);
        }
        var act = AiMatchTelemetry.actions(bot.getUUID());
        var micro = brain.lastMicroDecision();
        var macro = (AiMacroPlanner) brain.macroAdvisor();
        int attacks = act.basics() - actions.basics();
        if (micro != null) {
            if (micro.stance() == Stance.PEEL_ALLY && runner.getUUID().equals(micro.protectAllyId())) peel++;
            if (micro.stance() == Stance.RETREAT) {
                if (firstRetreat == -1) firstRetreat = i;
                retreat++;
            }
        }
        if (i > 27 && i < 40) shift = Math.max(shift, bot.position().distanceTo(exposedAt));
        if (scene == Scene.FARM && finishingTick == -1) {
            var shared = PlayerDataProvider.get(enemy);
            if (!target.isAlive()) {
                finishingTick = i;
                shots = attacks;
                sharedXp = shared.getXp() - startXp;
                sharedGold = shared.getGold() - startGold;
            }
            startGold = shared.getGold();
            startXp = shared.getXp();
        }
        if (i == 48) {
            attacksAtContact = attacks;
            contactHp = hp();
        }
        if (isCrab() && i >= 25 && firstChange == -1 && macro.lastPlan().directive() != Directive.CONTEST_CRAB) {
            firstChange = i;
            change = macro.lastPlan().reason();
        }
        if (scene == Scene.PRESSURE ? tick == TICKS : i == LENGTH - 1) {
            var plan = macro.lastPlan();
            float life = bot.getHealth() / bot.getMaxHealth();
            float damage = initialHp - hp();
            int skills = act.skills() - actions.skills();
            boolean together = bot.getX() < origin.x - 2 && runner.getX() < -6 && bot.distanceTo(runner) < 8;
            boolean ok = switch (scene) {
                case RESCUE, BOT, NORMAL -> peel > 0 && damage > 0 && firstRetreat > 0 && firstRetreat <= 55
                        && retreat >= 30 && together;
                case MOVING, RISKY -> peel == 0 && retreat > 40 && together;
                case CRAB, OPPOSITE, ALONE, RALLY, COVERED -> attacksAtContact > 0 && attacks > attacksAtContact
                        && damage > 0 && hp() < contactHp && firstChange == -1 && bot.distanceTo(target) < 6;
                case WOUNDED -> firstChange >= 48 && retreat >= 20 && bot.distanceTo(target) > 9;
                case UNGUARDED -> firstChange >= 48 && plan.directive() != Directive.CONTEST_CRAB
                        && bot.distanceToSqr(crab) > 9.5 * 9.5;
                case DEFEND -> attacks >= 2 && damage > 0 && life > .5;
                case POKE -> firstRetreat >= 27 && bot.getY() >= 84 && bot.distanceTo(enemy) > 16 && life > .60;
                case SIEGE -> attacks >= 2 && damage > 0 && life > .90;
                case LOCK -> damage == 0 && retreat > 0 && bot.distanceTo(target) > 16;
                case PRESSURE -> damage > 0 && attacks > 0 && shift > .45 && retreat >= 25 && bot.distanceTo(target) > 16
                        && bot.distanceTo(enemy) > 16 && life > .50;
                case FARM -> finishingTick > 0 && shots > 0 && (!executable || shots == 1);
            };
            if (!ok) failures.add(scene);
            Myriad.LOGGER.info("[frontline] {} ok={} pos={} life={} damage={} basics={} skills={} peel={} retreat={}/{} "
                            + "shift={} contact={}/{} break={}/{} final={}", scene, ok, bot.position(), life, damage,
                    attacks, skills, peel, firstRetreat, retreat, shift, attacksAtContact, contactHp, firstChange,
                    change, plan.reason());
            if (scene == Scene.FARM) Myriad.LOGGER.info("[frontline-share] t={} shots={} xp={} gold={}",
                    finishingTick, shots, sharedXp, sharedGold);
        }
    }

    private void approach(int i) throws Exception {
        if (scene != Scene.ALONE && i >= 25 && i <= 45) {
            double x = scene == Scene.OPPOSITE ? 4 : -4;
            place(human, crab.add(-17 + (x + 17) * (i - 24) / 21.0, 0, 0));
        }
        if (i != 48) return;
        if (scene == Scene.RALLY) {
            suite.check(TeamSignals.request(human, new TeamSignalRequest(TeamSignalKind.GATHER.ordinal(),
                    crab.add(0, 1, 0))), "gather");
        }
        if (scene == Scene.WOUNDED) bot.setHealth(.22f * bot.getMaxHealth());
        if (scene == Scene.COVERED || scene == Scene.UNGUARDED) {
            var lane = LaneSystem.snapshot();
            for (int z = 0; z < 2; z++) {
                lane.getAsJsonArray("units").add(minion(Faction.DESTRUCTION, new Vec3(-41.5 + z, 81, 41.5), 9));
            }
            LaneSystem.restore(level, lane);
        }
    }

    /** Observe each run independently. A closed path can be deliberate kiting, so log it without grading it. */
    private static final class WingTrace {
        private Vec3 first, previous;
        private double distance;
        private UUID focusId;
        private int focusTick, switches, stuckTicks, loops;

        void sample(int tick, Vec3 pos, AiTacticalBrain brain) {
            var micro = brain.lastMicroDecision();
            var focus = micro == null ? null : brain.reactionBuffer().trackedEnemy(micro.focusEnemyId());
            if (focus != null && focus.isCurrentlyVisible() && focus.hasLineOfSight) {
                if (focusId != null && tick - focusTick <= 20 && !focusId.equals(focus.id)) switches++;
                focusId = focus.id;
                focusTick = tick;
            }
            if (brain.navigator().stuckStage() >= 2) stuckTicks++;
            if (previous != null) distance += Math.hypot(pos.x - previous.x, pos.z - previous.z);
            previous = pos;
            if (tick % 40 == 0) {
                if (first != null && distance >= 4 && Math.hypot(pos.x - first.x, pos.z - first.z) <= 1) {
                    loops++;
                    Myriad.LOGGER.info("[wing-loop] ticks={}..{} from={} to={} distance={}",
                            tick - 40, tick, first, pos, distance);
                }
                first = pos;
                distance = 0;
            }
        }
    }

    // Mirror the fixture around the centre of block (0,0), never the actual map or navigation.
    private static Vec3 wingPoint(boolean east, double x, double z) {
        return east ? new Vec3(1 - x, 81, 1 - z) : new Vec3(x, 81, z);
    }

    /** Two teammates cover the outer tower. Repeat with a high-ground alarm.
     * The eastern NORMAL seat starts after both western HARD trips, well past the opening. */
    private void wing() throws Exception {
        boolean east = wingTick >= TRIP + ALARM_TRIP;
        int duration = east ? NORMAL_TRIP : TRIP;
        int phase = wingTick++ - (east ? TRIP + ALARM_TRIP : 0);
        boolean emergency = phase >= duration;
        int i = emergency ? phase - duration : phase;
        int last = (emergency ? ALARM_TRIP : duration) - 1;
        var threat = east ? Faction.GUARDIAN : Faction.DESTRUCTION;
        var difficulty = east ? AiDifficulty.NORMAL : AiDifficulty.HARD;
        if (i == 0) {
            resetSeats(true);
            bot = hero(east ? "hanze" : "chixiao");
            buddy = hero(east ? "qinuo" : "rivet");
            var seat = AiMatchRuntime.seat(bot.getUUID());
            suite.check(seat.difficulty() == difficulty && seat.faction() == (east ? Faction.DESTRUCTION : Faction.GUARDIAN),
                    "wing seat");
            long elapsed = gm.getMatchElapsedTicks(level.getGameTime());
            suite.check(elapsed > 75 * 20L && elapsed > GameManager.combatTempo().firstWaveTicks(), "post-opening trip");
            var lane = initial.deepCopy();
            lane.addProperty("active", false);
            var units = new JsonArray();
            for (var row : initial.getAsJsonArray("units")) {
                String kind = row.getAsJsonObject().get("kind").getAsString();
                if (kind.equals("TOWER") || kind.equals("CRYSTAL")) units.add(row.deepCopy());
            }
            for (int n = 0; n < 2; n++) units.add(minion(threat, wingPoint(east, -36.5 + n, 41.5), 9));
            lane.add("units", units);
            LaneSystem.restore(level, lane);
            var points = scoutPoints.stream().filter(p -> east ? p.getX() > 0 : p.getX() < 0).toList();
            suite.check(points.size() == 2, "industrial scouting camp " + seat.faction());
            for (var pos : points) CombatChunks.prepare(level, pos);
            MonsterManager.restore(level, monsters.deepCopy());
            scouts = level.getEntitiesOfClass(Mob.class, new AABB(points.getFirst()).minmax(
                    new AABB(points.getLast())).inflate(4),
                    p -> MonsterManager.typeOf(p) == MonsterType.CHERRY_SCOUT_BOT);
            suite.check(scouts.size() == 2, "both scouts present " + seat.faction());
            place(east ? hero("luoxia") : human, wingPoint(east, -44.5, 41.5));
            place(buddy, wingPoint(east, -48.5, 42.5));
            place(bot, wingPoint(east, -60.5, 41.5));
            brain = controller(seat);
            AiMatchRuntime.setController(bot.getUUID(), brain);
            actions = AiMatchTelemetry.actions(bot.getUUID());
            wingReward = false;
            clearedScouts.clear();
            lastKill = -1;
            paidScouts = 0;
            assigned = firstHit = firstKill = returned = alarm = -1;
            wingGold = 0;
            furthest = 0;
            wingTrace = new WingTrace();
            lastWingOrder = null;
            var roster = AiMatchRuntime.seats().stream().map(member -> member.faction() + "/" +
                    member.lockedCharacterId() + "/" + member.difficulty()).toList();
            Myriad.LOGGER.info("[wing-start] scenario={} run={} seed=71 roster={} emergency={} ticks=0..{} "
                            + "start={} hp={} level={} xp={} camps={} tier={} faction={} elapsed={}",
                    System.getProperty("myriad.aiScenario"), System.getProperty("myriad.aiMapRun"), roster,
                    emergency, last, bot.position(), bot.getHealth(),
                    PlayerDataProvider.get(bot).getLevel(), PlayerDataProvider.get(bot).getXp(), points,
                    difficulty, seat.faction(), elapsed);
        }
        // The tower can erase the first escort before the ten-second farm
        // cooldown expires. Renew pressure to test a continuing emergency,
        // not a perfectly legal second rotation after the first return.
        if (emergency && (i == 65 || i == 240)) {
            var lane = LaneSystem.snapshot();
            for (int n = 0; n < 3; n++) {
                lane.getAsJsonArray("units").add(minion(threat, wingPoint(east, -86.5 + n, 41.5), 10));
            }
            LaneSystem.restore(level, lane);
        }
        var plan = ((AiMacroPlanner) brain.macroAdvisor()).lastPlan();
        wingTrace.sample(i, bot.position(), brain);
        if (lastWingOrder != plan.directive() || i % 30 == 0) {
            Myriad.LOGGER.info("[wing-step] tick={} pos={} order={} goal={} reason={} stuckStage={}",
                    i, bot.position(), plan.directive(), plan.goal(), plan.reason(), brain.navigator().stuckStage());
            lastWingOrder = plan.directive();
        }
        if (plan.directive() == Directive.DEFEND_BASE && alarm < 0) alarm = i;
        if (plan.directive() == Directive.CLEAR_WING_CAMP && assigned < 0) assigned = i;
        double x = east ? 1 - bot.getX() : bot.getX();
        double z = east ? 1 - bot.getZ() : bot.getZ();
        furthest = Math.max(furthest, z);
        var data = PlayerDataProvider.get(bot);
        for (var mob : scouts) {
            if (firstHit < 0 && mob.isAlive() && MonsterManager.modHealth(mob) < MonsterManager.modMaxHealth(mob)) firstHit = i;
            if (!mob.isAlive() && clearedScouts.add(mob.getUUID())) {
                if (firstKill < 0) firstKill = i;
                lastKill = i;
                boolean xp = data.getLevel() > startLevel || data.getXp() > startXp;
                int paid = data.getMatchGoldEarned() - startGold;
                if (xp && paid > 0) paidScouts++;
                wingReward |= xp;
                wingGold += paid;
                Myriad.LOGGER.info("[scout-paid] side={} at={} tick={} gold={} xp={} total={}",
                        AiMatchRuntime.seat(bot.getUUID()).faction(), mob.position(), i, paid, xp, paidScouts);
            }
        }
        startLevel = data.getLevel();
        startXp = data.getXp();
        startGold = data.getMatchGoldEarned();
        if (emergency && alarm >= 0 && returned < 0 && i > alarm && z < 49) returned = i;
        if (firstKill >= 0 && returned < 0 && plan.directive() != Directive.CLEAR_WING_CAMP
                && Math.abs(z - 41.5) <= 7 && x >= -94 && x <= -41) returned = i;
        if (i == last) {
            int basics = AiMatchTelemetry.actions(bot.getUUID()).basics() - actions.basics();
            boolean ok = emergency ? furthest > 50 && alarm >= 65 && alarm <= 95 && firstHit < 0 && firstKill < 0 && returned > alarm
                    : furthest >= 68 && firstHit > 0 && firstKill > firstHit && basics > 0 && wingReward
                            && wingGold > 0 && paidScouts == 2 && returned > lastKill;
            ok &= assigned >= 0 && assigned < (emergency ? 65 : firstHit);
            Myriad.LOGGER.info("[wing-route] emergency={} ok={} furthest={} hit={} kill={} return={} alarm={} basics={} "
                            + "reward={} end={} stuckTicks={} closedPaths={} visibleSwitches={} tier={} assigned={} gold={}",
                    emergency, ok, furthest, firstHit, firstKill, returned, alarm, basics, wingReward, bot.position(),
                    wingTrace.stuckTicks, wingTrace.loops, wingTrace.switches, difficulty, assigned, wingGold);
            if (!ok) failedWing = true;
        }
    }

    /** Isolate the last approach to the distant medium camp from its natural selection frequency. */
    private void garden() {
        int i = gardenTick % GARDEN_TRIP;
        boolean east = gardenTick++ >= GARDEN_TRIP;
        String point = east ? "east_garden_jade_beast" : "west_garden_jade_beast";
        if (i == 0) {
            // Use the same pre-crab clock and monster snapshot on both sides.
            // A live crab otherwise legitimately preempts the return leg.
            suite.clock(gm.getMatchStartTime() + 90 * 20L);
            resetSeats(true);
            var lane = initial.deepCopy();
            lane.addProperty("active", false);
            var structures = new JsonArray();
            for (var row : lane.getAsJsonArray("units")) {
                if (List.of("TOWER", "CRYSTAL").contains(row.getAsJsonObject().get("kind").getAsString()))
                    structures.add(row.deepCopy());
            }
            lane.add("units", structures);
            LaneSystem.restore(level, lane);
            MonsterManager.restore(level, monsters.deepCopy());
            var site = MonsterManager.campMarker(point, null);
            CombatChunks.prepare(level, BlockPos.containing(site));
            jade = level.getEntitiesOfClass(Mob.class, new AABB(BlockPos.containing(site)).inflate(7),
                    p -> MonsterManager.typeOf(p) == MonsterType.CHERRY_JADE_BEAST).getFirst();
            bot = hero(east ? "hanze" : "chixiao");
            buddy = hero(east ? "qinuo" : "rivet");
            var seat = AiMatchRuntime.seat(bot.getUUID());
            var d = PlayerDataProvider.get(bot);
            d.setLevel(10);
            FirstGroupGrowth.initialize(bot, d);
            bot.setHealth(bot.getMaxHealth());
            Vec3 start = gardenApproach(site, east);
            place(bot, start);
            place(east ? hero("luoxia") : human, wingPoint(east, -44.5, 41.5));
            place(buddy, wingPoint(east, -48.5, 42.5));
            brain = controller(seat);
            AiMatchRuntime.setController(bot.getUUID(), brain);
            assigned = firstHit = firstKill = returned = -1;
            wingReward = false;
            Myriad.LOGGER.info("[jade-start] site={} start={} target={}", point, start, site);
        }
        var planner = (AiMacroPlanner) brain.macroAdvisor();
        if (assigned < 0 && point.equals(planner.wingDestination())) assigned = i;
        if (firstHit < 0 && jade.isAlive() && MonsterManager.modHealth(jade) < MonsterManager.modMaxHealth(jade)) firstHit = i;
        var data = PlayerDataProvider.get(bot);
        if (firstKill < 0 && !jade.isAlive()) {
            firstKill = i;
            wingGold = data.getMatchGoldEarned() - startGold;
            int gained = data.getXp() - startXp;
            for (int level = startLevel; level < data.getLevel(); level++)
                gained += com.myriad.player.LevelSystem.xpToNext(level);
            Myriad.LOGGER.info("[jade-receipt] site={} tick={} gold={} xp={}", point, i, wingGold, gained);
            wingReward = wingGold >= 154 && gained >= 448;
        }
        startLevel = data.getLevel();
        startXp = data.getXp();
        startGold = data.getMatchGoldEarned();
        var frame = brain.reactionBuffer().latestAvailable();
        if (firstKill >= 0 && returned < 0 && frame != null && bot.isAlive()
                && AiMacroPlanner.distanceToLane(frame.arena().laneWaypoints(), bot.position()) < 12) returned = i;
        if (i % 120 == 0 || i == GARDEN_TRIP - 1)
            Myriad.LOGGER.info("[jade-trip] site={} tick={} assigned={} hit={} kill={} gold={} reward={} return={} at={} reason={}",
                    point, i, assigned, firstHit, firstKill, wingGold, wingReward, returned, bot.position(), planner.lastPlan().reason());
        if (i == GARDEN_TRIP - 1 && (assigned < 0 || firstHit < assigned || firstKill < firstHit || !wingReward
                || returned <= firstKill)) failedWing = true;
    }

    private Vec3 gardenApproach(Vec3 site, boolean east) {
        for (int walk = 28; walk >= 20; walk--) {
            for (int side = 0; side <= 10; side++) {
                Vec3 at = site.add(east ? -side : side, 0, east ? -walk : walk);
                CombatChunks.prepare(level, BlockPos.containing(at));
                if (level.noCollision(bot, bot.getBoundingBox().move(at.subtract(bot.position())))
                        && !level.getBlockState(BlockPos.containing(at).below()).isAir()) return at;
            }
        }
        throw new AssertionError("No walkable approach to " + site);
    }

    private void passage() {
        int i = passageTick++ % BridgePassage.DURATION;
        if (i == 0) {
            resetSeats(false);
            int trip = (passageTick - 1) / BridgePassage.DURATION;
            boolean west = trip % 2 == 0;
            bot = hero(west ? "chixiao" : "hanze");
            var lane = initial.deepCopy();
            lane.addProperty("active", false);
            lane.getAsJsonArray("units").asList().removeIf(v -> v.getAsJsonObject().get("kind").getAsString().equals("MELEE"));
            LaneSystem.restore(level, lane);
            MonsterManager.restore(level, monsters.deepCopy());
            var start = Vec3.atBottomCenterOf(LaneSystem.orderedPath(LaneSystem.Lane.MID,
                    west ? Faction.GUARDIAN : Faction.DESTRUCTION).get(4));
            place(bot, start);
            passage = new BridgePassage(start, crab, trip >= 2);
            AiMatchRuntime.setController(bot.getUUID(), passage);
        }
        if (i == BridgePassage.DURATION - 1) {
            passage.reopen(level);
            Myriad.LOGGER.info("[bridge-passage] start={} end={} {}", passage.start, bot.position(), passage);
            suite.check(passage.success(), "bridge approach, attack and retreat " + passage);
        }
    }

    private void cleanup() {
        if (passage != null) passage.reopen(level);
        AiLobbyManager.setRngForTest(null);
        AiLobbyManager.setSoloModeOverrideForTest(null);
        AiMatchRuntime.setDefaultControllerFactory(null);
        gm.resetToLobby(suite.server, false);
        suite.removePlayers();
    }

    private void fail(Throwable error) {
        Myriad.LOGGER.error("AI frontline test failed", error);
        cleanup();
        helper.fail(error.toString());
    }
}
