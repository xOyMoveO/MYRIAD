package com.myriad.game;

import static com.myriad.game.SnapshotJson.field;
import static com.myriad.game.SnapshotJson.source;

import com.google.gson.JsonArray;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.sulan.GaleThrustSkill;
import com.myriad.character.skills.sulan.ReturningWindBladeSkill;
import com.myriad.character.skills.sulan.SpiritWindMarkSkill;
import com.myriad.character.skills.sulan.ThousandWindDashSkill;
import com.myriad.character.skills.sulan.WindBarrierSkill;
import com.myriad.character.skills.sulan.WindComboBladeSkill;
import com.myriad.character.skills.sulan.WindDomainSkill;
import com.myriad.character.skills.sulan.WindEyes;
import com.myriad.character.skills.sulan.WindWalkingBladeSkill;
import com.myriad.combat.HeroProjectileTuning;
import java.util.List;
import java.util.stream.IntStream;

final class SulanSkillEffects {
    private static final String REAL = "real_tick";
    private static final String ACTION = "action_tick";
    private static final String NONE = "not_timed";

    private SulanSkillEffects() {}

    static String damageCondition(AbilitySkill skill, String id) {
        return switch (skill) {
            case WindWalkingBladeSkill ignored -> "未计算技能位移、传送或击退的自然水平移动达阈值后，一次有效普攻附伤；命中敌方英雄且生眼内置冷却就绪时凝结 1 个风眼";
            case WindComboBladeSkill ignored -> "真实引爆任意己方风眼后获得加速与 3 秒强化窗（借风、顶替与自然过期不触发；多眼同刻只存一击，未消耗再次引爆只刷新），窗内下次有效普攻附伤、减速并缩短 W 剩余冷却";
            case GaleThrustSkill ignored -> id.equals("segment.splash")
                    ? "每段仅引爆实际经过的首枚己方风眼（续突只结算锁定眼，不换眼），在原眼位触发 3.2 格旋风环斩；同目标同段路径与环斩共用 100%/65%/50% 段倍率，减速 20% 刷新 1 秒；仅首段真实引爆返还 80% 剩余冷却"
                    : "冲刺实际路径扫掠，每名合法且无遮挡目标每段一次，按该目标实际受伤的不同段次取 100%/65%/50%";
            case SpiritWindMarkSkill ignored -> "朝准星掷出穿透风刃，命中沿途敌人；首名敌方英雄身后落眼（穿透多名也只落一眼），未命中英雄则在末端/撞墙前落眼，先被敌方风墙拦截则不落眼，已落眼后再被拦截则保留原眼";
            case ReturningWindBladeSkill ignored -> "实际飞行扫掠，每名目标去程、回程分别一次，末端/撞墙折返落眼；回程扫过其他己方风眼获借风增幅";
            case ThousandWindDashSkill ignored -> "提交时锁定首眼与顺序：准星 12° 内优先角差最小（再按距离、生成顺序裁决），未明确指向取最近合法眼；其后逐段取距上一眼最近、段长不超过 18 格且全段通行的剩余眼（至多 3 眼，每眼一次，途中不加入新眼）。蓄势结束与每段起步前复核，眼失效、超距或被挡立即停下且不跳过补段；每段半宽 1.4 格沿途切伤，眼处引爆半径 3.5 格，同段路径与眼爆对同目标只算一次，同目标后续命中按 65%/50% 衰减，仅实际引爆计划末眼才出现终结双翼";
            case WindDomainSkill ignored -> id.equals("segment.splash")
                    ? "二段收阵或到期自动收阵（仅结算一次，中心取收阵时本人位置）时先拉拢 5.5 格内可见敌人至多 2.2 格（遇墙即停），再按牵引后位置结算 4.5 格范围并逐眼引爆 14 格内残余己方风眼（同目标第 2/3 眼按 65%/50% 衰减；无眼时仍有牵引但无眼爆，收眼轨迹本身不伤敌）"
                    : "展开时靠近自身、视线通畅的敌人各一次，并在左右外缘对称生成 2 个风眼（服从本人三眼上限）";
            default -> throw new IllegalArgumentException(skill.getId());
        };
    }

