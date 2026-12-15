package com.myriad.game.hero.casters;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.sulan.ThousandWindDashSkill;
import com.myriad.character.skills.sulan.WindEyes;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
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
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Issue #239 focused checks for Thousand Wind Dash: shared pure route planner (12-degree aimed first eye,
 * sequential nearest remaining, tie-breakers, stop-at-blocked), locked route and 8-action-tick windup,
 * per-leg re-verification and wall stop, first-eye expiry during windup, half-rate windup interruption by
 * stun/silence/root, mid-leg root, same-leg path+burst damage dedupe, progressive >=4 action-tick advance
 * warning, final-eye-only twin wings (angle 361), root refusal, and mid-cast eye exclusion.
 */
public final class SulanUltDashChecks {
    private static final float BASE_HP = 10000f;
    private static final int FINAL_TICK = 162;
    private static final String SKILL = "g1_sulan_ua";
    private static final float BASE_DAMAGE = 125f;

    private final GameTestHelper h;
    private final boolean prevMod = ModState.isEnabled();
    private final boolean prevTraining = TrainingMode.isEnabled();
    private final boolean prevNoMana = TrainingMode.isNoMana();
    private final boolean prevNoCooldown = TrainingMode.isNoCooldown();
    private boolean enabledHere;
    private final List<ServerPlayer> actors = new ArrayList<>();
    private final List<ServerPlayer> levelPlayers = new ArrayList<>();
    private final List<ServerPlayer> viewerOnly = new ArrayList<>();
    private final Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
    private final Map<UUID, List<SoundCue>> sounds = new HashMap<>();
    private final Map<UUID, List<AbilityVfxPayload>> vfx = new HashMap<>();
    private final Map<UUID, Vec3> origins = new HashMap<>();
    private int arenaIndex;
    private boolean done;
    private boolean expiryChecked;

    private ServerPlayer aimDefaultActor, aimFarActor;
    private WindEyes.Eye defaultNear, defaultSide, defaultFar, farNear, farSide, farFar;
    private ServerPlayer tieActor;
    private WindEyes.Eye tieEye1, tieEye2, tieEye3;
    private Vec3 wall2Origin;
    private ServerPlayer wall2Actor;
    private WindEyes.Eye wall2Eye1, wall2Eye2, wall2Eye3;
    private Vec3 wallMidOrigin;
    private ServerPlayer wallMidActor;
    private WindEyes.Eye wallMidEye;
    private ServerPlayer expiryActor, expiryEnemy;
    private WindEyes.Eye expiryEye;
    private ServerPlayer halfStunActor, halfSilenceActor, halfRootActor;
    private ServerPlayer halfStunEnemy, halfSilenceEnemy, halfRootEnemy;
    private WindEyes.Eye halfStunEye, halfSilenceEye, halfRootEye;
    private ServerPlayer midCcActor;
    private WindEyes.Eye midCcEye;
    private ServerPlayer dedupeActor, dedupeEnemy;
    private WindEyes.Eye dedupeEye;
    private ServerPlayer warnActor;
    private WindEyes.Eye warnEye1, warnEye2, warnEye3;
    private ServerPlayer slowWarnActor;
    private WindEyes.Eye slowWarnEye1, slowWarnEye2;
    private ServerPlayer refuseActor;
    private WindEyes.Eye refuseEye;
    private ServerPlayer newEyeActor;
    private WindEyes.Eye newEye1, newEye2, lateEye;
    private long warnCastTick = -1;

    private SulanUltDashChecks(GameTestHelper h) {
        this.h = h;
    }

    public static void verify(GameTestHelper h) {
        new SulanUltDashChecks(h).start();
    }

    private void start() {
        if (!ModState.isEnabled() || !TrainingMode.isEnabled()) {
            enabledHere = true;
            ModState.setEnabled(true);
            TrainingMode.setEnabled(true);
            TrainingMode.setNoMana(false);
            TrainingMode.setNoCooldown(false);
        }
        try {
            setup();
            purePlanRouteChecks();
            for (int tick = 1; tick <= FINAL_TICK; tick++) {
                int age = tick;
                h.runAfterDelay(tick, () -> step(age));
            }
        } catch (Throwable failure) {
            cleanup();
            throw failure;
        }
    }

