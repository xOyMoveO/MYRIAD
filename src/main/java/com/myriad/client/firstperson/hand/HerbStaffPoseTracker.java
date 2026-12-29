package com.myriad.client.firstperson.hand;

import com.myriad.character.ability.StaffHandCues;
import com.myriad.client.ClientDataHolder;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;

/**
 * Shared client pose & state tracker for Qingluo (丹心·青萝 / {@code ModItems.QINGLUO_STAFF}),
 * driving both armless first-person kinematics ({@link HerbStaffView}) and third-person
 * skeletal stance + botanical garb linkage ({@link HerbStaffHeldView}, {@code HeroGarbRenderer}).
 * Strictly read-only presentation state — never modifies gameplay timing, cooldowns, or targets.
 */
public final class HerbStaffPoseTracker {
    public static final double INSPECT_TICKS = 72.0;
    /** Maximum hit-stop duration <= 150 ms (3 ticks); 1.25 ticks = 62.5 ms for crisp, gentle resonance. */
    public static final double HITSTOP_TICKS = 1.25;
    public static final double HITSTOP_MAX_TICKS = 3.0;
    public static final double MICRO_ACTIVE_FLOOR = 0.19;

    public enum Action {
        BASIC_1(9.0, false, 0.10, 0.44),
        BASIC_2(9.0, false, 0.10, 0.44),
        BASIC_3(11.0, false, 0.12, 0.48),
        Q_BUD(10.0, false, 0.08, 0.46),
        Q_ALLY(11.0, false, 0.12, 0.50),
        Q_SELF(11.0, false, 0.12, 0.50),
        W_SEED(12.0, false, 0.10, 0.48),
        EA_AIM(8.0, true, -1.0, -1.0),
        EA_CAST(13.0, false, 0.14, 0.54),
        EB_ALLY(12.0, false, 0.10, 0.48),
        EB_SELF(12.0, false, 0.10, 0.48),
        EB_TETHER(9.0, true, -1.0, -1.0),
        RA_AIM(8.0, true, -1.0, -1.0),
        RA_CAST(16.0, false, 0.14, 0.56),
        RA_RECAST(13.0, false, 0.10, 0.52),
        RB_CAST(16.0, false, 0.16, 0.58);

        public final double defaultTicks;
        public final boolean hold;
        public final double contactOpen;
        public final double contactClose;

        Action(double defaultTicks, boolean hold, double contactOpen, double contactClose) {
            this.defaultTicks = defaultTicks;
            this.hold = hold;
            this.contactOpen = contactOpen;
            this.contactClose = contactClose;
        }

        public boolean allowsContact() {
            return contactOpen >= 0.0 && contactClose > contactOpen;
        }

        public boolean isLowPriorityTether() {
            return this == EB_TETHER;
        }

        public boolean isUltimate() {
            return this == RA_CAST || this == RA_RECAST || this == RB_CAST || this == RA_AIM;
        }
    }

    /** Immutable per-frame pose snapshot shared across FP renderer, TP skeleton, and garb. */
    public record Snapshot(
            Action action,
            double progress,
            Action prevAction,
            double prevProgress,
            double blend,
            double inspectProgress,
            double sprintBlend,
            double microWeight,
            double hitStopPulse,
            double releaseAge,
            double time
    ) {
        public static final Snapshot IDLE = new Snapshot(
                null, 0.0, null, 0.0, 1.0, 0.0, 0.0, 1.0, 0.0, Double.POSITIVE_INFINITY, 0.0);

        public boolean active() {
            return action != null || inspectProgress > 0.0;
        }
    }

    /** Read-only garb modulation signals consumed by {@code HeroGarbRenderer.renderQingluo}. */
    public record GarbDirective(
            float bloomLift,
            float orbitExpand,
            float orbitSpeedBoost,
            float ribbonFlutter,
            float goldenAura,
            float canopyAura,
            float activeGlow
    ) {
        public static final GarbDirective NEUTRAL = new GarbDirective(0f, 0f, 0f, 0f, 0f, 0f, 0f);
    }

