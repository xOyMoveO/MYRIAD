package com.myriad.player;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

/**
 * 模组护盾的唯一存储与结算入口。
 * 每个技能占用独立来源层，避免一层到期时误删其他技能提供的护盾。
 */
public final class ModShieldSystem {
    private static final Map<UUID, Map<String, ShieldLayer>> LAYERS = new HashMap<>();

    private ModShieldSystem() { }

    /** 覆盖同来源护盾，并与其他来源护盾相加。 */
    public static void grant(LivingEntity player, String source, float amount, int durationTicks) {
        if (amount <= 0.0f || durationTicks <= 0) return;
        Map<String, ShieldLayer> layers = LAYERS.computeIfAbsent(player.getUUID(), id -> new HashMap<>());
        pruneExpired(player, layers);
        float before = player instanceof ServerPlayer ? total(layers) : 0;
        layers.put(source, new ShieldLayer(amount, player.level().getGameTime() + durationTicks));
        grantValue(player, layers, before);
    }

    /**
     * 保证总护盾至少达到 amount，保持旧版“取现有护盾与新护盾较大值”的语义。
     */
    public static void ensureAtLeast(LivingEntity player, String source, float amount, int durationTicks) {
        if (amount <= 0.0f || durationTicks <= 0) return;
        Map<String, ShieldLayer> layers = LAYERS.computeIfAbsent(player.getUUID(), id -> new HashMap<>());
        pruneExpired(player, layers);
        float before = player instanceof ServerPlayer ? total(layers) : 0;
        Map<String, ShieldLayer> otherLayers = new HashMap<>(layers);
        otherLayers.remove(source);
        float other = total(otherLayers);
        float contribution = Math.max(0.0f, amount - other);
        if (contribution > 0.0f) {
            layers.put(source, new ShieldLayer(contribution, player.level().getGameTime() + durationTicks));
        } else {
            layers.remove(source);
        }
        grantValue(player, layers, before);
    }

    /** 用最终伤害消耗护盾，返回被护盾吸收的实际数值。 */
    public static float consume(LivingEntity player, float damage) {
        return consume(player, damage, null);
    }

    public static float consume(LivingEntity player, float damage, DamageSource hit) {
        if (damage <= 0.0f) return 0.0f;
        Map<String, ShieldLayer> layers = LAYERS.get(player.getUUID());
        if (layers == null || layers.isEmpty()) return 0.0f;
        pruneExpired(player, layers);
        if (layers.isEmpty()) {
            updateValue(player, layers, player instanceof ServerPlayer);
            return 0.0f;
        }
        float left = damage;
        while (left > 0.0f && !layers.isEmpty()) {
            String earliestKey = null;
            ShieldLayer earliest = null;
            for (Map.Entry<String, ShieldLayer> entry : effective(layers).entrySet()) {
                if (earliest == null || entry.getValue().expiresAt < earliest.expiresAt) {
                    earliestKey = entry.getKey();
                    earliest = entry.getValue();
                }
            }
            if (earliest == null) break;
            float used = Math.min(left, earliest.remaining);
            // Only the effective layer can earn protection, including highest-only shield families.
            if (used > 0 && hit != null)
                com.myriad.game.arena.MatchAssists.absorbed(earliest.owner, hit.getEntity(), player, used);
            String group = earliest.group;
            if (group.isEmpty()) {
                earliest.remaining -= used;
                if (earliest.remaining <= 0.001f) {
                    layers.remove(earliestKey);
                    com.myriad.character.skills.rivet.StationArmor.shieldBroken(player, earliestKey);
                }
                if (used > 0 && earliest.onAbsorb != null) earliest.onAbsorb.accept(hit);
            } else {
                // A family exposes its highest remaining contribution. Damage spends the same
                // effective amount from every owner, so removing one owner cannot uncover a reserve.
                var iterator = layers.entrySet().iterator();
                while (iterator.hasNext()) {
                    var entry = iterator.next();
                    if (!entry.getValue().group.equals(group)) continue;
                    entry.getValue().remaining = Math.max(0, entry.getValue().remaining - used);
                    if (entry.getValue().remaining <= 0.001f) iterator.remove();
                }
            }
            left -= used;
        }
        float absorbed = damage - left;
        updateValue(player, layers, absorbed > 0.0f);
        if (hit != null && absorbed > 0 && player instanceof ServerPlayer owner
                && owner.connection != null && com.myriad.game.ModState.isActiveFor(owner)
                && !(owner instanceof com.myriad.game.ai.AiHeroPlayer)) {
            // Only the shield owner learns the absorbed amount. This is never attacker DPS.
            com.myriad.network.Packets.sendToPlayer(owner, new com.myriad.network.NetworkSetup.DamageFloatPayload(
                    com.myriad.client.overlay.DamageFloater.TYPE_ABSORBED, Math.max(1, Math.round(absorbed)), false,
                    owner.getX(), owner.getY(), owner.getZ()));
        }
        return absorbed;
    }

