package com.myriad.character.skills.tianxing;

import com.myriad.character.ability.AbilitySkill;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.ability.AbilityVfxGeometry.*;

/** Public lightning must not disclose a second position outside the observer's sight. */
abstract class ThunderSkill extends AbilitySkill {
    ThunderSkill(Definition definition) { super(definition); }

    static boolean visiblePoint(ServerPlayer viewer, Vec3 point) {
        return VisionSystem.canSeePosition(viewer, point)
                && ThunderCircuit.clearBlockLine(viewer, viewer.getEyePosition(), point);
    }

    @Override public final boolean visibleEffect(ServerPlayer viewer, AbilityVfxPayload effect) {
        if (effect.anchor() >= 0) {
            var anchor = viewer.level().getEntity(effect.anchor());
            return anchor == viewer || anchor != null && visiblePoint(viewer, anchor.getBoundingBox().getCenter());
        }
        if (!visiblePoint(viewer, effect.from())) return false;
        // A facing vector or vertical extent is local geometry, not another world target.
        return switch (effect.kind()) {
            case BEAM, TRAIL, FLIGHT -> visiblePoint(viewer, effect.to());
            case ARC -> effect.variant() != ThunderVfxGeometry.RESONANCE || visiblePoint(viewer, effect.to());
            case CHARGE -> ThunderVfxGeometry.judgmentAim(effect) || visiblePoint(viewer, effect.to());
            case BURST -> !ThunderVfxGeometry.overload(effect) || visiblePoint(viewer, effect.to());
            default -> true;
        };
    }
}
