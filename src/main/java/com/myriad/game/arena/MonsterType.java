package com.myriad.game.arena;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import com.myriad.registry.ModEntities;
import java.util.function.Supplier;

/**
 * 野怪类型表（策划案第十一节扩展）：
 * 血量采用模组控制（直接设置 MAX_HEALTH base，数值满足需求且在上限内）；
 * 击杀奖励：经验/金币（金钱猪为全队金币）、灵石傀/荒古兽掉落强化 buff。
 */
public enum MonsterType {
    FROST_HARE("frost_hare", "monster.myriad.frost_hare", () -> EntityTypes.RABBIT, 770, 30, 18, 70, 90, null, false, 60, 2.4, 1.5, 16, 24),
    EMBER_IMP("ember_imp", "monster.myriad.ember_imp", () -> EntityTypes.PIGLIN, 1050, 42, 25, 90, 90, null, false, 80, 2.1, 1.5, 28, 20),
    SHADOW_FOX("shadow_fox", "monster.myriad.shadow_fox", () -> EntityTypes.FOX, 1400, 54, 35, 120, 90, null, false, 100, 2.7, 1.5, 24, 28),
    THUNDER_BADGER("thunder_badger", "monster.myriad.thunder_badger", () -> EntityTypes.WOLF, 980, 48, 21, 80, 90, null, false, 75, 2.6, 1.5, 32, 24),
    MIASMA_TOAD("miasma_toad", "monster.myriad.miasma_toad", () -> EntityTypes.FROG, 1260, 60, 28, 105, 90, null, false, 90, 1.55, 1.6, 24, 40),
    STONE_SHELL_CRAB("stone_shell_crab", "monster.myriad.stone_shell_crab", () -> EntityTypes.TURTLE, 1820, 39, 39, 140, 90, null, false, 115, 0.95, 1.5, 60, 30),
    GOLD_PIG("glod_pig", "monster.myriad.glod_pig", () -> EntityTypes.PIG, 3500, 24, 126, 400, 0, null, true, 150, 1.75, 2.0, 50, 50),
    SPRING_REEF_GUARDIAN("spring_reef_guardian", "monster.myriad.spring_reef_guardian", () -> EntityTypes.DROWNED, 2870, 57, 116, 150, 120, "spring_mana", false, 135, 1.45, 1.8, 50, 70),
    FROST_WEB_MATRIARCH("frost_web_matriarch", "monster.myriad.frost_web_matriarch", () -> EntityTypes.CAVE_SPIDER, 3150, 63, 123, 155, 120, "beast", false, 145, 1.65, 1.7, 56, 60),
    AZURE_HORN_GUARDIAN("azure_horn_guardian", "monster.myriad.azure_horn_guardian", () -> EntityTypes.RAVAGER, 10080, 78, 245, 180, 300, "azure_attack", false, 180, 1.25, 2.3, 110, 90),
    VERMILION_FLAME_TYRANT("vermilion_flame_tyrant", "monster.myriad.vermilion_flame_tyrant", () -> EntityTypes.HOGLIN, 11340, 96, 294, 220, 300, "vermilion_spell", false, 190, 1.35, 2.0, 90, 120),
    GALE_ROC_MATRIARCH("gale_roc_matriarch", "monster.myriad.gale_roc_matriarch", () -> EntityTypes.PHANTOM, 9450, 72, 266, 200, 300, "gale_haste", false, 170, 1.8, 2.0, 80, 90),
    OBSIDIAN_TORTOISE_WARDEN("obsidian_tortoise_warden", "monster.myriad.obsidian_tortoise_warden", () -> EntityTypes.IRON_GOLEM, 13860, 66, 315, 240, 300, "obsidian_guard", false, 220, 0.9, 2.2, 160, 130),
    CHERRY_FROST_HARE("frost_hare", new CherryModel(1.1034F, .44F, .82F, .88F),
            950, 36, 60, 32, 90, null, 75, 2.88, 1.55, 24, 24),
    CHERRY_DUSK_FOX("dusk_fox", new CherryModel(2.1822F, .425F, 1.75F, .87F),
            950, 36, 60, 32, 90, null, 75, 2.88, 1.55, 24, 24),
    CHERRY_SCOUT_BOT("scout_bot", new CherryModel(1.5467F, .435F, 1.46F, .9F),
            1000, 38, 63, 34, 90, null, 80, 2.70, 1.55, 28, 28),
    CHERRY_JADE_BEAST("jade_beast", new CherryModel(2.7F, .9853F, 2.45F, 1.95F),
            2500, 56, 140, 110, 120, null, 130, 1.92, 2.1, 56, 50),
    CHERRY_HEAVY_WALKER("heavy_walker", new CherryModel(2.796F, .965F, 2.45F, 1.95F),
            2500, 56, 109, 110, 120, null, 130, 1.92, 2.1, 56, 50),
    CHERRY_RIFT_CRAB("rift_crab", new CherryModel(5.87F, 1.11F, 5.45F, 2.1F),
            7600, 75, 189, 260, 300, "rift_siege", 185, 1.40, 3.45, 88, 75),
    CLOUDFORGE_SPRING("cloudforge_spring", 825, 92, 82, 110),
    CLOUDFORGE_FORGE("cloudforge_forge", 825, 92, 82, 110),
    CLOUDFORGE_YOUNG_CRAB("cloudforge_young_crab", 1050, 94, 90, 0);

