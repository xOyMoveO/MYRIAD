package com.myriad.client.firstperson.dagger;

import com.myriad.character.skills.cendu.CenduVfx;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.input.MeleeAssistInput;
import com.myriad.client.overlay.MatchTabOverlay;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.registry.ModItems;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.EntityHitResult;

import static com.myriad.character.ability.AbilityVfxGeometry.*;

/** Client ticks own the clocks. Rendering samples the same actor track in either camera. */
public final class CenduMotion {
    public enum Cue {
        REST, PICK, PLANT, WATCH, KILL, WIN, INSPECT,
        POKE, LIFT, SIDE, HEAVY, SHORT,
        SEND, RETREAT, BRACE, RECOIL, TURN, SWEEP, RUSH, CHARGE
    }

    public record Frame(
            Cue cue, float age, float weight, float speed, float lateral, float retreat,
            float stop, float land, float turn, boolean full, float clock,
            float sprintWeight, float walkPhase) {

        /** Legacy 11-arg constructor kept for existing checks such as {@code CenduGripChecks}. */
        public Frame(Cue cue, float age, float weight, float speed, float lateral, float retreat,
                     float stop, float land, float turn, boolean full, float clock) {
            this(cue, age, weight, speed, lateral, retreat, stop, land, turn, full, clock, 0f, 0f);
        }

        public float push() {
            return switch (cue) {
                case POKE, LIFT, SIDE, HEAVY, SHORT, SEND, TURN, RUSH -> weight;
                case RECOIL -> -weight;
                default -> 0;
            };
        }
    }

    private static final WeakHashMap<Player, CenduMotion> tracks = new WeakHashMap<>();
    private Cue cue = Cue.REST;
    private long fullUntil;
    private int crestCount;
    private long joined = Long.MIN_VALUE;

    static float surge(Player p) {
        var t = track(p);
        return t.joined == Long.MIN_VALUE ? 1 : Math.clamp((p.level().getGameTime() - t.joined) / 10f, 0, 1);
    }

    private int start, length, idle, combo, previous = -100, lastTick = -1, pendingKill = -100;
    private float speed, smoothSpeed, prevSmoothSpeed;
    private float sprintWeight, prevSprintWeight;
    private float walkPhase, prevWalkPhase;
    private float lateral, retreat, stop, land, turn, ready, point, close;
    private boolean grounded, swinging;

    private static CenduMotion track(Player p) {
        return tracks.computeIfAbsent(p, ignored -> new CenduMotion());
    }

    private static boolean holding(Player p) {
        return p.isAlive() && !p.isSpectator() && p.getMainHandItem().is(ModItems.LIANGCHAO_SPEAR.get());
    }

    private void begin(Cue next, int tick, int duration) {
        cue = next;
        start = tick;
        length = duration;
        idle = 0;
    }

    private static double distance(Minecraft mc) {
        if (!(mc.hitResult instanceof EntityHitResult hit) || !ClientDataHolder.canFight()
                || !MeleeAssistInput.hasAttackTarget(mc)) return -1;
        if (hit.getEntity() instanceof Player opponent && ClientDataHolder.faction() != null) {
            int team = ClientDataHolder.faction().ordinal() + 1;
            if (MatchTabOverlay.players().stream().noneMatch(e -> e.id().equals(opponent.getUUID())
                    && e.faction() > 0 && e.faction() != team && e.respawnTick() <= 0)) return -1;
        }
        return mc.player.getEyePosition().distanceTo(hit.getLocation());
    }

    static boolean attack(Player p) {
        var t = track(p);
        if (t.previous == p.tickCount) return t.cue == Cue.SHORT;
        double d = p == Minecraft.getInstance().player ? distance(Minecraft.getInstance()) : -1;
        boolean shortGrip = d > 0 && d < com.myriad.character.skills.cendu.TideRange.NORMAL;
        t.combo = p.tickCount - t.previous <= Math.max(22, p.getCurrentItemAttackStrengthDelay() + 10)
                && t.cue != Cue.SHORT ? (t.combo + 1) % 4 : 0;
        t.previous = p.tickCount;
        t.begin(shortGrip ? Cue.SHORT : switch (t.combo) {
            case 1 -> Cue.LIFT;
            case 2 -> Cue.SIDE;
            case 3 -> Cue.HEAVY;
            default -> Cue.POKE;
        }, p.tickCount, shortGrip ? 10 : 14);
        t.pendingKill = -100;
        return shortGrip;
    }

    static boolean startInspect(Player p) {
        if (p == null || !holding(p)) return false;
        var t = track(p);
        if (t.cue.ordinal() >= Cue.POKE.ordinal() && p.tickCount < t.start + t.length) return false;
        if (t.cue == Cue.INSPECT && p.tickCount < t.start + t.length) return false;
        t.begin(Cue.INSPECT, p.tickCount, (int) Math.round(CenduSpearPrototype.INSPECT_DURATION));
        return true;
    }

    static void cancelInspect(Player p) {
        if (p == null) return;
        var t = tracks.get(p);
        if (t != null && t.cue == Cue.INSPECT) {
            t.begin(Cue.REST, p.tickCount, 0);
        }
    }

