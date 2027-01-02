package com.myriad.client.render;

import com.myriad.MyriadClient;
import com.myriad.client.LobbyClient;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.game.realm.SkyAccess;
import com.myriad.game.realm.SkyAwakening;
import com.myriad.game.realm.SkyAwakeningState;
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
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.SkyEncounter.*;

public final class SkyBattleView {
    private SkyBattleView() {}
    private static RealmReceiver stream=new RealmReceiver();
    private static ClientLevel level;
    private static long requested=-10;
    private static final int GOLD=0xffffd580, TEAL=0xff78f3ea, DANGER=0xffff7450, FLASH=0xffffffff;
    record Pulse(Vec3 pos,long startTick,int color,double maxRadius) {}
    private static final java.util.ArrayDeque<Pulse> PULSES=new java.util.ArrayDeque<>();
    private static final ShuttleTrack NORTH_TRACK=new ShuttleTrack(), SOUTH_TRACK=new ShuttleTrack();

    private static final class ShuttleTrack {
        double prevX, currX;
        long serverTick=Long.MIN_VALUE;
        long recvTime=Long.MIN_VALUE;
        int span=1;
        boolean valid;

        void reset() { valid=false; serverTick=Long.MIN_VALUE; recvTime=Long.MIN_VALUE; span=1; }

        void accept(double nextX,long nextServerTick,long clientGameTime,boolean snap) {
            if (!valid || snap || nextServerTick<=serverTick || nextServerTick-serverTick>8
                    || Math.abs(nextX-currX)>2.0) {
                prevX=currX=nextX;
                span=1;
            } else {
                prevX=sample(clientGameTime,0f);
                currX=nextX;
                span=(int)Math.max(1,nextServerTick-serverTick);
            }
            serverTick=nextServerTick;
            recvTime=clientGameTime;
            valid=true;
        }

        double sample(long clientGameTime,float partialTick) {
            if (!valid) return currX;
            double elapsed=(clientGameTime-recvTime)+partialTick;
            double t=Math.clamp(elapsed/Math.max(1,span),0.0,1.0);
            return prevX+(currX-prevX)*t;
        }
    }

    private static void addPulse(Vec3 pos,long now,int color,double maxRadius) {
        if (pos==null) return;
        while (PULSES.size()>=16) PULSES.pollFirst();
        PULSES.addLast(new Pulse(pos,now,color,maxRadius));
    }

    public static void disconnect() {
        stream=new RealmReceiver();
        level=null;
        requested=-10;
        PULSES.clear();
        NORTH_TRACK.reset();
        SOUTH_TRACK.reset();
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
        var prevSky=stream.sky();
        var decks=stream.transit();
        long last=stream.tick();
        var result=stream.accept(next,mc.player.getUUID(),level.dimension().identifier().toString(),version(),now);
        if (result==RealmReceiver.Result.STALE) return;
        if (!next.scope().equals(previous)) {
            PULSES.clear();
            NORTH_TRACK.reset();
            SOUTH_TRACK.reset();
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
            PULSES.clear();
            NORTH_TRACK.reset();
            SOUTH_TRACK.reset();
            RealmMapLayer.reset();
            if (next.kind()==RealmFramePayload.Kind.CLEAR) RealmJournalClient.clear();
        } else {
            var nextDecks=stream.transit();
            var currSky=stream.sky();
            boolean sameScope=next.scope().equals(previous);
            if (nextDecks!=null) {
                boolean snapNorth=!sameScope || SkyShuttle.unpackState(nextDecks.northState())==SkyShuttle.State.CRASHED;
                NORTH_TRACK.accept(nextDecks.north(),next.tick(),now,snapNorth);
                if (currSky!=null && !currSky.cherry()) {
                    boolean snapSouth=!sameScope || SkyShuttle.unpackState(nextDecks.southState())==SkyShuttle.State.CRASHED;
                    SOUTH_TRACK.accept(nextDecks.south(),next.tick(),now,snapSouth);
                } else SOUTH_TRACK.reset();
            } else {
                NORTH_TRACK.reset();
                SOUTH_TRACK.reset();
            }
            if (sameScope && prevSky!=null && currSky!=null)
                recordCrystalPulses(prevSky,currSky,decks,nextDecks,now);
            if (decks!=null && sameScope && next.tick()==last+1 && visible())
                carry(mc,decks,nextDecks);
            RealmMapLayer.update(currSky,stream.hint(),nextDecks);
            if (currSky!=null) RealmJournalClient.sky(currSky);
            else RealmJournalClient.hint(next.scope().session(),next.tick(),stream.hint());
        }
    }

