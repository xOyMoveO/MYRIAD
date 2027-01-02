package com.myriad.client.render;

import com.myriad.MyriadClient;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import com.mojang.math.Axis;
import com.myriad.client.state.MinimapClientState;
import com.myriad.game.arena.CloudforgeLayout;
import com.myriad.network.Packets;
import com.myriad.network.payload.CloudforgePayload;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import static com.myriad.game.arena.CloudforgeEvents.*;

/** Client presentation only. No entity lookup, target selection or extrapolation from a lantern print. */
public final class CloudforgeOverlay {
    private CloudforgeOverlay() {}
    private static CloudforgePayload frame;
    private static ClientLevel level;
    private static long received, seq;
    private static boolean held;
    private static final int GOLD=0xffffd483, JADE=0xff83f5e7;
    private static final String[] CARDS={"north_supply","south_supply","north_lamp","south_lamp"};
    private static final Identifier GATE_CLOSED = Identifier.fromNamespaceAndPath("myriad", "minimap/event_gate_closed");
    private static final Identifier GATE_OPEN = Identifier.fromNamespaceAndPath("myriad", "minimap/event_gate_open");
    private static final Identifier SUPPLY_ICON = Identifier.fromNamespaceAndPath("myriad", "minimap/event_supply");
    private static final Identifier LAMP_ICON = Identifier.fromNamespaceAndPath("myriad", "minimap/event_lamp");
    private static final Identifier PRINT_ICON = Identifier.fromNamespaceAndPath("myriad", "minimap/event_sky_danger");

    private static CherryRiftAnimation gate, seal, supply, lantern, pod, beacon;

    static void reload(net.minecraft.server.packs.resources.ResourceManager resources) {
        SkyView.reload(resources);
        gate=CherryRiftAnimation.load(resources,"cloudforge_gate");
        seal=CherryRiftAnimation.load(resources,"cloudforge_seal");
        pod=CherryRiftAnimation.load(resources,"cloudforge_sky_pod");
        beacon=CherryRiftAnimation.load(resources,"cloudforge_sky_beacon");
        supply=CherryRiftAnimation.load(resources,"cloudforge_supply");
        lantern=CherryRiftAnimation.load(resources,"cloudforge_lamp");
    }

    private static void submit(LevelRenderContext context, CherryRiftAnimation model, Vec3 position, float scale,
                               boolean reverse, float action, float clock) {
        if (model==null) return;
        var mc=Minecraft.getInstance();
        var pose=context.poseStack();
        var parts=model.prepare(mc.getItemModelResolver(),mc.player,new ItemStackRenderState[0]);
        var relative=position.subtract(context.levelState().cameraRenderState.pos);
        pose.pushPose();
        try {
            pose.translate(relative.x,relative.y,relative.z);
            pose.scale(scale,scale,scale);
            // The CF-1 approach is east/west. Keep both wings and the split cargo lid
            // visible along the road while the moving scanner noses from side to side.
            if (model==pod || model==beacon) {
                float sweep=model==beacon ? .23f*(float)Math.sin(clock*.038f) : 0;
                pose.rotate(Axis.YP,1.19f+sweep);
            }
            if (reverse) pose.rotate(Axis.YP,(float)Math.PI);
            model.submit(action<0?model.move:model.attack,action<0?clock%model.move.duration():action,
                    parts,pose,context.submitNodeCollector(),0x00f000f0,OverlayTexture.NO_OVERLAY,0);
        } finally { pose.popPose(); }
    }

    public static void receive(CloudforgePayload p) {
        var mc=Minecraft.getInstance();
        if (mc.level==null || frame!=null && frame.match().equals(p.match()) && frame.tick()>p.tick()) return;
        frame=p;
        level=mc.level;
        received=level.getGameTime();
    }

    private static long time() {
        return frame.tick()+Math.min(5,Math.max(0,level.getGameTime()-received));
    }

    private static boolean active() {
        var mc=Minecraft.getInstance();
        var backdrop=MinimapClientState.backdrop();
        return frame!=null && level==mc.level && mc.player!=null && level.getGameTime()-received<=12
                && mc.getCameraEntity()==mc.player && !mc.player.isSpectator() && backdrop!=null
                && backdrop.getPath().endsWith("cloudforge_3v3_v1");
    }

    static boolean conflict(Minecraft mc) {
        var key=MyriadClient.KEY_BATTLEFIELD;
        if (key.isUnbound()) return true;
        for (var other : mc.options.keyMappings) if (other!=key
                && KeyMappingHelper.getBoundKeyOf(other).equals(KeyMappingHelper.getBoundKeyOf(key))) return true;
        return false;
    }

    public static void tick(Minecraft mc) {
        if (level!=mc.level || mc.player==null) { level=null; frame=null; }
        var key=MyriadClient.KEY_BATTLEFIELD;
        boolean pressed=false;
        while (key.consumeClick()) pressed=true;
        if (pressed && !held && mc.gui.screen()==null && !conflict(mc)
                && !com.myriad.client.input.TacticalMapInput.isOpen()
                && !SkyBattleView.interact() && active() && frame.near()>=0)
            Packets.sendToServer(new CloudforgePayload.Request(frame.match(),frame.round(),frame.near(),frame.progress()<0,++seq));
        held=key.isDown();
    }

