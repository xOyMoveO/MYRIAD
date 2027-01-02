package com.myriad.character.ability;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.skills.yinzhe.GuState;
import com.myriad.character.skills.shuo.ShuoCombat;
import com.myriad.character.skills.qingluo.QingluoRework;
import com.myriad.combat.effect.ControlStatusSystem;
import com.myriad.combat.effect.DeathRecaps;
import com.myriad.combat.effect.FrozenControlSystem;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.arena.MatchAssists;
import com.myriad.game.lane.DefenseTowerEntity;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import com.myriad.character.AttributeSpecializations;

import com.myriad.character.*;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.*;
import com.myriad.game.*;
import com.myriad.network.NetworkSetup;
import com.myriad.player.*;
import com.myriad.registry.ModAttributes;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import com.myriad.network.Packets;
import java.util.*;
import java.util.function.*;

/** Shared lifecycle, targeting, swept projectiles and motion. No role-specific effect switch. */
public final class AbilityRuntime {
    private AbilityRuntime(){}
    private static final Map<UUID,Owner> OWNERS=new HashMap<>();
    private static final List<Debuff> DEBUFFS=new ArrayList<>();
    private static final java.util.concurrent.atomic.AtomicInteger VISUAL_SEQUENCE=new java.util.concurrent.atomic.AtomicInteger();
    private static final Map<UUID,ActiveFlight> ACTIVE_FLIGHTS=new HashMap<>();
    private static final ThreadLocal<Task> CURRENT_TASK=new ThreadLocal<>();
    private static final ThreadLocal<Owner> CURRENT_OWNER=new ThreadLocal<>();

    public record ProjectileSnapshot(UUID flightId, net.minecraft.world.entity.Entity owner, ServerLevel level,
                                     Vec3 position, Vec3 prevPosition, Vec3 direction) {}

    private static final class ActiveFlight {
        final UUID flightId;
        net.minecraft.world.entity.Entity entityOwner;
        final ServerLevel level;
        final Owner ownerObj;
        final Task task;
        final Runnable destroyAction;
        final net.minecraft.world.entity.projectile.arrow.AbstractArrow arrow;
        Vec3 position;
        Vec3 prevPosition;
        Vec3 direction = Vec3.ZERO;
        long lastMoveTick = Long.MIN_VALUE;
        Cast visualCast;
        int visualInstance;
        boolean shattered;

        ActiveFlight(UUID flightId, net.minecraft.world.entity.Entity entityOwner, ServerLevel level,
                     Vec3 position, Owner ownerObj, Task task, Runnable destroyAction,
                     net.minecraft.world.entity.projectile.arrow.AbstractArrow arrow) {
            this.flightId = flightId;
            this.entityOwner = entityOwner;
            this.level = level;
            this.position = position;
            this.prevPosition = position;
            if (arrow != null && arrow.getDeltaMovement().lengthSqr() > 1E-8) {
                this.direction = arrow.getDeltaMovement().normalize();
            }
            this.ownerObj = ownerObj;
            this.task = task;
            this.destroyAction = destroyAction;
            this.arrow = arrow;
        }

        void moveTo(Vec3 next, Vec3 explicitDir, long now) {
            if (next == null) return;
            Vec3 delta = next.subtract(this.position);
            if (delta.lengthSqr() > 1E-8) {
                if (this.lastMoveTick != now) {
                    this.prevPosition = this.position;
                    this.lastMoveTick = now;
                }
                this.direction = delta.normalize();
            } else if (explicitDir != null && explicitDir.lengthSqr() > 1E-8) {
                this.direction = explicitDir.normalize();
            }
            this.position = next;
        }
    }
    private static final class Source {
        final String skill;final boolean direct;final int cast;boolean confirmed;
        final UUID actor;
        final boolean takeover;
        Source(String skill,boolean direct,int cast,UUID actor,boolean takeover){
            this.actor=actor;
            this.takeover=takeover;
            this.skill=skill;this.direct=direct;this.cast=cast;}
    }
    private static final ThreadLocal<Source> SOURCE=new ThreadLocal<>();
    public static boolean sourceController(ServerPlayer actor,boolean fallback) {
        var source=SOURCE.get();
        return source!=null && source.actor.equals(actor.getUUID())?source.takeover:fallback;
    }
    /** Preserve the original caster, skill, controller and cast token across a delayed settlement. */
    public static Runnable attributed(Runnable receipt) {
        var captured=SOURCE.get();
        return ()->{
            var previous=SOURCE.get();
            SOURCE.set(captured);
            try { receipt.run(); } finally { SOURCE.set(previous); }
        };
    }
    public static String sourceSkill(){var s=SOURCE.get();return s==null?"":s.skill;}
    public static boolean sourceDirect(){var s=SOURCE.get();return s==null||s.direct;}
    public static int sourceCast(){var s=SOURCE.get();return s==null?0:s.cast;}

    public static final int SKILL_HASTE_REFERENCE = 100;
    public static final int MIN_POSITIVE_COOLDOWN = 1;
    public static final double GUARD_15_DAMAGE_TAKEN = .85;
    public static final double GUARD_12_DAMAGE_TAKEN = .88;
    public static final double GUARD_25_DAMAGE_TAKEN = .75;
    public static final double GUARD_18_DAMAGE_TAKEN = .82;
    public static final double GUARD_INK_SUB_DAMAGE_TAKEN = .892;
    public static final double MIN_INCOMING_DAMAGE_MULTIPLIER = .3;
    public static final int PORTAL_TRAVEL_REUSE_TICKS = 40;

    public static int effectiveCooldownTicks(int baseTicks, double skillHaste, double legacyReduction) {
        if (baseTicks <= 0) return 0;
        double reduced = Double.isFinite(legacyReduction)
                ? Math.clamp(legacyReduction, 0, ModAttributes.MAX_COOLDOWN_REDUCTION) : 0;
        return Math.max(MIN_POSITIVE_COOLDOWN,
                (int) (baseTicks * (1 - reduced / 100) * SKILL_HASTE_REFERENCE / (SKILL_HASTE_REFERENCE + skillHaste)));
    }

    public static int effectiveCooldownTicks(ServerPlayer player, PlayerData data, int baseTicks) {
        return effectiveCooldownTicks(baseTicks, AttributeSpecializations.skillHaste(
                data.firstGroupAttribute("cooldown"), data.specialization("cooldown")),
                player.getAttributeValue(ModAttributes.COOLDOWN_REDUCTION));
    }
    private interface Task {boolean tick(long now);default void cancel(){}}
    /** Skill-owned passenger physics; null limits interrupt, zero limits stop at real contact. */
    public interface DashEscort {
        Vec3 limit(Vec3 step);
        void move(Vec3 step);
        void finish(boolean contactAllowed);
    }
    private static final class Owner {
        ServerPlayer player;
        final String role;
        final ServerLevel level;
        // Only when reconnect is supported. Ephemeral previews must not accumulate through a round.
        final Set<Cast> liveCasts;
        final List<Task> tasks=new ArrayList<>();final Map<String,Memory> memory=new HashMap<>();
        Cast preparing,winding;
        Cast groundMotion;
        boolean brake;
        AbilitySkill chainedFrom;
        com.myriad.character.skills.cendu.TideEvasion evasion;
        AbilitySkill motionFollowUp;
        double groundWorkLeft;
        BiPredicate<LivingEntity, Vec3> dashGuard;
        int activeLeap;
        long leapInputUntil;
        Vec3 leapStop;
        int pendingWindup;String pending="";long pendingUntil,channelUntil,motionUntil,lastCast=-100,channelImpulse;int channelToken,motionToken,castToken;Vec3 channelOrigin;
        Owner(ServerPlayer p) {
            player = p;
            role = PlayerDataProvider.get(p).getCharacterId();
            level = p.level();
            liveCasts = com.myriad.game.duel.Duels.participant(p.getUUID())
                    ? Collections.newSetFromMap(new WeakHashMap<>()) : null;
        }
    }
    /** Skill-private scratch space. Removing one skill never removes another skill's state. */
    public static final class Memory {
        public long until,cooldown,last;public int count;public double distance;
        public UUID target;public String tag="";public Vec3 point,lastPosition;
        public final Map<UUID,Long> targets=new HashMap<>();
        public Set<Integer> castTokens;
    }
    private record Debuff(LivingEntity target,Identifier id,long until){}
    private static Owner owner(ServerPlayer p){
        Owner o=OWNERS.get(p.getUUID());String role=PlayerDataProvider.get(p).getCharacterId();
        // First use creates runtime bookkeeping only: it must not cleanse the player's CC.
        if(o==null){o=new Owner(p);OWNERS.put(p.getUUID(),o);}
        else if(o.player!=p||o.level!=p.level()||!Objects.equals(o.role,role)){clear(p);o=new Owner(p);OWNERS.put(p.getUUID(),o);}return o;
    }
    /** Keep the same tasks, cast IDs, action progress and hit receipts across a duel reconnect. */
    public static void reconnect(ServerPlayer previous, ServerPlayer player) {
        var owner = OWNERS.get(player.getUUID());
        if (owner != null && owner.player == previous && "keheng".equals(owner.role)) {
            clear(previous);
            owner = null;
        }
        if (owner != null && owner.player == previous && owner.liveCasts != null) {
            owner.player = player;
            for (var cast : owner.liveCasts) cast.player = player;
        }
        for (var flight : ACTIVE_FLIGHTS.values()) {
            if (flight.entityOwner == previous) flight.entityOwner = player;
        }
        DEBUFFS.replaceAll(d -> d.target == previous ? new Debuff(player, d.id, d.until) : d);
        com.myriad.character.skills.keheng.KehengTimeFields.reconnect(previous, player);
        com.myriad.combat.effect.WindWallSystem.reconnect(previous, player);
    }

    public static void clearAfterDeath(ServerPlayer player) {
        clear(player, true);
    }

    public static void clear(ServerPlayer player) {
        clear(player, false);
    }

    private static void clear(ServerPlayer p, boolean died) {
        // A death snapshot still needs the current cast before the owner's tasks are released.
        if (died) com.myriad.character.skills.keheng.KehengTimeFields.death(p);
        GuState.clear(p, died);
        Owner old=OWNERS.remove(p.getUUID());
        AbilityVisuals.cancel(p);
        com.myriad.combat.VanillaMeleeAttack.cancelBuffered(p);
        com.myriad.combat.MagicBullet.clearFor(p.getUUID());
        if(p.connection!=null)Packets.sendToPlayer(p,new NetworkSetup.MagicBulletCooldownPayload(0,1));
        com.myriad.character.skills.qinuo.QinuoState.clear(p);
        com.myriad.character.skills.huzuo.TwinState.clear(p);
        com.myriad.character.skills.jie.JieState.clear(p);
        com.myriad.character.skills.shuo.ShuoCombat.clear(p);
        com.myriad.character.skills.cendu.CenduTideCrests.clear(p);
        com.myriad.character.skills.yike.YikeRework.clear(p);
        com.myriad.character.skills.rivet.RivetRework.clear(p);
        com.myriad.character.skills.luoxia.LuoxiaBow.clear(p);
        com.myriad.character.skills.yunsheng.CovenantLink.clear(p);
        com.myriad.character.skills.xuanchen.InkPortals.clear(p);
        com.myriad.character.skills.yingxiao.ShadowClones.clear(p);
        com.myriad.character.skills.yingxiao.DeathMark.clear(p);
        com.myriad.character.skills.sulan.WindEyes.clear(p);
        com.myriad.character.skills.sulan.GaleThrustSkill.clear(p);
        com.myriad.character.skills.sulan.SulanAudio.clear(p);
        com.myriad.character.skills.sulan.SulanDrill.clear(p);
        com.myriad.character.skills.fenjue.FurnaceHeat.clear(p);
        com.myriad.character.skills.fenjue.vfx.FlameTrails.clear(p);
        com.myriad.character.skills.lingyuan.EmbeddedSwords.clear(p);
        com.myriad.character.skills.tianxing.ThunderCircuit.clear(p);
        com.myriad.character.skills.chixiao.ChixiaoValor.clear(p);
        com.myriad.character.skills.hanze.FrostShatter.clear(p);
        com.myriad.character.skills.hanze.IceBarriers.clear(p);
        com.myriad.character.skills.qingluo.SpiritBuds.clear(p);
        com.myriad.character.skills.qingluo.BorrowedLife.clear(p);
        com.myriad.character.skills.fenjue.vfx.FlameHitVisuals.clear(p);
        SkillChargeSystem.clear(p);
        com.myriad.character.skills.keheng.KehengTimeFields.clear(p);
        com.myriad.character.skills.keheng.KehengState.clear(p,died);
        ActionTime.clearOwner(p.getUUID());
        OWNERS.remove(p.getUUID());
        if(old!=null){if(old.preparing!=null)old.preparing.cancelCast();
            ACTIVE_FLIGHTS.values().removeIf(f -> f.ownerObj == old || (f.arrow == null && f.entityOwner == p));
            for(var task:new ArrayList<>(old.tasks))task.cancel();old.tasks.clear();old.memory.clear();p.removeEffect(MobEffects.INVISIBILITY);
            for(var debuff:new ArrayList<>(DEBUFFS))if(FirstGroupSkills.candidates(old.role).stream()
                    .anyMatch(skill->debuff.id.getPath().equals("ability_slow_"+skill.getId()+"_"+p.getUUID()))){
                var attr=debuff.target.getAttribute(Attributes.MOVEMENT_SPEED);if(attr!=null)attr.removeModifier(debuff.id);DEBUFFS.remove(debuff);
            }
            if(old.motionUntil>DuelClock.now(p))p.setDeltaMovement(Vec3.ZERO);
            com.myriad.combat.effect.WindWallSystem.clearFor(p.getUUID());
            Packets.sendToPlayer(p,new NetworkSetup.DashPayload(0,0,0,-1));}
        var d=PlayerDataProvider.get(p);
        for(String key:new ArrayList<>(d.getBuffs().keySet()))if((key.startsWith("g1_")&&!key.startsWith("g1_attribute_"))||key.startsWith("g2_")||key.equals("sulan_passive_ready"))d.setBuff(key,0);
        PlayerDataProvider.get(p).setPlacementType(0);
    }
    public static void clearAll(){GuState.clearAll();for(var owner:new ArrayList<>(OWNERS.values()))clear(owner.player);
        com.myriad.character.skills.qinuo.QinuoState.clearAll();
        com.myriad.character.skills.huzuo.TwinState.clearAll();
        OWNERS.clear();ACTIVE_FLIGHTS.clear();ActionTime.clearAll();com.myriad.character.skills.shuo.ShuoBladeMarks.clearAll();com.myriad.character.skills.cendu.CenduTideCrests.clearAll();com.myriad.character.skills.rivet.RivetBarricades.clearAll();com.myriad.character.skills.rivet.RivetInertia.clearAll();com.myriad.character.skills.rivet.RivetInputBuffer.clearAll();com.myriad.character.skills.keheng.KehengTimeFields.clearAll();com.myriad.character.skills.sulan.WindEyes.clearAll();com.myriad.character.skills.sulan.GaleThrustSkill.clearAll();com.myriad.character.skills.sulan.SulanAudio.clearAll();com.myriad.character.skills.sulan.SulanDrill.clearAll();com.myriad.character.skills.fenjue.FurnaceHeat.clearAll();com.myriad.character.skills.fenjue.vfx.FlameTrails.clearAll();com.myriad.character.skills.lingyuan.EmbeddedSwords.clearAll();com.myriad.character.skills.tianxing.ThunderCircuit.clearAll();com.myriad.character.skills.chixiao.ChixiaoValor.clearAll();com.myriad.character.skills.hanze.FrostShatter.clearAll();com.myriad.character.skills.hanze.IceBarriers.clearAll();com.myriad.character.skills.qingluo.SpiritBuds.clearAll();com.myriad.character.skills.qingluo.BorrowedLife.clearAll();com.myriad.character.skills.rivet.RivetPush.clearAll();com.myriad.character.skills.yunsheng.CovenantLink.clearAll();com.myriad.character.skills.xuanchen.InkPortals.clearAll();com.myriad.character.skills.yingxiao.ShadowClones.clearAll();com.myriad.character.skills.yingxiao.DeathMark.clearAll();com.myriad.character.skills.yike.RefractionPrisms.clearAll();for(var d:DEBUFFS){var a=d.target.getAttribute(Attributes.MOVEMENT_SPEED);if(a!=null)a.removeModifier(d.id);}DEBUFFS.clear();}
    public static void cleanup(){
        ACTIVE_FLIGHTS.values().removeIf(flight -> flight.arrow != null
                && (flight.arrow.isRemoved() || !flight.arrow.isAlive() || flight.arrow.level() != flight.level));
        for(var debuff:new ArrayList<>(DEBUFFS))if(expired(debuff)){
            var a=debuff.target.getAttribute(Attributes.MOVEMENT_SPEED);if(a!=null)a.removeModifier(debuff.id);DEBUFFS.remove(debuff);
        }
        for (var owner : new ArrayList<>(OWNERS.values())) {
            if (com.myriad.game.duel.DuelCombat.frozen(owner.player)) continue;
            if (!valid(owner.player) || owner.level != owner.player.level()
                    || !Objects.equals(PlayerDataProvider.get(owner.player).getCharacterId(), owner.role)) clear(owner.player);
        }
    }
    private static boolean expired(Debuff debuff) {
        if (com.myriad.game.duel.DuelCombat.frozen(debuff.target)) return false;
        return !ModState.isEnabled() || !debuff.target.isAlive() || debuff.target.isRemoved()
                || DuelClock.now(debuff.target) >= debuff.until;
    }
    public static boolean valid(ServerPlayer p){
        return ModState.isActiveFor(p)&&p.isAlive()&&!p.isRemoved()&&!p.isSpectator()
                && TrainingGround.canFight(p);
    }
    private static InputFailure controlFailure(ServerPlayer player, PlayerData data) {
        if (data.getBuff("g1_stun") > 0) return InputFailure.STUN;
        return SilenceSystem.isSilenced(player) ? InputFailure.SILENCE : null;
    }

