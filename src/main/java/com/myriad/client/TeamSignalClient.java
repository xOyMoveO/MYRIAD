package com.myriad.client;

import com.myriad.network.payload.TeamSignalRequest;
import com.myriad.network.payload.TeamSignalsPayload;
import com.myriad.client.state.MinimapClientState;
import com.myriad.client.state.SignalFilter;
import com.myriad.client.render.MapPalette;
import com.myriad.client.overlay.SignalGuidance;
import com.myriad.network.payload.TeamSignalsPayload.Replies;
import com.myriad.network.payload.TeamSignalsPayload.StatusEntry;
import com.myriad.client.input.TacticalMapInput;
import com.myriad.game.signal.SignalChoice;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.network.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.*;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.data.AtlasIds;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import com.myriad.client.audio.SignalAudio;
import net.minecraft.world.phys.Vec3;

public final class TeamSignalClient {
    public record MapSignal(long serial, UUID sender, String name, int kind, double x, double z,
            int remaining, Replies replies) {
        public int acknowledgements() { return replies.total(); }
    }

    private static TeamSignalsPayload snapshot;
    private static final SignalFilter FILTER = new SignalFilter();
    private static List<TeamSignalsPayload.MapEntry> remote = List.of();
    private static List<MapSignal> markers = List.of();
    private static net.minecraft.client.multiplayer.ClientLevel world;
    private static long updated;
    private static long revision;
    private static final Set<Long> seen=new HashSet<>();
    private TeamSignalClient(){}
    public static void reset() {
        clearReceived();
        revision = 0;
        TacticalMapInput.cancel();
    }
    private static void clearReceived() {
        snapshot = null;
        remote = List.of();
        FILTER.clear();
        world = null;
        markers = List.of();
        seen.clear();
        updated = 0;
        SignalAudio.reset();
    }
    public static boolean available(){var mc=Minecraft.getInstance();return !com.myriad.client.duel.DuelClient.active()&&ClientDataHolder.modEnabled()&&mc.player!=null&&mc.level!=null
            &&ClientDataHolder.get()!=null&&ClientDataHolder.get().factionId()>0
            &&net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.canSend(TeamSignalRequest.TYPE)
            &&(com.myriad.game.intro.Trial.active(mc.getSingleplayerServer()) || com.myriad.game.signal.TeamSignalRules.allowed(ClientDataHolder.modEnabled(),ClientDataHolder.isTraining(),ClientDataHolder.phase()))
            &&com.myriad.character.FirstGroupSkills.active(ClientDataHolder.characterId())
            &&(mc.player.isAlive()&&!mc.player.isSpectator()||mc.player.isSpectator()
                &&ClientDataHolder.buffTicks("hero_respawn")>0&&mc.getCameraEntity()!=mc.player);}
    public static void receive(TeamSignalsPayload p) {
        var mc = Minecraft.getInstance();
        if (p.revision() <= revision || !available() || p.faction() != ClientDataHolder.get().factionId()
                || !p.dimension().equals(mc.level.dimension().identifier().toString())) return;
        var map = MinimapClientState.snapshot();
        if (p.mapVersion() != 0 && (map == null || map.mapVersion() != p.mapVersion())) return;
        revision = p.revision();
        // Muting incoming signals must not interrupt an outgoing gesture.
        if (!Option.TEAM_SIGNALS.on()) {
            clearReceived();
            return;
        }
        if (world != mc.level || snapshot != null && snapshot.mapVersion() != p.mapVersion()) {
            seen.clear();
            FILTER.clear();
        }
        world = mc.level;
        updated = world.getGameTime();
        snapshot = p;
        var all = new ArrayList<MapSignal>(p.entries().size() + p.mapEntries().size());
        for (var e : p.entries()) {
            all.add(new MapSignal(e.serial(), e.sender(), e.name(), e.kind(), e.position().x, e.position().z,
                    e.remaining(), e.replies()));
        }
        if (TacticalMapInput.enabled()) for (var e : p.mapEntries()) {
            all.add(new MapSignal(e.serial(), e.sender(), e.name(), e.kind(), e.x(), e.z(),
                    e.remaining(), e.replies()));
        }
        all.sort(Comparator.comparingLong(MapSignal::serial));
        markers = FILTER.select(all, updated);
        remote = p.mapEntries().stream().filter(e -> displayed(e.serial())).toList();
        for (var e : markers) if (seen.add(e.serial()) && !SignalFilter.muted(e.sender())) SignalAudio.offer(e);
        if (seen.size() > 256) {
            seen.clear();
            for (var e : markers) seen.add(e.serial());
        }
    }

    private static boolean displayed(long serial) {
        for (var e : markers) if (e.serial() == serial) return true;
        return false;
    }

    public static int remaining(MapSignal signal) {
        return (int) Math.max(0, signal.remaining() - Math.max(0, age()));
    }

