package com.myriad.character.skills.chixiao;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.SkillTargets;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.Packets;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 破军·赤霄核心专属资源「豪烈势（Valor, 0–100）」与全套联动状态机：
 * - 正面承伤（含护盾吸收）按 1% 最大生命 +2.5 势（E-A 架势翻倍、P-B 残血增益）；
 * - 普攻命中英雄 +8、主动技能直接命中英雄 +12（Q/W/U-B 横劈走各自专属蓄势，泄势技能不自反蓄）；
 * - 连续 80 真实刻脱战后每 2 刻 -1.5（每秒 -15）衰减；
 * - E-B 破甲标记（+15% 赤霄全伤害）、U-A 处决击杀刷新窗（满 100 势 + 8s 免蓝再放，上限 2 次）、
 *   U-B 战神态（免疫减速 + 40% 韧性 + 4 次范围横劈）、P-A 泄势攻速追斩。
 */
public final class ChixiaoValor {
    public static final int MAX_VALOR = 100;
    public static final int EMPOWERED_THRESHOLD = 50;
    public static final int DECAY_DELAY_TICKS = 80;
    public static final double DECAY_PER_SECOND = 15.0;
    public static final int DECAY_INTERVAL_TICKS = 2;
    public static final double DECAY_PER_STEP = DECAY_PER_SECOND * DECAY_INTERVAL_TICKS / 20.0;
    public static final double DAMAGE_TAKEN_VALOR_PER_PERCENT_HP = 2.5;
    public static final double BASIC_HERO_VALOR = 8.0;
    public static final double SKILL_HERO_VALOR = 12.0;

    public static final double SUNDER_AMPLIFY = 0.15;
    public static final int UA_KILL_WINDOW_TICKS = 30;
    public static final int UA_RECAST_WINDOW_TICKS = 160;
    public static final int UA_MAX_REFRESHES = 2;

    public static final String COUNTER_VALOR = "g2_chixiao_valor";
    public static final String COUNTER_VALOR_STATE = "g2_chixiao_valor_state";
    public static final String COUNTER_UB_CLEAVES = "g2_chixiao_ub_cleaves";
    public static final String COUNTER_LAST_VENT = "g2_chixiao_last_vent";
    public static final String COUNTER_LAST_RETAINED = "g2_chixiao_last_retained";
    public static final String COUNTER_PB_SHIELD = "g2_chixiao_pb_shield";
    public static final String COUNTER_MA_SHIELD = "g2_chixiao_ma_shield";
    public static final String COUNTER_UB_SHIELD = "g2_chixiao_ub_shield";
    public static final String BUFF_UA_RECAST = "g2_chixiao_ua_recast";
    public static final String BUFF_PA_BURST = "g2_chixiao_pa_burst";
    public static final String BUFF_PB_CD = "g2_chixiao_pb_cd";
    public static final String BUFF_UB_FORM = "g2_chixiao_ub_form";

    private static final Identifier PA_AS_ID = Identifier.fromNamespaceAndPath("myriad", "chixiao_pa_vent_as");
    private static final Identifier UB_TENACITY_ID = Identifier.fromNamespaceAndPath("myriad", "chixiao_ub_tenacity");

    private static final Map<UUID, State> STATES = new HashMap<>();

    private ChixiaoValor() {}

    private static final class State {
        double valor;
        int syncedValor = -1;
        int syncedState = -1;
        int lastVentAmount;
        int lastVentRetained;
        long lastVentUntil;
        int syncedLastVent = -1;
        int syncedLastRetained = -1;
        int syncedPaBurst = -1;
        int syncedPbShield = -1;
        int syncedMaShield = -1;
        int syncedUbShield = -1;
        long lastCombatTick = Long.MIN_VALUE / 4;
        long lastDecayTick = Long.MIN_VALUE / 4;
        long braceUntil;
        boolean tookBraceHit;
        long uaRecastUntil;
        int uaRefreshesUsed;
        long warGodUntil;
        int ubCleaves;
        int syncedCleaves = -1;
        long paAsUntil;
        long lastUbCleaveTick = Long.MIN_VALUE / 4;
        int lastSkillValorCastId = -1;
        final Map<UUID, Long> sunderTargets = new HashMap<>();
        final Map<UUID, Long> uaMarkedHeroes = new HashMap<>();
    }

