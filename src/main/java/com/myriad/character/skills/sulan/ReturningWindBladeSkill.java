package com.myriad.character.skills.sulan;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.ActionTime;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.combat.ProjectileBasicAttack;
import com.myriad.combat.SkillTargets;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * E-B: 回旋风刃 — 12-block boomerang that drops 1 Wind Eye at turnaround (range end or solid wall bounce).
 * Sweeping another friendly Wind Eye on return empowers speed (+45%), width (1.6), and damage (+35%) without consuming it.
 */
public final class ReturningWindBladeSkill extends AbilitySkill {
    public static final double RANGE = 12, PROJECTILE_SPEED = 1.0, PROJECTILE_RADIUS = 1.0;
    public static final double EMPOWERED_SPEED_MULTIPLIER = 1.45, EMPOWERED_RADIUS = 1.6;
    public static final float EMPOWERED_DAMAGE_MULTIPLIER = 1.35f;
    /** HUD/SkillIcon sync flag: present only while the returning blade carries a borrowed-wind boost. */
    public static final String BOOST_BUFF_KEY = "g1_sulan_mb_boost";
    private static final int BOOST_BUFF_TICKS = 60;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.bonusPhysical(45, 16, .40f).segment("skill.myriad.damage.segment.out_and_back", 2);

    private record Contact(LivingEntity target, Vec3 point, boolean empowered) {}

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    public ReturningWindBladeSkill(Definition definition) {
        super(definition);
    }

