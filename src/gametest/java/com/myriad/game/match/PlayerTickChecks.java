package com.myriad.game.match;

import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.network.NetworkSetup;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/** 经玩家 tick 入口验证复活等待提前返回、冷却/增益/回复节奏与常规路径末尾 HUD 同步。 */
public final class PlayerTickChecks {
    private static final Identifier AZURE_HORN_MODIFIER = Identifier.parse("myriad:buff_azure_horn_attack");

    private record Receiver(ServerPlayer player, List<NetworkSetup.PlayerDataPayload> payloads) {}

    private PlayerTickChecks() {}

    public static void run(GameTestHelper h) {
        var server = h.getLevel().getServer();
        boolean prevMod = ModState.isEnabled();
        boolean prevTraining = TrainingMode.isEnabled();
        var prevManager = GameManager.get();
        Receiver receiver = null;

        try {
            ModState.setEnabled(true);
            TrainingMode.setEnabled(true);
            GameManager.create();
            GameManager.get().setServer(server);

            var origin = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(4, 2, 4)));
            receiver = createReceiver(h, "TickTester", origin);
            var player = receiver.player;
            var data = PlayerDataProvider.get(player);
            data.setCharacterId("luoxia");
            data.setFaction(Faction.GUARDIAN);
            data.setLastCombatGameTime(-1000L);
            var qSkill = FirstGroupSkills.resolve(CharacterType.LUOXIA, CharacterType.SLOT_Q, data.getSkillLevels());
            h.assertTrue(qSkill != null, "Luoxia slot Q skill must resolve");
            String qSkillId = qSkill.getId();

            // 1. 复活等待分支：进入等待后调用现有玩家 tick 入口，验证提前返回且已同步 HUD
            HeroRespawnSystem.begin(player);
            h.assertTrue(HeroRespawnSystem.isWaiting(player), "Player should enter respawn waiting");
            long now = player.level().getGameTime();
            data.setCooldown(qSkillId, 40);
            data.setBuff("tick_probe", 30);
            data.setMana(10f);
            data.setAzureHornUntil(now + 80);
            player.getInventory().setItem(0, ItemStack.EMPTY);
            receiver.payloads.clear();

            player.tickCount = 20;
            PlayerDataProvider.onPlayerTick(player);

            h.assertTrue(HeroRespawnSystem.isWaiting(player),
                    "Respawn waiting should remain active during countdown");
            h.assertTrue(data.getCooldown(qSkillId) == 39,
                    "HeroRespawnSystem.tick advances cooldowns during respawn waiting");
            h.assertTrue(data.getBuff("tick_probe") == 30,
                    "Early return during respawn waiting must skip regular data.tickBuffs()");
            h.assertTrue(Math.abs(data.getMana() - 10f) < 0.001f,
                    "Early return during respawn waiting must skip 20-tick mana regeneration");
            h.assertTrue(player.getInventory().getItem(0).isEmpty(),
                    "Early return during respawn waiting must skip regular weapon lock");
            var physAttr = player.getAttribute(ModAttributes.PHYSICAL_ATTACK);
            h.assertTrue(physAttr != null && !physAttr.hasModifier(AZURE_HORN_MODIFIER),
                    "Early return during respawn waiting must skip applyBossBuffs");
            h.assertTrue(!receiver.payloads.isEmpty(),
                    "Respawn waiting tick must still emit a HUD sync");

            // 2. 常规路径非 20 刻：冷却/增益逐刻递减、boss 增益生效、非 20 刻不回蓝，且末尾 HUD 看到推进后状态
            HeroRespawnSystem.reset(server, List.of(player.getUUID()));
            h.assertTrue(!HeroRespawnSystem.isWaiting(player), "Player should leave respawn waiting after reset");
            data.setCooldown(qSkillId, 10);
            data.setBuff("tick_probe", 12);
            data.setMana(20f);
            data.setAzureHornUntil(player.level().getGameTime() + 60);
            player.getInventory().setItem(0, ItemStack.EMPTY);
            receiver.payloads.clear();

            player.tickCount = 1;
            PlayerDataProvider.onPlayerTick(player);

