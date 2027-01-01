package com.myriad.game.duel;

import com.myriad.game.match.MatchRoomChecks;
import com.myriad.game.lobby.MatchRooms;
import com.myriad.network.RoomProtocol.Op;

import com.myriad.Myriad;
import com.myriad.character.skills.huzuo.TwinChecks;
import com.myriad.character.skills.huzuo.TwinControls;
import com.myriad.character.skills.huzuo.TwinState;
import com.myriad.combat.DamageCalc;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.network.RoomProtocol.Op;
import com.myriad.combat.CombatImpactFeedback;
import com.myriad.combat.effect.ControlStatusSystem;
import com.myriad.game.GameManager;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import com.myriad.game.ModState;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.match.ArenaFixtureChecks;
import com.myriad.game.match.DuelArenaChecks;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.DuelActionPayload;
import com.myriad.network.payload.DuelReportPayload;
import com.myriad.player.PlayerLifecycleSystem;
import com.myriad.player.PlayerTickSystem;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * A complete match on the packaged court. The only human commands are in the lobby, draft
 * and preparation. All movement, contact, score changes and the end come from live rules.
 */
public final class DuelPursuitChecks {
    private final ArenaFixtureChecks.Suite suite;
    private final ServerPlayer human;
    private final List<Trace> fights = new ArrayList<>();
    private DuelView view;
    private UUID match;
    private DuelReport report;

    private DuelPursuitChecks(ArenaFixtureChecks.Suite suite) {
        this.suite = suite;
        human = suite.player(4871);
        human.setNoGravity(false);
        suite.onSend = (viewer, packet) -> {
            if (viewer != human || !(packet instanceof ClientboundCustomPayloadPacket custom)) return;
            if (custom.payload() instanceof DuelView state) view = state;
            if (custom.payload() instanceof DuelReportPayload result) {
                var delivery = DuelOutbox.Delivery.decode(result.report());
                suite.check(delivery != null && report == null, "exactly one readable duel report");
                report = delivery.report();
            }
        };
    }

    public static void run(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var fixture = new ArenaFixtureChecks.Suite(server);
        var before = GameManager.snapshot();
        boolean enabled = ModState.isEnabled(), training = TrainingMode.isEnabled();
        long time = server.overworld().getGameTime();
        fixture.check(!Duels.active() && !AiMatchRuntime.hasSeats(), "pursuit needs an empty match slot");
        try {
            fixture.install();
            fixture.command("myriad mod on");
            TrainingMode.setEnabled(false);
            DuelArenaChecks.withCourt(helper, () -> {
                var exercise = new DuelPursuitChecks(fixture);
                try {
                    exercise.play();
                    exercise.beacon();
                    Duels.abort(server);
                    exercise.brush();
                    Duels.abort(server);
                    exercise.soloHunt();
                    Duels.abort(server);
                    exercise.coverPartner();
                    Duels.abort(server);
                    exercise.twinPressure(false);
                    Duels.abort(server);
                    exercise.twinPressure(true);
                    Duels.abort(server);
                    exercise.relay();
                } finally {
                    Duels.abort(server);
                    if (exercise.match != null) DuelReport.ack(exercise.human, exercise.match.toString());
                }
            });
        } catch (Exception error) {
            throw new IllegalStateException("Duel pursuit setup or simulation failed", error);
        } finally {
            DuelLobby.clear();
            QueueLobby.reset(server);
            AiMatchRuntime.cleanup(server);
            fixture.removePlayers();
            fixture.clock(time);
            GameManager.restore(before, server);
            TrainingMode.setEnabled(training);
            ModState.setEnabled(enabled);
        }
        helper.succeed();
    }

    private void send(String command) {
        suite.receive(human, new DuelActionPayload(view == null ? 0 : view.revision(), command));
    }

