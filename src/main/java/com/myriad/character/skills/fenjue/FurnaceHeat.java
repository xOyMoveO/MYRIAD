package com.myriad.character.skills.fenjue;

import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.SkillTargets;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Zero-mana Furnace Heat (0..100) resource for Fenjue.
 * States: 0=Normal (0-49), 1=Red Blade (50-99), 2=Overheat (100, 70t), 3=Locked Red Blade (75, 100t via R-B).
 */
public final class FurnaceHeat {
    public static final int MAX_HEAT = 100;
    public static final int RED_BLADE_THRESHOLD = 50;
    public static final int LOCKED_RED_HEAT = 75;
    public static final int LOCKED_RED_TICKS = 100;
    public static final int OVERHEAT_TICKS = 70;
    public static final int DECAY_DELAY_TICKS = 80;
    public static final int DECAY_INTERVAL_TICKS = 2;

    public static final int STATE_NORMAL = 0;
    public static final int STATE_RED_BLADE = 1;
    public static final int STATE_OVERHEAT = 2;
    public static final int STATE_LOCKED_RED = 3;

    public static final double OVERHEAT_ATTACK_SPEED_BONUS = 0.25;
    public static final double OVERHEAT_CLEAVE_RADIUS = 2.5;
    public static final float OVERHEAT_CLEAVE_BASE = 28f;
    public static final float OVERHEAT_CLEAVE_PER_LEVEL = 1.5f;
    public static final float OVERHEAT_CLEAVE_BONUS_AD = 0.35f;

    public static final String WINDOW_TIMER = "g1_fenjue_window_remaining";

    /** Snapshot-only countdowns derived from the same deadlines as gameplay. */
    public static void appendTimers(ServerPlayer player, Map<String, Integer> snapshot) {
        int window = Math.max(overheatRemaining(player), lockRemaining(player));
        if (window > 0) snapshot.put(WINDOW_TIMER, window);
        int heal = EmberBurnSkill.healRemaining(player);
        if (heal > 0) snapshot.put(EmberBurnSkill.HEAL_TIMER, heal);
    }

    public static final String HEAT_KEY = "g1_fenjue_heat";
    public static final String STATE_KEY = "g1_fenjue_heat_state";

    private static final Identifier OVERHEAT_AS_ID = Identifier.fromNamespaceAndPath("myriad", "fenjue_overheat_as");
    private static final Identifier OVERHEAT_MS_ID = Identifier.fromNamespaceAndPath("myriad", "fenjue_overheat_ms");
    private static final DustParticleOptions LOCK_SPARK = new DustParticleOptions(0xFFDC65, 1.1f);
    private static final DustParticleOptions RED_SPARK = new DustParticleOptions(0xFF5A24, 1.15f);
    private static final DustParticleOptions MOLTEN_SPARK = new DustParticleOptions(0xFF2E12, 1.35f);

    private static final class State {
        int heat;
        long lastGainTick;
        long nextDecayTick;
        long overheatUntil;
        long lockUntil;
        final Set<Integer> hotCasts = new HashSet<>();
    }

    private static final Map<UUID, State> STATES = new HashMap<>();

    private FurnaceHeat() {}

    private static State stateOf(ServerPlayer player) {
        return STATES.computeIfAbsent(player.getUUID(), ignored -> new State());
    }

    private static boolean isFenjue(ServerPlayer player) {
        return player != null && "fenjue".equals(PlayerDataProvider.get(player).getCharacterId());
    }

    public static int heat(ServerPlayer player) {
        if (!isFenjue(player)) return 0;
        State s = STATES.get(player.getUUID());
        if (s == null) return 0;
        long now = player.level().getGameTime();
        if (s.lockUntil > now) return LOCKED_RED_HEAT;
        if (s.overheatUntil > now) return MAX_HEAT;
        return Math.clamp(s.heat, 0, MAX_HEAT);
    }

    public static int state(ServerPlayer player) {
        if (!isFenjue(player)) return STATE_NORMAL;
        State s = STATES.get(player.getUUID());
        if (s == null) return STATE_NORMAL;
        long now = player.level().getGameTime();
        if (s.lockUntil > now) return STATE_LOCKED_RED;
        if (s.overheatUntil > now) return STATE_OVERHEAT;
        return s.heat >= RED_BLADE_THRESHOLD ? STATE_RED_BLADE : STATE_NORMAL;
    }

    public static boolean isRedBlade(ServerPlayer player) {
        int st = state(player);
        return st == STATE_RED_BLADE || st == STATE_LOCKED_RED;
    }

    public static boolean isOverheated(ServerPlayer player) {
        return state(player) == STATE_OVERHEAT;
    }

    public static boolean isLockedRed(ServerPlayer player) {
        return state(player) == STATE_LOCKED_RED;
    }

