package com.myriad.character.skills.luoxia;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.combat.DamageCalc;
import com.myriad.game.arena.JiarenManager;
import com.myriad.network.payload.LuoxiaBowPosePayload;
import com.myriad.network.payload.LuoxiaBowPosePayload.Phase;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.IntConsumer;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

/** Server-owned press/release state; no client-supplied charge, damage, or target. */
public final class LuoxiaBow {
    public static final int PRESS = -120, RELEASE = -121, CANCEL = -122;
    public static final float NORMAL_DAMAGE_MULTIPLIER = .30f;
    public static final int NORMAL_WORK = 11;
    public static final double NORMAL_RANGE = 18;
    public static final double NORMAL_ARROW_SPEED = 2.25;
    public static final double FULL_DRAW_ARROW_SPEED = 3.25;
    public static final double BASIC_MAGNETISM_DEGREES = 3.0;
    public static final int SWEET_SPOT_ACTION_TICKS = 7;
    public static final int SWEET_SPOT_MIN_REAL_TICKS = 6;
    public static final int INSTANT_SWEET_TICKS = 50;
    public static final float SWEET_SPOT_DAMAGE_MULTIPLIER = 1.18f;
    public static final double SWEET_SPOT_VELOCITY_MULTIPLIER = 1.20;
    public static final int SWEET_SPOT_W_REFUND_TICKS = 40;

    private static final Identifier FULL_WALK = Identifier.fromNamespaceAndPath("myriad", "luoxia_full_draw");
    private static final Identifier TEMP_AS_MODIFIER = Identifier.fromNamespaceAndPath("myriad", "luoxia_temp_chase_as");
    private static final Map<ServerPlayer, State> STATES = new WeakHashMap<>();

    public record ShotContext(boolean sweetSpot, boolean steadyFull) {
        static final ShotContext NONE = new ShotContext(false, false);
    }

    private static final ThreadLocal<ShotContext> ACTIVE_SHOT = ThreadLocal.withInitial(() -> ShotContext.NONE);

    private static final class State {
        ActionTime.Progress draw;
        net.minecraft.server.level.ServerLevel level;
        int gesture;
        long lastSent = Long.MIN_VALUE;
        int sequence;
        boolean full;
        double minimum = NORMAL_WORK, maximum = NORMAL_WORK;
        long sweetSpotOpenTick = -1;
        long sweetSpotLastTick = Long.MIN_VALUE;
        double sweetSpotActionElapsed;
        boolean sweetSpotClosed;
        int lastSentFlags = -1;
        long instantSweetUntil;
        long tempAsUntil;
    }

    private LuoxiaBow() {}

    public static boolean resolvingArrow() { return ACTIVE_SHOT.get()!=ShotContext.NONE; }

    public static ShotContext currentShot() {
        return ACTIVE_SHOT.get();
    }

    public static float previewBasicDamage(ServerPlayer p, LivingEntity target, float attack) {
        var state = STATES.get(p);
        if (state == null || state.draw == null || state.level != p.level()) return attack * NORMAL_DAMAGE_MULTIPLIER;
        int rank = LuoxiaRework.rank(p, 1);
        boolean full = rank > 0 && state.draw.completed() + 1E-9 >= SteadyDusk.FULL_TICKS;
        boolean sweet = inSweetSpot(p);
        float raw = attack * (full ? SteadyDusk.multiplier(rank) : NORMAL_DAMAGE_MULTIPLIER) * (sweet ? SWEET_SPOT_DAMAGE_MULTIPLIER : 1f);
        return full && sweet ? raw + SteadyDusk.executeBonus(target, SteadyDusk.SWEET_SPOT_MISSING_HP_PCT,
                SteadyDusk.MONSTER_EXECUTE_CAP) : raw;
    }

    public static boolean drawing(ServerPlayer p) {
        var state = STATES.get(p);
        return state != null && state.draw != null;
    }

    public static boolean inSweetSpot(ServerPlayer p) {
        State state = STATES.get(p);
        if (state == null || state.draw == null || state.level != p.level()) return false;
        return isSweetSpotActive(state, DuelClock.now(p));
    }

    public static boolean hasInstantSweetSpot(ServerPlayer p) {
        State state = STATES.get(p);
        return state != null && state.instantSweetUntil > DuelClock.now(p);
    }

