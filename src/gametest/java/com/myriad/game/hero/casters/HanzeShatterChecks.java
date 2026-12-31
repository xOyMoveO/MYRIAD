package com.myriad.game.hero.casters;

import com.myriad.game.GameTestArena;
import com.myriad.game.Faction;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.hanze.FrostShatter;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.character.skills.hanze.IceVfxGeometry;
import com.myriad.character.skills.hanze.RimeSkinSkill;
import com.myriad.character.skills.keheng.KehengTimeFields;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.MagicBullet;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import com.myriad.registry.ModSounds;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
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
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Comprehensive server GameTest for Hanze's Issue #155 Brittle Freeze & Ice Barrier Shatter rework. */
public final class HanzeShatterChecks {
    private static final float BASE_HP = 10000f;
    private static final int FINISH_TICK = 205;

    private final GameTestHelper h;
    private final GameTestArena arena;
    private final List<ServerPlayer> actors = new ArrayList<>();
    private final List<ServerPlayer> windOwners = new ArrayList<>();
    private final List<ServerPlayer> timeOwners = new ArrayList<>();
    private int arenaIndex;

    private HanzeShatterChecks(GameTestHelper h) {
        this.h = h;
        this.arena = GameTestArena.open(h, "hanze_shatter");
        this.arena.onCleanup(() -> {
            for (ServerPlayer w : windOwners) WindWallSystem.clearFor(w.getUUID());
            windOwners.clear();
            for (ServerPlayer t : timeOwners) KehengTimeFields.clear(t);
            timeOwners.clear();
            for (ServerPlayer p : actors) {
                h.getLevel().getServer().getPlayerList().getPlayers().remove(p);
            }
            actors.clear();
        });
    }

    public static void run(GameTestHelper h) {
        new HanzeShatterChecks(h).start();
    }

