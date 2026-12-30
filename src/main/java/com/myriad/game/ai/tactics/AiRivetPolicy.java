package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.rivet.BreachCharge;
import com.myriad.character.skills.rivet.BreachRhythm;
import com.myriad.character.skills.rivet.EmergencyStrut;
import com.myriad.character.skills.rivet.HoldProtocol;
import com.myriad.character.skills.rivet.ImpactHammer;
import com.myriad.character.skills.rivet.RivetBarricades;
import com.myriad.character.skills.rivet.RivetInertia;
import com.myriad.character.skills.rivet.RivetInputBuffer;
import com.myriad.character.skills.rivet.TacticalAnchor;
import com.myriad.character.skills.rivet.TowCable;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import com.myriad.network.payload.RivetInputPayload;
import com.myriad.network.payload.RivetInputPayload.Action;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Place a backstop for the hammer, or a screen between an attacker and a retreating ally. */
final class AiRivetPolicy extends AiHeroPolicy {
    private static final int DEPLOY = 1, LIFT = 2, SWING = 3, INERTIA = 4, BUFFER_BASIC = 5;
    private long nextPlacement, liftedAt;
    private long sightingSince = -1;
    private int missedPlacements;
    private boolean buffered;

    @Override AiProgressionManager.HeroBuild build(boolean b) {
        return b ? profile(CharacterType.RIVET, true, "BBB", "strength", "defense", "cooldown", "movement_speed")
                : profile(CharacterType.RIVET, false, "AAA", "defense", "cooldown", "strength", "movement_speed");
    }

    // W already functions at rank zero. Both branches want E online before improving the wall cooldown.
    @Override String unlockOrder(boolean b) { return "QEW"; }
    @Override double basicRange(Context c) { return BasicAttackSystem.MELEE_REACH; }
    @Override double clearRange(Context c) {
        return c.ready(0) && c.obs().self().manaRatio() > .58 ? ImpactHammer.HIT_RANGE : 0;
    }
    @Override void reset() {
        nextPlacement = liftedAt = missedPlacements = 0;
        sightingSince = -1;
        buffered = false;
    }

