package com.myriad.game.duel;

import com.mojang.authlib.GameProfile;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.huzuo.TwinControls;
import com.myriad.character.skills.huzuo.TwinState;
import com.myriad.character.skills.qingluo.BorrowedLife;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.registry.ModAttributes;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.DeathEventSystem;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ModEntityTracker;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.DuelActionPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.phys.Vec3;

/** T06–T11. Synchronous synthetic duel, isolated from server tick listeners and any distribution world. */
public final class DuelCombatChecks {
    private final Map<UUID,DuelView> views = new HashMap<>();
    private final List<ServerPlayer> players = new ArrayList<>();
    private final List<EmbeddedChannel> channels = new ArrayList<>();
    private final List<Entity> objects = new ArrayList<>();
    private final List<BlockPos> support = new ArrayList<>();

    private DuelCombatChecks() {}

    public static void run(GameTestHelper test) {
        var server = test.getLevel().getServer();
        var clock = (ServerLevelData)server.overworld().getLevelData();
        var previous = GameManager.snapshot();
        long time = clock.getGameTime();
        boolean enabled = ModState.isEnabled(), training = TrainingMode.isEnabled();
        var fixture = new DuelCombatChecks();
        test.assertTrue(!Duels.active(), "Combat fixture needs the match slot");
        try {
            ModState.setEnabled(true);
            TrainingMode.setEnabled(false);
            fixture.exposure(test);
            fixture.fight(test, server, clock);
            ModState.setEnabled(false);
            Duels.abort(server);
            ModState.setEnabled(true);
            fixture.bow(test, server, clock);
        } finally {
            // Vanilla GameTest does not load the custom lobby. Release these test-only seats in place.
            ModState.setEnabled(false);
            Duels.abort(server);
            fixture.cleanup(server);
            clock.setGameTime(time);
            GameManager.restore(previous, server);
            TrainingMode.setEnabled(training);
            ModState.setEnabled(enabled);
        }
    }

    private void exposure(GameTestHelper test) {
        var center = DuelArena.center();
        var boundary = center.add(6, 12, 0);
        var outside = center.add(6.01, 0, 0);
        var exposure = new DuelCombat.Exposure();
        int[] loss = {100,150,200,250,300,300};
        for (int t = 1; t <= 120; t++) {
            float amount = exposure.step(outside,center,6,2000);
            test.assertTrue(amount == (t % 20 != 0 ? 0 : loss[t/20-1]), "Ring progression at " + t);
        }
        for (int t = 0; t < 19; t++) exposure.step(outside,center,6,2000);
        for (int t = 0; t < 39; t++) {
            test.assertTrue(exposure.step(boundary,center,6,2000) == 0, "Circle boundary is safe at any height");
        }
        test.assertTrue(exposure.step(outside,center,6,2000) == 300, "39 ticks retain partial time and tier");
        for (int t = 0; t < 19; t++) exposure.step(outside,center,6,2000);
        for (int t = 0; t < 40; t++) exposure.step(boundary,center,6,2000);
        for (int t = 1; t <= 20; t++) {
            test.assertTrue(exposure.step(outside,center,6,2000) == (t == 20 ? 100 : 0), "40 ticks reset both");
        }
    }

