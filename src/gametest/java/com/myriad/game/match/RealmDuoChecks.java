package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.character.CharacterType;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.MatchControl;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.realm.SkyGarden;
import com.myriad.game.realm.SkyCity;
import com.myriad.game.realm.SkyApproach;
import com.myriad.game.realm.worlds.Convergence;
import com.myriad.game.realm.worlds.GateStation;
import com.myriad.game.realm.worlds.WhaleSea;
import com.myriad.game.realm.worlds.Inversion;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.realm.worlds.RealmScene;
import com.myriad.game.realm.worlds.RealmTrial;
import com.myriad.game.realm.worlds.TrialGround;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Test source set only. Two native clients and four ordinary lane bots on a disposable import.
 * Fixed, file-triggered steps, no operator commands, coordinates or plans from a client. */
final class RealmDuoChecks {
    private final String run;
    private final Path root=Path.of("").toAbsolutePath().normalize();
    private List<ServerPlayer> humans;
    private TrialGround ground;
    private RealmTrial trial;
    private final Map<UUID,Integer> inputs=new HashMap<>();
    private int round;
    private boolean finished, dropped, resumed, gates, entered;
    private UUID lockedMatch;
    private boolean ferry,chart,skyline,aperture;
    private float originalHp;
    private boolean control;
    private int controlledTicks,controlledActions;
    private SkyCity city;
    private WhaleSea sea;
    private com.myriad.game.realm.worlds.Colossus beast;
    private Inversion gravity;
    private boolean gravityCf;
    private Vec3 inverted,wall;
    private int pressure;
    private final double[] drift=new double[2];
    private int samples;

    private RealmDuoChecks(String run) { this.run=run; }

    static void register() {
        var id=System.getProperty("myriad.realmDuo");
        if (id==null) return;
        if (!id.matches("[0-9a-f]{12}") || !Boolean.getBoolean("myriad.combatTests"))
            throw new IllegalStateException("Missing managed duo");
        ServerTickEvents.END_SERVER_TICK.register(new RealmDuoChecks(id)::step);
    }

    private final class Probe implements RealmScene {
        final RealmScene scene=beast!=null ? beast : gravity!=null ? gravity : sea!=null ? sea : gates || aperture ? new GateStation() : new Convergence();
        @Override public com.myriad.game.realm.Worldbearer.Pose beast(ServerPlayer p) {
            var v=scene.beast(p);
            if (v==null || round!=6 || p!=humans.getFirst()) return v;
            return new com.myriad.game.realm.Worldbearer.Pose(v.cherry(),v.bowed(),v.lit(),v.detail(),true);
        }
        @Override public net.minecraft.core.Direction localUp(ServerPlayer p) { return scene.localUp(p); }
        @Override public com.myriad.game.realm.RealmGate.Window window(ServerPlayer viewer) {
            return scene.window(viewer);
        }
        @Override public com.myriad.game.realm.TideBasin.View water(ServerPlayer viewer) {
            return scene.water(viewer);
        }
        @Override public boolean allowsBody(ServerPlayer viewer,net.minecraft.world.entity.Entity body) {
            return scene.allowsBody(viewer,body);
        }
        @Override public boolean seated(UUID id) { return scene.seated(id); }
        @Override public boolean allows(ServerPlayer viewer,ServerPlayer target) { return scene.allows(viewer,target); }
        @Override public com.myriad.game.realm.RealmTerrain.Tile floor(Site site,int x,int z,
                com.myriad.game.realm.RealmTerrain.Tile base) { return scene.floor(site,x,z,base); }
        @Override public List<com.myriad.game.realm.RealmTerrain.Cell> layout(Site site) { return scene.layout(site); }
        @Override public void tick(Frame frame) {
            scene.tick(new Frame(frame.site(),frame.tick()+(beast!=null ? 0 : gravity!=null ? 0 : sea!=null ? 5900 : aperture ? 6000 : gates ? 7150 : 4200),frame.members(),frame.presses(),frame.issued()));
            for (var p:humans) if (frame.presses().contains(p.getUUID())) {
                if (control && MatchControl.taken(p.getUUID())) {
                    controlledActions++;
                    continue;
                }
                int count=inputs.merge(p.getUUID(),1,Integer::sum);
                Myriad.LOGGER.info("[realm-duo] player={} count={} tick={} command={} feet={}",
                        p.getGameProfile().name(),count,frame.tick(),frame.issued().get(p.getUUID()),p.position());
            }
        }
        @Override public Hint hint(Member m) {
            return m.player() instanceof AiHeroPlayer ? null : scene.hint(m);
        }
        @Override public void disconnect(ServerPlayer player) { scene.disconnect(player); }
        @Override public void close(Site site) { scene.close(site); }
    }