    @Override Plan decide(Context c) {
        var p = c.player();
        var self = c.obs().self();
        var pos = self.pos();
        double d = c.distance();
        boolean towing = RivetInertia.isTowing(p);
        if (ImpactHammer.isCharging(p)) return swing(c);
        if (RivetInertia.hasInertia(p) && c.enemy() && d <= ImpactHammer.HIT_RANGE && c.ready(0)) {
            return customShot(INERTIA, 0);
        }
        if (towing) {
            if (c.retreat() && c.ready(2)) return cast(2).move(new MoveInput(-1, 0, false, false, false));
            return track(0).move(MoveInput.NONE);
        }
        if (self.dashing() || self.casting()) return track(0);

        var device = TacticalAnchor.anchor(p);
        Vec3 anchor = device == null ? null : device.point();
        boolean near = anchor != null && TacticalAnchor.nearAnchor(p, EmergencyStrut.ANCHOR_RADIUS);
        boolean allyAtRisk = false;
        for (var ally : c.obs().allies()) {
            if (!ally.alive() || ally.hpRatio() > .65 && !ally.crowdControlled()) continue;
            if (ally.pos().distanceToSqr(pos) <= EmergencyStrut.ALLY_RADIUS * EmergencyStrut.ALLY_RADIUS
                    || near && ally.pos().distanceToSqr(anchor) <= EmergencyStrut.RESONANCE_RADIUS * EmergencyStrut.RESONANCE_RADIUS) {
                allyAtRisk = true;
                break;
            }
        }
        boolean threatened = c.incoming() || c.enemy() && d <= 6;
        if (!c.majorB() && c.ready(2) && threatened
                && (allyAtRisk || self.hpRatio() <= .55 || c.retreat() || near && d <= 4)) return cast(2);
        if (c.retreat()) {
            if (c.majorB() && c.ready(2) && anchor != null && pos.distanceToSqr(anchor) > 16
                    && anchor.subtract(pos).normalize().dot(c.escape()) > .68 && safeTow(c, anchor)) return cast(2);
            if (c.enemy() && d >= 3.2 && d < 11 && canPlace(c)) {
                var screen = wall(c, true);
                if (screen != null) return screen;
            }
            if (c.enemy() && d <= ImpactHammer.HIT_RANGE && c.ready(0)) return shot(0, 0);
            return idle();
        }
        if (!c.enemy()) {
            if (c.farm() == null) return idle();
            if (c.farm().waveClear() && d <= ImpactHammer.HIT_RANGE && c.ready(0) && self.manaRatio() > .58) {
                return shot(0, 0);
            }
            return basic(0);
        }

        var enemy = c.focus();
        var direction = enemy.lastKnownPos.subtract(pos).multiply(1, 0, 1).normalize();
        boolean peel = c.micro() != null && c.micro().stance() == Stance.PEEL_ALLY;
        boolean easy = c.difficulty() == AiDifficulty.EASY;
        boolean inZone = near && anchor.distanceToSqr(enemy.lastKnownPos) < 25;
        if (!c.ultimateB() && c.ready(3) && inZone && (allyAtRisk || peel || self.hpRatio() < .75 || c.commit())) {
            return cast(3);
        }
        boolean backed = anchor != null && behindTarget(c, anchor, direction);
        if (c.passiveB() && d <= BasicAttackSystem.MELEE_REACH
                && PlayerDataProvider.get(p).getBuff(BreachRhythm.BUFF_RHYTHM) > 0) return basic(0);
        if (canPlace(c) && d <= 7.7 && !backed && !inZone && !(peel && d < ImpactHammer.HIT_RANGE)) {
            var placement = wall(c, !c.ultimateB() && d >= 4 && (peel || allyAtRisk || !c.commit()));
            if (placement != null) return placement;
        }
        if (c.ready(0) && d <= ImpactHammer.HIT_RANGE + (easy ? 0 : .45)) return customShot(LIFT, 0);
        if ((c.majorB() || c.ultimateB()) && !self.rooted() && c.commit()) {
            // The owner's charge stops at their own barricade. Without it, check
            // the whole fifteen-block carry and avoid dragging a victim away from allies.
            if (c.ultimateB() && c.ready(3) && d > 3.5 && d <= 12 && (backed && device.barricade()
                    ? c.safe(pos.add(direction.scale(d)))
                    : (peel || enemy.crowdControlled || enemy.lastKnownHp < .4 * enemy.lastKnownMaxHp)
                        && c.safe(pos.add(direction.scale(BreachCharge.DISTANCE))))) return shot(3, 0);
            if (c.majorB() && c.ready(2) && anchor != null && d > 4 && d <= 13
                    && anchor.distanceToSqr(enemy.lastKnownPos) < 12 && safeTow(c, anchor)) return cast(2);
        }
        if (!c.ultimateB() && inZone && d < 2.8 && enemy.crowdControlled) return basic(0).move(MoveInput.NONE);
        return basic(0);
    }

    private static boolean safeTow(Context c, Vec3 anchor) {
        Vec3 pos = c.obs().self().pos();
        return c.obs().ownerHints().rivetTowReachable() && pos.distanceToSqr(anchor) <= TowCable.RANGE * TowCable.RANGE
                && c.safe(new Vec3(anchor.x, pos.y, anchor.z));
    }

    private static boolean behindTarget(Context c, Vec3 anchor, Vec3 dir) {
        Vec3 delta = anchor.subtract(c.focus().lastKnownPos).multiply(1, 0, 1);
        double forward = delta.dot(dir);
        return forward > 0 && forward < 3.3 && delta.lengthSqr() - forward * forward < 1.8;
    }

    private boolean canPlace(Context c) { return c.now() >= nextPlacement && c.ready(1); }

