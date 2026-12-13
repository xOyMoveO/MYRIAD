package com.myriad.character.skills.cendu;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.SkillTargets;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * 渡卫·岑渡核心副资源「潮峰（Tide Crest, 0–3 层，持续 6 秒）」与架渡【必中矛尖窗口】、破潮【20% 破甲】。
 */
public final class CenduTideCrests {
    public static final int MAX_CRESTS = 3;
    public static final int CREST_DURATION_TICKS = 120;
    public static final int TIP_WINDOW_TICKS = 50;
    public static final int PB_ICD_TICKS = 40;
    public static final float PA_HASTE = 0.20f;
    public static final int PA_HASTE_TICKS = 40;
    public static final float PB_EMPOWERED_SHIELD_SCALE = 1.30f;
    public static final float SHRED_PERCENT = 0.20f;
    public static final int SHRED_TICKS = 60;
    public static final float TIP_BASIC_MULTIPLIER = 1.40f;

    public static final String COUNTER_CREST = "g1_cendu_crest";
    public static final String BUFF_CREST_TIME = "g1_cendu_crest_time";
    public static final String BUFF_TIP_WINDOW = "g1_cendu_tip_window";
    public static final String BUFF_PB_CD = "g1_cendu_pb_cd";
    public static final String BUFF_SHRED = "g1_cendu_shred";

    private static final Identifier SHRED_MODIFIER_ID =
            Identifier.fromNamespaceAndPath("myriad", "cendu_break_tide_shred");

    private static final class State {
        long lastPose = Long.MIN_VALUE;
        int crests;
        long crestUntil;
        long tipWindowUntil;
        long pbIcdUntil;
        long yieldBufferedAt = -1;
        long yieldCompletedAt = -1;
        int syncedCrests = -1;
        boolean syncedTipWindow;
        boolean syncedPbCd;
    }

    private record ShredEntry(UUID ownerId, LivingEntity target, ServerLevel level, long until) {}

    private static final Map<UUID, State> STATES = new HashMap<>();
    private static final Map<UUID, ShredEntry> SHREDS = new HashMap<>();

    private CenduTideCrests() {}

    public static boolean isCendu(ServerPlayer player) {
        if (player == null) return false;
        PlayerData data = PlayerDataProvider.get(player);
        return data != null && CenduRework.ID.equals(data.getCharacterId());
    }

    private static State state(ServerPlayer player) {
        return STATES.computeIfAbsent(player.getUUID(), ignored -> new State());
    }

    public static int crests(ServerPlayer player) {
        if (!isCendu(player)) return 0;
        State s = STATES.get(player.getUUID());
        if (s == null || s.crests <= 0) return 0;
        if (player.level().getGameTime() >= s.crestUntil) return 0;
        return Math.clamp(s.crests, 0, MAX_CRESTS);
    }

    public static boolean isFull(ServerPlayer player) {
        return crests(player) >= MAX_CRESTS;
    }

    public static boolean hasTipWindow(ServerPlayer player) {
        if (!isCendu(player)) return false;
        State s = STATES.get(player.getUUID());
        return s != null && player.level().getGameTime() < s.tipWindowUntil;
    }

    public static void add(ServerPlayer player, int amount) {
        if (!isCendu(player) || amount <= 0) return;
        State s = state(player);
        long now = player.level().getGameTime();
        if (s.crests > 0 && now >= s.crestUntil) s.crests = 0;
        s.crests = Math.clamp(s.crests + amount, 0, MAX_CRESTS);
        s.crestUntil = now + CREST_DURATION_TICKS;
        sync(player, s, now);
    }

    public static void refreshIfActive(ServerPlayer player) {
        if (!isCendu(player)) return;
        State s = STATES.get(player.getUUID());
        if (s == null || s.crests <= 0) return;
        long now = player.level().getGameTime();
        if (now >= s.crestUntil) {
            s.crests = 0;
            s.crestUntil = 0;
        } else {
            s.crestUntil = now + CREST_DURATION_TICKS;
        }
        sync(player, s, now);
    }