    @Override public void present(Cast c) {
        AbilityVisuals.arc(c, c.player.position(), 1.6, 130);
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        WindCastCues.release(c);
        SulanAudio.play(c.player, "return_throw", 0.58f, 1.0f, false);
        Vec3 aim = c.player.getLookAngle();
        final Vec3 initial = aim.lengthSqr() < 1.0E-8 ? c.forward(1) : aim.normalize();
        final Vec3 launchEye = c.player.getEyePosition();
        final double eyeOffset = launchEye.y - c.player.getY();
        final double baseVelocity = PROJECTILE_SPEED * HeroProjectileTuning.SPEED;
        final UUID flightId = UUID.randomUUID();
        final int visual = c.newVisualInstance();
        final int safetyTicks = 640;

        final Vec3[] pos = {launchEye.add(initial.scale(0.4))};
        final Vec3[] direction = {initial};
        final double[] traveled = {0.0};
        final double[] flightAge = {0.0};
        final int[] stepIndex = {0};
        final long[] lastTick = {c.now()};
        final boolean[] back = {false};
        final boolean[] empowered = {false};
        final boolean[] ended = {false};
        final boolean[] outcomeSent = {false};
        final int[] turnEyeId = {0};
        final Set<UUID> hit = new HashSet<>();

        Runnable finishFlight = () -> {
            if (!ended[0]) {
                ended[0] = true;
                if (!outcomeSent[0]) {
                    outcomeSent[0] = true;
                    if (c.player.isAlive() && "sulan".equals(c.data.getCharacterId())) {
                        WindCastCues.boomerangDissipate(c, false, direction[0]);
                    }
                }
                if (empowered[0]) {
                    c.data.setBuff(BOOST_BUFF_KEY, 0);
                    if (c.player.connection != null) PlayerDataProvider.syncToClient(c.player);
                }
                ActionTime.clearTarget(flightId);
                AbilityVisuals.finishFlight(c, visual);
            }
        };

        c.whileActive(safetyTicks, age -> {
            long now = c.now();
            if (now <= lastTick[0]) return true;
            lastTick[0] = now;
            if (empowered[0]) c.data.setBuff(BOOST_BUFF_KEY, BOOST_BUFF_TICKS);
            double rate = AbilityRuntime.projectileRate(c.player, flightId, pos[0], now);
            flightAge[0] += rate;
            if (++stepIndex[0] > safetyTicks || flightAge[0] > 160) {
                outcomeSent[0] = true;
                WindCastCues.boomerangDissipate(c, false, direction[0]);
                finishFlight.run();
                AbilityVisuals.dissipate(c, pos[0]);
                return false;
            }
            if (stepIndex[0] == 1) {
                var muzzle = ProjectileBasicAttack.clip(c.player, launchEye, pos[0]);
                if (muzzle.blocked()) {
                    AbilityVisuals.flight(c, launchEye, muzzle.end(), stepIndex[0], false, visual);
                    pos[0] = muzzle.end();
                    if (muzzle.windBlocked()) {
                        muzzle.showWindIntercept();
                        outcomeSent[0] = true;
                        WindCastCues.boomerangDissipate(c, true, direction[0]);
                        finishFlight.run();
                        AbilityVisuals.dissipate(c, pos[0]);
                        return false;
                    }
                    Vec3 turnPos = pos[0].subtract(direction[0].scale(0.35));
                    Vec3 feetDesired = new Vec3(turnPos.x, Math.min(turnPos.y, c.player.getY()), turnPos.z);
                    Vec3 feetPrev = new Vec3(launchEye.x, Math.min(launchEye.y, c.player.getY()), launchEye.z);
                    WindEyes.Eye spawned = WindEyes.spawn(c.player, feetDesired, feetPrev);
                    turnEyeId[0] = spawned == null ? 0 : spawned.id();
                    WindVisuals.turn(c, turnPos, direction[0]);
                    pos[0] = turnPos;
                    back[0] = true;
                    hit.clear();
                    WindCastCues.boomerangHold(c, true, empowered[0], direction[0]);
                    return true;
                }
            }

            boolean returning = back[0];
            boolean reachingPlayer = false;
            double step;
            Vec3 desiredEnd;
            Vec3 playerEye = null;
            double distToPlayer = Double.POSITIVE_INFINITY;
            if (returning) {
                playerEye = c.player.getEyePosition();
                Vec3 toward = playerEye.subtract(pos[0]);
                distToPlayer = toward.length();
                if (distToPlayer > 1.0E-6) {
                    direction[0] = toward.scale(1.0 / distToPlayer);
                }
                step = baseVelocity * (empowered[0] ? EMPOWERED_SPEED_MULTIPLIER : 1.0) * rate;
                if (distToPlayer <= step) {
                    reachingPlayer = true;
                    desiredEnd = playerEye;
                } else {
                    desiredEnd = pos[0].add(direction[0].scale(step));
                }
            } else {
                step = Math.min(baseVelocity * rate, Math.max(0.0, RANGE - traveled[0]));
                desiredEnd = pos[0].add(direction[0].scale(step));
            }

            // Always resolve the real reachable segment first: wind walls and solid walls cut here.
            var segment = ProjectileBasicAttack.clip(c.player, pos[0], desiredEnd);
            Vec3 end = segment.end();
            Vec3 boostPoint = null;
            if (returning && !empowered[0]) {
                WindEyes.Eye swept = findBorrowableEye(c.player, pos[0], end, direction[0], segment.blocked(), turnEyeId[0]);
                if (swept != null) {
                    Vec3 segVec = end.subtract(pos[0]);
                    double segLen = segVec.length();
                    double along = segLen <= 1.0E-9 ? 0.0
                            : Math.clamp(swept.pos().subtract(pos[0]).dot(segVec) / (segLen * segLen), 0.0, 1.0);
                    boostPoint = pos[0].add(segVec.scale(along));
                    double boostDist = segLen * along;
                    empowered[0] = true;
                    WindCastCues.boomerangHold(c, true, true, direction[0]);
                    WindVisuals.windBoost(c, swept.pos(), direction[0]);
                    ServerLevel level = (ServerLevel) c.player.level();
                    SulanAudio.playWorld(level, c.player, swept.pos(), "return_boost", 0.72f, 1.08f);
                    c.data.setBuff(BOOST_BUFF_KEY, BOOST_BUFF_TICKS);
                    if (c.player.connection != null) PlayerDataProvider.syncToClient(c.player);
                    if (!segment.blocked() && !reachingPlayer && segLen > 1.0E-9) {
                        double remainingOld = Math.max(0.0, step - boostDist);
                        double extra = remainingOld * (EMPOWERED_SPEED_MULTIPLIER - 1.0);
                        if (extra > 1.0E-7) {
                            double boostedTotal = boostDist + remainingOld * EMPOWERED_SPEED_MULTIPLIER;
                            boolean reachesNow = distToPlayer <= boostedTotal + 1.0E-9;
                            Vec3 extendedDesired = reachesNow
                                    ? playerEye
                                    : pos[0].add(direction[0].scale(boostedTotal));
                            var extended = ProjectileBasicAttack.clip(c.player, pos[0], extendedDesired);
                            if (extended.end().distanceToSqr(pos[0]) > segLen * segLen + 1.0E-9) {
                                segment = extended;
                                end = segment.end();
                                if (reachesNow && !segment.blocked()
                                        && end.distanceToSqr(playerEye) < 1.0E-8) {
                                    reachingPlayer = true;
                                }
                            }
                        }
                    }
                }
            }

            double prePadding = PROJECTILE_RADIUS * HeroProjectileTuning.ENTITY_PADDING;
            double postPadding = EMPOWERED_RADIUS * HeroProjectileTuning.ENTITY_PADDING;
            boolean boostedContact = returning && empowered[0];
            double searchPadding = boostedContact ? postPadding : prePadding;
            double remainingDist = returning ? Double.POSITIVE_INFINITY : Math.max(0.0, RANGE - traveled[0]);

            List<Contact> targets = new ArrayList<>();
            for (var target : c.player.level().getEntitiesOfClass(LivingEntity.class,
                    new AABB(pos[0], end).inflate(searchPadding),
                    t -> SkillTargets.enemy(c.player, t) && !hit.contains(t.getUUID()))) {
                AABB box = target.getBoundingBox();
                if (boostPoint != null) {
                    // Precise chronological split at the borrow point: before it uses base width/damage,
                    // after it uses the empowered width and 135% return damage.
                    var before = contact(box, pos[0], boostPoint, prePadding, segment, remainingDist);
                    if (before.isPresent()) {
                        targets.add(new Contact(target, before.get(), false));
                    } else {
                        var after = contact(box, boostPoint, end, postPadding, segment, remainingDist);
                        if (after.isPresent()) {
                            targets.add(new Contact(target, after.get(), true));
                        }
                    }
                } else {
                    double padding = boostedContact ? postPadding : prePadding;
                    contact(box, pos[0], end, padding, segment, remainingDist)
                            .ifPresent(at -> targets.add(new Contact(target, at, boostedContact)));
                }
            }
            targets.sort(Comparator.comparingDouble(contact -> contact.point().distanceToSqr(pos[0])));
            for (var contact : targets) {
                LivingEntity target = contact.target();
                hit.add(target.getUUID());
                float dmg = DAMAGE.value(c) * (contact.empowered() ? EMPOWERED_DAMAGE_MULTIPLIER : 1.0f);
                if (returning) {
                    c.damageRapid(target, dmg, DAMAGE.kind());
                } else {
                    c.damage(target, dmg, DAMAGE.kind());
                }
                AbilityVisuals.burst(c, target.position().add(0, .5, 0), contact.empowered() ? .85 : .55);
            }

            Vec3 prev = pos[0];
            AbilityVisuals.flight(c, prev, end, stepIndex[0], returning, visual);
            if (returning && empowered[0]) {
                c.trail(prev, end);
            }
            traveled[0] += prev.distanceTo(end);
            pos[0] = end;

            if (segment.windBlocked()) {
                segment.showWindIntercept();
                outcomeSent[0] = true;
                WindCastCues.boomerangDissipate(c, true, direction[0]);
                finishFlight.run();
                AbilityVisuals.dissipate(c, end);
                return false;
            }
            if (segment.blocked()) {
                if (!returning) {
                    Vec3 turnPos = end.subtract(direction[0].scale(0.35));
                    Vec3 feetDesired = new Vec3(turnPos.x, Math.min(turnPos.y, c.player.getY()), turnPos.z);
                    Vec3 feetPrev = new Vec3(prev.x, Math.min(prev.y, c.player.getY()), prev.z);
                    WindEyes.Eye spawned = WindEyes.spawn(c.player, feetDesired, feetPrev);
                    turnEyeId[0] = spawned == null ? 0 : spawned.id();
                    WindVisuals.turn(c, turnPos, direction[0]);
                    pos[0] = turnPos;
                    back[0] = true;
                    hit.clear();
                    WindCastCues.boomerangHold(c, true, empowered[0], direction[0]);
                    return true;
                }
                outcomeSent[0] = true;
                WindCastCues.boomerangDissipate(c, false, direction[0]);
                finishFlight.run();
                AbilityVisuals.dissipate(c, end);
                return false;
            }
            if (!returning && traveled[0] + 1.0E-7 >= RANGE) {
                Vec3 feetEnd = new Vec3(pos[0].x, pos[0].y - eyeOffset, pos[0].z);
                Vec3 feetPrev = new Vec3(prev.x, prev.y - eyeOffset, prev.z);
                WindEyes.Eye spawned = WindEyes.spawn(c.player, feetEnd, feetPrev);
                turnEyeId[0] = spawned == null ? 0 : spawned.id();
                WindVisuals.turn(c, pos[0], direction[0]);
                back[0] = true;
                hit.clear();
                WindCastCues.boomerangHold(c, true, empowered[0], direction[0]);
                return true;
            }
            if (returning && reachingPlayer) {
                SulanAudio.play(c.player, "return_catch", 0.48f, 1.0f, true);
                outcomeSent[0] = true;
                WindCastCues.boomerangCatch(c, empowered[0], direction[0]);
                finishFlight.run();
                AbilityVisuals.dissipate(c, pos[0]);
                return false;
            }
            if (stepIndex[0] == 1 || stepIndex[0] % 2 == 0) {
                WindCastCues.boomerangHold(c, returning, empowered[0], direction[0]);
            }
            return true;
        }, finishFlight);
    }

