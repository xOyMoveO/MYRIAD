package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.GameManager;
import com.myriad.game.realm.*;
import com.myriad.network.payload.SkyBattlePayload.Action;
import com.myriad.network.payload.SkyBattlePayload.SkyAction;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class SkyAwakeningChecks {
    private SkyAwakeningChecks() {}

    static void run(ArenaFixtureChecks.Suite s, boolean cherry) throws Exception {
        var level = s.server.overworld();
        var actor = s.players.getFirst();
        var old = actor.position();
        var velocity = actor.getDeltaMovement();
        var standing = actor.onGround();
        float oldHp = actor.getHealth();
        var layout = SkyEncounter.layout(cherry);
        for (boolean north : new boolean[]{true, false}) {
            // Verify statue anchor clears Cherry East Main Bridge (Z=24..28) and all strike zones sit in open air
            var statuePos = SkyAwakening.statueAnchor(cherry, north);
            if (cherry && north) {
                s.check(statuePos.z < 21.0, "Cherry north statue anchor must stay well north of East Bridge Z=24..28");
            }
            for (int pat = 0; pat < 4; pat++) {
                for (var z : SkyAwakening.strikeZones(cherry, north, pat)) {
                    s.check(level.isEmptyBlock(BlockPos.containing(z)),
                            "strike zone must not embed inside solid masonry cherry=" + cherry + " pat=" + pat + " at " + z);
                }
            }
            var extra = new SkyAwakening(level, s.world, UUID.randomUUID(), cherry, north);
            var startPad = extra.pads().get(north ? 0 : 2);
            var nextPad = extra.pads().get(north ? 2 : 0);
            var relayPad = cherry ? extra.pads().get(north ? 4 : 5) : extra.pads().get(north ? 4 : 6);
            var before = BlockPos.containing(startPad).below();
            var after = BlockPos.containing(nextPad).below();
            var beforeRelay = BlockPos.containing(relayPad).below();
            // Obstructed install must fall back cleanly without leaving sky-awakening.json on disk
            actor.setPos(startPad);
            actor.setOnGround(true);
            s.check(!extra.install(0) && java.nio.file.Files.notExists(s.world.resolve("sky-awakening.json")),
                    "obstructed awakening install must not leave orphaned sky-awakening.json");
            actor.setPos(old);
            s.check(extra.install(0), "strong cluster install north=" + north);
            SkyCityChecks.assertEndRodsSupported(s, level, extra.activeCells(), "awakening-" + (cherry ? "cherry-" : "cf-") + north);
            var gm = GameManager.get();
            net.minecraft.world.entity.item.ItemEntity drop = null;
            try {
                // Verify multi-island footprint installed (sanctum + wing 2nd entrances + relay) and shuttle stop sync
                s.check(RealmTerrain.supports(level, before)
                        && RealmTerrain.supports(level, beforeRelay)
                        && level.isEmptyBlock(after)
                        && SkyAwakening.preview(cherry, north).links().size() >= 3
                        && !SkyAwakening.preview(cherry, north).stops().isEmpty(),
                        "initial cluster open with dual entrances and stop preview");
                if (!cherry) {
                    var city = SkyCity.active(level);
                    s.check(city != null && city.islands().stream().allMatch(a ->
                            a.plan(SkyApproach.Entry.INNER, false) != null
                            && a.plan(SkyApproach.Entry.OUTER, false) != null)
                            && city.ferries().get(0).midStopEnabled() == north
                            && city.ferries().get(1).midStopEnabled() == !north,
                            "CF-1 permanent sub-islands retain dual entrances and shuttle mid-stops match formation");
                } else {
                    var ferryHost = SkyGarden.activeFerry(level);
                    s.check(ferryHost != null && ferryHost.ferry().midStopEnabled() == !north,
                            "Cherry ferry mid-stop activates only with south Mid-Ferry Docking Island");
                }
                var battle = gm.startSkyTrial();
                battle.awaken(extra);
                long base = gm.getMatchElapsedTicks(level.getGameTime());

                // 1. Wind pads work on both the shifting Sanctum and shifting Relay Island
                for (var pad : java.util.List.of(startPad, relayPad)) {
                    actor.setPos(pad);
                    actor.setOnGround(true);
                    actor.setDeltaMovement(Vec3.ZERO);
                    battle.tick(level, ++base);
                    var frame = battle.frame(actor.getUUID());
                    s.check(frame != null && frame.action() == Action.RISE
                            && SkyAwakening.unpackEnabled(frame.awakening())
                            && SkyAwakening.unpackNorth(frame.awakening()) == north,
                            "wind pad and awakening sync at " + pad);
                }

                // 2. Giant Statue Judgement Sweep telegraph -> impact damages inside zone only, zero Warden core duplication
                var strikeZone = SkyAwakening.strikeZones(cherry, north, extra.statuePattern()).getFirst();
                actor.setPos(strikeZone);
                actor.setOnGround(true);
                actor.setHealth(actor.getMaxHealth());
                actor.hurtTime = 0;
                actor.damageCooldownTime = 0;
                extra.tick(SkyAwakening.STATUE_INTERVAL, s.players);
                s.check(extra.statueState() == SkyAwakening.StatueState.JUDGEMENT_WARN
                        && SkyAwakening.unpackStatueState(extra.packState(SkyAwakening.STATUE_INTERVAL))
                                == SkyAwakening.StatueState.JUDGEMENT_WARN,
                        "giant statue enters 3s judgement warning");
                float beforeStrikeHp = actor.getHealth();
                extra.tick(SkyAwakening.STATUE_INTERVAL + SkyAwakening.STATUE_WARN - 1, s.players);
                s.check(actor.getHealth() == beforeStrikeHp, "no early statue strike before 3s warning expires");
                extra.tick(SkyAwakening.STATUE_INTERVAL + SkyAwakening.STATUE_WARN, s.players);
                s.check(actor.getHealth() < beforeStrikeHp && extra.statueStrikes() == 1,
                        "statue judgement hit occupant inside symmetric zone");
                actor.setHealth(actor.getMaxHealth());
                actor.hurtTime = 0;
                actor.damageCooldownTime = 0;

                // 3. Statue Resonance Conduit interaction (Action.STATUE): calms statue & grants tailwind without copying Warden core
                actor.setPos(extra.conduitPos());
                actor.setOnGround(true);
                actor.setDeltaMovement(Vec3.ZERO);
                long conduitTick = Math.max(base + 20, SkyAwakening.STATUE_INTERVAL + SkyAwakening.STATUE_WARN + 20);
                battle.tick(level, conduitTick);
                var conduitFrame = battle.frame(actor.getUUID());
                s.check(conduitFrame != null && conduitFrame.action() == Action.STATUE,
                        "expected Action.STATUE at active conduit, got " + conduitFrame);
                SkyBattle.request(actor, new SkyAction(conduitFrame.session(), conduitFrame.tick(), Action.STATUE));
                battle.tick(level, ++conduitTick);
                s.check(extra.statueState() == SkyAwakening.StatueState.RESONANT
                        && SkyAwakening.unpackCalmed(extra.packState(conduitTick))
                        && actor.hasEffect(MobEffects.SPEED),
                        "conduit attunement calmed giant statue and granted tailwind");

                // 4. Warning -> shuttle hold -> airborne/item occupant EVACUATING grace -> safe evacuation -> shift -> resume
                actor.setPos(startPad.add(0, 1.1, 0));
                actor.setOnGround(false);
                drop = new net.minecraft.world.entity.item.ItemEntity(
                        level, startPad.x, startPad.y + 0.2, startPad.z,
                        new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.AMETHYST_SHARD));
                level.addFreshEntity(drop);
                extra.tick(740, s.players);
                s.check(extra.shiftPhase() == SkyAwakening.ShiftPhase.WARNING, "8s rearrangement warning started");
                extra.tick(865, s.players);
                s.check(extra.shuttleHeld(), "shuttles held before island rearrangement");
                if (!cherry) {
                    var city = SkyCity.active(level);
                    s.check(city != null && city.ferries().stream().allMatch(SkyShuttle::shiftHeld),
                            "CF-1 ferries paused during shift");
                } else {
                    var ferryHost = SkyGarden.activeFerry(level);
                    s.check(ferryHost != null && ferryHost.ferry().shiftHeld(), "Cherry ferry paused during shift");
                }
                extra.tick(900, s.players);
                s.check(extra.northOpen() == north
                        && extra.shiftPhase() == SkyAwakening.ShiftPhase.EVACUATING
                        && RealmTerrain.supports(level, before) && level.isEmptyBlock(after),
                        "airborne occupant above departing island holds during 3s evacuation grace");
                // After 3s evacuation grace, airborne player & dropped item are relocated cleanly & shift completes
                extra.tick(900 + SkyAwakening.EVACUATE_GRACE, s.players);
                s.check(extra.northOpen() != north
                        && extra.shiftPhase() == SkyAwakening.ShiftPhase.STABLE
                        && !extra.shuttleHeld()
                        && !RealmTerrain.supports(level, before)
                        && !RealmTerrain.supports(level, beforeRelay)
                        && RealmTerrain.supports(level, after)
                        && actor.getY() >= 102.0 && actor.position().distanceToSqr(startPad) > 9.0
                        && drop.position().distanceToSqr(startPad) > 4.0,
                        "airborne player & item safely evacuated, cluster shifted, and shuttles resumed");
                drop.discard();
                drop = null;
                if (!cherry) {
                    var city = SkyCity.active(level);
                    s.check(city != null && city.ferries().stream().noneMatch(SkyShuttle::shiftHeld)
                            && city.ferries().get(0).midStopEnabled() == !north
                            && city.ferries().get(1).midStopEnabled() == north,
                            "CF-1 ferries resumed with updated mid-stop schedule after post-shift verification");
                } else {
                    var ferryHost = SkyGarden.activeFerry(level);
                    s.check(ferryHost != null && !ferryHost.ferry().shiftHeld()
                            && ferryHost.ferry().midStopEnabled() == north,
                            "Cherry ferry resumed with updated mid-stop schedule after post-shift verification");
                }

                // 5. Missed warning cannot remove deck instantaneously; full 160t notice required; zero duplicate Warden core
                actor.setPos(old);
                extra.tick(3300, s.players);
                s.check(extra.northOpen() != north && extra.shiftPhase() == SkyAwakening.ShiftPhase.WARNING,
                        "missed warning cannot drop island without full notice");
                extra.tick(3460, s.players);
                var combatBodies = level.getEntitiesOfClass(SkyCombat.class, new AABB(-60, 72, -60, 60, 145, 60));
                long wardenBodies = combatBodies.stream().filter(b -> b.position().distanceToSqr(layout.center()) < 1.0).count();
                s.check(extra.northOpen() == north
                        && extra.shiftCount() >= 2
                        && RealmTerrain.supports(level, before)
                        && RealmTerrain.supports(level, beforeRelay)
                        && RealmTerrain.supports(level, BlockPos.containing(layout.center()).below())
                        && wardenBodies <= 1
                        && battle.snapshot().health() == 8
                        && battle.snapshot().owner() == null,
                        "reverse shift complete with zero duplicate Warden core");
            } finally {
                if (drop != null) drop.discard();
                gm.stopSkyTrial();
                actor.removeEffect(MobEffects.SPEED);
                actor.setPos(old);
                actor.setOnGround(standing);
                actor.setDeltaMovement(velocity);
                actor.setHealth(oldHp);
                actor.hurtTime = 0;
                actor.damageCooldownTime = 0;
                s.check(extra.restore() && level.isEmptyBlock(before) && level.isEmptyBlock(after)
                        && level.isEmptyBlock(beforeRelay) && !extra.shuttleHeld(),
                        "retract both dynamic clusters cleanly");
                if (!cherry) {
                    var city = SkyCity.active(level);
                    s.check(city == null || city.ferries().stream().noneMatch(SkyShuttle::midStopEnabled),
                            "CF-1 ferry mid-stop reset on restore");
                } else {
                    var ferryHost = SkyGarden.activeFerry(level);
                    s.check(ferryHost == null || !ferryHost.ferry().midStopEnabled(),
                            "Cherry ferry mid-stop reset on restore");
                }
                s.check(s.server.saveEverything(true, true, true), "save awakening restore");
                extra.releaseAfterSave();
            }
        }
        Myriad.LOGGER.info("[realmfall-strong] cherry={} multi-island shift, dual entrances, statue judgement+conduit, evacuation, shuttle hold/resume, zero core dup, and restore verified", cherry);
    }
}
