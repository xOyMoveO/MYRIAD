package com.myriad.client.intro;

import static com.myriad.game.intro.Exercise.intro;
import com.myriad.game.intro.Trial;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.core.Rotations;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** Relative pose track. The integrated server stays paused throughout. */
final class DemoScreen extends Screen {
    private final Screen parent;
    private ArmorStand actor;
    private double frame;
    private boolean paused,slow;
    private Vec3 start,forward;
    private String note;

    DemoScreen(Screen parent) { super(Component.literal(intro("demo"))); this.parent=parent; }
    @Override public void extractBackground(GuiGraphicsExtractor g,int x,int y,float delta) {}
    @Override protected void init() {
        if (actor!=null) return;
        actor=Guide.proxy(minecraft.level,true);
        var player=minecraft.player;
        forward=player.getLookAngle().multiply(1,0,1).normalize();
        start=player.position().add(forward.scale(3));
        actor.snapTo(start,player.getYRot(),0);
        actor.setYBodyRot(player.getYRot());
        switch (Trial.view().step()) {
            case NEAR,FAR,SWEET,TRACK,KILL -> {
                actor.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.BOW));
                note=intro("aim_steadily_charge_release_when_the_gauge");
            }
            case HEAL,BLOOM,RESCUE,PROTECT -> {
                actor.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.AMETHYST_SHARD));
                note=intro("find_an_injured_ally_aim_at_them");
            }
            case CORE,TOWER -> note=intro("follow_the_wave_attack_retreat_when_marked");
            default -> note=intro("approach_aim_attack_back_away");
        }
    }
    @Override public void tick() {
        if (paused || actor==null) return;
        frame=com.myriad.client.gui.astral.Astral.motion() ? (frame+(slow?.5:1))%100 : 45;
        double advance=Math.clamp(Math.min(frame,100-frame)/30,0,1);
        actor.snapTo(start.add(forward.scale(advance*2)),minecraft.player.getYRot(),0);
        actor.setRightArmPose(new Rotations(frame<30?-15:frame<58?-95:frame<66?-40:0,0,0));
        actor.setLeftLegPose(new Rotations((float)(Math.sin(frame*.45)*24*(1-advance)),0,0));
        actor.setRightLegPose(new Rotations(-actor.getLeftLegPose().x(),0,0));
    }
    @Override public boolean keyPressed(KeyEvent key) {
        switch(key.key()) {
            case InputConstants.KEY_SPACE -> paused=!paused;
            case InputConstants.KEY_R -> { frame=0; paused=false; }
            case InputConstants.KEY_S -> slow=!slow;
            case InputConstants.KEY_ESCAPE -> minecraft.gui.setScreen(null);
            default -> { return super.keyPressed(key); }
        }
        return true;
    }
    @Override public void removed() { if (actor!=null) actor.discard(); actor=null; }
    @Override public void onClose() { minecraft.gui.setScreen(parent); }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int x,int y,float dt) {
        g.fill(0,height-44,width,height,0xe207172c);
        com.myriad.client.gui.astral.Astral.label(g, Component.literal(note), width/2, height-32, width-12, 1, 0xffffdfa1);
        g.centeredText(font,intro("space_pause_s")+(slow?intro("normal_speed"):intro("slow_motion"))+intro("r_replay_esc_start_practice"),width/2,height-20,0xffbcfafa);
    }
}
