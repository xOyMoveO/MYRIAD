package com.myriad.network;

import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.realm.SkyApproach;
import com.myriad.game.realm.SkyBattle;
import com.myriad.game.realm.SkyCity;
import com.myriad.game.realm.RealmGate;
import com.myriad.game.realm.worlds.RealmScene.Hint;
import com.myriad.game.realm.worlds.RealmTrial;
import com.myriad.game.signal.TacticalMap;
import com.myriad.network.payload.RealmFramePayload;
import com.myriad.network.payload.RealmFramePayload.*;
import com.myriad.network.payload.SkyBattlePayload;
import com.myriad.network.payload.SkyBattlePayload.Action;
import com.myriad.network.payload.SkyBattlePayload.SkyAction;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Server-thread publishers. One stream per connection and authorized seat, never selected by a request. */
public final class RealmWire {
    private RealmWire() {}
    private static final Map<ServerPlayer,Sender> STREAMS=new WeakHashMap<>();
    private static final AtomicLong VIEWS=new AtomicLong();
    private static final int MAX_AGE=12;

    private static Sender stream(ServerPlayer p,UUID session) {
        var previous=STREAMS.get(p);
        var dimension=p.level().dimension().identifier().toString();
        long version=TacticalMap.versionFor(p);
        if (previous!=null && previous.scope.session().equals(session) && previous.scope.dimension().equals(dimension)
                && previous.scope.version()==version) return previous;
        var next=new Sender(new Scope(session,p.getUUID(),VIEWS.incrementAndGet(),dimension,version));
        STREAMS.put(p,next);
        return next;
    }

    public static void disconnect(ServerPlayer p) { STREAMS.remove(p); }

    public static void publish(ServerPlayer player,UUID session,long tick,Hint hint,
                               com.myriad.game.realm.TideBasin.View water,RealmGate.Window window,
                               net.minecraft.core.Direction up,com.myriad.game.realm.Worldbearer.Pose beast) {
        if (player instanceof AiHeroPlayer) return;
        if (hint==null) { hide(player,session,tick); return; }
        send(player,stream(player,session).update(tick,null,hint,null,water,window,up,beast));
    }

    public static void publish(ServerPlayer player,SkyBattlePayload frame,SkyCity city) {
        publish(player,frame,city,null);
    }

    public static void publish(ServerPlayer player,SkyBattlePayload frame,SkyCity city,
                               com.myriad.game.realm.SkyGarden.FerryHost gardenFerry) {
        if (player instanceof AiHeroPlayer) return;
        Transit transit=null;
        if (!frame.cherry() && city!=null) {
            int mask=0,bit=1;
            for (var ramp:city.islands()) for (var entry:SkyApproach.Entry.values()) {
                if (ramp.plan(entry,false)!=null) mask|=bit;
                bit<<=1;
            }
            var boats=city.ferries();
            transit=new Transit(mask,(float)boats.getFirst().world(Vec3.ZERO).x,
                    (float)boats.getLast().world(Vec3.ZERO).x,
                    boats.getFirst().packState(),boats.getLast().packState());
        } else if (frame.cherry() && gardenFerry!=null) {
            var boat=gardenFerry.ferry();
            transit=new Transit(3,(float)boat.world(Vec3.ZERO).x,0f,boat.packState(),0);
        }
        send(player,stream(player,frame.session()).update(frame.tick(),frame,null,transit));
    }

    public static void hide(ServerPlayer player,UUID session,long tick) {
        var sender=STREAMS.get(player);
        if (sender!=null && sender.scope.session().equals(session)) send(player,sender.stop(tick,false));
    }

    public static void clear(ServerPlayer player,UUID session,long tick) {
        var sender=STREAMS.get(player);
        if (sender!=null && sender.scope.session().equals(session)) {
            STREAMS.remove(player);
            send(player,sender.stop(tick,true));
        }
    }

    private static void send(ServerPlayer player,RealmFramePayload payload) {
        if (payload!=null) Packets.sendToPlayer(player,payload);
    }

    private static Sender active(ServerPlayer player,UUID session,long view) {
        var s=STREAMS.get(player);
        if (s==null || s.scope.view()!=view || !s.scope.session().equals(session)
                || !s.scope.viewer().equals(player.getUUID()) || player.isSpectator() || !player.isAlive()
                || player.getCamera()!=player || !s.scope.dimension().equals(player.level().dimension().identifier().toString())
                || s.scope.version()!=TacticalMap.versionFor(player)) return null;
        return s;
    }