    private void play() {
        send("refresh");
        suite.check(view != null && view.phase().equals("LOBBY"), "duel entry available");
        MatchRoomChecks.duel(suite,human,null,"fenjue",false);
        match = Duels.matchId();
        suite.check(match != null && view.phase().equals("PICK") && view.rival().hero().isEmpty(),
                "named challenge starts only after arbitration with private locks");
        var ai = AiMatchRuntime.aiPlayers().getFirst();
        send("pick:luoxia");
        send("lock");
        step(ai);
        suite.check(view.phase().equals("PREPARE") && view.rival().hero().equals("fenjue")
                        && view.self().hero().equals("luoxia") && view.damage() == 100 && view.durability() == 100,
                "melee attacker versus stationary archer, no stat assist");

        // Four possible bouts, including a replay. The limit only fails a hung session.
        for (int tick = 0; Duels.active() && tick < 4 * (DuelSeries.FIGHT_TICKS + 140); tick++) {
            if (view.phase().equals("PREPARE") && !view.self().ready()) send("ready");
            if (!Duels.fighting()) {
                step(ai);
                continue;
            }
            int elapsed = Duels.elapsed();
            if (elapsed == 0) {
                boolean blue = fights.size() % 2 != 0;
                suite.check(ai.position().distanceToSqr(DuelArena.spawn(blue)) < .01
                                && human.position().distanceToSqr(DuelArena.spawn(!blue)) < .01
                                && !VisionSystem.canLock(ai, human)
                                && !VisionSystem.clearSight(ai.level(), ai.getEyePosition(), human.getEyePosition()),
                        "start at opposite gates with real opaque cover on bout " + (fights.size() + 1));
                fights.add(new Trace(blue, GameManager.get().heroDamageOf(ai.getUUID())));
            }
            var trace = fights.getLast();
            step(ai);
            trace.sample(ai, human, elapsed + 1);
            if (!Duels.fighting()) Myriad.LOGGER.info("[duel-pursuit] bout={} {}", fights.size(), trace);
        }
        suite.check(!Duels.active() && report != null && match.equals(report.id())
                        && !AiMatchRuntime.hasSeats() && GameManager.get().getPhase() == GameManager.Phase.WAITING,
                "natural finish, report and seat release: " + fights);
        suite.check(fights.size() >= 2 && fights.size() == report.bouts().size()
                        && report.seats().getLast().ai() && report.seats().getLast().id().equals(ai.getUUID()),
                "each recorded bout belongs to the same AI seat through side changes");
        for (int i = 0; i < fights.size(); ++i) {
            var trace = fights.get(i);
            var bout = report.bouts().get(i);
            suite.check(trace.flank && trace.crossed && trace.maxStepBeforeSight < 2.5,
                    "continuous unassisted movement around opening cover: " + trace);
            suite.check(trace.sight > 0 && trace.contact >= trace.sight && trace.nearest < 10,
                    "real controller acquires the stationary opponent and closes range: " + trace);
            suite.check(trace.hit > 0 && trace.hit < 1200 && bout.stats().getLast().dealt() > 0
                            && bout.stats().getFirst().taken() > 0,
                    "a real hit must remove HP before ring damage is possible: " + trace);
        }
        Myriad.LOGGER.info("[duel-pursuit] result={} winner={} score={}:{} bouts={}", report.reason(),
                report.winner(), report.seats().getFirst().wins(), report.seats().getLast().wins(), fights);
    }

    /** A second match exercises the real lone support policy, input and resolved field on the court. */
    private void beacon() {
        DuelReport.ack(human, match.toString());
        report = null;
        send("refresh");
        MatchRoomChecks.duel(suite,human,null,"yunsheng",false);
        match = Duels.matchId();
        suite.check(match != null, "Yunsheng duel starts");
        var ai = AiMatchRuntime.aiPlayers().getFirst();
        send("pick:luoxia");
        send("lock");
        step(ai);
        send("ready");
        for (int i = 0; i < 100 && !Duels.fighting(); i++) step(ai);
        suite.check(Duels.fighting(), "Yunsheng duel reaches combat");
        var center = DuelArena.center();
        ai.setPos(center.add(-5, 0, 0));
        human.setPos(center.add(5, 0, 0));
        ai.setHealth(ai.getMaxHealth() * .64f);
        boolean covered = false;
        for (int i = 0; i < 80; i++) {
            step(ai);
            var point = com.myriad.character.skills.yunsheng.CovenantLink.activeBeacon(ai);
            if (point == null) continue;
            double distance = point.distanceTo(ai.position());
            if (!covered) {
                Myriad.LOGGER.info("[duel-beacon] caster={} opponent={} field={}", ai.position(), human.position(), point);
                suite.check(distance <= 4, "Own shield zone covers caster at confirmation, distance=" + distance);
                covered = true;
            }
            if (distance <= 4 && com.myriad.player.ModShieldSystem.value(ai) > 0) return;
        }
        throw new AssertionError("The lone support must receive the actual beacon shield");
    }