    private boolean signal(String key) {
        return Files.isRegularFile(root.resolve("trial-"+run+"-"+key));
    }

    private static void check(boolean ok,String label) {
        if (!ok) throw new IllegalStateException(label);
    }

    private void draft(MinecraftServer server) throws Exception {
        var suite=new ArenaFixtureChecks.Suite(server);
        var settings=new Properties();
        try (var in=Files.newInputStream(root.resolve("server.properties"))) { settings.load(in); }
        check("127.0.0.1".equals(settings.getProperty("server-ip")) && server.getPlayerCount()==2
                && server.isDedicatedServer(),"loopback pair only");
        control=signal("control");
        chart=signal("chart");
        skyline=signal("skyline");
        ferry=signal("shuttle") || chart || skyline;
        gravityCf=signal("gravity_cf");
        var hash=ferry || gravityCf ? SkyApproach.CF1 : SkyGarden.FRONTLINE;
        var tempo=AiMapFixture.verifyDuo(suite,run,"imported-3v3-"+hash.substring(0,16));
        check(tempo==(ferry || gravityCf?MatchTempo.CLOUDFORGE_V1:MatchTempo.CHERRY_V3),"wrong imported arena");
        var list=server.getPlayerList();
        humans=List.of(list.getPlayerByName("MyriadPilot"),list.getPlayerByName("MyriadObserver"));
        var west=Faction.GUARDIAN;
        var east=Faction.DESTRUCTION;
        var gm=GameManager.get();
        var specs=List.of(MatchSeat.Spec.human(humans.get(0).getUUID(),"MyriadPilot",west),
                MatchSeat.Spec.ai(west,AiDifficulty.NORMAL,AiStatAssist.NONE,"hanze"),
                MatchSeat.Spec.ai(west,AiDifficulty.NORMAL,AiStatAssist.NONE,"luoxia"),
                MatchSeat.Spec.human(humans.get(1).getUUID(),"MyriadObserver",east),
                MatchSeat.Spec.ai(east,AiDifficulty.NORMAL,AiStatAssist.NONE,"rivet"),
                MatchSeat.Spec.ai(east,AiDifficulty.NORMAL,AiStatAssist.NONE,"tianxing"));
        if (chart) specs=List.of(specs.get(0),MatchSeat.Spec.human(humans.getLast().getUUID(),"MyriadObserver",west),
                specs.get(2),MatchSeat.Spec.ai(east,AiDifficulty.NORMAL,AiStatAssist.NONE,"chixiao"),
                specs.get(4),specs.get(5));
        check(gm.startSeatedMatch(server,humans,specs),"start six seats");
        if (control) MatchControl.begin(server,com.myriad.network.RoomProtocol.Bot.NORMAL,false,null);
        var ids=List.of("qingluo","hanze","luoxia","chixiao","rivet","tianxing");
        for(int i=0;i<6;i++) {
            var seat=AiMatchRuntime.seat(gm.queueCurrentPicker());
            var role=ids.get(seat.seatIndex());
            check(seat.isAi() ? gm.lockAiPick(seat.playerId(),CharacterType.byId(role))
                    : gm.queueLock(list.getPlayer(seat.playerId()),role),"lock "+role);
        }
        lockedMatch=gm.seat(humans.getLast().getUUID()).matchId();
        Myriad.LOGGER.info("[realm-duo] draft run={} two clients and four AI",run);
    }