    static void add(JsonArray effects, AbilitySkill skill) {
        switch (skill) {
            case WindWalkingBladeSkill ignored -> {
                add(effects, skill, "charge_distance", "trigger", WindWalkingBladeSkill.CHARGE_DISTANCE,
                        "blocks", "CHARGE_DISTANCE", "累计合格自主落地水平移动；突进、折返、传送、击退与位移收尾步不计入", NONE);
                add(effects, skill, "step_limit", "threshold", WindWalkingBladeSkill.STEP_LIMIT,
                        "blocks", "STEP_LIMIT", "单次自主水平移动采样上限，超过视为传送或强制位移且不计入", REAL);
                add(effects, skill, "slow_rate", "movement_slow",
                        IntStream.rangeClosed(1, skill.maxRank()).mapToObj(WindWalkingBladeSkill::slowRate).toList(),
                        "ratio", "slowRate", "强化普攻命中敌方英雄", NONE);
                add(effects, skill, "slow_duration", "control_duration", WindWalkingBladeSkill.SLOW_TICKS,
                        "ticks", "SLOW_TICKS", "强化普攻命中敌方英雄", REAL);
                add(effects, skill, "eye_internal_cooldown", "timing", WindWalkingBladeSkill.EYE_COOLDOWN_TICKS,
                        "ticks", "EYE_COOLDOWN_TICKS", "强化普攻命中敌方英雄凝结风眼的内置冷却；冷却期间仍可蓄刃与附伤", REAL);
                add(effects, skill, "eye_spawn_offset", "range", WindWalkingBladeSkill.EYE_SPAWN_OFFSET,
                        "blocks", "EYE_SPAWN_OFFSET", "强化普攻命中敌方英雄且生眼内置冷却就绪时，在目标远侧安全位凝结风眼", NONE);
                addWindEyeShared(effects, skill);
            }
            case WindComboBladeSkill ignored -> {
                add(effects, skill, "ready_window", "timing", WindComboBladeSkill.READY_TICKS,
                        "ticks", "READY_TICKS", "任意己方风眼被真实引爆时刷新强化窗；借风、顶替与自然过期不触发", REAL);
                add(effects, skill, "stored_hits", "count", WindComboBladeSkill.MAX_STORED_HITS,
                        "hits", "MAX_STORED_HITS", "多眼同刻引爆只刷新时限，仅存一击（未消耗时再次引爆只刷新）", NONE);
                add(effects, skill, "haste_rate", "movement_haste", WindComboBladeSkill.HASTE_RATE,
                        "ratio", "HASTE_RATE", "引爆风眼后自身加速，重复不叠加", NONE);
                add(effects, skill, "haste_duration", "timing", WindComboBladeSkill.HASTE_TICKS,
                        "ticks", "HASTE_TICKS", "引爆风眼后自身加速时长，再次引爆刷新", REAL);
                add(effects, skill, "slow_rate", "movement_slow", WindComboBladeSkill.SLOW_RATE,
                        "ratio", "SLOW_RATE", "强化普攻有效命中", NONE);
                add(effects, skill, "slow_duration", "control_duration", WindComboBladeSkill.SLOW_TICKS,
                        "ticks", "SLOW_TICKS", "强化普攻有效命中", REAL);
                add(effects, skill, "w_cooldown_reduction", "cooldown_refund", WindComboBladeSkill.W_COOLDOWN_REDUCTION_TICKS,
                        "ticks", "W_COOLDOWN_REDUCTION_TICKS", "强化普攻有效命中后缩短 W 剩余冷却，最低为 0；挥空与自然到期不返还", REAL);
            }
            case GaleThrustSkill ignored -> {
                add(effects, skill, "dash_range", "displacement", GaleThrustSkill.RANGE,
                        "blocks", "RANGE", "无阻且朝向固定时的名义位移", ACTION);
                add(effects, skill, "dash_duration", "timing", GaleThrustSkill.DASH_TICKS,
                        "ticks", "DASH_TICKS", "无阻时的名义位移时长", ACTION);
                add(effects, skill, "path_radius", "range", GaleThrustSkill.PATH_RADIUS,
                        "blocks", "PATH_RADIUS", "碰撞还检查实体尺寸与视线", NONE);
                add(effects, skill, "vortex_radius", "range", GaleThrustSkill.VORTEX_RADIUS,
                        "blocks", "VORTEX_RADIUS", "穿眼引爆首个风眼后的旋风环斩半径", NONE);
                add(effects, skill, "vortex_slow_rate", "movement_slow", GaleThrustSkill.VORTEX_SLOW_RATE,
                        "ratio", "VORTEX_SLOW_RATE", "旋风环斩命中敌人", NONE);
                add(effects, skill, "vortex_slow_duration", "control_duration", GaleThrustSkill.VORTEX_SLOW_TICKS,
                        "ticks", "VORTEX_SLOW_TICKS", "旋风环斩命中敌人", REAL);
                add(effects, skill, "cooldown_refund_rate", "cooldown_refund", GaleThrustSkill.COOLDOWN_REFUND_RATE,
                        "ratio", "COOLDOWN_REFUND_RATE", "仅首段真实引爆返还当前剩余冷却比例，续突不再返还", NONE);
                add(effects, skill, "cooldown_refund_floor", "timing", GaleThrustSkill.MIN_REFUNDED_COOLDOWN_TICKS,
                        "ticks", "MIN_REFUNDED_COOLDOWN_TICKS", "返还后最短保留剩余冷却", REAL);
                add(effects, skill, "recast_window", "timing", GaleThrustSkill.RECAST_WINDOW_TICKS,
                        "ticks", "RECAST_WINDOW_TICKS", "首段或第二段消眼且正常停步后开放的手动续突输入窗（停步为 0，接受第 0–11 真实刻新按键，第 12 刻失效）", REAL);
                add(effects, skill, "recast_windup", "windup", GaleThrustSkill.RECAST_WINDUP_TICKS,
                        "ticks", "RECAST_WINDUP_TICKS", "续突提交后锁定方向与另一枚目标眼的可打断起势，按行动刻推进并允许跨过窗口末刻", ACTION);
                add(effects, skill, "recast_mana", "cost", GaleThrustSkill.RECAST_MANA,
                        "mana", "RECAST_MANA", "续突成功起步时支付的固定法力", NONE);
                add(effects, skill, "recast_cooldown_floor", "timing", GaleThrustSkill.RECAST_COOLDOWN_FLOOR_TICKS,
                        "ticks", "RECAST_COOLDOWN_FLOOR_TICKS", "续突成功起步后 Q 剩余冷却下限，不缩短更长冷却", REAL);
                add(effects, skill, "max_recasts", "count", GaleThrustSkill.MAX_RECASTS,
                        "recasts", "MAX_RECASTS", "首段后最多手动续突次数（三段合计）", NONE);
                add(effects, skill, "repeat_scaling", "damage_multiplier",
                        List.of(GaleThrustSkill.repeatScale(1), GaleThrustSkill.repeatScale(2), GaleThrustSkill.repeatScale(3)),
                        "ratio", "repeatScale", "同目标第 1/2/3 个实际受伤段次倍率；同段路径与环斩共用倍率，新目标首次受伤按第 1 段", NONE);
            }
            case SpiritWindMarkSkill ignored -> {
                add(effects, skill, "range", "range", SpiritWindMarkSkill.RANGE,
                        "blocks", "RANGE", "穿透风刃最大飞行射程", ACTION);
                add(effects, skill, "projectile_speed", "projectile_speed", SpiritWindMarkSkill.BLOCKS_PER_SECOND / 20.0,
                        "blocks/tick", "BLOCKS_PER_SECOND", "34 格/秒实际飞行速度，受局部缓时影响", ACTION);
                add(effects, skill, "projectile_radius", "range", SpiritWindMarkSkill.PROJECTILE_RADIUS * HeroProjectileTuning.ENTITY_PADDING,
                        "blocks", "PROJECTILE_RADIUS", "共享碰撞扩张倍率已计入", NONE);
                add(effects, skill, "behind_hero_offset", "range", SpiritWindMarkSkill.BEHIND_HERO_OFFSET,
                        "blocks", "BEHIND_HERO_OFFSET", "命中首个敌方英雄后在其身后落眼的偏置距离", NONE);
                add(effects, skill, "slow_rate", "movement_slow", SpiritWindMarkSkill.SLOW_RATE,
                        "ratio", "SLOW_RATE", "穿透风刃命中敌人", NONE);
                add(effects, skill, "movement_rate", "movement_multiplier", 1 - SpiritWindMarkSkill.SLOW_RATE,
                        "ratio", "SLOW_RATE", "当前状态的剩余移速倍率", NONE);
                add(effects, skill, "slow_duration", "control_duration", SpiritWindMarkSkill.SLOW_TICKS,
                        "ticks", "SLOW_TICKS", "穿透风刃命中敌人", REAL);
            }
            case WindBarrierSkill ignored -> {
                add(effects, skill, "wall_duration", "timing", IntStream.rangeClosed(1, skill.maxRank()).mapToObj(WindBarrierSkill::wallTicks).toList(),
                        "ticks", "wallTicks", "按技能等级列出；首次拦截敌方英雄投射物时在截弹点附近凝结 1 个风眼", REAL);
            }
            case ReturningWindBladeSkill ignored -> {
                add(effects, skill, "range", "range", ReturningWindBladeSkill.RANGE,
                        "blocks", "RANGE", "无阻时去程最大距离，末端或撞墙折返落眼", ACTION);
                add(effects, skill, "projectile_speed", "projectile_speed", ReturningWindBladeSkill.PROJECTILE_SPEED * HeroProjectileTuning.SPEED,
                        "blocks/tick", "PROJECTILE_SPEED", "共享倍率已计入；飞行另受局部缓时", ACTION);
                add(effects, skill, "projectile_radius", "range", ReturningWindBladeSkill.PROJECTILE_RADIUS * HeroProjectileTuning.ENTITY_PADDING,
                        "blocks", "PROJECTILE_RADIUS", "共享碰撞扩张倍率已计入", NONE);
                add(effects, skill, "empowered_speed_multiplier", "projectile_speed", ReturningWindBladeSkill.EMPOWERED_SPEED_MULTIPLIER,
                        "ratio", "EMPOWERED_SPEED_MULTIPLIER", "回程扫过其他己方风眼后的提速倍率", NONE);
                add(effects, skill, "empowered_radius", "range", ReturningWindBladeSkill.EMPOWERED_RADIUS * HeroProjectileTuning.ENTITY_PADDING,
                        "blocks", "EMPOWERED_RADIUS", "回程借风增幅后的碰撞宽度（含共享扩张）", NONE);
                add(effects, skill, "empowered_damage_multiplier", "damage_multiplier", ReturningWindBladeSkill.EMPOWERED_DAMAGE_MULTIPLIER,
                        "ratio", "EMPOWERED_DAMAGE_MULTIPLIER", "回程借风增幅后的伤害倍率", NONE);
            }
            case ThousandWindDashSkill ignored -> {
                add(effects, skill, "windup", "windup", ThousandWindDashSkill.WINDUP_TICKS,
                        "ticks", "WINDUP_TICKS", "提交时锁定首眼与顺序后按施法者行动进度蓄势，可被硬控、沉默、禁锢或强制击退打断", ACTION);
                add(effects, skill, "aim_cone", "angle", ThousandWindDashSkill.AIM_CONE_DEGREES,
                        "degrees", "AIM_CONE_DEGREES", "首眼准星角差上限；12° 内取角差最小者（再按距离、生成顺序裁决），否则取最近合法眼", NONE);
                add(effects, skill, "dash_range", "displacement", ThousandWindDashSkill.RANGE,
                        "blocks", "RANGE", "起手候选首段与后续每段的最大距离，整段须无墙且全段通行", NONE);
                add(effects, skill, "max_eyes", "count", ThousandWindDashSkill.MAX_EYES,
                        "eyes", "MAX_EYES", "单次折返最多串联引爆的风眼数量；每眼一次，途中不加入新眼", NONE);
                add(effects, skill, "min_leg_warning", "timing", ThousandWindDashSkill.MIN_LEG_WARNING_ACTION_TICKS,
                        "ticks", "MIN_LEG_WARNING_ACTION_TICKS", "后续每段起步前至少提前展示的敌方预警行动刻，不足在转折点补足", ACTION);
                add(effects, skill, "path_radius", "range", ThousandWindDashSkill.PATH_RADIUS,
                        "blocks", "PATH_RADIUS", "每段折返沿途切伤半径，与眼爆对同目标合计每段只算一次", NONE);
                add(effects, skill, "impact_radius", "range", ThousandWindDashSkill.IMPACT_RADIUS,
                        "blocks", "IMPACT_RADIUS", "每个风眼处引爆风暴半径", NONE);
                add(effects, skill, "repeat_scaling", "damage_multiplier",
                        List.of(ThousandWindDashSkill.repeatScale(1), ThousandWindDashSkill.repeatScale(2), ThousandWindDashSkill.repeatScale(3)),
                        "ratio", "repeatScale", "同目标第 1/2/3 次有效命中衰减系数（同段路径与眼爆合计只算一次）", NONE);
                add(effects, skill, "slow_rate", "movement_slow", ThousandWindDashSkill.SLOW_RATE,
                        "ratio", "SLOW_RATE", "沿途切伤与风暴引爆命中的合法敌人", NONE);
                add(effects, skill, "movement_rate", "movement_multiplier", 1 - ThousandWindDashSkill.SLOW_RATE,
                        "ratio", "SLOW_RATE", "当前状态的剩余移速倍率", NONE);
                add(effects, skill, "slow_duration", "control_duration", ThousandWindDashSkill.SLOW_TICKS,
                        "ticks", "SLOW_TICKS", "沿途切伤与风暴引爆命中的合法敌人", REAL);
            }
            case WindDomainSkill ignored -> {
                add(effects, skill, "radius", "range", WindDomainSkill.RADIUS,
                        "blocks", "RADIUS", "持续随施放者移动", NONE);
                add(effects, skill, "field_duration", "timing", WindDomainSkill.FIELD_TICKS,
                        "ticks", "FIELD_TICKS", "展开时长，自然结束若未手动收阵则自动触发收阵", REAL);
                add(effects, skill, "recast_delay", "timing", WindDomainSkill.RECAST_DELAY_TICKS,
                        "ticks", "RECAST_DELAY_TICKS", "展开后允许二段再按 R 提前收阵的最短间隔", REAL);
                add(effects, skill, "refresh_interval", "timing", WindDomainSkill.REFRESH_TICKS,
                        "ticks", "REFRESH_TICKS", "在领域内才续状态", REAL);
                add(effects, skill, "status_duration", "control_duration", WindDomainSkill.STATUS_TICKS,
                        "ticks", "STATUS_TICKS", "末次刷新后各自到期", REAL);
                add(effects, skill, "slow_rate", "movement_slow", WindDomainSkill.SLOW_RATE,
                        "ratio", "SLOW_RATE", "合法敌人", NONE);
                add(effects, skill, "haste_rate", "movement_haste", WindDomainSkill.HASTE_RATE,
                        "ratio", "HASTE_RATE", "合法友方英雄", NONE);
                add(effects, skill, "spawn_eye_offset", "range", WindDomainSkill.SPAWN_EYE_OFFSET,
                        "blocks", "SPAWN_EYE_OFFSET", "展开瞬间在左右外缘对称落眼的偏置距离", NONE);
                add(effects, skill, "converge_eye_range", "range", WindDomainSkill.CONVERGE_EYE_RANGE,
                        "blocks", "CONVERGE_EYE_RANGE", "收阵拉回引爆己方风眼的最大距离", NONE);
                add(effects, skill, "converge_burst_radius", "range", WindDomainSkill.CONVERGE_BURST_RADIUS,
                        "blocks", "CONVERGE_BURST_RADIUS", "每个风眼收阵引爆的伤害半径", NONE);
                add(effects, skill, "pull_enemy_radius", "range", WindDomainSkill.PULL_ENEMY_RADIUS,
                        "blocks", "PULL_ENEMY_RADIUS", "收阵向中心轻度拉拢可见敌人的半径", NONE);
                add(effects, skill, "max_pull_distance", "displacement", WindDomainSkill.MAX_PULL_DISTANCE,
                        "blocks", "MAX_PULL_DISTANCE", "单名敌人最大拉拢距离（遇墙即停）", NONE);
                add(effects, skill, "repeat_scaling", "damage_multiplier",
                        List.of(WindDomainSkill.repeatScale(1), WindDomainSkill.repeatScale(2), WindDomainSkill.repeatScale(3)),
                        "ratio", "repeatScale", "同目标第 1/2/3 眼收阵引爆衰减系数", NONE);
            }
            default -> throw new IllegalArgumentException(skill.getId());
        }
    }

