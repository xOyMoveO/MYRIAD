package com.myriad.character.skills.keheng;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.SkillChargeSystem;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.character.skills.shuo.ShuoCombat;
import com.myriad.character.skills.yike.PrismaticBeam;
import com.myriad.combat.SkillTargets;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.arena.JiarenManager;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** 刻衡核心战场机制：窃时（Time Theft）冷却返还、破招双倍时痕与悬停弹体擦身判定。 */
public final class TimeTheft {
    public static final int HERO_THEFT_ICD_TICKS = 10;
    public static final int MARK_WINDOW_TICKS = 100;
    public static final int MAX_MARKS = 3;
    public static final int W_COOLDOWN_REFUND_TICKS = 30;
    public static final int Q_COOLDOWN_REFUND_TICKS = 15;
    public static final double GRAZE_RADIUS = 1.8;
    public static final int PA_HASTE_TICKS = 40;
    public static final float PA_HASTE_PERCENT = 0.15f;
    public static final int THEFT_FX_TICKS = 40;

    private static final String SKILL_PA = "keheng_kehen";
    private static final String SKILL_Q = "keheng_chizhen";
    private static final String SKILL_W = "keheng_cuopaibu";

    private static final class MarkState {
        int stacks;
        long until;
    }

    private static final class PlayerState {
        final Map<UUID, Long> heroTheftReadyAt = new HashMap<>();
        final Map<UUID, MarkState> marks = new HashMap<>();
        final Map<UUID, Integer> lastMarkCastId = new HashMap<>();
        UUID lastTarget;
        long grazePrimedUntil;
    }

    private static final Map<UUID, PlayerState> STATES = new HashMap<>();

    private TimeTheft() {}

    private static PlayerState state(ServerPlayer keheng) {
        return STATES.computeIfAbsent(keheng.getUUID(), ignored -> new PlayerState());
    }

    private static boolean hasPassiveA(ServerPlayer keheng) {
        return PlayerDataProvider.get(keheng).skillLevel(SKILL_PA) > 0;
    }

    public static boolean isHero(LivingEntity target) {
        return target instanceof ServerPlayer || JiarenManager.isJiaren(target.getUUID());
    }

    /** 破招判定：敌方英雄正处于被缓时的蓄势、引导或自主位移行动中。 */
    public static boolean isCounterAction(LivingEntity target) {
        if (!(target instanceof ServerPlayer sp)) return false;
        return AbilityRuntime.winding(sp) != null
                || AbilityRuntime.channeling(sp)
                || SkillChargeSystem.active(sp)
                || AbilityRuntime.moving(sp)
                || PlayerDataProvider.get(sp).getBuff("g1_channel") > 0
                || ShuoCombat.blocked(sp)
                || LuoxiaBow.drawing(sp)
                || PrismaticBeam.active(sp);
    }

    /** 直接普攻或主动技能有效命中敌方英雄时结算窃时与时痕叠层。 */
    public static void onDirectHit(AbilityRuntime.Hit hit) {
        ServerPlayer keheng = hit.player();
        LivingEntity target = hit.target();
        if (keheng == null || target == null || keheng.level().isClientSide()) return;
        PlayerData data = PlayerDataProvider.get(keheng);
        if (!"keheng".equals(data.getCharacterId())) return;
        if (!hit.direct() || !isHero(target) || !SkillTargets.enemy(keheng, target)) return;
        if (!hit.basic() && (hit.skillId().isEmpty() || AbilityRuntime.sourceCast() == 0)) return;

        long now = DuelClock.now(keheng);
        PlayerState st = state(keheng);
        int marksToAdd = 0;
        boolean triggeredTheft = false;

        if (KehengTimeFields.isActorSlowedBy(keheng, target, now)
                && now >= st.heroTheftReadyAt.getOrDefault(target.getUUID(), Long.MIN_VALUE)) {
            st.heroTheftReadyAt.put(target.getUUID(), now + HERO_THEFT_ICD_TICKS);
            marksToAdd += isCounterAction(target) ? 2 : 1;
            triggeredTheft = true;
        }

        if (hasPassiveA(keheng) && now < st.grazePrimedUntil) {
            st.grazePrimedUntil = 0;
            data.setBuff("g1_keheng_graze_mark", 0);
            marksToAdd += 1;
        }

        if (triggeredTheft) {
            onTheftTriggered(keheng, target.getBoundingBox().getCenter(), now);
        }
        if (marksToAdd > 0) {
            state(keheng).lastMarkCastId.put(target.getUUID(), AbilityRuntime.sourceCast());
            addMarks(keheng, target, marksToAdd, now);
        }
    }