    private void step(MinecraftServer server) {
        if (finished || !ferry && server.getTickCount()%4!=0) return;
        try {
            if (humans==null) {
                if (signal("start")) draft(server);
                return;
            }
            var gm=GameManager.get();
            var level=server.overworld();
            if (gm.getPhase()!=GameManager.Phase.PLAYING) return;
            if (ferry) {
                shuttle(server);
                return;
            }
            if (ground==null) {
                check(gm.trialSeats().size()==6 && AiMatchRuntime.aiPlayers().size()==4,"six active seats");
                gates=signal("gates");
                aperture=signal("aperture");
                if (signal("beast")) beast=new com.myriad.game.realm.worlds.Colossus();
                if (signal("dive")) sea=new WhaleSea();
                if (gravityCf || signal("gravity")) gravity=new Inversion();
                var site=TrialGround.site(level,UUID.randomUUID(),!gravityCf,false,gates || aperture || sea!=null || gravity!=null || beast!=null ? 562 : 451);
                var scene=new Probe();
                ground=new TrialGround(root.resolve("world"),site,scene);
                for (var c:ground.cells()) level.getChunkAt(c.pos());
                check(ground.install(),"unobstructed site");
                trial=new RealmTrial(beast!=null?"colossus":gravity!=null?"inversion":sea!=null?"whalesea":gates || aperture?"gatestation":"convergence",scene,site,gm.getMatchElapsedTicks(level.getGameTime()),gm.trialSeats());
                gm.attachRealmTrial(trial);
                Myriad.LOGGER.info("[realm-duo] installed session={}",site.session());
            }
            if (control) {
                handoff(server);
                return;
            }
            if (beast!=null) {
                giant(server);
                return;
            }
            if (gravity!=null) {
                invertedWalk(server);
                return;
            }
            if (sea!=null) {
                dive(server);
                return;
            }
            if (aperture) {
                aperture(server);
                return;
            }
            if (gates) {
                portal(server);
                return;
            }
            if (round==3 && !dropped && signal("disconnect")) {
                var observer=humans.getLast();
                check(observer.getY()>=106.9 && inputs.getOrDefault(observer.getUUID(),0)==5,"before disconnect");
                dropped=true;
                Myriad.LOGGER.info("[realm-duo] disconnecting on bridge tick={} feet={}",trial.tick(),observer.position());
                observer.connection.disconnect(net.minecraft.network.chat.Component.literal("Realmfall local reconnect test"));
                return;
            }
            if (dropped && !resumed) {
                var old=humans.getLast();
                var newer=server.getPlayerList().getPlayer(old.getUUID());
                if (newer==null || newer==old) return;
                check(gm.hasCurrentQueueSeat(newer) && gm.seat(newer.getUUID()).matchId().equals(lockedMatch)
                        && inputs.getOrDefault(newer.getUUID(),0)==5,"reconnect seat and counters");
                humans=List.of(humans.getFirst(),newer);
                resumed=true;
                Myriad.LOGGER.info("[realm-duo] resumed tick={} feet={} new connection, same seat",trial.tick(),newer.position());
            }
            if (round<4 && signal("round-"+(round+1))) {
                if (round>0 && trial.tick()<next) return;
                check(humans.stream().allMatch(p->gm.hasCurrentQueueSeat(p) && p.level()==level
                        && inputs.getOrDefault(p.getUUID(),0)==round*2),"previous round not resolved");
                round++;
                next=trial.tick()+265;
                for (var p:humans) {
                    var guardian=gm.factionOf(p)==Faction.GUARDIAN;
                    var q=RealmMatchTrial.probeStart("convergence",trial.site(),guardian);
                    p.teleportTo(level,q.x,q.y,q.z,java.util.Set.of(),guardian?-90:90,15,true);
                    p.setDeltaMovement(Vec3.ZERO);
                    p.resetFallDistance();
                }
                Myriad.LOGGER.info("[realm-duo] staged round={} tick={}",round,trial.tick());
            }
            if (round==4 && signal("finish")) {
                check(resumed && humans.stream().allMatch(p->inputs.getOrDefault(p.getUUID(),0)==8 && p.onGround()
                        && Math.abs(p.getY()-103)<.1 && Math.abs(p.getZ()-SkyGarden.ALTAR.z)<2.5),"both returned");
                gm.resetToLobby(server,true);
                check(GameManager.realmTrial()==null && ground.restore() && server.saveEverything(true,true,true),
                        "unreleased scene");
                ground.releaseAfterSave();
                finished=true;
                Myriad.LOGGER.info("[realm-duo] PASS run={} exact inputs=16 participants=6 restored and saved",run);
            }
        } catch (Exception | AssertionError ex) {
            finished=true;
            Myriad.LOGGER.error("[realm-duo] fixture failed",ex);
        }
    }

