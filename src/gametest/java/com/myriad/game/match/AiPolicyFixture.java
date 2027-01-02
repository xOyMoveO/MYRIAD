package com.myriad.game.match;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiMatchTelemetry;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiPerceptionBuilder;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.engine.AiTacticalBrain.HeroCombatPlugin.AimAndMoveOverride;
import com.myriad.game.ai.tactics.AiBranches;
import com.myriad.game.ai.tactics.AiHeroCombatRouter;
import com.myriad.game.ai.engine.AiDuelTactics;
import com.myriad.game.duel.DuelBots;
import com.myriad.game.duel.DuelBuild;
import com.myriad.game.ai.tactics.AiProgressionManager;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import com.myriad.registry.ModItems;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Real draft, perception and action gateway. Only the chosen stance and controlled scene are scripted. */
public final class AiPolicyFixture {
    private final ArenaFixtureChecks.Suite suite;
    private long now;
    private AiHeroPlayer actor, target, ally;
    private AiHeroCombatRouter router;
    private AiReactionBuffer memory;
    private AiMicroEngine.Decision micro;
    private AiObservation effective;
    private boolean isolateDuel;
    private AiObservation.HazardView shot;

    void projectile(AiObservation.HazardView view) { shot = view; }

    private AiPolicyFixture(ArenaFixtureChecks.Suite suite, long now) {
        this.suite = suite;
        this.now = now;
    }

    public static void supportBranches(GameTestHelper helper) {
        matrix(helper, List.of("qingluo", "yunsheng", "xuanchen", "hanze", "luoxia", "rivet"));
    }

    public static void frontBranches(GameTestHelper helper) {
        run(helper, List.of("chixiao", "fenjue", "luoxia", "cendu", "rivet", "sulan"), f -> {
            f.screenBackline();
            for (String id : List.of("chixiao", "fenjue", "cendu", "rivet", "sulan")) f.verifyBranches(id);
        });
    }

    public static void bladeBranches(GameTestHelper helper) {
        matrix(helper, List.of("yingxiao", "tianxing", "shuo", "lingyuan", "jie", "hanze"));
    }

    public static void specialBranches(GameTestHelper helper) {
        matrix(helper, List.of("yike", "qinuo", "keheng", "yinzhe", "huzuo", "luoxia"));
    }

    private static void matrix(GameTestHelper helper, List<String> heroes) {
        run(helper, heroes, f -> {
            for (String id : heroes.subList(0, 5)) f.verifyBranches(id);
        });
    }

    private void screenBackline() {
        for (String id : List.of("chixiao", "fenjue")) {
            for (boolean dive : List.of(false, true)) {
                setup(id, false, 8);
                var data = PlayerDataProvider.get(actor);
                // Give the frontliner a clean dash line and no competing long-range cast.
                var build = router.build();
                data.setCooldown(build.ultimateId(), 80);
                data.setCooldown(build.majorId(), 80);
                hero("luoxia").setPos(actor.position().add(-2, 0, 3));
                hero("rivet").setPos(actor.position().add(dive ? -2 : -9, 0, 5));
                prime(AiDifficulty.HARD);
                var command = think(AiMicroEngine.Stance.ENGAGE);
                if (command.aimPoint() != null) face(command.aimPoint());
                act();
                check((data.getCooldown(build.normal2Id()) > 0) != dive,
                        id + " preserves W for an attacker flanking Luoxia, dive=" + dive);
            }
        }
    }

    public static void casters(GameTestHelper helper) {
        run(helper, List.of("yike", "xuanchen", "yunsheng", "keheng", "fenjue", "luoxia"), AiCasterPolicyChecks::run);
    }

    public static void blades(GameTestHelper helper) {
        run(helper, List.of("lingyuan", "sulan", "yingxiao", "jie", "chixiao", "hanze"), AiBladePolicyChecks::run);
    }

