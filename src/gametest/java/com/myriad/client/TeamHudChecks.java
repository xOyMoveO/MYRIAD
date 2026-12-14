package com.myriad.client;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.client.hud.CombatHudLayout;
import com.myriad.client.hud.CombatHudLayout.Bounds;
import com.myriad.client.hud.HudGeometry;
import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.hud.HudLayoutConfig.State;
import com.myriad.client.overlay.CombatChatLayout;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.BattleSnapshots;
import com.myriad.network.payload.EnemyHealthPayload.Resource;
import com.myriad.network.payload.TeamStatusPayload;
import com.myriad.network.payload.TeamStatusPayload.UltState;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** Verifies ally-only TeamStatusPayload sync, self-exclusion, ultimate states, dedup, HUD bounds and chat clearance. */
public final class TeamHudChecks {
    private record Receiver(ServerPlayer player, List<TeamStatusPayload> payloads) {}

    private TeamHudChecks() {}

    @SuppressWarnings("unchecked")
    public static void run(GameTestHelper h) {
        var server = h.getLevel().getServer();
        boolean prevMod = ModState.isEnabled();
        boolean prevTraining = TrainingMode.isEnabled();
        var prevManager = GameManager.get();
        var receivers = new ArrayList<Receiver>();

        try {
            ModState.setEnabled(true);
            TrainingMode.setEnabled(false);
            GameManager.create();
            var manager = GameManager.get();
            manager.setServer(server);

            var origin = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(4, 2, 4)));
            var allyA = receiver(h, "TeamAlpha", origin);
            var allyB = receiver(h, "TeamBeta", origin.add(2, 0, 0));
            var allyC = receiver(h, "TeamGamma", origin.add(4, 0, 0));
            var enemy = receiver(h, "TeamEnemy", origin.add(6, 0, 0));
            receivers.addAll(List.of(allyA, allyB, allyC, enemy));

            var dataA = PlayerDataProvider.get(allyA.player);
            var dataB = PlayerDataProvider.get(allyB.player);
            var dataC = PlayerDataProvider.get(allyC.player);
            var dataE = PlayerDataProvider.get(enemy.player);

            dataA.setCharacterId("tianxing");
            dataA.setFaction(Faction.GUARDIAN);
            dataA.setLevel(10);

            dataB.setCharacterId("yunsheng");
            dataB.setFaction(Faction.GUARDIAN);
            dataB.setLevel(9);
            dataB.setModMaxHealth(1800F);
            allyB.player.setHealth(1200F);
            var maxManaAttr = allyB.player.getAttribute(ModAttributes.MAX_MANA);
            if (maxManaAttr != null) maxManaAttr.setBaseValue(600.0);
            dataB.setMana(420F);
            ModShieldSystem.grant(allyB.player, "test_shield", 250F, 100);

            dataC.setCharacterId("fenjue");
            dataC.setFaction(Faction.GUARDIAN);
            dataC.setLevel(8);
            dataC.setModMaxHealth(2200F);
            allyC.player.setHealth(500F);
            FurnaceHeat.addHeat(allyC.player, 75);

            dataE.setCharacterId("shuo");
            dataE.setFaction(Faction.DESTRUCTION);
            dataE.setLevel(10);

            setField(manager, "phase", GameManager.Phase.PLAYING);
            var factions = (Map<UUID, Faction>) getField(manager, "factions");
            factions.clear();
            factions.put(allyA.player.getUUID(), Faction.GUARDIAN);
            factions.put(allyB.player.getUUID(), Faction.GUARDIAN);
            factions.put(allyC.player.getUUID(), Faction.GUARDIAN);
            factions.put(enemy.player.getUUID(), Faction.DESTRUCTION);

            // 1. Ally-only + excludes self + player name + resource types + wire codec
            TeamStatusPayload.sync(server);
            h.assertTrue(allyA.payloads.size() == 1, "AllyA must receive initial TeamStatusPayload");
            var snapA = allyA.payloads.getLast();
            h.assertTrue(snapA.members().size() == 2,
                    "AllyA must see exactly 2 teammates (excluding self and enemy), got " + snapA.members().size());
            h.assertTrue(snapA.members().stream().noneMatch(m -> m.id().equals(allyA.player.getUUID())),
                    "TeamStatusPayload must never include self");
            h.assertTrue(snapA.members().stream().noneMatch(m -> m.id().equals(enemy.player.getUUID())),
                    "TeamStatusPayload must never leak enemy faction players");

