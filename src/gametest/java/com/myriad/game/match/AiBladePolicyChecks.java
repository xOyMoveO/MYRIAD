package com.myriad.game.match;

import com.myriad.character.AttributeSpecializations.Option;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.HeroProgression;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.skills.jie.JieBlade;
import com.myriad.character.skills.jie.JieState;
import com.myriad.character.skills.lingyuan.EmbeddedSwords;
import com.myriad.character.skills.lingyuan.SwordResonanceSkill;
import com.myriad.character.skills.sulan.GaleThrustSkill;
import com.myriad.character.skills.sulan.WindEyes;
import com.myriad.character.skills.yingxiao.ShadowClones;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.engine.AiDuelTactics;
import com.myriad.game.ai.engine.AiMicroEngine.Decision;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import com.myriad.game.ai.tactics.AiBranches;
import com.myriad.game.ai.tactics.AiHeroCombatRouter;
import com.myriad.game.ai.tactics.AiMacroPlanner;
import com.myriad.game.ai.tactics.AiProgressionManager;
import com.myriad.game.lobby.RecallSystem;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/** Exercise the inputs, including targeting and second presses, with no grants of hero-specific resources. */
final class AiBladePolicyChecks {
    static void run(AiPolicyFixture f) {
        swords(f);
        wind(f);
        wall(f);
        shadows(f);
        bait(f);
        crescent(f);
        jieRoutes(f);
        jieTiers(f);
        breathOnly(f);
        huntOverrun(f);
        huntDirection(f);
        duelTarget(f);
        riftRecall(f);
    }

    private static void play(AiPolicyFixture f, Stance stance) {
        var input = f.think(stance);
        if (input.aimPoint() != null) f.face(input.aimPoint());
        f.act();
    }

    private static void swords(AiPolicyFixture f) {
        var p = f.setup("lingyuan", false, 8);
        f.prime();
        play(f, Stance.POKE);
        f.advance(20);
        f.check(EmbeddedSwords.count(p) >= 3 && ModShieldSystem.value(p) == 0,
                "Lingyuan stages the volley without recalling empty air");
        f.target().setPos(p.position().add(4, 0, 0));
        f.prime();
        play(f, Stance.RETREAT);
        f.advance(6);
        f.check(EmbeddedSwords.count(p) == 0 && ModShieldSystem.value(p) > 0, "Lingyuan recalls for armor on retreat");
        f.check(f.obs().self().escapeReady(), "Lingyuan keeps Q for escape while W is cooling down");
        play(f, Stance.RETREAT);
        f.drive(9);
        f.check(!f.obs().self().escapeReady() && PlayerDataProvider.get(p).getCooldown("g2_lingyuan_n1") > 0,
                "Lingyuan spends the movement skill on retreat and loses escape readiness");

        p = f.setup("lingyuan", true, 7);
        f.prime();
        play(f, Stance.ENGAGE);
        f.check(PlayerDataProvider.get(p).getPlacementType() == 105, "An array preview starts the deadline");
        f.advance(14);
        f.think(Stance.ENGAGE);
        f.face(p.getEyePosition().add(-5, 0, 0));
        f.act();
        f.check(PlayerDataProvider.get(p).getPlacementType() == 105, "A delayed turn may wait through tick 14");
        f.advance(1);
        play(f, Stance.ENGAGE);
        f.check(PlayerDataProvider.get(p).getPlacementType() == 0 && EmbeddedSwords.count(p) == 0,
                "Even an aligned reticle expires on tick 15");
        f.advance(1);
        play(f, Stance.ENGAGE);
        f.check(PlayerDataProvider.get(p).getPlacementType() != 105, "The cancelled slot backs off");

        p = f.setup("lingyuan", true, 7);
        f.prime();
        play(f, Stance.ENGAGE);
        f.check(PlayerDataProvider.get(p).getPlacementType() == 105, "Lingyuan selects the four-blade array");
        f.advance(1);
        f.think(Stance.ENGAGE);
        f.face(p.getEyePosition().add(-5, 0, 0));
        f.act();
        f.check(PlayerDataProvider.get(p).getPlacementType() == 105, "Array waits for the actual turn");
        f.advance(1);
        play(f, Stance.ENGAGE);
        f.advance(22);
        f.check(EmbeddedSwords.count(p) == 4, "Lingyuan confirms array on the ground");
        play(f, Stance.ENGAGE);
        f.advance(34);
        f.check(PlayerDataProvider.get(p).getBuff(SwordResonanceSkill.READY_BUFF) > 0
                        && EmbeddedSwords.count(p) == 0 && ModShieldSystem.value(p) == 0,
                "Heaven Sword absorbs the array for a primed basic instead of spending it on W");
    }

