package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.rework.FirstGroupSkills;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.ability.AbilityVfxGeometry.*;

/** Visual cues follow the same contacts and clipped paths used by Cendu's skills. */
public final class CenduVfx {
    public static final int THEME = 15;
    public static final int TIP = 1, BASIC = 2, LOCKED = 3, BRACED = 4;

    private CenduVfx() {}

    static void charge(Cast c, Vec3 aim, double size, int life) {
        Vec3 facing = aim.normalize();
        Vec3 side = facing.cross(new Vec3(0, 1, 0)).normalize();
        double handOffset = c.player.getMainArm() == HumanoidArm.LEFT ? -.32 : .32;
        Vec3 point = c.player.getEyePosition().add(0, -.24, 0).add(facing.scale(.92)).add(side.scale(handOffset));
        AbilityVisuals.emit(c, CHARGE, point, point.add(facing), size, 0, life, false);
    }

    static void thrust(Cast c, Vec3 from, Vec3 to) {
        AbilityVisuals.emit(c, BEAM, from, to, c.skill.index() == 7 ? .24 : .16, 0, 7, false);
    }

    static void impact(Cast c, LivingEntity target, Vec3 point, boolean tip) {
        var box = target.getBoundingBox();
        Vec3 surface = new Vec3(Math.clamp(point.x, box.minX, box.maxX),
                Math.clamp(point.y, box.minY, box.maxY), Math.clamp(point.z, box.minZ, box.maxZ));
        Vec3 heading = surface.subtract(c.player.getEyePosition()).normalize();
        AbilityVisuals.emit(c, BURST, surface, surface.add(heading), tip ? .54 : .34,
                tip ? TIP : 0, tip ? 10 : 7, false);
    }

    static void refund(Cast c) {
        Vec3 at = c.player.position().add(0, .12, 0);
        AbilityVisuals.emit(c, SEAL, at, at.add(SpearCombat.aimFlat(c)), .8, 0, 9, false);
    }

    public static void basicHit(ServerPlayer player, LivingEntity target) {
        if (!CenduRework.holdsSpear(player)) return;
        Cast c = AbilityRuntime.context(player, FirstGroupSkills.node(CenduRework.ID, 2));
        Vec3 center = target.getBoundingBox().getCenter();
        Vec3 forward = center.subtract(player.getEyePosition()).normalize();
        Vec3 contact = center.subtract(forward.scale(target.getBbWidth() * .38));
        AbilityVisuals.emit(c, BURST, contact, contact.add(forward), .28, BASIC, 6, false);
    }
}