    public static void removeSource(LivingEntity player, String source) {
        Map<String, ShieldLayer> layers = LAYERS.get(player.getUUID());
        if (layers == null || layers.remove(source) == null) return;
        updateValue(player, layers, true);
    }

    /** Refresh one source without letting a weaker recast reduce that source's shield. */
    public static void grantMaxSource(LivingEntity player, String source, float amount, int durationTicks) {
        grantMaxSource(player, source, amount, durationTicks, null);
    }

    public static void grantMaxSource(LivingEntity player, String source, float amount, int durationTicks,
                                      Consumer<DamageSource> onAbsorb) {
        grantMaxSource(player, source, amount, durationTicks, onAbsorb, null);
    }

    public static void grantMaxSource(LivingEntity player, String source, float amount, int durationTicks,
                                      Consumer<DamageSource> onAbsorb, UUID owner) {
        if (amount <= 0 || durationTicks <= 0) return;
        var layers = LAYERS.computeIfAbsent(player.getUUID(), id -> new HashMap<>());
        pruneExpired(player, layers);
        float before = player instanceof ServerPlayer ? total(layers) : 0;
        var existing = layers.get(source);
        layers.put(source, new ShieldLayer(existing == null ? amount : Math.max(amount, existing.remaining),
                player.level().getGameTime() + durationTicks, "", onAbsorb, owner));
        grantValue(player, layers, before);
    }

    /** Source-isolated family whose simultaneous contributions use the highest remaining amount. */
    public static void grantMaxGroup(LivingEntity entity, String source, String group, float amount, int durationTicks) {
        grantMaxGroup(entity, source, group, amount, durationTicks, null);
    }

    public static void grantMaxGroup(LivingEntity entity, String source, String group, float amount, int durationTicks, UUID owner) {
        if (amount <= 0 || durationTicks <= 0 || group == null || group.isBlank()) return;
        var layers = LAYERS.computeIfAbsent(entity.getUUID(), ignored -> new HashMap<>());
        pruneExpired(entity, layers);
        float before = entity instanceof ServerPlayer ? total(layers) : 0;
        var existing = layers.get(source);
        layers.put(source, new ShieldLayer(existing == null ? amount : Math.max(amount, existing.remaining),
                entity.level().getGameTime() + durationTicks, group, null, owner));
        grantValue(entity, layers, before);
    }

    /** Remaining amount of precisely one source, independent of other shield families. */
    public static float sourceValue(LivingEntity entity, String source) {
        var layers = LAYERS.get(entity.getUUID());
        if (layers == null) return 0;
        pruneExpired(entity, layers);
        var layer = layers.get(source);
        return layer == null ? 0 : Math.max(0, layer.remaining);
    }

    /** 按获得时的盾量匀速扣减，受击消耗不会被后续衰减覆盖。 */
    public static void startLinearDecay(ServerPlayer player, String source) {
        var layers = LAYERS.get(player.getUUID());
        var layer = layers == null ? null : layers.get(source);
        long now = player.level().getGameTime();
        if (layer == null || layer.expiresAt <= now) return;
        layer.decayPerTick = layer.remaining / (layer.expiresAt - now);
        layer.lastDecayTick = now;
    }

    /** 每 tick 清除到期层，同时阻止原版吸收生命与模组护盾并存。 */
    public static void tick(ServerPlayer player) {
        if (player.getAbsorptionAmount() > 0.0f) player.setAbsorptionAmount(0.0f);
        Map<String, ShieldLayer> layers = LAYERS.get(player.getUUID());
        if (layers == null) {
            PlayerData data = PlayerDataProvider.get(player);
            if (data != null && data.getModShield() > 0.0f) {
                data.setModShield(0.0f);
                PlayerDataProvider.syncToClient(player);
            }
            return;
        }
        long now = player.level().getGameTime();
        boolean changed = false;
        Iterator<ShieldLayer> it = layers.values().iterator();
        while (it.hasNext()) {
            ShieldLayer layer = it.next();
            if (layer.decayPerTick > 0 && now > layer.lastDecayTick) {
                layer.remaining -= layer.decayPerTick * (now - layer.lastDecayTick);
                layer.lastDecayTick = now;
                changed = true;
            }
            if (now >= layer.expiresAt || layer.remaining <= 0) {
                it.remove();
                changed = true;
            }
        }
        if (changed) updateValue(player, layers, true);
    }

    public static void clearFor(ServerPlayer player) {
        LAYERS.remove(player.getUUID());
        PlayerData data = PlayerDataProvider.get(player);
        if (data != null) data.setModShield(0.0f);
        if (player.getAbsorptionAmount() > 0.0f) player.setAbsorptionAmount(0.0f);
        PlayerDataProvider.syncToClient(player);
    }

    /** 迁移旧符石护盾，保留所有角色护盾层。 */
    public static void removeRetiredRuneSources(LivingEntity entity) {
        var layers = LAYERS.get(entity.getUUID());
        if (layers != null && layers.keySet().removeIf(source -> source.startsWith("rune_")))
            updateValue(entity, layers, entity instanceof ServerPlayer);
    }

