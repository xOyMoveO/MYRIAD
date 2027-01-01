package com.myriad.network;

import com.myriad.network.payload.MatchTabPayload;
import com.myriad.network.payload.EnemyHealthPayload;
import com.myriad.network.payload.TeamStatusPayload;
import com.myriad.Myriad;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.NetworkSetup.MinimapSnapshotPayload;
import com.myriad.network.NetworkSetup.MinimapBackdropPayload;
import com.myriad.network.NetworkSetup.PlayerDataPayload;
import com.myriad.player.LevelSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;

/** Last complete snapshots delivered to this player entity. The cache is never saved or sent. */
public final class BattleSnapshots {
    // The client considers owner data stale after 12 ticks. Idle heroes still need a fresh heartbeat.
    private static final int HUD_HEARTBEAT = 5;
    private static final List<Holder<Attribute>> HUD_ATTRIBUTES = List.of(
            Attributes.MAX_HEALTH,
            Attributes.MOVEMENT_SPEED,
            ModAttributes.PHYSICAL_ATTACK,
            ModAttributes.PHYSICAL_DEFENSE,
            ModAttributes.MAGIC_RESISTANCE,
            ModAttributes.ATTACK_SPEED,
            ModAttributes.SPELL_POWER,
            ModAttributes.CRIT_CHANCE,
            ModAttributes.CRIT_DAMAGE,
            ModAttributes.PHYSICAL_LIFESTEAL,
            ModAttributes.TENACITY,
            ModAttributes.FLAT_ARMOR_PEN,
            ModAttributes.PERCENT_ARMOR_PEN,
            ModAttributes.FLAT_MAGIC_PEN,
            ModAttributes.PERCENT_MAGIC_PEN,
            ModAttributes.MAX_MANA,
            ModAttributes.MANA_REGEN,
            ModAttributes.COOLDOWN_REDUCTION,
            ModAttributes.HEALTH_REGEN,
            ModAttributes.SPELL_LIFESTEAL);

    // Sample the online roster once per server tick. Explicit requests and authoritative picks
    // go straight to the current roster, including changes made earlier in the same tick.
    private static MinecraftServer rosterServer;
    private static int rosterTick;
    private static final Map<String, Integer> OCCUPIED_ROLES = new HashMap<>();

    private PlayerDataPayload hud;
    private int hudTick;
    private EnemyHealthPayload health;
    private int healthTick;
    private MinimapSnapshotPayload map;
    private final com.myriad.game.arena.MapSight sight = new com.myriad.game.arena.MapSight();

    public com.myriad.game.arena.MapSight sight() { return sight; }
    private MinimapBackdropPayload mapBackdrop;
    private MatchTabPayload tab;
    private TeamStatusPayload team;
    private int teamTick;

    private static class Storage {
        static final AttachmentType<BattleSnapshots> TYPE = AttachmentRegistry.create(
                Identifier.parse("myriad:battle_snapshot_delivery"), b -> b.initializer(BattleSnapshots::new));
    }

    static void initialize() {
        var type = Storage.TYPE;
        // Even an unchanged map or roster is new to the client's replacement level.
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register(
                (player, previous, next) -> ((AttachmentTarget)player).removeAttached(type));
        ServerPlayerEvents.AFTER_RESPAWN.register(
                (oldPlayer, player, alive) -> ((AttachmentTarget)player).removeAttached(type));
    }

    public static void clearRosterCache() {
        rosterServer = null;
        OCCUPIED_ROLES.clear();
    }

    public static BattleSnapshots of(ServerPlayer player) {
        return ((AttachmentTarget)player).getAttachedOrCreate(Storage.TYPE);
    }

    /** Explicit refreshes (login, UI request, or an action) always deliver a complete snapshot. */
    public static void syncPlayerHud(ServerPlayer player) {
        syncPlayerHud(player, true);
    }

    /** 判定当前玩家是否可见活跃对局进度：训练场玩家与排队对局非参赛者不展示对局比分与倒计时。 */
    public static boolean shouldShowMatch(GameManager manager, boolean inTraining, boolean isParticipant) {
        return manager != null && !inTraining && (!(manager.isQueuedMatch() || com.myriad.game.duel.Duels.active()) || isParticipant);
    }

