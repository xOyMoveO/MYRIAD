package com.myriad.game.match;

import static com.myriad.character.ability.AbilityVfxGeometry.CHARGE;
import static com.myriad.character.ability.AbilityVfxGeometry.SEAL;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.skills.fenjue.vfx.FlameRouteVfx;
import com.myriad.character.skills.hanze.AbsoluteZeroSkill;
import com.myriad.character.skills.keheng.KehengVisuals;
import com.myriad.character.skills.qingluo.HerbVfxGeometry;
import com.myriad.character.skills.yike.YikeVfx;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiPerceptionBuilder;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.tactics.AiBrainFactory;
import com.myriad.game.ai.tactics.AiHeroCombatRouter;
import com.myriad.game.ai.tactics.AiSkillPlacement;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Hostile world cues go through the real recipient filters and the seat's normal reaction delay. */
final class AiWarningChecks {
    private static final Vec3 START = new Vec3(338.5, 64, 92.5);

    static void run(ArenaFixtureChecks.Suite suite, AiHeroPlayer hero, AiHeroPlayer mage,
            ServerPlayer ally, long now) {
        suite.clock(now);
        place(hero);
        mage.teleportTo(START.x - 8, START.y, START.z);
        var seat = AiMatchRuntime.seat(hero.getUUID());
        AiArenaNavGrid.clear();
        var ice = AbilityRuntime.context(mage, FirstGroupSkills.node("hanze", 4));
        ice.point = START.add(-3, 0, 0);
        var field = AbilityRuntime.context(mage, FirstGroupSkills.node("hanze", 6));
        field.point = START.add(4, 0, 0);
        var friendly = AbilityRuntime.context(ally, FirstGroupSkills.node("tianxing", 6));
        ally.teleportTo(START.x, START.y, START.z + 7);
        AbilityVisuals.groundSeal(friendly, START, 5.5, 359, 10, 0);
        AbilityVisuals.emit(ice, SEAL, START, START, 5, 359, 10, true);
        AbilityVisuals.field(AbilityRuntime.context(mage, FirstGroupSkills.node("qingluo", 6)), START, 7, 100);
        suite.check(observe(hero, seat, now).dangerZones().isEmpty(), "ignore allied, private and healing circles");
        ice.skill.windupPose(ice, true);
        var observed = observe(hero, seat, now);
        suite.check(observed.dangerZones().size() == 1 && observed.nearDanger(START, 0)
                        && !observed.nearDanger(ice.point.add(4.6, 0, 0), 0),
                "ice blast outer ring survives the smaller charge animation");
        ice.skill.windupPose(ice, false);
        suite.check(observe(hero, seat, now).dangerZones().isEmpty() && observed.nearDanger(START, 0),
                "instance cancellation cannot edit the prior delayed frame");
        checkPublicSignals(suite, hero, mage, seat, now);

        for (var difficulty : AiDifficulty.values()) {
            place(hero);
            var variant = new MatchSeat(seat.matchId(), seat.seatIndex(), seat.type(), seat.playerId(),
                    seat.profileName(), seat.displayName(), seat.faction(), seat.lockedCharacterId(),
                    difficulty, seat.statAssist());
            var brain = brain(variant, START);
            int reacted = -1;
            for (int i = 0; i < AbsoluteZeroSkill.WINDUP_TICKS; i++) {
                suite.clock(++now);
                ice.skill.windupPose(ice, true);
                tick(hero, brain, variant, now);
                var frame = brain.reactionBuffer().latestAvailable();
                if (frame == null) suite.check(hero.position().distanceToSqr(START) < .001, "no instant dodge");
                if (reacted < 0 && hero.getX() > START.x + .01) reacted = i;
            }
            var profile = AiReactionBuffer.DifficultyProfile.of(difficulty);
            suite.check(reacted >= profile.minDelayTicks() && reacted <= profile.maxDelayTicks(),
                    "movement follows the tier's delay " + difficulty + " at " + reacted);
            suite.check(hero.getX() > START.x + 1 && (difficulty == AiDifficulty.EASY
                            || hero.getX() - ice.point.x > AbsoluteZeroSkill.RADIUS),
                    "move away at all tiers, exit before impact on normal and hard " + difficulty + " " + hero.position());
            ice.skill.windupPose(ice, false);
            brain.onCleanup(hero, variant);
        }

        place(hero);
        suite.clock(++now);
        var sword = AbilityRuntime.context(mage, FirstGroupSkills.node("lingyuan", 7));
        AbilityVisuals.emit(sword, CHARGE, START.add(-4, 0, 0), START.add(8, 0, 0), 1.5, 0, 24, false);
        var line = observe(hero, seat, now);
        suite.check(line.nearDanger(START, 0) && !line.nearDanger(START.add(9, 0, 0), 0)
                        && !line.nearDanger(START.add(0, 0, 2), 0), "finite sword corridor");
        suite.check(!AiSkillPlacement.safeEngage(line, START.add(1, 0, 0), true)
                        && !AiHeroCombatRouter.isDashPathOpen(hero, line, START.add(2, 0, 0))
                        && AiHeroCombatRouter.isDashPathOpen(hero, line, START.add(0, 0, 4)),
                "an offensive dive cannot end on the sword line, but a lateral escape is legal");
        var brain = brain(seat, START);
        for (int i = 0; i < 23; i++) {
            suite.clock(++now);
            tick(hero, brain, seat, now);
        }
        suite.check(Math.abs(hero.getZ() - START.z) > 1.5, "sidestep the visible sword line " + hero.position());
        suite.clock(++now);
        suite.check(observe(hero, seat, now).dangerZones().isEmpty(), "spent line expires");
        var thunder = AbilityRuntime.context(mage, FirstGroupSkills.node("tianxing", 7));
        AbilityVisuals.emit(thunder, CHARGE, START, START.add(1, 0, 0), 8, 120, 3, false);
        var fan = observe(hero, seat, now);
        suite.check(fan.nearDanger(START.add(5, 0, 0), 0) && !fan.nearDanger(START.add(-2, 0, 0), 0)
                        && !fan.nearDanger(START.add(1, 0, 5), 0), "sector excludes rear and flanks");
        AbilityVisuals.cancelSkill(thunder);

        place(hero);
        field.point = START.add(9, 0, 0);
        field.skill.present(field);
        var route = brain(seat, START.add(19, 0, 0));
        for (int i = 0; i < 36; i++) {
            suite.clock(++now);
            tick(hero, route, seat, now);
            suite.check(hero.position().distanceToSqr(field.point) > 49 && !hero.getLastClientInput().jump(),
                    "do not run or jump into a known field " + hero.position());
        }
        suite.check(Math.abs(hero.getZ() - START.z) > 2, "make lateral progress along the edge of the field");
        AbilityVisuals.cancelSkill(field);

        // Leave the ordinary hero plugin, target selection and progression in control of this seat.
        place(hero);
        field.point = START.add(0, 0, -6);
        field.skill.present(field);
        var live = (AiTacticalBrain) AiBrainFactory.createWithBuild(seat, false);
        for (int i = 0; i < 22; i++) {
            suite.clock(++now);
            tick(hero, live, seat, now);
        }
        suite.check(hero.position().distanceToSqr(field.point) > 49,
                "registered Luoxia exits the ice field with her normal combat plugin " + hero.position());
        live.onCleanup(hero, seat);
        AbilityVisuals.cancelSkill(field);

        place(hero);
        var wall = BlockPos.containing(START).east();
        var level = hero.level();
        for (int z = -1; z <= 1; z++) for (int y = 0; y < 2; y++)
            level.setBlockAndUpdate(wall.offset(0, y, z), Blocks.STONE.defaultBlockState());
        AiArenaNavGrid.clear();
        try {
            field.point = START.add(4, 0, 0);
            field.skill.present(field);
            suite.check(observe(hero, seat, now).dangerZones().isEmpty(), "do not react to a field behind a wall");
            AbilityVisuals.cancelSkill(field);
            var control = PlayerDataProvider.get(hero);
            control.setBuff("g1_root", 24);
            field.point = START.add(-3, 0, 0);
            field.skill.present(field);
            var trapped = brain(seat, START);
            for (int i = 0; i < 12; i++) {
                suite.clock(++now);
                tick(hero, trapped, seat, now);
            }
            suite.check(hero.position().distanceToSqr(START) < .001, "root prevents movement inside a visible danger zone");
            control.setBuff("g1_root", 0);
            for (int i = 0; i < 14; i++) {
                suite.clock(++now);
                tick(hero, trapped, seat, now);
                suite.check(hero.getX() < START.x + .3 || Math.abs(hero.getZ() - START.z) >= 1.79,
                        "do not cross the three-block wall " + hero.position());
            }
            suite.check(Math.abs(hero.getZ() - START.z) > 1.8,
                    "lateral escape when a wall blocks the shortest exit " + hero.position());
        } finally {
            AbilityVisuals.cancelSkill(field);
            for (int z = -1; z <= 1; z++) for (int y = 0; y < 2; y++)
                level.setBlockAndUpdate(wall.offset(0, y, z), Blocks.AIR.defaultBlockState());
            AiArenaNavGrid.clear();
        }
    }

