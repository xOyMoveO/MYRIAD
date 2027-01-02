package com.myriad.game;

import static com.myriad.game.RosterSnapshot.effect;
import static com.myriad.game.SnapshotJson.field;
import static com.myriad.game.SnapshotJson.gap;
import static com.myriad.game.SnapshotJson.source;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.keheng.BeyondOneSecondSkill;
import com.myriad.character.skills.keheng.ConstantStepSkill;
import com.myriad.character.skills.keheng.DelayedBoundarySkill;
import com.myriad.character.skills.keheng.DelayedNeedleSkill;
import com.myriad.character.skills.keheng.EngravedEchoSkill;
import com.myriad.character.skills.keheng.FinalPenetrationSkill;
import com.myriad.character.skills.keheng.FollowingSecondSkill;
import com.myriad.character.skills.keheng.OffbeatStepSkill;
import com.myriad.character.skills.luoxia.LastSun;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

final class SkillEffects {
    private static final String REAL = "real_tick";
    private static final String ACTION = "action_tick";
    private static final String NONE = "not_timed";
    private static final String FIELD_TARGETS = "在领域内且视线未被遮挡的敌方英雄、普通战场单位及独立敌方弹体，适用免疫检查";

    enum RoleCoverage {
        DEDICATED("dedicated", "专属导出"),
        STANDARD("standard", "共用导出"),
        PENDING("pending", "待补");

        private final String id;
        private final String label;

        RoleCoverage(String id, String label) {
            this.id = id;
            this.label = label;
        }

        String id() {
            return id;
        }

        String label() {
            return label;
        }
    }

    record RoleCoverageEntry(String role, RoleCoverage status) {}

    /**
     * 显式登记全部可玩角色的平衡导出覆盖状态（与 CharacterType.playableValues() 核对）。
     * verify-fast.py 直接解析此表，不再以源码 import 或 switch 提及推定覆盖。
     */
    static final List<RoleCoverageEntry> ROLE_COVERAGE_ENTRIES = List.of(
            new RoleCoverageEntry("yingxiao", RoleCoverage.DEDICATED),
            new RoleCoverageEntry("tianxing", RoleCoverage.DEDICATED),
            new RoleCoverageEntry("fenjue", RoleCoverage.DEDICATED),
            new RoleCoverageEntry("xuanchen", RoleCoverage.DEDICATED),
            new RoleCoverageEntry("sulan", RoleCoverage.DEDICATED),
            new RoleCoverageEntry("lingyuan", RoleCoverage.DEDICATED),
            new RoleCoverageEntry("hanze", RoleCoverage.DEDICATED),
            new RoleCoverageEntry("qingluo", RoleCoverage.DEDICATED),
            new RoleCoverageEntry("chixiao", RoleCoverage.DEDICATED),
            new RoleCoverageEntry("yunsheng", RoleCoverage.DEDICATED),
            new RoleCoverageEntry("shuo", RoleCoverage.DEDICATED),
            new RoleCoverageEntry("keheng", RoleCoverage.STANDARD),
            new RoleCoverageEntry("yike", RoleCoverage.DEDICATED),
            new RoleCoverageEntry("rivet", RoleCoverage.DEDICATED),
            new RoleCoverageEntry("luoxia", RoleCoverage.DEDICATED),
            new RoleCoverageEntry("cendu", RoleCoverage.DEDICATED),
            new RoleCoverageEntry("huzuo", RoleCoverage.DEDICATED),
            new RoleCoverageEntry("qinuo", RoleCoverage.DEDICATED),
            new RoleCoverageEntry("jie", RoleCoverage.DEDICATED),
            new RoleCoverageEntry("yinzhe", RoleCoverage.DEDICATED)
    );

    private static final Map<String, RoleCoverage> ROLE_COVERAGE;

    static {
        var map = new LinkedHashMap<String, RoleCoverage>();
        for (var entry : ROLE_COVERAGE_ENTRIES) {
            if (entry.role() == null || entry.role().isBlank() || entry.status() == null) {
                throw new IllegalStateException("Invalid role coverage entry: " + entry);
            }
            if (map.putIfAbsent(entry.role(), entry.status()) != null) {
                throw new IllegalStateException("Duplicate balance export coverage registration for role: " + entry.role());
            }
        }
        ROLE_COVERAGE = Collections.unmodifiableMap(map);
    }

    private SkillEffects() {}