    /** 构建玩家 HUD 快照并按强制标记与去重策略决定是否下发。 */
    public static void syncPlayerHud(ServerPlayer player, boolean force) {
        if (player instanceof com.myriad.game.ai.AiHeroPlayer) {
            return;
        }
        PlayerData data = PlayerDataProvider.get(player);
        if (data == null) {
            Myriad.LOGGER.info("[sync] skip (no data): {}", player.getName().getString());
            return;
        }
        var snapshot = buildHud(player, data, force, false);
        var delivery = of(player);
        var manager = GameManager.get();
        if (!delivery.sendHud(snapshot, player.tickCount, force)) return;
        NetworkSetup.sendToPlayer(player, snapshot);
        Myriad.LOGGER.debug("[sync] -> {}@{}: lv={} char={} faction={} phase={}",
                player.getName().getString(), System.identityHashCode(player), data.getLevel(), data.getCharacterId(),
                data.getFaction(), manager == null ? "-" : manager.getPhase());
    }

    /** Read-only sample. Never consume the ally's delivery heartbeat or send their pick roster. */
    public static PlayerDataPayload spectatorHud(ServerPlayer ally) {
        return buildHud(ally, PlayerDataProvider.get(ally), false, true);
    }

    private static PlayerDataPayload buildHud(ServerPlayer player, PlayerData data, boolean force, boolean watching) {
        boolean activeForPlayer = ModState.isActiveFor(player);
        GameManager manager = GameManager.get();
        boolean showMatch = activeForPlayer && shouldShowMatch(manager, TrainingGround.isTraining(player),
                manager != null && manager.isParticipant(player.getUUID()));
        boolean combatPreparing = activeForPlayer && manager != null && manager.getPhase() == GameManager.Phase.PICKING
                && manager.isParticipant(player.getUUID()) && manager.queuePreparationDeadline() >= 0
                && player.level().getServer().overworld().getGameTime() < manager.queuePreparationDeadline();
        int xpToNext = LevelSystem.xpToNext(data.getLevel());
        var delivery = of(player);
        var previousAttrs = delivery.lastAttributes();
        var attrs = previousAttrs;
        double movementRate = FirstGroupGrowth.movementSpeedPerPoint(player);
        if (!Objects.equals(previousAttrs.get(FirstGroupGrowth.MOVEMENT_SPEED_RATE_KEY), movementRate)) {
            attrs = new HashMap<>(previousAttrs);
            attrs.put(FirstGroupGrowth.MOVEMENT_SPEED_RATE_KEY, movementRate);
        }
        for (var holder : HUD_ATTRIBUTES) {
            String key = holder.value().getDescriptionId();
            // The mod health pool can exceed the vanilla cap.
            double value = holder == Attributes.MAX_HEALTH
                    ? data.getModMaxHealth() : player.getAttributeValue(holder);
            Double old = previousAttrs.get(key);
            if (old == null || Double.compare(old, value) != 0) {
                if (attrs == previousAttrs) attrs = new HashMap<>(previousAttrs);
                attrs.put(key, value);
            }
        }
        var buffs = data.getBuffs();
        if ("keheng".equals(data.getCharacterId())) {
            if (data.getCooldown("keheng_hengbu") > 0)
                buffs.put("g1_keheng_foresight_cd", data.getCooldown("keheng_hengbu"));
            if (!watching) com.myriad.character.skills.keheng.KehengTimeFields.appendPreview(player,buffs);
            else buffs.remove("g1_keheng_heal");
        }
        if (buffs.containsKey("recall")) {
            buffs.put(com.myriad.game.lobby.RecallSystem.DURATION_KEY,
                    com.myriad.game.lobby.RecallSystem.channelDuration(player));
        }
        if ("fenjue".equals(data.getCharacterId())) {
            com.myriad.character.skills.fenjue.FurnaceHeat.appendTimers(player, buffs);
        }
        return new PlayerDataPayload(
                data.getLevel(),
                data.getXp(),
                xpToNext,
                data.getGold(),
                data.getMana(),
                data.getCarrying(),
                NetworkSetup.factionId(data.getFaction()),
                showMatch ? manager.getGuardianScore() : 0,
                showMatch ? manager.getDestructionScore() : 0,
                NetworkSetup.phaseId(showMatch ? manager.getPhase() : GameManager.Phase.WAITING),
                data.getCharacterId() == null ? "" : data.getCharacterId(),
                NetworkSetup.cooldownOf(data, CharacterType.SLOT_Q),
                NetworkSetup.cooldownOf(data, CharacterType.SLOT_W),
                NetworkSetup.cooldownOf(data, CharacterType.SLOT_E),
                NetworkSetup.cooldownOf(data, CharacterType.SLOT_R),
                NetworkSetup.cooldownOf(data, CharacterType.SLOT_F),
                TrainingMode.isEnabled(player),
                TrainingMode.isNoCooldown(player),
                TrainingMode.isNoGoldCost(player),
                TrainingMode.isNoMana(player),
                buffs,
                watching ? Map.of() : takenByOthers(player, force),
                data.getSkillPoints(),
                data.getPlacementType(),
                data.getSkillLevels(),
                data.isChanneling(),
                data.getChannelTicks(),
                activeForPlayer,
                showMatch ? (int) manager.getRemainingTicks(player.level().getGameTime()) : -1,
                attrs,
                data.getSwordQi(),
                data.getFlyingSwords(),
                BasicAttackSystem.cooldownRemaining(player),
                BasicAttackSystem.cooldownTotal(player),
                player.getHealth(),
                data.getModMaxHealth(),
                data.getModShield(),
                LevelSystem.maxLevel(data),
                player.getId(),
                player.level().dimension().identifier(),
                TrainingGround.canFight(player),
                combatPreparing);
    }