    private static void recordCrystalPulses(SkyBattlePayload prev,SkyBattlePayload curr,
                                            RealmFramePayload.Transit prevDecks,RealmFramePayload.Transit currDecks,long now) {
        var map=layout(curr.cherry());
        int[] oldRings={prev.west(),prev.east(),prev.north()};
        int[] newRings={curr.west(),curr.east(),curr.north()};
        for (int i=0;i<3;i++) if (newRings[i]<oldRings[i])
            addPulse(map.anchors().get(i).add(0,.94,0),now,newRings[i]==0?TEAL:GOLD,newRings[i]==0?2.6:1.8);
        if (curr.health()<prev.health())
            addPulse(map.center().add(0,1.18,0),now,curr.health()==0?TEAL:GOLD,curr.health()==0?3.6:2.3);
        if (curr.power()<prev.power() && curr.site()>=0) {
            var s=Site.values()[curr.site()];
            int c=curr.power()==0?TEAL:GOLD;
            addPulse(map.site(s).add(0,.85,0),now,c,2.5);
            addPulse(map.deck(s).add(0,.85,0),now,c,2.5);
        }
        var oldStatue=SkyAwakeningState.unpack(prev.awakening());
        var statue=SkyAwakeningState.unpack(curr.awakening());
        if (statue.statueState()==SkyAwakening.StatueState.JUDGEMENT_STRIKE
                && oldStatue.statueState()==SkyAwakening.StatueState.JUDGEMENT_WARN)
            for (var p:SkyAwakening.strikeZones(curr.cherry(),oldStatue.northOpen(),oldStatue.statuePattern()))
                addPulse(p.add(0,.1,0),now,DANGER,SkyAwakening.STATUE_STRIKE_RADIUS);
        if (!prev.restored() && curr.restored()) addPulse(map.center().add(0,1.15,0),now,GOLD,3.6);
        if (!prev.opened() && curr.opened()) addPulse(map.gate().add(0,.15,0),now,TEAL,1.8);
        if (!oldStatue.calmed() && statue.calmed())
            addPulse(SkyAwakening.conduitPos(curr.cherry(),statue.northOpen()).add(0,1,0),now,TEAL,2.4);
        int newlyLit=(curr.lit() & ~prev.lit()) | (curr.stones() & ~prev.stones());
        if (newlyLit!=0) {
            for (int i=0;i<map.stones().size();i++) if ((newlyLit & 1<<i)!=0)
                addPulse(map.stones().get(i).add(0,.65,0),now,TEAL,2.2);
        }
        if (prevDecks!=null && currDecks!=null) {
            double deckY=curr.cherry() ? 103 : 99;
            if (SkyShuttle.unpackCore(currDecks.northState())<SkyShuttle.unpackCore(prevDecks.northState())
                    || SkyShuttle.unpackNextStop(currDecks.northState())!=SkyShuttle.unpackNextStop(prevDecks.northState())) {
                boolean damaged=SkyShuttle.unpackCore(currDecks.northState())<SkyShuttle.unpackCore(prevDecks.northState());
                addPulse(new Vec3(currDecks.north(),deckY+1.4,curr.cherry()?34.5:-17.5),now,damaged?DANGER:TEAL,damaged?2.2:1.6);
            }
            if (!curr.cherry() && (SkyShuttle.unpackCore(currDecks.southState())<SkyShuttle.unpackCore(prevDecks.southState())
                    || SkyShuttle.unpackNextStop(currDecks.southState())!=SkyShuttle.unpackNextStop(prevDecks.southState()))) {
                boolean damaged=SkyShuttle.unpackCore(currDecks.southState())<SkyShuttle.unpackCore(prevDecks.southState());
                addPulse(new Vec3(currDecks.south(),deckY+1.4,18.5),now,damaged?DANGER:TEAL,damaged?2.2:1.6);
            }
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
        if (Math.abs(p.getY()-deckY)>.08) return;
        boolean north=f.cherry() || p.getZ()<0;
        var shipState=SkyShuttle.unpackState(north ? after.northState() : after.southState());
        if (shipState==SkyShuttle.State.CRASHED || shipState==SkyShuttle.State.FALLING) return;
        double z=f.cherry() ? 34.5 : north ? -17.5 : 18.5;
        double x=north ? before.north() : before.south();
        double delta=(north ? after.north() : after.south())-x;
        var below=mc.level.getBlockState(p.blockPosition().below());
        if (Math.abs(p.getX()-x)>1.5 || Math.abs(p.getZ()-z)>1.5 || Math.abs(delta)>.201 || delta==0
                || (!below.is(net.minecraft.world.level.block.Blocks.BARRIER)
                    && !below.is(net.minecraft.world.level.block.Blocks.QUARTZ_BLOCK)))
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
        if (f!=null && f.action()!=Action.NONE) {
            Packets.sendToServer(new SkyBattlePayload.SkyAction(f.session(),f.tick(),f.action(),scope.view(),stream.sequence()));
            // Only confirmed state deltas create impact effects. A stale offer may be rejected.
        } else if (stream.hint()!=null && stream.hint().actionable())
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
            case SEALED -> switch (f.access()) {
                case NORTH, SOUTH, GARDENS -> text("next_outer");
                case OUTER -> text("next_temple");
                case TEMPLE -> text(f.tick()<SkyAccess.CHARGE_TICK?"next_charge":"next_warden");
            };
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
        var awaken=SkyAwakeningState.unpack(f.awakening());
        if (awaken.enabled()) {
            var shiftPhase=awaken.shiftPhase();
            var statueState=awaken.statueState();
            int shiftCd=Math.max(1,awaken.shiftCountdown()-age());
            if (shiftPhase==SkyAwakening.ShiftPhase.WARNING) {
                danger=true;
                line=line.copy().append("   ").append(text("awakening_shift",Math.ceilDiv(shiftCd,20)));
            } else if (shiftPhase==SkyAwakening.ShiftPhase.EVACUATING) {
                danger=true;
                line=line.copy().append("   ").append(text("awakening_evac",Math.ceilDiv(shiftCd,20)));
            } else if (statueState==SkyAwakening.StatueState.JUDGEMENT_WARN) {
                danger=true;
                int sLeft=Math.max(1,awaken.statueTicks()-age());
                line=line.copy().append("   ").append(text("statue_warn",sLeft));
            }
            if (awaken.shuttleHeld() && shiftPhase!=SkyAwakening.ShiftPhase.EVACUATING) {
                line=line.copy().append("   ").append(text("shuttle_hold"));
            }
        }
        if (!danger && f.visitUntil()==0 && f.windUntil()>f.tick()+age())
            line=line.copy().append("   ").append(text("wind_clock",Math.ceilDiv(f.windUntil()-f.tick()-age(),20)));
        if (f.visitUntil()>0 && !danger) {
            long left=Math.max(0,f.visitUntil()-f.tick()-age());
            line=text(f.seals()==15 ? "archive_done" : f.seals()==7 ? "archive_guard" : "archive_walk",
                    Math.ceilDiv(left,20),Integer.bitCount(f.seals()));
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
        if (!danger && f.visitUntil()==0 && !f.restored() && f.phase()!=Phase.FINISHED) {
            var tide=SkyGravity.tide(f.tick());
            if (f.opened() && f.phase()!=Phase.SPENT) {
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

    static void collect(LevelRenderContext context, Vec3 camera, SkyBattlePayload f, boolean reduced) {
        if (f==null) return;
        float partial=context.levelState().worldPartialTicks;
        long now=level!=null ? level.getGameTime() : f.tick();
        double spin=reduced ? 0 : ((now%3600)+partial)*.08;
        double bob=Math.sin(spin*1.5)*.08;
        while (!PULSES.isEmpty() && now-PULSES.peekFirst().startTick()>12) PULSES.pollFirst();
        var pulses=java.util.List.copyOf(PULSES);
        SkyEffects.submit(context,camera,f,reduced || Option.EFFECTS.value()==0,pulses,now);
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(),RenderTypes.debugQuads(),(pose,buf)->{
            var map=layout(f.cherry());
            var transit=stream.transit();
            if (transit!=null) {
                if (f.cherry()) {
                    int packed=transit.northState();
                    var shipState=SkyShuttle.unpackState(packed);
                    int coreHp=SkyShuttle.unpackCore(packed);
                    double sx=NORTH_TRACK.valid ? NORTH_TRACK.sample(now,partial) : transit.north();
                    Vec3 deck=new Vec3(sx,103,34.5);
                    if (shipState!=SkyShuttle.State.CRASHED) {
                        var dp=deck.subtract(camera);
                        if (dp.lengthSqr()<=128*128)
                            new SkyView.Halo(pose,buf,dp).deck(2.5,2.5,spin,shipState==SkyShuttle.State.FALLING);
                    }
                    if (shipState==SkyShuttle.State.FALLING) {
                        var p=deck.subtract(camera);
                        if (p.lengthSqr()<=96*96) {
                            var warn=new SkyView.Halo(pose,buf,p.add(0,.12,0));
                            warn.band(2.8,.11,0,spin,48,DANGER);
                            warn.band(1.6,.06,0,-spin,36,GOLD);
                        }
                    } else if (shipState!=SkyShuttle.State.CRASHED) {
                        var p=deck.add(0,1.4+bob,0).subtract(camera);
                        if (p.lengthSqr()<=80*80) {
                            boolean active=f.action()==Action.REROUTE;
                            var core=new SkyView.Halo(pose,buf,p);
                            core.crystal(active?.30:.26,active?.54:.48,spin);
                            core.band(.55,.045,0,spin,28,active?FLASH:TEAL);
                            for (int h=0;h<coreHp;h++)
                                new SkyView.Halo(pose,buf,p.add(0,-.35+.20*h,0))
                                        .band(.52+.07*h,.038,.18,spin*(h%2==0?1:-1),32,GOLD);
                        }
                    }
                } else {
                    for (boolean north : new boolean[]{true,false}) {
                        double z=north ? -17.5 : 18.5;
                        int packed=north ? transit.northState() : transit.southState();
                        var shipState=SkyShuttle.unpackState(packed);
                        int coreHp=SkyShuttle.unpackCore(packed);
                        var track=north ? NORTH_TRACK : SOUTH_TRACK;
                        double sx=track.valid ? track.sample(now,partial) : (north ? transit.north() : transit.south());
                        Vec3 deck=new Vec3(sx,99,z);
                        Vec3 drop=new Vec3(.5,81,z);
                        if (shipState!=SkyShuttle.State.CRASHED) {
                            var dp=deck.subtract(camera);
                            if (dp.lengthSqr()<=128*128)
                                new SkyView.Halo(pose,buf,dp).deck(2.5,2.5,spin,shipState==SkyShuttle.State.FALLING);
                        }
                        if (shipState==SkyShuttle.State.FALLING) {
                            // Q65: Show danger outlines at both the aerial shuttle and ground drop zone.
                            for (var at : java.util.List.of(deck, drop)) {
                                var p=at.subtract(camera);
                                if (p.lengthSqr()>96*96) continue;
                                var warn=new SkyView.Halo(pose,buf,p.add(0,.12,0));
                                warn.band(2.8,.11,0,spin,48,DANGER);
                                warn.band(1.6,.06,0,-spin,36,GOLD);
                            }
                        } else if (shipState==SkyShuttle.State.CRASHED) {
                            var p=drop.subtract(camera);
                            if (p.lengthSqr()<=80*80)
                                new SkyView.Halo(pose,buf,p.add(0,.1,0)).band(2.2,.08,0,spin,40,GOLD);
                        } else {
                            var p=deck.add(0,1.4+bob,0).subtract(camera);
                            if (p.lengthSqr()<=80*80) {
                                boolean active=f.action()==Action.REROUTE;
                                var core=new SkyView.Halo(pose,buf,p);
                                core.crystal(active?.30:.26,active?.54:.48,spin);
                                core.band(.55,.045,0,spin,28,active?FLASH:TEAL);
                                for (int h=0;h<coreHp;h++)
                                    new SkyView.Halo(pose,buf,p.add(0,-.35+.20*h,0))
                                            .band(.52+.07*h,.038,.18,spin*(h%2==0?1:-1),32,GOLD);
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
                    halo.band(2.4,.08,0,spin,40,alert ? DANGER : TEAL);
                    halo.band(1.7,.04,0,-spin,32,alert ? DANGER : GOLD);
                }
            }
            // Core carrier overhead crown + ground ring so allies and enemies always spot the holder.
            if (f.phase()==Phase.HELD && f.carrierId()>=0 && mc.level!=null) {
                var holder=mc.level.getEntity(f.carrierId());
                if (holder!=null && holder.isAlive() && !FogOfWarClient.hiddenActor(holder)) {
                    Vec3 base=holder.getPosition(partial);
                    int primary=f.friendly() ? TEAL : DANGER;
                    var feetP=base.add(0,.08,0).subtract(camera);
                    if (feetP.lengthSqr()<=128*128) {
                        var ground=new SkyView.Halo(pose,buf,feetP);
                        ground.band(.95,.075,0,spin,40,primary);
                        ground.band(1.18,.038,0,-spin,40,GOLD);
                        boolean hideOwnHead=holder==mc.player && mc.options.getCameraType().isFirstPerson();
                        if (!hideOwnHead) {
                            var headP=base.add(0,holder.getBbHeight()+.92+bob,0).subtract(camera);
                            var crown=new SkyView.Halo(pose,buf,headP);
                            crown.crystal(.32,.56,spin*1.25);
                            crown.band(.66,.055,.42,spin,36,primary);
                            crown.band(.76,.042,-.42,-spin*1.3,36,GOLD);
                            for (int i=0;i<4;i++) crown.diamond(.86,spin+i*Math.PI/2,.24,.09,primary);
                        }
                    }
                }
            }
            for (var station:map.stations()) {
                if (!f.cherry() && !f.access().bank(station.z<0)) continue;
                var p=station.subtract(camera);
                if (p.lengthSqr()>48*48) continue;
                var marker=new SkyView.Halo(pose,buf,p.add(0,.07,0));
                marker.band(1.2,.09,0,spin*.5,48,TEAL);
                marker.band(1.48,.05,0,-spin*.5,48,GOLD);
            }
            // Awakened Sky City: dynamic island rearrangement previews, shuttle stop changes, conduit & statue telegraphs.
            var awaken=SkyAwakeningState.unpack(f.awakening());
            if (awaken.enabled()) {
                boolean north=awaken.northOpen();
                var shiftPhase=awaken.shiftPhase();
                var statueState=awaken.statueState();
                boolean calmed=awaken.calmed();
                var currentPrev=SkyAwakening.preview(f.cherry(),north);
                // Active conduit resonance crystal & wind beacons
                var conduitP=currentPrev.conduit().subtract(camera);
                if (conduitP.lengthSqr()<=84*84) {
                    boolean active=f.action()==Action.STATUE;
                    int ringColor=active ? FLASH : calmed ? TEAL : 0xffc694ff;
                    var halo=new SkyView.Halo(pose,buf,conduitP.add(0,.08,0));
                    halo.band(1.55,.09,0,spin*.8,48,ringColor);
                    halo.band(1.85,.04,0,-spin*.8,48,GOLD);
                    var gem=new SkyView.Halo(pose,buf,conduitP.add(0,1.05+bob,0));
                    gem.crystal(active?.34:.28,active?.62:.52,spin);
                }
                for (var isl : currentPrev.islands()) {
                    var ip=isl.center().subtract(camera);
                    if (ip.lengthSqr()>84*84) continue;
                    if (shiftPhase!=SkyAwakening.ShiftPhase.STABLE) {
                        // Departing island danger outline
                        int warnColor=shiftPhase==SkyAwakening.ShiftPhase.EVACUATING ? DANGER : GOLD;
                        var frame=new SkyView.Halo(pose,buf,ip.add(0,.12,0));
                        frame.strip(-isl.halfX(),isl.halfX(),-isl.halfZ(),-isl.halfZ()+.22,warnColor);
                        frame.strip(-isl.halfX(),isl.halfX(),isl.halfZ()-.22,isl.halfZ(),warnColor);
                        frame.strip(-isl.halfX(),-isl.halfX()+.22,-isl.halfZ(),isl.halfZ(),warnColor);
                        frame.strip(isl.halfX()-.22,isl.halfX(),-isl.halfZ(),isl.halfZ(),warnColor);
                    } else if (isl.windPad()) {
                        var wp=new SkyView.Halo(pose,buf,ip.add(0,.07,0));
                        wp.band(1.15,.075,0,spin*.6,36,TEAL);
                        wp.band(1.42,.04,0,-spin*.6,36,0xffc694ff);
                    }
                }
                // Incoming target island footprints, bridge link connections & shuttle stop previews before moving!
                if (shiftPhase!=SkyAwakening.ShiftPhase.STABLE) {
                    var nextPrev=SkyAwakening.preview(f.cherry(),!north);
                    for (var isl : nextPrev.islands()) {
                        var ip=isl.center().subtract(camera);
                        if (ip.lengthSqr()>112*112) continue;
                        var ghost=new SkyView.Halo(pose,buf,ip.add(0,.10,0));
                        ghost.strip(-isl.halfX(),isl.halfX(),-isl.halfZ(),-isl.halfZ()+.20,TEAL);
                        ghost.strip(-isl.halfX(),isl.halfX(),isl.halfZ()-.20,isl.halfZ(),TEAL);
                        ghost.strip(-isl.halfX(),-isl.halfX()+.20,-isl.halfZ(),isl.halfZ(),TEAL);
                        ghost.strip(isl.halfX()-.20,isl.halfX(),-isl.halfZ(),isl.halfZ(),TEAL);
                        ghost.band(1.35,.07,0,spin,36,GOLD);
                    }
                    for (var link : nextPrev.links()) {
                        var mid=link.start().lerp(link.end(),0.5).subtract(camera);
                        if (mid.lengthSqr()>112*112) continue;
                        for (int step=0;step<=4;step++) {
                            var pt=link.start().lerp(link.end(),step/4.0).subtract(camera);
                            new SkyView.Halo(pose,buf,pt.add(0,.12,0)).band(.48,.055,0,spin,20,step%2==0?TEAL:GOLD);
                        }
                    }
                    for (var stop : nextPrev.stops()) {
                        var sp=stop.subtract(camera);
                        if (sp.lengthSqr()>112*112) continue;
                        var dock=new SkyView.Halo(pose,buf,sp.add(0,.14,0));
                        dock.band(1.75,.095,0,spin*.6,40,GOLD);
                        dock.band(2.15,.045,0,-spin*.6,40,TEAL);
                    }
                }
                // Awakened Giant Statue Dorsal Aura & Judgement Sweep Telegraph Circles
                var activeAnchor=SkyAwakening.statueAnchor(f.cherry(),north).subtract(camera);
                if (activeAnchor.lengthSqr()<=136*136) {
                    int auraColor=statueState==SkyAwakening.StatueState.JUDGEMENT_WARN ? DANGER
                            : calmed ? TEAL : 0xffd6a6ff;
                    var aura=new SkyView.Halo(pose,buf,activeAnchor.add(0,3.2,0));
                    aura.band(4.6,.14,.20,spin*.6,48,auraColor);
                    aura.band(3.2,.08,-.20,-spin*.8,36,GOLD);
                }
                if (statueState==SkyAwakening.StatueState.JUDGEMENT_WARN) {
                    int ticksLeft=Math.max(0,awaken.statueTicks()-age());
                    double rawFill=Math.clamp(1.0-ticksLeft/(double)SkyAwakening.STATUE_WARN,0.12,1.0);
                    double fill=reduced ? Math.ceil(rawFill*4.0)/4.0 : rawFill;
                    for (var zone : SkyAwakening.strikeZones(f.cherry(),north,awaken.statuePattern())) {
                        var zp=zone.subtract(camera);
                        if (zp.lengthSqr()>96*96) continue;
                        var dangerRing=new SkyView.Halo(pose,buf,zp.add(0,.10,0));
                        dangerRing.band(SkyAwakening.STATUE_STRIKE_RADIUS,.11,0,0,64,DANGER);
                        dangerRing.band(SkyAwakening.STATUE_STRIKE_RADIUS*fill,.065,0,spin,48,GOLD);
                        for (int i=0;i<4;i++) dangerRing.diamond(SkyAwakening.STATUE_STRIKE_RADIUS*.92,
                                spin+i*Math.PI/2,.35,.12,DANGER);
                    }
                }
            }
            if (f.phase()==Phase.SEALED && f.tick()>=SkyAccess.CHARGE_TICK) {
                double charge=Math.clamp((f.tick()-SkyAccess.CHARGE_TICK)/(double)(AWAKEN-SkyAccess.CHARGE_TICK),0,1);
                var core=new SkyView.Halo(pose,buf,map.center().add(0,.11,0).subtract(camera));
                core.band(3,.06,0,0,72,TEAL);
                core.arc(3,.14,0,0,72,(int)(72*charge),GOLD);
            }
            if (f.phase()==Phase.RINGS) {
                int[] counts={f.west(),f.east(),f.north()};
                for (int i=0;i<3;i++) if (counts[i]>0) {
                    var p=map.anchors().get(i).subtract(camera);
                    boolean active=f.action()==Action.values()[Action.WEST.ordinal()+i];
                    var ring=new SkyView.Halo(pose,buf,p.add(0,.055,0));
                    ring.band(1.45,.085,0,spin,64,active?FLASH:GOLD);
                    ring.band(1.68,.035,0,-spin,64,TEAL);
                    var gem=new SkyView.Halo(pose,buf,p.add(0,.94+bob,0));
                    gem.crystal(active?.37:.32,active?.64:.57,spin+.22);
                    for (int j=0;j<counts[i];j++) {
                        var crown=new SkyView.Halo(pose,buf,p.add(0,.34+.19*j,0));
                        crown.band(.59+.06*j,.042,.12,spin*(j%2==0?1:-1),48,GOLD);
                    }
                }
            }
            if (f.access()==SkyAccess.TEMPLE) for (int i=0;i<map.stones().size();i++) {
                var p=map.stones().get(i).subtract(camera);
                if (p.lengthSqr()>48*48) continue;
                var stone=new SkyView.Halo(pose,buf,p.add(0,.06,0));
                int color=(f.stones()&1<<i)!=0 ? TEAL : (f.lit()&1<<i)!=0 ? GOLD : 0xffa5bdd5;
                stone.band(1.2,.06,0,spin*.6,32,color);
                stone.diamond(.65,spin*.5,.45,.24,color);
                stone.diamond(.65,spin*.5+Math.PI,.45,.24,color);
            }
            if (f.opened()) for (var gate:java.util.List.of(map.gate(),map.court())) {
                var p=gate.subtract(camera);
                new SkyView.Halo(pose,buf,p.add(0,.08,0)).band(1.35,.09,0,spin,40,TEAL);
            }
            var origin=map.center().subtract(camera).add(0,.06,0);
            if (f.phase()==Phase.WARDEN) {
                boolean active=f.action()==Action.WARDEN;
                var weak=new SkyView.Halo(pose,buf,origin.add(0,1.18+bob,0));
                weak.crystal(active?.70:.64,active?1.22:1.12,spin+.25);
                weak.band(1.12,.08,.35,spin,40,active?FLASH:GOLD);
            }
            if (f.phase()==Phase.CORE) {
                new SkyView.Halo(pose,buf,origin).band(3,.09,0,spin*.4,64,TEAL);
                var gem=new SkyView.Halo(pose,buf,origin.add(0,1.15+bob,0));
                gem.crystal(.51,.85,spin+.18);
                gem.band(.87,.045,.46,spin,64,GOLD);
                gem.band(.96,.026,-.46,-spin,64,GOLD);
            }
            if (f.phase()==Phase.WARNING || f.phase()==Phase.FORTRESS) {
                var site=Site.values()[f.site()];
                int color=f.phase()==Phase.WARNING || nextBeam(f.remaining())>=0 ? DANGER : TEAL;
                for (var p:java.util.List.of(map.site(site),map.deck(site))) {
                    var ring=new SkyView.Halo(pose,buf,p.subtract(camera).add(0,.10,0));
                    ring.band(6,.12,0,spin*.3,80,color);
                    ring.band(3,.05,0,-spin*.4,64,GOLD);
                    if (f.phase()==Phase.FORTRESS) {
                        boolean active=f.action()==Action.COUNTER;
                        var power=new SkyView.Halo(pose,buf,p.subtract(camera).add(0,.85+bob,0));
                        power.crystal(active?.50:.44,active?.90:.82,spin+.22);
                        power.band(.89,.06,.2,spin,36,active?FLASH:(f.friendly()?TEAL:DANGER));
                    }
                }
            }
            // Crystal hit / activation expanding 3D shockwave pulses (12 ticks).
            for (var pulse : pulses) {
                double age=(now-pulse.startTick())+partial;
                if (age<0 || age>12) continue;
                double t=reduced ? .55 : age/12.0;
                var pp=pulse.pos().subtract(camera);
                if (pp.lengthSqr()>96*96) continue;
                double rad=.42+t*(pulse.maxRadius()-.42);
                double w=Math.max(.025,.16*(1-t));
                if (reduced) {
                    new SkyView.Halo(pose,buf,pp).band(rad,.08,0,0,36,pulse.color());
                    continue;
                }
                int ringColor=t<.28 ? FLASH : pulse.color();
                var wave=new SkyView.Halo(pose,buf,pp);
                wave.band(rad,w,0,spin*1.5,36,ringColor);
                wave.band(rad*.72,w*.7,.35,-spin*1.5,28,pulse.color());
                for (int i=0;i<4;i++)
                    wave.diamond(rad*.92,spin+i*Math.PI/2,.28*(1-t),.11*(1-t*.5),ringColor);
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

    /** Client-side ambient & warning particles for Awakened Sky City, respecting reducedMotion & quality settings. */
    public static void tickClient(Minecraft client) {
        if (client.level == null || client.isPaused()) return;
        if (LobbyClient.reducedMotion() || Option.FLASH_LIMIT.on() || Option.EFFECTS.value() == 0) return;
        var f = current();
        if (f == null || client.level.getGameTime() % 10 != 0) return;
        var awaken = SkyAwakeningState.unpack(f.awakening());
        if (!awaken.enabled()) return;
        var rng = client.level.getRandom();
        var activePrev = SkyAwakening.preview(f.cherry(), awaken.northOpen());
        ParticleOptions islandPt = awaken.shiftPhase() == SkyAwakening.ShiftPhase.EVACUATING ? ParticleTypes.FLAME
                : awaken.shiftPhase() == SkyAwakening.ShiftPhase.WARNING ? ParticleTypes.WAX_ON : ParticleTypes.END_ROD;
        for (var isl : activePrev.islands()) {
            spawnSpread(client.level, islandPt, isl.center().add(0, 0.25, 0), 4, 0.7, 0.15, rng);
        }
        if (awaken.shiftPhase() != SkyAwakening.ShiftPhase.STABLE) {
            var nextPrev = SkyAwakening.preview(f.cherry(), !awaken.northOpen());
            for (var isl : nextPrev.islands()) {
                spawnSpread(client.level, ParticleTypes.WAX_ON, isl.center().add(0, 0.3, 0), 3, 0.9, 0.15, rng);
            }
        }
        ParticleOptions conduitPt = awaken.calmed() ? ParticleTypes.HAPPY_VILLAGER : ParticleTypes.ENCHANT;
        spawnSpread(client.level, conduitPt, activePrev.conduit().add(0, 0.9, 0), 4, 0.45, 0.4, rng);
        if (awaken.statueState() == SkyAwakening.StatueState.JUDGEMENT_WARN) {
            for (var zone : SkyAwakening.strikeZones(f.cherry(), awaken.northOpen(), awaken.statuePattern())) {
                spawnSpread(client.level, ParticleTypes.FLAME, zone.add(0, 0.2, 0), 6, 1.3, 0.1, rng);
            }
        }
    }

    private static void spawnSpread(ClientLevel level, ParticleOptions type, Vec3 at, int count,
                                    double spreadXZ, double spreadY, net.minecraft.util.RandomSource rng) {
        for (int i = 0; i < count; i++) {
            double x = at.x + (rng.nextDouble() - 0.5) * 2.0 * spreadXZ;
            double y = at.y + (rng.nextDouble() - 0.5) * 2.0 * spreadY;
            double z = at.z + (rng.nextDouble() - 0.5) * 2.0 * spreadXZ;
            level.addParticle(type, x, y, z, 0, 0.02, 0);
        }
    }
}
