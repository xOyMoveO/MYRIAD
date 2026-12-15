package com.myriad.character.skills.rivet;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.Skill;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 铆钉 0.15 秒（3 tick）单槽最新输入缓冲。
 *
 * <p>窗口内仅保留最新一条合法输入，覆盖 W→E、E→Q、松索→R、普攻→Q 与蓄力→强化普攻；
 * 真正执行时由服务端重验控制、冷却、资源、目标与通用施法间隔，避免重复提交或过期误放。
 */
public final class RivetInputBuffer {
    public static final int WINDOW_TICKS = 3;

    public enum Kind {
        DEPLOY_W,
        RECLAIM_W,
        Q_CHARGE,
        Q_TAP,
        CAST_E,
        CAST_R,
        BASIC_FOLLOWUP
    }

    public record Entry(Kind kind, long createdAt, long expiresAt, float yawOffsetDeg) {}

    /** 纯逻辑单槽缓冲状态机（供服务端与 GameTest 共享校验）。 */
    public static final class Window {
        private Entry current;

        public Entry peek(long now) {
            if (current != null && (now > current.expiresAt() || now < current.createdAt())) {
                current = null;
            }
            return current;
        }

        public boolean pending(long now) {
            return peek(now) != null;
        }

        public void offer(long now, Kind kind, float yawOffsetDeg) {
            if (kind == null) return;
            current = new Entry(kind, now, now + WINDOW_TICKS, RivetInputState.normalizeDeg(yawOffsetDeg));
        }

        /** 玩家在缓冲 Q 蓄压期间松开按键时，转为快按 Q（保持原过期时刻不延长）。 */
        public boolean upgradeQChargeToTap(long now) {
            Entry e = peek(now);
            if (e == null || e.kind() != Kind.Q_CHARGE) return false;
            current = new Entry(Kind.Q_TAP, e.createdAt(), e.expiresAt(), 0f);
            return true;
        }

        public Entry consume(long now) {
            Entry e = peek(now);
            current = null;
            return e;
        }

        public void clear() {
            current = null;
        }
    }

    private static final Map<UUID, Window> WINDOWS = new HashMap<>();
    private static final ThreadLocal<Boolean> REPLAYING = ThreadLocal.withInitial(() -> false);

    private RivetInputBuffer() {}

    private static Window window(ServerPlayer player) {
        return WINDOWS.computeIfAbsent(player.getUUID(), ignored -> new Window());
    }

    public static boolean isReplaying() {
        return Boolean.TRUE.equals(REPLAYING.get());
    }

    public static Entry peek(ServerPlayer player) {
        if (player == null) return null;
        Window w = WINDOWS.get(player.getUUID());
        return w == null ? null : w.peek(player.level().getGameTime());
    }

    private static boolean controlled(ServerPlayer player, PlayerData data) {
        return data.getBuff("g1_stun") > 0 || SilenceSystem.isSilenced(player);
    }

    private static boolean canBufferSkill(ServerPlayer player, PlayerData data, AbilitySkill skill) {
        if (player == null || data == null || skill == null) return false;
        if (!"rivet".equals(data.getCharacterId()) || !AbilityRuntime.valid(player)) return false;
        if (controlled(player, data)) return false;
        boolean training = TrainingMode.isEnabled(player);
        int rank = data.skillLevel(skill.getId());
        if (!training && rank <= 0 && !skill.baseAvailable()) return false;
        boolean noCd = TrainingMode.isNoCooldown(player);
        if (!noCd && data.getCooldown(skill.getId()) > WINDOW_TICKS) return false;
        boolean noMana = TrainingMode.isNoMana(player);
        boolean freePrep = skill.index() == 3 && com.myriad.game.GameManager.get() != null
                && com.myriad.game.GameManager.get().preparationFor(player);
        if (!noMana && !freePrep && data.getMana() < skill.manaCost(Math.max(1, rank))) return false;
        return true;
    }

    private static AbilitySkill resolveRivetSkill(PlayerData data, int slot) {
        Skill s = FirstGroupSkills.resolve(CharacterType.RIVET, slot, data.getSkillLevels());
        return s instanceof AbilitySkill ability ? ability : null;
    }

