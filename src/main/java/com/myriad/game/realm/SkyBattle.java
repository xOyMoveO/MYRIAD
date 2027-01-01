package com.myriad.game.realm;

import com.myriad.combat.DamageCalc;
import com.myriad.combat.NpcCombat;
import com.myriad.game.GameManager;
import com.myriad.game.arena.CloudforgeEvents;
import com.myriad.network.Packets;
import com.myriad.network.payload.SkyBattlePayload;
import com.myriad.network.payload.SkyBattlePayload.Action;
import com.myriad.network.payload.SkyBattlePayload.SkyAction;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.SkyEncounter.*;

/** An accelerated, isolated battle. Only the server may attach it to a locked roster. */
public final class SkyBattle {
    private final UUID session=UUID.randomUUID();
    private final List<Seat> seats;
    private final SkyEncounter encounter;
    private final long start;
    private final Map<UUID,Long> ready=new HashMap<>();
    private final Map<UUID,SkyAction> pending=new HashMap<>();
    private final Map<UUID,SkyBattlePayload> frames=new HashMap<>();
    private final Map<UUID,Long> offeredSince=new HashMap<>();
    private final Set<UUID> claiming=new HashSet<>();
    private final Map<UUID,SkyWind> wind=new HashMap<>();
    private final Map<UUID,SkyPilot> pilots=new HashMap<>();
    private long tick=-1;

    public SkyBattle(List<Seat> roster,long start) {
        this.start=start;
        seats=List.copyOf(roster);
        encounter=new SkyEncounter(session,seats);
    }

    public Snapshot snapshot() { return encounter.snapshot(); }
    public SkyBattlePayload frame(UUID id) { return frames.get(id); }

    public static void request(ServerPlayer player,SkyAction req) {
        var battle=GameManager.skyBattle();
        if (battle==null || !battle.session.equals(req.session()) || !CloudforgeEvents.canAct(player)) return;
        var id=player.getUUID();
        var offered=battle.frames.get(id);
        if (offered==null || offered.action()!=req.action() || req.action()==Action.NONE
                || req.tick()<battle.offeredSince.getOrDefault(id,Long.MAX_VALUE)
                || req.tick()!=offered.tick() && req.tick()%4!=0 && req.tick()!=battle.offeredSince.get(id)
                || req.tick()>offered.tick() || req.tick()<battle.tick-12) return;
        battle.pending.putIfAbsent(id,req);
    }

    public boolean guide(com.myriad.game.ai.AiHeroPlayer player,long now) {
        if (GameManager.skyBattle()!=this || !CloudforgeEvents.canAct(player)) return false;
        var id=player.getUUID();
        var frame=frames.get(id);
        return frame!=null && pilots.computeIfAbsent(id,key->new SkyPilot()).tick(player,frame,now);
    }

    public void interrupt(ServerPlayer player) {
        var id=player.getUUID();
        claiming.remove(id);
        pending.remove(id);
        frames.remove(id);
        offeredSince.remove(id);
        var flight=wind.get(id);
        if (flight!=null) flight.stop();
    }

    private static boolean near(Vec3 feet,Vec3 center) {
        return feet.distanceToSqr(center)<=9;
    }

    private Action option(Snapshot state,UUID id,Actor actor,ServerPlayer player) {
        if (!actor.available() || ready.getOrDefault(id,0L)>tick) return Action.NONE;
        var flight=wind.get(id);
        if (flight!=null && !actor.interrupted()) {
            if (flight.active(tick)) return Action.FOLD;
            if (flight.charged() && !player.onGround()) return Action.GLIDE;
            if (flight.ready(player,tick)) return Action.RISE;
        }
        var feet=actor.feet();
        switch (state.phase()) {
            case RINGS -> {
                for (int i=0;i<3;i++) if (state.rings().get(i)>0 && near(feet,ANCHORS.get(i)))
                    return Action.values()[Action.WEST.ordinal()+i];
            }
            case WARDEN -> { if (near(feet,CENTER)) return Action.WARDEN; }
            case CORE -> {
                if (near(feet,CENTER) && !actor.interrupted()) return claiming.contains(id) ? Action.CANCEL : Action.CLAIM;
            }
            case HELD -> {
                if (id.equals(state.owner())) for (var site:Site.values()) if (near(feet,site.center))
                    return Action.values()[Action.SPRING.ordinal()+site.ordinal()];
            }
            case FORTRESS -> {
                if (GameManager.get().queueFaction(id)!=state.team() && near(feet,state.site().center)) return Action.COUNTER;
            }
            default -> {}
        }
        return Action.NONE;
    }