    public static final class Track {
        private Action action;
        private double startTime;
        private double duration = 10.0;
        private double holdUntil = Double.NEGATIVE_INFINITY;
        private Action prevAction;
        private double prevProgress;
        private double blendStart = Double.NEGATIVE_INFINITY;
        private double blendSpan = 2.6;
        private double inspectStart = Double.NEGATIVE_INFINITY;
        private double hitStopStart = Double.NEGATIVE_INFINITY;
        private long lastReceiptStamp = Long.MIN_VALUE;
        private long fenceStamp = Long.MIN_VALUE;
        private long pendingReceiptStamp = Long.MIN_VALUE;
        private double sprintBlend;
        private double microWeight = 1.0;
        private double lastUpdate = Double.NaN;
        private int basicCombo = -1;
        private double lastBasicTime = Double.NEGATIVE_INFINITY;
        private long lastCueGameTime = Long.MIN_VALUE;
        private Action lastPayloadAction;
        private double lastPayloadTime = Double.NEGATIVE_INFINITY;

        public void reset() {
            action = null;
            prevAction = null;
            prevProgress = 0.0;
            blendStart = Double.NEGATIVE_INFINITY;
            holdUntil = Double.NEGATIVE_INFINITY;
            inspectStart = Double.NEGATIVE_INFINITY;
            hitStopStart = Double.NEGATIVE_INFINITY;
            pendingReceiptStamp = Long.MIN_VALUE;
            sprintBlend = 0.0;
            microWeight = 1.0;
            lastUpdate = Double.NaN;
            basicCombo = -1;
            lastBasicTime = Double.NEGATIVE_INFINITY;
            lastPayloadAction = null;
            lastPayloadTime = Double.NEGATIVE_INFINITY;
        }

        public void interrupt(double now) {
            if (!Double.isFinite(now)) return;
            Snapshot snap = sample(now, false);
            if (snap.action() != null) {
                prevAction = snap.action();
                prevProgress = snap.progress();
                blendStart = now;
                blendSpan = 2.8;
            }
            action = null;
            holdUntil = Double.NEGATIVE_INFINITY;
            inspectStart = Double.NEGATIVE_INFINITY;
            hitStopStart = Double.NEGATIVE_INFINITY;
            if (lastReceiptStamp > fenceStamp) {
                fenceStamp = lastReceiptStamp;
            }
            pendingReceiptStamp = Long.MIN_VALUE;
        }

        public boolean startInspect(double now) {
            if (!Double.isFinite(now)) return false;
            Snapshot cur = sample(now, false);
            if (cur.action() != null || cur.inspectProgress() > 0.0) return false;
            inspectStart = now;
            return true;
        }

        public void cancelInspect(double now) {
            if (!Double.isFinite(now) || !Double.isFinite(inspectStart)) return;
            inspectStart = Double.NEGATIVE_INFINITY;
        }

        public void triggerAction(Action next, double now, double customTicks, boolean fromPayload) {
            if (next == null || !Double.isFinite(now)) return;
            Snapshot cur = sample(now, false);
            // Low-priority Life Thread sustained tether must never preempt an active cast, basic, or point preview.
            if (next.isLowPriorityTether() && cur.action() != null && cur.action() != Action.EB_TETHER) {
                return;
            }
            // Deduplicate dual delivery (WeaponPosePayload + legacy StaffHandCues) within 1.5 ticks.
            if (!fromPayload && lastPayloadAction == next && Math.abs(now - lastPayloadTime) <= 1.6) {
                return;
            }
            if (fromPayload) {
                lastPayloadAction = next;
                lastPayloadTime = now;
            }
            inspectStart = Double.NEGATIVE_INFINITY;
            double dur = customTicks > 0.5 ? customTicks : next.defaultTicks;
            if (next.hold) {
                if (action == next && now < holdUntil) {
                    holdUntil = now + dur;
                    return;
                }
                capturePrevious(cur, now, 2.2);
                action = next;
                startTime = now;
                duration = dur;
                holdUntil = now + dur;
                hitStopStart = Double.NEGATIVE_INFINITY;
                pendingReceiptStamp = Long.MIN_VALUE;
                return;
            }
            // Advance receipt fence so stale receipts from the previous swing cannot bleed into this action.
            if (lastReceiptStamp > fenceStamp) {
                fenceStamp = lastReceiptStamp;
            }
            pendingReceiptStamp = Long.MIN_VALUE;
            hitStopStart = Double.NEGATIVE_INFINITY;
            capturePrevious(cur, now, next == Action.BASIC_1 || next == Action.BASIC_2 || next == Action.BASIC_3 ? 1.8 : 2.6);
            action = next;
            startTime = now;
            duration = dur;
            holdUntil = Double.NEGATIVE_INFINITY;
        }

