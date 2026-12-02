package com.myriad.character.skills.sulan.rework;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.WindWallSystem;

/** E-A: 风墙 — raises a 6x4x0.6 wind wall; first enemy hero projectile blocked spawns 1 Wind Eye (via WindWallSystem). */
public final class WindBarrierSkill extends AbilitySkill {
    public static int wallTicks(int rank) { return 50 + 4 * (rank - 1); }

    public WindBarrierSkill(Definition definition) { super(definition); }

    @Override public void present(Cast c) {
        AbilityVisuals.arc(c, c.player.position(), 2, 100);
    }

    @Override public void release(Cast c) {
        WindCastCues.release(c);
        WindWallSystem.createWall(c.player, c.data, wallTicks(c.rank), false);
    }
}
