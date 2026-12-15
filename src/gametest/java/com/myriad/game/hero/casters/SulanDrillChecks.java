package com.myriad.game.hero.casters;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.sulan.SulanDrill;
import com.myriad.character.skills.sulan.WindEyes;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import com.myriad.registry.ModItems;
import io.netty.channel.embedded.EmbeddedChannel;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Issue #241 checks for Sulan training-ground drills: preset fixtures vs real cast starts, geometry,
 * reversible wall/elevation blocks, real volley arrows, interrupt cadence, and residue-free cleanup.
 */
public final class SulanDrillChecks {
    private static final float BASE_HP = 10000f;
    private static final int START_DELAY = 25;
    private static final int FINAL_AGE = 122;
    private static final String PREFIX = "message.myriad.sulan_drill.";

    private final GameTestHelper h;
    private final boolean prevMod = ModState.isEnabled();
    private final boolean prevTraining = TrainingMode.isEnabled();
    private final boolean prevNoMana = TrainingMode.isNoMana();
    private final boolean prevNoCooldown = TrainingMode.isNoCooldown();
    private final List<ServerPlayer> actors = new ArrayList<>();
    private final Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
    private final Map<UUID, List<Component>> chat = new HashMap<>();
    private final List<ChunkPos> arenaChunks = new ArrayList<>();
    private final List<Vec3> preparedArenas = new ArrayList<>();
    private int preparedArenaIndex;
    private int arenaIndex;
    private boolean done;

    private ServerPlayer strafeActor, volleyActor, interruptActor;
    private Vec3 strafeOrigin, volleyOrigin, interruptOrigin;
    private UUID strafeDummyId, volleyDummyId;
    private boolean strafeChecked, strafeCleared, volleyArrowSeen, volleyCleared;
    private boolean interruptWarnSeen, interruptRootWarnSeen, interruptStunSeen, interruptRootSeen, interruptCleared;

    private SulanDrillChecks(GameTestHelper h) {
        this.h = h;
    }

    public static void verify(GameTestHelper h) {
        new SulanDrillChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        try {
            verifyLangCatalog();
            for (int i = 0; i < 10; i++) preparedArenas.add(arena());
            h.runAfterDelay(START_DELAY - 2, () -> {
                if (done) return;
                try {
                    verifyStaticFixtures();
                } catch (Throwable failure) {
                    cleanup();
                    throw failure;
                }
            });
            h.runAfterDelay(START_DELAY, () -> {
                if (done) return;
                try {
                    setupTimedScenarios();
                } catch (Throwable failure) {
                    cleanup();
                    throw failure;
                }
            });
            for (int tick = 1; tick <= FINAL_AGE; tick++) {
                int age = tick;
                h.runAfterDelay(START_DELAY + tick, () -> step(age));
            }
        } catch (Throwable failure) {
            cleanup();
            throw failure;
        }
    }

