package com.myriad.combat;

import com.myriad.game.duel.DuelClock;
import com.myriad.combat.DamageContext.Attack;
import com.myriad.combat.effect.DeathRecaps;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.combat.effect.LifestealSystem;
import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.AttributeSpecializations;
import com.myriad.character.FirstGroupSkills;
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
import com.myriad.character.skills.yingxiao.NightAudio;
import com.myriad.character.skills.yingxiao.NightBasicVisuals;
import com.myriad.character.skills.yingxiao.YingXiaoPassiveSkill;
import com.myriad.character.skills.tianxing.TianXingPassiveSkill;
import com.myriad.client.overlay.DamageFloater;
import com.myriad.game.BaseRules;
import com.myriad.game.lane.DefenseTowerEntity;
import com.myriad.character.skills.rivet.RivetVfx;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchTelemetry;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lobby.LobbySafety;
import com.myriad.game.ModState;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.lane.SpiritFlow;
import com.myriad.game.training.TrainingGround;
import com.myriad.network.NetworkSetup;
import com.myriad.network.Packets;
import com.myriad.player.EntityState;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;

/**
 * 集中编排伤害进入（Incoming）、护盾吸收、独立生命池结算、实际扣血后处理与伤害/命中反馈。
 */
public final class DamageEventSystem {
    @FunctionalInterface
    private interface LegacyDamageHook {
        void apply(DamageContext event, ServerPlayer attacker, LivingEntity target,
                PlayerData attackerData, boolean skillHit);
    }

    private static final List<LegacyDamageHook> LEGACY_DAMAGE_HOOKS = List.of(
            YingXiaoPassiveSkill::onDamageEvent,
            TianXingPassiveSkill::onDamageEvent,
            SuLanPassiveSkill::onDamageEvent,
            HanzeSkills::onDamageEvent,
            LingYuanSkills::onDamageEvent,
            ChiXiaoSkills::onDamageEvent);

    private DamageEventSystem() { }

    public static void clearAll() {
        CombatImpactFeedback.clearAll();
        HitBloodVisuals.clearAll();
    }

    public static void clearFor(UUID playerId) {
        CombatImpactFeedback.clearFor(playerId);
        HitBloodVisuals.clearFor(playerId);
    }

    /** Used by settled hits and by explicit shield shatter, which bypasses vanilla damage. */
    public static void receivedAttack(LivingEntity target) {
        if (target instanceof ServerPlayer hero && VisionSystem.tactical(hero)) {
            VisionSystem.revealCombatant(hero);
            com.myriad.game.arena.TacticalSupplySystem.interruptDismantle(hero);
            var sky=com.myriad.game.GameManager.skyBattle();
            if (sky!=null) sky.interrupt(hero);
        } else if (target instanceof com.myriad.character.skills.huzuo.ActorEntity actor
                && VisionSystem.tactical(com.myriad.character.skills.huzuo.TwinState.owner(actor))) {
            VisionSystem.revealCombatant(actor);
        }
    }

