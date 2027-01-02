package com.myriad.game.realm;

import com.myriad.combat.DamageCalc;
import com.myriad.game.lane.VisionSystem;
import com.myriad.combat.NpcCombat;
import com.myriad.game.GameManager;
import com.myriad.game.arena.CloudforgeEvents;
import com.myriad.network.RealmWire;
import com.myriad.network.payload.SkyBattlePayload;
import com.myriad.network.payload.SkyBattlePayload.Action;
import com.myriad.network.payload.SkyBattlePayload.SkyAction;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.SkyEncounter.*;

/** An accelerated, isolated battle. Only the server may attach it to a locked roster. */
public final class SkyBattle {
    private final UUID session=UUID.randomUUID();
    private final List<Seat> seats;
    private final SkyEncounter encounter;
    private final Layout map;
    private final long start;
    private final boolean accelerated;
    private SkyAwakening awakening;
    private List<Vec3> stations;
    private boolean guideEnabled=true;
    private final Map<UUID,SkyCombat> impacts=new HashMap<>();
    private final Map<Integer,SkyCombat> bodies=new HashMap<>();
    private final Map<UUID,SkyCourt> visits=new HashMap<>();
    private final SkyCourt.Permissions permissions=new SkyCourt.Permissions();
    private final SkyStory story=new SkyStory();
    private long windUntil;
    private SkyAccess access = SkyAccess.TEMPLE;
    private long restoredAt;
    private SkyFortress fortress;
    private ServerLevel arena;
    private final Map<UUID,Long> ready=new HashMap<>();
    private final Map<UUID,SkyAction> pending=new HashMap<>();
    private final Map<UUID,SkyBattlePayload> frames=new HashMap<>();
    private final Map<UUID,Long> offeredSince=new HashMap<>();
    private final Set<UUID> claiming=new HashSet<>();
    private final SkyDescent descent=new SkyDescent();
    private final SkyGravity gravity=new SkyGravity();
    private final SkyTowerDefense towerDefense=new SkyTowerDefense();
    private final Map<UUID,SkyWind> wind=new HashMap<>();
    private final Map<UUID,SkyPilot> pilots=new HashMap<>();
    private com.myriad.game.Faction crabHandoffFaction;
    private long tick=-1;

    public SkyBattle(List<Seat> roster,long start) { this(roster,start,false); }

    public SkyBattle(List<Seat> roster,long start,boolean cherry) { this(roster,start,cherry,true); }

    public SkyBattle(List<Seat> roster,long start,boolean cherry,boolean accelerated) {
        this.accelerated=accelerated;
        map=layout(cherry);
        this.start=start;
        stations=map.stations();
        seats=List.copyOf(roster);
        encounter=new SkyEncounter(session,seats,cherry);
    }

    public void awaken(SkyAwakening extra) {
        if (awakening!=null) throw new IllegalStateException("Battle already active");
        awakening=extra;
        var joined=new java.util.ArrayList<>(map.stations());
        joined.addAll(extra.pads());
        stations=List.copyOf(joined);
        wind.values().forEach(flight -> flight.stations(stations));
    }

    void access(SkyAccess next) {
        access=next;
        if (awakening!=null) return;
        stations=map.stations().stream().filter(p -> next==SkyAccess.GARDENS || next.bank(p.z<0)).toList();
        wind.values().forEach(flight -> flight.stations(stations));
    }

    public void guideEnabled(boolean enabled) {
        guideEnabled=enabled;
        if (!enabled) pilots.clear();
    }

    void struck(ServerPlayer player,SkyCombat target) {
        if (tick>=0 && bodies.get(target.node())==target && ready.getOrDefault(player.getUUID(),0L)<=tick+1)
            impacts.putIfAbsent(player.getUUID(),target);
    }

    public Snapshot snapshot() { return encounter.snapshot(); }
    boolean activeIn(ServerLevel level) { return level==arena && tick>=0; }
    void trackBallistic(ServerPlayer player,net.minecraft.world.entity.projectile.Projectile shot) {
        gravity.track(player,shot,tick);
    }
    public long clockTick() { return tick; }
    public boolean isArrivalStage() { return tick >= SkyAccess.FIRST_TICK; }
    public boolean isDeepStage() { return access==SkyAccess.TEMPLE && tick >= SkyAccess.TEMPLE_TICK; }
    public boolean coreClaimed() {
        var p = snapshot().phase();
        return p == Phase.HELD || p == Phase.WARNING || p == Phase.FORTRESS || p == Phase.SPENT;
    }
    public boolean coreClaimedBy(com.myriad.game.Faction faction) {
        return faction != null && coreClaimed() && snapshot().team() == faction;
    }
    /** Q84: Track a team that finished an in-progress Rift Crab after Warden awakening so it cannot stack dual major boss rewards. */
    public void recordCrabHandoff(com.myriad.game.Faction faction) {
        if (crabHandoffFaction == null && faction != null) crabHandoffFaction = faction;
    }
    public boolean crabHandoffClaimedBy(com.myriad.game.Faction faction) {
        return faction != null && crabHandoffFaction == faction;
    }
    public SkyBattlePayload frame(UUID id) { return frames.get(id); }