    private static WindEyes.Eye findBorrowableEye(ServerPlayer owner, Vec3 from, Vec3 to, Vec3 dir,
                                                  boolean blocked, int excludeId) {
        if (!blocked) {
            return WindEyes.findFirstOnSegment(owner, from, to, WindEyes.TRIGGER_RADIUS, excludeId);
        }
        List<WindEyes.Eye> eyes = WindEyes.active(owner);
        if (eyes.isEmpty()) return null;
        List<WindEyes.EyeRef> reachable = new ArrayList<>(eyes.size());
        for (WindEyes.Eye eye : eyes) {
            if (eye.id() == excludeId) continue;
            // When blocked by a solid wall or enemy Wind Wall, never borrow an eye past the stop point.
            if (eye.pos().subtract(to).dot(dir) > 1.0E-6) continue;
            reachable.add(eye.ref());
        }
        if (reachable.isEmpty()) return null;
        WindEyes.EyeRef selected = WindEyes.selectFirstOnSegment(
                reachable, from, to, WindEyes.TRIGGER_RADIUS, DuelClock.now(owner), excludeId);
        if (selected == null) return null;
        for (WindEyes.Eye eye : eyes) {
            if (eye.id() == selected.id()) return eye;
        }
        return null;
    }

    private static Optional<Vec3> contact(AABB original, Vec3 from, Vec3 to, double padding,
                                          ProjectileBasicAttack.Segment segment, double remaining) {
        AABB expanded = original.inflate(padding);
        Optional<Vec3> entry = expanded.contains(from) ? Optional.of(from) : expanded.clip(from, to);
        return entry.filter(at -> segment.reaches(at, original, remaining));
    }

    @Override public void projectileTurned(Cast c, Vec3 end, Vec3 outboundDirection) {
        WindVisuals.turn(c, end, outboundDirection);
    }
}
