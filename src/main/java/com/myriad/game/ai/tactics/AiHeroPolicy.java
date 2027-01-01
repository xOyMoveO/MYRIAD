package com.myriad.game.ai.tactics;

import net.minecraft.server.level.ServerPlayer;

import com.myriad.character.AttributeSpecializations.Option;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiPerceptionBuilder;
import com.myriad.game.ai.engine.AiReactionBuffer.TrackedEnemy;
import java.util.List;
import java.util.UUID;
import java.util.function.IntPredicate;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * One policy per seated player. Policies own their build and combos, never a live opponent.
 * The executor handles aim limits, action pacing, ground confirmation and acknowledgement.
 */
abstract class AiHeroPolicy {
    abstract AiProgressionManager.HeroBuild build(boolean alternate);
    abstract Plan decide(Context c);

    String unlockOrder(boolean alternate) { return "QWE"; }
    String upgradeOrder(boolean alternate) { return "QEW"; }
    double basicRange(Context c) { return 3.3; }
    double clearRange(Context c) { return 0; }
    void reset() {}
    MoveInput travel(MoveInput step, long now) { return step; }
    boolean needsFountain(ServerPlayer player, AiObservation obs) { return false; }
    void accepted(Context c, Plan p) {}

    /** Check the current aim and terrain just before issuing a committed input. */
    boolean aligned(Context c, Plan plan) { return true; }

    /** Optional real basic input when this policy would only track an out-of-range enemy. */
    Plan pressureBasic(Context c, double speed) { return null; }

    /** Special input edges go through the corresponding real action gateway. */
    boolean custom(Context c, AiActionGateway actions, int code) { return false; }
    /** Report only the committing edge, never a preview, hold tick or cancellation. */
    int customSlot(int code) { return CUSTOM; }

    record Context(ServerPlayer player, AiObservation obs, AiMicroEngine.Decision micro, long now,
            AiDifficulty difficulty, AiProgressionManager.HeroBuild build,
            TrackedEnemy focus, AiFarmTarget farm, boolean retreat, boolean commit, IntPredicate readiness,
            String wingSite) {
        boolean passiveB() { return FirstGroupSkills.byId(build.passiveId()).index() == 1; }
        boolean majorB() { return FirstGroupSkills.byId(build.majorId()).index() == 5; }
        boolean ultimateB() { return FirstGroupSkills.byId(build.ultimateId()).index() == 7; }
        boolean enemy() { return focus != null && farm == null; }
        boolean alliedFollowUp(Vec3 at) {
            for (var ally : obs.allies()) {
                if (!ally.alive() || ally.immobilized() || ally.hpRatio() < .4f) continue;
                var call = AiIntent.read(obs, ally, now);
                if (call != null && (call.kind() == AiIntent.Kind.LEAVE || call.kind() == AiIntent.Kind.YIELD)) continue;
                if (AiArrival.ticks(obs, ally.pos(), ally.role(), at) <= 16) return true;
            }
            return false;
        }
        boolean target() { return farm != null || focus != null; }
        Vec3 aim() {
            if (farm != null) return farm.aim();
            return focus == null ? null : focus.lastKnownPos.add(0, 1, 0);
        }
        double distance() {
            if (farm != null) return farm.distance();
            return focus == null ? Double.POSITIVE_INFINITY : obs.self().pos().distanceTo(focus.lastKnownPos);
        }
        boolean ready(int slot) { return slot >= 0 && slot < 4 && readiness.test(slot); }
        boolean incoming() { return AiHeroCombatRouter.isThreatIncomingAtSelf(obs, now); }
        boolean clear(Vec3 feet) {
            return feet != null && AiPerceptionBuilder.hasClearLineOfSight(player.level(), player, feet);
        }
        boolean safe(Vec3 feet) {
            return clear(feet) && AiSkillPlacement.safeEngage(obs, feet, micro != null && micro.allowTowerDive())
                    && AiHeroCombatRouter.isDashPathOpen(player, obs, feet);
        }
        Vec3 escape() {
            Vec3 home = obs.arena().ownFountain();
            Vec3 from = obs.self().pos();
            Vec3 goal = retreat && micro != null ? micro.moveGoal() : null;
            if (goal == null || goal.distanceToSqr(from) < 1) goal = home;
            if (goal == null && focus != null) goal = from.subtract(focus.lastKnownPos).add(from);
            return goal == null ? Vec3.ZERO : goal.subtract(from).multiply(1, 0, 1).normalize();
        }
    }