    public static boolean isChixiao(ServerPlayer player) {
        if (player == null) return false;
        PlayerData data = PlayerDataProvider.get(player);
        return data != null && "chixiao".equals(data.getCharacterId());
    }

    public static boolean isEnemyHero(ServerPlayer chixiao, LivingEntity target) {
        if (chixiao == null || target == null || target == chixiao) return false;
        return SkillTargets.enemy(chixiao, target)
                && (target instanceof ServerPlayer || JiarenManager.isJiaren(target.getUUID()));
    }

    public static int valor(ServerPlayer player) {
        if (!isChixiao(player)) return 0;
        State s = STATES.get(player.getUUID());
        return s == null ? 0 : toInt(s.valor);
    }

    public static double exactValor(ServerPlayer player) {
        if (!isChixiao(player)) return 0.0;
        State s = STATES.get(player.getUUID());
        return s == null ? 0.0 : s.valor;
    }

    /** Public blade decoration only. Mana remains the primary overhead resource. */
    public static int inlaySegments(int valor) {
        if (valor >= MAX_VALOR) return 4;
        if (valor >= 75) return 3;
        if (valor >= EMPOWERED_THRESHOLD) return 2;
        return valor > 0 ? 1 : 0;
    }

    public static int valorState(ServerPlayer player) {
        return stateOf(valor(player));
    }

    public static int stateOf(int valor) {
        if (valor >= MAX_VALOR) return 2;
        if (valor >= EMPOWERED_THRESHOLD) return 1;
        return 0;
    }

    private static int toInt(double value) {
        return Math.clamp((int) Math.floor(value + 1e-6), 0, MAX_VALOR);
    }

    private static State state(ServerPlayer player) {
        return STATES.computeIfAbsent(player.getUUID(), ignored -> new State());
    }

    public static void setValor(ServerPlayer player, double amount) {
        if (!isChixiao(player)) return;
        State s = state(player);
        s.valor = Math.clamp(amount, 0.0, MAX_VALOR);
        if (s.valor > 0) {
            long now = player.level().getGameTime();
            s.lastCombatTick = now;
            s.lastDecayTick = now;
        }
        sync(player, s);
    }

    public static double addValor(ServerPlayer player, double delta, boolean markCombat) {
        if (!isChixiao(player) || delta <= 0.0) return exactValor(player);
        State s = state(player);
        s.valor = Math.clamp(s.valor + delta, 0.0, MAX_VALOR);
        if (markCombat) {
            long now = player.level().getGameTime();
            s.lastCombatTick = now;
            s.lastDecayTick = now;
        }
        sync(player, s);
        return s.valor;
    }

    public static void markCombat(ServerPlayer player) {
        if (!isChixiao(player)) return;
        State s = state(player);
        long now = player.level().getGameTime();
        s.lastCombatTick = now;
        s.lastDecayTick = now;
    }

    public static void ensureAtLeast(ServerPlayer player, double floor) {
        if (!isChixiao(player)) return;
        State s = state(player);
        double target = Math.clamp(floor, 0.0, MAX_VALOR);
        if (s.valor < target) {
            s.valor = target;
        }
        long now = player.level().getGameTime();
        s.lastCombatTick = now;
        s.lastDecayTick = now;
        sync(player, s);
    }

    public static int lastVentAmount(ServerPlayer player) {
        if (!isChixiao(player)) return 0;
        State s = STATES.get(player.getUUID());
        return s == null || s.lastVentUntil <= player.level().getGameTime() ? 0 : s.lastVentAmount;
    }

