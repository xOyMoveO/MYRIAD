package com.myriad.game.match;

import com.myriad.game.GameManager;
import com.myriad.game.lobby.LobbyMap;
import com.myriad.game.lobby.LobbySafety;
import com.myriad.game.lobby.LobbySystem;
import com.myriad.game.ModState;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import com.mojang.authlib.GameProfile;
import com.myriad.character.CharacterType;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.combat.DamageContext;
import com.myriad.combat.MagicBullet;
import com.myriad.player.PlayerDataProvider;
import io.netty.channel.embedded.EmbeddedChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

/** Dedicated server behavioral checks for myriad:lobby safety zone, combat guardrails, and void-fall rescue. */
public final class LobbySafetyChecks {
    private LobbySafetyChecks() {}

    public static void run(MinecraftServer server, BiConsumer<Boolean, String> check) throws Exception {
        Path world = server.getWorldPath(LevelResource.ROOT);
        Path overrideFile = world.resolve("myriad_lobby.json");
        byte[] overrideBackup = Files.isRegularFile(overrideFile) ? Files.readAllBytes(overrideFile) : null;

        boolean previousMod = ModState.isEnabled();
        if (GameManager.get() == null) GameManager.create();
        GameManager manager = GameManager.get();
        manager.setServer(server);
        var players = new ArrayList<ServerPlayer>();
        var channels = new ArrayList<EmbeddedChannel>();
        try {
            Files.deleteIfExists(overrideFile);
            ModState.setEnabled(true, server);

            ServerLevel lobby = server.getLevel(LobbyMap.KEY);
            check.accept(lobby != null && LobbyMap.prepare(lobby), "myriad:lobby is prepared for safety checks");

            ServerPlayer visitor = createPlayer(server, channels, players, 10, false);
            visitor.setGameMode(GameType.SURVIVAL);
            check.accept(LobbySystem.teleportToLobby(visitor) && LobbySystem.isInBuiltinLobby(visitor),
                    "Non-admin visitor enters myriad:lobby");
            visitor.getFoodData().setFoodLevel(6);
            visitor.getFoodData().setSaturation(0.0F);

            ServerPlayer admin = createPlayer(server, channels, players, 11, true);
            admin.setGameMode(GameType.CREATIVE);
            check.accept(LobbySystem.teleportToLobby(admin) && LobbySystem.isInBuiltinLobby(admin),
                    "Creative admin enters myriad:lobby");

            LobbySafety.tick(server);
            check.accept(visitor.gameMode.getGameModeForPlayer() == GameType.ADVENTURE,
                    "Non-creative player in myriad:lobby is locked to ADVENTURE mode");
            check.accept(visitor.getFoodData().getFoodLevel() == 20
                            && visitor.getFoodData().getSaturationLevel() >= 20.0F,
                    "Non-creative player in myriad:lobby has hunger and saturation kept full");
            check.accept(admin.gameMode.getGameModeForPlayer() == GameType.CREATIVE,
                    "Creative admin in myriad:lobby is not forced into ADVENTURE mode");

            // 2. Damage & death immunity (environmental + entity attacks + direct DamageContext/ALLOW_DEATH)
            ServerPlayer attacker = createPlayer(server, channels, players, 12, false);
            LobbySystem.teleportToLobby(attacker);
            LobbySafety.tick(server);
            float initialHealth = visitor.getHealth();
            for (DamageSource src : List.of(
                    lobby.damageSources().fall(),
                    lobby.damageSources().fellOutOfWorld(),
                    lobby.damageSources().inFire(),
                    lobby.damageSources().drown(),
                    lobby.damageSources().magic(),
                    lobby.damageSources().playerAttack(attacker))) {
                boolean allowed = ServerLivingEntityEvents.ALLOW_DAMAGE.invoker().allowDamage(visitor, src, 10.0F);
                boolean hurt = visitor.hurtServer(lobby, src, 10.0F);
                check.accept(!allowed && !hurt && visitor.getHealth() == initialHealth && visitor.isAlive(),
                        "Non-creative player in myriad:lobby is immune to " + src.getMsgId());
            }
            var tx = new DamageContext(visitor, lobby.damageSources().fellOutOfWorld(), 100.0F);
            PlayerDataProvider.onIncomingDamage(tx);
            check.accept(tx.isCanceled() && tx.getAmount() == 0.0F,
                    "PlayerDataProvider.onIncomingDamage cancels damage in myriad:lobby");
            boolean deathCancelled = PlayerDataProvider.onLivingDeath(visitor, lobby.damageSources().fellOutOfWorld());
            check.accept(deathCancelled && visitor.getHealth() > 0.0F,
                    "PlayerDataProvider.onLivingDeath cancels death in myriad:lobby");

            ModState.setEnabled(false);
            boolean hurtWhenOff = visitor.hurtServer(lobby, lobby.damageSources().fall(), 10.0F);
            ModState.setEnabled(true, server);
            check.accept(!hurtWhenOff && visitor.getHealth() == initialHealth,
                    "myriad:lobby safety damage immunity holds even when ModState is disabled");

            // 3. Block break / place guards (non-creative blocked, creative allowed, Interaction entities not blocked)
            BlockPos deckPos = new BlockPos(2, LobbyMap.DECK_Y, 13);
            BlockPos placePos = deckPos.above();
            check.accept(!lobby.getBlockState(deckPos).isAir() && lobby.getBlockState(placePos).isAir(),
                    "Test deck block is solid with air above");
            var originalAbove = lobby.getBlockState(placePos);
            visitor.getInventory().setItem(0, new ItemStack(Items.STONE, 16));
            visitor.getInventory().setSelectedSlot(0);
            BlockHitResult blockHit = new BlockHitResult(Vec3.atCenterOf(deckPos), Direction.UP, deckPos, false);

            check.accept(!PlayerBlockBreakEvents.BEFORE.invoker().beforeBlockBreak(
                            lobby, visitor, deckPos, lobby.getBlockState(deckPos), null),
                    "PlayerBlockBreakEvents.BEFORE blocks non-creative break in myriad:lobby");
            check.accept(!visitor.gameMode.destroyBlock(deckPos) && !lobby.getBlockState(deckPos).isAir(),
                    "Non-creative player cannot break blocks in myriad:lobby");
            check.accept(UseBlockCallback.EVENT.invoker().interact(visitor, lobby, InteractionHand.MAIN_HAND, blockHit)
                            == InteractionResult.FAIL,
                    "UseBlockCallback blocks non-creative block placement in myriad:lobby");
            visitor.gameMode.useItemOn(visitor, lobby, visitor.getMainHandItem(), InteractionHand.MAIN_HAND, blockHit);
            check.accept(lobby.getBlockState(placePos).isAir(),
                    "Non-creative player cannot place blocks in myriad:lobby");

            // Creative admin can break & place blocks freely
            admin.getInventory().setItem(0, new ItemStack(Items.STONE, 16));
            admin.getInventory().setSelectedSlot(0);
            check.accept(PlayerBlockBreakEvents.BEFORE.invoker().beforeBlockBreak(
                            lobby, admin, deckPos, lobby.getBlockState(deckPos), null),
                    "Creative admin passes PlayerBlockBreakEvents.BEFORE in myriad:lobby");
            check.accept(UseBlockCallback.EVENT.invoker().interact(admin, lobby, InteractionHand.MAIN_HAND, blockHit)
                            == InteractionResult.PASS,
                    "Creative admin passes UseBlockCallback in myriad:lobby");
            admin.gameMode.useItemOn(admin, lobby, admin.getMainHandItem(), InteractionHand.MAIN_HAND, blockHit);
            check.accept(lobby.getBlockState(placePos).is(Blocks.STONE),
                    "Creative admin can place blocks in myriad:lobby");
            check.accept(admin.gameMode.destroyBlock(placePos) && lobby.getBlockState(placePos).isAir(),
                    "Creative admin can break blocks in myriad:lobby");
            if (!lobby.getBlockState(placePos).equals(originalAbove)) {
                lobby.setBlockAndUpdate(placePos, originalAbove);
            }

            // Interaction entities used by #146 must NOT be blocked
            var interaction = EntityTypes.INTERACTION.create(lobby, EntitySpawnReason.MOB_SUMMONED);
            check.accept(interaction != null, "Can create Interaction entity in myriad:lobby");
            interaction.setPos(0.5, 65.0, 12.0);
            lobby.addFreshEntity(interaction);
            try {
                EntityHitResult entityHit = new EntityHitResult(interaction);
                check.accept(UseEntityCallback.EVENT.invoker().interact(visitor, lobby, InteractionHand.MAIN_HAND, interaction, entityHit)
                                == InteractionResult.PASS,
                        "Right-clicking Interaction entity is NOT blocked in myriad:lobby");
                check.accept(AttackEntityCallback.EVENT.invoker().interact(visitor, lobby, InteractionHand.MAIN_HAND, interaction, entityHit)
                                == InteractionResult.PASS,
                        "Left-clicking Interaction entity is NOT blocked in myriad:lobby");
            } finally {
                interaction.discard();
            }

            // 4. No PvP & No Combat Skills in myriad:lobby (even with TrainingMode enabled), training ground still works
            boolean prevTraining = TrainingMode.isEnabled();
            try {
                TrainingMode.setEnabled(true);
                PlayerDataProvider.chooseCharacter(visitor, CharacterType.XUANCHEN);
                PlayerDataProvider.chooseCharacter(attacker, CharacterType.SHUO);
                check.accept(!TrainingGround.canFight(visitor) && !TrainingGround.canFight(attacker),
                        "TrainingGround.canFight returns false in myriad:lobby even with legacy TrainingMode enabled");
                check.accept(!TrainingGround.mayInteract(attacker, visitor) && !TrainingGround.mayInteract(visitor, visitor),
                        "TrainingGround.mayInteract returns false in myriad:lobby");
                check.accept(AttackEntityCallback.EVENT.invoker().interact(
                                attacker, lobby, InteractionHand.MAIN_HAND, visitor, new EntityHitResult(visitor))
                                == InteractionResult.FAIL,
                        "PvP attack callback is blocked in myriad:lobby");
                var visitorData = PlayerDataProvider.get(visitor);
                visitorData.setSkillLevel(CharacterType.XUANCHEN.skill(CharacterType.SLOT_Q).getId(), 1);
                float manaBeforeCast = visitorData.getMana();
                SkillSystem.cast(visitor, CharacterType.SLOT_Q);
                check.accept(visitorData.getMana() == manaBeforeCast
                                && visitorData.getCooldown(CharacterType.XUANCHEN.skill(CharacterType.SLOT_Q).getId()) == 0
                                && !AbilityRuntime.channeling(visitor),
                        "Combat skill cast is rejected in myriad:lobby");
                MagicBullet.tryFire(visitor, visitor.getMainHandItem());
                check.accept(MagicBullet.remaining(visitor) == 0,
                        "Ranged basic attack magic bullet cannot fire in myriad:lobby");

                // Training ground combat still works
                check.accept(TrainingGround.enter(visitor) && TrainingGround.isTraining(visitor),
                        "Visitor can enter myriad:training_ground from lobby");
                PlayerDataProvider.chooseCharacter(visitor, CharacterType.XUANCHEN);
                check.accept(TrainingGround.canFight(visitor),
                        "TrainingGround.canFight returns true inside myriad:training_ground");
                MagicBullet.tryFire(visitor, visitor.getMainHandItem());
                check.accept(MagicBullet.remaining(visitor) > 0,
                        "Combat basic attack works normally in myriad:training_ground");
                check.accept(TrainingGround.leave(visitor) && LobbySystem.isInBuiltinLobby(visitor),
                        "Leaving training ground returns visitor to myriad:lobby");
                LobbySafety.tick(server);
            } finally {
                TrainingMode.setEnabled(prevTraining);
            }

            // 5. Void fall instant rescue + Creative & Spectator exemption
            Vec3 safeEdgePos = new Vec3(10.5, LobbyMap.VOID_FALL_Y + 0.5, 10.5);
            visitor.teleportTo(lobby, safeEdgePos.x, safeEdgePos.y, safeEdgePos.z, java.util.Set.of(), 0.0F, 0.0F, true);
            LobbySafety.tick(server);
            check.accept(visitor.position().distanceTo(safeEdgePos) < 0.05,
                    "Player above VOID_FALL_Y is not prematurely rescued");

            float healthBeforeFall = visitor.getHealth();
            visitor.teleportTo(lobby, 12.5, LobbyMap.VOID_FALL_Y - 1.0, 12.5, java.util.Set.of(), 45.0F, 20.0F, true);
            visitor.setDeltaMovement(new Vec3(0.4, -1.5, -0.3));
            visitor.fallDistance = 18.0F;
            LobbySafety.tick(server);
            check.accept(visitor.level() == lobby && visitor.position().distanceTo(LobbyMap.SPAWN_POS) < 0.05,
                    "Falling below VOID_FALL_Y rescues player to SPAWN_POS");
            check.accept(net.minecraft.util.Mth.degreesDifferenceAbs(visitor.getYRot(), LobbyMap.SPAWN_YAW) < 0.1F
                            && Math.abs(visitor.getXRot() - LobbyMap.SPAWN_PITCH) < 0.1F,
                    "Void fall rescue resets yaw/pitch to SPAWN_YAW/SPAWN_PITCH");
            check.accept(visitor.getDeltaMovement().lengthSqr() < 1.0E-9 && visitor.fallDistance == 0.0F,
                    "Void fall rescue clears velocity and fallDistance");
            check.accept(visitor.getHealth() == healthBeforeFall,
                    "Void fall rescue deals zero damage");

            Vec3 adminVoidPos = new Vec3(12.5, LobbyMap.VOID_FALL_Y - 5.0, 12.5);
            admin.teleportTo(lobby, adminVoidPos.x, adminVoidPos.y, adminVoidPos.z, java.util.Set.of(), 0.0F, 0.0F, true);
            LobbySafety.tick(server);
            check.accept(admin.position().distanceTo(adminVoidPos) < 0.05 && admin.gameMode.getGameModeForPlayer() == GameType.CREATIVE,
                    "Creative admin below VOID_FALL_Y is NOT auto-teleported by void fall rescue");

            ServerPlayer spectator = createPlayer(server, channels, players, 13, false);
            LobbySystem.teleportToLobby(spectator);
            spectator.setGameMode(GameType.SPECTATOR);
            spectator.teleportTo(lobby, adminVoidPos.x, adminVoidPos.y, adminVoidPos.z, java.util.Set.of(), 0.0F, 0.0F, true);
            LobbySafety.tick(server);
            check.accept(spectator.position().distanceTo(adminVoidPos) < 0.05 && spectator.gameMode.getGameModeForPlayer() == GameType.SPECTATOR,
                    "Spectator below VOID_FALL_Y is NOT forced to ADVENTURE or teleported by void fall rescue");
        } finally {
            if (GameManager.get() != null && GameManager.get().getPhase() != GameManager.Phase.WAITING) {
                GameManager.get().resetToLobby(server, false);
            }
            ModState.setEnabled(previousMod);
            QueueLobby.reset(server);
            for (var player : players) {
                PlayerDataProvider.onPlayerLoggedOut(player);
                server.getPlayerList().getPlayers().remove(player);
                server.getPlayerList().getPlayersByUUID().remove(player.getUUID());
                for (ServerLevel lvl : server.getAllLevels()) {
                    lvl.players().remove(player);
                }
                player.discard();
            }
            channels.forEach(EmbeddedChannel::finishAndReleaseAll);
            if (overrideBackup != null) {
                Files.write(overrideFile, overrideBackup);
            } else {
                Files.deleteIfExists(overrideFile);
            }
        }
    }

    private static ServerPlayer createPlayer(MinecraftServer server, List<EmbeddedChannel> channels,
            List<ServerPlayer> players, int index, boolean op) {
        var profile = new GameProfile(
                UUID.nameUUIDFromBytes(("myriad-lobby-safety-" + index).getBytes(StandardCharsets.UTF_8)),
                "LobbySafety" + index);
        var player = new ServerPlayer(server, server.overworld(), profile, ClientInformation.createDefault());
        var connection = new Connection(PacketFlow.SERVERBOUND);
        channels.add(new EmbeddedChannel(connection));
        player.connection = new ServerGamePacketListenerImpl(server, connection, player,
                CommonListenerCookie.createInitial(profile, false)) {
            @Override
            public void send(Packet<?> packet) {}
        };
        player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        player.setGameMode(GameType.SURVIVAL);
        player.setNoGravity(true);
        var nameAndId = new NameAndId(profile);
        if (op) server.getPlayerList().op(nameAndId);
        else server.getPlayerList().deop(nameAndId);
        server.getPlayerList().getPlayers().add(player);
        server.getPlayerList().getPlayersByUUID().put(player.getUUID(), player);
        server.overworld().addNewPlayer(player);
        players.add(player);
        return player;
    }
}