    static boolean firstInLine(Context c) {
        Vec3 from = c.obs().self().pos();
        Vec3 line = c.focus().lastKnownPos.subtract(from).multiply(1, 0, 1);
        double length = line.length();
        Vec3 direction = line.normalize();
        for (var body : c.obs().visibleEnemies()) {
            if (!body.id().equals(c.focus().id) && body.lineOfSight()
                    && inFront(from, direction, length, body.pos())) return false;
        }
        for (var unit : c.obs().objectives()) {
            if (unit.isMinion() && unit.health() > 0 && unit.faction() != c.obs().self().faction()
                    && inFront(from, direction, length, unit.pos())) return false;
        }
        return true;
    }

    private static boolean inFront(Vec3 from, Vec3 direction, double length, Vec3 body) {
        var offset = body.subtract(from);
        double along = offset.dot(direction);
        return along > 0 && along < length - .3 && Math.abs(offset.y) < 1.8
                && Math.abs(offset.x * direction.z - offset.z * direction.x) < .9;
    }

    static boolean insideTarget(Context c) {
        // Cast.target needs an entering face. Estimate the standing hitbox from released sight only.
        var center = c.focus().lastKnownPos.add(0, .9, 0);
        return AABB.ofSize(center, .6, 1.8, .6).inflate(.65).contains(c.obs().self().eyePos());
    }

    static final int BASIC = -1, CUSTOM = -2, IDLE = -3;
    record Plan(int slot, int code, Vec3 point, boolean targeted, double speed, Vec3 origin,
            MoveInput moveOverride, boolean alignKeys, UUID beneficiary) {
        Plan protect(UUID id) { return new Plan(slot, code, point, targeted, speed, origin, moveOverride, alignKeys, id); }
        Plan move(MoveInput move) { return new Plan(slot, code, point, targeted, speed, origin, move, false, beneficiary); }
        /** For instant dashes whose default (no directional key) also follows the intended direction. */
        Plan afterMove(MoveInput move) { return new Plan(slot, code, point, targeted, speed, origin, move, true, beneficiary); }
    }

    private static final Plan NONE = watch(null);
    static Plan idle() { return NONE; }
    static Plan watch(Vec3 point) { return aim(IDLE, point); }
    static Plan track(double speed) { return shot(IDLE, speed); }
    static Plan basic(double speed) { return shot(BASIC, speed); }
    static Plan cast(int slot) { return aim(slot, null); }
    static Plan aim(int slot, Vec3 point) { return new Plan(slot, 0, point, false, 0, null, null, false, null); }
    static Plan shot(int slot, double speed) { return new Plan(slot, 0, null, true, speed, null, null, false, null); }
    static Plan custom(int code, Vec3 point) { return new Plan(CUSTOM, code, point, false, 0, null, null, false, null); }
    static Plan customShot(int code, double speed) { return customShot(code, speed, null); }
    static Plan customShot(int code, double speed, Vec3 origin) {
        return new Plan(CUSTOM, code, null, true, speed, origin, null, false, null);
    }

    /** The three letters select passive, E and R branches from the authoritative skill book. */
    static AiProgressionManager.HeroBuild profile(CharacterType hero, boolean b, String branches, String... stats) {
        if (!branches.matches("[AB]{3}")) throw new IllegalArgumentException(branches);
        String id = hero.getId();
        var attributes = List.of(stats);
        // Only teammate support benefits from Blessing.
        boolean allySupport = hero == CharacterType.YUNSHENG || (hero == CharacterType.XUANCHEN && b);
        return new AiProgressionManager.HeroBuild(id + (b ? "_b" : "_a"),
                FirstGroupSkills.node(id, branches.charAt(0) - 'A').getId(),
                FirstGroupSkills.node(id, 2).getId(), FirstGroupSkills.node(id, 3).getId(),
                FirstGroupSkills.node(id, 4 + branches.charAt(1) - 'A').getId(),
                FirstGroupSkills.node(id, 6 + branches.charAt(2) - 'A').getId(), attributes,
                b && hero != CharacterType.JIE ? Option.PURSUIT : Option.ARMOR_PIERCE,
                allySupport ? Option.BLESSING : Option.MAGIC_PIERCE,
                b ? Option.LIGHTFOOT : Option.FLURRY,
                b ? Option.SPIRIT_ARMOR : Option.STEELBONE, b && hero != CharacterType.QINUO ? Option.BREATH : Option.COMBO);
    }
}
