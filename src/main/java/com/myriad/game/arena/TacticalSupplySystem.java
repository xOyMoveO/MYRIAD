package com.myriad.game.arena;

import com.myriad.game.BaseRules;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ModEntityTracker;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Display.BillboardConstraints;
import net.minecraft.world.entity.Display.ItemDisplay;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import com.myriad.network.payload.SupplyUsePayload;
import com.myriad.network.payload.UseSupplyPayload;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import com.myriad.registry.ModItems;
import net.minecraft.world.InteractionHand;

/** 对局消耗品、陷阱与视野饰品。所有探测与触发均由服务端判定。 */
public final class TacticalSupplySystem {
    private TacticalSupplySystem() {}

    public static final int BLOOD_DURATION = 8 * 20;
    public static final int MANA_DURATION = 5 * 20;
    public static final int BLOOD_PULSE_BASE = 8;
    public static final int MANA_PULSE_BASE = 16;
    public static final float BLOOD_PULSE_MAX_HEALTH_PERCENT = 1.25f;
    public static final int MANA_PULSE_MAX_MANA_PERCENT = 2;
    public static final int WARD_DURATION = 120 * 20;
    public static final int TRAP_DURATION = 90 * 20;
    public static final double WARD_RADIUS = 20.0;
    public static final double WARD_CAST_RADIUS = 6.0;
    public static final double TRAP_CAST_RADIUS = 6.0;
    public static final double TRUE_SIGHT_RADIUS = 12.0;
    public static final double TRAP_RADIUS = 2.5;

    public static final int PILL_LIMIT = 5;
    public static final int PILL_PULSE_TICKS = 20;
    public static final int TRUE_SIGHT_DURATION = 10 * 20;
    public static final int TRAP_SLOW_TICKS = 60;
    public static final int TRAP_SLOW_AMPLIFIER = 2;
    public static final int TRAP_REVEAL_TICKS = 100;

    private record Regeneration(long nextTick, long endTick) {
        static Regeneration start(long now,int duration) { return new Regeneration(now+PILL_PULSE_TICKS,now+duration); }
        Regeneration advance() { return new Regeneration(nextTick+PILL_PULSE_TICKS,endTick); }
    }
    private static final Map<UUID, Regeneration> BLOOD_REMAINING = new HashMap<>();
    private static final Map<UUID, Regeneration> MANA_REMAINING = new HashMap<>();
    private static final Map<UUID, Long> TRUE_SIGHT_UNTIL = new HashMap<>();
    private static final List<Deployable> DEPLOYABLES = new ArrayList<>();

    public static List<String> supplyIds() {
        return List.of("blood_pill", "mana_pill", "spirit_snare", "scout_totem", "true_sight_charm");
    }

    public static boolean isSupply(String id) {
        return offer(id) != null;
    }

    public static int supplyPrice(String id) {
        SupplyOffer offer = offer(id);
        return offer == null ? 0 : offer.price;
    }

    public static Component supplyDescription(String id) {
        String key = "item.myriad." + id + ".desc";
        return switch (id) {
            case "blood_pill" -> bloodText(key);
            case "mana_pill" -> manaText(key);
            default -> Component.translatable(key);
        };
    }

    private static Component bloodText(String key) {
        return Component.translatable(key, BLOOD_DURATION / 20, BLOOD_PULSE_BASE, BLOOD_PULSE_MAX_HEALTH_PERCENT,
                PlayerDataProvider.COMBAT_WINDOW_TICKS / 20,
                (int) Math.round(100 * PlayerDataProvider.IN_COMBAT_HEALTH_REGEN_MULTIPLIER));
    }

    private static Component manaText(String key) {
        return Component.translatable(key, MANA_DURATION / 20, MANA_PULSE_BASE, MANA_PULSE_MAX_MANA_PERCENT);
    }

