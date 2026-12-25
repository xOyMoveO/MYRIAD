package com.myriad.client.render;

import com.myriad.client.ClientDataHolder;
import com.myriad.network.payload.EnemyHealthPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.phys.Vec3;

import com.myriad.network.payload.EnemyHealthPayload.Entry;
import com.myriad.network.payload.EnemyHealthPayload.Kind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.entity.Entity;

public final class EnemyHealthBars {
    private static final Map<UUID, HealthPlate.Motion> motion = new HashMap<>();
    private static final Map<Integer, Entry> samples = new HashMap<>();
    private static EnemyHealthPayload snapshot;
    private static net.minecraft.client.multiplayer.ClientLevel world;
    private static net.minecraft.client.player.LocalPlayer observer;
    private static long sequence = -1;
    private static int receivedTick;

    public static void reset() {
        snapshot = null;
        motion.clear();
        samples.clear();
        world = null;
        observer = null;
    }

    public static void resetConnection() {
        reset();
        sequence = -1;
    }

    public static void update(EnemyHealthPayload payload) {
        var mc = Minecraft.getInstance();
        if (payload.sequence() <= sequence) return;
        sequence = payload.sequence();
        if (mc.level == null || mc.player == null || !mc.level.dimension().identifier().equals(payload.dimension())) {
            reset();
            return;
        }
        if (world != mc.level || observer != mc.player) reset();
        if (payload.entries().isEmpty() || mc.player.tickCount - receivedTick > 20) motion.clear();
        samples.clear();
        for (var entry : payload.entries()) samples.put(entry.entityId(), entry);
        world = mc.level;
        observer = mc.player;
        receivedTick = observer.tickCount;
        snapshot = payload;
    }

    public static boolean managed(Entity target) {
        if (target instanceof com.myriad.game.lane.LaneMinionEntity) return true;
        var custom = target.getCustomName();
        if (custom == null) return false;
        if (custom.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents text)
            return text.getKey().startsWith("monster.myriad.") || text.getKey().equals("entity.myriad.jiaren");
        return target instanceof net.minecraft.world.entity.npc.villager.Villager && custom.getString().equals("友方灵偶");
    }

    public static void drawBoss(GuiGraphicsExtractor gui, Font font, Entry e, String name) {
        long now = net.minecraft.util.Util.getMillis();
        HealthPlate.Motion m = motion.computeIfAbsent(e.playerId(), k -> new HealthPlate.Motion());
        m.update(e, now);
        gui.pose().pushMatrix();
        gui.pose().translate(Minecraft.getInstance().getWindow().getGuiScaledWidth()/2,22);
        HealthPlate.draw(gui,font,e,name,HealthPlate.number(e,true),false,false,m,now);
        gui.pose().popMatrix();
    }

    public static Entry visible(Entity target) {
        var mc = Minecraft.getInstance();
        if (snapshot == null || world != mc.level || observer == null || observer != mc.player
                || observer.tickCount - receivedTick > 20 || !target.isAlive() || target.isSpectator()) return null;
        Entry e = samples.get(target.getId());
        if (e == null || !target.getUUID().equals(e.playerId()) || e.health() <= 0) return null;
        var eye = observer.isSpectator() ? mc.getCameraEntity() : observer;
        if (!(eye instanceof net.minecraft.world.entity.player.Player viewer) || viewer.isSpectator()
                || !viewer.isAlive() || !e.kind().visible(viewer.distanceToSqr(target))) return null;
        if (target == viewer) return !mc.options.getCameraType().isFirstPerson()
                && HealthOptions.enabled(HealthOptions.Toggle.SELF) ? e : null;
        if (target.isInvisibleTo(viewer) || !viewer.hasLineOfSight(target)) return null;
        // Discard a pre-stealth snapshot immediately, before the server sends its next sample.
        if (e.kind() == Kind.HERO && !e.ally() && target.isInvisible() && !target.isCurrentlyGlowing()) return null;
        if (e.kind() == Kind.HERO && !FogOfWarClient.shouldRenderPlayer(target.getId())) return null;
        return e;
    }

