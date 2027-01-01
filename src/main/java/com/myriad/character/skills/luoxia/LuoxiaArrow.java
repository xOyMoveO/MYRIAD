package com.myriad.character.skills.luoxia;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.yike.RefractionPrisms;
import com.myriad.combat.ProjectileBasicAttack;
import com.myriad.combat.SkillTargets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class LuoxiaArrow {
    // First four wire indices match the original light, mark, heavy and lance visuals.
    enum Shape {
        BASIC("basic", .98, false),
        MARK("dusk_mark", 1.22, false),
        LAST_SUN("last_sun", 1.54, true),
        LANCE("sunset_line", 1.94, true),
        QUICK("quick", .83, false),
        FULL_DRAW("full_draw", 1.34, true),
        BURST("feather_burst", 1.06, false),
        VOLLEY("thousand_feathers", 1.18, false);

        final String model;
        final double length;
        final boolean heavy;
        private static final Shape[] WIRE_ORDER = values();

        Shape(String model, double length, boolean heavy) {
            this.model = model;
            this.length = length;
            this.heavy = heavy;
        }

        static Shape fromWire(int id) {
            return id >= 0 && id < WIRE_ORDER.length ? WIRE_ORDER[id] : BASIC;
        }
    }
    enum Feedback { HIT, GRAZE, NONE }
    record Impact(boolean stop, Feedback feedback, double continueRange) {
        Impact(boolean stop, Feedback feedback) { this(stop, feedback, -1); }
    }
    private record Contact(LivingEntity target, Vec3 point) {}
    private LuoxiaArrow() {}

    static boolean isSkillArrow(String id) {
        return "luoxia_feather_burst".equals(id) || "luoxia_last_sun".equals(id)
                || "luoxia_thousand_feathers".equals(id) || "luoxia_sunset_line".equals(id);
    }

    static Vec3 limitTurn(Vec3 origin, Vec3 raw, double limit) {
        Vec3 to = raw.normalize();
        double cos = Math.clamp(origin.dot(to), -1, 1);
        if (cos >= Math.cos(limit)) return to;
        Vec3 tangent = to.subtract(origin.scale(cos)).normalize();
        return tangent.lengthSqr() < .1 ? origin : origin.scale(Math.cos(limit)).add(tangent.scale(Math.sin(limit)));
    }

    static Vec3 muzzle(Cast c) { return c.player.getEyePosition().add(0, -.12, 0); }
    static Vec3 clip(Cast c, Vec3 from, Vec3 desired) {
        var hit = c.player.level().clip(new ClipContext(from, desired, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, c.player));
        return hit.getType() == HitResult.Type.MISS ? desired : hit.getLocation();
    }

    static double entityPadding(Shape shape) {
        return (shape == Shape.LANCE ? .19 : .09) * com.myriad.combat.HeroProjectileTuning.ENTITY_PADDING;
    }

    static double skillHorizontalPadding(Shape shape) {
        double base = shape == Shape.LANCE || shape == Shape.LAST_SUN ? .26 : .22;
        return base * com.myriad.combat.HeroProjectileTuning.ENTITY_PADDING;
    }

    /** Radius checks and closest contact are computed on the wall-truncated segment. */
    static void launch(Cast c, Vec3 aim, double range, double velocity, Shape shape, boolean basic,
                       Predicate<LivingEntity> impact) {
        launch(c, aim, range, velocity, shape, basic, false, impact);
    }

    static void launch(Cast c, Vec3 aim, double range, double velocity, Shape shape, boolean basic, boolean sweetSpot,
                       Predicate<LivingEntity> impact) {
        launchResolved(c, aim, range, velocity, shape, basic, 0, sweetSpot, target -> new Impact(impact.test(target), Feedback.HIT));
    }

    static void launchResolved(Cast c, Vec3 aim, double range, double velocity, Shape shape, boolean basic, int lane,
                               java.util.function.Function<LivingEntity, Impact> impact) {
        launchResolved(c, aim, range, velocity, shape, basic, lane, false, impact);
    }

    static void launchResolved(Cast c, Vec3 aim, double range, double velocity, Shape shape, boolean basic, int lane,
                               boolean sweetSpot, java.util.function.Function<LivingEntity, Impact> impact) {
        launchResolved(c, muzzle(c), aim, range, velocity, shape, basic, lane, sweetSpot, target -> true, impact);
    }

    static void launchRicochet(Cast c, Vec3 origin, Vec3 aim, double range, LivingEntity intended,
                               Predicate<LivingEntity> impact) {
        if (aim.lengthSqr() < 1E-6) return;
        launchResolved(c, origin, aim, range, LuoxiaBow.NORMAL_ARROW_SPEED, Shape.MARK, false, 0, false,
                target -> target == intended, target -> new Impact(true, impact.test(target) ? Feedback.HIT : Feedback.GRAZE));
    }

    private static void launchResolved(Cast c, Vec3 origin, Vec3 aim, double range, double velocity, Shape shape,
                                       boolean basic, int lane, boolean sweetSpot, Predicate<LivingEntity> eligible,
                                       java.util.function.Function<LivingEntity, Impact> impact) {
        UUID clock = UUID.randomUUID();
        int id = c.newVisualInstance();
        double radius = entityPadding(shape);
        double skillHorizontalRadius = skillHorizontalPadding(shape);
        Vec3 direction = basic
                ? com.myriad.combat.BasicAttackAssist.magnetizedAim(
                        c.player, origin, aim, range, LuoxiaBow.BASIC_MAGNETISM_DEGREES, radius)
                : aim.normalize();
        double speed=velocity*com.myriad.combat.HeroProjectileTuning.SPEED;

        class Flight {
            Vec3 pos = origin;
            double remaining = range;
            double traveled = 0;
            long last = Long.MIN_VALUE;
            boolean piercing = shape == Shape.LANCE;
            boolean empoweredPierce = false;
            final Set<UUID> struck = new HashSet<>();

            void finish() {
                ActionTime.clearTarget(clock);
                LuoxiaVfx.finish(c, id);
            }

            boolean stopsAtPrism(Vec3 from, Vec3 to) {
                Vec3 contact = basic ? RefractionPrisms.onBasicSegment(c.player, from, to, radius, clock)
                        : RefractionPrisms.onSkillSegment(c, from, to, radius);
                if (contact == null) {
                    contact = basic ? com.myriad.character.skills.rivet.RivetBarricades.onBasicSegment(c.player, from, to, radius, clock)
                            : com.myriad.character.skills.rivet.RivetBarricades.onSkillSegment(c, from, to, radius);
                }
                if (contact == null || piercing) return false;
                if (empoweredPierce) LuoxiaVfx.pierceWake(c, pos, contact, shape);
                else LuoxiaVfx.wake(c, pos, contact, shape, lane, sweetSpot);
                finish();
                return true;
            }

            boolean step(int age) {
                if (age >= 120) { finish(); return false; }
                if (c.now() <= last) return true;
                last = c.now();
                double distance = Math.min(remaining, speed * AbilityRuntime.projectileRate(c.player, clock, pos, c.now()));
                Vec3 raw = pos.add(direction.scale(distance));
                if (!c.player.level().hasChunkAt(BlockPos.containing(raw))
                        || !c.player.level().getWorldBorder().isWithinBounds(BlockPos.containing(raw))) {
                    finish();
                    return false;
                }
                var segment = ProjectileBasicAttack.clip(c.player, pos, raw);
                Vec3 end = segment.end();
                var hits = new ArrayList<Contact>();
                if (basic) {
                    var candidates = segment.candidates(radius, t -> !struck.contains(t.getUUID()));
                    var baselineQuery = new AABB(pos, end).inflate(radius);
                    for (var target : candidates) {
                        var bounds = target.getBoundingBox();
                        if (!baselineQuery.intersects(bounds)) continue;
                        segment.contact(bounds, radius, remaining).ifPresent(at -> hits.add(new Contact(target, at)));
                    }
                    if (hits.isEmpty()) {
                        var assisted = ProjectileBasicAttack.firstAssistedHit(segment, candidates, radius, remaining, traveled);
                        if (assisted != null) hits.add(new Contact(assisted.target(), assisted.point()));
                    }
                } else {
                    for (var target : c.player.level().getEntitiesOfClass(LivingEntity.class,
                            new AABB(pos, end).inflate(skillHorizontalRadius, radius, skillHorizontalRadius),
                            t -> !t.isSpectator() && !(t instanceof Player p && p.isCreative()) && !struck.contains(t.getUUID())
                                    && eligible.test(t) && SkillTargets.enemy(c.player, t))) {
                        var box = target.getBoundingBox();
                        var expanded = box.inflate(skillHorizontalRadius, radius, skillHorizontalRadius);
                        var entry = expanded.contains(pos) ? java.util.Optional.of(pos) : expanded.clip(pos, end);
                        entry.filter(contact -> segment.reaches(contact, box, remaining))
                                .ifPresent(contact -> hits.add(new Contact(target, contact)));
                    }
                }
                hits.sort(Comparator.comparingDouble(hit -> hit.point().distanceToSqr(pos)));
                Vec3 pierceOrigin = null;
                double pierceLimit = -1;
                Vec3 segmentStart = pos;
                for (Contact hit : hits) {
                    if (pierceOrigin != null && hit.point().distanceTo(pierceOrigin) > pierceLimit + 1E-6) {
                        break;
                    }
                    if (stopsAtPrism(segmentStart, hit.point())) return false;
                    segmentStart = hit.point();
                    struck.add(hit.target.getUUID());
                    Impact result = com.myriad.combat.IncomingDamage.flight(c.player, hit.target, pos, hit.point,
                            () -> impact.apply(hit.target));
                    if (result.feedback != Feedback.NONE) {
                        LuoxiaVfx.impact(c, hit.point, direction, shape.heavy, result.feedback == Feedback.GRAZE);
                    }
                    if (result.stop) {
                        if (empoweredPierce) LuoxiaVfx.pierceWake(c, pos, hit.point, shape);
                        else LuoxiaVfx.wake(c, pos, hit.point, shape, lane, sweetSpot);
                        finish();
                        return false;
                    }
                    if (result.continueRange > 0 && pierceOrigin == null) {
                        piercing = true;
                        empoweredPierce = true;
                        pierceOrigin = hit.point();
                        pierceLimit = result.continueRange;
                        LuoxiaVfx.wake(c, pos, pierceOrigin, shape, lane, sweetSpot);
                        LuoxiaVfx.soundAt(c.player, pierceOrigin, net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_RESONATE, .42f, 1.24f);
                        remaining = pos.distanceTo(pierceOrigin) + pierceLimit;
                        if (pos.distanceTo(end) > remaining + 1E-6) {
                            end = pierceOrigin.add(direction.scale(pierceLimit));
                        }
                    }
                }
                if (stopsAtPrism(segmentStart, end)) return false;
                if (pierceOrigin != null) {
                    LuoxiaVfx.pierceWake(c, pierceOrigin, end, shape);
                } else if (empoweredPierce) {
                    LuoxiaVfx.pierceWake(c, pos, end, shape);
                } else {
                    LuoxiaVfx.wake(c, pos, end, shape, lane, sweetSpot);
                }
                double stepLength = pos.distanceTo(end);
                remaining -= stepLength;
                traveled += stepLength;
                if (segment.blocked() || remaining <= 1E-6) {
                    segment.showWindIntercept();
                    finish();
                    return false;
                }
                LuoxiaVfx.flight(c, pos, end, shape, id);
                pos = end;
                return true;
            }
        }
        var flight = new Flight();
        LuoxiaVfx.flight(c, flight.pos, flight.pos.add(direction.scale(.12)), shape, id);
        c.whileActive(120, flight::step, flight::finish);
    }
}