    private static void checkPublicSignals(ArenaFixtureChecks.Suite suite, AiHeroPlayer hero,
            AiHeroPlayer enemy, MatchSeat seat, long now) {
        var bud = AbilityRuntime.context(enemy, FirstGroupSkills.node("qingluo", 3));
        AbilityVisuals.groundSeal(bud, START, .68, HerbVfxGeometry.encodeBudAngle(99, false), 9, 101);
        suite.check(observe(hero, seat, now).dangerZones().isEmpty(), "an unripe bud can be disarmed");
        AbilityVisuals.groundSeal(bud, START, 1.05, HerbVfxGeometry.encodeBudAngle(100, true), 9, 101);
        var ripe = observe(hero, seat, now);
        suite.check(ripe.nearDanger(START.add(1.45, 0, 0), 0) && !ripe.nearDanger(START.add(1.55, 0, 0), 0),
                "avoid the ripe bud trigger, not its larger conditional blast");
        AbilityVisuals.finishInstance(enemy, bud.skill, 101);
        var flame = AbilityRuntime.context(enemy, FirstGroupSkills.node("fenjue", 3));
        AbilityVisuals.fieldLayer(flame, AbilityVfxGeometry.BURST, START, START.add(5, 0, 0),
                1.5, FlameRouteVfx.FLOW, 60, 102);
        var trail = observe(hero, seat, now);
        suite.check(trail.nearDanger(START.add(-1, 0, 0), 0) && !trail.nearDanger(START.add(-2, 0, 0), 0),
                "fire trail end caps are round");
        AbilityVisuals.finishInstance(enemy, flame.skill, 102);

        var time = AbilityRuntime.context(enemy, FirstGroupSkills.node("keheng", 4));
        KehengVisuals.warning(time, START, 3.5, 0, 103);
        var artillery = AbilityRuntime.context(enemy, FirstGroupSkills.node("yike", 6));
        var mark = START.add(5, 0, 0);
        YikeVfx.event(artillery, "heavy_warning", mark, mark, 3.5f, 3);
        suite.check(observe(hero, seat, now).dangerZones().size() == 2, "independent hostile circles can overlap");
        AbilityVisuals.finishInstance(enemy, time.skill, 103);
        var one = observe(hero, seat, now);
        suite.check(one.dangerZones().size() == 1 && !one.nearDanger(START, 0) && one.nearDanger(mark, 0),
                "canceling a time field preserves the artillery warning");
        AbilityVisuals.cancelSkill(artillery);
        var ink = AbilityRuntime.context(enemy, FirstGroupSkills.node("xuanchen", 7));
        AbilityVisuals.groundSeal(ink, START, 4, 359, 13, 0);
        AbilityVisuals.groundSeal(ink, mark, 2, 357, 13, 0);
        suite.check(observe(hero, seat, now).dangerZones().size() == 2, "mirror and main circles coexist");
        AbilityVisuals.cancelSkill(ink);
        var ring = AbilityRuntime.context(enemy, FirstGroupSkills.node("jie", 1));
        AbilityVisuals.field(ring, START, 3.5, 50);
        var boundary = observe(hero, seat, now);
        suite.check(boundary.nearDanger(START, 0) && boundary.nearDanger(START.add(3.5, 0, 0), .1)
                        && !boundary.nearDanger(START.add(0, 1.5, 0), 0)
                        && !boundary.unsafeDash(START.add(4, 0, 0)),
                "Silver Wake covers the interior but allows an outward dash");
        hero.aiConnection().warnings().spentSilverWake(enemy.getId(), ring.now());
        suite.check(observe(hero, seat, now).dangerZones().isEmpty() && boundary.nearDanger(START, 0),
                "Only future observations drop an already triggered Silver Wake");
        AbilityVisuals.cancelSkill(ring);
        var armor = AbilityRuntime.context(enemy, FirstGroupSkills.node("fenjue", 7));
        var original = enemy.position();
        AbilityVisuals.following(armor, AbilityVfxGeometry.SHIELD, enemy, .65, 8);
        suite.check(observe(hero, seat, now).nearDanger(original, 0), "recognize visible pulsing armor");
        enemy.teleportTo(START.x, START.y, START.z - 4);
        var moved = observe(hero, seat, now);
        suite.check(!moved.nearDanger(original, 0) && moved.nearDanger(enemy.position(), 0),
                "a public aura follows the observed pose");
        enemy.setInvisible(true);
        suite.check(observe(hero, seat, now).dangerZones().isEmpty(), "an aura must not follow an invisible enemy");
        enemy.setInvisible(false);
        enemy.teleportTo(original.x, original.y, original.z);
        AbilityVisuals.cancelSkill(armor);
        suite.check(observe(hero, seat, now).dangerZones().isEmpty(), "no phantom area after cancellation");
    }

    private static void place(AiHeroPlayer hero) {
        hero.motion().clearLifeState();
        hero.teleportTo(START.x, START.y, START.z);
        hero.setHealth(hero.getMaxHealth());
        hero.setDeltaMovement(Vec3.ZERO);
        hero.setYRot(-90);
        hero.setOnGround(true);
    }

    private static AiObservation observe(AiHeroPlayer hero, MatchSeat seat, long now) {
        return AiPerceptionBuilder.observe(hero.level(), hero, seat, now);
    }

    private static AiTacticalBrain brain(MatchSeat seat, Vec3 goal) {
        return new AiTacticalBrain(seat, 351L).withMacroAdvisor(new AiTacticalBrain.MacroAdvisor() {
            @Override public boolean isDisengaging() { return true; }
            @Override public Vec3 planGoal(AiObservation obs, AiReactionBuffer memory, MatchSeat s, long now) { return goal; }
        });
    }

    private static void tick(AiHeroPlayer hero, AiTacticalBrain brain, MatchSeat seat, long now) {
        brain.tick(hero, seat, hero.motion(), AiActionGateway.INSTANCE, now);
        hero.tickAuthoritative(now);
    }
}