    private static InputFailure resourceFailure(Cast cast) {
        if ("fenjue".equals(cast.skill.role()) && !cast.skill.isUltimate()
                && !com.myriad.character.skills.fenjue.FurnaceHeat.canCastMinor(cast.player)) {
            return InputFailure.CHANNEL;
        }
        boolean freeUaRecast = cast.skill.getId().equals("g2_chixiao_ua")
                && com.myriad.character.skills.chixiao.ChixiaoValor.hasUaRecast(cast.player);
        if (!TrainingMode.isNoCooldown(cast.player) && !cast.skill.cooldownReady(cast)) return InputFailure.COOLDOWN;
        if (!freeUaRecast && !TrainingMode.isNoMana(cast.player)
                && cast.data.getMana() < cast.skill.manaCost(cast)) return InputFailure.MANA;
        return null;
    }

    private static boolean learned(PlayerData d,AbilitySkill skill){return skill.baseAvailable()||d.skillLevel(skill.getId())>0;}
    /** Independent flights consume both explicit action sources and current spatial fields. */
    public static double projectileRate(ServerPlayer p,UUID flight,Vec3 position,long now){
        if (flight != null && p != null) {
            ActiveFlight existing = ACTIVE_FLIGHTS.get(flight);
            if (existing != null && !existing.shattered) {
                existing.moveTo(position, null, now);
            } else if (existing == null) {
                Task task = CURRENT_TASK.get();
                Owner activeOwner = CURRENT_OWNER.get();
                if (task != null && activeOwner != null && activeOwner.player == p) {
                    ACTIVE_FLIGHTS.put(flight, new ActiveFlight(flight, p, p.level(), position, activeOwner, task, null, null));
                }
            }
        }
        return Math.min(ActionTime.multiplier(flight,now),com.myriad.character.skills.keheng.KehengTimeFields.projectileRate(p,position,now));
    }

    public static void registerProjectile(UUID flightId, net.minecraft.world.entity.Entity owner, ServerLevel level,
                                          Vec3 position, Runnable onDestroy) {
        if (flightId == null || level == null || position == null) return;
        Owner ownerObj = owner instanceof ServerPlayer sp ? OWNERS.get(sp.getUUID()) : null;
        ACTIVE_FLIGHTS.put(flightId, new ActiveFlight(flightId, owner, level, position, ownerObj, null, onDestroy, null));
    }

    public static void updateProjectilePosition(UUID flightId, Vec3 position) {
        if (flightId == null || position == null) return;
        ActiveFlight entry = ACTIVE_FLIGHTS.get(flightId);
        if (entry != null && !entry.shattered) entry.moveTo(position, null, entry.level.getGameTime());
    }

    /** A discontinuous move starts a fresh swept segment, preserving the flight's existing
     * action clock, owner and per-observer graze receipts. */
    public static boolean relocateProjectile(UUID id,ServerPlayer owner,Vec3 point,Vec3 direction) {
        var flight=ACTIVE_FLIGHTS.get(id);
        if (flight==null || flight.entityOwner!=owner || flight.level!=owner.level()
                || flight.arrow!=null || flight.task!=null || flight.shattered
                || !Double.isFinite(point.lengthSqr()) || !(Math.abs(direction.lengthSqr()-1)<1e-6)) return false;
        flight.prevPosition=flight.position=point;
        flight.direction=direction;
        flight.lastMoveTick=flight.level.getGameTime();
        return true;
    }

    public static void trackArrow(net.minecraft.world.entity.projectile.arrow.AbstractArrow arrow) {
        if (arrow == null || arrow.isRemoved() || !arrow.isAlive() || !(arrow.level() instanceof ServerLevel serverLevel)) return;
        UUID id = arrow.getUUID();
        ActiveFlight existing = ACTIVE_FLIGHTS.get(id);
        if (existing != null && !existing.shattered) {
            existing.moveTo(arrow.position(), arrow.getDeltaMovement(), serverLevel.getGameTime());
            return;
        }
        ACTIVE_FLIGHTS.put(id, new ActiveFlight(id, arrow.getOwner(), serverLevel, arrow.position(), null, null,
                () -> { if (!arrow.isRemoved()) arrow.discard(); }, arrow));
    }

    public static void untrackProjectile(UUID flightId) {
        if (flightId != null) ACTIVE_FLIGHTS.remove(flightId);
    }

    public static void clearTrackedProjectiles() {
        ACTIVE_FLIGHTS.clear();
    }

    static void bindFlightVisual(Cast cast, int instance) {
        Task task = CURRENT_TASK.get();
        if (task == null || instance <= 0) return;
        for (ActiveFlight entry : ACTIVE_FLIGHTS.values()) {
            if (entry.task == task && !entry.shattered) {
                entry.visualCast = cast;
                entry.visualInstance = instance;
            }
        }
    }

    public static List<ProjectileSnapshot> trackedProjectiles(ServerLevel level) {
        if (level == null || ACTIVE_FLIGHTS.isEmpty()) return List.of();
        List<ProjectileSnapshot> snapshots = new ArrayList<>();
        var it = ACTIVE_FLIGHTS.entrySet().iterator();
        while (it.hasNext()) {
            ActiveFlight entry = it.next().getValue();
            if (entry.shattered) { it.remove(); continue; }
            if (entry.arrow != null) {
                if (entry.arrow.isRemoved() || !entry.arrow.isAlive() || entry.arrow.level() != entry.level) {
                    it.remove();
                    continue;
                }
                entry.moveTo(entry.arrow.position(), entry.arrow.getDeltaMovement(), level.getGameTime());
            } else if (entry.ownerObj != null && (OWNERS.get(entry.ownerObj.player.getUUID()) != entry.ownerObj
                    || (entry.task != null && !entry.ownerObj.tasks.contains(entry.task)))) {
                it.remove();
                continue;
            }
            if (entry.level == level) {
                snapshots.add(new ProjectileSnapshot(entry.flightId, entry.entityOwner, entry.level,
                        entry.position, entry.prevPosition, entry.direction));
            }
        }
        return snapshots;
    }

    public static boolean shatterProjectile(UUID flightId) {
        if (flightId == null) return false;
        ActiveFlight entry = ACTIVE_FLIGHTS.remove(flightId);
        if (entry == null || entry.shattered) return false;
        entry.shattered = true;
        if (entry.destroyAction != null) {
            entry.destroyAction.run();
            return true;
        }
        if (entry.ownerObj != null && entry.task != null) {
            entry.ownerObj.tasks.remove(entry.task);
            entry.task.cancel();
            ActionTime.clearTarget(flightId);
            if (entry.visualCast != null && entry.visualInstance > 0) {
                AbilityVisuals.finishFlight(entry.visualCast, entry.visualInstance);
            }
            return true;
        }
        return false;
    }
    public static Cast context(ServerPlayer p,AbilitySkill skill){return new Cast(p,PlayerDataProvider.get(p),skill,owner(p));}
    private static AbilitySkill passive(ServerPlayer p){var d=PlayerDataProvider.get(p);if(!FirstGroupSkills.active(d.getCharacterId()))return null;
        var n=FirstGroupSkills.selected(d.getCharacterId(),0,d.getSkillLevels());return n!=null&&d.skillLevel(n.getId())>0?n:null;}
    public static void request(ServerPlayer p,PlayerData d,AbilitySkill skill){
        var realmTrial = com.myriad.game.GameManager.realmTrial();
        if (realmTrial != null && realmTrial.seated(p.getUUID())) return;
        request(p,d,skill,skill.commitWindupTicks(p));
    }
    /** Server-owned delayed-payment policy. The ordinary input entry remains immediate.
     * No client packet supplies this duration; future skill modules may select it explicitly. */
    public static Cast request(ServerPlayer p,PlayerData d,AbilitySkill skill,int windupTicks){
        if(windupTicks<0)throw new IllegalArgumentException("Negative windup");
        if(!valid(p)||!skill.role().equals(d.getCharacterId())||skill.isPassive())return null;
        var selected=FirstGroupSkills.resolve(CharacterType.byId(d.getCharacterId()),skill.slot(),d.getSkillLevels());
        if(selected!=skill)return null;
        if(ChixiaoValor.isBracing(p)){InputFailure.CHANNEL.send(p);return null;}
        var control = controlFailure(p,d);
        if(!skill.canCastWhileControlled() && control != null){control.send(p);return null;}
        if(!TrainingMode.isEnabled(p)&&!learned(d,skill)&&!com.myriad.character.skills.jie.JieState.innerKey(p,skill)){InputFailure.UNLEARNED.send(p);return null;}
        Cast c=context(p,skill);Owner o=c.owner;
        if (skill.role().equals("keheng") && com.myriad.character.skills.keheng.KehengState.blocked(c)) return null;
        int recovery = inputRecoveryRemaining(p, skill);
        long ready = c.now() + recovery;
        if(ShuoCombat.blocked(p)){
            if(ShuoCombat.buffer(c, resourceFailure(c)==null, ready))return null;
            InputFailure.LINK.send(p);return null;
        }
        if(skill.recastAvailable(c)&&(!SkillChargeSystem.active(p)||skill.recastDuringChannel())){
            if(d.getBuff("g1_root")>0&&!skill.recastWhileRooted()){InputFailure.ROOT.send(p);return null;}
            if(moving(p)&&!skill.recastWhileMoving()){InputFailure.LINK.send(p);return null;}
            ShuoCombat.discardInput(p);
            com.myriad.game.arena.CloudforgeEvents.interrupt(p);
            skill.recast(c);SkillPresentation.cast(p,skill);PlayerDataProvider.syncToClient(p);return null;}
        if(o.preparing!=null&&skill.interruptPreparation(c))o.preparing.cancelCast();
        boolean parallel=o.preparing!=null&&skill.castsDuringWindup(c);
        if(!parallel){
            if(SkillChargeSystem.active(p)){InputFailure.CHANNEL.send(p);return null;}
            boolean controlBreak=skill.canCastWhileControlled()&&controlled(p);
            if(o.preparing!=null||o.channelUntil>c.now()){InputFailure.CHANNEL.send(p);return null;}
            if((o.groundMotion!=null || moving(p)) && resourceFailure(c)==null && skill.bufferDuringMotion(c))return null;
            if(o.groundMotion!=null && !moving(p)){InputFailure.LINK.send(p);return null;}
            if (!controlBreak && moving(p) && !skill.canCastDuringMotion(c)) {InputFailure.LINK.send(p);return null;}
            if (!controlBreak && o.chainedFrom==null && c.now() < ready) {
                if (skill.role().equals("shuo") && !moving(p) && resourceFailure(c)==null && ShuoCombat.bufferCounter(c, ready)) return null;
                InputFailure.LINK.send(p);return null;
            }
        }else if(moving(p)){InputFailure.LINK.send(p);return null;}
        var resource = resourceFailure(c);
        if(resource!=null){resource.send(p);return null;}
        if(skill.needsPoint()){
            o.pending=skill.getId();o.pendingWindup=windupTicks;o.pendingUntil=c.now()+200;d.setPlacementType(100+skill.index());
            skill.selectionPose(c,true);PlayerDataProvider.syncToClient(p);return null;
        }
        begin(c,windupTicks);
        return c;
    }
    public static void confirm(ServerPlayer p){
        var realmTrial = com.myriad.game.GameManager.realmTrial();
        if (realmTrial != null && realmTrial.seated(p.getUUID())) return;
        var o=owner(p);var skill=FirstGroupSkills.byId(o.pending);if(skill==null)return;
        var d=PlayerDataProvider.get(p);if(!valid(p)||!skill.role().equals(d.getCharacterId())){cancel(p);return;}
        if(FirstGroupSkills.resolve(CharacterType.byId(d.getCharacterId()),skill.slot(),d.getSkillLevels())!=skill){cancel(p);return;}
        if(!TrainingMode.isEnabled(p)&&!learned(d,skill)){InputFailure.UNLEARNED.send(p);cancel(p);return;}
        Cast c=context(p,skill);
        if(o.preparing!=null&&skill.interruptPreparation(c))o.preparing.cancelCast();
        boolean parallel=o.preparing!=null&&skill.castsDuringWindup(c);
        var control = controlFailure(p,d);
        if(control!=null){control.send(p);return;}
        if (skill.role().equals("keheng") && com.myriad.character.skills.keheng.KehengState.busy(p, skill.index())) return;
        if(ChixiaoValor.isBracing(p)||(!parallel&&o.channelUntil>c.now())){InputFailure.CHANNEL.send(p);return;}
        if(moving(p)||(!parallel&&inputRecoveryRemaining(p,skill)>0)){InputFailure.LINK.send(p);return;}
        var resource = resourceFailure(c);
        if(resource!=null){resource.send(p);return;}
        c.point=c.point(skill.pointRange(c));if(c.point==null){InputFailure.POINT.send(p);return;}
        begin(c,o.pendingWindup);
    }
    public static void cancel(ServerPlayer p){ShuoCombat.cancelInput(p);var o=owner(p);if(o.preparing!=null)o.preparing.cancelCast();if(o.winding!=null)o.winding.cancelCast();
        var selected=FirstGroupSkills.byId(o.pending);if(selected!=null)selected.selectionPose(context(p,selected),false);
        o.pending="";PlayerDataProvider.get(p).setPlacementType(0);PlayerDataProvider.syncToClient(p);
        com.myriad.character.skills.sulan.GaleThrustSkill.cancelWindow(p);}
    private static void begin(Cast c,int windupTicks){
        if(!c.skill.canRelease(c)){c.skill.releaseRejection(c).send(c.player);c.phase=Phase.CANCELLED;return;}
        boolean parallel=windupTicks==0&&c.owner.preparing!=null&&c.skill.castsDuringWindup(c);
        ShuoCombat.discardInput(c.player);
        c.owner.pending="";if(!parallel&&!c.skill.skipsInputRecovery())c.owner.lastCast=c.now();c.castToken=++c.owner.castToken;c.data.setPlacementType(0);
        c.accepted=true;c.parallel=parallel;if(!parallel)c.owner.preparing=c;
        c.skill.preparing(c);
        if (c.skill instanceof com.myriad.character.skills.cendu.MeasureTide && windupTicks>0)
            windupTicks=com.myriad.character.skills.cendu.MeasureTide.duration(c,windupTicks);
        if(windupTicks>0)c.windup(windupTicks,c.skill.windupWalkFactor(c),c::commit);
        else c.commit();
    }
    public enum Phase { REQUESTED, WINDUP, COMMITTED, COMPLETED, CANCELLED }
    /** Why an actionDash stopped; wall obstacles are distinct from forced interruption. */
    public enum DashOutcome { COMPLETED, WALL_STOPPED, INTERRUPTED }
    public static void tick(ServerPlayer p){
        if(!valid(p)||!FirstGroupSkills.active(PlayerDataProvider.get(p).getCharacterId())){if(OWNERS.containsKey(p.getUUID()))clear(p);else{com.myriad.character.skills.yingxiao.ShadowClones.clear(p);com.myriad.character.skills.yingxiao.DeathMark.clear(p);com.myriad.character.skills.sulan.WindEyes.clear(p);com.myriad.character.skills.fenjue.FurnaceHeat.clear(p);com.myriad.character.skills.fenjue.vfx.FlameTrails.clear(p);com.myriad.character.skills.lingyuan.EmbeddedSwords.clear(p);com.myriad.character.skills.tianxing.ThunderCircuit.clear(p);com.myriad.character.skills.chixiao.ChixiaoValor.clear(p);com.myriad.character.skills.hanze.FrostShatter.clear(p);com.myriad.character.skills.hanze.IceBarriers.clear(p);com.myriad.character.skills.qingluo.SpiritBuds.clear(p);com.myriad.character.skills.qingluo.BorrowedLife.clear(p);com.myriad.character.skills.xuanchen.InkPortals.clear(p);}return;}
        com.myriad.character.skills.qingluo.BorrowedLife.tick(p);
        com.myriad.character.skills.keheng.KehengTimeFields.refreshActor(p);
        Owner o=owner(p);long now=DuelClock.now(p);var d=PlayerDataProvider.get(p);
        if(o.channelUntil>=now&&o.channelUntil>0&&(d.getBuff("g1_stun")>0
                ||com.myriad.combat.effect.SilenceSystem.isSilenced(p)
                ||o.channelOrigin!=null&&p.position().subtract(o.channelOrigin).multiply(1,0,1).lengthSqr()>.64
                ||KnockbackBuffer.recentlyForced(p)&&KnockbackBuffer.impulseToken(p)!=o.channelImpulse)){
            o.channelToken++;o.channelUntil=0;d.setBuff("g1_channel",0);
            if(o.preparing!=null)o.preparing.cancelCast();
            SkillChargeSystem.clear(p);
        }
        for(Task task:new ArrayList<>(o.tasks)){
            if(OWNERS.get(p.getUUID())!=o)break;
            if(o.tasks.contains(task)){
                Task prevTask=CURRENT_TASK.get();Owner prevOwner=CURRENT_OWNER.get();
                CURRENT_TASK.set(task);CURRENT_OWNER.set(o);
                try{if(!task.tick(now))o.tasks.remove(task);}
                finally{if(prevTask==null)CURRENT_TASK.remove();else CURRENT_TASK.set(prevTask);
                    if(prevOwner==null)CURRENT_OWNER.remove();else CURRENT_OWNER.set(prevOwner);}
            }
        }
        com.myriad.character.skills.keheng.KehengState.tick(p);
        GuState.tick(p);
        com.myriad.character.skills.qinuo.QinuoState.tick(p);
        com.myriad.character.skills.huzuo.TwinState.tick(p);
        com.myriad.character.skills.jie.JieState.tick(p);
        com.myriad.character.skills.shuo.ShuoCombat.tick(p);
        com.myriad.character.skills.cendu.CenduTideCrests.tick(p);
        com.myriad.character.skills.yike.YikeRework.tick(p);
        com.myriad.character.skills.rivet.RivetRework.tick(p);
        com.myriad.character.skills.luoxia.LuoxiaBow.tick(p);
        com.myriad.character.skills.yunsheng.CovenantLink.tick(p);
        com.myriad.character.skills.xuanchen.InkPortals.tick(p);
        com.myriad.character.skills.yingxiao.ShadowClones.tick(p);
        com.myriad.character.skills.yingxiao.DeathMark.tick(p);
        com.myriad.character.skills.sulan.WindEyes.tick(p);
        com.myriad.character.skills.fenjue.FurnaceHeat.tick(p);
        com.myriad.character.skills.fenjue.vfx.FlameTrails.tick(p);
        com.myriad.character.skills.lingyuan.EmbeddedSwords.tick(p);
        com.myriad.character.skills.tianxing.ThunderCircuit.tick(p);
        com.myriad.character.skills.chixiao.ChixiaoValor.tick(p);
        com.myriad.character.skills.hanze.FrostShatter.tick(p);
        com.myriad.character.skills.hanze.IceBarriers.tick(p);
        com.myriad.character.skills.qingluo.SpiritBuds.tick(p);
        var passive=passive(p);if(passive!=null)passive.tickPassive(context(p,passive));
        if(!o.pending.isEmpty()&&now>o.pendingUntil){cancel(p);}
        if(!o.pending.isEmpty()&&now%AbilityVisualLifetime.SELECTION_PERIOD==0){var skill=FirstGroupSkills.byId(o.pending);if(skill!=null){Cast c=context(p,skill);Vec3 point=c.point(skill.pointRange(c));
            skill.selectionPose(c,d.getBuff("g1_stun")==0&&!com.myriad.combat.effect.SilenceSystem.isSilenced(p));
            c.point=point;if(point!=null&&!skill.canRelease(c))point=null;
            AbilityVisuals.selection(c, point, skill.pointRange(c), point == null ? 0 : skill.previewRadius(c));
        }}
        if(now%10==0){for(var debuff:new ArrayList<>(DEBUFFS))if(expired(debuff)){
            var a=debuff.target.getAttribute(Attributes.MOVEMENT_SPEED);if(a!=null)a.removeModifier(debuff.id);DEBUFFS.remove(debuff);}}
    }
    public static double ordinarySlowRate(LivingEntity t){
        var a=t.getAttribute(Attributes.MOVEMENT_SPEED);if(a==null)return 1;
        double rate=1;
        for(var modifier:a.getModifiers())if(modifier.amount()<0&&modifier.operation()==AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL
                &&(modifier.id().getPath().startsWith("ability_slow_")||modifier.id().getPath().equals("effect.slowness")))rate*=1+modifier.amount();
        return Math.max(.0001,rate);
    }
    /** 净化目标身上所有技能减速与原版缓慢效果（保留加速效果）。 */
    public static void cleanseSlows(LivingEntity target) {
        if (target == null) return;
        if (target instanceof ServerPlayer hero) DeathRecaps.endControls(hero, hero.level().getGameTime(), 1);
        target.removeEffect(MobEffects.SLOWNESS);
        var attr = target.getAttribute(Attributes.MOVEMENT_SPEED);
        if (attr != null) {
            for (var mod : new ArrayList<>(attr.getModifiers())) {
                if (mod.amount() < 0 && mod.operation() == AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL
                        && (mod.id().getPath().startsWith("ability_slow_") || mod.id().getPath().equals("effect.slowness"))) {
                    attr.removeModifier(mod.id());
                }
            }
        }
        DEBUFFS.removeIf(d -> d.target == target && attr != null && !attr.hasModifier(d.id));
    }
    /** 净化目标身上的禁锢状态（g1_root 与伴随的原版缓慢）。 */
    public static void cleanseRoot(LivingEntity target) {
        if (target == null) return;
        target.removeEffect(MobEffects.SLOWNESS);
        if (target instanceof ServerPlayer hero) {
            DeathRecaps.endControls(hero, hero.level().getGameTime(), 4);
            PlayerDataProvider.get(hero).setBuff("g1_root", 0);
        }
    }
    public static Cast winding(ServerPlayer p){var o=OWNERS.get(p.getUUID());return o==null?null:o.winding;}
    public static String preparingSkill(ServerPlayer p){var o=OWNERS.get(p.getUUID());return o==null||o.preparing==null?"":o.preparing.skill.getId();}
    /** Read-only HUD query. Never allocate an owner or a cast just to inspect a passive. */
    public static int memoryCooldown(ServerPlayer p, String skillId, String key) {
        var owner = OWNERS.get(p.getUUID());
        if (owner == null || owner.player != p) return 0;
        var memory = owner.memory.get(skillId + "/" + key);
        return memory == null ? 0 : Math.clamp(memory.cooldown - DuelClock.now(p), 0, Integer.MAX_VALUE);
    }