    public static int lastVentRetained(ServerPlayer player) {
        if (!isChixiao(player)) return 0;
        State s = STATES.get(player.getUUID());
        return s == null || s.lastVentUntil <= player.level().getGameTime() ? 0 : s.lastVentRetained;
    }

    public static String pbShieldSource(ServerPlayer player) {
        return "g2_chixiao_pb/" + player.getUUID();
    }

    public static String maShieldSource(ServerPlayer player) {
        return "g2_chixiao_ma/" + player.getUUID();
    }

    public static String ubShieldSource(ServerPlayer player) {
        return "g2_chixiao_ub/" + player.getUUID();
    }

    public static float pbShield(ServerPlayer player) {
        return player == null ? 0.0f : ModShieldSystem.sourceValue(player, pbShieldSource(player));
    }

    public static float maShield(ServerPlayer player) {
        return player == null ? 0.0f : ModShieldSystem.sourceValue(player, maShieldSource(player));
    }

    public static float ubShield(ServerPlayer player) {
        return player == null ? 0.0f : ModShieldSystem.sourceValue(player, ubShieldSource(player));
    }

    public static void recordPaRetain(ServerPlayer player, int retained, int ticks) {
        if (!isChixiao(player)) return;
        State s = state(player);
        s.lastVentRetained = Math.clamp(retained, 0, MAX_VALOR);
        s.lastVentUntil = player.level().getGameTime() + Math.max(0, ticks);
        sync(player, s);
    }

    /**
     * 泄空当前全部豪烈势，返回本次泄出的豪烈势数值（0–100）。
     * 若一次泄出 ≥50 势，自动触发被动 A 余势追斩或被动 B 低血不屈护盾治疗。
     */
    public static int ventAll(ServerPlayer player) {
        if (!isChixiao(player)) return 0;
        State s = state(player);
        int vented = toInt(s.valor);
        s.valor = 0.0;
        long now = player.level().getGameTime();
        s.lastCombatTick = now;
        s.lastDecayTick = now;
        s.lastVentAmount = vented;
        s.lastVentRetained = 0;
        s.lastVentUntil = vented > 0 ? now + BattleIntentSkill.BURST_TICKS : 0;
        if (vented >= EMPOWERED_THRESHOLD) {
            BattleIntentSkill.onVent(player, vented);
            UnbrokenWillSkill.onVent(player, vented);
        }
        sync(player, s, true);
        return vented;
    }

    /**
     * 按比例击碎目标当前模组护盾，返回实际击碎的护盾值（>0 表示成功破盾）。
     */
    static float shatterShield(Cast cast, LivingEntity target, double ratio) {
        if (target == null || ratio <= 0) return 0;
        float amount = (float) (ModShieldSystem.value(target) * Math.min(1, ratio));
        if (amount <= 0.001f) return 0;
        float shattered = ModShieldSystem.consume(target, amount);
        if (shattered <= 0.001f) return shattered;

        boolean full = ModShieldSystem.value(target) <= 0.001f;
        ChixiaoAudio.shieldShatter(cast.player, target, shattered, full);
        var hit = target.position().add(0, target.getBbHeight() * 0.55, 0);
        AbilityVisuals.emit(cast, AbilityVfxGeometry.BURST, hit, hit.add(cast.forward(1)),
                full ? 1.05 : 0.72, full ? MountainCleaveSkill.SHATTER_BREAK_ANGLE : MountainCleaveSkill.SHATTER_CRACK_ANGLE,
                full ? 10 : 7, false);
        return shattered;
    }

    public static void startBrace(ServerPlayer player, int ticks) {
        if (!isChixiao(player)) return;
        State s = state(player);
        s.braceUntil = player.level().getGameTime() + ticks;
        s.tookBraceHit = false;
    }