    private record Plate(Entry e, String name, int x, int y, float distance, boolean focus, boolean self) {}
    private record Placement(int x, int y, float scale, String name, String number, boolean compact,
                             OverheadControlRow.Bounds bounds) {}

    private static Placement place(Plate p, Font font, List<Placement> taken, HealthBarViewport viewport) {
        var kind = p.e.kind();
        boolean far = p.distance > kind.full && !p.focus;
        float scale = HealthOptions.scale() * .01f * (far ? Math.max(.55f, kind.full / p.distance) : 1);
        for (int mode=0; mode<=2; mode++) {
            boolean compact = far || mode == 2;
            String name = kind == Kind.MINION || (compact && kind != Kind.BOSS && kind != Kind.HERO) ? "" : p.name;
            String number = mode != 0 || far && kind != Kind.BOSS ? "" : HealthPlate.number(p.e, p.focus);
            int top = name.isEmpty() && number.isEmpty() ? 3
                    : name.isEmpty() || number.isEmpty() || kind == Kind.BOSS ? 13 : 23;
            int text = (Math.max(font.width(name), font.width(number)) + 1) / 2 + 2;
            int half = HealthPlate.width(kind) / 2;
            int edge = kind == Kind.BOSS ? 8 : 2;
            int left = Math.max(text, half + (kind == Kind.HERO && !compact ? 18 : edge));
            boolean shieldIcon = p.e.has(EnemyHealthPayload.IMMUNE | EnemyHealthPayload.PROTECTED);
            int right = Math.max(text, half + (shieldIcon ? 12 : edge));
            Integer x = viewport.center(p.x, left, right, scale, mode == 2);
            if (x == null) continue;
            for (int offset : new int[]{0,-8,8,-16,16,-24}) {
                int y = p.y + Math.round(offset*scale);
                var bounds = new OverheadControlRow.Bounds(x-left*scale,y-top*scale,x+right*scale,
                        y+(kind == Kind.MINION ? 7 : 14)*scale);
                if (bounds.top()<viewport.top() || bounds.bottom()>viewport.bottom()) continue;
                if (taken.stream().noneMatch(other -> other.bounds.overlaps(bounds)))
                    return new Placement(x,y,scale,name,number,compact,bounds);
            }
        }
        return null;
    }