    /** One server-side result for attacker and victim, before recursive on-hit callbacks. */
    private static void settle(DamageContext event, float actualDamage) {
        var result = event.finish(actualDamage);
        if (result == null) return;
        com.myriad.game.training.PracticeStats.settled(result,event.attack==null?-1:event.attack.type(),event.postDefense);
        var target = result.target();
        var source = result.source().getEntity();
        receivedAttack(target);
        if (target instanceof ServerPlayer victim) {
            if (victim instanceof AiHeroPlayer ai && event.attack != null && source instanceof ServerPlayer
                    && (event.attack.type() == DamageFloater.TYPE_PHYSICAL || event.attack.type() == DamageFloater.TYPE_MAGIC)) {
                ai.adaptation().damage(event.attack.type() == DamageFloater.TYPE_MAGIC,
                        result.healthLoss() + result.absorbed(), victim.level().getGameTime());
            }
            // Only a completed transaction with positive shield or health loss qualifies.
            com.myriad.character.skills.qingluo.BorrowedLife.onHeroDamaged(victim, source);
            if (result.healthLoss() > 0) {
                CombatTelemetry.recordDamage(victim, result.healthLoss(), source);
                AbilityRuntime.onDamageTaken(victim, source, result.healthLoss(), false);
            }
        }
        if (target instanceof ServerPlayer victim && IncomingDamage.recipient(victim)) {
            float health = result.healthLoss();
            float maxHealth = victim.getMaxHealth();
            var bearing = result.periodic() ? HurtDirection.UNKNOWN : event.incoming.resolve(health, maxHealth);
            boolean skillContact = source instanceof ServerPlayer attacker
                    && NightAudio.ownsImpact(result.abilitySource())
                    && NightAudio.canHear(attacker, victim, victim.getBoundingBox().getCenter());
            if (health > 0 || !Boolean.getBoolean("myriad.disableHurtDirection")) {
                Packets.sendToPlayer(victim, new NetworkSetup.HurtFeedbackPayload(health, maxHealth,
                        health > 0 && !skillContact && !result.shieldBreakSound(), bearing));
            }
        }
        if (event.attack != null && source instanceof ServerPlayer attacker) {
            CombatImpactFeedback.confirmed(attacker, result, event.attack.type(), event.visibleTarget);
            if (result.healthLoss() == 0) {
                // Shield-only contact has no HP-based leech, damage statistic or floater.
                notifyHit(attacker, result, event.attack);
            } else if (target.level() instanceof ServerLevel level) {
                // Preserve the original online/registered-AI gate for stats, leech and recursive procs.
                var owner = com.myriad.game.ai.AiMatchRuntime.resolveHero(level.getServer(), attacker.getUUID());
                if (owner == attacker) applyHealthLoss(owner, event, result);
            }
        }
    }

    private static void notifyHit(ServerPlayer attacker, DamageContext.Settlement result, Attack attack) {
        float amount = result.healthLoss() > 0 ? result.healthLoss() : result.absorbed();
        AbilityRuntime.hit(attacker, result.target(), amount, !attack.skill(),
                attack.abilitySource(), attack.direct(), attack.type());
    }

    private static void applyHealthLoss(ServerPlayer attacker, DamageContext event, DamageContext.Settlement result) {
        float actualDamage = result.healthLoss();
        LivingEntity target = event.getEntity();
        Attack pending = event.attack;
        if (!(target.level() instanceof ServerLevel level)) return;
        if (pending.directBasic() && event.result().absorbed() == 0) RivetVfx.basicContact(attacker,target,RivetVfx.HERO);
        emitHitBlood(attacker, target, actualDamage, pending.crit(), pending.skill() && !pending.direct());
        if (!pending.skill()) {
            NightBasicVisuals.confirmed(attacker, target);
            com.myriad.character.skills.tianxing.ThunderBasicVisuals.confirmed(attacker, target);
        }
        var victim=com.myriad.character.skills.huzuo.TwinState.owner(target);
        if (victim!=null && attacker != victim && !TrainingGround.isTraining(attacker)
                && GameManager.get() != null
                && GameManager.get().factionOf(attacker) != null
                && GameManager.get().factionOf(attacker) != GameManager.get().factionOf(victim)) {
            EntityState.data(victim).putString("myriad_last_hero", attacker.getUUID().toString());
            EntityState.data(victim).putLong("myriad_last_hero_at", level.getGameTime());
            LaneSystem.onHeroAttacked(target, attacker);
        }
        LifestealSystem.onActualDamage(attacker, target, actualDamage, pending.type(), pending.skill());
        notifyHit(attacker, result, pending);
        com.myriad.character.SkillPresentation.hit(attacker, target, pending.crit());
        if (GameManager.get() != null) GameManager.get().recordDamage(attacker, victim==null?target:victim, actualDamage, event.getSource().getDirectEntity());
        com.myriad.game.MatchReport.damage(attacker, victim == null ? target : victim, actualDamage, pending.skill());
        if (event.visibleTarget != null) sendActualDamageFloat(attacker, target, pending, actualDamage);
    }

    private static void sendActualDamageFloat(ServerPlayer attacker, LivingEntity target, Attack pending, float actualDamage) {
        Packets.sendToPlayer(attacker,
                new NetworkSetup.DamageFloatPayload(!pending.skill() && pending.type() == DamageFloater.TYPE_PHYSICAL
                        ? DamageFloater.TYPE_BASIC : pending.type(), Math.max(1, Math.round(actualDamage)), pending.crit(),
                        target.getX(), target.getY() + target.getBbHeight() * .8, target.getZ()));
    }

