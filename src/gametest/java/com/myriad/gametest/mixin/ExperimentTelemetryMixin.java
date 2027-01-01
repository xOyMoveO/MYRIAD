package com.myriad.gametest.mixin;

import com.myriad.game.ai.AiMatchTelemetry;
import com.myriad.game.match.ExperimentActions;
import java.util.UUID;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AiMatchTelemetry.class)
public abstract class ExperimentTelemetryMixin {
    @Inject(method="recordAction", at=@At("HEAD"))
    private static void myriadTest$record(UUID id, String kind, int slot, boolean accepted, String reason, CallbackInfo ci) {
        ExperimentActions.record(id,kind,slot,accepted);
    }
}