    public static void fronts(GameTestHelper helper) {
        run(helper, List.of("cendu", "rivet", "shuo", "tianxing", "qingluo", "fenjue"), AiFrontPolicyChecks::run);
    }

    public static void twinRotation(GameTestHelper helper) {
        run(helper, List.of("huzuo", "qinuo", "yinzhe", "luoxia", "chixiao", "hanze"), TwinRotationChecks::run);
    }

    public static void twinControl(GameTestHelper helper) {
        run(helper, List.of("huzuo", "qinuo", "yinzhe", "luoxia", "chixiao", "hanze"), TwinControlChecks::run);
    }

    AiHeroPlayer fixedTwins(AiBranches branches, double distance, DuelBuild plan, AiDifficulty tier) {
        var p = setup("huzuo", new AiProgressionManager(CharacterType.HUZUO, false, branches), distance);
        target.setPos(403.5, 64, 92.5);
        target = hero("luoxia");
        target.setPos(p.position().add(distance, 0, 0));
        target.setYRot(90);
        face(target.getEyePosition());
        plan.apply(p);
        DuelBuild.recommended(CharacterType.LUOXIA).apply(target);
        for (var body : List.of(p, target)) {
            var data = PlayerDataProvider.get(body);
            data.setGold(0);
            data.setMana((float) body.getAttributeValue(ModAttributes.MAX_MANA));
            body.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
            body.setHealth(body.getMaxHealth());
            body.getRandom().setSeed(371L);
            for (int slot = 1; slot <= 4; slot++) body.getInventory().removeItemNoUpdate(slot);
        }
        isolateDuel = true;
        advance(1);
        prime(tier);
        return p;
    }

    /** Pin the target after displacement and refill only its health between accounting windows. */
    double strikeDummy(Vec3 origin) {
        suite.clock(++now);
        actor.tickAuthoritative(now);
        check(target.isAlive() && !target.isSpectator(), "Dummy must survive every single tick");
        double damage = target.getMaxHealth() - target.getHealth();
        target.tickAuthoritative(now);
        target.setPos(origin);
        target.setDeltaMovement(Vec3.ZERO);
        target.setHealth(target.getMaxHealth());
        memory.ingest(obs(), now);
        return damage;
    }

    public static void special(GameTestHelper helper) {
        run(helper, List.of("qinuo", "yinzhe", "huzuo", "chixiao", "luoxia", "hanze"), AiSpecialPolicyChecks::run);
    }

    interface Check {
        void run(AiPolicyFixture fixture) throws Exception;
    }

