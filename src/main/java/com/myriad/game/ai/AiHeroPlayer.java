package com.myriad.game.ai;

import com.mojang.authlib.GameProfile;
import com.mojang.serialization.Lifecycle;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.player.PlayerTickSystem;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.ServerAdvancementManager;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.stats.Stat;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.LevelResource;

/**
 * Server-managed clientless {@link ServerPlayer} representing one AI seat in a match.
 *
 * <p>Never registered in vanilla {@link PlayerList}, never writes player data, stats, or
 * advancements to disk, and uses server-authoritative movement driven once per tick.
 */
public final class AiHeroPlayer extends ServerPlayer {
    private final UUID matchId;
    private final int seatIndex;
    private String aiDisplayName;
    private final AiMotionController motionController;
    private final AiPacketListener aiConnection;
    private com.myriad.combat.InputFailure lastInputFailure;
    private long progressSequence;
    private final com.myriad.game.ai.tactics.BuildAdaptation adaptation = new com.myriad.game.ai.tactics.BuildAdaptation();
    public com.myriad.game.ai.tactics.BuildAdaptation adaptation() { return adaptation; }

    // Lazily populated during super() constructor via PlayerListAiIsolationMixin before subclass fields initialize.
    private EphemeralStatsCounter ephemeralStats;
    private EphemeralAdvancements ephemeralAdvancements;

    public AiHeroPlayer(MinecraftServer server, ServerLevel level, GameProfile profile,
            UUID matchId, int seatIndex, String displayName) {
        super(server, level, profile, ClientInformation.createDefault());
        this.matchId = matchId;
        this.seatIndex = seatIndex;
        this.aiDisplayName = displayName == null || displayName.isBlank() ? profile.name() : displayName;
        this.setCustomName(Component.literal(this.aiDisplayName));
        this.setCustomNameVisible(false);
        this.motionController = new AiMotionController();
        this.aiConnection = new AiPacketListener(server, this);
        this.connection = this.aiConnection;
    }

    public UUID matchId() {
        return matchId;
    }

    public int seatIndex() {
        return seatIndex;
    }

    public String aiDisplayName() {
        return aiDisplayName == null ? getGameProfile().name() : aiDisplayName;
    }

    public void setAiDisplayName(String displayName) {
        if (displayName != null && !displayName.isBlank()) {
            this.aiDisplayName = displayName;
            this.setCustomName(Component.literal(displayName));
            this.setCustomNameVisible(false);
        }
    }

    public AiMotionController motion() {
        return motionController;
    }

    public AiPacketListener aiConnection() {
        return aiConnection;
    }

    public void recordInputFailure(com.myriad.combat.InputFailure failure) {
        this.lastInputFailure = failure;
    }

    public com.myriad.combat.InputFailure pollInputFailure() {
        com.myriad.combat.InputFailure failure = this.lastInputFailure;
        this.lastInputFailure = null;
        return failure;
    }

    public long nextProgressSequence() {
        return ++progressSequence;
    }

    /** Called by PlayerListAiIsolationMixin during super() construction to bypass PlayerList stats cache/migration. */
    public ServerStatsCounter ephemeralStats(MinecraftServer server) {
        if (ephemeralStats == null) {
            Path virtualPath = server.getWorldPath(LevelResource.PLAYER_STATS_DIR)
                    .resolve("myriad_ai_ephemeral_" + getUUID() + ".json");
            ephemeralStats = new EphemeralStatsCounter(server, virtualPath);
        }
        return ephemeralStats;
    }

    /** Called by PlayerListAiIsolationMixin during super() construction to bypass PlayerList advancements cache/IO. */
    public PlayerAdvancements ephemeralAdvancements(MinecraftServer server, PlayerList playerList) {
        if (ephemeralAdvancements == null) {
            Path virtualPath = server.getWorldPath(LevelResource.PLAYER_ADVANCEMENTS_DIR)
                    .resolve("myriad_ai_ephemeral_" + getUUID() + ".json");
            ephemeralAdvancements = new EphemeralAdvancements(server, playerList, virtualPath, this);
        }
        return ephemeralAdvancements;
    }

