package com.myriad.game;

import static com.myriad.game.SnapshotJson.field;
import static com.myriad.game.SnapshotJson.source;

import com.google.gson.JsonArray;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.fenjue.rework.BurningLastStandSkill;
import com.myriad.character.skills.fenjue.rework.EmberBurnSkill;
import com.myriad.character.skills.fenjue.rework.FlameArmorSkill;
import com.myriad.character.skills.fenjue.rework.FlameBurstSkill;
import com.myriad.character.skills.fenjue.rework.FlameSlashAim;
import com.myriad.character.skills.fenjue.rework.FlameSlashSkill;
import com.myriad.character.skills.fenjue.rework.FlameStepSkill;
import com.myriad.character.skills.fenjue.rework.FlameTrails;
import com.myriad.character.skills.fenjue.rework.FurnaceHeat;
import com.myriad.character.skills.fenjue.rework.HeavenFireSeaSkill;
import com.myriad.character.skills.fenjue.rework.LavaCageSkill;
import java.util.stream.IntStream;

final class FenjueSkillEffects {
    private static final String REAL = "real_tick";
    private static final String ACTION = "action_tick";
    private static final String NONE = "not_timed";

    private FenjueSkillEffects() {}

    static String damageCondition(AbilitySkill skill, String id) {
        return switch (skill) {
            case EmberBurnSkill ignored -> "红刃态（50-99/锁温75）或过热态下主动技能直接命中施加或刷新 3 秒真伤余烬灼烧，再次命中不重置跳频";
            case BurningLastStandSkill ignored -> id.equals("segment.splash")
                    ? "过热熔断期间普攻熔岩重劈的顺劈半径扩大至 3.2 格并追加额外物理伤害"
                    : "每拥有 20 点炉温（满 100 温最高 5 档），普攻命中敌方英雄附加一段物理灼伤";
            case FlameSlashSkill ignored -> switch (id) {
                case "segment.chain" -> "红刃态（≥50）施放时，双斩后自动追加第 3 道 10 格炽炎裂地波并减速 25%";
                case "segment.splash" -> "烈焰斩或裂地波扫过己方 W 流焰/熔岩焦径时瞬间导火引爆并消耗该路径";
                default -> "两个锁定起手视角的实际扇形分别扫掠，逐段按碰撞与遮挡核验";
            };
            case FlameStepSkill ignored -> id.equals("segment.pulse")
                    ? "突进轨迹上留下持续 3 秒的真实流焰路径（红刃态升级为熔岩焦径，灼伤 +50%、减速 30%）"
                    : "沿突进实际路径敌人各一次（红刃态终点追加 3 格火环），被墙挡住不能命中墙后目标";
            case LavaCageSkill ignored -> id.equals("segment.entry")
                    ? "敌方英雄首次跨入或跨出火环外缘（3.0-4.3 格）触发边缘烫伤并禁锢（红刃态禁锢延长并爆开 2.5 格 35% 熔裂）"
                    : "预警后每个间隔检测仍留在固定火环内的合法敌人，按间接物理伤害结算";
            case FlameBurstSkill ignored -> "可移动蓄力完成时引爆冲击波；常温产热 +30，红刃态主动泄压清零按每 10 炉温 +6% 增伤（封顶 +54%）并扩至 7 格与内圈减速";
            case HeavenFireSeaSkill ignored -> id.equals("segment.landing")
                    ? "成功落地造成直接物理伤害并引爆范围内流焰路径；红刃泄压 +25% 扩至 6 格并减速，过热泄压 +45% 扩至 6 格并眩晕 0.6 秒"
                    : "落地后火海在固定点逐跳核验当前仍在圈内的合法目标，按间接物理伤害结算";
            case FlameArmorSkill ignored -> "自身赤焰护盾同源效果仍在时，周围 3.5 格合法敌人每间隔结算一次火环并减速 20%";
            default -> throw new IllegalArgumentException(skill.getId());
        };
    }

