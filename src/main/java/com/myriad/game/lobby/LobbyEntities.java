package com.myriad.game.lobby;

import com.myriad.game.GameManager;
import com.myriad.game.ModEntityTracker;
import com.myriad.game.training.TrainingGround;
import com.myriad.integration.RealmSession;
import com.mojang.math.Transformation;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.Packets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Brightness;
import net.minecraft.world.entity.Display.BillboardConstraints;
import net.minecraft.world.entity.Display.ItemDisplay;
import net.minecraft.world.entity.Display.TextDisplay;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Owns all myriad:lobby non-villager holograms, Interaction hitboxes, viewing plaques,
 * ground aura detection, and visual anchor hooks (#148).
 */
public final class LobbyEntities {
    public static final String LOBBY_ENTITY_TAG = "myriad_lobby_entity";
    public static final String TAG_ASTROLABE_VISUAL = "myriad_lobby_astrolabe_visual";
    public static final String TAG_ASTROLABE_INTERACTION = "myriad_lobby_astrolabe_interaction";
    public static final String TAG_ASTROLABE_HOLOGRAM = "myriad_lobby_astrolabe_hologram";
    public static final String TAG_TRAINING_INTERACTION = "myriad_lobby_training_interaction";
    public static final String TAG_TRAINING_HOLOGRAM = "myriad_lobby_training_hologram";
    public static final String TAG_COMPENDIUM_INTERACTION = "myriad_lobby_compendium_interaction";
    public static final String TAG_COMPENDIUM_HOLOGRAM = "myriad_lobby_compendium_hologram";
    public static final String TAG_NW_PLAQUE = "myriad_lobby_nw_plaque";
    public static final String TAG_NE_PLAQUE = "myriad_lobby_ne_plaque";
    public static final String TAG_REALM_EXIT_INTERACTION = "myriad_lobby_realm_exit_interaction";
    public static final String TAG_REALM_EXIT_HOLOGRAM = "myriad_lobby_realm_exit_hologram";

    public record ExtensionAnchor(String id, String tag, Vec3 position) {}

    public static final List<ExtensionAnchor> VIEWING_BALCONIES = List.of(
            new ExtensionAnchor("nw_vista", TAG_NW_PLAQUE, LobbyMap.NW_PLATFORM_ANCHOR),
            new ExtensionAnchor("ne_vista", TAG_NE_PLAQUE, LobbyMap.NE_PLATFORM_ANCHOR));

    private static final int HOLOGRAM_BG = 0xAA0A1622;
    private static final long INTERACT_DEBOUNCE_TICKS = 4L;
    private static final long AURA_DEBOUNCE_TICKS = 40L;
    private static final double TRAINING_AURA_RADIUS_SQ = 2.0 * 2.0;
    private static final double TRAINING_AURA_MAX_DY = 2.0;
    private static final float ASTROLABE_HITBOX_WIDTH = 2.6F;
    private static final float ASTROLABE_HITBOX_HEIGHT = 3.5F;
    private static final float ANCHOR_HITBOX_WIDTH = 2.2F;
    private static final float ANCHOR_HITBOX_HEIGHT = 3.0F;

    private static final List<Vec3> ENTITY_ANCHORS = List.of(
            LobbyMap.ASTROLABE_VISUAL_POS, LobbyMap.TRAINING_ANCHOR, LobbyMap.COMPENDIUM_ANCHOR,
            LobbyMap.NW_PLATFORM_ANCHOR, LobbyMap.NE_PLATFORM_ANCHOR, LobbyMap.REALM_EXIT_ANCHOR);

    private static final Map<String, UUID> trackedIds = new HashMap<>();
    private static final Map<UUID, Long> clickCooldownUntil = new HashMap<>();
    private static final Map<UUID, Long> auraCooldownUntil = new HashMap<>();
    private static volatile Function<ServerLevel, Entity> astrolabeVisualSpawner = LobbyEntities::spawnDefaultAstrolabeVisual;
    private static QueueLobby.HologramStatus lastHologramStatus;
    private static boolean initialized;

    private LobbyEntities() {}

    public static void initialize() {
        if (initialized) return;
        initialized = true;
        LobbyMap.onRebuild(LobbyEntities::onRebuild);
        ServerPlayerEvents.LEAVE.register(player -> {
            clickCooldownUntil.remove(player.getUUID());
            auraCooldownUntil.remove(player.getUUID());
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> clear());
    }

    /** Hook for #148 to attach the custom Blockbench astrolabe ItemDisplay at LobbyMap.ASTROLABE_VISUAL_POS. */
    public static void setAstrolabeVisualSpawner(Function<ServerLevel, Entity> spawner) {
        astrolabeVisualSpawner = spawner == null ? LobbyEntities::spawnDefaultAstrolabeVisual : spawner;
    }

    public static void clear() {
        trackedIds.clear();
        clickCooldownUntil.clear();
        auraCooldownUntil.clear();
        lastHologramStatus = null;
    }

    public static boolean onEntityInteract(ServerPlayer player, Entity target) {
        if (player == null || target == null) return false;
        if (!LobbyMap.isLobby(player.level()) || !target.entityTags().contains(LOBBY_ENTITY_TAG)) {
            return false;
        }
        MinecraftServer server = player.level().getServer();
        long now = server.overworld().getGameTime();
        Long until = clickCooldownUntil.get(player.getUUID());
        if (until != null && now < until && now >= until - INTERACT_DEBOUNCE_TICKS) {
            return true;
        }
        if (target.entityTags().contains(TAG_ASTROLABE_INTERACTION)) {
            clickCooldownUntil.put(player.getUUID(), now + INTERACT_DEBOUNCE_TICKS);
            QueueLobby.sync(player);
            Packets.sendToPlayer(player, new LobbyNetworking.OpenUiPayload(LobbyNetworking.OpenUiPayload.MODE_LOBBY_PANEL));
            playVanillaSound(player, SoundEvents.AMETHYST_BLOCK_CHIME, 0.7F, 1.2F);
            return true;
        }
        if (target.entityTags().contains(TAG_COMPENDIUM_INTERACTION)) {
            clickCooldownUntil.put(player.getUUID(), now + INTERACT_DEBOUNCE_TICKS);
            Packets.sendToPlayer(player, new LobbyNetworking.OpenUiPayload(LobbyNetworking.OpenUiPayload.MODE_COMPENDIUM));
            playVanillaSound(player, SoundEvents.AMETHYST_BLOCK_CHIME, 0.7F, 1.35F);
            return true;
        }
        if (target.entityTags().contains(TAG_TRAINING_INTERACTION)) {
            clickCooldownUntil.put(player.getUUID(), now + INTERACT_DEBOUNCE_TICKS);
            enterTrainingFromLobby(player, now);
            return true;
        }
        if (target.entityTags().contains(TAG_REALM_EXIT_INTERACTION)) {
            clickCooldownUntil.put(player.getUUID(), now + INTERACT_DEBOUNCE_TICKS);
            playVanillaSound(player, SoundEvents.AMETHYST_BLOCK_CHIME, 0.7F, 0.9F);
            RealmSession.exitPlayer(player);
            return true;
        }
        return false;
    }

    private static void enterTrainingFromLobby(ServerPlayer player, long now) {
        if (TrainingGround.enter(player)) {
            auraCooldownUntil.put(player.getUUID(), now + AURA_DEBOUNCE_TICKS);
            playVanillaSound(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8F, 1.15F);
        } else {
            auraCooldownUntil.put(player.getUUID(), now + 20L);
        }
    }

    private static void playVanillaSound(ServerPlayer player, SoundEvent sound, float volume, float pitch) {
        if (player.connection == null) return;
        player.connection.send(new ClientboundSoundPacket(
                Holder.direct(sound), SoundSource.PLAYERS,
                player.getX(), player.getY() + 1.0, player.getZ(),
                volume, pitch, player.getRandom().nextLong()));
    }

    public static void onRebuild(ServerLevel level) {
        if (!LobbyMap.isLobby(level)) return;
        clearLobbyEntities(level);
        clear();
        ensureSpawned(level);
        refreshHologram(level.getServer());
    }

    public static void tick(MinecraftServer server) {
        if (server == null) return;
        ServerLevel lobby = server.getLevel(LobbyMap.KEY);
        if (lobby == null || LobbyMap.placedVersion(lobby) <= 0 || lobby.players().isEmpty()) return;
        if (canReconcile(lobby)) {
            ensureSpawned(lobby);
        }
        refreshHologram(server);
        long now = server.overworld().getGameTime();
        tickTrainingAura(lobby, now);
        if (now % 4L == 0L) {
            emitAnchorParticles(lobby, now);
        }
    }

    /**
     * Entity lookups only see loaded chunks. Reconciling an empty lobby, or before its anchor chunks
     * finish loading entities, would spawn duplicates into chunk storage every tick.
     */
    private static boolean canReconcile(ServerLevel lobby) {
        if (lobby.players().isEmpty()) return false;
        for (Vec3 anchor : ENTITY_ANCHORS) {
            if (!lobby.areEntitiesLoaded(ChunkPos.pack(BlockPos.containing(anchor)))) return false;
        }
        return true;
    }

    private static void tickTrainingAura(ServerLevel lobby, long now) {
        if (lobby.players().isEmpty()) return;
        for (ServerPlayer player : List.copyOf(lobby.players())) {
            // Creative admins editing the SW bridge must never be pulled into the training ground.
            if (player.isRemoved() || player.isSpectator() || player.isCreative()) continue;
            double dx = player.getX() - LobbyMap.TRAINING_ANCHOR.x;
            double dz = player.getZ() - LobbyMap.TRAINING_ANCHOR.z;
            double dy = Math.abs(player.getY() - LobbyMap.TRAINING_ANCHOR.y);
            if (dx * dx + dz * dz > TRAINING_AURA_RADIUS_SQ || dy > TRAINING_AURA_MAX_DY) continue;
            Long until = auraCooldownUntil.get(player.getUUID());
            if (until != null && now < until && now >= until - AURA_DEBOUNCE_TICKS) continue;
            enterTrainingFromLobby(player, now);
        }
    }

    private static void emitAnchorParticles(ServerLevel lobby, long now) {
        spawnRingParticles(lobby, LobbyMap.TRAINING_ANCHOR, 1.75, 8, ParticleTypes.HAPPY_VILLAGER, now);
        spawnRingParticles(lobby, LobbyMap.TRAINING_ANCHOR, 1.35, 4, ParticleTypes.END_ROD, now);
        spawnRingParticles(lobby, LobbyMap.COMPENDIUM_ANCHOR, 1.25, 4, ParticleTypes.END_ROD, now);
        if (RealmSession.isManaged()) {
            spawnRingParticles(lobby, LobbyMap.REALM_EXIT_ANCHOR, 1.15, 4, ParticleTypes.PORTAL, now);
        }
    }

    private static void spawnRingParticles(ServerLevel lobby, Vec3 center, double radius, int count,
            ParticleOptions particle, long now) {
        double phase = (now % 80L) * (Math.PI * 2.0 / 80.0);
        for (int i = 0; i < count; i++) {
            double angle = phase + (Math.PI * 2.0 * i) / count;
            double px = center.x + Math.cos(angle) * radius;
            double pz = center.z + Math.sin(angle) * radius;
            lobby.sendParticles(particle, px, center.y + 0.15, pz, 1, 0.02, 0.04, 0.02, 0.005);
        }
    }

    public static void refreshHologram(MinecraftServer server) {
        if (server == null) return;
        ServerLevel lobby = server.getLevel(LobbyMap.KEY);
        if (lobby == null || LobbyMap.placedVersion(lobby) <= 0) return;
        TextDisplay hologram = findTrackedEntity(lobby, TAG_ASTROLABE_HOLOGRAM, TextDisplay.class);
        if (hologram == null) {
            if (!canReconcile(lobby)) return;
            hologram = ensureRole(lobby, TAG_ASTROLABE_HOLOGRAM,
                    () -> spawnHologram(lobby, TAG_ASTROLABE_HOLOGRAM, LobbyMap.ASTROLABE_HOLOGRAM_POS,
                            formatAstrolabeHologram(QueueLobby.hologramStatus(server)), 240));
        }
        if (hologram == null) return;
        QueueLobby.HologramStatus status = QueueLobby.hologramStatus(server);
        if (!status.equals(lastHologramStatus)) {
            hologram.setText(formatAstrolabeHologram(status));
            lastHologramStatus = status;
        }
    }

    private static <T extends Entity> T findTrackedEntity(ServerLevel level, String tag, Class<T> type) {
        UUID existingId = trackedIds.get(tag);
        if (existingId == null) return null;
        Entity existing = level.getEntity(existingId);
        if (existing != null && !existing.isRemoved() && existing.entityTags().contains(tag) && type.isInstance(existing)) {
            return type.cast(existing);
        }
        return null;
    }

    private static void clearLobbyEntities(ServerLevel level) {
        List<Entity> stale = new ArrayList<>();
        for (Entity entity : level.getAllEntities()) {
            if (!entity.isRemoved() && entity.entityTags().contains(LOBBY_ENTITY_TAG)) {
                stale.add(entity);
            }
        }
        stale.forEach(Entity::discard);
    }

    private static void ensureSpawned(ServerLevel level) {
        ensureRole(level, TAG_ASTROLABE_VISUAL, () -> spawnAstrolabeVisual(level));
        ensureRole(level, TAG_ASTROLABE_INTERACTION,
                () -> spawnInteraction(level, TAG_ASTROLABE_INTERACTION, LobbyMap.ASTROLABE_INTERACTION_POS,
                        ASTROLABE_HITBOX_WIDTH, ASTROLABE_HITBOX_HEIGHT));
        ensureRole(level, TAG_ASTROLABE_HOLOGRAM, () -> {
            QueueLobby.HologramStatus status = QueueLobby.hologramStatus(level.getServer());
            lastHologramStatus = status;
            return spawnHologram(level, TAG_ASTROLABE_HOLOGRAM, LobbyMap.ASTROLABE_HOLOGRAM_POS,
                    formatAstrolabeHologram(status), 240);
        });
        ensureRole(level, TAG_TRAINING_INTERACTION,
                () -> spawnInteraction(level, TAG_TRAINING_INTERACTION, LobbyMap.TRAINING_ANCHOR,
                        ANCHOR_HITBOX_WIDTH, ANCHOR_HITBOX_HEIGHT));
        ensureRole(level, TAG_TRAINING_HOLOGRAM,
                () -> spawnHologram(level, TAG_TRAINING_HOLOGRAM, LobbyMap.TRAINING_ANCHOR.add(0.0, 3.2, 0.0),
                        anchorLabel("lobby.myriad.entity.training.title", "lobby.myriad.entity.training.hint"), 200));
        ensureRole(level, TAG_COMPENDIUM_INTERACTION,
                () -> spawnInteraction(level, TAG_COMPENDIUM_INTERACTION, LobbyMap.COMPENDIUM_ANCHOR,
                        ANCHOR_HITBOX_WIDTH, ANCHOR_HITBOX_HEIGHT));
        ensureRole(level, TAG_COMPENDIUM_HOLOGRAM,
                () -> spawnHologram(level, TAG_COMPENDIUM_HOLOGRAM, LobbyMap.COMPENDIUM_ANCHOR.add(0.0, 3.2, 0.0),
                        anchorLabel("lobby.myriad.entity.compendium.title", "lobby.myriad.entity.compendium.hint"), 200));
        ensureRole(level, TAG_NW_PLAQUE,
                () -> spawnHologram(level, TAG_NW_PLAQUE, LobbyMap.NW_PLATFORM_ANCHOR.add(0.0, 2.8, 0.0),
                        anchorLabel("lobby.myriad.entity.view_nw.title", "lobby.myriad.entity.view_reserved"), 200));
        ensureRole(level, TAG_NE_PLAQUE,
                () -> spawnHologram(level, TAG_NE_PLAQUE, LobbyMap.NE_PLATFORM_ANCHOR.add(0.0, 2.8, 0.0),
                        anchorLabel("lobby.myriad.entity.view_ne.title", "lobby.myriad.entity.view_reserved"), 200));
        if (RealmSession.isManaged()) {
            ensureRole(level, TAG_REALM_EXIT_INTERACTION,
                    () -> spawnInteraction(level, TAG_REALM_EXIT_INTERACTION, LobbyMap.REALM_EXIT_ANCHOR,
                            ANCHOR_HITBOX_WIDTH, ANCHOR_HITBOX_HEIGHT));
            ensureRole(level, TAG_REALM_EXIT_HOLOGRAM,
                    () -> spawnHologram(level, TAG_REALM_EXIT_HOLOGRAM, LobbyMap.REALM_EXIT_ANCHOR.add(0.0, 3.0, 0.0),
                            anchorLabel("lobby.myriad.entity.realm_exit.title", "lobby.myriad.entity.realm_exit.hint"), 200));
        } else {
            discardRole(level, TAG_REALM_EXIT_INTERACTION);
            discardRole(level, TAG_REALM_EXIT_HOLOGRAM);
        }
    }

    private static void discardRole(ServerLevel level, String tag) {
        UUID existingId = trackedIds.remove(tag);
        if (existingId != null) {
            Entity existing = level.getEntity(existingId);
            if (existing != null && !existing.isRemoved()) existing.discard();
        }
        for (Entity entity : level.getAllEntities()) {
            if (!entity.isRemoved() && entity.entityTags().contains(tag)) {
                entity.discard();
            }
        }
    }

    private static <T extends Entity> T ensureRole(ServerLevel level, String tag, java.util.function.Supplier<T> spawner) {
        UUID existingId = trackedIds.get(tag);
        if (existingId != null) {
            Entity existing = level.getEntity(existingId);
            if (existing != null && !existing.isRemoved() && existing.entityTags().contains(tag)) {
                @SuppressWarnings("unchecked")
                T typed = (T) existing;
                return typed;
            }
        }
        Entity keeper = null;
        for (Entity entity : level.getAllEntities()) {
            if (entity.isRemoved() || !entity.entityTags().contains(tag)) continue;
            if (keeper == null) {
                keeper = entity;
            } else {
                entity.discard();
            }
        }
        if (keeper != null) {
            trackedIds.put(tag, keeper.getUUID());
            @SuppressWarnings("unchecked")
            T typed = (T) keeper;
            return typed;
        }
        T created = spawner.get();
        if (created != null) {
            trackedIds.put(tag, created.getUUID());
        }
        return created;
    }

    private static Entity spawnAstrolabeVisual(ServerLevel level) {
        Entity visual = astrolabeVisualSpawner.apply(level);
        if (visual != null) {
            tagLobbyEntity(visual, TAG_ASTROLABE_VISUAL);
            level.addFreshEntity(visual);
        }
        return visual;
    }

    private static Entity spawnDefaultAstrolabeVisual(ServerLevel level) {
        ItemDisplay display = EntityTypes.ITEM_DISPLAY.create(level, EntitySpawnReason.MOB_SUMMONED);
        if (display == null) return null;
        display.getSlot(0).set(new ItemStack(Items.AMETHYST_CLUSTER));
        display.setItemTransform(ItemDisplayContext.FIXED);
        display.setBillboardConstraints(BillboardConstraints.FIXED);
        display.setTransformation(new Transformation(
                new Vector3f(0.0F, 0.0F, 0.0F),
                new Quaternionf(),
                new Vector3f(1.6F, 1.6F, 1.6F),
                new Quaternionf()));
        display.setBrightnessOverride(Brightness.FULL_BRIGHT);
        display.setGlowColorOverride(0xFF7BE7FF);
        display.setPos(LobbyMap.ASTROLABE_VISUAL_POS.x, LobbyMap.ASTROLABE_VISUAL_POS.y, LobbyMap.ASTROLABE_VISUAL_POS.z);
        return display;
    }

    private static Interaction spawnInteraction(ServerLevel level, String tag, Vec3 pos, float width, float height) {
        Interaction interaction = EntityTypes.INTERACTION.create(level, EntitySpawnReason.MOB_SUMMONED);
        if (interaction == null) return null;
        interaction.setWidth(width);
        interaction.setHeight(height);
        interaction.setResponse(true);
        interaction.setPos(pos.x, pos.y, pos.z);
        tagLobbyEntity(interaction, tag);
        level.addFreshEntity(interaction);
        return interaction;
    }

    private static TextDisplay spawnHologram(ServerLevel level, String tag, Vec3 pos, Component text, int lineWidth) {
        TextDisplay display = EntityTypes.TEXT_DISPLAY.create(level, EntitySpawnReason.MOB_SUMMONED);
        if (display == null) return null;
        display.setBillboardConstraints(BillboardConstraints.CENTER);
        display.setLineWidth(lineWidth);
        display.setBackgroundColor(HOLOGRAM_BG);
        display.setFlags(TextDisplay.FLAG_SHADOW);
        display.setBrightnessOverride(Brightness.FULL_BRIGHT);
        display.setText(text);
        display.setPos(pos.x, pos.y, pos.z);
        tagLobbyEntity(display, tag);
        level.addFreshEntity(display);
        return display;
    }

    private static Component formatAstrolabeHologram(QueueLobby.HologramStatus status) {
        String statusKey;
        if (!status.modEnabled()) {
            statusKey = "lobby.myriad.entity.astrolabe.status.disabled";
        } else if (status.phase() == GameManager.Phase.PICKING) {
            statusKey = "lobby.myriad.entity.astrolabe.status.picking";
        } else if (status.phase() == GameManager.Phase.PLAYING || status.phase() == GameManager.Phase.ENDED) {
            statusKey = "lobby.myriad.entity.astrolabe.status.playing";
        } else if (!status.ready()) {
            statusKey = "lobby.myriad.entity.astrolabe.status.unready";
        } else {
            statusKey = "lobby.myriad.entity.astrolabe.status.waiting";
        }
        var text = Component.empty()
                .append(Component.translatable("lobby.myriad.entity.astrolabe.title"))
                .append("\n")
                .append(Component.translatable("lobby.myriad.entity.astrolabe.map", status.arena().displayName()))
                .append("\n")
                .append(Component.translatable("lobby.myriad.entity.astrolabe.queue", status.count(), status.capacity()))
                .append("\n")
                .append(Component.translatable(statusKey));
        if (status.voteSeconds() >= 0) {
            text.append("\n").append(Component.translatable("lobby.myriad.entity.astrolabe.countdown", status.voteSeconds()));
        }
        text.append("\n").append(Component.translatable("lobby.myriad.entity.astrolabe.hint"));
        return text;
    }

    private static Component anchorLabel(String titleKey, String hintKey) {
        return Component.empty()
                .append(Component.translatable(titleKey))
                .append("\n")
                .append(Component.translatable(hintKey));
    }

    private static <T extends Entity> T tagLobbyEntity(T entity, String roleTag) {
        ModEntityTracker.markGenerated(entity);
        entity.addTag(LOBBY_ENTITY_TAG);
        entity.addTag(roleTag);
        return entity;
    }
}
