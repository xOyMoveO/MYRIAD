package com.myriad.combat;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.combat.HurtDirection.Octant;
import com.myriad.combat.HurtDirection.Source;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.lane.DefenseTowerEntity;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lobby.MatchSpectators;
import com.myriad.game.training.TrainingGround;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModEntities;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Server-only. Evaluate the observer's own vision before combat reveal or any reactive effects. */
public final class IncomingDamage {
    private IncomingDamage() {}

    record Bearing(Octant octant, Source source) {
        static final Bearing UNKNOWN = new Bearing(Octant.UNKNOWN, Source.UNKNOWN);

        HurtDirection resolve(float loss, float maximum) {
            return source == Source.UNKNOWN ? HurtDirection.UNKNOWN
                    : new HurtDirection(octant, source, HurtDirection.weight(loss, maximum));
        }
    }

    /** Only the damage source of the direct player hit can opt out of vanilla motion sync. */
    public enum Impact { DEFAULT, KEEP_PLAYER_MOTION }

    // Custom flights use the same playerAttack source as melee. Only the directly struck body
    // may consume the segment, once. Neither a nested passive nor a later mark can inherit it.
    private static final ScopedValue<Contact> CONTACT = ScopedValue.newInstance();
    private static final class Contact {
        final ServerPlayer owner;
        final LivingEntity target;
        final Vec3 from, to;
        final Impact impact;
        boolean used;

        Contact(ServerPlayer owner, LivingEntity target, Vec3 from, Vec3 to, Impact impact) {
            this.owner = owner;
            this.target = target;
            this.from = from;
            this.to = to;
            this.impact = impact;
        }
    }

    /** Bind only at a visible flight's authoritative collision, never at launch or at a ground blast. */
    public static <T> T flight(ServerPlayer owner, LivingEntity target, Vec3 from, Vec3 to, Supplier<T> action) {
        return flight(owner, target, from, to, Impact.DEFAULT, action);
    }

    public static <T> T flight(ServerPlayer owner, LivingEntity target, Vec3 from, Vec3 to, Impact impact, Supplier<T> action) {
        if (!(target instanceof ServerPlayer) || target instanceof AiHeroPlayer) return action.get();
        var segment = from == null || to == null ? new Contact(owner, target, Vec3.ZERO, Vec3.ZERO, impact)
                : new Contact(owner, target, from, to, impact);
        return ScopedValue.where(CONTACT, segment).call(action::get);
    }

    // Read at source creation, before capture claims the contact and any nested on-hit damage runs.
    static boolean preservesPlayerMotion(LivingEntity attacker, LivingEntity target) {
        if (!CONTACT.isBound()) return false;
        Contact hit = CONTACT.get();
        return !hit.used && hit.owner == attacker && hit.target == target
                && hit.impact == Impact.KEEP_PLAYER_MOTION;
    }

    /** Explicit melee skill contact. Other typed damage defaults to unknown (area, echo, delayed mark). */
    public static <T> T melee(ServerPlayer owner, LivingEntity target, Supplier<T> action) {
        if (!(target instanceof ServerPlayer) || target instanceof AiHeroPlayer) return action.get();
        return ScopedValue.where(CONTACT, new Contact(owner, target, null, null, Impact.DEFAULT)).call(action::get);
    }

    static boolean recipient(ServerPlayer victim) {
        return !(victim instanceof AiHeroPlayer) && victim.isAlive() && !victim.isRemoved()
                && !victim.isSpectator() && victim.getCamera() == victim
                && !HeroRespawnSystem.isWaiting(victim) && !MatchSpectators.watching(victim)
                && TrainingGround.canFight(victim);
    }