    private void fight(GameTestHelper test, MinecraftServer server, ServerLevelData clock) {
        var level = server.overworld();
        var center = DuelArena.center();
        for (var base : List.of(center, DuelArena.spawn(true), DuelArena.spawn(false))) {
            for (int x = -3; x <= 3; x++) for (int z = -2; z <= 2; z++) {
                var pos = BlockPos.containing(base).offset(x,-1,z);
                if (!level.isEmptyBlock(pos)) continue;
                support.add(pos);
                level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            }
        }
        var twins = player(server,UUID.randomUUID(),"TwinSeat");
        var healer = player(server,UUID.randomUUID(),"WardSeat");
        var ticket = new DuelLobby.Ticket(twins.getUUID(), healer.getUUID(), null, 0, DuelSeries.token());
        test.assertTrue(Duels.start(server,ticket,false), "Synthetic human duel starts");
        action(twins,"pick:huzuo");
        action(healer,"pick:qingluo");
        action(twins,"lock");
        action(healer,"lock");
        Duels.tick(server);
        action(twins,"ready");
        action(healer,"ready");
        for (int i = 0; i < 61; i++) Duels.tick(server);
        test.assertTrue(Duels.fighting(), "Both locks, two builds and countdown completed");
        twins.setPos(center);
        healer.setPos(center.add(3,0,0));
        var bodies = TwinControls.read(twins);
        test.assertTrue(bodies != null && bodies.partner() != null && DuelCombat.healthRatio(twins) == 1,
                "Two real bodies start at full health");
        var reserve = TwinState.actors(twins).getFirst();
        reserve.setPos(center);
        for (int i = 0; i < 1700; i++) Duels.tick(server);
        test.assertTrue(Duels.radius() == 6, "Final radius on tick 1700");

        float hp = healer.getHealth();
        int gold = PlayerDataProvider.get(healer).getGold();
        healer.setPos(center.add(8,2,0));
        healer.getAbilities().invulnerable = true;
        ModShieldSystem.grant(healer,"ring_fixture",99,120);
        reserve.setPos(center.add(8,0,0));
        for (int i = 0; i < 20; i++) Duels.tick(server);
        test.assertTrue(Math.abs(healer.getHealth() - hp * .95) < .01 && ModShieldSystem.value(healer) == 99
                && Math.abs(DuelCombat.healthRatio(twins) - .975) < .0001, "HP loss ignores shields and tests each body separately");
        test.assertTrue(DuelReport.Stats.capture(healer,"").taken() == 0
                && DuelReport.Stats.capture(twins,"").dealt() == 0, "No hero damage credit for ring loss");
        BorrowedLife.apply(healer,healer);
        healer.setHealth(1);
        reserve.setPos(center);
        for (int i = 0; i < 20; i++) Duels.tick(server);
        test.assertTrue(BorrowedLife.isOverdraft(healer) && Duels.fighting() && healer.getHealth() == 1,
                "Ring lethal hit enters overdraft");
        healer.getAbilities().invulnerable = false;
        healer.setPos(center.add(3,0,0));
        bodies.loseHealth(twins.getMaxHealth());
        Duels.tick(server);
        test.assertTrue(bodies.solo() && DuelCombat.healthRatio(twins) == .5 && !HeroRespawnSystem.isWaiting(twins),
                "First fall counts the missing body as zero without a normal death");
        var arrow = EntityTypes.ARROW.create(level, EntitySpawnReason.MOB_SUMMONED);
        var marker = EntityTypes.ITEM_DISPLAY.create(level, EntitySpawnReason.MOB_SUMMONED);
        objects.add(arrow);
        objects.add(marker);
        arrow.setPos(center.add(0,4,1));
        arrow.setOwner(healer);
        arrow.setDeltaMovement(.5,0,0);
        level.addFreshEntity(arrow);
        marker.setPos(center.add(32,1,0));
        level.addFreshEntity(ModEntityTracker.markGenerated(marker));
        var unrelated = EntityTypes.ITEM_DISPLAY.create(level, EntitySpawnReason.MOB_SUMMONED);
        var owned = EntityTypes.ITEM_DISPLAY.create(level, EntitySpawnReason.MOB_SUMMONED);
        objects.add(unrelated);
        objects.add(owned);
        unrelated.setPos(center);
        owned.setPos(center);
        level.addFreshEntity(ModEntityTracker.markGenerated(unrelated));
        level.addFreshEntity(ModEntityTracker.markGenerated(owned,healer.getUUID()));
        var before = arrow.position();
        var cast = AbilityRuntime.context(healer,FirstGroupSkills.node("qingluo",2));
        int[] hits = {0, 0};
        cast.later(2,false,() -> hits[0]++);
        var shot = cast.actionProjectileAlong(new Vec3(-1,0,0),8,.5,.14,false,false,
                (target, returning) -> { if (target == twins) hits[1]++; });
        clock.setGameTime(clock.getGameTime()+1);
        AbilityRuntime.tick(healer);
        var contactPoint = AbilityRuntime.trackedProjectiles(level).stream()
                .filter(flight -> flight.flightId().equals(shot)).findFirst().orElseThrow().position();
        long combatTime = DuelClock.now(twins);
        int elapsed = Duels.elapsed();
        test.assertTrue(Duels.disconnect(healer), "Active seat pauses");
        detach(server,healer);
        for (int i = 0; i < 90; i++) {
            DuelClock.startTick(server);
            clock.setGameTime(clock.getGameTime()+1);
            level.tickNonPassenger(arrow);
            AbilityRuntime.cleanup();
            Duels.tick(server);
        }
        test.assertTrue(Duels.elapsed() == elapsed && DuelClock.now(twins) == combatTime
                && DuelClock.now(marker) == clock.getGameTime() && arrow.position().equals(before)
                && BorrowedLife.isOverdraft(healer) && ModShieldSystem.value(twins) > 0 && hits[0] == 0 && hits[1] == 0
                && AbilityRuntime.trackedProjectiles(level).stream().anyMatch(flight ->
                        flight.flightId().equals(shot) && flight.position().equals(contactPoint)),
                "Only duel deadlines, queued casts and projectiles freeze");
        var replacement = player(server,healer.getUUID(),"WardSeat");
        test.assertTrue(Duels.reconnect(replacement), "New entity resumes the same seat");
        for (int i = 0; i < 60; i++) {
            DuelClock.startTick(server);
            clock.setGameTime(clock.getGameTime()+1);
            Duels.tick(server);
        }
        test.assertTrue(hits[0] == 0 && hits[1] == 0 && Duels.fighting()
                && Duels.elapsed() == elapsed && cast.player == replacement
                && BorrowedLife.isOverdraft(replacement), "Resume countdown preserved cast owner and ward");
        level.tickNonPassenger(arrow);
        test.assertTrue(!arrow.position().equals(before), "Arrow moves again on resume");
        replacement.setHealth(replacement.getMaxHealth() * .25f);
        for (int i = 1; i <= 40; i++) {
            clock.setGameTime(clock.getGameTime()+1);
            if (i <= 8) AbilityRuntime.tick(replacement);
            Duels.tick(server);
        }
        test.assertTrue(hits[1] == 1 && AbilityRuntime.trackedProjectiles(level).stream()
                .noneMatch(flight -> flight.flightId().equals(shot)), "The suspended shot hits its target exactly once");
        test.assertTrue(hits[0] == 1 && !BorrowedLife.isOverdraft(replacement)
                && replacement.getHealth() > replacement.getMaxHealth() * .25f, "One delayed release and ward recovery");
        test.assertTrue(!bodies.solo() && Math.abs(bodies.reserve() - .45) < .0001, "Forty uninterrupted ticks rescue the mask");
        twins.setHealth(0);
        DeathEventSystem.onLivingDeath(twins,twins.damageSources().playerAttack(replacement));
        Duels.tick(server);
        test.assertTrue(!Duels.fighting() && views.get(replacement.getUUID()).self().score() == 1
                && !HeroRespawnSystem.isWaiting(twins) && PlayerDataProvider.get(replacement).getGold() == gold,
                "A second fall in fatigue awards the round without respawn or bounty");
        for (int i = 0; i < 60; i++) Duels.tick(server);
        test.assertTrue(arrow.isRemoved() && owned.isRemoved() && !marker.isRemoved()
                && !unrelated.isRemoved() && TwinControls.read(twins) == null
                && ModShieldSystem.value(twins) == 0, "Next preparation clears only this bout's objects and effects");

        // The first lethal hit and the final pair of deaths exercise the production callbacks.
        action(twins,"ready");
        action(replacement,"ready");
        for (int i = 0; i < 61; i++) Duels.tick(server);
        test.assertTrue(Duels.fighting(), "Round two starts after the gate exchange");
        int beforeGold = PlayerDataProvider.get(replacement).getGold();
        twins.setHealth(0);
        DeathEventSystem.onLivingDeath(twins,twins.damageSources().playerAttack(replacement));
        Duels.tick(server);
        var survivor = TwinControls.read(twins);
        test.assertTrue(survivor.solo() && survivor.wei() && Duels.fighting()
                && PlayerDataProvider.get(replacement).getGold() == beforeGold, "Forced swap without advance bounty");
        twins.setPos(center);
        clock.setGameTime(clock.getGameTime() + 240);
        BorrowedLife.apply(replacement,replacement);
        replacement.setHealth(0);
        DeathEventSystem.onLivingDeath(replacement,replacement.damageSources().generic());
        for (int i = 0; i < 59; i++) {
            clock.setGameTime(clock.getGameTime()+1);
            BorrowedLife.tick(replacement);
            Duels.tick(server);
        }
        test.assertTrue(Duels.fighting() && survivor.solo() && BorrowedLife.isOverdraft(replacement),
                "One active tick remains on both ultimatums");
        clock.setGameTime(clock.getGameTime()+1);
        BorrowedLife.tick(replacement);
        Duels.tick(server);
        var result = views.get(replacement.getUUID());
        test.assertTrue(!Duels.fighting() && result.status().equals("draw") && result.self().score() == 1
                && !HeroRespawnSystem.isWaiting(twins) && !HeroRespawnSystem.isWaiting(replacement),
                "Expired overdraft and expired solo on one tick draw without a respawn or added score");
    }

