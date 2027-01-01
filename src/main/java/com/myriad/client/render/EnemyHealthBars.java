package com.myriad.client.render;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.hud.HudGeometry;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.overlay.ControlStatusOverlay;
import com.myriad.network.payload.EnemyHealthPayload;
import com.myriad.registry.ModEntities;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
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
        if (target instanceof com.myriad.game.lane.DefenseTowerEntity)
            return target.getType() == ModEntities.DEFENSE_TOWER.get() || Astral.enabled();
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
        if (!viewer.hasLineOfSight(target)) return null;
        // Even a recent sample cannot bridge a visibility loss or the end of true sight.
        if (e.kind() == Kind.HERO) {
            if (!FogOfWarClient.view().heroHealth(target.getId(), target.isInvisible(),
                    target.isInvisibleTo(viewer), e.ally(), target.isCurrentlyGlowing())) return null;
        } else if (target.isInvisibleTo(viewer)) return null;
        return e;
    }

    private static String towerTitle(Entity target) {
        var name = target.getCustomName();
        if (name != null && name.getContents() instanceof TranslatableContents text
                && text.getKey().equals("entity.myriad.lane_tower") && text.getArgs().length >= 3) {
            var args = text.getArgs();
            return Component.translatable("hud.myriad.tower_label", args[0], args[1], args[2]).getString();
        }
        return target.getType().getDescription().getString();
    }

    private record Plate(Entry e, String name, int x, int y, float distance, boolean focus, boolean self) {}
    private record Placement(int x, int y, float scale, String name, String number, boolean compact,
                             int alpha, OverheadControlRow.Bounds bounds) {}

    private static Placement place(Plate p, Font font, List<OverheadControlRow.Bounds> taken, HealthBarViewport viewport,
                                   HealthBarViewport.PlateStyle style, int visibleMinions) {
        var kind = p.e.kind();
        boolean fullHp = p.e.maximum() > 0 && p.e.health() >= p.e.maximum() - 0.5f;
        boolean lowPriorityAllyMinion = kind == Kind.MINION && p.e.ally() && fullHp && !p.focus && visibleMinions >= 6;
        float scale = style.scale();
        boolean tower = kind == Kind.TOWER;
        var controls = tower ? ControlStatusOverlay.footprint() : null;
        int[] offsets = tower ? new int[]{0, -12, -24, -36, -48, 16, 32, 48}
                : kind == Kind.HERO || kind == Kind.BOSS
                ? new int[]{0, -9, -18, -27, -36, 9}
                : lowPriorityAllyMinion
                        ? new int[]{0, -7}
                        : new int[]{0, -7, -14, 7, -21};
        for (int mode = 0; mode <= 2; mode++) {
            boolean compact = style.compact() || mode == 2;
            String name = style.hideName() || (compact && kind != Kind.BOSS && kind != Kind.HERO)
                    || (mode == 2 && kind == Kind.HERO && !p.focus)
                    ? "" : p.name;
            String number = tower ? HealthPlate.number(p.e, p.focus)
                    : mode != 0 || (compact && kind != Kind.BOSS && !p.focus)
                    ? "" : HealthPlate.number(p.e, p.focus);
            int top = tower ? (name.isEmpty() ? 3 : 15)
                    : name.isEmpty() && number.isEmpty() ? 3
                    : name.isEmpty() || number.isEmpty() || kind == Kind.BOSS ? 13 : 23;
            int text = (Math.max(font.width(name), font.width(number)) + 1) / 2 + 2;
            int half = HealthPlate.width(kind) / 2;
            int edge = HealthBarViewport.endCap(kind, compact);
            int left = Math.max(text, half + (kind == Kind.HERO && !compact ? HealthPlate.HERO_LEVEL_BADGE_WIDTH : edge));
            boolean shieldIcon = p.e.has(EnemyHealthPayload.IMMUNE | EnemyHealthPayload.PROTECTED);
            int right = Math.max(text, half + (shieldIcon ? Math.max(12, edge) : edge));
            Integer x = viewport.center(p.x, left, right, scale, mode == 2);
            if (x == null) continue;
            int bottomExtent = kind == Kind.MINION ? 7 : (kind == Kind.HERO && compact ? 10 : 14);
            int anchor = p.y;
            if (tower) {
                int min = (int) Math.ceil(viewport.top() + top * scale) + 4;
                int max = (int) Math.floor(viewport.bottom() - bottomExtent * scale) - 4;
                if (min > max) continue;
                anchor = Math.clamp(p.y - Math.round(17 * scale), min, max);
            }
            for (int offset : offsets) {
                int y = anchor + Math.round(offset * scale);
                var bounds = new OverheadControlRow.Bounds(x - left * scale, y - top * scale, x + right * scale,
                        y + bottomExtent * scale);
                if (bounds.top() < viewport.top() || bounds.bottom() > viewport.bottom()) continue;
                if (tower && controls != null && bounds.left() < controls.x() + controls.w() + 2
                        && bounds.right() > controls.x() - 2 && bounds.top() < controls.y() + controls.h() + 2
                        && bounds.bottom() > controls.y() - 2) continue;
                if (taken.stream().noneMatch(bounds::overlaps))
                    return new Placement(x, y, scale, name, number, compact, style.alpha(), bounds);
            }
        }
        return null;
    }

    private static int plateOrder(Plate p) {
        if (p.focus) return -2;
        if (p.e.kind() == Kind.MINION) {
            if (p.e.has(EnemyHealthPayload.LAST_HIT)) return Kind.MINION.ordinal();
            if (!p.e.ally()) return Kind.MINION.ordinal() + 1;
            boolean fullHp = p.e.maximum() > 0 && p.e.health() >= p.e.maximum() - 0.5f;
            return Kind.MINION.ordinal() + (fullHp ? 3 : 2);
        }
        return p.e.kind().ordinal();
    }

    public static void render(GuiGraphicsExtractor gui, Font font, float partialTick, boolean previewBoss) {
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
            if (e.kind() == Kind.CRYSTAL && !Astral.enabled()) continue;
            double headLift = e.kind() == Kind.HERO ? .42 : .30;
            float scale = target instanceof net.minecraft.client.player.AbstractClientPlayer player
                    ? com.myriad.client.state.QinuoClient.scale(player, partialTick) : 1;
            Vec3 head = target.getPosition(partialTick).add(0, target.getBbHeight()*scale + headLift + .75*(scale-1), 0);
            Vec3 offset = head.subtract(camera.position());
            if (offset.dot(new Vec3(camera.forwardVector())) <= 0) continue;
            var pt = mc.gameRenderer.projectPointToScreen(head);
            int x = (int)((pt.x+1)*width*.5), y = (int)((1-pt.y)*height*.5);
            if (e.kind() == Kind.TOWER) {
                var base = target.getPosition(partialTick);
                if (base.subtract(camera.position()).dot(new Vec3(camera.forwardVector())) <= 0) continue;
                var foot = mc.gameRenderer.projectPointToScreen(base);
                var anchor = HealthBarViewport.towerAnchor((pt.x + 1) * width * .5, (1 - pt.y) * height * .5,
                        (foot.x + 1) * width * .5, (1 - foot.y) * height * .5, width, height);
                if (anchor == null) continue;
                x = anchor.x();
                y = anchor.y();
            } else if (x<0 || x>width || y<0 || y>height) continue;
            if (!fixedFocus && target != eye) {
                var contact = target.getBoundingBox().clip(origin, end);
                if (contact.isPresent() && origin.distanceToSqr(contact.get()) < nearest) {
                    nearest = origin.distanceToSqr(contact.get());
                    focused = target;
                }
            }
            // A tower's name supplies faction, lane and tier only. Its bar and digits share one health sample.
            String name = e.kind() == Kind.TOWER ? towerTitle(target) : com.myriad.MyriadClient.entityDisplayName(target);
            if (e.kind() == Kind.CRYSTAL && !HealthOptions.enabled(HealthOptions.Toggle.NUMBERS)) name = "";
            plates.add(new Plate(e,name,x,y,eye.distanceTo(target),false,target==observer));
            seen.add(e.playerId());
            motion.computeIfAbsent(e.playerId(), k -> new HealthPlate.Motion()).update(e,now);
        }
        motion.keySet().retainAll(seen);
        if (focused != null && focused.level() == world) {
            int id = focused.getId();
            UUID uuid = focused.getUUID();
            plates.replaceAll(p -> p.e.entityId() == id && p.e.playerId().equals(uuid)
                    ? new Plate(p.e,p.name,p.x,p.y,p.distance,true,p.self) : p);
        }
        plates.sort(Comparator.comparingInt(EnemyHealthBars::plateOrder)
                .thenComparingDouble(Plate::distance).thenComparingInt(p -> p.e.entityId()));
        int visibleMinions = 0;
        for (Plate p : plates) {
            if (p.e.kind() == Kind.MINION) visibleMinions++;
        }
        boolean hasFocused = focused != null;
        float vpFit = Math.clamp(HudGeometry.viewportScale(width, height) * 1.10F, 0.62F, 1.0F);
        float crowdDx = 92f * vpFit;
        float crowdDy = 66f * vpFit;
        float crosshairDx = 58f * vpFit;
        float crosshairDy = 38f * vpFit;
        float cx = width * 0.5f;
        float cy = height * 0.5f;
        var taken = new ArrayList<OverheadControlRow.Bounds>();
        boolean showBars = HudLayoutConfig.state(HudLayoutConfig.Element.WORLD_BARS).visible();
        var controls = new OverheadControlRow();
        var pose = gui.pose();
        var viewport = HealthBarViewport.of(width,height,pose.m00(),pose.m11(),pose.m20(),pose.m21());
        if (width>0 && height>0 && SkyBattleView.current()!=null) {
            var center=viewport.reticle(width,height);
            var safe=new OverheadControlRow.Bounds(center.left(),center.top(),center.right(),center.bottom());
            taken.add(safe);
            controls.protect(safe);
        }
        for (Plate p : plates) {
            // The focused plate sorts first. Reuse this frame's clipped HUD ray and observer-filtered
            // sample only; looking away must not acquire or extend an attack target.
            if (HealthBarViewport.previewBoss(p.e.kind(), p.focus, p.distance, previewBoss) && Astral.enabled()) {
                var target = HudLayoutConfig.Element.TARGET;
                var state = HudLayoutConfig.state(target);
                if (state.visible()) {
                    var box = HudGeometry.at(target, state, width, height);
                    var bounds = new OverheadControlRow.Bounds(box.x(), box.y(), box.x() + box.w(), box.y() + box.h());
                    taken.add(bounds);
                    controls.protect(bounds);
                    HudLayoutConfig.transform(gui, target, () -> drawBoss(gui, font, p.e, p.name));
                }
            }
            if (!showBars) {
                if (p.e.controls().active() && EnemyHealthPayload.inRange(p.distance*p.distance))
                    controls.offer(p.e.entityId(),p.distance,p.x,p.y+19,1,pose.m00(),p.e.controls(),age);
                continue;
            }
            int nearbyMinions = 0;
            int nearbyPlates = 0;
            for (Plate other : plates) {
                if (other == p) continue;
                if (Math.abs(other.x - p.x) <= crowdDx && Math.abs(other.y - p.y) <= crowdDy) {
                    nearbyPlates++;
                    if (other.e.kind() == Kind.MINION) nearbyMinions++;
                }
            }
            boolean nearCrosshair = Math.abs(p.x - cx) <= crosshairDx && Math.abs(p.y - cy) <= crosshairDy;
            boolean fullHp = p.e.maximum() > 0 && p.e.health() >= p.e.maximum() - 0.5f;
            boolean lastHit = p.e.has(EnemyHealthPayload.LAST_HIT)
                    && HealthOptions.enabled(HealthOptions.Toggle.LAST_HIT);
            var style = HealthBarViewport.style(
                    p.e.kind(), p.e.ally(), p.focus, lastHit, fullHp, p.distance, HealthOptions.scale(),
                    width, height, visibleMinions, nearbyMinions, nearbyPlates, nearCrosshair,
                    hasFocused && !p.focus);
            Placement slot = place(p, font, taken, viewport, style, visibleMinions);
            if (slot == null) continue;
            taken.add(slot.bounds);
            controls.protect(slot.bounds);
            if (p.e.controls().active() && EnemyHealthPayload.inRange(p.distance*p.distance)) {
                controls.offer(p.e.entityId(),p.distance,slot.x,slot.y - Math.round(slot.scale*2),
                        slot.scale,gui.pose().m00(),p.e.controls(),age);
            }
            gui.pose().pushMatrix();
            gui.pose().translate(slot.x,slot.y);
            gui.pose().scale(slot.scale);
            HealthPlate.draw(gui,font,p.e,slot.name,slot.number,p.self,slot.compact,motion.get(p.e.playerId()),now,slot.alpha);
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
                    int markY = slot.name.isEmpty() && slot.number.isEmpty() ? -12 : -20;
                    gui.text(font,execute?"☽":"×",-3,markY,execute?0xffbd7eff:0xffd5edff);
                }
            }
            if (!p.e.ally() && p.e.maximum()>0 && "yinzhe".equals(com.myriad.client.ClientDataHolder.characterId())) {
                var targetEntity = mc.level == null ? null : mc.level.getEntity(p.e.entityId());
                int venom = targetEntity == null ? 0 : com.myriad.client.firstperson.QianyaView.stage(targetEntity, true);
                if (venom > 0) {
                    int side = HealthPlate.width(p.e.kind()) / 2;
                    boolean mother = venom >= 15;
                    boolean deep = venom >= 10;
                    int col = mother ? 0xFFFFD86B : deep ? 0xFFE07BFF : 0xFF4BFFB5;
                    if (deep) {
                        var data = com.myriad.client.ClientDataHolder.get();
                        double ad = data == null ? 62.0 : data.attrs().getOrDefault(
                                com.myriad.registry.ModAttributes.PHYSICAL_ATTACK.value().getDescriptionId(), 62.0);
                        double est = mother ? (0.50 * ad + 0.01 * p.e.maximum())
                                : (0.03 * ad * venom + 0.005 * p.e.maximum());
                        boolean lethal = est * 0.72 >= p.e.health() + p.e.shield();
                        int edgeCol = lethal ? 0xFFFF5CE6 : col;
                        gui.fill(-side - 2, -2, -side, 4, edgeCol);
                        gui.fill(side, -2, side + 2, 4, edgeCol);
                    }
                    String badge = mother ? "✦15" : (venom + "/15");
                    int markY = (!slot.name.isEmpty() && !slot.number.isEmpty()) ? -33
                            : (!slot.name.isEmpty() || !slot.number.isEmpty()) ? -23 : -13;
                    gui.text(font, badge, -font.width(badge) / 2, markY, col);
                }
            }
            gui.pose().popMatrix();
        }
        controls.draw(gui,width,height,age);
    }
}