    public static boolean canCastMinor(ServerPlayer player) {
        return !isOverheated(player);
    }

    public static int overheatRemaining(ServerPlayer player) {
        if (!isFenjue(player)) return 0;
        State s = STATES.get(player.getUUID());
        if (s == null) return 0;
        return (int) Math.max(0, s.overheatUntil - player.level().getGameTime());
    }

    public static int lockRemaining(ServerPlayer player) {
        if (!isFenjue(player)) return 0;
        State s = STATES.get(player.getUUID());
        if (s == null) return 0;
        return (int) Math.max(0, s.lockUntil - player.level().getGameTime());
    }

    /** Marks a cast token as having executed in Red Blade / Overheat so post-vent hits still trigger Ember Burn. */
    public static void markHotCast(ServerPlayer player, int castToken) {
        if (!isFenjue(player) || castToken <= 0) return;
        State s = stateOf(player);
        if (s.hotCasts.size() > 32) s.hotCasts.clear();
        s.hotCasts.add(castToken);
    }

    public static boolean isHotCast(ServerPlayer player, int castToken) {
        if (!isFenjue(player) || castToken <= 0) return false;
        State s = STATES.get(player.getUUID());
        return s != null && s.hotCasts.contains(castToken);
    }

    /** Refreshes the decay delay timer without adding heat (e.g. during E-B windup). */
    public static void touch(ServerPlayer player) {
        if (!isFenjue(player)) return;
        State s = stateOf(player);
        long now = player.level().getGameTime();
        s.lastGainTick = now;
        s.nextDecayTick = now + DECAY_DELAY_TICKS + DECAY_INTERVAL_TICKS;
    }

    /**
     * Classic Rumble boundary: checks Red Blade BEFORE adding heat, then pushes heat up (potentially triggering 100 Overheat).
     * While R-B Locked Red Blade is active, always returns true and never triggers Overheat.
     */
    public static boolean spendRedBladeAndAddHeat(ServerPlayer player, int amount) {
        if (!isFenjue(player)) return false;
        boolean redBlade = isRedBlade(player);
        if (isLockedRed(player)) {
            sync(player);
            return true;
        }
        addHeat(player, amount);
        return redBlade;
    }

    public static void addHeat(ServerPlayer player, int amount) {
        if (!isFenjue(player) || amount <= 0) return;
        State s = stateOf(player);
        long now = player.level().getGameTime();
        if (s.lockUntil > now) {
            s.heat = LOCKED_RED_HEAT;
            sync(player);
            return;
        }
        if (s.overheatUntil > now) {
            sync(player);
            return;
        }
        s.heat = Math.min(MAX_HEAT, s.heat + amount);
        s.lastGainTick = now;
        s.nextDecayTick = now + DECAY_DELAY_TICKS + DECAY_INTERVAL_TICKS;
        if (s.heat >= MAX_HEAT) {
            enterOverheat(player, s, now);
        }
        sync(player);
    }

    public static void setHeat(ServerPlayer player, int value) {
        if (!isFenjue(player)) return;
        State s = stateOf(player);
        long now = player.level().getGameTime();
        int clamped = Math.clamp(value, 0, MAX_HEAT);
        if (s.lockUntil > now) {
            s.lockUntil = 0;
        }
        if (clamped >= MAX_HEAT) {
            s.heat = MAX_HEAT;
            s.lastGainTick = now;
            s.nextDecayTick = now + DECAY_DELAY_TICKS + DECAY_INTERVAL_TICKS;
            enterOverheat(player, s, now);
        } else {
            if (s.overheatUntil > now) {
                s.overheatUntil = 0;
                removeOverheatModifiers(player);
            }
            s.heat = clamped;
            if (clamped > 0) {
                s.lastGainTick = now;
                s.nextDecayTick = now + DECAY_DELAY_TICKS + DECAY_INTERVAL_TICKS;
            }
        }
        sync(player);
    }

    /**
     * Vents current furnace heat (E-B / R-A). Returns the heat value vented (0..100) and triggers Passive A vent heal.
     * When respectLock is true (E-B), R-B Locked Red Blade stays locked at 75 while still reporting 75 vented.
     */
    public static int ventHeat(ServerPlayer player, boolean respectLock) {
        if (!isFenjue(player)) return 0;
        State s = stateOf(player);
        long now = player.level().getGameTime();
        int vented = heat(player);
        if (respectLock && s.lockUntil > now) {
            EmberBurnSkill.onVent(player);
            sync(player, true);
            return vented;
        }
        s.lockUntil = 0;
        if (s.overheatUntil > now) {
            s.overheatUntil = 0;
            removeOverheatModifiers(player);
        }
        s.heat = 0;
        s.lastGainTick = now;
        s.nextDecayTick = 0;
        sync(player, vented > 0);
        if (vented > 0) {
            EmberBurnSkill.onVent(player);
        }
        return vented;
    }

