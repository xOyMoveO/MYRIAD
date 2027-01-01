package com.myriad.gametest.mixin;

import com.myriad.character.CharacterType;
import com.myriad.game.duel.*;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(DuelBots.class)
public abstract class ExperimentDraftMixin {
    @Inject(method="prepare", at=@At("RETURN"), cancellable=true)
    private static void myriadTest$draft(ServerPlayer bot, CharacterType hero, CharacterType foe,
                                         CallbackInfoReturnable<DuelBuild> result) {
        if (DuelExperiment.active()) result.setReturnValue(DuelExperiment.prepare(bot,hero,foe,result.getReturnValue()));
    }
}
