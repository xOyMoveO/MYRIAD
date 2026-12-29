package com.myriad.character.skills.lingyuan;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.InputFailure;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import static com.myriad.combat.DamageCalc.Kind.*;

/**
 * Q: 破云式 — 7-block horizontal dash (6 action ticks, spell-power-to-physical damage).
 * Embeds 1 sword at start position + 2nd sword ~2 blocks behind first enemy hero hit (max 2 per cast).
 * W Sword Lock refunds 30% of Q remaining cooldown.
 */
public final class CloudBreakSkill extends AbilitySkill {
    public static final int DASH_TICKS = 6;
    public static final double DASH_RANGE = 7, HIT_RADIUS = 1.2, BEHIND_HERO_OFFSET = 2.0, SWORD_LOCK_CD_REFUND = 0.30;

    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.spellPower(PHYSICAL, 60, 20, .50f);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("range", DASH_RANGE, "refund_pct", SWORD_LOCK_CD_REFUND * 100);
    }

    public CloudBreakSkill(Definition definition) {
        super(definition);
    }

    public static void onSwordLock(ServerPlayer player) {
        if (player == null) return;
        PlayerData data = PlayerDataProvider.get(player);
        int rem = data.getCooldown("g2_lingyuan_n1");
        if (rem > 0) {
            int next = Math.max(0, rem - (int) Math.round(rem * SWORD_LOCK_CD_REFUND));
            data.setCooldown("g2_lingyuan_n1", next);
            if (player.connection != null) PlayerDataProvider.syncToClient(player);
        }
    }

    @Override public boolean canRelease(Cast c) {
        return c.data.getBuff("g1_root") == 0 && AbilityTargeting.clearSweep(c.player, c.forward(DASH_RANGE / DASH_TICKS));
    }

    @Override public InputFailure releaseRejection(Cast c) {
        return c.data.getBuff("g1_root") > 0 ? InputFailure.ROOT : InputFailure.TARGET;
    }

    @Override public void dashPose(Cast c, DashPose phase, Vec3 direction) {
        LingyuanHandCues.dash(c, phase);
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        Vec3 startPos = c.player.position();
        Vec3 dir = c.forward(1);
        SwordVisuals.placement(c, EmbeddedSwords.embed(c.player, startPos, startPos), SwordVisuals.DASH_START);

        boolean[] embeddedHeroSword = {false};
        float dmg = DAMAGE.value(c);
        c.actionDash(c.forward(DASH_RANGE), DASH_TICKS, HIT_RADIUS, (t, first) -> {
            if (c.damage(t, dmg, DAMAGE.kind())) {
                SwordVisuals.dashHit(c, t.position().add(0, .8, 0));
            }
            if (!embeddedHeroSword[0] && c.hero(t)) {
                embeddedHeroSword[0] = true;
                SwordVisuals.placement(c, EmbeddedSwords.embed(c.player,
                        t.position().add(dir.scale(BEHIND_HERO_OFFSET)), t.position()), SwordVisuals.DASH_BEHIND);
            }
        }, () -> {}, false, false);
    }

    @Override public void present(Cast c) {
        SwordVisuals.dash(c);
    }
}
