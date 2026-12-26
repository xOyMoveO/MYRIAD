package com.myriad.game.hero.vanguard;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVfxMaterials;
import com.myriad.character.ability.RosterProjectileModels;
import com.myriad.character.skills.rivet.BreachRhythm;
import com.myriad.character.skills.rivet.ImpactHammer;
import com.myriad.character.skills.rivet.RivetBarricades;
import com.myriad.character.skills.rivet.RivetInertia;
import com.myriad.character.skills.rivet.RivetInputState;
import com.myriad.character.skills.rivet.RivetPush;
import com.myriad.character.skills.rivet.RivetVfx;
import com.myriad.character.skills.rivet.TacticalAnchor;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.registry.ModAttributes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.RivetInputPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.player.PlayerHealthSystem;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Dedicated TDD GameTest suite for Issue #214: tactical anchor, steel nail barricade, and wall-slam system. */
public final class RivetBarricadeWallChecks {
    private static final int FINISH_TICK = 120;

    private RivetBarricadeWallChecks() {}

    public static void run(GameTestHelper h) {
        boolean prevMod = ModState.isEnabled();
        boolean prevTraining = TrainingMode.isEnabled();
        boolean prevNoCd = TrainingMode.isNoCooldown();
        boolean prevNoMana = TrainingMode.isNoMana();
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoCooldown(false);
        TrainingMode.setNoMana(false);

        List<ServerPlayer> players = new ArrayList<>();
        Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
        boolean[] done = {false};

        Runnable cleanup = () -> {
            for (ServerPlayer p : players) {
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
            verifyInputStateAndCodec(h);
            verifySeam3PureHelpers(h, savedBlocks);
            verifySeam5ModelsAndVfx(h);

            // Arena 0: W rotation + narrow-corridor footprint rejection + legal replacement
            Vec3 origin0 = prepareArena(h, savedBlocks, 0);
            ServerPlayer p0 = spawnRivet(h, players, origin0, Faction.GUARDIAN);
            // Arena 1: Barricade first-second reclaim lock + reclaim during CD (30% CD refund, no mana/recovery reset)
            Vec3 origin1 = prepareArena(h, savedBlocks, 1);
            ServerPlayer p1 = spawnRivet(h, players, origin1, Faction.GUARDIAN);
            // Arena 2: Side-wall anchor reclaim + blocked LOS / out-of-range rejection
            Vec3 origin2 = prepareArena(h, savedBlocks, 2);
            ServerPlayer p2 = spawnRivet(h, players, origin2, Faction.GUARDIAN);
            // Arena 3 (Seam 2): Barricade blocking, same-cast multi-pulse dedupe, overhead pass, 2-enemy 3-hit break, Keheng Q intercept
            Vec3 origin3 = prepareArena(h, savedBlocks, 3);
            ServerPlayer p3 = spawnRivet(h, players, origin3, Faction.GUARDIAN);
            ServerPlayer ally3 = spawnHero(h, players, origin3.add(0, 0, -1), Faction.GUARDIAN, "shuo");
            ServerPlayer enemy3a = spawnHero(h, players, origin3.add(0, 0, 5.5), Faction.DESTRUCTION, "keheng");
            ServerPlayer enemy3b = spawnHero(h, players, origin3.add(0.8, 0, 5.5), Faction.DESTRUCTION, "shuo");
            // Arena 4 (Seam 3): Q charge -25% slow, hard-CC interrupt, 0.8s auto-release full charge + perfect anchor strike + ledger separation + no free shockwave
            Vec3 origin4 = prepareArena(h, savedBlocks, 4);
            ServerPlayer p4 = spawnRivet(h, players, origin4, Faction.GUARDIAN);
            ServerPlayer enemy4 = spawnHero(h, players, origin4.add(0, 0, 3.25), Faction.DESTRUCTION, "shuo");
            ServerPlayer flank4 = spawnHero(h, players, origin4.add(1.8, 0, 4.0), Faction.DESTRUCTION, "shuo");
            ServerPlayer bystander4 = spawnHero(h, players, origin4.add(2.6, 0, 4.0), Faction.DESTRUCTION, "shuo");
            // Arena 5 (Seam 3): Q charge hard-CC interrupt cancels cleanly without mana/CD
            Vec3 origin5 = prepareArena(h, savedBlocks, 5);
            ServerPlayer p5 = spawnRivet(h, players, origin5, Faction.GUARDIAN);
            ServerPlayer enemy5 = spawnHero(h, players, origin5.add(0, 0, 2.5), Faction.DESTRUCTION, "shuo");
            // Arena 6 (Seam 4): Precision Breach (barricade + perfect anchor strike) + 2.5-block reachable 50% splash + E/W 2.5s/2s refund + blocked wall exclusion + expiry vent
            Vec3 origin6 = prepareArena(h, savedBlocks, 6);
            ServerPlayer p6 = spawnRivet(h, players, origin6, Faction.GUARDIAN);
            ServerPlayer enemy6Primary = spawnHero(h, players, origin6.add(0, 0, 1.8), Faction.DESTRUCTION, "shuo");
            ServerPlayer enemy6Splash = spawnHero(h, players, origin6.add(1.3, 0, 3.0), Faction.DESTRUCTION, "shuo");
            ServerPlayer enemy6Blocked = spawnHero(h, players, origin6.add(-2.0, 0, 3.0), Faction.DESTRUCTION, "shuo");
            // Arena 7 (Seam 3/4 extra): Cross-Rivet 3s DR + ordinary rhythm 4s expiry vent + cleanup
            Vec3 origin7 = prepareArena(h, savedBlocks, 7);
            ServerPlayer p7a = spawnRivet(h, players, origin7, Faction.GUARDIAN);
            ServerPlayer p7b = spawnRivet(h, players, origin7.add(0.6, 0, 0), Faction.GUARDIAN);
            ServerPlayer enemy7 = spawnHero(h, players, origin7.add(0, 0, 2.3), Faction.DESTRUCTION, "shuo");
            // Arena 8 (AC 10 extra): Step (slab - no wall hit), Corner (wall hit), Two-wall consecutive DR, and Cleanup verification
            Vec3 origin8 = prepareArena(h, savedBlocks, 8);
            ServerPlayer p8Step = spawnRivet(h, players, origin8.add(-4, 0, 0), Faction.GUARDIAN);
            ServerPlayer e8Step = spawnHero(h, players, origin8.add(-4, 0, 1.8), Faction.DESTRUCTION, "shuo");
            ServerPlayer p8Corner = spawnRivet(h, players, origin8.add(3, 0, 0), Faction.GUARDIAN);
            ServerPlayer e8Corner = spawnHero(h, players, origin8.add(3, 0, 1.8), Faction.DESTRUCTION, "shuo");

            // ---- Arena 0 setup: place default barricade on tick 0; tick 6 rotated 45 deg; tick 12 blocked corridor ----
            p0.setYRot(0f);
            p0.setXRot(30f);
            h.assertTrue(TacticalAnchor.deployWithRotation(p0, 0f),
                    "Valid open-ground W deployment succeeds");
            RivetBarricades.Barricade b0 = RivetBarricades.active(p0);
            h.assertTrue(b0 != null, "Default barricade is spawned");
            // Default normal faces caster (south-looking caster -> normal points -Z)
            h.assertTrue(b0.normal.z < -0.95, "Default barricade faces caster (-Z); got " + b0.normal);

            PlayerData d0 = PlayerDataProvider.get(p0);
            String wId = FirstGroupSkills.node("rivet", 3).getId();
            BlockPos base0 = BlockPos.containing(origin0);
            RivetBarricades.Barricade[] bRotRef = {null};

            // ---- Arena 1 setup: Barricade reclaim first-1s lock + 0.35s reclaim during CD ----
            p1.setYRot(0f);
            p1.setXRot(30f);
            SkillSystem.cast(p1, 1);
            h.assertTrue(RivetBarricades.active(p1) != null, "Arena 1 spawns barricade");
            // Aim at barricade front anchor immediately (< 20 ticks): must be blocked by first-second lock
            p1.setXRot(12f);
            h.assertTrue(!TacticalAnchor.startReclaim(p1),
                    "Barricade reclaim must be forbidden during its first 1.0s (20 ticks)");
            h.assertTrue(!TacticalAnchor.isReclaiming(p1), "Rejected reclaim does not enter reclaiming state");

            // ---- Arena 2 setup: Side wall anchor + blocked LOS / out-of-range reclaim checks ----
            BlockPos base2 = BlockPos.containing(origin2);
            for (int x = -1; x <= 1; x++) {
                for (int y = 0; y <= 2; y++) {
                    setBlock(h, savedBlocks, base2.offset(x, y, 4), Blocks.STONE.defaultBlockState());
                }
            }
            p2.setYRot(0f);
            p2.setXRot(0f);
            SkillSystem.cast(p2, 1);
            h.assertTrue(TacticalAnchor.anchor(p2) != null && !TacticalAnchor.anchor(p2).barricade(),
                    "Arena 2 places side-wall anchor");
            // Move outside the 10-block range: reclaim must fail
            p2.setPos(origin2.add(0, 0, -8.5));
            h.assertTrue(!TacticalAnchor.startReclaim(p2), "Reclaim beyond 10 blocks must be rejected");
            // Move back within range, put a wall in between to block LOS: reclaim must fail
            p2.setPos(origin2);
            for (int y = 0; y <= 2; y++) {
                setBlock(h, savedBlocks, base2.offset(0, y, 2), Blocks.STONE.defaultBlockState());
            }
            h.assertTrue(!TacticalAnchor.startReclaim(p2), "Reclaim with blocked line of sight must be rejected");
            // Clear blocking wall; wall anchor has no 1s lock, starts immediately even on CD and with 0 mana
            for (int y = 0; y <= 2; y++) {
                setBlock(h, savedBlocks, base2.offset(0, y, 2), Blocks.AIR.defaultBlockState());
            }
            PlayerData d2 = PlayerDataProvider.get(p2);
            d2.setCooldown(wId, 100);
            d2.setMana(0f);
            // Put anchor strike into recovery to verify reclaim does NOT reset recovery
            Vec3 anchorPt2 = TacticalAnchor.anchor(p2).point();
            h.assertTrue(TacticalAnchor.consumeStrike(p2, anchorPt2), "Start strike recovery before reclaim");
            int recBefore2 = TacticalAnchor.recovery(p2);
            h.assertTrue(recBefore2 == TacticalAnchor.PERFECT_STRIKE_RECOVERY_TICKS,
                    "Direct anchor-center strike starts 4s (80t) perfect recovery; got " + recBefore2);
            h.assertTrue(TacticalAnchor.startReclaim(p2),
                    "Wall anchor reclaim starts immediately even when W is on cooldown and mana is 0");
            h.assertTrue(TacticalAnchor.isReclaiming(p2), "Arena 2 enters reclaiming state");

            // ---- Arena 3 setup (Seam 2): barricade at z~+2.5 between guardian (z<=0) and destruction (z=5.5) ----
            p3.setYRot(0f);
            p3.setXRot(32f);
            SkillSystem.cast(p3, 1);
            RivetBarricades.Barricade b3 = RivetBarricades.active(p3);
            h.assertTrue(b3 != null && b3.remainingHits() == 3, "Arena 3 spawns full-durability barricade");
            // Friendly pass-through: ally dash and ally basic projectile are NOT blocked
            h.assertTrue(!RivetBarricades.blocksDash(ally3, b3.center.add(0, 0, -1.5), b3.center.add(0, 0, 1.5)),
                    "Barricade allows friendly dashes through freely");
            h.assertTrue(RivetBarricades.onBasicSegment(ally3, b3.center.add(0, 1.2, -1.5),
                    b3.center.add(0, 1.2, 1.5), 0.2, UUID.randomUUID()) == null,
                    "Barricade allows friendly basic projectiles through freely");
            // Overhead projectile (y = baseY + 3.2 > HEIGHT 2.5) passes freely over barricade
            h.assertTrue(RivetBarricades.onBasicSegment(enemy3a, b3.center.add(0, 3.2, 2.0),
                    b3.center.add(0, 3.2, -2.0), 0.2, UUID.randomUUID()) == null,
                    "Overhead projectile above 2.5 blocks passes freely over barricade");
            h.assertTrue(b3.remainingHits() == 3, "Overhead pass does not reduce barricade durability");
            // Enemy dash is blocked
            h.assertTrue(RivetBarricades.blocksDash(enemy3a, b3.center.add(0, 0, 1.5), b3.center.add(0, 0, -1.5)),
                    "Barricade blocks hostile ground dashes");
            // Multi-pulse same-cast segment: 2nd and 3rd pulses MUST still be blocked while counting only 1 hit!
            AbilitySkill kehengQ = FirstGroupSkills.node("keheng", 2);
            PlayerDataProvider.upgradeSkill(enemy3a, kehengQ.getId());
            AbilityRuntime.Cast fakeMultiPulse = AbilityRuntime.context(enemy3a, kehengQ);
            Vec3 fromE = b3.center.add(0, 1.2, 2.0);
            Vec3 toG = b3.center.add(0, 1.2, -2.0);
            Vec3 pulse1 = RivetBarricades.onSkillLine(fakeMultiPulse, fromE, toG, 0.25);
            Vec3 pulse2 = RivetBarricades.onSkillLine(fakeMultiPulse, fromE, toG, 0.25);
            Vec3 pulse3 = RivetBarricades.onSkillLine(fakeMultiPulse, fromE, toG, 0.25);
            h.assertTrue(pulse1 != null && pulse2 != null && pulse3 != null,
                    "Same-cast multi-pulse beam/line remains blocked on every pulse while barricade stands");
            h.assertTrue(b3.remainingHits() == 2,
                    "Same-cast multi-pulse deducts at most 1 durability per barricade; got rem=" + b3.remainingHits());
            // Real enemy Keheng Q fired through barricade at Rivet behind it must be blocked by barricade & take 2nd hit
            enemy3a.setPos(origin3.add(0, 0, 5.5));
            enemy3a.setYRot(180f);
            enemy3a.setXRot(0f);
            float p3HpBeforeKeheng = p3.getHealth();
            SkillSystem.cast(enemy3a, 0); // Keheng Q (DelayedNeedleSkill)
            // Enemy Shuo E (DuanLiuSkill, double slash) on tick 10 will finish the 3rd hit collaboratively (two different enemies)
            AbilitySkill shuoE = FirstGroupSkills.node("shuo", 5);
            PlayerDataProvider.upgradeSkill(enemy3b, shuoE.getId());

            // ---- Arena 4 setup (Seam 3): Wall at z=5 with anchor centered at y=base+0.9 (perfect strike <=0.5), enemy at z=3.25 (>3.0 tap range, <=3.5 full charge range) ----
            BlockPos base4 = BlockPos.containing(origin4);
            for (int x = -2; x <= 2; x++) {
                for (int y = 0; y <= 2; y++) {
                    setBlock(h, savedBlocks, base4.offset(x, y, 5), Blocks.IRON_BLOCK.defaultBlockState());
                }
            }
            p4.getAttribute(ModAttributes.PHYSICAL_ATTACK).setBaseValue(65);
            p4.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
            p4.setPos(origin4.add(0, 0, 1.0));
            p4.setYRot(0f);
            p4.setXRot(12f); // hits iron wall at z=5 around y=base+0.8..1.0 so contact is <= 0.5 from anchor!
            SkillSystem.cast(p4, 1);
            h.assertTrue(TacticalAnchor.anchor(p4) != null, "Arena 4 places anchor on iron wall");
            p4.setPos(origin4);
            p4.setYRot(0f);
            p4.setXRot(0f);
            enemy4.setPos(origin4.add(0, 0, 3.25));
            flank4.setPos(origin4.add(1.8, 0, 4.0));
            bystander4.setPos(origin4.add(2.6, 0, 4.0));
            // Give Rivet a known shield + Shield Crush to verify separate ledger (Shield Crush NOT amplified by full charge/perfect!)
            ModShieldSystem.grant(p4, "test_crush_shield", 200f, 400);
            RivetInertia.grantShieldCrush(p4);
            double p4BaseSpeed = p4.getAttributeValue(Attributes.MOVEMENT_SPEED);
            float bystander4HpBefore = bystander4.getHealth();

            // ---- Arena 5 setup (Seam 3): Q charge interrupted by hard stun ----
            p5.setYRot(0f);
            p5.setXRot(0f);
            double p5BaseSpeed = p5.getAttributeValue(Attributes.MOVEMENT_SPEED);
            float p5ManaBefore = PlayerDataProvider.get(p5).getMana();

            // ---- Arena 6 setup (Seam 4): Own barricade + Precision Breach + Perfect Strike combo ----
            BlockPos base6 = BlockPos.containing(origin6);
            p6.getAttribute(ModAttributes.PHYSICAL_ATTACK).setBaseValue(65);
            p6.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
            p6.setPos(origin6.add(2.0, 0, 0.5));
            p6.setYRot(0f);
            p6.setXRot(28f); // places barricade around (x=+2.0, z=+3.5) facing -Z (spans x=[+0.5, +3.5])
            SkillSystem.cast(p6, 1);
            h.assertTrue(RivetBarricades.active(p6) != null, "Arena 6 spawns own barricade");
            // Solid stone divider at x=0 (west of barricade footprint) between primary (x=+1.6) and blocked (x=-0.1, dist=1.7<=2.0)
            for (int y = 0; y <= 2; y++) {
                setBlock(h, savedBlocks, base6.offset(0, y, 2), Blocks.STONE.defaultBlockState());
                setBlock(h, savedBlocks, base6.offset(0, y, 3), Blocks.STONE.defaultBlockState());
                setBlock(h, savedBlocks, base6.offset(0, y, 4), Blocks.STONE.defaultBlockState());
            }
            p6.setPos(origin6.add(2.0, 0, 0.6));
            p6.setYRot(0f);
            p6.setXRot(0f);
            Vec3 b6Pos = RivetBarricades.active(p6).center;
            enemy6Primary.setPos(b6Pos.x, origin6.y, b6Pos.z - 1.2);
            enemy6Splash.setPos(origin6.add(0, 0, -2));
            enemy6Blocked.setPos(base6.getX() - 0.2, origin6.y, b6Pos.z - 0.8);

            // ---- Arena 7 setup: Two Rivets vs one target against stone wall for cross-Rivet 3s DR + ordinary rhythm expiry ----
            BlockPos base7 = BlockPos.containing(origin7);
            for (int x = -2; x <= 2; x++) {
                for (int y = 0; y <= 2; y++) {
                    setBlock(h, savedBlocks, base7.offset(x, y, 4), Blocks.STONE.defaultBlockState());
                }
            }
            p7a.getAttribute(ModAttributes.PHYSICAL_ATTACK).setBaseValue(65);
            p7b.getAttribute(ModAttributes.PHYSICAL_ATTACK).setBaseValue(65);
            p7a.setYRot(0f); p7a.setXRot(0f);
            p7b.setYRot(0f); p7b.setXRot(0f);

            // ---- Arena 8 setup: Step slab vs Corner + Two-wall ----
            BlockPos base8 = BlockPos.containing(origin8);
            // Slab at (-4, 0, 3): passable step, must NOT trigger wall hit
            setBlock(h, savedBlocks, base8.offset(-4, 0, 3), Blocks.STONE_SLAB.defaultBlockState());
            e8Step.setNoGravity(false);
            p8Step.setYRot(0f); p8Step.setXRot(0f);
            // Corner at (+3, y=0..2, z=3) & (+4, y=0..2, z=2) + second wall behind at z=-1 for two-wall check
            for (int y = 0; y <= 2; y++) {
                setBlock(h, savedBlocks, base8.offset(3, y, 3), Blocks.STONE.defaultBlockState());
                setBlock(h, savedBlocks, base8.offset(4, y, 2), Blocks.STONE.defaultBlockState());
                setBlock(h, savedBlocks, base8.offset(3, y, -1), Blocks.STONE.defaultBlockState());
            }
            p8Corner.setYRot(0f); p8Corner.setXRot(0f);

            // Schedule tick progression
            int[] p1CdBefore = {0};
            for (int t = 1; t <= FINISH_TICK; t++) {
                final int tick = t;
                h.runAfterDelay(t, () -> {
                    if (done[0]) return;
                    try {
                        for (ServerPlayer p : players) {
                            if (RivetPush.autonomousMovementBlocked(p)) {
                                p.move(net.minecraft.world.entity.MoverType.SELF, p.getDeltaMovement());
                            }
                            AbilityRuntime.tick(p);
                        }
                        if (tick == 6) {
                            // Arena 4 & 5: Start Q charge after initial input recovery clears
                            h.assertTrue(ImpactHammer.startCharge(p4), "Arena 4 starts Q charge");
                            h.assertTrue(ImpactHammer.isCharging(p4), "Arena 4 enters charging state");
                            double slowed4 = p4.getAttributeValue(Attributes.MOVEMENT_SPEED);
                            h.assertTrue(Math.abs(slowed4 - p4BaseSpeed * 0.75) < 1e-4,
                                    "Q charge applies 25% movement slow; expected " + (p4BaseSpeed * 0.75) + " got " + slowed4);

                            h.assertTrue(ImpactHammer.startCharge(p5), "Arena 5 starts Q charge");
                            h.assertTrue(ImpactHammer.isCharging(p5), "Arena 5 enters charging state");
                        }
                        if (tick == 10) {
                            // Interrupt Arena 5 Q charge with hard stun
                            PlayerDataProvider.get(p5).setBuff("g1_stun", 10);
                        }
                        if (tick == 11) {
                            h.assertTrue(!ImpactHammer.isCharging(p5), "Hard stun immediately interrupts Q charge");
                            h.assertTrue(Math.abs(p5.getAttributeValue(Attributes.MOVEMENT_SPEED) - p5BaseSpeed) < 1e-4,
                                    "Interrupted Q charge restores movement speed");
                            String qId = FirstGroupSkills.node("rivet", 2).getId();
                            h.assertTrue(PlayerDataProvider.get(p5).getCooldown(qId) == 0
                                            && PlayerDataProvider.get(p5).getMana() == p5ManaBefore,
                                    "Interrupted Q charge spends neither cooldown nor mana");
                        }
                        // Tick 22: Arena 4 Q started at tick 6 -> auto-releases at tick 22 (16 ticks = 0.8s)!
                        if (tick == 23) {
                            h.assertTrue(!ImpactHammer.isCharging(p4), "Q charge auto-releases at 0.8s (16 ticks)");
                            h.assertTrue(Math.abs(p4.getAttributeValue(Attributes.MOVEMENT_SPEED) - p4BaseSpeed) < 1e-4,
                                    "Released Q charge removes 25% slow");
                        }
                        if (tick == 30) {
                            // Enemy4 pushed from z=3.25 to iron wall at z=5 (dist ~1.75 <= 3.0 full charge push) -> Perfect Anchor Strike!
                            RivetPush.WallLedger ledger = RivetPush.lastLedger(enemy4.getUUID());
                            String qId4 = FirstGroupSkills.node("rivet", 2).getId();
                            h.assertTrue(ledger != null, "Full-charge Q hits enemy at 3.25 blocks and slams into wall"
                                    + " [qCd=" + PlayerDataProvider.get(p4).getCooldown(qId4)
                                    + " enemyZ=" + (enemy4.getZ() - origin4.z)
                                    + " enemyHp=" + enemy4.getHealth()
                                    + " p4Pos=" + (p4.getZ() - origin4.z) + "]");
                            h.assertTrue(ledger.strike() == TacticalAnchor.StrikeResult.PERFECT,
                                    "Contact <= 0.5 blocks from ready anchor triggers PERFECT strike; got " + ledger.strike());
                            h.assertTrue(ledger.material() == RivetPush.WallMaterial.METAL,
                                    "Iron block wall classified as METAL; got " + ledger.material());
                            h.assertTrue(ledger.rootTicks() == ImpactHammer.ANCHOR_ROOT_TICKS,
                                    "Perfect strike does NOT extend root beyond 20t (1s); got " + ledger.rootTicks());
                            // Recovery is 4s (80t) instead of 5s (100t)
                            int rec = TacticalAnchor.recovery(p4);
                            h.assertTrue(rec > 65 && rec <= 80,
                                    "Perfect anchor strike sets 4s (80t) recovery instead of 5s; got " + rec);
                            // Additive bonus on base wall ONLY: baseWall(45) * (1 + 0.25 + 0.20) = 65.25; Shield Crush = 200 * 0.35 = 70.0 (unscaled!)
                            h.assertTrue(Math.abs(ledger.baseWallDamage() - 45f * 1.45f) < 0.2f,
                                    "Full charge (+25%) and perfect (+20%) additively scale base wall damage only (65.25); got " + ledger.baseWallDamage());
                            var flankLedger = RivetPush.lastLedger(flank4.getUUID());
                            h.assertTrue(flankLedger != null && Math.abs(flankLedger.shieldCrushDamage() - 70f) < 0.2f
                                            && ledger.shieldCrushDamage() == 0f,
                                    "Only the first wall contact consumes the unscaled 70 Shield Crush: " + flankLedger);
                            h.assertTrue(ledger.shockwaveDamage() == 0f && bystander4.getHealth() == bystander4HpBefore,
                                    "Ordinary Q with only anchor/perfect strike does NOT trigger a free shockwave");
                        }
                        // ---- Arena 6 (Seam 4): Precision Breach + Perfect Strike combo ----
                        if (tick == 7) {
                            SkillSystem.cast(p6, 0); // Q slams enemy6Primary into p6's own barricade center!
                        }
                        if (tick == 20) {
                            RivetPush.WallLedger l6 = RivetPush.lastLedger(enemy6Primary.getUUID());
                            PlayerData d6 = PlayerDataProvider.get(p6);
                            h.assertTrue(l6 != null && l6.strike() == TacticalAnchor.StrikeResult.PERFECT,
                                    "Slamming into own barricade center triggers PERFECT strike alongside Precision Breach; got " + l6);
                            h.assertTrue(d6.getBuff(BreachRhythm.BUFF_RHYTHM) > 80
                                            && d6.getBuff(BreachRhythm.BUFF_PRECISION) > 0,
                                    "Own-barricade anchor strike activates 5s (100t) Precision Breach; rhythm="
                                            + d6.getBuff(BreachRhythm.BUFF_RHYTHM) + " prec=" + d6.getBuff(BreachRhythm.BUFF_PRECISION));
                            // Consume with direct basic attack; verify 50% splash on reachable enemy, 0 on wall-blocked enemy, E/W -50t/-40t ONCE
                            p6.setPos(enemy6Primary.position().add(0, 0, -1.0));
                            String eId6 = FirstGroupSkills.node("rivet", 4).getId();
                            String wId6 = FirstGroupSkills.node("rivet", 3).getId();
                            d6.setCooldown(eId6, 100);
                            d6.setCooldown(wId6, 100);
                            // Isolate the basic attack splash from the preceding area knockback.
                            enemy6Splash.setPos(b6Pos.x + 1.3, origin6.y, b6Pos.z - 0.8);
                            float splashBefore = enemy6Splash.getHealth();
                            float blockedBefore = enemy6Blocked.getHealth();
                            float primaryBefore = enemy6Primary.getHealth();
                            p6.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
                            basicAttack(p6, enemy6Primary);
                            float primaryLoss = primaryBefore - enemy6Primary.getHealth();
                            float splashLoss = splashBefore - enemy6Splash.getHealth();
                            float blockedLoss = blockedBefore - enemy6Blocked.getHealth();
                            // Independent worked-example literal: rank-5 BreachRhythm bonus = 68.4; 50% splash = 34.2
                            h.assertTrue(primaryLoss > 120f, "Precision Breach deals basic + 68.4 passive bonus; got " + primaryLoss);
                            h.assertTrue(Math.abs(splashLoss - 34.2f) < 0.1f,
                                    "Reachable enemy within 2.5 blocks takes 50% of 68.4 passive splash (34.2); got " + splashLoss);
                            h.assertTrue(blockedLoss == 0f, "Wall-blocked enemy takes 0 Precision Breach splash; got " + blockedLoss);
                            h.assertTrue(RivetPush.rootRemaining(enemy6Splash) == 0 && enemy6Splash.getActiveEffects().isEmpty(),
                                    "Precision Breach pressure wave applies NO control");
                            h.assertTrue(d6.getCooldown(eId6) == 50 && d6.getCooldown(wId6) == 60,
                                    "Precision Breach refunds E 2.5s (50t) and W 2.0s (40t) ONCE; got E="
                                            + d6.getCooldown(eId6) + " W=" + d6.getCooldown(wId6));
                            h.assertTrue(d6.getBuff(BreachRhythm.BUFF_RHYTHM) == 0
                                            && d6.getBuff(BreachRhythm.BUFF_PRECISION) == 0,
                                    "Precision Breach is consumed and does not recurse");
                        }
                        // ---- Arena 7: Cross-Rivet 3s DR + ordinary 4s rhythm expiry vent ----
                        if (tick == 7) {
                            SkillSystem.cast(p7a, 0); // Rivet A slams enemy7 into stone wall -> 14t root + 4s (80t) ordinary rhythm
                        }
                        if (tick == 20) {
                            RivetPush.WallLedger l7a = RivetPush.lastLedger(enemy7.getUUID());
                            h.assertTrue(l7a != null && l7a.rootTicks() == 14,
                                    "First Rivet ordinary wall slam roots 14t; got " + l7a);
                            h.assertTrue(PlayerDataProvider.get(p7a).getBuff(BreachRhythm.BUFF_RHYTHM) > 0
                                            && PlayerDataProvider.get(p7a).getBuff(BreachRhythm.BUFF_PRECISION) == 0,
                                    "Ordinary wall slam grants ordinary 4s Breach Rhythm, not Precision Breach");
                            // Move enemy7 back slightly and have SECOND Rivet (p7b) slam within 3s (60t) -> half root (7t)!
                            enemy7.setPos(origin7.add(0.6, 0, 2.3));
                            SkillSystem.cast(p7b, 0);
                        }
                        if (tick == 35) {
                            RivetPush.WallLedger l7b = RivetPush.lastLedger(enemy7.getUUID());
                            h.assertTrue(l7b != null && l7b.rootTicks() == 7,
                                    "Second Rivet slam within 3s halves root (14 -> 7t) across Rivets; got " + l7b);
                        }
                        if (tick == 110) {
                            // 4s (80t) ordinary rhythm from tick ~15 has expired by tick 110 -> vents without bonus or refund
                            PlayerData d7a = PlayerDataProvider.get(p7a);
                            h.assertTrue(d7a.getBuff(BreachRhythm.BUFF_RHYTHM) == 0,
                                    "Expired Breach Rhythm vents cleanly after 4s window");
                            String eId7 = FirstGroupSkills.node("rivet", 4).getId();
                            d7a.setCooldown(eId7, 100);
                            float before7 = enemy7.getHealth();
                            basicAttack(p7a, enemy7);
                            float expiredHitLoss = before7 - enemy7.getHealth();
                            h.assertTrue(expiredHitLoss < 80f && d7a.getCooldown(eId7) == 100,
                                    "Expired Breach Rhythm grants neither 68.4 bonus damage nor cooldown refund; loss=" + expiredHitLoss);
                        }
                        // ---- Arena 8: Step (no wall), Corner (wall hit), Two-wall DR, and Cleanup ----
                        if (tick == 7) {
                            SkillSystem.cast(p8Step, 0);
                            SkillSystem.cast(p8Corner, 0);
                        }
                        if (tick == 20) {
                            h.assertTrue(RivetPush.lastLedger(e8Step.getUUID()) == null,
                                    "Passable step slab must NOT trigger wall collision");
                            RivetPush.WallLedger cornerL = RivetPush.lastLedger(e8Corner.getUUID());
                            h.assertTrue(cornerL != null && cornerL.rootTicks() == 14,
                                    "Corner wall slam triggers ordinary 14t wall collision; got " + cornerL);
                            // Two-wall test: push e8Corner back toward opposite wall at z=-1 within 3s -> halved root (7t)!
                            PlayerDataProvider.get(p8Corner).setCooldown(FirstGroupSkills.node("rivet", 2).getId(), 0);
                            e8Corner.setPos(origin8.add(3, 0, 1.0));
                            p8Corner.setPos(origin8.add(3, 0, 2.2));
                            p8Corner.setYRot(180f);
                            SkillSystem.cast(p8Corner, 0);
                        }
                        if (tick == 35) {
                            RivetPush.WallLedger secondWallL = RivetPush.lastLedger(e8Corner.getUUID());
                            h.assertTrue(secondWallL != null && secondWallL.rootTicks() == 7,
                                    "Consecutive two-wall slam within 3s halves root (14 -> 7t); got " + secondWallL);
                        }
                        if (tick == 112) {
                            // Cleanup check: active Q charge + barricade + anchor + rhythm cleared cleanly by AbilityRuntime.clear
                            p8Step.setPos(origin8.add(-4, 0, 0));
                            p8Step.setYRot(180f); p8Step.setXRot(30f);
                            PlayerDataProvider.get(p8Step).setCooldown(FirstGroupSkills.node("rivet", 3).getId(), 0);
                            PlayerDataProvider.get(p8Step).setCooldown(FirstGroupSkills.node("rivet", 2).getId(), 0);
                            SkillSystem.cast(p8Step, 1);
                            ImpactHammer.startCharge(p8Step);
                            AbilityRuntime.clear(p8Step);
                            h.assertTrue(TacticalAnchor.anchor(p8Step) == null
                                            && RivetBarricades.active(p8Step) == null
                                            && !ImpactHammer.isCharging(p8Step)
                                            && !TacticalAnchor.isReclaiming(p8Step)
                                            && PlayerDataProvider.get(p8Step).getBuff(BreachRhythm.BUFF_RHYTHM) == 0,
                                    "AbilityRuntime.clear removes anchor, barricade, charge, reclaim, and rhythm cleanly");
                        }
                        // Tick 6: Diagonal 45-degree rotation replaces old barricade
                        if (tick == 6) {
                            d0.setCooldown(wId, 0);
                            d0.setMana(500f);
                            h.assertTrue(TacticalAnchor.deployWithRotation(p0, 45f),
                                    "45-degree rotated barricade succeeds on open ground");
                            RivetBarricades.Barricade bRot = RivetBarricades.active(p0);
                            bRotRef[0] = bRot;
                            h.assertTrue(bRot != null && bRot.id != b0.id,
                                    "Legal rotated placement replaces old barricade");
                            h.assertTrue(Math.abs(Math.abs(bRot.normal.x) - Math.sqrt(0.5)) < 0.08
                                            && Math.abs(bRot.normal.z + Math.sqrt(0.5)) < 0.08,
                                    "Rotated 45-degree barricade normal is diagonal; got " + bRot.normal);
                            h.assertTrue(RivetBarricades.lastRemovalReason(p0.getUUID()) == RivetBarricades.RemovalReason.REPLACED,
                                    "Legal replacement records REPLACED removal reason");
                        }
                        // Tick 12: Narrow corridor blocks 3x2.5x0.7 footprint -> rejected, preserves bRot
                        if (tick == 12) {
                            for (int y = 0; y <= 2; y++) {
                                setBlock(h, savedBlocks, base0.offset(-1, y, 3), Blocks.STONE.defaultBlockState());
                                setBlock(h, savedBlocks, base0.offset(1, y, 3), Blocks.STONE.defaultBlockState());
                            }
                            d0.setCooldown(wId, 0);
                            d0.setMana(500f);
                            p0.setYRot(0f);
                            p0.setXRot(28f);
                            h.assertTrue(!TacticalAnchor.deployWithRotation(p0, 0f),
                                    "Barricade whose 3x2.5x0.7 footprint collides with corridor walls must be rejected");
                            h.assertTrue(d0.getMana() == 500f && d0.getCooldown(wId) == 0,
                                    "Rejected W placement spends neither mana nor cooldown");
                            h.assertTrue(RivetBarricades.active(p0) != null && RivetBarricades.active(p0).id == bRotRef[0].id,
                                    "Illegal replacement must preserve the existing barricade");
                            // Unloaded chunk far away must return false without loading chunks
                            Vec3 farUnloaded = new Vec3(origin0.x + 8000.0, origin0.y, origin0.z + 8000.0);
                            h.assertTrue(!RivetBarricades.isFootprintValid(h.getLevel(), farUnloaded, new Vec3(0, 0, -1)),
                                    "Unloaded chunk footprint is rejected");
                            h.assertTrue(h.getLevel().getChunkSource().getChunkNow(((int) farUnloaded.x) >> 4, ((int) farUnloaded.z) >> 4) == null,
                                    "Footprint check never force-loads an unloaded chunk");
                        }
                        // Tick 7: Arena 2 wall anchor reclaim should finish (0.35s = 7 ticks)
                        if (tick == 7) {
                            h.assertTrue(!TacticalAnchor.isReclaiming(p2) && TacticalAnchor.anchor(p2) == null,
                                    "Wall anchor reclaim completes in 0.35s (7 ticks) and removes anchor");
                            int cdAfter = d2.getCooldown(wId);
                            h.assertTrue(cdAfter == 70,
                                    "Reclaim refunds 30% of remaining W cooldown (100 -> 70); got " + cdAfter);
                            h.assertTrue(d2.getMana() == 0f, "Reclaim never refunds mana");
                            int recAfter = TacticalAnchor.recovery(p2);
                            h.assertTrue(recAfter >= recBefore2 - 8 && recAfter > 0,
                                    "Reclaim never resets anchor strike recovery; got " + recAfter);
                        }
                        // Tick 21: Arena 1 barricade first-second lock expires -> start reclaim while on CD & 0 mana
                        if (tick == 21) {
                            PlayerData d1 = PlayerDataProvider.get(p1);
                            d1.setCooldown(wId, 100);
                            d1.setMana(0f);
                            p1CdBefore[0] = 100;
                            p1.setXRot(12f);
                            h.assertTrue(TacticalAnchor.startReclaim(p1),
                                    "Barricade reclaim succeeds after 1.0s lock even while W is on cooldown");
                        }
                        if (tick == 28) {
                            PlayerData d1 = PlayerDataProvider.get(p1);
                            h.assertTrue(RivetBarricades.active(p1) == null && TacticalAnchor.anchor(p1) == null,
                                    "Barricade reclaim removes both barricade and its front anchor after 0.35s");
                            int cdAfter = d1.getCooldown(wId);
                            h.assertTrue(cdAfter == 70,
                                    "Barricade reclaim refunds 30% remaining W cooldown (100 -> 70); got " + cdAfter);
                            h.assertTrue(d1.getMana() == 0f, "Barricade reclaim never refunds mana");
                        }
                        // Tick 10: Keheng Q projectile has reached & been intercepted by Arena 3 barricade
                        if (tick == 10) {
                            RivetBarricades.Barricade b = RivetBarricades.active(p3);
                            h.assertTrue(p3.getHealth() == p3HpBeforeKeheng,
                                    "Enemy Keheng Q projectile is blocked by barricade before reaching Rivet");
                            h.assertTrue(b != null && b.remainingHits() == 1,
                                    "Enemy Keheng Q deducts 1 durability (2 -> 1); got " + (b == null ? -1 : b.remainingHits()));
                            // Now second enemy (Shuo) casts E (DuanLiuSkill double slash) near barricade -> 3rd collaborative hit breaks barricade & clears anchor
                            enemy3b.setPos(b.center.add(0, 0, 1.5));
                            enemy3b.setYRot(180f);
                            enemy3b.setXRot(0f);
                            SkillSystem.cast(enemy3b, 2);
                        }
                        if (tick == 22) {
                            h.assertTrue(RivetBarricades.active(p3) == null && TacticalAnchor.anchor(p3) == null,
                                    "Third collaborative enemy hit breaks barricade and clears its anchor");
                            h.assertTrue(RivetBarricades.lastRemovalReason(p3.getUUID()) == RivetBarricades.RemovalReason.ENEMY_BROKEN,
                                    "Enemy destruction records ENEMY_BROKEN removal reason");
                        }
                        if (tick == FINISH_TICK) {
                            done[0] = true;
                            cleanup.run();
                            h.succeed();
                        }
                    } catch (Throwable ex) {
                        done[0] = true;
                        cleanup.run();
                        throw ex;
                    }
                });
            }
        } catch (Throwable ex) {
            done[0] = true;
            cleanup.run();
            throw ex;
        }
    }

    private static void verifyInputStateAndCodec(GameTestHelper h) {
        // 1) Payload wire codec round-trip
        for (RivetInputPayload.Action action : RivetInputPayload.Action.values()) {
            RivetInputPayload orig = new RivetInputPayload(action, 45f);
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                RivetInputPayload.CODEC.encode(buf, orig);
                RivetInputPayload decoded = RivetInputPayload.CODEC.decode(buf);
                h.assertTrue(decoded.equals(orig), "RivetInputPayload round-trips cleanly: " + action);
            } finally {
                buf.release();
            }
        }

        // 2) Fast tap (< 4 ticks) deploys immediately at 0 deg without entering preview
        RivetInputState st = new RivetInputState();
        h.assertTrue(st.pressW(10, false, false, false).kind() == RivetInputState.OutputKind.NONE,
                "Pressing W starts pending gesture without immediate cast");
        st.tickW(12);
        h.assertTrue(!st.isPreviewing(), "Short hold (<4t) stays out of preview");
        var tapOut = st.releaseW();
        h.assertTrue(tapOut.kind() == RivetInputState.OutputKind.DEPLOY_W && tapOut.yawOffsetDeg() == 0f,
                "Fast tap deploys immediately with 0 deg rotation");

        // 3) Long hold enters preview, wheel rotates 15 deg, crouch+wheel rotates 45 deg, release confirms & resets
        st.pressW(20, false, false, false);
        st.tickW(24);
        h.assertTrue(st.isPreviewing(), "Holding W >= 4t enters preview mode");
        h.assertTrue(st.scroll(1.0, false) && Math.abs(st.yawOffsetDeg() - 15f) < 1e-4f,
                "Scroll rotates preview by 15 degrees");
        h.assertTrue(st.scroll(1.0, true) && Math.abs(st.yawOffsetDeg() - 60f) < 1e-4f,
                "Crouch+scroll rotates preview by 45 degrees");
        var holdOut = st.releaseW();
        h.assertTrue(holdOut.kind() == RivetInputState.OutputKind.DEPLOY_W
                        && Math.abs(holdOut.yawOffsetDeg() - 60f) < 1e-4f,
                "Releasing W confirms preview with accumulated rotation");
        h.assertTrue(!st.isPreviewing() && st.yawOffsetDeg() == 0f, "Exiting preview resets rotation to 0");

        // 4) Right-click cancels preview and resets rotation; subsequent release emits NONE
        st.pressW(40, false, false, false);
        st.tickW(45);
        st.scroll(-1.0, false);
        h.assertTrue(st.rightClick(), "Right-click consumes and cancels active W preview");
        h.assertTrue(!st.isPreviewing() && st.yawOffsetDeg() == 0f, "Cancel resets preview and rotation");
        h.assertTrue(st.releaseW().kind() == RivetInputState.OutputKind.NONE,
                "Release after right-click cancel sends nothing");

        // 5) Crouch+W on own visible device locks RECLAIM, mutually exclusive with scroll rotation
        var recOut = st.pressW(60, true, true, true);
        h.assertTrue(recOut.kind() == RivetInputState.OutputKind.RECLAIM_W,
                "Crouch+W on visible own device triggers RECLAIM_W");
        h.assertTrue(!st.scroll(1.0, true) && st.yawOffsetDeg() == 0f,
                "Scroll during crouch-W reclaim is ignored (mutually exclusive with rotation)");
        h.assertTrue(st.releaseW().kind() == RivetInputState.OutputKind.NONE,
                "Releasing crouch-W after reclaim does not also deploy W");
    }