    static void grantInstantSweetSpot(ServerPlayer p, int ticks) {
        if (p == null || ticks <= 0 || !AbilityRuntime.valid(p)
                || !LuoxiaRework.ID.equals(PlayerDataProvider.get(p).getCharacterId())) return;
        State state = STATES.computeIfAbsent(p, ignored -> new State());
        long now = DuelClock.now(p);
        boolean wasActive = state.instantSweetUntil > now;
        long until = now + ticks;
        if (until > state.instantSweetUntil) state.instantSweetUntil = until;
        int remaining = (int) Math.max(0, state.instantSweetUntil - now);
        PlayerDataProvider.get(p).setBuff("g1_luoxia_instant_sweet", remaining);
        PlayerDataProvider.syncToClient(p);
        if (!wasActive) {
            LuoxiaVfx.sound(p, SoundEvents.AMETHYST_BLOCK_CHIME, .36f, 1.38f);
        }
    }

    static void grantTempAttackSpeed(ServerPlayer p, double bonus, int ticks) {
        if (p == null || ticks <= 0 || bonus <= 0) return;
        State state = STATES.computeIfAbsent(p, ignored -> new State());
        long now = DuelClock.now(p);
        state.tempAsUntil = Math.max(state.tempAsUntil, now + ticks);
        var attr = p.getAttribute(ModAttributes.ATTACK_SPEED);
        if (attr != null) {
            attr.addOrUpdateTransientModifier(new AttributeModifier(
                    TEMP_AS_MODIFIER, bonus, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
        PlayerData data = PlayerDataProvider.get(p);
        data.setBuff("g1_luoxia_chase_stacks", Math.max(1, data.getBuff("g1_luoxia_chase_stacks")));
        data.setBuff("g1_luoxia_chase_ticks", ticks);
        PlayerDataProvider.syncToClient(p);
    }

    static boolean reduceCooldown(ServerPlayer p, String skillId, int ticks) {
        if (p == null || ticks <= 0) return false;
        PlayerData data = PlayerDataProvider.get(p);
        int cd = data.getCooldown(skillId);
        if (cd <= 0) return false;
        data.setCooldown(skillId, Math.max(0, cd - ticks));
        PlayerDataProvider.syncToClient(p);
        return true;
    }

    static void resetCooldown(ServerPlayer p, String skillId) {
        if (p == null) return;
        PlayerData data = PlayerDataProvider.get(p);
        if (data.getCooldown(skillId) > 0) {
            data.setCooldown(skillId, 0);
            PlayerDataProvider.syncToClient(p);
        }
    }

    public static double drawRate(double currentAttackSpeed, double actionRate) {
        return Math.clamp(currentAttackSpeed / FirstGroupGrowth.BASE_ATTACK_SPEED, .25, 4) * actionRate;
    }

    private static int passive(State state) {
        return state.maximum > state.minimum ? 1 : -1;
    }

    private static boolean isSweetSpotActive(State state, long now) {
        if (state.sweetSpotOpenTick < 0 || state.sweetSpotClosed) return false;
        long realElapsed = now - state.sweetSpotOpenTick;
        return realElapsed < SWEET_SPOT_MIN_REAL_TICKS
                || state.sweetSpotActionElapsed + 1E-9 < SWEET_SPOT_ACTION_TICKS;
    }

    private static int poseFlags(State state, long now) {
        int flags = 0;
        if (state.draw != null && isSweetSpotActive(state, now)) flags |= LuoxiaBowPosePayload.FLAG_SWEET_SPOT;
        if (state.instantSweetUntil > now) flags |= LuoxiaBowPosePayload.FLAG_INSTANT;
        return flags;
    }

    private static void drawPose(ServerPlayer p, State state) {
        long now = DuelClock.now(p);
        double work = Math.min(state.draw.completed(), state.maximum);
        int flags = poseFlags(state, now);
        LuoxiaBowPose.send(p, state.gesture, passive(state), Phase.DRAW, work,
                state.minimum, state.maximum, p.getLookAngle(), flags);
        state.lastSent = now;
        state.lastSentFlags = flags;
    }

    private static Cast presentation(ServerPlayer p) {
        return AbilityRuntime.context(p, FirstGroupSkills.node(LuoxiaRework.ID, 2));
    }

    private static boolean allowed(ServerPlayer p) {
        var data = PlayerDataProvider.get(p);
        return AbilityRuntime.valid(p) && LuoxiaRework.holdsBow(p) && BasicAttackSystem.canAttackNow(p, data)
                && data.getBuff("g1_stun") == 0 && !AbilityRuntime.channeling(p) && !sequence(p);
    }

    // Used by server-side callers which already own the input sequence.
    public static void input(ServerPlayer p, int action) {
        var state = STATES.get(p);
        int token = state == null ? 1 : state.gesture + (action == PRESS ? 1 : 0);
        input(p, action, token);
    }

    public static void input(ServerPlayer p, int action, int token) {
        if (token <= 0 || (action != PRESS && action != RELEASE && action != CANCEL)) return;
        if (!LuoxiaRework.ID.equals(PlayerDataProvider.get(p).getCharacterId())) return;
        State state = STATES.computeIfAbsent(p, ignored -> new State());
        long now = DuelClock.now(p);
        if (action == PRESS) {
            if (token <= state.gesture || state.draw != null) return;
            state.gesture = token;
            if (!allowed(p)) {
                var data = PlayerDataProvider.get(p);
                if (data.getBuff("g1_stun") > 0) com.myriad.combat.InputFailure.STUN.send(p);
                else if (AbilityRuntime.channeling(p) || sequence(p)) com.myriad.combat.InputFailure.CHANNEL.send(p);
                LuoxiaBowPose.send(p, token, -1, Phase.CANCEL, 0, 1, 1, p.getLookAngle());
                return;
            }
            int steadyRank = LuoxiaRework.rank(p, 1);
            state.minimum = NORMAL_WORK;
            state.maximum = steadyRank > 0 ? SteadyDusk.FULL_TICKS : state.minimum;
            state.level = p.level();
            state.sweetSpotOpenTick = -1;
            state.sweetSpotLastTick = Long.MIN_VALUE;
            state.sweetSpotActionElapsed = 0;
            state.sweetSpotClosed = false;
            boolean instant = state.instantSweetUntil > now;
            if (instant) {
                state.instantSweetUntil = 0;
                PlayerDataProvider.get(p).setBuff("g1_luoxia_instant_sweet", 0);
                PlayerDataProvider.syncToClient(p);
                double threshold = state.maximum;
                state.draw = new ActionTime.Progress(now, threshold);
                openSweetSpot(p, state, now, steadyRank > 0);
            } else {
                state.draw = new ActionTime.Progress(now);
            }
            p.startUsingItem(InteractionHand.MAIN_HAND);
            drawPose(p, state);
            return;
        }
        if (token != state.gesture || state.draw == null) return;
        if (action == CANCEL || !allowed(p)) { cancelDraw(p); return; }
        tick(p);
        if (state.draw == null) return;
        double progress = state.draw.completed();
        int steadyRank = LuoxiaRework.rank(p, 1);
        boolean full = steadyRank > 0 && progress + 1E-9 >= SteadyDusk.FULL_TICKS;
        boolean early = progress + 1E-9 < state.minimum;
        boolean sweetSpot = isSweetSpotActive(state, now);
        stopDraw(p, state);
        if (early) {
            LuoxiaBowPose.send(p, token, passive(state), Phase.CANCEL, 0, 1, 1, p.getLookAngle());
            LuoxiaBowPose.send(p, token, passive(state), Phase.EARLY, 0, 1, 1, p.getLookAngle());
            return;
        }
        com.myriad.combat.BasicAttackSystem.released(p);
        int releaseFlags = sweetSpot ? LuoxiaBowPosePayload.FLAG_SWEET_SPOT : 0;
        LuoxiaBowPose.send(p, token, full ? 1 : -1, Phase.RELEASE, 1, 1, 1, p.getLookAngle(), releaseFlags);
        float multiplier = full ? SteadyDusk.multiplier(steadyRank) : NORMAL_DAMAGE_MULTIPLIER;
        if (sweetSpot) multiplier *= SWEET_SPOT_DAMAGE_MULTIPLIER;
        float baseDamage = (float) p.getAttributeValue(ModAttributes.PHYSICAL_ATTACK) * multiplier;
        double speed = (full ? FULL_DRAW_ARROW_SPEED : NORMAL_ARROW_SPEED)
                * (sweetSpot ? SWEET_SPOT_VELOCITY_MULTIPLIER : 1.0);
        double range = full ? SteadyDusk.RANGE : NORMAL_RANGE;
        LuoxiaArrow.Shape shape = full ? LuoxiaArrow.Shape.FULL_DRAW : LuoxiaArrow.Shape.BASIC;
        ShotContext shot = new ShotContext(sweetSpot, sweetSpot && full);
        com.myriad.game.intro.Trial.arrow(p,shot);
        Cast c = presentation(p);
        LuoxiaVfx.basicShot(c, full, sweetSpot);
        LuoxiaArrow.launch(c, p.getLookAngle(), range, speed, shape, true, sweetSpot, target -> {
            float damage = baseDamage;
            if (shot.steadyFull()) {
                damage += SteadyDusk.executeBonus(target, SteadyDusk.SWEET_SPOT_MISSING_HP_PCT, SteadyDusk.MONSTER_EXECUTE_CAP);
            }
            ShotContext previous = ACTIVE_SHOT.get();
            ACTIVE_SHOT.set(shot);
            try {
                DamageCalc.dealBasicDamage(c.player, target, damage, DamageCalc.Kind.PHYSICAL);
            } finally {
                if (previous == null || previous == ShotContext.NONE) ACTIVE_SHOT.remove();
                else ACTIVE_SHOT.set(previous);
            }
            return true;
        });
        PlayerDataProvider.syncToClient(p);
    }

    public static void onConfirmedBasicHit(ServerPlayer attacker, LivingEntity target) {
        ShotContext shot = ACTIVE_SHOT.get();
        if (!shot.sweetSpot() || attacker == null || target == null) return;
        if (target instanceof ServerPlayer || JiarenManager.isJiaren(target.getUUID())) {
            if (reduceCooldown(attacker, "luoxia_slant_step", SWEET_SPOT_W_REFUND_TICKS)) {
                LuoxiaVfx.sound(attacker, SoundEvents.CROSSBOW_QUICK_CHARGE_1.value(), .34f, 1.32f);
            }
        }
    }

    private static void openSweetSpot(ServerPlayer p, State state, long now, boolean steadyFull) {
        state.sweetSpotOpenTick = now;
        state.sweetSpotLastTick = now;
        state.sweetSpotActionElapsed = 0;
        state.sweetSpotClosed = false;
        if (steadyFull && !state.full) {
            state.full = true;
            var speed = p.getAttribute(Attributes.MOVEMENT_SPEED);
            if (speed != null) speed.addOrUpdateTransientModifier(new AttributeModifier(FULL_WALK, -.20,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            LuoxiaVfx.sound(p, SoundEvents.CROSSBOW_LOADING_END.value(), .36f, .82f);
        }
        LuoxiaVfx.sound(p, SoundEvents.EXPERIENCE_ORB_PICKUP, .42f, 1.48f);
    }

    public static void tick(ServerPlayer p) {
        State state = STATES.get(p);
        if (state == null) return;
        long now = DuelClock.now(p);
        if (state.tempAsUntil > 0 && now >= state.tempAsUntil) {
            state.tempAsUntil = 0;
            var attr = p.getAttribute(ModAttributes.ATTACK_SPEED);
            if (attr != null) attr.removeModifier(TEMP_AS_MODIFIER);
            if (LuoxiaRework.rank(p, 0) == 0) {
                PlayerData data = PlayerDataProvider.get(p);
                data.setBuff("g1_luoxia_chase_stacks", 0);
                data.setBuff("g1_luoxia_chase_ticks", 0);
                PlayerDataProvider.syncToClient(p);
            }
        }
        if (state.instantSweetUntil > 0 && now >= state.instantSweetUntil) {
            state.instantSweetUntil = 0;
            PlayerDataProvider.get(p).setBuff("g1_luoxia_instant_sweet", 0);
            PlayerDataProvider.syncToClient(p);
        }
        if (state.draw == null) return;
        if (p.level() != state.level || !allowed(p)) { cancelDraw(p); return; }
        double rate = drawRate(p.getAttributeValue(ModAttributes.ATTACK_SPEED), ActionTime.multiplier(p.getUUID(), now));
        double previous = state.draw.completed();
        state.draw.advance(now, rate, state.maximum);
        double threshold = state.maximum;
        if (state.sweetSpotOpenTick < 0 && state.draw.completed() + 1E-9 >= threshold) {
            openSweetSpot(p, state, now, LuoxiaRework.rank(p, 1) > 0);
        } else if (state.sweetSpotOpenTick >= 0 && !state.sweetSpotClosed && now > state.sweetSpotLastTick) {
            state.sweetSpotLastTick = now;
            state.sweetSpotActionElapsed += rate;
            if (now - state.sweetSpotOpenTick >= SWEET_SPOT_MIN_REAL_TICKS
                    && state.sweetSpotActionElapsed + 1E-9 >= SWEET_SPOT_ACTION_TICKS) {
                state.sweetSpotClosed = true;
            }
        }
        int currentFlags = poseFlags(state, now);
        if (now - state.lastSent >= 10 || currentFlags != state.lastSentFlags
                || now != state.lastSent && (now % 2 == 0 && state.draw.completed() != previous
                || previous < state.minimum && state.draw.completed() >= state.minimum
                || previous < state.maximum && state.draw.completed() >= state.maximum)) drawPose(p, state);
        if (state.draw.completed() + 1E-9 >= SteadyDusk.FULL_TICKS && LuoxiaRework.rank(p, 1) > 0) {
            if (!state.full) {
                state.full = true;
                var speed = p.getAttribute(Attributes.MOVEMENT_SPEED);
                if (speed != null) speed.addOrUpdateTransientModifier(new AttributeModifier(FULL_WALK, -.20,
                        AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
                LuoxiaVfx.sound(p, SoundEvents.CROSSBOW_LOADING_END.value(), .36f, .82f);
            }
            if ((now & 1) == 0) LuoxiaVfx.charge(presentation(p), true);
        }
    }

    static void refreshChain(ServerPlayer p, int durationTicks) {
        LuoxiaBowPose.send(p, 0, 0, Phase.CHAIN, durationTicks, 1, 1, p.getLookAngle());
    }

    public static boolean sequence(ServerPlayer p) {
        State s = STATES.get(p);
        return s != null && s.sequence != 0;
    }

    static void volley(Cast c, int count, int spacing, int start, IntConsumer emit) {
        State s = STATES.computeIfAbsent(c.player, ignored -> new State());
        s.sequence = c.castId();
        int[] next = {0};
        if (start == 0) { emit.accept(0); next[0] = 1; }
        c.actionWhile(start + (count - 1) * spacing, progress -> {
            if (s.sequence != c.castId()) return false;
            if (LuoxiaSkill.interrupted(c)) {
                LuoxiaBowPose.skill(c, Phase.CANCEL, 0, c.player.getLookAngle());
                s.sequence = 0;
                return false;
            }
            int previous = next[0];
            while (next[0] < count && progress + 1E-9 >= start + next[0] * spacing) emit.accept(next[0]++);
            if (previous == next[0] && next[0] < count) {
                double pulled = 1 - (start + next[0] * spacing - progress) / spacing;
                if (pulled > 0) LuoxiaBowPose.skill(c, Phase.RELOAD, pulled, c.player.getLookAngle());
            }
            if (next[0] < count) return true;
            s.sequence = 0;
            return false;
        });
    }

    public static void cancelDraw(ServerPlayer p) {
        State state = STATES.get(p);
        if (state == null || state.draw == null) return;
        LuoxiaBowPose.send(p, state.gesture, passive(state), Phase.CANCEL, 0, 1, 1, p.getLookAngle());
        stopDraw(p, state);
    }

    private static void stopDraw(ServerPlayer p, State state) {
        state.draw = null;
        state.full = false;
        state.sweetSpotOpenTick = -1;
        state.sweetSpotLastTick = Long.MIN_VALUE;
        state.sweetSpotActionElapsed = 0;
        state.sweetSpotClosed = false;
        state.lastSentFlags = -1;
        var speed = p.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) speed.removeModifier(FULL_WALK);
        if (p.isUsingItem() && p.getUseItem().is(com.myriad.registry.ModItems.GUIXIA_BOW.get())) p.stopUsingItem();
    }

    static <T> void moveState(Map<ServerPlayer,T> map, ServerPlayer previous, ServerPlayer player) {
        T state = map.remove(previous);
        if (state != null) map.put(player, state);
    }

    public static void reconnect(ServerPlayer previous, ServerPlayer player) {
        moveState(STATES, previous, player);
        DuskMark.reconnect(previous, player);
        FeatherBurst.reconnect(previous, player);
        ThousandFeathers.reconnect(previous, player);
    }

    public static void clear(ServerPlayer p) {
        cancelDraw(p);
        ChaseDusk.clear(p);
        DuskMark.clearFor(p);
        FeatherBurst.clear(p);
        ThousandFeathers.clear(p);
        SunsetLine.clear(p);
        var attr = p.getAttribute(ModAttributes.ATTACK_SPEED);
        if (attr != null) attr.removeModifier(TEMP_AS_MODIFIER);
        PlayerData data = PlayerDataProvider.get(p);
        data.setBuff("g1_luoxia_instant_sweet", 0);
        data.setBuff("g1_luoxia_dusk_mark", 0);
        data.setBuff("g1_luoxia_step_haste", 0);
        State s = STATES.remove(p);
        if (s != null) {
            s.sequence = 0;
            LuoxiaBowPose.send(p, s.gesture, -1, Phase.RESET, 0, 1, 1, p.getLookAngle());
        }
    }
}