    private static void wall(AiPolicyFixture f) {
        for (boolean passed : new boolean[]{true, false}) {
            var wind = f.setup("sulan", false, 10);
            var pos = wind.position();
            f.ally().setPos(pos.add(-3, 0, 2));
            Vec3 source = pos.add(passed ? -4 : 4, 1, 2);
            Vec3 through = pos.add(-5, 1, 2);
            f.projectile(new com.myriad.game.ai.engine.AiObservation.HazardView(source,
                    new Vec3(-1, 0, 0), .2, f.now(), 1.3));
            f.prime(com.myriad.game.ai.AiDifficulty.HARD);
            play(f, Stance.PEEL_ALLY);
            var impact = com.myriad.combat.effect.WindWallSystem.interceptProjectile(f.target(), source, through);
            f.check((impact != null) != passed && (PlayerDataProvider.get(wind).getCooldown("g1_sulan_ma") > 0) != passed,
                    "Wind wall across an ally's shot, already passed=" + passed);
            com.myriad.combat.effect.WindWallSystem.clearFor(wind.getUUID());
        }
    }

    private static void wind(AiPolicyFixture f) {
        var p = f.setup("sulan", false, 7.2);
        f.prime();
        play(f, Stance.POKE);
        f.advance(12);
        f.check(WindEyes.count(p) == 1, "Sulan W sets an eye behind the target");
        play(f, Stance.POKE);
        f.check(!GaleThrustSkill.hasOpenWindow(p) && WindEyes.count(p) == 1, "Sulan holds the dive while poking");
        f.advance(1);
        play(f, Stance.ENGAGE);
        f.drive(8);
        f.check(WindEyes.count(p) == 0 && GaleThrustSkill.hasOpenWindow(p),
                "Sulan Q detonates the eye and earns a recast, at " + p.position() + ", eyes " + WindEyes.count(p));

        p = f.setup("sulan", true, 8);
        f.prime();
        play(f, Stance.ENGAGE);
        f.advance(12);
        f.check(WindEyes.count(p) == 1, "Route build waits for its projectile");
        play(f, Stance.ENGAGE);
        f.drive(24);
        f.check(PlayerDataProvider.get(p).getCooldown("g1_sulan_ua") > 0 && WindEyes.count(p) == 0,
                "Route build locks an owned eye and consumes it with the ultimate");
    }

    private static void shadows(AiPolicyFixture f) {
        var p = f.setup("yingxiao", false, 10);
        f.prime();
        play(f, Stance.ENGAGE);
        f.advance(10);
        play(f, Stance.POKE);
        f.check(ShadowClones.hasVanishStealth(p) && ShadowClones.count(p) == 0, "Yingxiao holds stealth from range");
        f.target().setPos(p.position().add(3.8, 0, 0));
        f.prime();
        f.advance(1);
        play(f, Stance.POKE);
        f.advance(5);
        f.check(ShadowClones.count(p) == 1 && !ShadowClones.hasVanishStealth(p)
                        && PlayerDataProvider.get(p).getCooldown("g1_yingxiao_n1") > 0,
                "Yingxiao breaks stealth with a linked dagger");

        p = f.setup("yingxiao", true, 5.7);
        var start = p.position();
        f.prime();
        play(f, Stance.ENGAGE);
        f.advance(1);
        play(f, Stance.ENGAGE);
        f.drive(9);
        f.check(ShadowClones.count(p) == 1 && p.position().distanceTo(start) > 3, "Yingxiao leaves a return shadow");
        play(f, Stance.RETREAT);
        f.check(p.position().distanceTo(start) < 1, "Yingxiao swaps back to the safe shadow on disengage");
    }

