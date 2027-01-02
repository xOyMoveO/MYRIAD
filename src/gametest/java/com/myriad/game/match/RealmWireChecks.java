package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.realm.SkyEncounter;
import com.myriad.game.realm.SkyAccess;
import com.myriad.game.realm.TideBasin;
import com.myriad.game.realm.worlds.RealmScene.Hint;
import com.myriad.network.RealmReceiver;
import com.myriad.network.MinimapProjection;
import com.myriad.network.RealmProjection;
import com.myriad.network.RealmProjection.Floor;
import com.myriad.network.RealmProjection.Mark;
import com.myriad.network.RealmWire.Sender;
import com.myriad.network.payload.RealmFramePayload;
import com.myriad.network.payload.RealmFramePayload.*;
import com.myriad.network.payload.SkyBattlePayload;
import com.myriad.network.payload.SkyBattlePayload.Action;
import com.myriad.network.payload.SkyBattlePayload.SkyAction;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Random;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.phys.Vec3;

import static com.myriad.network.RealmReceiver.Result.*;

/** The live Play codecs and stream machines; no client classes or simulated gameplay outcomes. */
public final class RealmWireChecks {
    private static final UUID VIEWER=new UUID(591,1), SESSION=new UUID(591,2);
    private static final String DIM="myriad:arena_3v3";
    private static final Scope SCOPE=new Scope(SESSION,VIEWER,1,DIM,3);

    private static void check(boolean passed,String why) {
        if (!passed) throw new AssertionError("Realm wire: "+why);
    }

    private static <T> int roundTrip(StreamCodec<FriendlyByteBuf,T> codec,T value) {
        var b=new FriendlyByteBuf(Unpooled.buffer());
        try {
            codec.encode(b,value);
            int size=b.readableBytes();
            check(value.equals(codec.decode(b)) && !b.isReadable(),"round-trip "+value);
            return size;
        } finally { b.release(); }
    }

    private static RealmReceiver.Result apply(RealmReceiver r,RealmFramePayload frame,long clock) {
        return r.accept(frame,VIEWER,DIM,3,clock);
    }

    private static SkyBattlePayload sky(long t,Action action) {
        return new SkyBattlePayload(SESSION,t,SkyEncounter.Phase.WARDEN,0,0,0,10,action,0,2,
                (int)(60-t%60),-1,0,9,false,9,15,true,false,false,false);
    }

    private static Hint hint(int left,boolean use) {
        return new Hint("whale.dive",new Vec3(22.5,101,-34.25),left,use);
    }

