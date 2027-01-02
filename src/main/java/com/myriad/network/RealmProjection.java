package com.myriad.network;

import com.myriad.game.realm.SkyApproach;
import com.myriad.game.realm.SkyAccess;
import com.myriad.game.realm.SkyAwakening;
import com.myriad.game.realm.SkyAwakeningState;
import com.myriad.game.realm.SkyEncounter;
import com.myriad.game.realm.SkyGarden;
import com.myriad.game.realm.SkyShuttle;
import com.myriad.game.realm.worlds.RealmScene.Hint;
import com.myriad.network.payload.RealmFramePayload.Transit;
import com.myriad.network.payload.SkyBattlePayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;

/** Logical floor and unsmoothed world points. No client geometry, path search or chunk access. */
public record RealmProjection(List<Pin> pins,List<Span> spans) {
    public enum Floor { GROUND, SKY }
    public enum Mark { ENTRY, BLOCKED, PLATFORM, OBJECTIVE, DANGER, HINT }
    public record Pin(Vec3 point,Floor floor,Mark mark) {}
    public record Span(Vec3 start,Vec3 end,boolean ferry) {}
    private record Approach(Vec3 landing,Vec3 inner,Vec3 outer) {}
    private static final List<Approach> APPROACHES=approaches();

    private static List<Approach> approaches() {
        var ramps=new ArrayList<Approach>();
        for (boolean north:new boolean[]{true,false}) for (boolean west:new boolean[]{true,false}) {
            var ramp=new SkyApproach(north,west);
            ramps.add(new Approach(ramp.landing(),ramp.ground(SkyApproach.Entry.INNER),ramp.ground(SkyApproach.Entry.OUTER)));
        }
        return List.copyOf(ramps);
    }

    public RealmProjection {
        pins=List.copyOf(pins);
        spans=List.copyOf(spans);
    }