    private static boolean isMyriadContext(LivingEntity subject, net.minecraft.world.entity.Entity source) {
        if (!ModState.isEnabled()) return false;
        if (!com.myriad.integration.RealmSession.isManaged()) return true;
        if (subject instanceof ServerPlayer sp && ModState.isActiveFor(sp)) return true;
        net.minecraft.world.entity.Entity owner = source instanceof net.minecraft.world.entity.projectile.Projectile proj ? proj.getOwner() : source;
        if (owner instanceof ServerPlayer ap && ModState.isActiveFor(ap)) return true;
        return subject instanceof com.myriad.character.skills.huzuo.ActorEntity || MonsterManager.isMonster(subject) || LaneSystem.isManaged(subject)
                || JiarenManager.isJiaren(subject.getUUID());
    }

    private static final ScopedValue<DamageContext> DEFERRED = ScopedValue.newInstance();

    private static void replay(DamageContext original) {
        var kind = original.attack == null ? DamageCalc.Kind.MAGIC : switch (original.attack.type()) {
            case DamageFloater.TYPE_PHYSICAL -> DamageCalc.Kind.PHYSICAL;
            case DamageFloater.TYPE_TRUE -> DamageCalc.Kind.TRUE;
            default -> DamageCalc.Kind.MAGIC;
        };
        ScopedValue.where(DEFERRED,original).run(()->DeathRecaps.typedHurt(original.getEntity(),
                original.getSource(),original.getAmount(),kind));
    }

