package com.myriad.game;

import static com.myriad.game.SnapshotJson.field;
import static com.myriad.game.SnapshotJson.source;

import com.google.gson.JsonArray;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.chixiao.BattleIntentSkill;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.character.skills.chixiao.CrimsonParrySkill;
import com.myriad.character.skills.chixiao.MountainCleaveSkill;
import com.myriad.character.skills.chixiao.RendingWaveSkill;
import com.myriad.character.skills.chixiao.SoulPursuitSkill;
import com.myriad.character.skills.chixiao.UnbrokenWillSkill;
import com.myriad.character.skills.chixiao.UnreturningLeapSkill;
import com.myriad.character.skills.chixiao.WarBladeSkill;
import com.myriad.combat.HeroProjectileTuning;

final class ChixiaoSkillEffects {
    private static final String REAL = "real_tick";
    private static final String ACTION = "action_tick";
    private static final String NONE = "not_timed";

    private ChixiaoSkillEffects() {}

    static String damageCondition(AbilitySkill skill, String id) {
        return switch (skill) {
            case BattleIntentSkill ignored -> "豪烈势达到50时，近战普攻命中敌方英雄附加真实伤害（满100势翻倍）";
            case MountainCleaveSkill ignored -> "前方6格100°扇区、视线未受阻；豪烈势>=50先碎50%护盾（满势100%），成功破盾增伤20%";
            case SoulPursuitSkill ignored -> "前冲7.5格沿实际去程扫掠命中每名目标一次，遇实心障碍停";
            case CrimsonParrySkill ignored -> "0.8s架势结束必泄空豪烈势，7格100°扇形波按泄势追加伤害，2.2格中轴追加伤害转真伤";
            case RendingWaveSkill ignored -> "15格贯穿刀罡遇墙或风墙终止，每泄10势+8%（满势+80%），满势最远敌方英雄处爆4格40%裂地，敌方风墙阻断裂地";
            case UnreturningLeapSkill ignored -> "12格抛物线落地前先碎50%护盾，每泄10势+6%（满势+60%），低于16%-28%生命线转等额真伤";
            case WarBladeSkill ignored -> id.endsWith("bonus_basic")
                    ? "6s战神态内前4次有效普攻化作5.5格范围横劈，先碎40%护盾并+15豪烈势"
                    : "施放时5格震岳咆哮，合法附近敌人各一次";
            default -> throw new IllegalArgumentException(skill.getId());
        };
    }

    static String supportCondition(AbilitySkill skill) {
        return switch (skill) {
            case UnbrokenWillSkill ignored -> "生命<=50%泄出>=50势，或血线跌破40%承伤且10s内置冷却就绪，同时回复8%已损生命";
            case CrimsonParrySkill ignored -> String.format(java.util.Locale.ROOT,
                    "0.8s架势结束泄空豪烈势后立即授予，每泄1势额外+%.1f%%最大生命，护盾在%.1f秒内线性衰减",
                    CrimsonParrySkill.SHIELD_MAX_HP_PER_VALOR * 100, CrimsonParrySkill.SHIELD_TICKS / 20.0);
            case WarBladeSkill ignored -> "合法主动施放立即授予（开启时已带>=50势额外+25%）";
            default -> throw new IllegalArgumentException(skill.getId());
        };
    }

