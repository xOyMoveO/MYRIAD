package com.myriad.game.realm.worlds;

import com.mojang.math.Transformation;
import com.myriad.game.ModEntityTracker;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.entity.Display.ItemDisplay;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** The rail bed or scale supplies collision. Markers never supply authority or replace a block. */
final class CarrierDeck {
    private final Map<String, ItemDisplay> markers = new HashMap<>();
    private final Site site;

    CarrierDeck(Site site) { this.site = site; }

    void mark(String id, Vec3 point, Item item, float width, float height) {
        mark(id, point, item, width, height, width);
    }

    void mark(String id, Vec3 point, Item item, float width, float height, float depth) {
        var level = site.level();
        if (!level.isLoaded(BlockPos.containing(point))) return;
        var display = markers.get(id);
        if (display == null || display.isRemoved()) {
            display = EntityTypes.ITEM_DISPLAY.create(level, EntitySpawnReason.MOB_SUMMONED);
            if (display == null) return;
            display.setItemTransform(ItemDisplayContext.FIXED);
            display.setTransformation(new Transformation(new Vector3f(), new Quaternionf(),
                    new Vector3f(width, height, depth), new Quaternionf()));
            display.getSlot(0).set(new ItemStack(item));
            display.setPos(point.x, point.y, point.z);
            if (level.addFreshEntity(ModEntityTracker.markGenerated(display))) markers.put(id, display);
        } else {
            if (!display.getSlot(0).get().is(item)) display.getSlot(0).set(new ItemStack(item));
            display.setPos(point.x, point.y, point.z);
        }
    }

    void remove(String id) {
        var display = markers.remove(id);
        if (display != null) display.discard();
    }

    void clear() {
        markers.values().forEach(ItemDisplay::discard);
        markers.clear();
    }

    void circle(Vec3 point, double radius, boolean danger) {
        for (int i = 0; i < 12; i++) {
            double angle = i * Math.PI / 6;
            site.level().sendParticles(danger ? ParticleTypes.FLAME : ParticleTypes.END_ROD,
                    point.x + radius * Math.cos(angle), point.y + .16, point.z + radius * Math.sin(angle),
                    1, 0, 0, 0, 0);
        }
    }

    boolean supported(Member m, Vec3 dest) {
        var player = m.player();
        var level = site.level();
        var pos = BlockPos.containing(dest).below();
        var d = dest.subtract(site.center());
        if (Math.abs(d.x) > 10 || Math.abs(d.z) > 10 || d.y < 0 || d.y > 16
                || player.level() != level || !player.isAlive() || player.isPassenger()
                || !level.isLoaded(pos) || !level.getBlockState(pos).isCollisionShapeFullBlock(level, pos))
            return false;
        var body = player.getBoundingBox().move(dest.subtract(m.feet()));
        return level.noCollision(player, body) && level.getEntitiesOfClass(
                net.minecraft.server.level.ServerPlayer.class, body,
                other -> other != player && other.isAlive() && !other.isSpectator()).isEmpty();
    }

    boolean land(Member m, Vec3 dest) {
        if (!supported(m, dest)) return false;
        var player = m.player();
        if (player instanceof com.myriad.game.ai.AiHeroPlayer || player.connection == null) player.setPos(dest);
        else {
            boolean sprint = player.isSprinting();
            player.teleportTo(dest.x, dest.y, dest.z);
            player.setSprinting(sprint);
        }
        if (m.feet().distanceToSqr(dest) > 1e-5) return false;
        player.setDeltaMovement(Vec3.ZERO);
        player.fallDistance = 0;
        player.setOnGround(true);
        player.syncVelocity = true;
        return true;
    }

    /** Continuous carriage only. Never sweep through an obstruction or tow a jumping passenger. */
    boolean carry(Member m, Vec3 old, Vec3 next) {
        var delta = next.subtract(m.feet());
        if (Math.abs(old.y - m.feet().y) > .18 || old.distanceToSqr(m.feet()) > 1.6
                || delta.lengthSqr() > 2.56 || m.player().getDeltaMovement().y > .1) return false;
        if (delta.lengthSqr() < .00001) return supported(m, next);
        if (!site.level().noCollision(m.player(), m.player().getBoundingBox()
                .expandTowards(delta).deflate(1e-5))) return false;
        return land(m, next);
    }
}
