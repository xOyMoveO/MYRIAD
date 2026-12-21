package com.myriad.game.combat;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.Skill;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Shared behavioral assertions for GameTests: verifies preconditions, real cast/input triggers,
 * hit targets, threshold boundaries, same-coordinate direct-vs-blocked parity, and diagnostic failure output.
 */
public final class BehaviorAssertions {
    private BehaviorAssertions() {}

    public record CastSnapshot(String skillId, float manaBefore, int cdBefore, boolean channelingBefore,
                               boolean movingBefore, long tick) {}

    public record TargetSnapshot(String name, float hp, float shield, Vec3 pos, boolean alive) {}

    public static TargetSnapshot snapshotTarget(LivingEntity target, String label) {
        return new TargetSnapshot(label, target.getHealth(), ModShieldSystem.value(target),
                target.position(), target.isAlive());
    }

    /** Verifies actor and skill preconditions before issuing a cast so a silent no-op is never mistaken for pass. */
    public static CastSnapshot requireCastReady(GameTestHelper h, ServerPlayer actor, int slot,
                                                String expectedRole, String context) {
        PlayerData data = PlayerDataProvider.get(actor);
        Skill skill = FirstGroupSkills.resolve(CharacterType.byId(data.getCharacterId()), slot, data.getSkillLevels());
        boolean roleOk = expectedRole.equals(data.getCharacterId());
        boolean skillOk = skill != null && data.skillLevel(skill.getId()) > 0;
        int cd = skill == null ? -1 : data.getCooldown(skill.getId());
        float mana = data.getMana();
        float cost = skill == null ? 0f : skill.getManaCost();
        boolean ready = actor.isAlive() && roleOk && skillOk && cd == 0 && mana >= cost
                && data.getBuff("g1_stun") == 0;
        h.assertTrue(ready, context + " [precondition failed] " + actorDiag(actor, skill));
        return new CastSnapshot(skill.getId(), mana, cd, AbilityRuntime.channeling(actor),
                AbilityRuntime.moving(actor), actor.level().getGameTime());
    }

    /** Casts through the real SkillSystem entry and confirms the cast actually started or paid. */
    public static CastSnapshot castAndConfirm(GameTestHelper h, ServerPlayer actor, int slot,
                                              String expectedRole, boolean confirmPoint, String context) {
        CastSnapshot before = requireCastReady(h, actor, slot, expectedRole, context);
        SkillSystem.cast(actor, slot);
        if (confirmPoint && PlayerDataProvider.get(actor).getPlacementType() != 0) {
            AbilityRuntime.confirm(actor);
        }
        PlayerData data = PlayerDataProvider.get(actor);
        boolean triggered = data.getCooldown(before.skillId()) > before.cdBefore()
                || data.getMana() < before.manaBefore()
                || AbilityRuntime.channeling(actor)
                || AbilityRuntime.moving(actor)
                || data.getPlacementType() != 0;
        h.assertTrue(triggered, context + " [cast did not trigger] before=" + before + " after=" + actorDiag(actor, null));
        return before;
    }

    /** Verifies exact health loss within tolerance and prints full actor/target state on mismatch. */
    public static void assertHealthLoss(GameTestHelper h, LivingEntity target, float hpBefore,
                                        double expectedLoss, double tolerance, String context) {
        double actualLoss = hpBefore - target.getHealth();
        h.assertTrue(Math.abs(actualLoss - expectedLoss) <= tolerance,
                context + " [health loss mismatch] expected=" + expectedLoss + " actual=" + actualLoss
                        + " tolerance=" + tolerance + " " + targetDiag(target));
    }

    /** Verifies minimum health loss (target was genuinely damaged). */
    public static void assertDamaged(GameTestHelper h, LivingEntity target, float hpBefore,
                                     double minLoss, String context) {
        double actualLoss = hpBefore - target.getHealth();
        h.assertTrue(actualLoss >= minLoss,
                context + " [expected target damage] min=" + minLoss + " actual=" + actualLoss
                        + " " + targetDiag(target));
    }

