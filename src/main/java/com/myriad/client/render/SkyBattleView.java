package com.myriad.client.render;

import com.myriad.MyriadClient;
import com.myriad.game.realm.SkyEncounter;
import com.myriad.game.realm.SkyGravity;
import com.myriad.game.realm.SkyShuttle;
import com.myriad.client.gui.realm.RealmJournalClient;
import com.myriad.client.state.MinimapClientState;
import com.myriad.game.realm.worlds.RealmScene.Hint;
import com.myriad.network.RealmReceiver;
import com.myriad.network.payload.RealmFramePayload;
import com.myriad.network.Packets;
import com.myriad.network.payload.SkyBattlePayload;
import com.myriad.network.payload.SkyBattlePayload.Action;
import java.util.Locale;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.SkyEncounter.*;

public final class SkyBattleView {
    private SkyBattleView() {}
    private static RealmReceiver stream=new RealmReceiver();
    private static ClientLevel level;
    private static long requested=-10;
    private static final int GOLD=0xffffd580, TEAL=0xff78f3ea, DANGER=0xffff7450;

    public static void disconnect() {
        stream=new RealmReceiver();
        level=null;
        requested=-10;
        RealmMapLayer.reset();
        RealmJournalClient.clear();
        SkyView.clear();
        InversionView.clear();
        GateWindow.clear();
    }

    private static long version() {
        var map=MinimapClientState.snapshot();
        return map==null ? 0 : map.mapVersion();
    }

    public static void receive(RealmFramePayload next) {
        var mc=Minecraft.getInstance();
        if (mc.level==null || mc.player==null) return;
        if (mc.level!=level) {
            stream.hide();
            level=mc.level;
            requested=-10;
            RealmMapLayer.reset();
        }
        long now=level.getGameTime();
        var previous=stream.scope();
        var decks=stream.transit();
        long last=stream.tick();
        var result=stream.accept(next,mc.player.getUUID(),level.dimension().identifier().toString(),version(),now);
        if (result==RealmReceiver.Result.STALE) return;
        if (!next.scope().equals(previous)) {
            RealmMapLayer.reset();
            GateWindow.clear();
        }
        if (result==RealmReceiver.Result.NEED_FULL) {
            RealmMapLayer.reset();
            if (now-requested>=4 || requested>now) {
                requested=now;
                Packets.sendToServer(new RealmFramePayload.Sync(next.scope().session(),next.scope().view()));
            }
        } else if (result==RealmReceiver.Result.HIDDEN) {
            RealmMapLayer.reset();
            if (next.kind()==RealmFramePayload.Kind.CLEAR) RealmJournalClient.clear();
        } else {
            if (decks!=null && next.scope().equals(previous) && next.tick()==last+1 && visible())
                carry(mc,decks,stream.transit());
            RealmMapLayer.update(stream.sky(),stream.hint(),stream.transit());
            if (stream.sky()!=null) RealmJournalClient.sky(stream.sky());
            else RealmJournalClient.hint(next.scope().session(),next.tick(),stream.hint());
        }
    }

    public static RealmFramePayload.Transit transit() { return visible()?stream.transit():null; }

    // Mirror only a contiguous server step near the deck. Never teleport to a stale frame,
    // cancel movement input, or pull a jumping player back to the surface.
    private static void carry(Minecraft mc,RealmFramePayload.Transit before,RealmFramePayload.Transit after) {
        var p=mc.player;
        var f=stream.sky();
        if (after==null || f==null || p.isPassenger() || p.getDeltaMovement().y>.08) return;
        double deckY=f.cherry() ? 103 : 99;
        if (Math.abs(p.getY()-deckY)>.01) return;
        boolean north=f.cherry() || p.getZ()<0;
        var shipState=SkyShuttle.unpackState(north ? after.northState() : after.southState());
        if (shipState==SkyShuttle.State.CRASHED || shipState==SkyShuttle.State.FALLING) return;
        double z=f.cherry() ? 34.5 : north ? -17.5 : 18.5;
        double x=north ? before.north() : before.south();
        double delta=(north ? after.north() : after.south())-x;
        if (Math.abs(p.getX()-x)>1.5 || Math.abs(p.getZ()-z)>1.5 || Math.abs(delta)>.201 || delta==0
                || !mc.level.getBlockState(p.blockPosition().below()).is(net.minecraft.world.level.block.Blocks.QUARTZ_BLOCK))
            return;
        p.move(net.minecraft.world.entity.MoverType.SELF,new Vec3(delta,0,0));
    }