    public static void render(GuiGraphicsExtractor gui, Font font, float partialTick) {
        if (snapshot == null || snapshot.entries().isEmpty() || !ClientDataHolder.modEnabled()) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.level != world || mc.player != observer) return;
        int width = mc.getWindow().getGuiScaledWidth(), height = mc.getWindow().getGuiScaledHeight();
        var camera = mc.gameRenderer.mainCamera();
        float age = Math.max(0,observer.tickCount - receivedTick + partialTick);
        long now = net.minecraft.util.Util.getMillis();
        var eye = mc.getCameraEntity();
        if (eye == null) return;
        // Vanilla entity picking stops at interaction reach. Extend the HUD ray only, without changing targeting.
        Vec3 origin = eye.getEyePosition(partialTick);
        Vec3 end = origin.add(eye.getViewVector(partialTick).scale(40));
        var block = world.clip(new net.minecraft.world.level.ClipContext(origin, end,
                net.minecraft.world.level.ClipContext.Block.VISUAL, net.minecraft.world.level.ClipContext.Fluid.NONE, eye));
        end = block.getLocation();
        Entity focused = mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult hit ? hit.getEntity() : null;
        boolean fixedFocus = focused != null;
        double nearest = Double.POSITIVE_INFINITY;
        var plates = new ArrayList<Plate>();
        var seen = new HashSet<UUID>();
        for (Entry e : snapshot.entries()) {
            var target = world.getEntity(e.entityId());
            if (target == null || visible(target) == null) continue;
            Vec3 head = target.getPosition(partialTick).add(0, target.getBbHeight() + .30, 0);
            Vec3 offset = head.subtract(camera.position());
            if (offset.dot(new Vec3(camera.forwardVector())) <= 0) continue;
            var pt = mc.gameRenderer.projectPointToScreen(head);
            int x = (int)((pt.x+1)*width*.5), y = (int)((1-pt.y)*height*.5);
            if (x<0 || x>width || y<0 || y>height) continue;
            if (!fixedFocus && target != eye) {
                var contact = target.getBoundingBox().clip(origin, end);
                if (contact.isPresent() && origin.distanceToSqr(contact.get()) < nearest) {
                    nearest = origin.distanceToSqr(contact.get());
                    focused = target;
                }
            }
            String name = com.myriad.MyriadClient.entityDisplayName(target);
            plates.add(new Plate(e,name,x,y,eye.distanceTo(target),false,target==observer));
            seen.add(e.playerId());
            motion.computeIfAbsent(e.playerId(), k -> new HealthPlate.Motion()).update(e,now);
        }
        motion.keySet().retainAll(seen);
        if (focused != null) {
            int id = focused.getId();
            plates.replaceAll(p -> p.e.entityId() == id ? new Plate(p.e,p.name,p.x,p.y,p.distance,true,p.self) : p);
        }
        plates.sort(Comparator.comparingInt((Plate p) -> p.focus ? -1 : p.e.kind().ordinal())
                .thenComparingDouble(Plate::distance).thenComparingInt(p -> p.e.entityId()));
        var taken = new ArrayList<Placement>();
        boolean showBars = com.myriad.client.hud.HudLayoutConfig.state(
                com.myriad.client.hud.HudLayoutConfig.Element.WORLD_BARS).visible();
        var controls = new OverheadControlRow();
        var pose = gui.pose();
        var viewport = HealthBarViewport.of(width,height,pose.m00(),pose.m11(),pose.m20(),pose.m21());
        for (Plate p : plates) {
            if (!showBars) {
                if (p.e.controls().active() && EnemyHealthPayload.inRange(p.distance*p.distance))
                    controls.offer(p.e.entityId(),p.distance,p.x,p.y+19,1,pose.m00(),p.e.controls(),age);
                continue;
            }
            Placement slot = place(p,font,taken,viewport);
            if (slot == null) continue;
            taken.add(slot);
            controls.protect(slot.bounds);
            if (p.e.controls().active() && EnemyHealthPayload.inRange(p.distance*p.distance)) {
                controls.offer(p.e.entityId(),p.distance,slot.x,slot.y - Math.round(slot.scale*2),
                        slot.scale,gui.pose().m00(),p.e.controls(),age);
            }
            gui.pose().pushMatrix();
            gui.pose().translate(slot.x,slot.y);
            gui.pose().scale(slot.scale);
            HealthPlate.draw(gui,font,p.e,slot.name,slot.number,p.self,slot.compact,motion.get(p.e.playerId()),now);
            if (p.e.kind()==Kind.HERO && !p.e.ally() && p.e.maximum()>0
                    && "jie".equals(com.myriad.client.ClientDataHolder.characterId())) {
                var data=com.myriad.client.ClientDataHolder.get();
                float hp=p.e.health()/p.e.maximum();
                if (data!=null && hp<.35f && data.skillLevels().getOrDefault("jie_tinggu",0)>0) {
                    int side = HealthPlate.width(p.e.kind()) / 2;
                    gui.fill(-side,-2,-side+2,3,0xffd5edff);
                    gui.fill(side-2,-2,side,3,0xffd5edff);
                }
                if (data!=null && com.myriad.client.ClientDataHolder.buffTicks("jie_mark_"+p.e.playerId())>0) {
                    int rank=Math.max(1,data.skillLevels().getOrDefault("jie_tanyue",0));
                    boolean execute=hp*200<9+rank;
                    gui.text(font,execute?"☽":"×",-3,-20,execute?0xffbd7eff:0xffd5edff);
                }
            }
            gui.pose().popMatrix();
        }
        controls.draw(gui,width,height,age);
    }
}