    static void validateRoleCoverage(CharacterType[] playableRoles) {
        var playableIds = new LinkedHashSet<String>();
        for (var role : playableRoles) {
            String id = role.getId();
            playableIds.add(id);
            if (!ROLE_COVERAGE.containsKey(id)) {
                throw new IllegalStateException(
                        "Playable role '" + id + "' is missing explicit coverage registration in SkillEffects.ROLE_COVERAGE_ENTRIES");
            }
        }
        for (String registered : ROLE_COVERAGE.keySet()) {
            if (!playableIds.contains(registered)) {
                throw new IllegalStateException(
                        "SkillEffects.ROLE_COVERAGE_ENTRIES contains unknown playable role '" + registered + "'");
            }
        }
    }

    static RoleCoverage coverageOf(String role) {
        var coverage = ROLE_COVERAGE.get(role);
        if (coverage == null) {
            throw new IllegalStateException("Unregistered balance export coverage for role: " + role);
        }
        return coverage;
    }

    static String damageCondition(AbilitySkill skill, String id) {
        if (skill.role().equals("tianxing")) return TianxingSkillEffects.damageCondition(skill, id);
        if (skill.role().equals("yike")) return YikeSkillEffects.damageCondition(skill);
        if (skill.role().equals("rivet")) return RivetSkillEffects.damageCondition(skill, id);
        if (skill.role().equals("huzuo") || skill.role().equals("qinuo") || skill.role().equals("jie") || skill.role().equals("yinzhe")) return skill.description();
        if (skill.role().equals("cendu")) return CenduSkillEffects.damageCondition(skill, id);
        if (skill.role().equals("shuo")) return ShuoSkillEffects.damageCondition(skill, id);
        if (skill.role().equals("chixiao")) return ChixiaoSkillEffects.damageCondition(skill, id);
        if (skill.role().equals("lingyuan") || skill.role().equals("hanze")) {
            return SwordFrostSkillEffects.damageCondition(skill, id);
        }
        if (skill.role().equals("xuanchen") || skill.role().equals("yunsheng")) {
            return XuanchenYunshengSkillEffects.damageCondition(skill, id);
        }
        if (skill.role().equals("yingxiao")) return YingxiaoSkillEffects.damageCondition(skill, id);
        if (skill.role().equals("sulan")) return SulanSkillEffects.damageCondition(skill, id);
        if (skill.role().equals("fenjue")) return FenjueSkillEffects.damageCondition(skill, id);
        if (skill.role().equals("qingluo")) return QingluoSkillEffects.damageCondition(skill, id);
        return switch (skill) {
            case DelayedNeedleSkill ignored -> "扇面内无遮挡，先结算伤害再施加缓时";
            case DelayedBoundarySkill ignored -> "锁定目标仍在 8 格内且无遮挡，本体受硬控停止";
            case FollowingSecondSkill ignored -> "目标仍在对应裂缝的可见范围内";
            case BeyondOneSecondSkill ignored -> "释放时命中回溯轨迹附近的敌人，每个目标仅一次，先伤害后缓时";
            case LastSun ignored -> "起手完成后发射，命中首个合法敌方单位；命中霞痕时可继续贯穿";
            default -> "对应伤害段有效命中，需另核对实际命中、触发以及其他乘区";
        };
    }

    static String supportCondition(AbilitySkill skill) {
        if (skill.role().equals("yike")) return YikeSkillEffects.supportCondition(skill);
        if (skill.role().equals("rivet")) return RivetSkillEffects.supportCondition(skill);
        if (skill.role().equals("cendu")) return CenduSkillEffects.supportCondition(skill);
        if (skill.role().equals("shuo")) return ShuoSkillEffects.supportCondition(skill);
        if (skill.role().equals("chixiao")) return ChixiaoSkillEffects.supportCondition(skill);
        if (skill.role().equals("lingyuan") || skill.role().equals("hanze")) {
            return SwordFrostSkillEffects.supportCondition(skill);
        }
        if (skill.role().equals("xuanchen") || skill.role().equals("yunsheng")) {
            return XuanchenYunshengSkillEffects.supportCondition(skill);
        }
        if (skill.role().equals("yingxiao")) return YingxiaoSkillEffects.supportCondition(skill);
        if (skill.role().equals("fenjue")) return FenjueSkillEffects.supportCondition(skill);
        if (skill.role().equals("qingluo")) return QingluoSkillEffects.supportCondition(skill);
        return "对应支援段触发并作用于合法友方，战斗场景需给出目标状态";
    }