    private AiHeroPlayer challenge(String hero, String opponent) {
        send("refresh");
        MatchRoomChecks.action(suite, human, Op.CREATE, 0, 0, "1v1");
        MatchRoomChecks.action(suite, human, Op.AI, 1, 0, "hard," + hero + ",100,100,100,100");
        MatchRoomChecks.action(suite, human, Op.START, 0, 0, "");
        match = Duels.matchId();
        suite.check(match != null, hero + " challenge starts");
        var ai = AiMatchRuntime.aiPlayers().getFirst();
        send("pick:" + opponent);
        send("lock");
        step(ai);
        send("ready");
        for (int i = 0; i < 100 && !Duels.fighting(); i++) step(ai);
        suite.check(Duels.fighting() && AiMatchRuntime.seat(ai.getUUID()).difficulty() == AiDifficulty.HARD
                        && view.rival().hero().equals(hero), hero + " reaches combat on hard");
        return ai;
    }

    /** Only a real solo takeover can turn Opening into a hunt. */
    private void soloHunt() {
        var ai = challenge("huzuo", "shuo");
        var center = DuelArena.center();
        ai.setPos(center);
        human.setPos(center.add(5, 0, 0));
        TwinState.actors(ai).getFirst().setPos(center.add(0, 0, 1));
        var t = TwinControls.read(ai);
        var data = PlayerDataProvider.get(ai);
        String ult = com.myriad.character.FirstGroupSkills.node("huzuo", 6).getId();
        suite.check(data.getCooldown(ult) == 0 && com.myriad.character.skills.huzuo.Solo.intercept(ai, human),
                "Hu Zuo goes down with the ultimate available");
        TwinState.finishDuelTick(ai);
        suite.check(t.wei() && t.solo(), "Hu Wei takes over");
        for (int i = 0; i < 20 && data.getCooldown(ult) == 0; i++) step(ai);
        suite.check(data.getCooldown(ult) > 0, "Hu Wei hunts his visible opponent before the solo deadline");
    }

    /** Disable the opener so a dart and a hit on the other body are the only new cues. */
    private void coverPartner() {
        var ai = challenge("huzuo", "shuo");
        var center = DuelArena.center();
        ai.setPos(center);
        ai.setYRot(-90);
        human.setPos(center.add(3.5, 0, 0));
        var t = TwinControls.read(ai);
        var partner = TwinState.actors(ai).getFirst();
        partner.setPos(center.add(0, 0, 2));
        var data = PlayerDataProvider.get(ai);
        data.getSkillLevels().keySet().forEach(k -> data.setCooldown(k, 200));
        for (int i = 0; i < 20 && t.canAttack(); i++) step(ai);
        suite.check(!t.canAttack() && !t.wei() && t.canSwap(), "Hu Zuo opens without swapping on a healthy partner");
        var hp = t.partnerHealth();
        DamageCalc.dealSkillDamage(human, partner, 300, DamageCalc.Kind.PHYSICAL, 0);
        suite.check(t.partnerHealth() < hp && t.reserve() > .6, "Visible rival wounds the reserve");
        for (int i = 0; i < 14 && !t.wei(); i++) step(ai);
        suite.check(t.wei(), "Take over the threatened reserve while the dart is cooling down");
    }

    /** The same wound should lead to a safe handoff or a withdrawal, depending on the reserve. */
    private void twinPressure(boolean bothLow) {
        var ai = challenge("huzuo", "shuo");
        var center = DuelArena.center();
        ai.setPos(center);
        ai.setYRot(-90);
        human.setPos(center.add(3.5, 0, 0));
        var t = TwinControls.read(ai);
        var partner = TwinState.actors(ai).getFirst();
        partner.setPos(center.add(0, 0, 2));
        ai.setHealth(ai.getMaxHealth() * .28f);
        if (bothLow) t.loseHealth(ai.getMaxHealth() * .80f);
        var brain = (AiTacticalBrain) AiMatchRuntime.controller(ai.getUUID());
        var memory = brain.reactionBuffer();
        memory.resetForNewLife();
        boolean withdraw = false;
        for (int tick = 0; tick < 24 && !t.wei(); tick++) {
            step(ai);
            var plan = brain.lastMicroDecision();
            if (plan != null && human.getUUID().equals(plan.focusEnemyId())
                    && plan.stance() == AiMicroEngine.Stance.RETREAT) withdraw = true;
        }
        suite.check(bothLow ? withdraw && !t.wei() : !withdraw && t.wei(),
                "Twin pressure: bothLow=" + bothLow + " withdrew=" + withdraw + " wei=" + t.wei()
                        + " partner=" + t.partner() + " decision=" + brain.lastMicroDecision());
    }