    private static void addWindEyeShared(JsonArray effects, AbilitySkill skill) {
        effects.add(RosterSnapshot.effect(skill, "wind_eye_max", "count",
                field(WindEyes.MAX_EYES, "eyes", source(WindEyes.class, "MAX_EYES"),
                        "每名素岚同时存在的风眼上限（超出按 FIFO 消散最早 1 个）", "on_effect", NONE)));
        effects.add(RosterSnapshot.effect(skill, "wind_eye_duration", "timing",
                field(WindEyes.LIFETIME_TICKS, "ticks", source(WindEyes.class, "LIFETIME_TICKS"),
                        "风眼真实持续时长，不受局部缓时影响", "on_effect", REAL)));
        effects.add(RosterSnapshot.effect(skill, "wind_eye_trigger_radius", "range",
                field(WindEyes.TRIGGER_RADIUS, "blocks", source(WindEyes.class, "TRIGGER_RADIUS"),
                        "穿眼与扫眼水平判定半径（竖直高差不超过 2.5 格）", "on_effect", NONE)));
    }

    private static void add(JsonArray effects, AbilitySkill skill, String id, String type, Object value,
                            String unit, String member, String condition, String clock) {
        effects.add(RosterSnapshot.effect(skill, id, type, field(value, unit, source(skill.getClass(), member),
                condition, "on_effect", clock)));
    }
}