    /** 消耗满峰（3层）触发【裂潮破阵】与被动满峰加成；若未满峰返回 false。 */
    public static boolean consumeFull(Cast c) {
        if (c == null || c.player == null || !isFull(c.player)) return false;
        State s = state(c.player);
        s.crests = 0;
        s.crestUntil = 0;
        long now = c.now();
        var keep = FirstGroupSkills.node(CenduRework.ID, 0);
        if (keep != null && c.data.skillLevel(keep.getId()) > 0) {
            c.haste(PA_HASTE, PA_HASTE_TICKS);
            CenduVfx.refund(c);
        }
        var brace = FirstGroupSkills.node(CenduRework.ID, 1);
        if (brace instanceof BraceShore shore && c.data.skillLevel(brace.getId()) > 0) {
            shore.grantEmpowered(AbilityRuntime.context(c.player, brace));
        }
        sync(c.player, s, now);
        return true;
    }

    public static void openTipWindow(ServerPlayer player, int ticks) {
        if (!isCendu(player) || ticks <= 0) return;
        State s = state(player);
        long now = player.level().getGameTime();
        s.tipWindowUntil = Math.max(s.tipWindowUntil, now + ticks);
        sync(player, s, now);
    }

    public static boolean consumeTipWindow(ServerPlayer player) {
        if (!isCendu(player)) return false;
        State s = STATES.get(player.getUUID());
        if (s == null) return false;
        long now = player.level().getGameTime();
        if (now >= s.tipWindowUntil) return false;
        s.tipWindowUntil = 0;
        sync(player, s, now);
        return true;
    }

    public static void onBridgeGuardIntercept(ServerPlayer player) {
        if (!isCendu(player)) return;
        add(player, 2);
        PlayerData data = PlayerDataProvider.get(player);
        data.setCooldown(MeasureTide.ID, 0);
        openTipWindow(player, TIP_WINDOW_TICKS);
        PlayerDataProvider.syncToClient(player);
    }

    public static void markYieldBuffered(ServerPlayer player) {
        if (!isCendu(player)) return;
        state(player).yieldBufferedAt = player.level().getGameTime();
    }

    public static void markYieldCompleted(ServerPlayer player) {
        if (!isCendu(player)) return;
        state(player).yieldCompletedAt = player.level().getGameTime();
    }

    public static boolean consumeYieldFollowUp(ServerPlayer player) {
        if (!isCendu(player)) return false;
        State s = STATES.get(player.getUUID());
        if (s == null) return false;
        long now = player.level().getGameTime();
        boolean matched = s.yieldBufferedAt >= 0 && s.yieldCompletedAt >= 0
                && now - s.yieldCompletedAt <= 4 && s.yieldCompletedAt - s.yieldBufferedAt <= 8
                && s.yieldCompletedAt >= s.yieldBufferedAt;
        s.yieldBufferedAt = -1;
        s.yieldCompletedAt = -1;
        return matched;
    }

    public static void onTipHit(Cast c, LivingEntity target, boolean canStack, int stackAmount) {
        if (c == null || c.player == null || target == null || !c.hero(target)) return;
        var keep = FirstGroupSkills.node(CenduRework.ID, 0);
        if (keep != null && c.data.skillLevel(keep.getId()) > 0) {
            keep.release(AbilityRuntime.context(c.player, keep));
        }
        if (canStack && stackAmount > 0) {
            add(c.player, stackAmount);
        }
    }

