package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.skills.sulan.ThousandWindDashSkill;
import com.myriad.character.skills.qingluo.SpiritBuds;
import com.myriad.character.skills.rivet.HoldProtocol;
import com.myriad.character.skills.rivet.RivetBarricades;
import com.myriad.character.skills.xuanchen.InkPortals;
import com.myriad.character.skills.yunsheng.CovenantLink;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiAllyEffects;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiPerceptionBuilder;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.tactics.AiBrainFactory;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.signal.TeamSignalKind;
import com.myriad.game.signal.TeamSignals;
import com.myriad.network.payload.TeamSignalRequest;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** One mixed match. Fix the route, then measure movement and real skill outcomes on the receiving seat. */
public final class AiAllyBenefitChecks {
    private static final boolean IMPORTED = System.getProperty("myriad.aiMapRun") != null;
    private static final Vec3 START = IMPORTED ? new Vec3(.5, 81, .5) : new Vec3(336.5, 64, 92.5);
    private final ArenaFixtureChecks.Suite suite;
    private final List<String> failures = new ArrayList<>();
    private ServerPlayer ink;
    private AiHeroPlayer archer, herb, wind, bell, tank;
    private AiHeroPlayer bot;
    private AiTacticalBrain brain;
    private MatchSeat seat;
    private long now;
    private float sourceHealing, shield;
    private boolean shifted, haste, guard;
    private int crossings, fortTicks;
    private double maxSide;

    private AiAllyBenefitChecks(GameTestHelper h) {
        suite = new ArenaFixtureChecks.Suite(h.getLevel().getServer());
    }

    public static void run(GameTestHelper h) {
        var checks = new AiAllyBenefitChecks(h);
        try {
            checks.open();
            if (IMPORTED) {
                checks.onMap();
            } else {
                checks.calls();
                checks.doors();
                checks.fields();
                checks.buds();
                checks.recall();
                checks.restraint();
                checks.protection();
                checks.links();
            }
            checks.suite.check(checks.failures.isEmpty(), "ally benefits " + checks.failures);
            h.succeed();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            AiMatchRuntime.cleanup(checks.suite.server);
            GameManager.get().resetToLobby(checks.suite.server, false);
            QueueLobby.reset(checks.suite.server);
            checks.suite.removePlayers();
        }
    }

    private void open() throws Exception {
        if (!IMPORTED) suite.install();
        suite.command("myriad mod on");
        suite.command("myriad arena 3v3");
        if (IMPORTED) AiMapFixture.verify(suite, System.getProperty("myriad.aiMapRun"), System.getProperty("myriad.aiScenario"));
        ink = suite.player(1);
        var gm = GameManager.get();
        var seats = List.of(MatchSeat.Spec.human(ink.getUUID(), ink.getName().getString(), Faction.GUARDIAN),
                ai(Faction.GUARDIAN, "luoxia"), ai(Faction.GUARDIAN, "qingluo"),
                ai(Faction.DESTRUCTION, "sulan"), ai(Faction.DESTRUCTION, "yunsheng"), ai(Faction.DESTRUCTION, "rivet"));
        suite.check(gm.startSeatedMatch(suite.server, List.of(ink), seats), "mixed seats");
        now = suite.server.overworld().getGameTime();
        for (int i = 0; i < 750 && gm.getPhase() != GameManager.Phase.PLAYING; i++) {
            suite.clock(++now);
            if (ink.getUUID().equals(gm.queueCurrentPicker())) gm.queueLock(ink, "xuanchen");
            gm.tick(suite.server, now);
            AiMatchRuntime.tickServer(suite.server, now);
        }
        suite.check(gm.getPhase() == GameManager.Phase.PLAYING, "draft finished");
        archer = hero("luoxia");
        herb = hero("qingluo");
        wind = hero("sulan");
        bell = hero("yunsheng");
        tank = hero("rivet");
        if (IMPORTED) {
            for (int dx : new int[]{-8, 8}) for (int dz : new int[]{-8, 8}) {
                CombatChunks.prepare(ink.level(), BlockPos.containing(START.add(dx, 0, dz)));
            }
            return;
        }
        for (var p : BlockPos.betweenClosed(316, 64, 78, 357, 68, 107)) {
            archer.level().setBlockAndUpdate(p, Blocks.AIR.defaultBlockState());
        }
        AiArenaNavGrid.clear();
    }

