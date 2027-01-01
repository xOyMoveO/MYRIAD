package com.myriad.gametest.mixin;

import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.match.AiMirrorFixture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AiMatchRuntime.class)
public abstract class MirrorRosterMixin {
    @Inject(method = "spawnAiHeroes(Lnet/minecraft/server/MinecraftServer;Lnet/minecraft/server/level/ServerLevel;Ljava/util/Map;)Ljava/util/List;", at = @At("HEAD"))
    private static void myriadTest$beforeSpawn(CallbackInfoReturnable<?> cir) {
        AiMirrorFixture.beforeSpawn();
    }
}