    public static boolean handleDeployW(ServerPlayer player, float yawOffsetDeg) {
        if (player == null) return false;
        if (TacticalAnchor.deployWithRotation(player, yawOffsetDeg)) {
            clear(player);
            return true;
        }
        if (isReplaying()) return false;
        PlayerData data = PlayerDataProvider.get(player);
        AbilitySkill w = resolveRivetSkill(data, CharacterType.SLOT_W);
        if (canBufferSkill(player, data, w) && isShortTransition(player, w)) {
            window(player).offer(player.level().getGameTime(), Kind.DEPLOY_W, yawOffsetDeg);
        }
        return false;
    }

    public static boolean handleReclaimW(ServerPlayer player) {
        if (player == null) return false;
        if (TacticalAnchor.startReclaim(player)) {
            clear(player);
            return true;
        }
        if (isReplaying()) return false;
        PlayerData data = PlayerDataProvider.get(player);
        if ("rivet".equals(data.getCharacterId()) && AbilityRuntime.valid(player)
                && !controlled(player, data) && TacticalAnchor.anchor(player) != null) {
            window(player).offer(player.level().getGameTime(), Kind.RECLAIM_W, 0f);
        }
        return false;
    }

    public static boolean handleQStart(ServerPlayer player) {
        if (player == null) return false;
        int beforeToken = AbilityRuntime.castToken(player);
        if (RivetInertia.hasInertia(player)) {
            SkillSystem.cast(player, CharacterType.SLOT_Q);
            if (AbilityRuntime.castToken(player) != beforeToken) {
                clear(player);
                return true;
            }
            if (!isReplaying()) {
                PlayerData data = PlayerDataProvider.get(player);
                AbilitySkill q = resolveRivetSkill(data, CharacterType.SLOT_Q);
                if (canBufferSkill(player, data, q) && isShortTransition(player, q)) {
                    window(player).offer(player.level().getGameTime(), Kind.Q_TAP, 0f);
                }
            }
            return false;
        }
        if (ImpactHammer.startCharge(player)) {
            clear(player);
            return true;
        }
        if (isReplaying()) return false;
        PlayerData data = PlayerDataProvider.get(player);
        AbilitySkill q = resolveRivetSkill(data, CharacterType.SLOT_Q);
        if (canBufferSkill(player, data, q) && isShortTransition(player, q)) {
            window(player).offer(player.level().getGameTime(), Kind.Q_CHARGE, 0f);
        }
        return false;
    }

    public static boolean handleQRelease(ServerPlayer player) {
        if (player == null) return false;
        if (ImpactHammer.releaseCharge(player)) {
            return true;
        }
        Window w = WINDOWS.get(player.getUUID());
        if (w != null) {
            return w.upgradeQChargeToTap(player.level().getGameTime());
        }
        return false;
    }

    /** 供 SkillSystem.cast 在铆钉槽位施法未立刻提交时尝试写入 0.15 秒缓冲。 */
    public static void onSlotCastAttempt(ServerPlayer player, int slot, int beforeToken, boolean wasTowing) {
        if (player == null || isReplaying()) return;
        boolean succeeded = AbilityRuntime.castToken(player) != beforeToken
                || (slot == CharacterType.SLOT_E && wasTowing && !RivetInertia.isTowing(player));
        if (succeeded) {
            // A charge->empowered-basic follow-up deliberately survives the Q release cast.
            Entry pending = peek(player);
            if (!(slot == CharacterType.SLOT_Q && pending != null && pending.kind() == Kind.BASIC_FOLLOWUP)) {
                clear(player);
            }
            return;
        }
        PlayerData data = PlayerDataProvider.get(player);
        if (!"rivet".equals(data.getCharacterId())) return;
        AbilitySkill skill = resolveRivetSkill(data, slot);
        if (!canBufferSkill(player, data, skill) || !isShortTransition(player, skill)) return;
        Kind kind = switch (slot) {
            case CharacterType.SLOT_Q -> Kind.Q_TAP;
            case CharacterType.SLOT_E -> Kind.CAST_E;
            case CharacterType.SLOT_R -> Kind.CAST_R;
            default -> null;
        };
        if (kind != null) {
            window(player).offer(player.level().getGameTime(), kind, 0f);
        }
    }

