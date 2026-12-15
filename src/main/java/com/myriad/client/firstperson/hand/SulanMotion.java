package com.myriad.client.firstperson.hand;

import com.myriad.character.skills.sulan.ReturningWindBladeSkill;
import com.myriad.character.skills.sulan.WindCastAnimation;
import com.myriad.character.skills.sulan.WindComboBladeSkill;
import com.myriad.character.skills.sulan.WindWalkingBladeSkill;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.render.FogOfWarClient;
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

/** Shared first/third-person client track for Sulan's locomotion inertia, multi-phase combat cues, and feather detachment. */
public final class SulanMotion {
    public enum Cue {
        REST(10), SPAWN(24), IDLE_WIND(52), INSPECT(34), VICTORY(80),
        CUT1(11), CUT2(11), CUT3(13), EMPOWER_PA(14), EMPOWER_PB(14),
        DASH(10), DASH2(10), DASH3(10), DASH_FINISH(10),
        THROW(10), WALL(12),
        BOOMERANG(9), BOOMERANG_HOLD(10), BOOMERANG_CATCH(10), BOOMERANG_DISSIPATE(10),
        WINDUP(10), ULT_DASH(10), ULT_FINISH(14), ULT_STOP(10),
        DOMAIN(12), DOMAIN_COLLAPSE(13);

        public final int defaultDuration;
        Cue(int defaultDuration) { this.defaultDuration = defaultDuration; }
    }

    public record Frame(
            Cue cue, float age, float progress, float weight,
            float speed, float runBlend, float lateral, float stop, float land, float turn,
            float ribbonLag, float capeLag, float clock,
            boolean feathersDetached, boolean boomerangBoosted, boolean domainActive,
            float passiveCharge, boolean passiveReady, int dashStage) {

        public boolean showcase() {
            return cue == Cue.SPAWN || cue == Cue.IDLE_WIND || cue == Cue.INSPECT || cue == Cue.VICTORY;
        }

        public boolean combat() {
            return cue.ordinal() >= Cue.CUT1.ordinal();
        }

        public boolean basicCut() {
            return cue == Cue.CUT1 || cue == Cue.CUT2 || cue == Cue.CUT3
                    || cue == Cue.EMPOWER_PA || cue == Cue.EMPOWER_PB;
        }

        public static Frame sample(Cue cue, float progress, float speed, float stop,
                                   boolean feathersDetached, boolean boomerangBoosted) {
            float u = Math.clamp(progress, 0f, 1f);
            float w = Math.min(1f, Math.min(u * 4f, (1f - u) * 3f));
            w = w * w * (3f - 2f * w);
            float age = u * cue.defaultDuration;
            int stage = cue == Cue.DASH3 ? 3 : (cue == Cue.DASH2 ? 2 : 1);
            return new Frame(cue, age, u, w, speed, speed, 0f, stop, 0f, 0f,
                    0f, 0f, age, feathersDetached, boomerangBoosted, false, 0f, false, stage);
        }
    }

    private static final WeakHashMap<Player, SulanMotion> TRACKS = new WeakHashMap<>();

    private Cue cue = Cue.REST;
    private int start, length = 1, idleTicks, combo, prevSwing = -100, lastTick = -1;
    private int localSwingTick = -100, syncedSwingTick = -100;
    private int dashStage = 1;
    private float speed, runBlend, lateral, stop, land, turn, ribbonLag, capeLag;
    private boolean grounded = true, swinging;
    private boolean boomerangActive, boomerangReturning, boomerangBoosted;
    private int boomerangUntil = Integer.MIN_VALUE;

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

    public static void clearOwner(int entityId) {
        var mc = Minecraft.getInstance();
        if (mc.level == null) return;
        if (mc.level.getEntity(entityId) instanceof Player p) {
            TRACKS.remove(p);
        }
    }

    private static int defaultDuration(Cue c) {
        return c.defaultDuration;
    }

    private void begin(Cue next, int tick, int duration) {
        cue = next;
        start = tick;
        length = Math.max(1, duration);
        idleTicks = 0;
    }

    private void clearBoomerang() {
        boomerangActive = false;
        boomerangReturning = false;
        boomerangBoosted = false;
        boomerangUntil = Integer.MIN_VALUE;
    }

    public static void triggerInspect(Player p) {
        if (!holding(p)) return;
        var t = track(p);
        if (t.boomerangActive || (t.cue.ordinal() >= Cue.CUT1.ordinal() && p.tickCount < t.start + t.length)) return;
        t.begin(Cue.INSPECT, p.tickCount, 34);
        var mc = Minecraft.getInstance();
        if (mc.level != null && p == mc.player) {
            mc.level.playLocalSound(p.getX(), p.getEyeY(), p.getZ(),
                    ModSounds.sulan("inspect"), SoundSource.PLAYERS, 0.45f, 1.0f, false);
        }
    }

    public static void onLocalAttack(Player p) {
        onLocalAttack(p, 0);
    }