    static boolean visible() {
        var mc=Minecraft.getInstance();
        if (level==null || level!=mc.level || mc.player==null || stream.scope()==null
                || stream.scope().version()!=version() || !stream.fresh(level.getGameTime())) return false;
        return mc.getCameraEntity()==mc.player && mc.player.isAlive() && !mc.player.isSpectator();
    }

    public static com.myriad.game.realm.Worldbearer.Pose beast() { return visible()?stream.beast():null; }

    public static boolean onChain() {
        var pose=beast();
        if (pose==null || !pose.passage() || stream.hint()==null) return false;
        return switch (stream.hint().key()) {
            case "colossus.climbing","colossus.ascend","colossus.rising" -> true;
            default -> false;
        };
    }

    public static net.minecraft.core.Direction localUp() { return visible()?stream.up():null; }

    public static com.myriad.game.realm.TideBasin.View water() { return visible()?stream.water():null; }

    public static com.myriad.game.realm.RealmGate.Window window() { return visible()?stream.window():null; }

    public static Hint currentHint() { return visible() ? stream.hint() : null; }

    public static SkyBattlePayload current() { return visible() ? stream.sky() : null; }

    static int age() { return (int)Math.clamp(level.getGameTime()-stream.received(),0,4); }

    static boolean interact() {
        if (!visible()) return false;
        var f=stream.sky();
        var scope=stream.scope();
        if (f!=null && f.action()!=Action.NONE)
            Packets.sendToServer(new SkyBattlePayload.SkyAction(f.session(),f.tick(),f.action(),scope.view(),stream.sequence()));
        else if (stream.hint()!=null && stream.hint().actionable())
            Packets.sendToServer(new RealmFramePayload.Press(scope.session(),scope.view(),stream.sequence(),stream.tick()));
        else return false;
        return true;
    }

    private static Component label(Enum<?> key,Object... args) {
        return Component.translatable("realmfall.sky."+key.name().toLowerCase(Locale.ROOT),args);
    }

    private static int nextBeam(int left) {
        if (left>=460) return left-460;
        if (left>=390) return left-390;
        if (left>=320) return left-320;
        return -1;
    }

    private static Component text(String key,Object... args) {
        return Component.translatable("realmfall.sky."+key,args);
    }

    private static Component site(SkyBattlePayload frame,Site site) {
        if (!frame.cherry() || site==Site.MID) return label(site);
        return text(site==Site.SPRING?"cherry_west":"cherry_east");
    }

    private static Component key(Component action) {
        return CloudforgeOverlay.conflict(Minecraft.getInstance()) ? Component.translatable("cloudforge.conflict")
                : text("key",MyriadClient.KEY_BATTLEFIELD.getTranslatedKeyMessage(),action);
    }

    private static void panel(GuiGraphicsExtractor g,Component line,int color,int progress) {
        var font=Minecraft.getInstance().font;
        int x=g.guiWidth()/2,y=18,width=font.width(line);
        float scale=Math.min(1f,(g.guiWidth()-28f)/Math.max(1,width));
        int half=Math.round(width*scale/2)+7;
        g.fill(x-half,y-4,x+half,y+12,0xeb0a1b2c);
        g.fill(x-half,y+11,x+half,y+12,color);
        if (progress>0) g.fill(x-half,y+10,x-half+2*half*progress/60,y+12,TEAL);
        g.pose().pushMatrix();
        g.pose().translate(x,y+4-4*scale);
        g.pose().scale(scale,scale);
        g.centeredText(font,line,0,0,0xfffdf3db);
        g.pose().popMatrix();
    }