    /** Clears Overheat immediately and locks heat at 75 (state=3) for the given real ticks (R-B). */
    public static void lockRedBlade(ServerPlayer player, int ticks) {
        if (!isFenjue(player)) return;
        State s = stateOf(player);
        long now = player.level().getGameTime();
        if (s.overheatUntil > now) {
            s.overheatUntil = 0;
            removeOverheatModifiers(player);
        }
        s.heat = LOCKED_RED_HEAT;
        s.lockUntil = now + Math.max(1, ticks);
        s.lastGainTick = now;
        s.nextDecayTick = s.lockUntil + DECAY_DELAY_TICKS + DECAY_INTERVAL_TICKS;
        sync(player);
    }

    public static float overheatCleaveDamage(ServerPlayer player, float bonusAD) {
        PlayerData data = PlayerDataProvider.get(player);
        int level = Math.max(1, data.getLevel());
        float base = OVERHEAT_CLEAVE_BASE + OVERHEAT_CLEAVE_PER_LEVEL * (level - 1) + OVERHEAT_CLEAVE_BONUS_AD * bonusAD;
        int pbRank = data.skillLevel("g1_fenjue_pb");
        if (pbRank > 0) {
            base += BurningLastStandSkill.overheatBonusDamage(pbRank, bonusAD);
        }
        return base;
    }

    public static double overheatCleaveRadius(ServerPlayer player) {
        PlayerData data = PlayerDataProvider.get(player);
        return data.skillLevel("g1_fenjue_pb") > 0
                ? BurningLastStandSkill.OVERHEAT_CLEAVE_RADIUS
                : OVERHEAT_CLEAVE_RADIUS;
    }

    /** Molten Cleave triggered on basic-attack hits during Overheat (uncritical indirect physical AoE). */
    public static void onBasicHit(ServerPlayer player, LivingEntity primaryTarget) {
        if (player == null || primaryTarget == null || !isFenjue(player) || !AbilityRuntime.valid(player)) return;
        boolean molten = isOverheated(player);
        FurnaceFeedback.hit(player, molten);
        if (!molten) return;
        AbilitySkill host = FirstGroupSkills.node("fenjue", 2);
        if (host == null) return;
        AbilityRuntime.Cast c = AbilityRuntime.context(player, host);
        float bonusAD = (float) FirstGroupGrowth.bonusPhysicalAttack(
                CharacterType.FENJUE, player.getAttributeValue(ModAttributes.PHYSICAL_ATTACK));
        float dmg = overheatCleaveDamage(player, bonusAD);
        double radius = overheatCleaveRadius(player);
        Vec3 center = primaryTarget.position();
        ServerLevel level = (ServerLevel) player.level();

        Set<UUID> hit = new HashSet<>();
        if (SkillTargets.enemy(player, primaryTarget)) {
            hit.add(primaryTarget.getUUID());
            FurnaceFeedback.bonusHit(c, primaryTarget, dmg);
        }
        for (LivingEntity nearby : level.getEntitiesOfClass(LivingEntity.class,
                new AABB(center, center).inflate(radius, 2.0, radius),
                e -> !hit.contains(e.getUUID()) && SkillTargets.enemy(player, e)
                        && e.position().distanceToSqr(center) <= radius * radius
                        && player.hasLineOfSight(e))) {
            hit.add(nearby.getUUID());
            c.damage(nearby, dmg, DamageCalc.Kind.PHYSICAL, false);
        }

        AbilityVisuals.burst(c, center, radius);
        FurnaceFeedback.sparks(player, primaryTarget, ParticleTypes.LAVA, 8, radius * .35);
        FurnaceFeedback.sparks(player, primaryTarget, ParticleTypes.FLAME, 12, radius * .35);
        level.playSound(null, center.x, center.y + 0.6, center.z,
                SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS, 0.45f, 1.45f);
    }

