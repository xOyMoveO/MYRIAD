package com.myriad.game.hero.casters;

import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.ability.AbilityVisualLifetime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.skills.hanze.AbsoluteZeroSkill;
import com.myriad.character.skills.hanze.FrostShatter;
import com.myriad.character.skills.hanze.FrozenExpanseSkill;
import com.myriad.character.skills.hanze.IceBarrierVfxGeometry;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.character.skills.hanze.IceVfxGeometry;
import com.myriad.combat.MagicBullet;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.lane.LaneMinionEntity;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import com.myriad.registry.ModEntities;
import com.myriad.registry.ModSounds;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.Vec3;

/**
 * Comprehensive server & geometry GameTest for #287 (barriers, terrain edges, melt vs shatter)
 * and #288 (Absolute Zero dynamic expanded warning & Frozen Expanse pulses/recast/multi-blast).
 */
public final class HanzeBarrierZoneChecks {
    private static final float BASE_HP = 10000f;
    private static final int FINISH_TICK = 120;

    private final GameTestHelper h;
    private final boolean prevMod = ModState.isEnabled();
    private final boolean prevTraining = TrainingMode.isEnabled();
    private final boolean prevNoMana = TrainingMode.isNoMana();
    private final boolean prevNoCooldown = TrainingMode.isNoCooldown();
    private final List<ServerPlayer> actors = new ArrayList<>();
    private final List<ServerPlayer> levelPlayers = new ArrayList<>();
    private final List<LaneMinionEntity> minions = new ArrayList<>();
    private final Map<UUID, List<AbilityVfxPayload>> vfxLog = new HashMap<>();
    private final Map<UUID, List<ClientboundSoundPacket>> soundLog = new HashMap<>();
    private final Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
    private int arenaIndex;
    private boolean done;

    private HanzeBarrierZoneChecks(GameTestHelper h) {
        this.h = h;
    }

    public static void run(GameTestHelper h) {
        new HanzeBarrierZoneChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);