    MonsterType(String key, int hp, int xp, int gold, int respawn) {
        this(key, "monster.myriad." + key, () -> ModEntities.CHERRY_RIFT_MONSTER.get(),
                hp, 56, xp, gold, respawn, null, false, 130, 1.92, 2.1, 56, 50,
                new CherryModel(3F, 1F, 2.45F, 1.95F));
    }

    public boolean guardian() { return this == CLOUDFORGE_SPRING || this == CLOUDFORGE_FORGE; }
    public MonsterType timingSource() { return guardian() || this == CLOUDFORGE_YOUNG_CRAB ? CHERRY_HEAVY_WALKER : this; }
    public int goldFor(MatchTempo tempo) { return tempo == MatchTempo.CLOUDFORGE_V1 && this == CHERRY_RIFT_CRAB ? 160 : gold; }
    public int xpFor(MatchTempo tempo) { return tempo == MatchTempo.CLOUDFORGE_V1 && this == CHERRY_RIFT_CRAB ? 112 : xp; }

    public record CherryModel(float scale, float lift, float width, float height) {}

    private final String id;
    private final String nameKey;
    private final Supplier<EntityType<?>> entityType;
    private final double health;
    private final double attack;
    private final int xp;
    private final int gold;
    /** 重生秒数（0 = 不刷新） */
    private final int respawnSeconds;
    /** 掉落 buff：null=无 spirit=灵石灌顶 beast=荒古灌顶 */
    private final String buff;
    /** 是否为击杀者阵营全员发放金币 */
    private final boolean teamGold;
    /** 仇恨值上限（攻击者超出 10 格后每秒 -20，归零回血回点） */
    private final int hatred;
    /** 移动速度（格/秒） */
    private final double moveSpeed;
    /** 攻击距离（格） */
    private final double attackRange;
    private final double physicalDefense;
    private final double magicDefense;
    private final CherryModel cherryModel;

    MonsterType(String id, String nameKey, Supplier<EntityType<?>> entityType, double health, double attack,
            int xp, int gold, int respawnSeconds, String buff, boolean teamGold, int hatred,
            double moveSpeed, double attackRange, double physicalDefense, double magicDefense) {
        this(id, nameKey, entityType, health, attack, xp, gold, respawnSeconds, buff, teamGold,
                hatred, moveSpeed, attackRange, physicalDefense, magicDefense, null);
    }

    MonsterType(String model, CherryModel cherryModel, double health, double attack, int xp, int gold,
            int respawnSeconds, String buff, int hatred, double moveSpeed, double attackRange,
            double physicalDefense, double magicDefense) {
        this("cherry_" + model, "monster.myriad.cherry_" + model, () -> ModEntities.CHERRY_RIFT_MONSTER.get(),
                health, attack, xp, gold, respawnSeconds, buff, false, hatred, moveSpeed, attackRange,
                physicalDefense, magicDefense, cherryModel);
    }

