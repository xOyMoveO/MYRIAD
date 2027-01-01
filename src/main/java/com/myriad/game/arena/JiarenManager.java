package com.myriad.game.arena;

import com.myriad.game.ModEntityTracker;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingGroundMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/**
 * 假人系统（训练目标）：
 * 以村民为载体（站桩无 AI），标记 UUID 集合识别；
 * 指令 /myriad jiaren create 生成假人，remove 清除周围 5 格；
 * 右键假人打开属性设置界面（生命/物攻/物防/法防）。
 * 假人血量由 mod 独立跟踪（MAX_HP=100000），因原版血量上限 1024 无法表达大血量；
 * 假人受击时只扣 mod 血量，原版血量保持满值，不会死亡。
 */
public final class JiarenManager {
    private JiarenManager() {}

    public static void initialize() {}

    /** 假人最大生命（mod 独立跟踪） */
    public static final float MAX_HP = 100000.0f;
    /** 训练场单名玩家同时可创建的训练人偶上限（敌方与友方合计）。 */
    public static final int MAX_PRACTICE_DUMMIES = 10;

    private static final Set<UUID> JIAREN = new HashSet<>();
    private static final Map<UUID, Float> HP = new HashMap<>();
    private static final Map<UUID, UUID> FRIENDLY_OWNER = new HashMap<>();

    private record Pool(int maximum,boolean locked){}
    private static final Map<UUID,Pool> POOLS=new HashMap<>();
    public static int remaining(ServerPlayer player){
        return TrainingGround.isTraining(player)?MAX_PRACTICE_DUMMIES-countOwnedIn(player,player.level()):0;
    }
    public static Villager practice(ServerPlayer p, Vec3 pos,int hp,int armor,int mr,boolean friendly,boolean lock){
        if(!TrainingGround.isTraining(p)||hp<100||hp>MAX_HP||armor<0||armor>1000||mr<0||mr>1000)return null;
        var dummy=createInternal(p,friendly,true);
        if(dummy==null)return null;
        dummy.setPos(pos.x,pos.y,pos.z);
        setDefenses(dummy,armor,mr);
        POOLS.put(dummy.getUUID(),new Pool(hp,lock));
        HP.put(dummy.getUUID(),(float)hp);
        return dummy;
    }
    public static float maximum(UUID id){return POOLS.containsKey(id)?POOLS.get(id).maximum:MAX_HP;}
    public static void regenerate(LivingEntity d){
        var id=d.getUUID();
        if(POOLS.containsKey(id))HP.computeIfPresent(id,(k,v)->Math.min(maximum(id),v+maximum(id)*.1f));
    }
    private static final Map<UUID, UUID> OWNER = new HashMap<>();
    private static final Map<UUID, ResourceKey<Level>> DUMMY_DIMENSION = new HashMap<>();
    private static final AttachmentType<UUID> PRACTICE_ATTACK_OWNER = AttachmentRegistry.create(
            Identifier.parse("myriad:training_dummy_attack_owner"), builder -> builder.syncWith(UUIDUtil.STREAM_CODEC,
                    (target, viewer) -> target instanceof LivingEntity dummy && viewer.level() == dummy.level()
                            && TrainingGround.isTraining(viewer) && ownedBy(viewer, dummy)));

    public static boolean ownedBy(ServerPlayer player, LivingEntity target) {
        return player.getUUID().equals(OWNER.get(target.getUUID()));
    }

    public static boolean isOwnedPracticeAttackTarget(Player player, LivingEntity target) {
        return player.getUUID().equals(((AttachmentTarget) target).getAttached(PRACTICE_ATTACK_OWNER));
    }

    public static boolean mayEdit(ServerPlayer player, LivingEntity target) {
        return isJiaren(target.getUUID()) && (!TrainingGround.isTraining(player.level()) || ownedBy(player, target));
    }

    public static void clearOwned(ServerPlayer player) {
        var server = player.level().getServer();
        for (UUID id : Set.copyOf(OWNER.keySet())) {
            if (!player.getUUID().equals(OWNER.get(id))) continue;
            var dim = DUMMY_DIMENSION.get(id);
            if (dim == null || (!TrainingGroundMap.KEY.equals(dim) && !player.level().dimension().equals(dim))) continue;
            var level = server.getLevel(dim);
            if (level != null) {
                var entity = level.getEntity(id);
                if (entity != null) entity.discard();
            }
            forget(id);
        }
    }