    public static void request(ServerPlayer player,SkyAction req) {
        var battle=GameManager.skyBattle();
        if (battle==null || !battle.session.equals(req.session()) || !CloudforgeEvents.canAct(player)) return;
        var id=player.getUUID();
        // RealmWire authenticates the exact connection, sequence and offer. A valid
        // state change or passenger frame can arrive between four-tick snapshots.
        var offered=battle.frames.get(id);
        if (offered==null || offered.action()!=req.action() || req.action()==Action.NONE
                || req.tick()<battle.offeredSince.getOrDefault(id,Long.MAX_VALUE)
                || req.tick()>offered.tick() || req.tick()<battle.tick-12) return;
        battle.pending.putIfAbsent(id,req);
    }

    public boolean guide(ServerPlayer player,long now) {
        if (!guideEnabled || GameManager.skyBattle()!=this || !CloudforgeEvents.canAct(player)) return false;
        var id=player.getUUID();
        var frame=frames.get(id);
        return frame!=null && pilots.computeIfAbsent(id,key->new SkyPilot()).tick(player,frame,now);
    }

    void displaced(ServerPlayer source,ServerPlayer victim) {
        if (victim.level()==arena && descent.force(source,victim,tick)) interrupt(victim);
    }

    void landed(ServerPlayer player) {
        descent.forget(player.getUUID());
        var flight=wind.get(player.getUUID());
        if (flight!=null) flight.stop();
    }

    public ServerPlayer fallSource(ServerPlayer victim) {
        return victim.level()==arena ? descent.source(victim,tick) : null;
    }

    public float fallDamage(ServerPlayer victim,float incoming) {
        return victim.level()==arena ? descent.amount(victim,tick,incoming,SkyGravity.fallProtected(tick)) : incoming;
    }

    public SkyGravity.Tier gravityTier(ServerPlayer player) { return gravity.tier(player); }
    public SkyGravity.Tide gravityTide() { return SkyGravity.tide(tick); }
    public SkyTowerDefense towerDefense() { return towerDefense; }

    public void handoff(ServerPlayer player) {
        if (GameManager.skyBattle()!=this) return;
        gravity.clear(player);
        towerDefense.clearPlayer(player.getUUID());
        story.leave(player.getUUID());
        interrupt(player);
        pilots.remove(player.getUUID());
        RealmWire.clear(player,session,Math.max(0,tick));
    }

    public void disconnect(ServerPlayer player) {
        var city=SkyCity.active(player.level());
        if (city!=null && player.level()==arena) city.disconnect(player);
        var gardenFerry=SkyGarden.activeFerry(player.level());
        if (gardenFerry!=null && player.level()==arena) gardenFerry.disconnect(player);
        gravity.clear(player);
        towerDefense.clearPlayer(player.getUUID());
        descent.forget(player.getUUID());
        story.leave(player.getUUID());
        interrupt(player);
        impacts.remove(player.getUUID());
        pilots.remove(player.getUUID());
    }

    public void interrupt(ServerPlayer player) {
        var id=player.getUUID();
        claiming.remove(id);
        pending.remove(id);
        if (frames.remove(id)!=null) RealmWire.hide(player,session,tick);
        offeredSince.remove(id);
        var flight=wind.get(id);
        if (flight!=null) flight.stop();
    }

    private static boolean near(Vec3 feet,Vec3 center) {
        return feet.distanceToSqr(center)<=9;
    }

    private int stone(Snapshot s,Vec3 feet) {
        if (tick<AWAKEN || (tick-AWAKEN)%1800>=340) return -1;
        for (int i=0;i<map.stones().size();i++)
            if ((s.stones() & 1<<i)==0 && feet.distanceToSqr(map.stones().get(i))<=1.44) return i;
        return -1;
    }

    private UUID recipient(Snapshot state,ServerPlayer source) {
        UUID best=null;
        double distance=9;
        for (var seat:seats) {
            if (seat.team()!=state.team() || seat.id().equals(source.getUUID())) continue;
            var p=GameManager.get().participantPlayer(seat.id());
            if (!CloudforgeEvents.canAct(p) || p.level()!=source.level() || !source.hasLineOfSight(p)) continue;
            double next=p.distanceToSqr(source);
            if (next<distance || next==distance && best==null) {
                best=seat.id();
                distance=next;
            }
        }
        return best;
    }

    private boolean insideCourt(Vec3 feet) {
        var d=feet.subtract(map.court());
        return Math.abs(d.x)<5 && Math.abs(d.z)<5 && d.y>=-.5 && d.y<6;
    }