    private void start() {
        try {
            // Arena 0: Frost 3-stack Brittle Freeze, 100t immunity slow, 120t expiry & cleanup.
            Vec3 o0 = arena();
            ServerPlayer a0 = hero(o0, "hanze", Faction.GUARDIAN, false);
            ServerPlayer a0Expire = hero(o0.add(-4, 0, 3), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a0Freeze = hero(o0.add(0, 0, 3), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a0Switch = hero(o0.add(4, 0, 0), "hanze", Faction.GUARDIAN, false);
            learn(a0, 2, 3);
            var a0Cast = AbilityRuntime.context(a0, FirstGroupSkills.node("hanze", 2));
            FrostShatter.addStacks(a0Cast, a0Expire, 1);
            h.assertTrue(FrostShatter.stacks(a0, a0Expire) == 1, "Initial 1 Frost stack tracked");
            boolean froze = FrostShatter.addStacks(a0Cast, a0Freeze, 3);
            h.assertTrue(froze && FrostShatter.stacks(a0, a0Freeze) == 0
                    && FrostShatter.isBrittle(a0, a0Freeze)
                    && FrostShatter.inRootImmunity(a0, a0Freeze)
                    && PlayerDataProvider.get(a0Freeze).getBuff("g1_root") == FrostShatter.FREEZE_ROOT_TICKS,
                    "3 Frost stacks trigger Brittle Freeze (24t root + 50t brittle + 100t immunity)");

            IceBarriers.spawnWall(AbilityRuntime.context(a0Switch, FirstGroupSkills.node("hanze", 3)),
                    o0.add(4, 0, 4), new Vec3(0, 0, 1));
            FrostShatter.addStacks(AbilityRuntime.context(a0Switch, FirstGroupSkills.node("hanze", 2)), a0Freeze, 2);
            PlayerDataProvider.get(a0Switch).setCharacterId("sulan");
            AbilityRuntime.tick(a0Switch);
            h.assertTrue(!IceBarriers.hasWall(a0Switch) && FrostShatter.stacks(a0Switch, a0Freeze) == 0,
                    "Role switch clears barriers and Frost ledger");

            // Arena 1: Q (g2_hanze_n1) 3-shard stacking + Heavy 3rd Shard shattering Brittle with 4.5b 60% splash.
            Vec3 o1 = arena();
            ServerPlayer a1a = hero(o1.add(-4, 0, 0), "hanze", Faction.GUARDIAN, false);
            ServerPlayer a1Fresh = hero(o1.add(-4, 0, 3), "shuo", Faction.DESTRUCTION, true);
            learn(a1a, 2);
            ServerPlayer a1b = hero(o1.add(3, 0, 0), "hanze", Faction.GUARDIAN, false);
            ServerPlayer a1Pre = hero(o1.add(3, 0, 3), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a1Splash = hero(o1.add(6.5, 0, 3), "shuo", Faction.DESTRUCTION, true);
            learn(a1b, 2);
            FrostShatter.addStacks(AbilityRuntime.context(a1b, FirstGroupSkills.node("hanze", 2)), a1Pre, 1);

            // Arena 2: W (g2_hanze_n2) 5x3 Frost Wall + 163 shield + blocks enemy walk/dash, passes ally, leap clears, Q3 shatters wall.
            Vec3 o2 = arena();
            ServerPlayer a2 = hero(o2, "hanze", Faction.GUARDIAN, false);
            learn(a2, 2, 3);
            ServerPlayer a2WallEnemy = hero(o2.add(2.0, 0, 8.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a2Mover = hero(o2.add(-1.5, 0, 8.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a2DashEnemy = hero(o2.add(-2, 0, 4.0), "chixiao", Faction.DESTRUCTION, true);
            ServerPlayer a2DashAlly = hero(o2.add(2, 0, 4.0), "chixiao", Faction.GUARDIAN, true);

            // Arena 3: E-A (g2_hanze_ma) 17t charge + direct freeze + shatters pre-brittle + expands 4.5 -> 6.0 when hitting own wall.
            Vec3 o3 = arena();
            ServerPlayer a3 = hero(o3, "hanze", Faction.GUARDIAN, false);
            learn(a3, 3, 4);
            ServerPlayer a3PreBrittle = hero(o3.add(0, 0, 5.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a3Expanded = hero(o3.add(0, 0, 10.6), "shuo", Faction.DESTRUCTION, true);

            // Arena 4: E-B (g2_hanze_mb) 165% primary + 60deg/6b behind shotgun on Brittle; pierces W wall for 6x7 super shotgun.
            Vec3 o4 = arena();
            ServerPlayer a4a = hero(o4.add(-5, 0, 0), "hanze", Faction.GUARDIAN, false);
            learn(a4a, 5);
            ServerPlayer a4Brittle = hero(o4.add(-5, 0, 4.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a4Behind = hero(o4.add(-3.0, 0, 8.0), "shuo", Faction.DESTRUCTION, true);
            FrostShatter.directBrittleFreeze(AbilityRuntime.context(a4a, FirstGroupSkills.node("hanze", 5)), a4Brittle);

            ServerPlayer a4b = hero(o4.add(4, 0, 0), "hanze", Faction.GUARDIAN, false);
            learn(a4b, 3, 5);
            ServerPlayer a4WallTarget = hero(o4.add(6.0, 0, 9.0), "shuo", Faction.DESTRUCTION, true);

            // Arena 5: P-A (basic on slowed + shatter bonus & Q/W -40t CD) and P-B (freeze/shatter shield + shielded retaliation slow/+1 Frost).
            Vec3 o5 = arena();
            ServerPlayer a5a = hero(o5.add(-4, 0, 0), "hanze", Faction.GUARDIAN, false);
            learn(a5a, 0, 2, 3);
            ServerPlayer a5aEnemy = hero(o5.add(-4, 0, 3), "shuo", Faction.DESTRUCTION, true);

            ServerPlayer a5b = hero(o5.add(4, 0, 0), "hanze", Faction.GUARDIAN, true);
            learn(a5b, 1, 3);
            ServerPlayer a5bFreezeVictim = hero(o5.add(4, 0, -1.5), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a5bAttacker = hero(o5.add(4, 0, 2.5), "shuo", Faction.DESTRUCTION, true);

            // Arena 6: U-A (g2_hanze_ua) blizzard pulses + 30t recast gate -> shatter all Brittle & walls with 45% overlap decay.
            Vec3 o6 = arena();
            ServerPlayer a6 = hero(o6, "hanze", Faction.GUARDIAN, false);
            learn(a6, 3, 6);
            ServerPlayer a6Enemy = hero(o6.add(0, 0, 6.0), "shuo", Faction.DESTRUCTION, true);
            GameTestArena.DamageTracker a6Tracker = arena.watchDamage("hanze_ua_a6", a6Enemy);

            // Arena 7: U-B (g2_hanze_ub) ally 6b shield + 5b direct Brittle freeze + 8b curved Winter Bastion & collapse + clear().
            Vec3 o7 = arena();
            ServerPlayer a7 = hero(o7, "hanze", Faction.GUARDIAN, true);
            learn(a7, 2, 5, 7);
            ServerPlayer a7Ally = hero(o7.add(3, 0, 0), "shuo", Faction.GUARDIAN, true);
            ServerPlayer a7CloseEnemy = hero(o7.add(0, 0, 3.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a7BastionVictim = hero(o7.add(3.0, 0, 8.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a7DashEnemy = hero(o7.add(0, 0, 3.0), "chixiao", Faction.DESTRUCTION, true);

            // Arena 8 (#285): Independent stack/root/brittle VFX timeline, direct vs 3-stack, 3 sound classes, immunity no-foot-cuff, expiry no-refund, silent shatter overload.
            Vec3 o8 = arena();
            List<AbilityVfxPayload> a8Vfx = new ArrayList<>();
            List<ClientboundSoundPacket> a8Snd = new ArrayList<>();
            ServerPlayer a8 = recordingHero(o8, "hanze", Faction.GUARDIAN, true, a8Vfx, a8Snd);
            learn(a8, 0, 2, 3);
            ServerPlayer a8Stack = hero(o8.add(-3, 0, 3), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a8Direct = hero(o8.add(3, 0, 3), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a8Silent = hero(o8.add(0, 0, 5), "shuo", Faction.DESTRUCTION, true);
            List<ClientboundSoundPacket> a8PaSnd = new ArrayList<>();
            ServerPlayer a8PaExp = recordingHero(o8.add(-6, 0, 0), "hanze", Faction.GUARDIAN, true, null, a8PaSnd);
            learn(a8PaExp, 0, 2, 3);
            ServerPlayer a8ExpireTarget = hero(o8.add(-6, 0, 3), "shuo", Faction.DESTRUCTION, true);

            // Arena 9 (#285): P-A 4 target categories (normal/slowed/frosted/brittle) + P-B any-shield/dual-attacker ICD/shield-break hit/no-shield follow-up.
            Vec3 o9 = arena();
            ServerPlayer a9Norm = hero(o9.add(-9, 0, 0), "hanze", Faction.GUARDIAN, false);
            ServerPlayer t9Norm = hero(o9.add(-9, 0, 3), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a9Slow = hero(o9.add(-5, 0, 0), "hanze", Faction.GUARDIAN, false);
            ServerPlayer t9Slow = hero(o9.add(-5, 0, 3), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a9Frost = hero(o9.add(-1, 0, 0), "hanze", Faction.GUARDIAN, false);
            ServerPlayer t9Frost = hero(o9.add(-1, 0, 3), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a9Brittle = hero(o9.add(3, 0, 0), "hanze", Faction.GUARDIAN, false);
            ServerPlayer t9Brittle = hero(o9.add(3, 0, 3), "shuo", Faction.DESTRUCTION, true);
            for (ServerPlayer p : List.of(a9Norm, a9Slow, a9Frost, a9Brittle)) learn(p, 0, 2);

            ServerPlayer a9Pb = hero(o9.add(7, 0, 0), "hanze", Faction.GUARDIAN, true);
            learn(a9Pb, 1, 3, 7);
            ServerPlayer a9AtkA = hero(o9.add(6, 0, 2.5), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a9AtkB = hero(o9.add(8, 0, 2.5), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a9AtkC = hero(o9.add(7, 0, 3.5), "shuo", Faction.DESTRUCTION, true);

            // Arena 10 (#286): Q miss/block no shatter sound, wind-wall intercept, off-center overlapping wall vs enemy true contact point, front-of-wall enemy wins.
            Vec3 o10 = arena();
            List<ClientboundSoundPacket> a10aSnd = new ArrayList<>();
            ServerPlayer a10a = recordingHero(o10.add(-7, 0, 0), "hanze", Faction.GUARDIAN, true, null, a10aSnd);
            learn(a10a, 2);
            ServerPlayer t10a = hero(o10.add(-7, 0, 3), "shuo", Faction.DESTRUCTION, true);

            List<ClientboundSoundPacket> a10bSnd = new ArrayList<>();
            Vec3 o10b = arena();
            ServerPlayer a10b = recordingHero(o10b, "hanze", Faction.GUARDIAN, true, null, a10bSnd);
            learn(a10b, 2);
            ServerPlayer t10b = hero(o10b.add(0, 0, 7), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer w10b = hero(o10b.add(0, 0, 4), "sulan", Faction.DESTRUCTION, true);
            windOwners.add(w10b);

            List<AbilityVfxPayload> a10cVfx = new ArrayList<>();
            List<ClientboundSoundPacket> a10cSnd = new ArrayList<>();
            ServerPlayer a10cCaster = recordingHero(o10.add(0, 0, 0), "hanze", Faction.GUARDIAN, true, a10cVfx, a10cSnd);
            learn(a10cCaster, 2, 3);
            ServerPlayer t10cBehind = hero(o10.add(0, 0, 6.6), "shuo", Faction.DESTRUCTION, true);

            List<AbilityVfxPayload> a10dVfx = new ArrayList<>();
            ServerPlayer a10dCaster = recordingHero(o10.add(6, 0, 0), "hanze", Faction.GUARDIAN, true, a10dVfx, null);
            learn(a10dCaster, 2, 3);
            ServerPlayer t10dFront = hero(o10.add(6, 0, 4.8), "shuo", Faction.DESTRUCTION, true);

            // Arena 11 (#286): E-B 60deg/6b cone boundaries (front/side/30deg in/32.5deg out/6.2b far/LOS block).
            Vec3 o11 = arena();
            List<AbilityVfxPayload> a11Vfx = new ArrayList<>();
            ServerPlayer a11 = recordingHero(o11, "hanze", Faction.GUARDIAN, true, a11Vfx, null);
            learn(a11, 5);
            ServerPlayer t11Src = hero(o11.add(0, 0, 4.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer t11Center = hero(o11.add(1.7, 0, 9.5), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer t11EdgeIn = hero(o11.add(2.8, 0, 9.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer t11EdgeOut = hero(o11.add(2.8, 0, 8.4), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer t11TooFar = hero(o11.add(1.7, 0, 10.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer t11SideL = hero(o11.add(-2.5, 0, 4.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer t11SideR = hero(o11.add(2.5, 0, 4.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer t11Front = hero(o11.add(1.7, 0, 2.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer t11Blocked = hero(o11.add(-2.4, 0, 8.8), "shuo", Faction.DESTRUCTION, true);
            for (int y = 0; y <= 2; y++) {
                setBlock(BlockPos.containing(o11.add(-2, y, 6)), Blocks.STONE.defaultBlockState());
                setBlock(BlockPos.containing(o11.add(-2, y, 7)), Blocks.STONE.defaultBlockState());
            }

            // Arena 12 (#286): E-B point-blank wall cast, wind-wall intercept, Keheng slow-time flight delay.
            Vec3 o12 = arena();
            ServerPlayer a12pb = hero(o12.add(-4, 0, 0), "hanze", Faction.GUARDIAN, true);
            learn(a12pb, 3, 5);
            ServerPlayer t12pbHit = hero(o12.add(-2.0, 0, 4.5), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer t12pbSide = hero(o12.add(-0.5, 0, 4.5), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer t12pbFar = hero(o12.add(-2.0, 0, 8.2), "shuo", Faction.DESTRUCTION, true);

            List<ClientboundSoundPacket> a12wSnd = new ArrayList<>();
            ServerPlayer a12w = recordingHero(o12.add(5, 0, 0), "hanze", Faction.GUARDIAN, true, null, a12wSnd);
            learn(a12w, 3, 5);
            ServerPlayer w12w = hero(o12.add(5, 0, 3.0), "sulan", Faction.DESTRUCTION, true);
            windOwners.add(w12w);
            ServerPlayer t12w = hero(o12.add(5, 0, 7.0), "shuo", Faction.DESTRUCTION, true);

            ServerPlayer a12tNorm = hero(o12.add(9, 0, 0), "hanze", Faction.GUARDIAN, false);
            learn(a12tNorm, 5);
            ServerPlayer t12tNorm = hero(o12.add(9, 0, 7.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a12tSlow = hero(o12.add(-8, 0, 10.0), "hanze", Faction.GUARDIAN, false);
            learn(a12tSlow, 5);
            ServerPlayer t12tSlow = hero(o12.add(-8, 0, 17.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer keheng12 = hero(o12.add(-4, 0, 13.0), "keheng", Faction.DESTRUCTION, false);
            timeOwners.add(keheng12);

            // Arena 13 (#286): Isolated diagonal 45deg E-B cone check (zero overlap with point-blank wall zone).
            Vec3 o13 = arena();
            double s = Math.sqrt(0.5);
            Vec3 dDir = new Vec3(s, 0, s);
            Vec3 dPerp = new Vec3(-s, 0, s);
            List<AbilityVfxPayload> a12dVfx = new ArrayList<>();
            ServerPlayer a12d = recordingHero(o13.add(-4, 0, 0), "hanze", Faction.GUARDIAN, true, a12dVfx, null);
            learn(a12d, 5);
            Vec3 dSrcPos = o13.add(-4, 0, 0).add(dDir.scale(4.0));
            ServerPlayer t12dSrc = hero(dSrcPos, "shuo", Faction.DESTRUCTION, true);
            // Offset >2.12 perpendicularly because AABB(inflate(1.2)) grows by sqrt(2) along 45deg diagonals.
            ServerPlayer t12dHit = hero(dSrcPos.add(dDir.scale(5.0)).add(dPerp.scale(2.35)), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer t12dMiss = hero(dSrcPos.add(dDir.scale(4.0)).add(dPerp.scale(2.8)), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer t12dBack = hero(dSrcPos.add(dDir.scale(-2.0)).add(dPerp.scale(2.35)), "shuo", Faction.DESTRUCTION, true);

            final boolean[] a10cWallRef = {false};
            final int[] a12NormHitTick = {-1};
            final int[] a12SlowHitTick = {-1};
            for (int tick = 1; tick <= FINISH_TICK; tick++) {
                final int age = tick;
                arena.scheduleTick(age, () -> {
                        for (ServerPlayer p : actors) {
                            PlayerDataProvider.get(p).tickBuffs();
                            AbilityRuntime.tick(p);
                            MagicBullet.tickBullets(p, PlayerDataProvider.get(p));
                        }
                        for (ServerPlayer w : windOwners) {
                            WindWallSystem.tick(w, PlayerDataProvider.get(w));
                        }
                        KehengTimeFields.tick(h.getLevel());
                        // Tick damage cooldowns clean.
                        for (ServerPlayer p : actors) p.damageCooldownTime = 0;

                        if (age == 24 || age == 44 || age == 64) {
                            int pulse = (age - 4) / 20;
                            arena.assertChunksReady("A6 U-A pulse " + pulse, a6.position(), a6Enemy.position());
                            arena.assertPulseHit(a6Tracker, a6, o6.add(0, 0, 5.0), 7.0, "g2_hanze_ua",
                                    age, pulse, 25.3, 0.25, "A6: U-A Frozen Expanse pulse " + pulse);
                        }

                        if (age == 1) {
                            // Arena 1 Q casts
                            SkillSystem.cast(a1a, FirstGroupSkills.node("hanze", 2).slot());
                            SkillSystem.cast(a1b, FirstGroupSkills.node("hanze", 2).slot());

                            // Arena 2 W wall at (0,0,6)
                            aimGround(a2, 6.0);
                            SkillSystem.cast(a2, FirstGroupSkills.node("hanze", 3).slot());
                            AbilityRuntime.confirm(a2);
                            h.assertTrue(IceBarriers.hasWall(a2)
                                    && PlayerDataProvider.get(a2).getDirectBuff(IceBarriers.BUFF_WALL) > 0,
                                    "A2: W spawns Frost Wall & syncs g2_hanze_wall");
                            near(ModShieldSystem.value(a2), 95.2, 0.2, "A2: W grants 95.2 Frost Shield (lv1 S=30)");

                            // Dash blocking & ally pass & overhead leap check
                            a2.setXRot(0);
                            h.assertTrue(!AbilityTargeting.clearSweep(a2DashEnemy, new Vec3(0, 0, 3.5)),
                                    "A2: Enemy ground dash is blocked by Frost Wall");
                            h.assertTrue(AbilityTargeting.clearSweep(a2DashAlly, new Vec3(0, 0, 3.5)),
                                    "A2: Allied ground dash passes smoothly through Frost Wall");
                            h.assertTrue(AbilityTargeting.clearArc(a2DashEnemy, o2.add(-2, 0, 8.5), 10, 4.0),
                                    "A2: High arc leap clears overhead of 3-block Frost Wall");

                            // Arena 3: plant W wall at z=4 on tick 1; pre-brittle target at z=7; E-A at z=5 on tick 3
                            aimGround(a3, 4.0);
                            SkillSystem.cast(a3, FirstGroupSkills.node("hanze", 3).slot());
                            AbilityRuntime.confirm(a3);
                            FrostShatter.directBrittleFreeze(AbilityRuntime.context(a3, FirstGroupSkills.node("hanze", 4)), a3PreBrittle);

                            // Arena 4: E-B on Brittle target on tick 1; a4b plants W wall on tick 1 and casts E-B on tick 3
                            SkillSystem.cast(a4a, FirstGroupSkills.node("hanze", 5).slot());
                            aimGround(a4b, 4.0);
                            SkillSystem.cast(a4b, FirstGroupSkills.node("hanze", 3).slot());
                            AbilityRuntime.confirm(a4b);

                            // Arena 5a: slow enemy, shoot basic -> P-A stacks; repeat inside 50t ICD -> no stack
                            AbilityRuntime.context(a5a, FirstGroupSkills.node("hanze", 2)).slow(a5aEnemy, 0.25f, 80);
                            basic(a5a, a5aEnemy);

                            // Arena 5b: freeze enemy -> P-B grants 47.1 shield (200t ICD) & cooldown buff
                            FrostShatter.directBrittleFreeze(AbilityRuntime.context(a5b, FirstGroupSkills.node("hanze", 1)), a5bFreezeVictim);
                            near(ModShieldSystem.value(a5b), 47.1, 0.2, "A5b: P-B grants 47.1 shield on freezing enemy hero");
                            h.assertTrue(PlayerDataProvider.get(a5b).getBuff("g2_hanze_pb_cd") > 190,
                                    "A5b: P-B sets 200t cooldown buff");
                            // Attacker hits shielded Hanze -> 25% slow + 1 Frost stack (80t ICD)
                            DamageCalc.dealSkillDamage(a5bAttacker, a5b, 20f, DamageCalc.Kind.PHYSICAL, 0);

                            // Arena 6: W wall at z=5 on tick 1; U-A at z=5 on tick 3
                            aimGround(a6, 5.0);
                            SkillSystem.cast(a6, FirstGroupSkills.node("hanze", 3).slot());
                            AbilityRuntime.confirm(a6);

                            // Arena 7: U-B Winter Bastion
                            SkillSystem.cast(a7, FirstGroupSkills.node("hanze", 7).slot());
                            near(ModShieldSystem.value(a7), 147.0, 0.2, "A7: U-B shields caster 147.0");
                            near(ModShieldSystem.value(a7Ally), 147.0, 0.2, "A7: U-B shields 6b ally 147.0");
                            near(BASE_HP - a7CloseEnemy.getHealth(), 57.2, 0.2, "A7: U-B damages 5b enemy 57.2");
                            h.assertTrue(FrostShatter.isBrittle(a7, a7CloseEnemy) && IceBarriers.hasBastion(a7),
                                    "A7: U-B direct Brittle freezes & spawns curved Winter Bastion");
                            h.assertTrue(!AbilityTargeting.clearSweep(a7DashEnemy, new Vec3(0, 0, 3.0)),
                                    "A7: Winter Bastion blocks enemy ground dash across z=4.5");

                            // Arena 8: 1->2->3 Frost stacks vs direct freeze vs silent shatter overload.
                            var a8Cast = AbilityRuntime.context(a8, FirstGroupSkills.node("hanze", 2));
                            a8Vfx.clear(); a8Snd.clear();
                            FrostShatter.addStacks(a8Cast, a8Stack, 1);
                            int chimeCount1 = countSoundNear(a8Snd, SoundEvents.AMETHYST_BLOCK_CHIME, a8Stack.position(), 2.5);
                            h.assertTrue(chimeCount1 == 1
                                            && countSoundNear(a8Snd, ModSounds.HANZE_PASSIVE_PROC.get(), a8Stack.position(), 2.5) == 0
                                            && countSoundNear(a8Snd, SoundEvents.GLASS_BREAK, a8Stack.position(), 2.5) == 0,
                                    "A8: Stack 1 plays light frost chime only");
                            float chimePitch1 = a8Snd.stream().filter(snd -> snd.getSound().value() == SoundEvents.AMETHYST_BLOCK_CHIME)
                                    .findFirst().orElseThrow().getPitch();
                            FrostShatter.addStacks(a8Cast, a8Stack, 1);
                            float chimePitch2 = a8Snd.stream().filter(snd -> snd.getSound().value() == SoundEvents.AMETHYST_BLOCK_CHIME)
                                    .reduce((a, b) -> b).orElseThrow().getPitch();
                            h.assertTrue(chimePitch2 > chimePitch1
                                            && hasVfx(a8Vfx, a8Stack.getId(), AbilityVfxGeometry.BURST, IceVfxGeometry.ANGLE_STACK_BASE + 1)
                                            && hasVfx(a8Vfx, a8Stack.getId(), AbilityVfxGeometry.BURST, IceVfxGeometry.ANGLE_STACK_BASE + 2),
                                    "A8: Stacks 1-2 show distinct pips and ascending light chime");
                            a8Vfx.clear(); a8Snd.clear();
                            FrostShatter.addStacks(a8Cast, a8Stack, 1);
                            h.assertTrue(hasVfx(a8Vfx, a8Stack.getId(), AbilityVfxGeometry.BURST, IceVfxGeometry.ANGLE_FREEZE_SNAP_STACK)
                                            && hasVfx(a8Vfx, a8Stack.getId(), AbilityVfxGeometry.BURST, IceVfxGeometry.ANGLE_BRITTLE_CRACK)
                                            && hasVfx(a8Vfx, a8Stack.getId(), AbilityVfxGeometry.SEAL, IceVfxGeometry.ANGLE_ROOT_SHACKLE)
                                            && a8Vfx.stream().noneMatch(p -> p.anchor() == a8Stack.getId() && p.kind() == AbilityVfxGeometry.SHIELD)
                                            && countSoundNear(a8Snd, ModSounds.HANZE_PASSIVE_PROC.get(), a8Stack.position(), 2.5) == 1
                                            && countSoundNear(a8Snd, SoundEvents.GLASS_BREAK, a8Stack.position(), 2.5) == 0,
                                    "A8: 3-stack freeze emits stack-snap + crack + foot cuff (no SHIELD, no shatter sound)");

                            a8Vfx.clear(); a8Snd.clear();
                            FrostShatter.directBrittleFreeze(a8Cast, a8Direct);
                            h.assertTrue(hasVfx(a8Vfx, a8Direct.getId(), AbilityVfxGeometry.BURST, IceVfxGeometry.ANGLE_FREEZE_DIRECT)
                                            && !hasVfx(a8Vfx, a8Direct.getId(), AbilityVfxGeometry.BURST, IceVfxGeometry.ANGLE_FREEZE_SNAP_STACK)
                                            && hasVfx(a8Vfx, a8Direct.getId(), AbilityVfxGeometry.SEAL, IceVfxGeometry.ANGLE_ROOT_SHACKLE)
                                            && countSoundNear(a8Snd, SoundEvents.PLAYER_HURT_FREEZE, a8Direct.position(), 2.5) == 1
                                            && countSoundNear(a8Snd, SoundEvents.GLASS_BREAK, a8Direct.position(), 2.5) == 0,
                                    "A8: directBrittleFreeze uses distinct direct cue/sound path");

                            FrostShatter.directBrittleFreeze(a8Cast, a8Silent);
                            a8Snd.clear();
                            boolean silentOk = FrostShatter.shatterBrittle(a8Cast, a8Silent, null, false);
                            h.assertTrue(silentOk && !FrostShatter.isBrittle(a8, a8Silent)
                                            && countSoundNear(a8Snd, SoundEvents.GLASS_BREAK, a8Silent.position(), 2.5) == 0,
                                    "A8: shatterBrittle(..., playSound=false) deals shatter without burst audio");

                            FrostShatter.directBrittleFreeze(AbilityRuntime.context(a8PaExp, FirstGroupSkills.node("hanze", 0)), a8ExpireTarget);
                            PlayerDataProvider.get(a8PaExp).setCooldown("g2_hanze_n1", 100);
                            PlayerDataProvider.get(a8PaExp).setCooldown("g2_hanze_n2", 100);
                            a8PaSnd.clear();

                            // Arena 9: P-A 4 target categories + P-B any-shield & dual-attacker ICD & shield-break hit.
                            AbilityRuntime.context(a9Slow, FirstGroupSkills.node("hanze", 2)).slow(t9Slow, 0.25f, 80);
                            FrostShatter.addStacks(AbilityRuntime.context(a9Frost, FirstGroupSkills.node("hanze", 2)), t9Frost, 1);
                            FrostShatter.directBrittleFreeze(AbilityRuntime.context(a9Brittle, FirstGroupSkills.node("hanze", 2)), t9Brittle);
                            basic(a9Norm, t9Norm);
                            basic(a9Slow, t9Slow);
                            basic(a9Frost, t9Frost);
                            basic(a9Brittle, t9Brittle);

                            // Any non-P-B shield grants P-B retaliation (30 shield: atkA 20 -> 10 left, atkB 20 -> breaks to 0 with fromShield=true).
                            ModShieldSystem.grant(a9Pb, "ally_test_shield", 30f, 80);
                            DamageCalc.dealSkillDamage(a9AtkA, a9Pb, 20f, DamageCalc.Kind.PHYSICAL, 0);
                            logEvent("A9-PB", a9Pb, a9AtkA, age, "shieldAfter=" + ModShieldSystem.value(a9Pb)
                                    + " stacks=" + FrostShatter.stacks(a9Pb, a9AtkA));

                            // Arena 10: Q casts (10a miss shot 2, 10b wind wall, 10c/10d wall vs enemy contact point).
                            a10aSnd.clear();
                            SkillSystem.cast(a10a, FirstGroupSkills.node("hanze", 2).slot());
                            h.assertTrue(countSoundNear(a10aSnd, ModSounds.foley("ice"), a10a.position(), 1.5) == 0,
                                    "A10a: Q launch must suppress generic ice cast sound");
                            FrostShatter.directBrittleFreeze(AbilityRuntime.context(a10b, FirstGroupSkills.node("hanze", 2)), t10b);
                            w10b.setYRot(180);
                            WindWallSystem.createWall(w10b, PlayerDataProvider.get(w10b), 60, false);
                            a10bSnd.clear();
                            SkillSystem.cast(a10b, FirstGroupSkills.node("hanze", 2).slot());
                            h.assertTrue(PlayerDataProvider.get(a10b).getCooldown("g2_hanze_n1") > 0, "A10b: Q fired into wind wall");

                            // Plant axis-aligned W walls centered at x+2 so caster shoots near wall edge (-2 from center)!
                            IceBarriers.spawnWall(AbilityRuntime.context(a10cCaster, FirstGroupSkills.node("hanze", 3)),
                                    o10.add(2.0, 0, 6.0), new Vec3(0, 0, 1));
                            a10cWallRef[0] = IceBarriers.hasWall(a10cCaster);
                            a10cCaster.setYRot(0); a10cCaster.setXRot(0);
                            FrostShatter.directBrittleFreeze(AbilityRuntime.context(a10cCaster, FirstGroupSkills.node("hanze", 2)), t10cBehind);
                            t10cBehind.setHealth(BASE_HP);
                            a10cVfx.clear(); a10cSnd.clear();
                            SkillSystem.cast(a10cCaster, FirstGroupSkills.node("hanze", 2).slot());

                            IceBarriers.spawnWall(AbilityRuntime.context(a10dCaster, FirstGroupSkills.node("hanze", 3)),
                                    o10.add(8.0, 0, 6.0), new Vec3(0, 0, 1));
                            a10dCaster.setYRot(0); a10dCaster.setXRot(0);
                            FrostShatter.directBrittleFreeze(AbilityRuntime.context(a10dCaster, FirstGroupSkills.node("hanze", 2)), t10dFront);
                            t10dFront.setHealth(BASE_HP);
                            SkillSystem.cast(a10dCaster, FirstGroupSkills.node("hanze", 2).slot());

                            // Arena 11: E-B 60deg/6b fan edge & LOS checks.
                            FrostShatter.directBrittleFreeze(AbilityRuntime.context(a11, FirstGroupSkills.node("hanze", 5)), t11Src);
                            t11Src.setHealth(BASE_HP);
                            a11Vfx.clear();
                            SkillSystem.cast(a11, FirstGroupSkills.node("hanze", 5).slot());

                            // Arena 12: E-B diagonal, point-blank wall, wind wall, slow-time.
                            a12d.setYRot(-45); a12d.setXRot(0);
                            FrostShatter.directBrittleFreeze(AbilityRuntime.context(a12d, FirstGroupSkills.node("hanze", 5)), t12dSrc);
                            t12dSrc.setHealth(BASE_HP);
                            a12dVfx.clear();
                            SkillSystem.cast(a12d, FirstGroupSkills.node("hanze", 5).slot());

                            aimGround(a12pb, 0.6);
                            SkillSystem.cast(a12pb, FirstGroupSkills.node("hanze", 3).slot());
                            AbilityRuntime.confirm(a12pb);
                            h.assertTrue(IceBarriers.hasWall(a12pb), "A12pb: W spawned point-blank wall before E-B cast");

                            aimGround(a12w, 5.0);
                            SkillSystem.cast(a12w, FirstGroupSkills.node("hanze", 3).slot());
                            AbilityRuntime.confirm(a12w);
                            h.assertTrue(IceBarriers.hasWall(a12w), "A12w: W spawned wall before E-B cast");
                            FrostShatter.directBrittleFreeze(AbilityRuntime.context(a12w, FirstGroupSkills.node("hanze", 5)), t12w);
                            t12w.setHealth(BASE_HP);
                            w12w.setYRot(180);
                            WindWallSystem.createWall(w12w, PlayerDataProvider.get(w12w), 60, false);

                            KehengTimeFields.ground(AbilityRuntime.context(keheng12, FirstGroupSkills.node("keheng", 2)),
                                    o12.add(-8, 0, 13.5), 6.0, 0, 80, 1.0, 0.45, 0f, 0f);
                            SkillSystem.cast(a12tNorm, FirstGroupSkills.node("hanze", 5).slot());
                            SkillSystem.cast(a12tSlow, FirstGroupSkills.node("hanze", 5).slot());
                        }

                        if (a12NormHitTick[0] < 0 && t12tNorm.getHealth() < BASE_HP) a12NormHitTick[0] = age;
                        if (a12SlowHitTick[0] < 0 && t12tSlow.getHealth() < BASE_HP) a12SlowHitTick[0] = age;

                        if (age == 2) {
                            // Arena 9b: atkB breaks remaining 10 shield (fromShield=true); must STILL retaliate!
                            DamageCalc.dealSkillDamage(a9AtkB, a9Pb, 20f, DamageCalc.Kind.PHYSICAL, 0);
                            logEvent("A9-PB", a9Pb, a9AtkB, age, "shieldAfter=" + ModShieldSystem.value(a9Pb)
                                    + " stacks=" + FrostShatter.stacks(a9Pb, a9AtkB));
                        }

                        if (age == 3) {
                            // Arena 9b: with shield now 0, neither atkA nor brand-new atkC triggers retaliation!
                            DamageCalc.dealSkillDamage(a9AtkA, a9Pb, 20f, DamageCalc.Kind.PHYSICAL, 0);
                            DamageCalc.dealSkillDamage(a9AtkC, a9Pb, 20f, DamageCalc.Kind.PHYSICAL, 0);
                            h.assertTrue(FrostShatter.stacks(a9Pb, a9AtkA) == 1 && FrostShatter.stacks(a9Pb, a9AtkB) == 1
                                            && FrostShatter.stacks(a9Pb, a9AtkC) == 0 && speedRatio(a9AtkC) > 0.99,
                                    "A9-PB: Any shield retaliates, dual attackers have independent ICDs, shield-break hit retaliates, unshielded follow-up does not");
                            near(speedRatio(a9AtkA), 0.82, 0.02, "A9-PB: atkA slowed 18%");
                            near(speedRatio(a9AtkB), 0.82, 0.02, "A9-PB: atkB slowed 18% even on shield-break hit");
                        }

                        if (age == 4) {
                            aimGround(a3, 5.0);
                            SkillSystem.cast(a3, FirstGroupSkills.node("hanze", 4).slot());
                            AbilityRuntime.confirm(a3);
                            a4b.setXRot(0);
                            SkillSystem.cast(a4b, FirstGroupSkills.node("hanze", 5).slot());
                            aimGround(a6, 5.0);
                            SkillSystem.cast(a6, FirstGroupSkills.node("hanze", 6).slot());
                            AbilityRuntime.confirm(a6);
                            a12pb.setXRot(0);
                            SkillSystem.cast(a12pb, FirstGroupSkills.node("hanze", 5).slot());
                            a12w.setXRot(0);
                            a12wSnd.clear();
                            SkillSystem.cast(a12w, FirstGroupSkills.node("hanze", 5).slot());
                            h.assertTrue(PlayerDataProvider.get(a12w).getCooldown("g2_hanze_mb") > 0, "A12w: E-B fired into wind wall");
                        }

                        if (age == 5) {
                            // Arena 2: walk enemy across z=6 -> tick pushes back out of wall!
                            a2Mover.teleportTo(o2.x - 1.5, o2.y, o2.z + 5.8);
                            AbilityRuntime.tick(a2);
                            h.assertTrue(a2Mover.getZ() > o2.z + 6.3,
                                    "A2: Walking into Frost Wall pushes enemy back to entry side; z=" + a2Mover.getZ());

                            // Arena 5b: second hit inside 100t ICD does not add Frost; first added 1 stack
                            h.assertTrue(FrostShatter.stacks(a5b, a5bAttacker) == 1,
                                    "A5b: Shielded retaliation adds +1 Frost stack on hero hit");
                            near(speedRatio(a5bAttacker), 0.82, 0.02, "A5b: Shielded retaliation slows attacker 18%");
                            DamageCalc.dealSkillDamage(a5bAttacker, a5b, 20f, DamageCalc.Kind.PHYSICAL, 0);
                            h.assertTrue(FrostShatter.stacks(a5b, a5bAttacker) == 1,
                                    "A5b: Retaliate ICD prevents duplicate Frost within 100t");
                        }

                        if (age == 8) {
                            // Arena 10a: turn caster sideways before 3rd heavy shot launches on tick 9 -> misses into air!
                            a10a.setYRot(90);
                        }

                        if (age == 10) {
                            // Arena 8: early shatter on a8Direct while g1_root > 0 clears brittle immediately, keeps foot shackle.
                            a8Vfx.clear(); a8Snd.clear();
                            boolean shattered = FrostShatter.shatterBrittle(
                                    AbilityRuntime.context(a8, FirstGroupSkills.node("hanze", 2)), a8Direct);
                            h.assertTrue(shattered && !FrostShatter.isBrittle(a8, a8Direct)
                                            && PlayerDataProvider.get(a8Direct).getBuff("g1_root") > 0
                                            && countSoundNear(a8Snd, SoundEvents.GLASS_BREAK, a8Direct.position(), 2.5) == 1
                                            && countSoundNear(a8Snd, ModSounds.HANZE_ABSOLUTE_ZERO_BURST.get(), a8Direct.position(), 2.5) == 1,
                                    "A8: Early shatter fires low shatter burst sounds and preserves g1_root");
                            logEvent("A8-EARLY-SHATTER", a8, a8Direct, age,
                                    "brittle=false root=" + PlayerDataProvider.get(a8Direct).getBuff("g1_root"));
                            a8Vfx.clear();
                        }

                        if (age == 12) {
                            // Arena 8: window [11..12] (guaranteed even tick) emits ONLY foot shackle, NO torso brittle crack!
                            h.assertTrue(hasVfx(a8Vfx, a8Direct.getId(), AbilityVfxGeometry.SEAL, IceVfxGeometry.ANGLE_ROOT_SHACKLE)
                                            && !hasVfx(a8Vfx, a8Direct.getId(), AbilityVfxGeometry.BURST, IceVfxGeometry.ANGLE_BRITTLE_CRACK),
                                    "A8: After early shatter while rooted, foot shackle remains and torso crack clears immediately");

                            // Arena 9a: verify P-A basic eligibility across all 4 target states.
                            int sNorm = FrostShatter.stacks(a9Norm, t9Norm);
                            int sSlow = FrostShatter.stacks(a9Slow, t9Slow);
                            int sFrost = FrostShatter.stacks(a9Frost, t9Frost);
                            int sBrittle = FrostShatter.stacks(a9Brittle, t9Brittle);
                            h.assertTrue(sNorm == 0 && sSlow == 1 && sFrost == 2 && sBrittle == 1,
                                    "A9-PA: normal=0 slowed=1 frosted=2 brittle=1; actual="
                                            + sNorm + "/" + sSlow + "/" + sFrost + "/" + sBrittle);
                            logEvent("A9-PA", a9Brittle, t9Brittle, age,
                                    "normal=" + sNorm + " slowed=" + sSlow + " frosted=" + sFrost + " brittle=" + sBrittle
                                            + " (note: brittle target qualifies in FrostStacksSkill.onHit)");

                            // Arena 11 & 12a/12pb/12w verify.
                            near(BASE_HP - t11Src.getHealth(), 78.96, 0.3, "A11: E-B 140% primarys Brittle source");
                            near(BASE_HP - t11Center.getHealth(), 28.2, 0.3, "A11: E-B cone center hit");
                            near(BASE_HP - t11EdgeIn.getHealth(), 28.2, 0.3, "A11: E-B 29.2deg inner edge hit");
                            near(BASE_HP - t11EdgeOut.getHealth(), 0.0, 0.01, "A11: E-B 32.5deg outer edge miss");
                            near(BASE_HP - t11TooFar.getHealth(), 0.0, 0.01, "A11: E-B 6.24b far miss");
                            near(BASE_HP - t11SideL.getHealth(), 0.0, 0.01, "A11: E-B left side miss");
                            near(BASE_HP - t11SideR.getHealth(), 0.0, 0.01, "A11: E-B right side miss");
                            near(BASE_HP - t11Front.getHealth(), 0.0, 0.01, "A11: E-B front-of-source miss");
                            near(BASE_HP - t11Blocked.getHealth(), 0.0, 0.01, "A11: E-B solid block LOS occlusion miss");
                            h.assertTrue(FrostShatter.stacks(a11, t11Center) == 2 && FrostShatter.stacks(a11, t11EdgeIn) == 2
                                            && FrostShatter.stacks(a11, t11Blocked) == 0,
                                    "A11: E-B fan stacks +2 Frost strictly on valid unoccluded targets");
                            var arc11 = a11Vfx.stream().filter(p -> p.owner() == a11.getId()
                                    && p.theme() == 6 && p.variant() == 5
                                    && p.kind() == AbilityVfxGeometry.ARC && Math.round(p.angle()) == 60).findFirst().orElse(null);
                            h.assertTrue(arc11 != null && Math.abs(arc11.radius() - 6.0f) < 0.01f
                                            && arc11.from().distanceTo(t11Src.position().add(0, 0.7, 0)) < 0.05
                                            && arc11.to().subtract(arc11.from()).normalize().z > 0.99,
                                    "A11: E-B emits 60deg/6b horizontal fan VFX anchored behind source; arc11=" + arc11
                                            + " vfxCount=" + a11Vfx.size() + " srcPos=" + t11Src.position());
                            logEvent("A11-EB", a11, t11Src, age, "cone=60deg/6b hits=[center,edgeIn] misses=[edgeOut,tooFar,sideL,sideR,front,losBlocked]");

                            near(BASE_HP - t12dHit.getHealth(), 28.2, 0.3, "A12d: Diagonal E-B cone hit");
                            near(BASE_HP - t12dMiss.getHealth(), 0.0, 0.01, "A12d: Diagonal E-B cone edge miss");
                            near(BASE_HP - t12dBack.getHealth(), 0.0, 0.01, "A12d: Diagonal E-B behind-source-back miss");
                            var arc12 = a12dVfx.stream().filter(p -> p.owner() == a12d.getId()
                                    && p.theme() == 6 && p.variant() == 5
                                    && p.kind() == AbilityVfxGeometry.ARC && Math.round(p.angle()) == 60).findFirst().orElse(null);
                            h.assertTrue(arc12 != null && arc12.to().subtract(arc12.from()).normalize().dot(dDir) > 0.99,
                                    "A12d: Diagonal E-B fan preserves firing direction; arc12=" + arc12 + " vfxCount=" + a12dVfx.size());

                            h.assertTrue(!IceBarriers.hasWall(a12pb), "A12pb: Point-blank wall cast shatters own W wall");
                            near(BASE_HP - t12pbHit.getHealth(), 61.6, 0.3, "A12pb: Point-blank wall super shotgun hits inside 6x7");
                            near(BASE_HP - t12pbSide.getHealth(), 0.0, 0.01, "A12pb: Point-blank wall misses side=3.5");
                            near(BASE_HP - t12pbFar.getHealth(), 0.0, 0.01, "A12pb: Point-blank wall misses depth=7.6");

                            h.assertTrue(IceBarriers.hasWall(a12w) && FrostShatter.isBrittle(a12w, t12w)
                                            && t12w.getHealth() == BASE_HP
                                            && countSoundNear(a12wSnd, SoundEvents.GLASS_BREAK, t12w.position(), 3.0) == 0,
                                    "A12w: Wind wall blocks E-B before own wall and brittle target with zero shatter sound");
                            logEvent("A12w-WIND", a12w, t12w, age, "wallIntact=" + IceBarriers.hasWall(a12w) + " brittle=" + FrostShatter.isBrittle(a12w, t12w));
                            // Arena 5a: first basic hit slowed target -> +1 stack; second basic within 50t ICD -> still 1
                            h.assertTrue(FrostShatter.stacks(a5a, a5aEnemy) == 1,
                                    "A5a: P-A basic adds +1 Frost on slowed target");
                            basic(a5a, a5aEnemy);
                            // Arena 6: U-A recast must fail before 30t
                            h.assertTrue(!FirstGroupSkills.node("hanze", 6).recastAvailable(
                                    AbilityRuntime.context(a6, FirstGroupSkills.node("hanze", 6))),
                                    "A6: U-A recast locked before 1.5s (30t)");
                        }

                        if (age == 16) {
                            // Arena 1 verify: Q fresh froze (3 shards = 65.7), Q pre-1 froze at shard 2 & shattered at shard 3 while 16t root remains!
                            near(BASE_HP - a1Fresh.getHealth(), 65.7, 0.2, "A1: Q 3 shards hit & freeze fresh target");
                            h.assertTrue(FrostShatter.isBrittle(a1a, a1Fresh), "A1: Q 3 shards make fresh target Brittle");
                            near(BASE_HP - a1Pre.getHealth(), 93.1, 0.3, "A1: Q 3rd shard shatters pre-1 Brittle target (65.7 + 27.4)");
                            h.assertTrue(!FrostShatter.isBrittle(a1b, a1Pre)
                                    && PlayerDataProvider.get(a1Pre).getBuff("g1_root") > 0,
                                    "A1: Shatter consumes Brittle WITHOUT removing remaining root");
                            near(BASE_HP - a1Splash.getHealth(), 12.33, 0.2, "A1: Shatter splashes 45% (12.33) to 3.5b enemy");
                            h.assertTrue(FrostShatter.stacks(a1b, a1Splash) == 1, "A1: Shatter splash adds +1 Frost stack");
                        }

                        if (age == 24) {
                            // Arena 4 verify: E-B 140% Brittle primary + behind 60deg shotgun + piercing W wall 6x7 super shotgun
                            near(BASE_HP - a4Brittle.getHealth(), 78.96, 0.3, "A4: E-B 140% primarys Brittle target (78.96)");
                            near(BASE_HP - a4Behind.getHealth(), 28.2, 0.3, "A4: E-B sprays 50% shotgun behind Brittle target");
                            h.assertTrue(FrostShatter.stacks(a4a, a4Behind) == 2, "A4: E-B behind shotgun adds +2 Frost");
                            h.assertTrue(!IceBarriers.hasWall(a4b), "A4: E-B piercing wall shatters Frost Wall");
                            near(BASE_HP - a4WallTarget.getHealth(), 61.6, 0.3, "A4: E-B wall pierce deals 61.6 super shotgun across 6x7");
                            h.assertTrue(FrostShatter.stacks(a4b, a4WallTarget) == 2, "A4: Wall pierce shotgun adds +2 Frost");

                            // Arena 5a verify: second basic within ICD kept 1 stack; now set Q/W 100t CD + Brittle & fire Q to trigger P-A shatter bonus + CD refund
                            h.assertTrue(FrostShatter.stacks(a5a, a5aEnemy) == 1, "A5a: P-A basic respects 60t ICD");
                            FrostShatter.directBrittleFreeze(AbilityRuntime.context(a5a, FirstGroupSkills.node("hanze", 2)), a5aEnemy);
                            var a5Data = PlayerDataProvider.get(a5a);
                            a5Data.setCooldown("g2_hanze_n1", 0);
                            a5aEnemy.setHealth(BASE_HP);
                            SkillSystem.cast(a5a, FirstGroupSkills.node("hanze", 2).slot());
                            a5Data.setCooldown("g2_hanze_n1", 100);
                            a5Data.setCooldown("g2_hanze_n2", 100);

                            // Arena 2: clear Q cooldown and fire Q directly at W wall center
                            a2WallEnemy.setHealth(BASE_HP);
                            PlayerDataProvider.get(a2).setCooldown("g2_hanze_n1", 0);
                            a2.setXRot(0);
                            SkillSystem.cast(a2, FirstGroupSkills.node("hanze", 2).slot());
                        }

                        if (age == 26) {
                            // Arena 3 verify (cast tick 4 + 20t windup): E-A expanded to 6b & hit both a3PreBrittle (shatter + nuke) & a3Expanded (5.4b)
                            h.assertTrue(!IceBarriers.hasWall(a3), "A3: E-A shattered overlapping Frost Wall");
                            near(BASE_HP - a3Expanded.getHealth(), 68.2, 0.3, "A3: Wall-shatter expands E-A radius to 6.0b (hits 5.4b target)");
                            h.assertTrue(FrostShatter.isBrittle(a3, a3Expanded) && PlayerDataProvider.get(a3Expanded).getBuff("g1_root") > 0,
                                    "A3: E-A directly Brittle-freezes enemies");
                            near(BASE_HP - a3PreBrittle.getHealth(), 27.4 + 27.4 + 68.2, 0.4,
                                    "A3: Pre-brittle target suffers Wall Shatter (27.4) + Brittle Shatter (27.4) + E-A (68.2)");
                            h.assertTrue(FrostShatter.isBrittle(a3, a3PreBrittle), "A3: E-A refreshes Brittle after shatter");
                        }

                        if (age == 37) {
                            // Arena 2 verify: Q 3rd shard shattered W wall (wall gone, wall enemy hit 27.4 + 2 Frost -> total 3 stacks -> Freeze!)
                            h.assertTrue(!IceBarriers.hasWall(a2)
                                    && PlayerDataProvider.get(a2).getDirectBuff(IceBarriers.BUFF_WALL) == 0,
                                    "A2: Q 3rd Heavy Shard shatters own Frost Wall");
                            near(BASE_HP - a2WallEnemy.getHealth(), 27.4, 0.3, "A2: Wall shatter blasts 5b enemy for 27.4");
                            h.assertTrue(FrostShatter.isBrittle(a2, a2WallEnemy),
                                    "A2: Wall 1 stack + wall shatter +2 stacks freezes wall enemy into Brittle");

                            // Arena 5a verify: Q hit Brittle enemy with P-A (base 27.4 + PA 11.0 = 38.4) & refunded Q & W CD by 24t!
                            near(BASE_HP - a5aEnemy.getHealth(), 3 * 21.9 + 38.4, 0.4,
                                    "A5a: P-A adds 11.0 Shatter magic damage");
                            h.assertTrue(PlayerDataProvider.get(a5a).getCooldown("g2_hanze_n1") <= 76
                                    && PlayerDataProvider.get(a5a).getCooldown("g2_hanze_n2") <= 76,
                                    "A5a: Shatter refunds Q and W cooldowns by 24t each");

                            // Arena 6: verify recast buff unlocked at 30t (started tick 4 -> tick 34)
                            h.assertTrue(PlayerDataProvider.get(a6).getBuff("g2_hanze_ua_recast") > 0,
                                    "A6: U-A recast unlocks after 30t");

                            // Arena 8: prepare packet capture on tick 25/26, 51/52! (checked at age==26, 52)
                            // Arena 10 verify: Q miss, wind wall, off-center overlapping wall-first, front-of-wall enemy-first!
                            h.assertTrue(FrostShatter.stacks(a10a, t10a) == 2
                                            && countSoundNear(a10aSnd, SoundEvents.GLASS_BREAK, t10a.position(), 3.0) == 0,
                                    "A10a: Shots 0-1 hit (2 stacks), turned-away 3rd shot misses with zero shatter sound");
                            h.assertTrue(FrostShatter.isBrittle(a10b, t10b) && t10b.getHealth() == BASE_HP
                                            && countSoundNear(a10bSnd, SoundEvents.GLASS_BREAK, t10b.position(), 3.0) == 0,
                                    "A10b: Wind wall intercepts Q including heavy 3rd shot with zero shatter sound");
                            var lastQ3Flight = a10cVfx.stream().filter(p -> p.owner() == a10cCaster.getId()
                                    && p.theme() == 6 && p.variant() == 2
                                    && p.kind() == AbilityVfxGeometry.FLIGHT
                                    && Math.round(p.angle()) == IceVfxGeometry.ANGLE_HEAVY_ICICLE)
                                    .reduce((a, b) -> b).orElse(null);
                            h.assertTrue(a10cWallRef[0] && !IceBarriers.hasWall(a10cCaster)
                                            && FrostShatter.isBrittle(a10cCaster, t10cBehind),
                                    "A10c: Off-center Q3 hits closer wall segment BEFORE brittle enemy behind wall; wallRef="
                                            + a10cWallRef[0] + " hasWall=" + IceBarriers.hasWall(a10cCaster)
                                            + " brittle=" + FrostShatter.isBrittle(a10cCaster, t10cBehind)
                                            + " dmg=" + (BASE_HP - t10cBehind.getHealth())
                                            + " qCd=" + PlayerDataProvider.get(a10cCaster).getCooldown("g2_hanze_n1")
                                            + " endZ=" + (lastQ3Flight == null ? -1 : lastQ3Flight.to().z - o10.z)
                                            + " targetZ=" + (t10cBehind.getZ() - o10.z));
                            // Shots 0 and 1 pass through friendly ice wall (2 * 21.9) and shot 2 shatters wall (27.4).
                            near(BASE_HP - t10cBehind.getHealth(), 27.4 + 2 * 21.9, 0.4,
                                    "A10c: Behind-wall brittle target takes shots 0-1 + wall shatter 27.4 (not direct Q3 brittle shatter)");
                            h.assertTrue(lastQ3Flight != null && lastQ3Flight.to().z < o10.z + 5.7,
                                    "A10c: Heavy 3rd icicle stops at real wall contact plane, not wall.center or behind target");
                            logEvent("A10c-WALL-FIRST", a10cCaster, t10cBehind, age,
                                    "endpointZ=" + (lastQ3Flight == null ? -1 : lastQ3Flight.to().z - o10.z)
                                            + " wallIntact=" + IceBarriers.hasWall(a10cCaster)
                                            + " targetBrittle=" + FrostShatter.isBrittle(a10cCaster, t10cBehind)
                                            + " dmg=" + (BASE_HP - t10cBehind.getHealth()));

                            h.assertTrue(IceBarriers.hasWall(a10dCaster) && !FrostShatter.isBrittle(a10dCaster, t10dFront),
                                    "A10d: Front-of-wall brittle enemy wins first contact, wall remains intact");
                            logEvent("A10d-ENEMY-FIRST", a10dCaster, t10dFront, age,
                                    "wallIntact=" + IceBarriers.hasWall(a10dCaster)
                                            + " targetBrittle=" + FrostShatter.isBrittle(a10dCaster, t10dFront)
                                            + " dmg=" + (BASE_HP - t10dFront.getHealth()));

                            // Arena 12t: Keheng slow-time delays E-B arrival clearly beyond normal tick.
                            h.assertTrue(a12NormHitTick[0] > 0 && a12SlowHitTick[0] > a12NormHitTick[0],
                                    "A12t: Keheng slow-time delays E-B flight; norm=" + a12NormHitTick[0] + " slow=" + a12SlowHitTick[0]);
                            logEvent("A12t-SLOWTIME", a12tSlow, t12tSlow, age,
                                    "normHitTick=" + a12NormHitTick[0] + " slowHitTick=" + a12SlowHitTick[0]);
                        }

                        if (age == 18) {
                            a8Vfx.clear();
                        }

                        if (age == 20) {
                            // Arena 8: window [19..20] (after 16t root ended, inside 40t brittle window): torso crack stays, foot cuff GONE!
                            h.assertTrue(PlayerDataProvider.get(a8Stack).getBuff("g1_root") == 0
                                            && FrostShatter.isBrittle(a8, a8Stack)
                                            && hasVfx(a8Vfx, a8Stack.getId(), AbilityVfxGeometry.BURST, IceVfxGeometry.ANGLE_BRITTLE_CRACK)
                                            && !hasVfx(a8Vfx, a8Stack.getId(), AbilityVfxGeometry.SEAL, IceVfxGeometry.ANGLE_ROOT_SHACKLE),
                                    "A8: At tick 20 enemy can move (g1_root=0), foot shackle gone, torso brittle crack persists");
                            PlayerDataProvider.get(a8Direct).setBuff("g1_root", 20);
                            a8Vfx.clear();
                            logEvent("A8-T20", a8, a8Stack, age,
                                    "root=0 brittle=true crackVfx=true rootVfx=false");
                        }

                        if (age == 23) {
                            h.assertTrue(PlayerDataProvider.get(a8Direct).getBuff("g1_root") > 0
                                    && !hasVfx(a8Vfx, a8Direct.getId(), AbilityVfxGeometry.SEAL, IceVfxGeometry.ANGLE_ROOT_SHACKLE),
                                    "A8: A different source's root cannot restore the expired frost cuff");
                        }

                        if (age == 46) {
                            a8Vfx.clear();
                        }

                        if (age == 48) {
                            // Arena 8: window [47..48] (after 44t brittle expired naturally): crack GONE, no P-A refund, no shatter sound!
                            h.assertTrue(!FrostShatter.isBrittle(a8, a8Stack)
                                            && !hasVfx(a8Vfx, a8Stack.getId(), AbilityVfxGeometry.BURST, IceVfxGeometry.ANGLE_BRITTLE_CRACK)
                                            && !hasVfx(a8Vfx, a8Stack.getId(), AbilityVfxGeometry.SEAL, IceVfxGeometry.ANGLE_ROOT_SHACKLE),
                                    "A8: At tick 48 brittle crack expires cleanly with no lingering cuff");
                            h.assertTrue(PlayerDataProvider.get(a8PaExp).getCooldown("g2_hanze_n1") == 100
                                            && PlayerDataProvider.get(a8PaExp).getCooldown("g2_hanze_n2") == 100
                                            && countSoundNear(a8PaSnd, SoundEvents.GLASS_BREAK, a8ExpireTarget.position(), 2.5) == 0,
                                    "A8: Natural brittle expiry triggers zero P-A CD refund and zero shatter sound");
                            logEvent("A8-T48", a8PaExp, a8ExpireTarget, age,
                                    "brittle=false qCd=100 wCd=100 shatterSounds=0");
                        }

                        if (age == 50) {
                            h.assertTrue(ModShieldSystem.value(a5b) > 0f, "A5b: P-B shield remains active before 50 ticks");
                        }

                        if (age == 52) {
                            h.assertTrue(ModShieldSystem.value(a5b) == 0f, "A5b: P-B shield expires after 50 ticks");
                            RimeSkinSkill.tryGrantShield(a5b);
                            h.assertTrue(ModShieldSystem.value(a5b) == 0f, "A5b: The 200t cooldown prevents another shield");
                        }

                        if (age == 56) {
                            // Arena 8: re-stack during 140t immunity -> 25% slow + brittle crack, NO root, NO foot shackle!
                            a8Stack.removeEffect(net.minecraft.world.effect.MobEffects.SLOWNESS);
                            PlayerDataProvider.get(a8Stack).setBuff("g1_root", 0);
                            a8Vfx.clear(); a8Snd.clear();
                            FrostShatter.addStacks(AbilityRuntime.context(a8, FirstGroupSkills.node("hanze", 2)), a8Stack, 3);
                            h.assertTrue(FrostShatter.isBrittle(a8, a8Stack)
                                            && PlayerDataProvider.get(a8Stack).getBuff("g1_root") == 0
                                            && hasVfx(a8Vfx, a8Stack.getId(), AbilityVfxGeometry.BURST, IceVfxGeometry.ANGLE_BRITTLE_CRACK)
                                            && !hasVfx(a8Vfx, a8Stack.getId(), AbilityVfxGeometry.SEAL, IceVfxGeometry.ANGLE_ROOT_SHACKLE)
                                            && countSoundNear(a8Snd, SoundEvents.GLASS_BREAK, a8Stack.position(), 2.5) == 0,
                                    "A8: Immunity re-stack shows brittle crack with NO foot shackle and NO shatter sound");
                            near(speedRatio(a8Stack), 0.75, 0.02, "A8: Immunity re-stack slows 25%");
                            logEvent("A8-IMMUNITY", a8, a8Stack, age, "root=0 slow=25% brittle=true rootVfx=false crackVfx=true");

                            // Arena 9b: the old 50t cooldown has passed, but the new 100t cooldown still suppresses retaliation.
                            ModShieldSystem.grant(a9Pb, "ally_test_shield_2", 25f, 40);
                            DamageCalc.dealSkillDamage(a9AtkA, a9Pb, 15f, DamageCalc.Kind.PHYSICAL, 0);
                            h.assertTrue(FrostShatter.stacks(a9Pb, a9AtkA) == 1,
                                    "A9-PB: New 100t ICD still prevents retaliation at tick 56");
                            // Arena 0: check immunity window re-stack (Brittle + 25% slow, NO root!)
                            a0Freeze.removeEffect(net.minecraft.world.effect.MobEffects.SLOWNESS);
                            PlayerDataProvider.get(a0Freeze).setBuff("g1_root", 0);
                            boolean frozeImm = FrostShatter.addStacks(a0Cast, a0Freeze, 3);
                            h.assertTrue(frozeImm && FrostShatter.isBrittle(a0, a0Freeze)
                                    && PlayerDataProvider.get(a0Freeze).getBuff("g1_root") == 0,
                                    "A0: Repeat 3-stack within 140t immunity grants Brittle without extending root");
                            near(speedRatio(a0Freeze), 0.75, 0.02, "A0: Immunity window turns freeze root into 25% slow");
                        }

                        if (age == 67) {
                            // Arena 6: after U-A pulse 3 (tick 64) made a6Enemy Brittle, recast U-A -> shatters wall + Brittle with 35% overlap decay!
                            h.assertTrue(FrostShatter.isBrittle(a6, a6Enemy), "A6: U-A pulse 3 froze enemy into Brittle");
                            float hpBeforeRecast = a6Enemy.getHealth();
                            SkillSystem.cast(a6, FirstGroupSkills.node("hanze", 6).slot());
                            float recastDmg = hpBeforeRecast - a6Enemy.getHealth();
                            near(recastDmg, 27.4 + 27.4 * 0.35, 0.4,
                                    "A6: U-A recast shatters wall + Brittle enemy with 35% overlap decay");
                            h.assertTrue(!IceBarriers.hasWall(a6) && !FrostShatter.isBrittle(a6, a6Enemy),
                                    "A6: U-A recast consumes both wall and Brittle");

                            // Arena 7: shatter Winter Bastion with E-B lance -> 8b Bastion super shotgun hits a7BastionVictim & clears Bastion!
                            a7.setXRot(0);
                            SkillSystem.cast(a7, FirstGroupSkills.node("hanze", 5).slot());
                        }

                        if (age == 75) {
                            h.assertTrue(!IceBarriers.hasBastion(a7), "A7: E-B shatters Winter Bastion");
                            near(BASE_HP - a7BastionVictim.getHealth(), 61.6, 0.3,
                                    "A7: Bastion collapse hits 8b wide zone for 61.6 & +2 Frost");
                            h.assertTrue(FrostShatter.stacks(a7, a7BastionVictim) == 2,
                                    "A7: Bastion collapse adds +2 Frost");
                        }

                        if (age == 82) {
                            ModShieldSystem.grant(a9Pb, "ally_test_shield_3", 25f, 40);
                            DamageCalc.dealSkillDamage(a9AtkA, a9Pb, 15f, DamageCalc.Kind.PHYSICAL, 0);
                            h.assertTrue(FrostShatter.stacks(a9Pb, a9AtkA) == 1,
                                    "A9-PB: 100t ICD still prevents retaliation at tick 82");
                        }

                        if (age == 102) {
                            ModShieldSystem.grant(a9Pb, "ally_test_shield_4", 25f, 40);
                            DamageCalc.dealSkillDamage(a9AtkA, a9Pb, 15f, DamageCalc.Kind.PHYSICAL, 0);
                            h.assertTrue(FrostShatter.stacks(a9Pb, a9AtkA) == 2,
                                    "A9-PB: After 100t ICD, shielded hit retaliates again (stack=2)");
                        }

                        if (age == 125) {
                            // Arena 0: 120t expiry cleared a0Expire stacks
                            h.assertTrue(FrostShatter.stacks(a0, a0Expire) == 0,
                                    "A0: Frost stacks expire after 120 real ticks");
                        }

                        if (age == 200) {
                            RimeSkinSkill.tryGrantShield(a5b);
                            h.assertTrue(ModShieldSystem.value(a5b) == 0f, "A5b: P-B cannot trigger one tick before 200t cooldown ends");
                        }
                        if (age == 202) {
                            RimeSkinSkill.tryGrantShield(a5b);
                            near(ModShieldSystem.value(a5b), 47.1, 0.2, "A5b: P-B shield works again after 200t cooldown");
                        }

                        if (age == FINISH_TICK) {
                            // Clear lifecycle verification on a7
                            AbilityRuntime.clear(a7);
                            h.assertTrue(!IceBarriers.hasBastion(a7) && !IceBarriers.hasWall(a7)
                                    && FrostShatter.stacks(a7, a7BastionVictim) == 0,
                                    "A7: AbilityRuntime.clear removes all barriers and Frost entries");
                            h.assertTrue(arena.renewCount() >= 8,
                                    "Hanze 165t suite periodically renews chunk tickets; renewCount=" + arena.renewCount());
                            arena.succeed("[MYRIAD-HANZE-SHATTER] PASS: all 8 Brittle Freeze & Ice Barrier Shatter arenas verified");
                        }
                });
            }
        } catch (Throwable failure) {
            arena.failFirst(failure);
            throw failure;
        }
    }

    private Vec3 arena() {
        int i = arenaIndex++;
        int col = i / 8;
        int layer = i % 8;
        return arena.allocateFloor("hanze-arena-" + i, new BlockPos(4 + col * 48, 90 + layer * 18, 4),
                -10, 10, -2, 18, 4);
    }

    private void setBlock(BlockPos pos, BlockState state) {
        arena.setBlock(pos, state);
    }

    private ServerPlayer hero(Vec3 at, String role, Faction faction, boolean addToLevel) {
        return recordingHero(at, role, faction, addToLevel, null, null);
    }

    private ServerPlayer recordingHero(Vec3 at, String role, Faction faction, boolean addToLevel,
            List<AbilityVfxPayload> vfxOut, List<ClientboundSoundPacket> soundOut) {
        ServerPlayer p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        Connection conn = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(conn);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), conn, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (vfxOut != null && packet instanceof ClientboundCustomPayloadPacket custom
                        && custom.payload() instanceof AbilityVfxPayload v) {
                    vfxOut.add(v);
                } else if (soundOut != null && packet instanceof ClientboundSoundPacket s) {
                    soundOut.add(s);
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
        if (soundOut != null) {
            h.getLevel().getServer().getPlayerList().getPlayers().add(p);
        }
        if (addToLevel) {
            h.getLevel().addNewPlayer(p);
        }
        arena.trackActor(p, addToLevel);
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

    private static void basic(ServerPlayer actor, LivingEntity target) {
        if (MagicBullet.isMage(actor)) {
            actor.setYRot(0);
            actor.setXRot(0);
            MagicBullet.tryFire(actor, actor.getMainHandItem());
            return;
        }
        try {
            Field ticker = LivingEntity.class.getDeclaredField("attackStrengthTicker");
            ticker.setAccessible(true);
            ticker.setInt(actor, 200);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        actor.setOnGround(true);
        actor.fallDistance = 0;
        actor.getRandom().setSeed(689L);
        target.damageCooldownTime = 0;
        actor.attack(target);
    }

    private static double speedRatio(LivingEntity e) {
        var attr = e.getAttribute(Attributes.MOVEMENT_SPEED);
        return attr.getValue() / attr.getBaseValue();
    }

    private void near(double actual, double expected, double tolerance, String label) {
        h.assertTrue(Math.abs(actual - expected) <= tolerance,
                label + " expected=" + expected + " actual=" + actual);
    }
    private static boolean hasVfx(List<AbilityVfxPayload> list, int anchorId, int kind, int angle) {
        return list.stream().anyMatch(p -> p.theme() == 6 && p.anchor() == anchorId
                && p.kind() == kind && Math.round(p.angle()) == angle);
    }

    private static int countSoundNear(List<ClientboundSoundPacket> list, net.minecraft.sounds.SoundEvent event,
            Vec3 center, double maxDist) {
        double maxSqr = maxDist * maxDist;
        return (int) list.stream().filter(s -> s.getSound().value() == event
                && center.distanceToSqr(s.getX(), center.y, s.getZ()) <= maxSqr).count();
    }

    private static void logEvent(String tag, ServerPlayer caster, LivingEntity target, int tick, String detail) {
        System.out.printf("[MYRIAD-HANZE-LOG] %s t=%d caster=%s target=%s %s%n",
                tag, tick, caster.getUUID().toString().substring(0, 8),
                target.getUUID().toString().substring(0, 8), detail);
    }
}