    public static void run() {
        for (var action:Action.values()) {
            roundTrip(SkyBattlePayload.CODEC,sky(4,action));
            roundTrip(SkyAction.CODEC,new SkyAction(SESSION,4,action,7,8));
        }
        roundTrip(Press.CODEC,new Press(SESSION,2,3,4));
        roundTrip(Sync.CODEC,new Sync(SESSION,2));

        var scope=new Sender(SCOPE);
        var window=new com.myriad.game.realm.RealmGate.Window(true,1,4,2,-24,5,36);
        var beam=new Hint("gate.beam",Vec3.ZERO,0,true);
        var lens=new RealmReceiver();
        var seen=scope.update(0,null,beam,null,null,window);
        var unseen=scope.update(2,null,beam,null);
        check(roundTrip(RealmFramePayload.CODEC,seen)<128 && roundTrip(RealmFramePayload.CODEC,unseen)<80
                && apply(lens,seen,0)==APPLIED && window.equals(lens.window()) && apply(lens,unseen,2)==APPLIED
                && lens.window()==null && apply(lens,seen,3)==STALE && lens.window()==null,
                "immediate withdrawal and stale gate image");
        var renewed=scope.update(4,null,beam,null,null,window);
        check(apply(lens,renewed,4)==APPLIED && lens.fresh(9) && lens.window()==null,"window expires before hint");
        var gravity=new Sender(SCOPE);
        var rider=new RealmReceiver();
        var surface=new Hint("inversion.turn",Vec3.ZERO,5,false);
        int step=0;
        for (var axis:net.minecraft.core.Direction.values()) {
            var frame=gravity.update(step,null,surface,null,null,null,axis,null);
            check(roundTrip(RealmFramePayload.CODEC,frame)<128 && apply(rider,frame,step)==APPLIED
                    && rider.up()==axis, "local up "+axis);
            step+=2;
        }
        rider.hide();
        check(rider.up()==null,"leaked gravity after leaving");
        for (int raw=0;raw<512;raw++) {
            boolean valid=(raw>>5&3)<3 && (raw>>2&7)<=6 && ((raw&256)==0 || (raw&128)!=0);
            try {
                var decoded=com.myriad.game.realm.Worldbearer.Pose.unpack(raw);
                check(valid && decoded.packed()==raw,"worldbearer packed flags "+raw);
            } catch (IllegalArgumentException failure) {
                check(!valid,"valid pose rejected "+raw);
            }
        }
        var giant=new Sender(SCOPE);
        var walker=new RealmReceiver();
        var ascent=new Hint("colossus.ascend",Vec3.ZERO,0,true);
        int time=0;
        for (var detail:com.myriad.game.realm.Worldbearer.Detail.values()) for(int lit=0;lit<=6;lit++) {
            var pose=new com.myriad.game.realm.Worldbearer.Pose(true,lit>0,lit,detail,lit>=5,lit==6);
            var visual=giant.update(time,null,ascent,null,null,null,null,pose);
            check(roundTrip(RealmFramePayload.CODEC,visual)<128 && apply(walker,visual,time)==APPLIED
                    && pose.equals(walker.beast()),"per-view colossus detail");
            time+=4;
        }
        walker.hide();
        check(walker.beast()==null,"colossus after withdrawal");
        var waves=new Sender(SCOPE);
        var diver=new RealmReceiver();
        var exposed=new TideBasin.View(false,true,TideBasin.Phase.HIGH,4,14,0,124,910);
        var above=new TideBasin.View(false,true,TideBasin.Phase.FALLING,3,8,0,0,671);
        var flood=waves.update(0,null,hint(0,false),null,exposed,null);
        var ebb=waves.update(4,null,hint(0,false),null,above,null);
        int wetBytes=roundTrip(RealmFramePayload.CODEC,flood), dryBytes=roundTrip(RealmFramePayload.CODEC,ebb);
        check(wetBytes<128 && dryBytes<80 && apply(diver,flood,0)==APPLIED && exposed.equals(diver.water())
                && ebb.kind()==Kind.CLOCK && apply(diver,ebb,4)==APPLIED && above.equals(diver.water())
                && apply(diver,flood,5)==STALE && above.equals(diver.water())
                && !diver.fresh(17) && diver.water()==null,"tide codec, personal exposure, stale and expired views");
        Myriad.LOGGER.info("[realmfall] water payload full={} clock={}",wetBytes,dryBytes);
        var sender=new Sender(SCOPE);
        var r=new RealmReceiver();
        var a=sender.update(0,sky(0,Action.WARDEN),null,new Transit(255,-24.5f,25.5f));
        var b=sender.update(4,sky(4,Action.WARDEN),null,new Transit(253,-23.5f,24.5f));
        int full=roundTrip(RealmFramePayload.CODEC,a);
        int delta=roundTrip(RealmFramePayload.CODEC,b);
        check(b.kind()==Kind.CLOCK && full>delta && full<160 && delta<96,"payload budget");
        check(r.accept(a,SESSION,DIM,3,0)==STALE && r.accept(a,VIEWER,"minecraft:overworld",3,0)==STALE
                && r.accept(a,VIEWER,DIM,4,0)==STALE && r.sky()==null,"recipient, dimension, version");
        check(apply(r,a,0)==APPLIED && apply(r,b,4)==APPLIED && r.sky().equals(sky(4,Action.WARDEN))
                && r.transit().equals(b.transit()) && apply(r,a,4)==STALE,"sky and transport clock");
        check(!sender.consume(a.sequence(),1,Action.WARDEN) && !sender.consume(a.sequence(),0,Action.GLIDE)
                && !sender.consume(a.sequence(),0,null) && sender.consume(a.sequence(),0,Action.WARDEN)
                && !sender.consume(a.sequence(),0,Action.WARDEN) && !sender.consume(b.sequence(),4,Action.WARDEN),
                "not offered or replayed intent");

        var delayed=sender.update(8,null,hint(60,true),null);
        var gap=sender.update(12,null,hint(56,true),null);
        check(apply(r,gap,12)==NEED_FULL && apply(r,delayed,12)==STALE && r.sky()==null && r.hint()==null,
                "missing baseline, late full");
        sender.requestFull();
        var restored=sender.update(16,null,hint(52,true),null);
        roundTrip(RealmFramePayload.CODEC,restored);
        check(restored.kind()==Kind.HINT && apply(r,restored,16)==APPLIED && r.hint().equals(hint(52,true)),
                "authorized repair only");
        var clock=sender.update(20,null,hint(48,true),null);
        check(apply(r,clock,20)==APPLIED && r.hint().equals(hint(48,true))
                && !sender.consume(restored.sequence(),16,Action.WARDEN) && sender.consume(restored.sequence(),16,null)
                && !sender.consume(clock.sequence(),20,null),"hint delta and replay");
        var revoked=sender.update(24,null,hint(44,false),null);
        check(!sender.consume(revoked.sequence(),24,null) && apply(r,revoked,24)==APPLIED && !r.hint().actionable(),
                "withdrawn interaction");
        check(r.fresh(36) && !r.fresh(37) && r.hint()==null,"timeout");
        var hidden=sender.stop(25,false);
        roundTrip(RealmFramePayload.CODEC,hidden);
        check(apply(r,hidden,38)==HIDDEN && sender.stop(26,false)==null,"one hide");
        var resumed=sender.update(28,null,hint(40,true),null);
        check(apply(r,resumed,40)==APPLIED && r.hint().actionable(),"same-seat resume");
        var clear=sender.stop(28,true);
        roundTrip(RealmFramePayload.CODEC,clear);
        check(apply(r,clear,40)==HIDDEN && !sender.consume(resumed.sequence(),28,null)
                && apply(r,resumed,41)==STALE,"same-tick close");
        var newer=new Sender(new Scope(new UUID(591,3),VIEWER,2,DIM,3));
        check(apply(r,newer.update(0,null,hint(60,true),null),50)==APPLIED && apply(r,clear,50)==STALE
                && r.hint()!=null,"replacement session");
        projection(a,b);
        for (int rtt:new int[]{0,80,150,250}) delivery(rtt);
        Myriad.LOGGER.info("[realmfall] play payload bytes sky+ferries={} clock+ferries={} hint={} hint clock={} rtt=0/80/150/250",
                full,delta,roundTrip(RealmFramePayload.CODEC,restored),roundTrip(RealmFramePayload.CODEC,clock));
    }