    public static RealmProjection of(SkyBattlePayload sky,Hint hint,Transit transit) {
        if (hint!=null) return new RealmProjection(List.of(new Pin(hint.point(),Floor.SKY,Mark.HINT)),List.of());
        var pins=new ArrayList<Pin>();
        var spans=new ArrayList<Span>();
        var layout=SkyEncounter.layout(sky.cherry());
        var access=sky.access();
        if (sky.cherry()) {
            for (int side:new int[]{-1,1}) {
                var path=SkyGarden.route(side);
                pins.add(new Pin(path.getFirst(),Floor.GROUND,Mark.ENTRY));
                for (int i=1;i<path.size();i++) {
                    var end=path.get(i);
                    if (i>3 && !access.outer()) break;
                    if (access==SkyAccess.OUTER && end.z>38) {
                        spans.add(new Span(path.get(i-1),new Vec3(end.x,end.y,37.5),false));
                        break;
                    }
                    spans.add(new Span(path.get(i-1),end,false));
                }
            }
            if (transit!=null) {
                var shipState=SkyShuttle.unpackState(transit.northState());
                if (shipState!=SkyShuttle.State.CRASHED) {
                    var mark=shipState==SkyShuttle.State.FALLING ? Mark.DANGER : Mark.PLATFORM;
                    pins.add(new Pin(new Vec3(transit.north(),103,34.5),Floor.SKY,mark));
                    spans.add(new Span(new Vec3(-3.5,103,34.5),new Vec3(33.5,103,34.5),true));
                }
            }
        } else if (!access.outer()) {
            for (var ramp:APPROACHES) if (access.bank(ramp.landing.z<0))
                for (var foot:List.of(ramp.inner,ramp.outer)) {
                    pins.add(new Pin(foot,Floor.GROUND,Mark.ENTRY));
                    spans.add(new Span(foot,ramp.landing,false));
                }
        } else if (transit!=null) {
            int bit=1;
            for (var ramp:APPROACHES) {
                for (var foot:List.of(ramp.inner,ramp.outer)) {
                    boolean enabled=(transit.open()&bit)!=0;
                    pins.add(new Pin(foot,Floor.GROUND,enabled?Mark.ENTRY:Mark.BLOCKED));
                    if (enabled) spans.add(new Span(foot,ramp.landing,false));
                    bit<<=1;
                }
                var turn=new Vec3(ramp.landing.x,layout.center().y,layout.center().z);
                spans.add(new Span(ramp.landing,turn,false));
                if (access==SkyAccess.TEMPLE) spans.add(new Span(turn,layout.center(),false));
            }
            for (boolean north:new boolean[]{true,false}) {
                double z=north?-17.5:18.5;
                int packed=north ? transit.northState() : transit.southState();
                var shipState=SkyShuttle.unpackState(packed);
                if (shipState==SkyShuttle.State.CRASHED) {
                    pins.add(new Pin(new Vec3(.5,81,z),Floor.GROUND,Mark.DANGER));
                } else {
                    var mark=shipState==SkyShuttle.State.FALLING ? Mark.DANGER : Mark.PLATFORM;
                    pins.add(new Pin(new Vec3(north ? transit.north() : transit.south(),99,z),Floor.SKY,mark));
                    if (shipState==SkyShuttle.State.FALLING)
                        pins.add(new Pin(new Vec3(.5,81,z),Floor.GROUND,Mark.DANGER));
                    spans.add(new Span(new Vec3(-24.5,99,z),new Vec3(25.5,99,z),true));
                }
            }
        }
        for (var point:layout.stations()) if (sky.cherry() || access.bank(point.z<0))
            pins.add(new Pin(point,Floor.SKY,Mark.ENTRY));
        if (access!=SkyAccess.TEMPLE) return new RealmProjection(pins,spans);
        for (int i=0;i<layout.stones().size();i++) if ((sky.lit()&1<<i)==0)
            pins.add(new Pin(layout.stones().get(i),Floor.SKY,Mark.OBJECTIVE));
        pins.add(new Pin(layout.center(),Floor.SKY,sky.attack()>=0?Mark.DANGER:Mark.OBJECTIVE));
        for (var lever:com.myriad.game.realm.SkyCourt.Lever.values())
            if ((sky.permits()&lever.bit())!=0 || lever==com.myriad.game.realm.SkyCourt.Lever.WIND
                    && sky.windUntil()>sky.tick()) pins.add(new Pin(lever.at(layout),Floor.SKY,Mark.ENTRY));
        if (sky.opened()) pins.add(new Pin(layout.gate(),Floor.SKY,Mark.ENTRY));
        if (sky.phase()==SkyEncounter.Phase.HELD && sky.carrier())
            for (var site:SkyEncounter.Site.values()) pins.add(new Pin(layout.site(site),Floor.GROUND,Mark.OBJECTIVE));
        if (sky.phase()==SkyEncounter.Phase.WARNING || sky.phase()==SkyEncounter.Phase.FORTRESS) {
            var site=SkyEncounter.Site.values()[sky.site()];
            var mark=sky.phase()==SkyEncounter.Phase.WARNING || !sky.friendly() && sky.remaining()>=320
                    ? Mark.DANGER : Mark.OBJECTIVE;
            pins.add(new Pin(layout.site(site),Floor.GROUND,mark));
            pins.add(new Pin(layout.deck(site),Floor.SKY,mark));
        }
        // Awakened Sky City: project active satellite cluster, incoming rearrangement & stop previews, and statue zones.
        var awaken=SkyAwakeningState.unpack(sky.awakening());
        if (awaken.enabled()) {
            boolean north=awaken.northOpen();
            var shiftPhase=awaken.shiftPhase();
            var activePrev=SkyAwakening.preview(sky.cherry(),north);
            for (var link : activePrev.links()) spans.add(new Span(link.start(),link.end(),false));
            pins.add(new Pin(activePrev.conduit(),Floor.SKY,
                    shiftPhase!=SkyAwakening.ShiftPhase.STABLE ? Mark.DANGER : Mark.OBJECTIVE));
            if (shiftPhase!=SkyAwakening.ShiftPhase.STABLE) {
                var incoming=SkyAwakening.preview(sky.cherry(),!north);
                for (var link : incoming.links()) spans.add(new Span(link.start(),link.end(),true));
                for (var isl : incoming.islands()) pins.add(new Pin(isl.center(),Floor.SKY,Mark.ENTRY));
                for (var stop : incoming.stops()) pins.add(new Pin(stop,Floor.SKY,Mark.ENTRY));
                for (var isl : activePrev.islands()) pins.add(new Pin(isl.center(),Floor.SKY,Mark.DANGER));
            }
            if (awaken.statueState()==SkyAwakening.StatueState.JUDGEMENT_WARN) {
                for (var zone : SkyAwakening.strikeZones(sky.cherry(),north,awaken.statuePattern()))
                    pins.add(new Pin(zone,Floor.SKY,Mark.DANGER));
            }
        }
        return new RealmProjection(pins,spans);
    }

    /** A ferry may travel between press and release. Its lane, not the old X coordinate,
     * identifies it within one uninterrupted sky view. All other points must still exist. */
    public Pin resolve(Pin pressed,Floor floor) {
        if (pressed==null || pressed.floor()!=floor || pressed.mark()==Mark.BLOCKED) return null;
        if (pressed.mark()!=Mark.PLATFORM) return pins.contains(pressed) ? pressed : null;
        for (var current:pins) if (current.mark()==Mark.PLATFORM && current.floor()==floor
                && current.point().z==pressed.point().z && current.point().y==pressed.point().y) return current;
        return null;
    }

    /** Locate an actual point on the selected floor. A collapsed route remains explicitly unselectable. */
    public Pin nearest(MinimapProjection projection,double u,double v,Floor floor) {
        var at=projection.unproject(u,v);
        if (at==null) return null;
        double nearest=2.25;
        Pin hit=null;
        for (var pin:pins) {
            if (pin.floor!=floor) continue;
            double dx=at[0]-pin.point.x,dz=at[1]-pin.point.z;
            double d=dx*dx+dz*dz;
            if (d<=nearest) {
                nearest=d;
                hit=pin;
            }
        }
        return hit;
    }
}
