package com.myriad.game.match;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiPerceptionBuilder;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Exercise the production observation boundary with actual combatants and physical cover. */
public final class AiPerceptionChecks {
    private AiPerceptionChecks() {}

    public static void run(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var suite = new ArenaFixtureChecks.Suite(server);
        var crab = new BlockPos(336, 64, 112);
        try {
            suite.install();
            suite.command("myriad mod on");
            suite.command("myriad arena 3v3");
            suite.check(MonsterManager.setSpawnPoint("3_boss", crab, MonsterType.CHERRY_RIFT_CRAB, false),
                    "synthetic crab site");
            var gm = GameManager.get();
            suite.check(gm.startSeatedMatch(server, List.of(), List.of(
                    MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.EASY, AiStatAssist.NONE, "chixiao"),
                    MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.NORMAL, AiStatAssist.NONE, "hanze"),
                    MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.HARD, AiStatAssist.NONE, "qingluo"),
                    MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE, "luoxia"),
                    MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE, "fenjue"),
                    MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE, "tianxing"))),
                    "three difficulties share one team view");
            long now = server.overworld().getGameTime();
            for (int i = 0; i < 750 && gm.getPhase() != GameManager.Phase.PLAYING; i++) {
                suite.clock(++now);
                gm.tick(server, now);
                AiMatchRuntime.tickServer(server, now);
            }
            suite.check(gm.getPhase() == GameManager.Phase.PLAYING, "six-seat live arena");
            var viewers = AiMatchRuntime.aiPlayers().stream().filter(ai -> gm.factionOf(ai) == Faction.GUARDIAN).toList();
            var target = AiMatchRuntime.aiPlayers().stream()
                    .filter(ai -> "luoxia".equals(AiMatchRuntime.seat(ai.getUUID()).lockedCharacterId())).findFirst().orElseThrow();
            suite.check(viewers.size() == 3 && !viewers.contains(target), "observer and opposing seats");
            // The fixture installs the floor only. Establish an open sightline before testing cover.
            var arena = target.level();
            for (BlockPos p : BlockPos.betweenClosed(324, 64, 90, 350, 66, 95)) {
                arena.setBlockAndUpdate(p, Blocks.AIR.defaultBlockState());
            }
            for (var ai : AiMatchRuntime.aiPlayers()) ai.setPos(403.5, 64, 92.5);
            for (var viewer : viewers) viewer.setPos(324.5, 64, 92.5);
            checkHidden(suite, viewers, "outside vision");
            target.setPos(336.5, 64, 92.5);
            checkVisibleCues(suite, viewers, target);
            checkPhysicalCover(suite, viewers, target);
            checkCampKnowledge(suite, viewers, target, crab);
            helper.succeed();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            AiMatchRuntime.cleanup(server);
            if (GameManager.get() != null) GameManager.get().resetToLobby(server, false);
            QueueLobby.reset(server);
            suite.removePlayers();
        }
    }

    private static AiObservation observe(AiHeroPlayer viewer) {
        return AiPerceptionBuilder.observe(viewer.level(), viewer, AiMatchRuntime.seat(viewer.getUUID()),
                viewer.level().getGameTime());
    }

    private static void checkHidden(ArenaFixtureChecks.Suite suite, List<AiHeroPlayer> viewers, String label) {
        for (var viewer : viewers) {
            var obs = observe(viewer);
            suite.check(obs.visibleEnemies().isEmpty() && obs.enemyCues().isEmpty()
                            && obs.visibleHazards().isEmpty(),
                    AiMatchRuntime.seat(viewer.getUUID()).difficulty() + " no enemy cues " + label);
        }
    }

    private static void checkVisibleCues(ArenaFixtureChecks.Suite suite, List<AiHeroPlayer> viewers, AiHeroPlayer target) {
        var data = PlayerDataProvider.get(target);
        var id = target.getUUID();
        var escape = FirstGroupSkills.node("luoxia", 3).getId();
        var ult = FirstGroupSkills.node("luoxia", 6).getId();
        for (var viewer : viewers) {
            data.setFirstGroupAttribute("strength", 0);
            data.setCooldown(escape, 0);
            data.setCooldown(ult, 0);
            var cue = observe(viewer).cueFor(id);
            suite.check(cue != null && viewer.hasLineOfSight(target), "visible control target in open corridor");
            data.setFirstGroupAttribute("strength", 6);
            data.setCooldown(escape, 120);
            data.setCooldown(ult, 600);
            suite.check(cue.equals(observe(viewer).cueFor(id)),
                    "public tactics unchanged by private cooldowns and purchases");
        }
        data.setBuff("g1_root", 40);
        suite.check(observe(viewers.getFirst()).cueFor(id).crowdControlled(), "nearby visible control icon");
        target.setPos(350.5, 64, 92.5);
        suite.check(!observe(viewers.getFirst()).cueFor(id).crowdControlled(), "control icon withheld beyond 20 blocks");
        data.setBuff("g1_root", 0);
        target.setInvisible(true);
        checkHidden(suite, viewers, "during stealth");
        target.setGlowingTag(true);
        suite.check(observe(viewers.getFirst()).cueFor(id) != null, "public reveal restores silhouette");
        checkLocationOnly(suite, viewers.getFirst(), target, "glowing silhouette");
        target.setGlowingTag(false);
        target.setInvisible(false);
        target.setPos(336.5, 64, 52.5);
        for (var viewer : viewers) viewer.setPos(324.5, 64, 52.5);
        suite.check(VisionSystem.brushAt(target.position()) != null, "fixture brush exists");
        checkHidden(suite, viewers, "inside another brush");
        checkBrushVision(suite, viewers, target);
        for (var viewer : viewers) viewer.setPos(324.5, 64, 92.5);
    }

    private static void checkBrushVision(ArenaFixtureChecks.Suite suite, List<AiHeroPlayer> viewers, AiHeroPlayer target) {
        var scout = viewers.getFirst();
        var viewer = viewers.getLast();
        var level = target.level();
        suite.check("3_brush".equals(VisionSystem.brushAt(new Vec3(332, 64, 48)))
                        && "3_brush".equals(VisionSystem.brushAt(new Vec3(340.99, 68.99, 56.99)))
                        && VisionSystem.brushAt(new Vec3(341, 64, 52)) == null,
                "brush contains both corner blocks and excludes the next block");
        try {
            TacticalSupplySystem.tryUse(scout, new ItemStack(ModItems.TRUE_SIGHT_CHARM.get()), InteractionHand.OFF_HAND);
            checkTeamVision(suite, viewer, target, true, "true sight at its exact radius");
            scout.setPos(324.49, 64, 52.5);
            checkTeamVision(suite, viewer, target, false, "just beyond true sight");
            scout.setXRot(86);
            for (int x : new int[]{330, 334}) {
                TacticalSupplySystem.clearFor(List.of(scout.getUUID()));
                scout.setPos(x + 0.5, 64, 52.5);
                TacticalSupplySystem.tryUse(scout, new ItemStack(ModItems.SCOUT_TOTEM.get()), InteractionHand.OFF_HAND);
                var wards = TacticalSupplySystem.wardPositions(level, Faction.GUARDIAN);
                suite.check(wards.size() == 1 && wards.getFirst().x == x + 0.5, "ward planted at " + x);
                scout.setPos(viewer.position());
                checkTeamVision(suite, viewer, target, x == 334, "ward must occupy the target brush");
            }
            for (var ally : viewers) ally.setPos(270.5, 64, 52.5);
            checkTeamVision(suite, viewer, target, true, "ward beyond player vision");
        } finally {
            TacticalSupplySystem.clearFor(List.of(scout.getUUID()));
        }
        checkTeamVision(suite, viewer, target, false, "same-tick ward removal");
    }

    private static void checkTeamVision(ArenaFixtureChecks.Suite suite, AiHeroPlayer viewer, AiHeroPlayer target,
            boolean expected, String label) {
        suite.check(VisionSystem.canSee(viewer, target) == expected
                && VisionSystem.canSeePosition(viewer, target.position()) == expected, label);
    }

    private static void checkPhysicalCover(ArenaFixtureChecks.Suite suite, List<AiHeroPlayer> viewers, AiHeroPlayer target) {
        ServerLevel level = target.level();
        UUID flight = UUID.randomUUID();
        wall(level, true);
        try {
            target.setPos(336.5, 64, 92.5);
            AbilityRuntime.registerProjectile(flight, target, level, new Vec3(336, 65, 92.5), null);
            AbilityRuntime.updateProjectilePosition(flight, new Vec3(335, 65, 92.5));
            checkHidden(suite, viewers, "behind a solid wall");
            target.setPos(339.5, 64, 93.5);
            target.setDeltaMovement(0.2, 0, -0.1);
            checkHidden(suite, viewers, "after a hidden direction change");
            var scout = viewers.getFirst();
            scout.setPos(343.5, 64, 92.5);
            var shared = observe(viewers.getLast()).visibleEnemies();
            suite.check(shared.size() == 1 && shared.getFirst().id().equals(target.getUUID())
                    && !shared.getFirst().lineOfSight(), "scout reports opponent without opening a firing lane");
            suite.check(observe(scout).visibleEnemies().getFirst().lineOfSight(), "direct sight for the scout");
            checkLocationOnly(suite, viewers.getLast(), target, "teammate behind cover");
            scout.setXRot(86);
            TacticalSupplySystem.tryUse(scout, new ItemStack(ModItems.SCOUT_TOTEM.get()), InteractionHand.OFF_HAND);
            suite.check(!TacticalSupplySystem.wardPositions(level, Faction.GUARDIAN).isEmpty(), "scout ward planted");
            scout.setPos(viewers.getLast().position());
            checkLocationOnly(suite, viewers.getLast(), target, "ward alone behind cover");
            TacticalSupplySystem.clearFor(List.of(scout.getUUID()));
            checkHidden(suite, viewers, "after removal of the sole vision source");
            wall(level, false);
            var hazards = observe(viewers.getLast()).visibleHazards();
            suite.check(hazards.size() == 1 && Math.abs(hazards.getFirst().speed() - 1.0) < 1e-5,
                    "incoming flight visible at observed speed once cover is gone");
        } finally {
            wall(level, false);
            AbilityRuntime.untrackProjectile(flight);
        }
    }

    private static void checkLocationOnly(ArenaFixtureChecks.Suite suite, AiHeroPlayer viewer,
            AiHeroPlayer target, String label) {
        var before = observe(viewer);
        var health = target.getHealth();
        float yaw = target.getYRot();
        Vec3 velocity = target.getDeltaMovement();
        target.setHealth(health * 0.45f);
        target.setYRot(yaw + 117);
        target.setDeltaMovement(.46, .12, -.23);
        PlayerDataProvider.get(target).setBuff("g1_stun", 30);
        ModShieldSystem.grant(target, "perception_probe", 80f, 60);
        var after = observe(viewer);
        suite.check(before.visibleEnemies().size() == 1 && before.visibleEnemies().equals(after.visibleEnemies())
                        && before.enemyCues().equals(after.enemyCues()), label + " ignores private state changes");
        var contact = after.visibleEnemies().getFirst();
        suite.check(!contact.lineOfSight() && contact.hpRatio() == 1 && contact.shield() == 0
                        && !contact.crowdControlled() && contact.velocity().equals(Vec3.ZERO)
                        && contact.pos().equals(Vec3.atBottomCenterOf(target.blockPosition())),
                label + " reports only the occupied block and public identity");
        ModShieldSystem.removeSource(target, "perception_probe");
        PlayerDataProvider.get(target).setBuff("g1_stun", 0);
        target.setHealth(health);
        target.setYRot(yaw);
        target.setDeltaMovement(velocity);
    }

    private static void wall(ServerLevel level, boolean raised) {
        for (int y = 64; y <= 66; y++) {
            for (int z = 90; z <= 95; z++) {
                level.setBlockAndUpdate(new BlockPos(330, y, z), (raised ? Blocks.STONE : Blocks.AIR).defaultBlockState());
            }
        }
    }

    private static AiObservation.CampView crab(AiHeroPlayer viewer) {
        return observe(viewer).camps().stream().filter(AiObservation.CampView::riftCrab).findFirst().orElseThrow();
    }

    private static void checkCampKnowledge(ArenaFixtureChecks.Suite suite, List<AiHeroPlayer> viewers,
            AiHeroPlayer killer, BlockPos camp) {
        var level = killer.level();
        for (var viewer : viewers) viewer.setPos(270.5, 64, 92.5);
        killer.setPos(Vec3.atBottomCenterOf(camp).add(0, 0, 5));
        MonsterManager.tick(level);
        long first = GameManager.get().getMatchStartTime() + GameManager.combatTempo().firstSpawnTicks(MonsterType.CHERRY_RIFT_CRAB);
        suite.check(crab(viewers.getFirst()).respawnAtTick() == first, "public first spawn");
        suite.check(observe(viewers.getFirst()).camps().stream()
                .anyMatch(c -> !c.riftCrab() && c.respawnAtTick() > level.getGameTime()),
                "public opening route available before any vision of wing camps");
        suite.clock(first);
        MonsterManager.tick(level);
        var hidden = crab(viewers.getFirst());
        var known = crab(killer);
        suite.check(hidden.unscouted() && hidden.entityId() == null && known.alive(), "unseen camp retains only the map site");
        LivingEntity monster = (LivingEntity) level.getEntity(known.entityId());
        MonsterManager.onDeath(monster, killer);
        monster.discard();
        long deadline = crab(killer).respawnAtTick();
        suite.check(deadline > first, "killer sees the timer");
        for (var viewer : viewers) suite.check(hidden.equals(crab(viewer)), "hidden crab death changes no map cue");
        viewers.getFirst().setPos(Vec3.atBottomCenterOf(camp).add(0, 0, -5));
        suite.clock((first / 20 + 1) * 20);
        MonsterManager.tick(level);
        suite.check(crab(viewers.getLast()).respawnAtTick() == deadline, "scouting the timer informs teammates");
    }
}
