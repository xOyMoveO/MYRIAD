package com.myriad.combat;

import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.rework.AttributeSpecializations;
import com.myriad.character.rework.FirstGroupSkills;
import com.myriad.character.skills.chixiao.ChiXiaoSkills;
import com.myriad.character.skills.hanze.HanzeSkills;
import com.myriad.character.skills.lingyuan.LingYuanSkills;
import com.myriad.character.skills.qingluo.QingLuoSkills;
import com.myriad.character.skills.rivet.HoldProtocol;
import com.myriad.character.skills.shuo.ShuoCombat;
import com.myriad.character.skills.sulan.LingFengBiaoJiSkill;
import com.myriad.character.skills.sulan.SuLanPassiveSkill;
import com.myriad.character.skills.xuanchen.MoYangHuZhenSkill;
import com.myriad.character.skills.xuanchen.ZhouTianFuZhenSkill;
import com.myriad.character.skills.yingxiao.rework.NightAudio;
import com.myriad.character.skills.yingxiao.rework.NightBasicVisuals;
import com.myriad.client.DamageFloater;
import com.myriad.game.BaseRules;
import com.myriad.game.DefenseTowerEntity;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.JiarenManager;
import com.myriad.game.LaneSystem;
import com.myriad.game.LobbySafety;
import com.myriad.game.ModState;
import com.myriad.game.MonsterManager;
import com.myriad.game.SpiritFlow;
import com.myriad.game.TrainingGround;
import com.myriad.network.NetworkSetup;
import com.myriad.network.Packets;
import com.myriad.network.UiFeedbackPayload;
import com.myriad.player.EntityState;
import com.myriad.player.EquipmentEffects;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * 集中编排伤害进入（Incoming）、护盾吸收、独立生命池结算、实际扣血后处理与伤害/命中反馈。
 */
public final class DamageEventSystem {
    /** Incoming 阶段记录颜色/暴击，Post 阶段按真正生命损失发送飘字。按 DamageContext 绑定以隔离嵌套伤害。 */
    private static final Map<DamageContext, PendingDamageFloat> PENDING_DAMAGE_FLOATS = new WeakHashMap<>();

    private record PendingDamageFloat(UUID attacker, int type, boolean crit, boolean skill, String abilitySource, boolean direct) { }

    private DamageEventSystem() { }

    public static void clearAll() {
        PENDING_DAMAGE_FLOATS.clear();
    }

    public static void clearFor(UUID playerId) {
        PENDING_DAMAGE_FLOATS.entrySet().removeIf(entry -> entry.getKey().getEntity().getUUID().equals(playerId));
    }

    private static PendingDamageFloat pollDamageFloat(DamageContext transaction) {
        return PENDING_DAMAGE_FLOATS.remove(transaction);
    }

    private static void sendActualDamageFloat(LivingEntity target, PendingDamageFloat pending, float actualDamage) {
        if (pending == null || actualDamage <= 0 || !(target.level() instanceof ServerLevel level)) return;
        ServerPlayer attacker = level.getServer().getPlayerList().getPlayer(pending.attacker());
        if (attacker == null) return;
        // Confirm the primary contact before on-hit passives can recursively deal secondary damage.
        CombatImpactFeedback.confirmed(attacker, target, pending.type(), pending.crit(),
                pending.skill() && !pending.direct(), actualDamage, false, pending.abilitySource());
        if (!pending.skill()) NightBasicVisuals.confirmed(attacker, target);
        if (target instanceof ServerPlayer victim && attacker != victim && !TrainingGround.isTraining(attacker)
                && GameManager.get() != null
                && GameManager.get().factionOf(attacker) != null
                && GameManager.get().factionOf(attacker) != GameManager.get().factionOf(victim)) {
            EntityState.data(victim).putString("myriad_last_hero", attacker.getUUID().toString());
            EntityState.data(victim).putLong("myriad_last_hero_at", level.getGameTime());
            LaneSystem.onHeroAttacked(victim, attacker);
        }
        LifestealSystem.onActualDamage(attacker, target, actualDamage, pending.type(), pending.skill());
        AbilityRuntime.hit(attacker, target, actualDamage, !pending.skill(),
                pending.abilitySource(), pending.direct(), pending.type());
        com.myriad.character.SkillPresentation.hit(attacker, target, pending.crit());
        if (GameManager.get() != null) GameManager.get().recordDamage(attacker, target, actualDamage);
        long hitNow = level.getGameTime();
        if (hitNow - EntityState.data(attacker).getLongOr("myriad_hit_feedback", -10) >= 2) {
            EntityState.data(attacker).putLong("myriad_hit_feedback", hitNow);
            Packets.sendToPlayer(attacker, new UiFeedbackPayload(pending.crit() ? 6 : 5));
        }
        Packets.sendToPlayer(attacker,
                new NetworkSetup.DamageFloatPayload(pending.type(), Math.max(1, Math.round(actualDamage)), pending.crit(),
                        target.getX(), target.getY() + target.getBbHeight() * .8, target.getZ()));
    }