    private void verifyLangCatalog() {
        try (var zhStream = getClass().getResourceAsStream("/assets/myriad/lang/zh_cn.json");
             var enStream = getClass().getResourceAsStream("/assets/myriad/lang/en_us.json")) {
            h.assertTrue(zhStream != null && enStream != null, "Both lang files are on the classpath");
            JsonObject zh = JsonParser.parseReader(new InputStreamReader(zhStream, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject en = JsonParser.parseReader(new InputStreamReader(enStream, StandardCharsets.UTF_8)).getAsJsonObject();
            h.assertTrue("[预置夹具]".equals(zh.get(PREFIX + "tag.fixture").getAsString())
                            && "[Preset Fixture]".equals(en.get(PREFIX + "tag.fixture").getAsString()),
                    "Fixture tag is localized and exact in both languages");
            h.assertTrue("[真实起手]".equals(zh.get(PREFIX + "tag.real").getAsString())
                            && "[Real Cast Start]".equals(en.get(PREFIX + "tag.real").getAsString()),
                    "Real cast tag is localized and exact in both languages");
            Set<String> zhKeys = new HashSet<>();
            for (String key : zh.keySet()) if (key.startsWith(PREFIX)) zhKeys.add(key);
            Set<String> enKeys = new HashSet<>();
            for (String key : en.keySet()) if (key.startsWith(PREFIX)) enKeys.add(key);
            h.assertTrue(zhKeys.equals(enKeys), "Sulan drill lang keys match in both files: zh=" + zhKeys + " en=" + enKeys);
            String[] required = {
                    "tag.fixture", "tag.real", "triangle", "pair", "overlap", "wall", "elevation",
                    "strafe", "volley", "interrupt", "interrupt.warn", "control.stun", "control.root",
                    "real", "clear", "timeout", "spawn_failed"
            };
            for (String suffix : required) {
                String key = PREFIX + suffix;
                h.assertTrue(zh.has(key) && en.has(key), "Missing Sulan drill lang key: " + key);
                h.assertTrue(placeholders(zh.get(key).getAsString()) == placeholders(en.get(key).getAsString()),
                        "Placeholder count matches in both languages for " + key);
            }
        } catch (java.io.IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static int placeholders(String text) {
        int count = 0, index = 0;
        while ((index = text.indexOf("%s", index)) >= 0) {
            count++;
            index += 2;
        }
        return count;
    }

    private void verifyStaticFixtures() {
        verifyTriangle();
        verifyPair();
        verifyOverlap();
        verifyWall();
        verifyElevation();
        verifyReal();
    }

    private void verifyTriangle() {
        Vec3 origin = nextArena();
        ServerPlayer p = hero(origin);
        h.assertTrue(SulanDrill.start(p, "triangle", 0) == 1, "triangle drill starts");
        List<WindEyes.Eye> eyes = sortedEyes(p);
        h.assertTrue(eyes.size() == 3, "triangle spawns 3 Wind Eyes: " + eyes.size());
        Vec3 forward = forwardOf(p);
        Vec3 left = leftOf(forward);
        assertEyeAt(eyes.get(0), origin.add(forward.scale(6)), "triangle eye forward 6");
        assertEyeAt(eyes.get(1), origin.add(forward.scale(9)).add(left.scale(6)), "triangle corner eye forward 9 + left 6");
        assertEyeAt(eyes.get(2), origin.add(left.scale(9)), "triangle eye left 9");
        h.assertTrue(countOwnedDummies(p, origin) == 2, "triangle spawns 2 practice dummies");
        assertLast(p, "triangle", true);
        assertMessage(p, PREFIX + "triangle", PREFIX + "tag.fixture", "triangle preset tag");
        SulanDrill.clear(p);
        assertCleared(p, origin, "triangle clear");
    }

    private void verifyPair() {
        Vec3 origin = nextArena();
        ServerPlayer p = hero(origin);
        h.assertTrue(SulanDrill.start(p, "pair", 0) == 1, "pair drill starts");
        List<WindEyes.Eye> eyes = sortedEyes(p);
        h.assertTrue(eyes.size() == 2, "pair spawns 2 Wind Eyes: " + eyes.size());
        Vec3 forward = forwardOf(p);
        Vec3 right = rightOf(forward);
        assertEyeAt(eyes.get(0), origin.add(forward.scale(6)).add(right.scale(2.5)), "pair right eye");
        assertEyeAt(eyes.get(1), origin.add(forward.scale(6)).add(right.scale(-2.5)), "pair left eye");
        h.assertTrue(countOwnedDummies(p, origin) == 1, "pair spawns 1 practice dummy");
        assertLast(p, "pair", true);
        assertMessage(p, PREFIX + "pair", PREFIX + "tag.fixture", "pair preset tag");
        SulanDrill.clear(p);
        assertCleared(p, origin, "pair clear");
    }

    private void verifyOverlap() {
        Vec3 origin = nextArena();
        ServerPlayer p = hero(origin);
        h.assertTrue(SulanDrill.start(p, "overlap", 0) == 1, "overlap drill starts");
        List<WindEyes.Eye> eyes = sortedEyes(p);
        h.assertTrue(eyes.size() == 3, "overlap spawns 3 Wind Eyes: " + eyes.size());
        Vec3 forward = forwardOf(p);
        Vec3 right = rightOf(forward);
        assertEyeAt(eyes.get(0), origin.add(forward.scale(6)), "overlap base eye");
        assertEyeAt(eyes.get(1), origin.add(forward.scale(6)).add(right.scale(0.6)), "overlap close eye");
        assertEyeAt(eyes.get(2), origin.add(forward.scale(10)), "overlap far eye");
        h.assertTrue(countOwnedDummies(p, origin) == 1, "overlap spawns 1 practice dummy");
        assertLast(p, "overlap", true);
        assertMessage(p, PREFIX + "overlap", PREFIX + "tag.fixture", "overlap preset tag");
        SulanDrill.clear(p);
        assertCleared(p, origin, "overlap clear");
    }

    private void verifyWall() {
        Vec3 origin = nextArena();
        ServerPlayer p = hero(origin);
        BlockPos base = BlockPos.containing(origin);
        h.getLevel().setBlockAndUpdate(base.offset(2, 0, 4), Blocks.DIRT.defaultBlockState());
        Map<BlockPos, BlockState> baseline = snapshot(base);
        h.assertTrue(SulanDrill.start(p, "wall", SulanDrill.DEFAULT_WALL_HEIGHT) == 1, "wall drill starts");
        h.assertTrue(h.getLevel().getBlockState(base.offset(0, 0, 4)).is(Blocks.STONE),
                "wall cross block at forward 4 layer 0");
        h.assertTrue(h.getLevel().getBlockState(base.offset(0, 1, 4)).is(Blocks.STONE),
                "default wall height 2 fills layer 1");
        h.assertTrue(h.getLevel().getBlockState(base.offset(0, 2, 4)).isAir(),
                "default wall height 2 stops before layer 2");
        h.assertTrue(h.getLevel().getBlockState(base.offset(-3, 0, 5)).is(Blocks.STONE),
                "wall side block at right 3 forward 5");
        h.assertTrue(h.getLevel().getBlockState(base.offset(-3, 1, 8)).is(Blocks.STONE),
                "wall side arm reaches forward 8");
        h.assertTrue(h.getLevel().getBlockState(base.offset(2, 0, 4)).is(Blocks.DIRT),
                "wall never overwrites non-air blocks");
        h.assertTrue(SulanDrill.temporaryBlockCount(p) == 21,
                "wall records only air placements: " + SulanDrill.temporaryBlockCount(p));
        List<Villager> wallDummies = ownedDummies(p, origin);
        h.assertTrue(wallDummies.size() == 1, "wall spawns 1 practice dummy: count=" + wallDummies.size()
                + " tracked=" + SulanDrill.trackedDummyCount(p));
        Vec3 forward = forwardOf(p);
        Vec3 right = rightOf(forward);
        assertDummyNear(ownedDummy(p, origin), origin.add(forward.scale(5)), "wall dummy behind cross wall");
        List<WindEyes.Eye> eyes = sortedEyes(p);
        h.assertTrue(eyes.size() == 1, "wall spawns 1 optional eye: " + eyes.size());
        assertEyeAt(eyes.getFirst(), origin.add(forward.scale(6)).add(right.scale(4)), "wall eye beside corner");
        assertLast(p, "wall", true);
        assertMessage(p, PREFIX + "wall", PREFIX + "tag.fixture", "wall preset tag");
        assertIntArg(p, PREFIX + "wall", SulanDrill.DEFAULT_WALL_HEIGHT, "wall height parameter");
        SulanDrill.clear(p);
        assertRestored(baseline, "wall clear restores every modified block");
        assertCleared(p, origin, "wall clear");
        h.assertTrue(SulanDrill.start(p, "wall", SulanDrill.DEFAULT_WALL_HEIGHT) == 1,
                "wall restarts for the AbilityRuntime.clear hook");
        h.assertTrue(SulanDrill.temporaryBlockCount(p) > 0 && SulanDrill.isActive(p),
                "wall restart places blocks and activates a session");
        AbilityRuntime.clear(p);
        assertRestored(baseline, "AbilityRuntime.clear restores every modified block");
        assertCleared(p, origin, "AbilityRuntime.clear drill hook");
    }

    private void verifyElevation() {
        Vec3 origin = nextArena();
        ServerPlayer p = hero(origin);
        BlockPos base = BlockPos.containing(origin);
        Map<BlockPos, BlockState> baseline = snapshot(base);
        h.assertTrue(SulanDrill.start(p, "elevation", SulanDrill.DEFAULT_ELEVATION) == 1, "elevation drill starts");
        h.assertTrue(h.getLevel().getBlockState(base.offset(0, 0, 6)).is(Blocks.STONE),
                "elevation platform layer 0");
        h.assertTrue(h.getLevel().getBlockState(base.offset(0, 1, 6)).is(Blocks.STONE),
                "elevation platform layer 1");
        h.assertTrue(h.getLevel().getBlockState(base.offset(0, 2, 6)).isAir(),
                "elevation top surface at deltaY 2");
        h.assertTrue(h.getLevel().getBlockState(base.offset(0, 0, 3)).is(Blocks.STONE),
                "elevation front step layer 0");
        h.assertTrue(h.getLevel().getBlockState(base.offset(0, 1, 3)).isAir(),
                "elevation front step is one block lower");
        h.assertTrue(SulanDrill.temporaryBlockCount(p) == 55,
                "elevation records platform + step: " + SulanDrill.temporaryBlockCount(p));
        Vec3 forward = forwardOf(p);
        Vec3 right = rightOf(forward);
        assertDummyNear(ownedDummy(p, origin),
                origin.add(forward.scale(6)).add(right.scale(1)).add(0, 2, 0), "elevation dummy on platform");
        List<WindEyes.Eye> eyes = sortedEyes(p);
        h.assertTrue(eyes.size() == 1, "elevation spawns 1 eye: " + eyes.size());
        assertEyeAt(eyes.getFirst(), origin.add(forward.scale(6)).add(right.scale(-1)).add(0, 2, 0),
                "elevation eye on platform");
        assertLast(p, "elevation", true);
        assertMessage(p, PREFIX + "elevation", PREFIX + "tag.fixture", "elevation preset tag");
        assertIntArg(p, PREFIX + "elevation", SulanDrill.DEFAULT_ELEVATION, "elevation deltaY parameter");
        SulanDrill.clear(p);
        assertRestored(baseline, "elevation clear restores every modified block");
        assertCleared(p, origin, "elevation clear");

        Vec3 pitOrigin = nextArena();
        ServerPlayer pit = hero(pitOrigin);
        BlockPos pitBase = BlockPos.containing(pitOrigin);
        Map<BlockPos, BlockState> pitBaseline = snapshot(pitBase);
        h.assertTrue(SulanDrill.start(pit, "elevation", -2) == 1, "negative elevation drill starts");
        h.assertTrue(h.getLevel().getBlockState(pitBase.offset(0, -1, 6)).isAir(),
                "negative elevation carves layer -1");
        h.assertTrue(h.getLevel().getBlockState(pitBase.offset(0, -2, 6)).isAir(),
                "negative elevation carves layer -2");
        h.assertTrue(h.getLevel().getBlockState(pitBase.offset(0, -3, 6)).is(Blocks.STONE),
                "negative elevation floors the pit at layer -3");
        h.assertTrue(SulanDrill.temporaryBlockCount(pit) == 50,
                "negative elevation records carved + floor blocks: " + SulanDrill.temporaryBlockCount(pit));
        Vec3 pitForward = forwardOf(pit);
        Vec3 pitRight = rightOf(pitForward);
        assertDummyNear(ownedDummy(pit, pitOrigin),
                pitOrigin.add(pitForward.scale(6)).add(pitRight.scale(1)).add(0, -2, 0), "negative elevation dummy in pit");
        List<WindEyes.Eye> pitEyes = sortedEyes(pit);
        h.assertTrue(pitEyes.size() == 1, "negative elevation spawns 1 eye: " + pitEyes.size());
        assertEyeAt(pitEyes.getFirst(),
                pitOrigin.add(pitForward.scale(6)).add(pitRight.scale(-1)).add(0, -2, 0), "negative elevation eye in pit");
        assertMessage(pit, PREFIX + "elevation", PREFIX + "tag.fixture", "negative elevation preset tag");
        assertIntArg(pit, PREFIX + "elevation", -2, "negative elevation deltaY parameter");
        SulanDrill.clear(pit);
        assertRestored(pitBaseline, "negative elevation clear restores every modified block");
        assertCleared(pit, pitOrigin, "negative elevation clear");
    }

    private void verifyReal() {
        Vec3 origin = nextArena();
        ServerPlayer p = hero(origin);
        BlockPos base = BlockPos.containing(origin);
        Map<BlockPos, BlockState> baseline = snapshot(base);
        h.assertTrue(SulanDrill.start(p, "wall", SulanDrill.DEFAULT_WALL_HEIGHT) == 1, "wall prelude starts");
        h.assertTrue(SulanDrill.temporaryBlockCount(p) > 0 && WindEyes.count(p) == 1,
                "wall prelude creates temporary blocks and a preset eye");
        Vec3 forward = forwardOf(p);
        Vec3 right = rightOf(forward);
        WindEyes.spawnAt(p, origin.add(forward.scale(3)));
        h.assertTrue(WindEyes.count(p) >= 2, "prelude carries preset and pre-existing eyes");
        h.assertTrue(SulanDrill.start(p, "real", 0) == 1, "real cast drill starts");
        h.assertTrue(WindEyes.count(p) == 0, "real cast drill clears every preset/existing eye");
        h.assertTrue(SulanDrill.temporaryBlockCount(p) == 0, "real cast drill clears previous temporary blocks");
        assertRestored(baseline, "real cast drill restores previous wall blocks");
        List<Villager> dummies = ownedDummies(p, origin);
        h.assertTrue(dummies.size() == 3, "real drill spawns 3 dummies: " + dummies.size());
        h.assertTrue(countFriendlyDummies(p, origin) == 1, "real drill spawns 1 friendly dummy");
        h.assertTrue(countFriendlyDummies(p, origin) == 1 && dummies.stream()
                        .filter(v -> !JiarenManager.isFriendlyDummy(p, v)).count() == 2,
                "real drill spawns 2 enemy dummies");
        h.assertTrue(dummies.stream().anyMatch(v -> JiarenManager.isFriendlyDummy(p, v)
                        && v.position().distanceTo(origin.add(forward.scale(8))) < 0.5),
                "friendly dummy at forward 8");
        long enemyAt6 = dummies.stream().filter(v -> !JiarenManager.isFriendlyDummy(p, v)
                && (v.position().distanceTo(origin.add(forward.scale(6)).add(right.scale(2.5))) < 0.5
                || v.position().distanceTo(origin.add(forward.scale(6)).add(right.scale(-2.5))) < 0.5)).count();
        h.assertTrue(enemyAt6 == 2, "enemy dummies at forward 6 +/- right 2.5: " + enemyAt6);
        assertLast(p, "real", false);
        assertMessage(p, PREFIX + "real", PREFIX + "tag.real", "real cast tag");
        SulanDrill.clear(p);
        assertCleared(p, origin, "real clear");
    }

    private void setupTimedScenarios() {
        strafeOrigin = nextArena();
        strafeActor = hero(strafeOrigin);
        h.assertTrue(SulanDrill.start(strafeActor, "strafe", 0) == 1, "strafe drill starts");
        h.assertTrue(WindEyes.count(strafeActor) == 0 && countOwnedDummies(strafeActor, strafeOrigin) == 1,
                "strafe spawns one dummy with zero preset eyes");
        assertLast(strafeActor, "strafe", false);
        assertMessage(strafeActor, PREFIX + "strafe", PREFIX + "tag.real", "strafe real tag");
        strafeDummyId = ownedDummies(strafeActor, strafeOrigin).getFirst().getUUID();

        volleyOrigin = nextArena();
        volleyActor = hero(volleyOrigin);
        h.assertTrue(SulanDrill.start(volleyActor, "volley", 0) == 1, "volley drill starts");
        h.assertTrue(WindEyes.count(volleyActor) == 0 && countOwnedDummies(volleyActor, volleyOrigin) == 1,
                "volley spawns one dummy with zero preset eyes");
        assertLast(volleyActor, "volley", false);
        assertMessage(volleyActor, PREFIX + "volley", PREFIX + "tag.real", "volley real tag");
        volleyDummyId = ownedDummies(volleyActor, volleyOrigin).getFirst().getUUID();

        interruptOrigin = nextArena();
        interruptActor = hero(interruptOrigin);
        h.assertTrue(SulanDrill.start(interruptActor, "interrupt", 0) == 1, "interrupt drill starts");
        h.assertTrue(WindEyes.count(interruptActor) == 0 && countOwnedDummies(interruptActor, interruptOrigin) == 1,
                "interrupt spawns one dummy with zero preset eyes");
        assertLast(interruptActor, "interrupt", false);
        assertMessage(interruptActor, PREFIX + "interrupt", PREFIX + "tag.real", "interrupt real tag");
    }

    private void step(int age) {
        if (done) return;
        try {
            if (age % 20 == 0) {
                for (ChunkPos chunk : arenaChunks) {
                    h.getLevel().getChunkSource().addTicketAndLoadWithRadius(
                            net.minecraft.server.level.TicketType.ENDER_PEARL, chunk, 2);
                }
            }
            for (ServerPlayer p : actors) AbilityRuntime.tick(p);
            if (messageHas(interruptActor, PREFIX + "interrupt.warn", PREFIX + "control.stun")) interruptWarnSeen = true;
            if (messageHas(interruptActor, PREFIX + "interrupt.warn", PREFIX + "control.root")) interruptRootWarnSeen = true;
            if (age <= 20) {
                h.assertTrue(WindEyes.count(strafeActor) == 0 && WindEyes.count(volleyActor) == 0
                                && WindEyes.count(interruptActor) == 0,
                        "real cast modes leave zero preset eyes at age " + age);
            }
            if (age == 20) {
                Villager dummy = dummyById(strafeActor, strafeOrigin, strafeDummyId);
                h.assertTrue(dummy != null, "strafe dummy remains after 20 ticks");
                Vec3 anchor = strafeOrigin.add(forwardOf(strafeActor).scale(6));
                double lateral = dummy.position().subtract(anchor).dot(rightOf(forwardOf(strafeActor)));
                h.assertTrue(Math.abs(lateral) > 0.5,
                        "strafe dummy moves laterally within 20 ticks: lateral=" + lateral);
                strafeChecked = true;
            }
            if (age == 21) {
                SulanDrill.clear(strafeActor);
                h.assertTrue(!SulanDrill.isActive(strafeActor)
                                && countOwnedDummies(strafeActor, strafeOrigin) == 0
                                && WindEyes.count(strafeActor) == 0,
                        "strafe clear removes dummy and cancels task");
                strafeCleared = true;
            }
            if (age == 30) {
                h.assertTrue(countOwnedDummies(strafeActor, strafeOrigin) == 0,
                        "cleared strafe task does not respawn its dummy");
            }
            if (age >= 31 && age <= 35 && !volleyArrowSeen) {
                for (AbstractArrow arrow : h.getLevel().getEntitiesOfClass(AbstractArrow.class,
                        new AABB(volleyOrigin, volleyOrigin).inflate(20.0),
                        a -> a.getOwner() != null && a.getOwner().getUUID().equals(volleyDummyId))) {
                    Vec3 toward = volleyActor.getEyePosition().subtract(arrow.position());
                    if (toward.lengthSqr() > 1.0E-4 && arrow.getDeltaMovement().dot(toward) > 0.0) {
                        volleyArrowSeen = true;
                        break;
                    }
                }
            }
            if (age == 36) {
                h.assertTrue(volleyArrowSeen, "volley fires a real arrow toward Sulan");
                SulanDrill.clear(volleyActor);
                h.assertTrue(!SulanDrill.isActive(volleyActor)
                                && countOwnedDummies(volleyActor, volleyOrigin) == 0
                                && WindEyes.count(volleyActor) == 0
                                && arrowsNear(volleyOrigin, 20.0) == 0,
                        "volley clear removes dummy, eyes, task, and in-flight arrows");
                volleyCleared = true;
            }
            if (age == 70) {
                h.assertTrue(arrowsNear(volleyOrigin, 20.0) == 0,
                        "cleared volley task fires no second volley");
            }
            if (age == 55) {
                h.assertTrue(interruptWarnSeen, "interrupt telegraphs stun via chat before applying it");
                h.assertTrue(PlayerDataProvider.get(interruptActor).getBuff("g1_stun") == 0,
                        "stun is not applied before the 60-tick cadence");
            }
            if (age == 61) {
                int stun = PlayerDataProvider.get(interruptActor).getBuff("g1_stun");
                h.assertTrue(stun == SulanDrill.STUN_TICKS,
                        "interrupt applies a 10-tick stun on the first beat: " + stun);
                interruptStunSeen = true;
            }
            if (age == 115) {
                h.assertTrue(interruptRootWarnSeen, "interrupt telegraphs root before the second beat");
                h.assertTrue(PlayerDataProvider.get(interruptActor).getBuff("g1_root") == 0,
                        "root is not applied before the 120-tick cadence");
            }
            if (age == 121) {
                int root = PlayerDataProvider.get(interruptActor).getBuff("g1_root");
                h.assertTrue(root == SulanDrill.ROOT_TICKS,
                        "interrupt alternates to a 15-tick root on the second beat: " + root);
                interruptRootSeen = true;
                SulanDrill.clear(interruptActor);
                var data = PlayerDataProvider.get(interruptActor);
                h.assertTrue(!SulanDrill.isActive(interruptActor)
                                && countOwnedDummies(interruptActor, interruptOrigin) == 0
                                && WindEyes.count(interruptActor) == 0
                                && data.getBuff("g1_stun") == 0 && data.getBuff("g1_root") == 0,
                        "interrupt clear removes dummy, task, and drill CC");
                interruptCleared = true;
            }
            if (age == FINAL_AGE) {
                h.assertTrue(strafeChecked && strafeCleared && volleyArrowSeen && volleyCleared
                                && interruptWarnSeen && interruptRootWarnSeen && interruptStunSeen
                                && interruptRootSeen && interruptCleared,
                        "all timed drill scenarios completed");
                h.assertTrue(arrowsNear(volleyOrigin, 20.0) == 0, "cleared volley arena has zero arrow residue");
                cleanup();
                System.out.println("[MYRIAD-SULAN-DRILL] PASS: triangle/pair/overlap fixtures, wall/elevation "
                        + "reversible blocks, strafe/volley/interrupt real starts, clear with zero residue");
                h.succeed();
            }
        } catch (Throwable failure) {
            cleanup();
            throw failure;
        }
    }

    private Vec3 nextArena() {
        return preparedArenas.get(preparedArenaIndex++);
    }

    private Vec3 arena() {
        int idx = arenaIndex++;
        // Stack arenas vertically inside the test's already-loaded center chunk (y += 18 per arena)
        // so PersistentEntitySectionManager always has ENTITY_TICKING sections without async chunk races.
        BlockPos anchor = h.absolutePos(new BlockPos(0, 0, 0));
        int chunkX = anchor.getX() >> 4;
        int chunkZ = anchor.getZ() >> 4;
        BlockPos base = new BlockPos(chunkX * 16 + 5, anchor.getY() + 24 + idx * 18, chunkZ * 16 + 3);
        CombatChunks.prepare(h.getLevel(), base);
        CombatChunks.prepare(h.getLevel(), base.offset(0, 0, 12));
        ChunkPos chunkPos = new ChunkPos(chunkX, chunkZ);
        if (!arenaChunks.contains(chunkPos)) {
            arenaChunks.add(chunkPos);
            h.getLevel().getChunkSource().addTicketAndLoadWithRadius(
                    net.minecraft.server.level.TicketType.ENDER_PEARL, chunkPos, 2);
        }
        ChunkPos forwardChunk = new ChunkPos(chunkX, chunkZ + 1);
        if (!arenaChunks.contains(forwardChunk)) {
            arenaChunks.add(forwardChunk);
            h.getLevel().getChunkSource().addTicketAndLoadWithRadius(
                    net.minecraft.server.level.TicketType.ENDER_PEARL, forwardChunk, 2);
        }
        for (int x = -8; x <= 8; x++) {
            for (int z = -4; z <= 18; z++) {
                for (int y = -3; y <= 3; y++) {
                    BlockPos pos = base.offset(x, y, z);
                    savedBlocks.putIfAbsent(pos, h.getLevel().getBlockState(pos));
                    h.getLevel().setBlockAndUpdate(pos, (y == -1 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                }
            }
        }
        return Vec3.atBottomCenterOf(base);
    }

    private ServerPlayer hero(Vec3 at) {
        ServerPlayer p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        UUID id = p.getUUID();
        chat.put(id, new ArrayList<>());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), connection, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                captureChat(packet);
            }

            @Override public void send(Packet<?> packet, io.netty.channel.ChannelFutureListener listener) {
                captureChat(packet);
            }

            private void captureChat(Packet<?> packet) {
                if (packet instanceof ClientboundSystemChatPacket message) {
                    chat.computeIfAbsent(id, ignored -> new ArrayList<>()).add(message.content());
                }
            }
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        var data = PlayerDataProvider.get(p);
        data.setCharacterId("sulan");
        data.setLevel(1);
        data.setFaction(Faction.GUARDIAN);
        PlayerDataProvider.applyChosenCharacter(p, data);
        data.setModMaxHealth(BASE_HP);
        data.setModHealthInitialized(true);
        p.setHealth(BASE_HP);
        data.setMana(700);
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
        p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(ModItems.FENGREN.get()));
        h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
        actors.add(p);
        return p;
    }

    private static Vec3 forwardOf(ServerPlayer p) {
        Vec3 forward = Vec3.directionFromRotation(0, p.getYRot());
        forward = new Vec3(forward.x, 0, forward.z);
        return forward.lengthSqr() < 1.0E-8 ? new Vec3(0, 0, 1) : forward.normalize();
    }

    private static Vec3 rightOf(Vec3 forward) {
        return new Vec3(-forward.z, 0, forward.x);
    }

    private static Vec3 leftOf(Vec3 forward) {
        return new Vec3(forward.z, 0, -forward.x);
    }

    private List<WindEyes.Eye> sortedEyes(ServerPlayer p) {
        List<WindEyes.Eye> eyes = new ArrayList<>(WindEyes.active(p));
        eyes.sort(Comparator.comparingInt(WindEyes.Eye::id));
        return eyes;
    }

    private void assertEyeAt(WindEyes.Eye eye, Vec3 expected, String label) {
        h.assertTrue(eye != null, label + " exists");
        double dx = eye.pos().x - expected.x;
        double dy = eye.pos().y - expected.y;
        double dz = eye.pos().z - expected.z;
        h.assertTrue(Math.sqrt(dx * dx + dz * dz) < 0.25 && Math.abs(dy) < 0.25,
                label + " expected=" + expected + " actual=" + eye.pos());
    }

    private void assertDummyNear(Entity dummy, Vec3 expected, String label) {
        h.assertTrue(dummy != null, label + " exists");
        h.assertTrue(dummy.position().distanceTo(expected) < 0.5,
                label + " expected=" + expected + " actual=" + dummy.position());
    }

    private List<Villager> ownedDummies(ServerPlayer p, Vec3 origin) {
        return h.getLevel().getEntitiesOfClass(Villager.class, new AABB(origin, origin).inflate(20.0, 6.0, 20.0),
                v -> JiarenManager.isJiaren(v.getUUID()) && JiarenManager.ownedBy(p, v) && !v.isRemoved());
    }

    private int countOwnedDummies(ServerPlayer p, Vec3 origin) {
        return ownedDummies(p, origin).size();
    }

    private int countFriendlyDummies(ServerPlayer p, Vec3 origin) {
        return (int) ownedDummies(p, origin).stream().filter(v -> JiarenManager.isFriendlyDummy(p, v)).count();
    }

    private Villager ownedDummy(ServerPlayer p, Vec3 origin) {
        List<Villager> all = ownedDummies(p, origin);
        return all.isEmpty() ? null : all.getFirst();
    }

    private Villager dummyById(ServerPlayer p, Vec3 origin, UUID id) {
        for (Villager v : ownedDummies(p, origin)) if (v.getUUID().equals(id)) return v;
        return null;
    }

    private int arrowsNear(Vec3 origin, double radius) {
        return h.getLevel().getEntitiesOfClass(AbstractArrow.class, new AABB(origin, origin).inflate(radius),
                arrow -> !arrow.isRemoved()).size();
    }

    private Map<BlockPos, BlockState> snapshot(BlockPos base) {
        Map<BlockPos, BlockState> states = new LinkedHashMap<>();
        for (int x = -6; x <= 6; x++) {
            for (int y = -4; y <= 4; y++) {
                for (int z = -2; z <= 12; z++) {
                    BlockPos pos = base.offset(x, y, z);
                    states.put(pos, h.getLevel().getBlockState(pos));
                }
            }
        }
        return states;
    }

    private void assertRestored(Map<BlockPos, BlockState> baseline, String label) {
        for (Map.Entry<BlockPos, BlockState> entry : baseline.entrySet()) {
            BlockState now = h.getLevel().getBlockState(entry.getKey());
            h.assertTrue(now.equals(entry.getValue()),
                    label + " at " + entry.getKey() + " expected=" + entry.getValue() + " actual=" + now);
        }
    }

    private void assertLast(ServerPlayer p, String mode, boolean fixture) {
        SulanDrill.LastStart start = SulanDrill.lastStart(p);
        h.assertTrue(start != null && mode.equals(start.mode()) && start.fixture() == fixture
                        && (PREFIX + mode).equals(start.messageKey()),
                "last start metadata for " + mode + ": " + start);
    }

    private void assertMessage(ServerPlayer p, String key, String tagKey, String label) {
        List<Component> messages = chat.getOrDefault(p.getUUID(), List.of());
        h.assertTrue(!messages.isEmpty(), label + ": no system message received");
        Component last = messages.getLast();
        h.assertTrue(last.getContents() instanceof TranslatableContents tc && key.equals(tc.getKey()),
                label + ": expected key " + key + " got " + messageKeyOf(last));
        var tc = (TranslatableContents) last.getContents();
        List<String> nested = new ArrayList<>();
        for (Object arg : tc.getArgs()) if (arg instanceof Component child) collectKeys(child, nested);
        h.assertTrue(nested.contains(tagKey), label + ": message args missing tag " + tagKey + " got " + nested);
    }

    private void assertIntArg(ServerPlayer p, String key, int expected, String label) {
        List<Component> messages = chat.getOrDefault(p.getUUID(), List.of());
        for (int i = messages.size() - 1; i >= 0; i--) {
            Component message = messages.get(i);
            if (!(message.getContents() instanceof TranslatableContents tc) || !key.equals(tc.getKey())) continue;
            for (Object arg : tc.getArgs()) {
                if (arg instanceof Number number && number.intValue() == expected) return;
            }
            h.assertTrue(false, label + ": message args missing int " + expected + " in " + key);
            return;
        }
        h.assertTrue(false, label + ": message " + key + " not found");
    }

    private boolean messageHas(ServerPlayer p, String key, String nestedKey) {
        for (Component message : chat.getOrDefault(p.getUUID(), List.of())) {
            if (!(message.getContents() instanceof TranslatableContents tc) || !key.equals(tc.getKey())) continue;
            List<String> nested = new ArrayList<>();
            for (Object arg : tc.getArgs()) if (arg instanceof Component child) collectKeys(child, nested);
            if (nested.contains(nestedKey)) return true;
        }
        return false;
    }

    private static void collectKeys(Component component, List<String> keys) {
        if (component.getContents() instanceof TranslatableContents tc) {
            keys.add(tc.getKey());
            for (Object arg : tc.getArgs()) if (arg instanceof Component child) collectKeys(child, keys);
        }
    }

    private static String messageKeyOf(Component component) {
        return component.getContents() instanceof TranslatableContents tc ? tc.getKey() : component.toString();
    }

    private void assertCleared(ServerPlayer p, Vec3 origin, String label) {
        h.assertTrue(WindEyes.count(p) == 0, label + ": eyes cleared");
        h.assertTrue(countOwnedDummies(p, origin) == 0, label + ": dummies removed");
        h.assertTrue(SulanDrill.temporaryBlockCount(p) == 0, label + ": temporary blocks restored");
        h.assertTrue(!SulanDrill.isActive(p), label + ": drill task inactive");
    }

    private void cleanup() {
        done = true;
        for (ServerPlayer p : actors) {
            AbilityRuntime.clear(p);
            ActionTime.clearTarget(p.getUUID());
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            if (!p.isRemoved()) p.discard();
        }
        actors.clear();
        SulanDrill.clearAll();
        chat.clear();
        savedBlocks.forEach((pos, state) -> h.getLevel().setBlockAndUpdate(pos, state));
        savedBlocks.clear();
        TrainingMode.setNoCooldown(prevNoCooldown);
        TrainingMode.setNoMana(prevNoMana);
        TrainingMode.setEnabled(prevTraining);
        ModState.setEnabled(prevMod);
    }
}