    private static void verifySeam3PureHelpers(GameTestHelper h, Map<BlockPos, BlockState> saved) {
        // Push-line estimate colors: GRAY (no enemy), WHITE (no wall), ORANGE (wall no anchor), CYAN (anchor ready)
        Vec3 dir = new Vec3(0, 0, 1);
        Vec3 enemy = new Vec3(0, 100, 2);
        Vec3 wall = new Vec3(0, 100, 3.5);
        h.assertTrue(ImpactHammer.estimatePushLine(null, dir, 2.0, null, true, wall, false, false).color()
                == ImpactHammer.PushLineColor.GRAY, "No target estimates GRAY push line");
        h.assertTrue(ImpactHammer.estimatePushLine(enemy, dir, 2.0, null, true, wall, false, false).color()
                == ImpactHammer.PushLineColor.WHITE, "Target with no wall estimates WHITE push line");
        h.assertTrue(ImpactHammer.estimatePushLine(enemy, dir, 2.0, wall, false, wall, false, false).color()
                == ImpactHammer.PushLineColor.ORANGE, "Wall without ready anchor estimates ORANGE push line");
        h.assertTrue(ImpactHammer.estimatePushLine(enemy, dir, 2.0, wall, true, wall.add(0.5, 0, 0), false, false).color()
                == ImpactHammer.PushLineColor.CYAN, "Wall within 1.5 blocks of ready anchor estimates CYAN push line");

        // Material classification: STONE, METAL, WOOD, DIRT, ICE
        BlockPos probe = h.absolutePos(new BlockPos(2, 100, 2));
        setBlock(h, saved, probe, Blocks.STONE.defaultBlockState());
        h.assertTrue(RivetPush.classifyWallMaterial(h.getLevel(), Vec3.atCenterOf(probe), dir, null) == RivetPush.WallMaterial.STONE,
                "Stone classified as STONE");
        setBlock(h, saved, probe, Blocks.IRON_BLOCK.defaultBlockState());
        h.assertTrue(RivetPush.classifyWallMaterial(h.getLevel(), Vec3.atCenterOf(probe), dir, null) == RivetPush.WallMaterial.METAL,
                "Iron block classified as METAL");
        setBlock(h, saved, probe, Blocks.OAK_PLANKS.defaultBlockState());
        h.assertTrue(RivetPush.classifyWallMaterial(h.getLevel(), Vec3.atCenterOf(probe), dir, null) == RivetPush.WallMaterial.WOOD,
                "Oak planks classified as WOOD");
        setBlock(h, saved, probe, Blocks.DIRT.defaultBlockState());
        h.assertTrue(RivetPush.classifyWallMaterial(h.getLevel(), Vec3.atCenterOf(probe), dir, null) == RivetPush.WallMaterial.DIRT,
                "Dirt classified as DIRT");
        setBlock(h, saved, probe, Blocks.PACKED_ICE.defaultBlockState());
        h.assertTrue(RivetPush.classifyWallMaterial(h.getLevel(), Vec3.atCenterOf(probe), dir, null) == RivetPush.WallMaterial.ICE,
                "Packed ice classified as ICE");
    }

