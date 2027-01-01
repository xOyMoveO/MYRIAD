package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.huzuo.TwinChecks;
import com.myriad.character.skills.huzuo.TwinControls;
import com.myriad.character.skills.huzuo.TwinRules;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.engine.AiDuelTactics;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import com.myriad.game.ai.tactics.AiBranches;
import com.myriad.game.duel.DuelBots;
import com.myriad.game.duel.DuelBuild;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.IdentityHashMap;
import net.minecraft.world.phys.Vec3;

/** Stationary hero dummy. The test drives aim and approach, never damage, hits, refunds or F timing. */
final class TwinRotationChecks {
    private enum Route { POLICY, STAY, CYCLE, MARK, WEAVE, OPEN }
    private static final int Q = 0, W = 1, E = 2, R = 3, SWAP = 4, BASIC = 5, IDLE = -1;
    private int nextSkill, lastQ = -100, lastSwap = -100, lastAttack = -100;
    private boolean usedBlade;
    private final int wait, ultDelay;

    private TwinRotationChecks(int wait, int ultDelay) {
        this.wait = wait;
        this.ultDelay = ultDelay;
    }

    static void run(AiPolicyFixture f) {
        for (int mask = 0; mask < 8; mask++) {
            var choices = AiBranches.fromMask(mask);
            var plan = DuelBots.loadout(CharacterType.HUZUO, CharacterType.LUOXIA,
                    new AiDuelTactics(AiDifficulty.HARD, null), choices);
            f.check(plan.pointsLeft() == 0 && plan.spent() <= DuelBuild.BUDGET && plan.branches() == mask, "legal plan");
            for (double distance : new double[]{2.8, 4.5, 8}) {
                for (var route : Route.values()) new TwinRotationChecks(34, 15).trial(f, choices, plan, distance, route);
                // Reprice alternate offense, retaining exactly the same four belt items.
                // No estimates of survivability can be drawn from a stationary target.
                if (mask < 2) for (var offer : new int[][]{
                        {4,3,5,0}, {4,4,4,0}, {4,6,1,0}, {5,3,0,4}, {5,3,4,0}, {6,1,4,0}, {6,4,1,0},
                        {6,3,1,2}, {6,2,2,2}, {6,4,0,1}, {6,3,2,1}, {6,2,1,3}, {7,2,0,1}, {7,3,0,0}, {8,0,0,0}}) {
                    for (int spec = 1; spec <= 2; spec++) {
                        int ad = offer[0], speed = offer[1], def = offer[2], haste = offer[3];
                        var alt = DuelBuild.of(CharacterType.HUZUO, mask, new int[]{5, 5, 2, 3},
                                new int[]{ad, 0, speed, def, haste, 0},
                                new int[]{spec, 0, speed >= 4 ? 1 : 0, def >= 4 ? 1 : 0, haste >= 4 ? 1 : 0},
                                new int[]{2, 0, 1, 1, 0});
                        f.check(alt != null && alt.spent() <= DuelBuild.BUDGET, "reprice the legal offensive variant");
                        for (var route : new Route[]{Route.POLICY, Route.MARK})
                            new TwinRotationChecks(34, 15).trial(f, choices, alt, distance, route);
                    }
                }
                if (mask < 2) for (int delay : new int[]{8, 15, 24, 40}) {
                    for (int wait : new int[]{5, 18, 34, 46}) {
                        if (delay != 15 || wait != 34)
                            new TwinRotationChecks(wait, delay).trial(f, choices, plan, distance, Route.MARK);
                    }
                }
            }
        }
        // Boundary checks and additional starting ranges for the selected rotation.
        // Keep stance, aim assistance, gold and the entire build identical across tiers.
        var relay = AiBranches.fromMask(0);
        var plan = DuelBots.loadout(CharacterType.HUZUO, CharacterType.LUOXIA,
                new AiDuelTactics(AiDifficulty.HARD, null), relay);
        var offense = DuelBots.loadout(CharacterType.HUZUO, CharacterType.QINGLUO,
                new AiDuelTactics(AiDifficulty.HARD, null));
        f.check(offense.branches() == relay.mask(), "actual duel branch for the offensive comparison");
        for (double distance : new double[]{3.3, 5.5, 6.5, 10.5, 2, 4, 7.5, 9.5}) {
            for (var tier : AiDifficulty.values()) {
                new TwinRotationChecks(34, 15).trial(f, relay, plan, distance, Route.POLICY, tier);
            }
            new TwinRotationChecks(34, 15).trial(f, relay, plan, distance, Route.MARK);
            new TwinRotationChecks(34, 15).trial(f, relay, plan, distance, Route.CYCLE);
            for (var route : new Route[]{Route.POLICY, Route.MARK, Route.CYCLE})
                new TwinRotationChecks(34, 15).trial(f, relay, offense, distance, route);
        }
    }