    /** 记录服务端视角下的蓄力→强化普攻缓冲（与客户端 0.15s 缓冲保持统一契约）。 */
    public static void offerBasicFollowup(ServerPlayer player) {
        if (player == null) return;
        PlayerData data = PlayerDataProvider.get(player);
        if (!"rivet".equals(data.getCharacterId()) || !AbilityRuntime.valid(player) || controlled(player, data)) return;
        window(player).offer(player.level().getGameTime(), Kind.BASIC_FOLLOWUP, 0f);
    }

    public static boolean consumeBasicFollowupIfReady(ServerPlayer player) {
        if (player == null) return false;
        Window w = WINDOWS.get(player.getUUID());
        if (w == null) return false;
        long now = player.level().getGameTime();
        Entry e = w.peek(now);
        if (e == null || e.kind() != Kind.BASIC_FOLLOWUP) return false;
        PlayerData data = PlayerDataProvider.get(player);
        if (!"rivet".equals(data.getCharacterId()) || !AbilityRuntime.valid(player) || controlled(player, data)) {
            w.clear();
            return false;
        }
        if (ImpactHammer.isCharging(player) || data.getBuff(ImpactHammer.BUFF_Q_CHARGE) > 0
                || !AbilityRuntime.preparingSkill(player).isEmpty()
                || AbilityRuntime.channeling(player)
                || com.myriad.character.ability.SkillChargeSystem.active(player)
                || !com.myriad.combat.BasicAttackSystem.canAttackNow(player, data)) return false;
        if (player.getAttackStrengthScale(0.5f) < 1.0f) return false;
        w.consume(now);
        return true;
    }

    private static boolean isShortTransition(ServerPlayer player, AbilitySkill skill) {
        PlayerData data = PlayerDataProvider.get(player);
        if (AbilityRuntime.inputRecoveryRemaining(player, skill) > 0) return true;
        int cd = TrainingMode.isNoCooldown(player) ? 0 : data.getCooldown(skill.getId());
        if (cd > 0 && cd <= WINDOW_TICKS) return true;
        if (!AbilityRuntime.preparingSkill(player).isEmpty()) return true;
        if (AbilityRuntime.moving(player)) return true;
        if (TacticalAnchor.isReclaiming(player)) return true;
        if (ImpactHammer.isCharging(player)) return true;
        if (player.getAttackStrengthScale(0.5f) < 1.0f) return true;
        return false;
    }

    public static void tick(ServerPlayer player) {
        if (player == null) return;
        Window w = WINDOWS.get(player.getUUID());
        if (w == null) return;
        long now = player.level().getGameTime();
        Entry e = w.peek(now);
        if (e == null) return;
        PlayerData data = PlayerDataProvider.get(player);
        if (!"rivet".equals(data.getCharacterId()) || !AbilityRuntime.valid(player) || controlled(player, data)) {
            w.clear();
            return;
        }
        if (e.kind() == Kind.BASIC_FOLLOWUP) {
            if (!consumeBasicFollowupIfReady(player)) return;
            var target = findBasicFollowupTarget(player);
            REPLAYING.set(true);
            try {
                if (target != null) player.attack(target);
                else player.resetAttackStrengthTicker();
                player.swing(net.minecraft.world.InteractionHand.MAIN_HAND,
                        player.getMainHandItem().getAttackAnimation(), true);
            } finally {
                REPLAYING.set(false);
            }
            return;
        }
        if (!readyToReplay(player, data, e)) return;

        // 先消费再执行，严格保证零重复提交。
        Entry consumed = w.consume(now);
        if (consumed == null) return;
        REPLAYING.set(true);
        try {
            switch (consumed.kind()) {
                case DEPLOY_W -> TacticalAnchor.deployWithRotation(player, consumed.yawOffsetDeg());
                case RECLAIM_W -> TacticalAnchor.startReclaim(player);
                case Q_CHARGE -> ImpactHammer.startCharge(player);
                case Q_TAP -> SkillSystem.cast(player, CharacterType.SLOT_Q);
                case CAST_E -> SkillSystem.cast(player, CharacterType.SLOT_E);
                case CAST_R -> SkillSystem.cast(player, CharacterType.SLOT_R);
                case BASIC_FOLLOWUP -> {}
            }
        } finally {
            REPLAYING.set(false);
        }
    }