    static void add(JsonArray effects, AbilitySkill skill) {
        RoleCoverage coverage = coverageOf(skill.role());
        if (coverage == RoleCoverage.PENDING) {
            documentUnmapped(effects, skill);
            return;
        }
        if (coverage == RoleCoverage.STANDARD) {
            addStandard(effects, skill);
            return;
        }
        switch (skill.role()) {
            case "tianxing" -> TianxingSkillEffects.add(effects, skill);
            case "yike" -> YikeSkillEffects.add(effects, skill);
            case "rivet" -> RivetSkillEffects.add(effects, skill);
            case "huzuo" -> TwinSkillEffects.add(effects,skill);
            case "qinuo" -> QinuoSkillEffects.add(effects, skill);
            case "yinzhe" -> {
                var values = new java.util.TreeMap<String, Object>();
                values.put("cooldown_ticks", skill.definition().cooldowns());
                values.put("mana", java.util.stream.IntStream.rangeClosed(1,skill.maxRank())
                        .mapToDouble(skill::manaCost).toArray());
                values.put("venom_thresholds", new int[]{5,10,15});
                values.put("mother_ticks",120);
                switch(skill.index()) {
                    case 0 -> values.put("strike_interval",4);
                    case 1 -> {
                        values.put("mother_limit", 3);
                        values.put("spread_range", new int[]{5,6,7});
                        values.put("spread_stacks", new int[]{2,3,4});
                        values.put("threshold_cooldown_ticks", 100);
                        values.put("recovery_per_hero", new double[]{.01,.0125,.015,.0175,.02});
                        values.put("recovery_limit", 3);
                        values.put("recovery_radius", 8);
                        values.put("echo_ratio", new double[]{.12,.14,.16,.18,.20});
                        values.put("echo_radius", 7);
                        values.put("echo_cooldown_ticks", 10);
                        values.put("devour_echo_ratio", .30);
                        values.put("devour_echo_stacks", 2);
                        values.put("hive_echo_ticks", 6);
                        values.put("hive_extra_range", 2);
                        values.put("hive_recovery_multiplier", 1.25);
                    }
                    case 2 -> values.put("stacks",new int[]{2,3,3});
                    case 3 -> values.put("range",new int[]{4,7});
                    case 4 -> values.put("distance",new int[]{5,7,3});
                    case 5 -> values.put("shield_ticks",50);
                    case 6 -> {
                        values.put("missing_health",new double[]{.08,.10,.12});
                        add(effects, skill, "detonation_delay", "timing",
                                com.myriad.character.skills.yinzhe.YinzheRework.DEVOUR_DELAY_TICKS,
                                "ticks", "release", "锁定时消耗毒层，受控、净化或脱离视野和范围不取消引爆",
                                "after_cast_commit", ACTION);
                    }
                    case 7 -> values.put("radius",new int[]{7,8,9});
                }
                effects.add(RosterSnapshot.effect(skill,"venom","branch_mechanic",
                        SnapshotJson.field(values,"rule_set",SnapshotJson.source(skill.getClass(),"release"),
                                skill.description(),"逐宿主毒层与施术者蛊化分别结算",REAL)));
            }
            case "jie" -> {
                var values = new java.util.TreeMap<String, Object>();
                values.put("rank_cap", skill.maxRank());
                values.put("mana_cost", skill.manaCost(1));
                values.put("cooldown_ticks", skill.definition().cooldowns());
                switch (skill.index()) {
                    case 0 -> { values.put("kill_refund", .90); values.put("mana_refund", .10); values.put("threshold", .35); }
                    case 1 -> { values.put("radius", 3.5); values.put("duration_ticks", 50); values.put("true_hp_per_second", new double[]{.01,.017,.024,.031,.038}); values.put("pulses", 3); }
                    case 2 -> { values.put("range", 6.5); values.put("pull_to", 3.5); values.put("tip", 1.2); }
                    case 3 -> { values.put("duration_ticks", new int[]{80,110,140,170,200}); values.put("exit_ticks", 8); }
                    case 4 -> { values.put("execute", new double[]{.05,.055,.06,.065,.07,.075,.08}); values.put("distance", 7); }
                    case 5 -> { values.put("duration_ticks", 100); values.put("wave_range", 11); values.put("wave_width", 2.8); }
                    case 6 -> { values.put("isolation_ticks", new int[]{80,100,120}); values.put("radius",10); }
                    case 7 -> { values.put("reach", 9); values.put("pull",4); values.put("strike_width",3); }
                    default -> throw new IllegalArgumentException(skill.getId());
                }
                effects.add(RosterSnapshot.effect(skill,"rift","branch_mechanic",
                        SnapshotJson.field(values,"rule_set",SnapshotJson.source(skill.getClass(),"release"),
                                skill.description(),"技能命中与分支条件分别结算",REAL)));
            }
            case "cendu" -> CenduSkillEffects.add(effects, skill);
            case "shuo" -> ShuoSkillEffects.add(effects, skill);
            case "chixiao" -> ChixiaoSkillEffects.add(effects, skill);
            case "lingyuan", "hanze" -> SwordFrostSkillEffects.add(effects, skill);
            case "xuanchen", "yunsheng" -> XuanchenYunshengSkillEffects.add(effects, skill);
            case "yingxiao" -> YingxiaoSkillEffects.add(effects, skill);
            case "sulan" -> SulanSkillEffects.add(effects, skill);
            case "fenjue" -> FenjueSkillEffects.add(effects, skill);
            case "qingluo" -> QingluoSkillEffects.add(effects, skill);
            case "luoxia" -> {
                addStandard(effects, skill);
                LuoxiaSkillEffects.add(effects, skill);
            }
            default -> throw new IllegalStateException(
                    "Role '" + skill.role() + "' is registered as DEDICATED in SkillEffects.ROLE_COVERAGE_ENTRIES without a dedicated handler");
        }
    }