    private void shuttle(MinecraftServer server) throws Exception {
        var gm=GameManager.get();
        var level=server.overworld();
        if (city==null) {
            check(gm.trialSeats().size()==6 && AiMatchRuntime.aiPlayers().size()==4,"full sky roster");
            city=new SkyCity(root.resolve("world"),level,UUID.randomUUID());
            for (var c:city.cells()) level.getChunkAt(c.pos());
            check(city.install(),"install ferry");
            gm.startSkyTrial(skyline).guideEnabled(!skyline);
            if (skyline) {
                var c=com.myriad.game.realm.SkyEncounter.CENTER;
                place(humans.getLast(),c.add(7,0,0),90);
                humans.getLast().setXRot(15);
                place(humans.getFirst(),c.add(-7,0,0),-90);
                return;
            }
            var start=city.ferries().getFirst().world(Vec3.ZERO);
            place(humans.getFirst(),start.add(0,0,-.9),0);
            place(humans.getLast(),start.add(0,0,.9),180);
            Myriad.LOGGER.info("[realm-duo] sky pilots aboard at {}",start);
            return;
        }
        if (skyline) {
            warden(server);
            return;
        }
        var ship=city.ferries().getFirst();
        var o=humans.getLast();
        if (!dropped && signal("disconnect")) {
            check(ship.riding(o) && ship.tick()>160 && (chart || ship.tick()<330),"disconnect in motion");
            dropped=true;
            Myriad.LOGGER.info("[realm-duo] disconnecting tick={} feet={}",ship.tick(),o.position());
            o.connection.disconnect(net.minecraft.network.chat.Component.literal("Realmfall ferry test"));
            return;
        }
        if (dropped && !resumed) {
            var newer=server.getPlayerList().getPlayer(o.getUUID());
            if (newer!=null && newer!=o && ship.riding(newer)) {
                check(gm.hasCurrentQueueSeat(newer) && gm.seat(newer.getUUID()).matchId().equals(lockedMatch),
                        "ferry seat owner");
                humans=List.of(humans.getFirst(),newer);
                resumed=true;
                Myriad.LOGGER.info("[realm-duo] resumed tick={} feet={} deck={}",ship.tick(),newer.position(),ship.world(Vec3.ZERO));
            }
        }
        if (ship.tick()<100) return;
        if (chart && !signal("finish")) return;
        for (int i=0;i<2;i++) {
            if (i==1 && dropped && !resumed) continue;
            var p=humans.get(i);
            var target=ship.world(new Vec3(0,0,i==0?-.9:.9));
            drift[i]=Math.max(drift[i],p.position().distanceTo(target));
            check(ship.riding(p) && drift[i]<1 && Math.abs(p.getY()-99)<.01,
                    "lost rider "+i+" at "+ship.tick()+" "+p.position()+" target="+target);
            samples++;
        }
        if (signal("finish")) {
            check(resumed && (chart || ship.tick()>=415 && samples>=500),"rejoin and full outward leg");
            if (chart) Myriad.LOGGER.info("[realm-duo] chart reconnected, restored two teammates");
            else Myriad.LOGGER.info("[realm-duo] dock tick={} samples={} drift={} / {} falls=0",ship.tick(),samples,drift[0],drift[1]);
            gm.resetToLobby(server,true);
            check(GameManager.skyBattle()==null && city.cleanup() && server.saveEverything(true,true,true),
                    "recover active ferry");
            city.releaseAfterSave();
            finished=true;
            Myriad.LOGGER.info("[realm-duo] PASS run={} exact inputs=0 participants=6 restored and saved",run);
        }
    }

    private void warden(MinecraftServer server) throws Exception {
        var sky=GameManager.skyBattle().snapshot();
        var gm=GameManager.get();
        var host=humans.getFirst();
        var observer=humans.getLast();
        if (sky.phase()==com.myriad.game.realm.SkyEncounter.Phase.RINGS && round<3
                && (round==0 || sky.rings().get(round-1)==0)) {
            var anchor=com.myriad.game.realm.SkyEncounter.ANCHORS.get(round);
            host.teleportTo(host.level(),anchor.x,anchor.y,anchor.z+2,java.util.Set.of(),180,24,true);
            Myriad.LOGGER.info("[realm-duo] ring={} tick={} counts={}",round,sky.tick(),sky.rings());
            round++;
        }
        if (sky.phase()!=com.myriad.game.realm.SkyEncounter.Phase.WARDEN) return;
        var center=com.myriad.game.realm.SkyEncounter.CENTER;
        if (!entered) {
            entered=true;
            host.teleportTo(host.level(),center.x-7,center.y,center.z,java.util.Set.of(),-90,15,true);
            Myriad.LOGGER.info("[realm-duo] warden tick={} rings={}",sky.awakenedAt(),sky.rings());
        }
        if (!dropped && signal("disconnect")) {
            dropped=true;
            Myriad.LOGGER.info("[realm-duo] disconnecting during warden tick={}",sky.tick());
            observer.connection.disconnect(net.minecraft.network.chat.Component.literal("Realmfall skyline test"));
        } else if (dropped && !resumed) {
            var newer=server.getPlayerList().getPlayer(observer.getUUID());
            if (newer==null || newer==observer) return;
            check(gm.hasCurrentQueueSeat(newer) && gm.seat(newer.getUUID()).matchId().equals(lockedMatch),
                    "same Warden observer");
            humans=List.of(host,newer);
            resumed=true;
            Myriad.LOGGER.info("[realm-duo] resumed tick={} phase={} hp={}",sky.tick(),sky.phase(),sky.health());
        } else if (resumed && signal("look-up")) {
            if (round==3) {
                for (var p:humans)
                    p.teleportTo(p.level(),p.getX(),p.getY(),p.getZ(),java.util.Set.of(),p==host?-90:90,-69,true);
                round++;
            }
            if (!signal("finish")) return;
            check(sky.rings().equals(List.of(0,0,0)) && sky.health()==24,"no auto-attacks on Warden");
            gm.resetToLobby(server,true);
            check(GameManager.skyBattle()==null && city.cleanup() && server.saveEverything(true,true,true),
                    "skyline cleanup");
            city.releaseAfterSave();
            finished=true;
            Myriad.LOGGER.info("[realm-duo] PASS run={} anchors=9 participants=6 restored and saved",run);
        }
    }

