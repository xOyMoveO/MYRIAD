package com.myriad.game.match;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.ability.AbilityRuntime;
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
import com.myriad.game.ai.engine.AiTacticalBrain.HeroCombatPlugin.AimAndMoveOverride;
import com.myriad.game.ai.tactics.AiHeroCombatRouter;
import com.myriad.game.ai.tactics.AiProgressionManager;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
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

    private AiPolicyFixture(ArenaFixtureChecks.Suite suite, long now) {
        this.suite = suite;
        this.now = now;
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

    public static void special(GameTestHelper helper) {
        run(helper, List.of("qinuo", "yinzhe", "huzuo", "chixiao", "luoxia", "hanze"), AiSpecialPolicyChecks::run);
    }

    private interface Check {
        void run(AiPolicyFixture fixture) throws Exception;
    }

    private static void run(GameTestHelper helper, List<String> heroes, Check test) {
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
                seats.add(MatchSeat.Spec.ai(side, AiDifficulty.NORMAL, AiStatAssist.NONE, id));
            }
            suite.check(gm.startSeatedMatch(server, List.of(), seats), "enter 3v3 draft");
            long time = server.overworld().getGameTime();
            for (int i = 0; i < 750 && gm.getPhase() != GameManager.Phase.PLAYING; i++) {
                suite.clock(++time);
                gm.tick(server, time);
                AiMatchRuntime.tickServer(server, time);
            }
            suite.check(gm.getPhase() == GameManager.Phase.PLAYING, "six pinned heroes start playing");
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

    void check(boolean condition, String message) { suite.check(condition, message); }
    long now() { return now; }
    MatchSeat seat() { return AiMatchRuntime.seat(actor.getUUID()); }
    AiHeroPlayer target() { return target; }
    AiHeroPlayer ally() { return ally; }
    AiReactionBuffer memory() { return memory; }
    AiHeroCombatRouter router() { return router; }

    AiHeroPlayer hero(String id) {
        return AiMatchRuntime.aiPlayers().stream()
                .filter(p -> id.equals(AiMatchRuntime.seat(p.getUUID()).lockedCharacterId())).findFirst().orElseThrow();
    }

    private void checkProgression(String id, boolean alternate) {
        actor = hero(id);
        var progression = new AiProgressionManager(CharacterType.byId(id), alternate);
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
        now += 20;
        suite.clock(now);
        actor = hero(id);
        target = ally = null;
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
        var progression = new AiProgressionManager(hero, alternate);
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

    void face(Vec3 point) {
        Vec3 delta = point.subtract(actor.getEyePosition());
        actor.setYRot((float) Math.toDegrees(Math.atan2(-delta.x, delta.z)));
        actor.setXRot((float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())));
    }

    AiObservation obs() { return AiPerceptionBuilder.observe(actor.level(), actor, seat(), now); }

    void prime() {
        memory = new AiReactionBuffer(AiDifficulty.NORMAL, 379L);
        for (long t = now - 16; t <= now; t++) {
            memory.ingest(AiPerceptionBuilder.observe(actor.level(), actor, seat(), t), t);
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

    private void step(int ticks, boolean physics) {
        for (int i = 0; i < ticks; i++) {
            suite.clock(++now);
            if (physics) actor.tickAuthoritative(now);
            else AbilityRuntime.tick(actor);
            memory.ingest(obs(), now);
        }
    }
}
