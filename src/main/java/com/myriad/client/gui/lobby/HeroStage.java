package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.client.gui.astral.Astral;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Render-only avatar carrying the actual role item. Never modifies the player, its inventory or its view. */
public final class HeroStage {
    float yaw = -22;
    private long start;
    private int duration;
    private String role = "";
    private ItemStack weapon = ItemStack.EMPTY;

    void play(boolean locked) { start = MenuMotion.nowMs(); duration = locked ? 2000 : 1000; }
    void skip() { duration = 0; }

    static void background(GuiGraphicsExtractor g, String name, int width, int height) {
        float fill = Math.max(width / 16f, height / 9f);
        float u = width / (16 * fill), v = height / (9 * fill);
        g.blit(Identifier.fromNamespaceAndPath("myriad", "textures/gui/astral/" + name + ".png"),
                0, 0, width, height, (1 - u) / 2, (1 + u) / 2, (1 - v) / 2, (1 + v) / 2);
    }

    void draw(GuiGraphicsExtractor g, CharacterType hero, int x, int y, int w, int h) {
        drawWinner(g, hero, null, x, y, w, h);
    }

    public void drawWinner(GuiGraphicsExtractor g, CharacterType hero, java.util.UUID playerId, int x, int y, int w, int h) {
        if (w < 32 || h < 34 || hero == null) return;
        if (!role.equals(hero.getId())) {
            role = hero.getId();
            // Before the first world load, item holders have no component map.
            // Even constructing a stack here can crash on a clean title screen.
            weapon = Minecraft.getInstance().level == null ? ItemStack.EMPTY : new ItemStack(ModItems.initialWeaponItem(role));
            play(false);
        }
        var mc = Minecraft.getInstance();
        var state = new AvatarRenderState();
        state.skin = mc.player == null ? DefaultPlayerSkin.get(mc.getGameProfile()) : mc.player.getSkin();
        if (playerId != null) {
            var info = mc.getConnection() == null ? null : mc.getConnection().getPlayerInfo(playerId);
            state.skin = info == null ? DefaultPlayerSkin.get(playerId) : info.getSkin();
        }
        state.entityType = EntityTypes.PLAYER;
        state.id = -1;
        state.mainArm = HumanoidArm.RIGHT;
        state.pose = Pose.STANDING;
        state.boundingBoxHeight = 1.8f;
        state.boundingBoxWidth = .6f;
        state.eyeHeight = 1.62f;
        state.scale = state.ageScale = state.speedValue = 1;
        state.showHat = state.showJacket = state.showLeftPants = state.showRightPants = true;
        state.showLeftSleeve = state.showRightSleeve = true;
        if (!weapon.isEmpty()) {
            state.rightArmPose = HumanoidModel.ArmPose.ITEM;
            state.rightHandItemStack = weapon;
            mc.getItemModelResolver().updateForTopItem(state.rightHandItemState, weapon,
                    ItemDisplayContext.THIRD_PERSON_RIGHT_HAND, mc.level, null, 0);
        }
        state.lightCoords = 0xF000F0;
        long now = MenuMotion.nowMs();
        float p = !Astral.motion() || duration == 0 ? 1 : Math.clamp((now - start) / (float) duration, 0f, 1f);
        state.ageInTicks = Astral.motion() ? (now % 600000L) / 50f : 0;
        state.bodyRot = 180 + yaw + 55 * (1 - MenuMotion.easeOutCubic(p));
        state.yRot = -yaw * .4f;
        state.xRot = -5 * (float) Math.sin(p * Math.PI);
        g.entity(state, Math.min(w * .55f, h * .46f), new Vector3f(0, .95f, 0),
                new Quaternionf().rotateZ((float) Math.PI), new Quaternionf(), x, y, x + w, y + h);
    }
}
