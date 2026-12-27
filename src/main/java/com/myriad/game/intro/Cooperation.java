package com.myriad.game.intro;

import com.myriad.game.Faction;
import com.myriad.game.ai.*;
import com.myriad.game.ai.engine.AiPerceptionBuilder;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.tactics.AiMapOrders;
import com.myriad.game.arena.MapSight;
import com.myriad.game.arena.MapSystem;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.signal.*;
import com.myriad.network.payload.SignalAckRequest;
import com.myriad.network.payload.TeamSignalRequest;
import com.myriad.network.payload.TeamSignalsPayload;
import com.myriad.network.payload.TeamStatusPayload;
import com.myriad.player.PlayerDataProvider;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import static com.myriad.game.intro.Island.*;

/** P06. Only public waypoints enter the practice layout. No seat is registered with a live match. */
final class Cooperation extends ExerciseRun {
    private static final Vec3 HOME = at(-1, 12), CROSSING = at(-6, 21), RALLY = at(-13, 31);
    private static final Vec3 WARNING = at(-13, 44), DANGER = at(-13, 60), REQUEST = at(-13, 37);
    private enum Phase { NEAR_GATHER, NEAR_ARRIVAL, NEAR_RETREAT, GATHER, REPLY, RETREAT, REGROUP }
    private Phase phase = Phase.NEAR_GATHER;
    private final MatchSeat seat;
    private final AiReactionBuffer reaction;
    private boolean returning, bound;
    private long candidate, answered, invitation, retry;
    private long acceptedRally, acceptedHelp, acceptedRetreat;
    private int arrived, replied, reunited;

    RecordBook.CooperationFacts facts() {
        return new RecordBook.CooperationFacts(acceptedRally, arrived, acceptedHelp, replied, acceptedRetreat, reunited);
    }
    private Vec3 goal, retreatStart;
    private long deadline;
    private boolean moved;

    Cooperation(Lesson lesson, Exercise card, Exercise.Mode mode) {
        super(lesson, card, mode);
        ally();
        var ai = team.ally;
        seat = new MatchSeat(ai.matchId(), ai.seatIndex(), ParticipantType.AI, ai.getUUID(),
                ai.getGameProfile().name(), ai.aiDisplayName(), Faction.GUARDIAN, "chixiao", AiDifficulty.NORMAL, AiStatAssist.NONE);
        reaction = new AiReactionBuffer(seat.difficulty(), ai.getUUID().getLeastSignificantBits());
        // A branch off the main track, connected by a walkable crossing. Only in the leased world.
        var level = p.level();
        for (int z=16; z<=63; z++) for (int x=-16; x<=(z<=32 ? -3 : -10); x++) {
            var floor = new BlockPos(x, Y-1, z);
            level.setBlock(floor, x == -13 || z == 21 ? Blocks.PRISMARINE_BRICKS.defaultBlockState()
                    : Blocks.SMOOTH_QUARTZ.defaultBlockState(), 2);
            for (int h=1; h<=4; h++) level.setBlock(floor.above(h), Blocks.AIR.defaultBlockState(), 2);
        }
        for (var point : List.of(CROSSING, RALLY, WARNING))
            level.setBlock(BlockPos.containing(point).below(), Blocks.SEA_LANTERN.defaultBlockState(), 2);
    }

    boolean onBranch(ServerPlayer player) {
        return player.getZ() >= 16 && player.getZ() < 64 && player.getX() >= -16
                && player.getX() < (player.getZ() < 33 ? 0 : -9);
    }

    private static boolean enabled() {
        return MapSight.enabled() && !Boolean.getBoolean("myriad.disableTacticalMap")
                && !Boolean.getBoolean("myriad.disableMapAI");
    }

    boolean remote() { return bound && !finished && enabled(); }

    boolean member(ServerPlayer actor) {
        if (actor != p && actor != team.ally) return false;
        String expected = actor == p ? lesson.course.hero() : seat.lockedCharacterId();
        return expected.equals(PlayerDataProvider.get(actor).getCharacterId()) && actor.level() == p.level()
                && actor.level() == actor.level().getServer().overworld()
                && !actor.isRemoved() && actor.isAlive() && !actor.isSpectator() && !actor.hasDisconnected()
                && actor.getCamera() == actor && PlayerDataProvider.get(actor).getFaction() == Faction.GUARDIAN
                && !com.myriad.character.skills.jie.JieState.isolated(actor);
    }

