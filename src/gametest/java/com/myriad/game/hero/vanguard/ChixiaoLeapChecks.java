package com.myriad.game.hero.vanguard;

import com.myriad.game.lane.CombatChunks;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.chixiao.UnreturningLeapSkill;
import com.myriad.network.payload.LeapStepPayload;
import com.myriad.player.PlayerDataProvider;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

public final class ChixiaoLeapChecks {
    public static void run(GameTestHelper test) {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        var actors = new ArrayList<Fixture>();
        var skill = FirstGroupSkills.node("chixiao", 6);
        for (int i = 0; i < 3; i++) {
            var fixture = create(test, i);
            actors.add(fixture);
            var player = fixture.player();
            if (i == 0) {
                BlockPos roof = BlockPos.containing(fixture.origin().add(0, 2, 6));
                test.getLevel().setBlockAndUpdate(roof, Blocks.STONE.defaultBlockState());
                SkillSystem.cast(player, skill.slot());
                AbilityRuntime.confirm(player);
                test.assertTrue(!AbilityRuntime.moving(player) && PlayerDataProvider.get(player).getCooldown(skill.getId()) == 0,
                        "A low ceiling rejects confirmation");
                test.getLevel().setBlockAndUpdate(roof, Blocks.AIR.defaultBlockState());
            } else {
                SkillSystem.cast(player, skill.slot());
            }
            AbilityRuntime.confirm(player);
            test.assertTrue(AbilityRuntime.moving(player), "Real selected Chixiao ultimate starts a leap");
        }

        for (int i = 1; i <= 20; i++) {
            int tick = i;
            test.runAfterDelay(i, () -> {
                for (var fixture : actors) {
                    var player = fixture.player();
                    if (tick == 5 && fixture.index() == 1) PlayerDataProvider.get(player).setBuff("g1_stun", 20);
                    if (tick == 5 && fixture.index() == 2) {
                        var block = BlockPos.containing(player.position().add(0, 1, 1.4));
                        test.getLevel().setBlockAndUpdate(block, Blocks.STONE.defaultBlockState());
                    }
                    Vec3 before = player.position();
                    if (fixture.index() != 1 || tick % 3 == 0)
                        player.connection.handleMovePlayer(new ServerboundMovePlayerPacket.Pos(
                                fixture.origin().x, fixture.origin().y, fixture.origin().z, false, false));
                    player.connection.handleClientTickEnd(net.minecraft.network.protocol.game.ServerboundClientTickEndPacket.INSTANCE);
                    player.connection.tick();
                    if (fixture.index() == 0 && tick <= UnreturningLeapSkill.LEAP_TICKS) {
                        Vec3 expected = AbilityTargeting.arcPoint(fixture.origin(), fixture.target(), UnreturningLeapSkill.HEIGHT,
                                tick / (double) UnreturningLeapSkill.LEAP_TICKS);
                        test.assertTrue(player.position().distanceToSqr(expected) < 1E-6
                                && player.position().z > before.z, "Each connection tick advances along exactly one server arc step");
                    }
                    if (tick == 20) {
                        long endings = fixture.samples().stream().filter(LeapStepPayload::finished).count();
                        test.assertTrue(endings == 1 && fixture.samples().getLast().position().distanceToSqr(player.position()) < 1E-6,
                                "The real stop is sent exactly once and stale movement cannot pull back the body");
                        test.assertTrue(fixture.index() == 0 ? player.position().distanceToSqr(fixture.target()) < 1E-6
                                : player.position().distanceToSqr(fixture.target()) > 1,
                                "Clear flight reaches the chosen point, while stun and a new obstacle cancel early");
                        int token = fixture.samples().getLast().token();
                        AbilityRuntime.acknowledgeLeapStop(player, token - 1, true);
                        test.assertTrue(AbilityRuntime.ownsLeapPosition(player), "A stale acknowledgement cannot release the stop");
                        AbilityRuntime.acknowledgeLeapStop(player, token, true);
                        test.assertTrue(!AbilityRuntime.ownsLeapPosition(player), "The matching stop acknowledgement returns walking input");
                        AbilityRuntime.clear(player);
                        player.discard();
                    }
                }
                if (tick == 20) {
                    System.out.println("MYRIAD_LEAP_TRACE " + new com.google.gson.Gson().toJson(
                            java.util.Map.of("role", "chixiao", "server", actors.getFirst().samples())));
                    System.out.println("[MYRIAD-CHIXIAO-LEAP] PASS: 14 authoritative steps, full range, stale input, low ceiling, stun and moving into a new obstacle");
                    test.succeed();
                }
            });
        }
    }

    private record Fixture(int index, ServerPlayer player, Vec3 origin, Vec3 target, List<LeapStepPayload> samples) {}

    private static Fixture create(GameTestHelper test, int index) {
        BlockPos floor = test.absolutePos(new BlockPos(8, 228 + index * 12, -6));
        CombatChunks.prepare(test.getLevel(), floor);
        CombatChunks.prepare(test.getLevel(), floor.south(12));
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 14; z++)
            test.getLevel().setBlockAndUpdate(floor.offset(x, 0, z), Blocks.STONE.defaultBlockState());
        Vec3 origin = Vec3.atBottomCenterOf(floor.above());
        var player = (ServerPlayer) test.makeMockServerPlayer(GameType.SURVIVAL);
        var samples = new ArrayList<LeapStepPayload>();
        var connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        player.connection = new ServerGamePacketListenerImpl(test.getLevel().getServer(), connection, player,
                CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket custom
                        && custom.payload() instanceof LeapStepPayload step) samples.add(step);
            }
        };
        player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        player.setPos(origin);
        player.setNoGravity(true);
        player.setYRot(0);
        player.setXRot(0);
        var data = PlayerDataProvider.get(player);
        data.setFaction(Faction.GUARDIAN);
        data.setCharacterId("chixiao");
        data.setLevel(20);
        data.setMana(1000);
        data.setSkillLevel(FirstGroupSkills.node("chixiao", 6).getId(), 1);
        return new Fixture(index, player, origin, origin.add(0, .025, 12), samples);
    }
}
