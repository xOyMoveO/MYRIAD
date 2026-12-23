package com.myriad.character.skills.keheng;

import com.myriad.character.ability.*;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** Visual-only thin rapier thrust and tip contact; vanilla still picks exactly one melee target. */
public final class KehengBasic {
    private KehengBasic(){}

    public static Vec3 tipContactPoint(ServerPlayer p, LivingEntity target) {
        Vec3 eye = p.getEyePosition();
        Vec3 center = target.getBoundingBox().getCenter();
        var clipped = target.getBoundingBox().inflate(0.06).clip(eye, center);
        if (clipped.isPresent()) return clipped.get();
        Vec3 delta = center.subtract(eye);
        if (delta.lengthSqr() < 1E-8) return center;
        return eye.add(delta.normalize().scale(Math.max(0.35, delta.length() - target.getBbWidth() * 0.45)));
    }

    public static void contact(ServerPlayer p, LivingEntity target) {
        if (!"keheng".equals(com.myriad.player.PlayerDataProvider.get(p).getCharacterId())) return;
        var c = AbilityRuntime.context(p, com.myriad.character.FirstGroupSkills.node("keheng", 2));
        Vec3 eye = p.getEyePosition();
        Vec3 at = tipContactPoint(p, target);
        Vec3 dir = at.subtract(eye);
        Vec3 heading = dir.lengthSqr() < 1E-8 ? p.getLookAngle() : dir.normalize();
        Vec3 tipStart = eye.add(heading.scale(Math.min(0.45, dir.length() * 0.4)));
        AbilityVisuals.emit(c, AbilityVfxGeometry.BEAM, tipStart, at, .025, KehengVfx.BASIC, 2, false);
        AbilityVisuals.emit(c, AbilityVfxGeometry.BURST, at, at.add(heading), .3, KehengVfx.BASIC, 3, false);
        KehengAudio.playAt(p.level(), at, "hit", 0.34f, 1.32f);
    }

    public static void swing(ServerPlayer p) {
        if (!"keheng".equals(com.myriad.player.PlayerDataProvider.get(p).getCharacterId())) return;
        var c = AbilityRuntime.context(p, com.myriad.character.FirstGroupSkills.node("keheng", 2));
        WeaponPosePayload.play(p, Move.RAPIER, 7);
        AbilityVisuals.emit(c, AbilityVfxGeometry.BEAM, p.getEyePosition().add(p.getLookAngle().scale(.3)),
                p.getEyePosition().add(p.getLookAngle().scale(1.1)), .03, KehengVfx.BASIC, 3, false);
        KehengAudio.play(p, "cast", 0.24f, 1.38f);
    }
}