            h.assertTrue(data.getCooldown(qSkillId) == 9,
                    "Regular tick must decrement cooldowns by 1 (got " + data.getCooldown(qSkillId) + ")");
            h.assertTrue(data.getBuff("tick_probe") == 11,
                    "Regular tick must decrement buffs by 1 (got " + data.getBuff("tick_probe") + ")");
            h.assertTrue(Math.abs(data.getMana() - 20f) < 0.001f,
                    "Non-20th tick must not trigger 20-tick mana regeneration");
            h.assertTrue(physAttr != null && physAttr.hasModifier(AZURE_HORN_MODIFIER),
                    "Regular tick must apply boss buff attribute modifiers");
            h.assertTrue(PlayerDataProvider.isInitialWeapon(player.getInventory().getItem(0)),
                    "Regular tick must restore locked initial weapon in slot 0");
            h.assertTrue(!receiver.payloads.isEmpty(),
                    "Regular tick with changed state must sync HUD at end of tick");
            var hudAfterTick1 = receiver.payloads.getLast();
            h.assertTrue(hudAfterTick1.cdQ() == 9,
                    "HUD sync must observe post-tick cooldown (expected 9, got " + hudAfterTick1.cdQ() + ")");
            h.assertTrue(Integer.valueOf(11).equals(hudAfterTick1.buffs().get("tick_probe")),
                    "HUD sync must observe post-tick buff duration");
            h.assertTrue(hudAfterTick1.buffs().getOrDefault("azure_horn", 0) > 0,
                    "HUD sync must observe boss buff applied during the tick");

            // 3. 常规路径 20 刻与回复脉冲：法力按每 20 刻回复，脱战生命回复按脉冲间隔结算，且 HUD 反映更新值
            double manaRegen = player.getAttributeValue(ModAttributes.MANA_REGEN);
            double maxMana = player.getAttributeValue(ModAttributes.MAX_MANA);
            float expectedMana = (float) Math.min(maxMana, 20.0 + manaRegen);
            receiver.payloads.clear();

            player.tickCount = 20;
            PlayerDataProvider.onPlayerTick(player);

            h.assertTrue(Math.abs(data.getMana() - expectedMana) < 0.01f,
                    "20th tick must apply MANA_REGEN (expected " + expectedMana + ", got " + data.getMana() + ")");
            h.assertTrue(!receiver.payloads.isEmpty()
                            && Math.abs(receiver.payloads.getLast().mana() - expectedMana) < 0.01f,
                    "HUD sync at end of 20th tick must reflect regenerated mana");

            // 脱战生命回复整数脉冲（固定 >= 1/5s 时每 100 刻结算）
            var hpRegenAttr = player.getAttribute(ModAttributes.HEALTH_REGEN);
            h.assertTrue(hpRegenAttr != null, "HEALTH_REGEN attribute must exist");
            double prevHpRegenBase = hpRegenAttr.getBaseValue();
            try {
                hpRegenAttr.setBaseValue(2.0);
                float injured = Math.max(1f, player.getMaxHealth() - 25f);
                player.setHealth(injured);
                int expectedPulse = PlayerDataProvider.healthRegenPulseAmount(2.0);
                receiver.payloads.clear();

                player.tickCount = 100;
                PlayerDataProvider.onPlayerTick(player);

                float expectedHp = Math.min(player.getMaxHealth(), injured + expectedPulse);
                h.assertTrue(Math.abs(player.getHealth() - expectedHp) < 0.01f,
                        "100th tick out of combat must apply integer HP regen pulse (expected "
                                + expectedHp + ", got " + player.getHealth() + ")");
                h.assertTrue(!receiver.payloads.isEmpty()
                                && Math.abs(receiver.payloads.getLast().health() - expectedHp) < 0.01f,
                        "HUD sync must reflect regenerated health after pulse");
            } finally {
                hpRegenAttr.setBaseValue(prevHpRegenBase);
            }

            h.succeed();
        } finally {
            if (receiver != null) {
                HeroRespawnSystem.reset(server, List.of(receiver.player.getUUID()));
                server.getPlayerList().getPlayers().remove(receiver.player);
                server.getPlayerList().getPlayersByUUID().remove(receiver.player.getUUID());
                receiver.player.remove(Entity.RemovalReason.DISCARDED);
            }
            ModState.setEnabled(prevMod);
            TrainingMode.setEnabled(prevTraining);
            setStaticField(GameManager.class, "instance", prevManager);
        }
    }

    private static Receiver createReceiver(GameTestHelper h, String name, Vec3 pos) {
        var payloads = new ArrayList<NetworkSetup.PlayerDataPayload>();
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
                        if (decoded instanceof NetworkSetup.PlayerDataPayload hud) {
                            payloads.add(hud);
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
