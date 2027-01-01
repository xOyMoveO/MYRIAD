package com.myriad.character.skills.yike;
import com.myriad.game.duel.DuelClock;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;

import com.myriad.combat.InputFailure;

import com.myriad.character.ability.*;
import com.myriad.combat.*;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.phys.*;
import java.util.*;

/** Free physical attack: a left-button flight, separate from every paid spell. */
public final class YikeBasicAttack {
    public static final double RANGE = 10;
    public static final double FLIGHT_SPEED = 1.3 * HeroProjectileTuning.SPEED;
    public static final double MUZZLE_OFFSET = .4;
    private static final int MAX_FLIGHT_TICKS = HeroProjectileTuning.timeout(RANGE / FLIGHT_SPEED);
    private static final double HIT_RADIUS = .12 * HeroProjectileTuning.ENTITY_PADDING;
    private static final class Recovery {ActionTime.Progress progress;int total;long tick;}
    private static final Map<UUID,Recovery> RECOVERY=new HashMap<>();
    private YikeBasicAttack(){}
    public static void tick(ServerPlayer p){var s=RECOVERY.get(p.getUUID());if(s==null)return;
        if(s.progress.advance(DuelClock.now(p),ActionTime.multiplier(p.getUUID(),DuelClock.now(p)),s.total))RECOVERY.remove(p.getUUID());}
    public static int remaining(ServerPlayer p){var s=RECOVERY.get(p.getUUID());return s==null?0:(int)Math.ceil(s.total-s.progress.completed());}
    public static int recoveryTicks(double attackSpeed) { return (int) Math.ceil(20 / Math.max(.1, attackSpeed)); }
    public static int total(ServerPlayer p){var s=RECOVERY.get(p.getUUID());return s==null?recoveryTicks(p.getAttributeValue(ModAttributes.ATTACK_SPEED)):s.total;}
    public static void tryFire(ServerPlayer p){
        var data=PlayerDataProvider.get(p);tick(p);
        if(!AbilityRuntime.valid(p)||!"yike".equals(data.getCharacterId())||!p.getMainHandItem().is(ModItems.HONG_LIE.get())
                ||!BasicAttackSystem.canAttackNow(p,data))return;
        if(data.getBuff("g1_stun")>0){InputFailure.STUN.send(p);return;}
        if(AbilityRuntime.channeling(p)||SkillChargeSystem.active(p)||PrismaticBeam.active(p)){InputFailure.CHANNEL.send(p);return;}
        if(YikeStance.active(p)){InputFailure.LINK.send(p);return;}
        if(remaining(p)>0){InputFailure.RECOVERING.send(p);return;}
        com.myriad.combat.BasicAttackSystem.released(p);
        var s=new Recovery();s.total=total(p);s.progress=new ActionTime.Progress(DuelClock.now(p));RECOVERY.put(p.getUUID(),s);
        var c=AbilityRuntime.context(p,YikeRework.q(p));
        Vec3 origin=p.getEyePosition();
        Vec3 direction=BasicAttackAssist.magnetizedAim(p, origin, p.getLookAngle(), RANGE, 4.5, HIT_RADIUS);
        Vec3 muzzleTarget=origin.add(direction.scale(MUZZLE_OFFSET));
        var muzzleClip=ProjectileBasicAttack.clip(p,origin,muzzleTarget);
        float damage=(float)p.getAttributeValue(ModAttributes.PHYSICAL_ATTACK);
        WeaponPosePayload.play(p, Move.CANNON_BASIC, 5);
        PlayerDataProvider.syncToClient(p);
        if(muzzleClip.blocked()){
            double clear=origin.distanceTo(muzzleClip.end());
            Vec3 safeMuzzle=origin.add(direction.scale(Math.max(0,clear-.035)));
            YikeAudio.play(p,"basic",safeMuzzle,.35f,1.2f);
            if(muzzleClip.windBlocked()){
                muzzleClip.showWindIntercept();
            }else{
                YikeVfx.event(c,"basic_muzzle",safeMuzzle,muzzleClip.end(),.2f,3);
            }
            YikeVfx.event(c,"dissipate",safeMuzzle,safeMuzzle,.16f,3);
            return;
        }
        Vec3[] previous = {null};
        Vec3[] pos={muzzleTarget};double[] distance={0};long[] last={c.now()};UUID flight=UUID.randomUUID();int visual=c.newVisualInstance();
        Vec3 muzzleFlashEnd=YikeVfx.clipMuzzleAhead(p,pos[0],direction,.35);
        YikeVfx.event(c,"basic_muzzle",pos[0],muzzleFlashEnd,.2f,3);YikeAudio.play(p,"basic",pos[0],.35f,1.2f);
        c.whileActive(MAX_FLIGHT_TICKS,age->{
            if(c.now()<=last[0])return true;last[0]=c.now();
            Vec3 from = pos[0];
            if (distance[0] == 0 && ProjectileBasicAttack.clip(c.player, origin, from).blocked()) {
                ActionTime.clearTarget(flight);
                YikeVfx.finish(c, visual);
                return false;
            }
            double remaining = RANGE - distance[0];
            double step = Math.min(remaining, FLIGHT_SPEED * AbilityRuntime.projectileRate(c.player, flight, from, c.now()));
            var segment = ProjectileBasicAttack.clip(c.player, from, from.add(direction.scale(step)));
            Vec3 to = segment.end();
            var candidates = segment.candidates(HIT_RADIUS, t -> !(t instanceof ArmorStand) && !(t instanceof Mannequin));
            var baselineQuery = new AABB(from, to).inflate(HIT_RADIUS);
            var contact = candidates.stream().filter(t -> baselineQuery.intersects(t.getBoundingBox()))
                    .map(t -> segment.contact(t.getBoundingBox(),HIT_RADIUS,remaining)
                            .map(at -> new ProjectileBasicAttack.Hit(t,at)))
                    .flatMap(Optional::stream)
                    .min(Comparator.comparingDouble(hit -> hit.point().distanceToSqr(from))).orElse(null);
            var target = contact == null ? null : contact.target();
            if (target == null) {
                var assisted = ProjectileBasicAttack.firstAssistedHit(segment, candidates, HIT_RADIUS, remaining, distance[0]);
                if (assisted != null) target = assisted.target();
            }
            if (target != null) {
                var struck = target;
                // The collision tick sends only a burst. Use the last actually displayed segment, if any.
                if (previous[0] == null) DamageCalc.dealBasicDamage(c.player, target, damage, DamageCalc.Kind.PHYSICAL);
                else com.myriad.combat.IncomingDamage.flight(c.player, struck, previous[0], from,
                        () -> DamageCalc.dealBasicDamage(c.player, struck, damage, DamageCalc.Kind.PHYSICAL));
                YikeVfx.event(c,"basic_hit",target.getBoundingBox().getCenter(),target.getBoundingBox().getCenter(),.25f,4);
                ActionTime.clearTarget(flight);YikeVfx.finish(c,visual);return false;
            }
            if(RefractionPrisms.onBasicSegment(c.player,from,to,HIT_RADIUS,flight)!=null
                    ||com.myriad.character.skills.rivet.RivetBarricades.onBasicSegment(c.player,from,to,HIT_RADIUS,flight)!=null){YikeVfx.basicFlight(c,from,to,visual);ActionTime.clearTarget(flight);YikeVfx.finish(c,visual);return false;}
            previous[0] = from;
            YikeVfx.basicFlight(c,from,to,visual);distance[0]+=from.distanceTo(to);pos[0]=to;
            if(segment.windBlocked()) segment.showWindIntercept();
            if(segment.blocked()||distance[0]>=RANGE-1E-5){ActionTime.clearTarget(flight);YikeVfx.finish(c,visual);return false;}return true;
        },()->{ActionTime.clearTarget(flight);YikeVfx.finish(c,visual);});
    }
    public static void clear(ServerPlayer p){RECOVERY.remove(p.getUUID());}
}