    public static int castToken(ServerPlayer p){var o=OWNERS.get(p.getUUID());return o==null?0:o.castToken;}
    public static boolean channeling(ServerPlayer p){var o=OWNERS.get(p.getUUID());return o!=null&&o.channelUntil>DuelClock.now(p);}
    /** Remaining global input-recovery (GCD) ticks before {@code skill} may start a fresh cast. */
    public static int inputRecoveryRemaining(ServerPlayer p, AbilitySkill skill) {
        if (p == null || skill == null) return 0;
        int ticks = skill.inputRecoveryTicks();
        if (ticks <= 0) return 0;
        Owner o = OWNERS.get(p.getUUID());
        if (o == null || o.player != p || o.level != p.level()
                || !Objects.equals(o.role, PlayerDataProvider.get(p).getCharacterId())) return 0;
        return (int) Math.max(0L, (o.lastCast + ticks) - DuelClock.now(p));
    }
    /** Stamps the unified input-recovery (GCD) timestamp for manual/charged skill entrypoints. */
    public static void recordInputRecovery(ServerPlayer p) {
        if (p == null || !valid(p)) return;
        owner(p).lastCast = DuelClock.now(p);
    }
    /**
     * Unified pre-cast gate for manual/charged skill entrypoints that bypass {@link #request}.
     * Enforces role/branch ownership, control, learning, channel/windup/motion locks, GCD, and resource checks.
     */
    public static boolean canStartManualCast(ServerPlayer p, AbilitySkill skill) {
        if (p == null || skill == null || skill.isPassive()) return false;
        PlayerData d = PlayerDataProvider.get(p);
        if (!valid(p) || !skill.role().equals(d.getCharacterId())) return false;
        if (FirstGroupSkills.resolve(CharacterType.byId(d.getCharacterId()), skill.slot(), d.getSkillLevels()) != skill) {
            return false;
        }
        if (!skill.canCastWhileControlled() && controlFailure(p, d) != null) return false;
        if (!TrainingMode.isEnabled(p) && !learned(d, skill)) return false;
        if (SkillChargeSystem.active(p)) return false;
        Cast c = context(p, skill);
        Owner o = c.owner;
        boolean controlBreak = skill.canCastWhileControlled() && controlled(p);
        if (ChixiaoValor.isBracing(p) || o.preparing != null || o.channelUntil > c.now()) return false;
        if (!controlBreak && moving(p) && !skill.canCastDuringMotion(c)) return false;
        if (!controlBreak && inputRecoveryRemaining(p, skill) > 0) return false;
        return resourceFailure(c) == null;
    }
    /** Movement already in flight must not displace a stationary caster. A new impulse takes priority. */
    public static boolean locksWindupMovement(ServerPlayer player) {
        Owner owner = OWNERS.get(player.getUUID());
        return owner != null && owner.player == player && owner.level == player.level()
                && owner.channelOrigin != null && owner.channelUntil > DuelClock.now(player)
                && owner.dashGuard == null && SkillChargeSystem.active(player)
                && KnockbackBuffer.impulseToken(player) == owner.channelImpulse;
    }

    /** Ignore coordinates until the owner has consumed the server's terminal sample. */
    public static boolean ownsLeapPosition(ServerPlayer player) {
        Owner owner = OWNERS.get(player.getUUID());
        return owner != null && owner.player == player && owner.level == player.level()
                && (owner.activeLeap == owner.motionToken && owner.activeLeap != 0
                    || owner.leapStop != null && DuelClock.now(player) < owner.leapInputUntil);
    }

    public static void acknowledgeLeapStop(ServerPlayer player, int token, boolean reached) {
        Owner owner = OWNERS.get(player.getUUID());
        if (owner == null || owner.player != player || owner.level != player.level()
                || owner.motionToken != token || owner.leapStop == null) return;
        boolean waiting = DuelClock.now(player) < owner.leapInputUntil;
        owner.leapStop = null;
        if (waiting && !reached) {
            Vec3 at = player.position();
            player.connection.teleport(at.x, at.y, at.z, player.getYRot(), player.getXRot());
        }
    }

    public static int motionRemaining(ServerPlayer p){var o=OWNERS.get(p.getUUID());return o==null?0:(int)Math.clamp(o.motionUntil-DuelClock.now(p),0,Integer.MAX_VALUE);}
    public static boolean moving(ServerPlayer p){var o=OWNERS.get(p.getUUID());return o!=null&&o.motionUntil>DuelClock.now(p);}
    /** Only clipped, hostile attack segments can establish an evasion. */
    public static void attackTrace(ServerPlayer attacker, Vec3 start, Vec3 end, double padding) {
        for (var o : OWNERS.values()) {
            if (o.evasion != null && o.level == attacker.level() && o.player != attacker)
                o.evasion.trace(attacker, start, end, padding);
        }
    }

