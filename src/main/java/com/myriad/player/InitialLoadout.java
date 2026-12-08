package com.myriad.player;

import com.myriad.game.ModState;
import com.myriad.registry.ModItems;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemAttributeModifiers;

/**
 * 初始武器与阵营战图的锁定、补回、丢弃与换手拦截。
 */
public final class InitialLoadout {
    private InitialLoadout() { }

    public static void applyWeaponLock(ServerPlayer player, PlayerData data) {
        if (data.getCharacterId() == null || !ModState.isEnabled()) {
            return;
        }
        ItemStack weapon = initialWeapon(data);
        ItemStack offhand = player.getOffhandItem();
        if (isInitialWeapon(offhand)) {
            ItemStack recovered = offhand.copy();
            ItemStack displaced = player.getInventory().getItem(0).copy();
            player.getInventory().setItem(0, recovered);
            player.setItemSlot(EquipmentSlot.OFFHAND,
                    isInitialWeapon(displaced) ? ItemStack.EMPTY : displaced);
        }
        ItemStack slot0 = player.getInventory().getItem(0);
        if (!slot0.is(weapon.getItem())) {
            // 替换品放回背包；背包满则掉落在地（可见，不消失）
            if (!slot0.isEmpty()) {
                if (!player.getInventory().add(slot0)) {
                    player.drop(slot0, false, Prediction.SERVER_ONLY);
                }
            }
            player.getInventory().setItem(0, weapon);
        } else {
            // 已是初始武器：仅确保名字/不可破坏正确（用户拖到别处也会带名字）
            slot0.set(DataComponents.CUSTOM_NAME, initialWeaponName(data.getCharacterId()));
            slot0.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
            slot0.set(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
        }
        ensureTacticalMap(player);
    }

    /** 阵营战图是对局基础工具：可自由换手，但丢失后会自动补回。 */
    private static void ensureTacticalMap(ServerPlayer player) {
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (inv.getItem(i).is(ModItems.TACTICAL_MAP.get())) return;
        }
        if (player.getOffhandItem().is(ModItems.TACTICAL_MAP.get())) return;
        ItemStack map = new ItemStack(ModItems.TACTICAL_MAP.get());
        if (inv.getItem(8).isEmpty()) inv.setItem(8, map);
        else if (!inv.add(map)) player.drop(map, false, Prediction.SERVER_ONLY);
    }