    /** Server-authoritative aim pick along the view ray and melee interaction range, blocked by solid blocks. */
    private static net.minecraft.world.entity.LivingEntity findBasicFollowupTarget(ServerPlayer player) {
        double reach = player.entityInteractionRange();
        if (!(reach > 0)) return null;
        net.minecraft.world.phys.Vec3 eye = player.getEyePosition();
        net.minecraft.world.phys.Vec3 look = player.getLookAngle();
        if (look.lengthSqr() < 1e-8) return null;
        net.minecraft.world.phys.Vec3 limit = eye.add(look.scale(reach));
        var blockHit = player.level().clip(new net.minecraft.world.level.ClipContext(eye, limit,
                net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE, player));
        net.minecraft.world.phys.Vec3 end = blockHit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK
                ? blockHit.getLocation() : limit;
        double distanceSqr = eye.distanceToSqr(end);
        if (distanceSqr < 1e-6) return null;
        var hit = net.minecraft.world.entity.projectile.ProjectileUtil.getEntityHitResult(player, eye, end,
                new net.minecraft.world.phys.AABB(eye, end).inflate(1.0),
                entity -> entity instanceof net.minecraft.world.entity.LivingEntity living
                        && living != player && living.isAlive() && !living.isSpectator()
                        && com.myriad.combat.SkillTargets.hostile(player, living)
                        && !(living instanceof net.minecraft.world.entity.player.Player other
                                && (other.isCreative() || other.isSpectator())),
                distanceSqr);
        if (hit == null || !(hit.getEntity() instanceof net.minecraft.world.entity.LivingEntity target)) return null;
        if (!player.isWithinEntityInteractionRange(target, 0) || !player.hasLineOfSight(target)) return null;
        return target;
    }

    private static boolean readyToReplay(ServerPlayer player, PlayerData data, Entry e) {
        if (e.kind() == Kind.RECLAIM_W) {
            var anchor = TacticalAnchor.anchor(player);
            if (anchor == null) return false;
            var b = anchor.barricade() ? RivetBarricades.active(player) : null;
            if (anchor.barricade() && (b == null
                    || player.level().getGameTime() - b.createdAt < TacticalAnchor.BARRICADE_RECLAIM_LOCK_TICKS)) {
                return false;
            }
            return !TacticalAnchor.isReclaiming(player) && TacticalAnchor.canSeeOwnDevice(player, anchor, b);
        }
        int slot = switch (e.kind()) {
            case DEPLOY_W -> CharacterType.SLOT_W;
            case Q_CHARGE, Q_TAP -> CharacterType.SLOT_Q;
            case CAST_E -> CharacterType.SLOT_E;
            case CAST_R -> CharacterType.SLOT_R;
            default -> -1;
        };
        if (slot < 0) return false;
        AbilitySkill skill = resolveRivetSkill(data, slot);
        if (skill == null) return false;
        if (AbilityRuntime.inputRecoveryRemaining(player, skill) > 0) return false;
        boolean training = TrainingMode.isEnabled(player);
        int rank = data.skillLevel(skill.getId());
        if (!training && rank <= 0 && !skill.baseAvailable()) return false;
        boolean noCd = TrainingMode.isNoCooldown(player);
        if (!noCd && data.getCooldown(skill.getId()) > 0) return false;
        boolean noMana = TrainingMode.isNoMana(player);
        boolean freePrep = skill.index() == 3 && com.myriad.game.GameManager.get() != null
                && com.myriad.game.GameManager.get().preparationFor(player);
        if (!noMana && !freePrep && data.getMana() < skill.manaCost(Math.max(1, rank))) return false;
        if (!AbilityRuntime.preparingSkill(player).isEmpty()) return false;
        if (e.kind() != Kind.Q_TAP && ImpactHammer.isCharging(player)) return false;
        var ctx = AbilityRuntime.context(player, skill);
        if (AbilityRuntime.moving(player) && !skill.canCastDuringMotion(ctx)) return false;
        if (e.kind() == Kind.CAST_E || e.kind() == Kind.CAST_R) {
            if (!skill.canRelease(ctx)) return false;
        }
        return true;
    }

    public static void clear(ServerPlayer player) {
        if (player == null) return;
        WINDOWS.remove(player.getUUID());
    }

    public static void clearAll() {
        WINDOWS.clear();
    }
}
