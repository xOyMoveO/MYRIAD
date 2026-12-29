package com.myriad.game.training;

import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lobby.LobbySafety;
import com.myriad.game.lobby.LobbySystem;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.player.EntityState;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.player.PlayerLifecycleSystem;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

/** One shared practice dimension with an independent, temporary loadout for every visitor. */
public final class TrainingGround {
    private static final String BEFORE_TRAINING = "myriad_before_training";
    private static final Map<UUID, Options> visitors = new HashMap<>();
    private static final AttachmentType<Boolean> SPARRING = AttachmentRegistry.create(
            Identifier.parse("myriad:training_sparring"), builder -> builder.copyOnDeath().syncWith(ByteBufCodecs.BOOL,
                    (target, viewer) -> target instanceof ServerPlayer opponent && isTraining(opponent)
                            && isTraining(viewer) && opponent.level() == viewer.level()));

    static final class Options {
        boolean noCooldown;
        boolean noMana;
        boolean noGoldCost;
    }

    private TrainingGround() {}

    public static void initialize() {}

    public static boolean isTraining(ServerLevel level) {
        return level.dimension().equals(TrainingGroundMap.KEY);
    }

    public static boolean isTraining(ServerPlayer player) {
        return isTraining(player.level()) && visitors.containsKey(player.getUUID());
    }

    static Options options(ServerPlayer player) {
        return isTraining(player) ? visitors.get(player.getUUID()) : null;
    }

    public static boolean isSparring(Player player) {
        return player.level().dimension().equals(TrainingGroundMap.KEY)
                && (!(player instanceof ServerPlayer serverPlayer) || isTraining(serverPlayer))
                && ((AttachmentTarget) player).getAttachedOrElse(SPARRING, false);
    }

    static void setSparring(ServerPlayer player, boolean enabled) {
        if (isTraining(player) && enabled != isSparring(player)) {
            ((AttachmentTarget) player).setAttached(SPARRING, enabled);
        }
    }

    /** Prediction in the training dimension uses only tracked consent and the owner's dummy marker. */
    public static boolean mayPreselectPracticeTarget(Player player, LivingEntity target) {
        return target instanceof Player opponent ? isSparring(player) && isSparring(opponent)
                : !(target instanceof Villager) || JiarenManager.isOwnedPracticeAttackTarget(player, target);
    }

    public static boolean canFight(ServerPlayer player) {
        if (!ModState.isActiveFor(player) || LobbySafety.isLobby(player) || GameManager.restrictsCombat(player)) return false;
        if (isTraining(player.level()) && PracticeLab.partner(player))return true;
        if (com.myriad.game.intro.Trial.fighter(player) || TrainingMode.isEnabled(player)) return true;
        var match = GameManager.get();
        return match != null && match.getPhase() == GameManager.Phase.PLAYING
                && match.isParticipant(player.getUUID());
    }

    /** Apply at target selection and again at impact, as either player can leave or revoke consent. */
    public static boolean mayInteract(ServerPlayer actor, LivingEntity target) {
        if (LobbySafety.isLobby(actor) || actor.level() != target.level()
                || GameManager.restrictsCombat(actor) || GameManager.restrictsCombat(target)) return false;
        if (target instanceof com.myriad.character.skills.huzuo.ActorEntity)
            return com.myriad.character.skills.huzuo.TwinState.owner(target)!=null && mayInteract(actor,com.myriad.character.skills.huzuo.TwinState.owner(target));
        if (!ModState.isActiveFor(actor)) return false;
        if (target instanceof ServerPlayer other && !ModState.isActiveFor(other)) return false;
        if (!isTraining(actor.level())) {
            var match = GameManager.get();
            if (target instanceof ServerPlayer other && match != null && (match.isQueuedMatch() || com.myriad.game.duel.Duels.active()))
                return match.isParticipant(actor.getUUID()) == match.isParticipant(other.getUUID());
            return true;
        }
        if (PracticeLab.partner(actor) || target instanceof ServerPlayer other && PracticeLab.partner(other))
            return target instanceof ServerPlayer opponent && PracticeLab.pair(actor,opponent)
                    && (isTraining(actor)||isTraining(opponent));
        if (!isTraining(actor)) return false;
        if (actor == target) return true;
        if (target instanceof ServerPlayer opponent) return isSparring(actor) && isSparring(opponent);
        return !JiarenManager.isJiaren(target.getUUID()) || JiarenManager.ownedBy(actor, target);
    }