    /** 使用对局金币购买补给；视野饰品互斥，购买时会自动替换。 */
    public static boolean buy(ServerPlayer player, String id) {
        PlayerData data = PlayerDataProvider.get(player);
        if (data == null || !BaseRules.canBuySupplies(player)) {
            if (data != null && ModState.isActiveFor(player))
                player.sendSystemMessage(Component.translatable("message.myriad.shop_base_only"));
            return false;
        }
        SupplyOffer offer = offer(id);
        if (offer == null) {
            player.sendSystemMessage(Component.translatable("message.myriad.supply_unknown"));
            return false;
        }
        Item item = offer.item.get();
        if ((item == ModItems.BLOOD_PILL.get() || item == ModItems.MANA_PILL.get())
                && pillCount(player) + offer.count > PILL_LIMIT) {
            player.sendSystemMessage(Component.translatable("message.myriad.pill_limit"));
            return false;
        }
        boolean free = TrainingMode.isEnabled(player) && TrainingMode.isNoGoldCost(player);
        if (!free && data.getGold() < offer.price) {
            player.sendSystemMessage(Component.translatable("message.myriad.supply_no_gold"));
            return false;
        }
        if (item == ModItems.SCOUT_TOTEM.get() || item == ModItems.TRUE_SIGHT_CHARM.get()) {
            removeVisionTrinkets(player);
        }
        ItemStack bought = new ItemStack(item, offer.count);
        Component itemName = bought.getHoverName();
        if (!player.getInventory().add(bought)) player.drop(bought, false, net.minecraft.util.Prediction.SERVER_ONLY);
        if (!free) data.spendGold(offer.price);
        if (item == ModItems.MANA_PILL.get()) com.myriad.game.intro.Trial.pill(player,false);
        PlayerDataProvider.syncToClient(player);
        player.sendSystemMessage(Component.translatable("message.myriad.supply_bought",
                itemName, offer.price));
        return true;
    }

    public static SupplyOffer offer(String id) {
        return switch (id) {
            case "blood_pill" -> new SupplyOffer(() -> ModItems.BLOOD_PILL.get(), 60, 1);
            case "mana_pill" -> new SupplyOffer(() -> ModItems.MANA_PILL.get(), 60, 1);
            case "spirit_snare" -> new SupplyOffer(() -> ModItems.SPIRIT_SNARE.get(), 100, 1);
            case "scout_totem" -> new SupplyOffer(() -> ModItems.SCOUT_TOTEM.get(), 150, 1);
            case "true_sight_charm" -> new SupplyOffer(() -> ModItems.TRUE_SIGHT_CHARM.get(), 300, 1);
            default -> null;
        };
    }

    public static void clearRegeneration(ServerPlayer player) {
        UUID playerId = player.getUUID();
        BLOOD_REMAINING.remove(playerId);
        MANA_REMAINING.remove(playerId);
        TRUE_SIGHT_UNTIL.remove(playerId);
        clearRegenerationBuffs(player);
    }

    private static void clearRegenerationBuffs(ServerPlayer player) {
        PlayerData data = PlayerDataProvider.get(player);
        data.setBuff("blood_pill", 0);
        data.setBuff("mana_pill", 0);
    }

    public static void clearPlayer(ServerPlayer player) {
        clearFor(List.of(player.getUUID()));
        clearRegenerationBuffs(player);
    }

    public static boolean tryUse(ServerPlayer player, ItemStack stack) {
        return tryUse(player, stack, InteractionHand.MAIN_HAND);
    }

    /** 战术腰带独立快捷键触发：由服务端扫描背包并经副手动画结算，不切换主手武器。 */
    public static boolean tryUseBeltSlot(ServerPlayer player, int beltSlot) {
        return useBeltSlot(player, beltSlot, false);
    }

    /** Distinguish a consumed item from a handled but rejected key press. */
    public static boolean consumeBeltSlot(ServerPlayer player, int beltSlot) {
        return useBeltSlot(player, beltSlot, true);
    }

    private static boolean useBeltSlot(ServerPlayer player, int beltSlot, boolean requireConsumption) {
        if (player == null || !ModState.isActiveFor(player)
                || com.myriad.game.lobby.LobbySafety.isLobby(player)
                || player.isSpectator()) {
            return false;
        }
        ItemStack stack = findBeltStack(player, beltSlot);
        if (stack.isEmpty()) {
            return false;
        }
        int count = stack.getCount();
        return tryUse(player, stack, InteractionHand.OFF_HAND) && (!requireConsumption || stack.getCount() < count);
    }