        try {
            HanzeFlipbookChecks.verify(h);
            verifyGeometryRecipes();

            // Arena 0 (#287): W Frost Wall 80t shield vs 90t wall, exact expiry ticks 89/90/91, natural melt vs no shatter VFX/sound.
            Vec3 o0 = arena();
            ServerPlayer wOwner = hero(o0, "hanze", Faction.GUARDIAN, true);
            learn(wOwner, 3);
            ServerPlayer wDashEnemy = hero(o0.add(0, 0, 3.0), "chixiao", Faction.DESTRUCTION, true);
            ServerPlayer wAlly = hero(o0.add(1.5, 0, 3.0), "chixiao", Faction.GUARDIAN, true);
            ServerPlayer wSlowVictim = hero(o0.add(0, 0, 5.5), "shuo", Faction.DESTRUCTION, true);

            // Arena 1 (#287): Movement & terrain boundaries (walk, diagonal edge/gap, stair slab, narrow corner spawn, overlapping Wall+Bastion).
            Vec3 o1 = arena();
            ServerPlayer tOwner = hero(o1, "hanze", Faction.GUARDIAN, true);
            learn(tOwner, 3, 7);
            ServerPlayer tWalker = hero(o1.add(0, 0, 8.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer tDiag = hero(o1.add(2.7, 0, 7.6), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer tGap = hero(o1.add(3.6, 0, 7.6), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer tStair = hero(o1.add(-1.5, 0.5, 7.5), "shuo", Faction.DESTRUCTION, true);
            // Half-slab curb running parallel behind the wall at z=5..8 on x=-2..-1.
            BlockPos stairOrigin = BlockPos.containing(o1);
            for (int x = -2; x <= -1; x++) {
                for (int z = 5; z <= 8; z++) {
                    setBlock(stairOrigin.offset(x, 0, z),
                            Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM));
                }
            }
            // Narrow doorway / solid corner box on a separate side of Arena 1 (x=7..10, z=4..8).
            Vec3 cOwnerPos = o1.add(8.0, 0, 0);
            ServerPlayer cOwner = hero(cOwnerPos, "hanze", Faction.GUARDIAN, true);
            learn(cOwner, 3);
            BlockPos cornerBase = BlockPos.containing(cOwnerPos);
            // Solid stone wall directly behind enemy at z=7, plus side cheeks at x=6 and x=10 (relative -2/+2).
            for (int y = 0; y <= 2; y++) {
                for (int dx = -2; dx <= 2; dx++) {
                    setBlock(cornerBase.offset(dx, y, 6), Blocks.STONE.defaultBlockState());
                }
                setBlock(cornerBase.offset(-2, y, 5), Blocks.STONE.defaultBlockState());
                setBlock(cornerBase.offset(2, y, 5), Blocks.STONE.defaultBlockState());
                setBlock(cornerBase.offset(-2, y, 4), Blocks.STONE.defaultBlockState());
                setBlock(cornerBase.offset(2, y, 4), Blocks.STONE.defaultBlockState());
            }
            ServerPlayer cTrapped = hero(cOwnerPos.add(0, 0, 5.0), "shuo", Faction.DESTRUCTION, true);

            // Arena 2 (#287): R-B Winter Bastion occlusion (visible vs occluded ally & enemy), 100t expiry, collapse hit matrix & discrepancy probe.
            Vec3 o2 = arena();
            ServerPlayer bOwner = hero(o2, "hanze", Faction.GUARDIAN, true);
            learn(bOwner, 7);
            ServerPlayer bAllyVis = hero(o2.add(3.0, 0, 0), "shuo", Faction.GUARDIAN, true);
            ServerPlayer bAllyOcc = hero(o2.add(-3.0, 0, 0), "shuo", Faction.GUARDIAN, true);
            ServerPlayer bEnemyVis = hero(o2.add(0, 0, 3.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer bEnemyLethal = hero(o2.add(2, 0, 3), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer bEnemyOcc = hero(o2.add(-3.5, 0, 2.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer bDashEnemy = hero(o2.add(0, 0, 2.5), "chixiao", Faction.DESTRUCTION, true);
            BlockPos o2Block = BlockPos.containing(o2);
            for (int y = 0; y <= 2; y++) {
                for (int dz = -1; dz <= 2; dz++) {
                    setBlock(o2Block.offset(-2, y, dz), Blocks.STONE.defaultBlockState());
                }
            }

            // Arena 3 (#287): Bastion normal collapse geometry & LOS discrepancy (front, flank, far-front 7.5b inside r=8, occluded behind pillar).
            Vec3 o3 = arena();
            ServerPlayer sOwner = hero(o3, "hanze", Faction.GUARDIAN, true);
            learn(sOwner, 7);
            ServerPlayer sFront = hero(o3.add(0, 0, 9.5), "shuo", Faction.DESTRUCTION, true);      // fwd=+5.0, side=0
            ServerPlayer sFlank = hero(o3.add(5.5, 0, 5.5), "shuo", Faction.DESTRUCTION, true);    // near right wing tip
            ServerPlayer sFarFront = hero(o3.add(0, 0, 12.0), "shuo", Faction.DESTRUCTION, true);  // fwd=+7.5 (within r=8 of center, outside 6.5 rect)
            ServerPlayer sLosBlock = hero(o3.add(2.0, 0, 9.0), "shuo", Faction.DESTRUCTION, true);
            BlockPos o3Block = BlockPos.containing(o3);
            for (int y = 0; y <= 2; y++) {
                setBlock(o3Block.offset(1, y, 7), Blocks.STONE.defaultBlockState());
                setBlock(o3Block.offset(2, y, 7), Blocks.STONE.defaultBlockState());
            }

            // Arena 4 (#287): Directional Lance shatter VFX codes (310 Wall 6x7, 311 Bastion 8x7.5) & Bastion collapse (312).
            Vec3 o4 = arena();
            ServerPlayer lWallOwner = hero(o4.add(-6, 0, 0), "hanze", Faction.GUARDIAN, true);
            learn(lWallOwner, 3, 5);
            ServerPlayer lBastOwner = hero(o4.add(6, 0, 0), "hanze", Faction.GUARDIAN, true);
            learn(lBastOwner, 5, 7);

            // Arena 5 (#288): E-A Absolute Zero empty ground (4.5), wall overlap/edge (6.0), mid-windup expire shrink (6.0->4.5), interrupt cancel, settlement order.
            Vec3 o5 = arena();
            ServerPlayer eEmpty = hero(o5.add(-8, 0, 0), "hanze", Faction.GUARDIAN, true);
            learn(eEmpty, 4);
            ServerPlayer eEmptyFar = hero(o5.add(-8, 0, 10.4), "shuo", Faction.DESTRUCTION, true); // 5.4b from z=5 -> must miss

            ServerPlayer eShrink = hero(o5, "hanze", Faction.GUARDIAN, true);
            learn(eShrink, 3, 4);
            ServerPlayer eShrinkFar = hero(o5.add(0, 0, 10.4), "shuo", Faction.DESTRUCTION, true); // 5.4b from z=5 -> must miss after wall expires

            ServerPlayer eCancel = hero(o5.add(8, 0, 0), "hanze", Faction.GUARDIAN, true);
            learn(eCancel, 3, 4);
            ServerPlayer eCancelTarget = hero(o5.add(8, 0, 5.0), "shuo", Faction.DESTRUCTION, true);

            // Arena 6 (#288): E-A edge overlap expands 4.5->6.0 AND verifies exact settlement order (wall shatter -> old Brittle -> E-A dmg -> direct freeze).
            Vec3 o6 = arena();
            ServerPlayer eOrder = hero(o6, "hanze", Faction.GUARDIAN, true);
            learn(eOrder, 3, 4);
            ServerPlayer ePreBrittle = hero(o6.add(0, 0, 5.0), "shuo", Faction.DESTRUCTION, true);
            // Place eEdgeFar 5.6b west of E-A center (0,0,5) so it is strictly outside W's 3b cast & 5b shatter, hit ONLY by expanded 6.0b E-A!
            ServerPlayer eEdgeFar = hero(o6.add(-5.6, 0, 5.0), "shuo", Faction.DESTRUCTION, true);

            // Arena 7 (#288): R-A Frozen Expanse natural expiry path (5 pulses @ 20/40/60/80/100, recast lock @29/unlock @30, single terminal shatter).
            Vec3 o7 = arena();
            ServerPlayer uNat = hero(o7, "hanze", Faction.GUARDIAN, true);
            learn(uNat, 6);
            ServerPlayer uNatVictim = hero(o7.add(0, 0, 6.0), "shuo", Faction.DESTRUCTION, true);
            var pulseLethal = hero(o7.add(2, 0, 6), "shuo", Faction.DESTRUCTION, true);

            // Arena 8 (#288): R-A early recast multi-wall (W+Bastion) + multi-target (2 Brittle) simultaneous detonation, merged sound, 45% overlap decay & clear().
            Vec3 o8 = arena();
            ServerPlayer uMulti = hero(o8, "hanze", Faction.GUARDIAN, true);
            // U-A and U-B are mutually exclusive R branches; learn W+U-A for SkillSystem casting, and place a Bastion fixture via IceBarriers.spawnBastion.
            learn(uMulti, 3, 6);
            ServerPlayer uV1 = hero(o8.add(0, 0, 6.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer uV2 = hero(o8.add(2.5, 0, 6.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer uClear = hero(o8.add(-9, 0, 0), "hanze", Faction.GUARDIAN, true);
            learn(uClear, 6);
            ServerPlayer uClearVictim = hero(o8.add(-9, 0, 6.0), "shuo", Faction.DESTRUCTION, true);
            var forward = shatterGroup(arena(), false);
            var reverse = shatterGroup(arena(), true);
            Vec3 lethalOrigin = arena();
            var lethal = hero(lethalOrigin, "hanze", Faction.GUARDIAN, true);
            learn(lethal, 4);
            var primaryDeath = hero(lethalOrigin.add(-3, 0, 6), "shuo", Faction.DESTRUCTION, true);
            var splashDeath = hero(lethalOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            var directDeath = hero(lethalOrigin.add(3, 0, 6), "shuo", Faction.DESTRUCTION, true);
            var survivor = hero(lethalOrigin.add(-2, 0, 6), "shuo", Faction.DESTRUCTION, true);
            var lethalTargets = List.of(primaryDeath, splashDeath, directDeath);

            Vec3 volleyOrigin = arena();
            var volley = hero(volleyOrigin, "hanze", Faction.GUARDIAN, true);
            learn(volley, 2, 3);
            var volleyTargets = List.of(
                    hero(volleyOrigin.add(0, 0, 3), "shuo", Faction.DESTRUCTION, true),
                    hero(volleyOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true),
                    hero(volleyOrigin.add(0, 0, 9), "shuo", Faction.DESTRUCTION, true));
            var lanceOrigin = volleyOrigin.add(-10, 0, 0);
            var lance = hero(lanceOrigin, "hanze", Faction.GUARDIAN, true);
            learn(lance, 5);
            var lanceLethal = hero(lanceOrigin.add(0, 0, 3), "shuo", Faction.DESTRUCTION, true);
            var statue = hero(lanceOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            var coneLethal = hero(lanceOrigin.add(2, 0, 10), "shuo", Faction.DESTRUCTION, true);
            var coneSurvivor = hero(lanceOrigin.add(-2, 0, 10), "shuo", Faction.DESTRUCTION, true);

            final double[] uNatHpPrev = {BASE_HP};
            final int[] uNatPulseCount = {0};
            final double[] uMultiHpBeforeRecast = new double[2];
            final int[] eOrderStage = {0};

            for (int tick = 1; tick <= FINISH_TICK; tick++) {
                final int age = tick;
                h.runAfterDelay(tick, () -> {
                    if (done) return;
                    try {
                        for (ServerPlayer p : actors) {
                            PlayerDataProvider.get(p).tickBuffs();
                            AbilityRuntime.tick(p);
                            MagicBullet.tickBullets(p, PlayerDataProvider.get(p));
                            p.damageCooldownTime = 0;
                        }
                        checkShatterGroup(age, forward);
                        checkShatterGroup(age, reverse);
                        if (age == 1) {
                            verifyExpanseOrder();
                            verifyWallReset(volley, volleyOrigin.add(8, 0, 6));
                            for (var target : volleyTargets) target.setHealth(1);
                            SkillSystem.cast(volley, FirstGroupSkills.node("hanze", 2).slot());
                            lanceLethal.setHealth(1);
                            coneLethal.setHealth(1);
                            FrostShatter.directBrittleFreeze(AbilityRuntime.context(lance, FirstGroupSkills.node("hanze", 5)), statue);
                            SkillSystem.cast(lance, FirstGroupSkills.node("hanze", 5).slot());
                            pulseLethal.setHealth(1);
                            // A training kill restores HP on the same entity before damage() returns.
                            for (var target : lethalTargets) target.setHealth(1);
                            var ctx = AbilityRuntime.context(lethal, FirstGroupSkills.node("hanze", 4));
                            FrostShatter.directBrittleFreeze(ctx, primaryDeath);
                            FrostShatter.directBrittleFreeze(ctx, survivor);
                            aimGround(lethal, 6);
                            SkillSystem.cast(lethal, FirstGroupSkills.node("hanze", 4).slot());
                            AbilityRuntime.confirm(lethal);
                        }
                        if (age <= 21) {
                            // Clear each reset hero from the flight path so all three icicles get a fresh victim.
                            for (var target : volleyTargets) {
                                if (target.getHealth() <= 1 || target.getX() < volleyOrigin.x - 1) continue;
                                verifyCleanReset(volley, target, "Q icicle");
                                near(speedRatio(target), 1, 0.01, "No Q slow crosses a training reset");
                                target.setPos(target.position().add(-6, 0, 0));
                            }
                        }
                        if (age == 21) {
                            h.assertTrue(volleyTargets.stream().allMatch(t -> t.getX() < volleyOrigin.x - 1),
                                    "All three icicles caused a training reset");
                            verifyCleanReset(lance, lanceLethal, "E-B lance");
                            verifyCleanReset(lance, coneLethal, "E-B cone");
                            h.assertTrue(FrostShatter.stacks(lance, coneSurvivor) == 2,
                                    "The same E-B cone still applies two Frost to a survivor");
                            verifyCleanReset(uNat, pulseLethal, "R-A first pulse");
                            near(speedRatio(pulseLethal), 1, 0.01, "No R-A slow crosses a training reset");
                            log("HIT_LETHAL icicles=3 wall=1 bastion=1 lance=1 cone=1 pulse=1");
                        }
                        if (age == 22) {
                            for (var target : lethalTargets) {
                                verifyCleanReset(lethal, target, "E-A");
                            }
                            near(BASE_HP - survivor.getHealth(), 68.2 + 27.4 * 1.45, 0.25,
                                    "Lethal shatter still splashes the adjacent survivor");
                            h.assertTrue(FrostShatter.isBrittle(lethal, survivor), "Survivor still receives direct freeze");
                            log("EA_LETHAL threeTrainingResets=true survivorLoss=%.1f", BASE_HP - survivor.getHealth());
                        }

                        if (age == 1) {
                            // Arena 0: W Frost Wall at z=6 (expires age 91, shield expires age 81).
                            clearLogs(wOwner);
                            aimGround(wOwner, 6.0);
                            SkillSystem.cast(wOwner, FirstGroupSkills.node("hanze", 3).slot());
                            AbilityRuntime.confirm(wOwner);
                            var wList = IceBarriers.activeBarriers(wOwner);
                            h.assertTrue(wList.size() == 1, "A0: W spawned 1 Frost Wall");
                            var wb = wList.get(0);
                            log("WALL_SPAWN id=%d kind=%s center=%s created=%d expires=%d shield=%.1f slowed=%b frost=%d",
                                    wb.id, wb.kind, fmt(wb.center), wb.createdAt, wb.expiresAt,
                                    ModShieldSystem.value(wOwner), AbilityRuntime.isSlowed(wSlowVictim),
                                    FrostShatter.stacks(wOwner, wSlowVictim));
                            h.assertTrue(hasVfx(wOwner, AbilityVfxGeometry.WALL, 3, IceBarrierVfxGeometry.ANGLE_WALL),
                                    "A0: W emits WALL(variant=3, angle=300)");
                            h.assertTrue(hasVfx(wOwner, AbilityVfxGeometry.SHIELD, 3, -1),
                                    "A0: W emits SHIELD(variant=3)");
                            h.assertTrue(hasVfx(wOwner, AbilityVfxGeometry.SEAL, 3, 360),
                                    "A0: W emits 3b SEAL separate from WALL and SHIELD");
                            h.assertTrue(AbilityRuntime.isSlowed(wSlowVictim) && FrostShatter.stacks(wOwner, wSlowVictim) == 1,
                                    "A0: W slows and applies +1 Frost within 3b");
                            h.assertTrue(!AbilityTargeting.clearSweep(wDashEnemy, new Vec3(0, 0, 3.5)),
                                    "A0: Enemy dash blocked by W wall");
                            h.assertTrue(AbilityTargeting.clearSweep(wAlly, new Vec3(0, 0, 3.5)),
                                    "A0: Ally dash passes W wall");
                            h.assertTrue(AbilityTargeting.clearArc(wDashEnemy, o0.add(0, 0, 9.0), 10, 4.0),
                                    "A0: High leap clears 3b W wall");

                            verifyNarrowPassage(o1.add(-7, 0, 0));

                            // Arena 1: Spawn W wall at (0,0,6) and corner-trap W wall at cOwnerPos+(0,0,5).
                            aimGround(tOwner, 6.0);
                            SkillSystem.cast(tOwner, FirstGroupSkills.node("hanze", 3).slot());
                            AbilityRuntime.confirm(tOwner);
                            // Spawn corner wall right on cTrapped (surrounded behind & sides by stone).
                            aimGround(cOwner, 5.0);
                            SkillSystem.cast(cOwner, FirstGroupSkills.node("hanze", 3).slot());
                            AbilityRuntime.confirm(cOwner);
                            boolean cornerNoCollision = cOwner.level().noCollision(cTrapped, cTrapped.getBoundingBox());
                            log("CORNER_SPAWN trappedPos=%s noCollision=%b wallCount=%d",
                                    fmt(cTrapped.position()), cornerNoCollision, IceBarriers.activeCount(cOwner));
                            h.assertTrue(cornerNoCollision, "A1: Newly spawned wall in narrow corner never pushes enemy into solid stone");

                            // Arena 2: R-B Winter Bastion with visible vs occluded ally & enemy.
                            clearLogs(bOwner);
                            bEnemyLethal.setHealth(1);
                            SkillSystem.cast(bOwner, FirstGroupSkills.node("hanze", 7).slot());
                            verifyCleanReset(bOwner, bEnemyLethal, "R-B");
                            double sSelf = ModShieldSystem.value(bOwner);
                            double sAllyV = ModShieldSystem.value(bAllyVis);
                            double sAllyO = ModShieldSystem.value(bAllyOcc);
                            double dEnV = BASE_HP - bEnemyVis.getHealth();
                            double dEnO = BASE_HP - bEnemyOcc.getHealth();
                            log("BASTION_CAST selfShield=%.1f allyVisShield=%.1f allyOccShield=%.1f enemyVisDmg=%.1f enemyVisBrittle=%b enemyOccDmg=%.1f enemyOccBrittle=%b",
                                    sSelf, sAllyV, sAllyO, dEnV, FrostShatter.isBrittle(bOwner, bEnemyVis),
                                    dEnO, FrostShatter.isBrittle(bOwner, bEnemyOcc));
                            var rawEnts = bOwner.level().getEntitiesOfClass(LivingEntity.class,
                                    new net.minecraft.world.phys.AABB(bOwner.position(), bOwner.position()).inflate(5, 2, 5));
                            log("BASTION_DIAG owner=%s enemy=%s dist=%.2f los=%b skillEnemy=%b rawCount=%d hasEnemy=%b",
                                    fmt(bOwner.position()), fmt(bEnemyVis.position()),
                                    bOwner.position().distanceTo(bEnemyVis.position()),
                                    bOwner.hasLineOfSight(bEnemyVis),
                                    com.myriad.combat.SkillTargets.enemy(bOwner, bEnemyVis),
                                    rawEnts.size(), rawEnts.contains(bEnemyVis));
                            near(sSelf, 147.0, 0.2, "A2: U-B self shield");
                            near(sAllyV, 147.0, 0.2, "A2: U-B visible ally within 6b gets shield");
                            near(sAllyO, 0.0, 0.01, "A2: U-B block-occluded ally within 6b gets NO shield");
                            near(dEnV, 57.2, 0.2, "A2: U-B visible enemy within 5b takes damage");
                            h.assertTrue(FrostShatter.isBrittle(bOwner, bEnemyVis), "A2: U-B freezes visible enemy");
                            near(dEnO, 0.0, 0.01, "A2: U-B block-occluded enemy within 5b takes NO damage");
                            h.assertTrue(!FrostShatter.isBrittle(bOwner, bEnemyOcc), "A2: U-B does NOT freeze occluded enemy");
                            h.assertTrue(countVfx(bOwner, AbilityVfxGeometry.WALL, 7, IceBarrierVfxGeometry.ANGLE_BASTION) == 1,
                                    "A2: Bastion emits single consolidated 3-panel WALL(variant=7, angle=301)");

                            // Arena 3: Spawn Bastion for normal collapse discrepancy test (shattered on tick 5).
                            SkillSystem.cast(sOwner, FirstGroupSkills.node("hanze", 7).slot());

                            // Arena 4: Lance Wall + Bastion setup.
                            aimGround(lWallOwner, 4.0);
                            SkillSystem.cast(lWallOwner, FirstGroupSkills.node("hanze", 3).slot());
                            AbilityRuntime.confirm(lWallOwner);
                            SkillSystem.cast(lBastOwner, FirstGroupSkills.node("hanze", 7).slot());

                            // Arena 5: eEmpty casts E-A on empty ground; eShrink plants W wall at z=4 (expires tick 91); eCancel plants W wall at z=4.
                            clearLogs(eEmpty);
                            aimGround(eEmpty, 5.0);
                            SkillSystem.cast(eEmpty, FirstGroupSkills.node("hanze", 4).slot());
                            AbilityRuntime.confirm(eEmpty);
                            near(AbsoluteZeroSkill.activeWarningRadius(eEmpty), 4.5, 0.01, "A5: E-A empty ground warning is 4.5b");
                            h.assertTrue(!hasVfx(eEmpty, AbilityVfxGeometry.SEAL, 4, IceBarrierVfxGeometry.ANGLE_EXPANDED_WARNING),
                                    "A5: E-A empty ground emits NO 358 expanded outer rim");

                            aimGround(eShrink, 4.0);
                            SkillSystem.cast(eShrink, FirstGroupSkills.node("hanze", 3).slot());
                            AbilityRuntime.confirm(eShrink);

                            aimGround(eCancel, 4.0);
                            SkillSystem.cast(eCancel, FirstGroupSkills.node("hanze", 3).slot());
                            AbilityRuntime.confirm(eCancel);

                            // Arena 6: plant W wall at z=9.7 (center outside 4.5b, front edge at 9.25 is 4.25b from z=5.0 <= 4.5b!)
                            aimGround(eOrder, 9.7);
                            SkillSystem.cast(eOrder, FirstGroupSkills.node("hanze", 3).slot());
                            AbilityRuntime.confirm(eOrder);
                            FrostShatter.directBrittleFreeze(
                                    AbilityRuntime.context(eOrder, FirstGroupSkills.node("hanze", 4)), ePreBrittle);

                            // Arena 7: R-A natural expiry path.
                            aimGround(uNat, 6.0);
                            SkillSystem.cast(uNat, FirstGroupSkills.node("hanze", 6).slot());
                            AbilityRuntime.confirm(uNat);

                            // Arena 8: Multi-wall + multi-target setup (Bastion fixture at tick 15, W Wall at tick 16, R-A at tick 20).
                            aimGround(uClear, 6.0);
                            SkillSystem.cast(uClear, FirstGroupSkills.node("hanze", 6).slot());
                            AbilityRuntime.confirm(uClear);
                        }

                        if (age == 3) {
                            // Arena 1: seed lastSafePos for walkers/diag/gap/stair before moving them into wall.
                            AbilityRuntime.tick(tOwner);
                            tWalker.teleportTo(o1.x, o1.y, o1.z + 5.9);
                            tDiag.teleportTo(o1.x + 2.4, o1.y, o1.z + 6.0); // diagonal grazing padded corner
                            tGap.teleportTo(o1.x + 3.6, o1.y, o1.z + 5.5);  // clearly outside 2.5 + 0.35 = 2.85 -> real gap!
                            tStair.teleportTo(o1.x - 1.5, o1.y + 0.5, o1.z + 5.9);
                            AbilityRuntime.tick(tOwner);
                            var wb = IceBarriers.activeBarriers(tOwner).get(0);
                            log("TERRAIN_PUSH walker=%s lastSafe=%s diag=%s gap=%s stair=%s stairNoCol=%b",
                                    fmt(tWalker.position()), fmt(wb.lastSafe(tWalker.getUUID())),
                                    fmt(tDiag.position()), fmt(tGap.position()), fmt(tStair.position()),
                                    tStair.level().noCollision(tStair, tStair.getBoundingBox()));
                            h.assertTrue(tWalker.getZ() > o1.z + 6.3, "A1: Flat walk pushed back to entry side");
                            h.assertTrue(tDiag.getZ() > o1.z + 6.3 || tDiag.getX() > o1.x + 2.85,
                                    "A1: Diagonal graze cannot cut through wall corner");
                            h.assertTrue(Math.abs(tGap.getZ() - (o1.z + 5.5)) < 0.05,
                                    "A1: Enemy passes freely through real gap past wall endcap");
                            h.assertTrue(tStair.getZ() > o1.z + 6.3 && tStair.level().noCollision(tStair, tStair.getBoundingBox()),
                                    "A1: Raised slab walker blocked cleanly without clipping into blocks");

                            // Arena 1 overlap: spawn Bastion overlapping existing W Wall (distinct variants 3 vs 7!) at age 4 (past 3t GCD).
                        }

                        if (age == 4) {
                            clearLogs(tOwner);
                            SkillSystem.cast(tOwner, FirstGroupSkills.node("hanze", 7).slot());
                            tWalker.teleportTo(o1.x, o1.y, o1.z + 5.2);
                            AbilityRuntime.tick(tOwner);
                            h.assertTrue(IceBarriers.activeCount(tOwner) == 2, "A1: Wall + Bastion coexist simultaneously");
                            boolean clearOfBoth = IceBarriers.overlapping(tOwner, tWalker.position(), 0.25).isEmpty();
                            log("OVERLAP_WALLS count=%d walkerPos=%s clearOfBoth=%b",
                                    IceBarriers.activeCount(tOwner), fmt(tWalker.position()), clearOfBoth);
                            h.assertTrue(clearOfBoth, "A1: Enemy pushed clear of overlapping Wall+Bastion");

                            // Arena 4: Fire Glacier Lance through Wall & Bastion.
                            lWallOwner.setXRot(0);
                            lBastOwner.setXRot(0);
                            SkillSystem.cast(lWallOwner, FirstGroupSkills.node("hanze", 5).slot());
                            SkillSystem.cast(lBastOwner, FirstGroupSkills.node("hanze", 5).slot());

                            // Arena 5: eCancel casts E-A overlapping W wall -> verify 6.0 warning, then stun on tick 6.
                            clearLogs(eCancel);
                            aimGround(eCancel, 5.0);
                            SkillSystem.cast(eCancel, FirstGroupSkills.node("hanze", 4).slot());
                            AbilityRuntime.confirm(eCancel);
                            near(AbsoluteZeroSkill.activeWarningRadius(eCancel), 6.0, 0.01,
                                    "A5: E-A overlapping wall expands warning to 6.0b");
                            h.assertTrue(hasVfx(eCancel, AbilityVfxGeometry.SEAL, 4, IceBarrierVfxGeometry.ANGLE_EXPANDED_WARNING),
                                    "A5: E-A emits ANGLE_EXPANDED_WARNING(358)");

                            // Arena 6: eOrder casts E-A at z=5.0 overlapping edge of wall at z=9.7!
                            clearLogs(eOrder);
                            aimGround(eOrder, 5.0);
                            SkillSystem.cast(eOrder, FirstGroupSkills.node("hanze", 4).slot());
                            AbilityRuntime.confirm(eOrder);
                            near(AbsoluteZeroSkill.activeWarningRadius(eOrder), 6.0, 0.01,
                                    "A6: Edge-overlapping wall expands E-A warning to 6.0b");
                        }

                        if (age == 5) {
                            // Verify both Wall(3) and Bastion(7) emit distinct VFX variants across a 2-tick refresh window (parity-safe).
                            h.assertTrue(hasVfx(tOwner, AbilityVfxGeometry.WALL, 3, IceBarrierVfxGeometry.ANGLE_WALL)
                                    && hasVfx(tOwner, AbilityVfxGeometry.WALL, 7, IceBarrierVfxGeometry.ANGLE_BASTION),
                                    "A1: Coexisting Wall(3) and Bastion(7) keep distinct VFX variants");
                            // Arena 3: Shatter Bastion via normal collapse (!lanceSuperShotgun) & log discrepancy!
                            clearLogs(sOwner);
                            var bastion = IceBarriers.activeBarriers(sOwner).get(0);
                            IceBarriers.shatter(AbilityRuntime.context(sOwner, FirstGroupSkills.node("hanze", 4)),
                                    bastion, bastion.forward, false, 0f, null);
                            double dFront = BASE_HP - sFront.getHealth();
                            double dFlank = BASE_HP - sFlank.getHealth();
                            double dFarFront = BASE_HP - sFarFront.getHealth();
                            double dLos = BASE_HP - sLosBlock.getHealth();
                            long collapseSounds = countSound(sOwner, ModSounds.HANZE_ABSOLUTE_ZERO_BURST.get().location().toString());
                            log("BASTION_COLLAPSE_MATRIX front=%.1f flank=%.1f farFront_7.5b=%.1f losBlocked=%.1f hasCollapse312=%b burstSounds=%d",
                                    dFront, dFlank, dFarFront, dLos,
                                    hasVfx(sOwner, AbilityVfxGeometry.BURST, 4, IceBarrierVfxGeometry.ANGLE_BASTION_COLLAPSE),
                                    collapseSounds);
                            near(dFront, 27.4, 0.2, "A3: Bastion collapse hits front (fwd=5.0)");
                            near(dFlank, 27.4, 0.2, "A3: Bastion collapse hits flank near wing (5b panel radius)");
                            near(dFarFront, 0.0, 0.01,
                                    "A3: Bastion collapse MISSES fwd=7.5 (within r=8 of center, outside actual 6.5 rect - documented discrepancy)");
                            near(dLos, 0.0, 0.01, "A3: Bastion collapse respects block LOS from center");
                            h.assertTrue(hasVfx(sOwner, AbilityVfxGeometry.BURST, 4, IceBarrierVfxGeometry.ANGLE_BASTION_COLLAPSE),
                                    "A3: Bastion collapse emits the full collapse boundary BURST(312)");
                            h.assertTrue(hasVfx(sOwner, AbilityVfxGeometry.CANCEL, 7, 2),
                                    "A3: Bastion shatter retires its own wall instance");
                            h.assertTrue(collapseSounds == 1,
                                    "A3: Active Bastion shatter plays HANZE_ABSOLUTE_ZERO_BURST once (got=" + collapseSounds + ")");
                        }

                        if (age == 6) {
                            // Arena 5: Stun eCancel mid-windup!
                            clearLogs(eCancel);
                            PlayerDataProvider.get(eCancel).setBuff("g1_stun", 15);
                            AbilityRuntime.tick(eCancel);
                            h.assertTrue(AbsoluteZeroSkill.activeWarningRadius(eCancel) == 0.0,
                                    "A5: Interrupted E-A clears active warning radius to 0");
                            h.assertTrue(hasVfx(eCancel, AbilityVfxGeometry.CANCEL, 4, 2),
                                    "A5: Interrupted E-A emits CANCEL(variant=4)");
                            log("EA_INTERRUPT warningRadius=%.1f cancelled=%b wallAlive=%b",
                                    AbsoluteZeroSkill.activeWarningRadius(eCancel),
                                    hasVfx(eCancel, AbilityVfxGeometry.CANCEL, 4, 2),
                                    IceBarriers.hasWall(eCancel));
                        }

                        if (age == 15) {
                            // Arena 8: Spawn Bastion at tick 15 (80t -> expires tick 95) so it stays active through tick 82 recast.
                            IceBarriers.spawnBastion(
                                    AbilityRuntime.context(uMulti, FirstGroupSkills.node("hanze", 7)),
                                    o8, new Vec3(0, 0, 1));
                        }

                        if (age == 16) {
                            // Arena 8: Plant W wall at z=5 (70t -> expires tick 86) for multi-wall detonation inside R-A.
                            aimGround(uMulti, 5.0);
                            SkillSystem.cast(uMulti, FirstGroupSkills.node("hanze", 3).slot());
                            AbilityRuntime.confirm(uMulti);

                            verifyShieldSurvivesShatter(lWallOwner, 3);
                            verifyShieldSurvivesShatter(lBastOwner, 7);
                            // Arena 4: Verify Glacier Lance directional rectangle codes 310 & 311!
                            h.assertTrue(!IceBarriers.hasWall(lWallOwner), "A4: Lance shattered W Wall");
                            h.assertTrue(!IceBarriers.hasBastion(lBastOwner), "A4: Lance shattered Winter Bastion");
                            h.assertTrue(hasVfx(lWallOwner, AbilityVfxGeometry.BURST, 5, IceBarrierVfxGeometry.ANGLE_WALL_LANCE_RECT),
                                    "A4: Lance+Wall emits directional rect BURST(310)");
                            h.assertTrue(hasVfx(lBastOwner, AbilityVfxGeometry.BURST, 5, IceBarrierVfxGeometry.ANGLE_BASTION_LANCE_RECT),
                                    "A4: Lance+Bastion emits directional rect BURST(311)");
                            log("LANCE_SHATTER wallRect310=%b bastionRect311=%b",
                                    hasVfx(lWallOwner, AbilityVfxGeometry.BURST, 5, IceBarrierVfxGeometry.ANGLE_WALL_LANCE_RECT),
                                    hasVfx(lBastOwner, AbilityVfxGeometry.BURST, 5, IceBarrierVfxGeometry.ANGLE_BASTION_LANCE_RECT));
                        }

                        if (age == 22) {
                            verifyWarningRetired(eEmpty);
                            // Arena 5: eEmpty settled on empty ground (4.5b) -> eEmptyFar (5.4b) MUST NOT be hit.
                            near(BASE_HP - eEmptyFar.getHealth(), 0.0, 0.01, "A5: E-A empty ground stays 4.5b (misses 5.4b)");
                            // eCancel never fired fake hit after stun.
                            near(BASE_HP - eCancelTarget.getHealth(), 0.0, 0.01, "A5: Interrupted E-A deals 0 fake damage");
                            h.assertTrue(IceBarriers.hasWall(eCancel), "A5: Interrupted E-A does NOT shatter wall");
                            h.assertTrue(!FrostShatter.isBrittle(eCancel, eCancelTarget), "A5: Interrupted E-A does NOT freeze target");
                        }

                        if (age == 25) {
                            verifyWarningRetired(eOrder);
                            // Arena 6: eOrder settled (cast tick 4 + 20t windup) with edge-overlapping wall -> hit eEdgeFar (5.6b) AND exact order on ePreBrittle.
                            double preTotal = BASE_HP - ePreBrittle.getHealth();
                            double edgeDmg = BASE_HP - eEdgeFar.getHealth();
                            log("EA_SETTLEMENT_ORDER wallAlive=%b preBrittleTotal=%.1f preBrittleRefreshed=%b edgeFar5.6=%.1f",
                                    IceBarriers.hasWall(eOrder), preTotal,
                                    FrostShatter.isBrittle(eOrder, ePreBrittle), edgeDmg);
                            h.assertTrue(!IceBarriers.hasWall(eOrder), "A6: Edge-overlapping wall shattered");
                            near(edgeDmg, 68.2, 0.3, "A6: Edge-overlap expands E-A to 6.0b (hits 5.6b)");
                            near(preTotal, 27.4 + 27.4 + 68.2, 0.4,
                                    "A6: Order verified: Wall shatter (27.4) -> old Brittle (27.4) -> E-A dmg (68.2)");
                            h.assertTrue(FrostShatter.isBrittle(eOrder, ePreBrittle)
                                    && PlayerDataProvider.get(ePreBrittle).getBuff("g1_root") > 0,
                                    "A6: Direct Brittle freeze applied last");
                            eOrderStage[0] = 1;
                        }

                        if (age == 20) {
                            // Arena 8: Cast R-A centered at z=5 (covers Bastion z=4.5, Wall z=5, uV1 z=6, uV2 (2.5,6)).
                            aimGround(uMulti, 5.0);
                            SkillSystem.cast(uMulti, FirstGroupSkills.node("hanze", 6).slot());
                            AbilityRuntime.confirm(uMulti);
                        }

                        // Arena 7: R-A pulse checks (started at age 1 -> pulses at 21, 41, 61, 81, 101).
                        if (age == 41) {
                            h.assertTrue(FrostShatter.stacks(uNat, pulseLethal) == 1 && pulseLethal.getHealth() < BASE_HP,
                                    "A later pulse can hit the new life normally");
                            pulseLethal.setPos(o7.add(11, 0, 6));
                        }
                        if (age == 21 || age == 41 || age == 61 || age == 81) {
                            int expectedPulse = (age - 1) / 20;
                            double dmg = uNatHpPrev[0] - uNatVictim.getHealth();
                            uNatHpPrev[0] = uNatVictim.getHealth();
                            uNatPulseCount[0]++;
                            log("UA_NAT_PULSE #%d tick=%d dmg=%.2f slowRatio=%.2f frost=%d brittle=%b",
                                    expectedPulse, age, dmg, speedRatio(uNatVictim),
                                    FrostShatter.stacks(uNat, uNatVictim), FrostShatter.isBrittle(uNat, uNatVictim));
                            near(dmg, 25.3, 0.3, "A7: U-A pulse #" + expectedPulse + " damage");
                            if (expectedPulse < 3) {
                                near(speedRatio(uNatVictim), 0.75, 0.02, "A7: U-A pulse slows 25%");
                                h.assertTrue(FrostShatter.stacks(uNat, uNatVictim) == expectedPulse,
                                        "A7: U-A pulse #" + expectedPulse + " stacks +" + expectedPulse);
                            } else if (expectedPulse == 3) {
                                h.assertTrue(FrostShatter.isBrittle(uNat, uNatVictim), "A7: U-A pulse #3 triggers Brittle");
                            }
                        }
                        if (age == 30) {
                            boolean avail29 = FirstGroupSkills.node("hanze", 6).recastAvailable(
                                    AbilityRuntime.context(uNat, FirstGroupSkills.node("hanze", 6)));
                            h.assertTrue(!avail29 && PlayerDataProvider.get(uNat).getBuff(FrozenExpanseSkill.RECAST_BUFF) == 0,
                                    "A7: U-A recast locked at 29t");
                        }
                        if (age == 31) {
                            boolean avail30 = FirstGroupSkills.node("hanze", 6).recastAvailable(
                                    AbilityRuntime.context(uNat, FirstGroupSkills.node("hanze", 6)));
                            h.assertTrue(avail30 && PlayerDataProvider.get(uNat).getBuff(FrozenExpanseSkill.RECAST_BUFF) > 0,
                                    "A7: U-A recast unlocks at exact 30t (1.5s)");
                        }
                        if (age == 35) {
                            // Arena 8: clear() during active R-A on uClear -> no lingering recast buff, no fake shatter!
                            clearLogs(uClear);
                            double hpBefore = uClearVictim.getHealth();
                            AbilityRuntime.clear(uClear);
                            h.assertTrue(PlayerDataProvider.get(uClear).getBuff(FrozenExpanseSkill.RECAST_BUFF) == 0,
                                    "A8: AbilityRuntime.clear removes R-A recast buff");
                            h.assertTrue(hasVfx(uClear, AbilityVfxGeometry.CANCEL, 6, 1),
                                    "A8: AbilityRuntime.clear cancels active R-A blizzard field");
                            near(hpBefore - uClearVictim.getHealth(), 0.0, 0.01, "A8: Clear does not trigger fake detonation");
                        }

                        // Arena 5: eShrink starts E-A at age 60 (20t windup -> settles age 80; W wall expires at age 71!).
                        if (age == 60) {
                            clearLogs(eShrink);
                            aimGround(eShrink, 5.0);
                            SkillSystem.cast(eShrink, FirstGroupSkills.node("hanze", 4).slot());
                            AbilityRuntime.confirm(eShrink);
                            near(AbsoluteZeroSkill.activeWarningRadius(eShrink), 6.0, 0.01,
                                    "A5: eShrink starts windup with expanded 6.0b warning");
                            h.assertTrue(hasVfx(eShrink, AbilityVfxGeometry.SEAL, 4, IceBarrierVfxGeometry.ANGLE_EXPANDED_WARNING),
                                    "A5: eShrink emits 358 while wall is alive");
                        }

                        // Arena 0: tick 61 (60t elapsed) -> W shield gone while 70t wall STILL alive!
                        if (age == 61) {
                            double wShield = ModShieldSystem.value(wOwner);
                            boolean wallAlive = IceBarriers.hasWall(wOwner);
                            log("WALL_AT_60T shield=%.1f wallAlive=%b buff=%d",
                                    wShield, wallAlive, PlayerDataProvider.get(wOwner).getDirectBuff(IceBarriers.BUFF_WALL));
                            near(wShield, 0.0, 0.01, "A0: W 3s (60t) shield expires before wall");
                            h.assertTrue(wallAlive && PlayerDataProvider.get(wOwner).getDirectBuff(IceBarriers.BUFF_WALL) > 0,
                                    "A0: W 3.5s (70t) wall remains active after 60t shield ends");
                        }

                        // Arena 0 exact W expiry (created tick 1 -> expires tick 71).
                        if (age == 70) {
                            boolean blocked69 = !AbilityTargeting.clearSweep(wDashEnemy, new Vec3(0, 0, 3.5));
                            log("WALL_EXPIRY_CHECK tick=70(age69) alive=%b blocked=%b", IceBarriers.hasWall(wOwner), blocked69);
                            h.assertTrue(IceBarriers.hasWall(wOwner) && blocked69, "A0: W wall STILL blocked 1t before expiry (69t)");
                            clearLogs(wOwner);
                        }
                        if (age == 71) {
                            boolean passable70 = AbilityTargeting.clearSweep(wDashEnemy, new Vec3(0, 0, 3.5));
                            boolean hasMelt = hasVfx(wOwner, AbilityVfxGeometry.BURST, 3, IceBarrierVfxGeometry.ANGLE_DISSIPATE);
                            boolean hasPillar = hasVfx(wOwner, AbilityVfxGeometry.PILLAR, -1, -1);
                            long burstSounds = countSound(wOwner, ModSounds.HANZE_ABSOLUTE_ZERO_BURST.get().location().toString());
                            log("WALL_EXPIRY_CHECK tick=71(age70) alive=%b passable=%b melt305=%b pillar=%b burstSounds=%d",
                                    IceBarriers.hasWall(wOwner), passable70, hasMelt, hasPillar, burstSounds);
                            h.assertTrue(!IceBarriers.hasWall(wOwner) && passable70, "A0: W wall passable at EXACT expiry tick (70t)");
                            h.assertTrue(hasMelt, "A0: Natural expiry emits ground-hugging snow melt BURST(305)");
                            h.assertTrue(!hasPillar && burstSounds == 0,
                                    "A0: Natural expiry emits NO pillar and NO shatter impact sound");

                            // Arena 5: eShrink's wall ALSO expired on tick 71 -> warning MUST shrink back to 4.5b immediately!
                            double warnAfterExpire = AbsoluteZeroSkill.activeWarningRadius(eShrink);
                            boolean revoked = hasVfx(eShrink, AbilityVfxGeometry.CANCEL, 4, 2);
                            log("EA_SHRINK_ON_EXPIRE tick=71 warningRadius=%.1f cancelledOldRim=%b", warnAfterExpire, revoked);
                            near(warnAfterExpire, 4.5, 0.01, "A5: Warning shrinks immediately from 6.0 to 4.5 when wall expires mid-windup");
                            h.assertTrue(revoked, "A5: Shrinking warning retires stale 6.0 rim");
                            var oldRim = effect(eShrink, AbilityVfxGeometry.SEAL, 4, IceBarrierVfxGeometry.ANGLE_EXPANDED_WARNING);
                            var end = effect(eShrink, AbilityVfxGeometry.CANCEL, 4, 2);
                            h.assertTrue(end.instance() == oldRim.instance() && vfxLog.get(eShrink.getUUID()).stream()
                                    .anyMatch(p -> p.owner() == eShrink.getId() && p.kind() == AbilityVfxGeometry.SEAL
                                            && p.angle() == 359 && p.radius() == 4.5f && p.instance() != oldRim.instance()
                                            && p.started() == end.started()), "A5: Shrink replaces expanded rim with independent 4.5b ring");
                        }
                        if (age == 72) {
                            h.assertTrue(AbilityTargeting.clearSweep(wDashEnemy, new Vec3(0, 0, 3.5)),
                                    "A0: W wall remains passable 1t after expiry (71t)");
                        }

                        // Arena 2 exact R-B Bastion expiry (created tick 1 -> expires tick 81).
                        if (age == 80) {
                            boolean blocked79 = !AbilityTargeting.clearSweep(bDashEnemy, new Vec3(0, 0, 3.0));
                            log("BASTION_EXPIRY_CHECK tick=80(age79) alive=%b blocked=%b", IceBarriers.hasBastion(bOwner), blocked79);
                            h.assertTrue(IceBarriers.hasBastion(bOwner) && blocked79, "A2: Bastion STILL blocked 1t before expiry (79t)");
                            clearLogs(bOwner);
                        }
                        if (age == 81) {
                            // Arena 5: eShrink settled at 4.5b after mid-windup wall expiry -> eShrinkFar (5.4b) MUST NOT be hit!
                            near(BASE_HP - eShrinkFar.getHealth(), 0.0, 0.01,
                                    "A5: E-A settles at 4.5b after mid-windup wall expiry (misses 5.4b)");

                            boolean passable80 = AbilityTargeting.clearSweep(bDashEnemy, new Vec3(0, 0, 3.0));
                            boolean hasMelt = hasVfx(bOwner, AbilityVfxGeometry.BURST, 7, IceBarrierVfxGeometry.ANGLE_DISSIPATE);
                            boolean hasPillar = hasVfx(bOwner, AbilityVfxGeometry.PILLAR, -1, -1);
                            long burstSounds = countSound(bOwner, ModSounds.HANZE_ABSOLUTE_ZERO_BURST.get().location().toString());
                            log("BASTION_EXPIRY_CHECK tick=81(age80) alive=%b passable=%b melt305=%b pillar=%b burstSounds=%d",
                                    IceBarriers.hasBastion(bOwner), passable80, hasMelt, hasPillar, burstSounds);
                            h.assertTrue(!IceBarriers.hasBastion(bOwner) && passable80, "A2: Bastion passable at EXACT expiry tick (80t)");
                            h.assertTrue(hasMelt, "A2: Bastion natural expiry emits ground snow melt BURST(305)");
                            h.assertTrue(!hasPillar && burstSounds == 0,
                                    "A2: Bastion natural expiry emits NO pillar and NO shatter impact sound");
                        }

                        // Arena 8: At age 82 (after uMulti R-A pulse #3 at age 80 froze uV1 & uV2 into Brittle), recast R-A!
                        if (age == 82) {
                            h.assertTrue(AbilityTargeting.clearSweep(bDashEnemy, new Vec3(0, 0, 3.0)),
                                    "A2: Bastion remains passable 1t after expiry (81t)");

                            log("UA_PRE_RECAST v1Brittle=%b v1Frost=%d v1Hp=%.1f v2Brittle=%b v2Frost=%d v2Hp=%.1f wall=%b bastion=%b recast=%d",
                                    FrostShatter.isBrittle(uMulti, uV1), FrostShatter.stacks(uMulti, uV1), uV1.getHealth(),
                                    FrostShatter.isBrittle(uMulti, uV2), FrostShatter.stacks(uMulti, uV2), uV2.getHealth(),
                                    IceBarriers.hasWall(uMulti), IceBarriers.hasBastion(uMulti),
                                    PlayerDataProvider.get(uMulti).getBuff(FrozenExpanseSkill.RECAST_BUFF));
                            h.assertTrue(FrostShatter.isBrittle(uMulti, uV1) && FrostShatter.isBrittle(uMulti, uV2),
                                    "A8: Both uV1 & uV2 are Brittle after pulse #3");
                            h.assertTrue(IceBarriers.hasWall(uMulti) && IceBarriers.hasBastion(uMulti),
                                    "A8: Both Wall and Bastion are alive before R-A multi-detonation");
                            uMultiHpBeforeRecast[0] = uV1.getHealth();
                            uMultiHpBeforeRecast[1] = uV2.getHealth();
                            clearLogs(uMulti);
                            SkillSystem.cast(uMulti, FirstGroupSkills.node("hanze", 6).slot());
                            double d1 = uMultiHpBeforeRecast[0] - uV1.getHealth();
                            double d2 = uMultiHpBeforeRecast[1] - uV2.getHealth();
                            // Both uV1 & uV2 get 4 overlapping shatter hits: Wall(27.4) + Bastion(27.4) + own Brittle(27.4) + peer splash(27.4*0.45)
                            // with 1st at 100% and 2nd-4th at 35%.
                            double expectedOverlap = 27.4 + 27.4 * 0.35 + 27.4 * 0.35 + (27.4 * 0.45) * 0.35;
                            int pillars = countVfx(uMulti, AbilityVfxGeometry.PILLAR, 6, -1);
                            long shatterSounds = countSound(uMulti, ModSounds.HANZE_ABSOLUTE_ZERO_BURST.get().location().toString());
                            Float burstPitch = firstSoundPitch(uMulti, ModSounds.HANZE_ABSOLUTE_ZERO_BURST.get().location().toString());
                            log("UA_MULTI_DETONATE v1Dmg=%.2f v2Dmg=%.2f expected=%.2f pillars=%d burstSounds=%d pitch=%s wallGone=%b bastionGone=%b v1BrittleAfter=%b v2BrittleAfter=%b",
                                    d1, d2, expectedOverlap, pillars, shatterSounds, burstPitch,
                                    !IceBarriers.hasWall(uMulti), !IceBarriers.hasBastion(uMulti),
                                    FrostShatter.isBrittle(uMulti, uV1), FrostShatter.isBrittle(uMulti, uV2));
                            near(d1, expectedOverlap, 0.5, "A8: uV1 receives exact 100%+3x35% multi-blast decay");
                            near(d2, expectedOverlap, 0.5, "A8: uV2 receives exact 100%+3x35% multi-blast decay");
                            h.assertTrue(!IceBarriers.hasWall(uMulti) && !IceBarriers.hasBastion(uMulti),
                                    "A8: Both walls consumed by R-A detonation");
                            // Each target has two Frost after both walls. A peer splash re-freezes it after its primary.
                            h.assertTrue(FrostShatter.isBrittle(uMulti, uV1) && FrostShatter.isBrittle(uMulti, uV2),
                                    "A8: Both newly frozen targets retain Brittle after simultaneous shatters");
                            h.assertTrue(pillars >= 6,
                                    "A8: Independent epicenters preserved (1 wall + 3 bastion panels + 2 brittle = 6 pillars); got=" + pillars);
                            h.assertTrue(shatterSounds == 1 && burstPitch != null && Math.abs(burstPitch - 0.88f) < 0.02f,
                                    "A8: Merged low-freq shatter sound plays exactly ONCE at pitch 0.88 (got=" + shatterSounds + " pitch=" + burstPitch + ")");
                            h.assertTrue(hasVfx(uMulti, AbilityVfxGeometry.CANCEL, 6, 1),
                                    "A8: Early recast cancels lingering 7b blizzard SEAL");
                            h.assertTrue(PlayerDataProvider.get(uMulti).getBuff(FrozenExpanseSkill.RECAST_BUFF) == 0,
                                    "A8: Recast buff cleared immediately");
                        }
                        if (age == 83) {
                            // Spamming recast after early detonation must NEVER double-detonate.
                            double hp1 = uV1.getHealth(), hp2 = uV2.getHealth();
                            SkillSystem.cast(uMulti, FirstGroupSkills.node("hanze", 6).slot());
                            near(hp1 - uV1.getHealth(), 0.0, 0.01, "A8: Spam recast deals 0 extra dmg to uV1");
                            near(hp2 - uV2.getHealth(), 0.0, 0.01, "A8: Spam recast deals 0 extra dmg to uV2");
                        }

                        if (age == 101) {
                            // Arena 7: R-A pulse #5 + natural terminal detonation ONCE!
                            double natFinalDmg = uNatHpPrev[0] - uNatVictim.getHealth();
                            uNatHpPrev[0] = uNatVictim.getHealth();
                            log("UA_NAT_EXPIRE tick=101 pulsesSoFar=%d finalDmg=%.2f recastBuff=%d brittle=%b",
                                    uNatPulseCount[0] + 1, natFinalDmg,
                                    PlayerDataProvider.get(uNat).getBuff(FrozenExpanseSkill.RECAST_BUFF),
                                    FrostShatter.isBrittle(uNat, uNatVictim));
                            near(natFinalDmg, 25.3 + 27.4, 0.4,
                                    "A7: U-A pulse #5 (25.3) + natural expiry Brittle shatter (27.4)");
                            h.assertTrue(PlayerDataProvider.get(uNat).getBuff(FrozenExpanseSkill.RECAST_BUFF) == 0,
                                    "A7: U-A natural expiry clears recast buff");
                            h.assertTrue(!FrostShatter.isBrittle(uNat, uNatVictim),
                                    "A7: U-A natural expiry consumes Brittle");
                        }
                        if (age == 102) {
                            // Attempt recast after natural expiry -> must do nothing!
                            double hpAfter = uNatVictim.getHealth();
                            SkillSystem.cast(uNat, FirstGroupSkills.node("hanze", 6).slot());
                            near(hpAfter - uNatVictim.getHealth(), 0.0, 0.01, "A7: No duplicate shatter after natural expiry");
                        }

                        if (age == FINISH_TICK) {
                            h.assertTrue(eOrderStage[0] == 1, "A6: Order arena completed");
                            h.assertTrue(uNatPulseCount[0] == 4, "A7: Verified pulses 1..4 before final pulse 5");
                            cleanup();
                            System.out.println("[MYRIAD-HANZE-BARRIERS] PASS: all #287 and #288 barrier, terrain, warning & multi-blast checks verified");
                            h.succeed();
                        }
                    } catch (Throwable failure) {
                        cleanup();
                        throw failure;
                    }
                });
            }
        } catch (Throwable failure) {
            cleanup();
            throw failure;
        }
    }

    private enum ExpanseCase { SINGLE, THRESHOLD, PAIR, TRIO, WALL, RESET }

    private void verifyExpanseOrder() {
        for (var scenario : ExpanseCase.values()) {
            checkExpanse(scenario, false);
            if (scenario != ExpanseCase.SINGLE && scenario != ExpanseCase.WALL) checkExpanse(scenario, true);
        }
    }

    /** Arm just the recast to isolate the collapse from the pulses tested in arenas 7 and 8. */
    private void checkExpanse(ExpanseCase scenario, boolean reverse) {
        Vec3 origin = arena();
        var caster = hero(origin, "hanze", Faction.GUARDIAN, true);
        learn(caster, 3, 6);
        var skill = FirstGroupSkills.node("hanze", 6);
        var ctx = AbilityRuntime.context(caster, skill);
        int forward = Math.floorMod(BlockPos.containing(origin).getZ(), 16) < 8 ? 1 : -1;
        Vec3 center = origin.add(0, 0, 4 * forward);
        ctx.memory().point = center;
        ctx.memory().until = ctx.now() + 70;
        int count = switch (scenario) {
            case SINGLE, WALL -> 1;
            case THRESHOLD, PAIR -> 2;
            case TRIO, RESET -> 3;
        };
        // Keep the entire group in one entity section so generation order really reverses traversal.
        int direction = Math.floorMod(BlockPos.containing(center).getX(), 16) < 12 ? 1 : -1;
        var units = new ServerPlayer[count];
        for (int i = 0; i < count; i++) {
            int slot = reverse ? count - 1 - i : i;
            units[slot] = hero(center.add(direction * 1.5 * slot, 0, 0), "shuo", Faction.DESTRUCTION, true);
        }
        var targets = ctx.enemies(center, 7);
        h.assertTrue(targets.size() == count && targets.getFirst() == units[reverse ? count - 1 : 0],
                "Field iteration must follow the requested insertion order");
        for (int i = 0; i < count; i++) {
            if (scenario == ExpanseCase.WALL) {
                FrostShatter.addStacks(ctx, units[i], 1);
                IceBarriers.spawnWall(AbilityRuntime.context(caster, FirstGroupSkills.node("hanze", 3)),
                        center.add(0, 0, 2), new Vec3(0, 0, 1));
            } else if (scenario == ExpanseCase.THRESHOLD && i == 1) {
                FrostShatter.addStacks(ctx, units[i], 2);
            } else if (scenario != ExpanseCase.RESET || i != 2) {
                FrostShatter.directBrittleFreeze(ctx, units[i]);
            }
        }
        if (scenario == ExpanseCase.RESET) {
            units[0].setHealth(1);
            units[2].setHealth(1);
        }
        skill.recast(ctx);
        for (int i = 0; i < count; i++) {
            var victim = units[i];
            if (scenario == ExpanseCase.RESET && i != 1) {
                verifyCleanReset(caster, victim, i == 0 ? "R-A primary" : "R-A splash");
                log("UA_RESET reverse=%s slot=%d health=%.1f", reverse, i, victim.getHealth());
                continue;
            }
            double damage = BASE_HP - victim.getHealth();
            boolean brittle = FrostShatter.isBrittle(caster, victim);
            int stacks = FrostShatter.stacks(caster, victim);
            log("UA_ORDER case=%s reverse=%s slot=%d damage=%.3f frost=%d brittle=%b",
                    scenario, reverse, i, damage, stacks, brittle);
            boolean threshold = scenario == ExpanseCase.THRESHOLD && i == 1;
            double expected = switch (scenario) {
                case SINGLE -> 27.4;
                case WALL -> 27.4 + 27.4 * .35;
                case THRESHOLD -> threshold ? 27.4 * .45 : 27.4;
                case PAIR, RESET -> 27.4 + (27.4 * .45) * .35;
                case TRIO -> 27.4 + 2 * (27.4 * .45) * .35;
            };
            int expectedStacks = switch (scenario) {
                case PAIR, RESET -> 1;
                case TRIO -> 2;
                default -> 0;
            };
            near(damage, expected, .01, "R-A " + scenario + " damage, slot " + i);
            h.assertTrue(stacks == expectedStacks && brittle == threshold,
                    "R-A only shatters statues present after wall collapse in " + scenario);
        }
        h.assertTrue(!IceBarriers.hasWall(caster), "R-A consumed the wall");
    }

    private void verifyCleanReset(ServerPlayer caster, ServerPlayer target, String hit) {
        near(target.getHealth(), target.getMaxHealth(), 0.01, hit + " restores full health on a training kill");
        h.assertTrue(!FrostShatter.hasFrostOrBrittle(caster, target)
                        && !FrostShatter.inRootImmunity(caster, target)
                        && PlayerDataProvider.get(target).getBuff("g1_root") == 0,
                hit + " cannot carry Frost, freeze or immunity into the next life");
    }

    private void verifyWallReset(ServerPlayer caster, Vec3 center) {
        var lethal = hero(center.add(-1, 0, 1), "shuo", Faction.DESTRUCTION, true);
        var survivor = hero(center.add(1, 0, 1), "shuo", Faction.DESTRUCTION, true);
        var wallCast = AbilityRuntime.context(caster, FirstGroupSkills.node("hanze", 3));
        var wall = IceBarriers.spawnWall(wallCast, center, new Vec3(0, 0, 1));
        lethal.setHealth(1);
        IceBarriers.shatter(AbilityRuntime.context(caster, FirstGroupSkills.node("hanze", 2)),
                wall, wall.forward, false, 0, null);
        verifyCleanReset(caster, lethal, "W wall collapse");
        h.assertTrue(survivor.getHealth() < BASE_HP && FrostShatter.stacks(caster, survivor) == 2,
                "The same wall collapse still damages and applies two Frost to a survivor");
    }

    private void verifyNarrowPassage(Vec3 origin) {
        var caster = hero(origin, "hanze", Faction.GUARDIAN, true);
        learn(caster, 3);
        var previous = origin.add(0, 0, 5.81);
        var walker = hero(previous, "shuo", Faction.DESTRUCTION, true);
        setBlock(BlockPos.containing(origin).offset(0, 0, 5), Blocks.STONE.defaultBlockState());
        var cast = AbilityRuntime.context(caster, FirstGroupSkills.node("hanze", 3));
        var wall = IceBarriers.spawnWall(cast, origin.add(0, 0, 6.63), new Vec3(0, 0, 1));
        IceBarriers.tick(caster);
        h.assertTrue(wall.lastSafe(walker.getUUID()) != null, "Narrow passage seeds an entry-side stop");
        walker.teleportTo(origin.x, origin.y, origin.z + 5.95);
        IceBarriers.tick(caster);
        h.assertTrue(walker.position().distanceToSqr(previous) < 1e-6
                && walker.level().noCollision(walker, walker.getBoundingBox()),
                "Narrow passage: blocked entry face must fall back to last safe point, never cross wall");
        log("NARROW_PASSAGE previous=%.2f wall=%.2f selected=%.2f", previous.z, wall.center.z, walker.getZ());
    }

    private AbilityVfxPayload effect(ServerPlayer caster, int kind, int variant, int angle) {
        return vfxLog.get(caster.getUUID()).stream().filter(p -> p.owner() == caster.getId()
                && p.kind() == kind && p.variant() == variant && (angle < 0 || p.angle() == angle))
                .findFirst().orElseThrow(() -> new AssertionError("Missing effect " + kind + "/" + variant + "/" + angle));
    }

    private void verifyShieldSurvivesShatter(ServerPlayer caster, int variant) {
        var wall = effect(caster, AbilityVfxGeometry.WALL, variant, -1);
        var shield = effect(caster, AbilityVfxGeometry.SHIELD, variant, -1);
        var cancel = effect(caster, AbilityVfxGeometry.CANCEL, variant, 2);
        var lifetime = new AbilityVisualLifetime();
        lifetime.end(cancel, cancel.started());
        h.assertTrue(!hasVfx(caster, AbilityVfxGeometry.CANCEL, variant, 1)
                && lifetime.finished(wall, cancel.started()) && !lifetime.finished(shield, cancel.started())
                && ModShieldSystem.value(caster) > 0, "Shattering wall " + variant + " must leave shield intact");
    }

    private void verifyWarningRetired(ServerPlayer caster) {
        var warning = effect(caster, AbilityVfxGeometry.SEAL, 4, 359);
        var cancel = effect(caster, AbilityVfxGeometry.CANCEL, 4, 2);
        var lifetime = new AbilityVisualLifetime();
        lifetime.end(cancel, cancel.started());
        h.assertTrue(lifetime.finished(warning, cancel.started())
                && !lifetime.finished(effect(caster, AbilityVfxGeometry.SEAL, 4, 360), cancel.started()),
                "E-A settlement retires warning only");
    }

    private void verifyGeometryRecipes() {
        Vec3 base = new Vec3(0, 90, 0);
        Vec3 fwd = new Vec3(0, 0, 1);

        // handles() contract check
        AbilityVfxPayload wallP = vfx(AbilityVfxGeometry.WALL, 3, base, base.add(fwd), 2.5f, IceBarrierVfxGeometry.ANGLE_WALL, 5);
        AbilityVfxPayload bastionP = vfx(AbilityVfxGeometry.WALL, 7, base, base.add(fwd), 4.5f, IceBarrierVfxGeometry.ANGLE_BASTION, 5);
        AbilityVfxPayload meltP = vfx(AbilityVfxGeometry.BURST, 3, base.add(0, 0.08, 0), base.add(fwd).add(0, 0.08, 0), 2.5f, IceBarrierVfxGeometry.ANGLE_DISSIPATE, 14);
        AbilityVfxPayload rect310 = vfx(AbilityVfxGeometry.BURST, 5, base.add(0, 0.08, 0), base.add(fwd).add(0, 0.08, 0), 7.0f, IceBarrierVfxGeometry.ANGLE_WALL_LANCE_RECT, 12);
        AbilityVfxPayload rect311 = vfx(AbilityVfxGeometry.BURST, 5, base.add(0, 0.08, 0), base.add(fwd).add(0, 0.08, 0), 7.5f, IceBarrierVfxGeometry.ANGLE_BASTION_LANCE_RECT, 12);
        AbilityVfxPayload collapse312 = vfx(AbilityVfxGeometry.BURST, 4, base.add(0, 0.08, 0), base.add(fwd).add(0, 0.08, 0), 9.75f, IceBarrierVfxGeometry.ANGLE_BASTION_COLLAPSE, 12);
        AbilityVfxPayload expandWarn = vfx(AbilityVfxGeometry.SEAL, 4, base.add(0, 0.065, 0), base.add(fwd).add(0, 0.065, 0), 6.0f, IceBarrierVfxGeometry.ANGLE_EXPANDED_WARNING, 4);
        AbilityVfxPayload baseWarn = vfx(AbilityVfxGeometry.SEAL, 4, base.add(0, 0.055, 0), base.add(fwd).add(0, 0.055, 0), 4.5f, 359, 4);
        AbilityVfxPayload circleBurst = vfx(AbilityVfxGeometry.BURST, 4, base.add(0, 0.06, 0), base.add(fwd).add(0, 0.06, 0), 5.0f, 360, 9);

        h.assertTrue(IceBarrierVfxGeometry.handles(wallP) && IceBarrierVfxGeometry.handles(bastionP)
                && IceBarrierVfxGeometry.handles(meltP) && IceBarrierVfxGeometry.handles(rect310)
                && IceBarrierVfxGeometry.handles(rect311) && IceBarrierVfxGeometry.handles(collapse312)
                && IceBarrierVfxGeometry.handles(expandWarn),
                "GEO: handles() accepts all barrier/melt/rect/expanded-warning codes");
        h.assertTrue(!IceBarrierVfxGeometry.handles(baseWarn) && !IceBarrierVfxGeometry.handles(circleBurst),
                "GEO: handles() leaves base warning(359) and circle burst(360) to IceVfxGeometry");

        for (boolean reduced : new boolean[]{false, true}) {
            List<Quad> wq = IceBarrierVfxGeometry.build(wallP, 1f, reduced);
            assertValidMesh(wq, "WALL reduced=" + reduced);
            h.assertTrue(maxAbsX(wq) >= 2.45 && maxY(wq) - base.y >= 2.95,
                    "GEO: WALL spans 5b wide x 3b high (reduced=" + reduced + ")");

            List<Quad> bq = IceBarrierVfxGeometry.build(bastionP, 1f, reduced);
            assertValidMesh(bq, "BASTION reduced=" + reduced);
            h.assertTrue(maxAbsX(bq) >= 3.9 && maxY(bq) - base.y >= 2.95,
                    "GEO: BASTION spans concave ~8b wide x 3b high (reduced=" + reduced + ")");

            List<Quad> mq = IceBarrierVfxGeometry.build(meltP, 4f, reduced);
            assertValidMesh(mq, "DISSIPATE reduced=" + reduced);
            h.assertTrue(maxY(mq) - base.y < 0.45,
                    "GEO: Natural melt stays strictly ground-hugging (<0.45b high, no pillar) reduced=" + reduced);

            assertRectMesh(IceBarrierVfxGeometry.build(rect310, 2f, reduced), -1.0, 7.0, 3.0, "RECT310 reduced=" + reduced);
            assertRectMesh(IceBarrierVfxGeometry.build(rect311, 2f, reduced), -1.0, 7.5, 4.0, "RECT311 reduced=" + reduced);
            var collapse = IceBarrierVfxGeometry.build(collapse312, 2f, reduced);
            assertValidMesh(collapse, "Bastion collapse");
            near(maxZ(collapse), 6.5, 0.1, "Bastion front boundary");
            h.assertTrue(maxAbsX(collapse) > 9.0 && maxAbsX(collapse) < 9.5, "Bastion 5b wing splash is visible");
            var wallCollapse = IceBarrierVfxGeometry.build(vfx(AbilityVfxGeometry.BURST, 2, base, base.add(fwd),
                    8, IceBarrierVfxGeometry.ANGLE_WALL_COLLAPSE, 12), 2f, reduced);
            assertValidMesh(wallCollapse, "Wall collapse");
            near(maxAbsX(wallCollapse), 7.5, 0.1, "Wall splash extends 5b past both tips");
            near(maxZ(wallCollapse), 5.45, 0.1, "Wall splash extends 5b past front face");

            // Confirm directional rectangle mesh differs from IceVfxGeometry circular burst.
            List<Quad> cq = IceVfxGeometry.build(circleBurst, 2f, reduced);
            List<Quad> rq = IceBarrierVfxGeometry.build(rect310, 2f, reduced);
            h.assertTrue(maxZ(rq) > maxZ(cq) + 1.0, "GEO: Directional rect(310) clearly extends forward beyond circle burst");

            List<Quad> eq = IceBarrierVfxGeometry.build(expandWarn, 1f, reduced);
            List<Quad> bwq = IceVfxGeometry.build(baseWarn, 1f, reduced);
            assertValidMesh(eq, "EXPANDED_WARN reduced=" + reduced);
            for (float age : new float[]{0, 1, 2, 3.9f}) {
                near(maxAbsX(IceVfxGeometry.build(baseWarn, age, reduced)), 4.5, 0.001, "Stable 4.5b rim age=" + age);
            }
            // IceVfxGeometry.seal uses an inscribed-circle square quad (axial extent = 4.5, diagonal corner = 4.5*sqrt(2));
            // compare true axial radius (6.0 vs 4.5) so reduced=true is checked against actual circle size.
            h.assertTrue(maxAbsX(eq) >= 5.9 && maxAbsX(eq) > maxAbsX(bwq) + 1.2,
                    "GEO: Expanded warning(358) reaches 6.0b outside base 4.5b circle (reduced=" + reduced
                            + ") eqX=" + maxAbsX(eq) + " baseX=" + maxAbsX(bwq));
            log("GEO_OK reduced=%b wall=%d bastion=%d melt=%d r310=%d r311=%d r312=%d warn358=%d",
                    reduced, wq.size(), bq.size(), mq.size(), rq.size(),
                    IceBarrierVfxGeometry.build(rect311, 2f, reduced).size(),
                    collapse.size(),
                    eq.size());
        }
    }

    private void assertValidMesh(List<Quad> quads, String label) {
        h.assertTrue(!quads.isEmpty() && quads.size() <= 192,
                "GEO: " + label + " non-empty & <=192 quads, got=" + quads.size());
    }

    private void assertRectMesh(List<Quad> quads, double back, double front, double halfW, String label) {
        assertValidMesh(quads, label);
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (Quad q : quads) {
            for (Vec3 v : new Vec3[]{q.a(), q.b(), q.c(), q.d()}) {
                minX = Math.min(minX, v.x);
                maxX = Math.max(maxX, v.x);
                minZ = Math.min(minZ, v.z);
                maxZ = Math.max(maxZ, v.z);
            }
        }
        h.assertTrue(minX >= -halfW - 0.5 && maxX <= halfW + 0.5
                && minZ >= back - 0.5 && maxZ <= front + 0.5
                && maxX >= halfW - 0.25 && maxZ >= front - 0.25 && minZ <= back + 0.25,
                "GEO: " + label + " bounds mismatch x=[" + minX + "," + maxX + "] z=[" + minZ + "," + maxZ + "]");
    }

    private static double maxAbsX(List<Quad> quads) {
        double m = 0;
        for (Quad q : quads) for (Vec3 v : new Vec3[]{q.a(), q.b(), q.c(), q.d()}) m = Math.max(m, Math.abs(v.x));
        return m;
    }

    private static double maxZ(List<Quad> quads) {
        double m = Double.NEGATIVE_INFINITY;
        for (Quad q : quads) for (Vec3 v : new Vec3[]{q.a(), q.b(), q.c(), q.d()}) m = Math.max(m, v.z);
        return m;
    }

    private static double maxY(List<Quad> quads) {
        double m = Double.NEGATIVE_INFINITY;
        for (Quad q : quads) for (Vec3 v : new Vec3[]{q.a(), q.b(), q.c(), q.d()}) m = Math.max(m, v.y);
        return m;
    }

    private static AbilityVfxPayload vfx(int kind, int variant, Vec3 from, Vec3 to, float radius, float angle, int life) {
        return new AbilityVfxPayload(1, -1, 6, variant, kind, from, to, radius, angle, life, 100L, false, 1);
    }

    private void clearLogs(ServerPlayer p) {
        vfxLog.computeIfAbsent(p.getUUID(), k -> new ArrayList<>()).clear();
        soundLog.computeIfAbsent(p.getUUID(), k -> new ArrayList<>()).clear();
    }

    private boolean hasVfx(ServerPlayer p, int kind, int variant, int angle) {
        return countVfx(p, kind, variant, angle) > 0;
    }

    private int countVfx(ServerPlayer p, int kind, int variant, int angle) {
        int count = 0;
        int ownerId = p.getId();
        for (AbilityVfxPayload pay : vfxLog.getOrDefault(p.getUUID(), List.of())) {
            if (pay.owner() == ownerId && pay.kind() == kind && (variant < 0 || pay.variant() == variant)
                    && (angle < 0 || Math.round(pay.angle()) == angle)) {
                count++;
            }
        }
        return count;
    }

    private long countSound(ServerPlayer p, String soundId) {
        long count = 0;
        for (ClientboundSoundPacket s : soundLog.getOrDefault(p.getUUID(), List.of())) {
            if (soundId.equals(s.getSound().value().location().toString())) count++;
        }
        return count;
    }

    private Float firstSoundPitch(ServerPlayer p, String soundId) {
        for (ClientboundSoundPacket s : soundLog.getOrDefault(p.getUUID(), List.of())) {
            if (soundId.equals(s.getSound().value().location().toString())) return s.getPitch();
        }
        return null;
    }

    private record ShatterGroup(ServerPlayer caster, ServerPlayer primary, ServerPlayer twoStacks,
                                ServerPlayer outside, List<LaneMinionEntity> wave) {}

    /** Same three statues, two-stack target and outside witness in both insertion orders. */
    private ShatterGroup shatterGroup(Vec3 origin, boolean reverse) {
        var caster = hero(origin, "hanze", Faction.GUARDIAN, true);
        learn(caster, 0, 2, 3, 4);
        ServerPlayer primary = null, twoStacks = null;
        var wave = new ArrayList<LaneMinionEntity>();
        for (int i = 0; i < 4; i++) {
            int slot = reverse ? 3 - i : i;
            if (slot == 0) twoStacks = hero(origin.add(0, 0, 5), "shuo", Faction.DESTRUCTION, true);
            else if (slot == 1) primary = hero(origin.add(0, 0, 7), "shuo", Faction.DESTRUCTION, true);
            else {
                var minion = new LaneMinionEntity(ModEntities.LANE_MINION.get(), h.getLevel());
                minion.configure(Faction.DESTRUCTION, 0);
                minion.setPos(origin.add(slot == 2 ? 1.5 : -1.5, 0, 7));
                minion.getAttribute(Attributes.MAX_HEALTH).setBaseValue(800);
                minion.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
                minion.setHealth(800);
                minion.setNoGravity(true);
                h.assertTrue(h.getLevel().addFreshEntity(minion), "Create a lane minion for E-A shatter");
                minions.add(minion);
                wave.add(minion);
            }
        }
        var outside = hero(origin.add(0, 0, 11), "shuo", Faction.DESTRUCTION, true);
        return new ShatterGroup(caster, primary, twoStacks, outside, wave);
    }

    private void checkShatterGroup(int age, ShatterGroup group) {
        if (age != 1 && age != 22) return;
        var caster = group.caster();
        var ctx = AbilityRuntime.context(caster, FirstGroupSkills.node("hanze", 4));
        var data = PlayerDataProvider.get(caster);
        if (age == 1) {
            FrostShatter.addStacks(ctx, group.twoStacks(), 2);
            FrostShatter.directBrittleFreeze(ctx, group.primary());
            for (var unit : group.wave()) FrostShatter.directBrittleFreeze(ctx, unit);
            data.setCooldown("g2_hanze_n1", 120);
            data.setCooldown("g2_hanze_n2", 160);
            aimGround(caster, 6);
            SkillSystem.cast(caster, FirstGroupSkills.node("hanze", 4).slot());
            AbilityRuntime.confirm(caster);
            return;
        }
        // Lv1 with Frost Domain: 68.2 E + 38.4 primary + at most 17.28 splash.
        double main = BASE_HP - group.primary().getHealth();
        double secondary = BASE_HP - group.twoStacks().getHealth();
        double collateral = BASE_HP - group.outside().getHealth();
        log("EA_OVERLAP primary=%.1f twoStacks=%.1f outside=%.1f Q=%d W=%d", main, secondary, collateral,
                data.getCooldown("g2_hanze_n1"), data.getCooldown("g2_hanze_n2"));
        near(main, 123.88, 0.25, "E-A primary gets one shatter and one splash, including minions");
        near(secondary, 85.48, 0.25, "E-A splash cannot create an extra shatter in the same blast");
        near(collateral, 17.28, 0.25, "E-A outsider takes a single splash");
        h.assertTrue(FrostShatter.stacks(caster, group.outside()) == 1, "Overlap adds one Frost outside E-A");
        for (var victim : List.of(group.primary(), group.twoStacks())) {
            h.assertTrue(FrostShatter.isBrittle(caster, victim) && FrostShatter.stacks(caster, victim) == 0,
                    "All E-A direct freezes occur after splashes, leaving no residual stacks");
        }
        h.assertTrue(data.getCooldown("g2_hanze_n1") == 96 && data.getCooldown("g2_hanze_n2") == 136,
                "Simultaneous hero and lane-minion shatters refund only once");
        var q = AbilityRuntime.context(caster, FirstGroupSkills.node("hanze", 2));
        var e = AbilityRuntime.context(caster, FirstGroupSkills.node("hanze", 5));
        h.assertTrue(FrostShatter.shatterBrittle(q, group.wave().getFirst())
                        && FrostShatter.consumeBrittleForCustomShatter(e, group.primary()),
                "Later real tick can shatter refreshed minion and hero with separate hits");
        h.assertTrue(data.getCooldown("g2_hanze_n1") == 72 && data.getCooldown("g2_hanze_n2") == 112,
                "The first shatter on a new tick refunds again but a second skill cannot double-refund");
    }

    private Vec3 arena() {
        int i = arenaIndex++;
        int gx = (i % 3) * 44;
        int gy = 90 + (i / 3) * 20;
        BlockPos base = h.absolutePos(new BlockPos(gx, gy, 4));
        CombatChunks.prepare(h.getLevel(), base);
        for (int x = -12; x <= 14; x++) {
            for (int z = -4; z <= 18; z++) {
                setBlock(base.offset(x, -1, z), Blocks.STONE.defaultBlockState());
                for (int y = 0; y <= 4; y++) {
                    BlockPos airPos = base.offset(x, y, z);
                    if (!h.getLevel().getBlockState(airPos).isAir()) {
                        setBlock(airPos, Blocks.AIR.defaultBlockState());
                    }
                }
            }
        }
        return Vec3.atBottomCenterOf(base);
    }

    private void setBlock(BlockPos pos, BlockState state) {
        savedBlocks.putIfAbsent(pos, h.getLevel().getBlockState(pos));
        h.getLevel().setBlockAndUpdate(pos, state);
    }

    private ServerPlayer hero(Vec3 at, String role, Faction faction, boolean addToLevel) {
        ServerPlayer p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        Connection conn = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(conn);
        UUID id = p.getUUID();
        vfxLog.put(id, new ArrayList<>());
        soundLog.put(id, new ArrayList<>());
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), conn, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket custom
                        && custom.payload() instanceof AbilityVfxPayload vfx) {
                    vfxLog.computeIfAbsent(id, k -> new ArrayList<>()).add(vfx);
                } else if (packet instanceof ClientboundSoundPacket sound) {
                    soundLog.computeIfAbsent(id, k -> new ArrayList<>()).add(sound);
                }
            }
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        var data = PlayerDataProvider.get(p);
        data.setCharacterId(role);
        data.setLevel(1);
        data.setFaction(faction);
        PlayerDataProvider.applyChosenCharacter(p, data);
        FirstGroupGrowth.initialize(p, data);
        data.setModMaxHealth(BASE_HP);
        data.setModHealthInitialized(true);
        p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(BASE_HP);
        p.setHealth(BASE_HP);
        data.setMana(900);
        p.getAttribute(ModAttributes.CRIT_CHANCE).removeModifiers();
        p.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
        p.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        p.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
        p.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        p.setNoGravity(true);
        p.setPos(at);
        p.setOnGround(true);
        p.setYRot(0);
        p.setXRot(0);
        h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
        h.getLevel().getServer().getPlayerList().getPlayers().add(p);
        if (addToLevel) {
            h.getLevel().addNewPlayer(p);
            levelPlayers.add(p);
        }
        actors.add(p);
        return p;
    }

    private static void learn(ServerPlayer p, int... indices) {
        var data = PlayerDataProvider.get(p);
        for (int idx : indices) {
            data.setSkillLevel(FirstGroupSkills.node("hanze", idx).getId(), 1);
        }
    }

    private static void aimGround(ServerPlayer p, double distance) {
        p.setYRot(0);
        p.setXRot((float) Math.toDegrees(Math.atan2(p.getEyeHeight(), distance)));
    }

    private static double speedRatio(LivingEntity e) {
        var attr = e.getAttribute(Attributes.MOVEMENT_SPEED);
        return attr.getValue() / attr.getBaseValue();
    }

    private static String fmt(Vec3 v) {
        return v == null ? "null" : String.format("(%.2f,%.2f,%.2f)", v.x, v.y, v.z);
    }

    private static void log(String format, Object... args) {
        System.out.println("[MYRIAD-HANZE-BARRIERS] " + String.format(format, args));
    }

    private void near(double actual, double expected, double tolerance, String label) {
        h.assertTrue(Math.abs(actual - expected) <= tolerance,
                label + " expected=" + expected + " actual=" + actual);
    }

    private void cleanup() {
        done = true;
        minions.forEach(Entity::discard);
        minions.clear();
        for (ServerPlayer p : actors) {
            AbilityRuntime.clear(p);
            ModShieldSystem.clearFor(p);
            MagicBullet.clearFor(p.getUUID());
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            h.getLevel().getServer().getPlayerList().getPlayers().remove(p);
            if (levelPlayers.contains(p) && h.getLevel().getPlayerByUUID(p.getUUID()) != null) {
                h.getLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
            } else if (!p.isRemoved()) {
                p.discard();
            }
        }
        actors.clear();
        levelPlayers.clear();
        vfxLog.clear();
        soundLog.clear();
        savedBlocks.forEach((pos, state) -> h.getLevel().setBlockAndUpdate(pos, state));
        savedBlocks.clear();
        TrainingMode.setNoCooldown(prevNoCooldown);
        TrainingMode.setNoMana(prevNoMana);
        TrainingMode.setEnabled(prevTraining);
        ModState.setEnabled(prevMod);
    }
}