    private void trial(AiPolicyFixture f, AiBranches choices, DuelBuild plan, double distance, Route route) {
        trial(f, choices, plan, distance, route, AiDifficulty.HARD);
    }

    private void trial(AiPolicyFixture f, AiBranches choices, DuelBuild plan, double distance, Route route,
                       AiDifficulty tier) {
        var actor = f.fixedTwins(choices, distance, plan, tier);
        var target = f.target();
        var at = target.position();
        var data = PlayerDataProvider.get(actor);
        var t = TwinControls.read(actor);
        var marks = new IdentityHashMap<Object, Long>();
        int swaps = 0, relays = 0, first = -1;
        double total = 0, burst = 0, six = 0;
        float startMana = data.getMana(), spent = 0;
        StringBuilder trace = new StringBuilder();
        for (int tick = 0; tick < 240; ++tick) {
            boolean before = t.wei();
            var move = MoveInput.NONE;
            float manaBefore = data.getMana();
            if (route == Route.POLICY) {
                boolean ready = t.canAttack();
                boolean swapReady = t.canSwap();
                int q = data.getCooldown(plan.node(Q).getId());
                int e = data.getCooldown(plan.node(E).getId());
                int r = data.getCooldown(plan.node(R).getId());
                int w = data.getCooldown(plan.node(W).getId());
                boolean pull = t.secondQ();
                boolean winding = AbilityRuntime.winding(actor) != null;
                var input = f.think(Stance.ENGAGE);
                if (input.aimPoint() != null) f.face(input.aimPoint());
                else f.face(target.getEyePosition());
                f.act();
                boolean startedQ = !winding && AbilityRuntime.winding(actor) != null || pull && !t.secondQ();
                int key = startedQ ? Q
                        : ready && !t.canAttack() ? BASIC : swapReady && !t.free() && !t.canSwap() ? SWAP
                        : data.getCooldown(plan.node(Q).getId()) > q ? Q
                        : data.getCooldown(plan.node(E).getId()) > e ? E
                        : data.getCooldown(plan.node(R).getId()) > r ? R
                        : data.getCooldown(plan.node(W).getId()) > w ? W : IDLE;
                if (key != IDLE) trace.append(tick).append(before ? 'w' : 'z').append("QWERFA".charAt(key)).append(',');
                move = input.moveOverride();
            } else {
                f.face(at.add(0, 1.25, 0));
                int code = choose(f, actor, t, plan, tick, route);
                if (code != IDLE && AiActionGateway.INSTANCE.twinInput(actor, code)) {
                    if (code <= R) nextSkill = tick + 3;
                    if (code == Q) lastQ = tick;
                    if (code == BASIC) lastAttack = tick;
                    if (code == SWAP) lastSwap = tick;
                    if (before && code == Q) usedBlade = true;
                    trace.append(tick).append(before ? 'w' : 'z').append("QWERFA".charAt(code)).append(',');
                }
                if (code != SWAP && t.free()) move = null;
            }
            if (move == null) {
                double gap = at.subtract(actor.position()).horizontalDistance();
                var dir = at.subtract(actor.position());
                float heading = (float)Math.toDegrees(Math.atan2(-dir.x, dir.z));
                actor.motion().submitNavigation(gap > (t.wei() ? 2.5 : 3.5)
                        ? new MoveInput(1, 0, false, true, false) : MoveInput.NONE, heading, f.now());
            } else actor.motion().submitMove(move, f.now());
            total += f.strikeDummy(at);
            spent += Math.max(0, manaBefore - data.getMana());
            if (total > 0 && first < 0) first = tick + 1;
            if (tick == 29) burst = total;
            if (tick == 119) six = total;
            relays += TwinChecks.newRelays(actor, marks);
            if (t.wei() != before) { swaps++; usedBlade = false; }
        }
        f.check(total > 0 && at.equals(target.position()), "real damage against pinned target");
        if (route == Route.STAY) f.check(swaps == 0 && relays == 0, "single-body control");
        if (route == Route.POLICY && tier == AiDifficulty.HARD && choices.mask() == 0
                && distance <= TwinRules.DART_RANGE && plan.rank(Q) == 5) {
            f.check(relays > 0 && swaps > 0, "execute a real handoff on a reachable mark");
        }
        Myriad.LOGGER.info("[twin-dummy] mask={} distance={} route={} tier={} gear={} ranks={} spec={} cost={} armor={} first={} d30={} d120={} d240={} mana={} spent={} swaps={} relays={} trace={}",
                choices.mask(), distance, route == Route.MARK ? "MARK_" + wait + "_" + ultDelay : route, tier,
                "" + plan.attribute(0) + plan.attribute(2) + plan.attribute(3) + plan.attribute(4),
                "" + plan.rank(0) + plan.rank(1) + plan.rank(2) + plan.rank(3), plan.specialization(0),
                plan.spent(), target.getAttributeValue(ModAttributes.PHYSICAL_DEFENSE),
                first, burst, six, total, startMana - data.getMana(), spent, swaps, relays, trace);
    }