    /** Use the real room takeover, including an offline avatar with the same UUID. */
    private void handoff(MinecraftServer server) throws Exception {
        var gm=GameManager.get();
        var observer=humans.getLast();
        var id=observer.getUUID();
        if (round==0) {
            place(observer,RealmMatchTrial.probeStart("convergence",trial.site(),false),90);
            round++;
        } else if (!dropped && signal("disconnect")) {
            check(MatchControl.active() && !MatchControl.taken(id) && inputs.isEmpty(),"initial controller");
            dropped=true;
            Myriad.LOGGER.info("[realm-duo] disconnecting before room takeover tick={}",trial.tick());
            observer.connection.disconnect(net.minecraft.network.chat.Component.literal("Realmfall room takeover"));
        } else if (dropped && !resumed) {
            var next=server.getPlayerList().getPlayer(id);
            if (next==null || next==observer) {
                if (MatchControl.taken(id)) {
                    check(gm.participantPlayer(id) instanceof AiHeroPlayer && gm.seat(id).isHuman(),
                            "controlled avatar without changing public seat");
                    controlledTicks++;
                }
                return;
            }
            check(covered(next) && controlledTicks>0 && MatchControl.driving(next) && inputs.isEmpty(),
                    "expected active controller on rejoin");
            resumed=true;
            humans=List.of(humans.getFirst(),next);
            Myriad.LOGGER.info("[realm-duo] resumed tick={} controlledSamples={} botActions={} feet={}",
                    trial.tick(),controlledTicks,controlledActions,next.position());
        } else if (resumed && round==1 && signal("returned")) {
            check(covered(observer) && !MatchControl.driving(observer) && inputs.isEmpty(),"wake key leaked to scene");
            place(observer,RealmMatchTrial.probeStart("convergence",trial.site(),false),90);
            round++;
            Myriad.LOGGER.info("[realm-duo] control returned with no extra player action tick={}",trial.tick());
        } else if (round==2 && signal("finish")) {
            check(covered(observer) && inputs.getOrDefault(id,0)==1 && observer.getY()>=106.9,
                    "one fresh action after handoff");
            gm.resetToLobby(server,true);
            check(!MatchControl.active() && GameManager.realmTrial()==null && ground.restore()
                    && server.saveEverything(true,true,true),"controller release");
            ground.releaseAfterSave();
            finished=true;
            Myriad.LOGGER.info("[realm-duo] PASS run={} exact inputs=1 participants=6 restored and saved",run);
        }
    }

    private boolean covered(ServerPlayer player) {
        var gm=GameManager.get();
        var seat=gm.seat(player.getUUID());
        return seat!=null && seat.isHuman() && seat.matchId().equals(lockedMatch) && gm.trialSeats().size()==6
                && gm.hasCurrentQueueSeat(player) && gm.participantPlayer(player.getUUID())==player;
    }

