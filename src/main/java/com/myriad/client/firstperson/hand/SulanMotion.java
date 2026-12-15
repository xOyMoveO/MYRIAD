package com.myriad.client.firstperson.hand;

import com.myriad.character.skills.sulan.WindCastAnimation;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.client.state.ClientPreferences;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.registry.ModItems;
import com.myriad.registry.ModSounds;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

import static com.myriad.character.ability.AbilityVfxGeometry.CANCEL;
import static com.myriad.character.skills.sulan.WindCastAnimation.*;

/** Shared first/third-person client track for Sulan's locomotion inertia, combat cadence, and showcase emotes. */
public final class SulanMotion {
    public enum Cue {
        REST, SPAWN, IDLE_WIND, INSPECT, VICTORY,
        CUT1, CUT2, CUT3,
        DASH, DASH2, DASH3, DASH_FINISH, THROW, WALL, BOOMERANG, WINDUP, ULT_DASH, ULT_FINISH, DOMAIN, DOMAIN_COLLAPSE
    }

    public record Frame(
            Cue cue, float age, float weight,
            float speed, float lateral, float stop, float land, float turn,
            float ribbonLag, float capeLag, float flip, float clock) {
        public boolean showcase() {
            return cue == Cue.SPAWN || cue == Cue.IDLE_WIND || cue == Cue.INSPECT || cue == Cue.VICTORY;
        }
        public boolean combat() {
            return cue.ordinal() >= Cue.CUT1.ordinal();
        }
    }

    private static final WeakHashMap<Player, SulanMotion> TRACKS = new WeakHashMap<>();

    private Cue cue = Cue.REST;
    private int start, length, idleTicks, combo, prevSwing = -100, lastTick = -1;
    private float speed, lateral, stop, land, turn, ribbonLag, capeLag;
    private boolean grounded = true, swinging;

    private static SulanMotion track(Player p) {
        return TRACKS.computeIfAbsent(p, ignored -> new SulanMotion());
    }

    public static boolean holding(Player p) {
        return p != null && p.isAlive() && !p.isSpectator()
                && p.getMainHandItem().is(ModItems.FENGREN.get());
    }

    public static void reset() {
        TRACKS.clear();
    }

    private void begin(Cue next, int tick, int duration) {
        cue = next;
        start = tick;
        length = duration;
        idleTicks = 0;
    }

    public static void triggerInspect(Player p) {
        if (!holding(p)) return;
        var t = track(p);
        if (t.cue.ordinal() >= Cue.CUT1.ordinal() && p.tickCount < t.start + t.length) return;
        t.begin(Cue.INSPECT, p.tickCount, 34);
        var mc = Minecraft.getInstance();
        if (mc.level != null && p == mc.player) {
            mc.level.playLocalSound(p.getX(), p.getEyeY(), p.getZ(),
                    ModSounds.sulan("inspect"), SoundSource.PLAYERS, 0.45f, 1.0f, false);
        }
    }

    public static void onLocalAttack(Player p) {
        if (!holding(p)) return;
        var t = track(p);
        if (t.prevSwing == p.tickCount) return;
        t.combo = p.tickCount - t.prevSwing <= Math.max(22, (int) p.getCurrentItemAttackStrengthDelay() + 12)
                ? (t.combo + 1) % 3 : 0;
        t.prevSwing = p.tickCount;
        Cue next = switch (t.combo) {
            case 1 -> Cue.CUT2;
            case 2 -> Cue.CUT3;
            default -> Cue.CUT1;
        };
        t.begin(next, p.tickCount, 12);
    }