    private static void bait(AiPolicyFixture f) {
        for (boolean guarded : new boolean[]{false, true}) {
            var p = f.setup("yingxiao", true, 5.7);
            var from = p.position();
            f.target().setHealth(f.target().getMaxHealth() * .28f);
            var guard = f.hero("chixiao");
            guard.setPos(f.target().position().add(0, 0, guarded ? 2 : 12));
            // Isolate entry from the long-range dagger execution.
            PlayerDataProvider.get(p).setCooldown("g1_yingxiao_n1", 90);
            f.prime();
            play(f, Stance.ENGAGE);
            f.advance(1);
            play(f, Stance.ENGAGE);
            f.drive(9);
            f.check((p.position().distanceTo(from) > 3) != guarded,
                    "same low target, protector present=" + guarded);
        }
        var p = f.setup("jie", false, 6);
        f.hero("sulan").setPos(p.position().add(3, 0, 0));
        f.prime();
        play(f, Stance.POKE);
        f.advance(10);
        f.check(PlayerDataProvider.get(p).getBuff("jie_hook_recast") == 0
                && PlayerDataProvider.get(p).getCooldown("jie_gouyue") == 0,
                "Jie holds the hook when another body crosses the line");
    }

    private static void crescent(AiPolicyFixture f) {
        var p = f.setup("jie", false, 6);
        var start = p.position();
        f.target().setYRot(-90); // Behind the pulled target is exactly two blocks from the caster.
        f.prime();
        play(f, Stance.POKE);
        f.advance(10);
        play(f, Stance.POKE);
        f.check(PlayerDataProvider.get(p).getBuff("jie_hook_recast") > 0 && p.position().distanceTo(start) < 1,
                "Jie hooks without blinking in poke stance");
        f.advance(2);
        play(f, Stance.ENGAGE);
        var back = f.target().position().subtract(Vec3.directionFromRotation(0, f.target().getYRot()).scale(1.5));
        f.check(PlayerDataProvider.get(p).getBuff("jie_hook_recast") == 0
                        && Math.abs(f.target().position().distanceTo(start) - 3.5) < .05
                        && p.position().distanceTo(back) < .05,
                "Jie commits the marked backstab after a 3.5-block pull: actor=" + p.position().subtract(start)
                        + " expected=" + back.subtract(start) + " hook=" + PlayerDataProvider.get(p).getBuff("jie_hook_recast"));
        f.advance(8);
        play(f, Stance.RETREAT);
        f.advance(14);
        f.check(JieState.outside(p) && f.obs().visibleEnemies().isEmpty(), "Rift Walk suppresses cross-layer hero vision");

        p = f.setup("jie", true, 8);
        f.prime();
        play(f, Stance.ENGAGE);
        f.advance(8);
        f.check(PlayerDataProvider.get(p).getBuff("jie_barrier_wave") > 0, "Jie opens a ranged barrier");
        play(f, Stance.ENGAGE);
        f.check(JieBlade.remaining(p) > 0, "Jie launches the ranged basic through the normal weapon gateway");
        f.advance(6);
        play(f, Stance.ENGAGE);
        f.check(PlayerDataProvider.get(p).getBuff("jie_fold_lock") > 0, "Jie folds the line over the recent wave seam");
    }

    private static void duelTarget(AiPolicyFixture f) {
        var p = f.setup("jie", false, .8);
        f.prime();
        play(f, Stance.ENGAGE);
        f.advance(5);
        f.check(PlayerDataProvider.get(p).getBuff("jie_hunt_second") > 0,
                "Jie opens Moon Hunt when the eye is inside the expanded duel target");

        p = f.setup("jie", false, 2.5);
        f.prime();
        play(f, Stance.ENGAGE);
        f.advance(11);
        f.check(JieState.isolated(p) && JieState.isolated(f.target()) && JieState.together(p, f.target()),
                "Jie still opens a duel on an unobstructed nearby hero");
    }

    private static void riftRecall(AiPolicyFixture f) {
        var p = f.setup("jie", false, 74); // Outside pursuit reach even for a full channel.
        p.setHealth(p.getMaxHealth() * .2f);
        var inventory = p.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            if (inventory.getItem(i).is(ModItems.BLOOD_PILL.get())) inventory.setItem(i, ItemStack.EMPTY);
        }
        f.prime();
        var macro = new AiMacroPlanner(null);
        var router = new AiHeroCombatRouter(CharacterType.JIE, new AiProgressionManager(CharacterType.JIE, false), macro, null);
        var actions = AiActionGateway.INSTANCE;
        var obs = f.memory().latestAvailable().withSelf(f.obs().self());
        var micro = new Decision(Stance.POKE, null, null, obs.arena().ownFountain(), null, Vec3.ZERO, false, false);

