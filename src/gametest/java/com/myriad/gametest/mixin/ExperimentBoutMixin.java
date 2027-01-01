package com.myriad.gametest.mixin;

import com.myriad.game.duel.*;
import java.util.List;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Duels.class)
public abstract class ExperimentBoutMixin {
    @Shadow @Final private List<DuelReport.Bout> bouts;
    @Inject(method="record", at=@At("RETURN"))
    private void myriadTest$bout(int winner, String reason, CallbackInfo ci) {
        DuelExperiment.finish(bouts.getLast());
    }
}