    private static Component text(String key,Object... args) { return Component.translatable("cloudforge."+key,args); }
    private static String seconds(long ticks) { return Math.max(0,Math.ceilDiv(ticks,20))+"s"; }

    static boolean skyActive() {
        var sky=SkyBattleView.current();
        return sky!=null && !sky.cherry() && sky.tick()>=com.myriad.game.realm.SkyAccess.FIRST_TICK
                && sky.phase()!=com.myriad.game.realm.SkyEncounter.Phase.FINISHED;
    }

    static int openGates() { return active()?frame.gates():0; }

    private static Component card(int index) {
        return text((skyActive() ? "sky_" : "")+CARDS[index]);
    }

    private static Component notice(long t) {
        if (frame.scanned()) return text("scanned");
        if (frame.near()>=0) {
            var key=MyriadClient.KEY_BATTLEFIELD;
            if (conflict(Minecraft.getInstance())) return text("conflict");
            if (frame.progress()>=0) return text(frame.contested()?"pause":"reading",frame.progress(),key.getTranslatedKeyMessage());
            return text("interact",key.getTranslatedKeyMessage());
        }
        long end=t<FIRST_OPEN?FIRST_OPEN:SECOND_OPEN;
        if (t>=end-NOTICE && t<end && frame.first()!=0) {
            int side=end==FIRST_OPEN?frame.first():3-frame.first();
            return text(side==1?"north_gate":"south_gate",seconds(end-t));
        }
        long age=t-start(frame.round());
        if (frame.card()>=0 && age<(frame.card()<2?WINDOW:LANTERN)) {
            long left=age<0?-age:(frame.card()<2?WINDOW:LANTERN)-age;
            return text(age<0?"soon":"live",card(frame.card()),seconds(left));
        }
        for (int i=0;i<5;i++) {
            int left=(frame.objectives()>>(5*i))&31;
            if (left>0) return text((skyActive() && i<2 ? "sky_" : "")+"objective"+i,left);
        }
        return frame.forged()==0?null:text("wave"+frame.forged());
    }

    public static boolean interacting() { return active() && frame.near() >= 0; }

    public static void hud(GuiGraphicsExtractor g) {
        if (!active()) return;
        long t=time();
        var message=notice(t);
        if (message==null) return;
        var font=Minecraft.getInstance().font;
        int x=g.guiWidth()/2, y=Math.max(38,g.guiHeight()/6), w=font.width(message)/2+7;
        g.fill(x-w,y-4,x+w,y+12,0xce081622);
        g.centeredText(font,message,x,y,frame.contested()?GOLD:JADE);
        if (frame.near()>=0) {
            int left=(int)(start(frame.round())+WINDOW-t);
            if (frame.progress()>=0) g.fill(x-w,y+10,x-w+2*w*frame.progress()/CHANNEL,y+12,GOLD);
            g.centeredText(font,seconds(left),x,y+15,GOLD);
        }
    }

    private static void markSprite(GuiGraphicsExtractor g, MinimapOverlay.Area area, MapLayout layout,
                                   double x, double z, Identifier icon, int size, int tint, int fallbackColor,
                                   boolean solid, int r) {
        var p = area.view().project(area.projection(), x, z);
        if (p == null) return;
        var pixel = layout.pixel(p);
        int u = pixel.x(), v = pixel.y();
        if (MinimapOverlay.sprite(g, icon, u, v, size, tint)) return;
        g.fill(u-r-1,v-r-1,u+r+2,v+r+2,0xff152532);
        g.fill(u-r,v-r,u+r+1,v+r+1,fallbackColor);
        if (!solid) g.fill(u-r+1,v-r+1,u+r,v+r,0xff152532);
    }

    static void map(GuiGraphicsExtractor g,MinimapOverlay.Area area,MapLayout layout,boolean compact) {
        if (!active()) return;
        int r=compact?2:3;
        int gateSize = compact ? 9 : 11;
        int eventSize = compact ? 10 : 12;
        for (int i=0;i<4;i++) {
            var gate=CloudforgeLayout.GATES.get(i);
            boolean closed=(frame.gates()&(1<<(i/2)))==0;
            markSprite(g,area,layout,gate.getX()+.5,gate.getZ()+.5,closed?GATE_CLOSED:GATE_OPEN,
                    gateSize,0xFFFFFFFF,closed?GOLD:JADE,closed,r);
        }
        long t=time(), age=t-start(frame.round());
        if (frame.card()>=0 && age<(frame.card()<2?WINDOW:LANTERN)) {
            int tint = age >= 0 ? 0xFFFFFFFF : 0xB8FFFFFF;
            for (int i=0;i<2;i++) {
                int index=(frame.card()&1)*2+i;
                var pos=frame.card()<2?Vec3.atCenterOf(CloudforgeLayout.SUPPLY.get(index)):CloudforgeLayout.lamp(index,age);
                markSprite(g,area,layout,pos.x,pos.z,frame.card()<2?SUPPLY_ICON:LAMP_ICON,
                        eventSize,tint,frame.card()<2?GOLD:JADE,age>=0,r+1);
            }
        }
        for (var p : frame.prints()) if (t<p.until())
            markSprite(g,area,layout,p.x(),p.z(),PRINT_ICON,eventSize,0xFFFFFFFF,0xffff946b,false,r+1);
        if (!compact && frame.round()>=0) {
            var deck=Component.empty().append(text("deck"));
            if (frame.remaining()==0) deck.append(text("empty"));
            for (int i=0;i<4;i++) if ((frame.remaining()&(1<<i))!=0) deck.append("  ").append(card(i));
            g.centeredText(Minecraft.getInstance().font,deck,g.guiWidth()/2,area.view().bottom()-12,GOLD);
        }
    }

