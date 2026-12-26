package com.myriad.player;

import com.myriad.character.CharacterType;

import net.minecraft.server.level.ServerPlayer;

/** 玩家模组生命上限：绕过原版 MAX_HEALTH 的 1024 硬上限。 */
public final class PlayerHealthSystem {
    private PlayerHealthSystem() {}

    /** 按角色与等级重新计算模组最大生命。 */
    public static void recalculate(ServerPlayer player) {
        PlayerData data = PlayerDataProvider.get(player);
        CharacterType type = CharacterType.byId(data.getCharacterId());
        if (type == null) {
            data.setModMaxHealth(20.0F);
            return;
        }

        double base = CharacterType.balancedInitialHp(type);
        double growth = type.growthHp() * Math.max(0, data.getLevel() - 1);
        if (com.myriad.character.FirstGroupSkills.active(data.getCharacterId())) {
            base = com.myriad.character.FirstGroupGrowth.health(data.getCharacterId(), data.getLevel())
                    + (type == CharacterType.HUZUO ? com.myriad.character.skills.huzuo.TwinRules.PURCHASE_HP : 1) * com.myriad.character.FirstGroupGrowth.purchasedHealth(data.firstGroupAttribute("defense"));
            growth = 0;
        }
        float oldMax = data.getModMaxHealth();
        float newMax = (float)Math.max(1.0, base + growth);
        data.setModMaxHealth(newMax);

        if (!data.isModHealthInitialized()) {
            data.setModHealthInitialized(true);
            player.setHealth(newMax);
        } else if (player.getHealth() > newMax) {
            player.setHealth(newMax);
        } else if (oldMax <= 0.0F) {
            player.setHealth(newMax);
        }
    }

    /** 选角或重生时回满模组生命；升级只重算上限。 */
    public static void fill(ServerPlayer player) {
        recalculate(player);
        player.setHealth(PlayerDataProvider.get(player).getModMaxHealth());
    }
}