    public static boolean enter(ServerPlayer player) {
        if (com.myriad.game.intro.Trial.owns(player)) return false;
        if (!ModState.isActiveFor(player)) return false;
        if (com.myriad.game.lobby.MatchSpectators.watching(player)) return false;
        if (isTraining(player)) return true;
        var match = GameManager.get();
        if (match != null && match.isParticipant(player.getUUID())) {
            player.sendSystemMessage(Component.translatable("message.myriad.training_participant"));
            return false;
        }
        var level = player.level().getServer().getLevel(TrainingGroundMap.KEY);
        if (level == null || !TrainingGroundMap.prepare(level)) {
            player.sendSystemMessage(Component.translatable("message.myriad.training_unavailable"));
            return false;
        }
        player.closeContainer();
        var stash = snapshot(player);
        if (!teleportToSpawn(player, level)) return false;
        EntityState.data(player).put(BEFORE_TRAINING, stash);
        visitors.put(player.getUUID(), new Options());
        PlayerLifecycleSystem.clearMatchPlayerState(player);
        PlayerLifecycleSystem.resetForHostSession(player);
        PlayerDataProvider.get(player).setPracticeWallet(true);
        PlayerDataProvider.get(player).setFaction(Faction.GUARDIAN);
        player.setGameMode(GameType.ADVENTURE);
        sync(player);
        return true;
    }

    public static boolean teleportToSpawn(ServerPlayer player, ServerLevel level) {
        var spawn = TrainingGroundMap.SPAWN;
        player.setCamera(player);
        player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        player.resetFallDistance();
        return player.teleportTo(level, spawn.getX() + .5, spawn.getY(), spawn.getZ() + .5,
                Set.of(), 0, 0, true);
    }

    public static boolean leave(ServerPlayer player) {
        if (!restore(player)) return false;
        sync(player);
        return true;
    }

    public static void leaveForMatch(ServerPlayer player) {
        // The draft is still in the lobby dimension and owns the next state/navigation updates.
        restore(player, false);
    }

    /** Leaves training and restores pre-training state without teleporting (used when exiting to Zero Realm). */
    public static void leaveWithoutTeleport(ServerPlayer player) {
        restore(player, false);
    }

    public static void discardSnapshot(ServerPlayer player) {
        if (player == null) return;
        PracticeLab.close(player);
        visitors.remove(player.getUUID());
        ((AttachmentTarget) player).removeAttached(SPARRING);
        JiarenManager.clearOwned(player);
        TacticalSupplySystem.clearPlayer(player);
        EntityState.data(player).remove(BEFORE_TRAINING);
    }

    public static void onLogin(ServerPlayer player) {
        if (hasSnapshot(player) || isTraining(player.level())) restore(player);
    }

    public static void onLogout(ServerPlayer player) {
        // Keep the persistent snapshot until login. The disconnect event can fire after playerdata is saved.
        PracticeLab.close(player);
        if (visitors.remove(player.getUUID()) != null) {
            ((AttachmentTarget) player).removeAttached(SPARRING);
            JiarenManager.clearOwned(player);
            TacticalSupplySystem.clearPlayer(player);
        }
    }