    public static void receive(AbilityVfxPayload v) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.level.getEntity(v.owner()) instanceof Player p) || !holding(p)) return;
        if (com.myriad.character.ability.AbilityVisualLifetime.expired(v, mc.level.getGameTime())) return;
        if (v.kind() == CANCEL && (v.angle() == 0 || v.theme() == 4)) {
            var active = TRACKS.get(p);
            if (active != null) active.begin(Cue.REST, p.tickCount, 0);
            return;
        }
        if (v.theme() != 4 || !WindCastAnimation.cue(v)) return;
        var t = track(p);
        int sig = (int) v.angle();
        int ab = v.variant();
        if (sig == WindCastAnimation.CANCEL) {
            t.begin(Cue.REST, p.tickCount, 0);
            return;
        }
        Cue next = switch (sig) {
            case WINDUP -> Cue.WINDUP;
            case DASH_START, DASH_HOLD -> {
                if (ab == 6) yield Cue.ULT_DASH;
                int stage = Math.clamp(Math.round(v.radius()), 1, 3);
                yield stage == 3 ? Cue.DASH3 : (stage == 2 ? Cue.DASH2 : Cue.DASH);
            }
            case DASH_STOP -> ab == 6 ? Cue.ULT_FINISH : Cue.DASH_FINISH;
            case CAST -> switch (ab) {
                case 3 -> Cue.THROW;
                case 4 -> Cue.WALL;
                case 5 -> Cue.BOOMERANG;
                case 7 -> v.radius() >= 0.5f ? Cue.DOMAIN_COLLAPSE : Cue.DOMAIN;
                default -> Cue.DASH;
            };
            default -> null;
        };
        if (next == null) return;
        int dur = Math.max(10, v.life());
        if (t.cue == next && (sig == DASH_HOLD || sig == WINDUP) && p.tickCount < t.start + t.length) {
            t.length = p.tickCount - t.start + dur;
        } else {
            t.begin(next, p.tickCount, dur);
        }
    }

    public static void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null || !ClientDataHolder.modEnabled()) {
            TRACKS.clear();
            return;
        }
        if (mc.isPaused()) return;
        TRACKS.keySet().removeIf(p -> p.level() != mc.level || p.isRemoved() || !holding(p));
        for (var p : mc.level.players()) {
            if (!holding(p) || p != mc.player && (p.isInvisibleTo(mc.player) || !FogOfWarClient.shouldRenderPlayer(p.getId()))) {
                continue;
            }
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
        float rate = (float) Math.min(1.0, vel.horizontalDistance() * 4.2);
        stop = Math.max(stop * 0.62f, Math.max(0f, speed - rate));
        speed = rate;
        lateral = (float) Math.clamp((vel.x * Math.cos(yaw) + vel.z * Math.sin(yaw)) * 4.2, -1.0, 1.0);
        land = !first && !grounded && p.onGround() ? 1.0f : land * 0.66f;
        grounded = p.onGround();
        float deltaYaw = Mth.wrapDegrees(p.getYRot() - p.yRotO) / 22.0f;
        turn = 0.52f * turn + 0.48f * Math.clamp(deltaYaw, -1.0f, 1.0f);

        // Separate inertia constants: long celadon ribbons lag slower/wider than the short capelet!
        ribbonLag = ribbonLag * 0.80f + (turn * 0.85f + lateral * 0.55f) * 0.20f;
        capeLag = capeLag * 0.65f + (turn * 0.50f + lateral * 0.35f) * 0.35f;

        if (local && (ClientDataHolder.buffTicks("g1_stun") > 0 || ClientDataHolder.syncedCounter("hero_respawn") > 0)) {
            begin(Cue.REST, n, 0);
            return;
        }
        if (p.isSwinging() && !swinging && n - prevSwing > 2
                && (cue.ordinal() < Cue.CUT1.ordinal() || n >= start + length)) {
            onLocalAttack(p);
        }
        swinging = p.isSwinging();

        if (first && cue == Cue.REST) {
            // Spawn showcase: wind-step & feather reassembly (interruptible by any combat/movement).
            begin(Cue.SPAWN, n, 24);
            if (local && mc.level != null) {
                mc.level.playLocalSound(p.getX(), p.getEyeY(), p.getZ(),
                        ModSounds.sulan("porcelain_snap"), SoundSource.PLAYERS, 0.36f, 1.02f, false);
            }
        }
        if (n >= start + length && cue != Cue.REST) {
            cue = Cue.REST;
        }
        if (cue.ordinal() >= Cue.CUT1.ordinal()) return;

        // Any movement, turning, damage, item use or channeling interrupts showcase emotes cleanly.
        if (speed > 0.08f || Math.abs(turn) > 0.22f || p.isUsingItem() || p.hurtTime > 0
                || (local && ClientDataHolder.isChanneling())) {
            if (cue != Cue.REST) begin(Cue.REST, n, 0);
            idleTicks = 0;
            return;
        }
        var result = com.myriad.client.state.MatchResultsStore.latest();
        if (local && cue != Cue.VICTORY && mc.gui.screen() instanceof com.myriad.client.gui.MatchResultsScreen
                && result != null && ClientDataHolder.faction() != null
                && ClientDataHolder.faction().getName().equals(result.winner())) {
            begin(Cue.VICTORY, n, 80);
            return;
        }
        if (cue == Cue.REST && ++idleTicks >= 120) {
            begin(Cue.IDLE_WIND, n, 52);
        }
    }

    public static Frame frame(Player p, float partial) {
        var t = track(p);
        float age = (p.tickCount - t.start) + partial;
        float u = Math.clamp(age / Math.max(1, t.length), 0f, 1f);
        float w = Math.min(1f, Math.min(u * 4f, (1f - u) * 3f));
        w = w * w * (3f - 2f * w);
        // Cosmetic-only final-segment air flip during ULT_FINISH (never touches camera/hitbox/server position)
        float flip = ClientPreferences.Option.SULAN_CAMERA.on() && t.cue == Cue.ULT_FINISH && u < 0.78f
                ? Math.clamp(u / 0.78f, 0f, 1f) : 0f;
        return new Frame(t.cue, age, w, t.speed, t.lateral, t.stop, t.land, t.turn,
                t.ribbonLag, t.capeLag, flip, p.tickCount + partial);
    }
}