    public static void endBrace(ServerPlayer player) {
        if (!isChixiao(player)) return;
        State s = STATES.get(player.getUUID());
        if (s != null) {
            s.braceUntil = 0;
        }
    }

    public static boolean isBracing(ServerPlayer player) {
        if (!isChixiao(player)) return false;
        State s = STATES.get(player.getUUID());
        return s != null && s.braceUntil > player.level().getGameTime();
    }

    public static void markBraceHit(ServerPlayer player) {
        if (!isChixiao(player)) return;
        State s = STATES.get(player.getUUID());
        if (s != null && s.braceUntil > player.level().getGameTime()) {
            s.tookBraceHit = true;
        }
    }

    public static boolean tookBraceHit(ServerPlayer player) {
        State s = player == null ? null : STATES.get(player.getUUID());
        return s != null && s.tookBraceHit;
    }

    public static void applySunder(ServerPlayer chixiao, LivingEntity target, int ticks) {
        if (!isChixiao(chixiao) || target == null || ticks <= 0) return;
        State s = state(chixiao);
        s.sunderTargets.put(target.getUUID(), chixiao.level().getGameTime() + ticks);
    }

    public static boolean isSunderedBy(ServerPlayer chixiao, LivingEntity target) {
        if (!isChixiao(chixiao) || target == null) return false;
        State s = STATES.get(chixiao.getUUID());
        if (s == null) return false;
        Long until = s.sunderTargets.get(target.getUUID());
        if (until == null) return false;
        if (chixiao.level().getGameTime() >= until) {
            s.sunderTargets.remove(target.getUUID());
            return false;
        }
        return true;
    }

    public static double sunderMultiplier(ServerPlayer attacker, LivingEntity target) {
        return isSunderedBy(attacker, target) ? 1.0 + SUNDER_AMPLIFY : 1.0;
    }

    public static void beginUaCast(ServerPlayer player, boolean freeRecast) {
        if (!isChixiao(player)) return;
        State s = state(player);
        if (freeRecast) {
            s.uaRecastUntil = 0;
            PlayerDataProvider.get(player).setBuff(BUFF_UA_RECAST, 0);
        } else {
            s.uaRecastUntil = 0;
            s.uaRefreshesUsed = 0;
            PlayerDataProvider.get(player).setBuff(BUFF_UA_RECAST, 0);
        }
        PlayerDataProvider.syncToClient(player);
    }

    public static void markUaTarget(ServerPlayer player, LivingEntity target) {
        if (!isChixiao(player) || target == null) return;
        State s = state(player);
        s.uaMarkedHeroes.put(target.getUUID(), player.level().getGameTime() + UA_KILL_WINDOW_TICKS);
    }

    public static boolean hasUaRecast(ServerPlayer player) {
        if (!isChixiao(player)) return false;
        State s = STATES.get(player.getUUID());
        return s != null && s.uaRecastUntil > player.level().getGameTime();
    }

    public static int uaRefreshesUsed(ServerPlayer player) {
        State s = player == null ? null : STATES.get(player.getUUID());
        return s == null ? 0 : s.uaRefreshesUsed;
    }