    private boolean passage(UUID id,ServerPlayer p,boolean entering) {
        if (!SkyFortress.land(p,entering ? map.court() : map.gate())) return false;
        if (entering) {
            visits.put(id,new SkyCourt(tick));
            story.enter(p,tick);
        }
        else visits.remove(id);
        return true;
    }

    private SkyShuttle chartShip(boolean cherry) {
        if (cherry) {
            var host=SkyGarden.activeFerry(arena);
            return host==null ? null : host.ferry();
        }
        var city=SkyCity.active(arena);
        return city==null ? null : city.ferries().getFirst();
    }

    private Vec3 wellDestination(boolean cherry,ServerPlayer player) {
        if (!player.onGround()) return null;
        var events=GameManager.cloudforgeEvents();
        if (!cherry && events!=null) for (int i=0;i<4;i++) {
            var pass=access.gateWell(i,events.openGates());
            if (pass!=null && player.position().distanceToSqr(pass.foot())<=1.44) return pass.landing();
        }
        for (var well:access.wells(cherry))
            if (player.position().distanceToSqr(well.foot())<=1.44) return well.landing();
        return null;
    }

    private void refreshWind() {
        var pads=new java.util.ArrayList<>(map.stations());
        if (awakening!=null) pads.addAll(awakening.pads());
        if (windUntil>tick) pads.add(SkyCourt.Lever.WIND.at(map));
        stations=List.copyOf(pads);
        wind.values().forEach(flight->flight.stations(stations));
    }

    private boolean operate(ServerPlayer player,Action action,boolean cherry) {
        var id=player.getUUID();
        var lever=permissions.near(id,map,player.position());
        if (lever==null || action!=lever.action || player.hurtTime>0 || !player.onGround()) return false;
        switch (lever) {
            case ROUTE -> {
                var ship=chartShip(cherry);
                if (ship==null || ship.shiftHeld() || !ship.reroute()) return false;
            }
            case WIND -> {
                if (windUntil>tick) return false;
                windUntil=tick+240;
                refreshWind();
            }
            case RELIC -> {
                var side=GameManager.get().queueFaction(id);
                if (side==null || !SkyFortress.land(player,map.stations().get(
                        side==com.myriad.game.Faction.GUARDIAN?0:1))) return false;
            }
        }
        permissions.consume(id,lever);
        return true;
    }

    private Action option(Snapshot state,UUID id,Actor actor,ServerPlayer player,long elapsed) {
        if (!actor.available()) return Action.NONE;
        if (insideCourt(actor.feet())) return Action.EXIT;
        if (ready.getOrDefault(id,0L)>tick) return Action.NONE;
        var flight=wind.get(id);
        if (flight!=null && !actor.interrupted()) {
            if (flight.active(tick)) return Action.FOLD;
            if (flight.canDeploy(player) && !player.onGround()) return Action.GLIDE;
            if (flight.ready(player,tick)) return Action.RISE;
        }
        var feet=actor.feet();
        if (!actor.interrupted()) {
            var ferry=activeFerryAt(state.cherry(),feet);
            if (ferry!=null && access==SkyAccess.TEMPLE && ferry.state()==SkyShuttle.State.DOCKED
                    && ferry.currentStop()==SkyShuttle.Stop.MID && !ferry.shiftHeld()
                    && feet.distanceToSqr(ferry.world(Vec3.ZERO))<=.36) return Action.DOCK_LIFT;
            if (ferry!=null && (ferry.state()==SkyShuttle.State.DOCKED || ferry.state()==SkyShuttle.State.SAILING))
                return Action.REROUTE;
            if (awakening!=null && awakening.canAttune(player,elapsed)) return Action.STATUE;
            if (arena!=null && towerDefense.canJam(arena,player,GameManager.get().queueFaction(id),tick))
                return Action.JAM;
            if (stone(state,feet)>=0) return Action.STONE;
            if (state.opened() && feet.distanceToSqr(map.gate())<=1) return Action.ENTER;
            if (state.opened() && state.lit()==15 && state.health()==0 && !state.restored()
                    && state.phase()!=Phase.CORE && near(feet,map.center())) return Action.RESTART;
        }
        switch (state.phase()) {
            case RINGS -> {
                for (int i=0;i<3;i++) if (state.rings().get(i)>0 && near(feet,map.anchors().get(i)))
                    return Action.values()[Action.WEST.ordinal()+i];
            }
            case WARDEN -> { if (near(feet,map.center())) return Action.WARDEN; }
            case CORE -> {
                if (near(feet,map.center()) && !actor.interrupted()) return claiming.contains(id) ? Action.CANCEL : Action.CLAIM;
            }
            case HELD -> {
                if (id.equals(state.owner())) {
                    for (var site:Site.values()) if (near(feet,map.site(site)))
                        return Action.values()[Action.SPRING.ordinal()+site.ordinal()];
                    if (recipient(state,player)!=null) return Action.TRANSFER;
                }
            }
            case FORTRESS -> {
                if (fortress==null) return Action.NONE;
                boolean deck=fortress.onDeck(player);
                double distance=feet.distanceToSqr(deck ? map.deck(state.site()) : map.site(state.site()));
                if (deck && distance>=4) return Action.DESCEND;
                if (!deck && state.until()-tick<=300 && distance>=4 && distance<=12.25) return Action.ASCEND;
                if (GameManager.get().queueFaction(id)!=state.team() && distance<=9) return Action.COUNTER;
            }
            default -> {}
        }
        if (player.onGround() && !actor.interrupted()) {
            // Check ascent wells after objective deployment/counterplay so fortress interactions stay unobstructed.
            if (wellDestination(state.cherry(),player)!=null) return Action.WELL;
            var lever=permissions.near(id,map,feet);
            if (lever!=null && (lever!=SkyCourt.Lever.WIND || windUntil<=tick)
                    && (lever!=SkyCourt.Lever.ROUTE || chartShip(state.cherry())!=null)) return lever.action;
        }
        return flight!=null && !actor.interrupted() && flight.canSummon(player,tick) ? Action.RISE : Action.NONE;
    }