    public void tick(ServerLevel level,long elapsed) {
        long now=AWAKEN+elapsed-start;
        if (GameManager.skyBattle()!=this || now<=tick || elapsed<start) return;
        if (now!=tick+1) {
            pending.clear();
            claiming.clear();
            wind.clear();
        }
        tick=now;
        var gm=GameManager.get();
        var actors=new HashMap<UUID,Actor>();
        var players=new HashMap<UUID,ServerPlayer>();
        var before=snapshot();
        for (var seat:seats) {
            var id=seat.id();
            var p=gm.participantPlayer(id);
            if (!CloudforgeEvents.live(p) || p.level()!=level) {
                claiming.remove(id);
                frames.remove(id);
                wind.remove(id);
                pilots.remove(id);
                continue;
            }
            players.put(id,p);
            var sample=new Actor(p.position(),CloudforgeEvents.canAct(p),p.hurtTime>0,false);
            if (!sample.available() || sample.interrupted() || !near(sample.feet(),CENTER)
                    || before.phase()!=Phase.CORE) claiming.remove(id);
            var flight=wind.computeIfAbsent(id,key->new SkyWind(level,key,SkyWind.STATIONS));
            var request=pending.get(id);
            if (request!=null && request.action()==option(before,id,sample,p)) {
                if (request.action()==Action.CLAIM) claiming.add(id);
                if (request.action()==Action.CANCEL) claiming.remove(id);
            } else pending.remove(id);
            if (!sample.available() || sample.interrupted()) flight.stop();
            else {
                var input=pending.get(id);
                var action=input==null ? Action.NONE : input.action();
                var movement=switch(action) {
                    case GLIDE -> SkyWind.Action.DEPLOY;
                    case FOLD -> SkyWind.Action.CANCEL;
                    default -> SkyWind.Action.NONE;
                };
                if (flight.advance(p,tick,movement,false,action==Action.RISE)
                        && !(p instanceof com.myriad.game.ai.AiHeroPlayer)) {
                    // Settled after the tracker pass. Snapshot the impulse now, before the next player
                    // packet can replace it. Other observers track the actor's ordinary movement.
                    p.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(p));
                    p.syncVelocity=false;
                }
            }
            // A live carrier retains the core through stuns and ability channels, but cannot deploy.
            actors.put(id,new Actor(sample.feet(),sample.available(),sample.interrupted(),claiming.contains(id),true));
        }
        encounter.step(tick,actors);
        // Resolve the telegraphed impact once, before accepting a hit on its final tick.
        var strike=encounter.strike();
        boolean beam=encounter.beam()!=0;
        for (var seat:seats) {
            var id=seat.id();
            var p=players.get(id);
            if (p==null) continue;
            Vec3 feet=p.position();
            if (strike!=null && strike.active() && strike.covers(feet))
                NpcCombat.environmentHit(p,p.getMaxHealth()*.12f,DamageCalc.Kind.MAGIC);
            if (beam && seat.team()!=before.team() && feet.distanceToSqr(before.site().center)<=36)
                NpcCombat.environmentHit(p,p.getMaxHealth()*.15f,DamageCalc.Kind.MAGIC);
            if (GameManager.skyBattle()!=this) return;
            var r=pending.get(id);
            if (r==null || !CloudforgeEvents.canAct(p)) continue;
            var action=r.action();
            boolean accepted=switch (action) {
                case WEST,EAST,NORTH,WARDEN -> encounter.hit(id,tick,action.ordinal()-Action.WEST.ordinal());
                case SPRING,FORGE,MID -> encounter.deploy(id,tick,Site.values()[action.ordinal()-Action.SPRING.ordinal()]);
                case COUNTER -> encounter.counter(id,tick);
                default -> false;
            };
            if (accepted) ready.put(id,tick+16);
        }
        pending.clear();
        var state=snapshot();
        strike=encounter.strike();
        for (var seat:seats) {
            var id=seat.id();
            var player=players.get(id);
            if (player==null) continue;
            var action=option(state,id,actors.get(id),player);
            var last=frames.get(id);
            if (tick%4!=0 && last!=null && last.action()==action && last.phase()==state.phase()
                    && last.health()==state.health() && state.rings().equals(before.rings())
                    && last.power()==state.power() && !beam && (strike==null || !strike.active())) continue;
            var frame=new SkyBattlePayload(session,tick,state.phase(),state.rings().get(0),state.rings().get(1),
                    state.rings().get(2),state.health(),action,id.equals(state.channel())?state.progress():0,
                    strike==null?-1:strike.attack().ordinal(),strike==null?-1:(int)(strike.impact()-tick),
                    state.site()==null?-1:state.site().ordinal(),(int)Math.max(0,state.until()-tick),state.power());
            if (last==null || action!=last.action()) offeredSince.put(id,tick);
            frames.put(id,frame);
            var participant=gm.seat(id);
            if (participant==null || participant.isHuman()) Packets.sendToPlayer(player,frame);
        }
    }

    public void close() {
        encounter.freeze();
        pilots.clear();
        wind.values().forEach(SkyWind::close);
        wind.clear();
        frames.clear();
        offeredSince.clear();
        pending.clear();
        claiming.clear();
    }
}
