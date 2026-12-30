package com.myriad.game.hero.casters;

import com.myriad.Myriad;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.qingluo.BorrowedLife;
import com.myriad.character.skills.qingluo.SpiritBuds;
import com.myriad.combat.DamageCalc;
import com.myriad.game.Faction;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.player.PlayerHealthSystem;
import com.myriad.registry.ModAttributes;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Level-20 controlled comparison. Rotate fixed damage pulses through the real mitigation,
 * shield and lethal pipelines. No specialization, consumables, passive regeneration or allied kills. */
final class QingluoPressureChecks {
    private enum Arm { NONE, E, EQ, EQR, EQR_DEW, EQR_DEW_INK }
    private static final int END = 408;
    private static final int BURST = END + 40;
    private static final float PULSE = 430;
    private final GameTestHelper h;
    private final List<Trial> arms = new ArrayList<>();

    QingluoPressureChecks(GameTestHelper h, QingluoZoneUltChecks suite) {
        this.h = h;
        Vec3 center = Vec3.ZERO;
        for (var arm : Arm.values()) {
            if (arm.ordinal() % 2 == 0) center = suite.arena();
            arms.add(new Trial(suite, arm, center.add(arm.ordinal() % 2 == 0 ? -10 : 10, 0, 0)));
        }
    }

    void tick(int t) {
        if (t < 0 || t > BURST + 130) return;
        if (t <= END) for (var trial : arms) trial.pressure(t);
        if (t == END) {
            var control = arms.getFirst();
            h.assertTrue(control.death > 0 && control.healed == 0 && control.absorbed == 0, "unprotected pressure control");
            h.assertTrue(arms.get(1).hits > control.hits && arms.get(1).absorbed > 0 && arms.get(1).healed > 0,
                    "E alone must shield, heal and delay defeat");
        }
        if (t >= BURST) {
            arms.get(0).burst(t - BURST, false, false);
            arms.get(1).burst(t - BURST, true, false);
            arms.get(2).burst(t - BURST, false, true);
        }
    }

    private final class Trial {
        final Arm arm;
        final ServerPlayer caster, target;
        final ServerPlayer[] enemies;
        int hits, death = -1, locks, stacks, q, e, r;
        float previous, healed, absorbed, hpLost, minHp, hpAt200;
        boolean wardSpent;

        Trial(QingluoZoneUltChecks suite, Arm arm, Vec3 at) {
            this.arm = arm;
            caster = suite.hero(at.add(0, 0, -5), "qingluo", Faction.GUARDIAN, true);
            target = suite.hero(at, "xuanchen", Faction.GUARDIAN, true);
            enemies = new ServerPlayer[] {
                    suite.hero(at.add(-2, 0, 6), "yingxiao", Faction.DESTRUCTION, true),
                    suite.hero(at.add(0, 0, 6), "fenjue", Faction.DESTRUCTION, true),
                    suite.hero(at.add(2, 0, 6), "hanze", Faction.DESTRUCTION, true)
            };
            for (var enemy : enemies) build(enemy, 0, 0, 0, 0);
            build(caster, 5, 4, 4, 2);
            build(target, 4, 4, 4, 2);
            for (int index : new int[] {1, 2, 3, 5, 7}) {
                var skill = FirstGroupSkills.node("qingluo", index);
                PlayerDataProvider.get(caster).setSkillLevel(skill.getId(), index == 7 ? 3 : index == 5 ? 7 : 5);
            }
            PlayerDataProvider.get(target).setSkillLevel("g1_xuanchen_mb", 7);
        }

        void build(ServerPlayer p, int wisdom, int defense, int haste, int speed) {
            var d = PlayerDataProvider.get(p);
            d.setLevel(20);
            d.setFirstGroupAttribute("wisdom", wisdom);
            d.setFirstGroupAttribute("defense", defense);
            d.setFirstGroupAttribute("cooldown", haste);
            d.setFirstGroupAttribute("movement_speed", speed);
            FirstGroupGrowth.initialize(p, d);
            PlayerHealthSystem.fill(p);
            d.setMana((float)p.getAttributeValue(ModAttributes.MAX_MANA));
        }

