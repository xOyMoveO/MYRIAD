package com.myriad.character.skills.yingxiao;

import static com.myriad.registry.ModSounds.Night.*;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.network.payload.NightSkillViewPayload;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import java.util.Map;

/** E-B「回影」：向 7 格选点突进并在起点留 4.5s 常规影分身；存续期内（≤18 格安全落点且未被禁锢）可二段回影，在离开点留 1.5s 残影造成 40% AoE 物理伤害并可供 Q 同步甩匕。 */
public final class ShadowReturnSkill extends AbilitySkill {
    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.physicalFromSpell(55, 22.5f, .65f, .5f);

    public static final double DASH_DISTANCE = 7;
    public static final int DASH_TICKS = 4;
    public static final double RETURN_AOE_RADIUS = 2.5;
    public static final float RETURN_AOE_RATIO = 0.40f;

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "distance", DASH_DISTANCE,
                "cloneSeconds", ShadowClones.REGULAR_TICKS / 20.0,
                "linkRange", ShadowClones.LINK_RANGE,
                "remnantSeconds", ShadowClones.REMNANT_TICKS / 20.0,
                "remnantRadius", RETURN_AOE_RADIUS,
                "remnantPercent", Math.round(100 * RETURN_AOE_RATIO));
    }

    @Override public boolean hasOwnCastSound() { return true; }

    public ShadowReturnSkill(Definition definition){super(definition);}
    @Override public void present(Cast c){NightVisuals.returnAnchor(c);
        NightSkillPresentation.play(c, NightSkillViewPayload.RETURN,9);}
    @Override public boolean requiresStandingPoint(){return true;}
    @Override public boolean needsPoint(){return true;} @Override public double pointRange(Cast c){return DASH_DISTANCE;}
    @Override public boolean canRelease(Cast c){return c.data.getBuff("g1_root")==0;}
    @Override public void dashPose(Cast c, DashPose phase, Vec3 direction) {
        if (phase == DashPose.START) NightAudio.play(c, c.player.position(), OUT);
    }

    @Override public void release(Cast c) {
        ShadowClones.Clone anchor = ShadowClones.spawnRegular(c.player, c.player.position());
        var m = c.memory();
        m.count = anchor.id();
        m.point = anchor.pos();
        m.until = anchor.expiresAt();
        c.buff(getId() + "_recast", ShadowClones.REGULAR_TICKS);
        c.actionDash(c.point.subtract(c.player.position()), DASH_TICKS, 1.2,
                (t, first) -> c.damage(t, DAMAGE.value(c), DAMAGE.kind()), () -> {}, false, false);
    }

    @Override public boolean recastAvailable(Cast c) {
        var m = c.memory();
        if (m.until <= c.now() || m.count <= 0) return false;
        ShadowClones.Clone clone = ShadowClones.get(c.player, m.count);
        if (clone == null || clone.level() != c.player.level()) return false;
        return clone.pos().distanceToSqr(c.player.position()) <= ShadowClones.LINK_RANGE_SQR + 1.0E-4
                && c.safe(clone.pos());
    }

    @Override public void recast(Cast c) {
        var data = PlayerDataProvider.get(c.player);
        if (!recastAvailable(c) || data.getBuff("g1_root") > 0 || data.getBuff("g1_stun") > 0) return;
        var m = c.memory();
        ShadowClones.Clone clone = ShadowClones.get(c.player, m.count);
        if (clone == null || !c.safe(clone.pos())) return;
        Vec3 dest = clone.pos();
        Vec3 from = c.player.position();
        AbilityVisuals.beam(c, from.add(0, .45, 0), dest.add(0, .45, 0), .15);
        AbilityVisuals.burst(c, dest, .6);
        var departing = NightAudio.listeners(c, from);
        c.player.teleportTo(dest.x, dest.y, dest.z);
        if (c.player.position().distanceToSqr(dest) < 1.0e-6) {
            NightAudio.send(departing, from, RETURN_VANISH);
            NightAudio.play(c, dest, RETURN_ARRIVE);
            ShadowClones.Clone remnant = ShadowClones.spawnRemnant(c.player, from);
            NightVisuals.remnantStrike(c, remnant.pos(), RETURN_AOE_RADIUS);
            ShadowClones.withCloneOrigin(remnant.pos(), () -> {
                float aoe = DAMAGE.value(c) * RETURN_AOE_RATIO;
                for (LivingEntity enemy : ShadowClones.enemiesVisibleFrom(c, remnant.pos(), RETURN_AOE_RADIUS)) {
                    c.damageRapid(enemy, aoe, DAMAGE.kind());
                }
            });
        }
        m.until = 0;
        m.point = null;
        m.count = 0;
        c.buff(getId() + "_recast", 0);
        NightSkillPresentation.play(c, NightSkillViewPayload.RETURN, 8);
    }
}
