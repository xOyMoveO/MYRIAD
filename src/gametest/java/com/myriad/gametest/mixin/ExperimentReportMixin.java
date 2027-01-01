package com.myriad.gametest.mixin;

import com.myriad.game.MatchReport;
import com.myriad.game.match.TeamExperiment;
import com.myriad.network.payload.MatchReportPayload;
import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MatchReport.class)
public abstract class ExperimentReportMixin {
    @Shadow private List<MatchReportPayload.Seat> seats;
    @Inject(method="freeze", at=@At("RETURN"))
    private void myriadTest$report(CallbackInfo ci) { TeamExperiment.freeze(seats); }
}
