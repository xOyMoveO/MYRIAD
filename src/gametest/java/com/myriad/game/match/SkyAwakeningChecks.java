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
            var extra = new SkyAwakening(level, s.world, UUID.randomUUID(), cherry, north);
            var startPad = extra.pads().get(north ? 0 : 2);
            var nextPad = extra.pads().get(north ? 2 : 0);
            var relayPad = cherry ? extra.pads().get(north ? 4 : 5) : extra.pads().get(north ? 4 : 6);
            var before = BlockPos.containing(startPad).below();
            var after = BlockPos.containing(nextPad).below();
            var beforeRelay = BlockPos.containing(relayPad).below();
            s.check(extra.install(0), "strong cluster install north=" + north);
            var gm = GameManager.get();
            try {
                // Verify multi-island footprint installed (sanctum + relay/cross-span islands) and permanent entrances intact
                s.check(RealmTerrain.supports(level, before)
                        && RealmTerrain.supports(level, beforeRelay)
                        && level.isEmptyBlock(after), "initial cluster open and opposite cluster retracted");
                if (!cherry) {
                    var city = SkyCity.active(level);
                    s.check(city != null && city.islands().stream().allMatch(a ->
                            a.plan(SkyApproach.Entry.INNER, false) != null
                            && a.plan(SkyApproach.Entry.OUTER, false) != null),
                            "all four CF-1 permanent sub-islands retain dual entrances");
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

                // 4. Warning -> shuttle hold -> occupied 3s EVACUATING grace -> safe evacuation -> rearrangement -> shuttle resume
                actor.setPos(startPad);
                actor.setOnGround(true);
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
                        "occupied island holds during 3s evacuation grace");
                // After 3s evacuation grace, lingering player is safely relocated to permanent deck & shift completes
                extra.tick(900 + SkyAwakening.EVACUATE_GRACE, s.players);
                s.check(extra.northOpen() != north
                        && extra.shiftPhase() == SkyAwakening.ShiftPhase.STABLE
                        && !extra.shuttleHeld()
                        && !RealmTerrain.supports(level, before)
                        && !RealmTerrain.supports(level, beforeRelay)
                        && RealmTerrain.supports(level, after)
                        && actor.getY() >= 102.0 && actor.position().distanceToSqr(startPad) > 9.0,
                        "lingering player safely evacuated, cluster shifted, and shuttles resumed");
                if (!cherry) {
                    var city = SkyCity.active(level);
                    s.check(city != null && city.ferries().stream().noneMatch(SkyShuttle::shiftHeld),
                            "CF-1 ferries resumed after post-shift verification");
                } else {
                    var ferryHost = SkyGarden.activeFerry(level);
                    s.check(ferryHost != null && !ferryHost.ferry().shiftHeld(),
                            "Cherry ferry resumed after post-shift verification");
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
                s.check(s.server.saveEverything(true, true, true), "save awakening restore");
                extra.releaseAfterSave();
            }
        }
        Myriad.LOGGER.info("[realmfall-strong] cherry={} multi-island shift, dual entrances, statue judgement+conduit, evacuation, shuttle hold/resume, zero core dup, and restore verified", cherry);
    }
}
