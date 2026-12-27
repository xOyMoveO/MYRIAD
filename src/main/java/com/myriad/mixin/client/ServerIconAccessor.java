package com.myriad.mixin.client;

import net.minecraft.client.gui.screens.FaviconTexture;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList.OnlineServerEntry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Share the native validated icon and its lifetime. Never fetch a remote banner. */
@Mixin(OnlineServerEntry.class)
public interface ServerIconAccessor {
    @Accessor("icon") FaviconTexture myriad$serverIcon();
}