    private void dive(MinecraftServer server) throws Exception {
        var gm=GameManager.get();
        var p=humans.getFirst();
        var o=humans.getLast();
        var center=trial.site().center();
        if (round==0) {
            place(p,center.add(-3,0,5),-90);
            place(o,center.add(3,0,5),90);
            round++;
        } else if (!dropped && signal("disconnect")) {
            pressure=sea.pressure(o.getUUID());
            check(pressure>400 && sea.water(o).depth()>=60,"real deep exposure");
            dropped=true;
            Myriad.LOGGER.info("[realm-duo] disconnecting underwater tick={} pressure={} feet={}",trial.tick(),pressure,o.position());
            o.connection.disconnect(net.minecraft.network.chat.Component.literal("Realmfall dive test"));
        } else if (dropped && !resumed) {
            var next=server.getPlayerList().getPlayer(o.getUUID());
            if (next==null || next==o) {
                check(sea.pressure(o.getUUID())==pressure,"offline pressure changed");
                return;
            }
            int restored=sea.pressure(next.getUUID());
            check(gm.hasCurrentQueueSeat(next) && gm.seat(next.getUUID()).matchId().equals(lockedMatch)
                    && sea.water(next).depth()>=60 && restored>=pressure && restored<=pressure+4,"dive seat and pressure");
            humans=List.of(p,next);
            resumed=true;
            Myriad.LOGGER.info("[realm-duo] resumed tick={} pressure={} feet={} air={}",trial.tick(),restored,next.position(),next.getAirSupply());
        } else if (resumed && round==1 && signal("vent")) {
            place(o,center.add(0,0,9),180);
            round++;
        } else if (resumed && round==2 && signal("shore")) {
            check(sea.pressure(o.getUUID())==0 && sea.pressure(p.getUUID())>400,"individual decompression");
            place(o,center.add(3,0,0),90);
            place(p,center.add(-3,0,0),-90);
            round++;
        } else if (round==3 && signal("finish")) {
            check(humans.stream().allMatch(h->h.onGround() && sea.water(h).depth()==0 && sea.level(h.position())==0
                    && !h.isNoGravity() && h.getAirSupply()==h.getMaxAirSupply()),"safe dry return");
            var level=server.overworld();
            gm.resetToLobby(server,true);
            check(GameManager.realmTrial()==null && sea.water(o)==null && sea.pressure(p.getUUID())==0
                    && ground.restore() && server.saveEverything(true,true,true),"diver release");
            ground.releaseAfterSave();
            finished=true;
            Myriad.LOGGER.info("[realm-duo] PASS run={} exact inputs=0 participants=6 restored and saved",run);
        }
    }

    private static void overlook(ServerPlayer p,Vec3 feet,float yaw,float pitch) {
        p.setNoGravity(true);
        p.teleportTo(p.level(),feet.x,feet.y,feet.z,java.util.Set.of(),yaw,pitch,true);
        p.setDeltaMovement(Vec3.ZERO);
        p.resetFallDistance();
    }

    private void giant(MinecraftServer server) throws Exception {
        var gm=GameManager.get();
        var p=humans.getFirst();
        var o=humans.getLast();
        var center=trial.site().center();
        if (round==0) {
            overlook(p,center.add(10.25,7.5,0),90,-21);
            overlook(o,center.add(-6.5,7.5,0),-90,-26);
            round++;
        } else if (round==1 && signal("middle")) {
            check(beast.beast(p).detail()==com.myriad.game.realm.Worldbearer.Detail.DISTANT
                    && beast.beast(o).detail()==com.myriad.game.realm.Worldbearer.Detail.LOCAL,"independent far and near");
            overlook(p,center.add(8,7.5,0),90,-24);
            round++;
        } else if (round==2 && signal("near")) {
            check(beast.beast(p).detail()==com.myriad.game.realm.Worldbearer.Detail.SEGMENT,"segment");
            overlook(p,center.add(6.5,7.5,0),90,-26);
            round++;
        } else if (round==3 && signal("partial")) {
            check(beast.beast(p).detail()==com.myriad.game.realm.Worldbearer.Detail.LOCAL,"proximity");
            overlook(p,center.add(6.5,7.5,0),154,-21);
            round++;
        } else if (round==4 && signal("away")) {
            overlook(p,center.add(6.5,7.5,0),-90,0);
            round++;
        } else if (round==5 && signal("full")) {
            overlook(p,center.add(6.5,7.5,0),43,-12);
            round++;
        } else if (round==6 && signal("city")) {
            // The stable back is real terrain. Stop using the fixed camera ledges.
            place(p,center.add(2,6,0),90);
            place(o,center.add(-2,6,0),-90);
            p.setNoGravity(false);
            o.setNoGravity(false);
            round++;
        } else if (round==7 && !dropped && signal("disconnect")) {
            check(humans.stream().allMatch(h->h.onGround() && Math.abs(h.getY()-center.y-6)<.001),
                    "stable city support");
            dropped=true;
            Myriad.LOGGER.info("[realm-duo] city tick={} feet={} peer={}",trial.tick(),p.position(),o.position());
            o.connection.disconnect(net.minecraft.network.chat.Component.literal("Realmfall giant test"));
        } else if (dropped && !resumed) {
            var next=server.getPlayerList().getPlayer(o.getUUID());
            if (next==null || next==o || beast.beast(next)==null) return;
            check(gm.hasCurrentQueueSeat(next) && gm.seat(next.getUUID()).matchId().equals(lockedMatch)
                    && !next.isNoGravity() && Math.abs(next.getY()-center.y-6)<.01,"city rejoin");
            humans=List.of(p,next);
            resumed=true;
            Myriad.LOGGER.info("[realm-duo] resumed tick={} feet={} detail={}",trial.tick(),next.position(),beast.beast(next).detail());
        } else if (resumed && signal("finish")) {
            check(inputs.isEmpty(),"visual probe cannot nominate actions");
            gm.resetToLobby(server,true);
            check(GameManager.realmTrial()==null && beast.beast(p)==null && ground.restore()
                    && server.saveEverything(true,true,true),"giant release");
            ground.releaseAfterSave();
            finished=true;
            Myriad.LOGGER.info("[realm-duo] PASS run={} exact inputs=0 participants=6 restored and saved",run);
        }
    }