    MonsterType(String id, String nameKey, Supplier<EntityType<?>> entityType, double health, double attack,
            int xp, int gold, int respawnSeconds, String buff, boolean teamGold, int hatred,
            double moveSpeed, double attackRange, double physicalDefense, double magicDefense,
            CherryModel cherryModel) {
        this.id = id;
        this.nameKey = nameKey;
        this.entityType = entityType;
        this.health = health;
        this.attack = attack;
        this.xp = xp;
        this.gold = gold;
        this.respawnSeconds = respawnSeconds;
        this.buff = buff;
        this.teamGold = teamGold;
        this.hatred = hatred;
        this.moveSpeed = moveSpeed;
        this.attackRange = attackRange;
        this.physicalDefense = physicalDefense;
        this.magicDefense = magicDefense;
        this.cherryModel = cherryModel;
    }

    public int getHatred() {
        return hatred;
    }

    public double getMoveSpeed() {
        return moveSpeed;
    }

    public double moveSpeedFor(MatchTempo tempo) {
        if (cherryModel != null) return moveSpeed;
        return tempo == MatchTempo.CHERRY_V4 ? moveSpeed * 1.20 : moveSpeed;
    }

    public double getAttackRange() {
        return attackRange;
    }

    public double getPhysicalDefense() { return physicalDefense; }
    public double getMagicDefense() { return magicDefense; }

    public String getId() {
        return id;
    }

    public String getNameKey() {
        return nameKey;
    }

    public EntityType<?> getEntityType() {
        return entityType.get();
    }

    public double getHealth() {
        return health;
    }

    public double getAttack() {
        return attack;
    }

    public double healthFor(MatchTempo tempo) {
        if (!tempo.usesCherryV2CombatStats()) return health;
        return switch (this) {
            case CHERRY_FROST_HARE, CHERRY_DUSK_FOX -> 400;
            case CHERRY_SCOUT_BOT -> 395;
            case CHERRY_JADE_BEAST, CHERRY_HEAVY_WALKER -> 550;
            case CHERRY_RIFT_CRAB -> 2500;
            default -> health;
        };
    }

    public double attackFor(MatchTempo tempo) {
        return tempo.usesCherryV2CombatStats() && this == CHERRY_RIFT_CRAB ? 60 : attack;
    }

    public int getXp() {
        return xp;
    }

    public int getGold() {
        return gold;
    }

    public int getRespawnSeconds() {
        return respawnSeconds;
    }

    public String getBuff() {
        return buff;
    }

    public boolean isTeamGold() {
        return teamGold;
    }

    public CherryModel cherryModel() {
        return cherryModel;
    }

    public boolean canUseFixedSpawn() {
        return !isLargeBoss() || this == CHERRY_RIFT_CRAB;
    }

    /** 使用小型营地首刷时间的野怪。 */
    public boolean isSmallMonster() {
        return this == FROST_HARE || this == EMBER_IMP || this == SHADOW_FOX
                || this == THUNDER_BADGER || this == MIASMA_TOAD || this == STONE_SHELL_CRAB
                || this == CHERRY_FROST_HARE || this == CHERRY_DUSK_FOX || this == CHERRY_SCOUT_BOT;
    }

    /** 使用中型营地首刷时间的野怪。 */
    public boolean isMediumMonster() {
        return this == GOLD_PIG || this == SPRING_REEF_GUARDIAN || this == FROST_WEB_MATRIARCH
                || this == CHERRY_JADE_BEAST || this == CHERRY_HEAVY_WALKER;
    }

    /** 大型首领包括随机首领及樱隙前线的固定首领。 */
    public boolean isLargeBoss() {
        return this == AZURE_HORN_GUARDIAN || this == VERMILION_FLAME_TYRANT
                || this == GALE_ROC_MATRIARCH || this == OBSIDIAN_TORTOISE_WARDEN || this == CHERRY_RIFT_CRAB;
    }

    public static MonsterType byId(String id) {
        for (MonsterType t : values()) {
            if (t.id.equals(id)) {
                return t;
            }
        }
        return null;
    }
}