    public static void onHeroKilled(ServerPlayer killer, ServerPlayer victim) {
        if (!isChixiao(killer) || victim == null || killer == victim || !AbilityRuntime.valid(killer)) return;
        State s = STATES.get(killer.getUUID());
        if (s == null || s.uaRefreshesUsed >= UA_MAX_REFRESHES) return;
        Long until = s.uaMarkedHeroes.get(victim.getUUID());
        long now = killer.level().getGameTime();
        if (until == null || now > until) return;

        s.uaMarkedHeroes.remove(victim.getUUID());
        s.uaRefreshesUsed++;
        s.valor = MAX_VALOR;
        s.lastCombatTick = now;
        s.lastDecayTick = now;
        s.uaRecastUntil = now + UA_RECAST_WINDOW_TICKS;
        PlayerDataProvider.get(killer).setBuff(BUFF_UA_RECAST, UA_RECAST_WINDOW_TICKS);
        // One visible lift per granted reset. The eight-second countdown remains private.
        WeaponPosePayload.play(killer, WeaponPosePayload.Move.RECAST_LIFT, 16);
        var origin = killer.position();
        var ring = new AbilityVfxPayload(killer.getId(), killer.getId(), 8, 6, AbilityVfxGeometry.SEAL,
                origin, origin.add(killer.getLookAngle()), 1.2f, UnreturningLeapSkill.RECAST_READY_ANGLE, 16, now, false);
        Packets.sendToPlayer(killer, ring);
        for (var viewer : killer.level().players()) {
            if (viewer != killer && viewer.distanceToSqr(killer) <= 64 * 64
                    && VisionSystem.canSee(viewer, killer) && viewer.hasLineOfSight(killer)) {
                Packets.sendToPlayer(viewer, ring);
            }
        }
        sync(killer, s, true);
    }

    public static void enterWarGodForm(ServerPlayer player, int ticks, int cleaves) {
        if (!isChixiao(player) || ticks <= 0) return;
        State s = state(player);
        long now = player.level().getGameTime();
        s.warGodUntil = now + ticks;
        s.ubCleaves = Math.max(0, cleaves);
        PlayerData data = PlayerDataProvider.get(player);
        data.setBuff(BUFF_UB_FORM, ticks);
        applyWarGodTenacity(player);
        stripSlows(player, data);
        sync(player, s, true);
    }

    public static boolean isWarGodActive(ServerPlayer player) {
        if (!isChixiao(player)) return false;
        State s = STATES.get(player.getUUID());
        return s != null && s.warGodUntil > player.level().getGameTime();
    }

    public static boolean isSlowImmune(ServerPlayer player) {
        return isWarGodActive(player);
    }

    public static int remainingUbCleaves(ServerPlayer player) {
        if (!isWarGodActive(player)) return 0;
        State s = STATES.get(player.getUUID());
        return s == null ? 0 : Math.max(0, s.ubCleaves);
    }

    public static boolean consumeUbCleave(ServerPlayer player) {
        if (!isWarGodActive(player)) return false;
        State s = STATES.get(player.getUUID());
        if (s == null || s.ubCleaves <= 0) return false;
        s.ubCleaves--;
        s.lastUbCleaveTick = player.level().getGameTime();
        sync(player, s, true);
        return true;
    }

    public static void grantPaAttackSpeed(ServerPlayer player, int ticks) {
        if (!isChixiao(player) || ticks <= 0) return;
        State s = state(player);
        s.paAsUntil = player.level().getGameTime() + ticks;
        PlayerDataProvider.get(player).setBuff(BUFF_PA_BURST, ticks);
        applyPaAttackSpeed(player);
        sync(player, s, true);
    }