        public void relax(double now) {
            if (!Double.isFinite(now)) return;
            if (action != null && action.hold) {
                Snapshot cur = sample(now, false);
                capturePrevious(cur, now, 3.0);
                action = null;
                holdUntil = Double.NEGATIVE_INFINITY;
            }
        }

        public void onContactReceipt(long serverTick, double now) {
            if (!Double.isFinite(now) || serverTick <= fenceStamp) return;
            lastReceiptStamp = Math.max(lastReceiptStamp, serverTick);
            if (action == null || !action.allowsContact()) return;
            double rawProg = (now - startTime) / Math.max(1.0, duration);
            if (rawProg < action.contactOpen) {
                // Early receipt: stage until contact window opens.
                pendingReceiptStamp = serverTick;
            } else if (rawProg <= action.contactClose) {
                fireHitStop(now, serverTick);
            } else {
                // Late receipt after window closed: raise fence and drop.
                fenceStamp = Math.max(fenceStamp, serverTick);
                pendingReceiptStamp = Long.MIN_VALUE;
            }
        }

        private void fireHitStop(double now, long stamp) {
            if (Double.isFinite(hitStopStart) && now - hitStopStart < HITSTOP_TICKS * 2.0) return;
            hitStopStart = now;
            fenceStamp = Math.max(fenceStamp, stamp);
            pendingReceiptStamp = Long.MIN_VALUE;
        }

        private void capturePrevious(Snapshot cur, double now, double span) {
            if (cur.action() != null) {
                prevAction = cur.action();
                prevProgress = cur.progress();
                blendStart = now;
                blendSpan = span;
            } else if (sprintBlend > 0.01) {
                // Capture entry blend window from sprint pose so sprinting into attacks never snaps.
                prevAction = null;
                prevProgress = 0.0;
                blendStart = now;
                blendSpan = Math.max(span, 2.4);
            } else {
                prevAction = null;
                prevProgress = 0.0;
                blendStart = Double.NEGATIVE_INFINITY;
            }
        }

        public void receivePayload(WeaponPosePayload packet, double now) {
            if (packet == null) return;
            if (packet.move() == Move.MARK_TICK) {
                onContactReceipt(packet.started(), now);
                return;
            }
            if (packet.move() == Move.RELAX) {
                relax(now);
                return;
            }
            Action mapped = mapMove(packet.move());
            if (mapped == null) return;
            double dur = packet.duration() > 0 ? packet.duration() : mapped.defaultTicks;
            triggerAction(mapped, now, dur, true);
        }

        public void receiveCue(AbilityVfxPayload cue, double now, double cooldownMax) {
            if (cue == null || cue.theme() != StaffHandCues.HERB) return;
            if (cue.started() < lastCueGameTime) return;
            lastCueGameTime = cue.started();
            int signal = (int) cue.angle();
            int ability = cue.variant();
            if (signal == StaffHandCues.STOP) {
                if (action != null && action.hold) {
                    relax(now);
                }
                return;
            }
            if (signal == StaffHandCues.BASIC) {
                double resetWindow = Math.max(22.0, cooldownMax * 1.6);
                basicCombo = (now - lastBasicTime > resetWindow) ? 0 : (basicCombo + 1) % 3;
                lastBasicTime = now;
                Action act = switch (basicCombo) {
                    case 0 -> Action.BASIC_1;
                    case 1 -> Action.BASIC_2;
                    default -> Action.BASIC_3;
                };
                triggerAction(act, now, act.defaultTicks, false);
                return;
            }
            Action act = switch (ability) {
                case 2 -> signal == StaffHandCues.SELF ? Action.Q_SELF : Action.Q_ALLY;
                case 3 -> Action.W_SEED;
                case 4 -> signal == StaffHandCues.AIM ? Action.EA_AIM : Action.EA_CAST;
                case 5 -> signal == StaffHandCues.AIM ? Action.EB_TETHER
                        : (signal == StaffHandCues.SELF ? Action.EB_SELF : Action.EB_ALLY);
                case 6 -> signal == StaffHandCues.AIM ? Action.RA_AIM : Action.RA_CAST;
                case 7 -> Action.RB_CAST;
                default -> null;
            };
            if (act != null) {
                double life = act.hold ? Math.max(6.0, cue.life()) : act.defaultTicks;
                triggerAction(act, now, life, false);
            }
        }