    public static void onShaftHit(Cast c, LivingEntity target, boolean canStack) {
        if (c == null || c.player == null || target == null || !c.hero(target)) return;
        refreshIfActive(c.player);
        var brace = FirstGroupSkills.node(CenduRework.ID, 1);
        if (brace != null && c.data.skillLevel(brace.getId()) > 0) {
            brace.release(AbilityRuntime.context(c.player, brace));
            if (canStack) {
                State s = state(c.player);
                long now = c.now();
                if (now >= s.pbIcdUntil) {
                    s.pbIcdUntil = now + PB_ICD_TICKS;
                    add(c.player, 1);
                }
            }
        }
    }

    public static double modifyBasicDamage(ServerPlayer player, LivingEntity target, boolean basic, boolean direct,
            com.myriad.combat.DamageCalc.Kind kind) {
        if (!basic || !direct || kind != com.myriad.combat.DamageCalc.Kind.PHYSICAL) return 1.0;
        if (!hasTipWindow(player) || !CenduRework.holdsSpear(player)) return 1.0;
        if (!(target instanceof ServerPlayer || com.myriad.game.arena.JiarenManager.isJiaren(target.getUUID()))) {
            return 1.0;
        }
        return TIP_BASIC_MULTIPLIER;
    }

    public static void onBasicHit(ServerPlayer player, LivingEntity target) {
        if (!isCendu(player) || target == null || !CenduRework.holdsSpear(player)) return;
        boolean hero = target instanceof ServerPlayer || com.myriad.game.arena.JiarenManager.isJiaren(target.getUUID());
        if (!hero || !SkillTargets.enemy(player, target)) return;
        if (!consumeTipWindow(player)) return;
        var q = FirstGroupSkills.node(CenduRework.ID, 2);
        if (q == null) return;
        Cast c = AbilityRuntime.context(player, q);
        onTipHit(c, target, true, 1);
        CenduVfx.impact(c, target, target.getBoundingBox().getCenter(), true);
        SpearCombat.sound(c, net.minecraft.sounds.SoundEvents.TRIDENT_HIT, .43f, 1.52f);
    }

    public static void refundQCooldown(ServerPlayer player, float ratio) {
        if (!isCendu(player) || ratio <= 0) return;
        PlayerData data = PlayerDataProvider.get(player);
        int remaining = data.getCooldown(MeasureTide.ID);
        if (remaining <= 0) return;
        var q = FirstGroupSkills.node(CenduRework.ID, 2);
        if (q == null) return;
        Cast c = AbilityRuntime.context(player, q);
        int full = AbilityRuntime.effectiveCooldownTicks(player, data, q.cooldownTicks(c));
        int refund = Math.max(1, Math.round(full * ratio));
        data.setCooldown(MeasureTide.ID, Math.max(0, remaining - refund));
        CenduVfx.refund(c);
        PlayerDataProvider.syncToClient(player);
    }

