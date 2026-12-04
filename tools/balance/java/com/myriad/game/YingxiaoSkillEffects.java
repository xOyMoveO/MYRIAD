package com.myriad.game;

import static com.myriad.game.RosterSnapshot.effect;
import static com.myriad.game.SnapshotJson.field;
import static com.myriad.game.SnapshotJson.gap;
import static com.myriad.game.SnapshotJson.source;

import com.google.gson.JsonArray;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.yingxiao.rework.*;
import java.util.List;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

final class YingxiaoSkillEffects {
    private static final String REAL = "real_tick";
    private static final String ACTION = "action_tick";
    private static final String NONE = "not_timed";

    private YingxiaoSkillEffects() {}

    static String damageCondition(AbilitySkill skill, String id) {
        return switch (skill) {
            case NightAmbushSkill ignored -> "敌方英雄 4 格内无其他敌方英雄时的首次直接命中（每目标 6s ICD）；影分身技能命中独立触发 50% 补伤";
            case ShadowDaggerSkill ignored -> "主匕与 18 格内影分身飞匕命中首个敌人，受墙体与敌方风墙拦截及 ActionTime 缓时；后续多匕 60% 结算";
            case ShadowAssaultSkill ignored -> "沿突进路径命中敌人；若穿过敌方英雄，起点影分身朝其补挥 45% 顺劈残影并独立判背刺";
            case ShadowReturnSkill ignored -> "突进命中路径敌人；二段回影离开点 1.5s 残影对 2.5 格敌人造成 40% 收尾物理伤害";
            case ShadowExecutionSkill ignored -> "0.8s 蓄势后闪现至锁定英雄背后刺击并挂 3s 死影印记；到期按期间本体与影分身直接物伤 28%/34%/40%（背击 +15%）爆裂";
            case ShadowShieldSkill ignored -> "换影/反冲后本体与影分身两处同步爆发 3.5 格反斩；双影重叠区额外受 40% 追伤并独立判背刺";
            default -> throw new IllegalArgumentException(skill.getId() + "." + id);
        };
    }

    static String supportCondition(AbilitySkill skill) {
        return "夜影重做后无纯数值护盾或治疗，全部技能按直接伤害、控制、潜行与影分身机制结算";
    }

