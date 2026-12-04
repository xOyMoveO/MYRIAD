package com.myriad.game;

import static com.myriad.game.RosterSnapshot.effect;
import static com.myriad.game.SnapshotJson.field;
import static com.myriad.game.SnapshotJson.source;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.IntStream;

final class LuoxiaSkillEffects {
    private LuoxiaSkillEffects() {}

    static void addBasic(JsonObject attack) {
        attack.add("sweetSpot", field(Map.of(
                "window_action_ticks", LuoxiaBow.SWEET_SPOT_ACTION_TICKS,
                "minimum_real_ticks", LuoxiaBow.SWEET_SPOT_MIN_REAL_TICKS,
                "damage_multiplier", LuoxiaBow.SWEET_SPOT_DAMAGE_MULTIPLIER,
                "velocity_multiplier", LuoxiaBow.SWEET_SPOT_VELOCITY_MULTIPLIER,
                "w_refund_ticks", LuoxiaBow.SWEET_SPOT_W_REFUND_TICKS), "rule_set",
                source(LuoxiaBow.class, "input"),
                "在落霞甜区内松手射出流霞箭，命中敌方英雄返还斜照撤步冷却",
                "在松弓时确认甜区，命中时返还真实刻冷却", "not_timed"));
    }

    static void add(JsonArray effects, AbilitySkill skill) {
        String condition = switch (skill.getId()) {
            case "luoxia_chase_dusk" -> "普攻连续命中刷新追霞层数，流霞箭单次增加两层";
            case "luoxia_steady_dusk" -> "满弓使用总物攻倍率，流霞箭额外按已损生命造成伤害";
            case "luoxia_dusk_mark" -> "霞痕同一时间只标记一个英雄，流霞箭引爆时返还雁过霞痕冷却";
            case "luoxia_slant_step" -> "滑步完成时获得移速与瞬弦流霞";
            case "luoxia_feather_burst" -> "引爆霞痕时弹射并返还斜照撤步冷却，三箭全中同一英雄也可获得返还";
            case "luoxia_last_sun" -> "命中带霞痕的敌人时追加已损生命伤害，并按低倍率继续贯穿";
            case "luoxia_thousand_feathers" -> "箭幕引爆霞痕时弹射，后续轮次提高该目标所受伤害，收尾获得瞬弦流霞";
            case "luoxia_sunset_line" -> "带霞痕的英雄无视穿透衰减并承受强化伤害，击杀英雄刷新斜照撤步并获得瞬弦流霞";
            default -> throw new IllegalArgumentException("Unexpected Luoxia skill " + skill.getId());
        };
        var values = new TreeMap<String, Object>();
        for (var entry : skill.descriptionFields(1).entrySet()) {
            var byRank = IntStream.rangeClosed(1, skill.maxRank())
                    .mapToObj(rank -> skill.descriptionFields(rank).get(entry.getKey())).toList();
            if (byRank.stream().allMatch(entry.getValue()::equals)) {
                values.put(entry.getKey(), entry.getValue());
            } else {
                values.put(entry.getKey() + "_by_rank", byRank);
            }
        }
        effects.add(effect(skill, "sweet_spot_and_dusk_mark", "branch_mechanic", field(values, "rule_set",
                source(skill.getClass(), "descriptionFields"), condition, "按技能机制的命中或生效条件", "not_timed")));
    }
}