    private void invertedWalk(MinecraftServer server) throws Exception {
        var gm=GameManager.get();
        var p=humans.getFirst();
        var o=humans.getLast();
        var center=trial.site().center();
        if (round==0) {
            var start=center.add(-2,0,0);
            p.teleportTo(p.level(),start.x,start.y,start.z,java.util.Set.of(),0,-90,true);
            p.setDeltaMovement(Vec3.ZERO);
            place(o,center.add(0,0,3),gravityCf?-90:90);
            round++;
        } else if (round==1 && signal("level")) {
            check(gravity.localUp(p)==net.minecraft.core.Direction.DOWN
                    && gravity.localUp(o)==(gravityCf?net.minecraft.core.Direction.WEST:net.minecraft.core.Direction.EAST),"two supporting faces");
            place(p,inverted=p.position(),0);
            place(o,wall=o.position(),0);
            Myriad.LOGGER.info("[realm-duo] mounted tick={} inverted={} wall={}",trial.tick(),inverted,wall);
            round++;
        } else if (round==2 && !dropped) {
            check(p.isNoGravity() && o.isNoGravity() && p.level().noCollision(p,p.getBoundingBox())
                    && o.level().noCollision(o,o.getBoundingBox()),"lost support");
            check(Math.abs(p.getY()-inverted.y)<.01 && Math.abs(o.getX()-wall.x)<.01,"contact drift");
            samples++;
            if (!signal("disconnect")) return;
            check(samples>=10 && inputs.values().stream().mapToInt(Integer::intValue).sum()==2
                    && p.getZ()>inverted.z+.5 && o.getY()>wall.y+.5,"independent local travel");
            Myriad.LOGGER.info("[realm-duo] moved tick={} samples={} inverted={} wall={}",trial.tick(),samples,p.position(),o.position());
            dropped=true;
            o.connection.disconnect(net.minecraft.network.chat.Component.literal("Realmfall gravity test"));
        } else if (dropped && !resumed) {
            var next=server.getPlayerList().getPlayer(o.getUUID());
            if (next==null || next==o || gravity.localUp(next)!=net.minecraft.core.Direction.UP) return;
            check(gm.hasCurrentQueueSeat(next) && gm.seat(next.getUUID()).matchId().equals(lockedMatch)
                    && gravity.charges(next.getUUID())==1 && !next.isNoGravity(),"return with prior charge="+gravity.charges(next.getUUID())+" noGravity="+next.isNoGravity()+" seat="+gm.hasCurrentQueueSeat(next));
            humans=List.of(p,next);
            resumed=true;
            Myriad.LOGGER.info("[realm-duo] resumed tick={} feet={} charges=1",trial.tick(),next.position());
        } else if (resumed && signal("finish")) {
            check(gravity.localUp(p)==net.minecraft.core.Direction.DOWN,"other seat remained attached");
            gm.resetToLobby(server,true);
            check(GameManager.realmTrial()==null && humans.stream().noneMatch(ServerPlayer::isNoGravity)
                    && ground.restore() && server.saveEverything(true,true,true),"gravity release");
            ground.releaseAfterSave();
            finished=true;
            Myriad.LOGGER.info("[realm-duo] PASS run={} exact inputs=2 participants=6 restored and saved",run);
        }
    }