    private static void verifySeam5ModelsAndVfx(GameTestHelper h) {
        // 1) Barricade 3D model + LOD packaged in rivet_models_mesh.json
        var models = RosterProjectileModels.load("rivet_models_mesh.json");
        int fullFaces = models.faces("barricade");
        int lodFaces = models.faces("barricade_lod");
        h.assertTrue(fullFaces > 0 && lodFaces > 0 && lodFaces < fullFaces,
                "3-segment barricade model and smaller LOD are compiled into rivet_models_mesh.json; full="
                        + fullFaces + " lod=" + lodFaces);

        // 2) Barricade WALL meshes use RIVET_MODEL and distinguish 3 durability tiers (hits 0/1/2)
        var b0 = AbilityVfxGeometry.build(new AbilityVfxPayload(1, -1, RivetVfx.THEME, RivetVfx.BARRICADE_VARIANT,
                AbilityVfxGeometry.WALL, Vec3.ZERO, new Vec3(0, 0, 1), 1.5f, 0f, 6, 100, false), 1f, false);
        var b1 = AbilityVfxGeometry.build(new AbilityVfxPayload(1, -1, RivetVfx.THEME, RivetVfx.BARRICADE_VARIANT,
                AbilityVfxGeometry.WALL, Vec3.ZERO, new Vec3(0, 0, 1), 1.5f, 1f, 6, 100, false), 1f, false);
        var b2 = AbilityVfxGeometry.build(new AbilityVfxPayload(1, -1, RivetVfx.THEME, RivetVfx.BARRICADE_VARIANT,
                AbilityVfxGeometry.WALL, Vec3.ZERO, new Vec3(0, 0, 1), 1.5f, 2f, 6, 100, false), 1f, false);
        h.assertTrue(b0.stream().anyMatch(q -> q.material() == AbilityVfxMaterials.RIVET_MODEL),
                "Barricade world render emits actual 3D barricade model faces");
        h.assertTrue(b0.size() <= 192 && b1.size() <= 192 && b2.size() <= 192,
                "All 3 barricade durability tiers stay within 192-quad budget");
        h.assertTrue(!b0.equals(b1) && !b1.equals(b2) && !b0.equals(b2),
                "Barricade 3/2/1 durability states produce distinct geometry/lights");

        // 3) Anchor ready / recovery / tow-latched states are distinct
        var aRec = AbilityVfxGeometry.build(new AbilityVfxPayload(1, -1, RivetVfx.THEME, 3,
                AbilityVfxGeometry.WALL, Vec3.ZERO, new Vec3(0, 0, 1), 0.38f, 0f, 5, 100, false), 1f, false);
        var aReady = AbilityVfxGeometry.build(new AbilityVfxPayload(1, -1, RivetVfx.THEME, 3,
                AbilityVfxGeometry.WALL, Vec3.ZERO, new Vec3(0, 0, 1), 0.38f, 1f, 5, 100, false), 1f, false);
        var aLatch = AbilityVfxGeometry.build(new AbilityVfxPayload(1, -1, RivetVfx.THEME, 3,
                AbilityVfxGeometry.WALL, Vec3.ZERO, new Vec3(0, 0, 1), 0.38f, 2f, 5, 100, false), 1f, false);
        h.assertTrue(!aRec.equals(aReady) && !aReady.equals(aLatch) && !aRec.equals(aLatch),
                "Anchor ready, recovery, and tow-latched states are visually distinct");

        // 4) Perfect strike vs ordinary anchor strike, and Precision Breach vs ordinary rhythm are distinct
        var anchorBurst = AbilityVfxGeometry.build(new AbilityVfxPayload(1, -1, RivetVfx.THEME, 2,
                AbilityVfxGeometry.BURST, Vec3.ZERO, new Vec3(0, 0, 1), 0.9f, RivetVfx.ANCHOR_HIT, 14, 100, false), 3f, false);
        var perfectBurst = AbilityVfxGeometry.build(new AbilityVfxPayload(1, -1, RivetVfx.THEME, 2,
                AbilityVfxGeometry.BURST, Vec3.ZERO, new Vec3(0, 0, 1), 1.0f, RivetVfx.PERFECT_ANCHOR_HIT, 14, 100, false), 3f, false);
        var ordRhythm = AbilityVfxGeometry.build(new AbilityVfxPayload(1, -1, RivetVfx.THEME, 1,
                AbilityVfxGeometry.BURST, Vec3.ZERO, new Vec3(0, 0, 1), 0.52f, RivetVfx.RHYTHM_HIT, 8, 100, false), 2f, false);
        var precRhythm = AbilityVfxGeometry.build(new AbilityVfxPayload(1, -1, RivetVfx.THEME, 1,
                AbilityVfxGeometry.BURST, Vec3.ZERO, new Vec3(0, 0, 1), 0.85f, RivetVfx.PRECISION_RHYTHM_HIT, 10, 100, false), 2f, false);
        h.assertTrue(!perfectBurst.isEmpty() && !anchorBurst.equals(perfectBurst),
                "Perfect anchor strike renders distinct white-cyan double-ring burst");
        h.assertTrue(!precRhythm.isEmpty() && !ordRhythm.equals(precRhythm),
                "Precision Breach renders distinct orange-white double-ring burst");

        // 5) Four barricade removal bursts are non-empty, bounded, and pairwise distinct
        var rmExpire = AbilityVfxGeometry.build(new AbilityVfxPayload(1, -1, RivetVfx.THEME, RivetVfx.BARRICADE_VARIANT,
                AbilityVfxGeometry.BURST, Vec3.ZERO, new Vec3(0, 0, 1), 1.1f, RivetVfx.BARRICADE_EXPIRE, 9, 100, false), 2f, false);
        var rmRetract = AbilityVfxGeometry.build(new AbilityVfxPayload(1, -1, RivetVfx.THEME, RivetVfx.BARRICADE_VARIANT,
                AbilityVfxGeometry.BURST, Vec3.ZERO, new Vec3(0, 0, 1), 1.1f, RivetVfx.BARRICADE_RETRACT, 9, 100, false), 2f, false);
        var rmBreak = AbilityVfxGeometry.build(new AbilityVfxPayload(1, -1, RivetVfx.THEME, RivetVfx.BARRICADE_VARIANT,
                AbilityVfxGeometry.BURST, Vec3.ZERO, new Vec3(0, 0, 1), 1.1f, RivetVfx.BARRICADE_BREAK, 9, 100, false), 2f, false);
        var rmShatter = AbilityVfxGeometry.build(new AbilityVfxPayload(1, -1, RivetVfx.THEME, RivetVfx.BARRICADE_VARIANT,
                AbilityVfxGeometry.BURST, Vec3.ZERO, new Vec3(0, 0, 1), 1.45f, RivetVfx.BARRICADE_SHATTER, 14, 100, false), 2f, false);
        h.assertTrue(!rmExpire.isEmpty() && !rmRetract.isEmpty() && !rmBreak.isEmpty() && !rmShatter.isEmpty(),
                "All four barricade removal states emit non-empty meshes");
        h.assertTrue(!rmExpire.equals(rmRetract) && !rmRetract.equals(rmBreak) && !rmBreak.equals(rmShatter)
                        && !rmExpire.equals(rmShatter),
                "Expire, replace/reclaim, enemy break, and breach shatter bursts are visually distinct");

        // 6) W hold-preview renders actual 3D barricade/anchor models (valid cyan vs invalid red, <= 192 quads)
        var prevValid = AbilityVfxGeometry.build(new AbilityVfxPayload(1, -1, RivetVfx.THEME, RivetVfx.BARRICADE_VARIANT,
                AbilityVfxGeometry.RETICLE, Vec3.ZERO, new Vec3(0, 0, 1), 1.5f, 1f, 3, 100, true), 0.5f, false);
        var prevInvalid = AbilityVfxGeometry.build(new AbilityVfxPayload(1, -1, RivetVfx.THEME, RivetVfx.BARRICADE_VARIANT,
                AbilityVfxGeometry.INVALID, Vec3.ZERO, new Vec3(0, 0, 1), 1.5f, 1f, 3, 100, true), 0.5f, false);
        h.assertTrue(prevValid.stream().anyMatch(q -> q.material() == AbilityVfxMaterials.RIVET_MODEL)
                        && prevInvalid.stream().anyMatch(q -> q.material() == AbilityVfxMaterials.RIVET_MODEL),
                "W barricade hold-preview emits actual 3D barricade model faces");
        h.assertTrue(prevValid.size() <= 192 && prevInvalid.size() <= 192 && !prevValid.equals(prevInvalid),
                "Valid cyan and invalid red 3D barricade previews stay within 192-quad budget and are distinct");
    }