    private static MatchSeat.Spec ai(Faction faction, String id) {
        return MatchSeat.Spec.ai(faction, AiDifficulty.HARD, AiStatAssist.NONE, id);
    }

    private static AiHeroPlayer hero(String id) {
        return AiMatchRuntime.aiPlayers().stream().filter(p -> id.equals(AiMatchRuntime.seat(p.getUUID())
                .lockedCharacterId())).findFirst().orElseThrow();
    }

    private void reset(AiHeroPlayer recipient, AiDifficulty difficulty, float hp, Vec3 goal, boolean retreat) {
        TeamSignals.clear();
        suite.clock(now += 180);
        for (var p : List.of(ink, archer, herb, wind, bell, tank)) {
            AbilityRuntime.clear(p);
            WindWallSystem.clearFor(p.getUUID());
            ModShieldSystem.clearFor(p);
            var data = PlayerDataProvider.get(p);
            data.clearSkillCooldowns();
            data.setMana(500);
            p.setShiftKeyDown(false);
            data.getBuffs().keySet().forEach(key -> data.setBuff(key, 0));
            p.setHealth(p.getMaxHealth());
            if (p instanceof AiHeroPlayer ai) {
                ai.motion().clearLifeState();
                ai.aiConnection().clearWorldEffects();
            }
            place(p, !IMPORTED ? START.add(54, 0, 0) : GameManager.get().factionOf(p) == Faction.GUARDIAN
                    ? new Vec3(-75.5, 81, 41.5) : new Vec3(75.5, 81, -40.5));
        }
        bot = recipient;
        place(bot, START);
        bot.setHealth(bot.getMaxHealth() * hp);
        sourceHealing = 0;
        shield = 0;
        crossings = fortTicks = 0;
        maxSide = 0;
        shifted = haste = guard = false;
        var s = AiMatchRuntime.seat(bot.getUUID());
        seat = new MatchSeat(s.matchId(), s.seatIndex(), s.type(), s.playerId(), s.profileName(), s.displayName(),
                s.faction(), s.lockedCharacterId(), difficulty, s.statAssist(), s.pinnedCharacterId());
        brain = new AiTacticalBrain(seat, 71);
        route(goal, retreat, false);
    }

    private void route(Vec3 goal, boolean retreat, boolean urgent) {
        brain.withMacroAdvisor(new AiTacticalBrain.MacroAdvisor() {
            @Override public boolean isDefendingBase() { return urgent; }
            @Override public boolean isDisengaging() { return retreat; }
            @Override public Vec3 planGoal(AiObservation o, AiReactionBuffer m, MatchSeat seat, long t) { return goal; }
        });
    }

    private void place(ServerPlayer player, Vec3 point) {
        player.snapTo(point, -90, 0);
        player.setOnGround(true);
        player.setDeltaMovement(Vec3.ZERO);
    }

    private AbilityRuntime.Cast cast(ServerPlayer caster, int index, Vec3 point) {
        var data = PlayerDataProvider.get(caster);
        var skill = FirstGroupSkills.node(data.getCharacterId(), index);
        data.setSkillLevel(skill.getId(), 1);
        var c = AbilityRuntime.context(caster, skill);
        c.point = point;
        suite.check(skill.canRelease(c), "fixture cast " + skill.getId());
        skill.release(c);
        skill.present(c);
        return c;
    }