    private void aperture(MinecraftServer server) throws Exception {
        var gm=GameManager.get();
        var host=humans.getFirst();
        var other=humans.getLast();
        var c=trial.site().center();
        if (round==0) {
            place(host,c.add(-3,0,-7),180);
            place(other,c.add(-8,0,6),0);
            originalHp=other.getHealth();
            round++;
        } else if (round==1 && signal("lost")) {
            other.setInvisible(true);
            round++;
        } else if (round==2 && signal("second")) {
            check(inputs.getOrDefault(host.getUUID(),0)==1 && other.getHealth()==originalHp,"hidden shot caused damage");
            other.setInvisible(false);
            place(other,c.add(-3,0,6),0);
            round++;
        } else if (round==3 && signal("disconnect")) {
            check(inputs.getOrDefault(host.getUUID(),0)==2 && other.getHealth()<originalHp,"two-hop hit missing");
            Myriad.LOGGER.info("[realm-duo] disconnecting after beam tick={} loss={}",trial.tick(),originalHp-other.getHealth());
            other.connection.disconnect(net.minecraft.network.chat.Component.literal("Cross-gate shot test"));
            round++;
        } else if (round==4) {
            var newer=server.getPlayerList().getPlayer(other.getUUID());
            if (newer==null || newer==other) return;
            check(gm.hasCurrentQueueSeat(newer) && gm.seat(newer.getUUID()).matchId().equals(lockedMatch),
                    "observer returned to another seat");
            humans=List.of(host,newer);
            Myriad.LOGGER.info("[realm-duo] resumed tick={} feet={}",trial.tick(),newer.position());
            round++;
        } else if (round==5 && signal("beyond")) {
            place(other,c.add(-3,0,3),0);
            originalHp=other.getHealth();
            round++;
        } else if (round==6 && signal("finish")) {
            check(inputs.getOrDefault(host.getUUID(),0)==3 && other.getHealth()>=originalHp
                    && !host.isShiftKeyDown(),"range or input leakage");
            gm.resetToLobby(server,true);
            check(GameManager.realmTrial()==null && ground.restore() && server.saveEverything(true,true,true),
                    "gate restore");
            ground.releaseAfterSave();
            finished=true;
            Myriad.LOGGER.info("[realm-duo] PASS run={} exact inputs=3 participants=6 restored and saved",run);
        }
    }

    private void portal(MinecraftServer server) throws Exception {
        var gm=GameManager.get();
        var p=humans.getFirst();
        var o=humans.getLast();
        var c=trial.site().center();
        if (round==0) {
            place(p,c.add(-3,0,-7),180);
            place(o,c.add(3,0,7),0);
            round=1;
        } else if (round==1 && signal("mirror")) {
            check(p.getZ()>c.z+7 && o.getZ()<c.z-7 && Math.abs(p.getX()-c.x+8)<.15
                    && Math.abs(o.getX()-c.x-8)<.15,"locked exits "+p.position()+" / "+o.position());
            Myriad.LOGGER.info("[realm-duo] both crossed new timetable, pilot={} observer={} tick={}",
                    p.position(),o.position(),trial.tick());
            place(p,c.add(3,0,-.5),90);
            place(o,c.add(0,0,-2.5),-90);
            round=2;
        } else if (round==2 && !dropped && signal("disconnect")) {
            check(Math.abs(o.getY()-109)<.05 && !trial.allows(p,o) && !trial.allows(o,p)
                    && !VisionSystem.canSee(p,o) && !VisionSystem.canSee(o,p),"sealed visibility");
            dropped=true;
            Myriad.LOGGER.info("[realm-duo] disconnecting in separate hall tick={} feet={}",trial.tick(),o.position());
            o.connection.disconnect(net.minecraft.network.chat.Component.literal("Realmfall local reconnect test"));
        } else if (dropped && !resumed) {
            var restored=server.getPlayerList().getPlayer(o.getUUID());
            if (restored==null || restored==o) return;
            check(gm.hasCurrentQueueSeat(restored) && gm.seat(restored.getUUID()).matchId().equals(lockedMatch),
                    "restored original seat");
            humans=List.of(p,restored);
            resumed=true;
            Myriad.LOGGER.info("[realm-duo] resumed tick={} feet={} same seat",trial.tick(),restored.position());
        } else if (resumed && signal("finish")) {
            check(inputs.get(p.getUUID())==1 && inputs.get(o.getUUID())==2 && trial.allows(p,o) && trial.allows(o,p)
                    && o.position().distanceToSqr(c.add(0,0,-2.5))<.04,
                    "wrong return or repeated visit "+o.position());
            gm.resetToLobby(server,true);
            check(GameManager.realmTrial()==null && ground.restore() && server.saveEverything(true,true,true),
                    "gate recovery");
            ground.releaseAfterSave();
            finished=true;
            Myriad.LOGGER.info("[realm-duo] PASS run={} exact inputs=3 participants=6 restored and saved",run);
        } else if (round==2 && !dropped && !entered && Math.abs(o.getY()-109)<.05) {
            entered=true;
            Myriad.LOGGER.info("[realm-duo] observer entered independent hall, server sight={}/{}",
                    VisionSystem.canSee(p,o),VisionSystem.canSee(o,p));
        }
    }

    private static void place(ServerPlayer p,Vec3 q,float yaw) {
        p.teleportTo(p.level(),q.x,q.y,q.z,java.util.Set.of(),yaw,0,true);
        p.setDeltaMovement(Vec3.ZERO);
        p.resetFallDistance();
    }

    private long next;
}