    /** No forced focus, positions, damage or aim. The stationary rival can still be pulled. */
    private void relay() {
        var ai = challenge("huzuo", "chixiao");
        var marks = new java.util.IdentityHashMap<Object, Long>();
        int swaps = 0, relays = 0, orders = 0, firstHit = -1, start = GameManager.get().heroDamageOf(ai.getUUID());
        boolean wei = false, moving = false;
        int tick = 0;
        for (; tick < 1000 && Duels.fighting(); tick++) {
            step(ai);
            if (firstHit < 0 && GameManager.get().heroDamageOf(ai.getUUID()) > start) firstHit = tick + 1;
            var t = TwinControls.read(ai);
            if (t == null || t.solo()) continue;
            if (t.wei() != wei) swaps++;
            if (!moving && t.positioning()) orders++;
            relays += TwinChecks.newRelays(ai, marks);
            wei = t.wei();
            moving = t.positioning();
        }
        Myriad.LOGGER.info("[duel-relay] ticks={} firstHit={} damage={} orders={} swaps={} relays={} ended={}",
                tick, firstHit, GameManager.get().heroDamageOf(ai.getUUID()) - start, orders, swaps, relays,
                !Duels.fighting());
        suite.check(firstHit > 0 && swaps > 0 && relays > 0, "Unassisted hard relay from the opposite gate");
    }

    /** Script contact and its loss. The bot turns, scouts and exits via normal player controls. */
    private void brush() {
        var ai = challenge("hanze", "luoxia");
        var center = DuelArena.center();
        var brain = (AiTacticalBrain) AiMatchRuntime.controller(ai.getUUID());
        var side = AiMatchRuntime.seat(ai.getUUID()).faction();
        var data = PlayerDataProvider.get(ai);
        var q = com.myriad.character.FirstGroupSkills.node("hanze", 2).getId();
        data.getSkillLevels().keySet().forEach(k -> data.setCooldown(k, 200));
        ai.setPos(center.add(-10, 0, 17));
        ai.setYRot(-90);
        human.setPos(center.add(-3, 0, 17));
        var memory = brain.reactionBuffer();
        for (int i = 0; i < 12 && memory.trackedEnemy(human.getUUID()) == null; i++) step(ai);
        suite.check(memory.trackedEnemy(human.getUUID()) != null && ai.getInventory().countItem(ModItems.SCOUT_TOTEM.get()) == 1,
                "Scout has contact and the purchased totem");
        human.setPos(center.add(2, 0, 19));
        suite.check(!VisionSystem.canSee(ai, human), "Opponent vanished into south brush");
        int blind = -1, planted = -1;
        boolean unlocked = false;
        for (int i = 0; i < 70; i++) {
            var last = memory.trackedEnemy(human.getUUID());
            if (last != null && !last.isCurrentlyVisible() && !unlocked) {
                data.setCooldown(q, 0);
                unlocked = true;
            }
            step(ai);
            last = memory.trackedEnemy(human.getUUID());
            if (blind < 0 && last != null && last.blindCastUsed && data.getCooldown(q) > 0) blind = i;
            var wards = TacticalSupplySystem.wardPositions(ai.level(), side);
            if (!wards.isEmpty()) {
                suite.check(DuelArena.brushId(wards.getFirst()) == 2
                                && ai.getInventory().countItem(ModItems.SCOUT_TOTEM.get()) == 0,
                        "Actual belt consumption covers the south grass");
                planted = i;
                break;
            }
        }
        suite.check(blind >= 0 && planted > blind, "One legal blind Q then a ward, Q=" + blind
                + " ward=" + planted + " pos=" + ai.position() + " decision=" + brain.lastMicroDecision());

        // Forget the previous exchange. The south patch is warded, so search the north one.
        memory.resetForNewLife();
        ai.setPos(center);
        ai.setDeltaMovement(Vec3.ZERO);
        human.setPos(center.add(1, 0, -18));
        int scout = -1;
        for (int i = 0; i < 42; i++) {
            step(ai);
            if (memory.latestAvailable() == null) continue;
            var plan = brain.lastMicroDecision();
            suite.check(memory.trackedEnemy(human.getUUID()) == null && plan.focusEnemyId() == null
                            && !plan.blindCastOpportunity() && DuelArena.brushId(plan.moveGoal()) == 1,
                    "Search unwarded brush on the first empty observation, decision=" + plan);
            if (ai.getZ() < center.z - 3) { scout = i; break; }
        }
        suite.check(scout >= 0, "Actually leave center to search, position=" + ai.position());

        // Reveal the wounded bot while its opponent remains outside the north patch.
        ai.setPos(center.add(0, 0, -17));
        ai.setDeltaMovement(Vec3.ZERO);
        ai.setHealth(ai.getMaxHealth() * .28f);
        human.setPos(center.add(7, 0, -17));
        memory.resetForNewLife();
        VisionSystem.revealCombatant(ai, 80);
        suite.check(VisionSystem.exposedInBrush(ai), "The duel sends the actual exposure warning");
        Vec3 start = ai.position();
        int left = -1;
        for (int i = 0; i < 48; i++) {
            step(ai);
            if (!DuelArena.brush(ai.position()) && ai.position().distanceTo(start) > 3) {
                left = i;
                break;
            }
        }
        suite.check(left >= 0 && brain.lastMicroDecision().stance() == AiMicroEngine.Stance.RETREAT,
                "Exposed low-health bot physically leaves brush, position=" + ai.position()
                        + " decision=" + brain.lastMicroDecision());
        Myriad.LOGGER.info("[duel-brush] blindQ={} ward={} scout={} leave={} travel={}", blind, planted, scout, left,
                start.distanceTo(ai.position()));
    }

