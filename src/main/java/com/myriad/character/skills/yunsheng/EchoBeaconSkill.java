package com.myriad.character.skills.yunsheng;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.myriad.combat.DamageCalc.Kind.MAGIC;

/** E-A 回音界标：8 秒空中铃台，作为高优先级实体分身源/第三角余波源；契约队友入阵享 +15% 移速与 +25% 护盾加成。 */
public final class EchoBeaconSkill extends AbilitySkill {
    public static final double RANGE = 14.0;
    public static final double RADIUS = 4.0;
    public static final int FIELD_TICKS = 160;
    public static final int SHIELD_INTERVAL = 20;
    public static final int POLL_INTERVAL = 4;
    public static final int SHIELD_TICKS = 25;
    public static final float SLOW = 0.30f;
    public static final int SLOW_TICKS = 20;
    public static final float ALLY_HASTE = 0.15f;
    public static final int ALLY_HASTE_TICKS = 25;
    public static final float ALLY_SHIELD_BONUS = 0.18f;
    public static final float SELF_SHIELD_RATIO = 0.45f;
    public static final float REFRESH_RATIO = 0.28f;

    private static final SupportAmount SHIELD =
            new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 34f, 8.5f, 0.125f);

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 30, 11, 0.20f).segment("skill.myriad.damage.segment.entry", 1);

    public EchoBeaconSkill(Definition definition) {
        super(definition);
    }

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.ofEntries(
                Map.entry("pointRange", RANGE),
                Map.entry("radius", RADIUS),
                Map.entry("fieldSeconds", FIELD_TICKS / 20.0),
                Map.entry("shieldSeconds", SHIELD_TICKS / 20.0),
                Map.entry("slowPercent", Math.round(100 * SLOW)),
                Map.entry("slowSeconds", SLOW_TICKS / 20.0),
                Map.entry("allyHastePercent", Math.round(100 * ALLY_HASTE)),
                Map.entry("allyShieldBonusPercent", Math.round(100 * ALLY_SHIELD_BONUS)),
                Map.entry("selfShieldPercent", Math.round(100 * SELF_SHIELD_RATIO)),
                Map.entry("refreshPercent", Math.round(100 * REFRESH_RATIO)),
                Map.entry("echoRange", CovenantLink.BEACON_ECHO_RANGE));
    }

    @Override
    public List<SupportAmount> supportAmounts() {
        return List.of(SHIELD);
    }

    @Override
    public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override
    public boolean needsPoint() {
        return true;
    }

    @Override
    public double pointRange(Cast c) {
        return RANGE;
    }

    @Override
    public double previewRadius(Cast c) {
        return RADIUS;
    }

    @Override
    public void release(Cast c) {
        c.offensiveAction();
        Vec3 at = c.point;
        var hit = new HashSet<UUID>();
        Vec3 facing = c.forward(1);
        CovenantLink.placeBeacon(c.player, at, FIELD_TICKS);
        float opening = SHIELD.value(c);
        shieldField(c, at, opening);

        c.tickFor(FIELD_TICKS, a -> {
            ServerPlayer linked = CovenantLink.activeAlly(c.player);
            if (a > 0 && a % SHIELD_INTERVAL == 0) {
                shieldField(c, at, opening * REFRESH_RATIO);
            }
            if (a % POLL_INTERVAL == 0) {
                if (linked != null && linked.position().distanceToSqr(at) <= RADIUS * RADIUS && c.player.hasLineOfSight(linked)) {
                    c.slow(linked, -ALLY_HASTE, ALLY_HASTE_TICKS);
                }
                for (var t : c.enemies(at, RADIUS)) {
                    if (hit.add(t.getUUID())) {
                        c.damage(t, DAMAGE.value(c), DAMAGE.kind());
                        c.slow(t, SLOW, SLOW_TICKS);
                        AbilityVisuals.following(c, AbilityVfxGeometry.SEAL, t, .6, SpiritCues.ENTRY, 9);
                    }
                }
            }
            if (a == 80) {
                beacon(c, at, facing);
            }
        });
    }

    private static void shieldField(Cast c, Vec3 at, float baseShield) {
        ServerPlayer linked = CovenantLink.activeAlly(c.player);
        for (var ally : c.allies(at, RADIUS)) {
            float amount = ally == c.player ? baseShield * SELF_SHIELD_RATIO
                    : ally == linked ? baseShield * (1.0f + ALLY_SHIELD_BONUS) : baseShield;
            c.shield(ally, amount, SHIELD_TICKS);
        }
        AbilityVisuals.burst(c, at, RADIUS);
    }

    @Override
    public void present(Cast c) {
        WarSpiritHandCues.cast(c);
        com.myriad.network.payload.WeaponPosePayload.play(c.player, com.myriad.network.payload.WeaponPosePayload.Move.IAI_RISE, 10);
        AbilityVisuals.field(c, c.point, RADIUS, 80);
    }

    @Override
    public void selectionPose(Cast c, boolean selecting) {
        WarSpiritHandCues.aim(c, selecting);
        com.myriad.network.payload.WeaponPosePayload.play(c.player,
                selecting ? com.myriad.network.payload.WeaponPosePayload.Move.LINE_READY
                        : com.myriad.network.payload.WeaponPosePayload.Move.RELAX,
                selecting ? 12 : 3);
    }

    private static void beacon(Cast c, Vec3 at, Vec3 forward) {
        Vec3 foot = at.add(0, 0.06, 0);
        AbilityVisuals.emit(c, AbilityVfxGeometry.SEAL, foot, foot.add(forward), RADIUS, 360, 80, false);
    }
}
