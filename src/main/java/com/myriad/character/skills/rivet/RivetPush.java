package com.myriad.character.skills.rivet;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.ActionTime;
import com.myriad.combat.effect.ControlStatusSystem;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.combat.SkillTargets;
import com.myriad.network.payload.AbilityMotionPayload;
import com.myriad.network.NetworkSetup;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import com.myriad.network.Packets;
import java.util.*;

/** A short horizontal impulse with actual collision-shape contact and vanilla-sized step clearance. */
public final class RivetPush {
    public static final int HAMMER_WALL_WINDOW_TICKS = 8, WALL_ROOT_DR_TICKS = 60;
    public enum WallMaterial { STONE, METAL, DIRT, WOOD, ICE, BARRICADE }
    public record WallLedger(float baseWallDamage, float shieldCrushDamage, float shockwaveDamage,
            TacticalAnchor.StrikeResult strike, WallMaterial material, int rootTicks) {}
    private static final Map<UUID, WallLedger> LAST_LEDGER = new HashMap<>();
    public static WallLedger lastLedger(UUID targetId) { return LAST_LEDGER.get(targetId); }
    public static WallMaterial classifyWallMaterial(net.minecraft.world.level.Level level, Vec3 contact, Vec3 pushDir,
            RivetBarricades.Barricade barricade) {
        if (barricade != null) return WallMaterial.BARRICADE;
        if (level == null || contact == null) return WallMaterial.STONE;
        Vec3 probe = pushDir != null ? contact.add(pushDir.scale(0.08)) : contact;
        BlockPos pos = BlockPos.containing(probe);
        var state = level.getBlockState(pos);
        if (state.isAir()) state = level.getBlockState(BlockPos.containing(contact));
        if (state.is(net.minecraft.tags.BlockTags.ICE)
                || state.is(net.minecraft.world.level.block.Blocks.ICE)
                || state.is(net.minecraft.world.level.block.Blocks.PACKED_ICE)
                || state.is(net.minecraft.world.level.block.Blocks.BLUE_ICE)
                || state.is(net.minecraft.world.level.block.Blocks.FROSTED_ICE)) {
            return WallMaterial.ICE;
        }
        var sound = state.getSoundType();
        if (sound == net.minecraft.world.level.block.SoundType.METAL
                || sound == net.minecraft.world.level.block.SoundType.IRON
                || sound == net.minecraft.world.level.block.SoundType.COPPER
                || sound == net.minecraft.world.level.block.SoundType.COPPER_BULB
                || sound == net.minecraft.world.level.block.SoundType.COPPER_GRATE
                || sound == net.minecraft.world.level.block.SoundType.ANVIL
                || sound == net.minecraft.world.level.block.SoundType.CHAIN
                || sound == net.minecraft.world.level.block.SoundType.NETHERITE_BLOCK) {
            return WallMaterial.METAL;
        }
        if (state.is(net.minecraft.tags.BlockTags.LOGS)
                || state.is(net.minecraft.tags.BlockTags.PLANKS)
                || state.is(net.minecraft.tags.BlockTags.WOODEN_FENCES)
                || sound == net.minecraft.world.level.block.SoundType.WOOD
                || sound == net.minecraft.world.level.block.SoundType.BAMBOO_WOOD
                || sound == net.minecraft.world.level.block.SoundType.CHERRY_WOOD
                || sound == net.minecraft.world.level.block.SoundType.NETHER_WOOD) {
            return WallMaterial.WOOD;
        }
        if (state.is(net.minecraft.tags.BlockTags.DIRT)
                || state.is(net.minecraft.tags.BlockTags.SAND)
                || sound == net.minecraft.world.level.block.SoundType.GRAVEL
                || sound == net.minecraft.world.level.block.SoundType.GRASS
                || sound == net.minecraft.world.level.block.SoundType.SAND
                || sound == net.minecraft.world.level.block.SoundType.MUD
                || sound == net.minecraft.world.level.block.SoundType.SNOW) {
            return WallMaterial.DIRT;
        }
        return WallMaterial.STONE;
    }
    private record Root(AbilityRuntime.Cast cast, LivingEntity target, long until, String key) { }
    private static final List<Root> ROOTS = new ArrayList<>();
    private static final class Push {
        final AbilityRuntime.Cast cast;
        final long token;
        LivingEntity target;
        Push(AbilityRuntime.Cast cast, LivingEntity target, long token) {
            this.cast = cast;
            this.target = target;
            this.token = token;
        }
    }
    private record LastWall(net.minecraft.world.level.Level level, long time) { }
    private record Step(Vec3 velocity, boolean wall, boolean valid, RivetBarricades.Barricade barricade, boolean guardrail) { }
    private static final Map<UUID, Push> PUSHES = new HashMap<>();
    private static final Map<UUID, LastWall> LAST_WALL = new HashMap<>();
    private RivetPush() { }