    public static void discardPracticeTarget(ServerPlayer player, LivingEntity dummy) {
        if (dummy == null || !ownedBy(player, dummy)) return;
        dummy.discard();
        forget(dummy.getUUID());
    }

    public static int ownedHere(ServerPlayer player) {
        int count = 0;
        for (var entry : OWNER.entrySet()) {
            if (!player.getUUID().equals(entry.getValue()) || !player.level().dimension().equals(DUMMY_DIMENSION.get(entry.getKey()))) continue;
            var entity = player.level().getEntity(entry.getKey());
            if (entity != null && entity.isAlive()) count++;
        }
        return count;
    }

    private static int countOwnedIn(ServerPlayer player, ServerLevel level) {
        var dimension = level.dimension();
        int count = 0;
        for (UUID id : Set.copyOf(OWNER.keySet())) {
            if (!player.getUUID().equals(OWNER.get(id))) continue;
            if (!dimension.equals(DUMMY_DIMENSION.get(id))) continue;
            var entity = level.getEntity(id);
            if (entity == null || !entity.isAlive()) {
                forget(id);
                continue;
            }
            count++;
        }
        return count;
    }

    private static void forget(UUID id) {
        JIAREN.remove(id);
        HP.remove(id);
        POOLS.remove(id);
        FRIENDLY_OWNER.remove(id);
        OWNER.remove(id);
        DUMMY_DIMENSION.remove(id);
    }

    public static boolean isJiaren(UUID uuid) {
        return JIAREN.contains(uuid);
    }

    public static boolean isFriendlyDummy(ServerPlayer player, LivingEntity entity) {
        return player.getUUID().equals(FRIENDLY_OWNER.get(entity.getUUID()));
    }

    /** 当前 mod 血量 */
    public static float hp(UUID uuid) {
        return HP.getOrDefault(uuid, MAX_HP);
    }

    /** 创建假人：原地生成 100000 血站桩村民（血量走 mod 跟踪） */
    public static void create(ServerPlayer player) {
        createInternal(player, false, false);
    }

    /** 生成仅对创建者视为友军的训练灵偶，可用于治疗、护盾与牵丝测试。 */
    public static void createFriendly(ServerPlayer player) {
        createInternal(player, true, false);
    }

    public static Villager createPracticeTarget(ServerPlayer player) {
        return createInternal(player, false, true);
    }

    private static Villager createInternal(ServerPlayer player, boolean friendly, boolean quietMessage) {
        ServerLevel level = (ServerLevel) player.level();
        boolean practice = TrainingGround.isTraining(player);
        if (practice && countOwnedIn(player, level) >= MAX_PRACTICE_DUMMIES) {
            player.sendSystemMessage(Component.translatable("message.myriad.jiaren_limit", MAX_PRACTICE_DUMMIES));
            return null;
        }
        Villager villager = EntityTypes.VILLAGER.create(level, EntitySpawnReason.MOB_SUMMONED);
        if (villager == null) {
            return null;
        }
        Vec3 forward = player.getLookAngle().multiply(1, 0, 1);
        villager.setPos(player.getX() + forward.x * 3, player.getY(), player.getZ() + forward.z * 3);
        villager.setNoAi(true);
        villager.setSilent(true);
        villager.setCustomName(friendly ? Component.literal("友方灵偶").withStyle(net.minecraft.ChatFormatting.GREEN)
                : Component.translatable("entity.myriad.jiaren"));
        villager.setCustomNameVisible(true);
        villager.setPermanentlyInvulnerable(false);
        // 原版血量有上限（1024），假人血量走 mod 独立跟踪；原版血量保持满值避免误伤死亡
        villager.getAttribute(Attributes.MAX_HEALTH).setBaseValue(20.0);
        var physicalDefense = villager.getAttribute(com.myriad.registry.ModAttributes.PHYSICAL_DEFENSE);
        var magicDefense = villager.getAttribute(com.myriad.registry.ModAttributes.MAGIC_RESISTANCE);
        if (physicalDefense != null) physicalDefense.setBaseValue(0.0);
        if (magicDefense != null) magicDefense.setBaseValue(0.0);
        villager.setHealth(20.0f);
        OWNER.put(villager.getUUID(), player.getUUID());
        DUMMY_DIMENSION.put(villager.getUUID(), level.dimension());
        if (practice && !friendly) {
            ((AttachmentTarget) villager).setAttached(PRACTICE_ATTACK_OWNER, player.getUUID());
        }
        if (!level.addFreshEntity(ModEntityTracker.markGenerated(villager))) {
            forget(villager.getUUID());
            return null;
        }
        JIAREN.add(villager.getUUID());
        if (friendly) FRIENDLY_OWNER.put(villager.getUUID(), player.getUUID());
        HP.put(villager.getUUID(), MAX_HP);
        if (!quietMessage) player.sendSystemMessage(Component.translatable("message.myriad.jiaren_created"));
        return villager;
    }

