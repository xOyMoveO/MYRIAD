package com.myriad.game;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill.SupportScaling;
import com.myriad.character.rework.FirstGroupSkills;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import java.util.List;

final class SupportGrowthChecks {
    private record Expected(String id, String effect, double first, double last, double perPoint, SupportScaling scaling) {
        Expected(String id, String effect, double first, double last, double perPoint) {
            this(id, effect, first, last, perPoint, SupportScaling.TOTAL_SPELL);
        }
    }
    private static final List<Expected> EFFECTS = List.of(
            new Expected("cendu_brace_shore", "shield", 52.5, 120.5, 5),
            new Expected("g2_chixiao_pb", "shield", 95, 223, 7.5, SupportScaling.BONUS_PHYSICAL),
            new Expected("g2_chixiao_ma", "shield", 70, 202, 5.25, SupportScaling.BONUS_PHYSICAL),
            new Expected("g2_chixiao_ub", "shield", 220, 390, 13.5, SupportScaling.BONUS_PHYSICAL),
            new Expected("g1_fenjue_ub", "shield", 190, 360, 13.5, SupportScaling.BONUS_PHYSICAL),
            new Expected("g2_hanze_pb", "shield", 87, 191, 8),
            new Expected("g2_hanze_n2", "shield", 163, 355, 12),
            new Expected("g2_hanze_ub", "shield", 240.4, 410.4, 13.6),
            new Expected("keheng_hengbu", "shield", 84, 156, 6),
            new Expected("keheng_cuopaibu", "shield", 39.5, 89.5, 3),
            new Expected("g2_lingyuan_pb", "shield", 64, 152, 6),
            new Expected("g2_lingyuan_n2", "shield", 93.5, 213.5, 9),
            new Expected("g2_qingluo_pa", "heal", 28, 68, 4),
            new Expected("g2_qingluo_pb", "heal", 18.6, 42.6, 2.4),
            new Expected("g2_qingluo_n1", "heal", 84.4, 188.4, 9.6),
            new Expected("g2_qingluo_n2", "heal", 42.5, 98.5, 5),
            new Expected("g2_qingluo_ma", "shield", 90.5, 240.5, 7),
            new Expected("g2_qingluo_mb", "shield", 169.5, 421.5, 13),
            new Expected("g2_qingluo_mb", "heal", 26.8, 80.8, 3.2),
            new Expected("g2_qingluo_ua", "heal", 51.6, 95.6, 4.4),
            new Expected("g2_qingluo_ub", "heal", 106.4, 186.4, 7.6),
            new Expected("g2_qingluo_ub", "shield", 208, 358, 12),
            new Expected("rivet_station_armor", "shield", 80, 166.4, 8),
            new Expected("rivet_emergency_strut", "shield", 110, 275, 10),
            new Expected("rivet_hold_protocol", "shield", 160, 285, 12),
            new Expected("shuo_qiaofan", "shield", 57.5, 107.5, 6, SupportScaling.BONUS_PHYSICAL),
            new Expected("g1_xuanchen_pa", "shield", 47.5, 119.5, 5),
            new Expected("g1_xuanchen_n2", "shield", 88.5, 184.5, 9),
            new Expected("g1_xuanchen_mb", "shield", 70.5, 194.7, 7),
            new Expected("yike_steady_barrier", "shield", 72.5, 144.5, 5),
            new Expected("g1_yingxiao_ub", "shield", 306, 603.5, 15, SupportScaling.BONUS_PHYSICAL),
            new Expected("g2_yunsheng_pa", "shield", 63.4, 143.4, 5.6),
            new Expected("g2_yunsheng_pb", "heal", 27.4, 63.4, 3.6),
            new Expected("g2_yunsheng_n1", "heal", 54.6, 126.6, 6.4),
            new Expected("g2_yunsheng_ma", "shield", 77, 197, 6),
            new Expected("g2_yunsheng_mb", "shield", 124.4, 304.4, 9.6),
            new Expected("g2_yunsheng_ua", "heal", 55.5, 95.5, 5),
            new Expected("g2_yunsheng_ub", "shield", 229.5, 385.5, 13));

    static void verify(GameTestHelper h, ServerPlayer player) {
        int count = FirstGroupSkills.ROLES.stream().flatMap(role -> FirstGroupSkills.candidates(role).stream())
                .mapToInt(skill -> skill.supportAmounts().size()).sum();
        h.assertTrue(count == EFFECTS.size(), "Every support amount has a reference");
        for (var expected : EFFECTS) {
            var skill = FirstGroupSkills.byId(expected.id);
            var amount = skill.supportAmounts().stream().filter(candidate -> candidate.effect().id().equals(expected.effect))
                    .findFirst().orElseThrow();
            h.assertTrue(amount.scaling() == expected.scaling, "Declared support scaling: " + expected.id);
            for (int rank = 1; rank <= skill.maxRank(); rank++) {
                double zero = expected.first + (expected.last - expected.first) * (rank - 1) / (skill.maxRank() - 1);
                for (int points : new int[]{0, 1, 4}) {
                    double expectedSpell = expected.scaling == SupportScaling.TOTAL_SPELL ? expected.perPoint * points : 0;
                    double expectedPhysical = expected.scaling == SupportScaling.BONUS_PHYSICAL ? expected.perPoint * points : 0;
                    h.assertTrue(Math.abs(amount.value(rank, 30 + 20 * points, 0) - zero - expectedSpell) < .002,
                            "Support amount with wisdom at rank " + rank + ": " + expected.id);
                    h.assertTrue(Math.abs(amount.value(rank, 30, 15 * points) - zero - expectedPhysical) < .002,
                            "Support amount with strength at rank " + rank + ": " + expected.id);
                }
            }
        }
        var data = PlayerDataProvider.get(player);
        data.setFaction(Faction.GUARDIAN);
        data.setLevel(20);
        player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000);
        player.getAttribute(ModAttributes.SPELL_POWER).setBaseValue(30);
        data.setCharacterId("qingluo");
        var heal = FirstGroupSkills.node("qingluo", 2);
        data.setSkillLevel(heal.getId(), 5);
        player.setHealth(100);
        heal.release(AbilityRuntime.context(player, heal));
        h.assertTrue(Math.abs(player.getHealth() - 288.4) < .01, "Verdant Dew healed 188.4 actual HP at rank five");
        data.setCharacterId("xuanchen");
        var portal = FirstGroupSkills.node("xuanchen", 3);
        data.setSkillLevel(portal.getId(), 5);
        h.assertTrue(Math.abs(com.myriad.character.skills.xuanchen.rework.PairedPortalSkill.shieldAmount(AbilityRuntime.context(player, portal)) - 184.5) < .01, "Rank-five Ink Portal grants 184.5");
        ModShieldSystem.clearFor(player);
    }
}