    static void clearLocal(Player p) {
        if (p == null) return;
        var t = tracks.get(p);
        if (t != null) {
            t.begin(Cue.REST, p.tickCount, 0);
            t.previous = t.pendingKill = -100;
            t.sprintWeight = t.prevSprintWeight = 0f;
            t.smoothSpeed = t.prevSmoothSpeed = 0f;
            t.speed = t.lateral = t.retreat = t.stop = t.land = t.turn = 0f;
        }
    }

    public static void kill(UUID id) {
        var mc = Minecraft.getInstance();
        var p = mc.level == null ? null : mc.level.getPlayerByUUID(id);
        if (p != null && holding(p))
            track(p).pendingKill = p.tickCount;
    }

    static void receive(AbilityVfxPayload v) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.level.getEntity(v.owner()) instanceof Player p) || !holding(p)
                || com.myriad.character.ability.AbilityVisualLifetime.expired(v, mc.level.getGameTime())) return;
        if (v.kind() == CANCEL && (v.angle() == 0 || v.theme() == CenduVfx.THEME)) {
            var active = tracks.get(p);
            if (active != null && (v.angle() == 0 || active.cue == Cue.CHARGE || active.cue == Cue.BRACE)) {
                active.begin(Cue.REST, p.tickCount, 0);
                active.previous = active.pendingKill = -100;
            }
            return;
        }
        if (v.theme() != CenduVfx.THEME) return;
        var t = track(p);
        if (CenduVfx.crestPose(v)) {
            if (v.angle() == 3 && t.crestCount < 3) t.joined = v.started();
            t.crestCount = (int) v.angle();
            t.fullUntil = v.started() + v.life();
            return;
        }
        if (v.kind() == BURST && CenduVfx.basic(v.angle()) && p != mc.player) {
            if (v.from().distanceTo(p.getEyePosition()) < com.myriad.character.skills.cendu.TideRange.NORMAL)
                t.begin(Cue.SHORT, p.tickCount, 10);
            return;
        }
        if (v.kind() == TRAIL && v.variant() == 0) return;
        if (v.kind() == BEAM && (v.angle() == CenduVfx.PREVIEW || v.angle() == CenduVfx.CREST_WAVE || v.angle() == CenduVfx.SPIRAL)) return;
        Cue next = switch (v.kind()) {
            case CHARGE -> Cue.CHARGE;
            case ARC -> v.life() > 3 ? Cue.SWEEP : Cue.CHARGE;
            case BURST -> v.variant() == 4 ? Cue.RECOIL : null;
            case TRAIL -> v.variant() == 3 ? Cue.RETREAT : v.variant() == 5 ? Cue.TURN : Cue.RUSH;
            case BEAM -> v.variant() == 4 ? Cue.BRACE
                    : v.angle() == CenduVfx.LOCKED ? Cue.CHARGE : Cue.SEND;
            default -> null;
        };
        if (next == null || next == Cue.BRACE && t.cue == Cue.RECOIL && p.tickCount < t.start + t.length) return;
        t.previous = t.pendingKill = -100;
        int duration = Math.max(10, v.life());
        if (t.cue == next && p.tickCount < t.start + t.length && (v.kind() == TRAIL || next == Cue.BRACE || next == Cue.CHARGE))
            t.length = p.tickCount - t.start + duration;
        else t.begin(next, p.tickCount, duration);
    }

    static void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null || !ClientDataHolder.modEnabled()) {
            tracks.clear();
            return;
        }
        if (mc.isPaused()) return;
        tracks.keySet().removeIf(p -> p.level() != mc.level || p.isRemoved() || !holding(p));
        for (var p : mc.level.players()) {
            if (!holding(p) || !FogOfWarClient.canTrack(p, mc.player)) continue;
            track(p).advance(p, mc);
        }
    }

    private void advance(Player p, Minecraft mc) {
        int n = p.tickCount;
        if (lastTick == n) return;
        boolean first = lastTick < 0;
        lastTick = n;
        boolean local = p == mc.player;
        var vel = p.position().subtract(p.xo, p.yo, p.zo);
        double yaw = Math.toRadians(p.getYRot());
        float rate = (float) Math.min(1.0, vel.horizontalDistance() * 4.0);
        stop = Math.max(stop * 0.64f, Math.max(0f, speed - rate));
        speed = rate;

        prevSmoothSpeed = smoothSpeed;
        smoothSpeed += (rate - smoothSpeed) * (rate > smoothSpeed ? 0.34f : 0.24f);
        if (smoothSpeed < 1e-4f) smoothSpeed = 0f;

        boolean combatBusy = cue.ordinal() >= Cue.POKE.ordinal() && n < start + length;
        boolean sprinting = p.isSprinting() && !p.isCrouching() && !p.isSwimming() && !p.isFallFlying()
                && (!local || !ClientDataHolder.isChanneling())
                && (rate > 0.12f || (local && mc.options.keyUp.isDown()));
        float targetSprint = (sprinting && !combatBusy) ? 1f : 0f;
        prevSprintWeight = sprintWeight;
        float sprintStep = targetSprint > sprintWeight ? 0.28f : 0.24f;
        sprintWeight = Mth.clamp(sprintWeight + (targetSprint - sprintWeight) * sprintStep, 0f, 1f);
        if (sprintWeight < 1e-3f && targetSprint == 0f) sprintWeight = 0f;

        prevWalkPhase = walkPhase;
        walkPhase += (0.20f + 0.56f * smoothSpeed + 0.24f * sprintWeight);

        lateral = (float) Math.clamp((vel.x * Math.cos(yaw) + vel.z * Math.sin(yaw)) * 4, -1, 1);
        retreat = (float) Math.clamp((vel.x * Math.sin(yaw) - vel.z * Math.cos(yaw)) * 4, 0, 1);
        land = !first && !grounded && p.onGround() ? 1 : land * 0.65f;
        grounded = p.onGround();
        turn = 0.5f * turn + 0.5f * Math.clamp(Mth.wrapDegrees(p.getYRot() - p.yRotO) / 24f, -1f, 1f);
        if (local && (ClientDataHolder.buffTicks("g1_stun") > 0 || ClientDataHolder.syncedCounter("hero_respawn") > 0)) {
            begin(Cue.REST, n, 0);
            pendingKill = -100;
            return;
        }
        if (p.isSwinging() && !swinging && n - previous > 2 && (cue.ordinal() < Cue.POKE.ordinal() || n >= start + length))
            attack(p);
        swinging = p.isSwinging();
        double d = local ? distance(mc) : -1;
        ready += ((d > 0 ? 1 : 0) - ready) * 0.38f;
        point += ((d >= com.myriad.character.skills.cendu.TideRange.TIP ? 1 : 0) - point) * 0.38f;
        close += ((d > 0 && d < com.myriad.character.skills.cendu.TideRange.NORMAL ? 1 : 0) - close) * 0.38f;
        if (first && cue == Cue.REST) begin(Cue.PICK, n, 18);
        if (n >= start + length) {
            if (cue == Cue.PICK) begin(Cue.PLANT, n, 22);
            else cue = Cue.REST;
        }
        if (cue.ordinal() >= Cue.POKE.ordinal()) return;
        if (speed > 0.08f || p.isSprinting() || Math.abs(turn) > 0.2f || d > 0 || p.isUsingItem()
                || p.hurtTime > 0 || local && ClientDataHolder.isChanneling()) {
            begin(Cue.REST, n, 0);
            return;
        }
        if (pendingKill >= n - 25 && cue == Cue.REST) {
            begin(Cue.KILL, n, 18);
            pendingKill = -100;
        }
        var result = com.myriad.client.state.MatchResultsStore.latest();
        if (local && cue != Cue.WIN && mc.gui.screen() instanceof com.myriad.client.gui.MatchResultsScreen
                && result != null
                && ClientDataHolder.faction() != null && ClientDataHolder.faction().getName().equals(result.winner()))
            begin(Cue.WIN, n, 100);
        if (cue == Cue.REST && ++idle >= 120) begin(Cue.WATCH, n, 60);
    }

    static int crests(Player p) {
        var t = track(p);
        return p == Minecraft.getInstance().player ? ClientDataHolder.syncedCounter("g1_cendu_crest")
                : p.level().getGameTime() < t.fullUntil ? t.crestCount : 0;
    }

    static Frame frame(Player p, float partial) {
        var t = track(p);
        float pt = Math.clamp(partial, 0f, 1f);
        float age = (p.tickCount - t.start) + pt;
        float u = Math.clamp(age / Math.max(1, t.length), 0f, 1f);
        float w = Math.min(1f, Math.min(u * 4f, (1f - u) * 3f));
        w = w * w * (3f - 2f * w);
        boolean full = crests(p) >= 3;
        float smSpeed = Mth.lerp(pt, t.prevSmoothSpeed, t.smoothSpeed);
        float sw = Mth.lerp(pt, t.prevSprintWeight, t.sprintWeight);
        float wp = Mth.lerp(pt, t.prevWalkPhase, t.walkPhase);
        return new Frame(t.cue, age, w, smSpeed, t.lateral, t.retreat, t.stop, t.land, t.turn, full,
                p.tickCount + pt, sw, wp);
    }

    static void stance(Player p, Frame frame, CenduSpearPrototype proto) {
        stance(p, frame, proto, com.myriad.client.LobbyClient.reducedMotion());
    }

    static void stance(Player p, Frame frame, CenduSpearPrototype proto, boolean reduced) {
        var t = track(p);
        float watch = switch (frame.cue) {
            case WATCH, PICK, KILL -> frame.weight;
            default -> 0;
        };
        float phase = reduced ? 0f : frame.walkPhase;
        proto.stance(t.ready, t.point, t.close, frame.full ? 1 : 0, watch,
                (float) (1.9 * Math.sin(frame.age * 0.079)) * watch,
                frame.sprintWeight, phase);
    }
}
