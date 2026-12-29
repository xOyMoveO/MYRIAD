package com.myriad.client.render;

import com.myriad.client.ClientDataHolder;
import com.myriad.character.skills.huzuo.ActorEntity;
import com.myriad.combat.effect.FrozenControlSystem;
import com.myriad.network.NetworkSetup.FogVisibilityPayload;
import com.myriad.network.NetworkSetup.FogVisibilityPayload.Brush;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/** One observer's permissions. Never mutate an entity's synced invisibility or enable glowing. */
public final class FogOfWarClient {
    private FogOfWarClient() {}

    public record View(boolean enabled, Set<Integer> visible, Set<Integer> detected, int brushState, List<Brush> brushes) {
        private static final View NONE = new View(false, Set.of(), Set.of(), 0, List.of());

        public static View from(FogVisibilityPayload packet) {
            if (!packet.enabled()) {
                // WAITING may publish public map geometry only. Never retain combat permissions.
                if (packet.brushes().isEmpty() || packet.brushState() != 0 || !packet.visiblePlayerIds().isEmpty()
                        || !packet.detectedPlayerIds().isEmpty()) return NONE;
                return new View(false, Set.of(), Set.of(), 0, packet.brushes());
            }
            return new View(true, Set.copyOf(packet.visiblePlayerIds()), Set.copyOf(packet.detectedPlayerIds()),
                    packet.brushState(), packet.brushes());
        }

        public boolean tactical() {
            return enabled && !brushes.isEmpty();
        }

        public boolean detected(int id) {
            return tactical() && visible.contains(id) && detected.contains(id);
        }

        /** A legacy map filters the dispatcher by its visible list, leaving outline selection to vanilla. */
        public boolean shown(int id, boolean invisible) {
            return !enabled || visible.contains(id) && (!tactical() || !invisible || detected(id));
        }

        public boolean legacyOutline(int id, boolean glowing) {
            return enabled && !tactical() && glowing && visible.contains(id);
        }

        public boolean heroHealth(int id, boolean invisible, boolean invisibleToViewer, boolean ally, boolean glowing) {
            if (enabled && !visible.contains(id)) return false;
            if (detected(id)) return true;
            return !invisibleToViewer && (ally || !invisible || !tactical() && glowing);
        }
    }

    private static View snapshot = View.NONE;
    private static ClientLevel world;

    public static void update(FogVisibilityPayload packet) {
        snapshot = View.from(packet);
        world = snapshot == View.NONE ? null : Minecraft.getInstance().level;
    }

    public static void reset() {
        snapshot = View.NONE;
        world = null;
    }

    public static View view() {
        return ClientDataHolder.modEnabled() && world != null && Minecraft.getInstance().level == world
                ? snapshot : View.NONE;
    }

    public static boolean shouldRenderPlayer(int id) {
        View current = view();
        return !current.enabled() || current.visible().contains(id);
    }

    public static boolean foliage(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos) {
        if (level != world || !view().enabled()) return false;
        for (var zone : view().brushes()) if (zone.baseContains(pos)) return true;
        return false;
    }

    public static boolean hiddenActor(Entity actor) {
        if (!(actor instanceof Player || actor instanceof ActorEntity) || actor == Minecraft.getInstance().player) return false;
        View current = view();
        if (actor instanceof ActorEntity && current.brushes().isEmpty()) return false;
        return current.enabled() && !current.shown(actor.getId(), actor.isInvisible());
    }

    public static boolean canTrack(Entity actor, Player viewer) {
        return actor == viewer || !hiddenActor(actor)
                && (!actor.isInvisibleTo(viewer) || view().detected(actor.getId()));
    }

    public static java.util.function.Predicate<Entity> crosshair(java.util.function.Predicate<Entity> original) {
        return view().tactical() ? original.and(entity -> !hiddenActor(entity)) : original;
    }

    public static boolean hiddenShell(Display.ItemDisplay display) {
        if (!view().enabled()) return false;
        var data = display.getSlot(0).get().get(DataComponents.CUSTOM_DATA);
        if (data == null) return false;
        int id = data.copyTag().getIntOr(FrozenControlSystem.FROZEN_HERO, -1);
        if (id < 0) return false;
        var actor = display.level().getEntity(id);
        return !(actor instanceof Player || actor instanceof ActorEntity) || hiddenActor(actor);
    }
}
