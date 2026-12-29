package com.myriad.character.skills.yingxiao;

import static com.myriad.registry.ModSounds.Night.*;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import java.util.Map;

/** E-A「影袭」：向突进起点留 4.5s 常规影分身并突进 9 格；背后命中首个目标减速 40% 1s，命中敌方英雄由起点影分身补挥 45% 顺劈残影（触发背刺返 2s CD）。 */
public final class ShadowAssaultSkill extends AbilitySkill {
    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.physicalFromSpell(70, 25, .8f, .5f);

    public static final double DASH_DISTANCE = 9;
    public static final int DASH_TICKS = 5;
    public static final float CLEAVE_RATIO = 0.45f;
    public static final float BACKSTAB_SLOW = 0.40f;
    public static final int BACKSTAB_SLOW_TICKS = 20;
    public static final int BACKSTAB_CD_REFUND_TICKS = 40;

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "distance", DASH_DISTANCE,
                "cloneSeconds", ShadowClones.REGULAR_TICKS / 20.0,
                "slowPercent", Math.round(100 * BACKSTAB_SLOW),
                "slowSeconds", BACKSTAB_SLOW_TICKS / 20.0,
                "cleavePercent", Math.round(100 * CLEAVE_RATIO),
                "cdRefundSeconds", BACKSTAB_CD_REFUND_TICKS / 20.0);
    }

    @Override public boolean hasOwnCastSound() { return true; }

    public ShadowAssaultSkill(Definition definition){super(definition);}
    @Override public void present(Cast c){NightVisuals.assault(c);
        NightSkillPresentation.play(c,com.myriad.network.payload.NightSkillViewPayload.DASH,10);}
    @Override public boolean canRelease(Cast c){return c.data.getBuff("g1_root")==0;}
    @Override public void dashPose(Cast c, DashPose phase, Vec3 direction) {
        if (phase == DashPose.START) NightAudio.play(c, c.player.position(), DASH);
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        ShadowClones.Clone startClone = ShadowClones.spawnRegular(c.player, c.player.position());
        long[] nextContact = {Long.MIN_VALUE};
        boolean[] slowApplied = {false};
        boolean[] cdRefunded = {false};
        c.actionDash(c.forward(DASH_DISTANCE), DASH_TICKS, 1.2, (target, first) -> {
            boolean bodyBehind = c.behind(target);
            if (c.damage(target, DAMAGE.value(c), DAMAGE.kind()) && c.now() >= nextContact[0]) {
                NightAudio.impact(c, target, CONTACT);
                nextContact[0] = c.now() + 3;
            }
            if (first && bodyBehind) {
                refundCooldownOnce(c, cdRefunded);
                if (!slowApplied[0]) {
                    slowApplied[0] = true;
                    c.slow(target, BACKSTAB_SLOW, BACKSTAB_SLOW_TICKS);
                }
            }
            if (first && target.isAlive() && c.hero(target)) {
                Vec3 clonePos = startClone.pos();
                NightVisuals.cloneCleave(c, clonePos, target);
                ShadowClones.withCloneOrigin(clonePos, () -> {
                    if (ShadowClones.isBehind(clonePos, target)) {
                        refundCooldownOnce(c, cdRefunded);
                    }
                    c.damageRapid(target, DAMAGE.value(c) * CLEAVE_RATIO, DAMAGE.kind());
                });
            }
        }, () -> {}, false, false);
    }

    private void refundCooldownOnce(Cast c, boolean[] refunded) {
        if (refunded[0]) return;
        refunded[0] = true;
        PlayerData data = PlayerDataProvider.get(c.player);
        int cd = data.getCooldown(getId());
        if (cd > 0) data.setCooldown(getId(), Math.max(0, cd - BACKSTAB_CD_REFUND_TICKS));
    }
}
