package com.myriad.game.match;

import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.combat.DamageCalc;
import com.myriad.game.GameManager;
import com.myriad.game.arena.MapSystem;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lobby.RecallSystem;
import com.myriad.network.NetworkSetup.FogVisibilityPayload;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.MapIntelPayload;
import com.myriad.player.PlayerCues;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import com.myriad.registry.ModParticles;
import com.myriad.registry.ModSounds;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Real queued seats, per-recipient packets and hand-placed devices. No client grants sight. */
final class BrushSightChecks {
    private static final Vec3 PATCH = new Vec3(336.5, 64, 52.5);
    private final ArenaFixtureChecks.Suite suite;
    private final ServerLevel level;
    private final ServerPlayer target, scout, ally, blocked;
    private final List<FogVisibilityPayload> fog = new ArrayList<>();
    private final List<FogVisibilityPayload> fogAtArc = new ArrayList<>();
    private final List<MapIntelPayload> maps = new ArrayList<>();
    private final List<Integer> spawned = new ArrayList<>(), removed = new ArrayList<>();

    static void run(GameTestHelper helper) {
        var suite = new ArenaFixtureChecks.Suite(helper.getLevel().getServer());
        try {
            suite.install();
            suite.begin("3v3");
            var checks = new BrushSightChecks(suite);
            checks.foliage();
            checks.concealmentCues();
            checks.teamSight();
            checks.wards();
            checks.traps();
            checks.waitingPreview();
            helper.succeed();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            TacticalSupplySystem.clear();
            if (GameManager.get().getPhase() != GameManager.Phase.WAITING)
                GameManager.get().resetToLobby(suite.server, false);
            suite.removePlayers();
        }
    }

    private BrushSightChecks(ArenaFixtureChecks.Suite suite) {
        this.suite = suite;
        level = suite.server.overworld();
        target = suite.players.getFirst();
        var game = GameManager.get();
        var enemies = suite.players.stream().filter(p -> game.factionOf(p) != game.factionOf(target)).toList();
        scout = enemies.get(0);
        ally = enemies.get(1);
        blocked = enemies.get(2);
        for (var p : suite.players) p.setPos(400.5, 64, 100.5);
        target.setPos(PATCH);
        suite.onSend = (viewer, packet) -> {
            if (viewer != ally) return;
            if (packet instanceof ClientboundCustomPayloadPacket custom) {
                if (custom.payload() instanceof FogVisibilityPayload sample) fog.add(sample);
                if (custom.payload() instanceof AbilityVfxPayload effect && effect.owner() == target.getId()
                        && effect.kind() == AbilityVfxGeometry.ARC) fogAtArc.add(fog.getLast());
                if (custom.payload() instanceof MapIntelPayload map) maps.add(map);
            }
            if (packet instanceof ClientboundAddEntityPacket spawn && spawn.getType() == EntityTypes.ITEM_DISPLAY)
                spawned.add(spawn.getId());
            if (packet instanceof ClientboundRemoveEntitiesPacket gone) removed.addAll(gone.entityIds());
        };
    }