    public static void tick(ServerPlayer player) {
        if (player == null) return;
        if (!AbilityRuntime.valid(player) || !isFenjue(player)) {
            if (STATES.containsKey(player.getUUID())) clear(player);
            return;
        }
        State s = STATES.get(player.getUUID());
        if (s == null) {
            sync(player);
            return;
        }
        ServerLevel level = (ServerLevel) player.level();
        long now = level.getGameTime();

        if (s.overheatUntil > 0 && now >= s.overheatUntil) {
            s.overheatUntil = 0;
            s.heat = 0;
            s.nextDecayTick = 0;
            removeOverheatModifiers(player);
        }
        if (s.lockUntil > 0 && now >= s.lockUntil) {
            s.lockUntil = 0;
            s.heat = LOCKED_RED_HEAT;
            s.lastGainTick = now;
            s.nextDecayTick = now + DECAY_DELAY_TICKS + DECAY_INTERVAL_TICKS;
        }

        if (s.overheatUntil > now) {
            applyOverheatModifiers(player);
        } else {
            removeOverheatModifiers(player);
            if (s.lockUntil <= now && s.heat > 0 && now - s.lastGainTick >= DECAY_DELAY_TICKS) {
                if (s.nextDecayTick <= 0) {
                    s.nextDecayTick = s.lastGainTick + DECAY_DELAY_TICKS + DECAY_INTERVAL_TICKS;
                }
                while (now >= s.nextDecayTick && s.heat > 0) {
                    s.heat = Math.max(0, s.heat - 1);
                    s.nextDecayTick += DECAY_INTERVAL_TICKS;
                }
            }
        }

        if (now % 6 == 0) {
            int st = state(player);
            if (st == STATE_OVERHEAT) {
                FurnaceFeedback.sparks(player, player, MOLTEN_SPARK, 5, .35);
                FurnaceFeedback.sparks(player, player, ParticleTypes.SMOKE, 3, .25);
            } else if (st == STATE_RED_BLADE || st == STATE_LOCKED_RED) {
                FurnaceFeedback.sparks(player, player, st == STATE_LOCKED_RED ? LOCK_SPARK : RED_SPARK, 3, .3);
            }
        }
        sync(player);
    }

    public static void clear(ServerPlayer player) {
        if (player == null) return;
        boolean had = STATES.remove(player.getUUID()) != null;
        removeOverheatModifiers(player);
        PlayerData data = PlayerDataProvider.get(player);
        boolean changed = data.getBuff(HEAT_KEY) != 0 || data.getBuff(STATE_KEY) != 0;
        if (changed) {
            data.setBuff(HEAT_KEY, 0);
            data.setBuff(STATE_KEY, 0);
        }
        if ((had || changed) && player.connection != null) {
            PlayerDataProvider.syncToClient(player);
        }
    }

    public static void clearAll() {
        STATES.clear();
    }

    private static void enterOverheat(ServerPlayer player, State s, long now) {
        s.overheatUntil = now + OVERHEAT_TICKS;
        applyOverheatModifiers(player);
        ServerLevel level = (ServerLevel) player.level();
        FurnaceFeedback.sparks(player, player, ParticleTypes.LAVA, 10, .4);
        level.playSound(null, player.getX(), player.getY() + 0.8, player.getZ(),
                SoundEvents.BLAZE_SHOOT, SoundSource.PLAYERS, 0.8f, 0.75f);
    }

    private static void applyOverheatModifiers(ServerPlayer player) {
        var as = player.getAttribute(ModAttributes.ATTACK_SPEED);
        if (as != null && as.getModifier(OVERHEAT_AS_ID) == null) {
            as.addTransientModifier(new AttributeModifier(OVERHEAT_AS_ID, OVERHEAT_ATTACK_SPEED_BONUS,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
        var ms = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (ms != null) {
            boolean hasPb = PlayerDataProvider.get(player).skillLevel("g1_fenjue_pb") > 0;
            if (hasPb && ms.getModifier(OVERHEAT_MS_ID) == null) {
                ms.addTransientModifier(new AttributeModifier(OVERHEAT_MS_ID, BurningLastStandSkill.OVERHEAT_HASTE_RATE,
                        AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            } else if (!hasPb && ms.getModifier(OVERHEAT_MS_ID) != null) {
                ms.removeModifier(OVERHEAT_MS_ID);
            }
        }
    }

    private static void removeOverheatModifiers(ServerPlayer player) {
        var as = player.getAttribute(ModAttributes.ATTACK_SPEED);
        if (as != null && as.getModifier(OVERHEAT_AS_ID) != null) {
            as.removeModifier(OVERHEAT_AS_ID);
        }
        var ms = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (ms != null && ms.getModifier(OVERHEAT_MS_ID) != null) {
            ms.removeModifier(OVERHEAT_MS_ID);
        }
    }

    private static void sync(ServerPlayer player) {
        sync(player, false);
    }

    private static void sync(ServerPlayer player, boolean vent) {
        PlayerData data = PlayerDataProvider.get(player);
        int h = heat(player);
        int st = state(player);
        FurnaceFeedback.transition(player, data.getBuff(STATE_KEY), st, vent);
        boolean changed = data.getBuff(HEAT_KEY) != h || data.getBuff(STATE_KEY) != st;
        if (changed) {
            data.setBuff(HEAT_KEY, h);
            data.setBuff(STATE_KEY, st);
            if (player.connection != null) {
                PlayerDataProvider.syncToClient(player);
            }
        }
    }
}
