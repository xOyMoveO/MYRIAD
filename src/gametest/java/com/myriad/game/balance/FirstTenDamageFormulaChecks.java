package com.myriad.game.balance;

import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.rework.FirstGroupGrowth;
import com.myriad.character.rework.FirstGroupSkills;
import com.myriad.combat.DamageCalc.Kind;
import com.myriad.combat.MagicBullet;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameType;

import static com.myriad.combat.DamageCalc.Kind.MAGIC;
import static com.myriad.combat.DamageCalc.Kind.PHYSICAL;
import static com.myriad.combat.DamageCalc.Kind.TRUE;

/** Expected zero-purchase damage from the old server and replacement purchase deltas. */
public final class FirstTenDamageFormulaChecks {
    private record Expected(String id, Kind kind, int hits, double zero, double maxZero,
                            double strength, double wisdom, double maxWisdom) {}

    private record Build(int strength, int wisdom) {}
    private static final List<Build> BUILDS = List.of(new Build(0, 0), new Build(1, 0), new Build(0, 1), new Build(12, 12));
    private static final List<String> ROLES = List.of("yingxiao", "tianxing", "fenjue", "xuanchen", "sulan",
            "lingyuan", "hanze", "qingluo", "chixiao", "yunsheng");

    private static final List<Expected> SEGMENTS = List.of(
            new Expected("g1_yingxiao_pb", PHYSICAL, 1, 37.5, 101.5, 5.25, 0, 0),
            new Expected("g1_yingxiao_n1", PHYSICAL, 1, 61.5, 142.5, 7.5, 0, 0),
            new Expected("g1_yingxiao_ma", PHYSICAL, 1, 94, 244, 7.5, 0, 0),
            new Expected("g1_yingxiao_mb", PHYSICAL, 1, 74.5, 209.5, 7.5, 0, 0),
            new Expected("g1_yingxiao_ua", PHYSICAL, 1, 219, 394, 12, 0, 0),
            new Expected("g1_yingxiao_ub", PHYSICAL, 1, 168.5, 298.5, 9, 0, 0),
            new Expected("g1_tianxing_pa", TRUE, 1, 6.6, 15, 0, 4.4, 10),
            new Expected("g1_tianxing_pa", MAGIC, 1, 26, 64.4, 0, 4, 4),
            new Expected("g1_tianxing_pb", MAGIC, 1, 44, 101.6, 0, 6, 6),
            new Expected("g1_tianxing_pb", MAGIC, 1, 22, 50.8, 0, 3, 3),
            new Expected("g1_tianxing_n1", PHYSICAL, 1, 58.5, 118.5, 7.5, 0, 0),
            new Expected("g1_tianxing_n2", PHYSICAL, 1, 73, 153, 7.5, 0, 0),
            new Expected("g1_tianxing_n2", PHYSICAL, 1, 29.2, 61.2, 3, 0, 0),
            new Expected("g1_tianxing_ma", MAGIC, 4, 27.4, 87.4, 0, 3.6, 3.6),
            new Expected("g1_tianxing_mb", MAGIC, 1, 115.5, 283.5, 0, 17, 17),
            new Expected("g1_tianxing_ua", MAGIC, 6, 52.5, 92.5, 0, 5, 5),
            new Expected("g1_tianxing_ub", PHYSICAL, 1, 242, 422, 12, 0, 0),
            new Expected("g1_tianxing_ub", MAGIC, 1, 91.5, 161.5, 0, 11, 11),
            new Expected("g1_fenjue_pa", TRUE, 3, 10, 26, 1.8, 0, 0),
            new Expected("g1_fenjue_pb", PHYSICAL, 5, 4, 10, 0, 0, 0),
            new Expected("g1_fenjue_pb", PHYSICAL, 1, 25, 65, 3.75, 0, 0),
            new Expected("g1_fenjue_n1", PHYSICAL, 2, 46, 102, 5.25, 0, 0),
            new Expected("g1_fenjue_n1", PHYSICAL, 1, 42, 98, 5.25, 0, 0),
            new Expected("g1_fenjue_n1", PHYSICAL, 1, 35, 83, 4.5, 0, 0),
            new Expected("g1_fenjue_n2", PHYSICAL, 1, 40, 96, 6, 0, 0),
            new Expected("g1_fenjue_n2", PHYSICAL, 3, 16, 40, 2.25, 0, 0),
            new Expected("g1_fenjue_ma", PHYSICAL, 4, 24, 78, 2.25, 0, 0),
            new Expected("g1_fenjue_ma", PHYSICAL, 1, 55, 163, 6, 0, 0),
            new Expected("g1_fenjue_mb", PHYSICAL, 1, 95, 251, 8.25, 0, 0),
            new Expected("g1_fenjue_ua", PHYSICAL, 1, 135, 255, 11.25, 0, 0),
            new Expected("g1_fenjue_ua", PHYSICAL, 4, 30, 56, 2.7, 0, 0),
            new Expected("g1_fenjue_ub", PHYSICAL, 4, 32, 60, 3.3, 0, 0),
            new Expected("g1_xuanchen_pb", MAGIC, 1, 44, 101.6, 0, 6, 6),
            new Expected("g1_xuanchen_n1", MAGIC, 1, 61.5, 136.5, 0, 11, 11),
            new Expected("g1_xuanchen_ma", MAGIC, 3, 50.4, 131.4, 0, 5.6, 5.6),
            new Expected("g1_xuanchen_ua", MAGIC, 5, 54, 100, 0, 6, 6),
            new Expected("g1_xuanchen_ub", MAGIC, 1, 203, 352.5, 0, 22, 22),
            new Expected("g1_sulan_pa", PHYSICAL, 1, 35, 95, 9, 0, 0),
            new Expected("g1_sulan_pb", PHYSICAL, 1, 35, 83, 6, 0, 0),
            new Expected("g1_sulan_n1", PHYSICAL, 1, 45, 109, 6.75, 0, 0),
            new Expected("g1_sulan_n1", PHYSICAL, 1, 40, 96, 6, 0, 0),
            new Expected("g1_sulan_n2", PHYSICAL, 1, 35, 91, 6.75, 0, 0),
            new Expected("g1_sulan_mb", PHYSICAL, 2, 45, 141, 6, 0, 0),
            new Expected("g1_sulan_ua", PHYSICAL, 1, 125, 235, 10.5, 0, 0),
            new Expected("g1_sulan_ub", PHYSICAL, 1, 75, 145, 8.25, 0, 0),
            new Expected("g1_sulan_ub", PHYSICAL, 1, 55, 105, 5.25, 0, 0),
            new Expected("g2_lingyuan_pa", MAGIC, 1, 43.6, 91.6, 0, 6.4, 6.4),
            new Expected("g2_lingyuan_pb", MAGIC, 1, 54, 118, 0, 8, 8),
            new Expected("g2_lingyuan_n1", PHYSICAL, 1, 75, 155, 0, 10, 10),
            new Expected("g2_lingyuan_n2", MAGIC, 1, 54.6, 114.6, 0, 6.4, 6.4),
            new Expected("g2_lingyuan_ma", MAGIC, 3, 43.8, 115.8, 0, 5.2, 5.2),
            new Expected("g2_lingyuan_mb", MAGIC, 4, 43.8, 115.8, 0, 5.2, 5.2),
            new Expected("g2_lingyuan_ua", MAGIC, 4, 62.2, 122.2, 0, 4.8, 4.8),
            new Expected("g2_lingyuan_ua", MAGIC, 1, 53.4, 97.4, 0, 5.6, 5.6),
            new Expected("g2_lingyuan_ub", MAGIC, 1, 336, 586, 0, 24, 24),
            new Expected("g2_hanze_pa", MAGIC, 1, 27.5, 67.5, 0, 5, 5),
            new Expected("g2_hanze_n1", MAGIC, 3, 34.6, 74.6, 0, 4.4, 4.4),
            new Expected("g2_hanze_ma", MAGIC, 1, 135.4, 315.4, 0, 13.6, 13.6),
            new Expected("g2_hanze_mb", MAGIC, 1, 97.6, 253.6, 0, 10.4, 10.4),
            new Expected("g2_hanze_mb", MAGIC, 1, 113, 293, 0, 12, 12),
            new Expected("g2_hanze_ua", MAGIC, 5, 55.2, 107.2, 0, 4.8, 4.8),
            new Expected("g2_hanze_ub", MAGIC, 1, 108.5, 180.5, 0, 9, 9),
            new Expected("g2_qingluo_n2", MAGIC, 1, 63.5, 143.5, 0, 9, 9),
            new Expected("g2_chixiao_pa", TRUE, 1, 14, 34, 2.4, 0, 0),
            new Expected("g2_chixiao_n1", PHYSICAL, 1, 88, 192, 8.25, 0, 0),
            new Expected("g2_chixiao_n2", PHYSICAL, 1, 55, 127, 6.75, 0, 0),
            new Expected("g2_chixiao_ma", PHYSICAL, 1, 75, 219, 7.5, 0, 0),
            new Expected("g2_chixiao_mb", PHYSICAL, 1, 85, 241, 8.25, 0, 0),
            new Expected("g2_chixiao_ua", PHYSICAL, 1, 165, 315, 12.75, 0, 0),
            new Expected("g2_chixiao_ub", PHYSICAL, 1, 90, 170, 7.5, 0, 0),
            new Expected("g2_chixiao_ub", PHYSICAL, 4, 50, 94, 5.25, 0, 0),
            new Expected("g2_yunsheng_n1", MAGIC, 1, 64.6, 152.6, 0, 8.4, 8.4),
            new Expected("g2_yunsheng_n2", MAGIC, 2, 43.4, 99.4, 0, 5.6, 5.6),
            new Expected("g2_yunsheng_ma", MAGIC, 1, 78.5, 222.5, 0, 9, 9),
            new Expected("g2_yunsheng_ua", MAGIC, 4, 55.5, 99.5, 0, 5, 5)
    );