    private void bind() {
        var lane = new LaneSystem.Layout();
        lane.enabled.retainAll(List.of(LaneSystem.Lane.MID));
        var path = lane.paths.get(LaneSystem.Lane.MID);
        for (var point : List.of(HOME, CROSSING, RALLY, WARNING, DANGER))
            path.put(path.size()+1, BlockPos.containing(point));
        lane.fountains.put(Faction.GUARDIAN, new BlockPos(0,Y,0));
        lane.fountains.put(Faction.DESTRUCTION, BlockPos.containing(DANGER));
        LaneSystem.activateLayout(lane);
        MapSystem.activate(new MapSystem.Layout(Map.of(1,new BlockPos(-24,Y,-6),2,new BlockPos(16,Y,-6),
                3,new BlockPos(16,Y,78),4,new BlockPos(-24,Y,78)),null));
        bound = true;
    }

    void stopMap() {
        if (!bound) return;
        bound = false;
        reaction.resetForNewLife();
        TeamSignals.clear();
        LaneSystem.activateLayout(new LaneSystem.Layout());
        MapSystem.activate(new MapSystem.Layout(Map.of(),null));
        if (!p.isRemoved()) {
            MapSystem.tick(p.level());
            TeamStatusPayload.sync(p.level().getServer());
        }
    }

    @Override void close() { stopMap(); super.close(); }

    @Override String hint() {
        if (!warmupPhase() && !enabled()) return "远程协作已关闭 · 近距练习不计分";
        if (!detail.isEmpty()) return detail;
        return switch (phase) {
            case NEAR_GATHER -> "热身 · 用 {signal} 向青旗发集合";
            case NEAR_ARRIVAL -> "热身 · 等守星者到青旗";
            case NEAR_RETREAT -> "热身 · 向来路发撤退，退至起点";
            case GATHER -> "0/100 · 打开 {map}，点金框跨线集合";
            case REPLY -> "30/100 · 在 {map} 点守星者的求援，回应他";
            case RETREAT -> "60/100 · {map} 指向金框，按 2 再按回车撤退";
            case REGROUP -> "60/100 · 守星者已收到撤退，去金框路口会合";
        };
    }

    Vec3 flag() {
        if (!remote()) return null;
        return switch (phase) {
            case GATHER -> RALLY;
            case REPLY -> REQUEST;
            case RETREAT -> WARNING;
            case REGROUP -> CROSSING;
            default -> null;
        };
    }

    @Override void update() {
        if (warmupPhase()) { warmup(); return; }
        if (!enabled()) { stopMap(); return; }
        if (!bound) bind();
        MapSystem.tick(p.level());
        TeamStatusPayload.sync(p.level().getServer());
        var ai = team.ally;
        if (TacticalMap.forPlayer(p) == null || TacticalMap.forPlayer(ai) == null) return;
        long now = p.level().getGameTime();
        reaction.ingest(AiPerceptionBuilder.observe(p.level(), ai, seat, now), now);
        if (phase == Phase.REPLY) { invite(now); return; }
        if (phase == Phase.REGROUP) {
            team.move(ai, goal, .6);
            moved |= Math.hypot(p.getX()-retreatStart.x, p.getZ()-retreatStart.z) >= 1;
            if (ai.position().distanceToSqr(goal) < 3 && !moved)
                detail = "60/100 · 守星者已回撤，移动至金框路口会合";
            if (moved && ai.position().distanceToSqr(goal) < 3 && closeTo(goal, 4)) {
                reunited = ticks;
                points = 100;
                finish(true);
            }
            return;
        }
        if (goal != null && now >= deadline) {
            goal = null;
            detail = "集合已过期 · 请再点金框下令";
        }
        if (goal == null) decide(now);
        if (goal == null || phase != Phase.GATHER) return;
        team.move(ai, goal, .6, true);
        if (ai.position().distanceToSqr(RALLY) < 3) {
            arrived = ticks;
            points = 30;
            phase = Phase.REPLY;
            goal = null;
            detail = "";
        }
    }

    private boolean warmupPhase() {
        return phase == Phase.NEAR_GATHER || phase == Phase.NEAR_ARRIVAL || phase == Phase.NEAR_RETREAT;
    }

