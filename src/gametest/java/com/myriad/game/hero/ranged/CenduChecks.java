package com.myriad.game.hero.ranged;

import com.myriad.game.arena.JiarenManager;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.client.firstperson.CenduSpearViewChecks;
import com.myriad.character.CharacterType;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.cendu.CenduTideCrests;
import com.myriad.character.skills.cendu.CenduVfx;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import com.myriad.registry.ModItems;
import java.util.ArrayList;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class CenduChecks {
    public static void run(GameTestHelper h) {
        CenduVfxChecks.run(h);
        CenduSpearViewChecks.verify(h);
        var graph = FirstGroupSkills.candidates("cendu");
        h.assertTrue(graph.size() == 8 && FirstGroupGrowth.health("cendu", 20) == 2504
                && FirstGroupGrowth.innateStats(CharacterType.CENDU, 20).physicalAttack() == 312,
                "Cendu has a complete candidate graph and the planned level-20 budget");
        var level = h.getLevel();
        boolean enabled = ModState.isEnabled(), training = TrainingMode.isEnabled();
        boolean mana = TrainingMode.isNoMana(), cooldown = TrainingMode.isNoCooldown();
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        var vfxPackets = new ArrayList<AbilityVfxPayload>();
        var p = mockPlayer(h, vfxPackets::add);
        var origin = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(7, 4, 9)));
        float redirectedYaw = -90, redirectedPitch = -25;
        Vec3 redirectedAim = Vec3.directionFromRotation(redirectedPitch, redirectedYaw);
        for (int x=-4; x<=4; x++) for (int z=-6; z<=8; z++)
            level.setBlockAndUpdate(BlockPos.containing(origin).offset(x,-1,z), Blocks.STONE.defaultBlockState());
        p.setNoGravity(true);
        p.setPos(origin);
        p.setYRot(0);
        p.setXRot(0);
        PlayerDataProvider.chooseCharacter(p, CharacterType.CENDU);
        var data = PlayerDataProvider.get(p);
        h.assertTrue(p.getMainHandItem().is(ModItems.LIANGCHAO_SPEAR.get())
                && Math.abs(p.entityInteractionRange() - 4.2) < .001,
                "Ordinary selection grants the correct spear and 4.2-block reach");

        var desiredTarget = origin.add(0, 0, .7);
        p.setPos(desiredTarget.add(0, 0, -3));
        JiarenManager.create(p);
        p.setPos(origin);
        var target = level.getEntitiesOfClass(Villager.class, new AABB(desiredTarget, desiredTarget.add(0, 2, 0)).inflate(3),
                v -> JiarenManager.isJiaren(v.getUUID())).stream().findFirst().orElseThrow();
        target.setNoGravity(true);
        target.setPos(desiredTarget);
        float life = JiarenManager.hp(target.getUUID());
        float[] before = {life};
        var charger = mockPlayer(h, ignored -> {});
        charger.setNoGravity(true);
        charger.setPos(origin.add(0, 0, 6));
        PlayerDataProvider.chooseCharacter(charger, CharacterType.CHIXIAO);
        for (int idx : new int[]{0, 2, 3}) data.setSkillLevel(graph.get(idx).getId(), 1);
        data.setMana(700);

        boolean[] finished = {false};
        Runnable cleanup = () -> {
            level.players().remove(p);
            AbilityRuntime.clear(p);
            AbilityRuntime.clear(charger);
            level.getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            level.getServer().getPlayerList().getPlayersByUUID().remove(charger.getUUID());
            target.discard();
            TrainingMode.setEnabled(training);
            TrainingMode.setNoMana(mana);
            TrainingMode.setNoCooldown(cooldown);
            ModState.setEnabled(enabled);
        };
        for (int tick = 1; tick <= 165; tick++) {
            final int age = tick;
            h.runAfterDelay(tick, () -> {
                if (finished[0]) return;
                try {
                    if (AbilityRuntime.moving(p) && p.getDeltaMovement().horizontalDistanceSqr() > 0)
                        p.move(MoverType.SELF, p.getDeltaMovement());
                    AbilityRuntime.tick(p);
                    if (AbilityRuntime.moving(charger)) charger.move(MoverType.SELF, charger.getDeltaMovement());
                    AbilityRuntime.tick(charger);
                    if (age == 1) SkillSystem.cast(p, CharacterType.SLOT_W);
                    if (age == 4) {
                        SkillSystem.cast(p, CharacterType.SLOT_Q);
                        SkillSystem.cast(p, CharacterType.SLOT_Q);
                        h.assertTrue(data.getMana() == 665, "Buffering Q during the last two movement ticks pays nothing yet");
                    }
                    if (age == 6)
                        h.assertTrue(Math.abs(p.getZ() - (origin.z - 4)) < .07
                                && !AbilityRuntime.moving(p) && p.getDeltaMovement().horizontalDistanceSqr() < .001
                                && AbilityRuntime.channeling(p), "W stop at "+p.position()+" moving="+AbilityRuntime.moving(p)+" channel="+AbilityRuntime.channeling(p)+" mana="+data.getMana());
                    if (age == 13) {
                        float loss = life - JiarenManager.hp(target.getUUID());
                        int remaining = data.getCooldown(graph.get(3).getId());
                        h.assertTrue(data.getMana() == 630 && loss > 0 && remaining <= 188
                                        && CenduTideCrests.crests(p) == 2,
                                "Buffered Q: mana=" + data.getMana() + ", damage=" + loss + ", W cooldown=" + remaining
                                        + ", crests=" + CenduTideCrests.crests(p));
                        p.setPos(origin);
                        data.setCooldown(graph.get(3).getId(), 0);
                        data.setCooldown(graph.get(2).getId(), 0);
                    }
                    if (age == 18) SkillSystem.cast(p, CharacterType.SLOT_W);
                    if (age == 21) {
                        SkillSystem.cast(p, CharacterType.SLOT_Q);
                        data.setBuff("g1_root", 5);
                    }
                    if (age == 29) {
                        h.assertTrue(data.getMana() == 595 && !AbilityRuntime.channeling(p)
                                        && data.getCooldown(graph.get(2).getId()) == 0,
                                "Interrupting W discards its queued Q without charging it");
                        data.setBuff("g1_root", 0);
                    }
                    if (age == 32) {
                        p.setPos(origin);
                        target.setPos(origin.add(-3, 0, 3.2));
                        before[0] = JiarenManager.hp(target.getUUID());
                        data.setSkillLevel(graph.get(5).getId(), 1);
                        SkillSystem.cast(p, CharacterType.SLOT_E);
                    }
                    if (age == 36) {
                        h.assertTrue(Math.abs(p.getX() - (origin.x - 3)) < .07 && !AbilityRuntime.moving(p),
                                "Sidestep has reached its sideways stop");
                        h.assertTrue(Math.abs(before[0] - JiarenManager.hp(target.getUUID())) < .1,
                                "The thrust must wait for the post-sidestep look direction");
                        target.setPos(p.getEyePosition().add(redirectedAim.scale(3.85)).subtract(0, target.getBbHeight() * .5, 0));
                        p.connection.handleMovePlayer(new ServerboundMovePlayerPacket.Rot(redirectedYaw, redirectedPitch, true, false));
                        h.assertTrue(p.getLookAngle().dot(redirectedAim) > .999, "The server has accepted the player's latest look");
                        level.players().add(p);
                    }
                    if (age == 41) {
                        h.assertTrue(Math.abs(p.getX() - (origin.x - 3)) < .07
                                        && Math.abs(before[0] - JiarenManager.hp(target.getUUID()) - 105) < .1
                                        && CenduTideCrests.crests(p) == 3
                                        && data.getCooldown(graph.get(5).getId()) <= 130,
                                "Sidestep tip hit lands along redirected aim, caps crests at 3, and refunds 30% cooldown");
                        var beams = vfxPackets.stream().filter(packet -> packet.theme() == CenduVfx.THEME
                                && packet.variant() == 5 && packet.kind() == AbilityVfxGeometry.BEAM).toList();
                        h.assertTrue(beams.size() == 1 && Math.abs(beams.getFirst().from().x - p.getX()) < .07
                                        && beams.getFirst().to().subtract(beams.getFirst().from()).normalize().dot(redirectedAim) > .999,
                                "The single thrust beam starts at the stop and follows the same redirected aim");
                        level.players().remove(p);
                        p.setYRot(0);
                        p.setXRot(0);
                    }
                    if (age == 45) {
                        p.setPos(origin);
                        target.setPos(origin.add(0, 0, 4));
                        data.setSkillLevel(graph.get(7).getId(), 1);
                        data.setCooldown(graph.get(2).getId(), 110);
                        before[0] = JiarenManager.hp(target.getUUID());
                        SkillSystem.cast(p, CharacterType.SLOT_R);
                    }
                    if (age == 70) {
                        double travel = p.getZ() - origin.z;
                        double loss = before[0] - JiarenManager.hp(target.getUUID());
                        double defense = target.getAttributeValue(ModAttributes.PHYSICAL_DEFENSE);
                        h.assertTrue(travel > 3 && travel < 3.8
                                        && loss > 175
                                        && CenduTideCrests.crests(p) == 0
                                        && data.getCooldown(graph.get(2).getId()) <= 56
                                        && defense < 44.5,
                                "Empowered Break Tide consumes 3 crests, pierces with armor shred, and refunds 50% Q cd: loss="
                                        + loss + ", qCd=" + data.getCooldown(graph.get(2).getId()) + ", def=" + defense);
                        p.setPos(origin);
                        target.setPos(origin.add(4, 0, 6));
                        data.setSkillLevel(graph.get(5).getId(), 0);
                        data.setSkillLevel(graph.get(4).getId(), 1);
                        data.setCooldown(graph.get(2).getId(), 90);
                        SkillSystem.cast(p, CharacterType.SLOT_E);
                    }
                    if (age == 79) {
                        charger.setPos(origin.add(0, 0, 5));
                        var dash = AbilityRuntime.context(charger, FirstGroupSkills.node("chixiao", 3));
                        dash.actionGroundDash(new Vec3(0, 0, -4), 5, false, false,
                                ignored -> { throw new AssertionError("Intercepted dash must not arrive"); });
                        h.assertTrue(!AbilityRuntime.moving(charger) && !AbilityRuntime.channeling(p)
                                        && Math.abs(charger.getZ() - (origin.z + 5)) < .01
                                        && PlayerDataProvider.get(charger).getBuff("g1_stun") > 0
                                        && CenduTideCrests.crests(p) == 2
                                        && data.getCooldown(graph.get(2).getId()) == 0
                                        && CenduTideCrests.hasTipWindow(p),
                                "Bridge Guard stuns dasher, adds +2 crests, resets Q, and opens Guaranteed Tip window");
                        target.setPos(origin.add(0, 0, 1.8));
                        before[0] = JiarenManager.hp(target.getUUID());
                        SkillSystem.cast(p, CharacterType.SLOT_Q);
                        h.assertTrue(Math.abs(before[0] - JiarenManager.hp(target.getUUID()) - 105) < .1
                                        && CenduTideCrests.crests(p) == 3,
                                "Q in Guaranteed Tip window skips windup, counts as tip at close range, and reaches 3 crests");
                    }
                    if (age == 83) {
                        data.setCooldown(graph.get(2).getId(), 0);
                        target.setPos(origin.add(0, 0, 2.2));
                        before[0] = JiarenManager.hp(target.getUUID());
                        SkillSystem.cast(p, CharacterType.SLOT_Q);
                    }
                    if (age == 90) {
                        double qLoss = before[0] - JiarenManager.hp(target.getUUID());
                        h.assertTrue(qLoss > 106 && CenduTideCrests.crests(p) == 0,
                                "Full-crest Q triggers Tide-Split Wave and consumes crests, qLoss=" + qLoss);
                        data.setSkillLevel(graph.get(7).getId(), 0);
                        data.setSkillLevel(graph.get(6).getId(), 1);
                        data.setMana(700);
                        target.setPos(origin.add(0, 0, 2.2));
                        CenduTideCrests.add(p, 3);
                        before[0] = JiarenManager.hp(target.getUUID());
                        SkillSystem.cast(p, CharacterType.SLOT_R);
                    }
                    if (age == 120) {
                        double dist = target.position().subtract(p.position()).multiply(1, 0, 1).length();
                        h.assertTrue(Math.abs(dist - target.getBbWidth()*.5 - 4.0) < .2
                                        && Math.abs(before[0] - JiarenManager.hp(target.getUUID()) - 166.75) < .1,
                                "Empowered Close Crossing sets swept hero onto the 4.0-block tip line, dist=" + dist);
                        // Verify Brace Shore (P-B) close-range inverse tide and empowered shield (+30%).
                        data.setSkillLevel(graph.get(0).getId(), 0);
                        data.setSkillLevel(graph.get(1).getId(), 1);
                        data.setCooldown(graph.get(2).getId(), 0);
                        data.setMana(700);
                        target.setPos(origin.add(0, 0, 1.5));
                        SkillSystem.cast(p, CharacterType.SLOT_Q);
                    }
                    if (age == 126) {
                        h.assertTrue(ModShieldSystem.value(p) > 50 && CenduTideCrests.crests(p) == 1,
                                "Brace Shore grants shield and +1 Inverse Tide crest on shaft hit: shield="
                                        + ModShieldSystem.value(p) + ", crests=" + CenduTideCrests.crests(p));
                        CenduTideCrests.add(p, 2);
                        data.setCooldown(graph.get(2).getId(), 0);
                        SkillSystem.cast(p, CharacterType.SLOT_Q);
                    }
                    if (age == 133) {
                        h.assertTrue(ModShieldSystem.value(p) >= 67,
                                "Full-crest release refreshes Brace Shore shield with +30% bonus, shield=" + ModShieldSystem.value(p));
                        PlayerDataProvider.chooseCharacter(p, CharacterType.CHIXIAO);
                        h.assertTrue(Math.abs(p.entityInteractionRange() - 3.0) < .001,
                                "Changing roles clears the spear's extended melee range");
                    }
                    if (age == 165) {
                        finished[0] = true;
                        cleanup.run();
                        h.succeed();
                    }
                } catch (Throwable error) {
                    finished[0] = true;
                    cleanup.run();
                    throw error;
                }
            });
        }
    }

    static ServerPlayer mockPlayer(GameTestHelper h, Consumer<AbilityVfxPayload> vfx) {
        return mockPlayer(h, vfx, ignored -> {});
    }

    static ServerPlayer mockPlayer(GameTestHelper h, Consumer<AbilityVfxPayload> vfx,
            Consumer<net.minecraft.network.chat.Component> chat) {
        var level = h.getLevel();
        var player = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        player.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), player,
                CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
            @Override public void send(net.minecraft.network.protocol.Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof AbilityVfxPayload effect) {
                    vfx.accept(effect);
                } else if (packet instanceof net.minecraft.network.protocol.game.ClientboundSystemChatPacket sys) {
                    chat.accept(sys.content());
                }
            }
            @Override public void send(net.minecraft.network.protocol.Packet<?> packet,
                    io.netty.channel.ChannelFutureListener listener) { send(packet); }
        };
        player.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
        level.getServer().getPlayerList().getPlayersByUUID().put(player.getUUID(), player);
        return player;
    }
}