    private void bow(GameTestHelper test, MinecraftServer server, ServerLevelData clock) {
        var archer = player(server, UUID.randomUUID(), "DuskSeat");
        var enemy = player(server, UUID.randomUUID(), "TargetSeat");
        var ticket = new DuelLobby.Ticket(archer.getUUID(), enemy.getUUID(), null, 0, DuelSeries.token());
        test.assertTrue(Duels.start(server, ticket, false), "Bow duel starts");
        action(archer, "pick:luoxia");
        action(enemy, "pick:shuo");
        action(archer, "lock");
        action(enemy, "lock");
        Duels.tick(server);
        action(archer, "ready");
        action(enemy, "ready");
        for (int i = 0; i < 61; i++) Duels.tick(server);
        test.assertTrue(Duels.fighting(), "Duel reaches combat");
        archer.setPos(DuelArena.center());
        enemy.setPos(DuelArena.center().add(0, 0, 5));
        archer.setYRot(0);
        archer.setXRot(0);
        archer.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
        double attack = archer.getAttributeValue(ModAttributes.PHYSICAL_ATTACK);
        double coefficient = PlayerDataProvider.get(archer).skillLevel("luoxia_steady_dusk") > 0 ? .62 : .30;
        float hp = enemy.getHealth();
        LuoxiaBow.input(archer, LuoxiaBow.PRESS);
        boolean fired = false;
        for (int i = 0; i < 40 && enemy.getHealth() == hp; i++) {
            clock.setGameTime(clock.getGameTime() + 1);
            LuoxiaBow.tick(archer);
            if (!fired && LuoxiaBow.inSweetSpot(archer)) {
                LuoxiaBow.input(archer, LuoxiaBow.RELEASE);
                fired = true;
            }
            AbilityRuntime.tick(archer);
        }
        double loss = hp - enemy.getHealth();
        float expected = DamageCalc.applyMitigation(archer, enemy, (float)(attack * coefficient * 1.18), DamageCalc.Kind.PHYSICAL);
        test.assertTrue(fired && Math.abs(loss - expected) < .1,
                "Level 15 duel sweet-spot damage " + loss + " for attack " + attack);
    }