    public static void applyArmorShred(ServerPlayer owner, LivingEntity target) {
        if (owner == null || target == null || !target.isAlive() || !SkillTargets.enemy(owner, target)) return;
        AttributeInstance attr = target.getAttribute(ModAttributes.PHYSICAL_DEFENSE);
        if (attr == null) return;
        attr.removeModifier(SHRED_MODIFIER_ID);
        attr.addTransientModifier(new AttributeModifier(SHRED_MODIFIER_ID, -SHRED_PERCENT,
                AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        long now = target.level().getGameTime();
        SHREDS.put(target.getUUID(), new ShredEntry(owner.getUUID(), target, owner.level(), now + SHRED_TICKS));
        if (target instanceof ServerPlayer victim) {
            PlayerDataProvider.get(victim).setBuff(BUFF_SHRED, SHRED_TICKS);
            PlayerDataProvider.syncToClient(victim);
        }
    }

    public static void tick(ServerPlayer player) {
        if (player == null) return;
        long now = player.level().getGameTime();
        pruneShreds(now);
        if (!isCendu(player) || !AbilityRuntime.valid(player)) {
            if (STATES.containsKey(player.getUUID())) clear(player);
            return;
        }
        State s = STATES.get(player.getUUID());
        if (s == null) return;
        if (s.crests > 0 && now >= s.crestUntil) {
            String prep = AbilityRuntime.preparingSkill(player);
            if (s.crests >= MAX_CRESTS && (MeasureTide.ID.equals(prep)
                    || CloseCrossing.ID.equals(prep) || BreakTide.ID.equals(prep))) {
                s.crestUntil = now + 1;
            } else {
                s.crests = 0;
                s.crestUntil = 0;
            }
        }
        sync(player, s, now);
    }

    private static void sync(ServerPlayer player, State s, long now) {
        PlayerData data = PlayerDataProvider.get(player);
        int crests = s.crests > 0 && now < s.crestUntil ? Math.clamp(s.crests, 0, MAX_CRESTS) : 0;
        int crestTime = crests > 0 ? (int) Math.max(0, s.crestUntil - now) : 0;
        int tipWin = now < s.tipWindowUntil ? (int) Math.max(0, s.tipWindowUntil - now) : 0;
        int pbCd = now < s.pbIcdUntil ? (int) Math.max(0, s.pbIcdUntil - now) : 0;

        data.setBuff(COUNTER_CREST, crests);
        data.setBuff(BUFF_CREST_TIME, crestTime);
        data.setBuff(BUFF_TIP_WINDOW, tipWin);
        data.setBuff(BUFF_PB_CD, pbCd);

        boolean full = crests >= MAX_CRESTS;
        if (full != (s.syncedCrests >= MAX_CRESTS) || full && now % 10 == 0 && s.lastPose != now) {
            CenduVfx.crestPose(player, full);
            s.lastPose = now;
        }
        boolean tipActive = tipWin > 0;
        boolean pbActive = pbCd > 0;
        if (s.syncedCrests != crests || s.syncedTipWindow != tipActive || s.syncedPbCd != pbActive) {
            s.syncedCrests = crests;
            s.syncedTipWindow = tipActive;
            s.syncedPbCd = pbActive;
            PlayerDataProvider.syncToClient(player);
        }
    }

    private static void pruneShreds(long now) {
        if (SHREDS.isEmpty()) return;
        Iterator<Map.Entry<UUID, ShredEntry>> it = SHREDS.entrySet().iterator();
        while (it.hasNext()) {
            ShredEntry entry = it.next().getValue();
            if (!entry.target().isAlive() || entry.target().isRemoved()
                    || entry.target().level() != entry.level() || now >= entry.until()) {
                removeShredModifier(entry);
                it.remove();
            }
        }
    }

    private static void removeShredModifier(ShredEntry entry) {
        AttributeInstance attr = entry.target().getAttribute(ModAttributes.PHYSICAL_DEFENSE);
        if (attr != null) attr.removeModifier(SHRED_MODIFIER_ID);
        if (entry.target() instanceof ServerPlayer victim && victim.isAlive()) {
            PlayerDataProvider.get(victim).setBuff(BUFF_SHRED, 0);
            PlayerDataProvider.syncToClient(victim);
        }
    }

    public static void clear(ServerPlayer player) {
        if (player == null) return;
        STATES.remove(player.getUUID());
        PlayerData data = PlayerDataProvider.get(player);
        for (String key : java.util.List.of(COUNTER_CREST, BUFF_CREST_TIME, BUFF_TIP_WINDOW, BUFF_PB_CD, BUFF_SHRED)) {
            data.setBuff(key, 0);
        }
        Iterator<Map.Entry<UUID, ShredEntry>> it = SHREDS.entrySet().iterator();
        while (it.hasNext()) {
            ShredEntry entry = it.next().getValue();
            if (entry.ownerId().equals(player.getUUID()) || entry.target() == player) {
                removeShredModifier(entry);
                it.remove();
            }
        }
    }

    public static void clearAll() {
        STATES.clear();
        for (ShredEntry entry : SHREDS.values()) {
            removeShredModifier(entry);
        }
        SHREDS.clear();
    }
}