    public static void verify(GameTestHelper helper) {
        var player = (ServerPlayer) helper.makeMockServerPlayer(GameType.SURVIVAL);
        player.connection = new ServerGamePacketListenerImpl(helper.getLevel().getServer(),
                new Connection(PacketFlow.SERVERBOUND), player,
                CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {}
        };
        var data = PlayerDataProvider.get(player);
        try {
            for (String role : ROLES) {
                data.setCharacterId(role);
                var type = CharacterType.byId(role);
                var candidates = FirstGroupSkills.candidates(role);
                helper.assertTrue(candidates.size() == 8, "Eight registered candidates for " + role);
                candidates.forEach(skill -> verifyLearning(helper, type, skill));
                for (int characterLevel : new int[]{1, 20}) {
                    double growthAttack = RoleStatGrowthChecks.attackGrowth(type, characterLevel);
                    double growthSpell = RoleStatGrowthChecks.spellGrowth(type, characterLevel);
                    data.setLevel(characterLevel);
                    FirstGroupGrowth.initialize(player, data);
                    for (Build build : BUILDS) {
                        data.setFirstGroupAttribute("strength", build.strength());
                        data.setFirstGroupAttribute("wisdom", build.wisdom());
                        FirstGroupGrowth.apply(player, data);
                        double attack = player.getAttributeValue(ModAttributes.PHYSICAL_ATTACK);
                        double spellPower = player.getAttributeValue(ModAttributes.SPELL_POWER);
                        verifyBasic(helper, type, build, attack, spellPower, growthAttack, growthSpell);
                        for (AbilitySkill skill : candidates) {
                            var expected = SEGMENTS.stream().filter(segment -> segment.id().equals(skill.getId())).toList();
                            var formulas = skill.damageFormulas();
                            helper.assertTrue(formulas.size() == expected.size(), "Exact segment count for " + skill.getId());
                            for (int rank = 1; rank <= skill.maxRank(); rank++) {
                                data.setSkillLevel(skill.getId(), rank);
                                var cast = AbilityRuntime.context(player, skill);
                                helper.assertTrue(cast.rank == rank, "Server uses learned rank for " + skill.getId());
                                for (int i = 0; i < expected.size(); i++) {
                                    var segment = expected.get(i);
                                    var formula = formulas.get(i);
                                    String label = skill.getId() + " segment " + (i + 1) + " rank " + rank
                                            + " level " + characterLevel + " " + build;
                                    helper.assertTrue(formula.kind() == segment.kind() && formula.maxHits() == segment.hits(),
                                            label + " preserves damage type and hit count");
                                    double t = (rank - 1.0) / (skill.maxRank() - 1);
                                    double zero = segment.zero() + t * (segment.maxZero() - segment.zero());
                                    double wisdom = segment.wisdom() + t * (segment.maxWisdom() - segment.wisdom());
                                    double damage = zero + segment.strength() * (build.strength() + growthAttack / 15)
                                            + wisdom * (build.wisdom() + growthSpell / 20);
                                    near(helper, formula.value(cast), damage, label + " authoritative Cast formula");
                                    double bonusAttack = 15 * build.strength() + growthAttack;
                                    near(helper, formula.value(rank, attack, spellPower, bonusAttack, build.wisdom()), damage,
                                            label + " preview matches authoritative Cast formula");
                                    near(helper, formula.perPoint(rank), segment.strength() + wisdom, label + " per point");
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            AbilityRuntime.clear(player);
            player.discard();
        }
        System.out.println("[MYRIAD-DAMAGE-FIRST-TEN] PASS: 80 candidates, " + SEGMENTS.size()
                + " damage segments, 10 basic attacks, ranks and locked branches, two character levels and four builds");
    }

    private static void verifyLearning(GameTestHelper helper, CharacterType role, AbilitySkill skill) {
        Map<String, Integer> ranks = new HashMap<>();
        for (int rank = 1; rank <= skill.maxRank(); rank++) {
            if (skill.isPassive() && rank > 1) {
                helper.assertTrue(FirstGroupSkills.learnError(role.getId(), ranks, 20, 20, skill.getId()) != null,
                        "Already selected passive cannot be raised manually");
                ranks.put(skill.getId(), rank);
                continue;
            }
            int level = skill.isUltimate() ? 4 * rank : rank;
            helper.assertTrue(FirstGroupSkills.learnError(role.getId(), ranks, 20, level, skill.getId()) == null,
                    "Can learn " + skill.getId() + " at rank " + rank + " / level " + level);
            if (level > 1) {
                helper.assertTrue("message.myriad.g1.level_gate".equals(
                        FirstGroupSkills.learnError(role.getId(), ranks, 20, level - 1, skill.getId())),
                        "Rejects early rank " + rank + " for " + skill.getId());
            }
            ranks.put(skill.getId(), rank);
        }
        helper.assertTrue("message.myriad.skill_max".equals(FirstGroupSkills.learnError(role.getId(), ranks, 20, 20, skill.getId())),
                "Rank cap for " + skill.getId());
        int opposite = FirstGroupSkills.opposite(skill.index());
        if (opposite >= 0) {
            var choice = FirstGroupSkills.node(role.getId(), opposite);
            helper.assertTrue("message.myriad.g1.branch_locked".equals(
                    FirstGroupSkills.learnError(role.getId(), ranks, 20, 20, choice.getId())),
                    "Opposite branch remains locked after learning " + skill.getId());
        }
        if (!skill.isPassive()) helper.assertTrue(FirstGroupSkills.resolve(role, skill.slot(), ranks) == skill,
                "Actual cast slot resolves " + skill.getId());
    }

    private static void verifyBasic(GameTestHelper helper, CharacterType role, Build build, double attack, double spellPower,
                                    double growthAttack, double growthSpell) {
        if (VanillaMeleeAttack.usesVanilla(role)) {
            near(helper, attack * VanillaMeleeAttack.damageScale(1), 65 + 15 * build.strength() + growthAttack,
                    role.getId() + " full-strength melee before random and jump modifiers " + build);
        } else {
            double expected = role == CharacterType.HANZE ? 78 + .6 * (20 * build.wisdom() + growthSpell)
                    : 65 + .5 * (20 * build.wisdom() + growthSpell);
            near(helper, MagicBullet.rawDamage(role, spellPower), expected, role.getId() + " raw magic projectile " + build);
            near(helper, MagicBullet.rawDamage(role, spellPower + 40), expected + (role == CharacterType.HANZE ? 24 : 20),
                    role.getId() + " magic projectile retains legal spell-power buffs " + build);
        }
    }

    private static void near(GameTestHelper helper, double actual, double expected, String label) {
        helper.assertTrue(Math.abs(actual - expected) < .002, label + " expected " + expected + " got " + actual);
    }
}
