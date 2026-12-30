package com.myriad.game.match;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.character.skills.chixiao.CrimsonParrySkill;
import com.myriad.character.skills.chixiao.MountainCleaveSkill;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.character.skills.luoxia.LuoxiaRework;
import com.myriad.character.skills.tianxing.ThunderArcSkill;
import com.myriad.character.skills.tianxing.ThunderResonanceSkill;
import com.myriad.character.skills.tianxing.ThunderSlashSkill;
import com.myriad.character.skills.xuanchen.PairedPortalSkill;
import com.myriad.character.skills.yunsheng.CloudEscortSkill;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.combat.MagicBullet;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiPerceptionBuilder;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.tactics.AiFarmTarget;
import com.myriad.game.ai.tactics.AiHeroCombatRouter;
import com.myriad.game.ai.tactics.AiMacroPlanner.Directive;
import com.myriad.game.ai.tactics.AiProgressionManager;
import com.myriad.game.ai.tactics.AiSkillPlacement;
import com.myriad.game.ai.tactics.AiSupportPlan;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.player.PlayerDataProvider;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Choice-to-input regression checks using observed targets and a real six-seat fixture. */
public final class AiHeroDecisionsChecks {
    private AiHeroDecisionsChecks() {}

    public static void run(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var suite = new ArenaFixtureChecks.Suite(server);
        try {
            suite.install();
            suite.command("myriad mod on");
            suite.command("myriad arena 3v3");
            selectionChecks(suite);
            var gm = GameManager.get();
            suite.check(gm.startSeatedMatch(server, List.of(), List.of(
                    ai(Faction.GUARDIAN, "qingluo"), ai(Faction.GUARDIAN, "chixiao"),
                    ai(Faction.GUARDIAN, "hanze"), ai(Faction.DESTRUCTION, "fenjue"),
                    ai(Faction.DESTRUCTION, "luoxia"), ai(Faction.DESTRUCTION, "tianxing"))),
                    "six AI heroes enter a common fixture");
            long now = server.overworld().getGameTime();
            for (int i = 0; i < 750 && gm.getPhase() != GameManager.Phase.PLAYING; i++) {
                suite.clock(++now);
                gm.tick(server, now);
                AiMatchRuntime.tickServer(server, now);
            }
            suite.check(gm.getPhase() == GameManager.Phase.PLAYING, "playing");
            for (var ai : AiMatchRuntime.aiPlayers()) ai.setPos(403.5, 64, 92.5);
            var healer = hero("qingluo");
            for (int x = 322; x <= 350; x++) {
                healer.level().setBlockAndUpdate(new BlockPos(x, 63, 92), Blocks.STONE.defaultBlockState());
                for (int y = 64; y <= 66; y++) {
                    healer.level().setBlockAndUpdate(new BlockPos(x, y, 92), Blocks.AIR.defaultBlockState());
                }
            }
            checkRaisedStructures(suite, healer, hero("chixiao"), now);
            checkActualHeal(suite, healer, hero("chixiao"), now);
            checkRetreatCover(suite, hero("chixiao"), hero("fenjue"), now);
            checkEscape(suite, hero("chixiao"), hero("fenjue"), now);
            checkActualWall(suite, hero("hanze"), hero("fenjue"), now + 1);
            checkRecast(suite, healer, now + 10, "g2_qingluo_ua");
            checkRecast(suite, hero("hanze"), now + 50, "g2_hanze_ua");
            checkNativeReach(suite, now + 100);
            checkParry(suite, now + 260);
            checkGrove(suite, healer, hero("chixiao"), hero("fenjue"), now + 400);
            checkMarkerTurn(suite, now + 600);
            checkIceCover(suite, healer, hero("hanze"), hero("fenjue"), now + 1000);
            checkPressure(suite, now + 1200);
            checkBowTiming(suite, now + 1800);
            checkCounterRange(suite, now + 2300);
            checkInterruptedRecall(suite, now + 2400);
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

    private static MatchSeat.Spec ai(Faction side, String hero) {
        return MatchSeat.Spec.ai(side, AiDifficulty.NORMAL, AiStatAssist.NONE, hero);
    }

    private static void checkBowTiming(ArenaFixtureChecks.Suite suite, long now) {
        var bow = hero("luoxia");
        var victim = hero("chixiao");
        var seat = AiMatchRuntime.seat(bow.getUUID());
        int previous = Integer.MAX_VALUE;
        for (var tier : AiDifficulty.values()) {
            now += 50;
            suite.clock(now);
            AbilityRuntime.clear(bow);
            LuoxiaBow.clear(bow);
            bow.setPos(324.5, 64, 92.5);
            victim.setPos(336.5, 64, 92.5);
            victim.setHealth(victim.getMaxHealth());
            victim.damageCooldownTime = 0;
            var data = PlayerDataProvider.get(bow);
            data.setSkillLevel("luoxia_steady_dusk", 0);
            data.setSkillLevel("luoxia_chase_dusk", 1);
            data.setSkillPoints(0);
            data.setMana(0);
            data.getSkillLevels().keySet().forEach(k -> data.setCooldown(k, 200));
            var router = new AiHeroCombatRouter(CharacterType.LUOXIA,
                    new AiProgressionManager(CharacterType.LUOXIA, false), null, null);
            var memory = new AiReactionBuffer(tier, 284L);
            var decision = new AiMicroEngine.Decision(AiMicroEngine.Stance.POKE, victim.getUUID(), null,
                    bow.position(), null, Vec3.ZERO, false, false);
            int open = -1, release = -1, second = -1;
            for (int i = 0; i < 44; i++) {
                suite.clock(++now);
                LuoxiaBow.tick(bow);
                AbilityRuntime.tick(bow);
                var frame = AiPerceptionBuilder.observe(bow.level(), bow, seat, now);
                memory.ingest(frame, now);
                if (memory.latestAvailable() == null) continue;
                var obs = memory.latestAvailable().withSelf(frame.self());
                var command = router.prepareAimAndMove(bow, seat, obs, memory, decision, now);
                if (command.aimPoint() != null) face(bow, command.aimPoint());
                boolean sweet = LuoxiaBow.inSweetSpot(bow);
                if (open < 0 && sweet) open = i;
                router.onTickCombat(bow, seat, obs, memory, decision, bow.motion(), AiActionGateway.INSTANCE, now);
                if (release < 0 && sweet && !LuoxiaBow.drawing(bow)) release = i;
                if (release >= 0 && second < 0 && LuoxiaBow.drawing(bow)) second = i;
            }
            float loss = victim.getMaxHealth() - victim.getHealth();
            System.out.println("[ai-bow] " + tier + " opened=" + open + " release=" + release
                    + " next=" + second + " damage=" + loss);
            suite.check(open >= 0 && release > open && second > release && second - open < previous && loss > 0,
                    tier + " releases in the real sweet spot, hits and renocks faster than the previous tier");
            previous = second - open;
        }
    }

    private static void checkCounterRange(ArenaFixtureChecks.Suite suite, long now) {
        var actor = hero("tianxing");
        var seat = AiMatchRuntime.seat(actor.getUUID());
        var data = PlayerDataProvider.get(actor);
        suite.clock(now);
        AbilityRuntime.clear(actor);
        data.getSkillLevels().keySet().forEach(k -> data.setCooldown(k, 100));
        String arc = FirstGroupSkills.node("tianxing", 3).getId();
        data.setSkillLevel(arc, 1);
        data.setMana(200);
        data.setCooldown(arc, 0);
        var armed = AiPerceptionBuilder.observe(actor.level(), actor, seat, now);
        data.setCooldown(arc, 60);
        var cooling = AiPerceptionBuilder.observe(actor.level(), actor, seat, now);
        data.setCooldown(arc, 0);
        data.setMana(0);
        var dry = AiPerceptionBuilder.observe(actor.level(), actor, seat, now);
        suite.check(armed.self().counterReach() >= 17 && cooling.self().counterReach() < 5
                && dry.self().counterReach() < 5, "A ready arc can answer tower pressure only with mana and cooldown");
    }

    private static void checkInterruptedRecall(ArenaFixtureChecks.Suite suite, long now) {
        var actor = hero("chixiao");
        var seat = AiMatchRuntime.seat(actor.getUUID());
        var brain = new com.myriad.game.ai.engine.AiTacticalBrain(seat, 271);
        for (var bot : AiMatchRuntime.aiPlayers()) bot.setPos(405, 64, 92.5);
        actor.setPos(324.5, 64, 92.5);
        actor.setDeltaMovement(Vec3.ZERO);
        actor.setOnGround(true);
        suite.clock(now);
        var gateway = AiActionGateway.INSTANCE;
        suite.check(gateway.requestRecall(actor).accepted(), "Begin a real recall before anyone appears");
        for (int i = 1; i <= 32; i++) {
            suite.clock(++now);
            if (i == 14) hero("luoxia").setPos(349.5, 64, 92.5);
            com.myriad.game.lobby.RecallSystem.tick(actor);
            brain.tick(actor, seat, actor.motion(), gateway, now);
            if (i == 14) suite.check(com.myriad.game.lobby.RecallSystem.isChanneling(actor),
                    "Unreleased sight cannot cancel a channel early");
            if (!com.myriad.game.lobby.RecallSystem.isChanneling(actor)) {
                suite.check(i > 14 && brain.reactionBuffer().latestAvailable().visibleEnemies().stream()
                        .anyMatch(e -> e.characterId().equals("luoxia")), "Respond to the released threat");
                return;
            }
        }
        throw new AssertionError("Channel survived a newly visible archer within pursuit reach");
    }

    private static void checkPressure(ArenaFixtureChecks.Suite suite, long now) {
        suite.clock(now);
        for (var p : AiMatchRuntime.aiPlayers()) {
            AbilityRuntime.clear(p);
            p.motion().clearLifeState();
            p.setPos(403.5, 64, 92.5);
            p.setDeltaMovement(Vec3.ZERO);
            p.setHealth(p.getMaxHealth());
            var data = PlayerDataProvider.get(p);
            data.setSkillPoints(0);
            data.getSkillLevels().keySet().forEach(skill -> data.setCooldown(skill, 180));
        }
        var victim = hero("fenjue");
        var poke = new AiMicroEngine.Decision(AiMicroEngine.Stance.POKE, victim.getUUID(), null,
                null, null, Vec3.ZERO, false, false);
        for (var type : List.of(CharacterType.HANZE, CharacterType.QINGLUO)) {
            var actor = hero(type.getId());
            actor.setPos(322.5, 64, 92.5);
            var combat = new AiHeroCombatRouter(type, new AiProgressionManager(type, false), null, null);
            MagicBullet.clearFor(actor.getUUID());
            victim.setPos(actor.position().add(MagicBullet.MAX_RANGE + 1.5, 0, 0));
            reachAttempt(actor, combat, poke, now);
            suite.check(MagicBullet.remaining(actor) == 0, type + " holds outside the edge");
            victim.setPos(actor.position().add(MagicBullet.MAX_RANGE + 1, 0, 0));
            var escape = new AiMicroEngine.Decision(AiMicroEngine.Stance.RETREAT, victim.getUUID(), null,
                    actor.position().add(-8, 0, 0), null, Vec3.ZERO, false, false);
            reachAttempt(actor, combat, escape, ++now);
            var cover = new AiMicroEngine.Decision(AiMicroEngine.Stance.POKE, victim.getUUID(),
                    hero("chixiao").getUUID(), null, null, Vec3.ZERO, false, false);
            reachAttempt(actor, combat, cover, ++now);
            var hiding = new AiMicroEngine.Decision(AiMicroEngine.Stance.POKE, victim.getUUID(), null,
                    null, null, Vec3.ZERO, false, false, true);
            reachAttempt(actor, combat, hiding, ++now);
            suite.check(MagicBullet.remaining(actor) == 0, type + " skips pressure while escaping, covering or hiding");
            reachAttempt(actor, combat, poke, ++now);
            suite.check(MagicBullet.remaining(actor) > 0, type + " fires a real basic just past reach");
            // Clear the weapon only, to test the separate per-seat pressure timer.
            MagicBullet.clearFor(actor.getUUID());
            reachAttempt(actor, combat, poke, now + 58);
            suite.check(MagicBullet.remaining(actor) == 0, type + " does not spam the edge");
            victim.setPos(actor.position().add(MagicBullet.MAX_RANGE, 0, 0));
            reachAttempt(actor, combat, poke, now + 59);
            suite.check(MagicBullet.remaining(actor) > 0, type + " still fires at normal maximum range");
            MagicBullet.clearFor(actor.getUUID());
            victim.setPos(actor.position().add(MagicBullet.MAX_RANGE + 1, 0, 0));
            now += 60;
            suite.clock(now);
            reachAttempt(actor, combat, poke, now);
            suite.check(MagicBullet.remaining(actor) > 0, type + " can pressure again after 60 ticks");
            MagicBullet.clearFor(actor.getUUID());
            actor.setPos(403.5, 64, 92.5);
        }

        var bow = hero("luoxia");
        var target = hero("chixiao");
        var track = new AiMicroEngine.Decision(AiMicroEngine.Stance.POKE, target.getUUID(), null,
                null, null, Vec3.ZERO, false, false);
        bow.setPos(322.5, 64, 92.5);
        for (boolean steady : new boolean[]{false, true}) {
            LuoxiaBow.clear(bow);
            var build = new AiProgressionManager(CharacterType.LUOXIA, steady);
            var combat = new AiHeroCombatRouter(CharacterType.LUOXIA, build, null, null);
            PlayerDataProvider.get(bow).setSkillLevel("luoxia_steady_dusk", steady ? 1 : 0);
            double reach = steady ? LuoxiaRework.STEADY_RANGE : LuoxiaBow.NORMAL_RANGE;
            target.setPos(bow.position().add(reach + 1.5, 0, 0));
            reachAttempt(bow, combat, track, ++now);
            suite.check(!LuoxiaBow.drawing(bow), "holds beyond the bow edge at " + reach);
            target.setPos(bow.position().add(reach + 1, 0, 0));
            reachAttempt(bow, combat, track, ++now);
            suite.check(LuoxiaBow.drawing(bow), "draws just past bow reach " + reach);
            target.setInvisible(true);
            try {
                reachAttempt(bow, combat, track, ++now);
                suite.check(!LuoxiaBow.drawing(bow), "cancels the pressure draw when sight is lost");
            } finally {
                target.setInvisible(false);
            }
            target.setPos(bow.position().add(reach - .1, 0, 0));
            reachAttempt(bow, combat, track, ++now);
            suite.check(LuoxiaBow.drawing(bow), "no gap just inside normal bow reach " + reach);
        }
    }

    private static void checkMarkerTurn(ArenaFixtureChecks.Suite suite, long now) {
        suite.clock(now);
        for (var bot : AiMatchRuntime.aiPlayers()) bot.setPos(403.5, 64, 92.5);
        var player = hero("luoxia");
        var seat = AiMatchRuntime.seat(player.getUUID());
        var victim = hero("hanze");
        player.setPos(324.5, 64, 92.5);
        victim.setPos(338.5, 64, 92.5);
        victim.setHealth(victim.getMaxHealth());
        var progression = new AiProgressionManager(CharacterType.LUOXIA, false);
        var data = PlayerDataProvider.get(player);
        var marker = progression.build().normal1Id();
        data.setSkillLevel(marker, 1);
        data.setCooldown(marker, 0);
        data.setMana(400);
        data.setSkillPoints(0);
        var router = new AiHeroCombatRouter(CharacterType.LUOXIA, progression, null, null);
        var memory = new AiReactionBuffer(AiDifficulty.HARD, 60L);
        var focus = new AiMicroEngine.Decision(AiMicroEngine.Stance.POKE, victim.getUUID(), null,
                victim.position(), null, Vec3.ZERO, false, false);
        memory.ingest(AiPerceptionBuilder.observe(player.level(), player, seat, now), now + 4);
        for (int i = 0; i < 2; i++) {
            suite.clock(now + 4 + i);
            var obs = memory.latestAvailable();
            var aim = router.prepareAimAndMove(player, seat, obs, memory, focus, now + 4 + i);
            face(player, aim.aimPoint());
            if (i == 0) player.setYRot(player.getYRot() + 9);
            router.onTickCombat(player, seat, obs, memory, focus, player.motion(), AiActionGateway.INSTANCE, now + 4 + i);
            suite.check((data.getCooldown(marker) > 0) == (i == 1),
                    "Luoxia corrects the reticle before using the marker without committing to a basic draw, tick " + i);
        }
    }

    private static void checkParry(ArenaFixtureChecks.Suite suite, long now) {
        suite.clock(now);
        var fighter = hero("chixiao");
        var target = hero("tianxing");
        var seat = AiMatchRuntime.seat(fighter.getUUID());
        var progression = new AiProgressionManager(CharacterType.CHIXIAO, false);
        var combat = new AiHeroCombatRouter(CharacterType.CHIXIAO, progression, null, null);
        var data = PlayerDataProvider.get(fighter);
        fighter.setPos(334.5, 64, 92.5);
        fighter.setHealth(fighter.getMaxHealth() * .5f);
        fighter.setDeltaMovement(Vec3.ZERO);
        target.setPos(337.5, 64, 92.5);
        data.setSkillPoints(0);
        data.setMana(400);
        data.setSkillLevel("g2_chixiao_mb", 0);
        for (var skill : List.of(progression.build().normal1Id(), progression.build().majorId())) {
            data.setSkillLevel(skill, 1);
            data.setCooldown(skill, 0);
        }
        var engage = new AiMicroEngine.Decision(AiMicroEngine.Stance.ENGAGE, target.getUUID(), null,
                target.position(), null, Vec3.ZERO, false, false);
        target.setYRot(90);
        target.setXRot(0);
        reachAttempt(fighter, combat, engage, now);
        suite.check(ChixiaoValor.isBracing(fighter), "Chixiao opens with parry under pressure");

        long release = now + CrimsonParrySkill.BRACE_TICKS;
        suite.clock(release - 1);
        var obs = AiPerceptionBuilder.observe(fighter.level(), fighter, seat, release - 1);
        var memory = new AiReactionBuffer(AiDifficulty.NORMAL, 51L);
        var unseen = new AiObservation(release - 1, obs.self(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), obs.arena());
        suite.check(combat.prepareAimAndMove(fighter, seat, unseen, memory, engage, release + 18).aimPoint() == null,
                "the parry cannot track a target without a released observation");
        memory.ingest(obs, release - 1);
        memory.flushAvailable(release + 19);
        var aim = combat.prepareAimAndMove(fighter, seat, obs, memory, null, release + 19);
        suite.check(target.getUUID().equals(aim.targetId()) && !combat.wantsJumpCrit(),
                "parry keeps tracking the observed target without a new engagement order");
        // Pressing Q just before release would impose a four-tick rejection backoff.
        reachAttempt(fighter, combat, engage, release - 1);
        suite.clock(release);
        AbilityRuntime.tick(fighter);
        reachAttempt(fighter, combat, engage, release);
        var winding = AbilityRuntime.winding(fighter);
        suite.check(winding != null && winding.skill instanceof MountainCleaveSkill,
                "no invalid Q during parry delays the first legal cleave");
        AbilityRuntime.cancel(fighter);
    }

    private static void checkNativeReach(ArenaFixtureChecks.Suite suite, long now) throws ReflectiveOperationException {
        suite.clock(now);
        for (var ai : AiMatchRuntime.aiPlayers()) ai.setPos(403.5, 64, 92.5);
        var actor = hero("tianxing");
        var target = hero("chixiao");
        var blocker = hero("luoxia");
        var seat = AiMatchRuntime.seat(actor.getUUID());
        var data = PlayerDataProvider.get(actor);
        var progression = new AiProgressionManager(CharacterType.TIANXING, true);
        var build = progression.build();
        var combat = new AiHeroCombatRouter(CharacterType.TIANXING, progression, null, null);
        actor.setPos(334.5, 64, 92.5);
        actor.setDeltaMovement(Vec3.ZERO);
        actor.setOnGround(true);
        target.setPos(339.75, 64, 92.5);
        target.setHealth(target.getMaxHealth());
        target.setDeltaMovement(Vec3.ZERO);
        target.damageCooldownTime = 0;
        data.setSkillLevel(build.passiveId(), 1);
        data.setSkillLevel(build.normal1Id(), 1);
        data.setSkillPoints(0);
        data.setMana(400);
        data.setCooldown(build.normal1Id(), 40);
        // Control only the test player's attack ticker. All inputs go through the live gateway.
        var ticker = net.minecraft.world.entity.LivingEntity.class.getDeclaredField("attackStrengthTicker");
        ticker.setAccessible(true);
        ticker.setInt(actor, 200);
        var engage = new AiMicroEngine.Decision(AiMicroEngine.Stance.ENGAGE, target.getUUID(), null,
                target.position(), null, Vec3.ZERO, false, false);
        var retreat = new AiMicroEngine.Decision(AiMicroEngine.Stance.RETREAT, target.getUUID(), null,
                actor.position().add(-12, 0, 0), null, Vec3.ZERO, false, false);
        float before = target.getHealth();
        face(actor, target.position().add(0, 1.25, 0));
        suite.check(Math.abs(actor.entityInteractionRange() - BasicAttackSystem.MELEE_REACH) < .001,
                "a seated melee hero starts with the real equipment reach");
        reachAttempt(actor, combat, engage, now);
        suite.check(target.getHealth() == before, "ordinary reach does not grant a five-block swing");
        ThunderResonanceSkill.onCircuitOrParalysis(actor);
        suite.check(Math.abs(actor.entityInteractionRange() - ThunderResonanceSkill.ARC_RANGE) < .001,
                "resonance primes a longer native ray");
        var live = AiPerceptionBuilder.observe(actor.level(), actor, seat, now);
        var unseen = new AiObservation(now, live.self(), live.allies(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), live.arena());
        var memory = new AiReactionBuffer(AiDifficulty.NORMAL, 50L);
        suite.check(combat.prepareAimAndMove(actor, seat, unseen, memory, engage, now).aimPoint() == null,
                "an extended swing cannot find a hidden opponent");
        combat.onTickCombat(actor, seat, unseen, memory, engage, actor.motion(), AiActionGateway.INSTANCE, now);
        blocker.setPos(337, 64, 92.5);
        reachAttempt(actor, combat, engage, now + 1);
        blocker.setPos(403.5, 64, 92.5);
        ticker.setInt(actor, 0);
        reachAttempt(actor, combat, engage, now + 2);
        suite.check(target.getHealth() == before && data.getBuff(build.passiveId()) > 0,
                "friendly screening and incomplete recovery preserve the primed swing");
        ticker.setInt(actor, 200);
        data.setCooldown(build.normal1Id(), 0);
        var ready = AiPerceptionBuilder.observe(actor.level(), actor, seat, now + 3);
        memory.ingest(ready, now + 3);
        memory.flushAvailable(now + 23);
        var escape = combat.prepareAimAndMove(actor, seat, ready, memory, retreat, now + 23);
        suite.check(escape.aimPoint() != null && escape.aimPoint().y < actor.getY(),
                "a primed basic cannot displace a defensive blink");
        // At 5.25 blocks a ten-degree yaw error clears both the body and the .28-block
        // assisted margin. An attempted whiff would arm the NORMAL five-tick retry.
        reachAttempt(actor, combat, engage, now + 4, 10);
        suite.check(target.getHealth() == before && data.getBuff(build.passiveId()) > 0
                        && data.getCooldown(build.normal1Id()) == 0,
                "pending turn preserves the extended attack and blink");
        reachAttempt(actor, combat, engage, now + 5);
        suite.check(target.getHealth() < before && data.getBuff(build.passiveId()) == 0
                        && data.getCooldown(build.normal1Id()) == 0
                        && Math.abs(actor.entityInteractionRange() - BasicAttackSystem.MELEE_REACH) < .001,
                "an unobstructed extended basic hits at 5.25 blocks and saves the offensive blink");
        target.setPos(338, 64, 92.5);
        target.damageCooldownTime = 0;
        target.setDeltaMovement(Vec3.ZERO);
        data.setCooldown(build.normal1Id(), 40);
        ticker.setInt(actor, 200);
        before = target.getHealth();
        reachAttempt(actor, combat, engage, now + 6);
        suite.check(target.getHealth() < before, "the normal native reach also permits a 3.5-block strike");

        // The same slash build can still fire W while E is on cooldown.
        actor.setPos(329.5, 64, 92.5);
        data.setSkillLevel(build.normal2Id(), 1);
        data.setSkillLevel(build.majorId(), 1);
        for (int slot : new int[] {1, 2}) {
            long tick = now + slot * 40L;
            suite.clock(tick);
            data.setMana(400);
            data.setCooldown(build.normal2Id(), 0);
            data.setCooldown(build.majorId(), slot == 1 ? 40 : 0);
            face(actor, target.position().add(0, 1, 0));
            reachAttempt(actor, combat, engage, tick);
            var winding = AbilityRuntime.winding(actor);
            suite.check(winding != null && winding.skill.slot() == slot, "Tianxing winds up slot " + slot);
            var obs = AiPerceptionBuilder.observe(actor.level(), actor, seat, tick + 1);
            memory.ingest(obs, tick + 1);
            memory.flushAvailable(tick + 21);
            var aim = combat.prepareAimAndMove(actor, seat, obs, memory, engage, tick + 21);
            double speed = slot == 1 ? ThunderArcSkill.SPEED : ThunderSlashSkill.SPEED;
            suite.check(aim.aimPoint() != null && aim.projectileSpeed() == speed * HeroProjectileTuning.SPEED,
                    "Tianxing tracks the active projectile through windup in slot " + slot);
            AbilityRuntime.cancel(actor);
        }

        // The initial target is outside melee reach. After paying W, normal attack
        // selection alone cannot keep the shot on that lane unit during its windup.
        suite.clock(now + 120);
        data.setCooldown(build.normal2Id(), 0);
        data.setMana(400);
        var lane = new AiReactionBuffer(AiDifficulty.NORMAL, 52L);
        UUID unit = UUID.randomUUID();
        for (int i = 0; i < 3; i++) {
            long tick = now + 120 + i;
            var laneState = AiPerceptionBuilder.observe(actor.level(), actor, seat, tick);
            var minion = new AiObservation.ObjectiveView(i == 2 ? UUID.randomUUID() : unit, "MELEE", Faction.GUARDIAN,
                    0, actor.position().add(8, 0, i * .15), 90, 500, null, 16);
            var obs = new AiObservation(tick, laneState.self(), List.of(), List.of(), List.of(minion),
                    List.of(), List.of(), List.of(), List.of(), laneState.arena());
            var shot = combat.prepareAimAndMove(actor, seat, obs, lane, null, tick);
            if (i == 2) {
                suite.check(shot.aimPoint() == null, "a replacement unit cannot inherit the previous arc");
                break;
            }
            suite.check(minion.pos().add(0, 1.15, 0).equals(shot.aimPoint()), "track the delayed lane target during W");
            if (i == 0) {
                face(actor, shot.aimPoint());
                combat.onTickCombat(actor, seat, obs, lane, null, actor.motion(), AiActionGateway.INSTANCE, tick);
                suite.check(AbilityRuntime.winding(actor) != null, "arc windup started against a lane unit");
            }
        }
        AbilityRuntime.cancel(actor);

        // Clearing at range costs a W, and a nearby opponent may force a Q escape.
        // Exercise both sides of the actual learned costs without changing the wallet.
        long tick = now + 125;
        for (int mana : new int[]{130, 200}) {
            tick += 5;
            suite.clock(tick);
            combat.reset();
            data.setMana(mana);
            data.setCooldown(build.normal1Id(), 0);
            data.setCooldown(build.normal2Id(), 0);
            var state = AiPerceptionBuilder.observe(actor.level(), actor, seat, tick);
            var minion = new AiObservation.ObjectiveView(unit, "MELEE", Faction.GUARDIAN, 0,
                    actor.position().add(8, 0, 0), 90, 500, null, 16);
            var threat = new AiObservation.EnemyHeroView(target.getUUID(), "chixiao", AiHeroPool.Role.VANGUARD,
                    actor.position().add(14, 0, 0), Vec3.ZERO, 90, 100, 100, 0, false, false, null, tick);
            var frame = new AiObservation(tick, state.self(), List.of(), List.of(threat), List.of(minion),
                    List.of(), List.of(), List.of(), List.of(), state.arena());
            var shot = combat.prepareAimAndMove(actor, seat, frame, lane, null, tick);
            if (shot.aimPoint() != null) face(actor, shot.aimPoint());
            combat.onTickCombat(actor, seat, frame, lane, null, actor.motion(), AiActionGateway.INSTANCE, tick);
            suite.check((AbilityRuntime.winding(actor) != null) == (mana == 200),
                    "Tianxing preserves 70 mana for blink after a 65 mana lane spell, mana=" + mana);
            AbilityRuntime.cancel(actor);
        }
        for (var tier : AiDifficulty.values()) {
            tick += 5;
            suite.clock(tick);
            combat.reset();
            data.setMana(400);
            data.setCooldown(build.normal2Id(), 0);
            data.setCooldown(build.majorId(), 40);
            var frame = AiPerceptionBuilder.observe(actor.level(), actor, seat, tick);
            var track = new AiReactionBuffer(tier, 7L);
            track.ingest(frame, tick + 12);
            int released = -1;
            for (int offset : new int[]{12, 6, 2}) {
                suite.clock(++tick);
                var reticle = combat.prepareAimAndMove(actor, seat, frame, track, engage, tick + 12);
                face(actor, reticle.aimPoint());
                actor.setYRot(actor.getYRot() + offset);
                combat.onTickCombat(actor, seat, frame, track, engage, actor.motion(), AiActionGateway.INSTANCE, tick + 12);
                if (AbilityRuntime.winding(actor) != null) {
                    released = offset;
                    AbilityRuntime.cancel(actor);
                    break;
                }
            }
            suite.check(released == switch (tier) { case EASY -> 12; case NORMAL -> 6; case HARD -> 2; },
                    "real arc waits for a usable aim at range " + tier + " released=" + released);
        }
    }

    private static void reachAttempt(AiHeroPlayer actor, AiHeroCombatRouter combat, AiMicroEngine.Decision decision, long now) {
        reachAttempt(actor, combat, decision, now, 0);
    }

    private static void reachAttempt(AiHeroPlayer actor, AiHeroCombatRouter combat, AiMicroEngine.Decision decision,
            long now, float yawOffset) {
        var seat = AiMatchRuntime.seat(actor.getUUID());
        var obs = AiPerceptionBuilder.observe(actor.level(), actor, seat, now);
        var memory = new AiReactionBuffer(AiDifficulty.NORMAL, 50L);
        memory.ingest(obs, now);
        memory.flushAvailable(now + 20);
        var aim = combat.prepareAimAndMove(actor, seat, obs, memory, decision, now + 20);
        if (aim.aimPoint() != null) {
            face(actor, aim.aimPoint());
            actor.setYRot(actor.getYRot() + yawOffset);
        }
        combat.onTickCombat(actor, seat, obs, memory, decision, actor.motion(), AiActionGateway.INSTANCE, now + 20);
    }

    private static AiHeroPlayer hero(String id) {
        return AiMatchRuntime.aiPlayers().stream()
                .filter(p -> id.equals(AiMatchRuntime.seat(p.getUUID()).lockedCharacterId())).findFirst().orElseThrow();
    }

    private static void checkRaisedStructures(ArenaFixtureChecks.Suite suite, AiHeroPlayer caster,
            AiHeroPlayer fighter, long now) {
        var level = caster.level();
        var tower = new AiObservation.ObjectiveView(UUID.randomUUID(), "TOWER", Faction.DESTRUCTION, 3,
                new Vec3(336.5, 67, 92.5), 10000, 10000, null, 16);
        var wave = new AiObservation.ObjectiveView(UUID.randomUUID(), "MELEE", Faction.GUARDIAN, 0,
                new Vec3(335.5, 64, 92.5), 200, 200, null, 0);
        caster.setPos(324.5, 64, 92.5);
        for (int y = 64; y <= 67; y++) level.setBlockAndUpdate(new BlockPos(329, y, 92), Blocks.STONE.defaultBlockState());
        var attack = chooseStructure(caster, now, List.of(tower, wave), 14.75);
        suite.check(!AiPerceptionBuilder.clearRay(level, caster, tower.pos().add(0, 1.5, 0))
                        && attack != null && attack.kind() == AiFarmTarget.Kind.STRUCTURE
                        && attack.aim().y > tower.pos().y + 4 && attack.aim().y < tower.pos().y + 8
                        && AiPerceptionBuilder.clearRay(level, caster, attack.aim()),
                "caster can clear a pedestal with the exposed upper body of a tier-three tower");
        for (int y = 68; y <= 72; y++) level.setBlockAndUpdate(new BlockPos(329, y, 92), Blocks.STONE.defaultBlockState());
        suite.check(chooseStructure(caster, now, List.of(tower, wave), 14.75) == null,
                "an entirely occluded building does not allow an attack");
        for (int y = 64; y <= 72; y++) level.setBlockAndUpdate(new BlockPos(329, y, 92), Blocks.AIR.defaultBlockState());
        var crystal = new AiObservation.ObjectiveView(UUID.randomUUID(), "CRYSTAL", Faction.DESTRUCTION, 4,
                new Vec3(336.5, 68, 92.5), 14000, 14000, null, 16);
        fighter.setPos(333.7, 64, 92.5);
        var swipe = chooseStructure(fighter, now, List.of(crystal, wave), 2.95);
        suite.check(swipe != null && swipe.distance() <= 2.95 && swipe.aim().y > 68 && swipe.aim().x > 334.5,
                "melee selects a point just inside a reachable crystal face instead of its distant base center");
        fighter.setPos(330.5, 64, 92.5);
        suite.check(chooseStructure(fighter, now, List.of(crystal, wave), 2.95) == null,
                "standing within the minion platform radius alone does not grant melee reach");
        fighter.setPos(403.5, 64, 92.5);
    }

    private static AiFarmTarget chooseStructure(AiHeroPlayer hero, long now,
            List<AiObservation.ObjectiveView> objectives, double range) {
        var live = AiPerceptionBuilder.observe(hero.level(), hero, AiMatchRuntime.seat(hero.getUUID()), now);
        var obs = new AiObservation(now, live.self(), List.of(), List.of(), objectives, List.of(),
                List.of(), List.of(), List.of(), live.arena());
        return AiFarmTarget.choose(obs, CharacterType.byId(obs.self().characterId()), AiDifficulty.NORMAL,
                Directive.PUSH_TOWER, 25, 1, false, range, 0,
                point -> AiPerceptionBuilder.clearRay(hero.level(), hero, point));
    }

    private static void checkActualHeal(ArenaFixtureChecks.Suite suite, AiHeroPlayer healer, AiHeroPlayer ally, long now) {
        healer.setPos(324.5, 64, 92.5);
        healer.setYRot(90);
        healer.setXRot(0);
        ally.setPos(332.5, 64, 92.5);
        ally.setDeltaMovement(Vec3.ZERO);
        ally.setHealth(ally.getMaxHealth() * .25f);
        float before = ally.getHealth();
        var data = PlayerDataProvider.get(healer);
        data.setSkillLevel("g2_qingluo_n1", 1);
        data.setSkillLevel("g2_qingluo_ua", 1);
        data.setMana(400);
        var seat = AiMatchRuntime.seat(healer.getUUID());
        var combat = new AiHeroCombatRouter(CharacterType.QINGLUO,
                new AiProgressionManager(CharacterType.QINGLUO, false), null, null);
        var memory = new AiReactionBuffer(AiDifficulty.NORMAL, 3L);
        var obs = AiPerceptionBuilder.observe(healer.level(), healer, seat, now);
        var aim = combat.prepareAimAndMove(healer, seat, obs, memory, null, now);
        suite.check(aim.aimPoint() != null && aim.aimPoint().distanceToSqr(ally.position().add(0, 1, 0)) < .1,
                "off-combat Q tracks the injured ally");
        combat.onTickCombat(healer, seat, obs, memory, null, healer.motion(), AiActionGateway.INSTANCE, now);
        suite.check(data.getCooldown("g2_qingluo_n1") == 0 && ally.getHealth() == before,
                "Q is held until the look ray faces the ally");
        face(healer, aim.aimPoint());
        combat.prepareAimAndMove(healer, seat, obs, memory, null, now + 1);
        combat.onTickCombat(healer, seat, obs, memory, null, healer.motion(), AiActionGateway.INSTANCE, now + 1);
        suite.check(ally.getHealth() > before && data.getCooldown("g2_qingluo_n1") > 0
                        && data.getPlacementType() == 0 && data.getCooldown("g2_qingluo_ua") == 0,
                "without pressure even a critical ally gets Q rather than the available grove");
        healer.setPos(403, 64, 92);
        ally.setPos(403, 64, 92);
    }

    private static void checkRetreatCover(ArenaFixtureChecks.Suite suite, AiHeroPlayer fighter, AiHeroPlayer enemy, long now) {
        fighter.setPos(325.5, 64, 92.5);
        enemy.setPos(338.5, 64, 92.5);
        var seat = AiMatchRuntime.seat(fighter.getUUID());
        var data = PlayerDataProvider.get(fighter);
        var progression = new AiProgressionManager(CharacterType.CHIXIAO, true);
        var combat = new AiHeroCombatRouter(CharacterType.CHIXIAO, progression, null, null);
        String wave = progression.build().majorId();
        int oldRank = data.skillLevel(wave), oldCooldown = data.getCooldown(wave);
        data.setSkillLevel(wave, 1);
        data.setMana(400);
        Vec3 home = fighter.position().add(-24, 0, 0);
        face(fighter, home);
        var retreat = new AiMicroEngine.Decision(AiMicroEngine.Stance.RETREAT, enemy.getUUID(), null,
                home, null, Vec3.ZERO, false, false);
        for (int cooldown : new int[] {40, 5, 0}) {
            data.setCooldown(wave, cooldown);
            var live = AiPerceptionBuilder.observe(fighter.level(), fighter, seat, now);
            var obs = new AiObservation(now, live.self(), List.of(), live.visibleEnemies(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), live.arena());
            var memory = new AiReactionBuffer(AiDifficulty.NORMAL, 41L);
            memory.ingest(obs, now);
            memory.flushAvailable(now + 20);
            var aim = combat.prepareAimAndMove(fighter, seat, obs, memory, retreat, now + 20);
            suite.check(cooldown == 40 ? aim.aimPoint() == null : enemy.getUUID().equals(aim.targetId()),
                    "retreat turns to sprint or prepares a covering wave according to cooldown " + cooldown);
            combat.onTickCombat(fighter, seat, obs, memory, retreat, fighter.motion(), AiActionGateway.INSTANCE, now + 20);
            suite.check(data.getCooldown(wave) == cooldown, "anticipating a shot cannot fire before turning");
        }
        data.setSkillLevel(wave, oldRank);
        data.setCooldown(wave, oldCooldown);
    }

    private static void checkEscape(ArenaFixtureChecks.Suite suite, AiHeroPlayer fighter, AiHeroPlayer enemy, long now) {
        fighter.setPos(331.5, 64, 92.5);
        enemy.setPos(333.5, 64, 92.5);
        var seat = AiMatchRuntime.seat(fighter.getUUID());
        var data = PlayerDataProvider.get(fighter);
        data.setSkillLevel("g2_chixiao_n2", 1);
        data.setMana(400);
        var live = AiPerceptionBuilder.observe(fighter.level(), fighter, seat, now);
        Vec3 home = fighter.position().add(-20, 0, 0);
        var arena = new AiObservation.ArenaContext(300, MatchTempo.CHERRY_V4, home, home.add(60, 0, 0),
                home.add(10, 0, 0), home.add(50, 0, 0), List.of(home), false, false, false, 3, 0);
        var obs = new AiObservation(now, live.self(), List.of(), live.visibleEnemies(), List.of(),
                List.of(), List.of(), List.of(), List.of(), arena);
        var memory = new AiReactionBuffer(AiDifficulty.NORMAL, 41L);
        memory.ingest(obs, now);
        memory.flushAvailable(now + 20);
        var micro = new AiMicroEngine.Decision(AiMicroEngine.Stance.RETREAT, enemy.getUUID(), null,
                home, null, Vec3.ZERO, false, false);
        var combat = new AiHeroCombatRouter(CharacterType.CHIXIAO,
                new AiProgressionManager(CharacterType.CHIXIAO, false), null, null);
        var block = new BlockPos(330, 64, 92);
        fighter.level().setBlockAndUpdate(block, Blocks.STONE.defaultBlockState());
        suite.check(combat.prepareAimAndMove(fighter, seat, obs, memory, micro, now + 20).aimPoint() == null,
                "an obstructed first step leaves retreat movement to navigation");
        fighter.level().setBlockAndUpdate(block, Blocks.AIR.defaultBlockState());
        var aim = combat.prepareAimAndMove(fighter, seat, obs, memory, micro, now + 21);
        suite.check(home.add(0, .5, 0).equals(aim.aimPoint()), "a close pursuer cannot veto an open escape");
        face(fighter, aim.aimPoint());
        // A root applied after aiming can still reject the command through the normal gateway.
        data.setBuff("g1_root", 4);
        combat.onTickCombat(fighter, seat, obs, memory, micro, fighter.motion(), AiActionGateway.INSTANCE, now + 21);
        data.setBuff("g1_root", 0);
        suite.check(data.getCooldown("g2_chixiao_n2") == 0
                        && combat.prepareAimAndMove(fighter, seat, obs, memory, micro, now + 26).aimPoint() == null
                        && home.add(0, .5, 0).equals(combat.prepareAimAndMove(fighter, seat, obs, memory, micro, now + 31).aimPoint()),
                "a rejected W waits briefly for a new opening before aiming again");
        fighter.setPos(403, 64, 92);
    }

    private static void checkGrove(ArenaFixtureChecks.Suite suite, AiHeroPlayer healer, AiHeroPlayer ally,
            AiHeroPlayer enemy, long now) {
        suite.clock(now);
        for (var bot : AiMatchRuntime.aiPlayers()) {
            AbilityRuntime.clear(bot);
            bot.setPos(403.5, 64, 92.5);
            bot.setHealth(bot.getMaxHealth());
            bot.setDeltaMovement(Vec3.ZERO);
        }
        healer.setPos(324.5, 64, 92.5);
        ally.setPos(332.5, 64, 92.5);
        enemy.setPos(335.5, 64, 92.5);
        var seat = AiMatchRuntime.seat(healer.getUUID());
        var data = PlayerDataProvider.get(healer);
        var progress = new AiProgressionManager(CharacterType.QINGLUO, false);
        var combat = new AiHeroCombatRouter(CharacterType.QINGLUO, progress, null, null);
        var memory = new AiReactionBuffer(AiDifficulty.NORMAL, 379L);
        var ult = progress.build().ultimateId();
        data.setSkillLevel(progress.build().majorId(), 1);
        data.setSkillLevel(ult, 1);
        data.setSkillPoints(0);
        data.clearSkillCooldowns();
        data.setMana(400);
        var full = AiPerceptionBuilder.observe(healer.level(), healer, seat, now);
        suite.check(full.self().skillReady(3) && !full.visibleEnemies().isEmpty(),
                "the grove is learned and the enemy pressing our ally is visible");
        combat.prepareAimAndMove(healer, seat, full, memory, null, now);
        combat.onTickCombat(healer, seat, full, memory, null, healer.motion(), AiActionGateway.INSTANCE, now);
        suite.check(data.getPlacementType() == 0 && data.getCooldown(ult) == 0,
                "pressure without a wounded recipient does not spend the grove");

        ally.setHealth(ally.getMaxHealth() * .25f);
        float before = ally.getHealth();
        var danger = AiPerceptionBuilder.observe(healer.level(), healer, seat, now + 1);
        memory.ingest(danger, now + 1);
        memory.flushAvailable(now + 21);
        var peel = new AiMicroEngine.Decision(AiMicroEngine.Stance.PEEL_ALLY, enemy.getUUID(), ally.getUUID(),
                ally.position(), null, Vec3.ZERO, false, false);
        var obs = memory.latestAvailable();
        suite.clock(now + 21);
        combat.prepareAimAndMove(healer, seat, obs, memory, peel, now + 21);
        combat.onTickCombat(healer, seat, obs, memory, peel, healer.motion(), AiActionGateway.INSTANCE, now + 21);
        suite.check(data.getPlacementType() == 106, "a threatened critical ally takes priority over Q and E");
        suite.clock(now + 22);
        var aim = combat.prepareAimAndMove(healer, seat, obs, memory, peel, now + 22);
        face(healer, aim.aimPoint());
        combat.onTickCombat(healer, seat, obs, memory, peel, healer.motion(), AiActionGateway.INSTANCE, now + 22);
        suite.check(data.getPlacementType() == 0 && data.getCooldown(ult) > 0, "the router confirms R-A");
        for (int i = 1; i <= 20; i++) {
            suite.clock(now + 22 + i);
            AbilityRuntime.tick(healer);
        }
        suite.check(ally.getHealth() > before, "the first grove pulse actually heals the threatened ally");
    }

    private static void checkIceCover(ArenaFixtureChecks.Suite suite, AiHeroPlayer ally, AiHeroPlayer frost,
                                      AiHeroPlayer enemy, long now) {
        suite.clock(now);
        for (var p : AiMatchRuntime.aiPlayers()) {
            AbilityRuntime.clear(p);
            p.motion().clearLifeState();
            p.aiConnection().clearWorldEffects();
            p.setHealth(p.getMaxHealth());
            p.setPos(403.5, 64, 92.5);
        }
        var start = new Vec3(332.5, 64, 92.5);
        ally.setPos(start);
        ally.setDeltaMovement(Vec3.ZERO);
        ally.setOnGround(true);
        frost.setPos(start.add(-3, 0, 5));
        enemy.setPos(start.add(11, 0, 4));
        var cast = AbilityRuntime.context(frost, FirstGroupSkills.node("hanze", 3));
        IceBarriers.spawnWall(cast, start.add(1.6, 0, 4), new Vec3(1, 0, 0));
        var seat = AiMatchRuntime.seat(ally.getUUID());
        var brain = new AiTacticalBrain(seat, 71).withMacroAdvisor((o, m, s, t) -> start);
        suite.check(!IceBarriers.blocksDash(enemy, enemy.position(), start), "initially outside the ice wall's cover");
        int screened = 0;
        for (int i = 0; i < 32; i++) {
            suite.clock(++now);
            AbilityRuntime.tick(frost);
            brain.tick(ally, seat, ally.motion(), AiActionGateway.INSTANCE, now);
            ally.tickCount++;
            ally.tickAuthoritative(now);
            if (IceBarriers.blocksDash(enemy, enemy.position(), ally.position())) screened++;
        }
        suite.check(screened >= 6 && ally.getZ() > start.z + 1,
                "ally moves behind the ice wall against a melee approach " + screened + " " + ally.position());
    }

    private static void checkActualWall(ArenaFixtureChecks.Suite suite, AiHeroPlayer frost, AiHeroPlayer enemy, long now) {
        frost.setPos(324.5, 64, 92.5);
        enemy.setPos(329.5, 64, 92.5);
        var data = PlayerDataProvider.get(frost);
        data.setSkillLevel("g2_hanze_n2", 1);
        var seat = AiMatchRuntime.seat(frost.getUUID());
        var combat = new AiHeroCombatRouter(CharacterType.HANZE,
                new AiProgressionManager(CharacterType.HANZE, false), null, null);
        var memory = new AiReactionBuffer(AiDifficulty.NORMAL, 22L);
        var obs = AiPerceptionBuilder.observe(frost.level(), frost, seat, now);
        var opponent = AiMatchRuntime.seat(enemy.getUUID());
        var beforeWall = AiPerceptionBuilder.observe(enemy.level(), enemy, opponent, now);
        memory.ingest(obs, now);
        memory.flushAvailable(now + 20);
        var micro = new AiMicroEngine.Decision(AiMicroEngine.Stance.RETREAT, enemy.getUUID(), null,
                obs.arena().ownFountain(), null, Vec3.ZERO, false, false);
        combat.prepareAimAndMove(frost, seat, obs, memory, micro, now + 20);
        combat.onTickCombat(frost, seat, obs, memory, micro, frost.motion(), AiActionGateway.INSTANCE, now + 20);
        suite.check(data.getPlacementType() == 103, "Hanze W enters the real candidate-3 selector");
        var aim = combat.prepareAimAndMove(frost, seat, obs, memory, micro, now + 21);
        suite.check(aim.aimPoint() != null && aim.aimPoint().x > frost.getX() && aim.aimPoint().x < enemy.getX() - 1,
                "peeling wall falls between caster and pursuer");
        face(frost, frost.getEyePosition().add(-5, 0, 0));
        combat.onTickCombat(frost, seat, obs, memory, micro, frost.motion(), AiActionGateway.INSTANCE, now + 21);
        suite.check(data.getPlacementType() == 103 && !IceBarriers.hasWall(frost), "Wait for the actual turn");
        aim = combat.prepareAimAndMove(frost, seat, obs, memory, micro, now + 22);
        face(frost, aim.aimPoint());
        combat.onTickCombat(frost, seat, obs, memory, micro, frost.motion(), AiActionGateway.INSTANCE, now + 22);
        suite.check(data.getPlacementType() == 0 && IceBarriers.hasWall(frost)
                && data.getCooldown("g2_hanze_n2") > 0, "authoritative W confirms the chosen peel point");
        var afterWall = AiPerceptionBuilder.observe(enemy.level(), enemy, opponent, now + 22);
        suite.check(IceBarriers.blocksDash(enemy, enemy.position(), frost.position())
                        && AiHeroCombatRouter.isDashPathOpen(enemy, beforeWall, frost.position())
                        && !AiHeroCombatRouter.isDashPathOpen(enemy, afterWall, frost.position()),
                "a live wall blocks motion, but cannot affect a dash decision before its clue is released");
    }

    private static void checkRecast(ArenaFixtureChecks.Suite suite, AiHeroPlayer player, long now, String skill) {
        suite.clock(now);
        player.setPos(324.5, 64, 92.5);
        var data = PlayerDataProvider.get(player);
        data.setSkillLevel(skill, 1);
        data.setMana(400);
        var gateway = AiActionGateway.INSTANCE;
        face(player, new Vec3(331, 63.96, 92.5));
        suite.check(gateway.castSkill(player, 3).accepted() && gateway.confirmPlacement(player).accepted(),
                skill + " first press and placement");
        int cd = data.getCooldown(skill);
        float mana = data.getMana();
        suite.check(cd > 0 && !gateway.castSkill(player, 3).accepted(), skill + " early recast rejected");
        suite.clock(now + 31);
        suite.check(gateway.castSkill(player, 3).accepted() && data.getCooldown(skill) == cd && data.getMana() == mana,
                skill + " second press accepted without charging twice");
        suite.check(!gateway.castSkill(player, 3).accepted(), skill + " repeated recast rejected");
    }

    private static void face(AiHeroPlayer p, Vec3 point) {
        Vec3 delta = point.subtract(p.getEyePosition());
        p.setYRot((float) Math.toDegrees(Math.atan2(-delta.x, delta.z)));
        p.setXRot((float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())));
    }

    private static void selectionChecks(ArenaFixtureChecks.Suite suite) {
        for (var hero : AiHeroPool.POOL) {
            for (var skill : FirstGroupSkills.candidates(hero.getId())) {
                if (!skill.needsPoint()) continue;
                double maximum = skill instanceof PairedPortalSkill ? PairedPortalSkill.range(skill.maxRank())
                        : skill instanceof CloudEscortSkill ? CloudEscortSkill.COVENANT_RANGE : skill.pointRange(null);
                suite.check(maximum > 0 && AiHeroCombatRouter.placementMaxRange(hero, 100 + skill.index()) == maximum,
                        "authoritative placement reach " + skill.getId());
            }
        }
        suite.check(AiHeroCombatRouter.slashRange(false) < 5 && AiHeroCombatRouter.slashRange(true) > 9,
                "Fenjue cannot poke with a cold short-range sweep");
        var low = ally(6, .44f, true);
        var far = ally(13, .2f, true);
        var obs = snapshot(List.of(low, far), List.of());
        var hard = AiSupportPlan.choose(obs, AiDifficulty.HARD, false, true, true, true, null, p -> true);
        var easy = AiSupportPlan.choose(obs, AiDifficulty.EASY, false, true, true, true, null, p -> true);
        suite.check(hard.recipient().equals(low.id()) && hard.slot() == 3
                && easy.recipient().equals(low.id()) && easy.slot() == 2, "hard anticipates burst and easy saves the ult");
        suite.check(AiSupportPlan.choose(obs, AiDifficulty.HARD, false, true, true, true, null, p -> false) == null,
                "no misdirected heal through walls");
        suite.check(AiSupportPlan.choose(snapshot(List.of(ally(4, 1, true)), List.of()), AiDifficulty.HARD,
                true, true, true, true, null, p -> true) == null, "full health never triggers a panic ult");
        var pinned = ally(4, 1, true);
        var shooter = new AiObservation.EnemyHeroView(UUID.randomUUID(), "hanze", AiHeroPool.Role.MAGE,
                new Vec3(9, 64, 0), Vec3.ZERO, 0, 100, 100, 0, false, false, null, 300);
        var exposed = snapshot(List.of(pinned), List.of());
        var threatened = new AiObservation(300, exposed.self(), exposed.allies(), List.of(shooter),
                List.of(), List.of(), List.of(), List.of(), List.of(), exposed.arena());
        var shield = AiSupportPlan.choose(threatened, AiDifficulty.NORMAL, false, true, true, true, null, p -> true);
        suite.check(shield != null && shield.slot() == 2 && shield.recipient().equals(pinned.id()),
                "a pinned ally with an attacker can be shielded before the first hit");
        var protectedAlly = new AiObservation.AllyHeroView(low.id(), low.characterId(), low.role(),
                low.pos(), Vec3.ZERO, 40, 100, 46, true, 0, true, false);
        var topUp = AiSupportPlan.choose(snapshot(List.of(protectedAlly), List.of()), AiDifficulty.HARD,
                false, true, true, true, null, p -> true);
        suite.check(topUp != null && topUp.slot() == 0, "remaining shield buys time to heal without an emergency ult");

        // The most recent released movement may be reversed. No live ally lookup.
        for (double speed : new double[] {0, .2, -.2, 1}) {
            var moving = new AiObservation.AllyHeroView(low.id(), low.characterId(), low.role(),
                    low.pos(), new Vec3(0, .4, speed), low.health(), low.maxHealth(), 0, true, 0, true, false);
            var seen = snapshot(List.of(moving), List.of());
            var heal = AiSupportPlan.choose(seen, AiDifficulty.NORMAL, false, true, false, false, low.id(), p -> true);
            var area = AiSupportPlan.choose(seen, AiDifficulty.NORMAL, true, false, true, false, low.id(), p -> true);
            var basic = AiSupportPlan.choose(seen, AiDifficulty.EASY, false, true, false, false, low.id(), p -> true);
            suite.check(Math.abs(basic.aim().z - Math.min(.8, speed * 2.5)) < 1e-8,
                    "easy support partially compensates for the longer delay");
            double offset = speed == 1 ? .8 : speed * 3;
            suite.check(heal.aim().distanceToSqr(low.pos().add(0, 1.05, offset)) < 1e-8,
                    "targeted support follows the observed turn with at most .8 blocks of horizontal lead");
            suite.check(Math.abs(area.aim().z - Math.min(.8, speed * 1.5)) < 1e-8,
                    "ground support keeps the shorter placement lead");
        }

        var front = unit("TOWER", Faction.DESTRUCTION, 1, 24, 4000);
        var back = unit("TOWER", Faction.DESTRUCTION, 2, 11, 3000);
        var wave = unit("MELEE", Faction.GUARDIAN, 0, 13, 400);
        var minion = unit("SIEGE", Faction.DESTRUCTION, 0, 10, 30);
        var lane = snapshot(List.of(), List.of(back, front, minion, wave));
        suite.check(farm(lane, false).kind() == AiFarmTarget.Kind.MINION, "never attack a protected inner tower");
        suite.check(farm(lane, true) == null, "an emergency peel beats a last hit");
        var executable = new AiObservation.ObjectiveView(minion.id(), "SIEGE", Faction.DESTRUCTION, 0, minion.pos(),
                190, 2000, null, 16, true);
        var small = new AiObservation.ObjectiveView(UUID.randomUUID(), "MELEE", Faction.DESTRUCTION, 0,
                new Vec3(8, 64, 0), 60, 600, null, 16, true);
        var shot = farm(snapshot(List.of(), List.of(small, executable)), false);
        suite.check(shot.targetId().equals(executable.id()) && !shot.waveClear(),
                "the observed secure cannon hit takes priority and saves the wave clear");
        var breach = snapshot(List.of(), List.of(back, minion, wave));
        suite.check(farm(breach, false).kind() == AiFarmTarget.Kind.STRUCTURE, "escort permits the exposed tower");
        var cannon = unit("SIEGE", Faction.DESTRUCTION, 0, 2, 490);
        var guard = unit("MELEE", Faction.GUARDIAN, 0, 2, 120);
        var tower = unit("TOWER", Faction.DESTRUCTION, 1, 3, 4000);
        for (var role : List.of(AiHeroPool.Role.SUPPORT, AiHeroPool.Role.BRUISER)) {
            var pressure = snapshot(List.of(), List.of(tower, guard, cannon), role);
            var safe = snapshot(List.of(), List.of(tower, guard, minion), role);
            for (var frame : List.of(pressure, safe)) {
                var pick = AiFarmTarget.choose(frame, role.isRanged() ? CharacterType.QINGLUO : CharacterType.CHIXIAO,
                        AiDifficulty.NORMAL, Directive.PUSH_TOWER, 20, 1, false, role.isRanged() ? 15 : 3.3, 6, p -> true);
                suite.check(pick != null && pick.kind() == (frame == pressure ? AiFarmTarget.Kind.MINION
                        : AiFarmTarget.Kind.STRUCTURE), "save the escort from a cannon, then resume siege " + role);
            }
        }
        var defended = snapshot(List.of(), List.of(front, wave));
        suite.check(AiSkillPlacement.safeEngage(defended, new Vec3(4, 64, 0), false)
                && !AiSkillPlacement.safeEngage(defended, new Vec3(8, 64, 0), false),
                "a full-length gap closer that would cross into tower range is unsafe");
    }

    private static AiFarmTarget farm(AiObservation obs, boolean urgent) {
        return AiFarmTarget.choose(obs, CharacterType.QINGLUO, AiDifficulty.NORMAL, Directive.PUSH_TOWER,
                20, 1, urgent, 15, 0, p -> true);
    }

    private static AiObservation.AllyHeroView ally(double x, float hp, boolean controlled) {
        return new AiObservation.AllyHeroView(UUID.randomUUID(), "luoxia", AiHeroPool.Role.RANGED_DPS,
                new Vec3(x, 64, 0), Vec3.ZERO, hp * 100, 100, 0, true, 0, controlled, false);
    }

    private static AiObservation.ObjectiveView unit(String kind, Faction side, int tier, double x, float hp) {
        return new AiObservation.ObjectiveView(UUID.randomUUID(), kind, side, tier, new Vec3(x, 64, 0),
                hp, Math.max(500, hp), null, 16);
    }

    private static AiObservation snapshot(List<AiObservation.AllyHeroView> allies,
            List<AiObservation.ObjectiveView> objectives) {
        return snapshot(allies, objectives, AiHeroPool.Role.SUPPORT);
    }

    private static AiObservation snapshot(List<AiObservation.AllyHeroView> allies,
            List<AiObservation.ObjectiveView> objectives, AiHeroPool.Role role) {
        var origin = new Vec3(0, 64, 0);
        var self = new AiObservation.SelfState(UUID.randomUUID(), Faction.GUARDIAN, role.isRanged() ? "qingluo" : "chixiao", role,
                origin, origin.add(0, 1.62, 0), Vec3.ZERO, 0, 0, 100, 100, 0, 100, 100, 5, 0, 0, true, false,
                null, false, false, false, false, false, false, false, false, false, false, false,
                new int[5], new int[]{1, 1, 1, 1, 0});
        var arena = new AiObservation.ArenaContext(300, MatchTempo.CHERRY_V4, origin.add(-45, 0, 0),
                origin.add(60, 0, 0), origin.add(-30, 0, 0), origin.add(50, 0, 0), List.of(origin),
                false, false, false, 3, 0);
        return new AiObservation(300, self, allies, List.of(), objectives, List.of(), List.of(), List.of(), List.of(), arena);
    }
}