            var betaRow = snapA.members().stream().filter(m -> m.id().equals(allyB.player.getUUID())).findFirst().orElseThrow();
            h.assertTrue(betaRow.name().equals("TeamBeta")
                            && betaRow.characterId().equals("yunsheng")
                            && betaRow.level() == 9
                            && betaRow.resource() == Resource.MANA
                            && Math.round(betaRow.resourceValue()) == 420
                            && Math.round(betaRow.resourceMax()) == 600
                            && betaRow.shield() > 0F
                            && betaRow.ultState() == UltState.LOCKED,
                    "Unlearned ultimate reports LOCKED with player name, mana, and shield intact");

            var gammaRow = snapA.members().stream().filter(m -> m.id().equals(allyC.player.getUUID())).findFirst().orElseThrow();
            h.assertTrue(gammaRow.name().equals("TeamGamma")
                            && gammaRow.resource() == Resource.HEAT
                            && gammaRow.resourceValue() >= 70F
                            && gammaRow.resourceMax() == 100F,
                    "Fenjue teammate reports HEAT resource on 0..100 scale");

            // Enemy has 0 teammates -> empty list (no leakage)
            h.assertTrue(enemy.payloads.size() == 1 && enemy.payloads.getLast().members().isEmpty(),
                    "Solo player on Destruction must receive an empty teammate list");

            // 2. Ultimate state transitions: READY -> NO_MANA -> COOLDOWN -> ACTIVE
            var ultB = FirstGroupSkills.node("yunsheng", 6);
            dataB.setSkillLevel(ultB.getId(), 1);
            allyA.payloads.clear();
            allyA.player.tickCount = 10;
            TeamStatusPayload.sync(server);
            h.assertTrue(allyA.payloads.size() == 1, "Ultimate unlock must flush immediately");
            betaRow = allyA.payloads.getLast().members().stream()
                    .filter(m -> m.id().equals(allyB.player.getUUID())).findFirst().orElseThrow();
            h.assertTrue(betaRow.ultState() == UltState.READY && betaRow.ultimateSkillId().equals(ultB.getId()),
                    "Learned ultimate with full mana and 0 CD must report READY with branch skill ID");

            // Dedup when idle
            allyA.payloads.clear();
            allyA.player.tickCount = 11;
            TeamStatusPayload.sync(server);
            h.assertTrue(allyA.payloads.isEmpty(), "Idle unchanged team state must be deduplicated");

            // NO_MANA
            dataB.setMana(0F);
            allyA.payloads.clear();
            allyA.player.tickCount = 12;
            TeamStatusPayload.sync(server);
            betaRow = allyA.payloads.getLast().members().stream()
                    .filter(m -> m.id().equals(allyB.player.getUUID())).findFirst().orElseThrow();
            h.assertTrue(betaRow.ultState() == UltState.NO_MANA,
                    "Learned ultimate with 0 mana and 0 CD must report NO_MANA");

            // COOLDOWN overrides NO_MANA
            dataB.setCooldown(ultB.getId(), 240);
            allyA.payloads.clear();
            allyA.player.tickCount = 13;
            TeamStatusPayload.sync(server);
            betaRow = allyA.payloads.getLast().members().stream()
                    .filter(m -> m.id().equals(allyB.player.getUUID())).findFirst().orElseThrow();
            h.assertTrue(betaRow.ultState() == UltState.COOLDOWN && betaRow.ultCooldownTicks() == 240,
                    "Active cooldown must take priority over NO_MANA and report remaining ticks");