    private void warmup() {
        if (phase == Phase.NEAR_GATHER && team.ordered()) {
            phase = Phase.NEAR_ARRIVAL;
            note("守星者 · 正在前往");
        }
        if (phase == Phase.NEAR_ARRIVAL && team.arrive()) {
            phase = Phase.NEAR_RETREAT;
            // Ignore near retreats issued before the escort reached the first flag.
            for (var active : TeamSignals.activeSignalsFor(Faction.GUARDIAN,p.level()))
                signal = Math.max(signal,active.serial());
            return;
        }
        if (phase != Phase.NEAR_RETREAT) return;
        var cmd = order();
        if (cmd != null && cmd.kind() == TeamSignalKind.RETREAT.ordinal() && cmd.position().z < FLAG) returning = true;
        if (!returning) return;
        team.move(team.ally, HOME, .6);
        if (team.ally.position().distanceToSqr(HOME) < 3 && p.getZ() < 15) {
            phase = Phase.GATHER;
            if (enabled()) bind();
        }
    }

    /** Admission only. The AI must independently see and answer this exact serial after its reaction delay. */
    void sent(long serial, int kind, double x, double z) {
        if (goal != null || phase != Phase.GATHER && phase != Phase.RETREAT) return;
        candidate = 0;
        if (phase == Phase.GATHER && kind == TeamSignalKind.GATHER.ordinal() && x < -9
                && Math.hypot(p.getX()-x, p.getZ()-z) > TeamSignalRules.RANGE
                && p.getX() > -9 && p.getZ() < 16) candidate = serial;
        else if (phase == Phase.RETREAT && kind == TeamSignalKind.RETREAT.ordinal()
                && Math.hypot(WARNING.x-x, WARNING.z-z) < 3) candidate = serial;
        detail = candidate != 0 ? "等待守星者判断路线" : phase == Phase.GATHER
                ? "从起点用 {map} 点金框集合，须超过 18 格" : "指向新金框，按 2 再确认撤退";
    }

    private void decide(long now) {
        var frame = reaction.latestAvailable();
        if (frame == null || candidate == 0 || candidate <= answered) return;
        var order = AiMapOrders.select(frame, now);
        if (order == null || order.serial() != candidate) return;
        var choice = AiMapOrders.evaluate(frame, order, now, false, false);
        if (choice == null) return;
        var ack = new SignalAckRequest(order.version(), order.serial(), choice.reply());
        if (!AiActionGateway.INSTANCE.answerMapOrder(team.ally, ack).accepted()) return;
        answered = candidate;
        if (phase == Phase.GATHER && choice.reply() == SignalAckRequest.Reply.COMING && RALLY.equals(choice.goal())
                && Math.hypot(RALLY.x-order.x(), RALLY.z-order.z()) < 3) {
            deadline = order.until();
            acceptedRally = answered;
            goal = choice.goal();
            detail = "守星者 · 正在赶来，等他到达跨线旗点";
        } else if (phase == Phase.RETREAT && CROSSING.equals(choice.goal()) && choice.reply() == SignalAckRequest.Reply.SEEN) {
            retreatStart = p.position();
            acceptedRetreat = answered;
            goal = choice.goal();
            phase = Phase.REGROUP;
            detail = "";
        } else {
            detail = phase == Phase.RETREAT ? "守星者未能回撤 · 重发金框撤退" : switch (choice.reason()) {
                case "unsafe_defense" -> "敌方防区，无法支援 · 改点金框集合";
                case "too_far", "no_route", "no_public_anchor" -> "路线过远或不通 · 改点金框集合";
                default -> "守星者未抵达指定旗点 · 改点金框集合";
            };
        }
    }

    private void invite(long now) {
        if (invitation > 0 && TeamSignals.answered(team.ally, invitation, p)) {
            acceptedHelp = invitation;
            replied = ticks;
            points = 60;
            phase = Phase.RETREAT;
            detail = "";
            return;
        }
        if (now < retry || !VisionSystem.personallySeesPoint(team.ally, REQUEST)) return;
        int kind = TeamSignalKind.HELP.ordinal();
        var request = new TeamSignalRequest(kind, REQUEST.add(0,.2,0));
        if (!AiActionGateway.INSTANCE.sendTeamSignal(team.ally, request).accepted()) return;
        retry = now + TeamSignalsPayload.LIFE;
        for (var entry : TeamSignals.activeSignalsFor(Faction.GUARDIAN, p.level()))
            if (entry.sender().equals(team.ally.getUUID()) && entry.kind() == kind)
                invitation = Math.max(invitation, entry.serial());
    }

    @Override void finish(boolean terminal) {
        if (finished) return;
        boolean complete = terminal && points == 100 && phase == Phase.REGROUP;
        finished = true;
        stopMap();
        lesson.finish(this, complete ? 100 : Math.min(points,59));
    }
}
