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
        for (int x=-4; x<=4; x++) for (int z=-6; z<=14; z++)
            level.setBlockAndUpdate(BlockPos.containing(origin).offset(x,-1,z), Blocks.STONE.defaultBlockState());
        p.setNoGravity(true);
        p.setPos(origin);
        p.setYRot(0);
        p.setXRot(0);
        PlayerDataProvider.chooseCharacter(p, CharacterType.CENDU);
        var data = PlayerDataProvider.get(p);
        h.assertTrue(p.getMainHandItem().is(ModItems.LIANGCHAO_SPEAR.get())
                && Math.abs(p.entityInteractionRange() - 7.0) < .001,
                "Ordinary selection grants the correct spear and 7.0-block reach");

        var desiredTarget = origin.add(0, 0, 1.0);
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
        for (int idx : new int[]{0, 2, 3, 5}) data.setSkillLevel(graph.get(idx).getId(), 1);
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
                        SkillSystem.cast(p, CharacterType.SLOT_E);
                        SkillSystem.cast(p, CharacterType.SLOT_E);
                        h.assertTrue(data.getMana() == 665, "Buffering MeasureTide during last movement ticks pays nothing yet");
                    }
                    if (age == 6)
                        h.assertTrue(Math.abs(p.getZ() - (origin.z - 4)) < .07
                                && !AbilityRuntime.moving(p) && p.getDeltaMovement().horizontalDistanceSqr() < .001
                                && AbilityRuntime.channeling(p), "W stop at "+p.position()+" moving="+AbilityRuntime.moving(p)+" channel="+AbilityRuntime.channeling(p)+" mana="+data.getMana());
                    if (age == 13) {
                        float loss = life - JiarenManager.hp(target.getUUID());
                        int remaining = data.getCooldown(graph.get(3).getId());
                        h.assertTrue(data.getMana() == 625 && loss > 0 && remaining <= 188
                                        && CenduTideCrests.crests(p) == 2,
                                "Buffered MeasureTide: mana=" + data.getMana() + ", damage=" + loss + ", W cooldown=" + remaining
                                        + ", crests=" + CenduTideCrests.crests(p));
                        p.setPos(origin);
                        data.setCooldown(graph.get(3).getId(), 0);
                        data.setCooldown(graph.get(5).getId(), 0);
                    }
                    if (age == 18) SkillSystem.cast(p, CharacterType.SLOT_W);
                    if (age == 21) {
                        SkillSystem.cast(p, CharacterType.SLOT_E);
                        data.setBuff("g1_root", 5);
                    }
                    if (age == 29) {
                        h.assertTrue(data.getMana() == 590 && !AbilityRuntime.channeling(p)
                                        && data.getCooldown(graph.get(5).getId()) == 0,
                                "Interrupting W discards its queued MeasureTide without charging it");
                        data.setBuff("g1_root", 0);
                    }
                    if (age == 32) {
                        // Test reworked Q (SidestepThrust): 2 charges, forward 6-block dash, strikes target at PERFECT (5.0m) with KeepDistance!
                        p.setPos(origin);
                        target.setPos(origin.add(0, 0, 11.3)); // after 6m dash -> 5.0m surface distance (PERFECT!)
                        before[0] = JiarenManager.hp(target.getUUID());
                        h.assertTrue(com.myriad.character.skills.cendu.SidestepThrust.charges(p) == 2, "Q starts with 2 charges");
                        SkillSystem.cast(p, CharacterType.SLOT_Q);
                    }
                    if (age == 40) {
                        float lossWithKeep = before[0] - JiarenManager.hp(target.getUUID());
                        // Base 95 * KeepDistance Lv.1 PERFECT (1.10) = 104.5
                        h.assertTrue(Math.abs(p.getZ() - (origin.z + 6.0)) < .08
                                        && Math.abs(lossWithKeep - 104.5) < .2
                                        && com.myriad.character.skills.cendu.SidestepThrust.charges(p) == 1
                                        && CenduTideCrests.crests(p) == 3,
                                "Reworked Q dashes 6 blocks, consumes 1 charge, deals KeepDistance-boosted PERFECT strike: z="
                                        + (p.getZ() - origin.z) + " loss=" + lossWithKeep + " charges="
                                        + com.myriad.character.skills.cendu.SidestepThrust.charges(p));
                        // Verify second consecutive Q cast works while 1 charge remains, and without KeepDistance deals base 95!
                        data.setSkillLevel(graph.get(0).getId(), 0);
                        data.setSkillLevel(graph.get(1).getId(), 1);
                        p.setPos(origin);
                        target.setPos(origin.add(0, 0, 11.3));
                        before[0] = JiarenManager.hp(target.getUUID());
                        SkillSystem.cast(p, CharacterType.SLOT_Q);
                    }
                    if (age == 48) {
                        float lossNoKeep = before[0] - JiarenManager.hp(target.getUUID());
                        h.assertTrue(Math.abs(lossNoKeep - 95.0) < .2
                                        && com.myriad.character.skills.cendu.SidestepThrust.charges(p) == 0,
                                "Second Q cast uses 2nd charge and deals base 95 without KeepDistance: loss=" + lossNoKeep);
                        data.setSkillLevel(graph.get(1).getId(), 0);
                        data.setSkillLevel(graph.get(0).getId(), 1);
                        p.setPos(origin);
                        target.setPos(origin.add(0, 0, 4));
                        data.setSkillLevel(graph.get(7).getId(), 1);
                        data.setCooldown(graph.get(5).getId(), 110);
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
                                        && data.getCooldown(graph.get(5).getId()) <= 56
                                        && defense < 44.5,
                                "Empowered Break Tide consumes 3 crests, pierces with armor shred, and refunds 50% cd: loss="
                                        + loss + ", mtCd=" + data.getCooldown(graph.get(5).getId()) + ", def=" + defense);
                        p.setPos(origin);
                        target.setPos(origin.add(4, 0, 6));
                        data.setSkillLevel(graph.get(5).getId(), 0);
                        data.setSkillLevel(graph.get(4).getId(), 1);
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
                                        && com.myriad.character.skills.cendu.SidestepThrust.charges(p) >= 1
                                        && CenduTideCrests.hasTipWindow(p),
                                "Bridge Guard stuns dasher, adds +2 crests, restores Q charge, and opens Guaranteed Tip window");
                        data.setSkillLevel(graph.get(4).getId(), 0);
                        data.setSkillLevel(graph.get(5).getId(), 1);
                        data.setCooldown(graph.get(5).getId(), 0);
                        target.setPos(origin.add(0, 0, 1.8));
                        before[0] = JiarenManager.hp(target.getUUID());
                        SkillSystem.cast(p, CharacterType.SLOT_E);
                        // Forced tip (105) * KeepDistance Lv.1 TIP (1.06) = 111.3
                        h.assertTrue(Math.abs(before[0] - JiarenManager.hp(target.getUUID()) - 111.3) < .2
                                        && CenduTideCrests.crests(p) == 3,
                                "MeasureTide in Guaranteed Tip window skips windup, counts as tip at close range, and reaches 3 crests");
                    }
                    if (age == 83) {
                        data.setCooldown(graph.get(5).getId(), 0);
                        target.setPos(origin.add(0, 0, 2.2));
                        before[0] = JiarenManager.hp(target.getUUID());
                        SkillSystem.cast(p, CharacterType.SLOT_E);
                    }
                    if (age == 90) {
                        double qLoss = before[0] - JiarenManager.hp(target.getUUID());
                        h.assertTrue(qLoss > 106 && CenduTideCrests.crests(p) == 0,
                                "Full-crest MeasureTide triggers Tide-Split Wave and consumes crests, loss=" + qLoss);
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
                        // Empowered CloseCrossing: 145*1.15 * KeepDistance Lv.1 TIP(1.06) = 176.755, sets onto 5.0-block perfect line!
                        h.assertTrue(Math.abs(dist - target.getBbWidth()*.5 - 5.0) < .2
                                        && Math.abs(before[0] - JiarenManager.hp(target.getUUID()) - 176.755) < .2,
                                "Empowered Close Crossing sets swept hero onto the 5.0-block perfect line, dist=" + dist
                                        + " dmg=" + (before[0] - JiarenManager.hp(target.getUUID())));
                        // Verify Brace Shore (P-B) close-range inverse tide and empowered shield (+30%).
                        data.setSkillLevel(graph.get(0).getId(), 0);
                        data.setSkillLevel(graph.get(1).getId(), 1);
                        data.setCooldown(graph.get(5).getId(), 0);
                        data.setMana(700);
                        target.setPos(origin.add(0, 0, 1.5));
                        SkillSystem.cast(p, CharacterType.SLOT_E);
                    }
                    if (age == 126) {
                        h.assertTrue(ModShieldSystem.value(p) > 50 && CenduTideCrests.crests(p) == 1,
                                "Brace Shore grants shield and +1 Inverse Tide crest on shaft hit: shield="
                                        + ModShieldSystem.value(p) + ", crests=" + CenduTideCrests.crests(p));
                        CenduTideCrests.add(p, 2);
                        data.setCooldown(graph.get(5).getId(), 0);
                        SkillSystem.cast(p, CharacterType.SLOT_E);
                    }
                    if (age == 133) {
                        h.assertTrue(ModShieldSystem.value(p) >= 67,
                                "Full-crest release refreshes Brace Shore shield with +30% bonus, shield=" + ModShieldSystem.value(p));
                        PlayerDataProvider.chooseCharacter(p, CharacterType.CHIXIAO);
                        h.assertTrue(Math.abs(p.entityInteractionRange() - com.myriad.combat.BasicAttackSystem.MELEE_REACH) < .001,
                                "Changing roles clears the spear's extended melee range to standard melee reach");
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
