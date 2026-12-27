package com.myriad.client.gui.astral;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import com.myriad.client.state.ClientPreferences.Option;

/** Bound on client initialization. Without a sound pack, retain the standard click cue. */
public final class UiSounds {
    private UiSounds() {}
    public static Runnable skip=()->{}, hover=()->{}, crystal=()->{}, open=()->{};
    public static Runnable confirm=()->{
        if (Option.UI_VOLUME.on()) AbstractWidget.playButtonClickSound(Minecraft.getInstance().getSoundManager());
    };
}