    /** Verifies neither health nor shield changed (used for miss, block, occlusion, and out-of-range cases). */
    public static void assertNoDamage(GameTestHelper h, LivingEntity target, float hpBefore,
                                      float shieldBefore, String context) {
        double hpLoss = hpBefore - target.getHealth();
        double shieldLoss = shieldBefore - ModShieldSystem.value(target);
        h.assertTrue(Math.abs(hpLoss) <= 0.05 && Math.abs(shieldLoss) <= 0.05,
                context + " [unexpected damage] hpLoss=" + hpLoss + " shieldLoss=" + shieldLoss
                        + " " + targetDiag(target));
    }

    /**
     * Same-coordinate direct vs intercepted verification: confirms the unobstructed baseline genuinely
     * hit the target at identical relative offset, while the obstructed counterpart dealt zero damage.
     */
    public static void assertDirectVsIntercepted(GameTestHelper h,
                                                 LivingEntity directTarget, float directHpBefore, double minDirectLoss,
                                                 LivingEntity blockedTarget, float blockedHpBefore, float blockedShieldBefore,
                                                 boolean barrierPresent, String context) {
        h.assertTrue(barrierPresent, context + " [barrier missing on obstructed lane]");
        assertDamaged(h, directTarget, directHpBefore, minDirectLoss, context + " (direct control)");
        assertNoDamage(h, blockedTarget, blockedHpBefore, blockedShieldBefore, context + " (intercepted lane)");
    }

    /** Verifies a strict boundary pair (e.g. 49 vs 50 Valor): low side stays inactive while high side triggers. */
    public static void assertThresholdCross(GameTestHelper h, boolean lowTriggered, boolean highTriggered,
                                            String lowDesc, String highDesc, String context) {
        h.assertTrue(!lowTriggered, context + " [below-threshold unexpectedly triggered] " + lowDesc);
        h.assertTrue(highTriggered, context + " [at-threshold failed to trigger] " + highDesc);
    }

    /** Verifies native melee reach matches expectation before/after an empowered basic attack. */
    public static void assertInteractionRange(GameTestHelper h, ServerPlayer actor, LivingEntity target,
                                              double expectedRange, boolean expectedReachable, String context) {
        double actualRange = actor.entityInteractionRange();
        boolean actualReachable = actor.isWithinEntityInteractionRange(target, 0);
        h.assertTrue(Math.abs(actualRange - expectedRange) <= 0.08 && actualReachable == expectedReachable,
                context + " [reach mismatch] expectedRange=" + expectedRange + " actualRange=" + actualRange
                        + " expectedReachable=" + expectedReachable + " actualReachable=" + actualReachable
                        + " distance=" + actor.position().distanceTo(target.position()));
    }

    public static String actorDiag(ServerPlayer actor, Skill skill) {
        PlayerData data = PlayerDataProvider.get(actor);
        String skillInfo = skill == null ? "" : " skill=" + skill.getId()
                + " rank=" + data.skillLevel(skill.getId())
                + " cd=" + data.getCooldown(skill.getId())
                + " cost=" + skill.getManaCost();
        return "actor={role=" + data.getCharacterId() + " lv=" + data.getLevel()
                + " alive=" + actor.isAlive() + " mana=" + data.getMana()
                + " pos=" + actor.position() + " yaw=" + actor.getYRot()
                + " channeling=" + AbilityRuntime.channeling(actor)
                + " moving=" + AbilityRuntime.moving(actor)
                + " stun=" + data.getBuff("g1_stun")
                + " placement=" + data.getPlacementType() + skillInfo + "}";
    }

    public static String targetDiag(LivingEntity target) {
        String buffs = "";
        if (target instanceof ServerPlayer sp) {
            PlayerData d = PlayerDataProvider.get(sp);
            buffs = " root=" + d.getBuff("g1_root") + " stun=" + d.getBuff("g1_stun");
        }
        return "target={alive=" + target.isAlive() + " hp=" + target.getHealth()
                + " shield=" + ModShieldSystem.value(target)
                + " pos=" + target.position() + buffs + "}";
    }
}