    private void play(ServerPlayer source, int ticks) {
        for (int i = 0; i < ticks; i++) {
            suite.clock(++now);
            Vec3 before = bot.position();
            float beforeHeal = bot.getHealth();
            AbilityRuntime.tick(source);
            sourceHealing += Math.max(0, bot.getHealth() - beforeHeal);
            if (source == wind) WindWallSystem.tick(source, PlayerDataProvider.get(source));
            brain.tick(bot, seat, bot.motion(), AiActionGateway.INSTANCE, now);
            bot.tickCount++; // Advance the entity clock normally driven by ServerLevel outside this loop.
            bot.tickAuthoritative(now);
            shifted |= bot.isShiftKeyDown();
            if (HoldProtocol.incoming(bot) == HoldProtocol.INCOMING_DAMAGE_FACTOR) fortTicks++;
            if (before.distanceToSqr(bot.position()) > 25) crossings++;
            maxSide = Math.max(maxSide, Math.abs(bot.getZ() - START.z));
            shield = Math.max(shield, ModShieldSystem.value(bot));
            guard |= PlayerDataProvider.get(bot).getBuff("g1_guard18") > 0;
            haste |= bot.getAttribute(Attributes.MOVEMENT_SPEED).getModifiers().stream()
                    .anyMatch(m -> m.id().getPath().startsWith("ability_slow_") && m.amount() > 0);
        }
    }

    private void result(String name, boolean pass) {
        Myriad.LOGGER.info("[aid] {} ok={} pos={} heal={} shield={} guard={} haste={} shift={} crossings={} side={}",
                name, pass, bot.position(), sourceHealing, shield, guard, haste, shifted, crossings, maxSide);
        if (!pass) failures.add(name);
    }

    private void portal(Vec3 exit) {
        Vec3 aim = exit.subtract(ink.getEyePosition());
        ink.setYRot((float) Math.toDegrees(Math.atan2(-aim.x, aim.z)));
        ink.setXRot((float) -Math.toDegrees(Math.atan2(aim.y, aim.horizontalDistance())));
        var data = PlayerDataProvider.get(ink);
        var w = FirstGroupSkills.node("xuanchen", 3);
        data.setSkillLevel(w.getId(), 1);
        AbilityRuntime.request(ink, data, w);
        AbilityRuntime.confirm(ink);
        suite.check(InkPortals.hasActivePortal(ink), "human seat W placement confirmed");
    }

    private void onMap() {
        reset(archer, AiDifficulty.HARD, .54f, START, false);
        place(ink, START.add(-2, 0, 1));
        portal(START.add(-7, 0, 6));
        var ping = new TeamSignalRequest(TeamSignalKind.RETREAT.ordinal(), START.add(1, 1.4, -.5));
        suite.check(TeamSignals.request(ink, ping), "ordinary retreat wheel");
        brain = (AiTacticalBrain) AiBrainFactory.createWithBuild(seat, false);
        play(ink, 27);
        result("map-gate", crossings == 1 && shifted && haste && shield > 0 && bot.getX() < START.x - 5);
        brain.onCleanup(bot, seat);

        reset(archer, AiDifficulty.HARD, .50f, START, false);
        place(herb, START.add(2, 0, 4));
        cast(herb, 6, START.add(7.5, 0, 5.5));
        brain = (AiTacticalBrain) AiBrainFactory.createWithBuild(seat, false);
        play(herb, 55);
        result("map-grove", sourceHealing > 24 && maxSide > 3);
        brain.onCleanup(bot, seat);

        // The lone active support starts at the western scout. The other AI holds mid.
        reset(herb, AiDifficulty.NORMAL, 1, START, false);
        var camp = new Vec3(-66.5, 81, 75.5);
        for (int z = 40; z <= 80; z += 8)
            CombatChunks.prepare(herb.level(), BlockPos.containing(camp.x, 81, z));
        place(herb, camp);
        brain = (AiTacticalBrain) AiBrainFactory.createWithBuild(seat, false);
        // Build the graph after loading the camp corridor, before timing the return.
        AiArenaNavGrid.clear();
        AiArenaNavGrid.ensureReady(herb.level(), AiPerceptionBuilder.observe(herb.level(), herb, seat, now), now);
        play(herb, 10);
        place(ink, camp.add(2, 0, 0));
        play(herb, 175);
        var observation = brain.reactionBuffer().latestAvailable();
        double distance = com.myriad.game.ai.tactics.AiMacroPlanner.distanceToLane(
                observation.arena().laneWaypoints(), herb.position());
        result("map-back-to-lane", distance < 12 && observation.allies().stream().anyMatch(a ->
                a.id().equals(ink.getUUID()) && a.pos().distanceToSqr(camp) < 9));
        brain.onCleanup(bot, seat);

        backtrack(AiDifficulty.NORMAL, 3, false, 6);
        backtrack(AiDifficulty.NORMAL, 3, true, 6);
    }