    private static boolean intercepted(ServerPlayer mover, Vec3 step) {
        var data = PlayerDataProvider.get(mover);
        if (data.getBuff("g1_unstoppable") > 0 || data.getBuff("g1_control_immune") > 0) return false;
        return OWNERS.values().stream()
                .filter(o -> o.dashGuard != null && o.winding != null && o.player != mover && o.level == mover.level())
                .filter(o -> o.player.distanceToSqr(mover) < 64 && valid(o.player))
                .sorted(Comparator.comparingDouble(o -> o.player.distanceToSqr(mover)))
                .anyMatch(o -> o.dashGuard.test(mover, step));
    }
    public static boolean isSlowed(LivingEntity target){
        if(target==null)return false;
        if(target.hasEffect(MobEffects.SLOWNESS))return true;
        var speed=target.getAttribute(Attributes.MOVEMENT_SPEED);
        if(speed==null)return false;
        long now=DuelClock.now(target);
        return DEBUFFS.stream().anyMatch(down->down.target==target&&down.until>now
                &&speed.getModifier(down.id)!=null&&speed.getModifier(down.id).amount()<0);
    }
    /** Control only; damage-over-time and unrelated negative/positive attributes are not cleansed. */
    public static boolean controlled(ServerPlayer p){
        var d=PlayerDataProvider.get(p);
        if(d.getBuff("g1_stun")>0||d.getBuff("g1_root")>0
                ||com.myriad.combat.effect.SilenceSystem.isSilenced(p)
                ||KnockbackBuffer.recentlyForced(p))return true;
        for(var effect:List.of(MobEffects.SLOWNESS,MobEffects.LEVITATION,MobEffects.BLINDNESS,MobEffects.DARKNESS,MobEffects.MINING_FATIGUE))
            if(p.hasEffect(effect))return true;
        var speed=p.getAttribute(Attributes.MOVEMENT_SPEED);
        return speed!=null&&DEBUFFS.stream().anyMatch(down->down.target==p&&speed.getModifier(down.id)!=null&&speed.getModifier(down.id).amount()<0);
    }
    public static void cleanseControls(ServerPlayer p){
        cleanseControls(p, true);
    }
    /** An immediate cleanse may omit the usual grace period against Keheng's action slow. */
    public static void cleanseControls(ServerPlayer p, boolean actionSlowGrace){
        com.myriad.combat.effect.DeathRecaps.endControls(p,p.level().getGameTime());
        boolean stop=controlled(p);
        com.myriad.character.skills.keheng.KehengTimeFields.cleanse(p, actionSlowGrace);
        GuState.cleanse(p);
        com.myriad.character.skills.rivet.RivetPush.cleanse(p);
        var d=PlayerDataProvider.get(p);d.setBuff("g1_stun",0);d.setBuff("g1_root",0);
        for(var effect:List.of(MobEffects.SLOWNESS,MobEffects.LEVITATION,MobEffects.BLINDNESS,MobEffects.DARKNESS,MobEffects.MINING_FATIGUE))p.removeEffect(effect);
        var speed=p.getAttribute(Attributes.MOVEMENT_SPEED);
        for(var down:new ArrayList<>(DEBUFFS))if(down.target==p&&speed!=null){
            var modifier=speed.getModifier(down.id);
            if(modifier!=null&&modifier.amount()<0){speed.removeModifier(down.id);DEBUFFS.remove(down);}
        }
        com.myriad.combat.effect.SilenceSystem.cleanse(p);
        com.myriad.combat.effect.FrozenControlSystem.cleanse(p.getUUID());
        if(stop){
            var o=OWNERS.get(p.getUUID());if(o!=null){o.motionToken++;o.motionUntil=0;o.leapStop=null;}
            // Stop a currently forced trajectory on both sides, while retaining downward gravity.
            Vec3 v=new Vec3(0,Math.min(0,p.getDeltaMovement().y),0);p.setDeltaMovement(v);p.syncVelocity=true;
            Packets.sendToPlayer(p,new NetworkSetup.DashPayload((float)v.x,(float)v.y,(float)v.z,-1));
            Packets.sendToPlayer(p,new NetworkSetup.StarPullMotionPayload(0,0,0,0,0));
        }
    }
    public record Hit(ServerPlayer player,LivingEntity target,float amount,boolean basic,String skillId,boolean direct,DamageCalc.Kind kind){
        public Cast passiveContext(){var passive=AbilityRuntime.passive(player);return passive==null?null:context(player,passive);}
    }
    public static double modifyDamage(ServerPlayer p,LivingEntity target,float damage,boolean basic,String source,boolean direct,DamageCalc.Kind kind){
        if(!SkillTargets.enemy(p,target))return 1;
        var d=PlayerDataProvider.get(p);if(!FirstGroupSkills.active(d.getCharacterId()))return 1;
        double scale=com.myriad.character.skills.chixiao.ChixiaoValor.sunderMultiplier(p,target);
        if(!direct||kind==DamageCalc.Kind.TRUE)return scale;
        if(basic && direct)scale*=GuState.basicScale(p);
        scale*=com.myriad.character.skills.jie.JieState.duelBonus(p,target,basic,source);
        scale*=com.myriad.character.skills.cendu.CenduTideCrests.modifyBasicDamage(p,target,basic,direct,kind);
        var hit=new Hit(p,target,damage,basic,source,direct,kind);
        var passive=passive(p);if(passive!=null)scale*=passive.modifyDamage(hit);
        for(int slot=0;slot<4;slot++)if(FirstGroupSkills.resolve(CharacterType.byId(d.getCharacterId()),slot,d.getSkillLevels()) instanceof AbilitySkill skill
                &&d.skillLevel(skill.getId())>0)scale*=skill.modifyDamage(hit);
        return scale;
    }
    public static void hit(ServerPlayer p,LivingEntity target,float damage,boolean basic,String source,boolean direct,int kind){
        if (damage > 0 && direct) com.myriad.game.intro.Trial.hit(p,target,basic,source,sourceCast());
        // Post-hit runs after health deduction. A lethal hit still earns attack resources,
        // while damage(target,...) independently refuses extra damage to an already dead unit.
        if (!SkillTargets.hostile(p, target)) return;
        if(damage>0 && kind==0) com.myriad.character.skills.cendu.CenduTideCrests.physicalImpact(target);
        if(damage>0&&!basic&&!(target instanceof DefenseTowerEntity)){
            var receipt=SOURCE.get();if(receipt!=null&&receipt.skill.equals(source))receipt.confirmed=true;
        }
        if(!valid(p)||damage<=0||!direct)return;
        if (basic)
            com.myriad.character.skills.tianxing.ThunderAudio.basicHit(p);
        if(basic && ShuoCombat.isShuo(p))
            com.myriad.character.skills.shuo.ShuoVisuals.contact(p,0,target,.64f);
        if(target instanceof DefenseTowerEntity)return;
        GuState.onDirectHit(p, target, damage, basic, source);
        if (basic) {
            if(direct && damage>0)GuState.basic(p,target);
            com.myriad.character.skills.keheng.KehengBasic.contact(p,target);
            com.myriad.character.skills.cendu.CenduTideCrests.onBasicHit(p,target);
            com.myriad.character.skills.sulan.SulanAudio.onBasicHit(p,target);
            com.myriad.character.skills.fenjue.FurnaceHeat.onBasicHit(p,target);
            com.myriad.character.skills.luoxia.LuoxiaBow.onConfirmedBasicHit(p,target);
            boolean hadVanishStealth=com.myriad.character.skills.yingxiao.ShadowClones.hasVanishStealth(p);
            p.removeEffect(MobEffects.INVISIBILITY);
            PlayerDataProvider.get(p).setStealthBonus(false);
            if(hadVanishStealth)com.myriad.character.skills.yingxiao.ShadowClones.onActiveStealthBreak(p,"");
        }
        var hitObj = new Hit(p,target,damage,basic,source,direct,
                kind==2?DamageCalc.Kind.TRUE:kind==1?DamageCalc.Kind.MAGIC:DamageCalc.Kind.PHYSICAL);
        var passive=passive(p);if(passive!=null)passive.onHit(hitObj);
        var data=PlayerDataProvider.get(p);
        if(FirstGroupSkills.active(data.getCharacterId()))for(int slot=0;slot<4;slot++){
            var active=FirstGroupSkills.resolve(CharacterType.byId(data.getCharacterId()),slot,data.getSkillLevels());
            if(active instanceof AbilitySkill a&&data.skillLevel(a.getId())>0)a.onHit(hitObj);
        }
        com.myriad.character.skills.chixiao.ChixiaoValor.onOutgoingHit(p,target,damage,basic,source,direct);
        if(kind==0&&direct){
            var origin=com.myriad.character.skills.yingxiao.ShadowClones.currentAttackOrigin(p);
            com.myriad.character.skills.yingxiao.DeathMark.recordDirectPhysicalHit(p,target,damage,
                    com.myriad.character.skills.yingxiao.ShadowClones.isBehind(origin,target));
        }
    }
    public static void onDamageTaken(ServerPlayer victim,net.minecraft.world.entity.Entity attacker,float amount,boolean fromShield){
        com.myriad.character.skills.huzuo.TwinState.hurt(victim,attacker,amount);
        com.myriad.character.skills.qinuo.QinuoState.hurt(victim,attacker,amount);
        com.myriad.character.skills.chixiao.ChixiaoValor.onDamageTaken(victim,attacker,amount,fromShield);
        com.myriad.character.skills.hanze.RimeSkinSkill.onDamageTaken(victim,attacker,amount,fromShield);
        com.myriad.character.skills.qingluo.SpiritBuds.onCombatDamage(victim,attacker,amount);
    }
    public static void onHeroKilled(ServerPlayer killer,ServerPlayer victim){
        GuState.takedown(killer);
        com.myriad.character.skills.jie.BoneEcho.killed(killer,victim);
        com.myriad.character.skills.huzuo.Solo.takedown(killer);
        com.myriad.character.skills.qinuo.QinuoState.takedown(killer);
        com.myriad.character.skills.chixiao.ChixiaoValor.onHeroKilled(killer,victim);
        com.myriad.character.skills.qingluo.BorrowedLife.onHeroKilled(killer,victim);
        com.myriad.character.skills.luoxia.SunsetLine.onHeroKilled(killer,victim);
    }
    public static double incoming(ServerPlayer p,DamageCalc.Kind kind){
        return incoming(p, kind, false);
    }
    public static double incoming(ServerPlayer p,DamageCalc.Kind kind,boolean skipHoldProtocol){
        if(kind==DamageCalc.Kind.TRUE)return 1;var d=PlayerDataProvider.get(p);
        double scale=1;
        if(d.getBuff("g1_guard15")>0)scale=Math.min(scale,GUARD_15_DAMAGE_TAKEN);
        if(d.getBuff("g1_guard12")>0)scale=Math.min(scale,GUARD_12_DAMAGE_TAKEN);
        if(d.getBuff("g1_guard25")>0)scale=Math.min(scale,GUARD_25_DAMAGE_TAKEN);
        if(d.getBuff("g1_guard18")>0)scale=Math.min(scale,GUARD_18_DAMAGE_TAKEN);
        if(d.getBuff("g1_guard_ink_sub")>0)scale=Math.min(scale,GUARD_INK_SUB_DAMAGE_TAKEN);
        if(FirstGroupSkills.active(d.getCharacterId()))for(var skill:FirstGroupSkills.candidates(d.getCharacterId()))
            if(d.skillLevel(skill.getId())>0)scale*=skill.incomingMultiplier(context(p,skill));
        scale=Math.min(scale,GuState.incoming(p));
        if (!skipHoldProtocol) scale*=com.myriad.character.skills.rivet.HoldProtocol.incoming(p);
        return Math.clamp(scale,MIN_INCOMING_DAMAGE_MULTIPLIER,1);
    }
    public static final class Cast {
        public ServerPlayer player;public final PlayerData data;public final AbilitySkill skill;public final int rank;
        public final float totalPhysicalAttack, totalSpellPower, bonusPhysicalAttack, purchasedSpellPower;
        private final boolean takeover;
        private final Owner owner;private int castToken;public Vec3 point;
        private float windupProgress;
        private Phase phase=Phase.REQUESTED;private boolean accepted,committed,parallel;private int windupToken;
        public Phase phase(){return phase;}
        public boolean accepted(){return accepted;}
        public float windupProgress(){return windupProgress;}
        public boolean committed(){return committed;}
        /** Revalidate at the actual payment boundary; rejected/cancelled handles cannot be replayed. */
        public boolean commit(){
            if(!accepted||committed||phase==Phase.WINDUP||phase==Phase.CANCELLED||phase==Phase.COMPLETED)return false;
            boolean noCd=TrainingMode.isNoCooldown(player);
            boolean freeUaRecast=skill.getId().equals("g2_chixiao_ua")
                    &&com.myriad.character.skills.chixiao.ChixiaoValor.hasUaRecast(player);
            boolean noMana=freeUaRecast||TrainingMode.isNoMana(player);
            if(OWNERS.get(player.getUUID())!=owner||(!parallel&&owner.preparing!=this)||owner.level!=player.level()
                    ||!valid(player)||!skill.role().equals(data.getCharacterId())
                    ||FirstGroupSkills.resolve(CharacterType.byId(data.getCharacterId()),skill.slot(),data.getSkillLevels())!=skill){cancelCast();return false;}
            InputFailure failure = !skill.canCastWhileControlled() ? controlFailure(player,data) : null;
            if(failure == null && !TrainingMode.isEnabled(player) && !learned(data,skill)) failure = InputFailure.UNLEARNED;
            if(failure == null) failure = resourceFailure(this);
            if(failure == null && skill.needsPoint() && !AbilityTargeting.legalGround(player,point,skill.pointRange(this),
                    skill.requiresStandingPoint())) failure = InputFailure.POINT;
            if(failure == null && !skill.canRelease(this)) failure = skill.releaseRejection(this);
            if(failure != null){failure.send(player);cancelCast();return false;}
            committed=true;phase=Phase.COMMITTED;if(!parallel)owner.preparing=null;
            if(!(skill instanceof com.myriad.character.skills.sulan.GaleThrustSkill))
                com.myriad.character.skills.sulan.GaleThrustSkill.onOtherActiveSkillCommitted(player);
            float manaBefore=data.getMana();
            if(!noMana)data.spendMana(skill.manaCost(this));
            if(TrainingGround.isTraining(player))com.myriad.game.training.PracticeStats.cast(player,manaBefore-data.getMana());
            if (!noCd && !freeUaRecast) {
                int ticks = effectiveCooldownTicks(player, data, skill.cooldownTicks(this));
                if (ticks > 0) data.setCooldown(skill.getId(), ticks);
            }
            boolean hadVanishStealth=com.myriad.character.skills.yingxiao.ShadowClones.hasVanishStealth(player);
            player.removeEffect(MobEffects.INVISIBILITY);data.setStealthBonus(false);
            if(hadVanishStealth&&!"g1_yingxiao_n2".equals(skill.getId()))com.myriad.character.skills.yingxiao.ShadowClones.onActiveStealthBreak(player,skill.getId());
            com.myriad.game.arena.CloudforgeEvents.interrupt(player);
            com.myriad.game.intro.Trial.committed(player,skill.getId(),castToken);
            skill.release(this);skill.present(this);SkillPresentation.cast(player,skill);
            if (TrainingGround.isTraining(player) && skill.slot() >= 0 && data.skillLevel(skill.getId()) > 0) {
                Packets.sendToPlayer(player, new com.myriad.network.payload.TrainingCastPayload(skill.getId()));
            }
            AbilitySkill passive=passive(player);if(passive!=null)passive.onCast(this);
            if(phase==Phase.COMMITTED)phase=Phase.COMPLETED;
            PlayerDataProvider.syncToClient(player);return true;
        }
        public void cancelCast(){
            if(phase==Phase.CANCELLED||phase==Phase.COMPLETED)return;
            if(phase==Phase.WINDUP)skill.windupPose(this,false);
            if (!committed && windupToken!=0 && owner.preparing==this) skill.interruptedWindup(this);
            phase=Phase.CANCELLED;
            if(parallel)return;
            if(owner.winding==this){owner.winding=null;owner.dashGuard=null;}
            if(owner.preparing==this||windupToken!=0&&owner.channelToken==windupToken){if(owner.preparing==this)owner.preparing=null;owner.channelToken++;owner.channelUntil=0;
                data.setBuff("g1_channel",0);SkillChargeSystem.clear(player);}
        }
        private Cast(ServerPlayer p,PlayerData data,AbilitySkill skill,Owner owner){this.player=p;this.data=data;this.skill=skill;this.owner=owner;
            takeover=com.myriad.game.ai.MatchControl.driving(p);
            if (owner.liveCasts != null) owner.liveCasts.add(this);
            rank=Math.clamp(Math.max(1,data.skillLevel(skill.getId())),1,skill.maxRank());
            totalPhysicalAttack=(float)p.getAttributeValue(ModAttributes.PHYSICAL_ATTACK);
            totalSpellPower=(float)p.getAttributeValue(ModAttributes.SPELL_POWER);
            bonusPhysicalAttack=(float)FirstGroupGrowth.bonusPhysicalAttack(CharacterType.byId(data.getCharacterId()),totalPhysicalAttack);
            purchasedSpellPower=(float)FirstGroupGrowth.purchasedSpellPower(data.firstGroupAttribute("wisdom"));
            castToken=owner.castToken;}
        /** The client ages effects against world time even after the duel clock has paused. */
        public long wallTime() { return player.level().getGameTime(); }
        public long now(){return DuelClock.now(player);}
        public int castId(){return castToken;}
        public Vec3 forward(double distance){Vec3 flat=player.getLookAngle().multiply(1,0,1).normalize();
            return (flat.lengthSqr()<.01?Vec3.directionFromRotation(0,player.getYRot()):flat).scale(distance);}
        public Memory memory(){return owner.memory.computeIfAbsent(skill.getId(),id->new Memory());}
        public Memory memory(String key){return owner.memory.computeIfAbsent(skill.getId()+"/"+key,id->new Memory());}
        /** Older support formulas use total spell power. Damage formulas declare their source separately. */
        public float value(float base,float growth,float scale){return spellPowerValue(base,growth,scale);}
        public float spellPowerValue(float base,float rankGrowth,float scale){
            return base+rankGrowth*(rank-1)+scale*totalSpellPower;
        }
        public boolean behind(LivingEntity t){Vec3 to=player.position().subtract(t.position()).multiply(1,0,1).normalize();Vec3 look=t.getLookAngle().multiply(1,0,1).normalize();return to.dot(look)<-.5;}
        public boolean hero(LivingEntity t){return t instanceof ServerPlayer||JiarenManager.isJiaren(t.getUUID());}
        /** Signal a new hostile action only at release, never on a later impact, aura pulse or poison tick. */
        public void offensiveAction() { com.myriad.combat.BasicAttackSystem.released(player); }
        /** For new automatic picks only. Directional and area contacts use enemy() instead. */
        public boolean canAcquire(LivingEntity target) { return SkillTargets.canAcquire(player, target); }
        public boolean enemy(LivingEntity t){return SkillTargets.enemy(player,t)&&player.hasLineOfSight(t);}
        public List<LivingEntity> enemies(Vec3 center,double radius){return player.level().getEntitiesOfClass(LivingEntity.class,
            new AABB(center,center).inflate(radius,2,radius),t->enemy(t)&&t.position().distanceToSqr(center)<=radius*radius);}
        public List<ServerPlayer> allies(Vec3 center,double radius){return player.level().players().stream().filter(t->t.isAlive()&&!t.isSpectator()
            &&SkillTargets.ally(player,t)&&player.hasLineOfSight(t)&&t.position().distanceToSqr(center)<=radius*radius).toList();}
        public LivingEntity target(double range,boolean friendly){
            Vec3 from=player.getEyePosition(),to=from.add(player.getLookAngle().scale(range));
            var block=player.level().clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,player));if(block.getType()!=HitResult.Type.MISS)to=block.getLocation();
            final Vec3 end=to;
            return player.level().getEntitiesOfClass(LivingEntity.class,new AABB(from,end).inflate(1.2),t->t!=player&&t.isAlive()&&!t.isSpectator()&&!(t instanceof DefenseTowerEntity)
                &&(friendly ? SkillTargets.ally(player,t) && t instanceof ServerPlayer && !t.isInvisibleTo(player)
                        : !(t instanceof com.myriad.character.skills.huzuo.ActorEntity) && enemy(t) && VisionSystem.canLock(player,t)))
                .stream().filter(t->t.getBoundingBox().inflate(.65).clip(from,end).isPresent())
                .min(Comparator.comparingDouble(t->t.distanceToSqr(player))).orElse(null);
        }
        public Vec3 point(double range){
            return AbilityTargeting.ground(player,range,skill.requiresStandingPoint());
        }
        public boolean safe(Vec3 at){return AbilityTargeting.canStand(player,at);}
        public boolean damage(LivingEntity target,float amount,DamageCalc.Kind kind){return damage(target,amount,kind,true);}
        /** Reports effective HP/shield loss from the ordinary damage event path, including independent NPC pools. */
        public boolean damage(LivingEntity target,float amount,DamageCalc.Kind kind,boolean direct){
            return damage(target,amount,kind,direct,!direct||kind==DamageCalc.Kind.TRUE);
        }
        /** Explicit multi-shot cadence. Keeps effective-hit callbacks and bypasses only vanilla hurt recovery. */
        public boolean damageRapid(LivingEntity target,float amount,DamageCalc.Kind kind){
            return damage(target,amount,kind,true,true);
        }
        private boolean damage(LivingEntity target,float amount,DamageCalc.Kind kind,boolean direct,boolean rapid){
            if(amount<=0||!target.isAlive()||!SkillTargets.enemy(player,target))return false;
            Source old=SOURCE.get(),receipt=new Source(skill.getId(),direct,castToken,player.getUUID(),takeover);SOURCE.set(receipt);
            try{if(rapid)DamageCalc.dealUncriticalSkillDamage(player,target,amount,kind,skill.slot()<0?4:skill.slot());
                else DamageCalc.dealSkillDamage(player,target,amount,kind,skill.slot());
                return receipt.confirmed;
            }finally{if(old==null)SOURCE.remove();else SOURCE.set(old);}
        }
        public void area(Vec3 at,double radius,float amount,DamageCalc.Kind kind){
            areaDamage(at, radius, amount, kind);
            AbilityVisuals.burst(this,at,radius);
            AbilityVisuals.seal(this,at,radius,false);
        }
        /** Same area interactions for skills that supply their own impact and perimeter. */
        public boolean areaDamage(Vec3 at, double radius, float amount, DamageCalc.Kind kind) {
            return areaDamage(at, radius, amount, kind, true);
        }

        public boolean indirectAreaDamage(Vec3 at, double radius, float amount, DamageCalc.Kind kind) {
            return areaDamage(at, radius, amount, kind, false);
        }

        private boolean areaDamage(Vec3 at, double radius, float amount, DamageCalc.Kind kind, boolean direct) {
            boolean confirmed = false;
            for (var target : enemies(at, radius)) confirmed |= damage(target, amount, kind, direct);
            com.myriad.character.skills.yike.RefractionPrisms.onSkillArea(this, at, radius);
            com.myriad.character.skills.rivet.RivetBarricades.onSkillArea(this, at, at, radius);
            return confirmed;
        }
        public void pulse(Vec3 at,double radius,float amount,DamageCalc.Kind kind){
            indirectAreaDamage(at,radius,amount,kind);
            AbilityVisuals.seal(this,at,radius,false);
        }
        public void shield(LivingEntity target,float amount,int ticks){
            shield(target,amount,ticks,()->{});
        }
        public void shield(LivingEntity target,float amount,int ticks,Runnable onGain){
            shield(target,amount,ticks,onGain,null);
        }
        public void shield(LivingEntity target,float amount,int ticks,Runnable onGain,
                           Consumer<net.minecraft.world.damagesource.DamageSource> onAbsorb){if(!SkillTargets.ally(player,target))return;
            float before=ModShieldSystem.value(target);
            ModShieldSystem.grantMaxSource(target,shieldSource(),
                    supportAmount(target, amount),ticks,onAbsorb,player.getUUID());
            float gained=Math.max(0,ModShieldSystem.value(target)-before);
            if(gained>0){AbilityVisuals.shield(this,target);
                if(!skill.role().equals("yingxiao"))AbilityVisuals.maintainShield(this,target,ticks);
                onGain.run();supported(target);}
            }
        public void heal(LivingEntity target,float amount){
            if(!target.isAlive()||target.level()!=player.level()||!SkillTargets.ally(player,target)||amount<=0)return;
            amount = supportAmount(target, amount);
            float before=target.getHealth();CombatTelemetry.heal(target,Math.min(amount,Math.max(0,target.getMaxHealth()-before)),skill.role()+"_skill");
            float gained=Math.max(0,target.getHealth()-before);
            com.myriad.game.arena.MatchAssists.healed(player,target,gained);
            if(gained>0){if(target instanceof ServerPlayer ally)Packets.sendToPlayer(ally,new NetworkSetup.HealFloatPayload(Math.max(1,Math.round(gained))));supported(target);}
        }
        private float supportAmount(LivingEntity target, float amount) {
            return AttributeSpecializations.allySupport(data, player, target, amount)
                    * (target == player && skill.role().equals("qingluo") ? QingluoRework.SELF_SUPPORT_RATIO : 1f);
        }
        private void supported(LivingEntity target){if(!skill.isPassive()){var passive=passive(player);if(passive!=null)passive.onSupport(context(player,passive),target);}}
        /** Honest cone, shared by blade and fan skills; never hits buildings or through walls. */
        public void cone(double range,double degrees,float amount,DamageCalc.Kind kind){
            Vec3 facing=forward(1);double cos=Math.cos(Math.toRadians(degrees*.5));
            for(var target:enemies(player.position(),range)){
                Vec3 to=target.position().subtract(player.position()).multiply(1,0,1);
                if(to.lengthSqr()<.01||to.normalize().dot(facing)>=cos)damage(target,amount,kind);
            }
            com.myriad.character.skills.yike.RefractionPrisms.onSkillCone(this,player.position(),facing,range,degrees);
            com.myriad.character.skills.rivet.RivetBarricades.onSkillCone(this,player.position(),facing,range,degrees);
            AbilityVisuals.arc(this,player.position(),range,degrees);
        }
        private String shieldSource(){return skill.getId()+"/"+player.getUUID();}
        public boolean ownShield(LivingEntity target){return ModShieldSystem.hasSource(target,shieldSource());}
        public void buff(String key,int ticks){data.setBuff(key,ticks);}
        public void haste(float percent,int ticks){slow(player,-percent,ticks);}
        public void slow(LivingEntity t,float percent,int ticks){
            if (!TrainingGround.mayInteract(player, t) || !com.myriad.character.skills.jie.JieState.together(player,t)) return;
            if (percent > 0 && t instanceof ServerPlayer sp
                    && com.myriad.character.skills.chixiao.ChixiaoValor.isSlowImmune(sp)) return;
            double tenacity=percent>0&&t instanceof ServerPlayer?Math.clamp(t.getAttributeValue(ModAttributes.TENACITY),0,60)/100:0;
            int duration=Math.max(1,(int)Math.ceil(ticks*(1-tenacity)));
            var attr=t.getAttribute(Attributes.MOVEMENT_SPEED);if(attr==null)return;
            var id=Identifier.fromNamespaceAndPath("myriad","ability_slow_"+skill.getId()+"_"+player.getUUID());
            attr.removeModifier(id);
            double unmodifiedSpeed = attr.getValue();
            attr.addTransientModifier(new AttributeModifier(id,-percent,AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            if (percent > 0 && attr.getValue() < unmodifiedSpeed) {
                com.myriad.game.arena.MatchAssists.controlled(player, t);
                if (t instanceof ServerPlayer hero) DeathRecaps.control(player, hero, skill.getId(), 1, now(), duration);
            }
            DEBUFFS.removeIf(d->d.target==t&&d.id.equals(id));DEBUFFS.add(new Debuff(t,id,DuelClock.now(t)+duration));
        }
        public void root(LivingEntity t,int ticks,boolean stun){
            applyControl(t, ticks, stun, stun ? "g1_stun" : "g1_root");
        }
        /** Track this source separately while preserving the shared root and cleanse rules. */
        public String rootFrom(LivingEntity t, int ticks, String source) {
            String key = "g1_root/" + source;
            applyControl(t, ticks, false, key);
            return key;
        }
        private void applyControl(LivingEntity t, int ticks, boolean stun, String key) {
            if (!TrainingGround.mayInteract(player, t) || !com.myriad.character.skills.jie.JieState.together(player,t)) return;
            t.addEffect(new MobEffectInstance(MobEffects.SLOWNESS,ticks,6,false,false));
            if(t instanceof com.myriad.character.skills.huzuo.ActorEntity actor) actor.control(ticks,stun);
            if(t instanceof ServerPlayer hero){double ten=Math.clamp(t.getAttributeValue(ModAttributes.TENACITY),0,60)/100;
                int duration=Math.max(1,(int)Math.ceil(ticks*(1-ten)));
                String control = stun ? "g1_stun" : "g1_root";
                PlayerData targetData = PlayerDataProvider.get(hero);
                int previous = targetData.getBuff(control);
                int current = targetData.getDirectBuff(key);
                targetData.setBuff(key, (int) ControlStatusSystem.laterExpiry(current, duration));
                if (duration > previous) com.myriad.game.arena.MatchAssists.controlled(player, hero);
                com.myriad.combat.effect.DeathRecaps.control(player,hero,skill.getId(),stun?5:4,now(),duration);}
        }
        public void ring(Vec3 at,double radius,boolean personal){AbilityVisuals.seal(this,at,radius,personal);}
        public int color(){return switch(skill.role()){case "yingxiao"->0x808080;case "tianxing"->0x80C7FF;case "fenjue"->0xFF853D;case "xuanchen"->0xE7D6A0;default->0x9CF0C4;};}
        public void trail(Vec3 from,Vec3 to){AbilityVisuals.beam(this,from,to,.09);}
        /** Interruptible local-action windup. Real-time later/repeat remain unchanged. */
        public void windup(int ticks,float walkFactor,Runnable action){
            if(ticks<=0){action.run();return;}
            phase=Phase.WINDUP;owner.winding=this;windupProgress=0;
            final int expected=++owner.channelToken;windupToken=expected;
            owner.channelUntil=now()+ticks+1;owner.channelOrigin=walkFactor>0?null:player.position();
            owner.channelImpulse=KnockbackBuffer.impulseToken(player);
            buff("g1_channel",ticks+1);SkillChargeSystem.start(player,skill.getId(),ticks,walkFactor);
            if(skill.role().equals("yike"))com.myriad.character.skills.yike.YikeStance.refreshMovement(player);
            SkillChargeSystem.extend(player, ticks+1, 0, ActionTime.multiplier(player.getUUID(), now()));
            skill.windupPose(this,true);
            var progress=new ActionTime.Progress(now());
            owner.tasks.add(new Task(){
                public boolean tick(long time){
                    if(owner.channelToken!=expected||phase==Phase.CANCELLED){cancel();return false;}
                    double rate=ActionTime.multiplier(player.getUUID(),time);
                    boolean finished=progress.advance(time,rate,ticks);
                    if (skill instanceof com.myriad.character.skills.cendu.MeasureTide && !committed) {
                        com.myriad.character.skills.cendu.MeasureTide.recordCharge(Cast.this, progress.completed());
                        if (!finished)
                            finished = com.myriad.character.skills.cendu.MeasureTide.released(Cast.this, progress.completed());
                    }
                    windupProgress=(float)(progress.completed()/ticks);
                    if(finished){
                        if(owner.winding==Cast.this)owner.winding=null;
                        owner.channelUntil=0;buff("g1_channel",0);SkillChargeSystem.clear(player);
                        if(skill.role().equals("yike"))com.myriad.character.skills.yike.YikeStance.refreshMovement(player);
                        phase=committed?Phase.COMMITTED:Phase.REQUESTED;
                        action.run();if(phase==Phase.COMMITTED)phase=Phase.COMPLETED;return false;
                    }
                    int remaining=Math.max(2,(int)Math.ceil((ticks-progress.completed())/rate)+1);
                    owner.channelUntil=time+remaining;buff("g1_channel",remaining);
                    SkillChargeSystem.extend(player, remaining, progress.completed(), rate);skill.windupPose(Cast.this,true);return true;
                }
                public void cancel(){cancelCast();}
            });
        }
        public void later(int ticks,boolean channel,Runnable action){
            later(ticks,channel,0,action);
        }
        /** Unfinished actor attacks/volley releases consume local work; effect timers use later(). */
        public void actionLater(int ticks,Runnable action){
            actionWhile(ticks,progress->{if(progress+1E-9<ticks)return true;action.run();return false;});
        }
        /** Owner-bound local sequence with a per-tick interruption/geometry check. */
        public void actionWhile(int ticks,DoublePredicate action){
            if(ticks<0)throw new IllegalArgumentException("Negative action duration");
            var progress=new ActionTime.Progress(now());
            owner.tasks.add(time->{boolean finished=progress.advance(time,ActionTime.multiplier(player.getUUID(),time),ticks);
                return action.test(finished?ticks:progress.completed())&&!finished;});
        }
        /** Mobile windups retain the same CC/cast-token ownership as stationary windups. */
        public void later(int ticks,boolean channel,float walkFactor,Runnable action){
            long due=now()+ticks;int token=owner.channelToken;
            if(channel){token=++owner.channelToken;owner.channelUntil=due;owner.channelOrigin=walkFactor>0?null:player.position();owner.channelImpulse=KnockbackBuffer.impulseToken(player);buff("g1_channel",ticks);
                SkillChargeSystem.start(player,skill.getId(),ticks,walkFactor);
            if(skill.role().equals("yike"))com.myriad.character.skills.yike.YikeStance.refreshMovement(player);}
            final int expected=token;owner.tasks.add(time->{if(time<due)return true;
                if(!channel||owner.channelToken==expected){if(channel){owner.channelUntil=0;buff("g1_channel",0);SkillChargeSystem.clear(player);
                        if(skill.role().equals("yike"))com.myriad.character.skills.yike.YikeStance.refreshMovement(player);}action.run();}return false;});
        }
        /** Identity belongs to one moving visual, not to a whole skill or a whole three-shot volley. */
        public int newVisualInstance(){return VISUAL_SEQUENCE.updateAndGet(previous->previous==Integer.MAX_VALUE?1:previous+1);}
        public void repeat(int duration,int interval,IntConsumer action){
            long start=now();owner.tasks.add(time->{long elapsed=time-start;if(elapsed<=0)return true;if(elapsed>duration)return false;
                if(elapsed%interval==0)action.accept((int)(elapsed/interval));return elapsed<duration;});
        }
        public void tickFor(int duration,Consumer<Integer> action){long start=now();owner.tasks.add(time->{long age=time-start;if(age>duration)return false;action.accept((int)age);return age<duration;});}
        public void whileActive(int duration,Predicate<Integer> action){whileActive(duration,action,()->{});}
        /** Independent flights can release their identities when ordinary lifecycle cleanup cancels a task. */
        public void whileActive(int duration,Predicate<Integer> action,Runnable cancelled){long start=now();owner.tasks.add(new Task(){
            public boolean tick(long time){long age=time-start;return age<=duration&&action.test((int)age)&&age<duration;}
            public void cancel(){cancelled.run();}
        });}
        public void projectile(double range,double speed,double radius,boolean pierce,boolean returning,BiConsumer<LivingEntity,Boolean> impact){
            projectileAlong(player.getLookAngle(),range,speed,radius,pierce,returning,impact);
        }
        /** Independent flight identity: actor rates never implicitly slow a projectile. */
        public UUID actionProjectile(double range,double speed,double radius,boolean pierce,boolean returning,BiConsumer<LivingEntity,Boolean> impact){
            return actionProjectileAlong(player.getLookAngle(),range,speed,radius,pierce,returning,impact,()->{});
        }
        public UUID actionProjectile(double range,double speed,double radius,boolean pierce,boolean returning,BiConsumer<LivingEntity,Boolean> impact,Runnable onEnd){
            return actionProjectileAlong(player.getLookAngle(),range,speed,radius,pierce,returning,impact,onEnd);
        }
        public UUID actionProjectileAtEnd(double range,double speed,double radius,boolean pierce,boolean returning,BiConsumer<LivingEntity,Boolean> impact,Consumer<Vec3> onEnd){
            UUID id=UUID.randomUUID();projectileAlong(player.getLookAngle(),range,speed,radius,pierce,returning,(target,back,contact)->impact.accept(target,back),onEnd,id);return id;
        }
        /** The precise endpoint already used to draw a non-piercing projectile's final segment. */
        public void actionProjectileToFirst(double range, double speed, double radius, BiConsumer<LivingEntity, Vec3> impact) {
            projectileAlong(player.getEyePosition(), player.getLookAngle(), range, speed, radius, false, false,
                    (target, returning, contact) -> impact.accept(target, contact), pos -> {}, UUID.randomUUID());
        }
        public UUID actionProjectileFrom(Vec3 launchOrigin, Vec3 aim, double range, double speed, double radius,
                BiConsumer<LivingEntity, Vec3> impact) {
            return actionProjectileFrom(launchOrigin, aim, range, speed, radius, 0, impact);
        }

        /** Optional visual source tag. Collision, travel time and instance cancellation stay shared. */
        public UUID actionProjectileFrom(Vec3 launchOrigin, Vec3 aim, double range, double speed, double radius,
                int visualSource, BiConsumer<LivingEntity, Vec3> impact) {
            UUID id = UUID.randomUUID();
            projectileAlong(launchOrigin, aim, range, speed, radius, false, false,
                    (target, returning, contact) -> impact.accept(target, contact), pos -> {}, id, visualSource);
            return id;
        }

        @FunctionalInterface
        private interface FlightImpact {
            void accept(LivingEntity target, boolean returning, Vec3 contact);
        }

        public UUID actionProjectileAlong(Vec3 aim,double range,double speed,double radius,boolean pierce,boolean returning,BiConsumer<LivingEntity,Boolean> impact){
            return actionProjectileAlong(aim,range,speed,radius,pierce,returning,impact,()->{});
        }
        public UUID actionProjectileAlong(Vec3 aim,double range,double speed,double radius,boolean pierce,boolean returning,BiConsumer<LivingEntity,Boolean> impact,Runnable onEnd){
            UUID id=UUID.randomUUID();projectileAlong(aim,range,speed,radius,pierce,returning,(target,back,contact)->impact.accept(target,back),onEnd==null?null:pos->onEnd.run(),id);return id;
        }
        public void projectileAlong(Vec3 aim,double range,double speed,double radius,boolean pierce,boolean returning,BiConsumer<LivingEntity,Boolean> impact){
            projectileAlong(aim,range,speed,radius,pierce,returning,(target,back,contact)->impact.accept(target,back),pos->{},null);
        }
        private void projectileAlong(Vec3 aim,double range,double speed,double radius,boolean pierce,boolean returning,FlightImpact impact,Consumer<Vec3> onEnd,UUID actionId){
            projectileAlong(player.getEyePosition(),aim,range,speed,radius,pierce,returning,impact,onEnd,actionId);
        }
        private void projectileAlong(Vec3 launchOrigin,Vec3 aim,double range,double speed,double radius,boolean pierce,boolean returning,FlightImpact impact,Consumer<Vec3> onEnd,UUID actionId){
            projectileAlong(launchOrigin,aim,range,speed,radius,pierce,returning,impact,onEnd,actionId,0);
        }
        private void projectileAlong(Vec3 launchOrigin, Vec3 aim, double range, double speed, double radius,
                                     boolean pierce, boolean returning, FlightImpact impact, Consumer<Vec3> onEnd,
                                     UUID actionId, int visualSource) {
            Vec3 initial=aim.lengthSqr()<1E-8?forward(1):aim.normalize();
            double velocity=speed*com.myriad.combat.HeroProjectileTuning.SPEED;
            double padding=radius*com.myriad.combat.HeroProjectileTuning.ENTITY_PADDING;
            final class Flight implements Task {
                void trace(Vec3 from, Vec3 to) {
                    if (visualSource == 0) AbilityVisuals.flight(Cast.this, from, to, age, back, visual);
                    else AbilityVisuals.fieldLayer(Cast.this, AbilityVfxGeometry.FLIGHT, from, to, .22, visualSource, 3, visual);
                }
                final Vec3 launchEye=launchOrigin;
                Vec3 pos=launchEye.add(initial.scale(.4)),direction=initial;double traveled;boolean back;
                final Set<UUID> hit=new HashSet<>();final int visual=newVisualInstance();int age;boolean ended;
                long lastTick=now();double flightAge;
                public void cancel(){if(actionId!=null)ActionTime.clearTarget(actionId);}
                void shatterDestroy(){if(!ended){ended=true;owner.tasks.remove(this);cancel();AbilityVisuals.finishFlight(Cast.this,visual);}}
                final int safetyTicks=com.myriad.combat.HeroProjectileTuning.timeout(returning?160:Math.min(160,Math.max(1,(int)Math.ceil(range/velocity))));
                boolean finish(boolean dissipate){if(!ended){ended=true;cancel();AbilityVisuals.finishFlight(Cast.this,visual);if(dissipate)AbilityVisuals.dissipate(Cast.this,pos);if(onEnd!=null)onEnd.accept(pos);}return false;}
                public boolean tick(long now){
                    if(ended)return false;
                    if(actionId!=null&&now<=lastTick)return true;lastTick=now;
                    double rate=actionId==null?1:projectileRate(player,actionId,pos,now);flightAge+=rate;
                    if(++age>(actionId==null?160:safetyTicks)||flightAge>160)return finish(true);
                    if (age == 1) {
                        var muzzle=com.myriad.combat.ProjectileBasicAttack.clip(player,launchEye,pos);
                        if (muzzle.blocked()) {
                            if (muzzle.windBlocked()) {
                                muzzle.showWindIntercept();
                                skill.projectileBlockedByWind(Cast.this,muzzle.end());
                            }
                            trace(launchEye,muzzle.end());
                            pos=muzzle.end();
                            return finish(true);
                        }
                    }
                    double step=velocity*rate;
                    if(back){Vec3 toward=player.getEyePosition().subtract(pos);if(toward.length()<step)return finish(true);direction=toward.normalize();}
                    Vec3 end=pos.add(direction.scale(back?step:Math.min(step,range-traveled)));
                    var segment=com.myriad.combat.ProjectileBasicAttack.clip(player,pos,end);
                    end=segment.end();
                    record Contact(LivingEntity target,Vec3 point){}
                    var targets=new ArrayList<Contact>();
                    for(var target:player.level().getEntitiesOfClass(LivingEntity.class,new AABB(pos,end).inflate(padding),
                            t->SkillTargets.enemy(player,t)&&!hit.contains(t.getUUID()))) {
                        segment.contact(target.getBoundingBox(),padding,back?Double.POSITIVE_INFINITY:range-traveled)
                                .ifPresent(at->targets.add(new Contact(target,at)));
                    }
                    targets.sort(Comparator.comparingDouble(t->t.point().distanceToSqr(pos)));
                    for (var o : OWNERS.values()) {
                        if (o.evasion == null || o.level != player.level() || o.player == player || hit.contains(o.player.getUUID())) continue;
                        o.evasion.projectile(segment, padding, back ? Double.POSITIVE_INFINITY : range-traveled,
                                pierce || targets.isEmpty() ? end : targets.getFirst().point());
                    }
                    for(var collision:targets){var target=collision.target();hit.add(target.getUUID());
                        Vec3 contact=collision.point();
                        if(!pierce){
                            trace(pos,contact);
                        }
                        com.myriad.combat.IncomingDamage.flight(player, target, pos, contact, () -> {
                            impact.accept(target, back, contact);
                            return null;
                        });
                        AbilityVisuals.burst(Cast.this,target.position().add(0,.5,0),.55);if(!pierce)return finish(false);}
                    if(!back&&com.myriad.character.skills.yike.RefractionPrisms.onSkillSegment(Cast.this,pos,end,padding)!=null&&!pierce){
                        trace(pos,end);
                        return finish(false);
                    }
                    Vec3 barricadeHit=!back?com.myriad.character.skills.rivet.RivetBarricades.onSkillSegment(Cast.this,pos,end,padding):null;
                    if(barricadeHit!=null&&!pierce){
                        trace(pos,barricadeHit);
                        return finish(false);
                    }
                    if(!pierce&&!returning&&!segment.blocked()&&actionId!=null)
                        com.myriad.character.skills.shuo.ShuoCombat.missedSegment(player,pos,end,padding);
                    trace(pos,end);traveled+=pos.distanceTo(end);pos=end;
                    if(actionId!=null)updateProjectilePosition(actionId,pos);
                    if(segment.windBlocked()){segment.showWindIntercept();skill.projectileBlockedByWind(Cast.this,end);}
                    if(segment.blocked())return finish(true);
                    if(!back&&traveled+1E-7>=range){if(!returning)return finish(true);back=true;hit.clear();
                        skill.projectileTurned(Cast.this,pos,direction);}return true;}
            }
            var flight=new Flight();
            if(actionId!=null)registerProjectile(actionId,player,player.level(),flight.pos,flight::shatterDestroy);
            owner.tasks.add(flight);
        }
        /** Release this owner's current motion lease, for an explicit stop/recast. */
        public void stopMotion(){
            owner.motionToken++;owner.motionUntil=0;owner.leapStop=null;
            player.setDeltaMovement(Vec3.ZERO);player.syncVelocity=true;player.resetFallDistance();
            Packets.sendToPlayer(player,new NetworkSetup.DashPayload(0,0,0,-1));
        }
        /** A committed stance intercepts ordinary ground dashes while this cast owns its windup. */
        public void guardGroundDash(int ticks, BiPredicate<LivingEntity, Vec3> guard) {
            owner.dashGuard = guard;
            windup(ticks, 0, () -> {
                owner.dashGuard = null;
                skill.windupPose(this, false);
            });
        }

        public boolean movingWith(AbilitySkill source) {
            return owner.groundMotion != null && owner.groundMotion.skill == source;
        }

        public void brakeGroundMotion() { if (movingWith(skill)) owner.brake = true; }
        public boolean chainedFrom(String id) { return owner.chainedFrom != null && id.equals(owner.chainedFrom.getId()); }
        public boolean guarding() { return owner.dashGuard != null && owner.winding != null && owner.winding.skill == skill; }
        public boolean practiceIntercept(LivingEntity dummy, Vec3 delta) {
            return TrainingMode.isEnabled(player) && JiarenManager.isJiaren(dummy.getUUID())
                    && JiarenManager.ownedBy(player,dummy) && guarding() && owner.dashGuard.test(dummy,delta);
        }
        public void endGuard() { if (guarding()) owner.winding.cancelCast(); }

        public void discardFollowUp() {
            if (owner.motionFollowUp != skill) return;
            owner.motionFollowUp = null;
            buff("g1_cendu_queue", 0);
            PlayerDataProvider.syncToClient(player);
        }

        public boolean bufferFromGroundMotion(String movingSkill, int workTicks) {
            if (owner.groundMotion == null || !movingSkill.equals(owner.groundMotion.skill.getId())
                    || owner.groundWorkLeft > workTicks + 1e-6) return false;
            if (owner.motionFollowUp != null) return true;
            owner.motionFollowUp = skill;
            buff("g1_cendu_queue", 20);
            PlayerDataProvider.syncToClient(player);
            return true;
        }

        /** Short bounded ground movement with a terminal callback at the actual stop point. */
        public void actionGroundDash(Vec3 delta, int ticks, boolean requireFloor, boolean stopAtHero,
                Consumer<LivingEntity> arrived) {
            if (ticks <= 0 || !AbilityTargeting.finite(delta) || delta.lengthSqr() < .0025
                    || data.getBuff("g1_root") > 0 || data.getBuff("g1_stun") > 0) return;
            final int token = ++owner.motionToken;
            final long impulse = KnockbackBuffer.impulseToken(player);
            final Vec3 origin = player.position(), direction = delta.normalize();
            final double range = delta.length(), body = Math.max(0, player.getBbWidth() * .5 - .25);
            owner.groundMotion = this;
            owner.brake = false;
            owner.evasion = com.myriad.character.skills.cendu.TideEvasion.begin(this);
            owner.motionFollowUp = null;
            owner.groundWorkLeft = ticks;
            beginOwnedMotion(owner, token, ticks);
            var task = new Task() {
                private long lastTick = now();
                private boolean done;

                @Override public boolean tick(long time) {
                    if (done) return false;
                    if (owner.motionToken != token) { clearBuffered(); return false; }
                    if (time <= lastTick) return true;
                    lastTick = time;
                    boolean forced = KnockbackBuffer.impulseToken(player) != impulse;
                    if (forced || data.getBuff("g1_root") > 0 || data.getBuff("g1_stun") > 0
                            || !skill.motionAvailable(Cast.this)) return finish(false, forced, null);
                    return step(ActionTime.multiplier(player.getUUID(), time));
                }

                boolean step(double rate) {
                    Vec3 from = player.position();
                    double traveled = Math.max(0, from.subtract(origin).dot(direction));
                    double work = Math.min(rate, owner.groundWorkLeft);
                    double wanted = Math.min(range - traveled, range / ticks * work);
                    if (owner.brake) wanted = Math.min(wanted, com.myriad.character.skills.cendu.YieldShore.MIN_STOP - traveled);
                    if (wanted < .001) return finish(true, false, null);
                    double distance = clear(from, direction.scale(wanted)) ? wanted : clearDistance(from, wanted);
                    boolean obstacle = distance < wanted - 1e-6;
                    if (distance < .005) return finish(true, false, null);
                    LivingEntity contact = null;
                    if (stopAtHero) {
                        Vec3 end = from.add(direction.scale(distance));
                        Vec3 fromBody = from.add(0, .9, 0), toBody = end.add(0, .9, 0);
                        contact = DashHitbox.targets(player, from, end, body, Set.of()).stream()
                                .filter(Cast.this::hero)
                                .min(Comparator.comparingDouble(t -> contactDistance(t, fromBody, toBody))).orElse(null);
                        if (contact != null) distance = Math.min(distance, contactDistance(contact, fromBody, toBody));
                    }
                    if (distance >= .005) {
                        Vec3 step = direction.scale(distance);
                        if (skill instanceof com.myriad.character.skills.cendu.YieldShore) {
                            step = com.myriad.character.skills.cendu.YieldShore.step(player, from, step);
                            if (step == null) return finish(true, false, null);
                        }
                        if (intercepted(player, step)) return finish(false, false, null);
                        if (step.y > 0) moveOwnedMotion(player, new Vec3(0, step.y, 0));
                        moveOwnedMotion(player, step.multiply(1,0,1));
                        if (step.y < 0) moveOwnedMotion(player, new Vec3(0, step.y, 0));
                        if (skill instanceof com.myriad.character.skills.cendu.YieldShore && !owner.brake)
                            com.myriad.character.skills.cendu.YieldShore.preview(Cast.this, direction, range - traveled - distance);
                        AbilityVisuals.motionTrail(Cast.this, from, player.position());
                    }
                    owner.groundWorkLeft = Math.max(0, owner.groundWorkLeft - work);
                    if (owner.brake && traveled + distance >= com.myriad.character.skills.cendu.YieldShore.MIN_STOP - 1e-6
                            || obstacle || contact != null || owner.groundWorkLeft <= 1e-6
                            || player.position().subtract(from.add(direction.scale(distance))).horizontalDistanceSqr() > 1e-6)
                        return finish(true, false, contact);
                    owner.motionUntil = now() + Math.max(2, (int)Math.ceil(owner.groundWorkLeft / rate) + 2);
                    Packets.sendToPlayer(player, new com.myriad.network.payload.LeapStepPayload(token, player.position(), false, Vec3.ZERO));
                    return true;
                }

                private double contactDistance(LivingEntity target, Vec3 from, Vec3 to) {
                    var bounds = target.getBoundingBox().inflate(body + .25, .5, body + .25);
                    return bounds.contains(from) ? 0 : bounds.clip(from, to).orElse(to).distanceTo(from);
                }

                private boolean clear(Vec3 from, Vec3 step) {
                    if (skill instanceof com.myriad.character.skills.cendu.YieldShore)
                        return com.myriad.character.skills.cendu.YieldShore.step(player, from, step) != null;
                    return AbilityTargeting.clearSweep(player, step)
                            && (!requireFloor || AbilityTargeting.supported(player, from.add(step)));
                }

                private double clearDistance(Vec3 from, double wanted) {
                    double low = 0, high = wanted;
                    for (int i = 0; i < 7; i++) {
                        double mid = (low + high) * .5;
                        if (clear(from, direction.scale(mid))) low = mid; else high = mid;
                    }
                    return low;
                }

                private void clearBuffered() {
                    if (owner.groundMotion != Cast.this) return;
                    owner.groundMotion = null;
                    owner.evasion = null;
                    if (owner.motionFollowUp != null) {
                        buff("g1_cendu_queue", 0);
                        PlayerDataProvider.syncToClient(player);
                    }
                    owner.motionFollowUp = null;
                }

                private boolean finish(boolean completed, boolean preserveVelocity, LivingEntity contact) {
                    done = true;
                    owner.evasion = null;
                    finishOwnedMotion(owner, token, preserveVelocity ? player.getDeltaMovement() : Vec3.ZERO);
                    if (!completed) {
                        clearBuffered();
                    } else arrive(contact);
                    return false;
                }

                private void arrive(LivingEntity contact) {
                    if (owner.groundMotion != Cast.this) return;
                    AbilitySkill followUp = owner.motionFollowUp;
                    clearBuffered();
                    if (owner.motionToken != token || data.getBuff("g1_root") > 0 || data.getBuff("g1_stun") > 0
                            || KnockbackBuffer.impulseToken(player) != impulse || !skill.motionAvailable(Cast.this)) return;
                    arrived.accept(contact);
                    if (followUp != null) {
                        owner.chainedFrom = skill;
                        try { request(player, data, followUp); }
                        finally { owner.chainedFrom = null; }
                    }
                }

                @Override public void cancel() {
                    if (owner.motionToken == token && !done) finish(false, false, null);
                    else clearBuffered();
                }
            };
            if (task.step(ActionTime.multiplier(player.getUUID(), now()))) owner.tasks.add(task);
        }

        /** Server-stepped paths use the leap input fence and the same authoritative client correction. */
        public static final class GuidedMotion {
            private final Owner owner;
            private final boolean forced;
            private final int token;
            private final long impulse;
            private boolean done;

            private GuidedMotion(Owner owner, boolean forced) {
                this.owner = owner;
                var player = owner.player;
                this.forced = forced;
                token = ++owner.motionToken;
                impulse = KnockbackBuffer.impulseToken(player);
                beginOwnedMotion(owner, token, 4);
            }

            public boolean valid() {
                var player = owner.player;
                if (done || owner.motionToken != token || OWNERS.get(player.getUUID()) != owner
                        || KnockbackBuffer.impulseToken(player) != impulse) return false;
                var data = PlayerDataProvider.get(player);
                return forced || data.getBuff("g1_stun") <= 0 && data.getBuff("g1_root") <= 0;
            }

            public boolean step(Vec3 delta) {
                var player = owner.player;
                if (!valid() || !AbilityTargeting.finite(delta)
                        || !forced && (!AbilityTargeting.clearSweep(player, delta) || intercepted(player, delta))) return false;
                owner.motionUntil = DuelClock.now(player) + 4;
                Vec3 next = player.position().add(delta);
                moveOwnedMotion(player, delta);
                Packets.sendToPlayer(player, new com.myriad.network.payload.LeapStepPayload(token, player.position(), false, Vec3.ZERO));
                return player.position().distanceToSqr(next) < 1E-6;
            }

            public void finish(Vec3 velocity) {
                var player = owner.player;
                if (done || token != owner.motionToken) return;
                done = true;
                finishOwnedMotion(owner, token, KnockbackBuffer.impulseToken(player) == impulse ? velocity : player.getDeltaMovement());
            }
        }

        public static GuidedMotion passenger(ServerPlayer player) { return new GuidedMotion(owner(player), true); }

        private static void beginOwnedMotion(Owner owner, int token, int ticks) {
            var player = owner.player;
            owner.activeLeap = token;
            owner.leapStop = null;
            owner.leapInputUntil = 0;
            owner.motionUntil = DuelClock.now(player) + ticks + 8;
        }

        private static void moveOwnedMotion(ServerPlayer player, Vec3 step) {
            player.move(net.minecraft.world.entity.MoverType.SHULKER, step);
            player.resetFallDistance();
            player.setDeltaMovement(Vec3.ZERO);
            if (player.connection != null) player.connection.resetPosition();
            if (com.myriad.game.ai.AiMatchRuntime.isAuthoritativeInstance(player.level().getServer(), player)
                    && player.level().players().contains(player))
                player.level().getChunkSource().move(player);
        }

        private static void finishOwnedMotion(Owner owner, int token, Vec3 velocity) {
            var player = owner.player;
            owner.activeLeap = 0;
            owner.leapStop = player.position();
            owner.leapInputUntil = DuelClock.now(player) + 40;
            owner.motionUntil = 0;
            player.setDeltaMovement(velocity);
            player.resetFallDistance();
            Packets.sendToPlayer(player, new com.myriad.network.payload.LeapStepPayload(token, owner.leapStop, true, velocity));
        }

        public GuidedMotion guide() { return new GuidedMotion(owner, false); }

        /** Stops at the earliest enemy body in each confirmed swept step, including ordinary mobs.
         * The next server/client velocity is clipped before it is sent; damage follows real contact. */
        public void actionDashFirst(Vec3 delta,int ticks,double radius,Consumer<LivingEntity> impact,Runnable end){
            dashFirst(delta,ticks,radius,0,impact,end,end);
        }
        /** Stop before the first enemy without widening the sweep sideways. */
        public void actionApproach(Vec3 delta,int ticks,double gap,Runnable arrived,Runnable interrupted){
            dashFirst(delta,ticks,Math.max(0,player.getBbWidth()*.5-.25),gap,t->{},arrived,interrupted);
        }
        private void dashFirst(Vec3 delta,int ticks,double radius,double gap,Consumer<LivingEntity> impact,Runnable end,Runnable interrupted){
            if(ticks<=0||delta.lengthSqr()<.0025||data.getBuff("g1_root")>0||data.getBuff("g1_stun")>0)return;
            final int token=++owner.motionToken;final long start=now(),impulse=KnockbackBuffer.impulseToken(player);
            final Vec3 direction=delta.normalize(),destination=player.position().add(delta);
            owner.motionUntil=start+ticks+4;
            final class FirstDash implements Task {
                Vec3 last=player.position();double moved,age;long previous=start;boolean ended;
                LivingEntity first(Vec3 from,Vec3 to){
                    Vec3 a=from.add(0,.9,0),b=to.add(0,.9,0);
                    return DashHitbox.targets(player,from,to,radius,Set.of()).stream()
                        .filter(t->SkillTargets.enemy(player,t))
                        .min(Comparator.comparingDouble(t->contact(t,a,b).distanceToSqr(a))).orElse(null);
                }
                Vec3 contact(LivingEntity t,Vec3 a,Vec3 b){
                    var box=t.getBoundingBox().inflate(radius+.25,.5,radius+.25);
                    return box.contains(a)?a:box.clip(a,b).orElse(b);
                }
                public boolean tick(long now){
                    if(token!=owner.motionToken)return false;
                    if(now<=previous)return true;previous=now;
                    if(KnockbackBuffer.impulseToken(player)!=impulse){
                        owner.motionUntil=0;Vec3 v=player.getDeltaMovement();
                        Packets.sendToPlayer(player,new NetworkSetup.DashPayload((float)v.x,(float)v.y,(float)v.z,-1));
                        ended=true;interrupted.run();return false;
                    }
                    Vec3 pos=player.position();moved+=Math.max(0,pos.subtract(last).dot(direction));
                    var touched=gap==0?first(last,pos):null;
                    AbilityVisuals.motionTrail(Cast.this,last,pos);last=pos;
                    if(touched!=null){finish();impact.accept(touched);return false;}
                    double rate=ActionTime.multiplier(player.getUUID(),now);age+=rate;
                    if(data.getBuff("g1_root")>0||data.getBuff("g1_stun")>0||gap>0&&SilenceSystem.isSilenced(player)){finish(interrupted);return false;}
                    if(moved>=delta.length()-.04||age>=ticks+(gap==0?4:10)){finish();return false;}
                    owner.motionUntil=now+Math.max(2,(int)Math.ceil((ticks+4-age)/rate));
                    return step(rate);
                }
                boolean step(double rate){
                    Vec3 pos=player.position(),velocity=direction.scale(Math.min(delta.length()/ticks*rate,Math.max(0,delta.length()-moved)));
                    // Tell the client the actual stopping point on the first packet, even when
                    // the next authoritative position will only arrive after several client ticks.
                    var endpoint=gap>0?destination:pos.add(velocity);
                    var ahead=endpoint.add(direction.scale(gap));
                    var target=first(pos,ahead);
                    if(target!=null){
                        Vec3 center=pos.add(0,.9,0),hit=contact(target,center,ahead.add(0,.9,0));
                        double distance=Math.max(0,center.distanceTo(hit)-gap);
                        if(distance<1E-5){finish();impact.accept(target);return false;}
                        endpoint=pos.add(direction.scale(Math.min(pos.distanceTo(endpoint),distance)));
                        velocity=direction.scale(Math.min(velocity.length(),distance));
                    }
                    if(!AbilityTargeting.clearSweep(player,velocity)){finish();return false;}
                    if(intercepted(player,velocity)){finish(interrupted);return false;}
                    if(gap==0)sendMotion(velocity,pos.add(velocity));
                    else {
                        player.setDeltaMovement(velocity);
                        player.syncVelocity=false; // the bounded lease owns this movement
                        player.resetFallDistance();
                        Packets.sendToPlayer(player,new com.myriad.network.payload.AbilityMotionPayload((float)velocity.x,
                                (float)velocity.y,(float)velocity.z,endpoint.x,endpoint.y,endpoint.z,3));
                    }
                    return true;
                }
                void finish(){finish(end);}
                void finish(Runnable callback){if(ended)return;ended=true;owner.motionUntil=0;
                    player.setDeltaMovement(Vec3.ZERO);player.syncVelocity=true;player.resetFallDistance();
                    Packets.sendToPlayer(player,new NetworkSetup.DashPayload(0,0,0,-1));callback.run();}
                public void cancel(){if(token==owner.motionToken)finish(interrupted);}
            }
            var task=new FirstDash();if(task.step(ActionTime.multiplier(player.getUUID(),start)))owner.tasks.add(task);
        }
        /** Captures only the first enemy, then advances both bodies through independently checked sweeps. */
        public interface CarryContact {
            DashEscort hit(LivingEntity target, Vec3 heading, boolean carrying);
        }

        public void actionDashCarrying(Vec3 delta,int ticks,double radius,double turnPerTick,double turn,double carryTurn,
                                       CarryContact capture,Predicate<Vec3> blocked,BiConsumer<Vec3,Double> route){
            if(ticks<=0||delta.lengthSqr()<.0025||data.getBuff("g1_root")>0||data.getBuff("g1_stun")>0)return;
            final int token=++owner.motionToken;final long start=now(),impulse=KnockbackBuffer.impulseToken(player);
            beginOwnedMotion(owner, token,ticks);
            final class CarryDash implements Task {
                Vec3 direction=delta.normalize(), last=player.position();
                double moved,age,turned;
                long previous=start;
                boolean ended;
                DashEscort escort;
                final Set<UUID> hits=new HashSet<>();

                List<LivingEntity> contacts(Vec3 from,Vec3 to){
                    Vec3 a=from.add(0,.9,0),b=to.add(0,.9,0);
                    return DashHitbox.targets(player,from,to,radius,hits).stream().filter(t->SkillTargets.enemy(player,t))
                        .sorted(Comparator.comparingDouble(t->contact(t,a,b).distanceToSqr(a))).toList();
                }
                void attach(LivingEntity target){
                    if(!hits.add(target.getUUID()))return;
                    var result=capture.hit(target,direction,escort!=null);
                    if(escort==null && result!=null){
                        escort=result;
                        // Steering before contact must not consume the passenger phase's turn allowance.
                        turned=0;
                    }
                }
                void steer(double rate){
                    Vec3 aim=forward(1);
                    double angle=Math.atan2(direction.cross(aim).y,direction.dot(aim));
                    double remaining=Math.max(0,Math.toRadians(escort==null?turn:carryTurn)-turned);
                    double limit=Math.min(remaining,Math.toRadians(turnPerTick)*rate);
                    double change=Math.clamp(angle,-limit,limit);
                    turned+=Math.abs(change);
                    direction=direction.yRot((float)change).normalize();
                    route.accept(direction,delta.length()-moved);
                }
                Vec3 contact(LivingEntity target,Vec3 a,Vec3 b){
                    var box=target.getBoundingBox().inflate(radius+.25,.5,radius+.25);
                    return box.contains(a)?a:box.clip(a,b).orElse(b);
                }
                public boolean tick(long time){
                    if(ended)return false;
                    if(token!=owner.motionToken){finish(false,true);return false;}
                    if(time<=previous)return true;previous=time;
                    if(KnockbackBuffer.impulseToken(player)!=impulse){finish(false,true);return false;}
                    Vec3 pos=player.position();moved+=pos.subtract(last).horizontalDistance();
                    if(data.getBuff("g1_root")>0||data.getBuff("g1_stun")>0){finish(false,false);return false;}
                    for(var target:contacts(last,pos))attach(target);
                    AbilityVisuals.motionTrail(Cast.this,last,pos);last=pos;
                    double rate=ActionTime.multiplier(player.getUUID(),time);age+=rate;
                    if(moved>=delta.length()-.04||age>=ticks+4){finish(true,false);return false;}
                    owner.motionUntil=time+Math.max(2,(int)Math.ceil((ticks+4-age)/rate));return step(rate);
                }
                boolean step(double rate){
                    steer(rate);
                    double left=Math.max(0,delta.length()-moved);
                    double speed=delta.length()/ticks;
                    if(escort==null && left<1.25) speed*=Math.max(.38,left/1.25);
                    Vec3 pos=player.position(),velocity=direction.scale(Math.min(speed*rate,left));
                    if(escort==null){
                        var target=contacts(pos,pos.add(velocity)).stream().findFirst().orElse(null);
                        if(target!=null){
                            Vec3 a=pos.add(0,.9,0);double distance=a.distanceTo(contact(target,a,a.add(velocity)));
                            if(distance<1E-5)attach(target);
                            else velocity=direction.scale(Math.min(velocity.length(),distance));
                        }
                    }
                    if(!AbilityTargeting.clearSweep(player,velocity) || escort==null && blocked.test(velocity)){
                        finish(true,false);return false;
                    }
                    if(escort!=null){
                        Vec3 limited=escort.limit(velocity);
                        if(limited==null){finish(false,false);return false;}
                        if(!AbilityTargeting.finite(limited)||limited.dot(direction)<-.0001||limited.lengthSqr()>velocity.lengthSqr()+1E-7){finish(false,false);return false;}
                        if(limited.lengthSqr()<1E-10){finish(true,false);return false;}
                        if(!AbilityTargeting.clearSweep(player,limited)){finish(true,false);return false;}
                        velocity=limited;
                    }
                    if(intercepted(player,velocity)){finish(false,false);return false;}
                    // Resolve fractional contact on the server, without losing the last millimetres
                    // to client movement packet quantization or waiting for a round trip per step.
                    moveOwnedMotion(player, velocity);
                    Vec3 actual=player.position().subtract(pos);
                    if(escort!=null)escort.move(actual);
                    Packets.sendToPlayer(player,new com.myriad.network.payload.LeapStepPayload(token,player.position(),false,Vec3.ZERO));
                    if(actual.distanceToSqr(velocity)>1E-6){finish(false,false);return false;}
                    return true;
                }
                void finish(boolean allowed,boolean preserveMotion){
                    if(ended)return;ended=true;
                    if(escort!=null)escort.finish(allowed);
                    if(token==owner.motionToken)finishOwnedMotion(owner, token,preserveMotion?player.getDeltaMovement():Vec3.ZERO);
                    route.accept(direction,0.0);
                }
                public void cancel(){finish(false,token!=owner.motionToken);}
            }
            var task=new CarryDash();if(task.step(ActionTime.multiplier(player.getUUID(),start)))owner.tasks.add(task);
        }
        public void actionDash(Vec3 delta,int ticks,double radius,BiConsumer<LivingEntity,Boolean> impact,Runnable end,boolean turn,boolean stopAtHero){
            actionDash(delta,ticks,radius,impact,(from,to)->{},outcome->end.run(),turn,stopAtHero);
        }
        public void actionDash(Vec3 delta,int ticks,double radius,BiConsumer<LivingEntity,Boolean> impact,
                BiConsumer<Vec3,Vec3> stepSweep,Runnable end,boolean turn,boolean stopAtHero){
            actionDash(delta,ticks,radius,impact,stepSweep,outcome->end.run(),turn,stopAtHero);
        }
        /** Outcome-aware overload; legacy callbacks still run on every terminal outcome. */
        public void actionDash(Vec3 delta,int ticks,double radius,BiConsumer<LivingEntity,Boolean> impact,
                BiConsumer<Vec3,Vec3> stepSweep,Consumer<DashOutcome> onEnd,boolean turn,boolean stopAtHero){
            dash(delta,ticks,radius,impact,stepSweep,onEnd,turn,stopAtHero,true);
        }
        public void dash(Vec3 delta,int ticks,double radius,BiConsumer<LivingEntity,Boolean> impact,Runnable end,boolean turn,boolean stopAtHero){
            dash(delta,ticks,radius,impact,(from,to)->{},outcome->end.run(),turn,stopAtHero,false);
        }
        private void dash(Vec3 delta,int ticks,double radius,BiConsumer<LivingEntity,Boolean> impact,
                BiConsumer<Vec3,Vec3> stepSweep,Consumer<DashOutcome> onEnd,boolean turn,boolean stopAtHero,boolean local){
            if(data.getBuff("g1_root")>0||data.getBuff("g1_stun")>0||delta.lengthSqr()<.0025){
                skill.dashPose(this,AbilitySkill.DashPose.CANCEL,delta);
                if(onEnd!=null)onEnd.accept(DashOutcome.INTERRUPTED);
                return;
            }
            final int token=++owner.motionToken;
            final Vec3 destination=player.position().add(delta);final long start=now();final long impulse=KnockbackBuffer.impulseToken(player);
            owner.motionUntil=now()+ticks+4;
            final class Dash implements Task {
                Vec3 last=player.position(),direction=delta.normalize();final Set<UUID> hits=new HashSet<>();double moved,age;long lastTick=start;boolean ended;
                public boolean tick(long now){
                    if(ended)return false;
                    if(token!=owner.motionToken){ended=true;if(onEnd!=null)onEnd.accept(DashOutcome.INTERRUPTED);return false;}
                    if(now==start||local&&now<=lastTick)return true;lastTick=now;
                    if(local&&KnockbackBuffer.impulseToken(player)!=impulse){
                        owner.motionUntil=0;Vec3 forced=player.getDeltaMovement();
                        Packets.sendToPlayer(player,new NetworkSetup.DashPayload((float)forced.x,(float)forced.y,(float)forced.z,-1));
                        skill.dashPose(Cast.this,AbilitySkill.DashPose.CANCEL,direction);
                        ended=true;if(onEnd!=null)onEnd.accept(DashOutcome.INTERRUPTED);
                        return false;
                    }
                    double rate=local?ActionTime.multiplier(player.getUUID(),now):1;
                    if(local)owner.motionUntil=now+Math.max(2,(int)Math.ceil((ticks+4-age)/rate));
                    Vec3 pos=player.position();moved+=Math.max(0,pos.subtract(last).dot(direction));
                    stepSweep.accept(last,pos);
                    for(var target:DashHitbox.targets(player,last,pos,radius,hits)){boolean first=hits.isEmpty();hits.add(target.getUUID());
                        com.myriad.combat.IncomingDamage.melee(player, target, () -> {
                            impact.accept(target, first);
                            return null;
                        });
                        if(stopAtHero&&hero(target)){finish(AbilitySkill.DashPose.FINISH,DashOutcome.COMPLETED);return false;}}
                    AbilityVisuals.motionTrail(Cast.this,last,pos);last=pos;
                    age+=rate;
                    boolean controlled=data.getBuff("g1_root")>0||data.getBuff("g1_stun")>0;
                    if(age>=ticks+4||moved>=delta.length()-.04||!turn&&pos.distanceToSqr(destination)<.0025||controlled){
                        finish(controlled?AbilitySkill.DashPose.CANCEL:AbilitySkill.DashPose.FINISH,
                                controlled?DashOutcome.INTERRUPTED:DashOutcome.COMPLETED);return false;
                    }
                    if(turn)direction=direction.lerp(forward(1),.18).normalize();
                    double step=Math.min(delta.length()/ticks*rate,Math.max(0,delta.length()-moved));Vec3 velocity=direction.scale(step);
                    if(!AbilityTargeting.clearSweep(player,velocity)){finish(AbilitySkill.DashPose.FINISH,DashOutcome.WALL_STOPPED);return false;}
                    if(intercepted(player,velocity)){finish(AbilitySkill.DashPose.CANCEL,DashOutcome.INTERRUPTED);return false;}
                    sendMotion(velocity,turn?pos.add(direction.scale(delta.length()-moved)):destination);
                    skill.dashPose(Cast.this,AbilitySkill.DashPose.MOVING,direction);return true;}
                void finish(AbilitySkill.DashPose phase,DashOutcome outcome){
                    if(ended)return;ended=true;
                    owner.motionUntil=0;Vec3 v=phase==AbilitySkill.DashPose.CANCEL||skill.requiresStandingPoint()?Vec3.ZERO:player.getDeltaMovement().scale(.12);
                    player.setDeltaMovement(v);player.syncVelocity=true;player.resetFallDistance();
                    Packets.sendToPlayer(player,new NetworkSetup.DashPayload((float)v.x,(float)v.y,(float)v.z,-1));
                    skill.dashPose(Cast.this,phase,direction);
                    if(onEnd!=null)onEnd.accept(outcome);}
            }
            var dash=new Dash();Vec3 v=delta.scale((local?ActionTime.multiplier(player.getUUID(),now()):1)/ticks);
            if(!AbilityTargeting.clearSweep(player,v)){dash.finish(AbilitySkill.DashPose.CANCEL,DashOutcome.WALL_STOPPED);return;}
            if(intercepted(player,v)){dash.finish(AbilitySkill.DashPose.CANCEL,DashOutcome.INTERRUPTED);return;}
            sendMotion(v,destination);owner.tasks.add(dash);
            skill.dashPose(this,AbilitySkill.DashPose.START,delta);
        }
        /** Multi-waypoint action dash (e.g. Sulan R-A chaining across Wind Eyes); stops further legs on wall or CC. */
        public void actionDashChain(List<Vec3> waypoints, double radius,
                BiConsumer<LivingEntity, Integer> impact, IntConsumer legReached, Consumer<Boolean> finish) {
            if (waypoints == null || waypoints.isEmpty() || data.getBuff("g1_root") > 0 || data.getBuff("g1_stun") > 0) {
                skill.dashPose(this, AbilitySkill.DashPose.CANCEL, forward(1));
                finish.accept(false);
                return;
            }
            final int token = ++owner.motionToken;
            final long start = now();
            final long impulse = KnockbackBuffer.impulseToken(player);
            final class ChainDash implements Task {
                int legIndex;
                Vec3 last = player.position();
                Vec3 waypoint = waypoints.get(0);
                Vec3 direction = forward(1);
                double legLength;
                int legTicks;
                double moved, age;
                long lastTick = start;
                boolean startedPose, ended;
                final Set<UUID> legHits = new HashSet<>();

                boolean startLeg(long now, double rate) {
                    while (legIndex < waypoints.size()) {
                        waypoint = waypoints.get(legIndex);
                        Vec3 delta = waypoint.subtract(player.position());
                        legLength = delta.length();
                        legHits.clear();
                        moved = 0;
                        age = 0;
                        last = player.position();
                        if (legLength < 0.25) {
                            legReached.accept(legIndex);
                            legIndex++;
                            continue;
                        }
                        direction = delta.normalize();
                        legTicks = Math.clamp((int) Math.ceil(legLength / 3.0), 3, 6);
                        double step = Math.min(legLength / legTicks * rate, legLength);
                        Vec3 v = direction.scale(step);
                        if (!AbilityTargeting.clearSweep(player, v) || intercepted(player, v)) {
                            stop(startedPose ? AbilitySkill.DashPose.FINISH : AbilitySkill.DashPose.CANCEL, false);
                            return false;
                        }
                        owner.motionUntil = now + Math.max(2, (int) Math.ceil((legTicks + 4) / Math.max(0.1, rate)));
                        sendMotion(v, waypoint);
                        if (!startedPose) {
                            startedPose = true;
                            skill.dashPose(Cast.this, AbilitySkill.DashPose.START, direction);
                        } else {
                            skill.dashPose(Cast.this, AbilitySkill.DashPose.MOVING, direction);
                        }
                        return true;
                    }
                    stop(startedPose ? AbilitySkill.DashPose.FINISH : AbilitySkill.DashPose.CANCEL, true);
                    return false;
                }

                @Override public boolean tick(long now) {
                    if (ended || token != owner.motionToken) return false;
                    if (now == start || now <= lastTick) return true;
                    lastTick = now;
                    if (KnockbackBuffer.impulseToken(player) != impulse) {
                        ended = true;
                        owner.motionUntil = 0;
                        Vec3 forced = player.getDeltaMovement();
                        Packets.sendToPlayer(player, new NetworkSetup.DashPayload((float) forced.x, (float) forced.y, (float) forced.z, -1));
                        skill.dashPose(Cast.this, AbilitySkill.DashPose.CANCEL, direction);
                        finish.accept(false);
                        return false;
                    }
                    double rate = ActionTime.multiplier(player.getUUID(), now);
                    Vec3 pos = player.position();
                    moved += Math.max(0, pos.subtract(last).dot(direction));
                    for (var target : DashHitbox.targets(player, last, pos, radius, legHits)) {
                        legHits.add(target.getUUID());
                        impact.accept(target, legIndex);
                    }
                    AbilityVisuals.motionTrail(Cast.this, last, pos);
                    last = pos;
                    age += rate;
                    if (data.getBuff("g1_root") > 0 || data.getBuff("g1_stun") > 0) {
                        stop(AbilitySkill.DashPose.CANCEL, false);
                        return false;
                    }
                    if (moved >= legLength - 0.04 || pos.distanceToSqr(waypoint) <= 0.16 || age >= legTicks + 4) {
                        legReached.accept(legIndex);
                        legIndex++;
                        return startLeg(now, rate);
                    }
                    double step = Math.min(legLength / legTicks * rate, Math.max(0, legLength - moved));
                    Vec3 velocity = direction.scale(step);
                    if (!AbilityTargeting.clearSweep(player, velocity)) {
                        if (pos.distanceToSqr(waypoint) <= 2.2 * 2.2
                                && player.level().clip(new ClipContext(pos.add(0, 0.9, 0), waypoint.add(0, 0.9, 0),
                                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).getType() == HitResult.Type.MISS) {
                            legReached.accept(legIndex);
                        }
                        stop(AbilitySkill.DashPose.FINISH, false);
                        return false;
                    }
                    if (intercepted(player, velocity)) {
                        stop(AbilitySkill.DashPose.CANCEL, false);
                        return false;
                    }
                    owner.motionUntil = now + Math.max(2, (int) Math.ceil((legTicks + 4 - age) / Math.max(0.1, rate)));
                    sendMotion(velocity, waypoint);
                    skill.dashPose(Cast.this, AbilitySkill.DashPose.MOVING, direction);
                    return true;
                }

                void stop(AbilitySkill.DashPose phase, boolean completed) {
                    if (ended) return;
                    ended = true;
                    owner.motionUntil = 0;
                    Vec3 v = player.getDeltaMovement().scale(0.12);
                    player.setDeltaMovement(v);
                    player.syncVelocity = true;
                    player.resetFallDistance();
                    Packets.sendToPlayer(player, new NetworkSetup.DashPayload((float) v.x, (float) v.y, (float) v.z, -1));
                    skill.dashPose(Cast.this, phase, direction);
                    finish.accept(completed);
                }

                @Override public void cancel() {
                    if (token == owner.motionToken && !ended) stop(AbilitySkill.DashPose.CANCEL, false);
                }
            }
            var chain = new ChainDash();
            if (chain.startLeg(start, ActionTime.multiplier(player.getUUID(), start))) {
                owner.tasks.add(chain);
            }
        }
        private void sendMotion(Vec3 velocity,Vec3 destination){player.setDeltaMovement(velocity);player.syncVelocity=true;player.resetFallDistance();
            Packets.sendToPlayer(player,new com.myriad.network.payload.AbilityMotionPayload((float)velocity.x,(float)velocity.y,(float)velocity.z,
                    destination.x,destination.y,destination.z,3));}
        /** The dedicated leap owns the body after vanilla restores the last accepted client position. */
        public void actionLeap(Vec3 destination, int ticks, double height, Runnable landed) {
            int token = ++owner.motionToken;
            long start = now();
            Vec3 origin = player.position();
            long impulse = KnockbackBuffer.impulseToken(player);
            beginOwnedMotion(owner, token, ticks);
            skill.leapPose(this, AbilitySkill.DashPose.START, 0);
            owner.tasks.add(new Task() {
                private long lastTick = start;
                private double progress;

                @Override public boolean tick(long time) {
                    if (token != owner.motionToken) return false;
                    if (time <= lastTick) return true;
                    lastTick = time;
                    boolean forced = KnockbackBuffer.impulseToken(player) != impulse;
                    if (forced || data.getBuff("g1_root") > 0 || data.getBuff("g1_stun") > 0)
                        return end(false, forced ? player.getDeltaMovement() : Vec3.ZERO);

                    double rate = ActionTime.multiplier(player.getUUID(), time);
                    progress = Math.min(ticks, progress + rate);
                    owner.motionUntil = time + Math.max(2, (int) Math.ceil((ticks + 8 - progress) / rate));
                    double t = progress / ticks;
                    Vec3 from = player.position();
                    Vec3 next = AbilityTargeting.arcPoint(origin, destination, height, t);
                    Vec3 step = next.subtract(from);
                    if (!AbilityTargeting.clearArcStep(player, from, next)) return end(false, Vec3.ZERO);

                    moveOwnedMotion(player, step);
                    if (player.position().distanceToSqr(next) > 1E-6) return end(false, Vec3.ZERO);
                    AbilityVisuals.motionTrail(Cast.this, from, player.position());
                    if (progress >= ticks) return end(safe(player.position()), Vec3.ZERO);
                    Packets.sendToPlayer(player, new com.myriad.network.payload.LeapStepPayload(token, player.position(), false, Vec3.ZERO));
                    skill.leapPose(Cast.this, AbilitySkill.DashPose.MOVING, t);
                    return true;
                }

                private boolean end(boolean arrived, Vec3 velocity) {
                    finishOwnedMotion(owner, token, velocity);
                    skill.leapPose(Cast.this, arrived ? AbilitySkill.DashPose.FINISH : AbilitySkill.DashPose.CANCEL, 0);
                    if (arrived) landed.run();
                    return false;
                }
            });
        }
        public void portal(Vec3 from,Vec3 to,int duration,BiConsumer<Vec3,Vec3> travel){
            Memory memory=memory("portal");int token=++memory.count;memory.targets.clear();whileActive(duration,age->{if(token!=memory.count)return false;
                if(age>0&&age%6==0&&age<duration){
                    int life=Math.min(6,duration-age);
                    AbilityVisuals.portalAnchor(this,from,to,life);AbilityVisuals.portalAnchor(this,to,from,life);
                }
                for(var ally:allies(from,2)){if(ally.isShiftKeyDown()&&ally.position().distanceToSqr(from)<=2.25&&memory.targets.getOrDefault(ally.getUUID(),0L)<=now()
                        &&PlayerDataProvider.get(ally).getBuff("g1_root")==0&&PlayerDataProvider.get(ally).getBuff("g1_stun")==0&&AbilityTargeting.canStand(ally,to)){
                    ally.teleportTo(to.x,to.y,to.z);memory.targets.put(ally.getUUID(),now()+PORTAL_TRAVEL_REUSE_TICKS);travel.accept(from,to);}}
                for(var ally:allies(to,2)){if(ally.isShiftKeyDown()&&ally.position().distanceToSqr(to)<=2.25&&memory.targets.getOrDefault(ally.getUUID(),0L)<=now()
                        &&PlayerDataProvider.get(ally).getBuff("g1_root")==0&&PlayerDataProvider.get(ally).getBuff("g1_stun")==0&&AbilityTargeting.canStand(ally,from)){
                    ally.teleportTo(from.x,from.y,from.z);memory.targets.put(ally.getUUID(),now()+PORTAL_TRAVEL_REUSE_TICKS);travel.accept(to,from);}}
                return true;
            });
            AbilityVisuals.portalAnchor(this,from,to,6);
            AbilityVisuals.portalAnchor(this,to,from,6);
        }
    }
}