    static void add(JsonArray effects, AbilitySkill skill) {
        switch (skill) {
            case NightBackstabSkill ignored -> {
                add(effects, skill, "rear_arc", "geometry", (double) NightBackstabSkill.REAR_DEGREES, "degrees",
                        "REAR_DEGREES", "本体与影分身各自按其位置与目标水平朝向反面判定", "on_direct_hit", NONE);
                add(effects, skill, "backstab_bonus", "damage_multiplier",
                        rankValues(skill, r -> 1.0 + (NightBackstabSkill.BASE_BONUS_PERCENT + NightBackstabSkill.RANK_BONUS_PERCENT * (r - 1)) / 100.0),
                        "multiplier", "BASE_BONUS_PERCENT", "仅放大本体与影分身的直接普攻与技能伤害", "on_direct_hit", NONE);
                ticks(effects, skill, "haste_duration", NightBackstabSkill.HASTE_TICKS, "HASTE_TICKS", "每目标首次触发背刺时赋予 +15% 移速", "on_backstab", REAL);
                ticks(effects, skill, "internal_cooldown", NightBackstabSkill.ICD_TICKS, "ICD_TICKS", "每目标加速冷却", "on_backstab", REAL);
                inapplicable(effects, skill, "heal", "暗影猎手无治疗");
                inapplicable(effects, skill, "shield", "暗影猎手无护盾");
            }
            case NightAmbushSkill ignored -> {
                range(effects, skill, "isolation_radius", NightAmbushSkill.ISOLATION_RADIUS, "ISOLATION_RADIUS", "目标敌方英雄周围无其他敌方英雄");
                ticks(effects, skill, "internal_cooldown", NightAmbushSkill.ICD_TICKS, "ICD_TICKS", "本体与影分身各自按目标独立计冷却", "on_direct_hit", REAL);
                add(effects, skill, "clone_power_ratio", "damage_multiplier", (double) NightAmbushSkill.CLONE_POWER_RATIO,
                        "ratio", "CLONE_POWER_RATIO", "影分身技能命中孤立英雄时的独立补伤系数", "on_clone_hit", NONE);
                inapplicable(effects, skill, "control", "孤影伏击无控制");
                inapplicable(effects, skill, "heal", "孤影伏击无治疗");
                inapplicable(effects, skill, "shield", "孤影伏击无护盾");
            }
            case ShadowDaggerSkill ignored -> {
                range(effects, skill, "range", ShadowDaggerSkill.RANGE, "RANGE", "主匕最远射程；影分身联动半径 18 格");
                range(effects, skill, "clone_link_range", ShadowClones.LINK_RANGE, "LINK_RANGE", "影分身同步发射飞匕的最远距离");
                add(effects, skill, "subsequent_ratio", "damage_multiplier", (double) ShadowDaggerSkill.CLONE_DAMAGE_RATIO,
                        "ratio", "CLONE_DAMAGE_RATIO", "同轮命中同一目标的后续匕首", "on_hit", NONE);
                ticks(effects, skill, "slow_duration", ShadowDaggerSkill.SLOW_TICKS, "SLOW_TICKS", "后续命中再延长 +10 刻", "on_hit", REAL);
                ticks(effects, skill, "cooldown_refund", ShadowDaggerSkill.BACKSTAB_REFUND_TICKS, "BACKSTAB_REFUND_TICKS",
                        "本轮任意匕首触发背刺返还 Q 冷却", "on_backstab", REAL);
                inapplicable(effects, skill, "heal", "影杀无治疗");
                inapplicable(effects, skill, "shield", "影杀无护盾");
            }
            case ShadowVanishSkill ignored -> {
                add(effects, skill, "invis_duration", "stealth_duration",
                        rankValues(skill, r -> ShadowVanishSkill.BASE_TICKS + ShadowVanishSkill.RANK_TICKS * (r - 1)),
                        "ticks", "BASE_TICKS", "普攻命中或施放其他主动技能现形并在破隐点留 4.5s 常规影分身", "on_cast_commit", REAL);
                add(effects, skill, "clone_duration", "timing", ShadowClones.REGULAR_TICKS,
                        "ticks", "REGULAR_TICKS", "仅主动破隐时生成，自然到期不生成", "on_stealth_break", REAL);
                inapplicable(effects, skill, "damage", "化影自身无伤害");
                inapplicable(effects, skill, "control", "化影无控制");
                inapplicable(effects, skill, "heal", "化影无治疗");
                inapplicable(effects, skill, "shield", "化影无护盾");
            }
            case ShadowAssaultSkill ignored -> {
                range(effects, skill, "dash_distance", ShadowAssaultSkill.DASH_DISTANCE, "DASH_DISTANCE", "起点留 4.5s 常规影分身，遇实体墙停止");
                add(effects, skill, "cleave_ratio", "damage_multiplier", (double) ShadowAssaultSkill.CLEAVE_RATIO,
                        "ratio", "CLEAVE_RATIO", "命中敌方英雄时由起点影分身朝该目标补挥顺劈", "on_hero_contact", NONE);
                ticks(effects, skill, "backstab_slow_duration", ShadowAssaultSkill.BACKSTAB_SLOW_TICKS, "BACKSTAB_SLOW_TICKS", "从背后命中首个目标减速 40%", "on_rear_hit", REAL);
                ticks(effects, skill, "cooldown_refund", ShadowAssaultSkill.BACKSTAB_CD_REFUND_TICKS, "BACKSTAB_CD_REFUND_TICKS", "本体或影分身触发背刺返还 E-A 冷却", "on_backstab", REAL);
                inapplicable(effects, skill, "heal", "影袭无治疗");
                inapplicable(effects, skill, "shield", "影袭无护盾");
            }
            case ShadowReturnSkill ignored -> {
                range(effects, skill, "dash_distance", ShadowReturnSkill.DASH_DISTANCE, "DASH_DISTANCE", "起点留 4.5s 常规影分身");
                range(effects, skill, "remnant_radius", ShadowReturnSkill.RETURN_AOE_RADIUS, "RETURN_AOE_RADIUS", "二段回影离开点 1.5s 残影爆炸半径");
                add(effects, skill, "remnant_ratio", "damage_multiplier", (double) ShadowReturnSkill.RETURN_AOE_RATIO,
                        "ratio", "RETURN_AOE_RATIO", "二段回影离开点残影伤害系数", "on_recast", NONE);
                ticks(effects, skill, "remnant_duration", ShadowClones.REMNANT_TICKS, "REMNANT_TICKS", "离开点残影可衔接影杀同步甩匕", "on_recast", REAL);
                inapplicable(effects, skill, "control", "回影无控制");
                inapplicable(effects, skill, "heal", "回影无治疗");
                inapplicable(effects, skill, "shield", "回影无护盾");
            }
            case ShadowExecutionSkill ignored -> {
                ticks(effects, skill, "windup", ShadowExecutionSkill.WINDUP_TICKS, "WINDUP_TICKS", "0.8s 蓄势后在起手位留 5s 大招影分身（临时上限 2）", "on_cast_commit", ACTION);
                ticks(effects, skill, "ult_clone_duration", ShadowClones.ULTIMATE_TICKS, "ULTIMATE_TICKS", "大招影分身存活时长", "on_blink", REAL);
                ticks(effects, skill, "death_mark_duration", DeathMark.DURATION_TICKS, "DURATION_TICKS", "死影印记蓄伤窗口", "on_blink_hit", REAL);
                add(effects, skill, "death_mark_ratio", "damage_multiplier",
                        rankValues(skill, r -> (double) DeathMark.storeRatio(r, false)),
                        "ratio", "BASE_STORE_RATIO", "印记期间触发过背击则系数额外 +15%", "on_mark_detonate", NONE);
                ticks(effects, skill, "recast_window", ShadowExecutionSkill.RECAST_TICKS, "RECAST_TICKS", "4s 内可二段回影至大招影分身处", "on_blink", REAL);
                inapplicable(effects, skill, "control", "绝影追击无硬控");
                inapplicable(effects, skill, "heal", "绝影追击无治疗");
                inapplicable(effects, skill, "shield", "绝影追击无护盾");
            }
            case ShadowShieldSkill ignored -> {
                range(effects, skill, "spin_radius", ShadowShieldSkill.SPIN_RADIUS, "SPIN_RADIUS", "换影/反冲后在本体与影分身两处同步爆发反斩");
                range(effects, skill, "recoil_distance", ShadowShieldSkill.RECOIL_DISTANCE, "RECOIL_DISTANCE", "无影分身时原地留影并按移动方向（默认向后）反冲");
                add(effects, skill, "overlap_ratio", "damage_multiplier", (double) ShadowShieldSkill.OVERLAP_RATIO,
                        "ratio", "OVERLAP_RATIO", "双影重叠区敌人承受额外追伤系数", "on_spin", NONE);
                ticks(effects, skill, "slow_duration", ShadowShieldSkill.SLOW_TICKS, "SLOW_TICKS", "双影反斩减速 35%", "on_spin", REAL);
                ticks(effects, skill, "haste_duration", ShadowShieldSkill.HASTE_TICKS, "HASTE_TICKS", "+25% 移速持续 2s", "on_cast_commit", REAL);
                ticks(effects, skill, "short_invis_duration", ShadowShieldSkill.INVIS_TICKS, "INVIS_TICKS", "1s 短隐身窗口", "on_cast_commit", REAL);
                inapplicable(effects, skill, "heal", "换影绝尘无治疗");
                inapplicable(effects, skill, "shield", "重做后已彻底移除护盾");
            }
            default -> throw new IllegalArgumentException(skill.getId());
        }
    }

    private static <T> List<T> rankValues(AbilitySkill skill, IntFunction<T> values) {
        return IntStream.rangeClosed(1, skill.maxRank()).mapToObj(values).toList();
    }

    private static void range(JsonArray effects, AbilitySkill skill, String id, double value, String member, String condition) {
        add(effects, skill, id, "range", value, "blocks", member, condition, "on_cast", NONE);
    }

    private static void ticks(JsonArray effects, AbilitySkill skill, String id, int value, String member,
            String condition, String timing, String clock) {
        add(effects, skill, id, "timing", value, "ticks", member, condition, timing, clock);
    }

    private static void add(JsonArray effects, AbilitySkill skill, String id, String type, Object value,
            String unit, String member, String condition, String timing, String clock) {
        effects.add(effect(skill, id, type, field(value, unit, source(skill.getClass(), member), condition, timing, clock)));
    }

    private static void inapplicable(JsonArray effects, AbilitySkill skill, String type, String reason) {
        effects.add(effect(skill, type, type, gap("not_applicable", "none", source(skill.getClass(), "release"),
                "该技能自身", "on_effect", NONE, reason)));
    }
}