    private static void projection(RealmFramePayload a,RealmFramePayload b) {
        for (var access:SkyAccess.values()) for (boolean cherry:new boolean[]{true,false}) {
            if (!access.outer() && (access==SkyAccess.GARDENS)!=cherry) continue;
            var f=new SkyBattlePayload(SESSION,6200,SkyEncounter.Phase.SEALED,3,3,3,24,Action.NONE,
                    0,-1,-1,-1,0,12,cherry,0,0,false,false,false,false,0,-1,0,access,0,0,0,0,0);
            roundTrip(SkyBattlePayload.CODEC,f);
            var view=RealmProjection.of(f,null,access.outer()?a.transit():null);
            var center=SkyEncounter.layout(cherry).center();
            check(view.spans().stream().anyMatch(span->span.end().equals(center))==(access==SkyAccess.TEMPLE),
                    "temple appears only after commit "+access);
            check(view.spans().stream().anyMatch(RealmProjection.Span::ferry)==access.outer(),
                    "no premature ferry "+access);
            if (!cherry && !access.outer()) check(view.spans().size()==4 && view.spans().stream()
                    .allMatch(span->access.bank(span.end().z<0)), "both entrances only on first bank");
        }
        var visit=new SkyBattlePayload(SESSION,49000,SkyEncounter.Phase.SPENT,0,0,0,0,Action.EXIT,
                0,-1,-1,-1,0,0,true,0,15,true,true,false,false,0,-1,0,SkyAccess.TEMPLE,28000,7,49200,5,49100);
        roundTrip(SkyBattlePayload.CODEC,visit);
        check(visit.at(49004,0,-1,0).permits()==5 && visit.at(49004,0,-1,0).windUntil()==49100
                && visit.at(49004,0,-1,0).restoredAt()==28000 && visit.at(49004,0,-1,0).visitUntil()==49200,
                "clock updates cannot replay the wonder or extend a visit");
        // CF-1 contract corners centred exactly as in the actual minimap snapshot.
        var map=MinimapProjection.of(-139.5,-69.5,140.5,-69.5,140.5,54.5,-139.5,54.5);
        var before=RealmProjection.of(a.sky(),null,a.transit());
        var after=RealmProjection.of(a.sky(),null,b.transit());
        check(before.spans().size()==after.spans().size()+1,"lost ramp no longer drawn");
        var blocked=after.pins().stream().filter(pin->pin.mark()==Mark.BLOCKED).findFirst().orElseThrow();
        var uv=map.project(blocked.point().x,blocked.point().z);
        check(before.nearest(map,uv[0],uv[1],Floor.GROUND).mark()==Mark.ENTRY
                && after.nearest(map,uv[0],uv[1],Floor.GROUND).equals(blocked)
                && after.nearest(map,uv[0],uv[1],Floor.SKY)==null,"floor-specific revocation");
        check(after.resolve(blocked,Floor.GROUND)==null && after.resolve(
                before.nearest(map,uv[0],uv[1],Floor.GROUND),Floor.GROUND)==null,"closing ramp during press");
        for (var old:before.pins()) if (old.mark()==Mark.PLATFORM) {
            var moved=after.resolve(old,Floor.SKY);
            check(moved!=null && moved.point().z==old.point().z && !moved.equals(old)
                    && after.resolve(old,Floor.GROUND)==null,"moving release follows the same lane");
        }
        for (var pin:after.pins()) if (pin.mark()==Mark.PLATFORM) {
            uv=map.project(pin.point().x,pin.point().z);
            check(!before.pins().contains(pin) && after.nearest(map,uv[0],uv[1],Floor.GROUND)==null,"moved ferry");
            for (int width:new int[]{136,224,380,512}) {
                int height=(int)Math.round(width/map.aspect());
                double u=Math.round(uv[0]*(width-1))/(double)(width-1);
                double v=Math.round(uv[1]*(height-1))/(double)(height-1);
                check(pin.equals(after.nearest(map,u,v,Floor.SKY)),"scaled selection "+width);
                check(map.unproject(uv[0],uv[1],pin.point().y).distanceToSqr(pin.point())<1e-9,"inverse projection");
            }
        }
        var cherry=new SkyBattlePayload(SESSION,8,SkyEncounter.Phase.FORTRESS,0,0,0,0,
                Action.JAM,0,-1,-1,0,211,8,true,7,7,true,false,false,false,18,77);
        roundTrip(SkyBattlePayload.CODEC,cherry);
        check(cherry.carrierId()==77 && cherry.at(9,0,-1,210).carrierId()==77,"carrier id survives payload round-trip");
        int awakenPacked=1 | 2 | (com.myriad.game.realm.SkyAwakening.ShiftPhase.WARNING.ordinal()<<2) | (120<<4)
                | (com.myriad.game.realm.SkyAwakening.StatueState.JUDGEMENT_WARN.ordinal()<<12) | (45<<14)
                | (2<<21) | (1<<23);
        var awakened=new SkyBattlePayload(SESSION,12,SkyEncounter.Phase.WARDEN,0,0,0,8,
                Action.STATUE,0,-1,-1,-1,0,0,false,0,0,false,false,false,false,0,-1,awakenPacked,SkyAccess.TEMPLE,0,0,0,0,0);
        roundTrip(SkyBattlePayload.CODEC,awakened);
        check(awakened.awakening()==awakenPacked && awakened.at(13,0,-1,0).awakening()==awakenPacked
                && com.myriad.game.realm.SkyAwakening.unpackEnabled(awakenPacked)
                && com.myriad.game.realm.SkyAwakening.unpackNorth(awakenPacked)
                && com.myriad.game.realm.SkyAwakening.unpackShiftPhase(awakenPacked)==com.myriad.game.realm.SkyAwakening.ShiftPhase.WARNING
                && com.myriad.game.realm.SkyAwakening.unpackShiftCountdown(awakenPacked)==120
                && com.myriad.game.realm.SkyAwakening.unpackStatueState(awakenPacked)==com.myriad.game.realm.SkyAwakening.StatueState.JUDGEMENT_WARN
                && com.myriad.game.realm.SkyAwakening.unpackStatueTicks(awakenPacked)==45
                && com.myriad.game.realm.SkyAwakening.unpackStatuePattern(awakenPacked)==2
                && com.myriad.game.realm.SkyAwakening.unpackShuttleHeld(awakenPacked),
                "awakening state bit-packing and round-trip");
        int awakenDrifted=new com.myriad.game.realm.SkyAwakeningState(true,true,
                com.myriad.game.realm.SkyAwakening.ShiftPhase.WARNING,119,
                com.myriad.game.realm.SkyAwakening.StatueState.JUDGEMENT_WARN,44,2,true,false).pack();
        int awakenChanged=new com.myriad.game.realm.SkyAwakeningState(true,true,
                com.myriad.game.realm.SkyAwakening.ShiftPhase.EVACUATING,60,
                com.myriad.game.realm.SkyAwakening.StatueState.JUDGEMENT_WARN,44,2,true,false).pack();
        check(com.myriad.game.realm.SkyAwakeningState.sameDiscrete(awakenPacked,awakenDrifted)
                && !com.myriad.game.realm.SkyAwakeningState.sameDiscrete(awakenPacked,awakenChanged),
                "discrete awakening mask preserves 5Hz throttle across countdown ticks");
        check(!com.myriad.game.realm.SkyAwakening.preview(false,true).stops().isEmpty()
                && !com.myriad.game.realm.SkyAwakening.preview(true,false).stops().isEmpty(),
                "awakening formation preview publishes shuttle stop changes");
        var awakenedMap=RealmProjection.of(awakened,null,a.transit());
        check(awakenedMap.pins().stream().anyMatch(p->p.floor()==Floor.SKY && p.mark()==Mark.ENTRY)
                && awakenedMap.pins().stream().anyMatch(p->p.floor()==Floor.SKY && p.mark()==Mark.DANGER)
                && awakenedMap.spans().size()>before.spans().size(),
                "awakening shift preview and statue danger pins projected on tactical map");
        var cherryWithFerry=RealmProjection.of(cherry,null,new Transit(3,14.5f,0f,0,0));
        check(cherryWithFerry.pins().stream().anyMatch(p->p.floor()==Floor.SKY && p.mark()==Mark.PLATFORM
                && Math.abs(p.point().x-14.5)<1e-4 && Math.abs(p.point().z-34.5)<1e-4),
                "Cherry cross-span ferry projection");
        // Verify Q65 FALLING and CRASHED shuttle transit state projection on both floors.
        int falling=(com.myriad.game.realm.SkyShuttle.State.FALLING.ordinal())
                |(com.myriad.game.realm.SkyShuttle.Stop.MID.ordinal()<<2)|(0<<4)|(80<<6);
        int crashed=(com.myriad.game.realm.SkyShuttle.State.CRASHED.ordinal())
                |(com.myriad.game.realm.SkyShuttle.Stop.EAST.ordinal()<<2)|(0<<4)|(240<<6);
        check(com.myriad.game.realm.SkyShuttle.unpackState(falling)==com.myriad.game.realm.SkyShuttle.State.FALLING
                && com.myriad.game.realm.SkyShuttle.unpackNextStop(falling)==com.myriad.game.realm.SkyShuttle.Stop.MID
                && com.myriad.game.realm.SkyShuttle.unpackCountdown(falling)==80
                && com.myriad.game.realm.SkyShuttle.unpackState(crashed)==com.myriad.game.realm.SkyShuttle.State.CRASHED
                && com.myriad.game.realm.SkyShuttle.unpackCountdown(crashed)==240,"shuttle state bit-packing");
        var emergency=RealmProjection.of(a.sky(),null,new Transit(255,-10f,10f,falling,crashed));
        check(emergency.pins().stream().anyMatch(p->p.floor()==Floor.SKY && p.mark()==Mark.DANGER && p.point().z==-17.5)
                && emergency.pins().stream().anyMatch(p->p.floor()==Floor.GROUND && p.mark()==Mark.DANGER && p.point().z==-17.5)
                && emergency.pins().stream().noneMatch(p->p.floor()==Floor.SKY && p.point().z==18.5)
                && emergency.pins().stream().anyMatch(p->p.floor()==Floor.GROUND && p.mark()==Mark.DANGER && p.point().z==18.5),
                "shuttle falling/crashed floor markers");
        var garden=RealmProjection.of(cherry,null,null);
        var altar=SkyEncounter.layout(true);
        var site=altar.site(SkyEncounter.Site.SPRING);
        uv=map.project(site.x,site.z);
        check(garden.nearest(map,uv[0],uv[1],Floor.GROUND).point().equals(site)
                && garden.nearest(map,uv[0],uv[1],Floor.SKY).point().equals(altar.deck(SkyEncounter.Site.SPRING))
                && garden.nearest(map,Double.NaN,.5,Floor.SKY)==null,"garden ground/deck");
    }