    private static void applyPaAttackSpeed(ServerPlayer player) {
        var attr = player.getAttribute(ModAttributes.ATTACK_SPEED);
        if (attr != null && attr.getModifier(PA_AS_ID) == null) {
            attr.addTransientModifier(new AttributeModifier(PA_AS_ID, BattleIntentSkill.ATTACK_SPEED_BONUS,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
    }

    private static void removePaAttackSpeed(ServerPlayer player) {
        var attr = player.getAttribute(ModAttributes.ATTACK_SPEED);
        if (attr != null && attr.getModifier(PA_AS_ID) != null) {
            attr.removeModifier(PA_AS_ID);
        }
    }

    private static void applyWarGodTenacity(ServerPlayer player) {
        var attr = player.getAttribute(ModAttributes.TENACITY);
        if (attr != null && attr.getModifier(UB_TENACITY_ID) == null) {
            attr.addTransientModifier(new AttributeModifier(UB_TENACITY_ID, WarBladeSkill.TENACITY_BONUS,
                    AttributeModifier.Operation.ADD_VALUE));
        }
    }

    private static void removeWarGodTenacity(ServerPlayer player) {
        var attr = player.getAttribute(ModAttributes.TENACITY);
        if (attr != null && attr.getModifier(UB_TENACITY_ID) != null) {
            attr.removeModifier(UB_TENACITY_ID);
        }
    }

    private static void stripSlows(ServerPlayer player, PlayerData data) {
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            for (var mod : new ArrayList<>(speed.getModifiers())) {
                if (mod.amount() < 0 && mod.id().getPath().startsWith("ability_slow_")) {
                    speed.removeModifier(mod.id());
                }
            }
        }
        if (data.getBuff("g1_root") == 0 && data.getBuff("g1_stun") == 0) {
            player.removeEffect(MobEffects.SLOWNESS);
        }
    }

    /**
     * 服务端承伤回调（覆盖护盾吸收与生命扣除两条路径）：
     * - 来自敌方英雄的伤害按 1% 最大生命 +2.5 势蓄势（E-A 架势翻倍、P-B 残血增益）；
     * - 非护盾生命受击且血线 ≤40% 时触发 P-B 不屈护盾与回复。
     */
    public static void onDamageTaken(ServerPlayer victim, Entity attacker, float amount, boolean fromShield) {
        if (victim == null || amount <= 0.0f || !isChixiao(victim) || !AbilityRuntime.valid(victim)) return;
        if (isBracing(victim) && attacker instanceof LivingEntity living && SkillTargets.enemy(victim, living)) {
            markBraceHit(victim);
        }
        if (attacker instanceof LivingEntity living && isEnemyHero(victim, living)) {
            float maxHp = Math.max(1.0f, victim.getMaxHealth());
            double percentHp = (amount / maxHp) * 100.0;
            double gain = percentHp * DAMAGE_TAKEN_VALOR_PER_PERCENT_HP;
            if (isBracing(victim)) {
                gain *= CrimsonParrySkill.BRACE_VALOR_MULTIPLIER;
            }
            if (hasSelectedPassive(victim, UnbrokenWillSkill.class)) {
                float hpBefore = fromShield ? victim.getHealth() : Math.min(maxHp, victim.getHealth() + amount);
                double missingRatio = Math.clamp((maxHp - hpBefore) / maxHp, 0.0, 1.0);
                gain *= 1.0 + (missingRatio / 0.10) * UnbrokenWillSkill.VALOR_BONUS_PER_10_MISSING;
            }
            addValor(victim, gain, true);
        }
        if (!fromShield && victim.isAlive()
                && victim.getHealth() <= victim.getMaxHealth() * UnbrokenWillSkill.DROP_HEALTH_RATIO) {
            UnbrokenWillSkill.onLowHealthDamage(victim);
        }
    }

    /**
     * 服务端有效命中回调：
     * - 普攻命中敌方英雄：普通 +8 势（U-B 横劈已单独授予 +15 势，不重复叠加）；
     * - 主动技能直接命中敌方英雄：非 Q/W 且非泄势技能每次施法 +12 势（Q/W 走各自专属蓄势，E-A/E-B/U-A 只泄势不自反蓄）。
     */
    public static void onOutgoingHit(ServerPlayer attacker, LivingEntity target, float damage,
                                     boolean basic, String skillId, boolean direct) {
        if (!direct || damage <= 0.0f || !isChixiao(attacker) || !isEnemyHero(attacker, target)) return;
        State s = state(attacker);
        long now = attacker.level().getGameTime();
        markCombat(attacker);
        if (basic) {
            var direction = target.position().subtract(attacker.position()).multiply(1, 0, 1).normalize();
            var contact = target.position().add(0, target.getBbHeight() * .55, 0)
                    .subtract(direction.scale(target.getBbWidth() * .5 + .06));
            AbilityVisuals.targeted(attacker, new AbilityVfxPayload(attacker.getId(), -1, 8, 0,
                    AbilityVfxGeometry.BURST, contact, contact.add(direction), .7f,
                    WarVfxGeometry.BASIC_CONTACT, 5, now, false), target);
            if (s.lastUbCleaveTick == now) return;
            addValor(attacker, BASIC_HERO_VALOR, true);
            return;
        }
        if (skillId == null || skillId.isEmpty()) return;
        // Q/W own dedicated hero-hit valor gains; E-A/E-B/U-A are venting spenders and never self-refill on impact.
        if (skillId.equals("g2_chixiao_n1") || skillId.equals("g2_chixiao_n2")
                || skillId.equals("g2_chixiao_ma") || skillId.equals("g2_chixiao_mb")
                || skillId.equals("g2_chixiao_ua")) {
            return;
        }
        int castId = AbilityRuntime.sourceCast();
        if (castId != 0 && s.lastSkillValorCastId == castId) return;
        s.lastSkillValorCastId = castId;
        addValor(attacker, SKILL_HERO_VALOR, true);
    }

    public static boolean hasSelectedPassive(ServerPlayer player, Class<?> passiveClass) {
        if (!isChixiao(player)) return false;
        PlayerData data = PlayerDataProvider.get(player);
        var passive = FirstGroupSkills.selected("chixiao", 0, data.getSkillLevels());
        return passive != null && passiveClass.isInstance(passive) && data.skillLevel(passive.getId()) > 0;
    }

    public static void tick(ServerPlayer player) {
        if (!isChixiao(player)) {
            if (STATES.containsKey(player.getUUID())) clear(player);
            return;
        }
        State s = state(player);
        long now = player.level().getGameTime();
        PlayerData data = PlayerDataProvider.get(player);

        // Out-of-combat decay: after 80 ticks (4s) without hero combat, -1.5 every 2 ticks (-15/s).
        if (s.valor > 0.0 && now - s.lastCombatTick >= DECAY_DELAY_TICKS) {
            long decayStart = s.lastCombatTick + DECAY_DELAY_TICKS;
            if (s.lastDecayTick < decayStart) {
                s.lastDecayTick = decayStart;
            }
            if (now - s.lastDecayTick >= DECAY_INTERVAL_TICKS) {
                long steps = (now - s.lastDecayTick) / DECAY_INTERVAL_TICKS;
                s.valor = Math.max(0.0, s.valor - steps * DECAY_PER_STEP);
                s.lastDecayTick += steps * DECAY_INTERVAL_TICKS;
            }
        }

        if (s.paAsUntil > 0 && now >= s.paAsUntil) {
            s.paAsUntil = 0;
            removePaAttackSpeed(player);
            data.setBuff(BUFF_PA_BURST, 0);
        }
        if (s.lastVentUntil > 0 && now >= s.lastVentUntil) {
            s.lastVentUntil = 0;
            s.lastVentAmount = 0;
            s.lastVentRetained = 0;
        }

        if (s.warGodUntil > 0) {
            if (now >= s.warGodUntil) {
                s.warGodUntil = 0;
                s.ubCleaves = 0;
                removeWarGodTenacity(player);
                data.setBuff(BUFF_UB_FORM, 0);
            } else {
                applyWarGodTenacity(player);
                stripSlows(player, data);
            }
        }

        if (s.uaRecastUntil > 0 && now >= s.uaRecastUntil) {
            s.uaRecastUntil = 0;
            s.uaRefreshesUsed = 0;
            data.setBuff(BUFF_UA_RECAST, 0);
        }

        if (!s.sunderTargets.isEmpty()) {
            s.sunderTargets.values().removeIf(until -> now >= until);
        }
        if (!s.uaMarkedHeroes.isEmpty()) {
            s.uaMarkedHeroes.values().removeIf(until -> now > until);
        }

        if (toInt(s.valor) >= MAX_VALOR && now % 6 == 0) {
            var cast = AbilityRuntime.context(player, FirstGroupSkills.node("chixiao", 0));
            AbilityVisuals.following(cast, AbilityVfxGeometry.SHIELD, player, .55, WarVfxGeometry.VALOR_DUST, 6);
        }

        sync(player, s);
    }

    private static void sync(ServerPlayer player, State s) {
        sync(player, s, false);
    }

    private static void sync(ServerPlayer player, State s, boolean force) {
        PlayerData data = PlayerDataProvider.get(player);
        long now = player.level().getGameTime();
        int v = toInt(s.valor);
        int st = stateOf(v);
        int cleaves = s.warGodUntil > now ? Math.max(0, s.ubCleaves) : 0;
        int lastVent = s.lastVentUntil > now ? s.lastVentAmount : 0;
        int lastRetained = s.lastVentUntil > now ? s.lastVentRetained : 0;
        int paBurst = s.paAsUntil > now ? (int) Math.min(Integer.MAX_VALUE, s.paAsUntil - now) : 0;
        int pbShieldVal = (int) Math.ceil(pbShield(player));
        int maShieldVal = (int) Math.ceil(maShield(player));
        int ubShieldVal = (int) Math.ceil(ubShield(player));
        boolean changed = force || v != s.syncedValor || st != s.syncedState || cleaves != s.syncedCleaves
                || lastVent != s.syncedLastVent || lastRetained != s.syncedLastRetained
                || (paBurst == 0) != (s.syncedPaBurst == 0)
                || pbShieldVal != s.syncedPbShield || maShieldVal != s.syncedMaShield || ubShieldVal != s.syncedUbShield;
        data.setBuff(COUNTER_VALOR, v);
        data.setBuff(COUNTER_VALOR_STATE, st);
        data.setBuff(COUNTER_UB_CLEAVES, cleaves);
        data.setBuff(COUNTER_LAST_VENT, lastVent);
        data.setBuff(COUNTER_LAST_RETAINED, lastRetained);
        data.setBuff(BUFF_PA_BURST, paBurst);
        data.setBuff(COUNTER_PB_SHIELD, pbShieldVal);
        data.setBuff(COUNTER_MA_SHIELD, maShieldVal);
        data.setBuff(COUNTER_UB_SHIELD, ubShieldVal);
        s.syncedValor = v;
        s.syncedState = st;
        s.syncedCleaves = cleaves;
        s.syncedLastVent = lastVent;
        s.syncedLastRetained = lastRetained;
        s.syncedPaBurst = paBurst;
        s.syncedPbShield = pbShieldVal;
        s.syncedMaShield = maShieldVal;
        s.syncedUbShield = ubShieldVal;
        if (changed) {
            PlayerDataProvider.syncToClient(player);
        }
    }

    public static void clear(ServerPlayer player) {
        if (player == null) return;
        STATES.remove(player.getUUID());
        removePaAttackSpeed(player);
        removeWarGodTenacity(player);
        PlayerData data = PlayerDataProvider.get(player);
        if (data != null) {
            data.setBuff(COUNTER_VALOR, 0);
            data.setBuff(COUNTER_VALOR_STATE, 0);
            data.setBuff(COUNTER_UB_CLEAVES, 0);
            data.setBuff(COUNTER_LAST_VENT, 0);
            data.setBuff(COUNTER_LAST_RETAINED, 0);
            data.setBuff(COUNTER_PB_SHIELD, 0);
            data.setBuff(COUNTER_MA_SHIELD, 0);
            data.setBuff(COUNTER_UB_SHIELD, 0);
            data.setBuff(BUFF_UA_RECAST, 0);
            data.setBuff(BUFF_PA_BURST, 0);
            data.setBuff(BUFF_PB_CD, 0);
            data.setBuff(BUFF_UB_FORM, 0);
        }
    }

    public static void clearAll() {
        STATES.clear();
    }
}