    public static void exchange(ServerPlayer player,LivingEntity reserve) {
        var a=LAYERS.remove(player.getUUID());
        var b=LAYERS.remove(reserve.getUUID());
        if (a!=null) LAYERS.put(reserve.getUUID(),a);
        if (b!=null) LAYERS.put(player.getUUID(),b);
        PlayerDataProvider.get(player).setModShield(value(player));
    }

    public static void clearFor(UUID playerId) {
        LAYERS.remove(playerId);
    }

    public static void clearAll() {
        LAYERS.clear();
    }

    /** Fast path before entering a scoped damage callback. consume still prunes expired layers. */
    public static boolean hasLayers(LivingEntity entity) {
        return LAYERS.containsKey(entity.getUUID());
    }

    public static float value(LivingEntity entity) {
        Map<String, ShieldLayer> layers = LAYERS.get(entity.getUUID());
        if (layers == null) return 0.0f;
        long now = entity.level().getGameTime();
        layers.values().removeIf(layer -> now >= layer.expiresAt);
        float total = total(layers);
        if (layers.isEmpty()) LAYERS.remove(entity.getUUID());
        if (entity instanceof ServerPlayer player) {
            PlayerData data = PlayerDataProvider.get(player);
            if (data != null) data.setModShield(total);
        }
        return total;
    }

    public static float displayValue(LivingEntity entity) {
        var layers = LAYERS.get(entity.getUUID());
        if (layers == null) return 0;
        var live = new HashMap<String, ShieldLayer>();
        long now = entity.level().getGameTime();
        for (var entry : layers.entrySet()) if (entry.getValue().expiresAt > now) live.put(entry.getKey(), entry.getValue());
        float value = total(live);
        return Float.isFinite(value) ? Math.max(0, value) : Float.MAX_VALUE;
    }

    public static boolean hasSource(LivingEntity entity, String source) {
        Map<String, ShieldLayer> layers = LAYERS.get(entity.getUUID());
        if (layers == null) return false;
        pruneExpired(entity, layers);
        ShieldLayer layer = layers.get(source);
        if (layers.isEmpty()) LAYERS.remove(entity.getUUID());
        return layer != null && layer.remaining > 0.001F;
    }

    private static void grantValue(LivingEntity player, Map<String, ShieldLayer> layers, float previous) {
        float current = updateValue(player, layers, true);
        if (player instanceof ServerPlayer owner)
            com.myriad.combat.effect.DeathRecaps.shieldGranted(owner, previous, current);
    }

    private static float updateValue(LivingEntity player, Map<String, ShieldLayer> layers, boolean sync) {
        float total = total(layers);
        if (layers.isEmpty()) LAYERS.remove(player.getUUID());
        if (player instanceof ServerPlayer serverPlayer) {
            PlayerData data = PlayerDataProvider.get(serverPlayer);
            if (data != null) data.setModShield(total);
            if (sync) PlayerDataProvider.syncToClient(serverPlayer);
        }
        return total;
    }

    private static Map<String, ShieldLayer> effective(Map<String, ShieldLayer> layers) {
        Map<String, ShieldLayer> result = new HashMap<>();
        Map<String, String> groups = new HashMap<>();
        for (var entry : layers.entrySet()) {
            var layer = entry.getValue();
            if (layer.group.isEmpty()) { result.put(entry.getKey(), layer); continue; }
            String current = groups.get(layer.group);
            if (current == null || result.get(current).remaining < layer.remaining) {
                if (current != null) result.remove(current);
                groups.put(layer.group, entry.getKey());
                result.put(entry.getKey(), layer);
            }
        }
        return result;
    }
    private static float total(Map<String, ShieldLayer> layers) {
        float amount = 0;
        for (var layer : effective(layers).values()) amount += Math.max(0, layer.remaining);
        return amount;
    }

    private static void pruneExpired(LivingEntity entity, Map<String, ShieldLayer> layers) {
        long now = entity.level().getGameTime();
        layers.values().removeIf(layer -> now >= layer.expiresAt);
    }

    private static final class ShieldLayer {
        private float remaining;
        private float decayPerTick;
        private long lastDecayTick;
        private final long expiresAt;
        private final String group;
        private final Consumer<DamageSource> onAbsorb;
        private final UUID owner;

        private ShieldLayer(float remaining, long expiresAt) { this(remaining, expiresAt, ""); }
        private ShieldLayer(float remaining, long expiresAt, String group) {
            this(remaining, expiresAt, group, null, null);
        }
        private ShieldLayer(float remaining, long expiresAt, String group, Consumer<DamageSource> onAbsorb, UUID owner) {
            this.owner = owner;
            this.remaining = remaining;
            this.expiresAt = expiresAt;
            this.group = group;
            this.onAbsorb = onAbsorb;
        }
    }
}