    static void run(GameTestHelper helper, List<String> heroes, Check test) {
        var server = helper.getLevel().getServer();
        var suite = new ArenaFixtureChecks.Suite(server);
        try {
            suite.install();
            suite.command("myriad mod on");
            suite.command("myriad arena 3v3");
            var gm = GameManager.get();
            var seats = new ArrayList<MatchSeat.Spec>();
            for (String id : heroes) {
                var side = seats.size() < 3 ? Faction.GUARDIAN : Faction.DESTRUCTION;
                seats.add(MatchSeat.Spec.ai(side, CandidateChecks.tier(id), AiStatAssist.NONE, id));
            }
            suite.check(gm.startSeatedMatch(server, List.of(), seats), "enter 3v3 draft");
            long time = server.overworld().getGameTime();
            int boundaries = 0;
            for (int i = 0; i < 750 && gm.getPhase() != GameManager.Phase.PLAYING; i++) {
                suite.clock(++time);
                gm.tick(server, time);
                AiMatchRuntime.tickServer(server, time);
                long left = gm.queuePreparationDeadline() - time;
                if (left == 201 || left == 200 || left == 1) {
                    boundaries++;
                    suite.check(AiMatchRuntime.aiPlayers().size() == 6, "six live participants at each boundary");
                    for (var bot : AiMatchRuntime.aiPlayers()) checkPreparation(suite, gm, bot, left);
                }
            }
            suite.check(boundaries == 3 && gm.getPhase() == GameManager.Phase.PLAYING, "5 + 10 seconds then PLAYING");
            for (var bot : AiMatchRuntime.aiPlayers()) checkLoadout(suite, bot);
            var fixture = new AiPolicyFixture(suite, time);
            for (var id : heroes) {
                var seat = AiMatchRuntime.seat(fixture.hero(id).getUUID());
                suite.check(id.equals(seat.pinnedCharacterId()) && id.equals(seat.lockedCharacterId()), "pin " + id);
            }
            var level = fixture.hero(heroes.getFirst()).level();
            for (int x = 315; x <= 356; x++) {
                for (int z = 81; z <= 103; z++) {
                    level.setBlockAndUpdate(new BlockPos(x, 63, z), Blocks.STONE.defaultBlockState());
                    for (int y = 64; y <= 67; y++) {
                        level.setBlockAndUpdate(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState());
                    }
                }
            }
            for (String id : heroes) {
                fixture.checkProgression(id, false);
                fixture.checkProgression(id, true);
            }
            test.run(fixture);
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

    private static void checkPreparation(ArenaFixtureChecks.Suite suite, GameManager gm, AiHeroPlayer bot, long left) {
        var data = PlayerDataProvider.get(bot);
        var brain = (AiTacticalBrain) AiMatchRuntime.controller(bot.getUUID());
        var actions = AiMatchTelemetry.actions(bot.getUUID());
        var gateway = AiActionGateway.INSTANCE;
        suite.check(gm.canPrepare(bot) == (left <= 200) && data.openingPurseClaimed() == (left <= 200),
                "the official fountain and purse window starts with 200 ticks left");
        suite.check(brain.reactionBuffer().latestAvailable() == null && brain.microEvaluations() == 0
                        && brain.macroEvaluations() == 0 && bot.getLastClientMoveIntent().lengthSqr() == 0
                        && actions.basics() == 0 && actions.skills() == 0
                        && !gateway.basicAttack(bot).accepted() && !gateway.castSkill(bot, 0).accepted(),
                "no early movement, targeting, attack or cast: " + data.getCharacterId());
        if (left == 201) {
            suite.check(!gateway.buyAttribute(bot, "defense").accepted()
                            && !gateway.learnOrUpgradeSkill(bot, AiProgressionManager
                                    .buildFor(CharacterType.byId(data.getCharacterId()), false).passiveId()).accepted(),
                    "opening lock blocks manual progress requests");
        } else if (left == 200) {
            var home = bot.position();
            try {
                bot.setPos(home.add(20, 0, 0));
                suite.check(!gm.canPrepare(bot) && !gateway.buyAttribute(bot, "defense").accepted()
                                && !gateway.buySupply(bot, "blood_pill").accepted(),
                        "an active timer cannot authorize shopping outside the fountain");
            } finally {
                bot.setPos(home);
            }
        }
        if (left >= 200) {
            suite.check(actions.skillsLearned() == 0 && actions.attributesBought() == 0
                            && data.getGold() == (left == 200 ? PlayerData.OPENING_PURSE_GOLD : 0),
                    "no spending before the first planning slot");
        } else {
            checkLoadout(suite, bot);
        }
    }

    private static void checkLoadout(ArenaFixtureChecks.Suite suite, AiHeroPlayer bot) {
        var data = PlayerDataProvider.get(bot);
        var seat = AiMatchRuntime.seat(bot.getUUID());
        var brain = (AiTacticalBrain) AiMatchRuntime.controller(bot.getUUID());
        var router = (AiHeroCombatRouter) brain.heroPlugin();
        var hero = CharacterType.byId(data.getCharacterId());
        var build = router.build();
        suite.check(build.buildName().equals(router.buildName()) && data.skillLevel(build.passiveId()) > 0
                        && data.getSkillPoints() == 0 && data.spentSkillPoints() == 1
                        && build.legalSkillIds().containsAll(data.getSkillLevels().keySet()),
                "AI learns its own build before combat and retains it: " + hero);
        boolean charm = AiProgressionManager.isDesignatedAntiStealthSeat(seat) && AiMatchRuntime.seats().stream()
                .anyMatch(other -> other.faction() != seat.faction() && "yingxiao".equals(other.lockedCharacterId()));
        var primary = build.attributePriority().getFirst();
        long spent = charm ? TacticalSupplySystem.supplyPrice("true_sight_charm") : FirstGroupGrowth.price(primary, 0);
        suite.check(data.getMatchGoldEarned() == PlayerData.OPENING_PURSE_GOLD
                        && data.getGold() == PlayerData.OPENING_PURSE_GOLD - spent
                        && data.firstGroupAttribute(primary) == (charm ? 0 : 1)
                        && bot.getInventory().countItem(ModItems.TRUE_SIGHT_CHARM.get()) == (charm ? 1 : 0)
                        && !TacticalSupplySystem.hasActiveTrueSight(bot),
                "one opening purchase, including the designated anti-stealth exception: " + hero);
    }

    void check(boolean condition, String message) { suite.check(condition, message); }
    long now() { return now; }
    MatchSeat seat() { return AiMatchRuntime.seat(actor.getUUID()); }
    void opponent(AiHeroPlayer chosen, double distance) {
        target.setPos(403.5, 64, 92.5);
        target = chosen;
        target.setPos(actor.position().add(distance, 0, 0));
        face(target.getEyePosition());
    }

    AiHeroPlayer target() { return target; }
    AiHeroPlayer ally() { return ally; }
    AiReactionBuffer memory() { return memory; }
    AiHeroCombatRouter router() { return router; }

    AiHeroPlayer hero(String id) {
        return AiMatchRuntime.aiPlayers().stream()
                .filter(p -> id.equals(AiMatchRuntime.seat(p.getUUID()).lockedCharacterId())).findFirst().orElseThrow();
    }

    private void checkProgression(String id, boolean alternate) {
        checkProgression(id, new AiProgressionManager(CharacterType.byId(id), alternate));
    }

    private void checkProgression(String id, AiProgressionManager progression) {
        actor = hero(id);
        var data = PlayerDataProvider.get(actor);
        data.refundAllSkillPointsForTraining();
        for (int level = 1; level <= 20; level++) {
            data.setLevel(level);
            if (level == 1) data.refundAllSkillPointsForTraining();
            FirstGroupGrowth.initialize(actor, data);
            now += 10 + Math.floorMod(seat().seatIndex() - now, 10);
            suite.clock(now);
            progression.tickProgression(actor, seat(), obs(), AiActionGateway.INSTANCE, now);
            check(data.getSkillPoints() == 0, "spends level " + level + " point for " + progression.build().buildName());
        }
        var ids = progression.build().legalSkillIds();
        check(data.getSkillLevels().size() == 5 && ids.stream().allMatch(k -> data.skillLevel(k) > 0),
                "legal progression through action gateway for " + progression.build().buildName());
    }

    AiHeroPlayer setup(String id, boolean alternate, double distance) {
        return setup(id, new AiProgressionManager(CharacterType.byId(id), alternate), distance);
    }

    AiHeroPlayer setup(String id, AiProgressionManager progression, double distance) {
        now += 20;
        suite.clock(now);
        actor = hero(id);
        target = ally = null;
        shot = null;
        for (var bot : AiMatchRuntime.aiPlayers()) {
            AbilityRuntime.clear(bot);
            bot.motion().clearLifeState();
            ModShieldSystem.clearFor(bot);
            var data = PlayerDataProvider.get(bot);
            data.getBuffs().keySet().forEach(k -> data.setBuff(k, 0));
            data.clearSkillCooldowns();
            data.setPlacementType(0);
            bot.setPos(403.5, 64, 92.5);
            bot.setDeltaMovement(Vec3.ZERO);
            bot.setOnGround(true);
            bot.setHealth(bot.getMaxHealth());
            bot.damageCooldownTime = 0;
            if (bot == actor) continue;
            if (AiMatchRuntime.seat(bot.getUUID()).faction() == seat().faction()) {
                if (ally == null) ally = bot;
            } else if (target == null) target = bot;
        }
        var hero = CharacterType.byId(id);
        var build = progression.build();
        var data = PlayerDataProvider.get(actor);
        data.setLevel(12);
        data.refundAllSkillPointsForTraining();
        FirstGroupGrowth.initialize(actor, data);
        data.setSkillLevel(build.passiveId(), 4);
        data.setSkillLevel(build.normal1Id(), 3);
        data.setSkillLevel(build.normal2Id(), 3);
        data.setSkillLevel(build.majorId(), 4);
        data.setSkillLevel(build.ultimateId(), 2);
        data.setSkillPoints(0);
        data.setMana((float) actor.getAttributeValue(ModAttributes.MAX_MANA));
        actor.setHealth(actor.getMaxHealth());
        actor.setPos(333.5, 64, 92.5);
        target.setPos(333.5 + distance, 64, 92.5);
        face(target.getEyePosition());
        router = new AiHeroCombatRouter(hero, progression, null, null);
        memory = new AiReactionBuffer(AiDifficulty.NORMAL, 379L);
        return actor;
    }

    /** Cross-check every slot on the actual seated player. The duel half applies the real
     * preparation and isolates the opponent here. Ring and series use the dedicated duel tests. */
    private void verifyBranches(String id) {
        var type = CharacterType.byId(id);
        for (int mask = 0; mask < 8; mask++) {
            var branches = AiBranches.fromMask(mask);
            var tier = AiDifficulty.values()[mask % AiDifficulty.values().length];
            var tactics = new AiDuelTactics(tier, null);
            var opponent = CharacterType.YINGXIAO;
            var progression = new AiProgressionManager(type, branches.majorB(), branches);
            checkProgression(id, progression);
            for (boolean duel : new boolean[]{false, true}) {
                String key = id + "/" + mask + "/" + (duel ? "duel" : "lane") + "/" + tier;
                var route = duel ? new AiProgressionManager(type, tactics.alternate(), branches) : progression;
                setup(id, route, type == CharacterType.CENDU ? 5 : AiHeroPool.roleOf(type).isRanged() ? 7 : 2.6);
                var data = PlayerDataProvider.get(actor);
                if (duel) {
                    var build = DuelBots.loadout(type, opponent, tactics, branches);
                    check(build.branches() == mask && build.pointsLeft() == 0 && build.spent() <= DuelBuild.BUDGET
                            && DuelBuild.decode(build.encode()) != null, key + " budget");
                    build.apply(actor);
                    check(data.getGold() == build.remaining() && data.getLevel() == 15, key + " applied");
                    data.setMana((float) actor.getAttributeValue(ModAttributes.MAX_MANA));
                }
                int[] slots = {mask & 1, 2, 3, 4 + (mask >> 1 & 1), 6 + (mask >> 2)};
                for (int i = 0; i < slots.length; i++) {
                    var skill = com.myriad.character.FirstGroupSkills.node(id, slots[i]);
                    check(skill.getId().equals(router.build().legalSkillIds().get(i))
                            && data.skillLevel(skill.getId()) > 0, key + " bound slot " + i);
                }
                check(data.getSkillLevels().size() == 5, key + " no incompatible skills");
                com.myriad.combat.BasicAttackSystem.clearFor(actor.getUUID());
                com.myriad.combat.VanillaMeleeAttack.resetAttackRecovery(actor);
                isolateDuel = duel;
                prime(tier);
                float start = target.getHealth();
                for (int step = 0; step < ("keheng".equals(data.getCharacterId()) ? 65 : 45) && target.getHealth() >= start; step++) {
                    var command = think(AiMicroEngine.Stance.ENGAGE);
                    if (command.aimPoint() != null) face(command.aimPoint());
                    act();
                    advance(1);
                }
                float inflicted = start - target.getHealth();
                com.myriad.Myriad.LOGGER.info("[ai-branches] {} damage={} shield={} mana={} ranks={}",
                        key, inflicted, ModShieldSystem.value(actor), data.getMana(), data.getSkillLevels());
                isolateDuel = false;
                check(inflicted > 0, key + " resolves an attack through the real gateway");
            }
        }
    }

    void face(Vec3 point) {
        Vec3 delta = point.subtract(actor.getEyePosition());
        actor.setYRot((float) Math.toDegrees(Math.atan2(-delta.x, delta.z)));
        actor.setXRot((float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())));
    }

    AiObservation obs() { return frame(now); }

    private AiObservation frame(long at) {
        var raw = AiPerceptionBuilder.observe(actor.level(), actor, seat(), at);
        if (shot != null) return new AiObservation(at, raw.self(), raw.allies(), raw.visibleEnemies(),
                raw.objectives(), raw.camps(), raw.visibleBarriers(), List.of(shot), raw.teamSignals(), raw.arena(),
                raw.enemyCues(), raw.ownerHints(), raw.visibleActors(), raw.visibleEmplacements(), raw.mapOrders(),
                raw.dangerZones(), raw.benefits(), raw.scouting());
        if (!isolateDuel) return raw;
        var opponent = target.getUUID();
        var arena = raw.arena();
        var arenaFrame = new AiObservation.ArenaContext(0, arena.tempo(), null, null,
                null, null, List.of(), false, false, false, 1, 0);
        return new AiObservation(at, raw.self(), List.of(),
                raw.visibleEnemies().stream().filter(e -> e.id().equals(opponent)).toList(),
                List.of(), List.of(), raw.visibleBarriers(), raw.visibleHazards(), List.of(), arenaFrame,
                raw.enemyCues().stream().filter(e -> e.id().equals(opponent)).toList(), raw.ownerHints(),
                raw.visibleActors(), raw.visibleEmplacements(), List.of(), raw.dangerZones(), raw.benefits(),
                AiObservation.Scouting.NONE);
    }

    void prime() { prime(AiDifficulty.NORMAL); }

    void prime(AiDifficulty tier) {
        memory = new AiReactionBuffer(tier, CandidateChecks.seed());
        for (long t = now - 16; t <= now; t++) {
            memory.ingest(frame(t), t);
        }
    }

    AimAndMoveOverride think(AiMicroEngine.Stance stance) {
        effective = memory.latestAvailable().withSelf(obs().self());
        Vec3 goal = stance == AiMicroEngine.Stance.RETREAT ? effective.arena().ownFountain() : target.position();
        micro = new AiMicroEngine.Decision(stance, target.getUUID(), null, goal, null, Vec3.ZERO, false, false);
        return router.prepareAimAndMove(actor, seat(), effective, memory, micro, now);
    }

    void act() {
        router.onTickCombat(actor, seat(), effective, memory, micro, actor.motion(), AiActionGateway.INSTANCE, now);
    }

    /** Skill timelines and perception only. Ordinary player timers, movement and controls remain frozen. */
    void advance(int ticks) {
        step(ticks, false);
    }

    /** Process authoritative movement and player timers, including the ability tick, exactly once per tick. */
    void drive(int ticks) {
        step(ticks, true);
    }

    void advanceClock(int ticks) {
        now += ticks;
        suite.clock(now);
    }

    private void step(int ticks, boolean physics) {
        for (int i = 0; i < ticks; i++) {
            suite.clock(++now);
            com.myriad.character.skills.keheng.KehengTimeFields.tick(actor.level());
            if (physics) actor.tickAuthoritative(now);
            else AbilityRuntime.tick(actor);
            memory.ingest(obs(), now);
        }
    }
}