            // ACTIVE recast window overrides COOLDOWN
            dataB.setBuff(ultB.getId() + "_recast", 60);
            allyA.payloads.clear();
            allyA.player.tickCount = 14;
            TeamStatusPayload.sync(server);
            betaRow = allyA.payloads.getLast().members().stream()
                    .filter(m -> m.id().equals(allyB.player.getUUID())).findFirst().orElseThrow();
            h.assertTrue(betaRow.ultState() == UltState.ACTIVE && betaRow.ultActiveTicks() == 60,
                    "Active recast window must report ACTIVE with remaining ticks");

            // 3. HUD geometry bounds & CombatChatLayout clearance
            for (float pos : new float[]{0F, 1F}) {
                for (float scale : new float[]{0.5F, 1F, 2F}) {
                    var box = HudGeometry.at(Element.TEAM, new State(pos, pos, scale, true), 427, 240);
                    h.assertTrue(box.x() >= 0 && box.y() >= 0 && box.x() + box.w() <= 427 && box.y() + box.h() <= 240,
                            "Team HUD scaled bounds stay inside viewport");
                }
            }
            Bounds hotbar = CombatHudLayout.hotbar(960, 540, 29, 24);
            Bounds combatHud = CombatHudLayout.at(960, 540, 0, 1, 1, 0, 0, false, hotbar).bounds();
            Bounds teamBox = new Bounds(6, 37, 148, 121);
            var chat = CombatChatLayout.create(960, 540, combatHud, hotbar, null, teamBox,
                    false, false, false, 320, 20, 1F, 9);
            h.assertTrue(chat != null && chat.top() >= teamBox.bottom() + 6,
                    "CombatChatLayout clears the top-left team panel when vertical space allows");

            System.out.println("[MYRIAD-TEAM-HUD] PASS: ally-only sync, self-exclusion, Fenjue heat, 5 ult states, dedup, geometry and chat clearance");
            h.succeed();
        } finally {
            for (var r : receivers) {
                if (TrainingGround.isTraining(r.player)) {
                    TrainingGround.leave(r.player);
                }
                r.player.level().players().remove(r.player);
                server.getPlayerList().getPlayers().remove(r.player);
                server.getPlayerList().getPlayersByUUID().remove(r.player.getUUID());
                r.player.remove(Entity.RemovalReason.DISCARDED);
            }
            setStaticField(GameManager.class, "instance", prevManager);
            ModState.setEnabled(prevMod);
            TrainingMode.setEnabled(prevTraining);
        }
    }

    private static Receiver receiver(GameTestHelper h, String name, Vec3 pos) {
        var payloads = new ArrayList<TeamStatusPayload>();
        var server = h.getLevel().getServer();
        var player = new ServerPlayer(server, server.overworld(),
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), name),
                net.minecraft.server.level.ClientInformation.createDefault());
        var connection = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(connection);
        player.connection = new net.minecraft.server.network.ServerGamePacketListenerImpl(server, connection, player,
                net.minecraft.server.network.CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
            @Override
            public void send(net.minecraft.network.protocol.Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket custom) {
                    var buffer = new net.minecraft.network.RegistryFriendlyByteBuf(
                            io.netty.buffer.Unpooled.buffer(), h.getLevel().registryAccess());
                    try {
                        ClientboundCustomPayloadPacket.GAMEPLAY_STREAM_CODEC.encode(buffer, custom);
                        CustomPacketPayload decoded = ClientboundCustomPayloadPacket.GAMEPLAY_STREAM_CODEC.decode(buffer).payload();
                        h.assertTrue(!buffer.isReadable(), "TeamStatusPayload wire codec must consume all bytes");
                        if (decoded instanceof TeamStatusPayload team) {
                            payloads.add(team);
                        }
                    } finally {
                        buffer.release();
                    }
                }
            }
        };
        player.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
        player.setPos(pos);
        player.setNoGravity(true);
        server.overworld().addNewPlayer(player);
        server.getPlayerList().getPlayers().add(player);
        server.getPlayerList().getPlayersByUUID().put(player.getUUID(), player);
        return new Receiver(player, payloads);
    }

    private static Object getField(Object target, String name) {
        try {
            var field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void setField(Object target, String name, Object value) {
        try {
            var field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void setStaticField(Class<?> owner, String name, Object value) {
        try {
            var field = owner.getDeclaredField(name);
            field.setAccessible(true);
            field.set(null, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
