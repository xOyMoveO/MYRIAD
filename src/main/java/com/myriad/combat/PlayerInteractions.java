package com.myriad.combat;

import com.myriad.character.skills.xuanchen.ChuanSongZhenSkill;
import com.myriad.character.skills.yike.RefractionPrisms;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.lobby.LobbyEntities;
import com.myriad.game.lobby.LobbySafety;
import com.myriad.game.ModState;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.training.TrainingGround;
import com.myriad.network.NetworkSetup;
import com.myriad.network.Packets;
import com.myriad.registry.ModItems;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * 集中处理玩家实体交互、物品/方块右键与左键攻击回调入口。
 */
public final class PlayerInteractions {
    private PlayerInteractions() { }

    /** 右键隐形盔甲架 = 墨尘传送阵：传送至另一个传送阵或己方基地传送门 */
    public static boolean onEntityInteract(Player subject, Entity target) {
        if (subject.level().isClientSide() || !(subject instanceof ServerPlayer player)) {
            return false;
        }
        if (LobbyEntities.onEntityInteract(player, target)) {
            return true;
        }
        if (target instanceof LivingEntity living && JiarenManager.isJiaren(living.getUUID())) {
            if (!JiarenManager.mayEdit(player, living)) return true;
            Packets.sendToPlayer(player,
                    new NetworkSetup.OpenJiarenSettingsPayload(living.getId(),
                            (float) JiarenManager.physicalDefense(living),
                            (float) JiarenManager.magicDefense(living)));
            return true;
        }
        if (!(target instanceof ArmorStand stand)) {
            return false;
        }
        ChuanSongZhenSkill.onInteract(player, stand);
        return false;
    }

    /** 法师手持初始武器右键发射魔法弹，攻速决定发射间隔。 */
    public static void onRightClickItem(Player subject, ItemStack stack) {
        onRightClickItem(subject, stack, net.minecraft.world.InteractionHand.MAIN_HAND);
    }

    public static void onRightClickItem(Player subject, ItemStack stack, net.minecraft.world.InteractionHand hand) {
        if (subject.level().isClientSide() || !(subject instanceof ServerPlayer player)) {
            return;
        }
        if (LobbySafety.isLobby(player) || !ModState.isActiveFor(player)) {
            return;
        }
        if (TacticalSupplySystem.tryUse(player, stack, hand)) {
            return;
        }
        if (player.isUsingItem()) {
            return;
        }
        MagicBullet.tryFire(player, stack);
    }

    /** 准星指向方块时仍允许侦灵图腾按选点规则放置，并阻止方块交互吞掉右键。 */
    public static boolean onRightClickBlock(Player subject, ItemStack stack) {
        return onRightClickBlock(subject, stack, net.minecraft.world.InteractionHand.MAIN_HAND);
    }

    public static boolean onRightClickBlock(Player subject, ItemStack stack, net.minecraft.world.InteractionHand hand) {
        if (subject.level().isClientSide()
                || !(subject instanceof ServerPlayer player)
                || !ModState.isActiveFor(player)
                || !stack.is(ModItems.SCOUT_TOTEM.get())) {
            return false;
        }
        return TacticalSupplySystem.tryUse(player, stack, hand);
    }

    /** 近战允许原版点选攻击，远程仍禁止原版近战包绕过各自的弹体与冷却。 */
    public static boolean onPlayerAttack(Player subject, Entity target) {
        if (LobbySafety.blockAttack(subject, target)) {
            return true;
        }
        if (subject instanceof ServerPlayer player ? !ModState.isActiveFor(player) : !ModState.isEnabled()) {
            return false;
        }
        if (subject instanceof ServerPlayer player && target instanceof Interaction interaction
                && (com.myriad.character.skills.rivet.RivetBarricades.onInteractionAttack(player, interaction)
                        || RefractionPrisms.onInteractionAttack(player, interaction))) {
            return true;
        }
        return subject instanceof ServerPlayer player && !(target instanceof Interaction)
                && (target instanceof LivingEntity living && !TrainingGround.mayInteract(player, living)
                        || !VanillaMeleeAttack.prepare(player, target));
    }
}
