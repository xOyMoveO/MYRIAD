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
import com.myriad.character.skills.keheng.KehengTimeFields;
import com.myriad.character.skills.keheng.OffbeatStepSkill;
import com.myriad.character.skills.keheng.TimeTheft;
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
            case EngravedEchoSkill ignored -> "通过窃时（命中受缓时英雄或W擦过被缓时敌弹）在窗口内叠满 3 层时痕引爆魔法伤害，并获 2 秒 15% 加速";
            case DelayedNeedleSkill ignored -> "起手完成，针体首次有效接触合法敌人；穿过己方缓时域触发校准加速增程，命中域内敌人延长缓时并窃时";
            case DelayedBoundarySkill ignored -> "地面预警完成，开阵时伤害域内敌人并为敌方英雄叠加 1 层时痕";
            case FollowingSecondSkill ignored -> "随行领域自然结束时按时痕层数增伤(+15%/层)并震碎域内悬停敌弹转护盾(上限3枚)，不能提前关闭或被硬控打断";
            case BeyondOneSecondSkill ignored -> "目标在本次脉冲结算时仍在穹层内(每2跳叠1层时痕)，自然结束湮灭悬停敌弹追加爆伤(上限4枚)";
            case FinalPenetrationSkill ignored -> "蓄势完成斩出通道主伤，斩爆通道内悬停敌弹(+15%/枚上限4枚+2.5格溅射)并消耗受缓时英雄全部时痕追加处决伤害";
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
        return switch (skill) {
            case ConstantStepSkill ignored -> "选择恒步分支，进入自己领域的瞬间且内置冷却已结束";
            case OffbeatStepSkill ignored -> "错拍步合法施放后给自身加盾";
            default -> "对应支援段触发并作用于合法友方，战斗场景需给出目标状态";
        };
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
                    case 1 -> values.put("mother_limit",3);
                    case 2 -> values.put("stacks",new int[]{2,3,3});
                    case 3 -> values.put("range",new int[]{4,7});
                    case 4 -> values.put("distance",new int[]{5,7,3});
                    case 5 -> values.put("shield_ticks",50);
                    case 6 -> values.put("missing_health",new double[]{.08,.10,.12});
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
                add(effects, skill, "marks_to_trigger", "trigger", EngravedEchoSkill.TRIGGER_STACKS,
                        "stack", "TRIGGER_STACKS", "窃时错拍对同一敌方英雄叠层，命中被缓时蓄势/引导/位移直接叠2层，W擦弹下次+1层", "on_effective_hit", NONE);
                add(effects, skill, "mark_window", "timing", EngravedEchoSkill.WINDOW_TICKS,
                        "ticks", "WINDOW_TICKS", "每次叠加时痕刷新 5 秒窗口", "on_mark_refresh", REAL);
                inapplicable(effects, skill, "control", "依赖既有缓时状态触发窃时并附带自身 2 秒加速");
                inapplicable(effects, skill, "heal", "该被动无治疗");
                inapplicable(effects, skill, "shield", "该被动无护盾");
            }
            case ConstantStepSkill ignored -> {
                add(effects, skill, "internal_cooldown", "timing", ConstantStepSkill.COOLDOWN_TICKS,
                        "ticks", "COOLDOWN_TICKS", "自己领域入场时护盾触发", "on_shield_grant", REAL);
                add(effects, skill, "sustain_cooldown", "timing", ConstantStepSkill.SUSTAIN_COOLDOWN_TICKS,
                        "ticks", "SUSTAIN_COOLDOWN_TICKS", "域内触发窃时续盾 40% 并回 25 蓝", "on_time_theft", REAL);
                add(effects, skill, "shield_duration", "shield_duration", ConstantStepSkill.SHIELD_TICKS,
                        "ticks", "SHIELD_TICKS", "自身护盾", "on_shield_grant", REAL);
                inapplicable(effects, skill, "control", "入场只给自身护盾，控制来自领域本身所归属技能");
                inapplicable(effects, skill, "damage", "该被动无伤害");
                inapplicable(effects, skill, "heal", "该被动无治疗");
            }
            case DelayedNeedleSkill ignored -> {
                add(effects, skill, "release_windup", "windup", DelayedNeedleSkill.WINDUP_TICKS, "ticks",
                        "WINDUP_TICKS", "已扣蓝开始冷却，延迟出针", "after_cast_commit", ACTION);
                add(effects, skill, "needle_range", "range", DelayedNeedleSkill.RANGE, "blocks",
                        "RANGE", "撞击首个合法敌方单位或地形可提前截断", "on_projectile_launch", NONE);
                add(effects, skill, "calibrated_range", "range", DelayedNeedleSkill.CALIBRATED_RANGE, "blocks",
                        "CALIBRATED_RANGE", "穿过己方缓时域触发时差校准(+25%弹速)", "on_field_calibration", NONE);
                add(effects, skill, "target_action_rate", "action_slow", rankValues(skill, DelayedNeedleSkill::actionRate),
                        "ratio", "actionRate", "命中后实际造成生命或盾损失，且目标可受缓时", "on_effective_hit", ACTION);
                add(effects, skill, "target_action_slow_duration", "control_duration", field(KehengTimeFields.NEEDLE_TICKS,
                        "ticks", source(KehengTimeFields.class, "NEEDLE_TICKS"),
                        "有效命中且目标可受缓时，基础时长取韧性折减前", "on_effective_hit", REAL));
                add(effects, skill, "field_extend", "control_duration", DelayedNeedleSkill.FIELD_EXTEND_TICKS, "ticks",
                        "FIELD_EXTEND_TICKS", "命中己方缓时域内目标额外延长迟针缓时并触发 1 次窃时", "on_effective_hit", REAL);
                inapplicable(effects, skill, "heal", "迟针无治疗");
                inapplicable(effects, skill, "shield", "迟针无护盾");
            }
            case OffbeatStepSkill ignored -> {
                add(effects, skill, "field_actor_and_flight_rate", "action_slow", OffbeatStepSkill.FIELD_RATE,
                        "ratio", "FIELD_RATE", FIELD_TARGETS, "inside_field", ACTION);
                add(effects, skill, "field_duration", "control_duration", OffbeatStepSkill.FIELD_TICKS,
                        "ticks", "FIELD_TICKS", "领域自起脚点展开", "on_cast_commit", REAL);
                add(effects, skill, "field_radius", "range", OffbeatStepSkill.FIELD_RADIUS,
                        "blocks", "FIELD_RADIUS", FIELD_TARGETS, "on_cast_commit", NONE);
                add(effects, skill, "dash_range", "displacement", OffbeatStepSkill.DASH_RANGE,
                        "blocks", "DASH_RANGE", "未被禁锢，采用移动输入否则朝向；地形可截断", "on_cast_commit", NONE);
                add(effects, skill, "dash_duration", "displacement_duration", OffbeatStepSkill.DASH_TICKS,
                        "ticks", "DASH_TICKS", "未被禁锢且未被障碍阻止", "on_cast_commit", ACTION);
                add(effects, skill, "graze_radius", "range", OffbeatStepSkill.GRAZE_RADIUS,
                        "blocks", "GRAZE_RADIUS", "冲刺路径擦过被己方缓时的敌方独立弹体(每弹1次)触发窃时并重置普攻后摇", "during_dash", NONE);
                add(effects, skill, "shield_duration", "shield_duration", OffbeatStepSkill.SHIELD_TICKS,
                        "ticks", "SHIELD_TICKS", "合法施放给自身盾", "on_shield_grant", REAL);
                inapplicable(effects, skill, "damage", "位移、原地缓时和自身护盾本身无伤害");
                inapplicable(effects, skill, "heal", "错拍步无治疗");
            }
            case DelayedBoundarySkill ignored -> {
                fieldEffects(effects, skill, DelayedBoundarySkill.RANGE, DelayedBoundarySkill.RADIUS,
                        DelayedBoundarySkill.WARNING_TICKS);
                add(effects, skill, "field_duration", "control_duration", rankValues(skill, DelayedBoundarySkill::durationTicks),
                        "ticks", "durationTicks", "领域从预警结束展开至到期", "on_field_open", REAL);
                add(effects, skill, "field_actor_and_flight_rate", "action_slow", rankValues(skill, DelayedBoundarySkill::actionRate),
                        "ratio", "actionRate", FIELD_TARGETS, "inside_field", ACTION);
                inapplicable(effects, skill, "heal", "迟界无治疗");
                inapplicable(effects, skill, "shield", "迟界无护盾");
            }
            case FollowingSecondSkill ignored -> {
                add(effects, skill, "field_duration", "control_duration", rankValues(skill, FollowingSecondSkill::durationTicks),
                        "ticks", "durationTicks", "不提前取消且未被打断的最长持续", "on_field_open", REAL);
                add(effects, skill, "field_actor_and_flight_rate", "action_slow", rankValues(skill, FollowingSecondSkill::actionRate),
                        "ratio", "actionRate", FIELD_TARGETS, "inside_field", ACTION);
                add(effects, skill, "release_windup", "windup", FollowingSecondSkill.WINDUP_TICKS,
                        "ticks", "WINDUP_TICKS", "扣蓝并开始冷却后才进入展开起手", "after_cast_commit", ACTION);
                add(effects, skill, "field_radius", "range", field(KehengTimeFields.FOLLOW_RADIUS, "blocks",
                        source(KehengTimeFields.class, "FOLLOW_RADIUS"), "领域随自身移动", "inside_field", NONE));
                add(effects, skill, "shatter_shield_cap", "trigger", field(KehengTimeFields.FOLLOW_SHIELD_CAP, "stack",
                        source(KehengTimeFields.class, "FOLLOW_SHIELD_CAP"), "自然结束震碎敌弹每枚转20护盾，持续2.5秒", "on_natural_end", REAL));
                inapplicable(effects, skill, "heal", "随行秒域无治疗");
            }
            case BeyondOneSecondSkill ignored -> {
                fieldEffects(effects, skill, BeyondOneSecondSkill.RANGE, BeyondOneSecondSkill.RADIUS,
                        BeyondOneSecondSkill.WARNING_TICKS);
                add(effects, skill, "field_duration", "control_duration", BeyondOneSecondSkill.DURATION_TICKS,
                        "ticks", "DURATION_TICKS", "领域从预警结束展开至到期", "on_field_open", REAL);
                add(effects, skill, "field_actor_rate", "action_slow", rankValues(skill, BeyondOneSecondSkill::actionRate),
                        "ratio", "actionRate", FIELD_TARGETS + "中的单位", "inside_field", ACTION);
                add(effects, skill, "field_flight_rate", "projectile_slow", rankValues(skill, BeyondOneSecondSkill::flightRate),
                        "ratio", "flightRate", FIELD_TARGETS + "中的弹体", "inside_field", ACTION);
                add(effects, skill, "damage_interval", "timing", field(KehengTimeFields.FIELD_PULSE_TICKS,
                        "ticks", source(KehengTimeFields.class, "FIELD_PULSE_TICKS"),
                        "开启后首轮间隔至到期时最后一跳", "on_field_open", REAL));
                add(effects, skill, "shatter_cap", "trigger", BeyondOneSecondSkill.SHATTER_CAP,
                        "stack", "SHATTER_CAP", "穹层自然结束原地湮灭悬停敌弹追加时爆", "on_natural_end", NONE);
                inapplicable(effects, skill, "heal", "一秒之外无治疗");
                inapplicable(effects, skill, "shield", "一秒之外无护盾");
            }
            case FinalPenetrationSkill ignored -> {
                add(effects, skill, "shatter_cap", "trigger", FinalPenetrationSkill.SHATTER_CAP,
                        "stack", "SHATTER_CAP", "斩爆通道内悬停敌弹，每枚主伤+15%并在原位溅射", "on_windup_finish", NONE);
                add(effects, skill, "splash_radius", "range", FinalPenetrationSkill.SPLASH_RADIUS,
                        "blocks", "SPLASH_RADIUS", "每个被斩爆悬停敌弹原位溅射半径", "on_windup_finish", NONE);
                inapplicable(effects, skill, "heal", "终刻贯穿无治疗");
                inapplicable(effects, skill, "shield", "终刻贯穿无护盾");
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
