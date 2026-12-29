package com.myriad.character.skills.xuanchen;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.HeroProjectileTuning;
import net.minecraft.sounds.SoundEvents;

import java.util.List;
import java.util.Map;

import static com.myriad.combat.DamageCalc.Kind.MAGIC;

/** Q 灵缚：14 格锁链，命中首个合法敌人造成魔法伤害与 1.25s 禁锢；穿门后刷新 14 格射程、弹速/伤害 +25%、禁锢延长至 1.60s。 */
public final class SpiritBindSkill extends AbilitySkill {
    public static final double RANGE = 14.0;
    public static final double SPEED = 1.25;
    public static final double PADDING = 0.9;
    public static final int ROOT_TICKS = 25;
    public static final int PORTAL_ROOT_BONUS_TICKS = 7;

    public static int rootTicks(int rank) { return ROOT_TICKS; }
    public static int portaledRootTicks() { return ROOT_TICKS + PORTAL_ROOT_BONUS_TICKS; }
    public static double speedBlocksPerTick() { return SPEED * HeroProjectileTuning.SPEED; }
    public static double entityPaddingBlocks() { return PADDING * HeroProjectileTuning.ENTITY_PADDING; }

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "projectileRange", RANGE,
                "projectileSpeed", speedBlocksPerTick() * 20,
                "projectilePadding", entityPaddingBlocks(),
                "rootSeconds", ROOT_TICKS / 20.0,
                "portaledRootSeconds", portaledRootTicks() / 20.0);
    }

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 45, 18.75f, 0.55f);

    @Override
    public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    public SpiritBindSkill(Definition definition) {
        super(definition);
    }

    @Override
    public void present(Cast c) {
        AbilityVisuals.seal(c, c.player.position(), 0.6, false);
    }

    @Override
    public void release(Cast c) {
        c.offensiveAction();
        InkCastCues.release(c);
        InkVisuals.soundAt(c, c.player.getEyePosition(), SoundEvents.BOOK_PAGE_TURN, 0.58f, 1.08f);
        float baseDamage = DAMAGE.value(c);
        InkPortals.launchRefractable(c, c.player.getLookAngle(), RANGE, SPEED, PADDING, (target, contact, portaled) -> {
            float dmg = portaled ? baseDamage * InkPortals.REFRACT_DAMAGE_MULTIPLIER : baseDamage;
            int root = portaled ? portaledRootTicks() : ROOT_TICKS;
            c.damage(target, dmg, DAMAGE.kind());
            c.root(target, root, false);
            InkVisuals.binding(c, target, root);
            return true;
        }, null);
    }
}
