package com.myriad.character.skills.tianxing;

import com.myriad.game.ModState;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.Packets;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.ability.AbilityVfxGeometry.BURST;

/**
 * Confirmed Tianxing vanilla melee cosmetic cues only.
 * Broadcasts 3-hit basic pose cues to observers and sends an authoritative contact receipt
 * for local first-person hit-stop without affecting damage, cooldown, or targeting.
 */
public final class ThunderBasicVisuals {
    public static final int HIT = 404;

    private record Chain(int next, long tick) {}
    private static final WeakHashMap<ServerPlayer, Chain> CHAINS = new WeakHashMap<>();

    private ThunderBasicVisuals() {}

    public static boolean eligible(ServerPlayer p) {
        return ModState.isActiveFor(p) && p.isAlive() && !p.isSpectator()
                && "tianxing".equals(PlayerDataProvider.get(p).getCharacterId())
                && p.getMainHandItem().is(ModItems.LEITINGJIAN.get());
    }

    public static AbilityVfxPayload hitRecipe(int owner, Vec3 contact, Vec3 direction, long tick) {
        Vec3 dir = direction.lengthSqr() > 1e-6 ? direction.normalize() : new Vec3(0, 0, 1);
        return new AbilityVfxPayload(owner, -1, 1, 2, BURST, contact, contact.add(dir), 0.42f, HIT, 6, tick, false);
    }

    /** Called only after authoritative vanilla melee checks succeed. */
    public static void swing(ServerPlayer p) {
        if (!eligible(p)) return;
        long now = p.level().getGameTime();
        var old = CHAINS.get(p);
        if (old != null && old.tick == now) return;
        double window = Math.clamp(p.getCurrentItemAttackStrengthDelay() * 0.7, 6.0, 14.0) + 28.0;
        int stage = (old == null || now - old.tick > window) ? 0 : old.next;
        CHAINS.put(p, new Chain((stage + 1) % 3, now));
        Move move = switch (stage) {
            case 0 -> Move.FIRST;
            case 1 -> Move.SECOND;
            default -> Move.THIRD;
        };
        WeaponPosePayload.play(p, move, stage == 2 ? 12 : 10);
    }

    /** Post-mitigation basic hit receipt (never fires on whiffs or skill hits). */
    public static void confirmed(ServerPlayer p, LivingEntity target) {
        if (!eligible(p) || target == null) return;
        Vec3 center = target.getBoundingBox().getCenter();
        Vec3 normal = p.getEyePosition().subtract(center);
        normal = normal.lengthSqr() > 1e-6 ? normal.normalize() : new Vec3(0, 0, 1);
        double surface = Math.min(0.34, Math.max(target.getBbWidth() * 0.38, 0.14));
        Vec3 at = center.add(normal.scale(surface));
        AbilityVfxPayload packet = hitRecipe(p.getId(), at, p.getLookAngle(), p.level().getGameTime());
        for (var viewer : p.level().players()) {
            if (viewer.position().distanceToSqr(packet.from()) > 64.0 * 64.0) continue;
            if (viewer != p && (!VisionSystem.canSee(viewer, p) || !VisionSystem.canSee(viewer, target))) continue;
            Packets.sendToPlayer(viewer, packet);
        }
    }

    public static void clear(UUID id) {
        CHAINS.keySet().removeIf(p -> p.getUUID().equals(id));
    }
}
