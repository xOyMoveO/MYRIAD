package com.myriad.character.skills.tianxing;

import com.myriad.character.CharacterType;
import com.myriad.character.Skill;
import com.myriad.character.rework.FirstGroupSkills;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.DamageContext;
import com.myriad.combat.DamageEventSystem;
import com.myriad.combat.SkillTargets;
import com.myriad.game.DefenseTowerEntity;
import com.myriad.player.PlayerData;
import com.myriad.registry.ModAttributes;
import java.util.Comparator;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * 雷部·天刑旧版被动：普攻附加雷电伤害、近身连锁溅射，每三次普攻追加真实伤害。
 */
public class TianXingPassiveSkill extends Skill {
   public TianXingPassiveSkill() {
      super("tianxing_passive", 0, 0.0F);
   }

   public boolean isPassive() {
      return true;
   }

   public void cast(ServerPlayer player, PlayerData data) {
   }

   public static void onDamageEvent(DamageContext event, ServerPlayer attacker, LivingEntity target,
           PlayerData data, boolean skillHit) {
      if (CharacterType.byId(data.getCharacterId()) != CharacterType.TIANXING
              || FirstGroupSkills.active(data.getCharacterId())
              || !event.getSource().is(DamageTypes.PLAYER_ATTACK)
              || skillHit || event.getAmount() <= 0 || !target.isAlive()) {
         return;
      }
      float adNow = (float) attacker.getAttributeValue(ModAttributes.PHYSICAL_ATTACK);
      float normalDamage = event.getAmount();
      DamageCalc.dealDamage(attacker, target, 3.0F + .25F * adNow, DamageCalc.Kind.MAGIC);
      ServerLevel level = attacker.level();
      level.sendParticles(ParticleTypes.ELECTRIC_SPARK,
              target.getX(), target.getY() + target.getBbHeight() * .6, target.getZ(),
              12, .3, .3, .3, .1);
      LivingEntity splashTarget = level.getEntitiesOfClass(LivingEntity.class,
              target.getBoundingBox().inflate(3, 2, 3),
              other -> other != target && other != attacker
                      && SkillTargets.alive(other)
                      && !DamageEventSystem.isLegacyDamageAlly(attacker, other)
                      && !(other instanceof DefenseTowerEntity)
                      && other.distanceToSqr(target) <= 9).stream()
              .min(Comparator.comparingDouble(other -> other.distanceToSqr(target)))
              .orElse(null);
      if (splashTarget != null) {
         DamageCalc.dealDamage(attacker, splashTarget, normalDamage * .10F, DamageCalc.Kind.MAGIC);
         spawnChainLightning(level,
                 target.position().add(0, target.getBbHeight() * .6, 0),
                 splashTarget.position().add(0, splashTarget.getBbHeight() * .6, 0));
      }
      int count = data.getPassiveAttackCount() + 1;
      data.setPassiveAttackCount(count);
      if (count % 3 == 0 && target.isAlive()) {
         float trueDamage = adNow * (0.03F + Math.max(1, data.getLevel()) * 0.01F);
         DamageCalc.dealDamage(attacker, target, trueDamage, DamageCalc.Kind.TRUE);
      }
   }

   private static void spawnChainLightning(ServerLevel level, Vec3 from, Vec3 to) {
      int segments = 8;
      Vec3[] points = new Vec3[segments + 1];
      points[0] = from;
      points[segments] = to;
      double lateral = Math.max(0.3, from.distanceTo(to) * 0.15);
      for (int index = 1; index < segments; index++) {
         Vec3 base = from.lerp(to, (double) index / segments);
         double bend = (level.getRandom().nextDouble() * 2.0 - 1.0) * lateral;
         double angle = level.getRandom().nextDouble() * Math.PI * 2.0;
         points[index] = base.add(Math.cos(angle) * bend, 0, Math.sin(angle) * bend);
      }
      for (int index = 0; index < segments; index++) {
         Vec3 start = points[index];
         Vec3 end = points[index + 1];
         Vec3 segment = end.subtract(start);
         Vec3 right = new Vec3(-segment.z, 0, segment.x);
         if (right.lengthSqr() < 0.001) {
            right = new Vec3(0, 0, 1);
         } else {
            right = right.normalize();
         }
         int pointsOnSegment = Math.max(1, (int) Math.ceil(start.distanceTo(end) / 0.3));
         for (int pointIndex = 0; pointIndex <= pointsOnSegment; pointIndex++) {
            Vec3 point = start.lerp(end, (double) pointIndex / pointsOnSegment);
            level.sendParticles(ParticleTypes.ELECTRIC_SPARK,
                    point.x, point.y, point.z, 1, 0.02, 0.02, 0.02, 0.005);
            level.sendParticles(ParticleTypes.ELECTRIC_SPARK,
                    point.x + right.x * 0.25, point.y, point.z + right.z * 0.25, 1, 0, 0, 0, 0);
            if (pointIndex % 3 == 0) {
               level.sendParticles(ParticleTypes.END_ROD, point.x, point.y, point.z, 1, 0, 0, 0, 0);
            }
            if (pointIndex % 4 == 0) {
               level.sendParticles(ParticleTypes.CRIT, point.x, point.y, point.z, 1, 0, 0, 0, 0);
            }
         }
      }
   }
}