    private static Vec3 prepareArena(GameTestHelper h, Map<BlockPos, BlockState> saved, int index) {
        BlockPos base = h.absolutePos(new BlockPos(6, 100 + index * 16, 6));
        CombatChunks.prepare(h.getLevel(), base);
        for (int x = -8; x <= 8; x++) {
            for (int z = -8; z <= 12; z++) {
                setBlock(h, saved, base.offset(x, -1, z), Blocks.STONE.defaultBlockState());
                for (int y = 0; y <= 5; y++) {
                    BlockPos air = base.offset(x, y, z);
                    if (!h.getLevel().getBlockState(air).isAir()) {
                        setBlock(h, saved, air, Blocks.AIR.defaultBlockState());
                    }
                }
            }
        }
        return new Vec3(base.getX() + 0.5, base.getY(), base.getZ() + 0.5);
    }

    private static void setBlock(GameTestHelper h, Map<BlockPos, BlockState> saved, BlockPos pos, BlockState state) {
        saved.putIfAbsent(pos.immutable(), h.getLevel().getBlockState(pos));
        h.getLevel().setBlockAndUpdate(pos, state);
    }

    private static ServerPlayer spawnRivet(GameTestHelper h, List<ServerPlayer> players, Vec3 origin, Faction faction) {
        ServerPlayer player = spawnHero(h, players, origin, faction, "rivet");
        PlayerData data = PlayerDataProvider.get(player);
        for (int idx : new int[]{1, 2, 4, 7}) {
            AbilitySkill node = FirstGroupSkills.node("rivet", idx);
            if (node != null) PlayerDataProvider.upgradeSkill(player, node.getId());
        }
        CharacterType.applyInitialAttributes(player, CharacterType.byId("rivet"));
        FirstGroupGrowth.initialize(player, data);
        PlayerHealthSystem.fill(player);
        data.setMana(500f);
        return player;
    }

