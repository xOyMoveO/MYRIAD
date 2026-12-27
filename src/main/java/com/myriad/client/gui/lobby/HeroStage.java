package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.registry.ModItems;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity.SwingDescription;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Render-only avatar carrying the actual role item. Never modifies the player, its inventory or its view. */
public final class HeroStage {
    // A stage owns a detached render state, never a renderer extracted from a world entity.
    private static final class PreviewAvatar extends AvatarRenderState {}

    public static boolean isPreview(LivingEntityRenderState state) {
        return state instanceof PreviewAvatar;
    }

    private enum Cue {
        STILL(0), SELECT(1000), LOCK(2000), PHOTO(1650), MVP(2400);

        final int millis;
        Cue(int millis) { this.millis = millis; }
    }

    private static final SwingDescription MAIN = salute(InteractionHand.MAIN_HAND);
    private static final SwingDescription OFF = salute(InteractionHand.OFF_HAND);

    float yaw = -22;
    private float lastYaw = yaw;
    private CharacterType role;
    private UUID player;
    private HeroStageArt art;
    private ItemStack weapon = ItemStack.EMPTY;
    private Cue scene, pending, cue = Cue.STILL;
    private long start;
    private boolean finished;

    private static SwingDescription salute(InteractionHand hand) {
        return new SwingDescription(hand, SwingAnimation.DEFAULT, SwingAnimation.DEFAULT.duration());
    }

    // Last input wins, including a lock acknowledgement or skip before the first frame of a new role.
    void play(boolean locked) { pending = locked ? Cue.LOCK : Cue.SELECT; }
    void skip() { pending = Cue.STILL; }

    static void background(GuiGraphicsExtractor g, String name, int width, int height) {
        float fill = Math.max(width / 16f, height / 9f);
        float u = width / (16 * fill), v = height / (9 * fill);
        g.blit(Identifier.fromNamespaceAndPath("myriad", "textures/gui/astral/" + name + ".png"),
                0, 0, width, height, (1 - u) / 2, (1 + u) / 2, (1 - v) / 2, (1 + v) / 2);
    }

    void draw(GuiGraphicsExtractor g, CharacterType hero, int x, int y, int w, int h) {
        render(g, hero, null, x, y, w, h, Cue.SELECT);
    }

    public void drawWinner(GuiGraphicsExtractor g, CharacterType hero, UUID playerId, int x, int y, int w, int h) {
        drawWinner(g, hero, playerId, x, y, w, h, false);
    }

    public void drawWinner(GuiGraphicsExtractor g, CharacterType hero, UUID playerId, int x, int y, int w, int h,
                           boolean mvpShowcase) {
        // The pause panel also uses this entry point, without a seat identity.
        render(g, hero, playerId, x, y, w, h, playerId == null ? Cue.STILL : mvpShowcase ? Cue.MVP : Cue.PHOTO);
    }

    private void render(GuiGraphicsExtractor g, CharacterType hero, UUID playerId, int x, int y, int w, int h,
                        Cue presentation) {
        if (hero == null) return;
        var mc = Minecraft.getInstance();
        long now = MenuMotion.nowMs();
        if (pending != null || role != hero || scene != presentation || !Objects.equals(player, playerId)) {
            cue = pending == null ? presentation : pending;
            pending = null;
            scene = presentation;
            player = playerId;
            start = now;
            finished = cue == Cue.STILL;
        }
        if (yaw != lastYaw) finished = true; // Manual rotation takes over immediately.
        lastYaw = yaw;
        if (role != hero) {
            role = hero;
            art = HeroStageArt.forHero(hero);
            weapon = ItemStack.EMPTY;
        }
        // Before the first world load, item holders have no component map. Also handle the
        // same role going from title to world (or back) without retaining a world reference.
        if (mc.level == null) weapon = ItemStack.EMPTY;
        else if (weapon.isEmpty()) weapon = new ItemStack(ModItems.initialWeaponItem(hero.getId()));
        if (w < 32 || h < 34) return;

        boolean motion = Astral.motion() && Astral.enabled();
        int speed = Option.UI_SPEED.value();
        float p = !motion || finished ? 1 : Math.clamp((now - start) * (speed / 100f) / cue.millis, 0f, 1f);
        if (p >= 1) finished = true;
        var state = avatar(mc, playerId);
        state.ageInTicks = motion ? (now * speed / 100L % 600000L) / 50f : 0;
        float scale = pose(state, p);
        if (p < 1) art.draw(g, x, y, w, h, p, cue == Cue.PHOTO, cue == Cue.MVP);
        g.entity(state, Math.min(w * .55f, h * .46f) * scale, new Vector3f(0, .95f, 0),
                new Quaternionf().rotateZ((float) Math.PI), new Quaternionf(), x, y, x + w, y + h);
    }

    private AvatarRenderState avatar(Minecraft mc, UUID playerId) {
        var state = new PreviewAvatar();
        if (playerId == null) {
            state.skin = mc.player == null ? DefaultPlayerSkin.get(mc.getGameProfile()) : mc.player.getSkin();
        } else {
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
        return state;
    }

    private float pose(AvatarRenderState state, float p) {
        boolean victory = cue == Cue.PHOTO || cue == Cue.MVP;
        float beat = art.beat;
        float gather = ease(p, 0, beat * .45f) * (1 - ease(p, beat * .45f, beat));
        float rise = ease(p, beat * .25f, beat);
        float settle = ease(p, cue == Cue.SELECT ? beat : .68f, 1);
        float reach = rise * (1 - settle);
        float turn = art.turn * switch (cue) {
            case STILL -> 0f;
            case SELECT -> .72f * gather - .33f * reach;
            case LOCK -> gather - .62f * reach;
            case PHOTO -> -.42f * reach;
            case MVP -> 1.2f * gather - .75f * reach;
        };
        float lift = (cue == Cue.SELECT ? .62f : 1f) * reach + (victory ? .42f * settle : 0);
        float idle = (float) Math.sin(state.ageInTicks * .082f);
        float facing = yaw % 360f + (victory ? 8 : 0);
        state.bodyRot = 180 + facing + turn + idle * .65f;
        // Keep the neck in a natural range even after several complete turns in the archive.
        state.yRot = -22 * (float) Math.sin(Math.toRadians(facing)) - .48f * turn;
        state.xRot = idle + art.nod * gather - lift * (victory ? 10 : 5);
        state.walkAnimationPos = art.lift < 0 ? (float) Math.PI / .6662f : 0;
        state.walkAnimationSpeed = .14f * lift + .07f * gather;
        if (lift > 0) {
            // Only sample the rising part of the native arm arc, then lower it along the same path.
            // The preview has no entity and never starts an attack or a use-item action.
            state.currentSwing = art.lift < 0 ? OFF : MAIN;
            state.swingAnimation = Math.abs(art.lift) * lift * lift;
        }
        return cue == Cue.MVP ? 1 - .11f * (1 - rise) : 1;
    }

    static float ease(float t, float from, float to) {
        float k = Math.clamp((t - from) / (to - from), 0f, 1f);
        return k * k * (3 - 2 * k);
    }
}
