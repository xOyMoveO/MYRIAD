package com.myriad.game.ai;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.game.ai.engine.AiAllyEffects;
import com.myriad.game.ai.engine.AiSkillWarnings;
import com.myriad.network.NetworkSetup;
import com.myriad.network.payload.AbilityMotionPayload;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.LeapStepPayload;
import io.netty.channel.ChannelFutureListener;
import java.util.Set;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import org.jspecify.annotations.Nullable;

/**
 * Per-AI in-memory connection adapter.
 *
 * <p>Eliminates client load and cross-dimension teleport invulnerability residue, drops private
 * client UI packets without buffering or flushing a Netty channel, and routes server-initiated
 * motion/leap payloads directly to the AI's authoritative motion adapter.
 */
public final class AiPacketListener extends ServerGamePacketListenerImpl {
    private final AiHeroPlayer aiPlayer;
    private final MemoryConnection memoryConnection;
    private final AiSkillWarnings warnings = new AiSkillWarnings();
    private final AiAllyEffects benefits = new AiAllyEffects();
    private boolean closed;

    public AiPacketListener(MinecraftServer server, AiHeroPlayer player) {
        this(server, new MemoryConnection(), player);
    }

    private AiPacketListener(MinecraftServer server, MemoryConnection connection, AiHeroPlayer player) {
        super(server, connection, player, CommonListenerCookie.createInitial(player.getGameProfile(), false));
        this.aiPlayer = player;
        this.memoryConnection = connection;
        // Immediately acknowledge client load so the 60-tick vanilla load-invulnerability timer is cleared.
        this.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        this.resetPosition();
    }

    public void closeAdapter() {
        closed = true;
        clearWorldEffects();
        memoryConnection.markClosed();
    }

    public AiSkillWarnings warnings() { return warnings; }
    public AiAllyEffects benefits() { return benefits; }

    public void clearWorldEffects() {
        warnings.clear();
        benefits.clear();
    }

    public boolean isClosed() {
        return closed;
    }

    /** Consumes custom payloads directed at this AI seat without network serialization or UI leakage. */
    public void consumeCustomPayload(CustomPacketPayload payload) {
        if (closed || payload == null) return;
        if (payload instanceof AbilityVfxPayload cue) {
            // Shared visuals carry a world timestamp. Keep this seat's private cue lifetime
            // on the same paused clock as its reaction queue, including packets after resume.
            long local = com.myriad.game.duel.DuelClock.at(aiPlayer.getUUID(), cue.started());
            if (local != cue.started()) {
                cue = new AbilityVfxPayload(cue.owner(), cue.anchor(), cue.theme(), cue.variant(),
                        cue.kind(), cue.from(), cue.to(), cue.radius(), cue.angle(), cue.life(),
                        local, cue.personal(), cue.instance());
            }
            warnings.accept(aiPlayer, cue);
            benefits.accept(aiPlayer, cue);
        } else if (payload instanceof AbilityMotionPayload motion) {
            aiPlayer.motion().acceptBoundedMotion(motion);
        } else if (payload instanceof NetworkSetup.DashPayload dash) {
            aiPlayer.motion().acceptDash(dash.dirX(), dash.dirY(), dash.dirZ(), dash.ticks());
        } else if (payload instanceof NetworkSetup.ParabolicMotionPayload parabola) {
            aiPlayer.motion().acceptParabola(parabola.deltaX(), parabola.deltaY(), parabola.deltaZ(),
                    parabola.arcHeight(), parabola.ticks());
        } else if (payload instanceof NetworkSetup.StarPullMotionPayload pull) {
            aiPlayer.motion().acceptStarPull(pull.centerX(), pull.centerZ(),
                    pull.strength(), pull.velocityBlend(), pull.ticks());
        } else if (payload instanceof LeapStepPayload leap) {
            if (leap.finished()) {
                // Server already executed moveOwnedMotion; verify final position and acknowledge stop.
                boolean reached = aiPlayer.position().distanceToSqr(leap.position()) < 1.0E-4;
                aiPlayer.motion().onLeapFinished(leap.velocity());
                AbilityRuntime.acknowledgeLeapStop(aiPlayer, leap.token(), reached);
            }
        }
        // All private HUD/UI/sound/float/overlay payloads are intentionally ignored.
    }

    @Override
    public void teleport(PositionMoveRotation destination, Set<Relative> relatives) {
        this.player.teleportSetPosition(destination, relatives);
        this.resetPosition();
        // Confirm teleport immediately so isChangingDimension never leaves residual invulnerability.
        this.player.hasChangedDimension();
        if (this.player.level().players().contains(this.player)) {
            this.player.level().getChunkSource().move(this.player);
        }
    }

    @Override
    public void tick() {
        // Driven exclusively by AiMatchRuntime; never run vanilla idle/keep-alive/absSnapTo rollback.
    }

    @Override
    protected void keepConnectionAlive() {
        // No remote socket to keep alive.
    }

    @Override
    public void resumeFlushing() {
        // No pending Netty flush queue.
    }

    @Override
    public void send(Packet<?> packet) {
        // Swallow all vanilla S2C packets to avoid channel/chunk buffering.
    }

    @Override
    public void send(Packet<?> packet, @Nullable ChannelFutureListener listener) {
        // Swallow all vanilla S2C packets without invoking network listeners.
    }

    @Override
    public void disconnect(Component reason) {
        closeAdapter();
    }

    @Override
    public void disconnect(DisconnectionDetails details) {
        closeAdapter();
    }

    @Override
    public boolean isAcceptingMessages() {
        return !closed;
    }

    /** Minimal in-memory Connection stub that never allocates Netty buffers or queues flush work. */
    private static final class MemoryConnection extends Connection {
        private boolean closed;

        MemoryConnection() {
            super(PacketFlow.SERVERBOUND);
        }

        void markClosed() {
            this.closed = true;
        }

        @Override
        public boolean isMemoryConnection() {
            return true;
        }

        @Override
        public boolean isConnected() {
            return !closed;
        }

        @Override
        public void send(Packet<?> packet) {}

        @Override
        public void send(Packet<?> packet, @Nullable ChannelFutureListener listener) {}

        @Override
        public void send(Packet<?> packet, @Nullable ChannelFutureListener listener, boolean flush) {}

        @Override
        public void flushChannel() {}

        @Override
        public void tick() {}

        @Override
        public void disconnect(Component reason) {
            this.closed = true;
        }

        @Override
        public void disconnect(DisconnectionDetails details) {
            this.closed = true;
        }
    }
}