    private static void hint(GuiGraphicsExtractor g,Hint h) {
        var mc=Minecraft.getInstance();
        var water=stream.water();
        boolean easing=water!=null && (water.depth()<60 || h.point().distanceToSqr(mc.player.position())<2.25) && switch (h.key()) {
            case "whale.critical","whale.fatigue","whale.pressure" -> true;
            default -> false;
        };
        var window=stream.window();
        var line=Component.translatable(easing ? "myriad.tide.easing"
                : window!=null && window.entry()>=8 ? "myriad.gate.bolt" : "myriad.realm."+h.key());
        var d=h.point().subtract(mc.player.position());
        int time=Math.max(0,h.remaining()-age());
        if (time>0) line.append(" · ").append(text("seconds",Math.ceilDiv(time,20)));
        if (h.actionable()) line=key(line).copy();
        else if (!easing && d.lengthSqr()>1) {
            double yaw=Math.atan2(-d.x,d.z)-Math.toRadians(mc.player.getYRot());
            if (stream.up()!=null && stream.up()!=net.minecraft.core.Direction.UP) {
                var normal=stream.up().getUnitVec3();
                var heading=com.myriad.game.realm.RealmFrame.heading(stream.up(),mc.player.getLookAngle());
                d=new Vec3(d.dot(heading.cross(normal)),d.dot(normal),d.dot(heading));
                yaw=Math.atan2(d.x,d.z);
            }
            int sector=Math.floorMod((int)Math.round(yaw*4/Math.PI),8);
            String arrow="↑↗→↘↓↙←↖".substring(sector,sector+1);
            if (d.horizontalDistanceSqr()<1) arrow="";
            String elevation=d.y>2 ? " +" + Math.round(d.y) : d.y < -2 ? " "+Math.round(d.y) : "";
            line.append("  "+arrow+" "+Math.round(d.length())+"m"+elevation);
        }
        if (stream.up()!=null) line.append("   ").append(Component.translatable("myriad.inversion.up."+stream.up().getName()));
        if (water!=null) line.append("   ").append(TideView.caption(g,water));
        if (window!=null) line.append("   ").append(Component.translatable(
                window.height()==0?"myriad.gate.empty":"myriad.gate.sighted",window.hops()));
        panel(g,line,water!=null && water.pressure()>700?DANGER:
                h.actionable()?TEAL:time>0 && time<=60?DANGER:GOLD,0);
    }