    static void add(JsonArray effects, AbilitySkill skill) {
        switch (skill) {
            case BattleIntentSkill ignored -> {
                // Shared resource rules are exported once for both passive choices.
                shared(effects, skill, "valor_cap", ChixiaoValor.MAX_VALOR, "MAX_VALOR", "豪烈势上限");
                shared(effects, skill, "valor_per_hp_percent", ChixiaoValor.DAMAGE_TAKEN_VALOR_PER_PERCENT_HP,
                        "DAMAGE_TAKEN_VALOR_PER_PERCENT_HP", "承受敌方英雄相当于 1% 生命上限的伤害，包含护盾吸收");
                shared(effects, skill, "basic_valor", ChixiaoValor.BASIC_HERO_VALOR,
                        "BASIC_HERO_VALOR", "普通近战普攻命中英雄，战神横劈单独结算");
                shared(effects, skill, "skill_valor", ChixiaoValor.SKILL_HERO_VALOR,
                        "SKILL_HERO_VALOR", "不含专属蓄势和泄势技能的主动技能首次直接命中英雄");
                add(effects, skill, "valor_threshold", "threshold", BattleIntentSkill.EMPOWERED_THRESHOLD, "valor", "EMPOWERED_THRESHOLD", "普攻附加真实伤害与泄势余势触发阈值", NONE);
                add(effects, skill, "full_valor_multiplier", "damage_multiplier", BattleIntentSkill.FULL_VALOR_MULTIPLIER, "ratio", "FULL_VALOR_MULTIPLIER", "满100豪烈势时普攻真伤倍率", NONE);
                add(effects, skill, "retained_valor", "resource", BattleIntentSkill.RETAINED_VALOR, "valor", "RETAINED_VALOR", "E/R泄出>=50势后立刻保留余势", NONE);
                add(effects, skill, "burst_move_speed", "movement_haste", BattleIntentSkill.MOVE_SPEED_BONUS, "ratio", "MOVE_SPEED_BONUS", "泄出>=50势后追斩移速加成", NONE);
                add(effects, skill, "burst_attack_speed", "attack_speed", BattleIntentSkill.ATTACK_SPEED_BONUS, "ratio", "ATTACK_SPEED_BONUS", "泄出>=50势后追斩攻速加成", NONE);
                add(effects, skill, "burst_duration", "timing", BattleIntentSkill.BURST_TICKS, "ticks", "BURST_TICKS", "泄势追斩加速持续时间", REAL);
                add(effects, skill, "hit_interval", "timing", BattleIntentSkill.HIT_INTERVAL_TICKS, "ticks", "HIT_INTERVAL_TICKS", "两次普攻真伤触发的最短间隔", REAL);
            }
            case UnbrokenWillSkill ignored -> {
                add(effects, skill, "valor_gain_per_10_missing", "resource", UnbrokenWillSkill.VALOR_BONUS_PER_10_MISSING, "ratio", "VALOR_BONUS_PER_10_MISSING", "每损失10%最大生命提升的承伤蓄势效率", NONE);
                add(effects, skill, "vent_health_threshold", "threshold", UnbrokenWillSkill.VENT_HEALTH_RATIO, "ratio", "VENT_HEALTH_RATIO", "E/R泄>=50势触发盾奶的生命上限比例", NONE);
                add(effects, skill, "drop_health_threshold", "threshold", UnbrokenWillSkill.DROP_HEALTH_RATIO, "ratio", "DROP_HEALTH_RATIO", "承伤跌破该血线比例直接触发盾奶", NONE);
                add(effects, skill, "internal_cooldown", "timing", UnbrokenWillSkill.COOLDOWN_TICKS, "ticks", "COOLDOWN_TICKS", "从触发时计", REAL);
                add(effects, skill, "shield_duration", "shield_duration", UnbrokenWillSkill.SHIELD_TICKS, "ticks", "SHIELD_TICKS", "触发时授予的护盾时长", REAL);
                add(effects, skill, "missing_hp_heal", "heal", UnbrokenWillSkill.HEAL_MISSING_RATIO, "ratio", "HEAL_MISSING_RATIO", "触发时按已损生命回复比例", NONE);
            }
            case MountainCleaveSkill ignored -> {
                add(effects, skill, "windup", "windup", MountainCleaveSkill.WINDUP_TICKS, "ticks", "WINDUP_TICKS",
                        "提交时锁定朝向，可移动起手，出刀时读取豪烈势", ACTION);
                add(effects, skill, "range", "range", MountainCleaveSkill.RANGE, "blocks", "RANGE", "朝向100°扇区，障碍物可挡住目标", NONE);
                add(effects, skill, "first_hero_valor", "resource", MountainCleaveSkill.FIRST_HERO_VALOR, "valor", "FIRST_HERO_VALOR", "命中首名敌方英雄获得的豪烈势", NONE);
                add(effects, skill, "extra_hero_valor", "resource", MountainCleaveSkill.EXTRA_HERO_VALOR, "valor", "EXTRA_HERO_VALOR", "每额外命中一名敌方英雄追加豪烈势", NONE);
                add(effects, skill, "empowered_shatter", "shield_shatter", MountainCleaveSkill.EMPOWERED_SHATTER_RATIO, "ratio", "EMPOWERED_SHATTER_RATIO", "豪烈势>=50时结算前碎盾比例", NONE);
                add(effects, skill, "full_shatter", "shield_shatter", MountainCleaveSkill.FULL_SHATTER_RATIO, "ratio", "FULL_SHATTER_RATIO", "满100势时结算前碎盾比例", NONE);
                add(effects, skill, "shield_break_bonus", "damage_multiplier", MountainCleaveSkill.SHIELD_BREAK_BONUS, "ratio", "SHIELD_BREAK_BONUS", "成功破盾后的额外物理增伤", NONE);
            }
            case SoulPursuitSkill ignored -> {
                add(effects, skill, "dash_range", "displacement", SoulPursuitSkill.DASH_RANGE, "blocks", "DASH_RANGE", "仅施法者；遇实心障碍提前停止", ACTION);
                add(effects, skill, "dash_duration", "timing", SoulPursuitSkill.DASH_TICKS, "ticks", "DASH_TICKS", "无阻挡前冲名义行动刻", ACTION);
                add(effects, skill, "dash_hit_radius", "range", SoulPursuitSkill.HIT_RADIUS, "blocks", "HIT_RADIUS", "前冲扫掠技能参数；身体扫掠还有通用扩张", NONE);
                add(effects, skill, "dash_speed", "speed", SoulPursuitSkill.DASH_RANGE / SoulPursuitSkill.DASH_TICKS,
                        "blocks/tick", "release", "无缓时和阻挡时的名义速度", ACTION);
                add(effects, skill, "movement_rate", "movement_multiplier", 1 - SoulPursuitSkill.SLOW,
                        "ratio", "SLOW", "命中后剩余移速倍率", NONE);
                add(effects, skill, "slow_rate", "movement_slow", SoulPursuitSkill.SLOW, "ratio", "SLOW", "沿实际前冲命中", NONE);
                add(effects, skill, "slow_duration", "control_duration", SoulPursuitSkill.SLOW_TICKS, "ticks", "SLOW_TICKS", "沿实际前冲命中，名义时长未减韧性", REAL);
                add(effects, skill, "hero_valor", "resource", SoulPursuitSkill.HERO_VALOR, "valor", "HERO_VALOR", "撞中敌方英雄立即获得的豪烈势", NONE);
                add(effects, skill, "damage_taken_rate", "damage_multiplier", SoulPursuitSkill.DAMAGE_TAKEN_RATE, "ratio", "DAMAGE_TAKEN_RATE", "撞中敌方英雄后1.5s非真实伤害倍率", NONE);
                add(effects, skill, "guard_duration", "timing", SoulPursuitSkill.GUARD_TICKS, "ticks", "GUARD_TICKS", "撞中敌方英雄后15%减伤持续时间", REAL);
                add(effects, skill, "stomp_radius", "range", SoulPursuitSkill.STOMP_RADIUS, "blocks", "STOMP_RADIUS", "冲锋终点重踏聚敌半径", NONE);
                add(effects, skill, "pull_distance", "displacement", SoulPursuitSkill.PULL_DISTANCE, "blocks", "PULL_DISTANCE", "终点重踏向赤霄身前轻拉的最大距离", NONE);
            }
            case CrimsonParrySkill ignored -> {
                add(effects, skill, "brace_valor_multiplier", "resource", CrimsonParrySkill.BRACE_VALOR_MULTIPLIER,
                        "ratio", "BRACE_VALOR_MULTIPLIER", "架势期间的承伤蓄势倍率", NONE);
                add(effects, skill, "valor_damage_base", "scaling", CrimsonParrySkill.VALOR_DAMAGE_BASE,
                        "hp_per_valor", "VALOR_DAMAGE_BASE", "反击每点豪烈势的初始伤害", NONE);
                add(effects, skill, "valor_damage_growth", "scaling", CrimsonParrySkill.VALOR_DAMAGE_GROWTH,
                        "hp_per_valor", "VALOR_DAMAGE_GROWTH", "每次升阶增加的每势伤害", NONE);
                add(effects, skill, "valor_damage_scale", "scaling", CrimsonParrySkill.VALOR_DAMAGE_SCALE,
                        "ratio", "VALOR_DAMAGE_SCALE", "每点豪烈势的额外物攻系数", NONE);
                add(effects, skill, "range", "range", CrimsonParrySkill.RANGE, "blocks", "RANGE", "架势结束时7格100°反震波范围", NONE);
                add(effects, skill, "sweetspot_width", "range", CrimsonParrySkill.SWEETSPOT_WIDTH, "blocks", "SWEETSPOT_WIDTH", "正前方豪烈伤害转真伤与眩晕甜区宽度", NONE);
                add(effects, skill, "brace_window", "timing", CrimsonParrySkill.BRACE_TICKS, "ticks", "BRACE_TICKS", "横刀架势时长（0.8s）", REAL);
                add(effects, skill, "damage_taken_rate", "damage_multiplier", CrimsonParrySkill.DAMAGE_TAKEN_RATE, "ratio", "DAMAGE_TAKEN_RATE", "架势期间非真实来伤倍率", NONE);
                add(effects, skill, "shield_duration", "shield_duration", CrimsonParrySkill.SHIELD_TICKS, "ticks", "SHIELD_TICKS", "泄势豪烈护盾持续时长", REAL);
                add(effects, skill, "shield_linear_decay", "shield", 1, "flag", "release",
                        "反锋护盾从授予时开始线性衰减", REAL);
                add(effects, skill, "shield_max_hp_per_valor", "shield", CrimsonParrySkill.SHIELD_MAX_HP_PER_VALOR, "ratio", "SHIELD_MAX_HP_PER_VALOR", "每泄1点豪烈势追加最大生命护盾比例", NONE);
                add(effects, skill, "stun_duration", "control_duration", CrimsonParrySkill.STUN_TICKS, "ticks", "STUN_TICKS", "期间承伤或泄>=50势时中轴甜区眩晕时长", REAL);
            }
            case RendingWaveSkill ignored -> {
                effects.add(RosterSnapshot.effect(skill, "sunder_amplify", "damage_multiplier",
                        field(ChixiaoValor.SUNDER_AMPLIFY, "ratio", source(ChixiaoValor.class, "SUNDER_AMPLIFY"),
                                "施加破甲标记后赤霄的额外伤害比例", "on_effect", NONE)));
                add(effects, skill, "range", "range", RendingWaveSkill.RANGE, "blocks", "RANGE", "投射物名义最大距离，墙体或风墙可提前截断", ACTION);
                add(effects, skill, "projectile_speed", "projectile_speed", RendingWaveSkill.SPEED, "blocks/tick", "SPEED", "技能原速，实际通过共享投射物速度倍率", ACTION);
                add(effects, skill, "projectile_radius", "range", RendingWaveSkill.RADIUS, "blocks", "RADIUS", "贯穿目标的扫掠半径", NONE);
                add(effects, skill, "effective_projectile_speed", "projectile_speed", RendingWaveSkill.SPEED * HeroProjectileTuning.SPEED,
                        "blocks/tick", "release", "使用共享英雄弹道调节，未受局部缓时", ACTION);
                add(effects, skill, "movement_rate", "movement_multiplier", 1 - RendingWaveSkill.SLOW,
                        "ratio", "SLOW", "命中后剩余移速倍率", NONE);
                add(effects, skill, "slow_rate", "movement_slow", RendingWaveSkill.SLOW, "ratio", "SLOW", "命中目标", NONE);
                add(effects, skill, "slow_duration", "control_duration", RendingWaveSkill.SLOW_TICKS, "ticks", "SLOW_TICKS", "命中目标，名义时长未减韧性", REAL);
                add(effects, skill, "damage_bonus_per_10_valor", "damage_multiplier", RendingWaveSkill.DAMAGE_BONUS_PER_10_VALOR, "ratio", "DAMAGE_BONUS_PER_10_VALOR", "每泄10势提升的刀罡伤害比例", NONE);
                add(effects, skill, "sunder_duration", "timing", RendingWaveSkill.SUNDER_TICKS, "ticks", "SUNDER_TICKS", "泄>=50势命中敌方英雄施加+15%破甲时长", REAL);
                add(effects, skill, "shield_shatter", "shield_shatter", RendingWaveSkill.SHIELD_SHATTER_RATIO, "ratio", "SHIELD_SHATTER_RATIO", "泄>=50势结算前碎盾比例", NONE);
                add(effects, skill, "fissure_radius", "range", RendingWaveSkill.FISSURE_RADIUS, "blocks", "FISSURE_RADIUS", "满100势在最远命中英雄处裂地，敌方风墙阻断裂地伤害与禁锢", NONE);
                add(effects, skill, "fissure_root_duration", "control_duration", RendingWaveSkill.FISSURE_ROOT_TICKS, "ticks", "FISSURE_ROOT_TICKS", "满100势裂地禁锢时长", REAL);
            }
            case UnreturningLeapSkill ignored -> {
                add(effects, skill, "range", "range", UnreturningLeapSkill.RANGE, "blocks", "RANGE", "选点可站立且跃进弧线无碰撞", NONE);
                add(effects, skill, "leap_height", "displacement", UnreturningLeapSkill.HEIGHT, "blocks", "HEIGHT", "弧线相对名义直线的最大高度", ACTION);
                add(effects, skill, "leap_duration", "timing", UnreturningLeapSkill.LEAP_TICKS, "ticks", "LEAP_TICKS", "合法弧线的名义时长", ACTION);
                add(effects, skill, "impact_radius", "range", UnreturningLeapSkill.RADIUS, "blocks", "RADIUS", "从施法者实际落点算", NONE);
                add(effects, skill, "shield_shatter", "shield_shatter", UnreturningLeapSkill.SHIELD_SHATTER_RATIO, "ratio", "SHIELD_SHATTER_RATIO", "落地伤害前碎盾比例", NONE);
                add(effects, skill, "damage_bonus_per_10_valor", "damage_multiplier", UnreturningLeapSkill.DAMAGE_BONUS_PER_10_VALOR, "ratio", "DAMAGE_BONUS_PER_10_VALOR", "每泄10势提升的落地伤害比例", NONE);
                add(effects, skill, "execute_base_ratio", "threshold", UnreturningLeapSkill.EXECUTE_BASE_RATIO, "ratio", "EXECUTE_BASE_RATIO", "0势时的敌方英雄真伤处决血线", NONE);
                add(effects, skill, "execute_per_10_valor", "threshold", UnreturningLeapSkill.EXECUTE_PER_10_VALOR, "ratio", "EXECUTE_PER_10_VALOR", "每泄10势提高的真伤处决血线（满势28%）", NONE);
                add(effects, skill, "recast_window", "timing", ChixiaoValor.UA_RECAST_WINDOW_TICKS, "ticks", "UA_RECAST_WINDOW_TICKS", "击杀刷新后的8s免蓝再放窗口（上限2次）", REAL);
                add(effects, skill, "movement_rate", "movement_multiplier", 1 - UnreturningLeapSkill.SLOW,
                        "ratio", "SLOW", "命中后剩余移速倍率", NONE);
                add(effects, skill, "slow_rate", "movement_slow", UnreturningLeapSkill.SLOW, "ratio", "SLOW", "成功落地后合法附近敌人", NONE);
                add(effects, skill, "slow_duration", "control_duration", UnreturningLeapSkill.SLOW_TICKS, "ticks", "SLOW_TICKS", "成功落地后合法附近敌人，名义时长未减韧性", REAL);
            }
            case WarBladeSkill ignored -> {
                add(effects, skill, "empowered_shield_bonus", "shield", WarBladeSkill.SHIELD_EMPOWERED_BONUS,
                        "ratio", "SHIELD_EMPOWERED_BONUS", "施放前豪烈势达到强化阈值时的额外护盾比例", NONE);
                add(effects, skill, "roar_radius", "range", WarBladeSkill.ROAR_RADIUS, "blocks", "ROAR_RADIUS", "震岳咆哮半径", NONE);
                add(effects, skill, "roar_slow_rate", "movement_slow", WarBladeSkill.ROAR_SLOW, "ratio", "ROAR_SLOW", "震岳咆哮减速比例", NONE);
                add(effects, skill, "roar_slow_duration", "control_duration", WarBladeSkill.ROAR_SLOW_TICKS, "ticks", "ROAR_SLOW_TICKS", "震岳咆哮减速时长", REAL);
                add(effects, skill, "valor_floor", "resource", WarBladeSkill.VALOR_FLOOR, "valor", "VALOR_FLOOR", "开启时豪烈势补足下限", NONE);
                add(effects, skill, "shield_duration", "shield_duration", WarBladeSkill.WINDOW_TICKS, "ticks", "WINDOW_TICKS", "开启横刀镇岳即授予", REAL);
                add(effects, skill, "bonus_window", "timing", WarBladeSkill.WINDOW_TICKS, "ticks", "WINDOW_TICKS", "6s战神态持续时长", REAL);
                add(effects, skill, "tenacity_bonus", "tenacity", WarBladeSkill.TENACITY_BONUS, "percent", "TENACITY_BONUS", "战神态额外韧性（并免疫减速）", NONE);
                add(effects, skill, "bonus_hits", "trigger", WarBladeSkill.BONUS_HITS, "hits", "BONUS_HITS", "本次战神态最多强化的范围横劈次数", NONE);
                add(effects, skill, "cleave_range", "range", WarBladeSkill.CLEAVE_RANGE, "blocks", "CLEAVE_RANGE", "战神态横劈范围", NONE);
                add(effects, skill, "cleave_valor", "resource", WarBladeSkill.CLEAVE_VALOR, "valor", "CLEAVE_VALOR", "每次横劈命中获得的豪烈势", NONE);
                add(effects, skill, "cleave_shatter", "shield_shatter", WarBladeSkill.CLEAVE_SHATTER_RATIO, "ratio", "CLEAVE_SHATTER_RATIO", "每次横劈结算前碎盾比例", NONE);
                add(effects, skill, "bonus_interval", "timing", WarBladeSkill.HIT_INTERVAL_TICKS, "ticks", "HIT_INTERVAL_TICKS", "相邻两次横劈的最短间隔", REAL);
            }
            default -> throw new IllegalArgumentException(skill.getId());
        }
    }

    private static void shared(JsonArray effects, AbilitySkill skill, String id, Number value,
                               String member, String condition) {
        effects.add(RosterSnapshot.effect(skill, id, "resource", field(value, "valor",
                source(ChixiaoValor.class, member), condition, "on_effect", NONE)));
    }

    private static void add(JsonArray effects, AbilitySkill skill, String id, String type, Object value,
                            String unit, String member, String condition, String clock) {
        Class<?> sourceClass = member.equals("UA_RECAST_WINDOW_TICKS") ? ChixiaoValor.class : skill.getClass();
        effects.add(RosterSnapshot.effect(skill, id, type, field(value, unit, source(sourceClass, member),
                condition, "on_effect", clock)));
    }
}