    private void doors() {
        for (var tier : AiDifficulty.values()) {
            reset(archer, tier, .52f, START.add(-21, 0, 0), true);
            place(ink, START.add(-2, 0, 2.5));
            portal(START.add(-13, 0, 0));
            play(ink, 32);
            result("escape-" + tier, tier == AiDifficulty.EASY ? !shifted
                    : crossings == 1 && shifted && haste && shield > 0 && bot.getX() < START.x - 11);
        }
        // The farther detour buys time, but only the faster difficulty should attempt it.
        for (var tier : List.of(AiDifficulty.NORMAL, AiDifficulty.HARD)) {
            reset(archer, tier, .52f, START.add(-21, 0, 0), true);
            place(ink, START.add(-1.5, 0, 5.5));
            portal(START.add(-12, 0, 0));
            play(ink, 37);
            result("detour-" + tier, tier == AiDifficulty.HARD ? crossings == 1 && haste : !shifted && maxSide < 1);
        }

        reset(archer, AiDifficulty.HARD, .52f, START.add(-21, 0, 0), true);
        place(ink, START.add(-1, 0, 0));
        portal(START.add(10, 0, 0));
        play(ink, 28);
        result("wrong-way", !shifted && crossings == 0 && bot.getX() < START.x - 4);
    }

