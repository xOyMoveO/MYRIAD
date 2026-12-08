package com.myriad.character.skills.yingxiao;

import com.myriad.character.CharacterType;
import com.myriad.character.Skill;
import com.myriad.character.rework.FirstGroupSkills;
import com.myriad.combat.DamageContext;
import com.myriad.combat.DamageEventSystem;
import com.myriad.player.PlayerData;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * 影刹·夜影 被动【暗影猎手】：从敌人背后造成的普攻及技能伤害提高30%。
 * 实际伤害修正在本角色的服务端伤害钩子完成。
 */
public class YingXiaoPassiveSkill extends Skill {
   public YingXiaoPassiveSkill() {
      super("yingxiao_passive", 0, 0.0F);
   }

   public boolean isPassive() {
      return true;
   }

   public void cast(ServerPlayer player, PlayerData data) {
   }

   public static void onDamageEvent(DamageContext event, ServerPlayer attacker, LivingEntity target,
           PlayerData data, boolean skillHit) {
      if (CharacterType.byId(data.getCharacterId()) != CharacterType.YINGXIAO
              || FirstGroupSkills.active(data.getCharacterId())) {
         return;
      }
      // 暗影猎手：普攻和技能背击统一增加30%，不额外生成伤害事件。
      if (event.getAmount() > 0
              && !(target instanceof com.myriad.game.DefenseTowerEntity)
              && !DamageEventSystem.isLegacyDamageAlly(attacker, target) && isBehind(attacker, target)) {
         event.setAmount(event.getAmount() * 1.30F);
      }
      // 保留化影命中破隐，但移除旧被动的150%破隐增伤。
      if (data.isStealthBonus() && attacker.hasEffect(MobEffects.INVISIBILITY)) {
         data.setStealthBonus(false);
         attacker.removeEffect(MobEffects.INVISIBILITY);
         attacker.removeEffect(MobEffects.SPEED);
      }
   }

   private static boolean isBehind(LivingEntity attacker, LivingEntity target) {
      Vec3 toAttacker = attacker.position().subtract(target.position());
      if (toAttacker.horizontalDistanceSqr() < 1.0E-4) {
         return false;
      }
      Vec3 look = Vec3.directionFromRotation(0, target.getYRot());
      return look.x * toAttacker.x + look.z * toAttacker.z < -1.0E-6;
   }
}