    private void foliage() {
        var base = BlockPos.containing(PATCH);
        var ray = new ClipContext(target.getEyePosition(), PATCH, ClipContext.Block.OUTLINE,
                ClipContext.Fluid.NONE, target);
        for (var plant : List.of(Blocks.FERN, Blocks.SHORT_GRASS)) {
            var state = plant.defaultBlockState();
            suite.check(ray.getBlockShape(state, level, base).isEmpty()
                    && !ray.getBlockShape(state, level, base.above()).isEmpty()
                    && !ray.getBlockShape(state, level, base.east(5)).isEmpty(),
                    "only the tactical base plant is transparent to melee selection");
            level.setBlockAndUpdate(base.below(), Blocks.MOSS_BLOCK.defaultBlockState());
            level.setBlockAndUpdate(base, state);
            target.setXRot(86);
            suite.check(PATCH.equals(TacticalSupplySystem.resolveTotemPlacement(level, target))
                    && PATCH.equals(TacticalSupplySystem.resolveTrapPlacement(level, target)),
                    "ward and trap preview accept the planted patch");
            target.setPos(PATCH.add(0, 0, -3));
            target.setYRot(0);
            target.setXRot(0);
            suite.check(PATCH.equals(TacticalSupplySystem.resolveTrapPlacement(level, target)),
                    "level aim falls back to the same ground as downward aim under " + plant);
            target.setPos(PATCH);
        }
        suite.check(!ray.getBlockShape(Blocks.STONE.defaultBlockState(), level, base).isEmpty(),
                "solid cover still blocks the outline ray");
        level.setBlockAndUpdate(base, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(base.below(), Blocks.STONE.defaultBlockState());
    }

    private void arc() {
        var from = target.position().add(0, .65, 0);
        var effect = new AbilityVfxPayload(target.getId(), -1, 16, 2, AbilityVfxGeometry.ARC,
                from, from.add(1, 0, 0), 3.5f, 100, 8, level.getGameTime(), false);
        AbilityVisuals.broadcast(target, effect, observer -> observer == ally);
    }

    private void firstArc(boolean detection) {
        int frames = fog.size(), effects = fogAtArc.size();
        arc();
        arc();
        suite.check(fog.size() == frames + 1 && fogAtArc.size() == effects + 2
                && fogAtArc.get(effects).visiblePlayerIds().contains(target.getId())
                && fogAtArc.get(effects).detectedPlayerIds().contains(target.getId()) == detection,
                "one fresh observer frame precedes both same-tick arcs, detection=" + detection);
    }

    private void concealmentCues() {
        var original = suite.onSend;
        var drinks = new ArrayList<ServerPlayer>();
        var sounds = new ArrayList<ServerPlayer>();
        var rings = new ArrayList<ServerPlayer>();
        var wind = new ArrayList<ServerPlayer>();
        suite.onSend = (viewer, packet) -> {
            if (viewer != ally && viewer != target) return;
            if (packet instanceof ClientboundLevelParticlesPacket batch) {
                if (batch.particle() == ParticleTypes.HEART || batch.particle() == ParticleTypes.ENCHANT)
                    drinks.add(viewer);
                if (batch.particle() == ModParticles.SPIRIT_MOTE.get()) rings.add(viewer);
            }
            if (packet instanceof ClientboundSoundPacket sound) {
                if (sound.getSound().value() == SoundEvents.HONEY_DRINK.value()) sounds.add(viewer);
                if (sound.getSound().value() == ModSounds.foley("wind")) wind.add(viewer);
            }
        };
        float health = target.getHealth(), mana = PlayerDataProvider.get(target).getMana();
        try {
            ally.setPos(PATCH.add(0, 0, 8));
            target.setHealth(health - 1);
            PlayerDataProvider.get(target).setMana(0);
            use(target, ModItems.BLOOD_PILL.get());
            use(target, ModItems.MANA_PILL.get());
            RecallSystem.request(target);
            RecallSystem.tick(target);
            suite.check(drinks.equals(List.of(target, target)) && sounds.equals(drinks)
                    && rings.size() == 12 && !rings.contains(ally) && !VisionSystem.revealed(target),
                    "both pills and a recall pulse reach the user without locating a concealed hero");
            scout.setPos(PATCH.add(1, 0, 0));
            suite.clock(level.getGameTime() + 5);
            RecallSystem.tick(target);
            PlayerCues.drink(target, ParticleTypes.HEART);
            PlayerCues.arrival(target);
            suite.check(java.util.Collections.frequency(rings, ally) == 12
                    && drinks.contains(ally) && sounds.contains(ally) && wind.contains(ally),
                    "an ally scouting the patch grants the nearby observer particles and audio");
            scout.setPos(PATCH.add(-15, 0, 0));
            suite.clock(level.getGameTime() + 5);
            RecallSystem.tick(target);
            wind.clear();
            PlayerCues.arrival(target);
            suite.check(java.util.Collections.frequency(rings, ally) == 12 && wind.equals(List.of(target)),
                    "losing the patch immediately stops subsequent rings and position sounds");
        } finally {
            suite.onSend = original;
            RecallSystem.cancel(target);
            TacticalSupplySystem.clearRegeneration(target);
            target.setHealth(health);
            PlayerDataProvider.get(target).setMana(mana);
        }
    }

    private void teamSight() {
        long now = level.getGameTime();
        scout.setPos(PATCH.add(-15, 0, 0));
        ally.setPos(PATCH.add(0, 0, 12));
        blocked.setPos(PATCH.add(0, 0, -12));
        wall(336, 46, true);
        suite.check(VisionSystem.tactical(ally) && !VisionSystem.canSee(ally, target)
                && VisionSystem.canSee(target, ally), "asymmetric brush sight");
        scout.setPos(PATCH.add(-1, 0, 0));
        suite.check(VisionSystem.canSee(ally, target), "same-patch ally shares sight");
        VisionSystem.tick(level);
        suite.check(fog.getLast().visiblePlayerIds().contains(target.getId())
                && !fog.getLast().detectedPlayerIds().contains(target.getId()), "ordinary sight before skill stealth");
        target.setInvisible(true);
        target.setGlowingTag(true);
        suite.check(!VisionSystem.canSee(ally, target), "ordinary glow does not grant true sight");
        target.setGlowingTag(false);
        scout.setPos(PATCH.add(-15.01, 0, 0));
        use(scout, ModItems.TRUE_SIGHT_CHARM.get());
        suite.check(!VisionSystem.canSee(ally, target), "15.01 outside true sight");
        arc();
        suite.check(fogAtArc.isEmpty(), "stale ordinary vision never admits an unauthorized arc");
        scout.setPos(PATCH.add(-15, 0, 0));
        suite.check(VisionSystem.teamTrueSight(ally, target) && VisionSystem.canLock(ally, target)
                && VisionSystem.canSee(blocked, target) && !VisionSystem.canLock(blocked, target)
                && target.isInvisible(), "team recognition at 15, individual attack sight, no dispel");
        firstArc(true);
        wall(330, 52, true);
        suite.check(!VisionSystem.teamTrueSight(ally, target), "wall on scanner's ray");
        arc();
        suite.check(fogAtArc.size() == 2, "an obsolete true-sight frame cannot authorize an arc through cover");
        wall(330, 52, false);
        float health = scout.getHealth();
        scout.setHealth(0);
        suite.check(!VisionSystem.teamTrueSight(ally, target), "a dead source cannot share true sight");
        scout.setHealth(health);
        suite.check(VisionSystem.teamTrueSight(ally, target), "restored live fixture can observe");
        suite.clock(now + 10);
        use(ally, ModItems.TRUE_SIGHT_CHARM.get());
        suite.clock(now + 200);
        VisionSystem.tick(level);
        MapSystem.tick(level);
        suite.check(VisionSystem.canLock(ally, target) && fog.getLast().detectedPlayerIds().contains(target.getId())
                && fog.getLast().visiblePlayerIds().contains(target.getId()) && fog.getLast().brushes().size() == 1
                && maps.getLast().enemies().stream().anyMatch(c -> c.id().equals(target.getUUID())),
                "second source still authorizes fog, stealth override and portrait");
        suite.clock(now + 210);
        VisionSystem.tick(level);
        MapSystem.tick(level);
        suite.check(!VisionSystem.canLock(ally, target) && target.isInvisible()
                && !fog.getLast().visiblePlayerIds().contains(target.getId())
                && !fog.getLast().detectedPlayerIds().contains(target.getId())
                && maps.getLast().enemies().stream().noneMatch(c -> c.id().equals(target.getUUID())),
                "last source expiry withdraws all permissions");
        target.setInvisible(false);
        VisionSystem.revealCombatant(target);
        firstArc(false);
        suite.clock(now + 269);
        suite.check(VisionSystem.canLock(ally, target) && !VisionSystem.canLock(blocked, target),
                "combat exposure still requires a sightline");
        suite.clock(now + 270);
        suite.check(!VisionSystem.canSee(ally, target), "exposure ends at 60 ticks");
        wall(336, 46, false);
        TacticalSupplySystem.clear();
    }

    private void wards() {
        long now = level.getGameTime();
        var side = GameManager.get().factionOf(scout);
        place(scout, PATCH.add(-6, 0, 0), ModItems.SCOUT_TOTEM.get());
        scout.setPos(390.5, 64, 52.5);
        suite.clock(now + 10 - now % 10);
        TacticalSupplySystem.tick(level);
        suite.check(!target.isCurrentlyGlowing() && !VisionSystem.canSee(ally, target),
                "other-patch totem cannot illuminate inside even after a pulse");
        place(scout, PATCH.add(-2, 0, 0), ModItems.SCOUT_TOTEM.get());
        scout.setPos(390.5, 64, 52.5);
        suite.check(VisionSystem.canSee(ally, target) && TacticalSupplySystem.wardPositions(level, side).size() == 2,
                "same-patch totem grants vision, two wards retained");
        target.setInvisible(true);
        suite.check(!VisionSystem.canSee(ally, target), "same-patch totem cannot see skill stealth");
        target.setInvisible(false);
        wall(335, 52, true);
        suite.check(!VisionSystem.canSee(ally, target), "same-patch totem cannot see through blocks");
        wall(335, 52, false);
        place(scout, PATCH.add(6, 0, 0), ModItems.SCOUT_TOTEM.get());
        suite.check(TacticalSupplySystem.wardPositions(level, side).equals(
                        List.of(PATCH.add(-2, 0, 0), PATCH.add(6, 0, 0))),
                "a third totem removes only the oldest");
        suite.clock(level.getGameTime() + TacticalSupplySystem.WARD_DURATION);
        suite.check(TacticalSupplySystem.wardPositions(level, side).isEmpty(),
                "expired wards are unavailable even before the next supply tick");
        TacticalSupplySystem.clear();

        place(target, PATCH, ModItems.SCOUT_TOTEM.get());
        ally.setPos(PATCH.add(-6.01, 0, 0));
        TacticalSupplySystem.tick(level);
        suite.check(TacticalSupplySystem.detectedDevices(ally).isEmpty(), "outside ordinary discovery");
        ally.setPos(PATCH.add(-6, 0, 0));
        TacticalSupplySystem.tick(level);
        suite.check(TacticalSupplySystem.detectedDevices(ally).size() == 1, "nearby ward discovered without charm");
        ally.setPos(PATCH.add(-3, 0, 0));
        aim(ally, PATCH.add(0, .5, 0));
        ally.setShiftKeyDown(true);
        ticks(15);
        ally.damageCooldownTime = 0;
        DamageCalc.dealBasicDamage(target, ally, 20, DamageCalc.Kind.TRUE);
        ticks(10);
        suite.check(!TacticalSupplySystem.detectedDevices(ally).isEmpty(), "actual damage interrupts dismantling");
        ticks(12);
        suite.check(TacticalSupplySystem.detectedDevices(ally).isEmpty(), "second uninterrupted attempt dismantles");
        ally.setShiftKeyDown(false);
    }

    private void traps() {
        spawned.clear();
        removed.clear();
        ally.setPos(PATCH.add(-3.5, 0, 0));
        place(target, PATCH, ModItems.SPIRIT_SNARE.get());
        ticks(10);
        suite.check(spawned.isEmpty() && TacticalSupplySystem.detectedDevices(ally).isEmpty(),
                "unrevealed traps never spawn on the enemy client");
        use(ally, ModItems.TRUE_SIGHT_CHARM.get());
        ticks(1);
        suite.check(spawned.size() == 1 && TacticalSupplySystem.detectedDevices(ally).getFirst().trap(),
                "true sight creates the missing trap display");
        aim(ally, PATCH.add(0, .505, 0));
        ally.setShiftKeyDown(true);
        ticks(21);
        suite.check(removed.contains(spawned.getFirst()) && TacticalSupplySystem.detectedDevices(ally).isEmpty()
                && !ally.hasEffect(MobEffects.SLOWNESS), "trap dismantled beyond the trigger without slow");
        ally.setShiftKeyDown(false);
        place(target, PATCH, ModItems.SPIRIT_SNARE.get());
        wall(335, 52, true);
        ally.setPos(PATCH.add(-2, 0, 0));
        ticks(10);
        suite.check(!ally.hasEffect(MobEffects.SLOWNESS) && TacticalSupplySystem.detectedDevices(ally).isEmpty(),
                "wall blocks trap scan and trigger");
        wall(335, 52, false);
        ticks(10);
        suite.check(ally.hasEffect(MobEffects.SLOWNESS) && VisionSystem.revealed(ally)
                && !ally.isCurrentlyGlowing() && TacticalSupplySystem.detectedDevices(ally).isEmpty(),
                "first reachable enemy triggers one slow and local reveal");
        ally.removeEffect(MobEffects.SLOWNESS);
        ticks(10);
        suite.check(!ally.hasEffect(MobEffects.SLOWNESS), "spent trap cannot retrigger");
    }

    private void waitingPreview() {
        GameManager.get().resetToLobby(suite.server, false);
        VisionSystem.tick(level);
        var preview = fog.getLast();
        suite.check(!VisionSystem.tactical(ally) && !preview.enabled() && preview.brushState() == 0
                && preview.visiblePlayerIds().isEmpty() && preview.detectedPlayerIds().isEmpty()
                && preview.brushes().size() == 1, "waiting lobby sends geometry without battle permissions");
        int previous = fog.size();
        VisionSystem.tick(level);
        suite.check(fog.size() == previous, "unchanged brush preview does not repeat");
        suite.check(MatchArena.select(suite.server, "5v5"), "switch away from duel");
        VisionSystem.tick(level);
        suite.check(!fog.getLast().enabled() && fog.getLast().brushes().isEmpty(),
                "switching arena drops the previous preview");
        suite.check(MatchArena.select(suite.server, "3v3"), "switch back to duel");
        VisionSystem.tick(level);
        suite.check(!fog.getLast().enabled() && fog.getLast().brushes().equals(preview.brushes()),
                "reselect restores only the layout");
    }

    private void ticks(int count) {
        for (int i = 0; i < count; i++) {
            suite.clock(level.getGameTime() + 1);
            TacticalSupplySystem.tick(level);
        }
    }

    private void wall(int x, int z, boolean on) {
        var block = on ? Blocks.STONE : Blocks.AIR;
        for (int y = 64; y <= 67; y++) level.setBlockAndUpdate(new BlockPos(x, y, z), block.defaultBlockState());
    }

    private void place(ServerPlayer player, Vec3 feet, Item item) {
        player.setPos(feet);
        player.setXRot(86);
        use(player, item);
    }

    private void use(ServerPlayer player, Item item) {
        var stack = new ItemStack(item);
        suite.check(TacticalSupplySystem.tryUse(player, stack) && stack.isEmpty(), "supply consumed " + item);
    }

    private static void aim(ServerPlayer player, Vec3 point) {
        var delta = point.subtract(player.getEyePosition());
        player.setYRot((float) Math.toDegrees(Math.atan2(-delta.x, delta.z)));
        player.setXRot((float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())));
    }
}
