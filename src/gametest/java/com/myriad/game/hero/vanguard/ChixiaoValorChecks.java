package com.myriad.game.hero.vanguard;

import com.myriad.game.lane.CombatChunks;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.payload.EnemyHealthPayload;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.combat.BehaviorAssertions;
import com.myriad.game.training.TrainingMode;
import com.myriad.character.CharacterType;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.character.skills.chixiao.CrimsonParrySkill;
import com.myriad.character.skills.chixiao.MountainCleaveSkill;
import com.myriad.character.skills.chixiao.RendingWaveSkill;
import com.myriad.character.skills.chixiao.UnreturningLeapSkill;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Comprehensive GameTest for Issue #154 Chixiao Valor rework. */
public final class ChixiaoValorChecks {
    private static final float HP = 1000f;
    private static final int FINISH_TICK = 200;

    private static final Map<java.util.UUID, List<Packet<?>>> SENT_PACKETS = new HashMap<>();

    private ChixiaoValorChecks() {}

    public static void run(GameTestHelper h) {
        boolean prevMod = ModState.isEnabled();
        boolean prevTraining = TrainingMode.isEnabled();
        boolean prevNoCd = TrainingMode.isNoCooldown();
        boolean prevNoMana = TrainingMode.isNoMana();
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoCooldown(false);
        TrainingMode.setNoMana(false);

        List<ServerPlayer> allPlayers = new ArrayList<>();
        Map<BlockPos, BlockState> savedBlocks = new HashMap<>();
        Runnable cleanup = () -> {
            for (ServerPlayer p : allPlayers) {
                SENT_PACKETS.remove(p.getUUID());
                WindWallSystem.clearFor(p.getUUID());
                AbilityRuntime.clear(p);
                ModShieldSystem.clearFor(p);
                h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
                if (h.getLevel().getPlayerByUUID(p.getUUID()) != null) {
                    h.getLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
                } else {
                    p.discard();
                }
            }
            savedBlocks.forEach((pos, state) -> h.getLevel().setBlockAndUpdate(pos, state));
            TrainingMode.setNoCooldown(prevNoCd);
            TrainingMode.setNoMana(prevNoMana);
            TrainingMode.setEnabled(prevTraining);
            ModState.setEnabled(prevMod);
        };

        try {
            // Prepare 16 isolated arenas stacked vertically (y=60..240) inside the ticking chunk with cleared air volume.
            Vec3[] origins = new Vec3[16];
            for (int i = 0; i < origins.length; i++) {
                BlockPos base = h.absolutePos(new BlockPos(4, 60 + i * 12, 4));
                CombatChunks.prepare(h.getLevel(), base);
                for (int x = -11; x <= 11; x++) {
                    for (int z = -2; z <= 18; z++) {
                        setBlock(h, savedBlocks, base.offset(x, -1, z), Blocks.STONE.defaultBlockState());
                        for (int y = 0; y <= 4; y++) {
                            BlockPos airPos = base.offset(x, y, z);
                            if (!h.getLevel().getBlockState(airPos).isAir()) {
                                setBlock(h, savedBlocks, airPos, Blocks.AIR.defaultBlockState());
                            }
                        }
                    }
                }
                origins[i] = Vec3.atBottomCenterOf(base);
            }

            // Arena 0: Valor gain (shield absorb + HP damage + basic +8), synced counters, 80t decay (-15/s), clear.
            ServerPlayer a0 = chixiao(h, origins[0], 1, allPlayers);
            ServerPlayer a0Enemy = dummy(h, origins[0].add(0, 0, 3), Faction.DESTRUCTION, allPlayers);

            // Arena 1: Q non-venting + hero valor (+15/+5) + >=50 50% shatter / 100 100% shatter + +20% bonus.
            ServerPlayer a1 = chixiao(h, origins[1], 1, allPlayers);
            learn(a1, 2);
            ServerPlayer a1Observer = dummy(h, origins[1].add(2, 0, -1), Faction.GUARDIAN, allPlayers);
            ServerPlayer a1Enemy1 = dummy(h, origins[1].add(0, 0, 3), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a1Enemy2 = dummy(h, origins[1].add(1, 0, 3), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a1Occluded = dummy(h, origins[1].add(-2.5, 0, 4), Faction.DESTRUCTION, allPlayers);
            setBlock(h, savedBlocks, BlockPos.containing(origins[1].add(-1.2, 0, 2)), Blocks.STONE.defaultBlockState());
            setBlock(h, savedBlocks, BlockPos.containing(origins[1].add(-1.2, 1, 2)), Blocks.STONE.defaultBlockState());
            setBlock(h, savedBlocks, BlockPos.containing(origins[1].add(-1.2, 2, 2)), Blocks.STONE.defaultBlockState());

            // Arena 2: W no return recast + 7.5b dash + 35% slow + +20 valor + 15% DR + 3.5b endpoint pull.
            ServerPlayer a2 = chixiao(h, origins[2], 1, allPlayers);
            learn(a2, 3);
            ServerPlayer a2Observer = dummy(h, origins[2].add(0, 1, 5), Faction.GUARDIAN, allPlayers);
            ServerPlayer a2Hero = dummy(h, origins[2].add(0, 0, 4), Faction.DESTRUCTION, allPlayers);
            double a2HeroBaseMs = a2Hero.getAttributeValue(Attributes.MOVEMENT_SPEED);
            ServerPlayer a2Hero2 = dummy(h, origins[2].add(0.4, 0, 5), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a2EndEnemy = dummy(h, origins[2].add(0, 0, 10), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a2Empty = chixiao(h, origins[2].add(-5, 0, 0), 1, allPlayers);
            learn(a2Empty, 3);
            ServerPlayer a2Wall = chixiao(h, origins[2].add(5, 0, 0), 1, allPlayers);
            learn(a2Wall, 3);
            ServerPlayer a2WallBehind = dummy(h, origins[2].add(5, 0, 5), Faction.DESTRUCTION, allPlayers);
            setBlock(h, savedBlocks, BlockPos.containing(origins[2].add(5, 0, 4)), Blocks.STONE.defaultBlockState());
            setBlock(h, savedBlocks, BlockPos.containing(origins[2].add(5, 1, 4)), Blocks.STONE.defaultBlockState());
            setBlock(h, savedBlocks, BlockPos.containing(origins[2].add(5, 2, 4)), Blocks.STONE.defaultBlockState());
            ServerPlayer a2Canceled = chixiao(h, origins[2].add(-5, 0, 10), 1, allPlayers);
            learn(a2Canceled, 3);
            ServerPlayer a2Graze = dummy(h, origins[2].add(-3.0, 0, 7.5), Faction.DESTRUCTION, allPlayers);
            double a2WallBehindStartZ = a2WallBehind.getZ();
            double a2GrazeStartX = a2Graze.getX();

            // Arena 3: E-A 0.8s brace (35% DR + 2x valor) + mandatory vent shield + 2.2b center TRUE + 15t stun vs side PHYS.
            ServerPlayer a3 = chixiao(h, origins[3], 1, allPlayers);
            learn(a3, 2);
            learn(a3, 4);
            ServerPlayer a3Observer = dummy(h, origins[3].add(2, 0, -1), Faction.GUARDIAN, allPlayers);
            ServerPlayer a3Center = dummy(h, origins[3].add(0, 0, 4), Faction.DESTRUCTION, allPlayers);
            a3Center.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(100);
            ServerPlayer a3Side = dummy(h, origins[3].add(3, 0, 4), Faction.DESTRUCTION, allPlayers);
            a3Side.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(100);
            int[] a3Vented = {0};
            int[] shieldStart = {-1};

            // Arena 4: E-B vent scaling (+80% at 100) + >=50 4s Sunder (+15%) & 35% shatter + 100 valor 4b quake & 12t root.
            ServerPlayer a4 = chixiao(h, origins[4], 1, allPlayers);
            learn(a4, 5);
            ServerPlayer a4Observer = dummy(h, origins[4].add(2, 0, -1), Faction.GUARDIAN, allPlayers);
            ServerPlayer a4Hero = dummy(h, origins[4].add(0, 0, 6), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a4Side = dummy(h, origins[4].add(2.5, 0, 6), Faction.DESTRUCTION, allPlayers);

            // Arena 5: P-A >=50 basic TRUE (14), 100 double TRUE (28), vent >=50 retains 20 valor + 3s +15% MS/AS.
            ServerPlayer a5 = chixiao(h, origins[5], 1, allPlayers);
            learn(a5, 0);
            learn(a5, 5);
            double a5BaseMs = a5.getAttributeValue(Attributes.MOVEMENT_SPEED);
            double a5BaseAs = a5.getAttributeValue(ModAttributes.ATTACK_SPEED);
            ServerPlayer a5Enemy = dummy(h, origins[5].add(0, 0, 3), Faction.DESTRUCTION, allPlayers);
            a5Enemy.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(100);

            // Arena 6: P-B low-HP valor gain boost (+12%/10% missing) + <=50% HP vent >=50 shield (95) & 8% missing heal + 200t ICD.
            ServerPlayer a6 = chixiao(h, origins[6], 1, allPlayers);
            learn(a6, 1);
            learn(a6, 5);
            ServerPlayer a6Enemy = dummy(h, origins[6].add(0, 0, 3), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a6Drop = chixiao(h, origins[6].add(4, 0, 0), 1, allPlayers);
            learn(a6Drop, 1);
            learn(a6Drop, 4);
            var a6Mob = h.spawn(EntityTypes.PIG, h.relativePos(BlockPos.containing(origins[0].add(-2, 0, 2))));
            a6Mob.setNoAi(true);
            a6Mob.setNoGravity(true);
            int[] a0DirGains = new int[4];

            // Arena 7: U-A 50% shield shatter + 28% full-valor TRUE execute + kill refills 100 valor & 8s free recast (max 2).
            ServerPlayer a7 = chixiao(h, origins[7], 4, allPlayers);
            learn(a7, 6);
            ServerPlayer a7Observer = dummy(h, origins[7].add(2, 0, 4), Faction.GUARDIAN, allPlayers);
            ServerPlayer a7Victim1 = dummy(h, origins[7].add(0, 0, 6), Faction.DESTRUCTION, allPlayers);
            a7Victim1.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(100);
            a7Victim1.setHealth(200);
            ModShieldSystem.grantMaxSource(a7Victim1, "test_shield_ua", 200, 200);
            ServerPlayer a7Victim2 = dummy(h, origins[7].add(0, 0, 12), Faction.DESTRUCTION, allPlayers);
            a7Victim2.setHealth(100);
            ServerPlayer a7Victim3 = dummy(h, origins[7].add(0, 0, 15), Faction.DESTRUCTION, allPlayers);
            float[] a7ManaBeforeRecast = {0};

            // Threshold & attribution fixtures separated cleanly on Arena 7 flanks.
            ServerPlayer a7Thresh = chixiao(h, origins[7].add(-8, 0, 0), 4, allPlayers);
            learn(a7Thresh, 6);
            var uaSkill = FirstGroupSkills.node("chixiao", 6);
            float a7ThBasePhys = uaSkill.damageFormulas().get(0).value(AbilityRuntime.context(a7Thresh, uaSkill)) * 0.5f;
            ServerPlayer a7ThLow = dummy(h, origins[7].add(-8, 0, 4), Faction.DESTRUCTION, allPlayers);
            a7ThLow.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(100);
            ServerPlayer a7ThEq = dummy(h, origins[7].add(-8, 0, 4.4), Faction.DESTRUCTION, allPlayers);
            a7ThEq.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(100);
            ServerPlayer a7ThHigh = dummy(h, origins[7].add(-8, 0, 4.8), Faction.DESTRUCTION, allPlayers);
            a7ThHigh.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(100);

            var thresholds = new ArrayList<ServerPlayer>();
            for (int i = 0; i < 3; i++) {
                var target = dummy(h, origins[7].add(-8, 0, 12 + i * .4), Faction.DESTRUCTION, allPlayers);
                target.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(100);
                thresholds.add(target);
            }
            ServerPlayer a7Rules = chixiao(h, origins[7].add(8, 0, 0), 4, allPlayers);
            learn(a7Rules, 6);
            ServerPlayer a7Ally = dummy(h, origins[7].add(8, 0, 2), Faction.GUARDIAN, allPlayers);
            ServerPlayer a7Marked = dummy(h, origins[7].add(8, 0, 5), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a7Unmarked = dummy(h, origins[7].add(8, 0, 7), Faction.DESTRUCTION, allPlayers);

            // Arena 8: U-B 5b roar + valor >=60 + shield (+25% if >=50) + slow immunity + 40% tenacity + 4x 5.5b shatter cleaves.
            ServerPlayer a8 = chixiao(h, origins[8], 4, allPlayers);
            learn(a8, 7);
            ServerPlayer a8Observer = dummy(h, origins[8].add(2, 0, 2), Faction.GUARDIAN, allPlayers);
            ServerPlayer a8Low = chixiao(h, origins[8].add(-8, 0, 0), 4, allPlayers);
            learn(a8Low, 7);
            var ubSkill = FirstGroupSkills.node("chixiao", 7);
            var ubCtx = AbilityRuntime.context(a8, ubSkill);
            float a8RoarBase = ubSkill.damageFormulas().get(0).value(ubCtx);
            float a8CleaveBase = ubSkill.damageFormulas().get(1).value(ubCtx);
            float a8ShieldBase = ubSkill.supportAmounts().get(0).value(ubCtx);
            double a8BaseMs = a8.getAttributeValue(Attributes.MOVEMENT_SPEED);
            double a8BaseTenacity = a8.getAttributeValue(ModAttributes.TENACITY);
            ServerPlayer a8RoarEnemy = dummy(h, origins[8].add(0, 0, 4), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a8CleaveFar = dummy(h, origins[8].add(0, 0, 5), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a8Attacker = dummy(h, origins[8].add(-2, 0, 0), Faction.DESTRUCTION, allPlayers);
            // Keep the R-B roar clear of enemies so only its 60 Valor floor feeds E-A.
            ServerPlayer parryTank = parryBuild(h, origins[8].add(-7, 0, 13), 1, allPlayers);
            ServerPlayer parryFull = parryBuild(h, origins[8].add(7, 0, 13), 0, allPlayers);

            // Arena 9: E-A 2x2 matrix (noHit/hit x low/high Valor), center/edge/outer cone, facing turn, and death cleanup.
            ServerPlayer a9Observer = dummy(h, origins[9].add(0, 1, 7), Faction.GUARDIAN, allPlayers);
            ServerPlayer a9NoHitLow = chixiao(h, origins[9].add(-6, 0, 0), 1, allPlayers);
            learn(a9NoHitLow, 4);
            ServerPlayer a9NhlCenter = dummy(h, origins[9].add(-6, 0, 4), Faction.DESTRUCTION, allPlayers);
            a9NhlCenter.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(100);
            ServerPlayer a9NhlEdge = dummy(h, origins[9].add(-6 - 1.05, 0, 4), Faction.DESTRUCTION, allPlayers);
            a9NhlEdge.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(100);
            ServerPlayer a9NhlOuter = dummy(h, origins[9].add(-6 - 2.4, 0, 4), Faction.DESTRUCTION, allPlayers);
            a9NhlOuter.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(100);

            ServerPlayer a9HitLow = chixiao(h, origins[9].add(-6, 0, 10), 1, allPlayers);
            learn(a9HitLow, 4);
            ServerPlayer a9HlCenter = dummy(h, origins[9].add(-6, 0, 14), Faction.DESTRUCTION, allPlayers);
            a9HlCenter.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(100);
            ServerPlayer a9HlOuter = dummy(h, origins[9].add(-6 - 2.2, 0, 14), Faction.DESTRUCTION, allPlayers);
            a9HlOuter.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(100);

            ServerPlayer a9NoHitHigh = chixiao(h, origins[9].add(6, 0, 0), 1, allPlayers);
            learn(a9NoHitHigh, 4);
            ServerPlayer a9NhhCenter = dummy(h, origins[9].add(6, 0, 4), Faction.DESTRUCTION, allPlayers);
            a9NhhCenter.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(100);
            ServerPlayer a9NhhOuter = dummy(h, origins[9].add(6 + 2.2, 0, 4), Faction.DESTRUCTION, allPlayers);
            a9NhhOuter.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(100);

            ServerPlayer a9Turn = chixiao(h, origins[9].add(6, 0, 10), 1, allPlayers);
            learn(a9Turn, 4);
            ServerPlayer a9TurnSide = dummy(h, origins[9].add(10, 0, 10), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a9TurnOld = dummy(h, origins[9].add(6, 0, 14), Faction.DESTRUCTION, allPlayers);

            ServerPlayer a9Dead = chixiao(h, origins[9].add(0, 0, 10), 1, allPlayers);
            learn(a9Dead, 4);

            // Arena 10..12: E-B low/half/empty (10), multi-hero/non-hero (11), wind wall after/before hit (12). All lanes >=10b apart.
            ServerPlayer a10Observer = dummy(h, origins[10].add(0, 1, 5), Faction.GUARDIAN, allPlayers);
            ServerPlayer a10Low = chixiao(h, origins[10].add(-6, 0, 0), 1, allPlayers);
            learn(a10Low, 5);
            ServerPlayer a10LowHero = dummy(h, origins[10].add(-6, 0, 4), Faction.DESTRUCTION, allPlayers);
            ModShieldSystem.grantMaxSource(a10LowHero, "test_eb_low", 200, 200);

            ServerPlayer a10Half = chixiao(h, origins[10].add(0, 0, 0), 1, allPlayers);
            learn(a10Half, 5);
            ServerPlayer a10HalfHero = dummy(h, origins[10].add(0, 0, 4), Faction.DESTRUCTION, allPlayers);
            ModShieldSystem.grantMaxSource(a10HalfHero, "test_eb_half", 200, 200);

            ServerPlayer a10Empty = chixiao(h, origins[10].add(6, 0, 0), 1, allPlayers);
            learn(a10Empty, 5);

            ServerPlayer a11Observer = dummy(h, origins[11].add(0, 1, 5), Faction.GUARDIAN, allPlayers);
            ServerPlayer a10Multi = chixiao(h, origins[11].add(-5, 0, 0), 1, allPlayers);
            learn(a10Multi, 5);
            ServerPlayer a10Near = dummy(h, origins[11].add(-5, 0, 4), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a10Far = dummy(h, origins[11].add(-5, 0, 10), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a10FarSide = dummy(h, origins[11].add(-2.5, 0, 10), Faction.DESTRUCTION, allPlayers);

            ServerPlayer a10MobCast = chixiao(h, origins[11].add(6, 0, 0), 1, allPlayers);
            learn(a10MobCast, 5);
            var a10Pig = h.spawn(EntityTypes.PIG, h.relativePos(BlockPos.containing(origins[11].add(6, 0, 4))));
            a10Pig.setPos(a10MobCast.position().add(0, .8, 4));
            a10Pig.setNoAi(true);
            a10Pig.setNoGravity(true);

            ServerPlayer a12Observer = dummy(h, origins[12].add(0, 1, 5), Faction.GUARDIAN, allPlayers);
            ServerPlayer a10WallAfter = chixiao(h, origins[12].add(-5, 0, 0), 1, allPlayers);
            learn(a10WallAfter, 5);
            ServerPlayer a10WaBefore = dummy(h, origins[12].add(-5, 0, 4), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a10WaBehind = dummy(h, origins[12].add(-5, 0, 7.5), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a10WaWallOwner = mockPlayer(h, origins[12].add(-5, 0, 6.5), Faction.DESTRUCTION, allPlayers, false);
            PlayerDataProvider.get(a10WaWallOwner).setCharacterId("sulan");
            a10WaWallOwner.setYRot(180);

            ServerPlayer a10WallBefore = chixiao(h, origins[12].add(5, 0, 0), 1, allPlayers);
            learn(a10WallBefore, 5);
            ServerPlayer a10WbBehind = dummy(h, origins[12].add(5, 0, 8), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a10WbWallOwner = mockPlayer(h, origins[12].add(5, 0, 2.5), Faction.DESTRUCTION, allPlayers, false);
            PlayerDataProvider.get(a10WbWallOwner).setCharacterId("sulan");
            a10WbWallOwner.setYRot(180);

            // Arena 13: Q 49 vs 50 Valor exact boundary pair + real Q whiff (lanes >=9b apart).
            ServerPlayer a13Observer = dummy(h, origins[13].add(0, 1, 5), Faction.GUARDIAN, allPlayers);
            ServerPlayer a13Q49 = chixiao(h, origins[13].add(-9, 0, 0), 1, allPlayers);
            learn(a13Q49, 2);
            ServerPlayer a13Q49Target = dummy(h, origins[13].add(-9, 0, 3), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a13Q50 = chixiao(h, origins[13].add(0, 0, 0), 1, allPlayers);
            learn(a13Q50, 2);
            ServerPlayer a13Q50Target = dummy(h, origins[13].add(0, 0, 3), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a13QMiss = chixiao(h, origins[13].add(9, 0, 0), 1, allPlayers);
            learn(a13QMiss, 2);
            ServerPlayer a13QMissTarget = dummy(h, origins[13].add(9, 0, 3), Faction.DESTRUCTION, allPlayers);

            // Arena 14: E-B 49 vs 50 Valor exact boundary pair (lanes 12b apart).
            ServerPlayer a14EbObserver = dummy(h, origins[14].add(0, 1, 5), Faction.GUARDIAN, allPlayers);
            ServerPlayer a13Eb49 = chixiao(h, origins[14].add(-6, 0, 0), 1, allPlayers);
            learn(a13Eb49, 5);
            ServerPlayer a13Eb49Target = dummy(h, origins[14].add(-6, 0, 4), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a13Eb50 = chixiao(h, origins[14].add(6, 0, 0), 1, allPlayers);
            learn(a13Eb50, 5);
            ServerPlayer a13Eb50Target = dummy(h, origins[14].add(6, 0, 4), Faction.DESTRUCTION, allPlayers);

            // Arena 15: Same-coordinate E-B direct hit vs enemy wind-wall interception control pair (offset +7.5z).
            ServerPlayer a14Observer = dummy(h, origins[15].add(0, 1, 5), Faction.GUARDIAN, allPlayers);
            ServerPlayer a14Direct = chixiao(h, origins[15].add(-6, 0, 0), 1, allPlayers);
            learn(a14Direct, 5);
            ServerPlayer a14DirectTarget = dummy(h, origins[15].add(-6, 0, 7.5), Faction.DESTRUCTION, allPlayers);

            ServerPlayer a14Blocked = chixiao(h, origins[15].add(6, 0, 0), 1, allPlayers);
            learn(a14Blocked, 5);
            ServerPlayer a14BlockedTarget = dummy(h, origins[15].add(6, 0, 7.5), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a14WallOwner = mockPlayer(h, origins[15].add(6, 0, 4.5), Faction.DESTRUCTION, allPlayers, false);
            PlayerDataProvider.get(a14WallOwner).setCharacterId("sulan");
            a14WallOwner.setYRot(180);

            List<ServerPlayer> casters = List.of(a0, a1, a2, a2Empty, a2Wall, a2Canceled, a3, a4, a5, a6, a6Drop, a7, a7Thresh, a7Rules, a8, a8Low,
                    parryTank, parryFull, a9NoHitLow, a9HitLow, a9NoHitHigh, a9Turn, a9Dead,
                    a10Low, a10Half, a10Multi, a10MobCast, a10Empty, a10WallAfter, a10WallBefore,
                    a13Q49, a13Q50, a13Eb49, a13Eb50, a13QMiss, a14Direct, a14Blocked);
            boolean[] done = {false};
            int[] a9HlVented = {0};

            for (int tick = 1; tick <= FINISH_TICK; tick++) {
                int t = tick;
                h.runAfterDelay(tick, () -> {
                    if (done[0]) return;
                    try {
                        for (ServerPlayer c : casters) {
                            if (AbilityRuntime.moving(c)) c.move(MoverType.SELF, c.getDeltaMovement());
                            AbilityRuntime.tick(c);
                        }
                        for (ServerPlayer p : allPlayers) {
                            if (!casters.contains(p)) p.damageCooldownTime = 0;
                        }

                        // --- Arena 0: Valor Gain, Counters, 80t Decay, Clear ---
                        if (t == 1) {
                            ModShieldSystem.grantMaxSource(a0, "test_a0", 100, 200);
                            DamageCalc.dealDamage(a0Enemy, a0, 100, DamageCalc.Kind.PHYSICAL);
                            a0DirGains[0] = ChixiaoValor.valor(a0);
                            h.assertTrue(a0DirGains[0] == 25 && ChixiaoValor.valorState(a0) == 0,
                                    "A0: 10% maxHP shield-absorbed damage grants +25 Valor: " + a0DirGains[0]);
                        }
                        if (t == 2) {
                            a0.damageCooldownTime = 0;
                            a0Enemy.setPos(origins[0].add(0, 0, 3)); // front (+Z)
                            int before = ChixiaoValor.valor(a0);
                            DamageCalc.dealDamage(a0Enemy, a0, 100, DamageCalc.Kind.PHYSICAL);
                            a0DirGains[1] = ChixiaoValor.valor(a0) - before;
                            h.assertTrue(ChixiaoValor.valor(a0) == 50 && ChixiaoValor.valorState(a0) == 1,
                                    "A0: 10% maxHP HP damage grants +25 Valor (state=1): " + ChixiaoValor.valor(a0));
                        }
                        if (t == 3) {
                            AbilityRuntime.hit(a0, a0Enemy, 1, true, "", true, 0);
                            h.assertTrue(ChixiaoValor.valor(a0) == 58, "A0: Basic hit on hero grants +8 Valor: " + ChixiaoValor.valor(a0));
                            // Measure side & rear incoming damage Valor (spec mentions frontal, record actual behavior without faking it).
                            ChixiaoValor.setValor(a0, 0);
                            a0.setHealth(HP);
                            a0.damageCooldownTime = 0;
                            a0Enemy.setPos(origins[0].add(3, 0, 0)); // side (+X)
                            DamageCalc.dealDamage(a0Enemy, a0, 100, DamageCalc.Kind.PHYSICAL);
                            a0DirGains[2] = ChixiaoValor.valor(a0);

                            ChixiaoValor.setValor(a0, 0);
                            a0.setHealth(HP);
                            a0.damageCooldownTime = 0;
                            a0Enemy.setPos(origins[0].add(0, 0, -3)); // rear (-Z)
                            DamageCalc.dealDamage(a0Enemy, a0, 100, DamageCalc.Kind.PHYSICAL);
                            a0DirGains[3] = ChixiaoValor.valor(a0);
                            System.out.println("[MYRIAD-CHIXIAO-DIRECTION] shield=" + a0DirGains[0]
                                    + " front=" + a0DirGains[1] + " side=" + a0DirGains[2] + " rear=" + a0DirGains[3]);
                            h.assertTrue(a0DirGains[1] == 25 && a0DirGains[2] == 25 && a0DirGains[3] == 25,
                                    "A0: Record actual direction parity (no direction filter in ChixiaoValor.onDamageTaken)");

                            // Non-hero hurt must NOT grant Valor (hurt flash separated from Valor gain).
                            ChixiaoValor.setValor(a0, 10);
                            ChixiaoValor.onDamageTaken(a0, a6Mob, 100, false);
                            h.assertTrue(ChixiaoValor.valor(a0) == 10, "A0: Non-hero damage must not grant Valor");

                            // Thresholds: 49 -> 0, 50 -> 1, 99 -> 1, 100 -> 2.
                            ChixiaoValor.setValor(a0, 49);
                            h.assertTrue(ChixiaoValor.valorState(a0) == 0, "A0: 49 Valor must remain state=0");
                            ChixiaoValor.setValor(a0, 50);
                            h.assertTrue(ChixiaoValor.valorState(a0) == 1, "A0: 50 Valor must enter state=1");
                            ChixiaoValor.setValor(a0, 99);
                            h.assertTrue(ChixiaoValor.valorState(a0) == 1, "A0: 99 Valor must remain state=1");
                            ChixiaoValor.setValor(a0, 100);
                            var d0 = PlayerDataProvider.get(a0);
                            h.assertTrue(d0.getBuff("g2_chixiao_valor") == 100
                                    && d0.getBuff("g2_chixiao_valor_state") == 2,
                                    "A0: 100 Valor syncs valor=100 and state=2");
                            SENT_PACKETS.computeIfAbsent(a0.getUUID(), id -> new ArrayList<>()).clear();
                        }
                        if (t == 9) {
                            boolean flameSent = SENT_PACKETS.getOrDefault(a0.getUUID(), List.of()).stream()
                                    .anyMatch(pkt -> pkt instanceof ClientboundLevelParticlesPacket lp
                                            && lp.particle().getType() == ParticleTypes.FLAME);
                            h.assertTrue(!flameSent, "A0: Full 100 Valor aura must NOT emit FLAME particles");
                        }
                        if (t == 82) {
                            h.assertTrue(ChixiaoValor.valor(a0) == 100, "A0: No decay within 80t combat window: " + ChixiaoValor.valor(a0));
                        }
                        if (t == 105) {
                            int v = ChixiaoValor.valor(a0);
                            h.assertTrue(v <= 88 && v >= 80, "A0: Out-of-combat decay drains ~15/s after 80t: " + v);
                            AbilityRuntime.clear(a0);
                            var d0 = PlayerDataProvider.get(a0);
                            h.assertTrue(ChixiaoValor.valor(a0) == 0 && d0.getBuff("g2_chixiao_valor") == 0
                                    && d0.getBuff("g2_chixiao_valor_state") == 0,
                                    "A0: AbilityRuntime.clear resets Valor and synced counters");
                        }

                        // Three Valor tiers crossed with no/thin/thick shields. Low and half also cross 50/100.
                        if (t <= 54) {
                            int trial = (t - 1) / 6;
                            int age = (t - 1) % 6;
                            int before = switch (trial / 3) { case 0 -> 40; case 1 -> 90; default -> 100; };
                            int shield = switch (trial % 3) { case 0 -> 0; case 1 -> 40; default -> 200; };
                            if (age == 0) {
                                a1.setYRot(0);
                                a1Enemy1.setHealth(HP);
                                a1Enemy2.setHealth(HP);
                                ModShieldSystem.clearFor(a1Enemy1);
                                if (shield > 0) ModShieldSystem.grantMaxSource(a1Enemy1, "test_q", shield, 100);
                                SENT_PACKETS.computeIfAbsent(a1.getUUID(), id -> new ArrayList<>()).clear();
                                SENT_PACKETS.computeIfAbsent(a1Observer.getUUID(), id -> new ArrayList<>()).clear();
                                ChixiaoValor.setValor(a1, before);
                                PlayerDataProvider.get(a1).setCooldown("g2_chixiao_n1", 0);
                                SkillSystem.cast(a1, CharacterType.SLOT_Q);
                                h.assertTrue(hasOwnerVfxKind(a1Observer, a1.getId(), 2, AbilityVfxGeometry.CHARGE, 100),
                                        "A1: Public 100 degree warning precedes the strike");
                                a1.setYRot(180);
                            }
                            if (age < MountainCleaveSkill.WINDUP_TICKS) {
                                near(h, a1Enemy1.getHealth(), HP, "A1: No damage during windup");
                                near(h, ModShieldSystem.value(a1Enemy1), shield, "A1: No shatter during windup");
                            } else if (age == MountainCleaveSkill.WINDUP_TICKS) {
                                verifyCleave(h, a1, a1Observer, a1Enemy1, before, shield);
                                near(h, HP - a1Enemy2.getHealth(), 88, "A1: Same cone, unshielded second hero");
                                near(h, HP - a1Occluded.getHealth(), 0, "A1: Pillar blocks third hero");
                            }
                        }
                        if (t == 55) {
                            a1.setYRot(0);
                            a1Enemy1.setHealth(HP);
                            PlayerDataProvider.get(a1).setCooldown("g2_chixiao_n1", 0);
                            SkillSystem.cast(a1, CharacterType.SLOT_Q);
                            h.assertTrue(AbilityRuntime.channeling(a1), "A1: Interruptible Q started");
                            AbilityRuntime.cancel(a1);
                        }
                        if (t == 60) {
                            near(h, a1Enemy1.getHealth(), HP, "A1: Cancelled Q never strikes");
                            ModShieldSystem.grantMaxSource(a1Enemy1, "plain", 200, 100);
                            SENT_PACKETS.get(a1.getUUID()).clear();
                            DamageCalc.dealDamage(a1, a1Enemy1, 40, DamageCalc.Kind.PHYSICAL);
                            near(h, ModShieldSystem.value(a1Enemy1), 160, "A1: Plain hit absorbed");
                            h.assertTrue(!hasSound(a1, SoundEvents.SHIELD_BREAK) && !hasSound(a1, SoundEvents.GRINDSTONE_USE),
                                    "A1: Plain absorption never plays shatter audio");
                        }

                        if (t == 62) {
                            a1.setYRot(0);
                            a1Enemy1.setHealth(HP);
                            ModShieldSystem.clearFor(a1Enemy1);
                            ModShieldSystem.grantMaxSource(a1Enemy1, "slow", 200, 100);
                            ChixiaoValor.setValor(a1, 49);
                            PlayerDataProvider.get(a1).setCooldown("g2_chixiao_n1", 0);
                            com.myriad.character.ability.ActionTime.apply(a1.getUUID(), a1Enemy1.getUUID(),
                                    "slowQ", .5, a1.level().getGameTime() + 9);
                            SkillSystem.cast(a1, CharacterType.SLOT_Q);
                        }
                        if (t == 69) {
                            near(h, ModShieldSystem.value(a1Enemy1), 200, "A1: Half-speed windup has not struck yet");
                            ChixiaoValor.setValor(a1, 50);
                        }
                        if (t == 70) {
                            near(h, HP - a1Enemy1.getHealth(), 5.6, "A1: At 8 ticks the strike reads 50 Valor");
                        }

                        if (t == 80) {
                            // Sample from an opponent across the same pillar as Q.
                            PlayerDataProvider.get(a1Enemy1).setCharacterId("chixiao");
                            PlayerDataProvider.get(a1Occluded).setCharacterId("chixiao");
                            ChixiaoValor.setValor(a1Occluded, 100);
                            int[] levels = {49, 50, 99, 100};
                            for (int i = 0; i < levels.length; i++) {
                                ChixiaoValor.setValor(a1Enemy1, levels[i]);
                                var bars = VisionSystem.healthSnapshot(a1).entries();
                                var blade = bars.stream().filter(e -> e.entityId() == a1Enemy1.getId()).findFirst().orElseThrow();
                                h.assertTrue(!blade.ally() && blade.inlays() == i + 1 && blade.resource() == EnemyHealthPayload.Resource.MANA,
                                        "A1: Public blade tier and mana survive observer filtering");
                                h.assertTrue(bars.stream().noneMatch(e -> e.entityId() == a1Occluded.getId()),
                                        "A1: Pillar hides the other hero's blade tier");
                            }
                        }

                        // --- Arena 2: W 7.5b Dash, Multi-hit, Empty, Graze, Wall-Stop, Cancel (no stomp!) ---
                        if (t == 1) {
                            SENT_PACKETS.computeIfAbsent(a2.getUUID(), id -> new ArrayList<>()).clear();
                            SENT_PACKETS.computeIfAbsent(a2Observer.getUUID(), id -> new ArrayList<>()).clear();
                            SENT_PACKETS.computeIfAbsent(a2Empty.getUUID(), id -> new ArrayList<>()).clear();
                            SENT_PACKETS.computeIfAbsent(a2Wall.getUUID(), id -> new ArrayList<>()).clear();
                            SENT_PACKETS.computeIfAbsent(a2Canceled.getUUID(), id -> new ArrayList<>()).clear();
                            SkillSystem.cast(a2, CharacterType.SLOT_W);
                            SkillSystem.cast(a2Empty, CharacterType.SLOT_W);
                            SkillSystem.cast(a2Wall, CharacterType.SLOT_W);
                            SkillSystem.cast(a2Canceled, CharacterType.SLOT_W);
                        }
                        if (t == 3) {
                            // Apply stun mid-dash to verify controlled interruption cancels stomp.
                            PlayerDataProvider.get(a2Canceled).setBuff("g1_stun", 15);
                        }
                        if (t == 10) {
                            double a2EndZ = a2.position().z - origins[2].z;
                            double a2EmptyEndZ = a2Empty.position().z - origins[2].z;
                            double a2WallEndZ = a2Wall.position().z - origins[2].z;
                            double a2CancelEndZ = a2Canceled.position().z - (origins[2].z + 10.0);
                            System.out.println("[MYRIAD-CHIXIAO-W] hitEndZ=" + a2EndZ + " emptyEndZ=" + a2EmptyEndZ
                                    + " wallEndZ=" + a2WallEndZ + " cancelEndZ=" + a2CancelEndZ
                                    + " valor=" + ChixiaoValor.valor(a2)
                                    + " wallBehindMoved=" + Math.abs(a2WallBehind.getZ() - a2WallBehindStartZ)
                                    + " grazeMovedX=" + Math.abs(a2Graze.getX() - a2GrazeStartX));
                            near(h, a2EndZ, 7.5, "A2: W dashes 7.5 blocks forward");
                            h.assertTrue(ChixiaoValor.valor(a2) == 20, "A2: W hitting 2 heroes grants +20 Valor once: " + ChixiaoValor.valor(a2));
                            near(h, HP - a2Hero.getHealth(), 55.0, "A2: W deals 55 physical along path");
                            near(h, HP - a2Hero2.getHealth(), 55.0, "A2: W hits 2nd hero along path");
                            near(h, a2Hero.getAttributeValue(Attributes.MOVEMENT_SPEED) / a2HeroBaseMs, 0.65, "A2: W applies 35% slow");
                            near(h, a2Hero2.getAttributeValue(Attributes.MOVEMENT_SPEED) / a2HeroBaseMs, 0.65, "A2: W slows 2nd hero 35%");
                            h.assertTrue(a2EndEnemy.getZ() < origins[2].z + 9.5,
                                    "A2: W endpoint 3.5b stomp pulls enemy inward: z=" + (a2EndEnemy.getZ() - origins[2].z));
                            h.assertTrue(!hasSound(a2, SoundEvents.LAVA_EXTINGUISH),
                                    "A2: W must never play a Valor vent sound");
                            float hpBefore = a2.getHealth();
                            a2.damageCooldownTime = 0;
                            DamageCalc.dealDamage(a2Hero, a2, 100, DamageCalc.Kind.PHYSICAL);
                            near(h, hpBefore - a2.getHealth(), 85.0, "A2: W hero hit grants 1.5s 15% non-true DR");
                            SkillSystem.cast(a2, CharacterType.SLOT_W);
                            near(h, a2.position().z - origins[2].z, 7.5, "A2: W has NO return-to-origin recast");

                            // Empty dash completes with stomp and 0 Valor; graze target pulled by stomp, not dash-hit.
                            near(h, a2EmptyEndZ, 7.5, "A2: Empty W reaches 7.5 blocks");
                            h.assertTrue(ChixiaoValor.valor(a2Empty) == 0, "A2: Empty W grants 0 Valor");
                            h.assertTrue(hasOwnerVfxKind(a2Observer, a2Empty.getId(), 3, AbilityVfxGeometry.BURST, 360),
                                    "A2: Empty W triggers stomp burst at endpoint");
                            near(h, HP - a2Graze.getHealth(), 0.0, "A2: Graze target outside dash hitbox takes no dash damage");
                            h.assertTrue(a2Graze.getX() < a2GrazeStartX,
                                    "A2: Graze target within 3.5b of empty stop is pulled inward by stomp");

                            // Wall-stopped W halts before wall, stomps at actual stop, and does not pull enemy through wall.
                            h.assertTrue(a2WallEndZ < 4.0 && a2WallEndZ > 1.0, "A2: Wall-stopped W stops before z=4 wall: " + a2WallEndZ);
                            h.assertTrue(hasOwnerVfxKind(a2Observer, a2Wall.getId(), 3, AbilityVfxGeometry.BURST, 360),
                                    "A2: Wall-stopped W triggers stomp dust at actual stop");
                            near(h, a2WallBehind.getZ(), a2WallBehindStartZ,
                                    "A2: Wall blocks W stomp pull behind wall (no through-wall pull)");

                            // Stun-canceled W must NOT trigger endpoint stomp burst.
                            h.assertTrue(a2CancelEndZ < 7.0, "A2: Stun-canceled W stops early: " + a2CancelEndZ);
                            h.assertTrue(!hasOwnerVfxKind(a2Observer, a2Canceled.getId(), 3, AbilityVfxGeometry.BURST, 360),
                                    "A2: Stun-canceled W must NOT trigger endpoint stomp");
                        }

                        // --- Arena 3: E-A Brace (35% DR + 2x Valor) + Mandatory Vent Shield + Center TRUE & Stun vs Side PHYS ---
                        if (t == 1) {
                            SENT_PACKETS.computeIfAbsent(a3Observer.getUUID(), id -> new ArrayList<>()).clear();
                            SkillSystem.cast(a3, CharacterType.SLOT_E);
                        }
                        if (t == 5) {
                            h.assertTrue(ChixiaoValor.isBracing(a3), "A3: E-A stays in brace during 0.8s window");
                            float hpBefore = a3.getHealth();
                            a3.damageCooldownTime = 0;
                            DamageCalc.dealDamage(a3Center, a3, 200, DamageCalc.Kind.PHYSICAL);
                            near(h, hpBefore - a3.getHealth(), 130.0, "A3: E-A brace reduces incoming non-true damage by 35%");
                            int v = ChixiaoValor.valor(a3);
                            h.assertTrue(v >= 64 && v <= 65, "A3: E-A brace doubles damage-taken Valor (~65): " + v);
                            a3Vented[0] = v;
                        }
                        if (t == 12) {
                            h.assertTrue(!BasicAttackSystem.canAttackNow(a3, PlayerDataProvider.get(a3)), "A3: brace blocks attacks");
                            int token = AbilityRuntime.castToken(a3);
                            SkillSystem.cast(a3, CharacterType.SLOT_Q);
                            h.assertTrue(AbilityRuntime.castToken(a3) == token, "A3: brace blocks Q");
                        }
                        ModShieldSystem.tick(a3);
                        if (shieldStart[0] < 0 && ChixiaoValor.maShield(a3) > 0) {
                            shieldStart[0] = t;
                            h.assertTrue(BasicAttackSystem.canAttackNow(a3, PlayerDataProvider.get(a3)), "A3: attacks resume on payoff");
                            h.assertTrue(AbilityRuntime.canStartManualCast(a3, FirstGroupSkills.byId("g2_chixiao_n1")), "A3: Q resumes on payoff");
                            double initial = 70.0 + 3.0 * a3Vented[0];
                            near(h, ModShieldSystem.value(a3), initial, "A3: E-A grants full shield");
                            near(h, ChixiaoValor.maShield(a3), initial, "A3: shield isolated under ma source");
                        }
                        if (t == shieldStart[0] + 20 && shieldStart[0] >= 0) {
                            near(h, ChixiaoValor.maShield(a3), (70.0 + 3.0 * a3Vented[0]) / 2, "A3: half shield after 1s");
                        }
                        if (t == shieldStart[0] + 40) {
                            near(h, ChixiaoValor.maShield(a3), 0, "A3: shield expires after 2s");
                        }
                        if (t == 20) {
                            int v = a3Vented[0];
                            h.assertTrue(shieldStart[0] >= 0 && !ChixiaoValor.isBracing(a3), "A3: E-A resolves after brace");
                            h.assertTrue(ChixiaoValor.valor(a3) == 0, "A3: E-A vents all Valor at brace end");
                            near(h, ChixiaoValor.pbShield(a3), 0.0, "A3: E-A shield never leaks into pb source");
                            // a3Center (100 PD = 0.5x phys): 75*0.5 + v*1.2(TRUE)
                            near(h, HP - a3Center.getHealth(), 37.5 + 1.2 * v, "A3: E-A 2.2b center sweetspot converts Valor damage to TRUE");
                            h.assertTrue(PlayerDataProvider.get(a3Center).getBuff("g1_stun") >= 12, "A3: E-A center stuns for 15t");
                            // a3Side (100 PD = 0.5x phys): (75 + v*1.2)*0.5
                            near(h, HP - a3Side.getHealth(), (75.0 + 1.2 * v) * 0.5, "A3: E-A side cone deals physical (not true) damage");
                            h.assertTrue(PlayerDataProvider.get(a3Side).getBuff("g1_stun") == 0, "A3: E-A side cone does NOT stun");
                            h.assertTrue(hasOwnerVfxKind(a3Observer, a3.getId(), 4, AbilityVfxGeometry.BEAM, CrimsonParrySkill.SWEETSPOT_STUN_ANGLE),
                                    "A3: E-A triggered stun emits SWEETSPOT_STUN_ANGLE beam");
                            System.out.println("[MYRIAD-CHIXIAO-EA] case=hit_high vented=" + v
                                    + " maShield=" + ChixiaoValor.maShield(a3)
                                    + " pbShield=" + ChixiaoValor.pbShield(a3)
                                    + " centerStun=" + PlayerDataProvider.get(a3Center).getBuff("g1_stun")
                                    + " sideStun=" + PlayerDataProvider.get(a3Side).getBuff("g1_stun"));
                        }

                        // --- Arena 4: E-B Vent Scaling + >=50 Sunder & 35% Shatter + 100 Valor 4b Quake & Root ---
                        if (t == 1) {
                            SENT_PACKETS.computeIfAbsent(a4.getUUID(), id -> new ArrayList<>()).clear();
                            SENT_PACKETS.computeIfAbsent(a4Observer.getUUID(), id -> new ArrayList<>()).clear();
                            ModShieldSystem.grantMaxSource(a4Hero, "test_eb", 200, 200);
                            ChixiaoValor.setValor(a4, 100);
                            SkillSystem.cast(a4, CharacterType.SLOT_E);
                        }
                        if (t == 12) {
                            h.assertTrue(ChixiaoValor.valor(a4) == 0, "A4: E-B vents all Valor");
                            // 35% of 200 shattered -> 130 shield left; 85*1.80=153 -> consumes 130 shield + 23 HP; then 4b quake deals 61.2*1.15(Sunder)=70.38 -> 93.38 HP
                            near(h, ModShieldSystem.value(a4Hero), 0.0, "A4: E-B >=50 shatters 35% shield then breaks remainder");
                            near(h, HP - a4Hero.getHealth(), 93.38, "A4: E-B 100 Valor deals +80% (153) + Sundered quake (70.38)");
                            h.assertTrue(ChixiaoValor.isSunderedBy(a4, a4Hero), "A4: E-B >=50 applies 4s Sunder mark");
                            // 4b quake at a4Hero hits a4Side for 40% of 153 = 61.2 + 12t root
                            near(h, HP - a4Side.getHealth(), 61.2, "A4: E-B 100 Valor triggers 4b quake (40% AoE)");
                            h.assertTrue(PlayerDataProvider.get(a4Side).getBuff("g1_root") >= 6, "A4: E-B 100 Valor quake roots for 12t");
                            h.assertTrue(hasOwnerVfxKind(a4Observer, a4.getId(), 5, AbilityVfxGeometry.ARC, RendingWaveSkill.WAVE_FULL_ANGLE),
                                    "A4: E-B full Valor emits WAVE_FULL_ANGLE wave front");
                            h.assertTrue(hasOwnerVfxKind(a4Observer, a4.getId(), 5, AbilityVfxGeometry.BURST, MountainCleaveSkill.SHATTER_CRACK_ANGLE),
                                    "A4: E-B 35% shatter emits partial crack burst before damage");
                            h.assertTrue(hasSound(a4, SoundEvents.GRINDSTONE_USE),
                                    "A4: E-B 35% shatter plays grindstone crack sound");
                            h.assertTrue(hasOwnerVfxKind(a4Observer, a4.getId(), 5, AbilityVfxGeometry.SEAL, RendingWaveSkill.SUNDER_MARK_ANGLE),
                                    "A4: E-B hero hit emits SUNDER_MARK_ANGLE seal");
                            float hpBefore = a4Hero.getHealth();
                            DamageCalc.dealDamage(a4, a4Hero, 100, DamageCalc.Kind.PHYSICAL);
                            near(h, hpBefore - a4Hero.getHealth(), 115.0, "A4: E-B Sunder amplifies Chixiao damage by +15%");
                        }

                        // --- Arena 5: P-A 49/50/99/100 TRUE + Vent Snapshot & Retained 20 + 60t MS/AS Expiry ---
                        if (t == 1) {
                            ChixiaoValor.setValor(a5, 49);
                            AbilityRuntime.hit(a5, a5Enemy, 1, true, "", true, 0);
                            near(h, HP - a5Enemy.getHealth(), 0.0, "A5: P-A 49 Valor basic adds NO TRUE damage");
                        }
                        if (t == 5) {
                            a5Enemy.setHealth(HP);
                            ChixiaoValor.setValor(a5, 50);
                            AbilityRuntime.hit(a5, a5Enemy, 1, true, "", true, 0);
                            near(h, HP - a5Enemy.getHealth(), 14.0, "A5: P-A 50 Valor basic adds 14 TRUE damage");
                        }
                        if (t == 9) {
                            a5Enemy.setHealth(HP);
                            ChixiaoValor.setValor(a5, 99);
                            AbilityRuntime.hit(a5, a5Enemy, 1, true, "", true, 0);
                            near(h, HP - a5Enemy.getHealth(), 14.0, "A5: P-A 99 Valor basic stays 14 TRUE (not doubled)");
                        }
                        if (t == 13) {
                            a5Enemy.setHealth(HP);
                            ChixiaoValor.setValor(a5, 100);
                            AbilityRuntime.hit(a5, a5Enemy, 1, true, "", true, 0);
                            near(h, HP - a5Enemy.getHealth(), 28.0, "A5: P-A 100 Valor basic doubles TRUE damage to 28");
                        }
                        if (t == 17) {
                            ChixiaoValor.setValor(a5, 80);
                            SkillSystem.cast(a5, CharacterType.SLOT_E);
                            var d5 = PlayerDataProvider.get(a5);
                            h.assertTrue(ChixiaoValor.valor(a5) == 20, "A5: P-A retains 20 Valor after venting >=50: " + ChixiaoValor.valor(a5));
                            h.assertTrue(ChixiaoValor.lastVentAmount(a5) == 80 && ChixiaoValor.lastVentRetained(a5) == 20
                                    && d5.getBuff(ChixiaoValor.COUNTER_LAST_VENT) == 80
                                    && d5.getBuff(ChixiaoValor.COUNTER_LAST_RETAINED) == 20
                                    && d5.getBuff(ChixiaoValor.BUFF_PA_BURST) >= 55,
                                    "A5: P-A syncs spend snapshot (80 -> 20) and 3s burst timer");
                            h.assertTrue(a5.getAttributeValue(Attributes.MOVEMENT_SPEED) > a5BaseMs * 1.12,
                                    "A5: P-A grants +15% MS after venting >=50");
                            h.assertTrue(a5.getAttributeValue(ModAttributes.ATTACK_SPEED) > a5BaseAs * 1.12,
                                    "A5: P-A grants +15% AS after venting >=50");
                        }
                        if (t == 25) {
                            ChixiaoValor.addValor(a5, 12, true);
                            h.assertTrue(ChixiaoValor.valor(a5) == 32
                                    && ChixiaoValor.lastVentAmount(a5) == 80
                                    && ChixiaoValor.lastVentRetained(a5) == 20,
                                    "A5: Subsequent gain (20->32) stays distinct from spend snapshot (80->20)");
                        }
                        if (t == 80) {
                            var d5 = PlayerDataProvider.get(a5);
                            near(h, a5.getAttributeValue(Attributes.MOVEMENT_SPEED), a5BaseMs,
                                    "A5: P-A MS bonus expires after 60t");
                            near(h, a5.getAttributeValue(ModAttributes.ATTACK_SPEED), a5BaseAs,
                                    "A5: P-A AS bonus expires after 60t");
                            h.assertTrue(d5.getBuff(ChixiaoValor.BUFF_PA_BURST) == 0
                                    && ChixiaoValor.lastVentAmount(a5) == 0
                                    && ChixiaoValor.lastVentRetained(a5) == 0,
                                    "A5: P-A burst window and spend snapshot clear after 60t");
                        }

                        // --- Arena 6: P-B Low-HP Valor Boost + <=50% HP Vent >=50 + Drop <=40% + 200t ICD + Shield Source Isolation ---
                        if (t == 1) {
                            a6.setHealth(500); // 50% missing HP -> +60% Valor gain (4.0 / 1% maxHP)
                            a6.damageCooldownTime = 0;
                            DamageCalc.dealDamage(a6Enemy, a6, 50, DamageCalc.Kind.PHYSICAL);
                            // 5% maxHP * 4.0 = 20 Valor; HP=450 (>40%, so no 40% trigger yet)
                            h.assertTrue(ChixiaoValor.valor(a6) == 20, "A6: P-B boosts Valor gain by +12%/10% missing HP: " + ChixiaoValor.valor(a6));
                            near(h, ModShieldSystem.value(a6), 0.0, "A6: Staying above 40% HP does not trigger emergency shield");

                            // Full-HP baseline on a6Drop for equal 50 dmg (12.5 -> 12 Valor, no bonus).
                            a6Drop.setHealth(HP);
                            a6Drop.damageCooldownTime = 0;
                            DamageCalc.dealDamage(a6Enemy, a6Drop, 50, DamageCalc.Kind.PHYSICAL);
                            h.assertTrue(ChixiaoValor.valor(a6Drop) == 12,
                                    "A6: Full-HP equal damage grants baseline 12 Valor: " + ChixiaoValor.valor(a6Drop));
                        }
                        if (t == 5) {
                            ChixiaoValor.setValor(a6, 60);
                            SkillSystem.cast(a6, CharacterType.SLOT_E); // vents 60 >= 50 while HP=450 (<=50%)
                            near(h, ModShieldSystem.value(a6), 95.0, "A6: P-B <=50% HP vent >=50 grants 95 shield");
                            near(h, ChixiaoValor.pbShield(a6), 95.0, "A6: P-B shield tracked separately from parry shield");
                            near(h, ChixiaoValor.maShield(a6), 0.0, "A6: E-B vent grants no Crimson Parry shield");
                            near(h, a6.getHealth(), 494.0, "A6: P-B heals 8% missing HP (450 + 0.08*550 = 494)");
                            h.assertTrue(PlayerDataProvider.get(a6).getBuff("g2_chixiao_pb_cd") >= 195,
                                    "A6: P-B sets 200t ICD");

                            // Drop <=40% path on a6Drop: 450 -> 380 triggers emergency shield + heal + E-A brace.
                            a6Drop.setHealth(450);
                            a6Drop.damageCooldownTime = 0;
                            DamageCalc.dealDamage(a6Enemy, a6Drop, 70, DamageCalc.Kind.PHYSICAL);
                            near(h, ChixiaoValor.pbShield(a6Drop), 95.0, "A6: Drop <=40% HP triggers P-B emergency shield (95)");
                            near(h, a6Drop.getHealth(), 429.6, "A6: Drop <=40% HP heals 8% missing (380 + 0.08*620 = 429.6)");
                            h.assertTrue(PlayerDataProvider.get(a6Drop).getBuff("g2_chixiao_pb_cd") >= 195,
                                    "A6: Drop <=40% path sets 200t ICD");
                            // Cast E-A while P-B emergency shield is active to verify shield source separation.
                            ChixiaoValor.setValor(a6Drop, 50);
                            SkillSystem.cast(a6Drop, CharacterType.SLOT_E);
                        }
                        if (t == 22) {
                            near(h, ChixiaoValor.pbShield(a6Drop), 95.0, "A6: P-B emergency shield stays intact after E-A finishes");
                            near(h, ChixiaoValor.maShield(a6Drop), 220, "A6: E-A at 50 Valor adds 15% max HP independently of P-B");
                            // Inside 200t ICD: dropping <=40% again must NOT re-trigger P-B shield.
                            a6Drop.setHealth(350);
                            ModShieldSystem.removeSource(a6Drop, ChixiaoValor.pbShieldSource(a6Drop));
                            a6Drop.damageCooldownTime = 0;
                            DamageCalc.dealDamage(a6Enemy, a6Drop, 20, DamageCalc.Kind.PHYSICAL);
                            near(h, ChixiaoValor.pbShield(a6Drop), 0.0, "A6: P-B ICD blocks re-trigger while on 10s cooldown");
                        }

                        // --- Arena 7: U-A 50% Shatter + 28% TRUE Execute + Kill Refill 100 Valor & Free Recast ---
                        if (t == 1) {
                            SENT_PACKETS.computeIfAbsent(a7.getUUID(), id -> new ArrayList<>()).clear();
                            SENT_PACKETS.computeIfAbsent(a7Observer.getUUID(), id -> new ArrayList<>()).clear();
                            SENT_PACKETS.computeIfAbsent(a7Rules.getUUID(), id -> new ArrayList<>()).clear();
                            ChixiaoValor.setValor(a7, 100);
                            a7.setYRot(0);
                            a7.setXRot((float) Math.toDegrees(Math.atan2(a7.getEyeHeight(), 6.0)));
                            SkillSystem.cast(a7, CharacterType.SLOT_R);
                            AbilityRuntime.confirm(a7);
                            h.assertTrue(AbilityRuntime.moving(a7), "A7: U-A leap started");

                            // Threshold check (0 Valor -> 16% execute line: 159 TRUE vs 160/161 PHYS; none killed => no recast cue).
                            ChixiaoValor.setValor(a7Thresh, 0);
                            a7ThLow.setHealth(159);
                            a7ThEq.setHealth(160);
                            a7ThHigh.setHealth(161);
                            // Attribution checks: ally kill & unmarked kill never grant refresh.
                            ChixiaoValor.markUaTarget(a7Rules, a7Marked);
                            ChixiaoValor.onHeroKilled(a7Ally, a7Marked);
                            ChixiaoValor.onHeroKilled(a7Rules, a7Unmarked);
                            h.assertTrue(!ChixiaoValor.hasUaRecast(a7Rules) && countPublicVfx(a7Rules, 6, AbilityVfxGeometry.SEAL, UnreturningLeapSkill.RECAST_READY_ANGLE) == 0,
                                    "A7: Ally kill and unmarked kill never unlock U-A recast");
                            // Land threshold leap at t=15 via direct look toward z=4.4.
                            a7Thresh.setYRot(0);
                            a7Thresh.setXRot((float) Math.toDegrees(Math.atan2(a7Thresh.getEyeHeight(), 4.4)));
                            SkillSystem.cast(a7Thresh, CharacterType.SLOT_R);
                            AbilityRuntime.confirm(a7Thresh);
                        }
                        if (t == 18) {
                            // Victim1 had 200 HP (<28% of 1000) & 200 shield: 50% shatter -> 100 shield, then 317.04 TRUE execute -> lethal kill (TrainingMode revives to 20 HP)!
                            h.assertTrue(!a7Victim1.isAlive() || a7Victim1.getHealth() <= 20.0f,
                                    "A7: U-A 100-Valor TRUE execute kills 20% HP shielded hero through 100 PD: hp=" + a7Victim1.getHealth());
                            h.assertTrue(hasOwnerVfxKind(a7Observer, a7.getId(), 6, AbilityVfxGeometry.BURST, MountainCleaveSkill.SHATTER_CRACK_ANGLE),
                                    "A7: U-A 50% shatter emits partial crack burst");
                            h.assertTrue(hasSound(a7, SoundEvents.GRINDSTONE_USE),
                                    "A7: U-A 50% shatter plays grindstone crack sound");
                            h.assertTrue(hasOwnerVfxKind(a7Observer, a7.getId(), 6, AbilityVfxGeometry.BURST, UnreturningLeapSkill.EXECUTE_HIT_ANGLE),
                                    "A7: U-A TRUE execute emits EXECUTE_HIT_ANGLE burst");
                            h.assertTrue(ChixiaoValor.valor(a7) == 100, "A7: U-A kill refills Valor to 100: " + ChixiaoValor.valor(a7));
                            h.assertTrue(ChixiaoValor.hasUaRecast(a7) && ChixiaoValor.uaRefreshesUsed(a7) == 1,
                                    "A7: U-A kill unlocks 8s free recast (refresh 1/2)");
                            h.assertTrue(countPublicVfx(a7, 6, AbilityVfxGeometry.SEAL, UnreturningLeapSkill.RECAST_READY_ANGLE) == 1,
                                    "A7: 1st U-A refresh sends exactly one RECAST_READY_ANGLE cue");
                            h.assertTrue(hasOwnerVfxKind(a7Observer, a7.getId(), 6, AbilityVfxGeometry.SEAL,
                                    UnreturningLeapSkill.RECAST_READY_ANGLE), "A7: Observer sees granted reset");
                            a7ManaBeforeRecast[0] = PlayerDataProvider.get(a7).getMana();
                            a7.setYRot(0);
                            a7.setXRot((float) Math.toDegrees(Math.atan2(a7.getEyeHeight(), 6.0)));
                            SkillSystem.cast(a7, CharacterType.SLOT_R);
                            AbilityRuntime.confirm(a7);
                            near(h, PlayerDataProvider.get(a7).getMana(), a7ManaBeforeRecast[0], "A7: U-A refreshed recast costs 0 mana");

                            // Threshold check (0 Valor => 16% = 160 HP; 159 is TRUE execute, 160 & 161 are physical 0.5x).
                            h.assertTrue(!a7ThLow.isAlive() || a7ThLow.getHealth() <= 20.0f,
                                    "A7: Empty-Valor 159 HP (<16%) takes TRUE execute: hp=" + a7ThLow.getHealth());
                            near(h, 160.0 - a7ThEq.getHealth(), a7ThBasePhys, "A7: Empty-Valor 160 HP (==16%) takes PHYS (not TRUE)");
                            near(h, 161.0 - a7ThHigh.getHealth(), a7ThBasePhys, "A7: Empty-Valor 161 HP (>16%) takes PHYS (not TRUE)");
                            // Mid-window (t=18 <= 30) kill of marked hero grants refresh!
                            ChixiaoValor.onHeroKilled(a7Rules, a7Marked);
                            h.assertTrue(ChixiaoValor.hasUaRecast(a7Rules) && ChixiaoValor.valor(a7Rules) == 100
                                    && countPublicVfx(a7Rules, 6, AbilityVfxGeometry.SEAL, UnreturningLeapSkill.RECAST_READY_ANGLE) == 1,
                                    "A7: Kill within 1.5s window refreshes Valor to 100 and emits RECAST_READY_ANGLE");
                            // Reset rules actor for expired-window test at t=35.
                            ChixiaoValor.clear(a7Rules);
                            ChixiaoValor.markUaTarget(a7Rules, a7Unmarked);
                        }
                        if (t == 36) {
                            h.assertTrue(!a7Victim2.isAlive() || a7Victim2.getHealth() <= 20.0f, "A7: U-A recast kills 2nd hero: hp=" + a7Victim2.getHealth());
                            h.assertTrue(ChixiaoValor.valor(a7) == 100 && ChixiaoValor.uaRefreshesUsed(a7) == 2
                                    && ChixiaoValor.hasUaRecast(a7),
                                    "A7: 2nd U-A kill refills 100 Valor and unlocks 2nd/final refresh");
                            h.assertTrue(countPublicVfx(a7, 6, AbilityVfxGeometry.SEAL, UnreturningLeapSkill.RECAST_READY_ANGLE) == 2,
                                    "A7: 2nd U-A refresh emits 2nd RECAST_READY_ANGLE cue");
                            // 3rd marked kill hits refresh cap (2) and emits no 3rd cue.
                            ChixiaoValor.markUaTarget(a7, a7Victim3);
                            ChixiaoValor.onHeroKilled(a7, a7Victim3);
                            h.assertTrue(ChixiaoValor.uaRefreshesUsed(a7) == 2
                                    && countPublicVfx(a7, 6, AbilityVfxGeometry.SEAL, UnreturningLeapSkill.RECAST_READY_ANGLE) == 2,
                                    "A7: 3rd kill respects max-2 refresh cap and sends NO 3rd cue");
                            System.out.println("[MYRIAD-CHIXIAO-UA] refreshes=" + ChixiaoValor.uaRefreshesUsed(a7)
                                    + " cues=" + countPublicVfx(a7, 6, AbilityVfxGeometry.SEAL, UnreturningLeapSkill.RECAST_READY_ANGLE)
                                    + " thEqHp=" + a7ThEq.getHealth() + " thHighHp=" + a7ThHigh.getHealth());
                        }
                        if (t == 50) {
                            // 50 - 18 = 32 > UA_KILL_WINDOW_TICKS (30): expired window must NOT refresh.
                            long cuesBefore = countPublicVfx(a7Rules, 6, AbilityVfxGeometry.SEAL, UnreturningLeapSkill.RECAST_READY_ANGLE);
                            ChixiaoValor.onHeroKilled(a7Rules, a7Unmarked);
                            h.assertTrue(!ChixiaoValor.hasUaRecast(a7Rules)
                                    && countPublicVfx(a7Rules, 6, AbilityVfxGeometry.SEAL, UnreturningLeapSkill.RECAST_READY_ANGLE) == cuesBefore,
                                    "A7: Kill after 1.5s window (32t) must NOT refresh U-A");
                        }
                        // Shield remaining after 50% shatter keeps all three subjects alive across the boundary.
                        if (t == 55 || t == 85) {
                            int valor = t == 55 ? 50 : 100;
                            ChixiaoValor.clear(a7Thresh);
                            ChixiaoValor.setValor(a7Thresh, valor);
                            a7Thresh.setPos(origins[7].add(-8, 0, 8));
                            PlayerDataProvider.get(a7Thresh).setCooldown(uaSkill.getId(), 0);
                            for (int i = 0; i < thresholds.size(); i++) {
                                var target = thresholds.get(i);
                                target.setHealth((valor == 50 ? 220 : 280) + i - 1);
                                ModShieldSystem.clearFor(target);
                                ModShieldSystem.grantMaxSource(target, "threshold", 800, 100);
                            }
                            SkillSystem.cast(a7Thresh, CharacterType.SLOT_R);
                            AbilityRuntime.confirm(a7Thresh);
                            h.assertTrue(AbilityRuntime.moving(a7Thresh), "A7: Boundary leap accepted");
                        }
                        if (t == 72 || t == 102) {
                            float physical = a7ThBasePhys * (t == 72 ? 1.3f : 1.6f);
                            for (int i = 0; i < thresholds.size(); i++) {
                                near(h, 400 - ModShieldSystem.value(thresholds.get(i)), physical * (i == 0 ? 2 : 1),
                                        "A7: Only strictly below " + (t == 72 ? "22%" : "28%") + " executes, index=" + i);
                            }
                            h.assertTrue(!ChixiaoValor.hasUaRecast(a7Thresh), "A7: Nonlethal execute does not refresh");
                        }
                        if (t == 196) {
                            // 160t recast window from 2nd kill (t=32 -> t=192) must expire cleanly.
                            h.assertTrue(!ChixiaoValor.hasUaRecast(a7) && ChixiaoValor.uaRefreshesUsed(a7) == 0
                                    && PlayerDataProvider.get(a7).getBuff(ChixiaoValor.BUFF_UA_RECAST) == 0,
                                    "A7: U-A recast expires cleanly after 160t");
                        }

                        // --- Arena 8: U-B Roar + >=60 Valor + +25% Shield + Slow Immune + 40% Tenacity + 4x 5.5b Shatter Cleave ---
                        verifyParryLayers(h, t, parryTank, parryFull, a8Attacker);
                        if (t == 1) {
                            SENT_PACKETS.computeIfAbsent(a8Observer.getUUID(), id -> new ArrayList<>()).clear();
                            ChixiaoValor.setValor(a8, 50);
                            SkillSystem.cast(a8, CharacterType.SLOT_R);
                            near(h, ModShieldSystem.value(a8), a8ShieldBase * 1.25, "A8: U-B >=50 Valor on cast boosts shield by +25%");
                            near(h, ChixiaoValor.ubShield(a8), a8ShieldBase * 1.25, "A8: U-B shield tracked independently under ub source");
                            h.assertTrue(ChixiaoValor.valor(a8) >= 60, "A8: U-B keeps/boosts Valor >=60 without venting");
                            h.assertTrue(ChixiaoValor.isWarGodActive(a8) && ChixiaoValor.isSlowImmune(a8)
                                    && ChixiaoValor.remainingUbCleaves(a8) == 4,
                                    "A8: U-B enters 6s War God form with 4 cleaves & slow immunity");
                            h.assertTrue(hasOwnerVfxKind(a8Observer, a8.getId(), 7, AbilityVfxGeometry.SEAL, 4),
                                    "A8: U-B cast emits exact 4-tick SEAL");
                            near(h, HP - a8RoarEnemy.getHealth(), a8RoarBase, "A8: U-B 5b roar deals primary physical damage");
                            var atkCtx = AbilityRuntime.context(a8Attacker, FirstGroupSkills.node("chixiao", 2));
                            atkCtx.slow(a8, 0.50f, 30);
                            near(h, a8.getAttributeValue(Attributes.MOVEMENT_SPEED), a8BaseMs, "A8: U-B War God form is immune to slows");
                            atkCtx.root(a8, 20, true);
                            h.assertTrue(PlayerDataProvider.get(a8).getBuff("g1_stun") == 12,
                                    "A8: U-B 40% Tenacity reduces 20t stun to 12t: " + PlayerDataProvider.get(a8).getBuff("g1_stun"));

                            // Pre-cast 49 Valor: NO +25% shield bonus, yet Valor is raised to >=60 after checking condition.
                            ChixiaoValor.setValor(a8Low, 49);
                            SkillSystem.cast(a8Low, CharacterType.SLOT_R);
                            near(h, ModShieldSystem.value(a8Low), a8ShieldBase, "A8: U-B 49 Valor on cast gives base shield (no +25%)");
                            h.assertTrue(ChixiaoValor.valor(a8Low) == 60 && ChixiaoValor.remainingUbCleaves(a8Low) == 4,
                                    "A8: U-B 49 Valor still boosts floor to 60 after checking shield condition");
                        }
                        if (t == 5) {
                            PlayerDataProvider.get(a8).setBuff("g1_stun", 0);
                            ChixiaoValor.setValor(a8, 10);
                            a8CleaveFar.setHealth(HP);
                            ModShieldSystem.clearFor(a8CleaveFar);
                            ModShieldSystem.grantMaxSource(a8CleaveFar, "test_ub", 200, 200);
                            AbilityRuntime.hit(a8, a8RoarEnemy, 1, true, "", true, 0);
                            // 40% of 200 shattered -> 120 shield left; cleave dmg hits remaining shield
                            near(h, ModShieldSystem.value(a8CleaveFar), Math.max(0, 120 - a8CleaveBase),
                                    "A8: U-B 5.5b cleave shatters 40% shield and damages far target");
                            h.assertTrue(ChixiaoValor.valor(a8) == 25, "A8: U-B cleave basic grants +15 Valor (10->25): " + ChixiaoValor.valor(a8));
                            h.assertTrue(ChixiaoValor.remainingUbCleaves(a8) == 3, "A8: U-B decrements remaining cleaves 4->3");
                            h.assertTrue(hasOwnerVfxKind(a8Observer, a8.getId(), 7, AbilityVfxGeometry.BURST, MountainCleaveSkill.SHATTER_CRACK_ANGLE),
                                    "A8: U-B cleave shatter emits SHATTER_CRACK_ANGLE");
                            h.assertTrue(hasOwnerVfxKind(a8Observer, a8.getId(), 7, AbilityVfxGeometry.SEAL, 3),
                                    "A8: U-B emits exact 3-tick SEAL after 1st cleave");
                            // Exhaust U-B shield early; War God form and remaining cleaves stay active independently.
                            ModShieldSystem.clearFor(a8);
                            h.assertTrue(ChixiaoValor.ubShield(a8) == 0.0f && ChixiaoValor.isWarGodActive(a8)
                                    && ChixiaoValor.remainingUbCleaves(a8) == 3,
                                    "A8: Depleting U-B shield leaves War God form and cleaves intact");
                        }
                        if (t == 10) {
                            AbilityRuntime.hit(a8, a8RoarEnemy, 1, true, "", true, 0);
                            h.assertTrue(ChixiaoValor.remainingUbCleaves(a8) == 2
                                    && hasOwnerVfxKind(a8Observer, a8.getId(), 7, AbilityVfxGeometry.SEAL, 2),
                                    "A8: U-B decrements 3->2 and emits 2-tick SEAL");
                        }
                        if (t == 15) {
                            AbilityRuntime.hit(a8, a8RoarEnemy, 1, true, "", true, 0);
                            h.assertTrue(ChixiaoValor.remainingUbCleaves(a8) == 1
                                    && hasOwnerVfxKind(a8Observer, a8.getId(), 7, AbilityVfxGeometry.SEAL, 1),
                                    "A8: U-B decrements 2->1 and emits 1-tick SEAL");
                        }
                        if (t == 20) {
                            AbilityRuntime.hit(a8, a8RoarEnemy, 1, true, "", true, 0);
                            h.assertTrue(hasOwnerVfxKind(a8Observer, a8.getId(), 7, AbilityVfxGeometry.SEAL, 0),
                                    "A8: Fourth hit explicitly clears the final mark");
                            h.assertTrue(ChixiaoValor.remainingUbCleaves(a8) == 0
                                    && ChixiaoValor.isWarGodActive(a8) && ChixiaoValor.isSlowImmune(a8),
                                    "A8: After 4th cleave, cleaves=0 while War God & slow immunity remain until 6s");
                        }
                        if (t == 25) {
                            int vBefore = ChixiaoValor.valor(a8);
                            float farHpBefore = a8CleaveFar.getHealth();
                            AbilityRuntime.hit(a8, a8RoarEnemy, 1, true, "", true, 0);
                            h.assertTrue(ChixiaoValor.remainingUbCleaves(a8) == 0, "A8: 5th hit keeps cleaves at 0");
                            h.assertTrue(ChixiaoValor.valor(a8) == vBefore + 8,
                                    "A8: 5th hit grants ordinary +8 basic Valor (not +15 cleave): " + (ChixiaoValor.valor(a8) - vBefore));
                            near(h, farHpBefore - a8CleaveFar.getHealth(), 0.0,
                                    "A8: 5th hit does NOT trigger 5.5b AoE cleave");
                            a8Low.setYRot(180);
                            a8Low.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND,
                                    new net.minecraft.world.item.ItemStack(com.myriad.registry.ModItems.CHIXIAO_BLADE.get()));
                            a8Low.swing(net.minecraft.world.InteractionHand.MAIN_HAND,
                                    a8Low.getMainHandItem().getAttackAnimation(), false);
                            h.assertTrue(a8Low.isSwinging(), "A8: Empty swing started");
                            h.assertTrue(ChixiaoValor.remainingUbCleaves(a8Low) == 4,
                                    "A8: Empty swings without hit never consume U-B cleaves");
                            System.out.println("[MYRIAD-CHIXIAO-UB] shield49=" + a8ShieldBase
                                    + " shield50=" + (a8ShieldBase * 1.25)
                                    + " post4Form=" + ChixiaoValor.isWarGodActive(a8)
                                    + " hit5DeltaValor=" + (ChixiaoValor.valor(a8) - vBefore));
                        }
                        if (t == 125) {
                            // 6s (120t) expiry cleans up both exhausted-cleave (a8) and unused-cleave (a8Low).
                            h.assertTrue(!ChixiaoValor.isWarGodActive(a8) && !ChixiaoValor.isSlowImmune(a8)
                                    && ChixiaoValor.remainingUbCleaves(a8) == 0
                                    && Math.abs(a8.getAttributeValue(ModAttributes.TENACITY) - a8BaseTenacity) < 0.01,
                                    "A8: U-B expiry removes War God, slow immunity, cleaves, and 40% tenacity");
                            h.assertTrue(!ChixiaoValor.isWarGodActive(a8Low) && ChixiaoValor.remainingUbCleaves(a8Low) == 0,
                                    "A8: Unused U-B cleaves also expire cleanly after 120t");
                        }

                        // --- Arena 9: E-A 2x2 matrix + facing turn + death cleanup ---
                        if (t == 1) {
                            SENT_PACKETS.computeIfAbsent(a9Observer.getUUID(), id -> new ArrayList<>()).clear();
                            ChixiaoValor.setValor(a9NoHitLow, 30);
                            SkillSystem.cast(a9NoHitLow, CharacterType.SLOT_E);
                            ChixiaoValor.setValor(a9HitLow, 0);
                            SkillSystem.cast(a9HitLow, CharacterType.SLOT_E);
                            ChixiaoValor.setValor(a9NoHitHigh, 50);
                            SkillSystem.cast(a9NoHitHigh, CharacterType.SLOT_E);
                            SkillSystem.cast(a9Turn, CharacterType.SLOT_E);
                            SkillSystem.cast(a9Dead, CharacterType.SLOT_E);
                        }
                        if (t == 5) {
                            // Small hit on a9HitLow: 60 raw * 0.65 = 39 HP (3.9% * 2.5 * 2 = 19.5 -> 19 Valor, <50).
                            a9HitLow.damageCooldownTime = 0;
                            DamageCalc.dealDamage(a9HlCenter, a9HitLow, 60, DamageCalc.Kind.PHYSICAL);
                            a9HlVented[0] = ChixiaoValor.valor(a9HitLow);
                            // Turn a9Turn toward +X (yaw -90) mid-brace.
                            a9Turn.setYRot(-90);
                            // Kill a9Dead mid-brace to verify no lingering brace state or delayed parry.
                            a9Dead.setHealth(0);
                            AbilityRuntime.tick(a9Dead);
                            h.assertTrue(!ChixiaoValor.isBracing(a9Dead), "A9: Death clears E-A brace immediately");
                        }
                        if (t == 20) {
                            // (1) noHit, vented=30 (<50): center TRUE dmg but NO stun; edge inside 1.1b gets TRUE; outer gets PHYS.
                            near(h, HP - a9NhlCenter.getHealth(), 37.5 + 36.0, "A9: noHit+low center deals TRUE bonus");
                            near(h, HP - a9NhlEdge.getHealth(), 37.5 + 36.0, "A9: noHit+low edge (1.05b) is inside 2.2b sweetspot");
                            near(h, HP - a9NhlOuter.getHealth(), (75.0 + 36.0) * 0.5, "A9: noHit+low outer cone deals PHYS");
                            h.assertTrue(PlayerDataProvider.get(a9NhlCenter).getBuff("g1_stun") == 0
                                    && PlayerDataProvider.get(a9NhlEdge).getBuff("g1_stun") == 0
                                    && PlayerDataProvider.get(a9NhlOuter).getBuff("g1_stun") == 0,
                                    "A9: noHit+low must NOT stun any target");
                            h.assertTrue(hasOwnerVfxKind(a9Observer, a9NoHitLow.getId(), 4, AbilityVfxGeometry.BEAM, CrimsonParrySkill.SWEETSPOT_ANGLE),
                                    "A9: noHit+low emits SWEETSPOT_ANGLE (no stun control line)");

                            // (2) hit, vented<50: center STUNNED, outer NOT stunned.
                            int hv = a9HlVented[0];
                            h.assertTrue(hv > 0 && hv < 50, "A9: hit+low vented < 50: " + hv);
                            h.assertTrue(PlayerDataProvider.get(a9HlCenter).getBuff("g1_stun") >= 12,
                                    "A9: hit+low center stuns because tookHit=true");
                            h.assertTrue(PlayerDataProvider.get(a9HlOuter).getBuff("g1_stun") == 0,
                                    "A9: hit+low outer cone does NOT stun");
                            h.assertTrue(hasOwnerVfxKind(a9Observer, a9HitLow.getId(), 4, AbilityVfxGeometry.BEAM, CrimsonParrySkill.SWEETSPOT_STUN_ANGLE),
                                    "A9: hit+low emits SWEETSPOT_STUN_ANGLE");

                            // (3) noHit, vented=50 (>=50): center STUNNED, outer NOT stunned.
                            near(h, HP - a9NhhCenter.getHealth(), 37.5 + 60.0, "A9: noHit+high center deals TRUE bonus");
                            near(h, HP - a9NhhOuter.getHealth(), (75.0 + 60.0) * 0.5, "A9: noHit+high outer cone deals PHYS");
                            h.assertTrue(PlayerDataProvider.get(a9NhhCenter).getBuff("g1_stun") >= 12,
                                    "A9: noHit+high center stuns because vented>=50");
                            h.assertTrue(PlayerDataProvider.get(a9NhhOuter).getBuff("g1_stun") == 0,
                                    "A9: noHit+high outer cone does NOT stun");
                            h.assertTrue(hasOwnerVfxKind(a9Observer, a9NoHitHigh.getId(), 4, AbilityVfxGeometry.BEAM, CrimsonParrySkill.SWEETSPOT_STUN_ANGLE),
                                    "A9: noHit+high emits SWEETSPOT_STUN_ANGLE");

                            // (4) Mid-brace facing turn settles along final facing (+X), missing old +Z target.
                            near(h, ChixiaoValor.maShield(a9Turn), 70, "A9: zero Valor retains the entire base shield");
                            near(h, HP - a9TurnSide.getHealth(), 75.0, "A9: E-A settles along final facing (+X)");
                            near(h, HP - a9TurnOld.getHealth(), 0.0, "A9: E-A does not hit old facing (+Z) after turn");
                            System.out.println("[MYRIAD-CHIXIAO-EA] matrix=done nhlStun="
                                    + PlayerDataProvider.get(a9NhlCenter).getBuff("g1_stun")
                                    + " hlVented=" + hv + " hlStun=" + PlayerDataProvider.get(a9HlCenter).getBuff("g1_stun")
                                    + " nhhStun=" + PlayerDataProvider.get(a9NhhCenter).getBuff("g1_stun"));
                        }

                        // --- Arena 10..12: E-B low/half/full tiers, farthest fissure, non-hero, empty, wind walls ---
                        if (t == 1) {
                            SENT_PACKETS.computeIfAbsent(a10Observer.getUUID(), id -> new ArrayList<>()).clear();
                            SENT_PACKETS.computeIfAbsent(a11Observer.getUUID(), id -> new ArrayList<>()).clear();
                            SENT_PACKETS.computeIfAbsent(a12Observer.getUUID(), id -> new ArrayList<>()).clear();
                            SENT_PACKETS.computeIfAbsent(a10Half.getUUID(), id -> new ArrayList<>()).clear();
                            SENT_PACKETS.computeIfAbsent(a10Low.getUUID(), id -> new ArrayList<>()).clear();
                            WindWallSystem.createWall(a10WaWallOwner, PlayerDataProvider.get(a10WaWallOwner), 40, false);
                            WindWallSystem.createWall(a10WbWallOwner, PlayerDataProvider.get(a10WbWallOwner), 40, false);

                            ChixiaoValor.setValor(a10Low, 20);
                            SkillSystem.cast(a10Low, CharacterType.SLOT_E);
                            ChixiaoValor.setValor(a10Half, 50);
                            SkillSystem.cast(a10Half, CharacterType.SLOT_E);
                            ChixiaoValor.setValor(a10Multi, 100);
                            SkillSystem.cast(a10Multi, CharacterType.SLOT_E);
                            ChixiaoValor.setValor(a10MobCast, 100);
                            SkillSystem.cast(a10MobCast, CharacterType.SLOT_E);
                            ChixiaoValor.setValor(a10Empty, 100);
                            SkillSystem.cast(a10Empty, CharacterType.SLOT_E);
                            ChixiaoValor.setValor(a10WallAfter, 100);
                            SkillSystem.cast(a10WallAfter, CharacterType.SLOT_E);
                            ChixiaoValor.setValor(a10WallBefore, 100);
                            SkillSystem.cast(a10WallBefore, CharacterType.SLOT_E);
                        }
                        if (t == 18) {
                            // Low (20): 85 * 1.16 = 98.6, NO shatter, NO sunder, NO fissure.
                            near(h, ModShieldSystem.value(a10LowHero), 200.0 - 98.6,
                                    "A10: Low E-B absorbs normally without 35% shatter");
                            h.assertTrue(!ChixiaoValor.isSunderedBy(a10Low, a10LowHero), "A10: Low E-B applies NO sunder");
                            h.assertTrue(hasOwnerVfxKind(a10Observer, a10Low.getId(), 5, AbilityVfxGeometry.ARC, RendingWaveSkill.WAVE_LOW_ANGLE),
                                    "A10: Low E-B emits WAVE_LOW_ANGLE");
                            h.assertTrue(!hasSound(a10Low, SoundEvents.GRINDSTONE_USE) && !hasSound(a10Low, SoundEvents.SHIELD_BREAK),
                                    "A10: Low E-B plain absorb plays NO shatter sound");
                            h.assertTrue(!hasOwnerVfxKind(a10Observer, a10Low.getId(), 5, AbilityVfxGeometry.SEAL, RendingWaveSkill.SUNDER_MARK_ANGLE),
                                    "A10: Low E-B emits NO sunder mark");

                            // Half (50): 35% of 200 shattered (70 -> 130 left), then 85 * 1.40 = 119 absorbed -> 11 left, Sunder ON, NO fissure.
                            near(h, ModShieldSystem.value(a10HalfHero), 11.0,
                                    "A10: Half E-B shatters 35% then absorbs 119 -> 11 shield left");
                            h.assertTrue(ChixiaoValor.isSunderedBy(a10Half, a10HalfHero), "A10: Half E-B applies Sunder");
                            h.assertTrue(hasOwnerVfxKind(a10Observer, a10Half.getId(), 5, AbilityVfxGeometry.ARC, RendingWaveSkill.WAVE_HALF_ANGLE),
                                    "A10: Half E-B emits WAVE_HALF_ANGLE");
                            h.assertTrue(hasOwnerVfxKind(a10Observer, a10Half.getId(), 5, AbilityVfxGeometry.BURST, MountainCleaveSkill.SHATTER_CRACK_ANGLE),
                                    "A10: Half E-B partial shatter emits SHATTER_CRACK_ANGLE");
                            h.assertTrue(hasSound(a10Half, SoundEvents.GRINDSTONE_USE),
                                    "A10: Half E-B partial shatter plays grindstone sound");
                            h.assertTrue(hasOwnerVfxKind(a10Observer, a10Half.getId(), 5, AbilityVfxGeometry.SEAL, RendingWaveSkill.SUNDER_MARK_ANGLE),
                                    "A10: Half E-B hero hit emits SUNDER_MARK_ANGLE");
                            h.assertTrue(!hasOwnerVfxBurstRadius(a10Observer, a10Half.getId(), 5, RendingWaveSkill.FISSURE_RADIUS),
                                    "A10: Half E-B triggers NO fissure");

                            // Multi-hero full (100): fissure at farthest hero (z=10), NOT near (z=4); farSide takes 61.2 + root.
                            near(h, HP - a10Near.getHealth(), 153.0, "A10: Near hero (z=4) takes wave only, outside z=10 fissure");
                            near(h, HP - a10Far.getHealth(), 153.0 + 70.38, "A10: Farthest hero (z=10) takes wave + sundered fissure");
                            near(h, HP - a10FarSide.getHealth(), 61.2, "A10: Side enemy near farthest hero takes 4b fissure");
                            h.assertTrue(PlayerDataProvider.get(a10FarSide).getBuff("g1_root") >= 4, "A10: Far side rooted by fissure");
                            h.assertTrue(hasOwnerVfxAt(a11Observer, a10Multi.getId(), 5, AbilityVfxGeometry.BURST, 360,
                                            RendingWaveSkill.FISSURE_RADIUS, a10Far.position()),
                                    "A11: Farthest fissure BURST centers on farthest hero");

                            // A real non-hero contact must precede the negative checks.
                            h.assertTrue(hasOwnerVfxAt(a11Observer, a10MobCast.getId(), 5, AbilityVfxGeometry.BURST,
                                    360, .55, a10Pig.position()) && a10Pig.getHealth() < a10Pig.getMaxHealth(),
                                    "A11: Wave actually hit the pig");
                            h.assertTrue(!hasOwnerVfxKind(a11Observer, a10MobCast.getId(), 5, AbilityVfxGeometry.SEAL, RendingWaveSkill.SUNDER_MARK_ANGLE),
                                    "A11: Non-hero E-B emits NO sunder mark");
                            h.assertTrue(!hasOwnerVfxBurstRadius(a11Observer, a10MobCast.getId(), 5, RendingWaveSkill.FISSURE_RADIUS),
                                    "A11: Non-hero E-B triggers NO fissure");

                            // Empty (full 100): no fissure.
                            h.assertTrue(!hasOwnerVfxBurstRadius(a10Observer, a10Empty.getId(), 5, RendingWaveSkill.FISSURE_RADIUS),
                                    "A10: Empty E-B triggers NO fissure");

                            // Wind wall after first hit: before-wall hero hit + fissure at z=4; behind-wall z=7.5 inside 4b radius.
                            h.assertTrue(a10WaBefore.distanceTo(a10WaBehind) < RendingWaveSkill.FISSURE_RADIUS
                                    && WindWallSystem.firstEnemyHit(a10WallAfter, a10WaBefore.position(), a10WaBehind.position()) != null,
                                    "A12: Target in fissure range across an active enemy wall");
                            near(h, HP - a10WaBefore.getHealth(), 153.0 + 70.38,
                                    "A12: Wind-wall-after-hit keeps hit & fissure on pre-wall hero");
                            near(h, HP - a10WaBehind.getHealth(), 0.0,
                                    "A12: Enemy behind wind wall takes NO damage");
                            h.assertTrue(!ChixiaoValor.isSunderedBy(a10WallAfter, a10WaBehind)
                                    && PlayerDataProvider.get(a10WaBehind).getBuff("g1_root") == 0,
                                    "A12: Enemy behind wind wall receives NO sunder or root");
                            h.assertTrue(hasOwnerVfxAt(a12Observer, a10WallAfter.getId(), 5, AbilityVfxGeometry.BURST, 360,
                                            RendingWaveSkill.FISSURE_RADIUS, a10WaBefore.position()),
                                    "A12: Wind-wall-after-hit fissure centers on pre-wall hero");

                            // Wind wall before first hit: completely intercepted, no damage or fissure.
                            near(h, HP - a10WbBehind.getHealth(), 0.0,
                                    "A12: Wind-wall-before-first-hit blocks damage completely");
                            h.assertTrue(!ChixiaoValor.isSunderedBy(a10WallBefore, a10WbBehind)
                                    && !hasOwnerVfxBurstRadius(a12Observer, a10WallBefore.getId(), 5, RendingWaveSkill.FISSURE_RADIUS),
                                    "A12: Wind-wall-before-first-hit produces NO sunder or fissure");
                            System.out.println("[MYRIAD-CHIXIAO-EB] multiFarDmg=" + (HP - a10Far.getHealth())
                                    + " waBeforeDmg=" + (HP - a10WaBefore.getHealth())
                                    + " waBehindDmg=" + (HP - a10WaBehind.getHealth())
                                    + " wbBehindDmg=" + (HP - a10WbBehind.getHealth()));
                        }

                        // --- Arena 13: 49 vs 50 Valor exact boundary pairs (Q & E-B) + real Q whiff ---
                        if (t == 1) {
                            for (ServerPlayer actor : List.of(a13Observer, a14EbObserver, a13Q49, a13Q50, a13Eb49, a13Eb50, a13QMiss)) {
                                SENT_PACKETS.computeIfAbsent(actor.getUUID(), id -> new ArrayList<>()).clear();
                            }
                            ModShieldSystem.grantMaxSource(a13Q49Target, "a13_q49", 200, 100);
                            ModShieldSystem.grantMaxSource(a13Q50Target, "a13_q50", 200, 100);
                            ModShieldSystem.grantMaxSource(a13Eb49Target, "a13_eb49", 200, 100);
                            ModShieldSystem.grantMaxSource(a13Eb50Target, "a13_eb50", 200, 100);
                            ModShieldSystem.grantMaxSource(a13QMissTarget, "a13_miss", 200, 100);

                            ChixiaoValor.setValor(a13Q49, 49);
                            BehaviorAssertions.castAndConfirm(h, a13Q49, CharacterType.SLOT_Q, "chixiao", false, "A13 Q@49");
                            ChixiaoValor.setValor(a13Q50, 50);
                            BehaviorAssertions.castAndConfirm(h, a13Q50, CharacterType.SLOT_Q, "chixiao", false, "A13 Q@50");

                            ChixiaoValor.setValor(a13Eb49, 49);
                            BehaviorAssertions.castAndConfirm(h, a13Eb49, CharacterType.SLOT_E, "chixiao", false, "A13 EB@49");
                            ChixiaoValor.setValor(a13Eb50, 50);
                            BehaviorAssertions.castAndConfirm(h, a13Eb50, CharacterType.SLOT_E, "chixiao", false, "A13 EB@50");

                            // Real whiff: cast Q facing directly away (180 deg) from the target at +Z.
                            ChixiaoValor.setValor(a13QMiss, 50);
                            a13QMiss.setYRot(180);
                            BehaviorAssertions.castAndConfirm(h, a13QMiss, CharacterType.SLOT_Q, "chixiao", false, "A13 Q whiff");
                        }
                        if (t == 1 + MountainCleaveSkill.WINDUP_TICKS) {
                            // 49 Valor Q: 0 shatter, plain 88 absorbed -> 112 shield left, 0 HP loss.
                            near(h, ModShieldSystem.value(a13Q49Target), 112.0, "A13: Q@49 absorbs 88 without shatter");
                            BehaviorAssertions.assertHealthLoss(h, a13Q49Target, HP, 0.0, 0.05, "A13: Q@49 zero HP bleed");
                            // 50 Valor Q: 50% shatter (100), +20% bonus damage (105.6) -> 0 shield left, 5.6 HP loss.
                            near(h, ModShieldSystem.value(a13Q50Target), 0.0, "A13: Q@50 shatters 50% and breaks remaining shield");
                            BehaviorAssertions.assertHealthLoss(h, a13Q50Target, HP, 5.6, 0.15, "A13: Q@50 bleeds 5.6 HP");
                            BehaviorAssertions.assertThresholdCross(h,
                                    hasOwnerVfxAngle(a13Observer, a13Q49.getId(), MountainCleaveSkill.SHATTER_CRACK_ANGLE)
                                            || hasSound(a13Q49, SoundEvents.GRINDSTONE_USE),
                                    hasOwnerVfxAngle(a13Observer, a13Q50.getId(), MountainCleaveSkill.SHATTER_CRACK_ANGLE)
                                            && hasSound(a13Q50, SoundEvents.GRINDSTONE_USE),
                                    "Q@49 must not shatter or play grindstone",
                                    "Q@50 must shatter with crack VFX and grindstone audio",
                                    "A13 Q 49/50 threshold");

                            // Real Q whiff: swung & emitted ARC, yet target took zero HP/shield damage and caster gained 0 Valor.
                            h.assertTrue(hasOwnerVfxKind(a13Observer, a13QMiss.getId(), 2, AbilityVfxGeometry.ARC, 100),
                                    "A13: Real Q whiff must actually swing and emit public 100-deg ARC");
                            BehaviorAssertions.assertNoDamage(h, a13QMissTarget, HP, 200f, "A13: Real Q whiff deals zero HP/shield damage");
                            h.assertTrue(ChixiaoValor.valor(a13QMiss) == 50,
                                    "A13: Real Q whiff grants 0 Valor: actual=" + ChixiaoValor.valor(a13QMiss));
                        }
                        if (t == 18) {
                            // E-B @49: 85 * (1 + 0.008 * 49) = 118.32 absorbed -> 81.68 shield left, NO sunder, WAVE_LOW_ANGLE.
                            near(h, ModShieldSystem.value(a13Eb49Target), 200.0 - 85.0 * (1.0 + 0.008 * 49),
                                    "A13: EB@49 plain absorb without 35% shatter");
                            // E-B @50: 35% shatter (70 -> 130), 85 * 1.40 = 119 absorbed -> 11.0 shield left, Sunder ON.
                            near(h, ModShieldSystem.value(a13Eb50Target), 11.0, "A13: EB@50 shatters 35% + absorbs 119 -> 11 left");
                            BehaviorAssertions.assertThresholdCross(h,
                                    ChixiaoValor.isSunderedBy(a13Eb49, a13Eb49Target)
                                            || hasOwnerVfxKind(a14EbObserver, a13Eb49.getId(), 5, AbilityVfxGeometry.SEAL, RendingWaveSkill.SUNDER_MARK_ANGLE),
                                    ChixiaoValor.isSunderedBy(a13Eb50, a13Eb50Target)
                                            && hasOwnerVfxKind(a14EbObserver, a13Eb50.getId(), 5, AbilityVfxGeometry.SEAL, RendingWaveSkill.SUNDER_MARK_ANGLE),
                                    "EB@49 must not apply sunder or shatter",
                                    "EB@50 must apply sunder and sunder mark",
                                    "A14 EB 49/50 threshold");
                        }

                        // --- Arena 14: Same-coordinate (+7.5z) E-B direct hit vs Wind Wall interception ---
                        if (t == 1) {
                            SENT_PACKETS.computeIfAbsent(a14Observer.getUUID(), id -> new ArrayList<>()).clear();
                            WindWallSystem.createWall(a14WallOwner, PlayerDataProvider.get(a14WallOwner), 40, false);
                            ChixiaoValor.setValor(a14Direct, 100);
                            ChixiaoValor.setValor(a14Blocked, 100);
                            BehaviorAssertions.castAndConfirm(h, a14Direct, CharacterType.SLOT_E, "chixiao", false, "A14 EB direct");
                            BehaviorAssertions.castAndConfirm(h, a14Blocked, CharacterType.SLOT_E, "chixiao", false, "A14 EB blocked");
                        }
                        if (t == 18) {
                            boolean wallBetween = WindWallSystem.firstEnemyHit(a14Blocked, a14Blocked.position(), a14BlockedTarget.position()) != null;
                            BehaviorAssertions.assertDirectVsIntercepted(h,
                                    a14DirectTarget, HP, 220.0,
                                    a14BlockedTarget, HP, 0f,
                                    wallBetween, "A14 E-B same-coordinate (+7.5z) direct vs wind wall");
                            BehaviorAssertions.assertHealthLoss(h, a14DirectTarget, HP, 153.0 + 70.38, 0.2,
                                    "A14: Direct E-B deals full wave + sundered fissure at +7.5z");
                            h.assertTrue(ChixiaoValor.isSunderedBy(a14Direct, a14DirectTarget)
                                            && PlayerDataProvider.get(a14DirectTarget).getBuff("g1_root") > 0,
                                    "A14: Direct E-B applies sunder and fissure root");
                            h.assertTrue(!ChixiaoValor.isSunderedBy(a14Blocked, a14BlockedTarget)
                                            && PlayerDataProvider.get(a14BlockedTarget).getBuff("g1_root") == 0
                                            && !hasOwnerVfxBurstRadius(a14Observer, a14Blocked.getId(), 5, RendingWaveSkill.FISSURE_RADIUS),
                                    "A14: Intercepted E-B leaves zero sunder, root, or fissure at identical coordinate");
                            WindWallSystem.clearFor(a14WallOwner.getUUID());
                        }

                        if (t == FINISH_TICK) {
                            done[0] = true;
                            a6Mob.discard();
                            a10Pig.discard();
                            cleanup.run();
                            System.out.println("[MYRIAD-CHIXIAO-VALOR] PASS: all 13 Valor & 8-skill arenas verified");
                            h.succeed();
                        }
                    } catch (Throwable failure) {
                        done[0] = true;
                        a6Mob.discard();
                        a10Pig.discard();
                        cleanup.run();
                        throw failure;
                    }
                });
            }
        } catch (Throwable failure) {
            cleanup.run();
            throw failure;
        }
    }

    private static void verifyCleave(GameTestHelper h, ServerPlayer caster, ServerPlayer observer,
                                     ServerPlayer victim, int before, int shield) {
        int shattered = before == 100 ? shield : before >= 50 ? shield / 2 : 0;
        double damage = shattered > 0 ? 105.6 : 88;
        double absorbed = Math.min(shield - shattered, damage);
        near(h, HP - victim.getHealth(), damage - absorbed, "A1: Post-shatter damage");
        near(h, ModShieldSystem.value(victim), shield - shattered - absorbed, "A1: Remaining shield");
        h.assertTrue(ChixiaoValor.valor(caster) == Math.min(100, before + 20), "A1: Two visible heroes grant +20");
        boolean partial = shattered > 0 && shattered < shield;
        boolean full = shattered > 0 && shattered == shield;
        h.assertTrue(hasOwnerVfxAngle(observer, caster.getId(), MountainCleaveSkill.SHATTER_CRACK_ANGLE) == partial
                && hasOwnerVfxAngle(observer, caster.getId(), MountainCleaveSkill.SHATTER_BREAK_ANGLE) == full
                && hasSound(caster, SoundEvents.GRINDSTONE_USE) == partial
                && hasSound(caster, SoundEvents.SHIELD_BREAK) == full && !hasSound(caster, SoundEvents.LAVA_EXTINGUISH),
                "A1: Q VFX and audio match the pre-hit tier " + before + " shield=" + shield);
        System.out.println("[MYRIAD-CHIXIAO-Q] before=" + before + " shield=" + shield + " shattered=" + shattered
                + " absorbed=" + absorbed + " hpLoss=" + (HP - victim.getHealth()) + " after=" + ChixiaoValor.valor(caster));
    }

    private static ServerPlayer parryBuild(GameTestHelper h, Vec3 at, int passive, List<ServerPlayer> all) {
        var player = chixiao(h, at, 10, all);
        var data = PlayerDataProvider.get(player);
        // Lv10, 4204 gold distributed across four attributes, no specialization.
        data.setFirstGroupAttribute("strength", 3);
        data.setFirstGroupAttribute("defense", 3);
        data.setFirstGroupAttribute("speed", 2);
        data.setFirstGroupAttribute("cooldown", 2);
        FirstGroupGrowth.initialize(player, data);
        data.setSkillLevel(FirstGroupSkills.node("chixiao", passive).getId(), 4);
        data.setSkillLevel("g2_chixiao_n1", 4);
        data.setSkillLevel("g2_chixiao_n2", 1);
        data.setSkillLevel("g2_chixiao_ma", 3);
        data.setSkillLevel("g2_chixiao_ub", 2);
        return player;
    }

    private static void verifyParryLayers(GameTestHelper h, int t, ServerPlayer tank, ServerPlayer full, ServerPlayer enemy) {
        // The same three Defense purchases now add 135 max HP. Tick each source
        // before sampling the 40-tick linear decay, including after damage.
        ModShieldSystem.tick(tank);
        ModShieldSystem.tick(full);
        switch (t) {
            case 1 -> {
                near(h, tank.getMaxHealth(), 1825, "Lv10 Chixiao max HP");
                near(h, tank.getAttributeValue(ModAttributes.PHYSICAL_ATTACK), 227, "Lv10 Chixiao attack after three Strength");
                tank.setHealth(912.5f);
                SkillSystem.cast(tank, CharacterType.SLOT_R);
                h.assertTrue(ChixiaoValor.valor(tank) == 60, "R-B starts at zero and supplies exactly 60 Valor");
                near(h, ChixiaoValor.ubShield(tank), 450.8, "R-B grants its unempowered shield");
                full.setHealth(1825);
                ChixiaoValor.setValor(full, 100);
                SkillSystem.cast(full, CharacterType.SLOT_E);
            }
            case 12 -> SkillSystem.cast(tank, CharacterType.SLOT_E);
            case 17 -> {
                near(h, ChixiaoValor.maShield(full), 718.2, "E-A base 170.7 plus 30% max HP at 100 Valor");
                h.assertTrue(ChixiaoValor.valor(full) == 20, "P-A retains 20 after a full parry");
                DamageCalc.dealDamage(enemy, full, 750, DamageCalc.Kind.TRUE);
                near(h, full.getHealth(), 1793.2, "damage exceeding full E-A consumes HP");
                near(h, ChixiaoValor.maShield(full), 0, "full E-A exhausted");
            }
            case 28 -> {
                near(h, ChixiaoValor.maShield(tank), 499.2, "R-B floor adds 18% max HP to E-A");
                near(h, ChixiaoValor.pbShield(tank), 272, "P-B separately shields at half HP");
                near(h, tank.getHealth(), 985.5, "P-B heals 8% of missing HP once");
                near(h, ModShieldSystem.value(tank), 1222.0, "P-B, E-A and R-B layers stack independently");
                DamageCalc.dealDamage(enemy, tank, 250, DamageCalc.Kind.TRUE);
                near(h, ChixiaoValor.maShield(tank), 249.2, "earliest-expiring E-A absorbs the incoming hit");
                near(h, tank.getHealth(), 985.5, "shielded hit does not alter HP");
                System.out.println("[MYRIAD-CHIXIAO-PARRY] level=10 spent=4204 tankAfter250="
                        + ModShieldSystem.value(tank) + " fullHpAfter750=" + full.getHealth());
            }
            case 47 -> near(h, ChixiaoValor.maShield(tank), 499.2 * 21 / 40 - 250, "E-A decays from initial value even after a hit");
            case 48 -> {
                near(h, ChixiaoValor.maShield(tank), 0, "E-A absorbed damage plus linear decay exhausts the shield");
                near(h, ChixiaoValor.pbShield(tank), 272, "E-A depletion preserves P-B");
                near(h, ChixiaoValor.ubShield(tank), 450.8, "E-A depletion preserves R-B");
            }
            case 88 -> near(h, ModShieldSystem.value(tank), 450.8, "only R-B remains after P-B expires");
            case 121 -> near(h, ModShieldSystem.value(tank), 0, "R-B expires independently after 120 ticks");
        }
    }

    private static ServerPlayer chixiao(GameTestHelper h, Vec3 at, int level, List<ServerPlayer> all) {
        ServerPlayer p = mockPlayer(h, at, Faction.GUARDIAN, all, false);
        var d = PlayerDataProvider.get(p);
        d.setCharacterId("chixiao");
        d.setLevel(level);
        FirstGroupGrowth.initialize(p, d);
        d.setModMaxHealth(HP);
        d.setModHealthInitialized(true);
        d.setMana(700);
        p.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
        p.getAttribute(ModAttributes.COOLDOWN_REDUCTION).setBaseValue(0);
        p.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        p.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
        p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(HP);
        p.setHealth(HP);
        return p;
    }

    private static ServerPlayer dummy(GameTestHelper h, Vec3 at, Faction faction, List<ServerPlayer> all) {
        return mockPlayer(h, at, faction, all, true);
    }

    private static ServerPlayer mockPlayer(GameTestHelper h, Vec3 at, Faction faction, List<ServerPlayer> all, boolean add) {
        var p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        var conn = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(conn);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), conn, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                SENT_PACKETS.computeIfAbsent(p.getUUID(), id -> new ArrayList<>()).add(packet);
            }
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        p.setNoGravity(true);
        p.setOnGround(true);
        p.setPos(at);
        p.setYRot(0);
        p.setXRot(0);
        var d = PlayerDataProvider.get(p);
        d.setFaction(faction);
        d.setModMaxHealth(HP);
        d.setModHealthInitialized(true);
        p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(HP);
        p.setHealth(HP);
        p.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        p.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
        p.getAttribute(ModAttributes.TENACITY).setBaseValue(0);
        if (add) h.getLevel().addNewPlayer(p);
        h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
        all.add(p);
        return p;
    }

    private static void learn(ServerPlayer p, int nodeIndex) {
        var skill = FirstGroupSkills.node("chixiao", nodeIndex);
        PlayerDataProvider.get(p).setSkillLevel(skill.getId(), 1);
    }

    private static void setBlock(GameTestHelper h, Map<BlockPos, BlockState> saved, BlockPos pos, BlockState state) {
        saved.putIfAbsent(pos, h.getLevel().getBlockState(pos));
        h.getLevel().setBlockAndUpdate(pos, state);
    }

    private static boolean hasSound(ServerPlayer p, net.minecraft.core.Holder<net.minecraft.sounds.SoundEvent> event) {
        return hasSound(p, event.value());
    }

    private static boolean hasSound(ServerPlayer p, net.minecraft.sounds.SoundEvent event) {
        return SENT_PACKETS.getOrDefault(p.getUUID(), List.of()).stream()
                .anyMatch(pkt -> pkt instanceof ClientboundSoundPacket sp
                        && sp.getSound().value().location().equals(event.location()));
    }

    private static boolean hasOwnerVfxAngle(ServerPlayer observer, int ownerId, int angle) {
        return SENT_PACKETS.getOrDefault(observer.getUUID(), List.of()).stream()
                .anyMatch(pkt -> pkt instanceof ClientboundCustomPayloadPacket cp
                        && cp.payload() instanceof AbilityVfxPayload vfx
                        && vfx.owner() == ownerId && vfx.theme() == 8 && (int) vfx.angle() == angle);
    }

    private static boolean hasOwnerVfxKind(ServerPlayer observer, int ownerId, int variant, int kind, int angle) {
        return SENT_PACKETS.getOrDefault(observer.getUUID(), List.of()).stream()
                .anyMatch(pkt -> pkt instanceof ClientboundCustomPayloadPacket cp
                        && cp.payload() instanceof AbilityVfxPayload vfx
                        && vfx.owner() == ownerId && vfx.theme() == 8 && vfx.variant() == variant
                        && vfx.kind() == kind && (int) vfx.angle() == angle);
    }

    private static long countPublicVfx(ServerPlayer player, int variant, int kind, int angle) {
        return SENT_PACKETS.getOrDefault(player.getUUID(), List.of()).stream()
                .filter(pkt -> pkt instanceof ClientboundCustomPayloadPacket cp
                        && cp.payload() instanceof AbilityVfxPayload vfx
                        && !vfx.personal() && vfx.owner() == player.getId() && vfx.theme() == 8
                        && vfx.variant() == variant && vfx.kind() == kind && (int) vfx.angle() == angle)
                .count();
    }

    private static boolean hasOwnerVfxBurstRadius(ServerPlayer observer, int ownerId, int variant, double radius) {
        return SENT_PACKETS.getOrDefault(observer.getUUID(), List.of()).stream()
                .anyMatch(pkt -> pkt instanceof ClientboundCustomPayloadPacket cp
                        && cp.payload() instanceof AbilityVfxPayload vfx
                        && vfx.owner() == ownerId && vfx.theme() == 8 && vfx.variant() == variant
                        && vfx.kind() == AbilityVfxGeometry.BURST && (int) vfx.angle() == 360
                        && Math.abs(vfx.radius() - radius) < 0.2);
    }

    private static boolean hasOwnerVfxAt(ServerPlayer observer, int ownerId, int variant, int kind, int angle,
                                         double radius, Vec3 target) {
        return SENT_PACKETS.getOrDefault(observer.getUUID(), List.of()).stream()
                .anyMatch(pkt -> pkt instanceof ClientboundCustomPayloadPacket cp
                        && cp.payload() instanceof AbilityVfxPayload vfx
                        && vfx.owner() == ownerId && vfx.theme() == 8 && vfx.variant() == variant
                        && vfx.kind() == kind && (int) vfx.angle() == angle
                        && Math.abs(vfx.radius() - radius) < 0.2
                        && vfx.from().multiply(1, 0, 1).distanceTo(target.multiply(1, 0, 1)) < 0.35);
    }

    private static void near(GameTestHelper h, double actual, double expected, String msg) {
        h.assertTrue(Math.abs(actual - expected) < 0.15, msg + " actual=" + actual + " expected=" + expected);
    }
}