    public static void closeAll(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (hasSnapshot(player) || isTraining(player.level())) restore(player);
        }
        visitors.clear();
    }

    public static void tick(MinecraftServer server) {
        var level = server.getLevel(TrainingGroundMap.KEY);
        if (level == null || visitors.isEmpty()) return;
        for (UUID id : Set.copyOf(visitors.keySet())) {
            var player = server.getPlayerList().getPlayer(id);
            if (player != null && !isTraining(player.level())) leave(player);
            else if (player!=null) PracticeLab.tickVisitor(player);
        }
        TacticalSupplySystem.tick(level);
        VisionSystem.tick(level);
    }

    public static boolean hasSnapshot(ServerPlayer player) {
        return player != null && EntityState.data(player).contains(BEFORE_TRAINING);
    }

    private static CompoundTag snapshot(ServerPlayer player) {
        var stash = new CompoundTag();
        var ops = player.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        stash.store("hero", PlayerData.CODEC, PlayerDataProvider.get(player));
        var items = new ArrayList<ItemStack>();
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) items.add(inventory.getItem(i));
        stash.store("items", ItemStack.OPTIONAL_CODEC.listOf(), ops, items);
        stash.store("effects", MobEffectInstance.CODEC.listOf(), ops, new ArrayList<>(player.getActiveEffects()));
        stash.putInt("slot", inventory.getSelectedSlot());
        stash.putInt("mode", player.gameMode.getGameModeForPlayer().getId());
        stash.putInt("food", player.getFoodData().getFoodLevel());
        stash.putFloat("saturation", player.getFoodData().getSaturationLevel());
        stash.putFloat("health", player.getHealth());
        stash.putInt("xp", player.totalExperience);
        stash.putInt("level", player.experienceLevel);
        stash.putFloat("progress", player.experienceProgress);
        // A map without a configured lobby returns the visitor to their actual entry location.
        stash.store("dimension", net.minecraft.world.level.Level.RESOURCE_KEY_CODEC, player.level().dimension());
        stash.putDouble("x", player.getX());
        stash.putDouble("y", player.getY());
        stash.putDouble("z", player.getZ());
        stash.putFloat("yaw", player.getYRot());
        stash.putFloat("pitch", player.getXRot());
        return stash;
    }

    private static boolean restore(ServerPlayer player) {
        return restore(player, true);
    }

    private static boolean restore(ServerPlayer player, boolean teleportToLobby) {
        var tag = EntityState.data(player);
        var previous = tag.getCompound(BEFORE_TRAINING);
        if (previous.isEmpty() && !isTraining(player.level())) return false;
        ((AttachmentTarget) player).removeAttached(SPARRING);
        PracticeLab.close(player);
        visitors.remove(player.getUUID());
        JiarenManager.clearOwned(player);
        TacticalSupplySystem.clearPlayer(player);
        PlayerLifecycleSystem.clearMatchPlayerState(player);
        PlayerLifecycleSystem.resetForHostSession(player);
        var server = player.level().getServer();
        var fallback = server.overworld().getRespawnData();
        var pos = fallback.pos();
        var state = previous.orElseGet(CompoundTag::new);
        var destination = state.read("dimension", net.minecraft.world.level.Level.RESOURCE_KEY_CODEC)
                .map(key -> net.minecraft.resources.ResourceKey.create(
                        net.minecraft.core.registries.Registries.DIMENSION,
                        com.myriad.game.arena.MatchArena.canonicalDimensionId(key.identifier())))
                .map(server::getLevel).filter(level -> !isTraining(level)).orElse(server.overworld());
        player.setCamera(player);
        player.teleportTo(destination, state.getDoubleOr("x", pos.getX() + .5), state.getDoubleOr("y", pos.getY()),
                state.getDoubleOr("z", pos.getZ() + .5), Set.of(), state.getFloatOr("yaw", fallback.yaw()),
                state.getFloatOr("pitch", fallback.pitch()), true);
        if (previous.isPresent()) {
            var ops = player.registryAccess().createSerializationContext(NbtOps.INSTANCE);
            var data = state.read("hero", PlayerData.CODEC).orElseGet(PlayerData::new);
            PlayerDataProvider.set(player, data);
            float originalMana = data.getMana();
            com.myriad.character.CharacterActions.applyChosenCharacter(player, data);
            data.setMana(originalMana);
            player.getInventory().clearContent();
            state.read("items", ItemStack.OPTIONAL_CODEC.listOf(), ops).ifPresent(items -> {
                for (int i = 0; i < Math.min(items.size(), player.getInventory().getContainerSize()); i++)
                    player.getInventory().setItem(i, items.get(i));
            });
            player.getInventory().setSelectedSlot(state.getIntOr("slot", 0));
            player.setGameMode(GameType.byId(state.getIntOr("mode", GameType.ADVENTURE.getId())));
            state.read("effects", MobEffectInstance.CODEC.listOf(), ops).ifPresent(effects -> effects.forEach(player::addEffect));
            player.setHealth(Math.clamp(state.getFloatOr("health", player.getMaxHealth()), 1, player.getMaxHealth()));
            player.getFoodData().setFoodLevel(state.getIntOr("food", 20));
            player.getFoodData().setSaturation(state.getFloatOr("saturation", 5));
            player.totalExperience = state.getIntOr("xp", 0);
            player.experienceLevel = state.getIntOr("level", 0);
            player.experienceProgress = state.getFloatOr("progress", 0);
        }
        tag.remove(BEFORE_TRAINING);
        if (teleportToLobby) LobbySystem.teleportToLobby(player);
        player.containerMenu.broadcastChanges();
        return true;
    }

    private static void sync(ServerPlayer player) {
        PlayerDataProvider.syncToClient(player);
        QueueLobby.sync(player);
    }
}
