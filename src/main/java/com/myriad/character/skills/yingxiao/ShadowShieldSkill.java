package com.myriad.character.skills.yingxiao;

import static com.myriad.registry.ModSounds.Night.*;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.server.level.ServerPlayer;
import com.myriad.network.payload.NightSkillViewPayload;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** R-B「换影绝尘」：受控时也可施放，立即解控并与 18 格内安全影分身换位（无影分身则原地留 4.5s 影并反冲 5.5 格），在两处同步爆发 3.5 格双影反斩并获 2s +25% 移速与 1s 短隐身。 */
public final class ShadowShieldSkill extends AbilitySkill {
    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.physicalFromSpell(140, 65f, .95f, .6f);

    public static final double SPIN_RADIUS = 3.5;
    public static final float OVERLAP_RATIO = 0.40f;
    public static final float SLOW_RATE = 0.35f;
    public static final int SLOW_TICKS = 30;
    public static final double RECOIL_DISTANCE = 5.5;
    public static final int RECOIL_TICKS = 3;
    public static final float HASTE_RATE = 0.25f;
    public static final int HASTE_TICKS = 40;
    public static final int INVIS_TICKS = 20;

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "linkRange", ShadowClones.LINK_RANGE,
                "cloneSeconds", ShadowClones.REGULAR_TICKS / 20.0,
                "recoilDistance", RECOIL_DISTANCE,
                "radius", SPIN_RADIUS,
                "overlapPercent", Math.round(100 * OVERLAP_RATIO),
                "slowPercent", Math.round(100 * SLOW_RATE),
                "slowSeconds", SLOW_TICKS / 20.0,
                "hastePercent", Math.round(100 * HASTE_RATE),
                "hasteSeconds", HASTE_TICKS / 20.0,
                "invisSeconds", INVIS_TICKS / 20.0);
    }

    @Override public boolean hasOwnCastSound() { return true; }
    @Override public boolean requiresStandingPoint() { return true; }

    public ShadowShieldSkill(Definition definition){super(definition);}

    @Override public boolean canCastWhileControlled(){return true;}
    @Override public void present(Cast c){NightVisuals.shield(c);
        NightSkillPresentation.play(c, NightSkillViewPayload.SHIELD, 14);}
    @Override public void release(Cast c){
        c.offensiveAction();
        AbilityRuntime.cleanseControls(c.player, false);
        c.haste(HASTE_RATE, HASTE_TICKS);
        c.player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, INVIS_TICKS, 0, false, false, true));
        c.buff(getId(), HASTE_TICKS);

        ShadowClones.Clone swapTarget = ShadowClones.findForSwap(c.player);
        if (swapTarget != null) {
            Vec3 oldPos = c.player.position();
            Vec3 swapPos = swapTarget.pos();
            var departing = NightAudio.listeners(c, oldPos);
            ShadowClones.Clone movedClone = ShadowClones.relocate(c.player, swapTarget, oldPos);
            c.player.teleportTo(swapPos.x, swapPos.y, swapPos.z);
            c.player.setDeltaMovement(Vec3.ZERO);
            c.player.syncVelocity = true;
            c.player.resetFallDistance();
            NightAudio.send(departing, oldPos, RETURN_VANISH);
            NightAudio.play(c, swapPos, RETURN_ARRIVE);
            triggerTwinSpin(c, c.player.position(), movedClone != null ? movedClone.pos() : oldPos);
            return;
        }

        Vec3 startPos = c.player.position();
        ShadowClones.Clone leftClone = ShadowClones.spawnRegular(c.player, startPos);
        Vec3 input = c.player.getLastClientMoveIntent().multiply(1, 0, 1);
        Vec3 dir = input.lengthSqr() > 0.001 ? input.normalize() : c.forward(-1);
        c.actionDash(dir.scale(RECOIL_DISTANCE), RECOIL_TICKS, 0, (t, first) -> {},
                () -> triggerTwinSpin(c, c.player.position(), leftClone.pos()), false, false);
    }

    @Override public boolean visibleEffect(ServerPlayer viewer, AbilityVfxPayload effect) {
        // Show the settled circles, never a breadcrumb trail during the concealed recoil.
        return effect.kind() != AbilityVfxGeometry.TRAIL || viewer.getId() == effect.owner();
    }

    private void triggerTwinSpin(Cast c, Vec3 bodyPos, Vec3 clonePos) {
        NightVisuals.twinSpin(c, bodyPos, clonePos, SPIN_RADIUS);
        NightAudio.play(c, bodyPos, BLINK);
        NightAudio.play(c, clonePos, CONTACT);
        float full = DAMAGE.value(c);
        Set<UUID> hitByBody = new HashSet<>();
        for (LivingEntity enemy : ShadowClones.enemiesVisibleFrom(c, bodyPos, SPIN_RADIUS)) {
            if (c.damageRapid(enemy, full, DAMAGE.kind())) {
                hitByBody.add(enemy.getUUID());
                c.slow(enemy, SLOW_RATE, SLOW_TICKS);
            }
        }
        ShadowClones.withCloneOrigin(clonePos, () -> {
            for (LivingEntity enemy : ShadowClones.enemiesVisibleFrom(c, clonePos, SPIN_RADIUS)) {
                float ratio = hitByBody.contains(enemy.getUUID()) ? OVERLAP_RATIO : 1.0f;
                if (c.damageRapid(enemy, full * ratio, DAMAGE.kind())) {
                    c.slow(enemy, SLOW_RATE, SLOW_TICKS);
                }
            }
        });
    }
}