    public static void onLocalAttack(Player p, int empoweredKind) {
        if (!holding(p)) return;
        var t = track(p);
        if (t.prevSwing == p.tickCount) return;
        t.combo = p.tickCount - t.prevSwing <= Math.max(28, (int) Math.ceil(p.getCurrentItemAttackStrengthDelay()) + 16)
                ? (t.combo + 1) % 3 : 0;
        t.prevSwing = p.tickCount;
        t.localSwingTick = p.tickCount;
        Cue next = basicCue(t.combo, empoweredKind);
        t.begin(next, p.tickCount, defaultDuration(next));
    }

    private static Cue basicCue(int comboIdx, int empoweredKind) {
        if (empoweredKind == 1) return Cue.EMPOWER_PA;
        if (empoweredKind == 2) return Cue.EMPOWER_PB;
        return switch (Math.floorMod(comboIdx, 3)) {
            case 1 -> Cue.CUT2;
            case 2 -> Cue.CUT3;
            default -> Cue.CUT1;
        };
    }

    public static void receive(AbilityVfxPayload v) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.level.getEntity(v.owner()) instanceof Player p) || !holding(p)) return;
        if (com.myriad.character.ability.AbilityVisualLifetime.expired(v, mc.level.getGameTime())) return;
        if (v.kind() == CANCEL && (v.angle() == 0 || v.theme() == 4)) {
            var active = TRACKS.get(p);
            if (active != null) {
                if (v.angle() == 0) {
                    active.clearBoomerang();
                    active.begin(Cue.REST, p.tickCount, 1);
                } else if (v.variant() == 5) {
                    active.clearBoomerang();
                    if (active.cue == Cue.BOOMERANG_HOLD || active.cue == Cue.BOOMERANG) {
                        active.begin(Cue.REST, p.tickCount, 1);
                    }
                } else if (v.variant() != 7) {
                    active.begin(Cue.REST, p.tickCount, 1);
                }
            }
            return;
        }
        if (v.theme() != 4 || !WindCastAnimation.cue(v)) return;
        var t = track(p);
        int sig = (int) v.angle();
        int ab = v.variant();
        int n = p.tickCount;

        if (sig == BASIC_SWING) {
            int comboIdx = Math.floorMod(Math.round(v.radius()), 3);
            int empoweredKind = Math.clamp(ab, 0, 2);
            Cue next = basicCue(comboIdx, empoweredKind);
            boolean local = p == mc.player;
            if (local && Math.abs(n - t.localSwingTick) <= 2) {
                if (empoweredKind > 0 && t.cue != next) {
                    t.cue = next;
                    t.length = defaultDuration(next);
                }
                return;
            }
            t.combo = comboIdx;
            t.prevSwing = n;
            t.syncedSwingTick = n;
            t.begin(next, n, defaultDuration(next));
            return;
        }

        if (sig == WindCastAnimation.CANCEL) {
            if (ab == 5) t.clearBoomerang();
            t.begin(Cue.REST, n, 1);
            return;
        }

        if (sig == BOOMERANG_HOLD) {
            t.boomerangActive = true;
            t.boomerangReturning = v.radius() >= 0.5f;
            t.boomerangBoosted = v.radius() >= 1.5f;
            t.boomerangUntil = n + Math.max(8, v.life() + 2);
            boolean busyOther = t.cue != Cue.REST && t.cue != Cue.BOOMERANG_HOLD && !t.cue.equals(Cue.IDLE_WIND)
                    && n < t.start + t.length;
            if (!busyOther) {
                t.begin(Cue.BOOMERANG_HOLD, n, Math.max(8, v.life() + 2));
            }
            return;
        }

        if (sig == BOOMERANG_CATCH) {
            t.clearBoomerang();
            t.begin(Cue.BOOMERANG_CATCH, n, defaultDuration(Cue.BOOMERANG_CATCH));
            return;
        }

        if (sig == BOOMERANG_DISSIPATE) {
            t.clearBoomerang();
            t.begin(Cue.BOOMERANG_DISSIPATE, n, defaultDuration(Cue.BOOMERANG_DISSIPATE));
            return;
        }

        Cue next = switch (sig) {
            case WINDUP -> Cue.WINDUP;
            case DASH_START, DASH_HOLD -> {
                if (ab == 6) yield Cue.ULT_DASH;
                int stage = Math.clamp(Math.round(v.radius()), 1, 3);
                t.dashStage = stage;
                yield stage == 3 ? Cue.DASH3 : (stage == 2 ? Cue.DASH2 : Cue.DASH);
            }
            case DASH_STOP -> {
                if (ab == 6) {
                    yield v.radius() >= 0.5f ? Cue.ULT_FINISH : Cue.ULT_STOP;
                }
                t.dashStage = Math.clamp(Math.round(v.radius()), 1, 3);
                yield Cue.DASH_FINISH;
            }
            case CAST -> switch (ab) {
                case 3 -> Cue.THROW;
                case 4 -> Cue.WALL;
                case 5 -> {
                    t.boomerangActive = true;
                    t.boomerangReturning = false;
                    t.boomerangBoosted = false;
                    t.boomerangUntil = n + 14;
                    yield Cue.BOOMERANG;
                }
                case 7 -> v.radius() >= 0.5f ? Cue.DOMAIN_COLLAPSE : Cue.DOMAIN;
                default -> Cue.DASH;
            };
            default -> null;
        };
        if (next == null) return;
        int dur = Math.max(defaultDuration(next), v.life());
        if (sig == DASH_HOLD || sig == WINDUP || sig == DASH_START) {
            dur = Math.max(8, v.life());
        } else {
            dur = defaultDuration(next);
        }
        if (t.cue == next && (sig == DASH_HOLD || sig == WINDUP) && n < t.start + t.length) {
            t.length = n - t.start + dur;
        } else {
            t.begin(next, n, dur);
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
        float walkSpeed = Math.clamp(p.walkAnimation.speed(1.0f), 0f, 1f);
        float rate = Math.max((float) Math.min(1.0, vel.horizontalDistance() * 4.2), walkSpeed);
        if (p.isSprinting() && rate > 0.20f) rate = 1.0f;
        stop = Math.max(stop * 0.68f, Math.max(0f, (speed - rate) * 1.15f));
        speed = rate;
        float targetRun = rate > 0.12f ? Math.clamp((rate - 0.12f) / 0.68f, 0f, 1f) : 0f;
        runBlend += (targetRun - runBlend) * (targetRun > runBlend ? 0.38f : 0.24f);
        lateral = (float) Math.clamp((vel.x * Math.cos(yaw) + vel.z * Math.sin(yaw)) * 4.2, -1.0, 1.0);
        land = !first && !grounded && p.onGround() ? 1.0f : land * 0.64f;
        grounded = p.onGround();
        float deltaYaw = Mth.wrapDegrees(p.getYRot() - p.yRotO) / 22.0f;
        turn = 0.52f * turn + 0.48f * Math.clamp(deltaYaw, -1.0f, 1.0f);

        ribbonLag = ribbonLag * 0.80f + (turn * 0.85f + lateral * 0.55f) * 0.20f;
        capeLag = capeLag * 0.65f + (turn * 0.50f + lateral * 0.35f) * 0.35f;

        if (boomerangActive && n > boomerangUntil) {
            clearBoomerang();
            if (cue == Cue.BOOMERANG_HOLD) begin(Cue.REST, n, 1);
        }

        if (local && (ClientDataHolder.buffTicks("g1_stun") > 0 || ClientDataHolder.syncedCounter("hero_respawn") > 0)) {
            clearBoomerang();
            begin(Cue.REST, n, 1);
            return;
        }
        // Fallback swing detection for remote players who swung at air without a server BASIC_SWING hit-prepare packet.
        if (p.isSwinging() && !swinging && n - prevSwing > 2 && n - syncedSwingTick > 2
                && (cue.ordinal() < Cue.CUT1.ordinal() || cue == Cue.BOOMERANG_HOLD || n >= start + length)) {
            onLocalAttack(p, 0);
        }
        swinging = p.isSwinging();

        if (first && cue == Cue.REST) {
            begin(Cue.SPAWN, n, 24);
            if (local && mc.level != null) {
                mc.level.playLocalSound(p.getX(), p.getEyeY(), p.getZ(),
                        ModSounds.sulan("porcelain_snap"), SoundSource.PLAYERS, 0.36f, 1.02f, false);
            }
        }
        if (n >= start + length && cue != Cue.REST) {
            if (boomerangActive) {
                begin(Cue.BOOMERANG_HOLD, n, Math.max(4, boomerangUntil - n));
            } else {
                cue = Cue.REST;
            }
        }
        if (cue.ordinal() >= Cue.CUT1.ordinal()) return;

        if (speed > 0.08f || Math.abs(turn) > 0.22f || p.isUsingItem() || p.hurtTime > 0
                || boomerangActive || (local && ClientDataHolder.isChanneling())) {
            if (cue != Cue.REST) begin(Cue.REST, n, 1);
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
        var mc = Minecraft.getInstance();
        boolean local = mc.player != null && p == mc.player;
        boolean boosted = t.boomerangBoosted
                || (local && ClientDataHolder.buffTicks(ReturningWindBladeSkill.BOOST_BUFF_KEY) > 0);
        boolean detached = t.boomerangActive && (t.cue != Cue.BOOMERANG || age >= 1.8f);
        boolean domainActive = local && ClientDataHolder.buffTicks("g1_sulan_ub") > 0;
        float paCharge = local
                ? Math.clamp(ClientDataHolder.syncedCounter(WindWalkingBladeSkill.PROGRESS_BUFF) / (float) WindWalkingBladeSkill.MAX_PROGRESS, 0f, 1f)
                : 0f;
        boolean passiveReady = local && (ClientDataHolder.syncedCounter(WindWalkingBladeSkill.READY_BUFF) > 0
                || ClientDataHolder.buffTicks(WindComboBladeSkill.READY_BUFF) > 0
                || ClientDataHolder.buffTicks(WindComboBladeSkill.LEGACY_BUFF) > 0);
        return new Frame(t.cue, age, u, w, t.speed, t.runBlend, t.lateral, t.stop, t.land, t.turn,
                t.ribbonLag, t.capeLag, p.tickCount + partial,
                detached, boosted, domainActive, paCharge, passiveReady, t.dashStage);
    }
}