    public static void onIncomingDamage(DamageContext event) {
        // Match both identities: shield callbacks and reflected damage can nest other transactions.
        if(DEFERRED.isBound()){
            var saved=DEFERRED.get();
            if(saved.getEntity()==event.getEntity()&&saved.getSource()==event.getSource()){
                event.attack=saved.attack;
                event.incoming=saved.incoming;
                event.setAmount(saved.getAmount());
                if(event.getSource().getEntity() instanceof ServerPlayer player)
                    event.visibleTarget=CombatImpactFeedback.visibleTarget(player,event.getEntity());
                applyFinal(event,event.attack!=null&&event.attack.directBasic());
                return;
            }
        }
        if (event.getEntity().level().isClientSide()) {
            return;
        }
        if (LobbySafety.cancelIncomingDamage(event)) {
            return;
        }
        LivingEntity entity = event.getEntity();
        if (com.myriad.character.skills.yinzhe.GuBeetle.hit(entity,event.getSource().getEntity())) {
            event.setAmount(0);
            return;
        }
        if (!isMyriadContext(entity, event.getSource().getEntity())) {
            return;
        }
        if ((event.getSource().getEntity() != null && !com.myriad.character.skills.jie.JieState.together(entity, event.getSource().getEntity()))
                || (com.myriad.character.skills.jie.JieState.outside(entity) && event.getSource().is(net.minecraft.world.damagesource.DamageTypes.IN_WALL))) {
            event.setAmount(0);
            event.setCanceled(true);
            return;
        }
        if (event.getSource().getEntity() instanceof ServerPlayer source
                && !TrainingGround.mayInteract(source, entity)) {
            event.setAmount(0.0F);
            event.setCanceled(true);
            return;
        }
        if (entity instanceof com.myriad.game.realm.SkyCombat node) {
            // These objectives spend durability, never vanilla HP or lifesteal. The server owns
            // the per-seat recovery window, so one hero cannot give another invulnerability.
            entity.damageCooldownTime=0;
            if (event.getAmount()>0 && Float.isFinite(event.getAmount())
                    && event.getSource().getEntity() instanceof ServerPlayer hero
                    && event.getSource().is(DamageTypes.PLAYER_ATTACK)
                    && SkillTargets.hostile(hero,node)) node.struckBy(hero);
            event.setCanceled(true);
            event.setAmount(0);
            return;
        }
        if (entity instanceof com.myriad.character.skills.huzuo.ActorEntity actor) {
            var attacker=event.getSource().getEntity();
            if (attacker instanceof ServerPlayer hero && !SkillTargets.hostile(hero,actor)) {
                event.setAmount(0); event.setCanceled(true); return;
            }
            if (actor.paper()) {
                com.myriad.character.skills.huzuo.TwinState.hurtActor(actor,attacker,event.getAmount());
                event.setAmount(0); event.setCanceled(true); return;
            }
        }
        float amountBeforeTargetMitigation = event.getAmount();
        boolean basic = false;
        // Snapshot permissions before this same hit grants combat vision.
        if (event.getSource().getEntity() instanceof ServerPlayer attacker && event.getAmount() > 0) {
            event.visibleTarget = CombatImpactFeedback.visibleTarget(attacker, entity);
        }
        if (event.getAmount() > 0) {
            if (entity instanceof ServerPlayer victimPlayer)
                event.incoming = IncomingDamage.capture(victimPlayer, event);
            // Preserve legacy fog outside tactical matches. Tactical attacks reveal at release,
            // and the victim only after the shield/health transaction actually settles.
            if (entity instanceof ServerPlayer hero && !VisionSystem.tactical(hero))
                VisionSystem.revealCombatant(hero);
            if (event.getSource().getEntity() instanceof ServerPlayer attacker && !VisionSystem.tactical(attacker))
                VisionSystem.revealCombatant(attacker);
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
        long gameTime = DuelClock.now(entity);
        PlayerData victim = PlayerDataProvider.get(entity);
        if (victim != null && victim.getCharacterId() != null) {
            victim.setLastCombatGameTime(gameTime);
        }
        if (!(entity instanceof ServerPlayer)) {
            var context = DamageCalc.peekSkillHit(entity);
            if ((context == null || context.kind() != DamageCalc.Kind.TRUE) && !com.myriad.combat.effect.DeathRecaps.typedTrue(event.getSource(), entity))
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
                    incomingContext == null ? null : incomingContext.kind())) {
                if (incomingContext==null && event.getSource().is(DamageTypes.PLAYER_ATTACK)
                        && event.getSource().getEntity() instanceof ServerPlayer source)
                    RivetVfx.basicContact(source,entity,RivetVfx.PARRY);
                event.setAmount(0);
            }
            event.setAmount((float) (event.getAmount()
                    * AbilityRuntime.incoming(victimPlayer,
                    incomingContext == null ? null : incomingContext.kind(),
                    com.myriad.combat.effect.DeathRecaps.typedTrue(event.getSource(), victimPlayer))));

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
            // 裂隙蟹·裂隙攻城：非真实伤害减伤 10%
            if (victimData != null && victimData.getRiftSiegeUntil() > victimPlayer.level().getGameTime()
                    && event.getAmount() > 0
                    && !com.myriad.combat.effect.DeathRecaps.typedTrue(event.getSource(), victimPlayer)) {
                event.setAmount(event.getAmount() * com.myriad.game.lane.LaneSystem.RIFT_SIEGE_HERO_DAMAGE_TAKEN_MULTIPLIER);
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
                for (LegacyDamageHook hook : LEGACY_DAMAGE_HOOKS) {
                    hook.apply(event, attacker, entity, attackerData, skillHit);
                }
            }
            // 素岚【灵风标记】：目标受到伤害 +10%（普攻与技能均生效）
            if (event.getAmount() > 0 && LingFengBiaoJiSkill.isMarked(entity)) {
                event.setAmount(event.getAmount() * 1.1f);
            }
            basic = customBasicAttack || !skillHit && event.getSource().is(DamageTypes.PLAYER_ATTACK);
            if (basic && event.getAmount() > 0 && attackerData != null) {
                event.setAmount(event.getAmount()
                        + AttributeSpecializations.pursuitDamage(attacker, attackerData, entity) * DamageCalc.procWeight() * targetMitigationScale);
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
            event.attack = new Attack(type, crit, skillHit && !customBasicAttack,
                    AbilityRuntime.sourceSkill(), AbilityRuntime.sourceDirect(), basic && AbilityRuntime.sourceDirect());
            // 攻击目标生命显示（非玩家实体，玩家自身血条已有显示）
            if (event.visibleTarget != null && entity.isAlive() && !(entity instanceof ServerPlayer)) {
                Packets.sendToPlayer(attacker,
                        new NetworkSetup.TargetHealthPayload(entity.getId(),
                                (float) DamageCalc.defenseValue(entity, DamageCalc.Kind.PHYSICAL),
                                (float) DamageCalc.defenseValue(entity, DamageCalc.Kind.MAGIC)));
            }
        }
        // AI 数值辅助（伤害输出与坦度承伤换算）：在常规攻防结算后、护盾吸收前单次生效，不改动真人或机制规则。
        if (event.getAmount() > 0.0f) {
            float assisted = com.myriad.game.ai.AiMatchRuntime.applyCombatAssist(
                    event.getSource().getEntity(), event.getSource().getDirectEntity(), entity, event.getAmount());
            if (assisted != event.getAmount()) {
                event.setAmount(assisted);
            }
        }
        if(event.getAmount()>0 && com.myriad.character.skills.keheng.KehengTimeFields.active()
                && event.getSource().getEntity() instanceof ServerPlayer player){
            float amount=com.myriad.character.skills.keheng.KehengTimeFields.record(player,entity,event.getAmount(),
                    AbilityRuntime.attributed(()->replay(event)));
            if(amount==0){event.setCanceled(true);return;}
            event.setAmount(amount);
        }
        applyFinal(event,basic);
    }