    private static long age() {
        var mc = Minecraft.getInstance();
        if (snapshot == null || !Option.TEAM_SIGNALS.on() || world != mc.level || !available()
                || snapshot.faction() != ClientDataHolder.get().factionId()
                || !snapshot.dimension().equals(world.dimension().identifier().toString())) return -1;
        var map = MinimapClientState.snapshot();
        if (snapshot.mapVersion() != 0 && (map == null || snapshot.mapVersion() != map.mapVersion())) return -1;
        return world.getGameTime() - updated;
    }

    /** The minimap only gets X/Z. Nearby cues require separate per-viewer permission. */
    public static List<MapSignal> mapSignals(long mapVersion) {
        if (markers.isEmpty() || snapshot.mapVersion() != mapVersion) return List.of();
        long age = age();
        if (age < 0 || age > 12) return List.of();
        for (var marker : markers) if (marker.remaining() <= age)
            return markers.stream().filter(e -> e.remaining() > age).toList();
        return markers;
    }

    public static List<StatusEntry> statuses() {
        long age = age();
        var map = MinimapClientState.snapshot();
        if (age < 0 || age > 12 || map == null || !map.expanded() || !TacticalMapInput.enabled()
                || snapshot.mapVersion() != map.mapVersion() || snapshot.statuses().isEmpty()) return List.of();
        var live = new ArrayList<StatusEntry>();
        for (var status : snapshot.statuses()) {
            if (SignalFilter.hidden(status.sender()) || status.remaining() <= age || status.ticks() > 0 && status.ticks() <= age) continue;
            live.add(new StatusEntry(status.serial(), status.sender(), status.name(), status.status(),
                    (int) Math.max(0, status.ticks() - age), status.remaining() - (int) age));
        }
        return live;
    }

    public static List<TeamSignalsPayload.Entry> entries() {
        long age = age();
        if (age < 0 || age > 12 || snapshot.entries().isEmpty()) return List.of();
        return snapshot.entries().stream().filter(e -> e.remaining() > age && displayed(e.serial())).toList();
    }
    public static Component label(TeamSignalsPayload.Entry e){return Component.translatable(SignalChoice.get(e.kind()).key());}
    public static void render(GuiGraphicsExtractor gui,Font font){var mc=Minecraft.getInstance();
        var map = MinimapClientState.snapshot();
        long age = age();
        if (age >= 0 && age <= 12 && map != null && map.expanded() && snapshot.mapVersion() == map.mapVersion()
                && TacticalMapInput.enabled() && !TacticalMapInput.isOpen()) {
            SignalGuidance.render(gui, font, remote, statuses(), age);
        }
        if (age >= 0 && age <= 12 && !TacticalMapInput.isOpen()) SignalAudio.render(gui);
        var entries=entries();if(entries.isEmpty())return;
        int w=mc.getWindow().getGuiScaledWidth(),h=mc.getWindow().getGuiScaledHeight();var camera=mc.gameRenderer.mainCamera();
        for(var e:entries){Vec3 point=e.position().add(0,.65,0);if(point.distanceToSqr(camera.position())>96*96
                    ||point.subtract(camera.position()).dot(new Vec3(camera.forwardVector()))<=0)continue;
            var obstacle=mc.level.clip(new net.minecraft.world.level.ClipContext(camera.position(),point,
                    net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,mc.player));
            if(obstacle.getType()!=net.minecraft.world.phys.HitResult.Type.MISS&&obstacle.getLocation().distanceToSqr(point)>.7)continue;
            var projected=mc.gameRenderer.projectPointToScreen(point);int x=(int)((projected.x+1)*.5*w),y=(int)((1-projected.y)*.5*h);
            if(x<20||x>w-20||y<20||y>h-50)continue;
            int color=MapPalette.intent(e.kind(),SignalChoice.get(e.kind()).color());
            if(Math.abs(x-w/2)<36&&Math.abs(y-h/2)<32){gui.fill(x,y-20,x+1,y-7,color);y-=26;}
            glyph(gui,x,y,color,6,e.kind());String text=font.plainSubstrByWidth(label(e).getString(),Math.max(40,w-12));int tw=font.width(text);
            x=Math.clamp(x,tw/2+3,Math.max(tw/2+3,w-tw/2-3));
            gui.fill(x-tw/2-3,y-22,x+tw/2+3,y-10,0xB3101823);gui.text(font,text,x-tw/2,y-20,color);
        }
        int y=Math.max(48,(int)(h*.58));int start=Math.max(0,entries.size()-3);
        for(int i=start;i<entries.size();i++){var e=entries.get(i);String text=e.name()+" · "+label(e).getString();
            text=font.plainSubstrByWidth(text,Math.max(80,Math.min(230,w/2-12)));
            gui.fill(6,y-2,12+font.width(text),y+10,0xA8101823);gui.text(font,text,9,y,SignalChoice.get(e.kind()).color());y+=15;}
    }
    private static final Identifier SIGNAL_PLATE = signalIcon("signal_plate");
    private static final Identifier SIGNAL_RING = signalIcon("signal_ring");
    private static final Identifier[] SIGNAL_ICONS = {
            signalIcon("signal_attack"), signalIcon("signal_retreat"), signalIcon("signal_gather"),
            signalIcon("signal_help"), signalIcon("signal_missing"), signalIcon("signal_danger"),
            signalIcon("signal_objective"), signalIcon("signal_moving"), signalIcon("signal_defend"),
            signalIcon("signal_vision"), signalIcon("signal_suspected_ward"), signalIcon("signal_recall")
    };