    private static void addStandard(JsonArray effects, AbilitySkill skill) {
        switch (skill) {
            case EngravedEchoSkill ignored -> {
                add(effects,skill,"echo_ratio","trigger",rankValues(skill,EngravedEchoSkill::ratio),"ratio","ratio","Q 和 E 重新判定伤害","on_echo",NONE);
                add(effects,skill,"echo_delay","timing",12,"ticks","repeat","原施法位置","after_release",REAL);
            }
            case ConstantStepSkill ignored -> {
                add(effects,skill,"vanish","timing",7,"ticks","evade","规避致命伤害","on_lethal",REAL);
                add(effects,skill,"qwe_cooldown_reset","trigger",1,"ratio","evade","刷新已学 Q、W 和所选 E，瞬隙补满两层","on_lethal",REAL);
            }
            case DelayedNeedleSkill ignored -> {
                add(effects,skill,"release_windup","windup",DelayedNeedleSkill.WINDUP_TICKS,"ticks","WINDUP_TICKS","可移动","after_cast_commit",ACTION);
                add(effects,skill,"sector_range","range",DelayedNeedleSkill.RANGE,"blocks","RANGE","前方 100° 扇面","on_release",NONE);
                add(effects,skill,"target_action_rate","action_slow",rankValues(skill,DelayedNeedleSkill::actionRate),"ratio","actionRate","先伤害后减速","on_hit",ACTION);
                add(effects,skill,"target_action_slow_duration","control_duration",30,"ticks","sweep","独立采样敌人及现有敌弹","on_hit",REAL);
                add(effects,skill,"flight_rate","projectile_slow",.3,"ratio","sweep","已有敌弹","on_hit",ACTION);
            }
            case OffbeatStepSkill ignored -> {
                add(effects,skill,"dash_range","displacement",OffbeatStepSkill.DASH_RANGE,"blocks","DASH_RANGE","合法落点","on_release",NONE);
                add(effects,skill,"charges","trigger",2,"stack","recharge","顺序恢复","after_cast_commit",REAL);
                add(effects,skill,"blink_interval","timing",8,"ticks","release","两次施法间隔","on_release",REAL);
            }
            case DelayedBoundarySkill ignored -> {
                add(effects,skill,"lock_range","range",DelayedBoundarySkill.RANGE,"blocks","RANGE","单体","on_release",NONE);
                add(effects,skill,"cut_ticks","timing",List.of(0,2,4,6,8,15),"ticks","sequence","前五击后停顿","after_release",ACTION);
            }
            case FollowingSecondSkill ignored -> {
                add(effects,skill,"target_range","range",FollowingSecondSkill.RANGE,"blocks","RANGE","地面选点","on_release",NONE);
                add(effects,skill,"rift_ticks","timing",List.of(8,12,16),"ticks","place","固定交叉裂缝","after_release",REAL);
            }
            case BeyondOneSecondSkill ignored -> {
                add(effects,skill,"net_loss_recovery","heal_ratio",rankValues(skill,r->BeyondOneSecondSkill.restore(1,0,r)),"ratio","restore","过去 60 刻净损失","on_return",REAL);
                add(effects,skill,"trail_radius","range",BeyondOneSecondSkill.TRAIL_RADIUS,"blocks","TRAIL_RADIUS","沿过去 60 刻的轨迹判定","on_release",NONE);
                add(effects,skill,"target_action_rate","action_slow",BeyondOneSecondSkill.ACTION_RATE,"ratio","ACTION_RATE","轨迹命中后缓时","on_hit",ACTION);
                add(effects,skill,"target_action_slow_duration","control_duration",BeyondOneSecondSkill.SLOW_TICKS,"ticks","SLOW_TICKS","每目标一次","on_hit",REAL);
            }
            case FinalPenetrationSkill ignored -> {
                add(effects,skill,"release_windup","windup",8,"ticks","release","受控打断","after_cast_commit",ACTION);
                add(effects,skill,"field_duration","control_duration",40,"ticks","release","延迟本人伤害","on_release",REAL);
                add(effects,skill,"field_radius","range",7,"blocks","release",FIELD_TARGETS,"on_release",NONE);
                add(effects,skill,"field_actor_rate","action_slow",.05,"ratio","release",FIELD_TARGETS,"inside_field",ACTION);
            }
            case LastSun ignored -> markDamageOnly(effects, skill, "重箭命中造成伤害，霞痕触发贯穿与已损生命伤害");
            default -> documentUnmapped(effects, skill);
        }
    }