        void cast(int index) {
            var d = PlayerDataProvider.get(caster);
            var skill = FirstGroupSkills.node("qingluo", index);
            QingluoZoneUltChecks.face(caster, target.getBoundingBox().getCenter());
            float mana = d.getMana();
            h.assertTrue(d.getCooldown(skill.getId()) == 0, arm + " ready " + skill.getId());
            AbilityRuntime.request(caster, d, skill);
            h.assertTrue(d.getCooldown(skill.getId()) > 0 && d.getMana() < mana, arm + " paid cast " + skill.getId());
            if (index == 2) q++;
            if (index == 5) e++;
            if (index == 7) {
                r++;
                h.assertTrue(BorrowedLife.isWarded(target), arm + " target receives R");
            }
        }

        void charge() {
            // Feed only passive hit events, leaving the three attackers alive throughout.
            AbilityRuntime.hit(caster, enemies[0], 20, true, "", true, 0);
        }

        void pressure(int t) {
            if (t == 0) {
                previous = minHp = target.getHealth();
                h.assertTrue(Math.abs(previous - FirstGroupGrowth.health("xuanchen", 20)
                        - FirstGroupGrowth.purchasedHealth(4)) < .01, "actual purchased health");
            }
            if (death < 0) {
                target.setDeltaMovement(Vec3.ZERO);
                target.doTick();
                if (BorrowedLife.lastOverdraftDeath(target.getUUID()) != null) death = t;
            }
            if (death < 0) {
                if (arm != Arm.NONE && (t == 12 || t == 213)) cast(5);
                // Give the scripted passive hits the 22-tick recovery of this build.
                if (arm.ordinal() >= Arm.EQR_DEW.ordinal()
                        && (t == 96 || t == 118 || t == 140 || t == 327 || t == 349 || t == 371)) charge();
                if (arm.ordinal() >= Arm.EQ.ordinal() && (t == 145 || t == 258 || t == 373)) {
                    stacks += PlayerDataProvider.get(caster).getBuff("g2_qingluo_pb_stacks");
                    cast(2);
                }
                if (arm.ordinal() >= Arm.EQR.ordinal() && t == 225) cast(7);
                if (arm == Arm.EQR_DEW_INK && t == 96) {
                    var skill = FirstGroupSkills.byId("g1_xuanchen_mb");
                    var context = AbilityRuntime.context(target, skill);
                    context.point = target.position();
                    skill.release(context);
                }
                healed += Math.max(0, target.getHealth() - previous);
                if (t >= 12 && t % 12 == 0) pulse(t);
                previous = death < 0 ? target.getHealth() : 0;
                minHp = Math.min(minHp, previous);
            }
            if (t == 200) hpAt200 = previous;
            if (t == END) Myriad.LOGGER.info("[qingluo-pressure] arm={} maxHP={} spell={} raw={} hits={} hp10s={} "
                            + "hpEnd={} minHP={} hpLost={} absorbed={} healed={} Q={} E={} R={} dew={} "
                            + "wardSpent={} locks={} death={}",
                    arm, target.getMaxHealth(), caster.getAttributeValue(ModAttributes.SPELL_POWER), PULSE, hits,
                    hpAt200, previous, minHp, hpLost, absorbed, healed, q, e, r, stacks, wardSpent, locks, death);
        }

        void pulse(int t) {
            int n = hits++ % enemies.length;
            var kind = n == 2 ? DamageCalc.Kind.MAGIC : DamageCalc.Kind.PHYSICAL;
            float hp = target.getHealth(), shield = ModShieldSystem.value(target);
            var roll = DamageCalc.dealDamage(enemies[n], target, PULSE, kind);
            float used = shield - ModShieldSystem.value(target);
            boolean locked = BorrowedLife.isOverdraft(target);
            if (locked) {
                wardSpent = true;
                if (target.getHealth() <= 1.01f) locks++;
            }
            // The training death handler immediately refills HP. End at the first defeat.
            if (!target.isAlive() || (!locked && target.getHealth() == target.getMaxHealth()
                    && roll.damage() >= hp + shield && used >= shield)) death = t;
            float lost = hp - (death < 0 ? target.getHealth() : 0);
            h.assertTrue(roll.damage() > 0 && (lost + used > 0 || locked), arm + " landed pulse " + t
                    + " hp=" + hp + "/" + target.getHealth() + " shield=" + shield + " roll=" + roll.damage());
            absorbed += used;
            hpLost += Math.max(0, lost);
        }

