package com.myriad.character.skills.qingluo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import java.util.List;

import static com.myriad.combat.DamageCalc.Kind.*;

/**
 * 常规二 W：缚生藤（全流派必带播撒灵苞技）
 * 发射 15 格灵藤花种（风墙可挡），落点必然种下 1 株灵苞：
 * - 命中首个敌人：50 + 20(r-1) + 45%S 魔法伤害 + 禁锢 0.75s（15 刻）+ 命中点 3 格内友军治疗 35 + 14(r-1) + 25%S，
 *   并在目标脚下种下自带 40% 初始成长进度的灵苞；
 * - 未命中敌人且未被风墙阻挡：在满距或撞墙落点种下普通初生灵苞。
 */
public final class BriarSeedSkill extends AbilitySkill {
    private static final SupportAmount HEAL = new SupportAmount(SupportEffect.HEAL, SupportScaling.TOTAL_SPELL, 26.25f, 10.5f, 0.1875f);
    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.spellPower(MAGIC, 50, 20, .45f);
    public static final double RANGE = 15.0;
    public static final double SPEED = 1.2;
    public static final double RADIUS = 0.8;
    public static final int ROOT_TICKS = 15;
    public static final double SPLASH_HEAL_RADIUS = 3.0;
    public static final float HIT_INITIAL_GROWTH = 40f;

    @Override public java.util.List<SupportAmount> supportAmounts() { return java.util.List.of(HEAL); }

    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(DAMAGE); }

    public BriarSeedSkill(Definition definition) { super(definition); }

    @Override
    public void release(Cast c) {
        c.offensiveAction();
        StaffHandCues.release(c);
        com.myriad.network.payload.WeaponPosePayload.aimed(c.player,
                com.myriad.network.payload.WeaponPosePayload.Move.PURSUE, 12, c.forward(1));
        final boolean[] hitEnemy = {false};
        final boolean[] windBlocked = {false};
        var mem = c.memory("wind_blocked_flag");
        mem.last = -1;
        c.actionProjectileAtEnd(RANGE, SPEED, RADIUS, false, false, (t, back) -> {
            hitEnemy[0] = true;
            com.myriad.network.payload.WeaponPosePayload.play(c.player,
                    com.myriad.network.payload.WeaponPosePayload.Move.MARK_TICK, 4);
            c.damage(t, DAMAGE.value(c), DAMAGE.kind());
            c.root(t, ROOT_TICKS, false);
            for (var ally : c.allies(t.position(), SPLASH_HEAL_RADIUS)) {
                HerbVisuals.heal(c, ally, HEAL.value(c), .70);
            }
            SpiritBuds.spawn(c.player, t.position(), HIT_INITIAL_GROWTH);
        }, endPos -> {
            if (mem.last == c.now() || windBlocked[0]) return;
            if (!hitEnemy[0]) {
                Vec3 ground = new Vec3(endPos.x, c.player.getY(), endPos.z);
                SpiritBuds.spawn(c.player, ground, 0f);
            }
        });
    }

    @Override
    public void projectileBlockedByWind(Cast c, Vec3 at) {
        c.memory("wind_blocked_flag").last = c.now();
        c.player.level().playSound(null, at.x, at.y, at.z,
                SoundEvents.AZALEA_LEAVES_BREAK, SoundSource.PLAYERS, 0.6f, 1.3f);
    }

    @Override public void present(Cast c) { AbilityVisuals.arc(c, c.player.position(), 1, 65); }
}