    private void restraint() {
        Vec3 goal = START.add(-21, 0, 0);
        Vec3 exit = START.add(-13, 0, 0);
        reset(archer, AiDifficulty.HARD, .50f, goal, true);
        place(ink, START.add(-1, 0, 0));
        portal(exit);
        place(wind, exit.add(0, 0, 2));
        play(ink, 20);
        result("guarded-exit", !shifted && crossings == 0);

        reset(archer, AiDifficulty.HARD, .50f, goal, true);
        place(ink, START.add(-1, 0, 0));
        portal(exit);
        PlayerDataProvider.get(bot).setBuff("g1_root", 25);
        play(ink, 20);
        result("root", !shifted && bot.position().distanceToSqr(START) < .01);

        reset(archer, AiDifficulty.HARD, .50f, goal, true);
        place(ink, START.add(-1, 0, 0));
        portal(exit);
        var wall = BlockPos.containing(START).west(5);
        try {
            for (int y = 0; y < 3; y++) bot.level().setBlockAndUpdate(wall.above(y), Blocks.STONE.defaultBlockState());
            play(ink, 12);
            result("hidden-exit", !shifted && crossings == 0);
        } finally {
            for (int y = 0; y < 3; y++) bot.level().setBlockAndUpdate(wall.above(y), Blocks.AIR.defaultBlockState());
            AiArenaNavGrid.clear();
        }

        reset(archer, AiDifficulty.HARD, .52f, goal, true);
        place(ink, START.add(-1, 0, 0));
        portal(exit);
        AbilityVisuals.emit(AbilityRuntime.context(wind, FirstGroupSkills.node("sulan", 6)),
                AbilityVfxGeometry.SEAL, exit, exit.add(1, 0, 0), ThousandWindDashSkill.IMPACT_RADIUS, 359, 24, false);
        suite.check(AiPerceptionBuilder.observe(bot.level(), bot, seat, now).nearDanger(exit, 0), "visible landing warning");
        play(ink, 20);
        result("unsafe-exit", !shifted && crossings == 0);

        reset(archer, AiDifficulty.HARD, .52f, goal, true);
        place(ink, START.add(-11, 0, 0));
        portal(START.add(-1, 0, 0));
        brain = (AiTacticalBrain) AiBrainFactory.createWithBuild(seat, false);
        route(goal, true, false);
        play(ink, 18);
        result("reverse-registered", crossings == 1 && shield > 0 && haste && !bot.isShiftKeyDown());
        route(START.add(10, 0, 0), false, false);
        shifted = false;
        play(ink, 24);
        result("reuse-lock", !shifted && crossings == 1);

        reset(archer, AiDifficulty.HARD, .50f, START, false);
        place(herb, START.add(3, 0, 5));
        // Keep both fresh edge buds away from the bot to isolate the expiring shield.
        herb.setYRot(0);
        cast(herb, 4, START.add(0, 0, 7));
        suite.clock(now += 74);
        play(herb, 22);
        result("expiring", maxSide < .5 && shield == 0);

        reset(archer, AiDifficulty.HARD, .50f, START, false);
        place(herb, START.add(-5, 0, 5));
        cast(herb, 4, START.add(0, 0, 7));
        place(wind, START.add(0, 0, 6));
        place(tank, START.add(1, 0, 5));
        play(herb, 18);
        result("contested", shield == 0 && bot.getZ() < START.z + 2);

        reset(archer, AiDifficulty.HARD, 1, START, false);
        place(herb, START.add(-4, 0, 6));
        SpiritBuds.spawn(herb, START.add(0, 0, 5), 100);
        play(herb, 30);
        result("full", maxSide < .5 && SpiritBuds.count(herb) == 1);

        reset(archer, AiDifficulty.HARD, .53f, START, false);
        place(herb, START.add(-4, 0, 6));
        place(ink, START.add(3, 0, 6));
        ink.setHealth(.24f * ink.getMaxHealth());
        SpiritBuds.spawn(herb, START.add(0, 0, 5), 100);
        play(herb, 28);
        result("yield-bud", maxSide < .5 && SpiritBuds.count(herb) == 1);

        reset(archer, AiDifficulty.HARD, .5f, START, false);
        place(herb, START.add(-4, 0, 6));
        SpiritBuds.spawn(herb, START.add(0, 0, 5), 0);
        play(herb, 26);
        result("unripe", maxSide < .5 && SpiritBuds.count(herb) == 1);

        reset(archer, AiDifficulty.HARD, .5f, START, false);
        place(herb, START.add(-4, 0, 6));
        var shieldField = cast(herb, 4, START.add(0, 0, 7));
        var previous = AiPerceptionBuilder.observe(bot.level(), bot, seat, now);
        AbilityVisuals.cancelSkill(shieldField);
        var fresh = AiPerceptionBuilder.observe(bot.level(), bot, seat, now);
        suite.check(!previous.benefits().isEmpty() && fresh.benefits().stream().noneMatch(b ->
                b.kind() == AiAllyEffects.Kind.PILL), "cancellation preserves the earlier sample");

        reset(archer, AiDifficulty.HARD, .5f, goal, true);
        place(herb, START.add(4, 0, 6));
        cast(herb, 4, START.add(5, 0, 6));
        play(herb, 34);
        result("no-backtrack", bot.getX() < START.x - 5 && maxSide < 1 && shield == 0);

        reset(archer, AiDifficulty.HARD, .5f, goal, false);
        route(goal, false, true);
        place(herb, START.add(-4, 0, 6));
        cast(herb, 6, START.add(0, 0, 10));
        play(herb, 32);
        result("base-alarm", maxSide < 1 && bot.getX() < START.x - 4);
    }

    private void links() {
        reset(archer, AiDifficulty.HARD, .53f, START.add(18, 0, 0), false);
        place(herb, START.add(-11, 0, 0));
        var thread = cast(herb, 5, null);
        float pulse = thread.skill.supportAmounts().get(1).value(thread);
        play(herb, 21);
        result("thread-pulse", shield > 0 && bot.distanceTo(herb) <= 15 && Math.abs(sourceHealing - pulse) < .01);
        play(herb, 25);
        result("thread-resume", bot.getX() > START.x + 5);

        for (boolean linked : new boolean[]{false, true}) {
            reset(tank, AiDifficulty.HARD, 1f, START.add(20, 0, 0), false);
            place(bell, START.add(5, 0, 7));
            if (linked) suite.check(CovenantLink.bind(bell, tank), "active covenant");
            cast(bell, 4, START.add(6, 0, 4.9));
            play(bell, 35);
            result(linked ? "linked-beacon" : "no-clasp", haste == linked && bot.getX() > START.x + 4);
        }
    }