    static void request(ServerPlayer player,SkyAction request) {
        var s=active(player,request.session(),request.view());
        if (s!=null && request.action()!=Action.NONE && s.consume(request.sequence(),request.tick(),request.action()))
            SkyBattle.request(player,request);
    }

    static void request(ServerPlayer player,Press request) {
        var s=active(player,request.session(),request.view());
        if (s!=null && s.consume(request.sequence(),request.tick(),null))
            RealmTrial.request(player,request.session(),request.tick());
    }

    static void resync(ServerPlayer player,Sync request) {
        var s=active(player,request.session(),request.view());
        if (s!=null) s.requestFull();
    }

    public static final class Sender {
        private final Scope scope;
        private final ArrayDeque<Offer> offers=new ArrayDeque<>();
        private long sequence, lastTick=-1, fullAt=-20, syncAt=-4;
        private boolean force;
        private SkyBattlePayload sky;
        private Hint hint;
        private record Offer(long sequence,long tick,Action action) {}

        public Sender(Scope scope) { this.scope=scope; }

        /** Never replay a cached objective in response to a request. Recheck the seat at the next publish. */
        public void requestFull() {
            if (lastTick-syncAt<4) return;
            force=true;
            syncAt=lastTick;
        }

        public RealmFramePayload update(long tick,SkyBattlePayload next,Hint prompt,Transit transit) {
            return update(tick,next,prompt,transit,null,null);
        }

        public RealmFramePayload update(long tick,SkyBattlePayload next,Hint prompt,Transit transit,
                                        com.myriad.game.realm.TideBasin.View water,RealmGate.Window window) {
            return update(tick,next,prompt,transit,water,window,null,null);
        }

        public RealmFramePayload update(long tick,SkyBattlePayload next,Hint prompt,Transit transit,
                                        com.myriad.game.realm.TideBasin.View water,RealmGate.Window window,
                                        net.minecraft.core.Direction up,com.myriad.game.realm.Worldbearer.Pose beast) {
            if (tick<lastTick || tick==lastTick && (sky!=null || hint!=null)) return null;
            boolean full=force || tick-fullAt>=20 || tick-lastTick>MAX_AGE;
            force=false;
            var kind=next!=null ? Kind.SKY : Kind.HINT;
            int progress=0,impact=-1,remaining=0;
            if (next!=null) {
                if (sky==null || sky.action()!=next.action() || sky.phase()!=next.phase()
                        || sky.site()!=next.site() || sky.cherry()!=next.cherry()) offers.clear();
                if (!full && sky!=null && sky.at(tick,next.progress(),next.impact(),next.remaining()).equals(next)) {
                    kind=Kind.CLOCK;
                    progress=next.progress();
                    impact=next.impact();
                    remaining=next.remaining();
                }
            } else {
                if (hint==null || hint.actionable()!=prompt.actionable() || !hint.key().equals(prompt.key())) offers.clear();
                if (!full && hint!=null && hint.key().equals(prompt.key()) && hint.point().equals(prompt.point())
                        && hint.actionable()==prompt.actionable()) {
                    kind=Kind.CLOCK;
                    remaining=prompt.remaining();
                }
            }
            lastTick=tick;
            sky=next;
            hint=prompt;
            if (kind!=Kind.CLOCK) fullAt=tick;
            var frame=new RealmFramePayload(scope,++sequence,tick,kind,kind==Kind.SKY ? sky : null,
                    kind==Kind.HINT ? hint : null,transit,progress,impact,remaining,water,window,up,beast);
            while (!offers.isEmpty() && tick-offers.getFirst().tick>MAX_AGE) offers.removeFirst();
            if (sky!=null ? sky.action()!=Action.NONE : hint.actionable())
                offers.add(new Offer(sequence,tick,sky==null ? null : sky.action()));
            return frame;
        }

        public RealmFramePayload stop(long tick,boolean terminal) {
            if (!terminal && (tick<lastTick || sky==null && hint==null)) return null;
            lastTick=Math.max(lastTick,tick);
            sky=null;
            hint=null;
            offers.clear();
            return new RealmFramePayload(scope,++sequence,lastTick,terminal ? Kind.CLEAR : Kind.HIDE,
                    null,null,null,0,-1,0);
        }

        /** Reject delayed clicks from earlier prompts, duplicate clicks and guessed but unsent ticks. */
        public boolean consume(long serial,long tick,Action action) {
            for (var offer:offers) {
                if (offer.sequence!=serial || offer.tick!=tick || offer.action!=action) continue;
                offers.clear();
                return true;
            }
            return false;
        }
    }
}
