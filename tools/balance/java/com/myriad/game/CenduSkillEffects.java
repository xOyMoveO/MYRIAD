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

final class CenduSkillEffects {
    private static final String REAL = "real_tick";
    private static final String ACTION = "action_tick";
    private static final String NONE = "not_timed";

    private CenduSkillEffects() {}

    static String damageCondition(AbilitySkill skill, String id) {
        return switch (skill) {
            case MeasureTide ignored -> switch (id) {
                case "tip" -> "矛尖段（≥3.4 格）、满峰释放或必中矛尖窗口内命中首个合法非小兵敌人";
                case "tide_wave" -> "满峰（3 层潮峰）释放量潮时，额外释放贯穿直线的裂潮穿刺波";
                default -> "矛杆段（<3.4 格）命中敌人，小兵受半伤且穿透";
            };
            case BridgeGuard ignored -> "架矛 0.75 秒内成功拦停首个冲入前方窄区的敌方英雄";
            case SidestepThrust ignored -> "侧移停步后沿当前视角直刺 4.5 格命中敌人（≥3.1 格为矛尖）";
            case CloseCrossing ignored -> "蓄势横扫范围内合法敌人；满峰范围增至 140° / 5.8 格并定距 4.0 格";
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
                add(effects, skill, "shield_duration", "shield_duration", BraceShore.SHIELD_TICKS, "ticks",
                        BraceShore.class, "SHIELD_TICKS", "矛杆命中或满峰刷新护盾持续时间", "on_shield_grant", REAL);
                add(effects, skill, "inverse_tide_icd", "timing", CenduTideCrests.PB_ICD_TICKS, "ticks",
                        CenduTideCrests.class, "PB_ICD_TICKS", "矛杆命中贴身敌方英雄叠【逆潮】的内置间隔", "on_shaft_hit", REAL);
                add(effects, skill, "empowered_shield_scale", "shield_ratio", CenduTideCrests.PB_EMPOWERED_SHIELD_SCALE, "ratio",
                        CenduTideCrests.class, "PB_EMPOWERED_SHIELD_SCALE", "触发满峰【裂潮破阵】刷新护盾的倍率", "on_full_surge", NONE);
                inapplicable(effects, skill, "damage", "control", "heal");
            }
            case MeasureTide ignored -> {
                own(effects, skill, "windup", "windup", MeasureTide.WINDUP_TICKS, "ticks", "WINDUP_TICKS", "常规抬手前摇（必中矛尖窗内为 0）", ACTION);
                own(effects, skill, "range", "range", MeasureTide.RANGE, "blocks", "RANGE", "直刺射程", NONE);
                own(effects, skill, "tip_start", "range", MeasureTide.TIP_START, "blocks", "TIP_START", "常规矛尖起算距离", NONE);
                own(effects, skill, "full_slow_rate", "movement_slow", MeasureTide.FULL_SLOW, "ratio", "FULL_SLOW", "满峰【裂潮穿刺波】命中减速比例", NONE);
                own(effects, skill, "full_slow_duration", "control_duration", MeasureTide.FULL_SLOW_TICKS, "ticks", "FULL_SLOW_TICKS", "满峰减速持续时间", REAL);
                inapplicable(effects, skill, "shield", "heal");
            }
            case YieldShore ignored -> {
                own(effects, skill, "retreat_range", "displacement", YieldShore.RETREAT_RANGE, "blocks", "RETREAT_RANGE", "后撤最大距离，遇墙或崖边停下", ACTION);
                own(effects, skill, "dash_duration", "displacement_duration", YieldShore.DASH_TICKS, "ticks", "DASH_TICKS", "后撤位移时长", ACTION);
                own(effects, skill, "buffer_window", "timing", YieldShore.BUFFER_TICKS, "ticks", "BUFFER_TICKS", "末段预输入量潮并获额外 +1 层潮峰窗口", ACTION);
                inapplicable(effects, skill, "damage", "control", "shield", "heal");
            }
            case BridgeGuard ignored -> {
                own(effects, skill, "guard_window", "timing", BridgeGuard.GUARD_TICKS, "ticks", "GUARD_TICKS", "架矛拦停敌方地面冲锋窗口", ACTION);
                own(effects, skill, "intercept_stun", "control_duration", BridgeGuard.STUN_TICKS, "ticks", "STUN_TICKS", "拦停成功眩晕时长（受韧性影响）", REAL);
                own(effects, skill, "crest_gain", "trigger", BridgeGuard.CREST_GAIN, "stack", "CREST_GAIN", "拦停成功直接获得潮峰层数", NONE);
                add(effects, skill, "tip_window", "timing", CenduTideCrests.TIP_WINDOW_TICKS, "ticks",
                        CenduTideCrests.class, "TIP_WINDOW_TICKS", "拦停成功开启必中矛尖窗口（下一次 Q 或普攻全长矛尖免前摇）", "on_intercept", REAL);
                inapplicable(effects, skill, "shield", "heal");
            }
            case SidestepThrust ignored -> {
                own(effects, skill, "sidestep_range", "displacement", SidestepThrust.STEP_RANGE, "blocks", "STEP_RANGE", "侧滑距离", ACTION);
                own(effects, skill, "thrust_range", "range", SidestepThrust.THRUST_RANGE, "blocks", "THRUST_RANGE", "停步后直刺射程", NONE);
                own(effects, skill, "tip_start", "range", SidestepThrust.TIP_START, "blocks", "TIP_START", "矛尖起算距离", NONE);
                own(effects, skill, "tip_crest_gain", "trigger", SidestepThrust.CREST_GAIN, "stack", "CREST_GAIN", "矛尖命中敌方英雄直接叠加潮峰层数", NONE);
                own(effects, skill, "tip_cooldown_refund", "cooldown_refund", SidestepThrust.TIP_COOLDOWN_REFUND, "ratio", "TIP_COOLDOWN_REFUND", "矛尖命中敌方英雄返还自身剩余冷却比例", REAL);
                inapplicable(effects, skill, "control", "shield", "heal");
            }
            case CloseCrossing ignored -> {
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
                own(effects, skill, "windup", "windup", BreakTide.WINDUP_TICKS, "ticks", "WINDUP_TICKS", "蓄势前摇", ACTION);
                own(effects, skill, "dash_range", "displacement", BreakTide.DASH_RANGE, "blocks", "DASH_RANGE", "突进最大距离", ACTION);
                own(effects, skill, "thrust_range", "range", BreakTide.THRUST_RANGE, "blocks", "THRUST_RANGE", "停步后直刺射程", NONE);
                own(effects, skill, "shockwave_range", "range", BreakTide.SHOCKWAVE_RANGE, "blocks", "SHOCKWAVE_RANGE", "满峰【裂潮贯穿冲击波】射程", NONE);
                add(effects, skill, "armor_shred_ratio", "armor_penetration", CenduTideCrests.SHRED_PERCENT, "ratio",
                        CenduTideCrests.class, "SHRED_PERCENT", "满峰冲击波附加目标破甲比例", "on_shockwave_hit", NONE);
                add(effects, skill, "armor_shred_duration", "control_duration", CenduTideCrests.SHRED_TICKS, "ticks",
                        CenduTideCrests.class, "SHRED_TICKS", "满峰破甲持续时长", "on_shockwave_hit", REAL);
                own(effects, skill, "q_cooldown_refund", "cooldown_refund", BreakTide.Q_COOLDOWN_REFUND, "ratio", "Q_COOLDOWN_REFUND", "满峰命中敌方英雄返还 Q 冷却比例", REAL);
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