        public Snapshot sample(double now, boolean sprinting) {
            if (!Double.isFinite(now)) return Snapshot.IDLE;
            // Monotonic step for smooth sprint & micro-motion weight; idempotent on same-frame queries (dt == 0).
            if (!Double.isFinite(lastUpdate) || now < lastUpdate - 4.0) {
                lastUpdate = now;
            }
            double dt = Math.clamp(now - lastUpdate, 0.0, 2.5);
            if (dt > 1e-6) {
                lastUpdate = now;
                boolean currentlyActive = isActiveAt(now);
                double sprintTarget = (sprinting && !currentlyActive) ? 1.0 : 0.0;
                double sRate = sprintTarget > sprintBlend ? 0.42 : (currentlyActive ? 0.85 : 0.34);
                double sAlpha = 1.0 - Math.exp(-dt * sRate);
                sprintBlend += (sprintTarget - sprintBlend) * sAlpha;
                if (sprintBlend < 1e-4 && sprintTarget == 0.0) sprintBlend = 0.0;
                if (sprintBlend > 0.9999 && sprintTarget == 1.0) sprintBlend = 1.0;

                double microTarget = currentlyActive ? MICRO_ACTIVE_FLOOR : 1.0;
                double mAlpha = 1.0 - Math.exp(-dt * (currentlyActive ? 0.55 : 0.28));
                microWeight += (microTarget - microWeight) * mAlpha;
            }

            // Expire finished actions cleanly without mutating during same-frame reads unless truly past end.
            Action activeAct = action;
            double prog = 0.0;
            double hitPulse = 0.0;
            double releaseAge = Double.POSITIVE_INFINITY;

            if (activeAct != null) {
                if (activeAct.hold) {
                    if (now >= holdUntil) {
                        activeAct = null;
                    } else {
                        double age = Math.max(0.0, now - startTime);
                        double fadeIn = Math.clamp(age / 3.0, 0.0, 1.0);
                        double fadeOut = Math.clamp((holdUntil - now) / 2.0, 0.0, 1.0);
                        prog = fadeIn * fadeOut;
                    }
                } else {
                    double rawAge = Math.max(0.0, now - startTime);
                    double rawProg = rawAge / Math.max(1.0, duration);
                    // Fire staged early receipt once contact window opens.
                    if (pendingReceiptStamp > fenceStamp && activeAct.allowsContact()
                            && rawProg >= activeAct.contactOpen && rawProg <= activeAct.contactClose) {
                        fireHitStop(now, pendingReceiptStamp);
                    }
                    double warpedAge = rawAge;
                    if (Double.isFinite(hitStopStart) && now >= hitStopStart) {
                        double hsElapsed = now - hitStopStart;
                        if (hsElapsed < HITSTOP_TICKS) {
                            // Freeze visual action progress gently at hit-stop entry (12% creep for liveliness).
                            warpedAge = Math.max(0.0, (hitStopStart - startTime) + hsElapsed * 0.12);
                            hitPulse = Math.sin(Math.PI * (hsElapsed / HITSTOP_TICKS));
                        } else {
                            warpedAge = Math.max(0.0, rawAge - HITSTOP_TICKS * 0.88);
                        }
                    }
                    prog = warpedAge / Math.max(1.0, duration);
                    releaseAge = rawAge;
                    if (prog >= 1.0) {
                        activeAct = null;
                        prog = 0.0;
                        releaseAge = Double.POSITIVE_INFINITY;
                    }
                }
            }

            double inspProg = 0.0;
            if (activeAct == null && Double.isFinite(inspectStart)) {
                double u = (now - inspectStart) / INSPECT_TICKS;
                if (u >= 0.0 && u < 1.0) {
                    inspProg = u;
                }
            }

            double blend = 1.0;
            Action pAct = prevAction;
            double pProg = prevProgress;
            if (Double.isFinite(blendStart)) {
                double u = (now - blendStart) / Math.max(0.5, blendSpan);
                if (u >= 1.0) {
                    pAct = null;
                    blend = 1.0;
                } else {
                    double t = Math.clamp(u, 0.0, 1.0);
                    blend = t * t * (3.0 - 2.0 * t);
                }
            } else {
                pAct = null;
            }

            return new Snapshot(activeAct, prog, pAct, pProg, blend, inspProg, sprintBlend, microWeight, hitPulse, releaseAge, now);
        }

        private boolean isActiveAt(double now) {
            if (action != null) {
                if (action.hold) return now < holdUntil;
                double maxSpan = duration + (Double.isFinite(hitStopStart) ? HITSTOP_TICKS : 0.0);
                return now >= startTime && now < startTime + maxSpan;
            }
            return Double.isFinite(inspectStart) && now >= inspectStart && now < inspectStart + INSPECT_TICKS;
        }
    }