    public static void onIncomingDamage(DamageContext event) {
        if (event.getEntity().level().isClientSide()) {
            return;
        }
        if (LobbySafety.cancelIncomingDamage(event)) {
            return;
        }
        if (!ModState.isEnabled()) {
            return;
        }
        LivingEntity entity = event.getEntity();
        if (event.getSource().getEntity() instanceof ServerPlayer source
                && !TrainingGround.mayInteract(source, entity)) {
            event.setAmount(0.0F);
            event.setCanceled(true);
            return;
        }
        float amountBeforeTargetMitigation = event.getAmount();
        PendingDamageFloat damageFloat = null;
        if (entity.level().isClientSide()) {
            return;
        }

        if (event.getAmount() > 0) {
            com.myriad.game.VisionSystem.revealCombatant(entity);
            com.myriad.game.VisionSystem.revealCombatant(event.getSource().getEntity());
        }
        // Second-batch legacy resonance is retired; new protection uses source-isolated mod shields.
        // 溺尸与幻翼仅作为野怪载体，不继承原版日照燃烧及其持续火焰伤害。
        if (MonsterManager.ignoresSunlightFire(MonsterManager.typeOf(entity))
                && (event.getSource().is(DamageTypes.ON_FIRE) || event.getSource().is(DamageTypes.IN_FIRE))) {
            event.setAmount(0.0f);
            entity.clearFire();
            return;
        }
        // 记录双方战斗时间（暗影猎手脱战判定）
        long gameTime = entity.level().getGameTime();
        PlayerData victim = PlayerDataProvider.get(entity);
        if (victim != null && victim.getCharacterId() != null) {
            victim.setLastCombatGameTime(gameTime);
        }
        if (!(entity instanceof ServerPlayer)) {
            var context = DamageCalc.peekSkillHit(entity);
            if (context == null || context.kind() != DamageCalc.Kind.TRUE)
                event.setAmount((float) (event.getAmount() * HoldProtocol.incoming(entity)));
        }
        if (entity instanceof ServerPlayer victimPlayer) {
            // 青萝【万木回春】：首次低血量保护的一秒无敌优先于其他减伤结算。
            if (!FirstGroupSkills.active(PlayerDataProvider.get(victimPlayer).getCharacterId())
                    && QingLuoSkills.interceptDamage(victimPlayer, event)) {
                return;
            }
            PlayerData qingLuoVictim = PlayerDataProvider.get(victimPlayer);
            if (qingLuoVictim != null && !FirstGroupSkills.active(qingLuoVictim.getCharacterId())
                    && CharacterType.byId(qingLuoVictim.getCharacterId()) == CharacterType.QINGLUO) {
                QingLuoSkills.onQingLuoIncoming(victimPlayer, event);
            }
            if (qingLuoVictim != null && !FirstGroupSkills.active(qingLuoVictim.getCharacterId())
                    && CharacterType.byId(qingLuoVictim.getCharacterId()) == CharacterType.CHIXIAO) {
                ChiXiaoSkills.onIncomingDamage(victimPlayer, event);
            }

            // 凌渊【化形为剑】：剑势期间格挡首次伤害并反制；放在所有减伤结算之前，保证本次完全免伤。
            PlayerData swordVictim = PlayerDataProvider.get(victimPlayer);
            if (swordVictim != null
                    && !FirstGroupSkills.active(swordVictim.getCharacterId())
                    && CharacterType.byId(swordVictim.getCharacterId()) == CharacterType.LINGYUAN
                    && swordVictim.getBuff("huaxingweijian") > 0 && event.getAmount() > 0) {
                LingYuanSkills.onSwordFormBlocked(victimPlayer, event.getSource().getEntity());
                event.setAmount(0.0F);
            }
            var incomingContext = DamageCalc.peekSkillHit(entity);
            if (event.getAmount() > 0 && ShuoCombat.parry(victimPlayer, event.getSource(),
                    incomingContext == null ? null : incomingContext.kind()))
                event.setAmount(0);
            event.setAmount((float) (event.getAmount()
                    * AbilityRuntime.incoming(victimPlayer,
                    incomingContext == null ? null : incomingContext.kind())));

            // 装备特殊机制：兽皮足物理减伤 6%
            EquipmentEffects.onIncomingDamage(victimPlayer, event);
            // 灵盾：伤害命中即触发破盾反馈（无延迟：与伤害同一时刻音效+金色特效）
            PlayerData victimData = PlayerDataProvider.get(victimPlayer);
            if (victimData != null && victimData.getBuff("lingdun") > 0
                    && event.getAmount() > 0 && victimData.getModShield() > 0) {
                if (victimPlayer.level() instanceof ServerLevel sLevel) {
                    sLevel.playSound(null, victimPlayer.getX(), victimPlayer.getY(), victimPlayer.getZ(),
                            SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 0.8f, 1.0f);
                    sLevel.sendParticles(ParticleTypes.END_ROD,
                            victimPlayer.getX(), victimPlayer.getY() + 1.0, victimPlayer.getZ(),
                            16, 0.4, 0.8, 0.4, 0.08);
                }
            }
            // 天刑【天雷护体】：护体期间减伤 20%
            if (victimData != null && victimData.getBuff("tianleihuti") > 0 && event.getAmount() > 0) {
                event.setAmount(event.getAmount() * 0.8f);
            }
            // 墨尘【墨灵护阵】/【周天覆阵】：友方阵内减伤 30% / 25%
            if (event.getAmount() > 0 && MoYangHuZhenSkill.inAllyZone(victimPlayer)) {
                event.setAmount(event.getAmount() * 0.7f);
            } else if (event.getAmount() > 0 && ZhouTianFuZhenSkill.inAllyZone(victimPlayer)) {
                event.setAmount(event.getAmount() * 0.75f);
            }
        }
        // 野怪受伤：按伤害量累计仇恨（仇恨 = 玩家造成的伤害）
        if (event.getSource().getEntity() instanceof LivingEntity attackerEntity
                && MonsterManager.isMonster(entity)) {
            MonsterManager.onAttacked(entity, attackerEntity, event.getAmount());
        }
        // 自定义普攻以 1 点占位伤害进入 Incoming，后续会重算完整物攻伤害。
        // 记录目标侧免伤对占位伤害形成的比例，避免完整伤害覆盖前面已经结算的角色与装备免伤。
        float targetMitigationScale = amountBeforeTargetMitigation > 0.0F
                ? Math.max(0.0F, event.getAmount() / amountBeforeTargetMitigation)
                : 0.0F;
        if (event.getSource().getEntity() instanceof ServerPlayer attacker) {
            DamageCalc.SkillHitContext skillContext = DamageCalc.consumeSkillHit(entity);
            boolean skillHit = skillContext != null;
            float basicAttackMultiplier = DamageCalc.consumeBasicAttackMultiplier(attacker, entity);
            boolean customBasicAttack = basicAttackMultiplier > 0.0F;
            if (skillHit && !customBasicAttack && entity instanceof DefenseTowerEntity) {
                event.setCanceled(true);
                return;
            }
            boolean crit = skillContext != null && skillContext.crit();
            DamageCalc.Kind skillKind = skillContext == null ? null : skillContext.kind();
            // 普通近战攻击：伤害 = 物攻 × 攻击强度 × (0.95~1.05 随机)；跳劈 +10% 伤害；模组暴击率触发暴击（×暴伤）
            if (event.getSource().is(DamageTypes.PLAYER_ATTACK) && !skillHit) {
                // 自定义左键普攻不使用 vanilla attackStrengthTicker；有效命中恒按 100% 物攻结算。
                boolean vanillaMelee = !customBasicAttack && VanillaMeleeAttack.usesVanilla(
                        CharacterType.byId(PlayerDataProvider.get(attacker).getCharacterId()));
                float strength = customBasicAttack ? 1.0f : vanillaMelee
                        ? VanillaMeleeAttack.consumeStrength(attacker, entity)
                        : attacker.getAttackStrengthScale(0.5f);
                // 法师平砍：物攻 ≤ 10 正常全额伤害，> 10 后衰减为 10 + (物攻-10)×0.05
                float ad = (float) attacker.getAttributeValue(ModAttributes.PHYSICAL_ATTACK);
                PlayerData attackData = PlayerDataProvider.get(attacker);
                if (MagicBullet.isMage(attacker) && ad > 10.0f
                        && !FirstGroupSkills.active(attackData == null ? null : attackData.getCharacterId())) {
                    ad = 10.0f + (ad - 10.0f) * 0.05f;
                }
                float phys = ad * (vanillaMelee ? VanillaMeleeAttack.damageScale(strength) : Math.max(0.2f, strength));
                boolean exactBasic = "keheng".equals(PlayerDataProvider.get(attacker).getCharacterId());
                float roll = exactBasic ? 1 : 0.95f + attacker.getRandom().nextFloat() * 0.10f;
                // 跳劈（下落攻击）：伤害 +10%
                if (!exactBasic && attacker.fallDistance > 0.0f) {
                    phys *= 1.10f;
                }
                // 模组暴击判定（角色当前暴击率）
                double chance = Math.max(0.0, Math.min(100.0, attacker.getAttributeValue(ModAttributes.CRIT_CHANCE)));
                if (crit || (chance > 0 && attacker.getRandom().nextDouble() * 100.0 < chance)) {
                    double critDmg = DamageCalc.effectiveCritDamage(attacker);
                    phys *= (float) (critDmg / 100.0);
                    crit = true;
                }
                float finalBasic = phys * roll;

                finalBasic = DamageCalc.applyMitigation(attacker, entity, finalBasic, DamageCalc.Kind.PHYSICAL);
                finalBasic = DamageCalc.applyMonsterCritReduction(entity, finalBasic, crit);
                event.setAmount(Math.max(1.0f, finalBasic) * targetMitigationScale);

                // Preserve explicit ranged falloff/skill multipliers; weak-release scaling is retired.
                if (customBasicAttack && basicAttackMultiplier < 1.0F) {
                    event.setAmount(event.getAmount() * basicAttackMultiplier);
                }
            }
            event.setAmount((float) (event.getAmount()
                    * AbilityRuntime.modifyDamage(attacker, entity,
                    event.getAmount(), customBasicAttack || !skillHit,
                    AbilityRuntime.sourceSkill(), AbilityRuntime.sourceDirect(), skillKind)));
            // 荒古灌顶是野怪奖励，不属于已移除的符石系统。
            PlayerData beastData = PlayerDataProvider.get(attacker);
            if (event.getAmount() > 0 && AbilityRuntime.sourceDirect()
                    && beastData != null && attacker.level().getGameTime() < beastData.getBeastRuneUntil()
                    && entity.isAlive() && !(entity instanceof DefenseTowerEntity)) {
                entity.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 60, 0, false, false));
            }
            PlayerData attackerData = PlayerDataProvider.get(attacker);
            if (attackerData != null) {
                attackerData.setLastCombatGameTime(gameTime);
                if (CharacterType.byId(attackerData.getCharacterId()) == CharacterType.YINGXIAO
                        && !FirstGroupSkills.active(attackerData.getCharacterId())) {
                    // 暗影猎手：普攻和技能背击统一增加30%，不额外生成伤害事件。
                    if (event.getAmount() > 0
                            && !(entity instanceof DefenseTowerEntity)
                            && !isAlly(attacker, entity) && isBehind(attacker, entity)) {
                        event.setAmount(event.getAmount() * 1.30f);
                    }
                    // 保留化影命中破隐，但移除旧被动的150%破隐增伤。
                    if (attackerData.isStealthBonus() && attacker.hasEffect(MobEffects.INVISIBILITY)) {
                        attackerData.setStealthBonus(false);
                        attacker.removeEffect(MobEffects.INVISIBILITY);
                        attacker.removeEffect(MobEffects.SPEED);
                    }
                }
                // 天刑被动【雷殛之体】：保留雷电附伤和连锁溅射，每第三次普攻追加物攻百分比真实伤害。
                if (CharacterType.byId(attackerData.getCharacterId()) == CharacterType.TIANXING
                        && !FirstGroupSkills.active(attackerData.getCharacterId())
                        && event.getSource().is(DamageTypes.PLAYER_ATTACK)
                        && !skillHit && event.getAmount() > 0 && entity.isAlive()) {
                    float adNow = (float) attacker.getAttributeValue(ModAttributes.PHYSICAL_ATTACK);
                    float normalDamage = event.getAmount();
                    DamageCalc.dealDamage(attacker, entity, 3.0F + .25F * adNow, DamageCalc.Kind.MAGIC);
                    ServerLevel lightningLevel = attacker.level();
                    lightningLevel.sendParticles(ParticleTypes.ELECTRIC_SPARK,
                            entity.getX(), entity.getY() + entity.getBbHeight() * .6, entity.getZ(),
                            12, .3, .3, .3, .1);
                    LivingEntity splashTarget = lightningLevel.getEntitiesOfClass(LivingEntity.class,
                            entity.getBoundingBox().inflate(3, 2, 3),
                            other -> other != entity && other != attacker
                                    && SkillTargets.alive(other)
                                    && !isAlly(attacker, other)
                                    && !(other instanceof DefenseTowerEntity)
                                    && other.distanceToSqr(entity) <= 9).stream()
                            .min(Comparator.comparingDouble(other -> other.distanceToSqr(entity)))
                            .orElse(null);
                    if (splashTarget != null) {
                        DamageCalc.dealDamage(attacker, splashTarget, normalDamage * .10F, DamageCalc.Kind.MAGIC);
                        spawnChainLightning(lightningLevel,
                                entity.position().add(0, entity.getBbHeight() * .6, 0),
                                splashTarget.position().add(0, splashTarget.getBbHeight() * .6, 0));
                    }
                    int cnt = attackerData.getPassiveAttackCount() + 1;
                    attackerData.setPassiveAttackCount(cnt);
                    if (cnt % 3 == 0 && entity.isAlive()) {
                        // 3% + 角色等级%的物攻真实伤害：1级为4%，15级为18%。
                        float trueDamage = adNow * (0.03f + Math.max(1, attackerData.getLevel()) * 0.01f);
                        DamageCalc.dealDamage(attacker, entity, trueDamage, DamageCalc.Kind.TRUE);
                    }
                }
                // 素岚被动【风灵】：移动 100 格后，下次普攻附带风系伤害（12 + 成长攻击力倍率）
                if (CharacterType.byId(attackerData.getCharacterId()) == CharacterType.SULAN
                        && !FirstGroupSkills.active(attackerData.getCharacterId())
                        && event.getSource().is(DamageTypes.PLAYER_ATTACK)
                        && !skillHit && event.getAmount() > 0 && entity.isAlive()
                        && SuLanPassiveSkill.consumeWindStrike(attacker)) {
                    float adNow = (float) attacker.getAttributeValue(ModAttributes.PHYSICAL_ATTACK);
                    float wind = 12.0f + (0.30f + 0.03f * Math.max(0, attackerData.getLevel() - 1)) * adNow;
                    DamageCalc.dealDamage(attacker, entity, wind, DamageCalc.Kind.PHYSICAL);
                    if (entity.level() instanceof ServerLevel sLevel) {
                        sLevel.sendParticles(ParticleTypes.CLOUD,
                                entity.getX(), entity.getY() + entity.getBbHeight() * 0.6, entity.getZ(),
                                16, 0.4, 0.4, 0.4, 0.05);
                        sLevel.sendParticles(ParticleTypes.END_ROD,
                                entity.getX(), entity.getY() + entity.getBbHeight() * 0.6, entity.getZ(),
                                8, 0.3, 0.3, 0.3, 0.03);
                    }
                }
                // 寒泽被动【霜寒领域】：每次伤害叠一层寒霜；4 层冰冻；减速增伤与冰冻处决。
                if (CharacterType.byId(attackerData.getCharacterId()) == CharacterType.HANZE
                        && !FirstGroupSkills.active(attackerData.getCharacterId())
                        && event.getAmount() > 0 && entity.isAlive()) {
                    event.setAmount(event.getAmount() * HanzeSkills.onFrostDomainDamage(attacker, entity));
                }
                // 凌渊【剑心通明】：普通攻击获得剑罡；【破绽】使凌渊伤害提高 15%。
                if (CharacterType.byId(attackerData.getCharacterId()) == CharacterType.LINGYUAN
                        && !FirstGroupSkills.active(attackerData.getCharacterId())
                        && event.getAmount() > 0 && entity.isAlive()) {
                    LingYuanSkills.rememberAttackTarget(attacker, entity);
                    if (event.getSource().is(DamageTypes.PLAYER_ATTACK) && !skillHit) {
                        LingYuanSkills.onBasicAttack(attacker, entity, event.getAmount());
                    }
                    if (LingYuanSkills.isFlawed(entity)) {
                        event.setAmount(event.getAmount() * 1.15F);
                    }
                }
                // 赤霄【破阵战意】：对同一敌方英雄的连续有效伤害叠层。
                if (CharacterType.byId(attackerData.getCharacterId()) == CharacterType.CHIXIAO
                        && !FirstGroupSkills.active(attackerData.getCharacterId())
                        && event.getAmount() > 0 && entity.isAlive()) {
                    ChiXiaoSkills.onDamageDealt(attacker, entity);
                }
            }
            // 素岚【灵风标记】：目标受到伤害 +10%（普攻与技能均生效）
            if (event.getAmount() > 0 && LingFengBiaoJiSkill.isMarked(entity)) {
                event.setAmount(event.getAmount() * 1.1f);
            }
            boolean basic = customBasicAttack || !skillHit && event.getSource().is(DamageTypes.PLAYER_ATTACK);
            if (basic && event.getAmount() > 0 && attackerData != null) {
                event.setAmount(event.getAmount()
                        + AttributeSpecializations.pursuitDamage(attacker, attackerData, entity) * targetMitigationScale);
            }
            // 伤害飘字（仅对攻击者可见）：物理=红 / 法术=蓝 / 真实=白
            int type = DamageFloater.TYPE_PHYSICAL;
            if (skillKind != null) {
                // 技能伤害按实际伤害类型区分颜色
                type = switch (skillKind) {
                    case MAGIC -> DamageFloater.TYPE_MAGIC;
                    case TRUE -> DamageFloater.TYPE_TRUE;
                    default -> DamageFloater.TYPE_PHYSICAL;
                };
            } else if (event.getSource().is(DamageTypes.MAGIC) || event.getSource().is(DamageTypes.INDIRECT_MAGIC)) {
                type = DamageFloater.TYPE_MAGIC;
            }
            // Contact audio belongs after actual HP/shield loss, not an unconfirmed crit roll.
            // 此处仍处于 Incoming 阶段，只记录显示上下文；真正数值在 LivingDamageEvent.Post
            // 或独立生命池扣除后发送，避免减伤、吸收与防御导致飘字大于实际掉血。
            damageFloat = new PendingDamageFloat(attacker.getUUID(), type, crit, skillHit && !customBasicAttack,
                    AbilityRuntime.sourceSkill(), AbilityRuntime.sourceDirect());
            // 攻击目标生命显示（非玩家实体，玩家自身血条已有显示）
            if (entity.isAlive() && !(entity instanceof ServerPlayer)) {
                Packets.sendToPlayer(attacker,
                        new NetworkSetup.TargetHealthPayload(entity.getId(),
                                (float) DamageCalc.defenseValue(entity, DamageCalc.Kind.PHYSICAL),
                                (float) DamageCalc.defenseValue(entity, DamageCalc.Kind.MAGIC)));
            }
        }
        // 模组护盾在全部攻防修正完成后吸收最终伤害；生命扣除阶段不再依赖原版吸收生命。
        if (event.getAmount() > 0.0f) {
            float absorbed = ModShieldSystem.consume(entity, event.getAmount(), event.getSource());
            if (absorbed > 0.0f) {
                // Fabric enters after vanilla has set its cooldown; accepted shield/pool hits
                // need the same three-tick cadence as accepted vanilla HP loss.
                entity.damageCooldownTime = 3;
                if (damageFloat != null && event.getSource().getEntity() instanceof ServerPlayer shieldAttacker) {
                    CombatImpactFeedback.confirmed(shieldAttacker, entity, damageFloat.type(),
                            damageFloat.crit(), damageFloat.skill() && !damageFloat.direct(), absorbed, true,
                            damageFloat.abilitySource());
                    // A fully absorbed hit still counts; partial absorption already notifies through the HP-loss path.
                    if (event.getAmount() - absorbed <= .0001f) {
                        AbilityRuntime.hit(shieldAttacker, entity, absorbed, !damageFloat.skill(),
                                damageFloat.abilitySource(), damageFloat.direct(),
                                damageFloat.type() == DamageFloater.TYPE_MAGIC ? 1
                                        : damageFloat.type() == DamageFloater.TYPE_TRUE ? 2 : 0);
                    }
                }
                if (entity instanceof ServerPlayer shieldedPlayer) {
                    DeathRecaps.shield(event, absorbed);
                    CombatTelemetry.recordShieldDamage(shieldedPlayer, absorbed, event.getSource().getEntity());
                    AbilityRuntime.onDamageTaken(shieldedPlayer, event.getSource().getEntity(), absorbed, true);
                    if (event.getAmount() - absorbed <= .0001f && !TrainingGround.isTraining(shieldedPlayer)
                            && event.getSource().getEntity() instanceof ServerPlayer attacker)
                        LaneSystem.defendPlayer(shieldedPlayer, attacker);
                }
                BaseRules.combat(entity, event.getSource().getEntity());
                event.setAmount(Math.max(0.0f, event.getAmount() - absorbed));
            }
        }

        // 野怪：使用模组生命池（原版血量上限 1024），仅在真实生命归零时交由原版完成死亡事件。
        if (MonsterManager.isMonster(entity) && event.getAmount() > 0) {
            if (event.getSource().getEntity() instanceof ServerPlayer jungler
                    && !FirstGroupSkills.active(PlayerDataProvider.get(jungler).getCharacterId())
                    && Arrays.asList(PlayerDataProvider.get(jungler).getEquipmentSlots()).contains("jungle_blade"))
                event.setAmount(event.getAmount() * 1.30f);
            float before = MonsterManager.modHealth(entity);
            boolean lethal = MonsterManager.damageModHealth(entity, event.getAmount());
            float actual = Math.max(0.0F, before - MonsterManager.modHealth(entity));
            if (actual > 0) entity.damageCooldownTime = 3;
            if (actual > 0) BaseRules.combat(entity, event.getSource().getEntity());
            sendActualDamageFloat(entity, damageFloat, actual);
            damageFloat = null;
            if (event.getSource().getEntity() instanceof ServerPlayer ap) {
                Packets.sendToPlayer(ap,
                        new NetworkSetup.JiarenHpPayload(entity.getId(),
                                MonsterManager.modHealth(entity),
                                MonsterManager.modMaxHealth(entity)));
            }
            // 非致命伤害完全由模组生命池吸收；致命时放行足够高的原版伤害触发既有奖励/重生链路。
            event.setAmount(lethal ? 2048.0f : 0.0f);
        }
        // 防御塔与兵线单位：最终伤害进入独立生命池，友军和环境伤害无效。
        boolean laneManaged = LaneSystem.isManaged(entity);
        float laneHealthBefore = laneManaged ? LaneSystem.health(entity) : 0.0F;
        LaneSystem.absorbIncomingDamage(entity, event.getSource(), event);
        if (laneManaged) {
            float actual = Math.max(0.0F, laneHealthBefore - LaneSystem.health(entity));
            if (actual > 0) entity.damageCooldownTime = 3;
            if (actual > 0) BaseRules.combat(entity, event.getSource().getEntity());
            sendActualDamageFloat(entity, damageFloat, actual);
            damageFloat = null;
        }
        // 假人（训练目标）：使用 mod 血量（原版血量上限 1024），只扣 mod 血、阻止原版扣血/死亡，
        // 并把 mod 血量同步给攻击者显示
        if (JiarenManager.isJiaren(entity.getUUID()) && event.getAmount() > 0) {
            float real = event.getAmount();
            if (real > 0) entity.damageCooldownTime = 3;
            if (real > 0) BaseRules.combat(entity, event.getSource().getEntity());
            float before = JiarenManager.hp(entity.getUUID());
            JiarenManager.damage(entity, real);
            event.setAmount(0.0f);
            sendActualDamageFloat(entity, damageFloat, Math.min(real, before));
            damageFloat = null;
            if (event.getSource().getEntity() instanceof ServerPlayer ap) {
                Packets.sendToPlayer(ap,
                        new NetworkSetup.JiarenHpPayload(entity.getId(),
                                JiarenManager.hp(entity.getUUID()),
                                JiarenManager.MAX_HP));
            }
        }
        // 仅当本次伤害仍会进入原版生命扣除链时排队；全额免伤或护盾完全吸收不会留下陈旧上下文。
        if (damageFloat != null && event.getAmount() > 0.0F) {
            PENDING_DAMAGE_FLOATS.put(event, damageFloat);
        }
        SpiritFlow.onDamage(entity);
    }

    /** 所有原版生命实体在护甲、减伤、格挡、吸收生命与生命扣除完成后，以实际生命损失显示飘字。 */
    public static void onDamageApplied(DamageContext transaction, float damage) {
        LivingEntity subject = transaction.getEntity();
        var source = transaction.getSource();
        // 原版默认受击无敌帧较长，会吞掉高频技能与攻速收益；模组对局统一缩短为 3 tick。
        if (!subject.level().isClientSide() && ModState.isEnabled() && damage > 0) {
            subject.damageCooldownTime = 3;
        }
        if (damage > 0) BaseRules.combat(subject, source.getEntity());
        if (subject.level().isClientSide() || !ModState.isEnabled()) return;
        LivingEntity entity = subject;
        if (entity instanceof ServerPlayer victimPlayer) {
            if (damage > 0 && !TrainingGround.isTraining(victimPlayer) && source.getEntity() instanceof ServerPlayer attacker)
                LaneSystem.defendPlayer(victimPlayer, attacker);
            CombatTelemetry.recordDamage(victimPlayer, damage, source.getEntity());
            AbilityRuntime.onDamageTaken(victimPlayer, source.getEntity(), damage, false);
            boolean skillContact = source.getEntity() instanceof ServerPlayer attacker
                    && NightAudio.ownsImpact(AbilityRuntime.sourceSkill())
                    && NightAudio.canHear(attacker, victimPlayer, victimPlayer.getBoundingBox().getCenter());
            Packets.sendToPlayer(victimPlayer,
                    new NetworkSetup.HurtFeedbackPayload(damage, victimPlayer.getMaxHealth(),
                            !skillContact && !transaction.hasShieldBreakSound()));
        }
        // 这些目标已在 Incoming 阶段按各自独立生命池的真实差值发送并消费上下文。
        if (MonsterManager.isMonster(entity)
                || LaneSystem.isManaged(entity)
                || JiarenManager.isJiaren(entity.getUUID())) return;

        sendActualDamageFloat(entity, pollDamageFloat(transaction), damage);
    }

    /**
     * 模组对局中的普通伤害不附带原版击退。明确设计了击退、牵引或推行的技能
     * 直接通过 KnockbackBuffer.apply / motion 施加，因此不会被这里误拦截。
     */
    public static boolean blockVanillaKnockback(LivingEntity subject) {
        if (!ModState.isEnabled() || subject.level().isClientSide()) return false;
        return true;
    }

    /** 攻击者是否在目标背后 */
    private static boolean isBehind(LivingEntity attacker, LivingEntity target) {
        Vec3 toAttacker = attacker.position().subtract(target.position());
        double dist = toAttacker.horizontalDistanceSqr();
        if (dist < 1.0E-4) {
            return false;
        }
        // 使用水平朝向，避免目标抬头低头或双方高度差改变背击判定。
        Vec3 look = Vec3.directionFromRotation(0, target.getYRot());
        return look.x * toAttacker.x + look.z * toAttacker.z < -1.0E-6;
    }

    /** 阵营判定：玩家、兵线单位和防御塔均遵守阵营友军规则。 */
    private static boolean isAlly(ServerPlayer caster, LivingEntity other) {
        if (TrainingGround.isTraining(caster))
            return SkillTargets.ally(caster, other);
        GameManager manager = GameManager.get();
        if (manager == null) {
            return false;
        }
        Faction a = manager.factionOf(caster);
        Faction b = LaneSystem.factionOf(other);
        return a != null && a == b;
    }

    /** 连锁闪电：在被攻击者与被溅射者之间生成一条粗壮曲折的白蓝闪电 */
    private static void spawnChainLightning(ServerLevel level, Vec3 from, Vec3 to) {
        int segments = 8;
        Vec3[] pts = new Vec3[segments + 1];
        pts[0] = from;
        pts[segments] = to;
        double lateral = Math.max(0.3, from.distanceTo(to) * 0.15);
        for (int i = 1; i < segments; i++) {
            Vec3 base = from.lerp(to, (double) i / segments);
            double bend = (level.getRandom().nextDouble() * 2.0 - 1.0) * lateral;
            double angle = level.getRandom().nextDouble() * Math.PI * 2.0;
            pts[i] = base.add(Math.cos(angle) * bend, 0, Math.sin(angle) * bend);
        }
        for (int i = 0; i < segments; i++) {
            Vec3 a = pts[i];
            Vec3 b = pts[i + 1];
            Vec3 seg = b.subtract(a);
            Vec3 right = new Vec3(-seg.z, 0, seg.x);
            if (right.lengthSqr() < 0.001) {
                right = new Vec3(0, 0, 1);
            } else {
                right = right.normalize();
            }
            int n = Math.max(1, (int) Math.ceil(a.distanceTo(b) / 0.3));
            for (int k = 0; k <= n; k++) {
                Vec3 p = a.lerp(b, (double) k / n);
                level.sendParticles(ParticleTypes.ELECTRIC_SPARK,
                        p.x, p.y, p.z, 1, 0.02, 0.02, 0.02, 0.005);
                level.sendParticles(ParticleTypes.ELECTRIC_SPARK,
                        p.x + right.x * 0.25, p.y, p.z + right.z * 0.25, 1, 0, 0, 0, 0);
                if (k % 3 == 0) {
                    level.sendParticles(ParticleTypes.END_ROD, p.x, p.y, p.z, 1, 0, 0, 0, 0);
                }
                if (k % 4 == 0) {
                    level.sendParticles(ParticleTypes.CRIT, p.x, p.y, p.z, 1, 0, 0, 0, 0);
                }
            }
        }
    }
}