        // Leave a pending stop in the router, then enter the rift before the next decision.
        p.setOnGround(false);
        var stop = router.prepareAimAndMove(p, f.seat(), obs, f.memory(), micro, f.now());
        f.check(MoveInput.NONE.equals(stop.moveOverride()), "Low health would normally stop movement to recall");
        router.onTickCombat(p, f.seat(), obs, f.memory(), micro, p.motion(), actions, f.now());
        p.setOnGround(true);
        f.check(actions.castSkill(p, 1).accepted(), "Jie enters Rift Walk through the skill gateway");
        f.advance(24);
        obs = f.memory().latestAvailable().withSelf(f.obs().self());
        f.check(JieState.outside(p) && AiMacroPlanner.shouldRecallNow(obs, macro.lastPlan()),
                "The recall goal remains active while isolated");
        var move = router.prepareAimAndMove(p, f.seat(), obs, f.memory(), micro, f.now());
        f.check(move.moveOverride() == null, "No recall stop steals navigation during Rift Walk");
        router.onTickCombat(p, f.seat(), obs, f.memory(), micro, p.motion(), actions, f.now());
        f.check(PlayerDataProvider.get(p).getBuff("jie_return") > 0,
                "The pending recall stop clears so the policy can request a return");
        f.advance(9);
        p.setOnGround(true); // The fixture does not simulate landing after the return teleport.
        obs = f.memory().latestAvailable().withSelf(f.obs().self());
        router.prepareAimAndMove(p, f.seat(), obs, f.memory(), micro, f.now());
        router.onTickCombat(p, f.seat(), obs, f.memory(), micro, p.motion(), actions, f.now());
        f.check(!JieState.isolated(p) && RecallSystem.isChanneling(p), "Normal recall resumes immediately after return");
        RecallSystem.cancel(p);
    }

    private static void jieRoutes(AiPolicyFixture f) {
        for (boolean duel : new boolean[]{false, true}) {
            for (int style = 0; style < 3; style++) {
                var plan = HeroProgression.plan("jie", style, duel);
                f.check(plan.branches() == new int[]{1, 0, 7}[style] && plan.order().valid()
                        && plan.order().choice(0) == Option.ARMOR_PIERCE.choice, "Jie recommendation " + style);
            }
        }
        for (var difficulty : new AiDifficulty[]{AiDifficulty.NORMAL, AiDifficulty.HARD}) {
            var tactics = new AiDuelTactics(difficulty, null);
            var front = AiBranches.duel(CharacterType.JIE, CharacterType.CHIXIAO, tactics);
            var carry = AiBranches.duel(CharacterType.JIE, CharacterType.LUOXIA, tactics);
            var build = new AiProgressionManager(CharacterType.JIE, false, front).build();
            f.check(front.mask() == 7 && carry.mask() == 0 && build.strengthSpec() == Option.ARMOR_PIERCE
                    && build.attributePriority().get(1).equals("speed"), "Jie adapts branches and stats together");
        }
        var mixed = new AiProgressionManager(CharacterType.JIE, false, AiBranches.fromMask(4));
        var p = f.setup("jie", mixed, 6);
        f.prime();
        play(f, Stance.ENGAGE);
        f.check(PlayerDataProvider.get(p).getBuff("jie_fold_lock") > 0, "A stationary opening allows Fold without a seam");

        mixed = new AiProgressionManager(CharacterType.JIE, false, AiBranches.fromMask(2));
        p = f.setup("jie", mixed, 8);
        f.prime();
        play(f, Stance.ENGAGE);
        f.advance(8);
        f.target().setPos(p.position().add(2.8, 0, 0));
        f.prime();
        play(f, Stance.ENGAGE);
        f.advance(11);
        f.check(!JieState.isolated(p) && PlayerDataProvider.get(p).getBuff("jie_barrier_wave") > 0,
                "Jie does not discard an active wave to enter Solitary Sky");
    }

    private static void jieTiers(AiPolicyFixture f) {
        // The same wounded enemy at two ranges. Only the decision tier changes.
        for (var tier : AiDifficulty.values()) {
            for (double distance : new double[]{7.5, 9}) {
                var p = f.setup("jie", false, distance);
                f.target().setHealth(f.target().getMaxHealth() * .25f);
                f.prime(tier);
                play(f, Stance.ENGAGE);
                f.advance(8);
                boolean chase = tier == AiDifficulty.HARD || tier == AiDifficulty.NORMAL && distance < 8;
                f.check(JieState.outside(p) == chase, "Rift approach " + tier + " at " + distance);
                if (!chase) continue;
                // Align to the actual 16-tick emission, independent of the fixture's start tick.
                for (int i = 0; i < 16 && f.obs().ownerHints().riftCue() == null; i++) f.advance(1);
                f.check(f.memory().latestAvailable().ownerHints().riftCue() == null, "No instant ripple " + tier);
                f.advance(7);
                var cue = f.memory().latestAvailable().ownerHints().riftCue();
                f.check(cue != null && cue.ripple() && f.obs().visibleEnemies().isEmpty(),
                        "A delayed owner ripple is not an attackable body " + tier);
                var move = f.think(Stance.ENGAGE);
                f.check(move.moveOverride() != null && move.moveOverride().forward() > 0
                        && move.targetId() == null, "Jie walks toward the ripple without locking " + tier);
                f.check(f.think(Stance.RETREAT).moveOverride() == null, "Retreat cancels the cue approach");
            }
        }
    }

    private static void breathOnly(AiPolicyFixture f) {
        var route = new AiProgressionManager(CharacterType.JIE, false, AiBranches.fromMask(1));
        var p = f.setup("jie", route, 3);
        f.target().setHealth(f.target().getMaxHealth() * .7f);
        var data = PlayerDataProvider.get(p);
        for (String skill : new String[]{"jie_gouyue", "jie_tanyue", "jie_gutian"}) data.setCooldown(skill, 100);
        f.prime();
        play(f, Stance.ENGAGE);
        f.advance(8);
        for (int i = 0; i < 24 && f.obs().ownerHints().riftCue() == null; i++) f.advance(1);
        f.advance(7);
        var cue = f.memory().latestAvailable().ownerHints().riftCue();
        f.check(cue != null && !cue.ripple() && cue.point().distanceTo(p.position().add(2, 0, 0)) < .01
                        && f.obs().visibleEnemies().isEmpty(), "Breath carries only the two-block sound marker");
        var move = f.think(Stance.ENGAGE);
        f.check(move.targetId() == null && move.moveOverride() != null && move.moveOverride().forward() > 0,
                "Follow the heard direction without acquiring the injured player");
    }

    private static void huntOverrun(AiPolicyFixture f) {
        var p = f.setup("jie", false, 3.1);
        f.prime();
        play(f, Stance.POKE);
        var ring = AbilityRuntime.context(f.target(), FirstGroupSkills.node("jie", 1));
        var far = p.position().add(7, 0, 0);
        AbilityVisuals.field(ring, far, 3.5, 50);
        f.advance(8);
        var frame = f.memory().latestAvailable();
        f.check(frame.nearDanger(far, 0) && !frame.unsafeDash(p.position().add(2.2, 0, 0)),
                "Only the full seven-block Moon Hunt path runs into danger");
        play(f, Stance.ENGAGE);
        f.check(PlayerDataProvider.get(p).getBuff("jie_hunt_second") > 0 && p.distanceTo(f.target()) > 3,
                "Hold the second cut when the target can dodge and expose the far end");
        AbilityVisuals.cancelSkill(ring);
    }

    private static void huntDirection(AiPolicyFixture f) {
        var p = f.setup("jie", false, 3.1);
        f.prime();
        play(f, Stance.POKE);
        f.advance(6);
        p.motion().submitMove(new MoveInput(-1, 0, false, false, false), f.now());
        f.drive(1);
        var data = PlayerDataProvider.get(p);
        f.check(data.getBuff("jie_hunt_second") > 0 && p.getLastClientInput().backward(),
                "Jie has an active second cut while stepping back");
        double x = p.getX();
        var order = f.think(Stance.ENGAGE);
        f.check(order.moveOverride() != null && order.moveOverride().forward() > 0,
                "Jie switches movement before committing the second cut");
        p.motion().submitMove(order.moveOverride(), f.now());
        f.face(order.aimPoint());
        f.act();
        f.check(p.getX() == x && data.getBuff("jie_hunt_recast") > 0,
                "Jie does not blink backwards using the previous tick's keys");
        f.drive(1);
        x = p.getX();
        play(f, Stance.ENGAGE);
        double gap = f.target().getX() - p.getX();
        f.check(p.getX() > x && Math.abs(gap - .9) < .06 && data.getBuff("jie_hunt_recast") == 0,
                "Jie commits forward and stops short of the first hero, gap=" + gap + " travel=" + (p.getX() - x));
    }
}