    static String supportCondition(AbilitySkill skill) {
        if (!(skill instanceof FlameArmorSkill)) throw new IllegalArgumentException(skill.getId());
        return "0 蓝耗施放授予自身额外物攻护盾；常温推升至 50 炉温，红刃或过热态解除过热、护盾 +30% 并锁温 75 持续 5 秒";
    }

    static void add(JsonArray effects, AbilitySkill skill) {
        switch (skill) {
            case EmberBurnSkill ignored -> {
                add(effects, skill, "burn_duration", "timing", EmberBurnSkill.BURN_TICKS,
                        "ticks", "BURN_TICKS", "红刃/过热直接技能命中刷新截止刻", REAL);
                add(effects, skill, "pulse_interval", "timing", EmberBurnSkill.PULSE_TICKS,
                        "ticks", "PULSE_TICKS", "再次命中延长时长但保留原跳频", REAL);
                add(effects, skill, "heal_lost_hp_rate", "heal_ratio",
                        IntStream.rangeClosed(1, skill.maxRank()).mapToObj(EmberBurnSkill::healLostHpRate).toList(),
                        "ratio", "healLostHpRate", "红刃命中已带余烬英雄或主动泄压时回复已损生命比例", NONE);
                add(effects, skill, "heal_internal_cooldown", "timing", EmberBurnSkill.HEAL_COOLDOWN_TICKS,
                        "ticks", "HEAL_COOLDOWN_TICKS", "回复触发的内置冷却", REAL);
                addFurnaceHeatShared(effects, skill);
            }
            case BurningLastStandSkill ignored -> {
                add(effects, skill, "heat_step", "threshold", BurningLastStandSkill.HEAT_STEP,
                        "heat", "HEAT_STEP", "每满该炉温提升 1 档普攻灼伤（最高 5 档）", NONE);
                add(effects, skill, "max_tiers", "count", BurningLastStandSkill.MAX_TIERS,
                        "tiers", "MAX_TIERS", "炉温普攻灼伤最高档数", NONE);
                add(effects, skill, "overheat_haste_rate", "movement_haste", BurningLastStandSkill.OVERHEAT_HASTE_RATE,
                        "ratio", "OVERHEAT_HASTE_RATE", "过热熔断期间自身移速加成", NONE);
                add(effects, skill, "overheat_damage_taken", "damage_taken_multiplier", BurningLastStandSkill.OVERHEAT_DAMAGE_TAKEN,
                        "ratio", "OVERHEAT_DAMAGE_TAKEN", "过热熔断期间受到非真实伤害倍率（15% 减伤）", NONE);
                add(effects, skill, "overheat_cleave_radius", "range", BurningLastStandSkill.OVERHEAT_CLEAVE_RADIUS,
                        "blocks", "OVERHEAT_CLEAVE_RADIUS", "过热熔断期间熔岩重劈扩大后的顺劈半径", NONE);
            }
            case FlameSlashSkill ignored -> {
                add(effects, skill, "heat_gain", "resource_gain", FlameSlashSkill.HEAT_GAIN,
                        "heat", "HEAT_GAIN", "先判定红刃态再产热，达 100 进入过热熔断", NONE);
                add(effects, skill, "first_cut", "timing", FlameSlashAim.hitTick(0),
                        "ticks", "release", "首段刀面扫掠", ACTION);
                add(effects, skill, "second_cut", "timing", FlameSlashAim.hitTick(1),
                        "ticks", "release", "第二段刀面扫掠", ACTION);
                add(effects, skill, "wave_hit_tick", "timing", FlameSlashSkill.WAVE_HIT_TICK,
                        "ticks", "WAVE_HIT_TICK", "红刃态第 3 道裂地波结算时点", ACTION);
                add(effects, skill, "wave_range", "range", FlameSlashSkill.WAVE_RANGE,
                        "blocks", "WAVE_RANGE", "红刃态炽炎裂地波贯穿长度（遇墙截断）", NONE);
                add(effects, skill, "wave_slow_rate", "movement_slow", FlameSlashSkill.WAVE_SLOW_RATE,
                        "ratio", "WAVE_SLOW_RATE", "红刃态炽炎裂地波命中减速", NONE);
                add(effects, skill, "wave_slow_duration", "control_duration", FlameSlashSkill.WAVE_SLOW_TICKS,
                        "ticks", "WAVE_SLOW_TICKS", "红刃态炽炎裂地波减速时长", REAL);
            }
            case FlameStepSkill ignored -> {
                add(effects, skill, "heat_gain", "resource_gain", FlameStepSkill.HEAT_GAIN,
                        "heat", "HEAT_GAIN", "先判定红刃态再产热，达 100 进入过热熔断", NONE);
                add(effects, skill, "dash_range", "displacement", FlameStepSkill.DISTANCE,
                        "blocks", "DISTANCE", "开阔地的名义速度与位移", ACTION);
                add(effects, skill, "dash_duration", "timing", FlameStepSkill.DASH_TICKS,
                        "ticks", "DASH_TICKS", "开阔地不受缓时的名义位移时长", ACTION);
                add(effects, skill, "path_radius", "range", FlameStepSkill.PATH_RADIUS,
                        "blocks", "PATH_RADIUS", "共享扫掠另含实体尺寸", NONE);
                add(effects, skill, "red_finish_radius", "range", FlameStepSkill.RED_FINISH_RADIUS,
                        "blocks", "RED_FINISH_RADIUS", "红刃态终点火环半径", NONE);
                add(effects, skill, "red_haste_rate", "movement_haste", FlameStepSkill.RED_HASTE_RATE,
                        "ratio", "RED_HASTE_RATE", "红刃态命中敌方英雄移速加成", NONE);
                add(effects, skill, "red_haste_duration", "timing", FlameStepSkill.RED_HASTE_TICKS,
                        "ticks", "RED_HASTE_TICKS", "红刃态移速加成时长", REAL);
                effects.add(RosterSnapshot.effect(skill, "trail_duration", "timing",
                        field(FlameTrails.DURATION_TICKS, "ticks", source(FlameTrails.class, "DURATION_TICKS"),
                                "流焰路径 / 熔岩焦径真实持续时长", "on_effect", REAL)));
                effects.add(RosterSnapshot.effect(skill, "trail_half_width", "range",
                        field(FlameTrails.HALF_WIDTH, "blocks", source(FlameTrails.class, "HALF_WIDTH"),
                                "流焰路径半宽", "on_effect", NONE)));
                effects.add(RosterSnapshot.effect(skill, "trail_slow_rate", "movement_slow",
                        field(FlameTrails.NORMAL_SLOW_RATE, "ratio", source(FlameTrails.class, "NORMAL_SLOW_RATE"),
                                "常态流焰路径减速", "on_effect", NONE)));
                effects.add(RosterSnapshot.effect(skill, "magma_slow_rate", "movement_slow",
                        field(FlameTrails.MAGMA_SLOW_RATE, "ratio", source(FlameTrails.class, "MAGMA_SLOW_RATE"),
                                "红刃熔岩焦径减速", "on_effect", NONE)));
                effects.add(RosterSnapshot.effect(skill, "magma_damage_multiplier", "damage_multiplier",
                        field(FlameTrails.MAGMA_DAMAGE_MULTIPLIER, "ratio", source(FlameTrails.class, "MAGMA_DAMAGE_MULTIPLIER"),
                                "红刃熔岩焦径灼伤倍率", "on_effect", NONE)));
            }
            case LavaCageSkill ignored -> {
                add(effects, skill, "heat_gain", "resource_gain", LavaCageSkill.HEAT_GAIN,
                        "heat", "HEAT_GAIN", "先判定红刃态再产热，达 100 进入过热熔断", NONE);
                add(effects, skill, "range", "range", LavaCageSkill.RANGE,
                        "blocks", "RANGE", "必须通过合法地面选点", NONE);
                add(effects, skill, "radius", "range", LavaCageSkill.RADIUS,
                        "blocks", "RADIUS", "从固定选点算，遮挡由实际结算核验", NONE);
                add(effects, skill, "warning", "timing", LavaCageSkill.WARNING_TICKS,
                        "ticks", "WARNING_TICKS", "确认施法后预警", REAL);
                add(effects, skill, "field_duration", "timing", LavaCageSkill.FIELD_TICKS,
                        "ticks", "FIELD_TICKS", "从预警结束算，含最后一跳", REAL);
                add(effects, skill, "pulse_interval", "timing", LavaCageSkill.PULSE_TICKS,
                        "ticks", "PULSE_TICKS", "预警结束后的首个完整间隔才有伤害", REAL);
                add(effects, skill, "refresh_interval", "timing", LavaCageSkill.REFRESH_TICKS,
                        "ticks", "REFRESH_TICKS", "圈内每隔该时长刷新减速", REAL);
                add(effects, skill, "slow_rate", "movement_slow", LavaCageSkill.SLOW_RATE,
                        "ratio", "SLOW_RATE", "留在圈内", NONE);
                add(effects, skill, "slow_duration", "control_duration", LavaCageSkill.SLOW_TICKS,
                        "ticks", "SLOW_TICKS", "单次刷新时长", REAL);
                add(effects, skill, "rim_root_duration", "control_duration", LavaCageSkill.ROOT_TICKS,
                        "ticks", "ROOT_TICKS", "常态首次跨环禁锢时长", REAL);
                add(effects, skill, "red_rim_root_duration", "control_duration", LavaCageSkill.RED_ROOT_TICKS,
                        "ticks", "RED_ROOT_TICKS", "红刃态首次跨环禁锢时长", REAL);
                add(effects, skill, "red_rim_burst_radius", "range", LavaCageSkill.RED_RIM_BURST_RADIUS,
                        "blocks", "RED_RIM_BURST_RADIUS", "红刃态跨环熔裂范围半径", NONE);
                add(effects, skill, "red_rim_burst_scale", "damage_multiplier", LavaCageSkill.RED_RIM_BURST_SCALE,
                        "ratio", "RED_RIM_BURST_SCALE", "红刃态跨环熔裂相对边缘烫伤的追加倍率", NONE);
            }
            case FlameBurstSkill ignored -> {
                add(effects, skill, "radius", "range", FlameBurstSkill.RADIUS,
                        "blocks", "RADIUS", "常温爆发半径", NONE);
                add(effects, skill, "red_radius", "range", FlameBurstSkill.RED_RADIUS,
                        "blocks", "RED_RADIUS", "红刃态主动泄压扩大后的爆发半径", NONE);
                add(effects, skill, "inner_slow_radius", "range", FlameBurstSkill.INNER_SLOW_RADIUS,
                        "blocks", "INNER_SLOW_RADIUS", "红刃态内圈减速半径", NONE);
                add(effects, skill, "windup", "windup", FlameBurstSkill.WINDUP_TICKS,
                        "ticks", "WINDUP_TICKS", "提交后的可移动起手", ACTION);
                add(effects, skill, "charge_move_rate", "movement_multiplier", FlameBurstSkill.WINDUP_MOVE_RATE,
                        "ratio", "WINDUP_MOVE_RATE", "起手期间可转向和低速走路", NONE);
                add(effects, skill, "heat_gain_normal", "resource_gain", FlameBurstSkill.HEAT_GAIN_NORMAL,
                        "heat", "HEAT_GAIN_NORMAL", "常温施放完成后的产热量", NONE);
                add(effects, skill, "vent_bonus_per_10_heat", "damage_multiplier", FlameBurstSkill.VENT_BONUS_PER_STEP,
                        "ratio", "VENT_BONUS_PER_STEP", "红刃态每排空 10 点炉温获得的额外增伤", NONE);
                add(effects, skill, "vent_max_bonus", "damage_multiplier", FlameBurstSkill.VENT_MAX_BONUS,
                        "ratio", "VENT_MAX_BONUS", "红刃态主动泄压增伤封顶", NONE);
                add(effects, skill, "inner_slow_rate", "movement_slow", FlameBurstSkill.INNER_SLOW_RATE,
                        "ratio", "INNER_SLOW_RATE", "红刃态内圈减速倍率", NONE);
                add(effects, skill, "inner_slow_duration", "control_duration", FlameBurstSkill.INNER_SLOW_TICKS,
                        "ticks", "INNER_SLOW_TICKS", "红刃态内圈减速时长", REAL);
            }
            case HeavenFireSeaSkill ignored -> {
                add(effects, skill, "range", "range", HeavenFireSeaSkill.RANGE,
                        "blocks", "RANGE", "合法可站立点，且整段跃进无阻", NONE);
                add(effects, skill, "leap_duration", "timing", HeavenFireSeaSkill.FLIGHT_TICKS,
                        "ticks", "FLIGHT_TICKS", "名义跃进工作量，落地位置另核验", ACTION);
                add(effects, skill, "leap_height", "displacement", HeavenFireSeaSkill.MIN_HEIGHT,
                        "blocks", "MIN_HEIGHT", "相对起点最低高度；下坡增加弧线高度", ACTION);
                add(effects, skill, "impact_radius", "range", HeavenFireSeaSkill.IMPACT_RADIUS,
                        "blocks", "IMPACT_RADIUS", "常温落地点火海半径", NONE);
                add(effects, skill, "enhanced_radius", "range", HeavenFireSeaSkill.ENHANCED_RADIUS,
                        "blocks", "ENHANCED_RADIUS", "红刃或过热泄压时的火海半径", NONE);
                add(effects, skill, "field_duration", "timing", HeavenFireSeaSkill.FIELD_TICKS,
                        "ticks", "FIELD_TICKS", "落地后固定地面区域，包含末次脉冲", REAL);
                add(effects, skill, "pulse_interval", "timing", HeavenFireSeaSkill.PULSE_TICKS,
                        "ticks", "PULSE_TICKS", "后续脉冲为间接物理伤害，不施加或刷新灼烧", REAL);
                add(effects, skill, "heat_gain_normal", "resource_gain", HeavenFireSeaSkill.HEAT_GAIN_NORMAL,
                        "heat", "HEAT_GAIN_NORMAL", "常温施放产热", NONE);
                add(effects, skill, "red_landing_bonus", "damage_multiplier", HeavenFireSeaSkill.RED_LANDING_BONUS,
                        "ratio", "RED_LANDING_BONUS", "红刃态泄压落地额外增伤", NONE);
                add(effects, skill, "overheat_landing_bonus", "damage_multiplier", HeavenFireSeaSkill.OVERHEAT_LANDING_BONUS,
                        "ratio", "OVERHEAT_LANDING_BONUS", "过热态终极泄压落地额外增伤", NONE);
                add(effects, skill, "red_slow_rate", "movement_slow", HeavenFireSeaSkill.RED_SLOW_RATE,
                        "ratio", "RED_SLOW_RATE", "红刃态落地减速", NONE);
                add(effects, skill, "red_slow_duration", "control_duration", HeavenFireSeaSkill.RED_SLOW_TICKS,
                        "ticks", "RED_SLOW_TICKS", "红刃态落地减速时长", REAL);
                add(effects, skill, "overheat_stun_duration", "control_duration", HeavenFireSeaSkill.OVERHEAT_STUN_TICKS,
                        "ticks", "OVERHEAT_STUN_TICKS", "过热态终极泄压落地眩晕时长", REAL);
            }
            case FlameArmorSkill ignored -> {
                add(effects, skill, "radius", "range", FlameArmorSkill.RADIUS,
                        "blocks", "RADIUS", "随自身移动；火盾先破就结束", NONE);
                add(effects, skill, "shield_duration", "shield_duration", FlameArmorSkill.SHIELD_TICKS,
                        "ticks", "SHIELD_TICKS", "施放时授予的名义时长", REAL);
                add(effects, skill, "last_pulse", "timing", FlameArmorSkill.LAST_PULSE_TICK,
                        "ticks", "LAST_PULSE_TICK", "护盾存续时允许的末次脉冲时点", REAL);
                add(effects, skill, "pulse_interval", "timing", FlameArmorSkill.PULSE_TICKS,
                        "ticks", "PULSE_TICKS", "首个完整间隔后，结算前检查火盾", REAL);
                add(effects, skill, "slow_rate", "movement_slow", FlameArmorSkill.SLOW_RATE,
                        "ratio", "SLOW_RATE", "火环脉冲命中敌人减速", NONE);
                add(effects, skill, "enhanced_shield_multiplier", "shield_multiplier", FlameArmorSkill.ENHANCED_SHIELD_MULTIPLIER,
                        "ratio", "ENHANCED_SHIELD_MULTIPLIER", "红刃或过热态施放护盾倍率", NONE);
                add(effects, skill, "lock_heat", "resource_lock", FlameArmorSkill.LOCK_HEAT,
                        "heat", "LOCK_HEAT", "红刃或过热态施放锁定的完美红刃炉温", NONE);
                add(effects, skill, "lock_duration", "timing", FlameArmorSkill.LOCK_TICKS,
                        "ticks", "LOCK_TICKS", "锁温 75 持续时长（期间 Q/W/E 免费红刃且不过热）", REAL);
            }
            default -> throw new IllegalArgumentException(skill.getId());
        }
    }