    private void step(AiHeroPlayer ai) {
        var server = suite.server;
        suite.clock(server.overworld().getGameTime() + 1);
        DuelClock.startTick(server);
        if (Duels.fighting()) {
            // No client submits inputs. Let native gravity and knockback move the idle seat.
            // The AI receives its single authoritative motion and skill step inside Duels.tick.
            human.level().tickNonPassenger(human);
            ai.level().tickNonPassenger(ai);
            human.doTick();
            PlayerTickSystem.tick(human);
            PlayerLifecycleSystem.onServerTick(server);
        }
        Duels.tick(server);
        ControlStatusSystem.tick(server);
        CombatImpactFeedback.flush(server);
    }

    private static final class Trace {
        final boolean blue;
        final int baseline;
        boolean flank, crossed;
        int sight = -1, contact = -1, hit = -1;
        double nearest = Double.POSITIVE_INFINITY, maxStepBeforeSight;
        Vec3 last, goal;
        int stuck;
        long evaluations;

        Trace(boolean blue, int baseline) {
            this.blue = blue;
            this.baseline = baseline;
            last = DuelArena.spawn(blue);
        }

        void sample(AiHeroPlayer ai, ServerPlayer human, int tick) {
            var feet = ai.position();
            Vec3 relative = feet.subtract(DuelArena.center());
            if (sight < 0) {
                maxStepBeforeSight = Math.max(maxStepBeforeSight, feet.distanceTo(last));
                if (VisionSystem.canLock(ai, human)) sight = tick;
            }
            if (!crossed && Math.abs(relative.z) >= 2.5) flank = true;
            if (relative.x * (blue ? -1 : 1) < 10) crossed = true;
            nearest = Math.min(nearest, feet.distanceTo(human.position()));
            if (AiMatchRuntime.controller(ai.getUUID()) instanceof AiTacticalBrain brain) {
                stuck = Math.max(stuck, brain.navigator().stuckStage());
                evaluations = brain.microEvaluations();
                var action = brain.lastMicroDecision();
                if (action != null) {
                    goal = action.moveGoal();
                    if (contact < 0 && human.getUUID().equals(action.focusEnemyId())) contact = tick;
                }
            }
            if (hit < 0 && human.getHealth() < human.getMaxHealth()
                    && GameManager.get().heroDamageOf(ai.getUUID()) > baseline) hit = tick;
            last = feet;
        }

        @Override public String toString() {
            return String.format(Locale.ROOT,
                    "gate=%s flank=%s crossed=%s firstSight=%d focus=%d hit=%d nearest=%.2f maxStep=%.2f "
                            + "stuckStage=%d decisions=%d last=%s goal=%s",
                    blue ? "blue" : "red", flank, crossed, sight, contact, hit, nearest,
                    maxStepBeforeSight, stuck, evaluations, last, goal);
        }
    }
}
