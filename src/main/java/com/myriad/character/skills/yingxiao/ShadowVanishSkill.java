package com.myriad.character.skills.yingxiao;

import static com.myriad.registry.ModSounds.Night.*;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.network.payload.NightSkillViewPayload;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;

import java.util.Map;

/** W「化影」：隐身 5+0.25(r-1)s 并 +15% 移速；主动破隐（普攻或施放其他主动技能）瞬间在破隐点自动留下 4.5s 常规影分身。 */
public final class ShadowVanishSkill extends AbilitySkill {
    public static final int BASE_TICKS = 100;
    public static final int RANK_TICKS = 5;
    public static final float HASTE_RATE = 0.15f;

    @Override
    public boolean hasOwnCastSound() {
        return true;
    }

    public ShadowVanishSkill(Definition definition) {
        super(definition);
    }

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "durationSeconds", (BASE_TICKS + RANK_TICKS * (Math.max(1, rank) - 1)) / 20.0,
                "hastePercent", Math.round(100 * HASTE_RATE),
                "cloneSeconds", ShadowClones.REGULAR_TICKS / 20.0);
    }

    @Override
    public void present(Cast c) {
        NightSkillPresentation.play(c, NightSkillViewPayload.MERGE, 14);
    }

    @Override
    public void release(Cast c) {
        NightVisuals.vanish(c);
        int ticks = BASE_TICKS + RANK_TICKS * (c.rank - 1);
        boolean applied = c.player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, ticks, 0, false, false));
        c.haste(HASTE_RATE, ticks);
        c.buff(getId(), ticks);
        if (!applied) return;
        ShadowClones.markVanishStealth(c.player, true);
        NightAudio.personal(c, ENTER);
        var state = c.memory("vanish_audio");
        state.count = c.castId();
        state.point = null;
        c.whileActive(ticks + 2, age -> {
            if (state.count != c.castId()) return false;
            // No public renewals on the hidden route.
            if (c.player.hasEffect(MobEffects.INVISIBILITY)) return true;
            ShadowClones.markVanishStealth(c.player, false);
            c.buff(getId(), 0);
            if (c.player.isAlive() && !c.player.isRemoved()) {
                NightAudio.personal(c, EXIT);
                // Active breaks already left a clone at their real origin; do not trace a subsequent dash.
                if (state.point == null) NightVisuals.reveal(c);
            }
            return false;
        });
    }
}