    private record Delivery(int ms,RealmFramePayload frame) {}

    private static void delivery(int rtt) {
        var s=new Sender(SCOPE);
        var r=new RealmReceiver();
        var random=new Random(591);
        var deliveries=new ArrayList<Delivery>();
        for (int i=0;i<=120;i+=4) {
            var p=s.update(i,null,hint(160-i,true),null);
            // Miss one whole baseline interval, then a mid-interval delta. The latter must pause
            // interaction until the next full packet; losing only the final delta would not do so.
            if (i>=40 && i<60 || i==68) continue;
            int ms=i*50+rtt/2+random.nextInt(81);
            deliveries.add(new Delivery(ms,p));
            deliveries.add(new Delivery(ms+random.nextInt(401),p));
        }
        deliveries.sort(Comparator.comparingInt(Delivery::ms));
        long last=-1;
        int gaps=0;
        for (var d:deliveries) {
            var frame=d.frame;
            roundTrip(RealmFramePayload.CODEC,frame);
            var result=apply(r,frame,d.ms/50);
            if (result==NEED_FULL) {
                check(r.hint()==null,"held stale prompt after loss");
                gaps++;
            }
            if (result!=APPLIED) continue;
            check(frame.tick()>last && r.hint().equals(hint(160-(int)frame.tick(),true)),"late duplicate rtt="+rtt);
            last=frame.tick();
        }
        check(last==120 && gaps>0,"no recovery rtt="+rtt);
    }
}