    public static boolean canDisplace(LivingEntity target) {
        if (!(target instanceof ServerPlayer player)) return true;
        var data = com.myriad.player.PlayerDataProvider.get(player);
        return data.getBuff("g1_unstoppable") <= 0 && data.getBuff("g1_control_immune") <= 0;
    }

    /** Reuse the bounded impulse without offering an anchor or wall-hit bonus. */
    public static void displace(AbilityRuntime.Cast c, LivingEntity target, Vec3 direction, double distance) {
        if (!canDisplace(target)) return;
        double resistance = target.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE);
        start(c, target, direction, distance * (1 - Math.clamp(resistance,0,1)), 0, 0, 0, false, false);
    }

    static void start(AbilityRuntime.Cast c, LivingEntity target, Vec3 direction, double distance,
                      float wallDamage, int rootTicks, int anchorRootTicks, boolean hammer) {
        start(c, target, direction, distance, wallDamage, rootTicks, anchorRootTicks, hammer, false);
    }

    static void start(AbilityRuntime.Cast c, LivingEntity target, Vec3 direction, double distance,
                      float wallDamage, int rootTicks, int anchorRootTicks, boolean hammer, boolean inertia) {
        start(c, target, direction, distance, wallDamage, 0f, rootTicks, anchorRootTicks, hammer, inertia, new HashSet<>());
    }

    static void start(AbilityRuntime.Cast c, LivingEntity initialTarget, Vec3 direction, double distance,
                      float baseWallDamage, float chargeWallBonus,
                      int rootTicks, int anchorRootTicks, boolean hammer, boolean inertia, Set<UUID> waveHits) {
        if (!SkillTargets.enemy(c.player, initialTarget) || initialTarget.level() != c.player.level()) return;
        Vec3 flat = direction.multiply(1, 0, 1).normalize();
        if (flat.lengthSqr() < .01) return;
        double reduction = EmergencyStrut.knockbackMultiplier(initialTarget);
        double budget = hammer ? Math.min(4.5, distance * reduction) : distance * reduction;
        if (budget <= .01) return;
        // Rivet pushes intentionally replace another Rivet push, bypassing the ordinary 20-tick immunity.
        // The independent impulse token still interrupts channels and locally owned movement.
        long token = KnockbackBuffer.beginIndependent(initialTarget);
        var push = new Push(c, initialTarget, token);
        PUSHES.put(initialTarget.getUUID(), push);
        Vec3 origin = initialTarget.position();
        long start = c.now();
        var progress = new ActionTime.Progress(start);
        final boolean[] finished = {false};
        Runnable finish = () -> {
            if (finished[0]) return;
            finished[0] = true;
            if (PUSHES.remove(push.target.getUUID(), push)) stop(push.target);
        };
        java.util.function.Predicate<Integer> update = age -> {
            var target = push.target;
            if (finished[0] || PUSHES.get(target.getUUID()) != push) return false;
            if (!target.isAlive() || target.isRemoved() || target.level() != c.player.level()
                    || !SkillTargets.enemy(c.player, target) || KnockbackBuffer.impulseToken(target) != token) {
                finish.run(); return false;
            }
            double traveled = Math.max(0, target.position().subtract(origin).multiply(1, 0, 1).dot(flat));
            double left = budget - traveled;
            // The unfinished push uses local action time; its collision-reward window remains real time.
            if (age >= 2400) { finish.run(); return false; }
            var monster = com.myriad.game.arena.MonsterManager.typeOf(target);
            double rate = monster != null && monster.isLargeBoss() ? 1
                    : Math.min(ActionTime.multiplier(target.getUUID(), DuelClock.now(target)),
                            target instanceof ServerPlayer ? 1 : com.myriad.character.skills.keheng.KehengTimeFields
                                    .managedNpcRate(target, DuelClock.now(target)));
            if (progress.advance(c.now(), rate, 10)) { finish.run(); return false; }
            boolean completed = left <= .015;
            // A final contact probe awards a wall reached on the exact distance boundary,
            // without moving the body beyond its two-block budget.
            double stepLength = completed ? .02 : Math.min(left, budget / 6 * rate);
            if (c.skill instanceof com.myriad.character.skills.cendu.CloseCrossing) {
                Vec3 next = target.position().add(flat.scale(stepLength));
                BlockPos below = BlockPos.containing(next.add(0,-.08,0));
                var floor = target.level().getBlockState(below);
                if (!canDisplace(target) || !floor.getFluidState().isEmpty()
                        || floor.getCollisionShape(target.level(),below).isEmpty()
                        || com.myriad.character.skills.hanze.IceBarriers.blocksDash(c.player,target.position(),next)) {
                    finish.run(); return false;
                }
            }
            Step step = sweep(c, target, flat.scale(stepLength));
            if (c.skill instanceof com.myriad.character.skills.cendu.CloseCrossing && step.wall()) {
                finish.run(); return false;
            }
            if (!step.valid()) { finish.run(); return false; }
            boolean touchingSide = step.barricade() != null || step.guardrail()
                    || Math.abs(flat.x * stepLength) > .005 && Math.abs(step.velocity().x) < .005
                    || Math.abs(flat.z * stepLength) > .005 && Math.abs(step.velocity().z) < .005;
            // A clipped partial step reaches the surface first. A side blocked at zero is real contact,
            // including diagonal walls where the other axis could otherwise keep sliding along the wall.
            if (step.wall() && touchingSide) {
                if ((hammer || baseWallDamage > 0 || rootTicks > 0 || anchorRootTicks > 0)
                        && c.now() - start <= HAMMER_WALL_WINDOW_TICKS) {
                    wallHit(c, target, flat, baseWallDamage, chargeWallBonus,
                            rootTicks, anchorRootTicks, rootTicks, hammer, inertia,
                            step.barricade(), step.guardrail(), waveHits);
                }
                finish.run(); return false;
            }
            if (completed) { finish.run(); return false; }
            Vec3 velocity = step.velocity();
            if (Math.abs(velocity.y) < .00001) velocity = new Vec3(velocity.x, target.getDeltaMovement().y, velocity.z);
            if (velocity.horizontalDistanceSqr() > 0) com.myriad.game.arena.MatchAssists.controlled(c.player, target);
            send(target, velocity, target.position().add(velocity));
            if (velocity.horizontalDistanceSqr()>0) com.myriad.game.realm.SkyDescent.displaced(c.player,target);
            return true;
        };
        // Check and own the first step before any speed reaches a client.
        if (!update.test(0)) return;
        c.whileActive(2401, age -> {
            if (c.now() <= start) return true;
            return update.test(age);
        }, finish);
    }

    /** Secondary contacts move once without acquiring a control lease or interrupting a cast. */
    static void deflect(AbilityRuntime.Cast c, LivingEntity target, Vec3 side, double distance) {
        var step = sweep(c, target, side.scale(distance * EmergencyStrut.knockbackMultiplier(target)));
        if (!step.valid() || step.velocity().horizontalDistanceSqr() < 1E-6) return;
        var at = target.position().add(step.velocity());
        if (target instanceof ServerPlayer player && com.myriad.character.skills.hanze.IceBarriers.blocksDash(
                player, target.position(), at)) return;
        if (target.level().noCollision(target, target.getBoundingBox().move(step.velocity())))
            target.teleportTo(at.x, at.y, at.z);
    }

    /** One lease for the whole charge, not a new impulse, damage or control every tick. */
    static AbilityRuntime.DashEscort escort(AbilityRuntime.Cast c, LivingEntity target, Vec3 direction,
                                            float wallDamage, int rootTicks, int anchorRootTicks, int barricadeRootTicks) {
        if (!SkillTargets.enemy(c.player, target) || target.level() != c.player.level()) return null;
        var lease = new Push(c, target, KnockbackBuffer.beginIndependent(target));
        PUSHES.put(target.getUUID(), lease);
        var passenger = target instanceof ServerPlayer sp ? AbilityRuntime.Cast.passenger(sp) : null;
        Vec3 separation = target.position().subtract(c.player.position());
        return new AbilityRuntime.DashEscort() {
            Vec3 flat = direction;
            boolean finished, obstructed;
            boolean valid() {
                return !finished && !obstructed && (passenger == null || passenger.valid())
                        && PUSHES.get(lease.target.getUUID()) == lease && lease.target.isAlive() && !lease.target.isRemoved()
                        && lease.target.level() == c.player.level() && SkillTargets.enemy(c.player, lease.target)
                        && KnockbackBuffer.impulseToken(lease.target) == lease.token
                        && lease.target.position().subtract(c.player.position()).subtract(separation).lengthSqr() < 4;
            }
            @Override public Vec3 limit(Vec3 requested) {
                if (!valid()) return null;
                flat = requested.normalize();
                Step step = sweep(c, lease.target, requested);
                if (!step.valid()) return null;
                double fraction = 1;
                if (Math.abs(requested.x) > 1E-7) fraction = Math.min(fraction, Math.abs(step.velocity().x / requested.x));
                if (Math.abs(requested.z) > 1E-7) fraction = Math.min(fraction, Math.abs(step.velocity().z / requested.z));
                return requested.scale(Math.clamp(fraction, 0, 1) * EmergencyStrut.knockbackMultiplier(lease.target));
            }
            @Override public void move(Vec3 movement) {
                Step step = sweep(c, lease.target, movement);
                Vec3 v = step.velocity();
                if (Math.abs(v.y) < .00001) v = new Vec3(v.x, lease.target.getDeltaMovement().y, v.z);
                if (v.horizontalDistanceSqr() > 0) com.myriad.game.arena.MatchAssists.controlled(c.player, lease.target);
                RivetVfx.clamp(c,lease.target,flat);
                if (passenger != null) obstructed = !passenger.step(step.velocity());
                else {
                    send(lease.target, v, lease.target.position().add(v));
                    if (v.horizontalDistanceSqr()>0) com.myriad.game.realm.SkyDescent.displaced(c.player,lease.target);
                }
            }
            @Override public void finish(boolean contactAllowed) {
                if (finished) return;
                boolean live = valid();
                finished = true;
                if (passenger != null) passenger.finish(Vec3.ZERO);
                if (!PUSHES.remove(lease.target.getUUID(), lease)) return;
                // A final probe catches a wall at the exact distance boundary, never a floor/landing.
                Step probe = live && contactAllowed ? sweep(c, lease.target, flat.scale(.02)) : null;
                if (probe != null && probe.valid() && probe.wall()
                        && (probe.barricade() != null || probe.guardrail()
                        || Math.abs(flat.x) > .01 && Math.abs(probe.velocity().x) < .005
                        || Math.abs(flat.z) > .01 && Math.abs(probe.velocity().z) < .005))
                    wallHit(c, lease.target, flat, wallDamage, 0f, rootTicks, anchorRootTicks, barricadeRootTicks, false, false,
                            probe.barricade(), probe.guardrail(), new HashSet<>());
                if (passenger == null && KnockbackBuffer.impulseToken(lease.target) == lease.token) stop(lease.target);
            }
        };
    }

    private static void wallHit(AbilityRuntime.Cast c, LivingEntity target, Vec3 flat,
                                float baseWallDamage, float chargeWallBonus,
                                int rootTicks, int anchorRootTicks, int barricadeRootTicks,
                                boolean hammer, boolean inertia,
                                RivetBarricades.Barricade barricade, boolean guardrail, Set<UUID> waveHits) {
        Vec3 contact = wallPoint(target, flat);
        boolean ownBarricade = barricade != null && barricade.ownerId.equals(c.player.getUUID());
        TacticalAnchor.StrikeResult strike = TacticalAnchor.consumeStrikeResult(c.player, contact, barricade, guardrail);
        boolean anchored = strike != TacticalAnchor.StrikeResult.NONE;
        boolean perfect = strike == TacticalAnchor.StrikeResult.PERFECT;
        WallMaterial material = classifyWallMaterial(target.level(), contact, flat, barricade);

        // Full charge (+25%) and Perfect Strike (+20%) stack additively on base wall damage ONLY.
        float finalBaseWall = baseWallDamage * (1f + chargeWallBonus + (perfect ? ImpactHammer.PERFECT_WALL_BONUS : 0f));
        if (finalBaseWall > 0f) {
            c.damage(target, finalBaseWall, DamageCalc.Kind.PHYSICAL, false);
        }
        // Shield Crush is accounted separately and never multiplied by charge/perfect/shockwave bonuses.
        float shieldCrushDamage = RivetInertia.consumeShieldCrush(c.player);
        if (guardrail) {
            var center = HoldProtocol.center(c.player);
            if (center != null) RivetVfx.rail(c, center, contact);
        }
        if (shieldCrushDamage > 0f) {
            RivetVfx.mechanism(c, contact, flat, RivetVfx.CRUSH);
            c.damage(target, shieldCrushDamage, DamageCalc.Kind.PHYSICAL, false);
        }
        LastWall last = LAST_WALL.get(target.getUUID());
        int duration = (!hammer && ownBarricade) ? barricadeRootTicks : (anchored ? anchorRootTicks : rootTicks);
        if (last != null && last.level() == target.level() && c.now() - last.time() < WALL_ROOT_DR_TICKS) duration = Math.max(1, duration / 2);
        LAST_WALL.put(target.getUUID(), new LastWall(target.level(), c.now()));
        root(c, target, duration);
        if (anchored && StationArmor.onAnchorStrike(c.player)) {
            RivetVfx.mechanism(c, c.player.position().add(0,1,0),
                    contact.subtract(c.player.position().add(0,1,0)), RivetVfx.RETURN);
        }
        BreachRhythm.wallHit(c.player, ownBarricade, anchored);
        if (hammer || !ownBarricade) RivetVfx.wall(c, contact, flat, strike, material);

        boolean inHoldZone = guardrail || HoldProtocol.contains(c.player, contact) || HoldProtocol.contains(c.player, target.position());
        float shockwaveMultiplier = 0f;
        if (!hammer && ownBarricade) {
            RivetBarricades.shatter(c, barricade);
            shockwaveMultiplier = 2.0f;
        } else if ((hammer && inertia) || inHoldZone) {
            shockwaveMultiplier = 1.0f;
        }
        float shockwaveDmg = 0f;
        if (shockwaveMultiplier > 0f) {
            shockwaveDmg = ImpactHammer.triggerShockwave(c, contact, shockwaveMultiplier, waveHits);
        }
        LAST_LEDGER.put(target.getUUID(), new WallLedger(
                finalBaseWall, shieldCrushDamage, shockwaveDmg, strike, material, duration));
    }

    private static Vec3 wallPoint(LivingEntity target, Vec3 direction) {
        Vec3 center = target.getBoundingBox().getCenter();
        double edge = Math.min(Math.abs(direction.x) < 1E-6 ? Double.POSITIVE_INFINITY : target.getBbWidth() * .5 / Math.abs(direction.x),
                Math.abs(direction.z) < 1E-6 ? Double.POSITIVE_INFINITY : target.getBbWidth() * .5 / Math.abs(direction.z));
        return center.add(direction.scale(edge + .015));
    }

    private static Step sweep(AbilityRuntime.Cast c, LivingEntity target, Vec3 desired) {
        Vec3 endpoint = target.position().add(desired);
        if (!target.level().hasChunkAt(BlockPos.containing(endpoint))
                || !target.level().getWorldBorder().isWithinBounds(BlockPos.containing(endpoint))) return new Step(Vec3.ZERO, false, false, null, false);
        RivetBarricades.SweepHit barricadeHit = RivetBarricades.sweepWall(target, desired);
        if (barricadeHit != null) {
            return new Step(barricadeHit.clippedVelocity(), true, true, barricadeHit.barricade(), false);
        }
        Vec3 guardrailClipped = HoldProtocol.guardrailSweep(c.player, target, desired);
        if (guardrailClipped != null) {
            return new Step(guardrailClipped, true, true, null, true);
        }
        var box = target.getBoundingBox();
        Vec3 clipped = Entity.collideBoundingBox(target, desired, box, target.level(), List.of());
        boolean blocked = clipped.horizontalDistanceSqr() + 1E-7 < desired.horizontalDistanceSqr();
        if (!blocked) return new Step(clipped, false, true, null, false);
        boolean grounded = target.onGround() || !target.level().noCollision(target, box.move(0, -.04, 0));
        if (grounded && target.maxUpStep() > 0) {
            var heights = new TreeSet<Double>();
            var region = box.expandTowards(desired).expandTowards(0, target.maxUpStep() + .001, 0);
            for (var shape : target.level().getBlockCollisions(target, region)) for (var obstacle : shape.toAabbs()) {
                double rise = obstacle.maxY - box.minY;
                if (rise > .001 && rise <= target.maxUpStep() + .001) heights.add(rise);
            }
            for (double rise : heights) {
                Vec3 up = Entity.collideBoundingBox(target, new Vec3(0, rise, 0), box, target.level(), List.of());
                if (up.y + 1E-5 < rise) continue;
                Vec3 across = Entity.collideBoundingBox(target, desired, box.move(up), target.level(), List.of());
                if (across.horizontalDistanceSqr() + 1E-7 < desired.horizontalDistanceSqr()) continue;
                Vec3 down = Entity.collideBoundingBox(target, new Vec3(0, -rise, 0), box.move(up).move(across), target.level(), List.of());
                return new Step(new Vec3(across.x, rise + down.y, across.z), false, true, null, false);
            }
        }
        return new Step(clipped, true, true, null, false);
    }

    private static void send(LivingEntity target, Vec3 velocity, Vec3 destination) {
        if (target instanceof net.minecraft.world.entity.Mob mob && mob.isNoAi()) {
            // NoAI camps, lane units and training targets do not run LivingEntity.travel.
            // Move their body through the ordinary collision resolver exactly once here.
            target.move(net.minecraft.world.entity.MoverType.SELF, velocity);
            target.setDeltaMovement(Vec3.ZERO);
        } else target.setDeltaMovement(velocity);
        target.syncVelocity=true;
        target.resetFallDistance();
        if (target instanceof ServerPlayer player) Packets.sendToPlayer(player,
                new AbilityMotionPayload((float) velocity.x, (float) velocity.y, (float) velocity.z,
                        destination.x, destination.y, destination.z, 2));
    }
    private static void stop(LivingEntity target) {
        Vec3 v = new Vec3(0, target.getDeltaMovement().y, 0);
        target.setDeltaMovement(v);
        target.syncVelocity=true;
        if (target instanceof ServerPlayer player) Packets.sendToPlayer(player,
                new NetworkSetup.DashPayload(0, (float) v.y, 0, -1));
    }
    private static net.minecraft.resources.Identifier rootModifierId(UUID ownerId) {
        return net.minecraft.resources.Identifier.fromNamespaceAndPath("myriad", "rivet_wall_root_" + ownerId);
    }
    private static void root(AbilityRuntime.Cast c, LivingEntity target, int ticks) {
        double tenacity = target instanceof ServerPlayer
                ? Math.clamp(target.getAttributeValue(com.myriad.registry.ModAttributes.TENACITY), 0, 60) / 100 : 0;
        int duration = Math.max(1, (int) Math.ceil(ticks * (1 - tenacity)));
        String key = "g1_root/" + c.skill.getId() + "/" + c.player.getUUID();
        long current = ROOTS.stream().filter(root -> root.target() == target && root.key().equals(key))
                .mapToLong(Root::until).max().orElse(0);
        long until = c.now() + duration;
        if (ControlStatusSystem.laterExpiry(current, until) == current) return;
        ROOTS.removeIf(root -> root.target() == target && root.key().equals(key));
        ROOTS.add(new Root(c, target, until, key));
        var speed = target.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            var id = rootModifierId(c.player.getUUID());
            speed.removeModifier(id);
            speed.addTransientModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(
                    id, -1.0, net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
        if (target instanceof ServerPlayer player) {
            com.myriad.player.PlayerDataProvider.get(player).setBuff(key, duration);
            com.myriad.game.arena.MatchAssists.controlled(c.player, player);
            com.myriad.combat.effect.DeathRecaps.control(c.player,player,c.skill.getId(),4,c.now(),duration);
            com.myriad.player.PlayerDataProvider.syncToClient(player);
        }
    }
    private static void pruneExpiredRoots() {
        for (var root : new ArrayList<>(ROOTS)) {
            if (com.myriad.game.duel.DuelCombat.frozen(root.target())) continue;
            if (!root.target().isAlive() || root.target().isRemoved()
                    || DuelClock.now(root.target()) >= root.until()) {
                removeRoot(root);
            }
        }
    }
    /** Authoritative source-aggregated remaining root; also used by managed NPC navigation. */
    public static int rootRemaining(LivingEntity target) {
        pruneExpiredRoots();
        return ROOTS.stream().filter(root -> root.target() == target)
                .mapToInt(root -> (int) Math.max(0, root.until() - DuelClock.now(target))).max().orElse(0);
    }
    /** Managed NoAI navigation respects forced motion and roots while attacks keep their own clock. */
    public static boolean autonomousMovementBlocked(LivingEntity target) {
        pruneExpiredRoots();
        return PUSHES.containsKey(target.getUUID()) || rootRemaining(target) > 0;
    }
    private static void removeRoot(Root root) {
        if (root.target() instanceof ServerPlayer target) {
            com.myriad.player.PlayerDataProvider.get(target).setBuff(root.key(), 0);
            com.myriad.player.PlayerDataProvider.syncToClient(target);
        }
        var speed = root.target().getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
        if (speed != null) speed.removeModifier(rootModifierId(root.cast().player.getUUID()));
        ROOTS.remove(root);
    }
    /** Cleanse received controls without touching this actor's own anchor, zones or protection. */
    public static void cleanse(LivingEntity target) {
        var push = PUSHES.remove(target.getUUID());
        if (push != null) stop(target);
        for (var root : new ArrayList<>(ROOTS)) if (root.target() == target) removeRoot(root);
    }
    public static void reconnect(ServerPlayer previous, ServerPlayer player) {
        var push = PUSHES.get(player.getUUID());
        if (push != null && push.target == previous) push.target = player;
        ROOTS.replaceAll(root -> root.target() == previous
                ? new Root(root.cast(), player, root.until(), root.key()) : root);
    }

    public static void clearAll() {
        for (var push : new ArrayList<>(PUSHES.values())) stop(push.target);
        PUSHES.clear();
        for (var root : new ArrayList<>(ROOTS)) removeRoot(root);
        LAST_WALL.clear();
        LAST_LEDGER.clear();
    }
    static void clear(ServerPlayer owner) {
        for (var push : new ArrayList<>(PUSHES.values())) if (push.cast.player == owner || push.target == owner) {
            if (PUSHES.remove(push.target.getUUID(), push)) stop(push.target);
        }
        for (var root : new ArrayList<>(ROOTS)) if (root.cast().player == owner || root.target() == owner) {
            removeRoot(root);
        }
        LAST_WALL.entrySet().removeIf(entry -> entry.getKey().equals(owner.getUUID())
                || DuelClock.now(owner) - entry.getValue().time() >= 60);
        LAST_LEDGER.remove(owner.getUUID());
    }
}
