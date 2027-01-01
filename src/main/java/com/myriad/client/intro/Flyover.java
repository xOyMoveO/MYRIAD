package com.myriad.client.intro;

import static com.myriad.game.intro.Exercise.intro;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.decoration.ArmorStand;

/** Non-combat opening. Camera is local, detached and never added to the level. */
public final class Flyover extends Screen {
    private ArmorStand camera;
    private int tick;

    Flyover() { super(Component.literal(intro("first_realm"))); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void extractBackground(GuiGraphicsExtractor g,int x,int y,float dt) {}
    @Override protected void init() {
        if (camera!=null || minecraft.player==null) return;
        camera=new ArmorStand(minecraft.level,.5,139,-5);
        camera.setId(-1023);
        camera.snapTo(.5,139,-5,0,25);
        minecraft.setCameraEntity(camera);
    }
    @Override public void tick() {
        if (++tick>=160 || minecraft.player==null || !minecraft.player.isAlive() || camera==null
                || camera.level()!=minecraft.level) { onClose(); return; }
        double t=com.myriad.client.gui.astral.Astral.motion() ? tick/160.0 : .6;
        double smooth=t*t*(3-2*t);
        // ClientLevel does not tick this entity. Supply both endpoints to Camera.alignWithEntity.
        camera.setOldPosAndRot();
        camera.setPos(.5,139-11*smooth,-5+5.5*smooth);
        camera.setXRot((float)(25-16*smooth));
    }
    @Override public void removed() {
        if (minecraft.getCameraEntity()==camera && minecraft.player!=null) minecraft.setCameraEntity(minecraft.player);
        camera=null;
    }
    @Override public boolean keyPressed(KeyEvent e) { onClose(); return true; }
    @Override public boolean mouseClicked(MouseButtonEvent e,boolean twice) { onClose(); return true; }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int x,int y,float dt) {
        g.fill(0,height-38,width,height,0xd6071529);
        g.centeredText(font,intro("xingli_the_gate_is_open_challenger"),width/2,height-30,0xffffe2ad);
        g.centeredText(font,intro("press_any_key_to_skip_the_flyover"),width/2,height-15,0xffa4d4ee);
    }
}