    /** E-A「迟界」开阵瞬间为域内敌方英雄施加 1 层时痕（若同一施法已在窃时阶段加过层数则不重复叠加）。 */
    public static void onBoundaryOpenHit(AbilityRuntime.Cast cast, LivingEntity target, long now) {
        if (cast == null || target == null || !isHero(target) || !SkillTargets.enemy(cast.player, target)) return;
        PlayerState st = state(cast.player);
        Integer lastCast = st.lastMarkCastId.get(target.getUUID());
        if (lastCast != null && lastCast == cast.castId()) return;
        st.lastMarkCastId.put(target.getUUID(), cast.castId());
        addMarks(cast.player, target, 1, now);
    }

    /** 主动技能（如 Q 命中域内目标）尝试触发 1 次英雄窃时；已受 ICD 保护时不会重复叠加。 */
    public static boolean tryHeroTimeTheft(ServerPlayer keheng, LivingEntity target, long now) {
        return tryHeroTimeTheft(keheng, target, now, true, false);
    }

    /** 主动技能在受缓时目标上触发 1 次英雄窃时（可选是否附带叠层；例如 R-B 处决仅触发回转与续盾而不重复挂层）。 */
    public static boolean tryHeroTimeTheft(ServerPlayer keheng, LivingEntity target, long now,
            boolean addMarksOnTheft, boolean bypassSlowCheck) {
        if (keheng == null || target == null || !isHero(target) || !SkillTargets.enemy(keheng, target)) return false;
        if (!bypassSlowCheck && !KehengTimeFields.isActorSlowedBy(keheng, target, now)) return false;
        PlayerState st = state(keheng);
        if (now < st.heroTheftReadyAt.getOrDefault(target.getUUID(), Long.MIN_VALUE)) return false;
        st.heroTheftReadyAt.put(target.getUUID(), now + HERO_THEFT_ICD_TICKS);
        int stacks = isCounterAction(target) ? 2 : 1;
        onTheftTriggered(keheng, target.getBoundingBox().getCenter(), now);
        if (addMarksOnTheft) addMarks(keheng, target, stacks, now);
        return true;
    }

    /** W「错拍步」冲刺擦过被己方缓时的敌方独立弹体（每弹每刻衡限 1 次）。 */
    public static boolean onProjectileGraze(ServerPlayer keheng, UUID flightId, Vec3 projPos, long now) {
        return onProjectileGraze(keheng, flightId, projPos, Vec3.ZERO, now);
    }

    /** W「错拍步」冲刺擦过被己方缓时的敌方独立弹体（带弹体飞行方向，用于贴刃短鸣与擦弹拖光）。 */
    public static boolean onProjectileGraze(ServerPlayer keheng, UUID flightId, Vec3 projPos, Vec3 projDir, long now) {
        if (keheng == null || flightId == null || !AbilityRuntime.markProjectileGrazed(flightId, keheng.getUUID())) {
            return false;
        }
        PlayerState st = state(keheng);
        PlayerData data = PlayerDataProvider.get(keheng);
        VanillaMeleeAttack.resetAttackRecovery(keheng);
        if (hasPassiveA(keheng)) {
            st.grazePrimedUntil = now + MARK_WINDOW_TICKS;
            data.setBuff("g1_keheng_graze_mark", MARK_WINDOW_TICKS);
        }
        onTheftTriggered(keheng, projPos, now);
        var wSkill = FirstGroupSkills.node("keheng", 3);
        if (wSkill != null) {
            KehengVisuals.graze(AbilityRuntime.context(keheng, wSkill), projPos, projDir);
        }
        KehengAudio.playAt(keheng.level(), projPos, "hit", 0.36f, 1.85f);
        return true;
    }

    private static void onTheftTriggered(ServerPlayer keheng, Vec3 fxAt, long now) {
        refundCooldowns(keheng);
        PlayerDataProvider.get(keheng).setBuff("g1_keheng_theft_fx", THEFT_FX_TICKS);
        ConstantStepSkill.onTimeTheft(keheng);
        PlayerDataProvider.syncToClient(keheng);
    }

    public static void refundCooldowns(ServerPlayer keheng) {
        PlayerData data = PlayerDataProvider.get(keheng);
        int wCd = data.getCooldown(SKILL_W);
        if (wCd > 0) data.setCooldown(SKILL_W, Math.max(0, wCd - W_COOLDOWN_REFUND_TICKS));
        int qCd = data.getCooldown(SKILL_Q);
        if (qCd > 0) data.setCooldown(SKILL_Q, Math.max(0, qCd - Q_COOLDOWN_REFUND_TICKS));
    }

    /** 为目标敌方英雄叠加指定层数的时痕（上限 3 层，持续 5 秒；选定 P-A 且满 3 层时立即引爆）。 */
    public static void addMarks(ServerPlayer keheng, LivingEntity target, int count, long now) {
        if (keheng == null || target == null || count <= 0 || !isHero(target) || !SkillTargets.enemy(keheng, target)) return;
        PlayerState st = state(keheng);
        MarkState m = st.marks.computeIfAbsent(target.getUUID(), ignored -> new MarkState());
        if (now >= m.until) m.stacks = 0;
        m.stacks = Math.min(MAX_MARKS, m.stacks + count);
        m.until = now + MARK_WINDOW_TICKS;
        st.lastTarget = target.getUUID();

        var passive = FirstGroupSkills.node("keheng", 0);
        var c = AbilityRuntime.context(keheng, passive);
        KehengVisuals.mark(c, target, m.stacks, m.until - now);

        if (m.stacks >= MAX_MARKS && hasPassiveA(keheng)) {
            m.stacks = 0;
            m.until = 0;
            EngravedEchoSkill.detonate(keheng, target);
        }
        syncHudMarks(keheng, now);
    }