    private int choose(AiPolicyFixture f, AiHeroPlayer p, TwinControls t, DuelBuild plan, int tick, Route route) {
        if (!t.free() || AbilityRuntime.moving(p) || AbilityRuntime.winding(p) != null
                || AbilityRuntime.channeling(p)) return IDLE;
        var data = PlayerDataProvider.get(p);
        double d = p.distanceTo(f.target());
        boolean cast = tick >= nextSkill;
        boolean basic = t.canAttack() && d <= (t.wei() ? TwinRules.BLADE_RANGE : TwinRules.DART_RANGE);
        boolean q = cast && data.getCooldown(plan.node(Q).getId()) == 0 && d <= (t.wei() ? TwinRules.WEI_Q_DASH_RANGE + 1e-6 : 10.7);
        boolean ultimate = cast && plan.node(R).index() == 6 && data.getCooldown(plan.node(R).getId()) == 0
                && d > 1 && d <= 9.9 && t.partner().distanceTo(f.target().position()) <= 20;
        boolean swap = route != Route.STAY && t.canSwap() && p.onGround() && tick - lastSwap > 9
                && t.partner().distanceTo(f.target().position()) <= (t.wei() ? TwinRules.DART_RANGE : TwinRules.WEI_Q_DASH_RANGE + 1e-6);
        var hints = f.memory().latestAvailable().ownerHints().twins();
        boolean mark = hints != null && hints.markTicks() > 0;
        if (route == Route.OPEN && ultimate) return R;
        if (route == Route.WEAVE && basic && !t.wei() && !mark) return BASIC;
        if (t.wei() && usedBlade && basic) return BASIC;
        if (route == Route.CYCLE && swap && tick > 0 && tick - lastAttack >= 1 && !q) return SWAP;
        if (q && tick - lastQ >= 3) return Q;
        if (swap && mark && (t.wei() ? usedBlade && tick - lastQ >= wait : tick - lastQ > 3)) return SWAP;
        if (basic && t.wei() && cast && !t.veiled() && data.getCooldown(plan.node(W).getId()) == 0) return W;
        if (basic) return BASIC;
        if (ultimate && (route == Route.STAY || tick - lastQ >= ultDelay)) return R;
        if (swap && route != Route.MARK && tick - lastQ >= 18) return SWAP;
        return IDLE;
    }
}
