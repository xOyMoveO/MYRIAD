package com.myriad.client.firstperson.hand;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.render.EnemyHealthBars;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;

/** Called after vanilla positions the hand, before it submits the item's display transform. */
public final class WarBladeHeldView {
    private WarBladeHeldView() {}

    public static void submit(ArmedEntityRenderState state, ItemStack item, HumanoidArm arm,
                              PoseStack stack, SubmitNodeCollector collector) {
        if (arm != state.mainArm || !item.is(ModItems.CHIXIAO_BLADE.get()) || !ClientDataHolder.modEnabled()
                || !(state instanceof AvatarRenderState avatar) || avatar.isInvisible || avatar.isSpectator) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        var actor = mc.level.getEntity(avatar.id);
        if (actor == null || !actor.isAlive()) return;
        int segments;
        if (actor == mc.player) {
            if (!"chixiao".equals(ClientDataHolder.characterId())) return;
            segments = ChixiaoValor.inlaySegments(ClientDataHolder.syncedCounter(ChixiaoValor.COUNTER_VALOR));
        } else {
            var sample = EnemyHealthBars.visible(actor);
            if (sample == null) return;
            segments = sample.inlays();
        }
        if (segments == 0) return;
        // Both JSON hands resolve to +90 degrees after vanilla mirrors left-hand Y/Z rotations.
        var blade = new Matrix4f().translate(0, 0, 1.4f / 16)
                .rotateX((float)Math.toRadians(-8)).rotateY((float)Math.toRadians(90))
                .scale(.94f, 1.0996226f, .94f);
        AttackTrailRenderer.submit(stack, collector,
                WarBladeValorGeometry.segments(blade, segments, state.ageInTicks, LobbyClient.reducedMotion()));
    }
}