    private void protection() {
        reset(wind, AiDifficulty.HARD, .54f, START, false);
        place(tank, START.add(-5, 0, 6));
        tank.setXRot(18);
        cast(tank, 3, null);
        cast(tank, 6, null);
        play(tank, 35);
        result("fort", shield > 0 && maxSide > 2 && fortTicks >= 3);

        reset(bell, AiDifficulty.HARD, .8f, START, false);
        place(wind, START.add(-1, 0, 4.5));
        place(archer, START.add(13, 0, 5));
        cast(wind, 4, null);
        play(wind, 28);
        result("wind-wall", maxSide > 2 && WindWallSystem.firstEnemyHit(archer,
                archer.getEyePosition(), bot.getEyePosition()) != null);

        reset(bell, AiDifficulty.HARD, .8f, START, false);
        place(tank, START.add(-4, 0, 4));
        tank.setXRot(18);
        place(archer, START.add(13, 0, 4));
        cast(tank, 3, null);
        play(tank, 32);
        result("barricade", maxSide > 2 && RivetBarricades.firstEnemyHit(archer,
                archer.getEyePosition(), bot.getEyePosition()) != null);
    }

    private void backtrack(AiDifficulty tier, int blocks, boolean ripe, int seed) {
        var goal = START.add(19, 0, 0);
        reset(archer, tier, .60f, goal, false);
        // Repeat the same reaction delays and jump phases independently of the real match UUID.
        var seeded = new MatchSeat(new java.util.UUID(1, seed), seat.seatIndex(), seat.type(), seat.playerId(),
                seat.profileName(), seat.displayName(), seat.faction(), seat.lockedCharacterId(), tier, seat.statAssist());
        brain = (AiTacticalBrain) AiBrainFactory.createWithBuild(seeded, false);
        route(goal, false, false);
        // Already running forward when the bud appears. Only a real reversal can reach it.
        play(herb, 18);
        Vec3 moving = new Vec3(bot.getX(), START.y, bot.getZ());
        place(herb, moving.add(-4, 0, 6));
        SpiritBuds.spawn(herb, moving.add(-blocks, 0, 0), ripe ? 100 : 0);
        double minX = moving.x;
        for (int i = 0; i < 75; i++) {
            play(herb, 1);
            minX = Math.min(minX, bot.getX());
        }
        result("bud-behind-" + seed + "-" + tier + "-" + blocks + "-" + (ripe ? "ripe" : "fresh"),
                moving.x > START.x + .5 && bot.getX() > moving.x + 2
                && (ripe ? moving.x - minX >= blocks - SpiritBuds.ALLY_PICKUP_RADIUS
                        && SpiritBuds.count(herb) == 0 && sourceHealing > 20 && haste
                        : SpiritBuds.count(herb) == 1 && sourceHealing == 0));
        brain.onCleanup(bot, seat);
    }

    private void recall() {
        for (var tier : AiDifficulty.values()) {
            reset(archer, tier, .22f, START, false);
            var planner = new com.myriad.game.ai.tactics.AiMacroPlanner(null);
            brain.withMacroAdvisor(planner);
            suite.check(AiActionGateway.INSTANCE.requestRecall(bot).accepted(), "start safe recall");
            play(herb, 20);
            result("safe-channel-" + tier, com.myriad.game.lobby.RecallSystem.isChanneling(bot));
            bot.setHealth(bot.getMaxHealth() * .34f);
            play(herb, 2);
            result("small-heal-" + tier, com.myriad.game.lobby.RecallSystem.isChanneling(bot));
            bot.setHealth(bot.getMaxHealth() * .78f);
            play(herb, 2);
            result("cancel-channel-" + tier, !com.myriad.game.lobby.RecallSystem.isChanneling(bot)
                    && !planner.isRecoveringToFountain());
            com.myriad.game.lobby.RecallSystem.cancel(bot);
        }
    }

