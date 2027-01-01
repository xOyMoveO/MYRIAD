package com.myriad.game.balance;

import com.myriad.game.Faction;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill.SupportScaling;
import com.myriad.character.FirstGroupSkills;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import java.util.List;

public final class SupportGrowthChecks {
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
            new Expected("g1_fenjue_ub", "shield", 180, 330, 11.25, SupportScaling.BONUS_PHYSICAL),
            new Expected("g2_hanze_pb", "shield", 47.1, 91.1, 3.4),
            new Expected("g2_hanze_n2", "shield", 95.2, 207.2, 6.8),
            new Expected("g2_hanze_ub", "shield", 147, 243, 8),
            new Expected("keheng_hengbu", "shield", 84, 156, 6),
            new Expected("keheng_cuopaibu", "shield", 39.5, 89.5, 3),
            new Expected("g2_lingyuan_pb", "shield", 64, 152, 6),
            new Expected("g2_lingyuan_n2", "shield", 93.5, 213.5, 9),
            new Expected("g2_qingluo_pa", "heal", 13.5, 25.5, 1),
            new Expected("g2_qingluo_pb", "heal", 9.05, 17.05, .7),
            new Expected("g2_qingluo_n1", "heal", 45.9, 81.9, 2.6),
            new Expected("g2_qingluo_n2", "heal", 20.1, 36.1, 1.4),
            new Expected("g2_qingluo_ma", "shield", 49.9, 103.9, 2.6),
            new Expected("g2_qingluo_mb", "shield", 90.8, 162.8, 3.2),
            new Expected("g2_qingluo_mb", "heal", 10.75, 22.75, .5),
            new Expected("g2_qingluo_ua", "heal", 38.7, 71.7, 3.3),
            new Expected("g2_qingluo_ub", "heal", 79.8, 139.8, 5.7),
            new Expected("g2_qingluo_ub", "shield", 156, 268.5, 9),
            new Expected("rivet_station_armor", "shield", 80, 166.4, 8),
            new Expected("rivet_emergency_strut", "shield", 110, 275, 10),
            new Expected("rivet_hold_protocol", "shield", 160, 285, 12),
            new Expected("shuo_qiaofan", "shield", 57.5, 107.5, 6, SupportScaling.BONUS_PHYSICAL),
            new Expected("g1_xuanchen_pa", "shield", 47.5, 119.5, 5),
            new Expected("g1_xuanchen_n2", "shield", 88.5, 184.5, 9),
            new Expected("g1_xuanchen_mb", "shield", 70.5, 194.7, 7),
            new Expected("yike_steady_barrier", "shield", 72.5, 144.5, 5),
            new Expected("g2_yunsheng_pa", "shield", 31.9, 67.9, 2.6),
            new Expected("g2_yunsheng_pb", "heal", 13.55, 29.55, 1.7),
            new Expected("g2_yunsheng_n1", "heal", 28.8, 60.8, 3.2),
            new Expected("g2_yunsheng_ma", "shield", 37.75, 88.75, 2.5),
            new Expected("g2_yunsheng_mb", "shield", 58.9, 142.9, 4.6),
            new Expected("g2_yunsheng_ua", "heal", 28.75, 46.75, 2.5),
            new Expected("g2_yunsheng_ub", "shield", 114.6, 184.6, 6.4));

    public static void verify(GameTestHelper h, ServerPlayer player) {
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
        h.assertTrue(Math.abs(player.getHealth() - (100 + 81.9 * .45)) < .01, "Verdant Dew self-healed 36.855 actual HP at rank five");
        data.setCharacterId("xuanchen");
        var portal = FirstGroupSkills.node("xuanchen", 3);
        data.setSkillLevel(portal.getId(), 5);
        h.assertTrue(Math.abs(com.myriad.character.skills.xuanchen.PairedPortalSkill.shieldAmount(AbilityRuntime.context(player, portal)) - 184.5) < .01, "Rank-five Ink Portal grants 184.5");
        ModShieldSystem.clearFor(player);
    }
}
