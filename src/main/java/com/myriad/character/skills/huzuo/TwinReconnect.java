package com.myriad.character.skills.huzuo;

import com.myriad.combat.effect.SilenceSystem;
import com.myriad.game.GameManager;
import com.myriad.player.PlayerDataProvider;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.phys.Vec3;

/** In-memory same-round handoff. No old player, mob, task or level stays reachable. */
public final class TwinReconnect {
    private TwinReconnect() {}
    private static final Map<UUID,Seat> OFFLINE=new HashMap<>();
    private record Body(Vec3 at,float yaw,float pitch,float hp,long root,long stun,long silence,
                        long burning,List<MobEffectInstance> effects) {}
    private record Seat(Object dimension,long time,boolean wei,Body current,Body other,Map<String,Long> cooldowns,
                        long ready,int swapDuration,long ban,boolean close,long fatigue,long deadline,Vec3 mask,
                        boolean paid,UUID killer,int mode,Vec3 destination,int zuo,int weiHits,long zuoLast,long weiLast,
                        double zuoRecovery,double weiRecovery,float mana) {}
    public static void logout(ServerPlayer p) {
        var manager=GameManager.get();
        var s=TwinState.ACTIVE.get(p.getUUID());
        if (s==null || manager==null || manager.getPhase()!=GameManager.Phase.PLAYING
                || !manager.isParticipant(p.getUUID())) return;
        if (s.solo.pending()) s.solo.resolve();
        if (!s.solo.finalizing) store(s);
    }
    private static Body save(TwinState s,boolean active) {
        var e=active?s.p:s.actor;
        if (e==null) return null;
        long now=s.now();
        return new Body(e.position(),e.getYRot(),e.getXRot(),active?s.p.getHealth():s.reserve,
                active?now+s.data.getBuff("g1_root"):s.actor.root,
                active?now+s.data.getBuff("g1_stun"):s.actor.stun,
                now+SilenceSystem.remaining(e),now+e.getRemainingFireTicks(),
                e.getActiveEffects().stream().filter(effect->!effect.getEffect().value().isBeneficial()).map(MobEffectInstance::new).toList());
    }
    static void store(TwinState s) {
        var cd=new HashMap<String,Long>();
        for (int i=2;i<8;i++) {
            String id=TwinState.node(i).getId();
            cd.put(id,s.now()+s.data.getCooldown(id));
            if (i<6) cd.put(id+"_reserve",s.now()+s.data.getCooldown(id+"_reserve"));
        }
        var a=s.attack;
        OFFLINE.put(s.p.getUUID(),new Seat(s.level.dimension(),s.now(),s.wei,save(s,true),save(s,false),cd,
                s.ready,s.swapDuration,s.ban,s.close,s.solo.fatigue,s.solo.deadline,s.solo.mask,s.solo.paid,
                s.solo.killer==null?null:s.solo.killer.getUUID(),s.partner.mode,s.partner.destination,
                a.zuo.count,a.wei.count,a.zuo.last,a.wei.last,a.zuo.remaining,a.wei.remaining,s.data.getMana()));
    }
    public static void login(ServerPlayer p) {
        var manager=GameManager.get();
        if (manager==null || manager.getPhase()!=GameManager.Phase.PLAYING || !manager.isParticipant(p.getUUID())
                || !"huzuo".equals(PlayerDataProvider.get(p).getCharacterId())) {
            OFFLINE.remove(p.getUUID());
            return;
        }
        restore(p);
    }
    static void restore(ServerPlayer p) {
        var seat=OFFLINE.remove(p.getUUID());
        if (seat==null || !p.level().dimension().equals(seat.dimension)) return;
        var s=TwinState.of(p);
        long elapsed=Math.max(0,s.now()-seat.time);
        s.wei=seat.wei;
        s.ready=seat.ready;
        s.swapDuration=seat.swapDuration;
        s.close=seat.close;
        s.ban=seat.ban;
        s.solo.paid=seat.paid;
        s.solo.deadline=seat.deadline;
        s.solo.fatigue=seat.fatigue;
        s.solo.mask=seat.mask;
        s.solo.killer=seat.killer==null?null:s.level.getEntity(seat.killer);
        restoreBody(s,seat.current,true,elapsed);
        if (seat.other==null) {
            s.removeActor();
            s.reserve=0;
        } else {
            restoreBody(s,seat.other,false,elapsed);
            s.partner.mode=seat.mode;
            s.partner.destination=seat.destination;
        }
        s.attack.zuo.last=seat.zuoLast;
        s.attack.wei.last=seat.weiLast;
        s.attack.zuo.count=seat.zuo;
        s.attack.wei.count=seat.weiHits;
        s.attack.zuo.remaining=Math.max(0,seat.zuoRecovery-elapsed);
        s.attack.wei.remaining=Math.max(0,seat.weiRecovery-elapsed);
        s.data.setMana(seat.mana);
        seat.cooldowns.forEach((key,end)->s.data.setCooldown(key,s.left(end)));
        s.stats();
        if (s.solo() && s.solo.deadline<=s.now()) s.solo.die(s.solo.killer);
        else PlayerDataProvider.syncToClient(p);
    }
    private static void restoreBody(TwinState s,Body b,boolean active,long elapsed) {
        var e=active?s.p:s.actor;
        if (active) {
            s.p.setHealth(b.hp);
            s.data.setBuff("g1_root",s.left(b.root));
            s.data.setBuff("g1_stun",s.left(b.stun));
            if (s.legal(b.at)) s.move(b.at,b.yaw,b.pitch);
        } else {
            s.reserve=b.hp;
            s.actor.root=b.root;
            s.actor.stun=b.stun;
            s.actor.setPos(b.at);
            s.actor.setYRot(b.yaw);
            s.actor.setXRot(b.pitch);
        }
        e.setRemainingFireTicks(s.left(b.burning));
        SilenceSystem.apply(e,s.left(b.silence));
        for (var fx:b.effects) {
            e.removeEffect(fx.getEffect());
            if (fx.isInfiniteDuration()) e.addEffect(fx);
            else if (fx.getDuration()>elapsed)
                e.addEffect(new MobEffectInstance(fx.getEffect(),fx.getDuration()-(int)elapsed,fx.getAmplifier(),
                        fx.isAmbient(),fx.isVisible(),fx.showIcon()));
        }
    }
    public static void clear() { OFFLINE.clear(); }
}