    private static ItemStack findBeltStack(ServerPlayer player, int beltSlot) {
        return switch (beltSlot) {
            case UseSupplyPayload.SLOT_POTION -> choosePotionStack(player);
            case UseSupplyPayload.SLOT_VISION -> {
                ItemStack totem = findInventoryItem(player, ModItems.SCOUT_TOTEM.get());
                yield !totem.isEmpty() ? totem : findInventoryItem(player, ModItems.TRUE_SIGHT_CHARM.get());
            }
            case UseSupplyPayload.SLOT_TRAP -> findInventoryItem(player, ModItems.SPIRIT_SNARE.get());
            case UseSupplyPayload.ITEM_BLOOD_PILL -> findInventoryItem(player, ModItems.BLOOD_PILL.get());
            case UseSupplyPayload.ITEM_MANA_PILL -> findInventoryItem(player, ModItems.MANA_PILL.get());
            case UseSupplyPayload.ITEM_SCOUT_TOTEM -> findInventoryItem(player, ModItems.SCOUT_TOTEM.get());
            case UseSupplyPayload.ITEM_TRUE_SIGHT_CHARM -> findInventoryItem(player, ModItems.TRUE_SIGHT_CHARM.get());
            case UseSupplyPayload.ITEM_SPIRIT_SNARE -> findInventoryItem(player, ModItems.SPIRIT_SNARE.get());
            default -> ItemStack.EMPTY;
        };
    }

    private static ItemStack choosePotionStack(ServerPlayer player) {
        ItemStack blood = findInventoryItem(player, ModItems.BLOOD_PILL.get());
        ItemStack mana = findInventoryItem(player, ModItems.MANA_PILL.get());
        if (blood.isEmpty()) return mana;
        if (mana.isEmpty()) return blood;
        UUID id = player.getUUID();
        boolean canBlood = player.isAlive() && !BLOOD_REMAINING.containsKey(id)
                && player.getHealth() < player.getMaxHealth();
        PlayerData data = PlayerDataProvider.get(player);
        float maxMana = (float) player.getAttributeValue(ModAttributes.MAX_MANA);
        boolean canMana = player.isAlive() && data != null && !MANA_REMAINING.containsKey(id)
                && maxMana > 0f && needsMana(player,data,maxMana);
        if (canBlood && !canMana) return blood;
        if (canMana && !canBlood) return mana;
        if (canBlood && canMana) {
            float hpRatio = player.getMaxHealth() > 0f ? player.getHealth() / player.getMaxHealth() : 1f;
            float mpRatio = data.getMana() / maxMana;
            return (mpRatio + 0.15f < hpRatio && hpRatio > 0.75f) ? mana : blood;
        }
        return blood;
    }