    private static final Map<Integer, Track> TRACKS = new HashMap<>();

    private HerbStaffPoseTracker() {}

    public static Action mapMove(Move move) {
        if (move == null) return null;
        return switch (move) {
            case FIRST -> Action.BASIC_1;
            case SECOND -> Action.BASIC_2;
            case THIRD -> Action.BASIC_3;
            case NEEDLE -> Action.Q_BUD;
            case CLEAVE -> Action.Q_ALLY;
            case BOUNDARY -> Action.Q_SELF;
            case PURSUE -> Action.W_SEED;
            case LINE_READY -> Action.EA_AIM;
            case IAI_RISE -> Action.EA_CAST;
            case IAI_GUARD -> Action.EB_ALLY;
            case IAI_SWEEP -> Action.EB_SELF;
            case FOLLOW_READY -> Action.EB_TETHER;
            case MOON_READY -> Action.RA_AIM;
            case FINAL -> Action.RA_CAST;
            case RECAST_LIFT -> Action.RA_RECAST;
            case DOME -> Action.RB_CAST;
            default -> null;
        };
    }

    public static void reset() {
        TRACKS.clear();
    }

    public static void clearOwner(int entityId) {
        TRACKS.remove(entityId);
    }

    public static void prune(Minecraft mc) {
        if (mc == null || mc.level == null || !ClientDataHolder.modEnabled()) {
            TRACKS.clear();
            return;
        }
        TRACKS.entrySet().removeIf(entry -> {
            var e = mc.level.getEntity(entry.getKey());
            return !(e instanceof LivingEntity le) || !le.isAlive() || le.isSpectator()
                    || !le.getMainHandItem().is(ModItems.QINGLUO_STAFF.get());
        });
    }

    public static void tick(Minecraft mc) {
        prune(mc);
        if (mc == null || mc.player == null || mc.level == null || !ClientDataHolder.modEnabled()) return;
        if (!"qingluo".equals(ClientDataHolder.characterId())
                || !mc.player.getMainHandItem().is(ModItems.QINGLUO_STAFF.get())) {
            TRACKS.remove(mc.player.getId());
            return;
        }
        Track track = TRACKS.get(mc.player.getId());
        if (track == null) return;
        double now = mc.player.tickCount;
        if (mc.player.isSprinting()) {
            track.cancelInspect(now);
        }
        if ((mc.gameMode != null && mc.gameMode.isDestroying())
                || ClientDataHolder.buffTicks("g1_stun") > 0
                || !mc.player.isAlive() || mc.player.isSpectator()) {
            track.interrupt(now);
        }
    }

    public static boolean startInspect(LivingEntity actor) {
        if (actor == null) return false;
        var mc = Minecraft.getInstance();
        double now = actor.tickCount + (mc != null ? mc.getDeltaTracker().getGameTimeDeltaPartialTick(false) : 0.0);
        return TRACKS.computeIfAbsent(actor.getId(), id -> new Track()).startInspect(now);
    }

    public static void interrupt(LivingEntity actor) {
        if (actor == null) return;
        Track t = TRACKS.get(actor.getId());
        if (t != null) t.interrupt(actor.tickCount);
    }

    public static void receive(WeaponPosePayload packet, LivingEntity actor) {
        if (packet == null || actor == null) return;
        double now = actor.tickCount;
        TRACKS.computeIfAbsent(actor.getId(), id -> new Track()).receivePayload(packet, now);
    }

    public static void receiveCue(AbilityVfxPayload cue, LivingEntity actor) {
        if (cue == null || actor == null) return;
        double now = actor.tickCount;
        TRACKS.computeIfAbsent(actor.getId(), id -> new Track())
                .receiveCue(cue, now, ClientDataHolder.magicBulletCooldownMax());
    }

    public static Snapshot sampleActor(LivingEntity actor, float partialTick) {
        if (actor == null || !actor.getMainHandItem().is(ModItems.QINGLUO_STAFF.get())) {
            return Snapshot.IDLE;
        }
        double now = actor.tickCount + Math.clamp(partialTick, 0.0f, 1.0f);
        Track t = TRACKS.computeIfAbsent(actor.getId(), id -> new Track());
        return t.sample(now, actor.isSprinting());
    }

    public static GarbDirective garbFor(LivingEntity actor, float partialTick) {
        return computeGarb(sampleActor(actor, partialTick));
    }