    private static void applyFinal(DamageContext event, boolean basic){
        LivingEntity entity=event.getEntity();
        if (event.getAmount() > 0.0f) {
            if (entity instanceof ServerPlayer hero && event.getSource().is(DamageTypes.FALL)) {
                var sky=com.myriad.game.GameManager.skyBattle();
                if (sky!=null) event.setAmount(sky.fallDamage(hero,event.getAmount()));
            }
            event.postDefense=event.getAmount();
            float absorbed = event.consumeShield();
            if (absorbed > 0.0f) {
                // Fabric enters after vanilla has set its cooldown; accepted shield/pool hits
                // need the same three-tick cadence as accepted vanilla HP loss.
                entity.damageCooldownTime = 3;
                if (event.getAmount() <= absorbed) settle(event, 0);
                if (event.attack != null && event.getSource().getEntity() instanceof ServerPlayer shieldAttacker) {
                    if(ShuoCombat.isShuo(shieldAttacker))
                        com.myriad.character.skills.shuo.ShuoVisuals.impact(shieldAttacker,entity,
                                com.myriad.character.skills.shuo.ShuoSkillVfx.SHIELD_HIT);
                    if (event.attack.directBasic()) RivetVfx.basicContact(shieldAttacker,entity,RivetVfx.ARMOR);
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

        event.setAmount(com.myriad.character.skills.yinzhe.GuState.limit(entity,event.getAmount()));
        if(entity instanceof ServerPlayer p && com.myriad.character.skills.keheng.ConstantStepSkill.evade(p,event.getSource(),event.getAmount())){
            event.setAmount(0);
            settle(event,0);
            return;
        }
        if (entity instanceof com.myriad.character.skills.huzuo.ActorEntity actor) {
            float damage=com.myriad.character.skills.huzuo.TwinState.hurtActor(actor,event.getSource().getEntity(),event.getAmount());
            if (damage>0) {
                var owner=com.myriad.character.skills.huzuo.TwinState.owner(actor);
                if (owner!=null) {
                    CombatTelemetry.recordDamage(owner,damage,event.getSource().getEntity());
                    com.myriad.game.arena.MatchAssists.healthLost(event.getSource().getEntity(),owner,damage);
                }
                BaseRules.combat(actor,event.getSource().getEntity());
            }
            settle(event, damage);
            event.setAmount(0);
            return;
        }
        // 野怪：使用模组生命池（原版血量上限 1024），仅在真实生命归零时交由原版完成死亡事件。
        if (MonsterManager.isMonster(entity) && event.getAmount() > 0) {
            float before = MonsterManager.modHealth(entity);
            boolean lethal = MonsterManager.damageModHealth(entity, event.getAmount());
            float actual = Math.max(0.0F, before - MonsterManager.modHealth(entity));
            if (actual > 0 && event.getSource().getEntity() instanceof AiHeroPlayer ai)
                AiMatchTelemetry.recordCampHit(ai, MonsterManager.typeOf(entity), MonsterManager.hitPointId(entity), actual);
            if (actual > 0) entity.damageCooldownTime = 3;
            if (actual > 0) BaseRules.combat(entity, event.getSource().getEntity());
            settle(event, actual);
            if (event.visibleTarget != null && event.getSource().getEntity() instanceof ServerPlayer ap) {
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
        LaneSystem.absorbIncomingDamage(entity, event.getSource(), event, basic);
        if (laneManaged) {
            float actual = Math.max(0.0F, laneHealthBefore - LaneSystem.health(entity));
            if (actual > 0) entity.damageCooldownTime = 3;
            if (actual > 0) BaseRules.combat(entity, event.getSource().getEntity());
            settle(event, actual);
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
            settle(event, Math.min(real, before));
            if (event.visibleTarget != null && event.getSource().getEntity() instanceof ServerPlayer ap) {
                Packets.sendToPlayer(ap,
                        new NetworkSetup.JiarenHpPayload(entity.getId(),
                                JiarenManager.hp(entity.getUUID()),
                                JiarenManager.maximum(entity.getUUID())));
            }
        }
        if (event.getAmount() <= 0) settle(event, 0);
        SpiritFlow.onDamage(entity);
    }

    /** 所有原版生命实体在护甲、减伤、格挡、吸收生命与生命扣除完成后，以实际生命损失显示飘字。 */
    public static void onDamageApplied(DamageContext transaction, float damage) {
        LivingEntity subject = transaction.getEntity();
        var source = transaction.getSource();
        if (subject.level().isClientSide() || !isMyriadContext(subject, source.getEntity())) return;
        // 原版默认受击无敌帧较长，会吞掉高频技能与攻速收益；模组对局统一缩短为 3 tick。
        if (damage > 0) {
            subject.damageCooldownTime = 3;
            BaseRules.combat(subject, source.getEntity());
        }
        LivingEntity entity = subject;
        if (entity instanceof ServerPlayer victimPlayer) {
            if (damage > 0 && !TrainingGround.isTraining(victimPlayer) && source.getEntity() instanceof ServerPlayer attacker)
                LaneSystem.defendPlayer(victimPlayer, attacker);
        }
        settle(transaction, damage);
        if (transaction.attack == null && damage > 0 && !MonsterManager.isMonster(entity)
                && !LaneSystem.isManaged(entity) && !JiarenManager.isJiaren(entity.getUUID())) {
            emitHitBlood(source.getEntity(), entity, damage, false, false);
        }
    }

    private static void emitHitBlood(net.minecraft.world.entity.Entity source, LivingEntity target,
                                     float actualDamage, boolean critical, boolean periodic) {
        if (actualDamage <= 0.0F) {
            return;
        }
        float maxHp;
        boolean fatal;
        if (MonsterManager.isMonster(target)) {
            maxHp = MonsterManager.modMaxHealth(target);
            fatal = MonsterManager.modHealth(target) <= 0.01F;
        } else if (LaneSystem.isManaged(target)) {
            maxHp = Math.max(target.getMaxHealth(), LaneSystem.maxHealth(target));
            fatal = LaneSystem.health(target) <= 0.01F;
        } else if (JiarenManager.isJiaren(target.getUUID())) {
            maxHp = JiarenManager.MAX_HP;
            fatal = false;
        } else {
            maxHp = target.getMaxHealth();
            fatal = !target.isAlive() || target.getHealth() <= 0.01F;
        }
        HitBloodVisuals.emit(source, target, actualDamage, maxHp, critical, periodic, fatal);
    }

    /**
     * 模组对局中的普通伤害不附带原版击退。明确设计了击退、牵引或推行的技能
     * 直接通过 KnockbackBuffer.apply / motion 施加，因此不会被这里误拦截。
     */
    public static boolean blockVanillaKnockback(LivingEntity subject) {
        if (!ModState.isEnabled() || subject.level().isClientSide()) return false;
        if (com.myriad.integration.RealmSession.isManaged()) {
            return (subject instanceof ServerPlayer sp && ModState.isActiveFor(sp))
                    || subject instanceof com.myriad.game.realm.SkyCombat
                    || MonsterManager.isMonster(subject)
                    || LaneSystem.isManaged(subject)
                    || JiarenManager.isJiaren(subject.getUUID());
        }
        return true;
    }

    /** Legacy character damage hooks share the previous match and training ally rules. */
    public static boolean isLegacyDamageAlly(ServerPlayer caster, LivingEntity other) {
        if (TrainingGround.isTraining(caster)) {
            return SkillTargets.ally(caster, other);
        }
        GameManager manager = GameManager.get();
        if (manager == null) {
            return false;
        }
        Faction attackerFaction = manager.factionOf(caster);
        Faction targetFaction = LaneSystem.factionOf(other);
        return attackerFaction != null && attackerFaction == targetFaction;
    }

}