    public void discardEphemeralResources() {
        if (motionController != null) {
            motionController.clearLifeState();
        }
        if (ephemeralAdvancements != null) {
            ephemeralAdvancements.clearTriggers();
        }
        if (aiConnection != null) {
            aiConnection.closeAdapter();
        }
    }

    /** Runs exactly one server-authoritative motion step + PlayerTickSystem + buffered melee tick. */
    public void tickAuthoritative(long gameTime) {
        if (isRemoved() || aiConnection.isClosed()) return;
        motionController.step(this, gameTime);
        PlayerTickSystem.tick(this);
        VanillaMeleeAttack.tickBuffered(this);
    }

    @Override
    public boolean isClientAuthoritative() {
        return false;
    }

    @Override
    public boolean isEffectiveAi() {
        return !this.level().isClientSide();
    }

    @Override
    public boolean shouldBeSaved() {
        return false;
    }

    @Override
    public boolean hasDisconnected() {
        return aiConnection != null && aiConnection.isClosed();
    }

    @Override
    public void awardStat(Stat<?> stat, int count) {
        // Isolated from vanilla statistics.
    }

    @Override
    public Component getName() {
        return Component.literal(aiDisplayName());
    }

    @Override
    public Component getTabListDisplayName() {
        Component formatted = com.myriad.player.PlayerDataProvider.tabListName(this);
        return formatted != null ? formatted : getName();
    }

    @Override
    public void die(DamageSource source) {
        // Formal combat deaths are intercepted by ALLOW_DEATH -> HeroRespawnSystem.
        // If vanilla die() is ever reached directly, never disconnect or spawn a replacement vanilla player.
        if (motionController != null) {
            motionController.clearLifeState();
        }
        VanillaMeleeAttack.cancelBuffered(this);
        if (com.myriad.game.duel.Duels.participant(getUUID())) {
            if (!com.myriad.combat.DeathEventSystem.onLivingDeath(this, source)) {
                com.myriad.game.duel.DuelCombat.died(this, source.getEntity());
            }
            return;
        }
        if (HeroRespawnSystem.isWaiting(this)) {
            HeroRespawnSystem.protectWaitingPlayer(this);
        } else {
            setHealth(1.0F);
            HeroRespawnSystem.begin(this, false);
        }
    }

    private static final class EphemeralStatsCounter extends ServerStatsCounter {
        EphemeralStatsCounter(MinecraftServer server, Path virtualFile) {
            super(server, virtualFile);
        }

        @Override
        public void save() {
            // Never persist AI stats to disk.
        }

        @Override
        public void setValue(Player player, Stat<?> stat, int count) {
            // No-op: do not record stats.
        }
    }

    private static final class EphemeralAdvancements extends PlayerAdvancements {
        // PlayerAdvancements eagerly creates progress and listeners for every advancement.
        // AI never earns them. Share only an empty definition tree, keeping progress per seat.
        private static final ServerAdvancementManager EMPTY = new ServerAdvancementManager(
                new RegistryAccess.ImmutableRegistryAccess(List.of(
                        new MappedRegistry<>(Registries.ADVANCEMENT, Lifecycle.stable()).freeze())));

        EphemeralAdvancements(MinecraftServer server, PlayerList playerList, Path virtualFile, ServerPlayer player) {
            super(server.getFixerUpper(), playerList, EMPTY, virtualFile, player);
        }

        @Override
        public void save() {
            // Never persist AI advancements to disk.
        }

        @Override
        public void reload(ServerAdvancementManager manager) {
            this.clearTriggers();
        }

        @Override
        public boolean award(AdvancementHolder holder, String criterion) {
            return false;
        }

        @Override
        public boolean revoke(AdvancementHolder advancement, String criterion) {
            return false;
        }

        @Override
        public void flushDirty(ServerPlayer player, boolean showAdvancements) {
            // Never send advancement packets to AI.
        }
    }
}