    /** Pure-math mapping from pose snapshot to Qingluo's floating buds, ribbons, and botanical halo. */
    public static GarbDirective computeGarb(Snapshot snap) {
        if (snap == null) return GarbDirective.NEUTRAL;
        if (snap.inspectProgress() > 0.0) {
            double u = snap.inspectProgress();
            float env = (float) Math.sin(Math.PI * Math.clamp(u, 0.0, 1.0));
            float twirl = (u >= 0.44 && u <= 0.78) ? (float) Math.sin(Math.PI * (u - 0.44) / 0.34) : 0f;
            return new GarbDirective(
                    0.42f * env,
                    0.28f * env + 0.25f * twirl,
                    0.30f * env + 0.45f * twirl,
                    0.35f * env + 0.45f * twirl,
                    0.35f * env,
                    0.18f * env,
                    0.60f * env
            );
        }
        Action act = snap.action();
        if (act == null) {
            float sp = (float) snap.sprintBlend();
            if (sp <= 0.01f) return GarbDirective.NEUTRAL;
            return new GarbDirective(-0.15f * sp, 0.14f * sp, 0.28f * sp, 0.55f * sp, 0f, 0f, 0.08f * sp);
        }
        double u = Math.clamp(snap.progress(), 0.0, 1.0);
        float pulse = act.hold ? (float) u : (float) Math.sin(Math.PI * Math.pow(u, 0.78));
        return switch (act) {
            case BASIC_1, BASIC_2, BASIC_3 -> new GarbDirective(
                    0.16f * pulse, 0.16f * pulse, 0.18f * pulse, 0.24f * pulse, 0.10f * pulse, 0f, 0.28f * pulse);
            case Q_BUD -> new GarbDirective(
                    0.44f * pulse, 0.42f * pulse, 0.48f * pulse, 0.40f * pulse, 0.62f * pulse, 0f, 0.66f * pulse);
            case Q_ALLY -> new GarbDirective(
                    0.34f * pulse, 0.32f * pulse, 0.32f * pulse, 0.42f * pulse, 0.26f * pulse, 0.20f * pulse, 0.52f * pulse);
            case Q_SELF -> new GarbDirective(
                    0.26f * pulse, -0.22f * pulse, 0.36f * pulse, 0.30f * pulse, 0.22f * pulse, 0.42f * pulse, 0.54f * pulse);
            case W_SEED -> new GarbDirective(
                    0.28f * pulse, 0.44f * pulse, 0.42f * pulse, 0.56f * pulse, 0.24f * pulse, 0f, 0.52f * pulse);
            case EA_AIM -> new GarbDirective(
                    0.24f * pulse, 0.24f * pulse, 0.24f * pulse, 0.22f * pulse, 0.22f * pulse, 0.30f * pulse, 0.42f * pulse);
            case EA_CAST -> new GarbDirective(
                    0.52f * pulse, 0.56f * pulse, 0.48f * pulse, 0.54f * pulse, 0.44f * pulse, 0.64f * pulse, 0.78f * pulse);
            case EB_ALLY, EB_SELF -> new GarbDirective(
                    0.38f * pulse, 0.36f * pulse, 0.42f * pulse, 0.62f * pulse, 0.32f * pulse, 0.44f * pulse, 0.66f * pulse);
            case EB_TETHER -> new GarbDirective(
                    0.28f * pulse, 0.22f * pulse, 0.28f * pulse, 0.48f * pulse, 0.20f * pulse, 0.36f * pulse, 0.48f * pulse);
            case RA_AIM -> new GarbDirective(
                    0.54f * pulse, 0.42f * pulse, 0.44f * pulse, 0.42f * pulse, 0.52f * pulse, 0.32f * pulse, 0.64f * pulse);
            case RA_CAST -> new GarbDirective(
                    0.82f * pulse, 0.76f * pulse, 0.78f * pulse, 0.80f * pulse, 0.92f * pulse, 0.46f * pulse, 0.96f * pulse);
            case RA_RECAST -> new GarbDirective(
                    0.96f * pulse, 0.92f * pulse, 0.94f * pulse, 0.88f * pulse, 1.00f * pulse, 0.34f * pulse, 1.00f * pulse);
            case RB_CAST -> new GarbDirective(
                    0.94f * pulse, 0.72f * pulse, 0.72f * pulse, 0.86f * pulse, 0.62f * pulse, 1.00f * pulse, 1.00f * pulse);
        };
    }
}