    private void setup() {
        // A1: default nearest by distance when aim is far outside the 12-degree cone.
        Vec3 defaultOrigin = arena();
        aimDefaultActor = hero(defaultOrigin, "sulan", Faction.GUARDIAN, false);
        learn(aimDefaultActor, 6);
        aimDefaultActor.setYRot(180);
        defaultNear = eye(aimDefaultActor, defaultOrigin.add(0, 0, 4));
        defaultSide = eye(aimDefaultActor, defaultOrigin.add(5, 0, 7));
        defaultFar = eye(aimDefaultActor, defaultOrigin.add(0, 0, 10));

        // A2: aiming at the far eye picks it first and reverses the final landing position.
        Vec3 farOrigin = arena();
        aimFarActor = hero(farOrigin, "sulan", Faction.GUARDIAN, false);
        learn(aimFarActor, 6);
        farNear = eye(aimFarActor, farOrigin.add(0, 0, 4));
        farSide = eye(aimFarActor, farOrigin.add(5, 0, 7));
        farFar = eye(aimFarActor, farOrigin.add(0, 0, 10));
        aimAt(aimFarActor, farFar.pos().add(0, 0.5, 0));

        // B: subsequent equal-distance eyes resolve by earlier createdAt then ascending id.
        Vec3 tieOrigin = arena();
        tieActor = hero(tieOrigin, "sulan", Faction.GUARDIAN, false);
        learn(tieActor, 6);
        tieActor.setYRot(180);
        tieEye1 = eye(tieActor, tieOrigin.add(0, 0, 4));
        tieEye2 = eye(tieActor, tieOrigin.add(-2, 0, 8));
        tieEye3 = eye(tieActor, tieOrigin.add(2, 0, 8));

        // C: level-only and entity passability walls.
        Vec3 clearOrigin = arena();
        h.assertTrue(ThousandWindDashSkill.hasClearLeg(h.getLevel(), clearOrigin, clearOrigin.add(0, 0, 8)),
                "Level-only hasClearLeg accepts an open lane");
        h.assertTrue(ThousandWindDashSkill.hasClearLeg(h.getLevel(), aimDefaultActor,
                        clearOrigin, clearOrigin.add(0, 0, 8)),
                "Entity hasClearLeg accepts an open lane");
        buildWall(clearOrigin, -1, 1, 4, 4, 0, 2);
        h.assertTrue(!ThousandWindDashSkill.hasClearLeg(h.getLevel(), clearOrigin, clearOrigin.add(0, 0, 8)),
                "Level-only hasClearLeg rejects a solid wall between endpoints");
        h.assertTrue(!ThousandWindDashSkill.hasClearLeg(h.getLevel(), aimDefaultActor,
                        clearOrigin, clearOrigin.add(0, 0, 8)),
                "Entity hasClearLeg rejects a solid wall between endpoints");

        // D: wall built during windup blocks leg 2 after the route was locked.
        wall2Origin = arena();
        wall2Actor = hero(wall2Origin, "sulan", Faction.GUARDIAN, false);
        learn(wall2Actor, 6);
        wall2Actor.setYRot(180);
        wall2Eye1 = eye(wall2Actor, wall2Origin.add(0, 0, 4));
        wall2Eye2 = eye(wall2Actor, wall2Origin.add(0, 0, 10));
        wall2Eye3 = eye(wall2Actor, wall2Origin.add(0, 0, 16));

        // D2: wall placed mid-leg stops at the last safe point without consuming the planned final eye.
        wallMidOrigin = arena();
        wallMidActor = hero(wallMidOrigin, "sulan", Faction.GUARDIAN, false);
        learn(wallMidActor, 6);
        wallMidActor.setYRot(180);
        wallMidEye = eye(wallMidActor, wallMidOrigin.add(0, 0, 6));

        // E: first eye expires during the 8-action-tick windup (spawned at setup, cast at tick 152).
        Vec3 expiryOrigin = arena();
        expiryActor = hero(expiryOrigin, "sulan", Faction.GUARDIAN, false);
        learn(expiryActor, 6);
        expiryActor.setYRot(180);
        expiryEnemy = hero(expiryOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
        expiryEye = eye(expiryActor, expiryOrigin.add(0, 0, 8));

        // F: 0.5x ActionTime windup interrupted by stun, silence and root.
        Vec3 stunOrigin = arena();
        halfStunActor = hero(stunOrigin, "sulan", Faction.GUARDIAN, false);
        learn(halfStunActor, 6);
        halfStunActor.setYRot(180);
        halfStunEnemy = hero(stunOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
        halfStunEye = eye(halfStunActor, stunOrigin.add(0, 0, 8));
        ActionTime.apply(halfStunActor.getUUID(), halfStunActor.getUUID(), "sulan_ult_half_stun",
                0.5, h.getLevel().getGameTime() + 80);

        Vec3 silenceOrigin = arena();
        halfSilenceActor = hero(silenceOrigin, "sulan", Faction.GUARDIAN, false);
        learn(halfSilenceActor, 6);
        halfSilenceActor.setYRot(180);
        halfSilenceEnemy = hero(silenceOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
        halfSilenceEye = eye(halfSilenceActor, silenceOrigin.add(0, 0, 8));
        ActionTime.apply(halfSilenceActor.getUUID(), halfSilenceActor.getUUID(), "sulan_ult_half_silence",
                0.5, h.getLevel().getGameTime() + 80);

        Vec3 rootOrigin = arena();
        halfRootActor = hero(rootOrigin, "sulan", Faction.GUARDIAN, false);
        learn(halfRootActor, 6);
        halfRootActor.setYRot(180);
        halfRootEnemy = hero(rootOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
        halfRootEye = eye(halfRootActor, rootOrigin.add(0, 0, 8));
        ActionTime.apply(halfRootActor.getUUID(), halfRootActor.getUUID(), "sulan_ult_half_root",
                0.5, h.getLevel().getGameTime() + 80);

        // F2: root applied mid-leg aborts at the current safe point.
        Vec3 midCcOrigin = arena();
        midCcActor = hero(midCcOrigin, "sulan", Faction.GUARDIAN, false);
        learn(midCcActor, 6);
        midCcActor.setYRot(0);
        midCcEye = eye(midCcActor, midCcOrigin.add(0, 0, 12));

        // G1: a target inside both path and eye burst takes damage once for that leg.
        Vec3 dedupeOrigin = arena();
        dedupeActor = hero(dedupeOrigin, "sulan", Faction.GUARDIAN, false);
        learn(dedupeActor, 6);
        dedupeActor.setYRot(0);
        dedupeEye = eye(dedupeActor, dedupeOrigin.add(0, 0, 8));
        dedupeEnemy = hero(dedupeOrigin.add(0, 0, 5), "shuo", Faction.DESTRUCTION, true);

        // G2: three short legs verify >=4 action-tick advance warning between leg launches.
        Vec3 warnOrigin = arena();
        warnActor = hero(warnOrigin, "sulan", Faction.GUARDIAN, false);
        learn(warnActor, 6);
        warnActor.setYRot(180);
        warnEye1 = eye(warnActor, warnOrigin.add(0, 0, 3));
        warnEye2 = eye(warnActor, warnOrigin.add(0, 0, 5));
        warnEye3 = eye(warnActor, warnOrigin.add(0, 0, 7));

        // G3: half-rate short legs keep >=4 action ticks (8 real ticks) between leg launches.
        Vec3 slowWarnOrigin = arena();
        slowWarnActor = hero(slowWarnOrigin, "sulan", Faction.GUARDIAN, false);
        learn(slowWarnActor, 6);
        slowWarnActor.setYRot(180);
        slowWarnEye1 = eye(slowWarnActor, slowWarnOrigin.add(0, 0, 3));
        slowWarnEye2 = eye(slowWarnActor, slowWarnOrigin.add(0, 0, 5));
        ActionTime.apply(slowWarnActor.getUUID(), slowWarnActor.getUUID(), "sulan_ult_slow_warn",
                0.5, h.getLevel().getGameTime() + 80);

        // H1: root refusal spends no mana and starts no cooldown.
        Vec3 refuseOrigin = arena();
        refuseActor = hero(refuseOrigin, "sulan", Faction.GUARDIAN, false);
        learn(refuseActor, 6);
        refuseActor.setYRot(180);
        refuseEye = eye(refuseActor, refuseOrigin.add(0, 0, 8));
        PlayerDataProvider.get(refuseActor).setBuff("g1_root", 20);

        // H2: an eye spawned mid-cast is not incorporated into the locked route.
        Vec3 newEyeOrigin = arena();
        newEyeActor = hero(newEyeOrigin, "sulan", Faction.GUARDIAN, false);
        learn(newEyeActor, 6);
        newEyeActor.setYRot(180);
        newEye1 = eye(newEyeActor, newEyeOrigin.add(0, 0, 4));
        newEye2 = eye(newEyeActor, newEyeOrigin.add(0, 0, 10));
    }

    private void purePlanRouteChecks() {
        Vec3 caster = new Vec3(0, 0, 0);
        Vec3 eyeLevel = new Vec3(0, 0.5, 0);
        ThousandWindDashSkill.LegPassable open = (from, to) -> true;

        h.assertTrue(ThousandWindDashSkill.planRoute(caster, eyeLevel, new Vec3(0, 0, 1),
                List.of(), 100, open, open).isEmpty(), "planRoute returns empty for no candidates");

        var expired = ref(1, 0, 0, 4, 10, 100);
        h.assertTrue(ThousandWindDashSkill.planRoute(caster, eyeLevel, new Vec3(0, 0, 1),
                List.of(expired), 100, open, open).isEmpty(),
                "planRoute skips an eye expiring at now (now >= expiresAt)");

        var tooFar = ref(2, 0, 0, 18.5, 10, 200);
        h.assertTrue(ThousandWindDashSkill.planRoute(caster, eyeLevel, new Vec3(0, 0, 1),
                List.of(tooFar), 100, open, open).isEmpty(),
                "planRoute rejects a candidate beyond 18 blocks from the caster");
        var atRange = ref(3, 0, 0, 18.0, 10, 200);
        var boundary = ThousandWindDashSkill.planRoute(caster, eyeLevel, new Vec3(0, 0, 1),
                List.of(atRange), 100, open, open);
        h.assertTrue(boundary.size() == 1 && boundary.getFirst().id() == 3,
                "planRoute includes a candidate exactly 18 blocks away");

        var blockedFirst = ref(4, 0, 0, 6, 10, 200);
        h.assertTrue(ThousandWindDashSkill.planRoute(caster, eyeLevel, new Vec3(0, 0, 1),
                List.of(blockedFirst), 100, (from, to) -> false, open).isEmpty(),
                "planRoute excludes a candidate whose first leg is obstructed");

        Vec3 eyeHeight = new Vec3(0, 1.62, 0);
        var eyeNear = ref(1, 0, 0, 4, 10, 200);
        var eyeFar = ref(2, 0, 0, 10, 11, 200);
        var eyeSide = ref(3, 5, 0, 7, 12, 200);
        List<WindEyes.EyeRef> trio = List.of(eyeNear, eyeFar, eyeSide);
        var away = ids(ThousandWindDashSkill.planRoute(caster, eyeHeight, new Vec3(0, 0, -1),
                trio, 100, open, open));
        h.assertTrue(away.equals(List.of(1, 3, 2)),
                "Looking away selects the nearest valid eye first then nearest remaining: " + away);
        Vec3 farAim = eyeFar.pos().add(0, 0.5, 0).subtract(eyeHeight).normalize();
        var aimed = ids(ThousandWindDashSkill.planRoute(caster, eyeHeight, farAim,
                trio, 100, open, open));
        h.assertTrue(aimed.equals(List.of(2, 3, 1)),
                "Aiming within 12 degrees of the far eye selects it first and reverses the final eye: " + aimed);

        // Cone versus nearest: near off-axis ~12.7 degrees is outside the cone, far on-axis is inside.
        var offAxisNear = ref(10, 0.9, 0, 4, 10, 200);
        var onAxisFar = ref(11, 0, 0, 10, 11, 200);
        var conePick = ids(ThousandWindDashSkill.planRoute(caster, eyeLevel, new Vec3(0, 0, 1),
                List.of(offAxisNear, onAxisFar), 100, open, open));
        h.assertTrue(conePick.getFirst() == 11,
                "Candidate outside the 12-degree cone yields to the in-cone candidate: " + conePick);
        var fallbackPick = ids(ThousandWindDashSkill.planRoute(caster, eyeLevel, new Vec3(0, 0, -1),
                List.of(offAxisNear, onAxisFar), 100, open, open));
        h.assertTrue(fallbackPick.getFirst() == 10,
                "With no in-cone candidates the nearest valid eye wins regardless of angle: " + fallbackPick);

        // Equal angle tie breaks by distance before creation order/id.
        var angleSameNear = ref(20, 0, 0, 4, 20, 200);
        var angleSameFar = ref(4, 0, 0, 8, 10, 200);
        var distanceTie = ids(ThousandWindDashSkill.planRoute(caster, eyeLevel, new Vec3(0, 0, 1),
                List.of(angleSameFar, angleSameNear), 100, open, open));
        h.assertTrue(distanceTie.getFirst() == 20,
                "Equal angular deviation breaks by nearest distance before creation order: " + distanceTie);

        // Angle difference within 1e-5 rad also breaks by distance.
        var tinyAngleNearer = ref(21, 1.0E-6, 0, 4, 20, 200);
        var exactAngleFarther = ref(12, 0, 0, 4.1, 10, 200);
        var angleEpsilon = ids(ThousandWindDashSkill.planRoute(caster, eyeLevel, new Vec3(0, 0, 1),
                List.of(exactAngleFarther, tinyAngleNearer), 100, open, open));
        h.assertTrue(angleEpsilon.getFirst() == 21,
                "Angular differences within 1e-5 rad resolve by nearest distance: " + angleEpsilon);

        // Equal angle and distance: earlier createdAt, then ascending id.
        var createdEarlier = ref(99, 0, 0, 4, 10, 200);
        var createdLater = ref(2, 0, 0, 4, 11, 200);
        var createdTie = ids(ThousandWindDashSkill.planRoute(caster, eyeLevel, new Vec3(0, 0, 1),
                List.of(createdLater, createdEarlier), 100, open, open));
        h.assertTrue(createdTie.getFirst() == 99,
                "Equal angle and distance break by earlier createdAt before id: " + createdTie);
        var idLower = ref(15, 0, 0, 4, 10, 200);
        var idHigher = ref(30, 0, 0, 4, 10, 200);
        var idTie = ids(ThousandWindDashSkill.planRoute(caster, eyeLevel, new Vec3(0, 0, 1),
                List.of(idHigher, idLower), 100, open, open));
        h.assertTrue(idTie.getFirst() == 15,
                "Equal angle, distance and createdAt break by ascending id: " + idTie);

        // Subsequent leg ties: equal distance uses earlier createdAt, then id.
        var first = ref(1, 0, 0, 4, 1, 200);
        var laterCreated = ref(3, 2, 0, 8, 20, 200);
        var earlierCreated = ref(4, -2, 0, 8, 10, 200);
        var nextCreatedOrder = ids(ThousandWindDashSkill.planRoute(caster, eyeLevel, new Vec3(0, 0, 1),
                List.of(first, laterCreated, earlierCreated), 100, open, open));
        h.assertTrue(nextCreatedOrder.equals(List.of(1, 4, 3)),
                "Subsequent equal-distance legs choose earlier createdAt: " + nextCreatedOrder);
        var nextLowId = ref(3, 2, 0, 8, 10, 200);
        var nextHighId = ref(4, -2, 0, 8, 10, 200);
        var nextIdOrder = ids(ThousandWindDashSkill.planRoute(caster, eyeLevel, new Vec3(0, 0, 1),
                List.of(first, nextHighId, nextLowId), 100, open, open));
        h.assertTrue(nextIdOrder.equals(List.of(1, 3, 4)),
                "Subsequent equal-distance and equal-createdAt legs choose ascending id: " + nextIdOrder);

        // Next-leg passability skips blocked candidates; no passable candidate stops the route at the last eye.
        var nextNear = ref(2, 0, 0, 8, 10, 200);
        var nextFar = ref(3, 0, 0, 12, 11, 200);
        var partial = ids(ThousandWindDashSkill.planRoute(caster, eyeLevel, new Vec3(0, 0, 1),
                List.of(first, nextNear, nextFar), 100, open,
                (from, to) -> Math.abs(to.z - 8.0) > 0.5));
        h.assertTrue(partial.equals(List.of(1, 3)),
                "Blocked nearer subsequent leg is skipped by the planner for the next passable candidate: " + partial);
        var stopped = ids(ThousandWindDashSkill.planRoute(caster, eyeLevel, new Vec3(0, 0, 1),
                List.of(first, nextNear, nextFar), 100, open, (from, to) -> false));
        h.assertTrue(stopped.equals(List.of(1)),
                "When no remaining candidate is passable the route stops at the first eye: " + stopped);

        // Initial pool excludes eyes obstructed from the caster even if reachable from the first eye.
        var reachableButInitiallyBlocked = ref(5, 0, 0, 15, 12, 200);
        var validMid = ref(6, 0, 0, 10, 11, 200);
        var poolFilter = ids(ThousandWindDashSkill.planRoute(caster, eyeLevel, new Vec3(0, 0, 1),
                List.of(first, validMid, reachableButInitiallyBlocked), 100,
                (from, to) -> to.z < 14, open));
        h.assertTrue(poolFilter.equals(List.of(1, 6)),
                "Initial pool excludes initially obstructed eyes from later legs: " + poolFilter);

        var four = List.of(ref(1, 0, 0, 2, 1, 200), ref(2, 0, 0, 4, 2, 200),
                ref(3, 0, 0, 6, 3, 200), ref(4, 0, 0, 8, 4, 200));
        var capped = ids(ThousandWindDashSkill.planRoute(caster, eyeLevel, new Vec3(0, 0, 1),
                four, 100, open, open));
        h.assertTrue(capped.size() == ThousandWindDashSkill.MAX_EYES && capped.equals(List.of(1, 2, 3)),
                "Route is capped at MAX_EYES=3: " + capped);
    }

    private void step(int age) {
        if (done) return;
        try {
            for (ServerPlayer p : actors) {
                if (AbilityRuntime.moving(p) && p.getDeltaMovement().lengthSqr() > 1.0E-12) {
                    p.move(MoverType.SELF, p.getDeltaMovement());
                    p.setOnGround(true);
                }
                AbilityRuntime.tick(p);
            }
            if (age == 1) castInitial();
            if (age == 2) {
                h.assertTrue(WindEyes.lockedFirstEyeId(aimDefaultActor) == defaultNear.id(),
                        "Default-looking cast locks the nearest eye as first: " + WindEyes.lockedFirstEyeId(aimDefaultActor)
                                + " expected=" + defaultNear.id());
                h.assertTrue(WindEyes.lockedFirstEyeId(aimFarActor) == farFar.id(),
                        "Aimed cast locks the far eye within 12 degrees as first: " + WindEyes.lockedFirstEyeId(aimFarActor)
                                + " expected=" + farFar.id());
                h.assertTrue(WindEyes.lockedFirstEyeId(tieActor) == tieEye1.id(),
                        "Tie fixture locks its nearest first eye during windup");
                h.assertTrue(PlayerDataProvider.get(aimDefaultActor).getMana() == 540
                                && PlayerDataProvider.get(aimDefaultActor).getCooldown(SKILL) > 0,
                        "Submission pays normal mana and cooldown before the windup completes");
                assertRefused("Root refusal", refuseActor, 700, 0);
                buildWall(wall2Origin, -2, 2, 7, 7, 0, 2);
            }
            if (age == 4) {
                lateEye = WindEyes.spawnAt(newEyeActor, newEyeActor.position().add(0, 0, 6));
                h.assertTrue(lateEye != null, "Mid-cast third eye spawns during windup");
                h.assertTrue(WindEyes.lockedFirstEyeId(newEyeActor) == newEye1.id(),
                        "Spawning a new eye mid-windup does not change the locked first eye");
            }
            if (age == 5) {
                h.assertTrue(AbilityRuntime.channeling(halfStunActor)
                                && AbilityRuntime.channeling(halfSilenceActor)
                                && AbilityRuntime.channeling(halfRootActor),
                        "Half-rate windups are still channeling at real tick 5 (action tick 2 of 8)");
                PlayerDataProvider.get(halfStunActor).setBuff("g1_stun", 20);
                SilenceSystem.apply(halfSilenceActor, 20);
                PlayerDataProvider.get(halfRootActor).setBuff("g1_root", 20);
            }
            if (age == 8) {
                assertHalfInterrupted("Stun", halfStunActor, halfStunEye, halfStunEnemy);
                assertHalfInterrupted("Silence", halfSilenceActor, halfSilenceEye, halfSilenceEnemy);
                assertHalfInterrupted("Root", halfRootActor, halfRootEye, halfRootEnemy);
            }
            if (age == 9) {
                buildWall(wallMidOrigin, -2, 2, 5, 5, 0, 2);
            }
            if (age == 10) {
                PlayerDataProvider.get(midCcActor).setBuff("g1_root", 20);
            }
            if (age == 14) {
                double advanced = midCcActor.position().distanceTo(originOf(midCcActor));
                h.assertTrue(advanced > 4.0 && advanced < 8.0,
                        "Mid-leg root stops the dash at the current safe point: advanced=" + advanced);
                h.assertTrue(WindEyes.count(midCcActor) == 1
                                && WindEyes.active(midCcActor).stream().anyMatch(e -> e.id() == midCcEye.id()),
                        "Mid-leg root keeps the unreached eye unconsumed");
                h.assertTrue(chainBursts(midCcActor).isEmpty(), "Mid-leg root never detonates the eye or shows twin wings");
                h.assertTrue(WindEyes.lockedFirstEyeId(midCcActor) == 0, "Mid-leg root clears the locked first eye");
                assertPaidNoRefund("Mid-leg root", midCcActor);
                h.assertTrue(cueCount(midCcActor, "sulan_ult_interrupt") == 1, "Mid-leg root plays ult_interrupt once");
                h.assertTrue(cueCount(midCcActor, "sulan_dash1") == 1 && cueCount(midCcActor, "sulan_dash2") == 0,
                        "Mid-leg root only starts the first leg sound");
                h.assertTrue(hasCancelSkill(midCcActor), "Mid-leg root cancels unrealized telegraphs");
            }
            if (age == 20) {
                assertWallBlockedSecondLeg();
            }
            if (age == 30) {
                assertAimedRoutes();
                assertTieRuntimeOrder();
                assertDedupeSameLeg();
                assertNewEyeExcluded();
                assertMidLegWall();
            }
            if (age == 34) {
                assertWarningTiming(warnActor, false, warnEye1, warnEye2, warnEye3);
                assertWarningTiming(slowWarnActor, true, slowWarnEye1, slowWarnEye2, null);
            }
            if (age == 152) {
                SkillSystem.cast(expiryActor, CharacterType.SLOT_R);
            }
            if (age == 153) {
                h.assertTrue(WindEyes.lockedFirstEyeId(expiryActor) == expiryEye.id()
                                && AbilityRuntime.channeling(expiryActor),
                        "Expiry fixture locks first eye and enters windup before the eye expires");
            }
            if (age == 161) {
                assertExpiryAbort();
                expiryChecked = true;
            }
            if (age == FINAL_TICK) {
                h.assertTrue(expiryChecked, "Expiry scenario completed before the final tick");
                cleanup();
                System.out.println("[MYRIAD-SULAN-ULT-DASH] PASS: pure route planner, 12-degree aimed first eye, "
                        + "tie-breakers, locked route/windup, leg-2 wall stop, mid-leg wall safe stop, eye expiry, "
                        + "half-rate stun/silence/root interrupt, mid-leg root, same-leg dedupe, >=4 action-tick "
                        + "advance warning, final-eye twin wings, root refusal and mid-cast eye exclusion");
            }
        } catch (Throwable failure) {
            cleanup();
            throw failure;
        }
    }

    private void castInitial() {
        SkillSystem.cast(aimDefaultActor, CharacterType.SLOT_R);
        SkillSystem.cast(aimFarActor, CharacterType.SLOT_R);
        SkillSystem.cast(tieActor, CharacterType.SLOT_R);
        SkillSystem.cast(wall2Actor, CharacterType.SLOT_R);
        SkillSystem.cast(wallMidActor, CharacterType.SLOT_R);
        SkillSystem.cast(halfStunActor, CharacterType.SLOT_R);
        SkillSystem.cast(halfSilenceActor, CharacterType.SLOT_R);
        SkillSystem.cast(halfRootActor, CharacterType.SLOT_R);
        SkillSystem.cast(midCcActor, CharacterType.SLOT_R);
        SkillSystem.cast(dedupeActor, CharacterType.SLOT_R);
        SkillSystem.cast(warnActor, CharacterType.SLOT_R);
        warnCastTick = h.getLevel().getGameTime();
        SkillSystem.cast(slowWarnActor, CharacterType.SLOT_R);
        SkillSystem.cast(refuseActor, CharacterType.SLOT_R);
        SkillSystem.cast(newEyeActor, CharacterType.SLOT_R);
    }

    private void assertHalfInterrupted(String label, ServerPlayer actor, WindEyes.Eye eye, ServerPlayer enemy) {
        h.assertTrue(!AbilityRuntime.channeling(actor) && WindEyes.lockedFirstEyeId(actor) == 0,
                label + " interrupts the half-rate windup and clears the first-eye lock");
        h.assertTrue(actor.position().distanceTo(originOf(actor)) < 0.05,
                label + " interruption causes zero movement");
        h.assertTrue(WindEyes.count(actor) == 1 && WindEyes.active(actor).stream().anyMatch(e -> e.id() == eye.id()),
                label + " interruption keeps the unconsumed eye active");
        h.assertTrue(chainBursts(actor).isEmpty(), label + " interruption produces no burst or twin wings");
        near(BASE_HP - enemy.getHealth(), 0.0, 0.01, label + " interruption deals zero damage");
        assertPaidNoRefund(label, actor);
        h.assertTrue(cueCount(actor, "sulan_ult_windup") == 1 && cueCount(actor, "sulan_ult_interrupt") == 1,
                label + " interruption plays windup then ult_interrupt");
        h.assertTrue(cueCount(actor, "sulan_dash1") == 0, label + " interruption never launches leg 1");
        h.assertTrue(hasCancelSkill(actor), label + " interruption cancels unrealized telegraphs");
    }

    private void assertWallBlockedSecondLeg() {
        h.assertTrue(wall2Actor.position().distanceTo(wall2Eye1.pos()) < 0.25,
                "Leg 1 completes at eye 1 before leg 2 is re-verified: pos=" + wall2Actor.position()
                        + " eye1=" + wall2Eye1.pos());
        h.assertTrue(wall2Actor.position().distanceTo(wall2Eye2.pos()) > 3.0
                        && wall2Actor.position().distanceTo(wall2Eye3.pos()) > 3.0,
                "Blocked leg 2 stops immediately and never skips to eye 2 or eye 3");
        var remaining = WindEyes.active(wall2Actor);
        h.assertTrue(remaining.size() == 2
                        && remaining.stream().anyMatch(e -> e.id() == wall2Eye2.id())
                        && remaining.stream().anyMatch(e -> e.id() == wall2Eye3.id()),
                "Wall-blocked leg 2 leaves eye 2 and eye 3 unconsumed: " + remaining);
        h.assertTrue(WindEyes.lastRemovalReason(wall2Actor) == WindEyes.RemovalReason.DETONATED
                        && WindEyes.lastRemovedId(wall2Actor) == wall2Eye1.id(),
                "Only eye 1 is detonated before the leg-2 wall stop");
        h.assertTrue(WindEyes.lockedFirstEyeId(wall2Actor) == 0, "Wall-blocked leg 2 clears the locked first eye");
        var bursts = chainBursts(wall2Actor);
        h.assertTrue(bursts.size() == 1 && bursts.getFirst().angle() == 360f
                        && bursts.getFirst().from().distanceTo(wall2Eye1.pos().add(0, 0.08, 0)) < 0.1,
                "Wall-blocked leg 2 emits only eye 1's non-final burst (angle 360, no twin wings): " + bursts);
        h.assertTrue(bursts.stream().noneMatch(p -> p.angle() == 361f),
                "Aborted chain never emits final-eye twin wings (angle 361)");
        h.assertTrue(cueCount(wall2Actor, "sulan_dash1") == 1 && cueCount(wall2Actor, "sulan_dash2") == 0,
                "Blocked leg 2 never plays its dash sound");
        h.assertTrue(cueCount(wall2Actor, "sulan_ult_interrupt") == 1,
                "Blocked leg 2 plays the interrupt cue");
        h.assertTrue(hasCancelSkill(wall2Actor), "Blocked leg 2 cancels unrealized telegraphs");
        h.assertTrue(warnings(wall2Actor).size() == 2,
                "Leg 1 and committed leg 2 warnings were issued before the leg-2 abort: " + warnings(wall2Actor).size());
        assertPaidNoRefund("Blocked leg 2", wall2Actor);
    }

    private void assertMidLegWall() {
        double advanced = wallMidActor.position().distanceTo(originOf(wallMidActor));
        h.assertTrue(advanced > 3.0 && advanced < 5.2,
                "Mid-leg wall stops at the last safe point before the wall: advanced=" + advanced);
        var remaining = WindEyes.active(wallMidActor);
        h.assertTrue(remaining.size() == 1 && remaining.getFirst().id() == wallMidEye.id(),
                "Mid-leg wall keeps the planned final eye unconsumed: " + remaining);
        h.assertTrue(WindEyes.lastRemovalReason(wallMidActor) == WindEyes.RemovalReason.NONE,
                "Mid-leg wall records no detonation");
        h.assertTrue(WindEyes.lockedFirstEyeId(wallMidActor) == 0, "Mid-leg wall clears the locked first eye");
        h.assertTrue(chainBursts(wallMidActor).isEmpty(),
                "Mid-leg wall emits no burst and no final-eye twin wings for the unreached final eye");
        h.assertTrue(cueCount(wallMidActor, "sulan_dash1") == 1 && cueCount(wallMidActor, "sulan_dash2") == 0,
                "Mid-leg wall never launches a second leg");
        h.assertTrue(cueCount(wallMidActor, "sulan_ult_interrupt") == 1,
                "Mid-leg wall abort plays the interrupt cue");
        h.assertTrue(hasCancelSkill(wallMidActor), "Mid-leg wall abort cancels unrealized telegraphs");
        assertPaidNoRefund("Mid-leg wall", wallMidActor);
    }

    private void assertExpiryAbort() {
        h.assertTrue(expiryActor.position().distanceTo(originOf(expiryActor)) < 0.05,
                "Eye expiry during windup aborts with zero movement");
        near(BASE_HP - expiryEnemy.getHealth(), 0.0, 0.01,
                "Eye expiry during windup deals zero damage");
        h.assertTrue(WindEyes.count(expiryActor) == 0, "Expired first eye is removed before launch");
        h.assertTrue(WindEyes.lastRemovalReason(expiryActor) == WindEyes.RemovalReason.EXPIRED
                        && WindEyes.lastRemovedId(expiryActor) == expiryEye.id(),
                "Expiry fixture records EXPIRED for the locked first eye");
        h.assertTrue(WindEyes.lockedFirstEyeId(expiryActor) == 0
                        && WindEyes.snapshotFor(expiryActor, expiryActor, 1).lockedFirstEyeId() == 0,
                "Eye expiry during windup clears the locked first eye in snapshots");
        assertPaidNoRefund("Eye expiry", expiryActor);
        h.assertTrue(cueCount(expiryActor, "sulan_ult_windup") == 1
                        && cueCount(expiryActor, "sulan_ult_interrupt") == 1
                        && cueCount(expiryActor, "sulan_dash1") == 0,
                "Eye expiry during windup plays windup + interrupt with no dash");
        h.assertTrue(chainBursts(expiryActor).isEmpty(), "Eye expiry during windup emits no burst");
        h.assertTrue(hasCancelSkill(expiryActor), "Eye expiry during windup cancels warning telegraphs");
    }

    private void assertAimedRoutes() {
        assertRoute("Default-looking", aimDefaultActor, List.of(defaultNear, defaultSide, defaultFar),
                defaultFar.pos(), List.of(360f, 360f, 361f));
        assertRoute("Aimed far", aimFarActor, List.of(farFar, farSide, farNear),
                farNear.pos(), List.of(360f, 360f, 361f));
        h.assertTrue(aimDefaultActor.position().distanceTo(defaultFar.pos()) < 0.25
                        && aimFarActor.position().distanceTo(farNear.pos()) < 0.25
                        && defaultFar.pos().distanceTo(farNear.pos()) > 4.0,
                "Aimed far route lands at a different final eye than the default route");
    }

    private void assertRoute(String label, ServerPlayer actor, List<WindEyes.Eye> expectedOrder,
                             Vec3 expectedFinalPos, List<Float> expectedAngles) {
        h.assertTrue(WindEyes.count(actor) == 0
                        && PlayerDataProvider.get(actor).getBuff(WindEyes.COUNTER_KEY) == 0,
                label + " detonates all three planned eyes");
        h.assertTrue(actor.position().distanceTo(expectedFinalPos) < 0.25,
                label + " lands at the planned final eye: pos=" + actor.position() + " expected=" + expectedFinalPos);
        var bursts = chainBursts(actor);
        h.assertTrue(bursts.size() == expectedOrder.size(),
                label + " emits one chain burst per eye: expected=" + expectedOrder.size() + " actual=" + bursts.size());
        for (int i = 0; i < expectedOrder.size(); i++) {
            Vec3 expected = expectedOrder.get(i).pos().add(0, 0.08, 0);
            h.assertTrue(bursts.get(i).from().distanceTo(expected) < 0.1,
                    label + " burst " + i + " occurs at planned eye position: from=" + bursts.get(i).from()
                            + " expected=" + expected);
            near(bursts.get(i).angle(), expectedAngles.get(i), 0.01,
                    label + " burst " + i + " final-eye angle marker");
        }
        h.assertTrue(bursts.stream().filter(p -> p.angle() == 361f).count() == 1,
                label + " shows twin-wing finish only once on the planned final eye");
        assertPaidNoRefund(label, actor);
        h.assertTrue(cueCount(actor, "sulan_ult_windup") == 1, label + " plays ult_windup");
        for (int leg = 1; leg <= 3; leg++) {
            var cue = lastCue(actor, "sulan_dash" + leg);
            h.assertTrue(cue != null, label + " plays dash" + leg);
            near(cue.volume(), 0.72, 0.001, label + " dash" + leg + " volume");
            near(cue.pitch(), 1.0f + (leg - 1) * 0.06f, 0.002, label + " dash" + leg + " pitch");
        }
    }

    private void assertTieRuntimeOrder() {
        var bursts = chainBursts(tieActor);
        h.assertTrue(WindEyes.count(tieActor) == 0 && bursts.size() == 3,
                "Equal-distance tie fixture detonates all three eyes");
        List<WindEyes.Eye> expected = List.of(tieEye1, tieEye2, tieEye3);
        for (int i = 0; i < expected.size(); i++) {
            h.assertTrue(bursts.get(i).from().distanceTo(expected.get(i).pos().add(0, 0.08, 0)) < 0.1,
                    "Equal-distance subsequent leg preserves earlier createdAt/id order at burst " + i
                            + ": actual=" + bursts.get(i).from() + " expected=" + expected.get(i).pos());
        }
        near(bursts.getLast().angle(), 361f, 0.01, "Tie fixture marks only the last eye with twin wings");
        h.assertTrue(tieActor.position().distanceTo(tieEye3.pos()) < 0.25,
                "Tie fixture lands at the last eye in deterministic order");
    }

    private void assertDedupeSameLeg() {
        h.assertTrue(WindEyes.count(dedupeActor) == 0, "Dedupe fixture detonates its single eye");
        near(BASE_HP - dedupeEnemy.getHealth(), BASE_DAMAGE, 0.15,
                "Target inside both path and eye burst takes damage only once for that leg");
        near(speedRatio(dedupeEnemy), 0.70, 0.03, "Same-leg hit applies the 30% slow");
        var bursts = chainBursts(dedupeActor);
        h.assertTrue(bursts.size() == 1 && bursts.getFirst().angle() == 361f,
                "Single planned eye is the final eye and shows twin wings once");
    }

    private void assertNewEyeExcluded() {
        h.assertTrue(lateEye != null, "Mid-cast eye spawned");
        h.assertTrue(newEyeActor.position().distanceTo(newEye2.pos()) < 0.25,
                "Locked route ignores a closer eye spawned mid-cast and lands at the original final eye: pos="
                        + newEyeActor.position() + " expected=" + newEye2.pos());
        var active = WindEyes.active(newEyeActor);
        h.assertTrue(active.size() == 1 && active.getFirst().id() == lateEye.id(),
                "Mid-cast eye remains unconsumed after the locked route completes: " + active);
        h.assertTrue(WindEyes.lastRemovalReason(newEyeActor) == WindEyes.RemovalReason.DETONATED
                        && WindEyes.lastRemovedId(newEyeActor) == newEye2.id(),
                "Locked route detonates the originally planned final eye");
        var bursts = chainBursts(newEyeActor);
        h.assertTrue(bursts.size() == 2
                        && bursts.get(0).from().distanceTo(newEye1.pos().add(0, 0.08, 0)) < 0.1
                        && bursts.get(1).from().distanceTo(newEye2.pos().add(0, 0.08, 0)) < 0.1,
                "Locked route bursts follow the initial two-eye plan without the mid-cast eye");
        var beams = warnings(newEyeActor);
        h.assertTrue(beams.size() == 2, "Locked route issues two leg warnings: " + beams.size());
        h.assertTrue(beams.get(1).to().distanceTo(newEye2.pos().add(0, 0.25, 0)) < 0.1,
                "Second leg warning points directly at the originally planned eye 2");
        h.assertTrue(beams.stream().noneMatch(p -> p.to().distanceTo(lateEye.pos().add(0, 0.25, 0)) < 0.5),
                "Mid-cast eye never gets a warning telegraph because it is not in the locked route");
    }

    private void assertWarningTiming(ServerPlayer actor, boolean halfRate, WindEyes.Eye eye1, WindEyes.Eye eye2,
                                     WindEyes.Eye eye3) {
        String label = halfRate ? "Half-rate warning" : "Short-leg warning";
        int expectedLegs = eye3 == null ? 2 : 3;
        var bursts = chainBursts(actor);
        h.assertTrue(bursts.size() == expectedLegs, label + " emits one burst per planned leg: " + bursts.size());
        near(bursts.getLast().angle(), 361f, 0.01, label + " finishes with twin wings only on the final eye");
        var beams = warnings(actor);
        h.assertTrue(beams.size() == expectedLegs, label + " reveals one leg warning per leg: " + beams.size());
        var rings = warningRings(actor);
        h.assertTrue(rings.size() == expectedLegs, label + " adds one eye warning ring per leg: " + rings.size());
        h.assertTrue(beams.getFirst().started() == warnCastTick && !halfRate
                        || halfRate && beams.getFirst().started() > 0,
                label + " first warning starts with cast submission");
        near(beams.getFirst().radius(), (float) ThousandWindDashSkill.PATH_RADIUS, 0.001,
                label + " warning beam half-width");
        near(beams.getFirst().angle(), 359f, 0.01, label + " warning beam dashed-marker angle");
        near(rings.getFirst().radius(), (float) ThousandWindDashSkill.IMPACT_RADIUS, 0.001,
                label + " warning ring burst radius");
        near(rings.getFirst().angle(), 359f, 0.01, label + " warning ring dashed-marker angle");

        long dash1 = cueTick(actor, "sulan_dash1");
        long dash2 = cueTick(actor, "sulan_dash2");
        h.assertTrue(dash1 > 0 && dash2 > dash1, label + " leg 1 and leg 2 launch sounds exist");
        long minRealLead = halfRate ? ThousandWindDashSkill.MIN_LEG_WARNING_ACTION_TICKS * 2L
                : ThousandWindDashSkill.MIN_LEG_WARNING_ACTION_TICKS;
        h.assertTrue(beams.get(1).started() == dash1,
                label + " next-leg warning is revealed when the previous leg starts: warn="
                        + beams.get(1).started() + " dash1=" + dash1);
        h.assertTrue(dash2 - dash1 >= minRealLead,
                label + " enforces at least 4 action ticks (real ticks=" + minRealLead
                        + ") of advance warning before leg 2: lead=" + (dash2 - dash1));
        h.assertTrue(dash2 - beams.get(1).started() >= minRealLead,
                label + " leg 2 warning leads its launch by at least 4 action ticks");
        if (expectedLegs == 3) {
            long dash3 = cueTick(actor, "sulan_dash3");
            h.assertTrue(dash3 > dash2, label + " leg 3 launch sound exists");
            h.assertTrue(beams.get(2).started() == dash2,
                    label + " leg 3 warning is revealed when leg 2 starts: warn="
                            + beams.get(2).started() + " dash2=" + dash2);
            h.assertTrue(dash3 - dash2 >= minRealLead,
                    label + " leg 3 warning leads its launch by at least 4 action ticks: lead=" + (dash3 - dash2));
            h.assertTrue(cueCount(actor, "sulan_ult_turn") == 2,
                    label + " plays the turn cue on both leg transitions");
        } else {
            h.assertTrue(cueCount(actor, "sulan_ult_turn") == 1,
                    label + " plays the turn cue on the single leg transition");
        }
        Vec3 expectedFinal = (eye3 == null ? eye2 : eye3).pos();
        h.assertTrue(actor.position().distanceTo(expectedFinal) < 0.25,
                label + " completes at the final planned eye");
        h.assertTrue(WindEyes.count(actor) == 0, label + " consumes all planned eyes");
    }

    private void assertRefused(String label, ServerPlayer actor, float expectedMana, int expectedCooldown) {
        var data = PlayerDataProvider.get(actor);
        h.assertTrue(data.getMana() == expectedMana && data.getCooldown(SKILL) == expectedCooldown
                        && !AbilityRuntime.channeling(actor),
                label + " spends no mana, starts no cooldown and enters no windup");
        h.assertTrue(actor.position().distanceTo(originOf(actor)) < 0.05, label + " causes no movement");
        h.assertTrue(cueCount(actor, "sulan_ult_windup") == 0, label + " plays no windup cue");
        h.assertTrue(warnings(actor).isEmpty(), label + " emits no warning telegraph");
    }

    private void assertPaidNoRefund(String label, ServerPlayer actor) {
        var data = PlayerDataProvider.get(actor);
        h.assertTrue(data.getMana() == 540 && data.getCooldown(SKILL) > 0,
                label + " keeps paid mana and cooldown without refund: mana=" + data.getMana()
                        + " cd=" + data.getCooldown(SKILL));
    }

    private float speedRatio(net.minecraft.world.entity.LivingEntity entity) {
        var attr = entity.getAttribute(Attributes.MOVEMENT_SPEED);
        return (float) (attr.getValue() / attr.getBaseValue());
    }

    private Vec3 originOf(ServerPlayer actor) {
        Vec3 at = origins.get(actor.getUUID());
        if (at == null) throw new IllegalStateException("Unknown actor origin");
        return at;
    }

    // ------------------------------------------------------------------ fixtures & helpers

    private record SoundCue(String path, long tick, float volume, float pitch) {}

    private List<Integer> ids(List<WindEyes.EyeRef> route) {
        return route.stream().map(WindEyes.EyeRef::id).toList();
    }

    private WindEyes.EyeRef ref(int id, double x, double y, double z, long created, long expires) {
        return new WindEyes.EyeRef(id, new Vec3(x, y, z), created, expires);
    }

    private WindEyes.Eye eye(ServerPlayer owner, Vec3 pos) {
        var eye = WindEyes.spawnAt(owner, pos);
        if (eye == null) throw new IllegalStateException("Fixture Wind Eye failed to spawn at " + pos);
        return eye;
    }

    private void aimAt(ServerPlayer actor, Vec3 target) {
        Vec3 eye = actor.getEyePosition();
        Vec3 delta = target.subtract(eye);
        double horizontal = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
        actor.setYRot((float) Math.toDegrees(Math.atan2(-delta.x, delta.z)));
        actor.setXRot((float) Math.toDegrees(-Math.atan2(delta.y, horizontal)));
        actor.setYHeadRot(actor.getYRot());
    }

    private List<AbilityVfxPayload> packets(ServerPlayer p) {
        return vfx.getOrDefault(p.getUUID(), List.of());
    }

    private List<AbilityVfxPayload> chainBursts(ServerPlayer p) {
        return packets(p).stream()
                .filter(v -> v.owner() == p.getId() && v.theme() == 4 && v.variant() == 6
                        && v.kind() == AbilityVfxGeometry.BURST
                        && Math.abs(v.radius() - (float) ThousandWindDashSkill.IMPACT_RADIUS) < 1e-3)
                .toList();
    }

    private List<AbilityVfxPayload> warnings(ServerPlayer p) {
        return packets(p).stream()
                .filter(v -> v.owner() == p.getId() && v.theme() == 4 && v.variant() == 6
                        && v.kind() == AbilityVfxGeometry.BEAM && v.angle() == 359f)
                .toList();
    }

    private List<AbilityVfxPayload> warningRings(ServerPlayer p) {
        return packets(p).stream()
                .filter(v -> v.owner() == p.getId() && v.theme() == 4 && v.variant() == 6
                        && v.kind() == AbilityVfxGeometry.SEAL && v.angle() == 359f)
                .toList();
    }

    private boolean hasCancelSkill(ServerPlayer p) {
        return packets(p).stream().anyMatch(v -> v.owner() == p.getId() && v.theme() == 4 && v.variant() == 6
                && v.kind() == AbilityVfxGeometry.CANCEL && v.angle() == 1f);
    }

    private int cueCount(ServerPlayer p, String path) {
        return (int) sounds.getOrDefault(p.getUUID(), List.of()).stream()
                .filter(cue -> cue.path().equals(path)).count();
    }

    private SoundCue lastCue(ServerPlayer p, String path) {
        SoundCue found = null;
        for (SoundCue cue : sounds.getOrDefault(p.getUUID(), List.of())) {
            if (cue.path().equals(path)) found = cue;
        }
        return found;
    }

    private long cueTick(ServerPlayer p, String path) {
        for (SoundCue cue : sounds.getOrDefault(p.getUUID(), List.of())) {
            if (cue.path().equals(path)) return cue.tick();
        }
        return -1;
    }

    private Vec3 arena() {
        int idx = arenaIndex++;
        BlockPos base = h.absolutePos(new BlockPos(6 + (idx % 4) * 32, 80 + (idx / 4) * 32, 606));
        CombatChunks.prepare(h.getLevel(), base);
        for (int x = -6; x <= 6; x++) {
            for (int z = -3; z <= 18; z++) {
                for (int y = -1; y <= 3; y++) {
                    BlockPos pos = base.offset(x, y, z);
                    savedBlocks.putIfAbsent(pos, h.getLevel().getBlockState(pos));
                    h.getLevel().setBlockAndUpdate(pos, (y == -1 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                }
            }
        }
        return Vec3.atBottomCenterOf(base);
    }

    private void buildWall(Vec3 origin, int xMin, int xMax, int zMin, int zMax, int yMin, int yMax) {
        BlockPos base = BlockPos.containing(origin);
        for (int x = xMin; x <= xMax; x++) {
            for (int z = zMin; z <= zMax; z++) {
                for (int y = yMin; y <= yMax; y++) {
                    BlockPos pos = base.offset(x, y, z);
                    savedBlocks.putIfAbsent(pos, h.getLevel().getBlockState(pos));
                    h.getLevel().setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
                }
            }
        }
    }

    private ServerPlayer hero(Vec3 at, String role, Faction faction, boolean addToLevel) {
        ServerPlayer p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        sounds.put(p.getUUID(), new ArrayList<>());
        vfx.put(p.getUUID(), new ArrayList<>());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), connection, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundSoundPacket sound) {
                    var log = sounds.get(p.getUUID());
                    if (log != null) log.add(new SoundCue(sound.getSound().value().location().getPath(),
                            h.getLevel().getGameTime(), sound.getVolume(), sound.getPitch()));
                } else if (packet instanceof ClientboundCustomPayloadPacket custom
                        && custom.payload() instanceof AbilityVfxPayload visual && visual.owner() == p.getId()) {
                    var log = vfx.get(p.getUUID());
                    if (log != null) log.add(visual);
                }
            }
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        var data = PlayerDataProvider.get(p);
        data.setCharacterId(role);
        data.setLevel(1);
        data.setFaction(faction);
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
        if (addToLevel) {
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
            h.getLevel().addNewPlayer(p);
            levelPlayers.add(p);
        } else if ("sulan".equals(role)) {
            p.level().players().add(p);
            viewerOnly.add(p);
        }
        origins.put(p.getUUID(), at);
        actors.add(p);
        return p;
    }

    private void learn(ServerPlayer p, int... indices) {
        var data = PlayerDataProvider.get(p);
        for (int idx : indices) data.setSkillLevel(FirstGroupSkills.node("sulan", idx).getId(), 1);
    }

    private void near(double actual, double expected, double tolerance, String label) {
        h.assertTrue(Math.abs(actual - expected) <= tolerance,
                label + " expected=" + expected + " actual=" + actual);
    }

    private void cleanup() {
        if (done) return;
        done = true;
        for (ServerPlayer p : actors) {
            AbilityRuntime.clear(p);
            ActionTime.clearTarget(p.getUUID());
            KnockbackBuffer.clear(p.getUUID());
            SilenceSystem.clearFor(p.getUUID());
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            if (levelPlayers.contains(p) && h.getLevel().getPlayerByUUID(p.getUUID()) != null) {
                h.getLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
            } else {
                if (viewerOnly.contains(p)) p.level().players().remove(p);
                if (!p.isRemoved()) p.discard();
            }
        }
        actors.clear();
        levelPlayers.clear();
        viewerOnly.clear();
        sounds.clear();
        vfx.clear();
        origins.clear();
        savedBlocks.forEach((pos, state) -> h.getLevel().setBlockAndUpdate(pos, state));
        savedBlocks.clear();
        if (enabledHere) {
            TrainingMode.setNoCooldown(prevNoCooldown);
            TrainingMode.setNoMana(prevNoMana);
            TrainingMode.setEnabled(prevTraining);
            ModState.setEnabled(prevMod);
        }
    }
}
