package com.myriad.game;

import static com.myriad.game.RosterSnapshot.effect;
import static com.myriad.game.SnapshotJson.field;
import static com.myriad.game.SnapshotJson.gap;
import static com.myriad.game.SnapshotJson.source;

import com.google.gson.JsonArray;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.cendu.BraceShore;
import com.myriad.character.skills.cendu.BreakTide;
import com.myriad.character.skills.cendu.BridgeGuard;
import com.myriad.character.skills.cendu.CenduTideCrests;
import com.myriad.character.skills.cendu.CloseCrossing;
import com.myriad.character.skills.cendu.KeepDistance;
import com.myriad.character.skills.cendu.MeasureTide;
import com.myriad.character.skills.cendu.SidestepThrust;
import com.myriad.character.skills.cendu.YieldShore;
import com.myriad.character.skills.cendu.TideRange;

final class CenduSkillEffects {
    private static final String REAL = "real_tick";
    private static final String ACTION = "action_tick";
    private static final String NONE = "not_timed";

    private CenduSkillEffects() {}

    static String damageCondition(AbilitySkill skill, String id) {
        return switch (skill) {
            case MeasureTide ignored -> switch (id) {
                case "tip" -> "矛尖段（≥4 格）、满峰释放或必中矛尖窗口内贯穿路径所有合法敌人，随蓄力提升射程（7–11 格）与伤害（100%–160%）";
                case "tide_wave" -> "满峰（3 层潮峰）释放量潮时，额外释放贯穿直线的裂潮穿刺波";
                default -> "近段（<4 格）贯穿路径所有敌人，随蓄力提升伤害（100%–160%）";
            };
            case BridgeGuard ignored -> "架矛 0.75 秒内成功拦停首个冲入前方窄区的敌方英雄";
            case SidestepThrust ignored -> "向前冲刺 6 格并在停步后 7 格攻击范围内锁定一名敌方英雄突刺；学习留距时按距离判定留距增伤";
            case CloseCrossing ignored -> id.equals("outer") ? "普通外缘或满峰全范围，覆盖基础伤害" : "蓄势横扫范围内合法敌人；满峰范围增至 140° / 5.8 格并定距 5.0 格";
            case BreakTide ignored -> id.equals("shockwave")
                    ? "满峰（3 层潮峰）释放破潮，突进出矛后释放贯穿沿途敌人的裂潮贯穿冲击波"
                    : "蓄势突进撞停或抵达终点后接 4.4 格直刺";
            default -> throw new IllegalArgumentException(skill.getId());
        };
    }

    static String supportCondition(AbilitySkill skill) {
        if (skill instanceof BraceShore) {
            return "矛杆命中敌方英雄获得护盾；触发满峰【裂潮破阵】时刷新护盾并提升 30% 盾量";
        }
        throw new IllegalArgumentException(skill.getId());
    }