    private Plan wall(Context c, boolean screen) {
        Vec3 pos = c.obs().self().pos();
        Vec3 enemy = c.focus().lastKnownPos;
        Vec3 dir = enemy.subtract(pos).multiply(1, 0, 1).normalize();
        // Try a slightly different line after an obstruction, keeping the enemy on the hammer axis.
        double side = switch (missedPlacements % 3) { case 1 -> .65; case 2 -> -.65; default -> 0; };
        if (!screen && !c.focus().crowdControlled && c.difficulty() != AiDifficulty.EASY) {
            // The target can leave the hammer axis between placing W and swinging Q.
            var drift = c.focus().lastKnownVel.multiply(1, 0, 1).scale(5);
            if (drift.lengthSqr() > 1) drift = drift.normalize();
            enemy = enemy.add(drift);
            dir = enemy.subtract(pos).multiply(1, 0, 1).normalize();
        }
        Vec3 feet = screen ? pos.add(dir.scale(Math.min(3, c.distance() * .53))) : enemy.add(dir.scale(1.7));
        feet = feet.add(-dir.z * side, -.025, dir.x * side);
        var p = c.player();
        if (sightingSince < 0) sightingSince = c.now();
        if (c.now() - sightingSince < 6) {
            // A broad attack cone often points over the floor. Wait for the real downward ray.
            if (!AiSkillPlacement.isAimAligned(p, feet, 5)) return watch(feet);
            Vec3 eye = p.getEyePosition(), end = eye.add(p.getLookAngle().scale(TacticalAnchor.PLACEMENT_RANGE));
            var block = BlockPos.containing(end);
            if (p.level().getChunkSource().getChunkNow(block.getX() >> 4, block.getZ() >> 4) != null) {
                var hit = p.level().clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
                if (hit.getType() == HitResult.Type.BLOCK && hit.getDirection() == Direction.UP
                        && hit.getLocation().distanceToSqr(feet) <= 1.15 * 1.15) {
                    Vec3 normal = pos.subtract(hit.getLocation()).multiply(1, 0, 1);
                    if (RivetBarricades.isFootprintValid(p.level(), hit.getLocation(), normal)) {
                        return custom(DEPLOY, feet);
                    }
                } else if (c.now() - sightingSince < 3) return watch(feet);
            }
        }
        // Reposition or take a different action while the previous footprint remains obstructed.
        deferPlacement(c);
        return null;
    }

    private void deferPlacement(Context c) {
        sightingSince = -1;
        nextPlacement = c.now() + Math.min(36, 10 + ++missedPlacements * 6);
    }

    private Plan swing(Context c) {
        // There is no player cancel edge. Stop tracking immediately on loss of sight,
        // leaving the normal timeout to handle an already-raised hammer.
        if (!c.enemy()) return idle();
        long age = c.now() - liftedAt;
        boolean urgent = c.retreat() || c.incoming() || c.micro() != null && c.micro().stance() == Stance.PEEL_ALLY;
        int hold = urgent ? 1 : c.difficulty() == AiDifficulty.EASY ? 7
                : c.focus().crowdControlled || c.distance() > ImpactHammer.HIT_RANGE ? 14 : ImpactHammer.WINDUP_TICKS;
        if (age < hold) return track(0);
        if (!buffered && !urgent && c.passiveB() && c.difficulty() != AiDifficulty.EASY && c.distance() < 3
                && age < ImpactHammer.MAX_CHARGE_TICKS - 2) return customShot(BUFFER_BASIC, 0);
        return customShot(SWING, 0);
    }

    @Override int customSlot(int code) {
        return switch (code) {
            case DEPLOY -> 1;
            case INERTIA, SWING -> 0;
            default -> CUSTOM;
        };
    }

    @Override boolean custom(Context c, AiActionGateway actions, int code) {
        Action edge = switch (code) {
            case DEPLOY -> Action.DEPLOY_W;
            case LIFT, INERTIA -> Action.Q_CHARGE_START;
            case BUFFER_BASIC -> Action.BASIC_FOLLOWUP;
            case SWING -> Action.Q_CHARGE_RELEASE;
            default -> throw new IllegalArgumentException("Unknown hammer gesture");
        };
        var p = c.player();
        int before = AbilityRuntime.castToken(p);
        boolean accepted = actions.rivetInput(p, new RivetInputPayload(edge, 0)).accepted();
        if (code == DEPLOY) {
            if (!accepted || AbilityRuntime.castToken(p) == before) {
                deferPlacement(c);
                return false;
            }
            sightingSince = -1;
            missedPlacements = 0;
            nextPlacement = c.now() + 12;
            return true;
        }
        if (!accepted) return false;
        if (code == LIFT) {
            liftedAt = c.now();
            buffered = false;
            return ImpactHammer.isCharging(p);
        }
        if (code == BUFFER_BASIC) {
            var pending = RivetInputBuffer.peek(p);
            buffered = pending != null && pending.kind() == RivetInputBuffer.Kind.BASIC_FOLLOWUP;
            return buffered;
        }
        return AbilityRuntime.castToken(p) != before;
    }
}