    public static void collect(LevelRenderContext context) {
        if (!active()) return;
        var camera=context.levelState().cameraRenderState.pos;
        if (camera==null) return;
        long t=time(), age=t-start(frame.round());
        float partial=context.levelState().worldPartialTicks;
        for (int i=0;i<4;i++) {
            var p=CloudforgeLayout.GATES.get(i);
            long since=t-(frame.first()==1+i/2?FIRST_OPEN:SECOND_OPEN);
            if ((frame.gates() & 1<<(i/2))!=0 && since>=8) continue;
            for (int face : new int[]{-1,1}) {
                var center=Vec3.atCenterOf(p).add(0,1,face*1.57);
                if (camera.distanceToSqr(center)>48*48 || (camera.z-center.z)*face<0) continue;
                submit(context,gate,center,5.5f,face<0,since<0?-1:Math.min(7,since+partial),t+partial);
                if (since<0) submit(context,seal,center.add(0,0,face*.06),5.5f,face<0,
                        since>=-12 ? since+12+partial : -1,t+partial);
            }
        }
        long opening=t<FIRST_OPEN?FIRST_OPEN:SECOND_OPEN;
        if (frame.first()!=0 && t>=opening-NOTICE && t<opening) {
            int side=opening==FIRST_OPEN?frame.first():3-frame.first();
            for (int i=2*side-2;i<2*side;i++) {
                var gate=CloudforgeLayout.GATES.get(i);
                for (int face : new int[]{-1,1}) {
                    var c=Vec3.atCenterOf(gate).add(0,1,face*1.53);
                    Vec3[] ring=new Vec3[48];
                    for (int k=0;k<48;k++) if (k%12!=0)
                        ring[k]=c.add(Math.cos(k*Math.TAU/48)*1.22,Math.sin(k*Math.TAU/48)*1.22,0);
                    TacticalPlacementPreview.submitGroundRingLines(context.poseStack(),context.submitNodeCollector(),camera,ring,GOLD,3);
                }
            }
        }
        if (frame.card()<0 || age>=(frame.card()<2?WINDOW:LANTERN)) return;
        boolean lamp=frame.card()>=2;
        int base=(frame.card()&1)*2;
        for (int i=base;i<base+2;i++) {
            var c=lamp?CloudforgeLayout.lamp(i,age+context.levelState().worldPartialTicks)
                    :Vec3.atBottomCenterOf(CloudforgeLayout.SUPPLY.get(i));
            if (c.distanceToSqr(camera)>48*48) continue;
            if (!lamp && age>=0 && (frame.visible()&(1<<i))==0) continue;
            long pulse=age<0?0:Math.ceilDiv(age,PULSE)*PULSE;
            if (!lamp || pulse-age<=40 || age>=0 && age%PULSE<6) {
                if (age>=0 && age%PULSE<6) pulse=age-age%PULSE;
                var ring=TacticalPlacementPreview.sampleGroundRing(level,lamp?CloudforgeLayout.lamp(i,pulse):c,
                        lamp?16:2,lamp?128:48,.06);
                for (int k=0;k<ring.length;k+=8) ring[k]=null;
                TacticalPlacementPreview.submitGroundRingLines(context.poseStack(),context.submitNodeCollector(),camera,
                        ring,lamp?JADE:GOLD,2.5f);
            }
            if (age<0) continue;
            float action=lamp ? (age%PULSE<12 ? age%PULSE+partial : -1)
                    : i==frame.near() && frame.progress()>=88 ? Math.min(11,frame.progress()-88+partial) : -1;
            // Keep the original card, fog bit, pickup radius, scan path and clock.
            boolean sky=skyActive();
            var model=sky ? (lamp?beacon:pod) : (lamp?lantern:supply);
            boolean reduced=sky && (com.myriad.client.LobbyClient.reducedMotion()
                    || com.myriad.client.state.ClientPreferences.Option.FLASH_LIMIT.on());
            submit(context,model,c.add(0,lamp?2.6:.525,0),sky?1.52f:1.25f,false,
                    reduced?-1:action,reduced?0:t+partial);
            if (sky) SkyEffects.event(context,c.subtract(camera),lamp,age,partial,reduced);
        }
    }
}