    static void add(JsonArray effects, AbilitySkill skill) {
        switch (skill) {
            case KeepDistance ignored -> {
                add(effects, skill, "tip_damage_bonus", "damage_ratio",
                        SkillEffects.rankValues(skill, KeepDistance::tipDamageBonus), "ratio",
                        KeepDistance.class, "tipDamageBonus", "留距矛尖增伤（随等级提升）", "on_tip_hit", NONE);
                add(effects, skill, "perfect_damage_bonus", "damage_ratio",
                        SkillEffects.rankValues(skill, KeepDistance::perfectDamageBonus), "ratio",
                        KeepDistance.class, "perfectDamageBonus", "留距完美距离增伤（随等级提升）", "on_tip_hit", NONE);
                own(effects, skill, "basic_refund", "cooldown_refund", KeepDistance.BASIC_REFUND, "ratio", "BASIC_REFUND", "普攻尖返还系数", NONE);
                own(effects, skill, "basic_perfect_refund", "cooldown_refund", KeepDistance.BASIC_PERFECT, "ratio", "BASIC_PERFECT", "普攻完美返还系数", NONE);
                own(effects, skill, "skill_perfect_refund", "cooldown_refund", KeepDistance.SKILL_PERFECT, "ratio", "SKILL_PERFECT", "技能完美返还系数", NONE);
                add(effects, skill, "normal", "range", TideRange.NORMAL, "blocks",
                        TideRange.class, "NORMAL", "普攻普通起点", "on_effect", NONE);
                add(effects, skill, "tip", "range", TideRange.TIP, "blocks",
                        TideRange.class, "TIP", "普攻尖起点", "on_effect", NONE);
                add(effects, skill, "perfect", "range", TideRange.PERFECT, "blocks",
                        TideRange.class, "PERFECT", "普攻完美起点", "on_effect", NONE);
                add(effects, skill, "perfect_end", "range", TideRange.PERFECT_END, "blocks",
                        TideRange.class, "PERFECT_END", "普攻完美终点", "on_effect", NONE);
                add(effects, skill, "reach", "range", TideRange.REACH, "blocks",
                        TideRange.class, "REACH", "普攻最远接触", "on_effect", NONE);
                add(effects, skill, "shaft_scale", "damage_ratio", TideRange.SHAFT_SCALE, "ratio",
                        TideRange.class, "SHAFT_SCALE", "普攻杆伤", "on_effect", NONE);
                add(effects, skill, "tip_scale", "damage_ratio", TideRange.TIP_SCALE, "ratio",
                        TideRange.class, "TIP_SCALE", "普攻尖伤", "on_effect", NONE);
                add(effects, skill, "decay_step", "timing", CenduTideCrests.DECAY_STEP, "ticks",
                        CenduTideCrests.class, "DECAY_STEP", "逐层退潮间隔", "on_effect", REAL);
                add(effects, skill, "basic_interval", "timing", CenduTideCrests.BASIC_INTERVAL, "ticks",
                        CenduTideCrests.class, "BASIC_INTERVAL", "普攻尖叠层与返还共用间隔", "on_effect", REAL);
                add(effects, skill, "step_interval", "timing", CenduTideCrests.STEP_INTERVAL, "ticks",
                        CenduTideCrests.class, "STEP_INTERVAL", "踏浪间隔", "on_effect", REAL);
                add(effects, skill, "step_haste", "movement_haste", CenduTideCrests.STEP_HASTE, "ratio",
                        CenduTideCrests.class, "STEP_HASTE", "完美加速", "on_effect", NONE);
                add(effects, skill, "step_duration", "timing", CenduTideCrests.STEP_DURATION, "ticks",
                        CenduTideCrests.class, "STEP_DURATION", "踏浪时长", "on_effect", REAL);
                add(effects, skill, "max_crests", "trigger", CenduTideCrests.MAX_CRESTS, "stack",
                        CenduTideCrests.class, "MAX_CRESTS", "任意技能矛尖命中敌方英雄叠 +1 层潮峰", "on_tip_hit", NONE);
                add(effects, skill, "crest_duration", "timing", CenduTideCrests.CREST_DURATION_TICKS, "ticks",
                        CenduTideCrests.class, "CREST_DURATION_TICKS", "矛尖叠层或矛杆命中刷新持续时间", "on_crest_refresh", REAL);
                add(effects, skill, "yield_refund", "cooldown_refund",
                        SkillEffects.rankValues(skill, KeepDistance::refund), "ticks",
                        KeepDistance.class, "refund", "矛尖命中敌方英雄返还让岸剩余冷却", "on_tip_hit", REAL);
                add(effects, skill, "full_surge_haste", "movement_haste", CenduTideCrests.PA_HASTE, "ratio",
                        CenduTideCrests.class, "PA_HASTE", "触发满峰【裂潮破阵】时获 2 秒加速", "on_full_surge", NONE);
                add(effects, skill, "full_surge_haste_duration", "timing", CenduTideCrests.PA_HASTE_TICKS, "ticks",
                        CenduTideCrests.class, "PA_HASTE_TICKS", "满峰加速持续时间", "on_full_surge", REAL);
                inapplicable(effects, skill, "damage", "control", "shield", "heal");
            }
            case BraceShore ignored -> {
                add(effects, skill, "basic_scale", "shield_ratio", BraceShore.BASIC_SCALE, "ratio",
                        BraceShore.class, "BASIC_SCALE", "普攻盾量", "on_effect", NONE);
                add(effects, skill, "shock_interval", "timing", BraceShore.SHOCK_INTERVAL, "ticks",
                        BraceShore.class, "SHOCK_INTERVAL", "反震间隔", "on_effect", REAL);
                add(effects, skill, "shock_duration", "control_duration", BraceShore.SHOCK_DURATION, "ticks",
                        BraceShore.class, "SHOCK_DURATION", "反震减速时间", "on_effect", REAL);
                add(effects, skill, "shock_slow", "movement_slow", BraceShore.SHOCK_SLOW, "ratio",
                        BraceShore.class, "SHOCK_SLOW", "反震减速", "on_effect", NONE);
                add(effects, skill, "shock_radius", "range", BraceShore.SHOCK_RADIUS, "blocks",
                        BraceShore.class, "SHOCK_RADIUS", "反震半径", "on_effect", NONE);
                add(effects, skill, "shield_duration", "shield_duration", BraceShore.SHIELD_TICKS, "ticks",
                        BraceShore.class, "SHIELD_TICKS", "矛杆命中或满峰刷新护盾持续时间", "on_shield_grant", REAL);
                add(effects, skill, "inverse_tide_icd", "timing", CenduTideCrests.PB_ICD_TICKS, "ticks",
                        CenduTideCrests.class, "PB_ICD_TICKS", "矛杆命中贴身敌方英雄叠【逆潮】的内置间隔", "on_shaft_hit", REAL);
                add(effects, skill, "empowered_shield_scale", "shield_ratio", CenduTideCrests.PB_EMPOWERED_SHIELD_SCALE, "ratio",
                        CenduTideCrests.class, "PB_EMPOWERED_SHIELD_SCALE", "触发满峰【裂潮破阵】刷新护盾的倍率", "on_full_surge", NONE);
                inapplicable(effects, skill, "damage", "heal");
            }
            case MeasureTide ignored -> {
                add(effects, skill, "perfect_start", "range", MeasureTide.PERFECT_START, "blocks",
                        MeasureTide.class, "PERFECT_START", "完美起点", "on_effect", NONE);
                add(effects, skill, "perfect_end", "range", MeasureTide.PERFECT_END, "blocks",
                        MeasureTide.class, "PERFECT_END", "轻按完美终点", "on_effect", NONE);
                add(effects, skill, "max_range", "range", MeasureTide.MAX_RANGE, "blocks",
                        MeasureTide.class, "MAX_RANGE", "满蓄直刺射程", "on_effect", NONE);
                add(effects, skill, "max_charge_damage_scale", "damage_ratio", MeasureTide.MAX_CHARGE_DAMAGE_SCALE, "ratio",
                        MeasureTide.class, "MAX_CHARGE_DAMAGE_SCALE", "满蓄伤害倍率", "on_effect", NONE);
                add(effects, skill, "wave_range", "range", MeasureTide.WAVE_RANGE, "blocks",
                        MeasureTide.class, "WAVE_RANGE", "贯穿波长", "on_effect", NONE);
                add(effects, skill, "wave_radius", "range", MeasureTide.WAVE_RADIUS, "blocks",
                        MeasureTide.class, "WAVE_RADIUS", "贯穿波半径", "on_effect", NONE);
                add(effects, skill, "hold_ticks", "timing", MeasureTide.HOLD_TICKS, "ticks",
                        MeasureTide.class, "HOLD_TICKS", "最长蓄力时长", "on_effect", ACTION);
                add(effects, skill, "walk", "movement_speed", MeasureTide.WALK, "ratio",
                        MeasureTide.class, "WALK", "蓄力移速系数", "on_effect", NONE);
                own(effects, skill, "windup", "windup", MeasureTide.WINDUP_TICKS, "ticks", "WINDUP_TICKS", "常规抬手前摇（必中矛尖窗内为 0）", ACTION);
                own(effects, skill, "range", "range", MeasureTide.RANGE, "blocks", "RANGE", "轻按直刺射程", NONE);
                own(effects, skill, "tip_start", "range", MeasureTide.TIP_START, "blocks", "TIP_START", "常规矛尖起算距离", NONE);
                own(effects, skill, "full_slow_rate", "movement_slow", MeasureTide.FULL_SLOW, "ratio", "FULL_SLOW", "满峰【裂潮穿刺波】命中减速比例", NONE);
                own(effects, skill, "full_slow_duration", "control_duration", MeasureTide.FULL_SLOW_TICKS, "ticks", "FULL_SLOW_TICKS", "满峰减速持续时间", REAL);
                inapplicable(effects, skill, "shield", "heal");
            }
            case YieldShore ignored -> {
                own(effects, skill, "follow_ticks", "windup", YieldShore.FOLLOW_TICKS, "ticks", "FOLLOW_TICKS", "退潮反刺前摇", ACTION);
                own(effects, skill, "follow_gain", "trigger", YieldShore.FOLLOW_GAIN, "stack", "FOLLOW_GAIN", "退潮反刺矛尖总层数", NONE);
                own(effects, skill, "dodge_gain", "trigger", YieldShore.DODGE_GAIN, "stack", "DODGE_GAIN", "踏浪避锋独立奖励", NONE);
                own(effects, skill, "min_stop", "displacement", YieldShore.MIN_STOP, "blocks", "MIN_STOP", "主动制动最短距离", NONE);
                own(effects, skill, "angle", "angle", YieldShore.ANGLE, "degrees", "ANGLE", "斜退角度", NONE);
                own(effects, skill, "retreat_range", "displacement", YieldShore.RETREAT_RANGE, "blocks", "RETREAT_RANGE", "后撤最大距离，遇墙或崖边停下", ACTION);
                own(effects, skill, "dash_duration", "displacement_duration", YieldShore.DASH_TICKS, "ticks", "DASH_TICKS", "后撤位移时长", ACTION);
                own(effects, skill, "buffer_window", "timing", YieldShore.BUFFER_TICKS, "ticks", "BUFFER_TICKS", "末段预输入量潮并获额外 +1 层潮峰窗口", ACTION);
                inapplicable(effects, skill, "damage", "control", "shield", "heal");
            }
            case BridgeGuard ignored -> {
                own(effects, skill, "perfect_ticks", "timing", BridgeGuard.PERFECT_TICKS, "ticks", "PERFECT_TICKS", "完美截流起始窗口", ACTION);
                own(effects, skill, "perfect_window", "timing", BridgeGuard.PERFECT_WINDOW, "ticks", "PERFECT_WINDOW", "完美回潮反刺窗口", REAL);
                own(effects, skill, "perfect_gain", "trigger", BridgeGuard.PERFECT_GAIN, "stack", "PERFECT_GAIN", "完美截流潮峰", NONE);
                own(effects, skill, "counter_scale", "damage_ratio", BridgeGuard.COUNTER_SCALE, "ratio", "COUNTER_SCALE", "回潮反刺普攻覆盖倍率", NONE);
                own(effects, skill, "half_width", "range", BridgeGuard.HALF_WIDTH, "blocks", "HALF_WIDTH", "架渡半宽", NONE);
                own(effects, skill, "strip_near", "range", BridgeGuard.STRIP_NEAR, "blocks", "STRIP_NEAR", "架渡近端", NONE);
                own(effects, skill, "strip_far", "range", BridgeGuard.STRIP_FAR, "blocks", "STRIP_FAR", "架渡远端", NONE);
                own(effects, skill, "guard_window", "timing", BridgeGuard.GUARD_TICKS, "ticks", "GUARD_TICKS", "架矛拦停敌方地面冲锋窗口", ACTION);
                own(effects, skill, "intercept_stun", "control_duration", BridgeGuard.STUN_TICKS, "ticks", "STUN_TICKS", "拦停成功眩晕时长（受韧性影响）", REAL);
                own(effects, skill, "crest_gain", "trigger", BridgeGuard.CREST_GAIN, "stack", "CREST_GAIN", "拦停成功直接获得潮峰层数", NONE);
                add(effects, skill, "tip_window", "timing", CenduTideCrests.TIP_WINDOW_TICKS, "ticks",
                        CenduTideCrests.class, "TIP_WINDOW_TICKS", "拦停开启回潮反刺（量潮免前摇全长矛尖或普攻命中英雄按 140% 结算）", "on_intercept", REAL);
                inapplicable(effects, skill, "shield", "heal");
            }
            case SidestepThrust ignored -> {
                own(effects, skill, "max_charges", "trigger", SidestepThrust.MAX_CHARGES, "stack", "MAX_CHARGES", "最大充能层数", NONE);
                own(effects, skill, "dash_range", "displacement", SidestepThrust.DASH_RANGE, "blocks", "DASH_RANGE", "向前冲刺距离", ACTION);
                own(effects, skill, "dash_duration", "displacement_duration", SidestepThrust.DASH_TICKS, "ticks", "DASH_TICKS", "向前冲刺时长", ACTION);
                own(effects, skill, "strike_range", "range", SidestepThrust.STRIKE_RANGE, "blocks", "STRIKE_RANGE", "停步后自动锁敌突刺范围", NONE);
                own(effects, skill, "tip_crest_gain", "trigger", SidestepThrust.CREST_GAIN, "stack", "CREST_GAIN", "矛尖或完美距离命中敌方英雄叠加潮峰层数", NONE);
                inapplicable(effects, skill, "control", "shield", "heal");
            }
            case CloseCrossing ignored -> {
                own(effects,skill,"edge","range",CloseCrossing.EDGE,"blocks","EDGE","横江断潮外缘起点",NONE);
                own(effects,skill,"edge_scale","damage_ratio",CloseCrossing.EDGE_SCALE,"ratio","EDGE_SCALE","外缘与满峰覆盖倍率",NONE);
                own(effects,skill,"remaining_refund","cooldown_refund",CloseCrossing.REMAINING_REFUND,"ratio","REMAINING_REFUND","满峰命中英雄返还量潮剩余冷却一次",REAL);
                own(effects,skill,"pursuit","timing",CloseCrossing.PURSUIT_TICKS,"ticks","PURSUIT_TICKS","定潮追击窗口",REAL);
                own(effects,skill,"pursuit_windup","windup",CloseCrossing.PURSUIT_WINDUP,"ticks","PURSUIT_WINDUP","追击量潮前摇",ACTION);
                own(effects, skill, "windup", "windup", CloseCrossing.WINDUP_TICKS, "ticks", "WINDUP_TICKS", "蓄势前摇", ACTION);
                own(effects, skill, "reach", "range", CloseCrossing.REACH, "blocks", "REACH", "常规横扫半径", NONE);
                own(effects, skill, "degrees", "angle", CloseCrossing.DEGREES, "degrees", "DEGREES", "常规横扫扇角", NONE);
                own(effects, skill, "push_distance", "displacement", CloseCrossing.PUSH_DISTANCE, "blocks", "PUSH_DISTANCE", "常规外缘推开距离", NONE);
                own(effects, skill, "empowered_reach", "range", CloseCrossing.EMPOWERED_REACH, "blocks", "EMPOWERED_REACH", "满峰横扫半径", NONE);
                own(effects, skill, "empowered_degrees", "angle", CloseCrossing.EMPOWERED_DEGREES, "degrees", "EMPOWERED_DEGREES", "满峰横扫扇角", NONE);
                own(effects, skill, "perfect_tip_line", "range", CloseCrossing.PERFECT_TIP_LINE, "blocks", "PERFECT_TIP_LINE", "满峰定距完美矛尖线距离", NONE);
                own(effects, skill, "empowered_slow_rate", "movement_slow", CloseCrossing.EMPOWERED_SLOW, "ratio", "EMPOWERED_SLOW", "满峰减速比例", NONE);
                own(effects, skill, "empowered_slow_duration", "control_duration", CloseCrossing.EMPOWERED_SLOW_TICKS, "ticks", "EMPOWERED_SLOW_TICKS", "满峰减速时长", REAL);
                inapplicable(effects, skill, "shield", "heal");
            }
            case BreakTide ignored -> {
                own(effects,skill,"dash_duration","displacement_duration",BreakTide.DASH_TICKS,"ticks","DASH_TICKS","冲锋时长",ACTION);
                own(effects,skill,"wave_radius","range",BreakTide.SHOCKWAVE_RADIUS,"blocks","SHOCKWAVE_RADIUS","贯穿波半径",NONE);
                own(effects,skill,"two_refund","cooldown_refund",BreakTide.TWO_REFUND,"ratio","TWO_REFUND","满峰命中两名不同英雄返还量潮完整冷却比例",REAL);
                own(effects,skill,"three_refund","cooldown_refund",BreakTide.THREE_REFUND,"ratio","THREE_REFUND","满峰命中至少三名不同英雄返还量潮完整冷却比例",REAL);
                own(effects,skill,"flurry_speed","attack_speed",BreakTide.FLURRY_SPEED,"ratio","FLURRY_SPEED","余潮连刺攻速加成",NONE);
                own(effects,skill,"flurry_duration","timing",BreakTide.FLURRY_TICKS,"ticks","FLURRY_TICKS","余潮连刺时长",REAL);
                own(effects, skill, "windup", "windup", BreakTide.WINDUP_TICKS, "ticks", "WINDUP_TICKS", "蓄势前摇", ACTION);
                own(effects, skill, "dash_range", "displacement", BreakTide.DASH_RANGE, "blocks", "DASH_RANGE", "突进最大距离", ACTION);
                own(effects, skill, "thrust_range", "range", BreakTide.THRUST_RANGE, "blocks", "THRUST_RANGE", "停步后直刺射程", NONE);
                own(effects, skill, "shockwave_range", "range", BreakTide.SHOCKWAVE_RANGE, "blocks", "SHOCKWAVE_RANGE", "满峰【裂潮贯穿冲击波】射程", NONE);
                add(effects, skill, "armor_shred_ratio", "armor_penetration", CenduTideCrests.SHRED_PERCENT, "ratio",
                        CenduTideCrests.class, "SHRED_PERCENT", "满峰冲击波附加目标破甲比例", "on_shockwave_hit", NONE);
                add(effects, skill, "armor_shred_duration", "control_duration", CenduTideCrests.SHRED_TICKS, "ticks",
                        CenduTideCrests.class, "SHRED_TICKS", "满峰破甲持续时长", "on_shockwave_hit", REAL);
                own(effects, skill, "q_cooldown_refund", "cooldown_refund", BreakTide.Q_COOLDOWN_REFUND, "ratio", "Q_COOLDOWN_REFUND", "满峰命中一名英雄返还量潮完整冷却比例", REAL);
                inapplicable(effects, skill, "shield", "heal");
            }
            default -> throw new IllegalArgumentException(skill.getId());
        }
    }

    private static void own(JsonArray effects, AbilitySkill skill, String id, String type, Object value,
            String unit, String member, String condition, String clock) {
        add(effects, skill, id, type, value, unit, skill.getClass(), member, condition, "on_effect", clock);
    }

    private static void add(JsonArray effects, AbilitySkill skill, String id, String type, Object value,
            String unit, Class<?> owner, String member, String condition, String sampledAt, String clock) {
        effects.add(effect(skill, id, type, field(value, unit, source(owner, member), condition, sampledAt, clock)));
    }

    private static void inapplicable(JsonArray effects, AbilitySkill skill, String... types) {
        for (String type : types) {
            effects.add(effect(skill, type, type, gap("not_applicable", "none", source(skill.getClass(), "release"),
                    "该技能自身", "on_effect", NONE, "该效果无独立结算")));
        }
    }
}