    public void tick(ServerLevel level,long elapsed) {
        long now=accelerated ? AWAKEN+elapsed-start : elapsed;
        if (GameManager.skyBattle()!=this || now<=tick || elapsed<start || arena!=null && arena!=level) return;
        arena=level;
        if (now!=tick+1) {
            pending.clear();
            impacts.clear();
            claiming.clear();
            wind.clear();
            descent.clear();
        }
        tick=now;
        gravity.updateShots(tick,level);
        if (windUntil>0 && tick>=windUntil) {
            windUntil=0;
            refreshWind();
        }
        var city=SkyCity.active(level);
        var gardenFerry=SkyGarden.activeFerry(level);
        var gm=GameManager.get();
        var livePlayers=seats.stream().map(s->gm.participantPlayer(s.id()))
                .filter(p->CloudforgeEvents.live(p) && p.level()==level).toList();
        if (city!=null && !snapshot().cherry()) {
            if (tick%20==0) city.refresh();
            city.sail(livePlayers);
        } else if (gardenFerry!=null && snapshot().cherry()) {
            gardenFerry.sail(livePlayers);
        }
        var actors=new HashMap<UUID,Actor>();
        var players=new HashMap<UUID,ServerPlayer>();
        var before=snapshot();
        if (awakening!=null) {
            awakening.tick(elapsed,seats.stream().map(seat->gm.participantPlayer(seat.id()))
                    .filter(CloudforgeEvents::live).toList());
            if (GameManager.skyBattle()!=this) return;
        }
        for (var seat:seats) {
            var id=seat.id();
            var p=gm.participantPlayer(id);
            if (!CloudforgeEvents.live(p) || p.level()!=level) {
                claiming.remove(id);
                if (frames.remove(id)!=null && p!=null) RealmWire.hide(p,session,tick);
                offeredSince.remove(id);
                wind.remove(id);
                descent.forget(id);
                story.leave(id);
                gravity.clear(p);
                towerDefense.clearPlayer(id);
                pilots.remove(id);
                continue;
            }
            players.put(id,p);
            if (insideCourt(p.position())) {
                var visit=visits.get(id);
                if (!before.opened() || visit==null || tick>=visit.until()) passage(id,p,false);
                else if (CloudforgeEvents.canAct(p) && p.hurtTime==0) {
                    var seal=visit.visit(p.position().subtract(map.court()));
                    if (seal!=null) {
                        if (seal==SkyCourt.Seal.SENTINEL && permissions.grant(id)) {
                            story.inspect(p,tick);
                            p.sendSystemMessage(Component.translatable("realmfall.sky.granted"));
                        }
                        var key=seal.name().toLowerCase(java.util.Locale.ROOT);
                        p.sendSystemMessage(Component.translatable("realmfall.sky.archive_"+key));
                        level.playSound(null,p.blockPosition(),SoundEvents.AMETHYST_BLOCK_CHIME,SoundSource.PLAYERS,
                                .65f,.8f+Integer.bitCount(visit.seen())*.15f);
                    }
                }
            } else visits.remove(id);
            var sample=new Actor(p.position(),CloudforgeEvents.canAct(p),p.hurtTime>0,false);
            if (!sample.available() || sample.interrupted() || !near(sample.feet(),map.center())
                    || before.phase()!=Phase.CORE) claiming.remove(id);
            var flight=wind.computeIfAbsent(id,key->new SkyWind(level,key,stations));
            var request=pending.get(id);
            if (request!=null && request.action()==option(before,id,sample,p,elapsed)) {
                if (request.action()==Action.CLAIM) claiming.add(id);
                if (request.action()==Action.CANCEL) claiming.remove(id);
            } else pending.remove(id);
            boolean launched=false;
            if (!sample.available() || sample.interrupted()) flight.stop();
            else {
                var input=pending.get(id);
                var action=input==null ? Action.NONE : input.action();
                var movement=switch(action) {
                    case GLIDE -> SkyWind.Action.DEPLOY;
                    case FOLD -> SkyWind.Action.CANCEL;
                    default -> SkyWind.Action.NONE;
                };
                boolean moved=flight.advance(p,tick,movement,false,action==Action.RISE);
                launched=moved && action==Action.RISE;
                if (moved && !(p instanceof com.myriad.game.ai.AiHeroPlayer)) {
                    // Settled after the tracker pass. Snapshot the impulse now, before the next player
                    // packet can replace it. Other observers track the actor's ordinary movement.
                    p.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(p));
                    p.syncVelocity=false;
                }
            }
            descent.observe(p,tick,launched);
            gravity.observe(level,p,tick,launched,flight.active(tick),descent.source(p,tick)!=null);
            if (towerDefense.tickPlayer(level,p,seat.team(),tick,flight.active(tick))) {
                if (GameManager.skyBattle()!=this) return;
                flight.stop();
            }
            // A live carrier retains the core through stuns and ability channels, but cannot deploy.
            var input=pending.get(id);
            boolean using=input!=null && (input.action()==Action.STONE || input.action()==Action.RESTART);
            actors.put(id,new Actor(sample.feet(),sample.available(),sample.interrupted(),claiming.contains(id)||using,true));
        }
        encounter.step(tick,actors);
        if (before.phase()==Phase.WARNING && encounter.snapshot().phase()==Phase.FORTRESS) {
            fortress=SkyFortress.deploy(level,before.cherry(),before.site());
            if (fortress==null) encounter.deploymentFailed();
        }
        // Resolve the telegraphed impact once, before accepting a hit on its final tick.
        var strike=encounter.strike();
        boolean beam=encounter.beam()!=0;
        for (var seat:seats) {
            var id=seat.id();
            var p=players.get(id);
            if (p==null) continue;
            Vec3 feet=p.position();
            if (strike!=null && strike.active() && strike.covers(feet)) {
                float hp=p.getHealth();
                NpcCombat.environmentHit(p,p.getMaxHealth()*.12f,DamageCalc.Kind.MAGIC);
                if (GameManager.skyBattle()!=this) return;
                if ((strike.attack()==Attack.SWEEP || strike.attack()==Attack.SHOCK)
                        && p.isAlive() && p.getHealth()<hp && !SkyCamps.resistKnockback(p)) {
                    var away=feet.subtract(map.center()).multiply(1,0,1).normalize();
                    p.setDeltaMovement(away.scale(.32).add(0,.14,0));
                    p.syncVelocity=true;
                }
            }
            if (beam && seat.team()!=before.team() && feet.distanceToSqr(map.site(before.site()))<=36)
                NpcCombat.environmentHit(p,p.getMaxHealth()*.15f,DamageCalc.Kind.MAGIC);
            if (GameManager.skyBattle()!=this) return;
            var target=impacts.get(id);
            if (target!=null && target.accepts(p)) {
                var prevSnap=snapshot();
                boolean hit;
                if (target.node()>=6) {
                    int idx=target.node()-6;
                    var ship=!before.cherry() && city!=null && idx<city.ferries().size() ? city.ferries().get(idx)
                            : before.cherry() && gardenFerry!=null && idx==0 ? gardenFerry.ferry() : null;
                    hit=ship!=null && ship.damageCore(tick);
                    if (hit) {
                        int left=ship.coreHealth();
                        emitCrystalFeedback(level,ship.world(new Vec3(0,1.4,0)),p,left==0,
                                Component.translatable(left==0?"realmfall.sky.hit.shuttle_break":"realmfall.sky.hit.shuttle",left));
                    }
                } else {
                    hit=encounter.impact(id,tick,target.node());
                    if (hit) emitNodeImpactFeedback(level,target.node(),prevSnap,snapshot(),p);
                }
                if (hit) {
                    ready.put(id,tick+16);
                    continue;
                }
            }
            var r=pending.get(id);
            if (r==null || !CloudforgeEvents.canAct(p)) continue;
            var action=r.action();
            int stoneIdx=action==Action.STONE ? stone(before,feet) : -1;
            var rerouteFerry=action==Action.REROUTE ? activeFerryAt(before.cherry(),feet) : null;
            boolean accepted=switch (action) {
                case WEST,EAST,NORTH,WARDEN -> encounter.hit(id,tick,action.ordinal()-Action.WEST.ordinal());
                case SPRING,FORGE,MID -> encounter.deploy(id,tick,Site.values()[action.ordinal()-Action.SPRING.ordinal()]);
                case COUNTER -> encounter.counter(id,tick);
                case TRANSFER -> encounter.transfer(id,tick,recipient(before,p));
                case STONE -> encounter.activate(id,tick,stoneIdx);
                case CHART,UPWIND,RELIC -> operate(p,action,before.cherry());
                case WELL -> {
                    var landing=wellDestination(before.cherry(),p);
                    yield landing!=null && SkyFortress.land(p,landing);
                }
                case DOCK_LIFT -> SkyFortress.land(p,map.center().add(0,0,-2));
                case ENTER -> passage(id,p,true);
                case EXIT -> passage(id,p,false);
                case RESTART -> encounter.restart(id,tick);
                case ASCEND -> fortress!=null && encounter.snapshot().phase()==Phase.FORTRESS && fortress.ascend(p);
                case DESCEND -> fortress!=null && fortress.descend(p);
                case REROUTE -> rerouteFerry!=null && rerouteFerry.reroute();
                case JAM -> towerDefense.jam(level,p,seat.team(),tick);
                case STATUE -> awakening!=null && awakening.attune(p,livePlayers,elapsed);
                default -> false;
            };
            if (accepted) {
                if (action==Action.RESTART) {
                    restoredAt=tick;
                    gm.announceRealmfall(Component.translatable("realmfall.sky.revival"));
                    level.playSound(null,net.minecraft.core.BlockPos.containing(map.center()),
                            SoundEvents.BELL_BLOCK,SoundSource.AMBIENT,3f,.7f);
                }
                ready.put(id,tick+16);
                emitActionFeedback(level,action,before,snapshot(),p,feet,stoneIdx,rerouteFerry);
            }
        }
        pending.clear();
        impacts.clear();
        var state=snapshot();
        SkyCombat.sync(this,level,map,state,bodies);
        if (fortress!=null && state.phase()!=Phase.FORTRESS) {
            for (var p:players.values()) if (fortress.onDeck(p)) fortress.descend(p);
            if (fortress.restore()) fortress=null;
        }
        if (tick%10==0) {
            var tide=SkyGravity.tide(tick);
            if (tide==SkyGravity.Tide.CHARGING || tide==SkyGravity.Tide.WEIGHTLESS) {
                var particle=tide==SkyGravity.Tide.CHARGING ? ParticleTypes.END_ROD : ParticleTypes.CLOUD;
                var center=map.center();
                level.sendParticles(particle,center.x,center.y+.5,center.z,8,4.2,.35,4.2,.04);
            }
        }
        var carrierPlayer=state.phase()==Phase.HELD && state.owner()!=null ? players.get(state.owner()) : null;
        strike=encounter.strike();
        for (var seat:seats) {
            var id=seat.id();
            var player=players.get(id);
            if (player==null) continue;
            // Re-evaluate before frame throttling so the first hidden tick revokes the entity id.
            int carrierId=carrierPlayer!=null && VisionSystem.canSee(player,carrierPlayer) ? carrierPlayer.getId() : -1;
            // The local crown is already hidden in first person. Its orbit must not obscure the sky either.
            if (carrierId>=0 && player!=carrierPlayer && tick%4==0 && !(player instanceof com.myriad.game.ai.AiHeroPlayer)) {
                double angle=(tick*.28)%Math.TAU;
                double cx=carrierPlayer.getX(), cy=carrierPlayer.getY()+carrierPlayer.getBbHeight()+.85, cz=carrierPlayer.getZ();
                level.sendParticles(player,ParticleTypes.END_ROD,false,false,cx+Math.cos(angle)*.55,cy,cz+Math.sin(angle)*.55,2,.04,.05,.04,.01);
                level.sendParticles(player,ParticleTypes.END_ROD,false,false,cx-Math.cos(angle)*.55,cy,cz-Math.sin(angle)*.55,2,.04,.05,.04,.01);
                level.sendParticles(player,ParticleTypes.ELECTRIC_SPARK,false,false,cx,carrierPlayer.getY()+.25,cz,3,.35,.10,.35,.02);
            }
            var action=option(state,id,actors.get(id),player,elapsed);
            int antiAir=towerDefense.lockTicks(id);
            int awakenPacked=awakening!=null ? awakening.packState(elapsed) : 0;
            var visit=visits.get(id);
            int permits=permissions.mask(id);
            story.tick(player,map,state,strike!=null || antiAir>0 || state.phase()==Phase.WARNING
                    || state.phase()==Phase.CORE || (state.phase()==Phase.FORTRESS && state.until()-tick>300)
                    || awakening!=null && (awakening.shiftPhase()!=SkyAwakening.ShiftPhase.STABLE
                    || awakening.statueState()==SkyAwakening.StatueState.JUDGEMENT_WARN));
            int seals=visit==null ? 0 : visit.seen();
            long visitUntil=visit==null ? 0 : visit.until();
            var last=frames.get(id);
            boolean nearShip=city!=null && city.nearFerry(player.position())
                    || gardenFerry!=null && gardenFerry.nearFerry(player.position());
            if (tick%4!=0 && !nearShip && antiAir==0 && (last==null || last.antiAir()==0)
                    && last!=null && last.permits()==permits && last.windUntil()==windUntil && last.access()==access && last.seals()==seals && last.visitUntil()==visitUntil
                    && last.action()==action && last.phase()==state.phase()
                    && last.health()==state.health() && state.rings().equals(before.rings())
                    && last.power()==state.power() && last.stones()==state.stones() && last.restored()==state.restored()
                    && last.carrier()==(id.equals(state.owner()) && state.phase()==Phase.HELD)
                    && last.carrierId()==carrierId && SkyAwakeningState.sameDiscrete(last.awakening(),awakenPacked)
                    && !beam && (strike==null || !strike.active())) continue;
            var frame=new SkyBattlePayload(session,tick,state.phase(),state.rings().get(0),state.rings().get(1),
                    state.rings().get(2),state.health(),action,id.equals(state.channel())?state.progress():0,
                    strike==null?-1:strike.attack().ordinal(),strike==null?-1:(int)(strike.impact()-tick),
                    state.site()==null?-1:state.site().ordinal(),(int)Math.max(0,state.until()-tick),state.power(),
                    state.cherry(),state.stones(),state.lit(),state.opened(),state.restored(),
                    id.equals(state.owner()) && state.phase()==Phase.HELD,seat.team()==state.team(),antiAir,carrierId,
                    awakenPacked,access,restoredAt,seals,visitUntil,permits,windUntil);
            if (last==null || action!=last.action()) offeredSince.put(id,tick);
            frames.put(id,frame);
            var participant=gm.seat(id);
            if (participant==null || participant.isHuman()) RealmWire.publish(player,frame,city,gardenFerry);
        }
    }

    private void emitNodeImpactFeedback(ServerLevel level,int node,Snapshot before,Snapshot after,ServerPlayer actor) {
        switch (node) {
            case 0,1,2 -> {
                int left=after.rings().get(node);
                emitCrystalFeedback(level,map.anchors().get(node).add(0,.94,0),actor,left==0,
                        Component.translatable(left==0?"realmfall.sky.hit.ring_break":"realmfall.sky.hit.ring",left));
            }
            case 3 -> {
                int left=after.health();
                emitCrystalFeedback(level,map.center().add(0,1.18,0),actor,left==0,
                        Component.translatable(left==0?"realmfall.sky.hit.warden_break":"realmfall.sky.hit.warden",left));
            }
            case 4,5 -> {
                if (before.site()==null) return;
                int left=after.power();
                Vec3 at=(node==5 ? map.deck(before.site()) : map.site(before.site())).add(0,.85,0);
                emitCrystalFeedback(level,at,actor,left==0,
                        Component.translatable(left==0?"realmfall.sky.hit.fortress_break":"realmfall.sky.hit.fortress",left));
            }
            default -> {}
        }
    }

    private void emitActionFeedback(ServerLevel level,Action action,Snapshot before,Snapshot after,
                                    ServerPlayer actor,Vec3 feet,int stoneIdx,SkyShuttle rerouteFerry) {
        switch (action) {
            case WEST,EAST,NORTH -> {
                int idx=action.ordinal()-Action.WEST.ordinal();
                int left=after.rings().get(idx);
                emitCrystalFeedback(level,map.anchors().get(idx).add(0,.94,0),actor,left==0,
                        Component.translatable(left==0?"realmfall.sky.hit.ring_break":"realmfall.sky.hit.ring",left));
            }
            case WARDEN -> {
                int left=after.health();
                emitCrystalFeedback(level,map.center().add(0,1.18,0),actor,left==0,
                        Component.translatable(left==0?"realmfall.sky.hit.warden_break":"realmfall.sky.hit.warden",left));
            }
            case COUNTER -> {
                if (before.site()==null) return;
                int left=after.power();
                Vec3 at=(fortress!=null && fortress.onDeck(actor) ? map.deck(before.site()) : map.site(before.site())).add(0,.85,0);
                emitCrystalFeedback(level,at,actor,left==0,
                        Component.translatable(left==0?"realmfall.sky.hit.fortress_break":"realmfall.sky.hit.fortress",left));
            }
            case STONE -> {
                Vec3 at=stoneIdx>=0 && stoneIdx<map.stones().size() ? map.stones().get(stoneIdx).add(0,.70,0) : feet.add(0,.9,0);
                emitCrystalFeedback(level,at,actor,true,
                        Component.translatable("realmfall.sky.hit.stone",Integer.bitCount(after.lit())));
            }
            case CHART,UPWIND,RELIC,WELL,DOCK_LIFT -> {
                var at=feet.add(0,.3,0);
                level.sendParticles(ParticleTypes.ELECTRIC_SPARK,at.x,at.y,at.z,12,.45,.18,.45,.035);
                actor.sendSystemMessage(Component.translatable("realmfall.sky.hit."+action.name().toLowerCase(
                        java.util.Locale.ROOT)),true);
            }
            case REROUTE -> {
                if (rerouteFerry==null) return;
                String stopKey=switch (rerouteFerry.publishedNextStop()) {
                    case WEST -> "realmfall.sky.stop_west";
                    case MID -> "realmfall.sky.stop_mid";
                    case EAST -> "realmfall.sky.stop_east";
                };
                emitCrystalFeedback(level,rerouteFerry.world(new Vec3(0,1.4,0)),actor,false,
                        Component.translatable("realmfall.sky.hit.reroute",Component.translatable(stopKey)));
            }
            case JAM -> emitCrystalFeedback(level,feet.add(0,1.2,0),actor,true,
                    Component.translatable("realmfall.sky.hit.jam"));
            case STATUE -> emitCrystalFeedback(level,awakening!=null?awakening.conduitPos().add(0,1.0,0):feet.add(0,1.2,0),
                    actor,true,Component.translatable("realmfall.sky.hit.statue"));
            case RESTART -> actor.sendSystemMessage(Component.translatable("realmfall.sky.hit.restart"),true);
            case SPRING,FORGE,MID -> emitCrystalFeedback(level,feet.add(0,1.1,0),actor,true,
                    Component.translatable("realmfall.sky.hit.deploy"));
            case TRANSFER -> emitCrystalFeedback(level,feet.add(0,1.1,0),actor,false,
                    Component.translatable("realmfall.sky.hit.transfer"));
            default -> {}
        }
    }

    private static void emitCrystalFeedback(ServerLevel level,Vec3 at,ServerPlayer actor,boolean major,Component actionBar) {
        level.sendParticles(ParticleTypes.END_ROD,at.x,at.y,at.z,major?26:14,major?.55:.32,major?.55:.32,major?.55:.32,major?.10:.06);
        level.sendParticles(ParticleTypes.ELECTRIC_SPARK,at.x,at.y,at.z,major?20:10,major?.50:.28,major?.45:.25,major?.50:.28,major?.12:.07);
        level.sendParticles(ParticleTypes.CRIT,at.x,at.y,at.z,major?12:6,.35,.35,.35,.08);
        if (major) {
            level.playSound(null,at.x,at.y,at.z,SoundEvents.AMETHYST_CLUSTER_BREAK,SoundSource.PLAYERS,1.25f,.98f);
            level.playSound(null,at.x,at.y,at.z,SoundEvents.BEACON_ACTIVATE,SoundSource.PLAYERS,.85f,1.32f);
        } else {
            level.playSound(null,at.x,at.y,at.z,SoundEvents.AMETHYST_BLOCK_HIT,SoundSource.PLAYERS,1.15f,1.12f);
            level.playSound(null,at.x,at.y,at.z,SoundEvents.AMETHYST_BLOCK_CHIME,SoundSource.PLAYERS,1.05f,1.28f);
        }
        if (actor!=null && !(actor instanceof com.myriad.game.ai.AiHeroPlayer) && actionBar!=null)
            actor.sendSystemMessage(actionBar,true);
    }

    private SkyShuttle activeFerryAt(boolean cherry,Vec3 feet) {
        if (arena==null) return null;
        if (cherry) {
            var host=SkyGarden.activeFerry(arena);
            return host!=null && host.ferry().carries(feet) ? host.ferry() : null;
        }
        var city=SkyCity.active(arena);
        return city==null ? null : city.ferryAt(feet);
    }

    public void close() {
        if (snapshot().phase()==Phase.FINISHED) return;
        var gm=GameManager.get();
        if (gm!=null) for (var seat:seats) {
            var p=gm.participantPlayer(seat.id());
            if (p==null) continue;
            if (p.level()==arena) {
                if (insideCourt(p.position())) passage(seat.id(),p,false);
                if (fortress!=null && fortress.onDeck(p)) fortress.descend(p);
            }
            if (!(p instanceof com.myriad.game.ai.AiHeroPlayer)) RealmWire.clear(p,session,Math.max(0,tick));
        }
        encounter.freeze();
        bodies.values().forEach(SkyCombat::discard);
        bodies.clear();
        visits.clear();
        permissions.clear();
        story.clear();
        windUntil=0;
        if (fortress!=null && !fortress.restore())
            com.myriad.Myriad.LOGGER.error("Fortress footprint occupied at end of sky trial {}",session);
        fortress=null;
        arena=null;
        impacts.clear();
        pilots.clear();
        wind.values().forEach(SkyWind::close);
        wind.clear();
        gravity.clearAll();
        towerDefense.clearAll();
        descent.clear();
        com.myriad.game.lane.LaneSystem.clearSkyWinged();
        crabHandoffFaction=null;
        frames.clear();
        offeredSince.clear();
        pending.clear();
        claiming.clear();
    }
}
