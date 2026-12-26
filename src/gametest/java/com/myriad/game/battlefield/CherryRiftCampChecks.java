package com.myriad.game.battlefield;

import com.google.gson.JsonElement;
import com.myriad.game.arena.CherryRiftMonsterEntity;
import com.myriad.game.GameManager;
import com.myriad.game.GlobalBalance;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.ModState;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.training.TrainingMode;
import com.myriad.combat.DamageCalc;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;

public final class CherryRiftCampChecks {
    private CherryRiftCampChecks() {}

    public static void run(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var server = level.getServer();
        var config = MatchArena.configPath(server, "myriad_monster_spawns.json");
        var originalMonsters = MonsterManager.snapshot();
        var originalMatch = GameManager.snapshot();
        boolean enabled = ModState.isEnabled();
        boolean training = TrainingMode.isEnabled();
        byte[] originalConfig = null;
        ServerPlayer player = null;
        try {
            if (Files.exists(config)) originalConfig = Files.readAllBytes(config);
            Files.writeString(config, "{\"points\":[]}");
            MonsterManager.reloadArena(server);
            var types = Arrays.stream(MonsterType.values()).filter(type -> type.cherryModel() != null).toList();
            helper.assertTrue(types.size() == 6, "All six map models have live variants");
            helper.assertTrue(!MonsterManager.setSpawnPoint("legacy_boss", BlockPos.ZERO,
                    MonsterType.AZURE_HORN_GUARDIAN, false), "Legacy bosses remain random only");
            BlockPos origin = helper.absolutePos(new BlockPos(1, 2, 1));
            for (int i = 0; i < types.size(); i++) {
                helper.assertTrue(MonsterManager.setSpawnPoint("camp_" + i, origin.offset(i * 8, 0, 0),
                        types.get(i), false), "Each variant can be placed");
            }
            MonsterManager.reloadArena(server);
            var points = MonsterManager.spawnPointInfos();
            helper.assertTrue(points.size() == 6 && points.stream().filter(MonsterManager.SpawnPointInfo::boss)
                    .map(MonsterManager.SpawnPointInfo::typeId).toList().equals(List.of("cherry_rift_crab")),
                    "Fixed boss persists and carries a boss minimap marker");
            var bounds = new AABB(origin).inflate(50);
            var spawnByTime = MonsterManager.class.getDeclaredMethod("spawnInitialConfiguredMonsters",
                    ServerLevel.class, long.class);
            spawnByTime.setAccessible(true);
            useTempo(originalMatch, server, MatchTempo.STANDARD);
            for (long[] step : new long[][]{{599, 0}, {600, 3}, {1200, 5}, {7199, 5}, {7200, 6}}) {
                spawnByTime.invoke(null, level, step[0]);
                helper.assertTrue(mobs(level, bounds).size() == step[1], "Correct first spawn at " + step[0]);
            }
            var standard = mobs(level, bounds);
            checkStats(helper, standard, MatchTempo.STANDARD);
            var standardFox = find(standard, MonsterType.CHERRY_DUSK_FOX);
            MonsterManager.onDeath(standardFox, null);
            standardFox.discard();
            var standardTimers = MonsterManager.snapshot().getAsJsonArray("respawns");
            helper.assertTrue(standardTimers.size() == 1 && standardTimers.get(0).getAsJsonObject().get("at").getAsLong()
                    == level.getGameTime() + 90 * 20L, "STANDARD small camp respawns after 90 seconds");
            MonsterManager.reloadArena(server);
            useTempo(originalMatch, server, MatchTempo.CHERRY_V1);
            for (long[] step : new long[][]{{399,0},{400,3},{799,3},{800,5},{4799,5},{4800,6},{4801,6}}) {
                spawnByTime.invoke(null, level, step[0]);
                helper.assertTrue(mobs(level, bounds).size() == step[1], "Cherry camp population at " + step[0]);
            }
            var cherryMobs = mobs(level, bounds);
            checkStats(helper, cherryMobs, MatchTempo.CHERRY_V1);
            var small = find(cherryMobs, MonsterType.CHERRY_DUSK_FOX);
            var medium = find(cherryMobs, MonsterType.CHERRY_JADE_BEAST);
            MonsterManager.onDeath(small, null);
            MonsterManager.onDeath(medium, null);
            var deadlines = new java.util.HashSet<Long>();
            for (var row : MonsterManager.snapshot().getAsJsonArray("respawns"))
                deadlines.add(row.getAsJsonObject().get("at").getAsLong() - level.getGameTime());
            helper.assertTrue(deadlines.equals(java.util.Set.of(1500L, 2000L))
                    && MatchTempo.CHERRY_V1.respawnSeconds(MonsterType.GOLD_PIG) == 0,
                    "Small and medium death timers and zero-respawn camp");
            small.discard();
            medium.discard();
            MonsterManager.reloadArena(server);
            useTempo(originalMatch, server, MatchTempo.CHERRY_V4);
            for (long[] step : new long[][]{{399, 0}, {400, 3}, {699, 3}, {700, 5}, {3599, 5}, {3600, 6}}) {
                spawnByTime.invoke(null, level, step[0]);
                helper.assertTrue(mobs(level, bounds).size() == step[1], "CHERRY_V4 camp population at " + step[0]);
            }
            checkStats(helper, mobs(level, bounds), MatchTempo.CHERRY_V4);
            helper.assertTrue(MatchTempo.CHERRY_V4.firstSpawnTicks(MonsterType.CHERRY_DUSK_FOX) == 400L
                            && MatchTempo.CHERRY_V4.firstSpawnTicks(MonsterType.CHERRY_JADE_BEAST) == 700L
                            && MatchTempo.CHERRY_V4.firstSpawnTicks(MonsterType.CHERRY_RIFT_CRAB) == 3600L
                            && MatchTempo.CHERRY_V4.respawnSeconds(MonsterType.CHERRY_DUSK_FOX) == 60
                            && MatchTempo.CHERRY_V4.respawnSeconds(MonsterType.CHERRY_JADE_BEAST) == 85
                            && MatchTempo.CHERRY_V4.respawnSeconds(MonsterType.CHERRY_RIFT_CRAB) == 180,
                    "CHERRY_V4 camp first-spawn and respawn timings");
            helper.assertTrue("rift_siege".equals(MonsterType.CHERRY_RIFT_CRAB.getBuff())
                            && "obsidian_guard".equals(MonsterType.OBSIDIAN_TORTOISE_WARDEN.getBuff()),
                    "Rift Crab grants rift_siege while Obsidian Tortoise keeps obsidian_guard");
            MonsterManager.reloadArena(server);
            GameManager.restore(originalMatch, server);
            helper.assertTrue(GameManager.combatTempo() == MatchTempo.CHERRY_V4, "Training preview uses V4 camps");
            ModState.setEnabled(true);
            TrainingMode.setEnabled(false);
            helper.assertTrue(MonsterManager.previewFixedSpawnPoints(level) == 0, "Training preview is gated");
            TrainingMode.setEnabled(true);
            helper.assertTrue(MonsterManager.previewFixedSpawnPoints(level) == 6
                    && MonsterManager.previewFixedSpawnPoints(level) == 0, "Preview does not duplicate live camps");
            var live = mobs(level, bounds);
            checkStats(helper, live, MatchTempo.CHERRY_V4);
            var fox = find(live, MonsterType.CHERRY_DUSK_FOX);
            player = (ServerPlayer) helper.makeMockServerPlayer(GameType.SURVIVAL);
            player.connection = new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND),
                    player, CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) {}
            };
            player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
            player.setPos(fox.position().add(0, 0, 1));
            var data = PlayerDataProvider.get(player);
            data.setCharacterId("shuo");
            data.setLevel(1);
            int beforeGold = data.getGold();
            float beforeHit = MonsterManager.modHealth(fox);
            DamageCalc.dealDamage(player, fox, 120, DamageCalc.Kind.TRUE);
            float damagedHealth = MonsterManager.modHealth(fox);
            helper.assertTrue(Math.abs(beforeHit - damagedHealth - 120) < .01F, "True damage consumes mod health");
            var saved = MonsterManager.snapshot();
            MonsterManager.restore(level, saved);
            fox = find(mobs(level, bounds), MonsterType.CHERRY_DUSK_FOX);
            helper.assertTrue(Math.abs(MonsterManager.modHealth(fox) - damagedHealth) < .01F,
                    "Restore recreates the same model and damaged health");
            DamageCalc.dealDamage(player, fox, 3000, DamageCalc.Kind.TRUE);
            helper.assertTrue(!fox.isAlive() && data.getGold() - beforeGold == GlobalBalance.goldIncome(32),
                    "Real kill awards configured gold once, vanilla health=" + fox.getHealth()
                            + ", mod health=" + MonsterManager.modHealth(fox) + ", gold=" + (data.getGold() - beforeGold));
            var pending = MonsterManager.snapshot().getAsJsonArray("respawns");
            helper.assertTrue(pending.size() == 1 && pending.get(0).getAsJsonObject().get("at").getAsLong()
                    == level.getGameTime() + 60 * 20L && MonsterManager.previewFixedSpawnPoints(level) == 0,
                    "Preview respects the V4 small camp's 60 second respawn");
            level.players().remove(player);
            level.addNewPlayer(player);
            PlayerDataProvider.applyChosenCharacter(player, data);
            var crab = find(mobs(level, bounds), MonsterType.CHERRY_RIFT_CRAB);
            long beforeCrabKill = level.getGameTime();
            DamageCalc.dealDamage(player, crab, 20_000, DamageCalc.Kind.TRUE);
            helper.assertTrue(!crab.isAlive() && data.getRiftSiegeUntil() > beforeCrabKill,
                    "Killing Rift Crab grants riftSiegeUntil");
            PlayerDataProvider.onPlayerTick(player);
            helper.assertTrue(data.getBuff("rift_siege") > 0, "Rift Siege syncs the rift_siege buff counter");
            player.setHealth(player.getMaxHealth());
            player.damageCooldownTime = 0;
            float beforeBuffedPhysical = player.getHealth();
            DamageCalc.dealDamageTo(player, level.damageSources().generic(), 100, DamageCalc.Kind.PHYSICAL);
            float buffedPhysical = beforeBuffedPhysical - player.getHealth();
            player.setHealth(player.getMaxHealth());
            player.damageCooldownTime = 0;
            float beforeBuffedTrue = player.getHealth();
            DamageCalc.dealDamageTo(player, level.damageSources().generic(), 100, DamageCalc.Kind.TRUE);
            float buffedTrue = beforeBuffedTrue - player.getHealth();
            data.setRiftSiegeUntil(0);
            player.setHealth(player.getMaxHealth());
            player.damageCooldownTime = 0;
            float beforeUnbuffedPhysical = player.getHealth();
            DamageCalc.dealDamageTo(player, level.damageSources().generic(), 100, DamageCalc.Kind.PHYSICAL);
            float unbuffedPhysical = beforeUnbuffedPhysical - player.getHealth();
            helper.assertTrue(unbuffedPhysical > 0
                            && Math.abs(buffedPhysical - unbuffedPhysical
                                    * com.myriad.game.lane.LaneSystem.RIFT_SIEGE_HERO_DAMAGE_TAKEN_MULTIPLIER) < .05F
                            && Math.abs(buffedTrue - 100F) < .05F,
                    "Rift Siege reduces non-true incoming damage by 10% while true damage stays unaffected: buffed="
                            + buffedPhysical + ", unbuffed=" + unbuffedPhysical + ", true=" + buffedTrue);
            System.out.println("[MYRIAD-CHERRY-RIFT] PASS: model variants, fixed camps, timing, training preview, real damage, restore and rewards");
            helper.succeed();
        } catch (Exception error) {
            throw new IllegalStateException(error);
        } finally {
            if (player != null) {
                com.myriad.combat.effect.DeathRecaps.forget(player.getUUID());
                if (level.players().contains(player)) {
                    level.removePlayerImmediately(player, net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
                } else {
                    player.discard();
                }
            }
            try {
                if (originalConfig == null) Files.deleteIfExists(config); else Files.write(config, originalConfig);
                MonsterManager.reloadArena(server);
                GameManager.restore(originalMatch, server);
                MonsterManager.restore(level, originalMonsters);
            } catch (Exception error) {
                throw new IllegalStateException(error);
            } finally {
                TrainingMode.setEnabled(training);
                ModState.setEnabled(enabled);
            }
        }
    }

    private static void useTempo(JsonElement original, MinecraftServer server, MatchTempo tempo) {
        var fixture = original.deepCopy().getAsJsonObject();
        fixture.addProperty("phase", "PLAYING");
        fixture.addProperty("tempo", tempo.name());
        GameManager.restore(fixture, server);
    }

    private static void checkStats(GameTestHelper helper, List<CherryRiftMonsterEntity> live, MatchTempo tempo) {
        helper.assertTrue(live.size() == 6 && GameManager.combatTempo() == tempo, "Six first spawns in " + tempo);
        for (var mob : live) {
            var type = mob.variant();
            double health = tempo == MatchTempo.CHERRY_V4 ? switch (type) {
                case CHERRY_FROST_HARE, CHERRY_DUSK_FOX -> 400;
                case CHERRY_SCOUT_BOT -> 395;
                case CHERRY_JADE_BEAST, CHERRY_HEAVY_WALKER -> 550;
                case CHERRY_RIFT_CRAB -> 2500;
                default -> throw new AssertionError(type);
            } : type.getHealth();
            double attack = tempo == MatchTempo.CHERRY_V4 && type == MonsterType.CHERRY_RIFT_CRAB ? 60 : type.getAttack();
            helper.assertTrue(mob.isPickable() && mob.isNoAi() && mob.getHealth() > 0
                    && MonsterManager.modHealth(mob) == health && mob.getAttributeValue(Attributes.ATTACK_DAMAGE) == attack
                    && mob.getBbWidth() == type.cherryModel().width() && mob.getBbHeight() == type.cherryModel().height(),
                    "Model hitbox and live stats for " + type + " in " + tempo);
            double armor = type.getPhysicalDefense(), resistance = type.getMagicDefense();
            helper.assertTrue(mob.getAttributeValue(ModAttributes.PHYSICAL_DEFENSE) == armor
                    && mob.getAttributeValue(ModAttributes.MAGIC_RESISTANCE) == resistance
                    && Math.abs(DamageCalc.applyMitigation(null, mob, (float) (100 + armor), DamageCalc.Kind.PHYSICAL) - 100) < .01
                    && Math.abs(DamageCalc.applyMitigation(null, mob, (float) (100 + resistance), DamageCalc.Kind.MAGIC) - 100) < .01,
                    "First-spawn defenses and mitigation for " + type + " in " + tempo);
        }
    }

    private static List<CherryRiftMonsterEntity> mobs(ServerLevel level, AABB area) {
        return level.getEntitiesOfClass(CherryRiftMonsterEntity.class, area, mob -> mob.isAlive());
    }

    private static CherryRiftMonsterEntity find(List<CherryRiftMonsterEntity> mobs, MonsterType type) {
        return mobs.stream().filter(mob -> mob.variant() == type).findFirst().orElseThrow();
    }
}
