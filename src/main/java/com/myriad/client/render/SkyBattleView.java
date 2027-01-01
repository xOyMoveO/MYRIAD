package com.myriad.client.render;

import com.myriad.MyriadClient;
import com.myriad.game.realm.SkyEncounter;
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
    private static SkyBattlePayload latest;
    private static ClientLevel level;
    private static long received;
    private static final int GOLD=0xffffd580, TEAL=0xff78f3ea, DANGER=0xffff7450;

    public static void receive(SkyBattlePayload next) {
        var mc=Minecraft.getInstance();
        if (mc.level==null || latest!=null && latest.session().equals(next.session()) && latest.tick()>=next.tick()) return;
        latest=next;
        level=mc.level;
        received=level.getGameTime();
    }

    public static SkyBattlePayload current() {
        var mc=Minecraft.getInstance();
        if (level!=mc.level || mc.player==null || level==null || level.getGameTime()-received>12) {
            level=null;
            latest=null;
            return null;
        }
        return mc.getCameraEntity()==mc.player && !mc.player.isSpectator() ? latest : null;
    }

    static boolean interact() {
        var f=current();
        if (f==null || f.action()==Action.NONE) return false;
        Packets.sendToServer(new SkyBattlePayload.SkyAction(f.session(),f.tick(),f.action()));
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

    static boolean hud(GuiGraphicsExtractor g) {
        var f=current();
        if (f==null) return false;
        var mc=Minecraft.getInstance();
        int beam=nextBeam(f.remaining());
        var line=switch (f.phase()) {
            case RINGS -> label(f.phase(),f.west(),f.east(),f.north());
            case WARDEN -> f.attack()>=0 ? label(Attack.values()[f.attack()],f.impact())
                    : Component.translatable("realmfall.sky.health",f.health());
            case CORE -> label(f.phase(),f.progress()*100/60);
            case HELD -> label(f.phase(),Math.ceilDiv(f.remaining(),20));
            case WARNING -> label(f.phase(),label(Site.values()[f.site()]),Math.ceilDiv(f.remaining(),20));
            case FORTRESS -> beam>=0 ? Component.translatable("realmfall.sky.pulse",label(Site.values()[f.site()]),beam)
                    : label(f.phase(),f.power(),Math.ceilDiv(f.remaining(),20));
            default -> null;
        };
        if (f.action()==Action.RISE || f.action()==Action.GLIDE || f.action()==Action.FOLD)
            line=Component.translatable("realmfall.sky.wind");
        if (line==null) return false;
        if (f.action()!=Action.NONE) {
            var key=MyriadClient.KEY_BATTLEFIELD;
            line=line.copy().append("    ").append(CloudforgeOverlay.conflict(mc)
                    ? Component.translatable("cloudforge.conflict")
                    : Component.translatable("realmfall.sky.key",key.getTranslatedKeyMessage(),label(f.action())));
        }
        int x=g.guiWidth()/2, y=18, half=mc.font.width(line)/2+7;
        g.fill(x-half,y-4,x+half,y+12,0xeb0a1b2c);
        int color=f.attack()>=0 || f.phase()==Phase.WARNING || f.phase()==Phase.FORTRESS && beam>=0 ? DANGER : GOLD;
        g.fill(x-half,y+11,x+half,y+12,color);
        if (f.progress()>0) g.fill(x-half,y+10,x-half+2*half*f.progress()/60,y+12,TEAL);
        g.centeredText(mc.font,line,x,y,0xfffdf3db);
        return true;
    }

    static void collect(LevelRenderContext context, Vec3 camera, SkyBattlePayload f) {
        if (f==null) return;
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(),RenderTypes.debugQuads(),(pose,buf)->{
            for (var station:com.myriad.game.realm.SkyWind.STATIONS) {
                var p=station.subtract(camera);
                if (p.lengthSqr()>48*48) continue;
                var marker=new SkyView.Halo(pose,buf,p.add(0,.07,0));
                marker.band(1.2,.09,0,0,48,TEAL);
                marker.band(1.48,.05,0,0,48,GOLD);
            }
            if (f.phase()==Phase.RINGS) {
                int[] counts={f.west(),f.east(),f.north()};
                for (int i=0;i<3;i++) if (counts[i]>0) {
                    var p=ANCHORS.get(i).subtract(camera);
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
            var origin=CENTER.subtract(camera).add(0,.06,0);
            if (f.phase()==Phase.CORE) {
                new SkyView.Halo(pose,buf,origin).band(3,.09,0,0,64,TEAL);
                var gem=new SkyView.Halo(pose,buf,origin.add(0,1.15,0));
                gem.crystal(.51,.85,.18);
                gem.band(.87,.045,.46,0,64,GOLD);
                gem.band(.96,.026,-.46,0,64,GOLD);
            }
            if (f.phase()==Phase.WARNING || f.phase()==Phase.FORTRESS) {
                var center=Site.values()[f.site()].center.subtract(camera);
                int color=f.phase()==Phase.WARNING || nextBeam(f.remaining())>=0 ? DANGER : TEAL;
                for (double h:new double[]{.1,23}) {
                    var ring=new SkyView.Halo(pose,buf,center.add(0,h,0));
                    ring.band(6,.12,0,0,80,color);
                    ring.band(3,.05,0,0,64,GOLD);
                }
            }
            if (f.attack()<0) return;
            var ring=new SkyView.Halo(pose,buf,origin);
            switch (SkyEncounter.Attack.values()[f.attack()]) {
                case SWEEP -> {
                    ring.arc(5,.11,0,0,96,48,DANGER);
                    ring.strip(-5,5,-.09,.09,DANGER);
                }
                case BEAM -> {
                    for (double x:new double[]{-1.25,1.25}) ring.strip(x-.08,x+.08,-9,9,DANGER);
                    for (double z:new double[]{-9,9}) ring.strip(-1.25,1.25,z-.08,z+.08,DANGER);
                }
                case PRESSURE -> {
                    ring.band(PRESSURE_RADIUS,.105,0,0,96,DANGER);
                    ring.band(PRESSURE_RADIUS*.5,.055,0,0,64,DANGER);
                    for (int i=0;i<4;i++) ring.diamond(.7,i*Math.PI/2,.45,.14,DANGER);
                }
                case SHOCK -> {
                    ring.band(4,.09,0,0,96,DANGER);
                    ring.band(6,.09,0,0,96,DANGER);
                }
            }
        });
    }
}