    private static ItemStack findInventoryItem(ServerPlayer player, Item target) {
        if (player.getOffhandItem().is(target)) return player.getOffhandItem();
        var inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.is(target)) return stack;
        }
        return ItemStack.EMPTY;
    }

    public static boolean tryUse(ServerPlayer player, ItemStack stack, InteractionHand hand) {
        if (stack == null || stack.isEmpty()) return false;
        if (!stack.is(ModItems.BLOOD_PILL.get()) && !stack.is(ModItems.MANA_PILL.get())
                && !stack.is(ModItems.SPIRIT_SNARE.get()) && !stack.is(ModItems.SCOUT_TOTEM.get())
                && !stack.is(ModItems.TRUE_SIGHT_CHARM.get())) return false;
        if (!TrainingGround.canFight(player)) {
            player.sendSystemMessage(Component.translatable("message.myriad.supply_match_only"));
            return true;
        }
        PlayerData data = PlayerDataProvider.get(player);
        if (data == null) return true;

        if (stack.is(ModItems.BLOOD_PILL.get())) {
            if (!player.isAlive() || BLOOD_REMAINING.containsKey(player.getUUID()) || player.getHealth() >= player.getMaxHealth()) {
                player.sendSystemMessage(Component.translatable("message.myriad.supply_cannot_use"));
                return true;
            }
            BLOOD_REMAINING.put(player.getUUID(), Regeneration.start(player.level().getGameTime(),BLOOD_DURATION));
            data.setBuff("blood_pill", BLOOD_DURATION);
            consume(player, stack);
            notifyUsed(player, hand, SupplyUsePayload.BLOOD_PILL);
            playUse(player, ParticleTypes.HEART);
            player.sendSystemMessage(bloodText("message.myriad.blood_pill_used"));
            return true;
        }
        if (stack.is(ModItems.MANA_PILL.get())) {
            float maxMana = (float) player.getAttributeValue(ModAttributes.MAX_MANA);
            if (!player.isAlive() || MANA_REMAINING.containsKey(player.getUUID()) || !needsMana(player,data,maxMana)) {
                player.sendSystemMessage(Component.translatable("message.myriad.supply_cannot_use"));
                return true;
            }
            com.myriad.character.skills.qinuo.QinuoState.supply(player,0,true);
            MANA_REMAINING.put(player.getUUID(), Regeneration.start(player.level().getGameTime(),MANA_DURATION));
            data.setBuff("mana_pill", MANA_DURATION);
            consume(player, stack);
            com.myriad.game.intro.Trial.pill(player,true);
            notifyUsed(player, hand, SupplyUsePayload.MANA_PILL);
            playUse(player, ParticleTypes.ENCHANT);
            player.sendSystemMessage(manaText("message.myriad.mana_pill_used"));
            return true;
        }
        if (stack.is(ModItems.TRUE_SIGHT_CHARM.get())) {
            TRUE_SIGHT_UNTIL.put(player.getUUID(), player.level().getGameTime() + TRUE_SIGHT_DURATION);
            consume(player, stack);
            notifyUsed(player, hand, SupplyUsePayload.TRUE_SIGHT_CHARM);
            player.sendSystemMessage(Component.translatable("message.myriad.true_sight_active"));
            return true;
        }
        Faction faction = factionOf(player);
        if (faction == null && TrainingMode.isEnabled(player)) faction = Faction.GUARDIAN;
        Vec3 pos = stack.is(ModItems.SCOUT_TOTEM.get())
                ? resolveTotemPlacement(player.level(), player)
                : resolveTrapPlacement(player.level(), player);
        if (faction == null || pos == null) {
            player.sendSystemMessage(Component.translatable("message.myriad.supply_no_ground"));
            return true;
        }
        if (stack.is(ModItems.SCOUT_TOTEM.get())) {
            limitOwned(player.getUUID(), Kind.WARD, 1);
            DEPLOYABLES.add(spawnDeployable(player.level(), player, faction, pos, Kind.WARD, WARD_DURATION));
            consume(player, stack);
            notifyUsed(player, hand, SupplyUsePayload.SCOUT_TOTEM);
            player.sendSystemMessage(Component.translatable("message.myriad.scout_totem_placed"));
            return true;
        }
        if (ownedCount(player.getUUID(), Kind.TRAP) >= 3) {
            limitOwned(player.getUUID(), Kind.TRAP, 2);
        }
        DEPLOYABLES.add(spawnDeployable(player.level(), player, faction, pos, Kind.TRAP, TRAP_DURATION));
        consume(player, stack);
        notifyUsed(player, hand, SupplyUsePayload.SPIRIT_SNARE);
        player.sendSystemMessage(Component.translatable("message.myriad.spirit_snare_placed"));
        return true;
    }

    private static void notifyUsed(ServerPlayer player, InteractionHand hand, int kind) {
        InteractionHand activeHand = hand == null ? InteractionHand.MAIN_HAND : hand;
        player.swing(activeHand, net.minecraft.world.item.component.SwingAnimation.DEFAULT, true);
        SupplyUsePayload.send(player, kind, activeHand == InteractionHand.OFF_HAND);
    }

    public static void tick(ServerLevel level) {
        long now = level.getGameTime();
        tickRegeneration(level, now);
        if (now % 5 == 0) tickTotemPlacementPreview(level);
        if (now % 10 != 0) return;
        for (Deployable deployable : DEPLOYABLES) {
            if (deployable.level == level && deployable.visual != null) deployable.visual.setGlowingTag(false);
        }
        Iterator<Deployable> iterator = DEPLOYABLES.iterator();
        while (iterator.hasNext()) {
            Deployable deployable = iterator.next();
            if (deployable.level != level) continue;
            if (deployable.expireTick <= now || deployable.visual == null || !deployable.visual.isAlive()) {
                discard(deployable);
                iterator.remove();
                continue;
            }
            if (deployable.kind == Kind.WARD) tickWard(level, deployable);
            else if (triggerTrap(level, deployable)) {
                discard(deployable);
                iterator.remove();
            } else {
                hideTrapFromEnemies(level, deployable);
            }
        }
        tickTrueSight(level);
    }

    private static void tickRegeneration(ServerLevel level, long now) {
        for (ServerPlayer player : level.players()) {
            if (now % 20 == 0) enforcePillLimit(player);
            tickRegeneration(player, now);
        }
    }

    private static boolean needsMana(ServerPlayer player, PlayerData data, float max) {
        return "qinuo".equals(data.getCharacterId())
                ? com.myriad.character.skills.qinuo.QinuoState.needsSupply(player) : data.getMana() < max;
    }

    public static void tickRegeneration(ServerPlayer player, long now) {
        UUID id = player.getUUID();
        Regeneration health = BLOOD_REMAINING.get(id);
        Regeneration mana = MANA_REMAINING.get(id);
        if (health == null && mana == null) return;
        PlayerData data = PlayerDataProvider.get(player);
        boolean changed = false;
        if (health != null) {
            if (player.isAlive() && now >= health.nextTick() && now <= health.endTick()
                    && player.getHealth() < player.getMaxHealth()) {
                float pulse = bloodPerSecond(player.getMaxHealth());
                if (PlayerDataProvider.isInCombat(now, data.getLastCombatGameTime()))
                    pulse *= (float) PlayerDataProvider.IN_COMBAT_HEALTH_REGEN_MULTIPLIER;
                com.myriad.combat.CombatTelemetry.heal(player, pulse, "blood_pill");
                changed = true;
            }
            if (!player.isAlive() || now >= health.endTick() || player.getHealth() >= player.getMaxHealth()) {
                BLOOD_REMAINING.remove(id);
                data.setBuff("blood_pill", 0);
                changed = true;
            } else if (now >= health.nextTick()) BLOOD_REMAINING.put(id, health.advance());
        }
        if (mana != null) {
            float max = (float) player.getAttributeValue(ModAttributes.MAX_MANA);
            if (player.isAlive() && now >= mana.nextTick() && now <= mana.endTick() && needsMana(player,data,max)) {
                if ("qinuo".equals(data.getCharacterId())) com.myriad.character.skills.qinuo.QinuoState.supply(player,manaPerSecond(max),false);
                else data.setMana(Math.min(max, data.getMana() + manaPerSecond(max)));
                changed = true;
            }
            if (!player.isAlive() || now >= mana.endTick() || !needsMana(player,data,max)) {
                MANA_REMAINING.remove(id);
                data.setBuff("mana_pill", 0);
                changed = true;
            } else if (now >= mana.nextTick()) MANA_REMAINING.put(id, mana.advance());
        }
        if (changed) PlayerDataProvider.syncToClient(player);
    }

    public static float bloodPerSecond(float maxHealth) {
        return BLOOD_PULSE_BASE + BLOOD_PULSE_MAX_HEALTH_PERCENT / 100 * maxHealth;
    }

    public static float manaPerSecond(float maxMana) {
        return MANA_PULSE_BASE + MANA_PULSE_MAX_MANA_PERCENT / 100f * maxMana;
    }

    private static void tickWard(ServerLevel level, Deployable ward) {
        AABB area = new AABB(ward.pos, ward.pos).inflate(WARD_RADIUS);
        for (ServerPlayer target : level.getEntitiesOfClass(ServerPlayer.class, area,
                p -> p.isAlive() && enemyOf(ward, p))) {
            target.addEffect(new MobEffectInstance(MobEffects.GLOWING, 30, 0, true, false, true));
        }
        level.sendParticles(ParticleTypes.END_ROD, ward.pos.x, ward.pos.y + 0.6, ward.pos.z,
                2, 0.15, 0.25, 0.15, 0.01);
    }

    private static boolean triggerTrap(ServerLevel level, Deployable trap) {
        AABB area = new AABB(trap.pos, trap.pos).inflate(TRAP_RADIUS);
        List<ServerPlayer> targets = level.getEntitiesOfClass(ServerPlayer.class, area,
                p -> p.isAlive() && enemyOf(trap, p));
        if (targets.isEmpty()) return false;
        ServerPlayer target = targets.get(0);
        target.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, TRAP_SLOW_TICKS, TRAP_SLOW_AMPLIFIER, true, true, true));
        target.addEffect(new MobEffectInstance(MobEffects.GLOWING, TRAP_REVEAL_TICKS, 0, true, false, true));
        level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, trap.pos.x, trap.pos.y + 0.3, trap.pos.z,
                28, 0.8, 0.4, 0.8, 0.04);
        level.playSound(null, trap.pos.x, trap.pos.y, trap.pos.z,
                SoundEvents.CHAIN_BREAK, SoundSource.PLAYERS, 1.0f, 0.8f);
        target.sendSystemMessage(Component.translatable("message.myriad.spirit_snare_triggered"));
        return true;
    }

    /** 陷阱实体仍由服务端统一追踪，但每个刷新周期向敌方客户端撤回实体，友方保持可见。 */
    private static void hideTrapFromEnemies(ServerLevel level, Deployable trap) {
        if (trap.visual == null || !trap.visual.isAlive()) return;
        for (ServerPlayer viewer : level.players()) {
            if (enemyOf(trap, viewer)) {
                viewer.connection.send(new ClientboundRemoveEntitiesPacket(trap.visual.getId()));
            }
        }
    }

    private static void tickTrueSight(ServerLevel level) {
        for (ServerPlayer player : level.players()) {
            long until = TRUE_SIGHT_UNTIL.getOrDefault(player.getUUID(), 0L);
            if (until <= level.getGameTime()) {
                TRUE_SIGHT_UNTIL.remove(player.getUUID());
                continue;
            }
            Faction faction = factionOf(player);
            if (faction == null) continue;
            for (Deployable deployable : DEPLOYABLES) {
                if (deployable.level == level && deployable.visual != null && enemyOf(deployable, player)
                        && deployable.pos.distanceToSqr(player.position()) <= TRUE_SIGHT_RADIUS * TRUE_SIGHT_RADIUS) {
                    deployable.visual.setGlowingTag(true);
                    level.sendParticles(ParticleTypes.WITCH, deployable.pos.x, deployable.pos.y + 0.4, deployable.pos.z,
                            2, 0.2, 0.2, 0.2, 0.01);
                }
            }
            AABB area = player.getBoundingBox().inflate(15.0);
            for (ServerPlayer enemy : level.getEntitiesOfClass(ServerPlayer.class, area,
                    p -> p.isAlive() && p != player && factionOf(p) != null
                            && (TrainingGround.isTraining(player) ? TrainingGround.mayInteract(player, p) : factionOf(p) != faction))) {
                enemy.addEffect(new MobEffectInstance(MobEffects.GLOWING, 30, 0, true, false, true));
            }
        }
    }

    private static Deployable spawnDeployable(ServerLevel level, ServerPlayer owner, Faction faction,
            Vec3 pos, Kind kind, int duration) {
        ItemDisplay display = EntityTypes.ITEM_DISPLAY.create(level, EntitySpawnReason.MOB_SUMMONED);
        if (display != null) {
            display.getSlot(0).set(new ItemStack(kind == Kind.WARD
                    ? ModItems.SCOUT_TOTEM.get() : ModItems.SPIRIT_SNARE.get()));
            display.setItemTransform(ItemDisplayContext.FIXED);
            display.setBillboardConstraints(BillboardConstraints.FIXED);
            display.setYRot(owner.getYRot());
            display.setPos(pos.x, pos.y + (kind == Kind.WARD ? 0.50 : 0.505), pos.z);
            level.addFreshEntity(ModEntityTracker.markGenerated(display));
        }
        return new Deployable(level, owner.getUUID(), faction, pos, level.getGameTime() + duration, kind, display);
    }

    /** 客户端与服务端共享的缚灵陷阱选点：优先取 6 格内准星命中的地面方块顶面，未命中时回退至身前 3 格地面。 */
    public static Vec3 resolveTrapPlacement(Level level, Player player) {
        if (level == null || player == null) return null;
        Vec3 aimed = resolveAimedGroundPoint(level, player, TRAP_CAST_RADIUS);
        if (aimed != null) return aimed;
        return fallbackTrapPlacement(level, player);
    }

    private static Vec3 fallbackTrapPlacement(Level level, Player player) {
        Vec3 look = player.getLookAngle();
        int x = (int) Math.floor(player.getX() + look.x * 3.0);
        int z = (int) Math.floor(player.getZ() + look.z * 3.0);
        int startY = player.blockPosition().getY() + 2;
        for (int y = startY; y >= startY - 7; y--) {
            BlockPos feet = new BlockPos(x, y, z);
            if (!level.isLoaded(feet)) continue;
            if (level.getBlockState(feet).isAir() && !level.getBlockState(feet.below()).isAir()) {
                return Vec3.atBottomCenterOf(feet);
            }
        }
        return null;
    }

    /** 客户端与服务端共享的侦灵图腾选点：仅接受玩家视线 6 格内命中的实体方块顶面。 */
    public static Vec3 resolveTotemPlacement(Level level, Player player) {
        if (level == null || player == null) return null;
        return resolveAimedGroundPoint(level, player, WARD_CAST_RADIUS);
    }

    private static Vec3 resolveAimedGroundPoint(Level level, Player player, double maxRadius) {
        Vec3 start = player.getEyePosition();
        Vec3 direction = player.getLookAngle();
        for (double distance = 0.125; distance <= maxRadius; distance += 0.125) {
            BlockPos hit = BlockPos.containing(start.add(direction.scale(distance)));
            if (!level.isLoaded(hit) || !level.getBlockState(hit).isSolid()) continue;
            BlockPos feet = hit.above();
            if (level.getBlockState(feet).isAir()) return Vec3.atBottomCenterOf(feet);
            return null;
        }
        return null;
    }

    /** 仅向手持侦灵图腾的本人发送施法范围和准星落点预览。 */
    private static void tickTotemPlacementPreview(ServerLevel level) {
        for (ServerPlayer player : level.players()) {
            if (!TrainingGround.canFight(player)) continue;
            if (!player.getMainHandItem().is(ModItems.SCOUT_TOTEM.get())
                    && !player.getOffhandItem().is(ModItems.SCOUT_TOTEM.get())) continue;
            double centerY = player.getY() + 0.08;
            for (int i = 0; i < 24; i++) {
                double angle = Math.PI * 2.0 * i / 24.0;
                level.sendParticles(player, ParticleTypes.ENCHANT, false, false,
                        player.getX() + Math.cos(angle) * WARD_CAST_RADIUS,
                        centerY,
                        player.getZ() + Math.sin(angle) * WARD_CAST_RADIUS,
                        1, 0, 0, 0, 0);
            }
            Vec3 target = resolveTotemPlacement(level, player);
            if (target == null) continue;
            for (int i = 0; i < 12; i++) {
                double angle = Math.PI * 2.0 * i / 12.0;
                level.sendParticles(player, ParticleTypes.END_ROD, false, false,
                        target.x + Math.cos(angle) * 0.65,
                        target.y + 0.08,
                        target.z + Math.sin(angle) * 0.65,
                        1, 0, 0, 0, 0);
            }
            level.sendParticles(player, ParticleTypes.ELECTRIC_SPARK, false, false,
                    target.x, target.y + 0.18, target.z, 5, 0.16, 0.03, 0.16, 0.01);
        }
    }

    private static boolean enemyOf(Deployable deployable, ServerPlayer player) {
        if (TrainingGround.isTraining(deployable.level)) {
            ServerPlayer owner = com.myriad.game.ai.AiMatchRuntime.resolveHero(deployable.level.getServer(), deployable.owner);
            return owner != null && owner != player && TrainingGround.mayInteract(owner, player);
        }
        Faction faction = factionOf(player);
        return faction != null && faction != deployable.faction;
    }

    private static Faction factionOf(ServerPlayer player) {
        if (com.myriad.game.intro.Trial.fighter(player) || TrainingMode.isEnabled(player)) return PlayerDataProvider.get(player).getFaction();
        GameManager manager = GameManager.get();
        return manager == null || !manager.isParticipant(player.getUUID()) ? null : manager.factionOf(player);
    }

    private static boolean hasItem(ServerPlayer player, net.minecraft.world.item.Item item) {
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            if (player.getInventory().getItem(i).is(item)) return true;
        }
        return false;
    }

    private static int pillCount(ServerPlayer player) {
        int count = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.is(ModItems.BLOOD_PILL.get()) || stack.is(ModItems.MANA_PILL.get())) {
                count += stack.getCount();
            }
        }
        return count;
    }

    /** 两类丹药共享五瓶携带上限；处理拾取、指令或创造模式等非商店来源。 */
    private static void enforcePillLimit(ServerPlayer player) {
        int remaining = PILL_LIMIT;
        boolean trimmed = false;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (!stack.is(ModItems.BLOOD_PILL.get()) && !stack.is(ModItems.MANA_PILL.get())) continue;
            if (remaining <= 0) {
                stack.setCount(0);
                trimmed = true;
                continue;
            }
            if (stack.getCount() > remaining) {
                stack.setCount(remaining);
                trimmed = true;
            }
            remaining -= stack.getCount();
        }
        if (trimmed) player.sendSystemMessage(Component.translatable("message.myriad.pill_limit"));
    }

    private static void removeVisionTrinkets(ServerPlayer player) {
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.is(ModItems.SCOUT_TOTEM.get()) || stack.is(ModItems.TRUE_SIGHT_CHARM.get())) {
                player.getInventory().setItem(i, ItemStack.EMPTY);
            }
        }
    }

    private static int ownedCount(UUID owner, Kind kind) {
        int count = 0;
        for (Deployable d : DEPLOYABLES) if (d.owner.equals(owner) && d.kind == kind) count++;
        return count;
    }

    private static void limitOwned(UUID owner, Kind kind, int keep) {
        while (ownedCount(owner, kind) > keep) {
            for (int i = 0; i < DEPLOYABLES.size(); i++) {
                Deployable d = DEPLOYABLES.get(i);
                if (d.owner.equals(owner) && d.kind == kind) {
                    discard(d);
                    DEPLOYABLES.remove(i);
                    break;
                }
            }
        }
    }

    private static void consume(ServerPlayer player, ItemStack stack) {
        if (!player.hasInfiniteMaterials()) stack.shrink(1);
    }

    private static void playUse(ServerPlayer player, net.minecraft.core.particles.ParticleOptions particle) {
        ServerLevel level = player.level();
        level.sendParticles(particle, player.getX(), player.getY() + 1.0, player.getZ(),
                12, 0.35, 0.5, 0.35, 0.03);
        level.playSound(null, player.blockPosition(), SoundEvents.HONEY_DRINK.value(),
                SoundSource.PLAYERS, 0.8f, 1.2f);
    }

    private static void discard(Deployable deployable) {
        if (deployable.visual != null && deployable.visual.isAlive()) deployable.visual.discard();
    }

    /** 战争迷雾读取的本阵营侦灵图腾位置快照。 */
    public static List<Vec3> wardPositions(ServerLevel level, Faction faction) {
        if (faction == null) return List.of();
        List<Vec3> result = new ArrayList<>();
        for (Deployable deployable : DEPLOYABLES) {
            if (deployable.level == level && deployable.kind == Kind.WARD && deployable.faction == faction) result.add(deployable.pos);
        }
        return List.copyOf(result);
    }

    public static double wardVisionRadiusSqr() {
        return WARD_RADIUS * WARD_RADIUS;
    }

    public static double trueSightRadiusSqr() {
        return TRUE_SIGHT_RADIUS * TRUE_SIGHT_RADIUS;
    }

    public static boolean hasActiveTrueSight(ServerPlayer player) {
        return player != null && TRUE_SIGHT_UNTIL.getOrDefault(player.getUUID(), 0L)
                > player.level().getGameTime();
    }

    public static void clearFor(java.util.Collection<UUID> players) {
        DEPLOYABLES.removeIf(deployable -> {
            if (!players.contains(deployable.owner)) return false;
            discard(deployable);
            return true;
        });
        BLOOD_REMAINING.keySet().removeAll(players);
        MANA_REMAINING.keySet().removeAll(players);
        TRUE_SIGHT_UNTIL.keySet().removeAll(players);
    }

    public static void clear() {
        for (Deployable deployable : DEPLOYABLES) discard(deployable);
        DEPLOYABLES.clear();
        BLOOD_REMAINING.clear();
        MANA_REMAINING.clear();
        TRUE_SIGHT_UNTIL.clear();
    }

    private enum Kind { WARD, TRAP }

    public record SupplyOffer(java.util.function.Supplier<Item> item, int price, int count) { }

    private record Deployable(ServerLevel level, UUID owner, Faction faction, Vec3 pos, long expireTick,
            Kind kind, ItemDisplay visual) { }
}
