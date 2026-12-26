package com.myriad.game.hero.ranged;

import com.myriad.game.ModState;
import com.myriad.game.training.TrainingActions;
import com.myriad.game.training.TrainingMode;
import com.myriad.character.CharacterType;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.combat.InputFailure;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.LuoxiaBowPosePayload;
import com.myriad.network.payload.LuoxiaBowPosePayload.Phase;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

public final class LuoxiaChecks {
    public static void run(GameTestHelper h) {
        LuoxiaBowPrototypeChecks.verify(h);
        checkLayers(h);
        var role = CharacterType.LUOXIA;
        var graph = FirstGroupSkills.candidates(role.getId());
        h.assertTrue(graph.size() == 8 && FirstGroupGrowth.health("luoxia", 20) == 1715, "Complete archer roster and health budget");
        h.assertTrue(role.initialAs() == .5 && FirstGroupGrowth.innateStats(role, 1).attackSpeed() == .5,
                "Luoxia starts at 0.50 attack speed");
        int[] markCooldowns = {240, 220, 200, 180, 160};
        for (int rank = 1; rank <= 5; rank++)
            h.assertTrue(graph.get(2).getCooldownTicks(rank) == markCooldowns[rank - 1],
                    "Dusk Mark cooldown rank " + rank);
        for (int p : new int[]{0,1}) for (int e : new int[]{4,5}) for (int r : new int[]{6,7}) {
            var ranks = Map.of(graph.get(p).getId(),1, graph.get(e).getId(),1, graph.get(r).getId(),1);
            h.assertTrue(FirstGroupSkills.resolve(role,2,ranks)==graph.get(e)
                    && FirstGroupSkills.resolve(role,3,ranks)==graph.get(r)
                    && FirstGroupSkills.selected("luoxia",0,ranks)==graph.get(p), "All eight independent branch combinations");
        }
        h.assertTrue(LuoxiaBow.NORMAL_WORK == 11 && Math.ceil(11 / LuoxiaBow.drawRate(.7, 1)) == 11
                && Math.ceil(11 / LuoxiaBow.drawRate(.5, 1)) == 16
                && Math.ceil(11 / LuoxiaBow.drawRate(1.05, 1)) == 8
                && Math.ceil(11 / LuoxiaBow.drawRate(1.4, 1)) == 6
                && LuoxiaBow.drawRate(1.4, .5) == 1, "Baseline, haste and local time apply once");
        var uniqueArrows = new java.util.HashSet<java.util.List<AbilityVfxGeometry.Quad>>();
        var direction = new Vec3(1,2,-3).normalize();
        for (int shape = 0; shape < 8; shape++) {
            var packet = new AbilityVfxPayload(1,-1,14,2,AbilityVfxGeometry.FLIGHT,Vec3.ZERO,direction,.2f,shape,3,0,false,1);
            var geometry = AbilityVfxGeometry.build(packet,.5f,false);
            double front = geometry.stream().flatMap(q -> java.util.stream.Stream.of(q.a(),q.b(),q.c(),q.d()))
                    .mapToDouble(direction::dot).max().orElseThrow();
            h.assertTrue(uniqueArrows.add(geometry) && packet.valid() && geometry.size() > 24
                    && geometry.size() <= AbilityVfxGeometry.maxQuads(packet)
                    && Math.abs(front - .5) < .00001
                    && geometry.stream().allMatch(q -> q.material() == com.myriad.character.ability.AbilityVfxMaterials.LUOXIA_ARROW_MODEL)
                    && AbilityVfxGeometry.build(packet,3,false).isEmpty(), "Arrow model must be distinct, textured, tip-aligned and finite: "+shape);
        }
        var sweetWake = new AbilityVfxPayload(1, -1, 14, 0, AbilityVfxGeometry.TRAIL, Vec3.ZERO,
                new Vec3(0, 0, 2), .13f, 4, 7, 100, false);
        var fullWake = AbilityVfxGeometry.build(sweetWake, 1, false);
        var reducedWake = AbilityVfxGeometry.build(sweetWake, 1, true);
        h.assertTrue(reducedWake.size() < fullWake.size() && reducedWake.stream()
                        .anyMatch(quad -> quad.material() == com.myriad.character.ability.AbilityVfxMaterials.LUOXIA_WAKE),
                "Reduced motion preserves the sweet-spot wake while removing its extra streaks");
        boolean enabled = ModState.isEnabled(), training = TrainingMode.isEnabled();
        boolean mana = TrainingMode.isNoMana(), cooldown = TrainingMode.isNoCooldown();
        ModState.setEnabled(true); TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false); TrainingMode.setNoCooldown(false);
        var level = h.getLevel();
        var p = (ServerPlayer)h.makeMockServerPlayer(GameType.SURVIVAL);
        var poses = new java.util.ArrayList<LuoxiaBowPosePayload>();
        var hints = new java.util.ArrayList<net.minecraft.network.chat.Component>();
        p.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), p,
                CommonListenerCookie.createInitial(p.getGameProfile(),false)) {
            @Override public void send(net.minecraft.network.protocol.Packet<?> packet) {
                if (packet instanceof net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket cp
                        && cp.payload() instanceof LuoxiaBowPosePayload pose) poses.add(pose);
            }
            @Override public void send(net.minecraft.network.protocol.Packet<?> packet, io.netty.channel.ChannelFutureListener listener) {
                if (packet instanceof net.minecraft.network.protocol.game.ClientboundSystemChatPacket message && message.overlay())
                    hints.add(message.content());
            }
        };
        p.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
        var origin = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(4,3,4)));
        p.setPos(origin); p.setNoGravity(true); p.setYRot(0); p.setXRot(0);
        PlayerDataProvider.chooseCharacter(p,role);
        h.assertTrue(p.getMainHandItem().is(ModItems.GUIXIA_BOW.get()), "Selecting Luoxia grants the dedicated bow");
        var data = PlayerDataProvider.get(p);
        data.setMana(700);
        data.setSkillLevel(graph.get(4).getId(),7);
        data.setSkillLevel(graph.get(7).getId(),3);
        var target = h.spawn(EntityTypes.PIG,new BlockPos(4,3,8));
        target.setPos(origin.add(0,1,4)); target.setNoAi(true); target.setNoGravity(true);
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000); target.setHealth(1000);
        float initialHealth = target.getHealth();
        var wall = BlockPos.containing(origin.add(0,1,2));
        var previous = level.getBlockState(wall);
        var p2 = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        p2.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), p2,
                CommonListenerCookie.createInitial(p2.getGameProfile(), false)) {
            @Override public void send(net.minecraft.network.protocol.Packet<?> packet) {}
            @Override public void send(net.minecraft.network.protocol.Packet<?> packet, io.netty.channel.ChannelFutureListener listener) {}
        };
        p2.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
        p2.setPos(origin.add(0, 10, 0));
        p2.setNoGravity(true);
        p2.setYRot(180);
        p2.setXRot(0);
        PlayerDataProvider.chooseCharacter(p2, role);
        var p2Data = PlayerDataProvider.get(p2);
        p2Data.setMana(700);
        p2Data.setSkillLevel(graph.get(0).getId(), 1);
        p2Data.setSkillLevel(graph.get(3).getId(), 1);
        var pigA = h.spawn(EntityTypes.PIG, new BlockPos(4, 13, 8));
        pigA.setPos(origin.add(0, 10, 4));
        pigA.setNoAi(true);
        pigA.setNoGravity(true);
        pigA.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000);
        pigA.setHealth(1000);
        var pigB = h.spawn(EntityTypes.PIG, new BlockPos(6, 13, 8));
        pigB.setPos(origin.add(2, 10, 4));
        pigB.setNoAi(true);
        pigB.setNoGravity(true);
        pigB.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000);
        pigB.setHealth(1000);
        var chaseAsMod = net.minecraft.resources.Identifier.fromNamespaceAndPath("myriad", "luoxia_chase_dusk_as");
        Vec3[] stepStart = {Vec3.ZERO};
        boolean[] done = {false};
        float[] before = new float[2];
        for (int tick = 1; tick <= 189; tick++) {
            final int i = tick;
            h.runAfterDelay(tick, () -> {
                if (done[0]) return;
                try {
                    if (i==1 || i==7 || i==28) BasicAttackSystem.tryAttack(p,LuoxiaBow.PRESS);
                    if (i==3 || i==23 || i==44) BasicAttackSystem.tryAttack(p,LuoxiaBow.RELEASE);
                    if (i==5) h.assertTrue(target.getHealth()==initialHealth && !LuoxiaBow.drawing(p), "Premature release never attacks or starts recovery");
                    if (i==6) level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
                    if (i==25) {
                        h.assertTrue(target.getHealth()==initialHealth, "Solid wall stops arrows before a target");
                        level.setBlockAndUpdate(wall, previous);
                    }
                    if (i==44) {
                        LuoxiaBow.input(p, LuoxiaBow.PRESS, 10);
                        h.assertTrue(LuoxiaBow.drawing(p) && poses.stream().anyMatch(
                                pose -> pose.skill() < 2 && pose.phase() == Phase.RELEASE),
                                "A fully charged release and the following press are both accepted on the same server tick");
                        LuoxiaBow.input(p, LuoxiaBow.RELEASE, 9);
                        LuoxiaBow.input(p, LuoxiaBow.PRESS, 10);
                        h.assertTrue(LuoxiaBow.drawing(p), "Stale release and duplicate press preserve the active draw");
                        LuoxiaBow.input(p, LuoxiaBow.CANCEL, 10);
                        LuoxiaBow.input(p, LuoxiaBow.RELEASE, 10);
                        h.assertTrue(!LuoxiaBow.drawing(p), "A cancelled gesture cannot release");
                    }
                    if (i==49) {
                        h.assertTrue(target.getHealth()<initialHealth && data.getMana()==700, "A charged basic attack is free and hits along its flight");
                        var step = graph.get(3);
                        data.setSkillLevel(step.getId(), 1);
                        data.setBuff("g1_root", 5);
                        hints.clear();
                        SkillSystem.cast(p, CharacterType.SLOT_W);
                        h.assertTrue(hints.equals(java.util.List.of(InputFailure.ROOT.text()))
                                && data.getMana()==700 && data.getCooldown(step.getId())==0,
                                "Rooted Slant Step reports the control reason without charging mana or starting cooldown");
                        data.setBuff("g1_root", 0);
                        before[0] = target.getHealth();
                    }
                    if (i==52) SkillSystem.cast(p,CharacterType.SLOT_E);
                    if (i==67) {
                        float loss = before[0]-target.getHealth();
                        h.assertTrue(Math.abs(loss - 395f) < .05f && data.getMana()==654.5f,
                                "All three arrows hit with the third halved and only one mana payment: "+loss);
                        before[1] = target.getHealth();
                    }
                    if (i==71) SkillSystem.cast(p,CharacterType.SLOT_R);
                    if (i==84) p.setYRot(90);
                    if (i==98) {
                        data.setSkillLevel(graph.get(7).getId(), 0);
                        data.setSkillLevel(graph.get(6).getId(), 1);
                        TrainingMode.setNoCooldown(true);
                        SkillSystem.cast(p, CharacterType.SLOT_R);
                    }
                    if (i==132) {
                        long[] waves = poses.stream().filter(s -> s.skill()==6 && s.phase()==Phase.RELEASE)
                                .mapToLong(LuoxiaBowPosePayload::tick).toArray();
                        h.assertTrue(waves.length==3 && waves[1]-waves[0]==12 && waves[2]-waves[1]==12
                                && poses.stream().anyMatch(s -> s.skill()==6 && s.phase()==Phase.RELOAD),
                                "Three fan releases and real reloads at twelve-action-tick intervals");
                        data.setSkillLevel(graph.get(2).getId(), 1);
                        SkillSystem.cast(p, CharacterType.SLOT_Q);
                    }
                    if (i==136) {
                        LuoxiaBow.input(p, LuoxiaBow.PRESS, 11);
                        data.setSkillLevel(graph.get(3).getId(), 1);
                        SkillSystem.cast(p, CharacterType.SLOT_W);
                        h.assertTrue(LuoxiaBow.drawing(p), "Slant Step preserves the nocked basic arrow");
                    }
                    if (i==140) p.getAttribute(com.myriad.registry.ModAttributes.ATTACK_SPEED).setBaseValue(1.4);
                    if (i==145) {
                        LuoxiaBow.input(p, LuoxiaBow.RELEASE, 11);
                        LuoxiaBow.input(p, LuoxiaBow.RELEASE, 11);
                        h.assertTrue(poses.stream().filter(s -> s.token()==11 && s.skill()<2
                                && s.phase()==Phase.RELEASE).count()==1, "Speed changed mid-draw without losing work or duplicating the shot");
                    }
                    if (i==154) {
                        LuoxiaBow.input(p, LuoxiaBow.PRESS, 12);
                        data.setBuff("g1_stun", 3);
                    }
                    if (i==155) {
                        h.assertTrue(!LuoxiaBow.drawing(p), "Stun clears an unfinished draw");
                        data.setBuff("g1_stun", 0);
                        data.setSkillLevel(graph.get(5).getId(), 1);
                        SkillSystem.cast(p, CharacterType.SLOT_E);
                    }
                    if (i==159) data.setBuff("g1_stun", 3);
                    if (i==163) {
                        h.assertTrue(poses.stream().anyMatch(s -> s.skill()==5 && s.phase()==Phase.CANCEL)
                                && poses.stream().noneMatch(s -> s.skill()==5 && s.phase()==Phase.RELEASE),
                                "Interrupted Last Sun closes the pose before any release");
                        data.setBuff("g1_stun", 0);
                        SkillSystem.cast(p, CharacterType.SLOT_E);
                    }
                    if (i == 1 || i == 2 || i == 3 || i == 4) {
                        AbilityRuntime.hit(p2, pigA, 50, true, "", true, 0);
                        double expected = .5 * (1 + .05 * Math.min(3, i));
                        h.assertTrue(Math.abs(p2.getAttributeValue(com.myriad.registry.ModAttributes.ATTACK_SPEED) - expected) < 1E-5,
                                "Chase Dusk rank 1 stack " + i);
                    }
                    if (i == 5) {
                        AbilityRuntime.hit(p2, pigB, 50, true, "", true, 0);
                        h.assertTrue(Math.abs(p2.getAttributeValue(com.myriad.registry.ModAttributes.ATTACK_SPEED) - .5 * 1.05) < 1E-5,
                                "Switching target resets Chase Dusk to 1 stack");
                    }
                    if (i == 6) {
                        TrainingActions.apply(p2, "level:13", true);
                        h.assertTrue(p2Data.skillLevel(graph.get(0).getId()) == 5, "Level 13 reaches max rank passive");
                    }
                    if (i >= 6 && i <= 9) AbilityRuntime.hit(p2, pigB, 50, true, "", true, 0);
                    if (i == 9) {
                        var mod = p2.getAttribute(com.myriad.registry.ModAttributes.ATTACK_SPEED).getModifier(chaseAsMod);
                        h.assertTrue(mod != null && Math.abs(mod.amount() - 1.25) < 1E-5
                                && Math.abs(p2.getAttributeValue(com.myriad.registry.ModAttributes.ATTACK_SPEED) - 2.0) < 1E-5,
                                "Chase Dusk rank 5 reaches 5 stacks (+125% AS)");
                        stepStart[0] = p2.position();
                        SkillSystem.cast(p2, CharacterType.SLOT_W);
                    }
                    if (AbilityRuntime.moving(p2)) p2.move(net.minecraft.world.entity.MoverType.SELF, p2.getDeltaMovement());
                    if (i == 20) {
                        h.assertTrue(p2.position().distanceTo(stepStart[0]) > 4.2
                                && Math.abs(p2.getAttributeValue(Attributes.MOVEMENT_SPEED) - .10 * 1.12) < 1E-5,
                                "Slant Step slides ~4.5 blocks and grants +12% movement speed");
                    }
                    if (i == 65) {
                        h.assertTrue(Math.abs(p2.getAttributeValue(Attributes.MOVEMENT_SPEED) - .10) < 1E-5,
                                "Slant Step movement speed expires after 2 seconds");
                    }
                    if (i == 90) {
                        h.assertTrue(p2.getAttribute(com.myriad.registry.ModAttributes.ATTACK_SPEED).getModifier(chaseAsMod) == null
                                && Math.abs(p2.getAttributeValue(com.myriad.registry.ModAttributes.ATTACK_SPEED) - 1.04) < 1E-5,
                                "Chase Dusk expires after 4 seconds");
                    }
                    AbilityRuntime.tick(p);
                    AbilityRuntime.tick(p2);
                    AbilityRuntime.cleanup();
                    if (i==95) {
                        h.assertTrue(before[1]-target.getHealth() >= 59 && data.getMana()==515, "Ultimate stays on the locked line despite turn");
                        long[] shots = poses.stream().filter(s -> s.skill()==4 && s.phase()==Phase.RELEASE)
                                .mapToLong(LuoxiaBowPosePayload::tick).toArray();
                        h.assertTrue(shots.length==3 && shots[1]-shots[0]==5 && shots[2]-shots[1]==5,
                                "Feather Burst pose matches three distinct release ticks");
                        var locked = poses.stream().filter(s -> s.skill()==7 && s.phase()==Phase.LOCK).findFirst().orElseThrow();
                        var loose = poses.stream().filter(s -> s.skill()==7 && s.phase()==Phase.RELEASE).findFirst().orElseThrow();
                        h.assertTrue(locked.yaw()==loose.yaw() && locked.pitch()==loose.pitch()
                                && loose.tick()-locked.tick()==7, "The arrow uses the authority's locked aim");
                    }
                    if (i==189) {
                        h.assertTrue(poses.stream().filter(s -> s.skill()==5 && s.phase()==Phase.RELEASE).count()==1
                                && poses.stream().filter(s -> s.skill()==2 && s.phase()==Phase.RELEASE).count()==1
                                && poses.stream().anyMatch(s -> s.skill()==3 && s.phase()==Phase.STEP),
                                "Heavy arrow, instant mark and actual step pose events");
                        done[0] = true;
                        clean(p,p2,h,target,pigA,pigB,wall,previous,enabled,training,mana,cooldown);
                        h.succeed();
                    }
                } catch (RuntimeException failure) {
                    done[0] = true;
                    clean(p,p2,h,target,pigA,pigB,wall,previous,enabled,training,mana,cooldown);
                    throw failure;
                }
            });
        }
    }

    private static void clean(ServerPlayer p, ServerPlayer p2, GameTestHelper h, net.minecraft.world.entity.Entity target,
            net.minecraft.world.entity.Entity pigA, net.minecraft.world.entity.Entity pigB,
            BlockPos wall, net.minecraft.world.level.block.state.BlockState previous, boolean enabled, boolean training,
            boolean mana, boolean cooldown) {
        AbilityRuntime.clear(p); AbilityRuntime.clear(p2); p.discard(); p2.discard();
        target.discard(); pigA.discard(); pigB.discard();
        h.getLevel().setBlockAndUpdate(wall, previous);
        TrainingMode.setNoMana(mana); TrainingMode.setNoCooldown(cooldown); TrainingMode.setEnabled(training); ModState.setEnabled(enabled);
    }

    private static void checkLayers(GameTestHelper h) {
        for (int variant : new int[]{0, 2, 3, 4, 5, 6, 7}) {
            int detail = switch (variant) {
                case 0 -> 4;
                case 3 -> 2;
                case 5 -> 5;
                case 6 -> 3;
                default -> 0;
            };
            for (var end : new Vec3[]{new Vec3(0, 3, 0), new Vec3(-1, .2, 2)}) {
                var packet = new AbilityVfxPayload(1, -1, 14, variant, AbilityVfxGeometry.TRAIL,
                        Vec3.ZERO, end, .13f, detail, 7, 100, false);
                for (float age : new float[]{0, 2.5f, 6.5f}) {
                    var layers = AbilityVfxGeometry.build(packet, age, false);
                    h.assertTrue(layers.stream().map(AbilityVfxGeometry.Quad::material)
                            .filter(id -> id > 0).distinct().count() >= 2, "Independent wake and feather layers");
                    h.assertTrue(layers.stream().flatMap(q -> java.util.stream.Stream.of(q.a(), q.b(), q.c(), q.d()))
                            .allMatch(v -> v.dot(end) >= -1e-6 && v.dot(end) <= end.lengthSqr()+1e-6),
                            "Wake stays inside the server-clipped segment");
                }
            }
        }
        var first = new AbilityVfxPayload(1, -1, 14, 7, AbilityVfxGeometry.BEAM,
                Vec3.ZERO, new Vec3(0, 0, 20), .05f, 1, 2, 100, false);
        var next = new AbilityVfxPayload(1, -1, 14, 7, AbilityVfxGeometry.BEAM,
                Vec3.ZERO, first.to(), .05f, 1, 2, 101, false);
        h.assertTrue(AbilityVfxGeometry.build(first, 1, false).equals(AbilityVfxGeometry.build(next, 0, false)),
                "Lock warning keeps phase when refreshed");
        h.assertTrue(!AbilityVfxGeometry.build(next, 1, true).isEmpty()
                && AbilityVfxGeometry.build(next, 2, false).isEmpty(), "Reduced warning survives until expiry");
    }
}