    public static Map<String, Boolean> takenByOthers(ServerPlayer self) {
        return takenByOthers(self, true);
    }

    public static Map<String, Boolean> takenByOthers(ServerPlayer self, boolean refresh) {
        if (com.myriad.game.duel.Duels.active()) return Map.of();
        MinecraftServer server = self.level().getServer();
        if (server == null || !ModState.isActiveFor(self) || TrainingGround.isTraining(self)) return Map.of();
        GameManager match = GameManager.get();
        boolean queued = match != null && match.isQueuedMatch();
        if (refresh || rosterServer != server || rosterTick != server.getTickCount()) {
            rosterServer = server;
            rosterTick = server.getTickCount();
            OCCUPIED_ROLES.clear();
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (TrainingGround.isTraining(player) || queued && !match.isParticipant(player.getUUID())) continue;
                String role = PlayerDataProvider.get(player).getCharacterId();
                if (role != null) OCCUPIED_ROLES.merge(role, 1, Integer::sum);
            }
            for (var ai : com.myriad.game.ai.AiMatchRuntime.aiPlayers()) {
                if (ai.isRemoved() || queued && !match.isParticipant(ai.getUUID())) continue;
                String role = PlayerDataProvider.get(ai).getCharacterId();
                if (role != null) OCCUPIED_ROLES.merge(role, 1, Integer::sum);
            }
        }
        if (OCCUPIED_ROLES.isEmpty()) return Map.of();
        boolean countedSelf = com.myriad.game.ai.AiMatchRuntime.isAuthoritativeInstance(server, self)
                && (!queued || match.isParticipant(self.getUUID()));
        String ownRole = countedSelf ? PlayerDataProvider.get(self).getCharacterId() : null;
        Map<String, Boolean> taken = new HashMap<>();
        OCCUPIED_ROLES.forEach((role, count) -> {
            if (count > 1 || !role.equals(ownRole)) taken.put(role, true);
        });
        return taken;
    }

    public java.util.Map<String,Double> lastAttributes() {
        return hud == null ? java.util.Map.of() : hud.attrs();
    }

    public boolean sendHud(PlayerDataPayload next, int tick, boolean force) {
        // Some effects deliberately refresh the same remaining duration every tick. Clients
        // extrapolate these countdowns, so an equal nonzero timer still needs correction.
        if (!force && hud != null && tick >= hudTick && tick - hudTick < HUD_HEARTBEAT
                && next.equals(hud) && onlyCounters(next.buffs())
                && next.basicAttackCooldown() == 0 && next.cdQ() == 0 && next.cdW() == 0
                && next.cdE() == 0 && next.cdR() == 0 && next.cdF() == 0) return false;
        hud = next;
        hudTick = tick;
        return true;
    }

    private static boolean onlyCounters(Map<String, Integer> buffs) {
        for (String key : buffs.keySet()) if (!PlayerData.hudCounter(key)) return false;
        return true;
    }

    /** Compare the full, already authorized view. Never reuse another viewer's visibility decision. */
    public boolean sendHealth(EnemyHealthPayload next, int tick, boolean first) {
        if (!first && health != null && tick >= healthTick && tick - healthTick < 5
                && next.dimension().equals(health.dimension()) && next.entries().equals(health.entries())) {
            boolean counting = false;
            for (var bar : next.entries()) if (bar.controls().active()) {
                counting = true;
                break;
            }
            if (!counting) return false;
        }
        health = next;
        healthTick = tick;
        return true;
    }

    public boolean sendMap(MinimapSnapshotPayload next) {
        if (next.equals(map)) return false;
        map = next;
        return true;
    }

    public boolean sendMapBackdrop(MinimapBackdropPayload next) {
        if (next.equals(mapBackdrop)) return false;
        mapBackdrop = next;
        return true;
    }

    public boolean sendTab(MatchTabPayload next) {
        // Tab renders elapsed time in whole seconds. Entry changes, including K/D/A, are immediate.
        if (tab != null && displaySecond(next.elapsedTicks()) == displaySecond(tab.elapsedTicks())
                && java.util.Objects.equals(next.aiBanner(), tab.aiBanner())
                && next.players().equals(tab.players())
                && next.players().stream().noneMatch(row ->
                        row.respawnSeconds(next.serverTick()) != row.respawnSeconds(tab.serverTick()))) return false;
        tab = next;
        return true;
    }

    public boolean sendTeam(TeamStatusPayload next, int tick) {
        if (team != null) {
            if (next.members().isEmpty() && team.members().isEmpty()) return false;
            boolean urgent = teamUrgentChange(team, next);
            if (!urgent) {
                if (tick >= teamTick && tick - teamTick < 2) return false;
                if (teamQuietEqual(team, next) && tick >= teamTick && tick - teamTick < 20) return false;
            }
        }
        team = next;
        teamTick = tick;
        return true;
    }

    private static boolean teamUrgentChange(TeamStatusPayload prev, TeamStatusPayload next) {
        var oldList = prev.members();
        var newList = next.members();
        if (oldList.size() != newList.size()) return true;
        for (int i = 0; i < oldList.size(); i++) {
            var a = oldList.get(i);
            var b = newList.get(i);
            if (!a.id().equals(b.id()) || !a.name().equals(b.name())
                    || !a.characterId().equals(b.characterId())
                    || a.level() != b.level()
                    || a.online() != b.online()
                    || a.respawnTick() != b.respawnTick()
                    || a.ultState() != b.ultState()
                    || !a.ultimateSkillId().equals(b.ultimateSkillId())
                    || a.resource() != b.resource()
                    || a.controlFlags() != b.controlFlags()
                    || a.isDead(prev.serverTick()) != b.isDead(next.serverTick())) {
                return true;
            }
            // Immediate push on meaningful HP/shield drop or spike (>= 2% of maxHealth or shield break/gain)
            float hpJump = Math.max(10F, b.maxHealth() * 0.02F);
            if (Math.abs(a.health() - b.health()) >= hpJump
                    || (a.shield() > 0) != (b.shield() > 0)
                    || Math.abs(a.shield() - b.shield()) >= hpJump) {
                return true;
            }
        }
        return false;
    }

    private static boolean teamQuietEqual(TeamStatusPayload prev, TeamStatusPayload next) {
        var oldList = prev.members();
        var newList = next.members();
        if (oldList.size() != newList.size()) return false;
        for (int i = 0; i < oldList.size(); i++) {
            var a = oldList.get(i);
            var b = newList.get(i);
            if (Math.round(a.health()) != Math.round(b.health())
                    || Math.round(a.maxHealth()) != Math.round(b.maxHealth())
                    || Math.round(a.shield()) != Math.round(b.shield())
                    || Math.round(a.resourceValue()) != Math.round(b.resourceValue())
                    || Math.round(a.resourceMax()) != Math.round(b.resourceMax())
                    || a.respawnSeconds(prev.serverTick()) != b.respawnSeconds(next.serverTick())) {
                return false;
            }
            // Also refresh if cooldown/active timer was refreshed upwards (e.g. CDR reset or recast)
            if (b.ultCooldownTicks() > a.ultCooldownTicks() || b.ultActiveTicks() > a.ultActiveTicks()) {
                return false;
            }
        }
        return true;
    }

    private static long displaySecond(long elapsedTicks) {
        return elapsedTicks < 0 ? -1 : elapsedTicks / 20;
    }
}