    static boolean hud(GuiGraphicsExtractor g) {
        if (!visible()) return false;
        var f=stream.sky();
        if (f==null) { hint(g,stream.hint()); return true; }
        int remaining=Math.max(0,f.remaining()-age()),beam=nextBeam(remaining);
        Component site=f.site()<0 ? Component.empty() : site(f,Site.values()[f.site()]);
        var line=switch (f.phase()) {
            case RINGS -> label(f.phase(),f.west(),f.east(),f.north());
            case WARDEN -> f.attack()>=0 ? label(Attack.values()[f.attack()],Math.max(0,f.impact()-age()))
                    : text("health",f.health());
            case CORE -> label(f.phase(),f.progress()*100/60);
            case HELD -> text(f.carrier() ? "carrying" : f.friendly() ? "allied" : "opposed",Math.ceilDiv(remaining,20));
            case WARNING -> label(f.phase(),site,Math.ceilDiv(remaining,20));
            case FORTRESS -> beam>=0 ? text("pulse",site,beam)
                    : label(f.phase(),f.power(),Math.ceilDiv(remaining,20));
            default -> text(f.restored()?"renewed":f.opened()?"court":"stones",Integer.bitCount(f.lit()));
        };
        boolean danger=f.attack()>=0 || f.phase()==Phase.WARNING || f.phase()==Phase.FORTRESS && beam>=0;
        var transit=stream.transit();
        int ferryWarn=0;
        if (transit!=null) {
            for (int packed : new int[]{transit.northState(), transit.southState()}) {
                if (SkyShuttle.unpackState(packed)==SkyShuttle.State.FALLING)
                    ferryWarn=Math.max(ferryWarn,Math.max(1,SkyShuttle.unpackCountdown(packed)-age()));
            }
        }
        if (ferryWarn>0) {
            danger=true;
            line=line.copy().append("   ").append(text("ferry_fall",Math.ceilDiv(ferryWarn,20)));
        }
        if (f.antiAir()>0) {
            danger=true;
            int left=Math.max(1,com.myriad.game.realm.SkyTowerDefense.LOCK_TICKS-f.antiAir());
            line=line.copy().append("   ").append(text("anti_air",left));
        }
        if (f.action()!=Action.NONE) {
            var caption=switch (f.action()) {
                case SPRING -> site(f,Site.SPRING);
                case FORGE -> site(f,Site.FORGE);
                case REROUTE -> {
                    var base=label(f.action());
                    if (transit!=null) {
                        var mc=Minecraft.getInstance();
                        int packed=f.cherry() || mc.player!=null && mc.player.getZ()<0
                                ? transit.northState() : transit.southState();
                        var nextStop=SkyShuttle.unpackNextStop(packed);
                        String stopKey=switch (nextStop) {
                            case WEST -> "stop_west";
                            case MID -> "stop_mid";
                            case EAST -> "stop_east";
                        };
                        yield base.copy().append(" · ").append(text(stopKey));
                    }
                    yield base;
                }
                default -> label(f.action());
            };
            line=line.copy().append("   ").append(key(caption));
        }
        if (!danger && !f.restored() && f.phase()!=Phase.SPENT && f.phase()!=Phase.FINISHED) {
            var tide=SkyGravity.tide(f.tick());
            if (f.opened()) {
                line=line.copy().append("   ").append(text("court",Integer.bitCount(f.lit())));
            } else if (tide!=SkyGravity.Tide.CALM) {
                int left=Math.max(1,SkyGravity.tideRemaining(f.tick())-age());
                String key=switch (tide) {
                    case CHARGING -> "tide_charge";
                    case WEIGHTLESS -> "tide_weightless";
                    case SETTLING -> "tide_settle";
                    default -> "tide";
                };
                line=line.copy().append("   ").append(text(key,Integer.bitCount(f.stones()),Math.ceilDiv(left,20)));
            }
        }
        panel(g,line,danger ? DANGER : f.friendly() ? TEAL : GOLD,f.progress());
        return true;
    }