    private static Identifier signalIcon(String name) {
        return Identifier.fromNamespaceAndPath("myriad", "minimap/" + name);
    }

    public static void glyph(GuiGraphicsExtractor g,int x,int y,int color,int r){
        glyph(g,x,y,color,r,5);
    }
    public static void glyph(GuiGraphicsExtractor g,int x,int y,int color,int r,int kind){
        color = (MapPalette.intent(kind, color) & 0xFFFFFF) | (color & 0xFF000000);
        Identifier icon = kind >= 0 && kind < SIGNAL_ICONS.length ? SIGNAL_ICONS[kind] : SIGNAL_ICONS[5];
        var atlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.GUI);
        if (atlas.getSprite(SIGNAL_PLATE) != atlas.missingSprite() && atlas.getSprite(icon) != atlas.missingSprite()) {
            int size = Math.max(8, r * 2 + 2);
            int left = x - size / 2, top = y - size / 2;
            int alphaTint = (color & 0xFF000000) | 0xFFFFFF;
            g.blitSprite(RenderPipelines.GUI_TEXTURED, SIGNAL_PLATE, left, top, size, size, alphaTint);
            if (atlas.getSprite(SIGNAL_RING) != atlas.missingSprite()) {
                g.blitSprite(RenderPipelines.GUI_TEXTURED, SIGNAL_RING, left, top, size, size, color);
            }
            g.blitSprite(RenderPipelines.GUI_TEXTURED, icon, left, top, size, size, color);
            return;
        }
        g.fill(x-r-1,y-r-1,x+r+2,y-r+1,0xDD071019);g.fill(x-r,y-r,x+r+1,y-r+2,color);
        g.fill(x-r,y+r-1,x+r+1,y+r+1,color);g.fill(x-r,y-r,x-r+2,y+r+1,color);g.fill(x+r-1,y-r,x+r+1,y+r+1,color);
        switch(kind){
            case 0,1->{int d=kind==0?-1:1;
                if (kind==1) { g.fill(x-2,y-2,x+3,y-1,color);g.fill(x-1,y-1,x+2,y,color); }g.fill(x,y-2,x+1,y+3,color);
                g.fill(x-2,y+d*2,x+3,y+d*2+1,color);g.fill(x-1,y+d*3,x+2,y+d*3+1,color);}
            case 2,3->{g.fill(x-2,y,x+3,y+1,color);g.fill(x,y-2,x+1,y+3,color);
                if(kind==2){g.fill(x-2,y-2,x-1,y-1,color);g.fill(x+2,y+2,x+3,y+3,color);}}
            case 4->{g.fill(x-1,y-3,x+2,y-2,color);g.fill(x+1,y-2,x+2,y,color);g.fill(x,y,x+1,y+1,color);g.fill(x,y+2,x+1,y+3,color);}
            case 6->{g.fill(x-2,y-3,x-1,y+3,color);g.fill(x-1,y-3,x+3,y,color);}
            case 7->{g.fill(x-3,y,x+4,y+1,color);g.fill(x+1,y-1,x+3,y+2,color);g.fill(x+1,y-2,x+2,y+3,color);}
            case 8->{g.fill(x-2,y-2,x+3,y,color);g.fill(x-1,y,x+2,y+2,color);g.fill(x,y+2,x+1,y+3,color);}
            case SignalChoice.VISION -> {g.fill(x-3,y-1,x+4,y+2,color);g.fill(x-1,y-2,x+2,y+3,0xFF101B24);g.fill(x,y-1,x+1,y+2,color);}
            case SignalChoice.SUSPECTED_WARD -> {g.fill(x-2,y-3,x+2,y-2,color);g.fill(x+1,y-2,x+2,y,color);g.fill(x,y,x+1,y+1,color);g.fill(x,y+2,x+1,y+3,color);}
            case SignalChoice.RECALL -> {g.fill(x-2,y-2,x+3,y-1,color);g.fill(x+2,y-1,x+3,y+3,color);g.fill(x-1,y+2,x+2,y+3,color);g.fill(x-3,y-1,x-2,y+1,color);}
            default->{g.fill(x,y-3,x+1,y+1,color);g.fill(x,y+2,x+1,y+3,color);}
        }
    }
}
