package com.myriad.character.skills.yunsheng;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** E-B 云梭护行：常规 8 格滑行，赴契 12 格飞身赴援；云笙落点与契约队友双圈同步爆盾加速，重叠 +30% 护盾并净化减速。 */
public final class CloudEscortSkill extends AbilitySkill {
    public static final double RANGE = 8.0;
    public static final double COVENANT_RANGE = 12.0;
    public static final double RADIUS = 3.5;
    public static final int DASH_TICKS = 10;
    public static final int SHIELD_TICKS = 60;
    public static final float HASTE = 0.20f;
    public static final int HASTE_TICKS = 30;
    public static final float OVERLAP_SHIELD_BONUS = 0.30f;
    public static final float SELF_SHIELD_RATIO = .65f;

    private static final SupportAmount SHIELD =
            new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 68f, 18f, 0.30f);

    public CloudEscortSkill(Definition definition) {
        super(definition);
    }

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "pointRange", RANGE,
                "covenantRange", COVENANT_RANGE,
                "radius", RADIUS,
                "shieldSeconds", SHIELD_TICKS / 20.0,
                "hastePercent", Math.round(100 * HASTE),
                "hasteSeconds", HASTE_TICKS / 20.0,
                "overlapBonusPercent", Math.round(100 * OVERLAP_SHIELD_BONUS),
                "selfShieldPercent", Math.round(100 * SELF_SHIELD_RATIO));
    }

    @Override
    public List<SupportAmount> supportAmounts() {
        return List.of(SHIELD);
    }

    @Override
    public boolean needsPoint() {
        return true;
    }

    @Override
    public boolean requiresStandingPoint() {
        return true;
    }

    @Override
    public double pointRange(Cast c) {
        ServerPlayer ally = CovenantLink.activeAlly(c.player);
        if (ally != null && ally.distanceToSqr(c.player) <= COVENANT_RANGE * COVENANT_RANGE) {
            return COVENANT_RANGE;
        }
        return RANGE;
    }

    @Override
    public double previewRadius(Cast c) {
        return RADIUS;
    }

    @Override
    public boolean canRelease(Cast c) {
        if (c.data.getBuff("g1_root") != 0 || c.point == null || !AbilityTargeting.clearSegment(c.player, c.point)) {
            return false;
        }
        if (c.point.distanceToSqr(c.player.position()) > RANGE * RANGE + 0.01) {
            ServerPlayer ally = CovenantLink.activeAlly(c.player);
            return ally != null && c.point.distanceToSqr(ally.position()) <= RADIUS * RADIUS + 0.04;
        }
        return true;
    }

    @Override
    public void release(Cast c) {
        boolean extended = c.point.distanceToSqr(c.player.position()) > RANGE * RANGE + .01;
        c.actionDash(c.point.subtract(c.player.position()), DASH_TICKS, 0, (t, first) -> {}, (from, to) -> {
            if (extended && from.distanceToSqr(to) > .0025) {
                AbilityVisuals.emit(c, AbilityVfxGeometry.TRAIL, from.add(0, .7, 0), to.add(0, .7, 0),
                        .22, SpiritCues.EXTENDED, 6, false);
            }
        }, () -> {
            Vec3 landing = c.player.position();
            List<ServerPlayer> selfAllies = c.allies(landing, RADIUS);

            // 若尚未缔结灵契，落地护行到友方英雄时自动结契
            CovenantLink.bindNearestIfAbsent(c.player, selfAllies, landing);

            ServerPlayer linked = CovenantLink.activeAlly(c.player);
            List<ServerPlayer> allyCircle = linked != null ? c.allies(linked.position(), RADIUS) : List.of();
            boolean ringsOverlap = linked != null
                    && landing.distanceToSqr(linked.position()) <= (RADIUS * 2.0) * (RADIUS * 2.0);

            Set<ServerPlayer> allRecipients = new HashSet<>(selfAllies);
            allRecipients.addAll(allyCircle);
            float baseShield = SHIELD.value(c);

            for (ServerPlayer recipient : allRecipients) {
                float amount = ringsOverlap ? baseShield * (1.0f + OVERLAP_SHIELD_BONUS) : baseShield;
                c.shield(recipient, amount * (recipient == c.player ? SELF_SHIELD_RATIO : 1f), SHIELD_TICKS);
                c.slow(recipient, -HASTE, HASTE_TICKS);
                if (ringsOverlap && (recipient == c.player || recipient == linked
                        || (selfAllies.contains(recipient) && allyCircle.contains(recipient)))) {
                    CovenantLink.cleanseSlow(recipient);
                    AbilityVisuals.following(c, AbilityVfxGeometry.SEAL, recipient, .64, SpiritCues.CLEANSE, 10);
                }
            }

            landingRing(c, landing);
            if (linked != null) {
                landingRing(c, linked.position());
            }
        }, false, false);
    }

    private static void landingRing(Cast c, Vec3 center) {
        Vec3 foot = center.add(0, .06, 0);
        AbilityVisuals.emit(c, AbilityVfxGeometry.SEAL, foot, foot.add(c.forward(1)), RADIUS, SpiritCues.LAND, 12, false);
    }

    @Override
    public void present(Cast c) {
        AbilityVisuals.seal(c, c.player.position(), 0.69, false);
    }

    @Override
    public void selectionPose(Cast c, boolean selecting) {
        WarSpiritHandCues.aim(c, selecting);
        com.myriad.network.payload.WeaponPosePayload.play(c.player,
                selecting ? com.myriad.network.payload.WeaponPosePayload.Move.FOLLOW_READY
                        : com.myriad.network.payload.WeaponPosePayload.Move.RELAX,
                selecting ? 12 : 3);
    }

    @Override
    public void dashPose(Cast c, DashPose phase, Vec3 direction) {
        WarSpiritHandCues.dash(c, phase, false);
        switch (phase) {
            case START -> com.myriad.network.payload.WeaponPosePayload.aimed(c.player,
                    com.myriad.network.payload.WeaponPosePayload.Move.IAI_DASH, DASH_TICKS + 2, direction);
            case MOVING -> {
                if (c.now() % 2 == 0) {
                    com.myriad.network.payload.WeaponPosePayload.aimed(c.player,
                            com.myriad.network.payload.WeaponPosePayload.Move.IAI_DASH, 6, direction);
                }
            }
            case FINISH -> com.myriad.network.payload.WeaponPosePayload.play(c.player,
                    com.myriad.network.payload.WeaponPosePayload.Move.IAI_FINISH, 9);
            case CANCEL -> com.myriad.network.payload.WeaponPosePayload.play(c.player,
                    com.myriad.network.payload.WeaponPosePayload.Move.RELAX, 3);
        }
    }
}
