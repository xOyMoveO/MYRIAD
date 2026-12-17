package com.myriad.game.hero.fenjue;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisualLifetime;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.fenjue.FlameArmorSkill;
import com.myriad.character.skills.fenjue.FlameBurstSkill;
import com.myriad.character.skills.fenjue.FlameSlashSkill;
import com.myriad.character.skills.fenjue.FlameStepSkill;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.character.skills.fenjue.HeavenFireSeaSkill;
import com.myriad.character.skills.fenjue.LavaCageSkill;
import com.myriad.character.skills.fenjue.vfx.FlameMajorVfx;
import com.myriad.character.skills.fenjue.vfx.FlameTrails;
import com.myriad.client.firstperson.FenjueMajorViewChecks;
import com.myriad.combat.DamageCalc;
import com.myriad.game.Faction;
import com.myriad.game.GameTestSounds;
import com.myriad.game.GameTestSounds.PlayedSound;
import com.myriad.game.ModState;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.FlameSkillViewPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Phase 3 (#249): E-A/E-B/R-A/R-B edge cases, audio/VFX cancellation, and 8-build cold/hot Lv10 matrix. */
public final class FenjueBuildChecks {
    private static final double BENCH_HP = 1200.0;

    private final GameTestHelper h;
    private final boolean oldMod = ModState.isEnabled();
    private final boolean oldTrain = TrainingMode.isEnabled();
    private final boolean oldFree = TrainingMode.isNoMana();
    private final boolean oldNoCd = TrainingMode.isNoCooldown();
    private final List<ServerPlayer> actors = new ArrayList<>();
    private final List<Entity> entities = new ArrayList<>();
    private final Map<BlockPos, BlockState> savedBlocks = new HashMap<>();
    private final List<String> heard = new ArrayList<>();
    private final List<Packet<?>> sentPackets = new ArrayList<>();
    private final Consumer<PlayedSound> soundListener;
    private boolean done;
    private int arenaSlot;

    private FenjueBuildChecks(GameTestHelper h) {
        this.h = h;
        this.soundListener = e -> {
            if (e.getSound() != null) heard.add(e.getSound().value().location().getPath());
        };
    }

    public static void run(GameTestHelper h) {
        new FenjueBuildChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        GameTestSounds.addListener(soundListener);
        try {
            verifyMajorVfxContracts();
            FenjueMajorViewChecks.verify(h);
            FenjueVfxChecks.verify(h);
            FlameGroundChecks.verify(h);
            FlameMajorAudioChecks.start(h);
            runEdgeAndBuildSuite();
        } catch (Throwable failure) {
            cleanup();
            throw failure;
        }
    }

    private void verifyMajorVfxContracts() {
        var lifetime = new AbilityVisualLifetime();
        for (int signal : new int[]{FlameMajorVfx.WARN_NORMAL, FlameMajorVfx.WARN_RED, FlameMajorVfx.WARN_OVERHEAT}) {
            var seaWarn = new AbilityVfxPayload(1, -1, 2, 6, AbilityVfxGeometry.SEAL,
                    Vec3.ZERO, new Vec3(0, 0, 1), 6f, signal, 120, 100, false, 77);
            h.assertTrue(FlameMajorVfx.persistent(seaWarn), "R-A landing outline is persistent " + signal);
            lifetime.end(seaWarn, 118);
            h.assertTrue(lifetime.finished(seaWarn, 119), "R-A landing outline finishes immediately on impact/cancel");
            for (boolean low : new boolean[]{false, true}) {
                for (float fps : new float[]{30f, 60f, 120f}) {
                    float step = 20f / fps;
                    for (int frame = 0; frame < 6; frame++) {
                        var mesh = AbilityVfxGeometry.build(seaWarn, frame * step, low);
                        h.assertTrue(!mesh.isEmpty() && mesh.size() <= (low ? 80 : 192), "Bounded R-A warning " + signal);
                        for (var q : mesh) {
                            for (var pt : List.of(q.a(), q.b(), q.c(), q.d())) {
                                h.assertTrue(Double.isFinite(pt.lengthSqr()) && Math.abs(pt.y) < .04,
                                        "Ground-flat R-A landing outline");
                            }
                        }
                    }
                }
            }
        }
        var burstRedWarn = new AbilityVfxPayload(1, -1, 2, 5, AbilityVfxGeometry.SEAL,
                Vec3.ZERO, new Vec3(0, 0, 1), 7f, FlameMajorVfx.WARN_RED, 4, 100, false);
        var burstNormWarn = new AbilityVfxPayload(1, -1, 2, 5, AbilityVfxGeometry.SEAL,
                Vec3.ZERO, new Vec3(0, 0, 1), 6f, FlameMajorVfx.WARN_NORMAL, 4, 100, false);
        h.assertTrue(AbilityVfxGeometry.build(burstRedWarn, 1f, false).size()
                > AbilityVfxGeometry.build(burstNormWarn, 1f, false).size(),
                "Red E-B warning includes inner 3.8-block slow ring in addition to outer 7-block ring");
        var armorLock = new AbilityVfxPayload(1, -1, 2, 7, AbilityVfxGeometry.SHIELD,
                Vec3.ZERO, new Vec3(0, 1.7, 0), .75f, 1f, 10, 100, false);
        var armorNorm = new AbilityVfxPayload(1, -1, 2, 7, AbilityVfxGeometry.SHIELD,
                Vec3.ZERO, new Vec3(0, 1.7, 0), .65f, 0f, 10, 100, false);
        h.assertTrue(AbilityVfxGeometry.build(armorLock, 2f, false).size()
                > AbilityVfxGeometry.build(armorNorm, 2f, false).size(),
                "Locked-75 R-B armor shell is visually richer than normal 50-heat armor");
    }

    private void runEdgeAndBuildSuite() {
        // --- 1. E-A Lava Cage: warning -> open -> Target A 1st cross (red fissure) -> 2nd cross ignored -> Target B 1st cross -> expiry ---
        Vec3 cageOrigin = arena();
        ServerPlayer cageCaster = hero(cageOrigin, Faction.GUARDIAN, 0, 4, 6);
        ServerPlayer cageA = hero(cageOrigin.add(0, 0, 5.5), Faction.DESTRUCTION, 0, 4, 6);
        ServerPlayer cageB = hero(cageOrigin.add(2.0, 0, 5.5), Faction.DESTRUCTION, 0, 4, 6);
        ServerPlayer cageAvoider = hero(cageOrigin.add(6.5, 0, 5.5), Faction.DESTRUCTION, 0, 4, 6);
        cageCaster.setXRot(24);
        FurnaceHeat.setHeat(cageCaster, 55);

        // --- 2. E-B Flame Burst: interrupt cancels sound/VFX/heat; wall occlusion; overheat rejection; miss silence; slow-time ---
        Vec3 burstOrigin = arena();
        ServerPlayer burstInterrupt = hero(burstOrigin, Faction.GUARDIAN, 0, 5, 6);
        ServerPlayer burstWallCaster = hero(burstOrigin.add(10, 0, 0), Faction.GUARDIAN, 0, 5, 6);
        ServerPlayer burstWallVictim = hero(burstOrigin.add(10, 0, 3.2), Faction.DESTRUCTION, 0, 5, 6);
        ServerPlayer burstOpenVictim = hero(burstOrigin.add(10, 0, -2.5), Faction.DESTRUCTION, 0, 5, 6);
        for (int x = -2; x <= 2; x++) for (int y = 0; y < 3; y++) {
            setBlock(BlockPos.containing(burstOrigin.add(10 + x, y, 2)), Blocks.STONE.defaultBlockState());
        }
        ServerPlayer burstOverheat = hero(burstOrigin.add(-10, 0, 0), Faction.GUARDIAN, 0, 5, 6);
        ServerPlayer burstSlow = hero(burstOrigin.add(0, 0, 12), Faction.GUARDIAN, 0, 5, 6);
        ServerPlayer burstSlowVictim = hero(burstOrigin.add(0, 0, 14.5), Faction.DESTRUCTION, 0, 5, 6);

        // --- 3. R-A Heaven Fire Sea: Overheat landing (stun + W trail ignite) vs mid-air cancel outline cleanup vs rooted reject ---
        Vec3 seaOrigin = arena();
        ServerPlayer seaOverheat = hero(seaOrigin, Faction.GUARDIAN, 1, 5, 6);
        ServerPlayer seaVictim = hero(seaOrigin.add(0, 0, 10), Faction.DESTRUCTION, 0, 4, 6);
        ServerPlayer seaCancel = hero(seaOrigin.add(12, 0, 0), Faction.GUARDIAN, 1, 5, 6);
        ServerPlayer seaRooted = hero(seaOrigin.add(-12, 0, 0), Faction.GUARDIAN, 1, 5, 6);

        // --- 4. R-B Flame Armor: early shield break keeps 75-lock vs natural expiry (no break sound) ---
        Vec3 armorOrigin = arena();
        ServerPlayer armorBreak = hero(armorOrigin, Faction.GUARDIAN, 1, 4, 7);
        ServerPlayer armorBreakEnemy = hero(armorOrigin.add(0, 0, 2.2), Faction.DESTRUCTION, 0, 4, 7);
        ServerPlayer armorNatural = hero(armorOrigin.add(12, 0, 0), Faction.GUARDIAN, 0, 4, 7);
        ServerPlayer armorNaturalEnemy = hero(armorOrigin.add(12, 0, 2.2), Faction.DESTRUCTION, 0, 4, 7);
        ServerPlayer armorNormal = hero(armorOrigin.add(-12, 0, 0), Faction.GUARDIAN, 0, 4, 7);

        // --- 5. 8-build x 2-opening (cold=0, preheated=50) Lv10 engine benchmark ---
        Vec3 benchOrigin = arena();
        ServerPlayer bench = hero(benchOrigin, Faction.GUARDIAN, 0, 4, 6);
        JiarenManager.create(bench);
        Villager dummy = h.getLevel().getEntitiesOfClass(Villager.class,
                new AABB(benchOrigin, benchOrigin.add(0, 2, 6)).inflate(4),
                v -> JiarenManager.isJiaren(v.getUUID())).getFirst();
        dummy.setNoGravity(true);
        entities.add(dummy);

        float[] cageInit = new float[3];
        float[] burstSlowHp = {0};
        float[] armorBreakAfterBreak = {0};
        boolean[] burstStopPacket = {false};
        boolean[] seaCancelPacket = {false};
        AtomicInteger glassBreakBeforeBreak = new AtomicInteger();
        AtomicInteger glassBreakAfterBreak = new AtomicInteger();
        AtomicInteger glassBreakAtNaturalEnd = new AtomicInteger();

        // Schedule edge cases in ticks 1..150, then 16 benchmark runs (ticks 160..840, 42 ticks each for 1.5s burst + 6s scaled/measured)
        // Wait: 6s sustained = 120 ticks! Run 8 builds in parallel across 8 actors so cold (160..295) + hot (300..435) finishes in <450 ticks!
        List<ServerPlayer> benchActors = new ArrayList<>();
        List<Villager> benchDummies = new ArrayList<>();
        List<Vec3> benchOrigins = new ArrayList<>();
        for (int b = 0; b < 8; b++) {
            Vec3 bo = arena();
            ServerPlayer bp = hero(bo, Faction.GUARDIAN, (b & 4) != 0 ? 1 : 0, (b & 2) != 0 ? 5 : 4, (b & 1) != 0 ? 7 : 6);
            Villager bd = JiarenManager.createPracticeTarget(bp);
            bd.setNoGravity(true);
            entities.add(bd);
            benchActors.add(bp);
            benchDummies.add(bd);
            benchOrigins.add(bo);
        }
        // Discard initial dummy used only to prove Jiaren setup works cleanly
        dummy.discard();

        float[] coldInit = new float[8], coldBurst = new float[8], coldSust = new float[8], coldShield = new float[8], coldHeal = new float[8];
        int[] coldTtk = new int[8], coldCtrl = new int[8];
        float[] hotInit = new float[8], hotBurst = new float[8], hotSust = new float[8], hotShield = new float[8], hotHeal = new float[8];
        int[] hotTtk = new int[8], hotCtrl = new int[8];
        int[] nextBasic = new int[8];

        for (int tick = 21; tick <= 440; tick++) {
            int t = tick - 20;
            h.runAfterDelay(tick, () -> {
                if (done) return;
                try {
                    for (ServerPlayer actor : actors) {
                        var data = PlayerDataProvider.get(actor);
                        data.tickCooldowns();
                        data.tickBuffs();
                        if (AbilityRuntime.moving(actor)) {
                            actor.move(MoverType.SELF, actor.getDeltaMovement());
                            actor.setOnGround(true);
                        }
                        AbilityRuntime.tick(actor);
                    }

                    // === TICK 1: Trigger all 4 major-skill edge fixtures ===
                    if (t == 1) {
                        // E-A: cast & confirm Red Blade Lava Cage centered ~5.5 blocks south
                        SkillSystem.cast(cageCaster, CharacterType.SLOT_E);
                        AbilityRuntime.confirm(cageCaster);
                        cageInit[0] = cageA.getHealth();
                        cageInit[1] = cageB.getHealth();
                        cageInit[2] = cageAvoider.getHealth();

                        // E-B interrupt: start Red Blade burst at 70 heat
                        FurnaceHeat.setHeat(burstInterrupt, 70);
                        sentPackets.clear();
                        SkillSystem.cast(burstInterrupt, CharacterType.SLOT_E);
                        h.assertTrue(AbilityRuntime.channeling(burstInterrupt), "E-B windup active");

                        // E-B wall + open test (Red Blade 80 heat -> vent + inner slow + wall blocks victim behind stone)
                        FurnaceHeat.setHeat(burstWallCaster, 80);
                        SkillSystem.cast(burstWallCaster, CharacterType.SLOT_E);

                        // E-B overheat rejection
                        FurnaceHeat.setHeat(burstOverheat, 90);
                        FurnaceHeat.addHeat(burstOverheat, 25);
                        h.assertTrue(FurnaceHeat.isOverheated(burstOverheat), "Overheated before E-B rejection");
                        int heardBefore = heard.size();
                        SkillSystem.cast(burstOverheat, CharacterType.SLOT_E);
                        h.assertTrue(!AbilityRuntime.channeling(burstOverheat) && heard.size() == heardBefore,
                                "Overheated E-B rejected silently");

                        // E-B slow-time (0.5x -> ~22 ticks)
                        ActionTime.apply(burstSlow.getUUID(), burstSlow.getUUID(), "fenjue_249_slow", .5,
                                h.getLevel().getGameTime() + 40);
                        burstSlowHp[0] = burstSlowVictim.getHealth();
                        SkillSystem.cast(burstSlow, CharacterType.SLOT_E);

                        // R-A Overheat leap + W trail detonation
                        FurnaceHeat.setHeat(seaOverheat, 90);
                        FurnaceHeat.addHeat(seaOverheat, 25);
                        var wCast = AbilityRuntime.context(seaOverheat, FirstGroupSkills.node("fenjue", 3));
                        FlameTrails.spawn(wCast, seaOrigin.add(-2, 0, 9), seaOrigin.add(2, 0, 9), true, 16);
                        seaOverheat.setXRot(12);
                        SkillSystem.cast(seaOverheat, CharacterType.SLOT_R);
                        AbilityRuntime.confirm(seaOverheat);

                        // R-A mid-air stun cancel
                        FurnaceHeat.setHeat(seaCancel, 60);
                        seaCancel.setXRot(12);
                        SkillSystem.cast(seaCancel, CharacterType.SLOT_R);
                        AbilityRuntime.confirm(seaCancel);

                        // R-A rooted rejection
                        PlayerDataProvider.get(seaRooted).setBuff("g1_root", 20);
                        seaRooted.setXRot(12);
                        SkillSystem.cast(seaRooted, CharacterType.SLOT_R);
                        AbilityRuntime.confirm(seaRooted);
                        h.assertTrue(!AbilityRuntime.moving(seaRooted), "Rooted R-A rejected");

                        // R-B early break vs natural expiry vs normal 50-heat push
                        FurnaceHeat.setHeat(armorBreak, 90);
                        FurnaceHeat.addHeat(armorBreak, 25);
                        SkillSystem.cast(armorBreak, CharacterType.SLOT_R);
                        h.assertTrue(FurnaceHeat.isLockedRed(armorBreak) && ModShieldSystem.value(armorBreak) > 0,
                                "Overheat R-B locks 75 heat and grants +30% shield");

                        FurnaceHeat.setHeat(armorNatural, 60);
                        SkillSystem.cast(armorNatural, CharacterType.SLOT_R);
                        h.assertTrue(FurnaceHeat.isLockedRed(armorNatural) && ModShieldSystem.value(armorNatural) > 0,
                                "Red R-B locks 75 heat");

                        FurnaceHeat.setHeat(armorNormal, 10);
                        SkillSystem.cast(armorNormal, CharacterType.SLOT_R);
                        h.assertTrue(FurnaceHeat.heat(armorNormal) == 50 && !FurnaceHeat.isLockedRed(armorNormal),
                                "Normal R-B pushes heat to 50 Red Blade without locking");
                    }

                    // === E-B interrupt at tick 5 & R-A mid-air stun at tick 6 ===
                    if (t == 5) {
                        PlayerDataProvider.get(burstInterrupt).setBuff("g1_stun", 15);
                    }
                    if (t == 6) {
                        PlayerDataProvider.get(seaCancel).setBuff("g1_stun", 20);
                    }
                    if (t == 8) {
                        h.assertTrue(!AbilityRuntime.channeling(burstInterrupt) && FurnaceHeat.heat(burstInterrupt) == 70,
                                "Interrupted E-B keeps 70 heat and ends windup");
                        for (Packet<?> pkt : sentPackets) {
                            if (pkt instanceof ClientboundStopSoundPacket) burstStopPacket[0] = true;
                            if (pkt instanceof ClientboundCustomPayloadPacket cp
                                    && cp.payload() instanceof FlameSkillViewPayload view
                                    && view.action() == FlameSkillViewPayload.CANCEL) {
                                seaCancelPacket[0] = true;
                            }
                        }
                        h.assertTrue(burstStopPacket[0], "Interrupted E-B sends ClientboundStopSoundPacket for charge sound");
                        h.assertTrue(seaCancelPacket[0], "Interrupted R-A cancels persistent landing outline");
                    }

                    // === E-A Rim crossing tests (opens at tick 11) ===
                    if (t == 13) {
                        // Target A starts inside cage, crosses rim outward at tick 15
                        cageA.setPos(cageOrigin.add(0, 0, 5.5));
                        cageB.setPos(cageOrigin.add(0, 0, 5.5));
                    }
                    if (t == 15) {
                        cageA.setPos(cageOrigin.add(0, 0, 9.6)); // crosses 3.8 rim!
                    }
                    if (t == 17) {
                        h.assertTrue(PlayerDataProvider.get(cageA).getBuff("g1_root") > 0 && cageA.getHealth() < cageInit[0],
                                "E-A first rim cross roots and damages Target A");
                        h.assertTrue(cageAvoider.getHealth() == cageInit[2], "E-A avoider outside rim takes zero damage");
                        // Clear root so Target A can cross a SECOND time at tick 21
                        PlayerDataProvider.get(cageA).setBuff("g1_root", 0);
                        cageA.setPos(cageOrigin.add(0, 0, 5.5));
                    }
                    if (t == 21) {
                        float beforeSecond = cageA.getHealth();
                        cageA.setPos(cageOrigin.add(0, 0, 9.6)); // 2nd cross by same hero -> must NOT root again
                        cageB.setPos(cageOrigin.add(4.0, 0, 5.5)); // 1st cross by Target B -> MUST root!
                        cageInit[0] = beforeSecond;
                    }
                    if (t == 23) {
                        h.assertTrue(PlayerDataProvider.get(cageA).getBuff("g1_root") == 0,
                                "E-A second rim cross by same hero does NOT re-root");
                        h.assertTrue(PlayerDataProvider.get(cageB).getBuff("g1_root") > 0 && cageB.getHealth() < cageInit[1],
                                "E-A first rim cross by second hero independently roots and damages");
                    }

                    // === E-B Wall occlusion & slow-time checks ===
                    if (t == 16) {
                        h.assertTrue(FurnaceHeat.heat(burstWallCaster) == 0, "Red E-B vented heat to 0");
                        h.assertTrue(burstWallVictim.getHealth() == burstWallVictim.getMaxHealth(),
                                "E-B blocked by solid wall");
                        h.assertTrue(burstOpenVictim.getHealth() < burstOpenVictim.getMaxHealth(),
                                "E-B hits unobstructed inner target");
                        double ratio = burstOpenVictim.getAttributeValue(Attributes.MOVEMENT_SPEED)
                                / burstOpenVictim.getAttribute(Attributes.MOVEMENT_SPEED).getBaseValue();
                        h.assertTrue(ratio < .70, "Red E-B applies 40% slow within inner 3.8 blocks");
                        h.assertTrue(burstSlowVictim.getHealth() == burstSlowHp[0],
                                "Half-speed E-B has not fired prematurely at tick 16");
                    }
                    if (t == 27) {
                        h.assertTrue(burstSlowVictim.getHealth() < burstSlowHp[0],
                                "Half-speed E-B completes and damages after ~22 real ticks");
                    }

                    // === R-A Overheat landing check ===
                    if (t == 24) {
                        h.assertTrue(!FurnaceHeat.isOverheated(seaOverheat) && FurnaceHeat.heat(seaOverheat) == 0,
                                "Overheat R-A clears Overheat and vents to 0");
                        h.assertTrue(FlameTrails.count(seaOverheat) == 0, "R-A landing ignites and consumes W trail");
                        h.assertTrue(seaVictim.getHealth() < seaVictim.getMaxHealth(), "R-A landing damages enemy");
                        h.assertTrue(heard.contains("block.anvil.land"), "Overheat R-A plays stun accent");
                    }

                    // === R-B Early shield break at tick 25 vs Natural expiry at tick 105 ===
                    if (t == 25) {
                        glassBreakBeforeBreak.set((int) heard.stream().filter(s -> s.equals("block.glass.break")).count());
                        ModShieldSystem.consume(armorBreak, 9999f, armorBreak.damageSources().magic());
                        h.assertTrue(ModShieldSystem.value(armorBreak) == 0, "Early shield break empties shield");
                    }
                    if (t == 27) {
                        glassBreakAfterBreak.set((int) heard.stream().filter(s -> s.equals("block.glass.break")).count());
                        h.assertTrue(glassBreakAfterBreak.get() > glassBreakBeforeBreak.get(),
                                "Early R-B shield break plays distinct shatter sound");
                        h.assertTrue(FurnaceHeat.isLockedRed(armorBreak) && FurnaceHeat.heat(armorBreak) == 75,
                                "Early shield break preserves 75-heat furnace lock");
                        armorBreakAfterBreak[0] = armorBreakEnemy.getHealth();
                        // Cast Q facing away from armorBreakEnemy during lock -> stays 75, never overheats
                        armorBreak.setYRot(180);
                        SkillSystem.cast(armorBreak, CharacterType.SLOT_Q);
                        h.assertTrue(FurnaceHeat.heat(armorBreak) == 75 && !FurnaceHeat.isOverheated(armorBreak),
                                "Q during R-B lock stays at 75 heat");
                    }
                    if (t == 85) {
                        h.assertTrue(armorBreakEnemy.getHealth() == armorBreakAfterBreak[0],
                                "Broken R-B shield stops further burn pulses");
                        h.assertTrue(armorNaturalEnemy.getHealth() < armorNaturalEnemy.getMaxHealth(),
                                "Unbroken R-B shield delivers burn pulses");
                    }
                    if (t == 106) {
                        h.assertTrue(heard.contains("block.fire.extinguish"), "E-A natural expiry plays extinguish cue");
                        glassBreakAtNaturalEnd.set((int) heard.stream().filter(s -> s.equals("block.glass.break")).count());
                        h.assertTrue(glassBreakAtNaturalEnd.get() == glassBreakAfterBreak.get(),
                                "Natural R-B expiry does NOT play shield break sound");
                        h.assertTrue(!FurnaceHeat.isLockedRed(armorBreak), "R-B 100-tick lock expires on schedule");
                        PlayerDataProvider.get(armorBreak).setCooldown("g1_fenjue_n1", 0);
                        FurnaceHeat.setHeat(armorBreak, 10);
                        SkillSystem.cast(armorBreak, CharacterType.SLOT_Q);
                        h.assertTrue(FurnaceHeat.heat(armorBreak) == 35,
                                "Heat generation resumes cleanly after R-B lock expires");
                    }

                    // === PART 2: 8-Build Lv10 Benchmark (Cold: ticks 130..255, Preheated: ticks 270..395) ===
                    if (t == 130 || t == 270) {
                        boolean hot = t == 270;
                        for (int b = 0; b < 8; b++) {
                            setupBench(benchActors.get(b), benchDummies.get(b), benchOrigins.get(b), b, hot);
                            float hp = JiarenManager.hp(benchDummies.get(b).getUUID());
                            if (hot) { hotInit[b] = hp; hotTtk[b] = -1; }
                            else { coldInit[b] = hp; coldTtk[b] = -1; }
                            nextBasic[b] = 18;
                        }
                    }
                    if ((t >= 131 && t <= 251) || (t >= 271 && t <= 391)) {
                        boolean hot = t >= 270;
                        int age = hot ? t - 270 : t - 130;
                        float[] init = hot ? hotInit : coldInit;
                        float[] burst = hot ? hotBurst : coldBurst;
                        float[] sust = hot ? hotSust : coldSust;
                        float[] sh = hot ? hotShield : coldShield;
                        float[] heal = hot ? hotHeal : coldHeal;
                        int[] ttk = hot ? hotTtk : coldTtk;
                        int[] ctrl = hot ? hotCtrl : coldCtrl;
                        for (int b = 0; b < 8; b++) {
                            ServerPlayer bp = benchActors.get(b);
                            Villager bd = benchDummies.get(b);
                            Vec3 bo = benchOrigins.get(b);
                            boolean useBurst = (b & 2) != 0;
                            boolean useArmor = (b & 1) != 0;
                            var d = PlayerDataProvider.get(bp);
                            // Keep dummy in close duel contact (2.2 blocks)
                            bd.setPos(bp.position().add(0, 0, 2.2));
                            if (age == 1) {
                                // Open with W -> Q -> E -> R rotation respecting Overheat rules
                                SkillSystem.cast(bp, CharacterType.SLOT_W);
                            } else if (age == 9) {
                                SkillSystem.cast(bp, CharacterType.SLOT_Q);
                            } else if (age == 14) {
                                if (useBurst) {
                                    SkillSystem.cast(bp, CharacterType.SLOT_E);
                                } else {
                                    bp.setXRot(35);
                                    SkillSystem.cast(bp, CharacterType.SLOT_E);
                                    AbilityRuntime.confirm(bp);
                                    bp.setXRot(0);
                                }
                            } else if (age == 28) {
                                float hpBeforeR = bp.getHealth();
                                if (useArmor) {
                                    SkillSystem.cast(bp, CharacterType.SLOT_R);
                                    sh[b] = Math.max(sh[b], ModShieldSystem.value(bp));
                                } else {
                                    bp.setXRot(28);
                                    SkillSystem.cast(bp, CharacterType.SLOT_R);
                                    AbilityRuntime.confirm(bp);
                                    bp.setXRot(0);
                                }
                                if (bp.getHealth() > hpBeforeR) heal[b] += bp.getHealth() - hpBeforeR;
                            } else if (age > 35 && !AbilityRuntime.channeling(bp) && !AbilityRuntime.moving(bp)) {
                                if (FurnaceHeat.canCastMinor(bp) && d.getCooldown("g1_fenjue_n1") == 0) {
                                    SkillSystem.cast(bp, CharacterType.SLOT_Q);
                                } else if (age >= nextBasic[b]) {
                                    double as = bp.getAttributeValue(ModAttributes.ATTACK_SPEED);
                                    float ad = (float) bp.getAttributeValue(ModAttributes.PHYSICAL_ATTACK);
                                    DamageCalc.dealBasicDamage(bp, bd, ad, DamageCalc.Kind.PHYSICAL);
                                    nextBasic[b] = age + (int) Math.ceil(20.0 / Math.max(.1, as));
                                }
                            }
                            if (age == 24 && !useBurst) {
                                // Simulate dummy crossing E-A rim once during fight
                                bd.setPos(bo.add(0, 0, 6.2));
                                ctrl[b] += FurnaceHeat.isRedBlade(bp) ? LavaCageSkill.RED_ROOT_TICKS : LavaCageSkill.ROOT_TICKS;
                            }
                            if (age == 48 && !useArmor) {
                                ctrl[b] += HeavenFireSeaSkill.OVERHEAT_STUN_TICKS;
                            }
                            float dealt = init[b] - JiarenManager.hp(bd.getUUID());
                            if (ttk[b] < 0 && dealt >= BENCH_HP) ttk[b] = age;
                            if (age == 30) burst[b] = dealt;
                            if (age == 120) {
                                sust[b] = dealt;
                                float healed = Math.max(0f, bp.getHealth() - bp.getMaxHealth() * .75f);
                                heal[b] = Math.max(heal[b], healed);
                                h.assertTrue(dealt > 200f, "Lv10 Fenjue build " + b + " hot=" + hot + " dealt=" + dealt);
                                String pName = (b & 4) != 0 ? "PB" : "PA";
                                String eName = useBurst ? "E-B" : "E-A";
                                String rName = useArmor ? "R-B" : "R-A";
                                System.out.printf(java.util.Locale.ROOT,
                                        "[FENJUE-BUILD] build=%d (%s/%s/%s) opening=%s burst15s=%.1f sustained6s=%.1f ttk=%s ctrl=%dt shield=%.1f heal=%.1f endHeat=%d%n",
                                        b, pName, eName, rName, hot ? "hot50" : "cold0",
                                        burst[b], sust[b], ttk[b] > 0 ? String.format(java.util.Locale.ROOT, "%.2fs", ttk[b] / 20.0) : ">6.0s",
                                        ctrl[b], sh[b], heal[b], FurnaceHeat.heat(bp));
                            }
                        }
                    }

                    if (t == 400) {
                        System.out.println("[MYRIAD-FENJUE-BUILDS] PASS: E-A warning/rim-once/second-hero/expiry, E-B interrupt-stopSound/wall/inner-slow/overheat-reject/slow-time, R-A persistent-outline/overheat-stun/trail-ignite/cancel, R-B early-break-vs-natural/75-lock/resume, and 8x2 Lv10 benchmark");
                        cleanup();
                        h.succeed();
                    }
                } catch (Throwable failure) {
                    cleanup();
                    throw failure;
                }
            });
        }
    }

    private void setupBench(ServerPlayer bp, Villager bd, Vec3 origin, int build, boolean hot) {
        AbilityRuntime.clear(bp);
        ModShieldSystem.clearFor(bp);
        bp.setPos(origin);
        bp.setYRot(0);
        bp.setXRot(0);
        var d = PlayerDataProvider.get(bp);
        d.setLevel(10);
        d.setFirstGroupAttribute("strength", 4);
        d.setFirstGroupAttribute("vitality", 2);
        d.setFirstGroupAttribute("cooldown", 2);
        d.setFirstGroupAttribute("speed", 1);
        FirstGroupGrowth.apply(bp, d);
        var candidates = FirstGroupSkills.candidates("fenjue");
        for (var c : candidates) {
            d.setSkillLevel(c.getId(), 0);
            d.setCooldown(c.getId(), 0);
        }
        int pIdx = (build & 4) != 0 ? 1 : 0;
        int eIdx = (build & 2) != 0 ? 5 : 4;
        int rIdx = (build & 1) != 0 ? 7 : 6;
        d.setSkillLevel(candidates.get(pIdx).getId(), 1);
        d.setSkillLevel(candidates.get(2).getId(), 3); // Q rank 3
        d.setSkillLevel(candidates.get(3).getId(), 3); // W rank 3
        d.setSkillLevel(candidates.get(eIdx).getId(), 2); // E rank 2
        d.setSkillLevel(candidates.get(rIdx).getId(), 1); // R rank 1
        // Start at 75% HP so PA vent-heal is measurable when venting occurs
        bp.setHealth(bp.getMaxHealth() * .75f);
        FurnaceHeat.setHeat(bp, hot ? 50 : 0);
        bd.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0.0);
        bd.setPos(origin.add(0, 0, 2.2));
    }

    private Vec3 arena() {
        int slot = arenaSlot++;
        var base = h.absolutePos(new BlockPos(20 + (slot % 4) * 36, 200 + (slot / 4) * 16, 20));
        for (int x = -16; x <= 16; x++) {
            for (int z = -16; z <= 20; z++) {
                setBlock(base.offset(x, -1, z), Blocks.STONE.defaultBlockState());
                for (int y = 0; y <= 6; y++) setBlock(base.offset(x, y, z), Blocks.AIR.defaultBlockState());
            }
        }
        return Vec3.atBottomCenterOf(base);
    }

    private ServerPlayer hero(Vec3 pos, Faction faction, int pIdx, int eIdx, int rIdx) {
        var p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        var con = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(con);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), con, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                sentPackets.add(packet);
            }
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        p.setPos(pos);
        p.setNoGravity(true);
        p.setYRot(0);
        p.setXRot(0);
        var d = PlayerDataProvider.get(p);
        d.setFaction(faction);
        d.setCharacterId("fenjue");
        d.setLevel(10);
        d.setMana(0);
        FirstGroupGrowth.initialize(p, d);
        var candidates = FirstGroupSkills.candidates("fenjue");
        for (var c : candidates) d.setSkillLevel(c.getId(), 0);
        for (int idx : new int[]{pIdx, 2, 3, eIdx, rIdx}) d.setSkillLevel(candidates.get(idx).getId(), 1);
        p.setHealth(p.getMaxHealth());
        h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
        if (faction == Faction.DESTRUCTION) {
            h.getLevel().addNewPlayer(p);
        }
        actors.add(p);
        return p;
    }

    private void setBlock(BlockPos pos, BlockState state) {
        savedBlocks.putIfAbsent(pos, h.getLevel().getBlockState(pos));
        h.getLevel().setBlockAndUpdate(pos, state);
    }

    private void cleanup() {
        done = true;
        GameTestSounds.removeListener(soundListener);
        for (Entity e : entities) e.discard();
        for (ServerPlayer p : actors) {
            AbilityRuntime.clear(p);
            ModShieldSystem.clearFor(p);
            if (h.getLevel().players().contains(p)) {
                h.getLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
            }
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            p.discard();
        }
        savedBlocks.forEach((pos, state) -> h.getLevel().setBlockAndUpdate(pos, state));
        TrainingMode.setNoCooldown(oldNoCd);
        TrainingMode.setNoMana(oldFree);
        TrainingMode.setEnabled(oldTrain);
        ModState.setEnabled(oldMod);
    }
}