    private void action(ServerPlayer player, String action) {
        Duels.handle(player, new DuelActionPayload(views.get(player.getUUID()).revision(), action));
    }

    private ServerPlayer player(MinecraftServer server, UUID id, String name) {
        var profile = new GameProfile(id,name);
        var player = new ServerPlayer(server,server.overworld(),profile,ClientInformation.createDefault());
        var connection = new Connection(PacketFlow.SERVERBOUND);
        channels.add(new EmbeddedChannel(connection));
        player.connection = new ServerGamePacketListenerImpl(server,connection,player,CommonListenerCookie.createInitial(profile,false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof DuelView view)
                    views.put(id,view);
            }
        };
        player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        player.setNoGravity(true);
        players.add(player);
        server.getPlayerList().getPlayers().add(player);
        server.getPlayerList().getPlayersByUUID().put(id,player);
        server.overworld().addNewPlayer(player);
        return player;
    }

    private static void detach(MinecraftServer server, ServerPlayer player) {
        server.getPlayerList().getPlayers().remove(player);
        server.getPlayerList().getPlayersByUUID().remove(player.getUUID(),player);
        server.overworld().removePlayerImmediately(player, Entity.RemovalReason.UNLOADED_WITH_PLAYER);
    }

    private void cleanup(MinecraftServer server) {
        for (var player : players) if (!player.isRemoved()) detach(server,player);
        for (var entity : objects) if (!entity.isRemoved()) entity.discard();
        channels.forEach(EmbeddedChannel::finishAndReleaseAll);
        for (var pos : support) server.overworld().setBlockAndUpdate(pos,Blocks.AIR.defaultBlockState());
    }
}