    private static ServerPlayer spawnHero(GameTestHelper h, List<ServerPlayer> players, Vec3 origin,
            Faction faction, String heroId) {
        ServerLevel level = h.getLevel();
        var server = level.getServer();
        var profile = new com.mojang.authlib.GameProfile(UUID.randomUUID(), "r214_" + heroId + "_" + players.size());
        ServerPlayer player = new ServerPlayer(server, level, profile, net.minecraft.server.level.ClientInformation.createDefault());
        Connection conn = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(conn);
        player.connection = new ServerGamePacketListenerImpl(server, conn, player, CommonListenerCookie.createInitial(profile, false)) {
            @Override public void send(Packet<?> packet) {}
        };
        player.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
        player.setGameMode(GameType.SURVIVAL);
        player.setNoGravity(true);
        player.setPos(origin.x, origin.y, origin.z);
        player.setOnGround(true);
        level.addNewPlayer(player);
        server.getPlayerList().getPlayersByUUID().put(player.getUUID(), player);
        players.add(player);

        PlayerDataProvider.resetForHostSession(player);
        PlayerData data = PlayerDataProvider.get(player);
        data.setFaction(faction);
        PlayerDataProvider.chooseCharacter(player, CharacterType.byId(heroId));
        data.setLevel(20);
        data.refundAllSkillPointsForTraining();
        CharacterType.applyInitialAttributes(player, CharacterType.byId(heroId));
        FirstGroupGrowth.initialize(player, data);
        PlayerHealthSystem.fill(player);
        player.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        player.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
        player.getAttribute(ModAttributes.TENACITY).setBaseValue(0);
        data.setMana(500f);
        return player;
    }

    private static void basicAttack(ServerPlayer player, net.minecraft.world.entity.LivingEntity target) {
        try {
            var field = net.minecraft.world.entity.LivingEntity.class.getDeclaredField("attackStrengthTicker");
            field.setAccessible(true);
            field.setInt(player, 200);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
        target.damageCooldownTime = 0;
        player.fallDistance = 0f;
        player.attack(target);
    }
}