    static void collectHint(LevelRenderContext context,Vec3 camera) {
        if (!visible() || stream.hint()==null) return;
        var h=stream.hint();
        if (stream.beast()!=null) WorldbearerRender.collect(context,camera,stream.beast(),stream.tick()+age());
        GateWindow.collect(context,camera,stream.window());
        if (stream.water()!=null) TideView.collect(context,camera,stream.water(),stream.tick()+age());
        var point=h.point().subtract(camera);
        if (point.lengthSqr()>72*72) return;
        int color=h.actionable()?TEAL:h.remaining()>0 && h.remaining()<=60?DANGER:GOLD;
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(),RenderTypes.debugQuads(),(pose,buf)->{
            var ring=new SkyView.Halo(pose,buf,point.add(0,.08,0));
            ring.band(.78,.06,0,0,32,color);
            for (int i=0;i<4;i++) ring.diamond(.87,i*Math.PI/2,.24,.1,color);
        });
    }

    static void collect(LevelRenderContext context, Vec3 camera, SkyBattlePayload f) {
        if (f==null) return;
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(),RenderTypes.debugQuads(),(pose,buf)->{
            var map=layout(f.cherry());
            var transit=stream.transit();
            if (transit!=null) {
                if (f.cherry()) {
                    int packed=transit.northState();
                    var shipState=SkyShuttle.unpackState(packed);
                    Vec3 deck=new Vec3(transit.north(),103,34.5);
                    if (shipState==SkyShuttle.State.FALLING) {
                        var p=deck.subtract(camera);
                        if (p.lengthSqr()<=80*80) {
                            var warn=new SkyView.Halo(pose,buf,p.add(0,.1,0));
                            warn.band(2.8,.11,0,0,48,DANGER);
                            warn.band(1.6,.06,0,0,36,GOLD);
                        }
                    } else if (shipState!=SkyShuttle.State.CRASHED) {
                        var p=deck.add(0,1.4,0).subtract(camera);
                        if (p.lengthSqr()<=64*64) {
                            var core=new SkyView.Halo(pose,buf,p);
                            core.crystal(.26,.48,.16);
                            core.band(.55,.04,0,0,28,TEAL);
                        }
                    }
                } else {
                    for (boolean north : new boolean[]{true,false}) {
                        double z=north ? -17.5 : 18.5;
                        int packed=north ? transit.northState() : transit.southState();
                        var shipState=SkyShuttle.unpackState(packed);
                        Vec3 deck=new Vec3(north ? transit.north() : transit.south(),99,z);
                        Vec3 drop=new Vec3(.5,81,z);
                        if (shipState==SkyShuttle.State.FALLING) {
                            // Q65: Show danger outlines at both the aerial shuttle and ground drop zone.
                            for (var at : java.util.List.of(deck, drop)) {
                                var p=at.subtract(camera);
                                if (p.lengthSqr()>80*80) continue;
                                var warn=new SkyView.Halo(pose,buf,p.add(0,.1,0));
                                warn.band(2.8,.11,0,0,48,DANGER);
                                warn.band(1.6,.06,0,0,36,GOLD);
                            }
                        } else if (shipState==SkyShuttle.State.CRASHED) {
                            var p=drop.subtract(camera);
                            if (p.lengthSqr()<=80*80)
                                new SkyView.Halo(pose,buf,p.add(0,.1,0)).band(2.2,.08,0,0,40,GOLD);
                        } else {
                            var p=deck.add(0,1.4,0).subtract(camera);
                            if (p.lengthSqr()<=64*64) {
                                var core=new SkyView.Halo(pose,buf,p);
                                core.crystal(.26,.48,.16);
                                core.band(.55,.04,0,0,28,TEAL);
                            }
                        }
                    }
                }
            }
            // Q77: Deep-stage celestial anti-air halo over living lane defense towers.
            var mc=Minecraft.getInstance();
            if (f.tick()>=com.myriad.game.realm.SkyTowerDefense.ACTIVE_TICK && mc.level!=null && mc.player!=null) {
                for (var tower : mc.level.getEntitiesOfClass(com.myriad.game.lane.DefenseTowerEntity.class,
                        mc.player.getBoundingBox().inflate(56))) {
                    if (!tower.isAlive()) continue;
                    var top=tower.position().add(0,tower.getBbHeight()+1.2,0).subtract(camera);
                    if (top.lengthSqr()>64*64) continue;
                    boolean alert=f.antiAir()>0
                            && mc.player.position().subtract(tower.position()).horizontalDistanceSqr()
                               <= com.myriad.game.realm.SkyTowerDefense.RANGE*com.myriad.game.realm.SkyTowerDefense.RANGE;
                    var halo=new SkyView.Halo(pose,buf,top);
                    halo.band(2.4,.08,0,0,40,alert ? DANGER : TEAL);
                    halo.band(1.7,.04,0,0,32,alert ? DANGER : GOLD);
                }
            }
            for (var station:map.stations()) {
                var p=station.subtract(camera);
                if (p.lengthSqr()>48*48) continue;
                var marker=new SkyView.Halo(pose,buf,p.add(0,.07,0));
                marker.band(1.2,.09,0,0,48,TEAL);
                marker.band(1.48,.05,0,0,48,GOLD);
            }
            if (f.phase()==Phase.RINGS) {
                int[] counts={f.west(),f.east(),f.north()};
                for (int i=0;i<3;i++) if (counts[i]>0) {
                    var p=map.anchors().get(i).subtract(camera);
                    var ring=new SkyView.Halo(pose,buf,p.add(0,.055,0));
                    ring.band(1.45,.085,0,0,64,GOLD);
                    ring.band(1.68,.035,0,0,64,TEAL);
                    var gem=new SkyView.Halo(pose,buf,p.add(0,.94,0));
                    gem.crystal(.32,.57,.22);
                    for (int j=0;j<counts[i];j++) {
                        var crown=new SkyView.Halo(pose,buf,p.add(0,.34+.19*j,0));
                        crown.band(.59+.06*j,.042,.12,0,48,GOLD);
                    }
                }
            }
            for (int i=0;i<map.stones().size();i++) {
                var p=map.stones().get(i).subtract(camera);
                if (p.lengthSqr()>48*48) continue;
                var stone=new SkyView.Halo(pose,buf,p.add(0,.06,0));
                int color=(f.stones()&1<<i)!=0 ? TEAL : (f.lit()&1<<i)!=0 ? GOLD : 0xffa5bdd5;
                stone.band(1.2,.06,0,0,32,color);
                stone.diamond(.65,0,.45,.24,color);
                stone.diamond(.65,Math.PI,.45,.24,color);
            }
            if (f.opened()) for (var gate:java.util.List.of(map.gate(),map.court())) {
                var p=gate.subtract(camera);
                new SkyView.Halo(pose,buf,p.add(0,.08,0)).band(1.35,.09,0,0,40,TEAL);
            }
            var origin=map.center().subtract(camera).add(0,.06,0);
            if (f.phase()==Phase.WARDEN) {
                var weak=new SkyView.Halo(pose,buf,origin.add(0,1.18,0));
                weak.crystal(.64,1.12,.25);
                weak.band(1.12,.08,.35,0,40,GOLD);
            }
            if (f.phase()==Phase.CORE) {
                new SkyView.Halo(pose,buf,origin).band(3,.09,0,0,64,TEAL);
                var gem=new SkyView.Halo(pose,buf,origin.add(0,1.15,0));
                gem.crystal(.51,.85,.18);
                gem.band(.87,.045,.46,0,64,GOLD);
                gem.band(.96,.026,-.46,0,64,GOLD);
            }
            if (f.phase()==Phase.WARNING || f.phase()==Phase.FORTRESS) {
                var site=Site.values()[f.site()];
                int color=f.phase()==Phase.WARNING || nextBeam(f.remaining())>=0 ? DANGER : TEAL;
                for (var p:java.util.List.of(map.site(site),map.deck(site))) {
                    var ring=new SkyView.Halo(pose,buf,p.subtract(camera).add(0,.10,0));
                    ring.band(6,.12,0,0,80,color);
                    ring.band(3,.05,0,0,64,GOLD);
                    if (f.phase()==Phase.FORTRESS) {
                        var power=new SkyView.Halo(pose,buf,p.subtract(camera).add(0,.85,0));
                        power.crystal(.44,.82,.22);
                        power.band(.89,.06,.2,0,36,f.friendly()?TEAL:DANGER);
                    }
                }
            }
            if (f.attack()<0) return;
            var ring=new SkyView.Halo(pose,buf,origin);
            switch (SkyEncounter.Attack.values()[f.attack()]) {
                case SWEEP -> {
                    ring.arc(SWEEP_RADIUS,.11,0,0,96,48,DANGER);
                    ring.strip(-SWEEP_RADIUS,SWEEP_RADIUS,-.09,.09,DANGER);
                }
                case BEAM -> {
                    for (int side:new int[]{-1,1}) {
                        double x=side*BEAM_HALF_WIDTH,z=side*BEAM_HALF_LENGTH;
                        ring.strip(x-.08,x+.08,-BEAM_HALF_LENGTH,BEAM_HALF_LENGTH,DANGER);
                        ring.strip(-BEAM_HALF_WIDTH,BEAM_HALF_WIDTH,z-.08,z+.08,DANGER);
                    }
                }
                case PRESSURE -> {
                    ring.band(PRESSURE_RADIUS,.105,0,0,96,DANGER);
                    ring.band(PRESSURE_RADIUS*.5,.055,0,0,64,DANGER);
                    for (int i=0;i<4;i++) ring.diamond(.7,i*Math.PI/2,.45,.14,DANGER);
                }
                case SHOCK -> {
                    ring.band(SHOCK_INNER,.09,0,0,96,DANGER);
                    ring.band(SHOCK_OUTER,.09,0,0,96,DANGER);
                }
            }
        });
    }
}