    public static int marks(ServerPlayer keheng, LivingEntity target, long now) {
        if (keheng == null || target == null) return 0;
        PlayerState st = STATES.get(keheng.getUUID());
        if (st == null) return 0;
        MarkState m = st.marks.get(target.getUUID());
        if (m == null || now >= m.until) return 0;
        return m.stacks;
    }

    public static int consumeMarks(ServerPlayer keheng, LivingEntity target, long now) {
        if (keheng == null || target == null) return 0;
        PlayerState st = STATES.get(keheng.getUUID());
        if (st == null) return 0;
        MarkState m = st.marks.get(target.getUUID());
        if (m == null || now >= m.until || m.stacks <= 0) return 0;
        int consumed = m.stacks;
        m.stacks = 0;
        m.until = 0;
        syncHudMarks(keheng, now);
        return consumed;
    }

    public static void tick(ServerPlayer keheng, long now) {
        if (!"keheng".equals(PlayerDataProvider.get(keheng).getCharacterId())) return;
        PlayerData data = PlayerDataProvider.get(keheng);
        PlayerState st = STATES.get(keheng.getUUID());
        if (st != null) {
            if (st.grazePrimedUntil > 0 && now >= st.grazePrimedUntil) {
                st.grazePrimedUntil = 0;
                data.setBuff("g1_keheng_graze_mark", 0);
            }
            if (!st.marks.isEmpty()) {
                var passive = FirstGroupSkills.node("keheng", 0);
                var c = AbilityRuntime.context(keheng, passive);
                var it = st.marks.entrySet().iterator();
                while (it.hasNext()) {
                    var entry = it.next();
                    MarkState m = entry.getValue();
                    if (m.stacks <= 0 || now >= m.until) {
                        it.remove();
                        continue;
                    }
                    if (now % 3 == 0 && keheng.level().getEntity(entry.getKey()) instanceof LivingEntity target && target.isAlive()) {
                        KehengVisuals.mark(c, target, m.stacks, m.until - now);
                    }
                }
            }
        }
        syncHudMarks(keheng, now);
        int captured = KehengTimeFields.activeCapturedProjectileCount(keheng, now);
        int prevCaptured = data.getDirectBuff("g1_keheng_captured");
        if (prevCaptured != captured) {
            data.setBuff("g1_keheng_captured", captured);
            if (keheng.connection != null) PlayerDataProvider.syncToClient(keheng);
        }
        if (captured > 0 && now % 3 == 0) {
            var q = FirstGroupSkills.node("keheng", 2);
            if (q != null) {
                var c = AbilityRuntime.context(keheng, q);
                for (var proj : KehengTimeFields.slowedEnemyProjectiles(keheng, now)) {
                    KehengVisuals.hoverRing(c, proj.position(), proj.direction());
                }
            }
        }
    }

    private static void syncHudMarks(ServerPlayer keheng, long now) {
        PlayerData data = PlayerDataProvider.get(keheng);
        PlayerState st = STATES.get(keheng.getUUID());
        MarkState m = st == null || st.lastTarget == null ? null : st.marks.get(st.lastTarget);
        int stacks = (m == null || now >= m.until) ? 0 : m.stacks;
        int window = m == null ? 0 : (int) Math.max(0, m.until - now);
        boolean changed = data.getDirectBuff("g1_keheng_marks") != stacks
                || Math.abs(data.getDirectBuff("g1_keheng_mark_window") - window) > 2;
        data.setBuff("g1_keheng_marks", stacks);
        data.setBuff("g1_keheng_mark_window", window);
        if (changed && keheng.connection != null) {
            PlayerDataProvider.syncToClient(keheng);
        }
    }

    public static void clear(ServerPlayer keheng) {
        if (keheng == null) return;
        STATES.remove(keheng.getUUID());
        PlayerData data = PlayerDataProvider.get(keheng);
        if (data != null) {
            data.setBuff("g1_keheng_marks", 0);
            data.setBuff("g1_keheng_mark_window", 0);
            data.setBuff("g1_keheng_captured", 0);
            data.setBuff("g1_keheng_theft_fx", 0);
            data.setBuff("g1_keheng_haste", 0);
            data.setBuff("g1_keheng_graze_mark", 0);
            data.setBuff("g1_keheng_step_cd", 0);
        }
    }

    public static void clearAll() {
        STATES.clear();
    }
}