    public static double physicalDefense(LivingEntity jiaren) {
        var attribute = jiaren.getAttribute(com.myriad.registry.ModAttributes.PHYSICAL_DEFENSE);
        return attribute == null ? 0.0 : attribute.getValue();
    }

    public static double magicDefense(LivingEntity jiaren) {
        var attribute = jiaren.getAttribute(com.myriad.registry.ModAttributes.MAGIC_RESISTANCE);
        return attribute == null ? 0.0 : attribute.getValue();
    }

    /** 服务端校验后的假人双防设置，范围与属性注册上限保持一致。 */
    public static void setDefenses(LivingEntity jiaren, double physical, double magic) {
        if (!isJiaren(jiaren.getUUID())) return;
        var pd = jiaren.getAttribute(com.myriad.registry.ModAttributes.PHYSICAL_DEFENSE);
        var mr = jiaren.getAttribute(com.myriad.registry.ModAttributes.MAGIC_RESISTANCE);
        if (pd != null) pd.setBaseValue(net.minecraft.util.Mth.clamp(physical, 0.0, 1000.0));
        if (mr != null) mr.setBaseValue(net.minecraft.util.Mth.clamp(magic, 0.0, 1000.0));
    }

    /** 假人受击：只减少 mod 血量（打空后重置满血，训练目标常驻） */
    public static void damage(LivingEntity jiaren, float amount) {
        UUID id = jiaren.getUUID();
        if(POOLS.containsKey(id)&&POOLS.get(id).locked)return;
        float hp = Math.max(0.0f, HP.getOrDefault(id, MAX_HP) - amount);
        HP.put(id, hp);
        if (hp <= 0.0f) {
            HP.put(id, maximum(id));
        }
    }

    /** 清除周围 5 格内假人 */
    public static void removeNearby(ServerPlayer player) {
        ServerLevel level = (ServerLevel) player.level();
        int removed = 0;
        for (Villager villager : level.getEntitiesOfClass(Villager.class,
                player.getBoundingBox().inflate(5.0), v -> mayEdit(player, v))) {
            villager.discard();
            forget(villager.getUUID());
            removed++;
        }
        player.sendSystemMessage(Component.translatable("message.myriad.jiaren_removed", removed));
    }

    /** 清除当前维度中由该玩家创建的全部人偶（不受距离限制）。 */
    public static int removeOwned(ServerPlayer player) {
        ServerLevel level = (ServerLevel) player.level();
        var dimension = level.dimension();
        int removed = 0;
        for (UUID id : Set.copyOf(OWNER.keySet())) {
            if (!player.getUUID().equals(OWNER.get(id))) continue;
            if (!dimension.equals(DUMMY_DIMENSION.get(id))) continue;
            var entity = level.getEntity(id);
            if (entity != null && entity.isAlive()) {
                entity.discard();
                removed++;
            }
            forget(id);
        }
        player.sendSystemMessage(Component.translatable("message.myriad.jiaren_removed", removed));
        return removed;
    }

    /** 新一轮模组玩法开启时清除所有训练假人与其血量缓存。 */
    public static void clearGenerated(net.minecraft.server.MinecraftServer server) {
        for (ServerLevel level : server.getAllLevels()) clearGenerated(level);
        OWNER.clear();
        DUMMY_DIMENSION.clear();
        JIAREN.clear();
        HP.clear();
        POOLS.clear();
        FRIENDLY_OWNER.clear();
    }
    public static void clearGenerated(ServerLevel level) {
        for (var entity : level.getAllEntities()) {
            if (entity instanceof Villager && JIAREN.contains(entity.getUUID())) {
                forget(entity.getUUID());
                entity.discard();
            }
        }
    }

}