    private void calls() {
        var signals = new com.myriad.game.ai.tactics.AiTeamSignalCoordinator();
        for (var kind : List.of(TeamSignalKind.ATTACK, TeamSignalKind.RETREAT, TeamSignalKind.GATHER,
                TeamSignalKind.HELP, TeamSignalKind.OBJECTIVE)) {
            reset(archer, AiDifficulty.HARD, .8f, START, false);
            place(ink, START.add(3, 0, 0));
            suite.clock(now += 300);
            var frame = AiPerceptionBuilder.observe(archer.level(), archer, seat, now);
            var at = START.add(3, .5, 0);
            suite.check(signals.tryEmitSignal(archer, seat, frame, kind, at, now, AiActionGateway.INSTANCE),
                    "active prompt " + kind);
            suite.check(!signals.tryEmitSignal(archer, seat, frame, kind, at, now + 1, AiActionGateway.INSTANCE)
                            && TeamSignals.activeSignalsFor(Faction.GUARDIAN, archer.level()).size() == 1
                            && TeamSignals.activeSignalsFor(Faction.DESTRUCTION, archer.level()).isEmpty(),
                    "throttle and faction isolation " + kind);
            var peer = AiMatchRuntime.seat(herb.getUUID());
            var view = AiPerceptionBuilder.observe(herb.level(), herb, peer, now);
            suite.check(!signals.evaluateIncomingSignals(view, peer, now).follow(), "no AI echo " + kind);
        }
    }

    private void buds() {
        reset(archer, AiDifficulty.NORMAL, .61f, START, false);
        place(herb, START.add(-3, 0, 5));
        herb.setHealth(herb.getMaxHealth() * .25f);
        SpiritBuds.spawn(herb, START.add(0, 0, 5), 100);
        play(herb, 36);
        result("yield-to-wounded-provider", sourceHealing == 0 && maxSide < .5 && SpiritBuds.ripeCount(herb) == 1);

        reset(archer, AiDifficulty.NORMAL, .995f, START, false);
        place(herb, START.add(-4, 0, 6));
        SpiritBuds.spawn(herb, START.add(0, 0, 6), 100);
        play(herb, 30);
        result("no-overheal-detour", maxSide < .5 && SpiritBuds.count(herb) == 1);

        reset(archer, AiDifficulty.NORMAL, .61f, START, false);
        place(herb, START.add(-4, 0, 6));
        SpiritBuds.spawn(herb, START.add(0, 0, 3), 0);
        SpiritBuds.spawn(herb, START.add(0, 0, -6), 100);
        play(herb, 40);
        result("prefer-ripe", sourceHealing > 20 && SpiritBuds.count(herb) == 1 && SpiritBuds.ripeCount(herb) == 0);

        reset(archer, AiDifficulty.NORMAL, .6f, START, false);
        place(herb, START.add(-4, 0, 6));
        SpiritBuds.spawn(herb, START.add(-3, 0, 1), 0);
        play(herb, 22);
        result("safe-fresh-bud", sourceHealing == 0 && maxSide < .5);
        place(wind, START.add(8, 0, 1));
        wind.setDeltaMovement(-.19, 0, 0);
        play(herb, 36);
        result("contested-bud", sourceHealing > 0 && sourceHealing < SpiritBuds.bloomBaseHeal(herb)
                && SpiritBuds.count(herb) == 0);

        for (var tier : AiDifficulty.values()) {
            for (int seed = 1; seed <= 20; seed++) {
                backtrack(tier, 2, false, seed);
                backtrack(tier, 3, false, seed);
                backtrack(tier, 3, true, seed);
            }
            double offset = switch (tier) {
                case EASY -> 5;
                case NORMAL -> 8;
                case HARD -> 10;
            };
            var goal = START.add(16, 0, 0);
            reset(archer, tier, .55f, goal, false);
            place(herb, START.add(-4, 0, 6));
            brain = (AiTacticalBrain) AiBrainFactory.createWithBuild(seat, false);
            route(goal, false, false);
            SpiritBuds.spawn(herb, START.add(0, 0, offset), 100);
            play(herb, 90);
            result("bud-" + tier, maxSide > offset - 2 && sourceHealing > 20 && haste
                    && SpiritBuds.count(herb) == 0 && bot.getX() > START.x + 6);
            brain.onCleanup(bot, seat);
        }

        reset(archer, AiDifficulty.NORMAL, .60f, START.add(14, 0, 0), false);
        place(herb, START.add(-4, 0, 6));
        SpiritBuds.spawn(herb, START.add(6, 0, 0), 100);
        play(herb, 55);
        result("bud-ahead", sourceHealing > 20 && haste && bot.getX() > START.x + 7);

        reset(archer, AiDifficulty.NORMAL, .65f, START.add(12, 0, 0), false);
        place(herb, START.add(-4, 0, 6));
        place(wind, START.add(12, 0, 0));
        SpiritBuds.spawn(herb, START.add(-3, 0, 0), 100);
        play(herb, 45);
        result("bud-behind-in-lane", sourceHealing > 20 && haste && SpiritBuds.count(herb) == 0);

        reset(archer, AiDifficulty.NORMAL, .56f, START, false);
        place(herb, START.add(-4, 0, 6));
        SpiritBuds.spawn(herb, START.add(0, 0, 7), 85);
        play(herb, 8);
        result("bud-growing", maxSide < .5 && sourceHealing == 0);
        play(herb, 46);
        result("bud-ripened", maxSide > 5 && sourceHealing > 20 && haste && SpiritBuds.count(herb) == 0);

        reset(archer, AiDifficulty.HARD, .53f, START, false);
        place(herb, START.add(-4, 0, 6));
        Vec3 guarded = START.add(0, 0, 8);
        SpiritBuds.spawn(herb, guarded, 100);
        place(wind, START.add(0, 0, 9.8));
        // The archer may kite away. Measure the closest approach, so a retreat of
        // more than two blocks cannot be mistaken for a detour toward the bud.
        double closest = 8;
        for (int i = 0; i < 30; i++) {
            play(herb, 1);
            closest = Math.min(closest, bot.position().subtract(guarded).horizontalDistance());
        }
        Myriad.LOGGER.info("[aid] guarded bud closest={}", closest);
        result("bud-guarded", closest > 6 && sourceHealing == 0 && SpiritBuds.count(herb) == 1);
    }