    static Bearing capture(ServerPlayer victim, DamageContext event) {
        Contact hit = CONTACT.isBound() ? CONTACT.get() : null;
        if (hit != null) {
            if (hit.used || hit.owner != event.getSource().getEntity() || hit.target != victim) return Bearing.UNKNOWN;
            // Claim even a hidden first hit: revealCombatant must not authorize its nested follow-up.
            hit.used = true;
        }
        if (!recipient(victim) || Boolean.getBoolean("myriad.disableHurtDirection")
                || !victim.level().getServer().isRunning()) return Bearing.UNKNOWN;
        var damage = event.getSource();
        var owner = damage.getEntity();
        if (!(owner instanceof LivingEntity actor) || actor == victim || actor.level() != victim.level()
                || !actor.isAlive() || actor.isRemoved() || actor.isSpectator()
                || (actor.isInvisible() || actor.isInvisibleTo(victim)) && !VisionSystem.teamTrueSight(victim, actor)
                || !SkillTargets.hostile(victim, actor)) return Bearing.UNKNOWN;
        if (actor instanceof DefenseTowerEntity tower) {
            if (tower.getType() != ModEntities.DEFENSE_TOWER.get() || tower.towerFaction() == 0
                    || !LaneSystem.isTower(tower) || damage.getDirectEntity() != tower
                    || !VisionSystem.personallySeesPoint(victim, tower.position())
                    || !(victim.hasLineOfSight(tower) || victim.hasLineOfSight(tower,
                            ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, tower.getY() + 1.5))) return Bearing.UNKNOWN;
            return bearing(tower.position().subtract(victim.position()), Source.TOWER);
        }
        if (!(actor instanceof ServerPlayer hero) || !TrainingGround.canFight(hero)
                || !FirstGroupSkills.active(PlayerDataProvider.get(hero).getCharacterId())
                || !VisionSystem.personallySeesHero(victim, hero) || !victim.hasLineOfSight(hero))
            return Bearing.UNKNOWN;
        if (damage.getDirectEntity() instanceof Projectile projectile) {
            if (projectile.getOwner() != hero || projectile.level() != victim.level()
                    || projectile.isInvisible() || projectile.isInvisibleTo(victim) || projectile.isRemoved()
                    || !PlayerLookup.tracking(projectile).contains(victim)) return Bearing.UNKNOWN;
            Vec3 end = projectile.position();
            return projectile(victim, end.subtract(projectile.getDeltaMovement()), end);
        }
        if (damage.getDirectEntity() != hero || !damage.is(DamageTypes.PLAYER_ATTACK)
                || !AbilityRuntime.sourceDirect()) return Bearing.UNKNOWN;
        if (hit != null) {
            if (hit.from != null) return projectile(victim, hit.from, hit.to);
        } else {
            // An ordinary vanilla swing has no skill context. A typed caster shot can never
            // fall through to a direction derived from the shooter's current position.
            if (DamageCalc.isSkillHit(victim) || !VanillaMeleeAttack.usesVanilla(
                    CharacterType.byId(PlayerDataProvider.get(hero).getCharacterId()))) return Bearing.UNKNOWN;
        }
        return bearing(hero.position().subtract(victim.position()), Source.HERO);
    }

    private static Bearing projectile(ServerPlayer victim, Vec3 from, Vec3 to) {
        if (from == null || to == null || from.distanceToSqr(to) < 1e-6
                || !visible(victim, from) || !visible(victim, to)) return Bearing.UNKNOWN;
        return bearing(from.subtract(to), Source.PROJECTILE);
    }

    private static boolean visible(ServerPlayer victim, Vec3 point) {
        if (!Double.isFinite(point.x) || !Double.isFinite(point.y) || !Double.isFinite(point.z)
                || !VisionSystem.personallySeesPoint(victim, point)
                || !victim.level().hasChunkAt(BlockPos.containing(point))) return false;
        return victim.level().clip(new ClipContext(victim.getEyePosition(), point,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, victim)).getType() == HitResult.Type.MISS;
    }

    private static Bearing bearing(Vec3 vector, Source source) {
        Octant octant = HurtDirection.quantize(vector.x, vector.z);
        return octant == Octant.UNKNOWN ? Bearing.UNKNOWN : new Bearing(octant, source);
    }
}