    private static void addFurnaceHeatShared(JsonArray effects, AbilitySkill skill) {
        effects.add(RosterSnapshot.effect(skill, "heat_max", "resource_cap",
                field(FurnaceHeat.MAX_HEAT, "heat", source(FurnaceHeat.class, "MAX_HEAT"),
                        "炉温上限，达到后触发过热熔断", "on_effect", NONE)));
        effects.add(RosterSnapshot.effect(skill, "red_blade_threshold", "threshold",
                field(FurnaceHeat.RED_BLADE_THRESHOLD, "heat", source(FurnaceHeat.class, "RED_BLADE_THRESHOLD"),
                        "进入红刃态的炉温阈值", "on_effect", NONE)));
        effects.add(RosterSnapshot.effect(skill, "overheat_duration", "timing",
                field(FurnaceHeat.OVERHEAT_TICKS, "ticks", source(FurnaceHeat.class, "OVERHEAT_TICKS"),
                        "过热熔断真实持续时长（锁 Q/W/E，放行 R，结束归零）", "on_effect", REAL)));
        effects.add(RosterSnapshot.effect(skill, "overheat_attack_speed", "attack_speed",
                field(FurnaceHeat.OVERHEAT_ATTACK_SPEED_BONUS, "ratio", source(FurnaceHeat.class, "OVERHEAT_ATTACK_SPEED_BONUS"),
                        "过热熔断期间攻速加成", "on_effect", NONE)));
        effects.add(RosterSnapshot.effect(skill, "overheat_cleave_radius", "range",
                field(FurnaceHeat.OVERHEAT_CLEAVE_RADIUS, "blocks", source(FurnaceHeat.class, "OVERHEAT_CLEAVE_RADIUS"),
                        "过热熔断期间基础普攻熔岩重劈半径", "on_effect", NONE)));
        effects.add(RosterSnapshot.effect(skill, "decay_delay", "timing",
                field(FurnaceHeat.DECAY_DELAY_TICKS, "ticks", source(FurnaceHeat.class, "DECAY_DELAY_TICKS"),
                        "停止产热后开始自然降温的延迟", "on_effect", REAL)));
    }

    private static void add(JsonArray effects, AbilitySkill skill, String id, String type, Object value,
                            String unit, String member, String condition, String clock) {
        effects.add(RosterSnapshot.effect(skill, id, type, field(value, unit, source(skill.getClass(), member),
                condition, "on_effect", clock)));
    }
}