    private void fields() {
        reset(archer, AiDifficulty.HARD, .48f, START, false);
        place(herb, START.add(-4, 0, 8));
        cast(herb, 6, START.add(0, 0, 10));
        play(herb, 56);
        result("grove", maxSide > 3 && sourceHealing > 20);

        reset(archer, AiDifficulty.HARD, .53f, START, false);
        place(herb, START.add(-4, 0, 6));
        cast(herb, 4, START.add(0, 0, 7));
        play(herb, 45);
        result("pill", shield > 0 && maxSide > 2.5);

        reset(archer, AiDifficulty.HARD, .5f, START, false);
        place(herb, START.add(-4, 0, 6));
        SpiritBuds.spawn(herb, START.add(0, 0, 5), 100);
        play(herb, 36);
        result("bud", maxSide > 3 && sourceHealing > 20 && haste && SpiritBuds.ripeCount(herb) == 0);

        reset(archer, AiDifficulty.HARD, .56f, START, false);
        place(ink, START.add(-4, 0, 6));
        cast(ink, 5, START.add(0, 0, 6));
        play(ink, 43);
        result("ink", maxSide > 2 && guard);

        reset(tank, AiDifficulty.HARD, .50f, START, false);
        place(bell, START.add(-4, 0, 6));
        cast(bell, 4, START.add(0, 0, 7));
        play(bell, 43);
        result("beacon", maxSide > 3 && shield > 0);

        reset(tank, AiDifficulty.HARD, .50f, START, false);
        place(bell, START.add(-4, 0, 8));
        cast(bell, 6, START.add(0, 0, 9));
        play(bell, 65);
        result("chorus", maxSide > 3.5 && sourceHealing > 20);

        reset(tank, AiDifficulty.HARD, .7f, START.add(20, 0, 0), false);
        place(wind, START.add(6, 0, 7.8));
        cast(wind, 7, null);
        play(wind, 32);
        result("wind", haste && bot.getX() > START.x + 3);
    }
}