        void burst(int t, boolean rescue, boolean expired) {
            if (t == 0) {
                for (var actor : List.of(target, caster)) {
                    AbilityRuntime.clear(actor);
                    ModShieldSystem.clearFor(actor);
                    var d = PlayerDataProvider.get(actor);
                    d.clearSkillCooldowns();
                    d.setMana((float) actor.getAttributeValue(ModAttributes.MAX_MANA));
                    PlayerHealthSystem.fill(actor);
                }
                target.setHealth(target.getMaxHealth() * .50f);
                if (rescue) cast(5);
            }
            target.setDeltaMovement(Vec3.ZERO);
            target.doTick();
            if (t == 10) {
                float hp = target.getHealth(), shield = ModShieldSystem.value(target);
                cast(7);
                h.assertTrue(target.getHealth() > hp && ModShieldSystem.value(target) > shield, "effective R heal and shield");
                Myriad.LOGGER.info("[qingluo-pressure] burst={} Eshield={} ERshield={} Rheal={}",
                        burstName(), shield, ModShieldSystem.value(target), target.getHealth() - hp);
            }
            if (expired) {
                if (t == 122) {
                    h.assertTrue(!BorrowedLife.isWarded(target), "ward expired");
                    overkill(t, false);
                }
                return;
            }
            if (t == 22) {
                if (rescue) SpiritBuds.spawn(caster, caster.position().add(4, 0, 0), 0);
                overkill(t, true);
            }
            if (rescue) {
                // Isolate repayment with a preloaded three-stack Q, not a DPS rotation.
                if (t == 25 || t == 30 || t == 35) charge();
                if (t == 36) {
                    float before = target.getHealth();
                    h.assertTrue(PlayerDataProvider.get(caster).getBuff("g2_qingluo_pb_stacks") == 3, "three dew for Q");
                    cast(2);
                    h.assertTrue(target.getHealth() - before >= target.getMaxHealth() * .10f + 200,
                            "The ward owner's direct heal includes the one-off debt bonus");
                    Myriad.LOGGER.info("[qingluo-pressure] rescueBeforeQ={} afterQ={} maxHP={}",
                            before, target.getHealth(), target.getMaxHealth());
                }
                if (t == 84) {
                    h.assertTrue(BorrowedLife.lastSurviveReason(target.getUUID()) == BorrowedLife.SurviveReason.HEAL,
                            "thread rescue and three-dew Q can repay the ward");
                    Myriad.LOGGER.info("[qingluo-pressure] rescueSurvived={} reason=heal", target.getHealth());
                }
                if (t == 122) overkill(t, false);
            } else {
                if (t == 37 || t == 52 || t == 67) overkill(t, true);
                if (t == 84) {
                    var result = BorrowedLife.lastOverdraftDeath(target.getUUID());
                    h.assertTrue(result != null && result.killerId().equals(enemies[0].getUUID())
                            && result.tick() == target.level().getGameTime() - 2,
                            "repeat lethal hits do not extend the original debt: " + result);
                }
            }
        }

        String burstName() {
            return switch (arm) {
                case NONE -> "overdraft";
                case E -> "rescue";
                case EQ -> "expired";
                default -> throw new AssertionError("unexpected burst trial");
            };
        }

        void overkill(int t, boolean protectedHit) {
            float hp = target.getHealth(), shield = ModShieldSystem.value(target);
            DamageCalc.dealDamage(enemies[t == 22 ? 0 : 1], target, 10000, DamageCalc.Kind.TRUE);
            boolean locked = BorrowedLife.isOverdraft(target);
            Myriad.LOGGER.info("[qingluo-pressure] burst={} t={} before={} shield={} after={} locked={}",
                    burstName(), t, hp, shield, target.getHealth(), locked);
            if (protectedHit) {
                h.assertTrue(locked && target.getHealth() == 1 && ModShieldSystem.value(target) == 0,
                        "lethal hit consumes all shields and leaves one HP");
            } else {
                h.assertTrue(!locked && !BorrowedLife.isWarded(target)
                                && (!target.isAlive() || target.getHealth() == target.getMaxHealth()
                                        && target.damageCooldownTime == 20),
                        "lethal after protection reaches the training death handler");
            }
        }
    }
}
