package com.myriad.character.skills.cendu;

import com.myriad.game.duel.DuelClock;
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
    public static final int BASIC_INTERVAL=30, DECAY_STEP=40, STEP_INTERVAL=40, STEP_DURATION=20;
    public static final float STEP_HASTE=.10f;

    public static final String COUNTER_CREST = "g1_cendu_crest";
    public static final String BUFF_CREST_TIME = "g1_cendu_crest_time";
    public static final String BUFF_TIP_WINDOW = "g1_cendu_tip_window";
    public static final String BUFF_PB_CD = "g1_cendu_pb_cd";
    public static final String BUFF_SHRED = "g1_cendu_shred";

    private static final Identifier SHRED_MODIFIER_ID =
            Identifier.fromNamespaceAndPath("myriad", "cendu_break_tide_shred");

    private static final Identifier FLURRY_ID = Identifier.fromNamespaceAndPath("myriad", "cendu_flurry");
    private static final double BASIC_PIERCE_RADIUS = 0.35;
    private static final ThreadLocal<Boolean> PIERCING_BASIC = ThreadLocal.withInitial(() -> false);
    private static final class State {
        ServerPlayer flurryOwner;
        long flurryUntil;
        boolean firstTip;
        long footUntil;
        long lastSync=Long.MIN_VALUE;
        long lastPose = Long.MIN_VALUE;
        Cast locked;
        long basicUntil, stepUntil, surgeUntil, shockUntil, resumeStep;
        int lastReward=-1;
        long lastDodge=Long.MIN_VALUE;
        long counterHitAt=Long.MIN_VALUE;
        int crests;
        long crestUntil;
        long tipWindowUntil;
        long pbIcdUntil;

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

    private static void decay(State s,long now) {
        if (s.locked!=null && s.locked.phase()==AbilityRuntime.Phase.CANCELLED) s.locked=null;
        if (s.locked!=null) return;
        while (s.crests>0 && now>=s.crestUntil) {
            s.crests--;
            s.crestUntil+=DECAY_STEP;
        }
    }

    static void lock(Cast cast) {
        var s=state(cast.player);
        decay(s,cast.now());
        if (s.crests==MAX_CRESTS) s.locked=cast;
    }

    static boolean empowered(Cast c) {
        var locked=state(c.player).locked;
        // HUD samples use a new context for the current cast. Never infer a lock from stack count.
        return locked!=null && locked.phase()!=AbilityRuntime.Phase.CANCELLED
                && locked.skill==c.skill && locked.castId()==c.castId();
    }

    /** Evasion is independent of the follow-up strike, but repeated samples of one motion pay once. */
    public static void dodge(ServerPlayer player,long motionId,int amount) {
        if (!isCendu(player) || amount<=0 || state(player).lastDodge>=motionId) return;
        state(player).lastDodge=motionId;
        add(player,amount);
    }

    public static int crests(ServerPlayer player) {
        if (!isCendu(player)) return 0;
        var s=STATES.get(player.getUUID());
        if (s==null) return 0;
        decay(s,DuelClock.now(player));
        return s.crests;
    }

    public static boolean isFull(ServerPlayer player) {
        return crests(player) >= MAX_CRESTS;
    }

    public static boolean hasTipWindow(ServerPlayer player) {
        if (!isCendu(player)) return false;
        State s = STATES.get(player.getUUID());
        return s != null && DuelClock.now(player) < s.tipWindowUntil;
    }

    public static void add(ServerPlayer player, int amount) {
        if (!isCendu(player) || amount <= 0) return;
        State s = state(player);
        long now = DuelClock.now(player);
        decay(s,now);
        s.crests = Math.clamp(s.crests + amount, 0, MAX_CRESTS);
        s.crestUntil = now + CREST_DURATION_TICKS;
        sync(player, s, now);
    }

    public static void refreshIfActive(ServerPlayer player) {
        if (!isCendu(player)) return;
        State s = STATES.get(player.getUUID());
        if (s == null || s.crests <= 0) return;
        long now = DuelClock.now(player);
        decay(s,now);
        if (s.crests>0) s.crestUntil=now+CREST_DURATION_TICKS;
        sync(player, s, now);
    }

    /** 消耗满峰（3层）触发【裂潮破阵】与被动满峰加成；若未满峰返回 false。 */
    public static boolean consumeFull(Cast c) {
        if (c == null || c.player == null || state(c.player).locked!=c) return false;
        State s = state(c.player);
        s.locked=null;
        s.crests = 0;
        s.crestUntil = 0;
        long now = c.now();
        var keep = FirstGroupSkills.node(CenduRework.ID, 0);
        if (keep != null && c.data.skillLevel(keep.getId()) > 0) {
            s.surgeUntil=now+PA_HASTE_TICKS;
            AbilityRuntime.context(c.player,keep).haste(PA_HASTE, PA_HASTE_TICKS);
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
        long now = DuelClock.now(player);
        s.tipWindowUntil = Math.max(s.tipWindowUntil, now + ticks);
        sync(player, s, now);
    }

    public static boolean consumeTipWindow(ServerPlayer player) {
        if (!isCendu(player)) return false;
        State s = STATES.get(player.getUUID());
        if (s == null) return false;
        long now = DuelClock.now(player);
        if (now >= s.tipWindowUntil) return false;
        s.tipWindowUntil = 0;
        sync(player, s, now);
        return true;
    }

    public static void onBridgeGuardIntercept(ServerPlayer player, boolean perfect) {
        if (!isCendu(player)) return;
        add(player, perfect ? BridgeGuard.PERFECT_GAIN : BridgeGuard.CREST_GAIN);
        PlayerData data = PlayerDataProvider.get(player);
        SidestepThrust.restoreCharge(player);
        data.setCooldown(MeasureTide.ID, 0);
        openTipWindow(player, perfect ? BridgeGuard.PERFECT_WINDOW : TIP_WINDOW_TICKS);
        PlayerDataProvider.syncToClient(player);
    }

    private static boolean reward(Cast c,LivingEntity target) {
        if (!c.hero(target) || !SkillTargets.hostile(c.player,target)) return false;
        var s=state(c.player);
        if (s.lastReward==c.castId()) return false;
        s.lastReward=c.castId();
        return true;
    }

    public static void onTipHit(Cast c,LivingEntity target,boolean stack,int amount) {
        onTipHit(c,target,stack,amount,false);
    }

    public static void onTipHit(Cast c,LivingEntity target,boolean stack,int amount,boolean perfect) {
        if (reward(c,target)) tip(c,stack ? amount : 0,perfect,false);
    }

    private static void tip(Cast c,int amount,boolean perfect,boolean basic) {
        State s=state(c.player);
        boolean ready=!basic || c.now()>=s.basicUntil;
        if (basic && ready) s.basicUntil=c.now()+BASIC_INTERVAL;
        var keep=FirstGroupSkills.node(CenduRework.ID,0);
        if (c.data.skillLevel(keep.getId())>0) {
            var passive=AbilityRuntime.context(c.player,keep);
            if (ready) KeepDistance.refund(passive,basic,perfect);
            if (perfect && c.now()>=s.stepUntil) {
                s.stepUntil=c.now()+STEP_INTERVAL;
                s.footUntil=c.now()+STEP_DURATION;
                c.buff("g1_cendu_foot",STEP_DURATION);
                CenduAudio.play(c.player,"step",.42f,true);
                if (c.now()>=s.surgeUntil) passive.haste(STEP_HASTE,STEP_DURATION);
                else s.resumeStep=c.now()+STEP_DURATION;
                CenduVfx.refund(passive);
            }
        }
        if (ready && amount>0) add(c.player,amount);
        else if (isFull(c.player)) refreshIfActive(c.player);
    }

    public static void onShaftHit(Cast c,LivingEntity target,boolean stack) {
        if (reward(c,target)) shaft(c,stack,false);
    }

    private static void shaft(Cast c,boolean stack,boolean basic) {
        refreshIfActive(c.player);
        var brace=FirstGroupSkills.node(CenduRework.ID,1);
        if (brace instanceof BraceShore shore && c.data.skillLevel(brace.getId())>0) {
            shore.grant(AbilityRuntime.context(c.player,brace),basic ? BraceShore.BASIC_SCALE : 1);
            State s=state(c.player);
            if (stack && c.now()>=s.pbIcdUntil) {
                s.pbIcdUntil=c.now()+PB_ICD_TICKS;
                add(c.player,1);
            }
        }
    }

    static boolean shockReady(Cast c) {
        var s=state(c.player);
        if (c.now()<s.shockUntil) return false;
        s.shockUntil=c.now()+BraceShore.SHOCK_INTERVAL;
        c.buff("g1_cendu_shock",BraceShore.SHOCK_INTERVAL);
        return true;
    }

    public static double modifyBasicDamage(ServerPlayer player, LivingEntity target, boolean basic, boolean direct,
            com.myriad.combat.DamageCalc.Kind kind) {
        if (!basic || !direct || (kind != null && kind != com.myriad.combat.DamageCalc.Kind.PHYSICAL) || !CenduRework.holdsSpear(player)) return 1;
        var point = basicContactPoint(player, target);
        if (point == null) return 0;
        var zone = TideRange.basic(player.getEyePosition().distanceTo(point), false);
        if (zone == TideRange.Zone.MISS) return 0;
        if (hasTipWindow(player) && SkillTargets.hostile(player, target)
                && AbilityRuntime.context(player, FirstGroupSkills.node(CenduRework.ID, 2)).hero(target)) {
            var keepZone = zone == TideRange.Zone.PERFECT ? TideRange.Zone.PERFECT : TideRange.Zone.TIP;
            return BridgeGuard.COUNTER_SCALE * KeepDistance.damageMultiplier(player, keepZone);
        }
        return TideRange.scale(zone) * KeepDistance.damageMultiplier(player, zone);
    }

    private static net.minecraft.world.phys.Vec3 basicContactPoint(ServerPlayer player, LivingEntity target) {
        var point = TideRange.basicPoint(player, target);
        if (point != null) return point;
        if (!PIERCING_BASIC.get()) return null;
        var eye = player.getEyePosition();
        var end = eye.add(player.getLookAngle().scale(TideRange.REACH));
        return TideRange.surface(player, target.getBoundingBox(), eye, end, BASIC_PIERCE_RADIUS);
    }

    private static int zonePriority(TideRange.Zone zone) {
        if (zone == null) return 0;
        return switch (zone) {
            case PERFECT -> 4;
            case TIP -> 3;
            case SHAFT -> 2;
            case NORMAL -> 1;
            case MISS -> 0;
        };
    }

    private static TideRange.Zone betterZone(TideRange.Zone current, TideRange.Zone candidate) {
        return zonePriority(candidate) > zonePriority(current) ? candidate : current;
    }

    public static void onBasicHit(ServerPlayer player,LivingEntity target) {
        if (!CenduRework.holdsSpear(player)) return;
        var point = basicContactPoint(player, target);
        if (point == null) return;
        var c = AbilityRuntime.context(player, FirstGroupSkills.node(CenduRework.ID, 2));
        boolean hero = c.hero(target) && SkillTargets.hostile(player, target);
        double distance = player.getEyePosition().distanceTo(point);
        if (TideRange.basic(distance, false) == TideRange.Zone.MISS) return;

        if (PIERCING_BASIC.get()) {
            var zone = TideRange.basic(distance, hero && hasTipWindow(player));
            if (zone == TideRange.Zone.MISS) return;
            CenduVfx.contact(c, target, point, zone, true);
            State s = state(player);
            if (s.flurryUntil > c.now()) {
                CenduVfx.spiral(c, point);
                if (s.firstTip && (zone == TideRange.Zone.TIP || zone == TideRange.Zone.PERFECT)) {
                    s.firstTip = false;
                    CenduAudio.play(player, "flurry", .62f, true);
                }
            }
            return;
        }

        if (hero && state(player).counterHitAt == c.now()) return;
        boolean tipWindowActive = hasTipWindow(player);
        var primaryZone = TideRange.basic(distance, hero && tipWindowActive);
        if (primaryZone == TideRange.Zone.MISS) return;
        CenduVfx.contact(c, target, point, primaryZone, true);
        State s = state(player);
        if (s.flurryUntil > c.now()) {
            CenduVfx.spiral(c, point);
            if (s.firstTip && (primaryZone == TideRange.Zone.TIP || primaryZone == TideRange.Zone.PERFECT)) {
                s.firstTip = false;
                CenduAudio.play(player, "flurry", .62f, true);
            }
        }

        TideRange.Zone bestHeroZone = hero ? primaryZone : null;
        var eye = player.getEyePosition();
        var look = player.getLookAngle();
        var end = SpearCombat.limit(c, eye, eye.add(look.scale(TideRange.REACH)), BASIC_PIERCE_RADIUS, false);
        AbilityRuntime.attackTrace(player, eye, end, BASIC_PIERCE_RADIUS);
        var others = player.level().getEntitiesOfClass(LivingEntity.class, new net.minecraft.world.phys.AABB(eye, end).inflate(BASIC_PIERCE_RADIUS),
                other -> other != target && SkillTargets.enemy(player, other)
                        && !(other instanceof com.myriad.game.lane.DefenseTowerEntity)
                        && (com.myriad.game.lane.VisionSystem.tactical(player) || !other.isInvisibleTo(player)
                            && com.myriad.game.lane.VisionSystem.canSee(player, other))).stream()
                .map(other -> {
                    var hitAt = TideRange.surface(player, other.getBoundingBox(), eye, end, BASIC_PIERCE_RADIUS);
                    if (hitAt == null || SpearCombat.blocker(player, eye, hitAt, BASIC_PIERCE_RADIUS) != null) return null;
                    return new SpearCombat.Contact(other, hitAt, hitAt.distanceTo(eye));
                })
                .filter(java.util.Objects::nonNull)
                .sorted(java.util.Comparator.comparingDouble(SpearCombat.Contact::distance))
                .toList();
        if (!others.isEmpty()) {
            float ad = (float) player.getAttributeValue(ModAttributes.PHYSICAL_ATTACK);
            PIERCING_BASIC.set(true);
            try {
                for (var hit : others) {
                    com.myriad.combat.DamageCalc.dealBasicDamage(player, hit.target(), ad, com.myriad.combat.DamageCalc.Kind.PHYSICAL);
                    if (c.hero(hit.target()) && SkillTargets.hostile(player, hit.target())) {
                        var otherZone = TideRange.basic(hit.distance(), tipWindowActive);
                        if (otherZone != TideRange.Zone.MISS) bestHeroZone = betterZone(bestHeroZone, otherZone);
                    }
                }
            } finally {
                PIERCING_BASIC.set(false);
            }
            CenduVfx.thrust(c, eye.add(0, -.12, 0), end);
        }

        if (bestHeroZone == null) return;
        if (tipWindowActive) {
            s.counterHitAt = c.now();
            consumeTipWindow(player);
        }
        switch (bestHeroZone) {
            case TIP, PERFECT -> tip(c, 1, bestHeroZone == TideRange.Zone.PERFECT, true);
            case SHAFT -> shaft(c, true, true);
            default -> {}
        }
    }

    static void flurry(Cast c) {
        var s = state(c.player);
        endFlurry(s);
        var speed = c.player.getAttribute(ModAttributes.ATTACK_SPEED);
        if (speed == null) return;
        speed.addTransientModifier(new AttributeModifier(FLURRY_ID, BreakTide.FLURRY_SPEED,
                AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        s.flurryOwner = c.player;
        s.flurryUntil = c.now() + BreakTide.FLURRY_TICKS;
        s.firstTip = true;
        c.buff("g1_cendu_flurry", BreakTide.FLURRY_TICKS);
        PlayerDataProvider.syncToClient(c.player);
    }

    private static void endFlurry(State s) {
        if (s == null || s.flurryOwner == null) return;
        var speed = s.flurryOwner.getAttribute(ModAttributes.ATTACK_SPEED);
        if (speed != null) speed.removeModifier(FLURRY_ID);
        PlayerDataProvider.get(s.flurryOwner).setBuff("g1_cendu_flurry",0);
        s.flurryOwner = null;
        s.flurryUntil = 0;
    }

    public static void physicalImpact(LivingEntity target) {
        var entry = SHREDS.get(target.getUUID());
        if (entry == null || entry.target() != target || DuelClock.now(target) >= entry.until()) return;
        var owner = com.myriad.game.ai.AiMatchRuntime.resolveHero(entry.level().getServer(), entry.ownerId());
        if (owner != null && owner.level() == target.level()) CenduVfx.fracture(owner,target,true);
    }

    public static void refundQCooldown(ServerPlayer player, float ratio) {
        if (!isCendu(player) || ratio <= 0) return;
        boolean refunded = SidestepThrust.refundCharge(player, ratio);
        PlayerData data = PlayerDataProvider.get(player);
        int remaining = data.getCooldown(MeasureTide.ID);
        var measure = FirstGroupSkills.node(CenduRework.ID, 5);
        if (remaining > 0 && measure != null) {
            Cast c = AbilityRuntime.context(player, measure);
            int full = AbilityRuntime.effectiveCooldownTicks(player, data, measure.cooldownTicks(c));
            int refund = Math.max(1, Math.round(full * ratio));
            data.setCooldown(MeasureTide.ID, Math.max(0, remaining - refund));
            refunded = true;
        }
        if (refunded) {
            var q = FirstGroupSkills.node(CenduRework.ID, 2);
            if (q != null) CenduVfx.refund(AbilityRuntime.context(player, q));
            PlayerDataProvider.syncToClient(player);
        }
    }

    public static void applyArmorShred(ServerPlayer owner, LivingEntity target) {
        if (owner == null || target == null || !target.isAlive() || !SkillTargets.enemy(owner, target)) return;
        AttributeInstance attr = target.getAttribute(ModAttributes.PHYSICAL_DEFENSE);
        if (attr == null) return;
        attr.removeModifier(SHRED_MODIFIER_ID);
        attr.addTransientModifier(new AttributeModifier(SHRED_MODIFIER_ID, -SHRED_PERCENT,
                AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        long now = DuelClock.now(target);
        CenduVfx.fracture(owner,target,false);
        SHREDS.put(target.getUUID(), new ShredEntry(owner.getUUID(), target, owner.level(), now + SHRED_TICKS));
        if (target instanceof ServerPlayer victim) {
            PlayerDataProvider.get(victim).setBuff(BUFF_SHRED, SHRED_TICKS);
            PlayerDataProvider.syncToClient(victim);
        }
    }

    public static void tick(ServerPlayer player) {
        if (player == null) return;
        long now = DuelClock.now(player);
        pruneShreds();
        if (!isCendu(player) || !AbilityRuntime.valid(player)) {
            if (STATES.containsKey(player.getUUID())) clear(player);
            else SidestepThrust.clear(player);
            return;
        }
        SidestepThrust.tickCharges(player);
        CenduVfx.aim(player);
        State s = STATES.get(player.getUUID());
        if (s == null) return;
        decay(s,now);
        if (now >= s.flurryUntil) endFlurry(s);
        if (now % 6 == 0) for (var entry : SHREDS.values()) {
            if (entry.ownerId().equals(player.getUUID()) && entry.level()==player.level())
                CenduVfx.fracture(player,entry.target(),false);
        }
        if (s.resumeStep>now && now>=s.surgeUntil) {
            AbilityRuntime.context(player,FirstGroupSkills.node(CenduRework.ID,0)).haste(STEP_HASTE,(int)(s.resumeStep-now));
            s.resumeStep=0;
        }
        if (now<Math.max(s.surgeUntil,s.footUntil) && now%5==0) {
            Cast passive=AbilityRuntime.context(player,FirstGroupSkills.node(CenduRework.ID,0));
            CenduVfx.refund(passive);
            var at=player.position().add(0,.05,0);
            com.myriad.character.ability.AbilityVisuals.emit(passive,
                    com.myriad.character.ability.AbilityVfxGeometry.TRAIL,at.add(0,.31,0),
                    at.add(0,.31,0).add(passive.forward(.75)),.13,0,6,false);
        }
        sync(player, s, now);
    }

    private static void sync(ServerPlayer player, State s, long now) {
        PlayerData data = PlayerDataProvider.get(player);
        int crests=s.crests;
        int crestTime = crests > 0 ? (int) Math.max(1, s.crestUntil - now) : 0;
        int tipWin = now < s.tipWindowUntil ? (int) Math.max(0, s.tipWindowUntil - now) : 0;
        int pbCd = now < s.pbIcdUntil ? (int) Math.max(0, s.pbIcdUntil - now) : 0;

        data.setBuff(COUNTER_CREST, crests);
        data.setBuff(BUFF_CREST_TIME, crestTime);
        data.setBuff(BUFF_TIP_WINDOW, tipWin);
        data.setBuff(BUFF_PB_CD, pbCd);

        boolean refreshed=crestTime==CREST_DURATION_TICKS && s.lastSync!=now;
        if (s.syncedCrests!=crests || crests>0 && now%10==0 && s.lastPose!=now) {
            if (crests==MAX_CRESTS && s.syncedCrests<MAX_CRESTS) {
                var passive=AbilityRuntime.context(player,FirstGroupSkills.node(CenduRework.ID,0));
                CenduVfx.refund(passive);
                SpearCombat.sound(passive,net.minecraft.sounds.SoundEvents.TRIDENT_RETURN,.55f,.62f);
            }
            if (s.syncedCrests<crests && crests>0) CenduAudio.play(player,"crest"+crests,.39f,true);
            if (s.syncedCrests>crests && s.crestUntil>0) CenduAudio.play(player,"ebb",.3f,true);
            CenduVfx.crestPose(player, crests);
            s.lastPose = now;
        }
        boolean tipActive = tipWin > 0;
        boolean pbActive = pbCd > 0;
        if (refreshed || s.syncedCrests != crests || s.syncedTipWindow != tipActive || s.syncedPbCd != pbActive) {
            s.lastSync=now;
            s.syncedCrests = crests;
            s.syncedTipWindow = tipActive;
            s.syncedPbCd = pbActive;
            PlayerDataProvider.syncToClient(player);
        }
    }

    private static void pruneShreds() {
        if (SHREDS.isEmpty()) return;
        Iterator<Map.Entry<UUID, ShredEntry>> it = SHREDS.entrySet().iterator();
        while (it.hasNext()) {
            ShredEntry entry = it.next().getValue();
            if (com.myriad.game.duel.DuelCombat.frozen(entry.target())) continue;
            long now = DuelClock.now(entry.target());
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

    public static void reconnect(ServerPlayer previous, ServerPlayer player) {
        var active = STATES.get(player.getUUID());
        if (active != null && active.flurryOwner == previous) active.flurryOwner = player;
        SHREDS.computeIfPresent(player.getUUID(), (id, entry) ->
                new ShredEntry(entry.ownerId(), player, entry.level(), entry.until()));
    }

    public static void clear(ServerPlayer player) {
        if (player == null) return;
        SidestepThrust.clear(player);
        endFlurry(STATES.remove(player.getUUID()));
        PlayerData data = PlayerDataProvider.get(player);
        for (String key : java.util.List.of("g1_cendu_foot","g1_cendu_shock","g1_cendu_shield","g1_cendu_pursuit", "g1_cendu_flurry", "g1_cendu_queue", "g1_cendu_evade", "g1_cendu_guard", COUNTER_CREST, BUFF_CREST_TIME, BUFF_TIP_WINDOW, BUFF_PB_CD, BUFF_SHRED)) {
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
        SidestepThrust.clearAll();
        STATES.values().forEach(CenduTideCrests::endFlurry);
        STATES.clear();
        for (ShredEntry entry : SHREDS.values()) {
            removeShredModifier(entry);
        }
        SHREDS.clear();
    }
}
