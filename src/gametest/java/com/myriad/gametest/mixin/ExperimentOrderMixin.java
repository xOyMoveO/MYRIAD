package com.myriad.gametest.mixin;

import com.myriad.character.AttributeSpecializations;
import com.myriad.character.BuildOrder;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.tactics.AiProgressionManager;
import com.myriad.game.match.Experiment;
import com.myriad.player.PlayerData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Override suggestions only. The gateway still decides if an action is legal and charges its price. */
@Mixin(AiProgressionManager.class)
public abstract class ExperimentOrderMixin {
    @Inject(method="nextSkill", at=@At("HEAD"), cancellable=true)
    private void myriadTest$skill(PlayerData data, CallbackInfoReturnable<String> result) {
        var route = (AiProgressionManager)(Object)this;
        var path = Experiment.order(route);
        if (path != null) result.setReturnValue(Experiment.nextSkill(data, path, route));
    }

    @Inject(method="nextAttribute", at=@At("HEAD"), cancellable=true)
    private void myriadTest$purchase(PlayerData data, AiObservation obs, CallbackInfoReturnable<String> result) {
        var path = Experiment.order((AiProgressionManager)(Object)this);
        if (path != null) result.setReturnValue(Experiment.nextAttribute(data, path));
    }

    @Inject(method="specializationFor", at=@At("HEAD"), cancellable=true)
    private void myriadTest$spec(String key, MatchSeat seat, CallbackInfoReturnable<AttributeSpecializations.Option> result) {
        var path = Experiment.order((AiProgressionManager)(Object)this);
        if (path == null) return;
        int choice = path.choice(BuildOrder.ATTRIBUTES.indexOf(key));
        result.setReturnValue(choice == 0 ? null : AttributeSpecializations.choices(key).get(choice - 1));
    }
}
