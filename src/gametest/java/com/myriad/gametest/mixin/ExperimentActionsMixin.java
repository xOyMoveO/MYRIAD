package com.myriad.gametest.mixin;

import com.myriad.game.ai.tactics.AiHeroCombatRouter;
import com.myriad.game.ai.engine.AiMicroEngine.Decision;
import com.myriad.game.match.ExperimentActions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(AiHeroCombatRouter.class)
public abstract class ExperimentActionsMixin {
    @ModifyVariable(method={"prepareAimAndMove","onTickCombat"}, at=@At("HEAD"), argsOnly=true, ordinal=0)
    private Decision myriadTest$stance(Decision decision) {
        return ExperimentActions.stance((AiHeroCombatRouter)(Object)this, decision);
    }
}