    /** 专属初始武器模型，无法破坏；名字/颜色按角色区分。 */
    private static ItemStack initialWeapon(PlayerData data) {
        String charId = data == null ? null : data.getCharacterId();
        ItemStack weapon = new ItemStack(ModItems.initialWeaponItem(charId));
        // 初始剑仅保留外观；移除原版武器属性（尤其横扫伤害比），所有平砍伤害由模组公式接管。
        weapon.set(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
        weapon.set(DataComponents.CUSTOM_NAME, initialWeaponName(charId));
        weapon.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
        return weapon;
    }

    /** 初始武器名字与颜色（按角色区分） */
    private static Component initialWeaponName(String characterId) {
        if ("rivet".equalsIgnoreCase(characterId)) return Component.translatable("item.myriad.rivet_hammer").withStyle(Style.EMPTY.withColor(0xEBAF4C));
        if ("luoxia".equalsIgnoreCase(characterId)) return Component.translatable("item.myriad.guixia_bow").withStyle(Style.EMPTY.withColor(0xFFC65D));
        if ("cendu".equalsIgnoreCase(characterId)) return Component.translatable("item.myriad.liangchao_spear").withStyle(Style.EMPTY.withColor(0xAD8053));
        if ("keheng".equalsIgnoreCase(characterId)) return Component.translatable("item.myriad.hengke").withStyle(ChatFormatting.BOLD)
                .withStyle(Style.EMPTY.withColor(0x42D9BD));

        if ("xuanchen".equalsIgnoreCase(characterId)) {
            return Component.translatable("item.myriad.zhenqi")
                    .withStyle(ChatFormatting.BLACK)
                    .withStyle(ChatFormatting.BOLD);
        }
        if ("hanze".equalsIgnoreCase(characterId)) {
            return Component.translatable("item.myriad.shuangbing")
                    .withStyle(ChatFormatting.BOLD)
                    .withStyle(Style.EMPTY.withColor(0xFF8FE8FF));
        }
        if ("tianxing".equalsIgnoreCase(characterId)) {
            return Component.translatable("item.myriad.leitingjian")
                    .withStyle(ChatFormatting.BOLD)
                    .withStyle(Style.EMPTY.withColor(0xFF55AAFF));
        }
        if ("fenjue".equalsIgnoreCase(characterId)) {
            return Component.translatable("item.myriad.lieyanjian")
                    .withStyle(ChatFormatting.BOLD)
                    .withStyle(Style.EMPTY.withColor(0xFFFF7F27));
        }
        if ("sulan".equalsIgnoreCase(characterId)) {
            return Component.translatable("item.myriad.fengren")
                    .withStyle(ChatFormatting.BOLD)
                    .withStyle(Style.EMPTY.withColor(0xFF55F0B0));
        }
        if ("lingyuan".equalsIgnoreCase(characterId)) {
            return Component.translatable("item.myriad.durandal")
                    .withStyle(ChatFormatting.BOLD)
                    .withStyle(Style.EMPTY.withColor(0xFFBFE8FF));
        }
        if ("qingluo".equalsIgnoreCase(characterId)) {
            return Component.translatable("item.myriad.qingluo_staff")
                    .withStyle(ChatFormatting.BOLD)
                    .withStyle(Style.EMPTY.withColor(0xFF7FE6A1));
        }
        if ("chixiao".equalsIgnoreCase(characterId)) {
            return Component.translatable("item.myriad.chixiao_blade")
                    .withStyle(ChatFormatting.BOLD)
                    .withStyle(Style.EMPTY.withColor(0xFFFF5A38));
        }
        if ("yunsheng".equalsIgnoreCase(characterId)) {
            return Component.translatable("item.myriad.yunsheng_bell")
                    .withStyle(ChatFormatting.BOLD)
                    .withStyle(Style.EMPTY.withColor(0xFF9EFFF2));
        }

        if ("yike".equalsIgnoreCase(characterId)) return Component.translatable("item.myriad.hong_lie").withStyle(Style.EMPTY.withColor(0xFF5DDEFF));
        if ("shuo".equalsIgnoreCase(characterId)) return Component.translatable("item.myriad.shuo_sword").withStyle(ChatFormatting.WHITE);
        return Component.translatable("item.myriad.yingci")
                .withStyle(ChatFormatting.GOLD)
                .withStyle(ChatFormatting.BOLD);
    }

    /** 开局重置初始物品：仅保留初始武器和不可消耗的阵营战图。 */
    public static void resetInitialInventory(ServerPlayer player) {
        Inventory inv = player.getInventory();
        for (int i = 1; i < inv.getContainerSize(); i++) {
            inv.setItem(i, ItemStack.EMPTY);
        }
        inv.setItem(0, initialWeapon(PlayerDataProvider.get(player)));
        inv.setItem(8, new ItemStack(ModItems.TACTICAL_MAP.get()));
    }

    /** 锁定初始武器：禁止 Q 键/扔出（打开物品栏或热键均无法丢弃） */
    public static boolean onItemToss(Player actor, ItemEntity item) {
        if (!ModState.isEnabled()) {
            return false;
        }
        ItemStack stack = item.getItem();
        if (stack.is(ModItems.TACTICAL_MAP.get())) {
            item.discard();
            Inventory inv = actor.getInventory();
            boolean alreadyHasMap = actor.getOffhandItem().is(ModItems.TACTICAL_MAP.get());
            for (int i = 0; i < inv.getContainerSize() && !alreadyHasMap; i++) {
                alreadyHasMap = inv.getItem(i).is(ModItems.TACTICAL_MAP.get());
            }
            if (!alreadyHasMap) {
                if (inv.getItem(8).isEmpty()) inv.setItem(8, stack);
                else if (!inv.add(stack)) {
                    ItemStack displaced = inv.getItem(8);
                    inv.setItem(8, stack);
                    actor.drop(displaced, false, Prediction.SERVER_ONLY);
                }
            }
            return true;
        }
        if (!isInitialWeapon(stack)) {
            return false;
        }
        item.discard();
        Inventory inv = actor.getInventory();
        ItemStack slot0 = inv.getItem(0);
        if (!slot0.isEmpty() && !isInitialWeapon(slot0)) {
            if (!inv.add(slot0)) {
                actor.drop(slot0, false, Prediction.SERVER_ONLY);
            }
        }
        inv.setItem(0, stack);
        return true;
    }

    /** F 键交换前由服务端拦截：专属初始武器不可进入副手。 */
    public static boolean onSwapHands(LivingEntity subject, ItemStack toOffhand) {
        if (!ModState.isEnabled() || !(subject instanceof ServerPlayer)) {
            return false;
        }
        return isInitialWeapon(toOffhand);
    }

    /** 是否为已注册的专属初始武器。 */
    public static boolean isInitialWeapon(ItemStack stack) {
        return ModItems.isInitialWeaponItem(stack) && stack.has(DataComponents.UNBREAKABLE);
    }
}
