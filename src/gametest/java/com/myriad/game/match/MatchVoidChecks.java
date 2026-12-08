package com.myriad.game.match;

import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.arena.MatchAssists;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.combat.DamageCalc;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameType;

public final class MatchVoidChecks {
    public static void run(GameTestHelper test) {
        var server = test.getLevel().getServer();
        var previous = GameManager.snapshot();
        var waits = HeroRespawnSystem.snapshot();
        boolean enabled = ModState.isEnabled(), training = TrainingMode.isEnabled();
        var players = new ArrayList<ServerPlayer>();
        try {
            ModState.setEnabled(true);
            TrainingMode.setEnabled(false);
            var victim = player(test, players, "shuo");
            var ally = player(test, players, "qingluo");
            var earlier = player(test, players, "tianxing");
            var latest = player(test, players, "hanze");
            var visitor = player(test, players, "rivet");
            var checkpoint = MatchProgress.JSON.toJsonTree(new GameManager()).getAsJsonObject();
            long now = test.getLevel().getGameTime();
            checkpoint.addProperty("matchStartTime", now);
            checkpoint.addProperty("phase", "PLAYING");
            for (var player : List.of(victim, ally, earlier, latest)) {
                var faction = player == victim || player == ally ? Faction.GUARDIAN : Faction.DESTRUCTION;
                PlayerDataProvider.get(player).setFaction(faction);
                checkpoint.getAsJsonObject("factions").addProperty(player.getUUID().toString(), faction.getName());
                checkpoint.getAsJsonArray("queueRoster").add(player.getUUID().toString());
                server.getPlayerList().getPlayersByUUID().put(player.getUUID(), player);
            }
            GameManager.restore(checkpoint, server);
            var match = GameManager.get();
            var ledger = match.assists();
            UUID dummy = UUID.randomUUID();
            ledger.rememberHealthContact(dummy, new MatchAssists.HeroContact(earlier.getUUID(), "earlier", 1, 300));
            test.assertTrue(ledger.lastHealthContact(dummy, 299) == null
                    && ledger.lastHealthContact(dummy, 499) != null && ledger.lastHealthContact(dummy, 500) != null
                    && ledger.lastHealthContact(dummy, 501) == null, "Void credit accepts only ages 0 through 200 server ticks");

            victim.setPos(victim.getX(), test.getLevel().getMinY() - 64, victim.getZ());
            victim.checkBelowWorld();
            test.assertTrue(!HeroRespawnSystem.isWaiting(victim) && match.deathsOf(victim) == 0,
                    "The native void threshold is strict, and a lower legal floor does not kill");

            damage(earlier, victim, victim.getMaxHealth() * .10f);
            damage(latest, victim, 2);
            MatchAssists.healthLost(ally, victim, 9);
            MatchAssists.healthLost(victim, victim, 9);
            MatchAssists.controlled(earlier, victim);
            ModShieldSystem.grant(victim, "void_fixture", 100, 1000);
            damage(earlier, victim, 10);
            victim.setAbsorptionAmount(100);
            test.assertTrue(ledger.lastHealthContact(victim.getUUID(), now).id().equals(latest.getUUID()),
                    "Last confirmed health hit wins same-tick ordering over larger, shielded, friendly and control hits");
            int gold = PlayerDataProvider.get(latest).getGold();
            drop(victim);
            long deadline = HeroRespawnSystem.deadline(victim.getUUID());
            test.assertTrue(HeroRespawnSystem.isWaiting(victim) && deadline > now
                    && match.deathsOf(victim) == 1 && match.killsOf(latest) == 1 && match.killsOf(earlier) == 0
                    && PlayerDataProvider.get(latest).getGold() > gold && ledger.total(earlier.getUUID()) == 1,
                    "One native void check bypasses shields and pays the last eligible attacker and existing assist: waiting="
                            + HeroRespawnSystem.isWaiting(victim) + " spectator=" + victim.isSpectator()
                            + " deaths=" + match.deathsOf(victim) + " latest kills=" + match.killsOf(latest)
                            + " earlier kills=" + match.killsOf(earlier) + " gold=" + PlayerDataProvider.get(latest).getGold()
                            + " assist=" + ledger.total(earlier.getUUID()));
            PlayerDataProvider.onLivingDeath(victim, victim.damageSources().fellOutOfWorld());
            test.assertTrue(match.deathsOf(victim) == 1 && match.killsOf(latest) == 1
                    && HeroRespawnSystem.deadline(victim.getUUID()) == deadline,
                    "Duplicate callbacks do not pay or restart the same life");
            test.assertTrue(ledger.lastHealthContact(victim.getUUID(), now) == null,
                    "Settling death clears the previous life's credit");

            var waiting = HeroRespawnSystem.snapshot().getAsJsonObject();
            waiting.getAsJsonObject(victim.getUUID().toString()).addProperty("until", now);
            HeroRespawnSystem.restore(waiting);
            HeroRespawnSystem.tick(victim);
            test.assertTrue(HeroRespawnSystem.deadline(victim.getUUID()) == -1, "Completed respawn removes the Tab deadline");
            drop(victim);
            test.assertTrue(match.deathsOf(victim) == 2 && match.killsOf(latest) == 1,
                    "A fresh life falling without new damage grants no old credit");

            drop(visitor);
            test.assertTrue(!HeroRespawnSystem.isWaiting(visitor) && match.deathsOf(visitor) == 0,
                    "The native world void still handles nonparticipants");
            // An unhit participant falls on its first life.
            drop(earlier);
            test.assertTrue(match.deathsOf(earlier) == 1 && match.killsOf(latest) == 1
                    && HeroRespawnSystem.isWaiting(earlier), "An unowned fall starts respawn without a kill reward");
            var trainingCheckpoint = checkpoint.deepCopy();
            trainingCheckpoint.addProperty("phase", "WAITING");
            GameManager.restore(trainingCheckpoint, server);
            TrainingMode.setEnabled(true);
            drop(ally);
            test.assertTrue(!HeroRespawnSystem.isWaiting(ally) && GameManager.get().deathsOf(ally) == 0,
                    "Training is outside match void settlement");
            System.out.println("[MYRIAD-MATCH-VOID] PASS: real void boundary, one settlement, same-tick ordering, shield bypass, assists, 199/200/201, isolate nonparticipants and training");
        } finally {
            for (var p : players) {
                server.getPlayerList().getPlayersByUUID().remove(p.getUUID(), p);
                com.myriad.combat.effect.DeathRecaps.forget(p.getUUID());
                AbilityRuntime.clear(p);
                ModShieldSystem.clearFor(p.getUUID());
                p.discard();
            }
            HeroRespawnSystem.restore(waits);
            GameManager.restore(previous, server);
            TrainingMode.setEnabled(training);
            ModState.setEnabled(enabled);
        }
        test.succeed();
    }

    private static ServerPlayer player(GameTestHelper test, List<ServerPlayer> players, String role) {
        var p = (ServerPlayer) test.makeMockServerPlayer(GameType.SURVIVAL);
        players.add(p);
        var connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        p.connection = new ServerGamePacketListenerImpl(test.getLevel().getServer(), connection, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {}
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        PlayerDataProvider.get(p).setCharacterId(role);
        p.setHealth(p.getMaxHealth());
        return p;
    }

    private static void damage(ServerPlayer owner, ServerPlayer target, float amount) {
        target.damageCooldownTime = 0;
        DamageCalc.dealUncriticalSkillDamage(owner, target, amount, DamageCalc.Kind.TRUE, 2);
    }

    private static void drop(ServerPlayer player) {
        player.setPos(player.getX(), player.level().getMinY() - 65, player.getZ());
        player.checkBelowWorld();
    }
}
