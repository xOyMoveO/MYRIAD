package com.myriad.client.gui;

import com.myriad.client.render.HealthOptions;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class HealthSettingsScreen extends Screen {
    private final Screen parent;
    HealthSettingsScreen(Screen parent) {
        super(Component.translatable("health.myriad.settings"));
        this.parent = parent;
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { Minecraft.getInstance().setScreenAndShow(parent); }
    @Override protected void init() {
        clearWidgets();
        int x = width/2-110, y = height/2-72;
        for (int step : new int[]{-10,10}) {
            addRenderableWidget(Button.builder(Component.literal(step<0?"−":"+"),b -> {
                HealthOptions.resize(step);
                init();
            }).bounds(x+(step<0?0:192),y,28,18).build()).active = step<0 ? HealthOptions.scale()>70 : HealthOptions.scale()<150;
        }
        for (var key : HealthOptions.Toggle.values()) {
            y += 21;
            var label = Component.translatable("health.myriad."+key.name().toLowerCase(Locale.ROOT),
                    Component.translatable(HealthOptions.enabled(key) ? "options.on" : "options.off"));
            addRenderableWidget(Button.builder(label,b -> {
                HealthOptions.toggle(key);
                init();
            }).bounds(x,y,220,18).build());
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose()).bounds(x,y+25,220,20).build());
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt) {
        super.extractRenderState(g,mx,my,dt);
        g.centeredText(font,title,width/2,height/2-90,0xffffd595);
        g.centeredText(font,Component.translatable("health.myriad.scale", HealthOptions.scale()),width/2,height/2-67,0xffffffff);
    }
}