    private static void documentUnmapped(JsonArray effects, AbilitySkill skill) {
        if (skill.damageFormulas().isEmpty()) {
            missing(effects, skill, "damage", "hp_before_mitigation", "未接入伤害段或条件增伤；不可据此判定该技能无伤害");
        } else {
            missing(effects, skill, "damage_sequence", "event", "公式可单独估值；形态、伤害段能否相加及实际命中节拍需用场景与引擎读数确认");
        }
        var supportTypes = skill.supportAmounts().stream().map(support -> support.effect().id()).toList();
        if (!supportTypes.contains("heal")) {
            missing(effects, skill, "heal", "hp", "无已接入的治疗声明；尚未确认动态或间接治疗是否适用");
        }
        if (!supportTypes.contains("shield")) {
            missing(effects, skill, "shield", "hp", "无已接入的护盾声明；尚未确认动态或间接护盾是否适用");
        }
        if (!supportTypes.isEmpty()) {
            missing(effects, skill, "support_conditions", "event", "名义盾疗量已接入；触发、时长及有效盾疗还需事件与目标状态");
        }
        missing(effects, skill, "control", "effect", "独立持续、目标筛选、韧性、位移或形态依赖等控制输入待逐项接入");
        missing(effects, skill, "geometry", "blocks", "服务端距离／地形／碰撞尚未导出成可复算的效果条件");
    }

    private static void markDamageOnly(JsonArray effects, AbilitySkill skill, String reason) {
        for (String type : List.of("heal", "shield", "control")) inapplicable(effects, skill, type, reason);
    }

    private static void fieldEffects(JsonArray effects, AbilitySkill skill, double range, double radius, int warning) {
        add(effects, skill, "target_range", "range", range, "blocks", "RANGE", "合法地面选点", "on_cast_request", NONE);
        add(effects, skill, "field_radius", "range", radius, "blocks", "RADIUS", FIELD_TARGETS, "on_field_open", NONE);
        add(effects, skill, "field_warning", "timing", warning, "ticks", "WARNING_TICKS",
                "成功设下地面预警后由场地独立推进", "on_cast_commit", REAL);
    }

    static <T> List<T> rankValues(AbilitySkill skill, IntFunction<T> values) {
        return IntStream.rangeClosed(1, skill.maxRank()).mapToObj(values).toList();
    }

    private static void add(JsonArray effects, AbilitySkill skill, String id, String type, Object value,
            String unit, String member, String condition, String timing, String clock) {
        add(effects, skill, id, type, field(value, unit, source(skill.getClass(), member), condition, timing, clock));
    }

    private static void add(JsonArray effects, AbilitySkill skill, String id, String type, JsonObject value) {
        effects.add(effect(skill, id, type, value));
    }

    private static void inapplicable(JsonArray effects, AbilitySkill skill, String type, String reason) {
        add(effects, skill, type, type, gap("not_applicable", "none", source(skill.getClass(), "release"),
                "该技能自身", "on_effect", NONE, reason));
    }

    private static void missing(JsonArray effects, AbilitySkill skill, String type, String unit, String reason) {
        add(effects, skill, type, type, gap("missing_input", unit, source(skill.getClass(), "release"),
                "对应技能与场景", "on_effect", NONE, reason));
    }
}
