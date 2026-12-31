package com.myriad.game;

import static com.myriad.game.RosterSnapshot.effect;
import static com.myriad.game.SnapshotJson.field;
import static com.myriad.game.SnapshotJson.gap;
import static com.myriad.game.SnapshotJson.source;

import com.google.gson.JsonArray;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.hanze.*;
import com.myriad.character.skills.lingyuan.*;
import com.myriad.combat.HeroProjectileTuning;

final class SwordFrostSkillEffects {
    private static final String REAL = "real_tick";
    private static final String ACTION = "action_tick";
    private static final String NONE = "not_timed";
    private static final String PULSE = "每次脉冲重新判定仍在范围内且视线通畅的合法敌人；间接伤害";
    private static final String SELF_SHIELD = "合法施放后授予自身模组护盾；同源取较高有效值";
    private static final String KNOCKED_OUT = "已提交资源后驻足蓄力，受眩晕、沉默或强制位移可中断";
    private static final String FIRST_TARGET = "每枚按实际发射朝向独立命中首敌；墙或风墙可截断";

    private SwordFrostSkillEffects() {}

    static String damageCondition(AbilitySkill skill, String id) {
        return switch (skill) {
            case SwordHeartSkill ignored -> "每第 3 次有效普攻化作 8 格穿透剑气，对沿途敌人造成一次间接魔法伤害并在首名受击目标身后落剑";
            case SwordResonanceSkill ignored -> "W 或大招一次性收回/消耗 ≥3 柄插地飞剑后，4 秒窗内下次有效普攻触发 6 格剑芒重斩魔法附伤";
            case CloudBreakSkill ignored -> "实际身体突进路径的扫掠命中同一敌人至多一次（法强转物理）；起手与首名敌方英雄身后各落 1 柄飞剑";
            case SwordMantleSkill ignored -> "动态 5 行动刻召回 22 格内全部插地飞剑贯穿沿途敌人，同目标后续每剑按 55% 结算，≥3 剑触发 1.2 秒剑锁禁锢";
            case SwordVolleySkill ignored -> "每 3 行动刻发射 1 柄穿透飞剑（共 3 柄），穿首名敌方英雄后继续飞行约 2.5 格插地；敌方风墙拦截则销毁不落剑";
            case SwordArraySkill ignored -> "阵上仍留有 ≥2 柄镇岳飞剑时每秒脉冲一次并减速 25%；间接魔法伤害";
            case ThousandSwordsSkill ignored -> id.equals("segment.sword")
                    ? "二段主动收阵或 4 秒到期自动聚心，将域心 16 格内全部插地飞剑直线拉向域心贯穿，同目标后续剑按 50% 结算，≥3 剑触发 1.2 秒剑锁"
                    : "剑域持续 4 秒每秒降下 1 轮剑雨并临时扩容至 8 剑；间接魔法伤害";
            case HeavenSwordSkill ignored -> "蓄力与落剑完成后按矩形相交结算一次魔法伤害；落剑瞬间吸收 22 格内插地飞剑（每剑 +10% 最高 +60%，≥3 剑拓宽至 4.5 格并眩晕 0.8 秒）";
            case FrostStacksSkill ignored -> "普攻对减速、寒霜或脆化敌人补霜。碎冰追加魔法伤害，同一游戏刻只返还一次 Q/W 冷却";
            case IceVolleySkill ignored -> FIRST_TARGET + "；每枚均挂 +1 层寒霜，第 3 枚重霜冰锥可触发碎冰或轰碎自家冰墙";
            case AbsoluteZeroSkill ignored -> "先碎墙扩圈，再同时引爆已脆化目标。每人至多受一次其他冰雕的溅射，最后结算冰爆及直接冻结";
            case GlacierLanceSkill ignored -> id.equals("segment.shatter")
                    ? "冰棱射穿自家冰墙/冰垒立刻将其轰碎，沿飞行方向炸出宽 6×深 7 格超级冰爆霰弹并挂 +2 层寒霜"
                    : "冰棱贯穿至多一次（墙或风墙截断）；命中脆化冰雕时主目标承受 140% 冰棱基础伤害，向身后 60°/6 格喷射未放大基础伤害的 50% 碎冰霰弹";
            case FrozenExpanseSkill ignored -> id.equals("segment.pulse")
                    ? PULSE + "，每跳挂 +1 层寒霜（3 秒冻成脆化冰雕）"
                    : "1.5 秒后可二段收阵，或 5 秒后自动收阵。先碎墙，锁定可见冰雕，先结算全部冰雕自身伤害再溅射";
            case WinterBastionSkill ignored -> "合法施放时施法者 5 格内可见敌人受到魔法伤害并直接冻成脆化冰雕，前方 4.5 格立起 8 格弧形玄冬冰垒";
            default -> throw new IllegalArgumentException("No damage for " + skill.getId() + "." + id);
        };
    }

    static String supportCondition(AbilitySkill skill) {
        return switch (skill) {
            case SwordResonanceSkill ignored -> "藏锋强化普攻命中时授予自身 3 秒护盾并返还 W 冷却 2 秒";
            case SwordMantleSkill ignored -> "至少召回 1 柄 22 格内插地飞剑后授予自身 4 秒护盾（每收回 1 剑额外 +20%，上限 6 剑 +120%）";
            case FrostShieldSkill ignored -> SELF_SHIELD + "；并在 12 格选点筑起宽 5×高 3 格玄霜冰墙（存活 3.5 秒）";
            case RimeSkinSkill ignored -> "冻结敌方英雄或触发碎冰爆裂时（10 秒内置冷却）授予自身 2.5 秒护盾；持任意护盾挨打反减速挂霜（同目标间隔 5 秒）";
            case WinterBastionSkill ignored -> "授予自身及范围内存活、非旁观、视线通畅的友方英雄，逐人结算";
            default -> throw new IllegalArgumentException("No support for " + skill.getId());
        };
    }

    static void add(JsonArray effects, AbilitySkill skill) {
        boolean control = true;
        switch (skill) {
            case SwordHeartSkill ignored -> {
                value(effects, skill, "hits_per_wave", "trigger", SwordHeartSkill.HITS_PER_WAVE, "hits", "HITS_PER_WAVE", "每第 3 次有效普攻触发穿透剑气并种剑", NONE);
                value(effects, skill, "wave_range", "range", SwordHeartSkill.WAVE_RANGE, "blocks", "WAVE_RANGE", "穿透剑气最大长度（遇实心墙截断）", NONE);
                value(effects, skill, "behind_offset", "range", SwordHeartSkill.BEHIND_OFFSET, "blocks", "BEHIND_OFFSET", "首名受击敌方目标身后落剑偏置", NONE);
                effects.add(effect(skill, "embedded_max", "resource_cap", field(EmbeddedSwords.BASE_MAX_SWORDS, "swords",
                        source(EmbeddedSwords.class, "BASE_MAX_SWORDS"), "常态场上插地飞剑上限（FIFO）", "效果结算", NONE)));
                effects.add(effect(skill, "embedded_lifetime", "timing", field(EmbeddedSwords.LIFETIME_TICKS, "ticks",
                        source(EmbeddedSwords.class, "LIFETIME_TICKS"), "插地飞剑真实留存时长", "效果结算", REAL)));
                control = false;
            }
            case SwordResonanceSkill ignored -> {
                value(effects, skill, "arc_range", "range", SwordResonanceSkill.ARC_RANGE, "blocks", "ARC_RANGE", "强化普攻剑芒重斩的半径", NONE);
                effects.add(effect(skill, "recall_threshold", "threshold", field(EmbeddedSwords.PB_TRIGGER_MIN_SWORDS, "swords",
                        source(EmbeddedSwords.class, "PB_TRIGGER_MIN_SWORDS"), "单次召回或消耗所需剑数", "触发藏锋", NONE)));
                value(effects, skill, "speed_per_sword", "movement_haste", SwordResonanceSkill.SPEED_PER_SWORD, "ratio", "SPEED_PER_SWORD", "每柄场上插地飞剑提供移速加成（上限 6 柄）", NONE);
                value(effects, skill, "max_speed_swords", "count", SwordResonanceSkill.MAX_SPEED_SWORDS, "swords", "MAX_SPEED_SWORDS", "移速加成计入上限", NONE);
                time(effects, skill, "ready_window", SwordResonanceSkill.READY_TICKS, "READY_TICKS", "一次性收回/消耗 ≥3 剑后藏锋窗口", REAL);
                shield(effects, skill, SwordResonanceSkill.SHIELD_TICKS);
                time(effects, skill, "w_cooldown_refund", SwordResonanceSkill.W_CD_REFUND_TICKS, "W_CD_REFUND_TICKS", "藏锋强化普攻命中返还 W 剩余冷却", REAL);
                control = false;
            }
            case CloudBreakSkill ignored -> {
                value(effects, skill, "behind_hero_offset", "range", CloudBreakSkill.BEHIND_HERO_OFFSET, "blocks", "BEHIND_HERO_OFFSET", "命中首名英雄后的插剑偏移", NONE);
                value(effects, skill, "dash_range", "displacement", CloudBreakSkill.DASH_RANGE, "blocks", "DASH_RANGE", "有效直线移动，障碍可提前截断", NONE);
                value(effects, skill, "dash_radius", "range", CloudBreakSkill.HIT_RADIUS, "blocks", "HIT_RADIUS", "传给共用扫掠判定的名义参数", NONE);
                time(effects, skill, "dash_duration", CloudBreakSkill.DASH_TICKS, "DASH_TICKS", "完成位移的名义行动刻数", ACTION);
                value(effects, skill, "sword_lock_cd_refund", "cooldown_refund", CloudBreakSkill.SWORD_LOCK_CD_REFUND, "ratio", "SWORD_LOCK_CD_REFUND", "W 触发剑锁禁锢时返还 Q 当前剩余冷却比例", NONE);
                control = false;
            }
            case SwordMantleSkill ignored -> {
                value(effects, skill, "max_shield_swords", "count", SwordMantleSkill.MAX_SHIELD_SWORDS, "swords", "MAX_SHIELD_SWORDS", "护盾加成计入的剑数上限", NONE);
                value(effects, skill, "lock_swords", "threshold", SwordMantleSkill.LOCK_SWORDS, "hits", "LOCK_SWORDS", "同一目标触发剑锁的穿身剑数", NONE);
                effects.add(effect(skill, "hit_radius", "range", field(EmbeddedSwords.RECALL_HIT_RADIUS, "blocks",
                        source(EmbeddedSwords.class, "RECALL_HIT_RADIUS"), "归剑与聚心的扫掠半径", "剑段穿身", NONE)));
                value(effects, skill, "recall_range", "range", SwordMantleSkill.RECALL_RANGE, "blocks", "RECALL_RANGE", "22 格内至少存在 1 柄插地飞剑方可施放", NONE);
                time(effects, skill, "recall_duration", SwordMantleSkill.RECALL_TICKS, "RECALL_TICKS", "动态追踪实时位置的归剑飞行时长", ACTION);
                value(effects, skill, "repeat_scale", "damage_multiplier", SwordMantleSkill.REPEAT_SCALE, "ratio", "REPEAT_SCALE", "同目标被多剑贯穿时的后续每剑倍率", NONE);
                value(effects, skill, "shield_bonus_per_sword", "shield_multiplier", SwordMantleSkill.SHIELD_BONUS_PER_SWORD, "ratio", "SHIELD_BONUS_PER_SWORD", "每收回 1 柄飞剑额外提升护盾（最高计 6 剑）", NONE);
                shield(effects, skill, SwordMantleSkill.SHIELD_TICKS);
                time(effects, skill, "guard_duration", SwordMantleSkill.GUARD_TICKS, "GUARD_TICKS", "受到非真实伤害时检查是否在此窗口", REAL);
                value(effects, skill, "incoming_rate", "incoming_damage_multiplier", SwordMantleSkill.INCOMING_RATE,
                        "ratio", "INCOMING_RATE", "窗口内已减抗的非真实伤害乘数，随后消耗护盾", NONE);
                value(effects, skill, "root_duration", "control_duration", SwordMantleSkill.LOCK_ROOT_TICKS, "ticks", "LOCK_ROOT_TICKS", "同目标被 ≥3 剑贯穿触发剑锁禁锢", REAL);
            }
            case SwordVolleySkill ignored -> {
                shot(effects, skill, SwordVolleySkill.RANGE, SwordVolleySkill.SPEED, SwordVolleySkill.HIT_RADIUS,
                        "每柄穿透飞剑按发射朝向独立飞行，穿首名英雄后再飞 2.5 格插地；风墙截断不落剑");
                time(effects, skill, "shot_gap", SwordVolleySkill.SHOT_GAP_TICKS, "SHOT_GAP_TICKS", "三柄逐枚发射", ACTION);
                value(effects, skill, "behind_hero_offset", "range", SwordVolleySkill.BEHIND_HERO_OFFSET, "blocks", "BEHIND_HERO_OFFSET", "穿透首名敌方英雄后的延飞插地距离", NONE);
                control = false;
            }
            case SwordArraySkill ignored -> {
                pointField(effects, skill, SwordArraySkill.POINT_RANGE, SwordArraySkill.RADIUS, SwordArraySkill.PULSE_TICKS, SwordArraySkill.DURATION_TICKS);
                value(effects, skill, "formation_swords", "count", SwordArraySkill.FORMATION_SWORDS, "swords", "FORMATION_SWORDS", "落地在 4 格圆周对称插下的实体镇岳飞剑数", NONE);
                value(effects, skill, "min_active_swords", "threshold", SwordArraySkill.MIN_ACTIVE_SWORDS, "swords", "MIN_ACTIVE_SWORDS", "阵剑剩余不足该值时剑阵提前收阵", NONE);
                slow(effects, skill, SwordArraySkill.SLOW, SwordArraySkill.SLOW_TICKS, PULSE);
            }
            case ThousandSwordsSkill ignored -> {
                value(effects, skill, "outer_radius", "range", ThousandSwordsSkill.OUTER_RING_RADIUS, "blocks", "OUTER_RING_RADIUS", "外圈落剑与域心的距离", NONE);
                value(effects, skill, "lock_swords", "threshold", ThousandSwordsSkill.LOCK_SWORDS, "hits", "LOCK_SWORDS", "聚心触发剑锁的穿身剑数", NONE);
                pointField(effects, skill, ThousandSwordsSkill.POINT_RANGE, ThousandSwordsSkill.RADIUS, ThousandSwordsSkill.PULSE_TICKS, ThousandSwordsSkill.DURATION_TICKS);
                value(effects, skill, "outer_swords", "count", ThousandSwordsSkill.OUTER_SWORDS, "swords", "OUTER_SWORDS", "展开瞬间于外圈对称插下的实体飞剑数", NONE);
                value(effects, skill, "temp_cap", "resource_cap", ThousandSwordsSkill.TEMP_CAP, "swords", "TEMP_CAP", "剑域存续期间插地飞剑临时上限", NONE);
                time(effects, skill, "recast_delay", ThousandSwordsSkill.RECAST_DELAY_TICKS, "RECAST_DELAY_TICKS", "展开后允许二段主动聚心的最短延迟", REAL);
                value(effects, skill, "converge_range", "range", ThousandSwordsSkill.CONVERGE_RANGE, "blocks", "CONVERGE_RANGE", "收阵聚心拉回插地飞剑的最大距离", NONE);
                value(effects, skill, "repeat_scale", "damage_multiplier", ThousandSwordsSkill.REPEAT_SCALE, "ratio", "REPEAT_SCALE", "聚心多剑同穿后续每剑倍率", NONE);
                value(effects, skill, "root_duration", "control_duration", ThousandSwordsSkill.LOCK_ROOT_TICKS, "ticks", "LOCK_ROOT_TICKS", "聚心被 ≥3 剑贯穿触发剑锁禁锢", REAL);
            }
            case HeavenSwordSkill ignored -> {
                value(effects, skill, "absorb_range", "range", HeavenSwordSkill.ABSORB_RANGE, "blocks", "ABSORB_RANGE", "下劈瞬间吸收飞剑的最大距离", NONE);
                value(effects, skill, "max_damage_swords", "count", HeavenSwordSkill.MAX_DAMAGE_SWORDS, "swords", "MAX_DAMAGE_SWORDS", "增伤计入的飞剑上限", NONE);
                value(effects, skill, "enhance_swords", "threshold", HeavenSwordSkill.ENHANCE_MIN_SWORDS, "swords", "ENHANCE_MIN_SWORDS", "满足剑数后拓宽并眩晕", NONE);
                value(effects, skill, "chop_range", "range", HeavenSwordSkill.REACH, "blocks", "REACH", "从起手点向前的实际矩形长度", NONE);
                value(effects, skill, "chop_width", "range", HeavenSwordSkill.WIDTH, "blocks", "WIDTH", "0-2 剑基线宽度（≥3 剑拓宽至 4.5 格）", NONE);
                value(effects, skill, "enhanced_width", "range", HeavenSwordSkill.ENHANCED_WIDTH, "blocks", "ENHANCED_WIDTH", "融合 ≥3 柄飞剑后的拓宽宽度", NONE);
                value(effects, skill, "damage_bonus_per_sword", "damage_multiplier", HeavenSwordSkill.DAMAGE_BONUS_PER_SWORD, "ratio", "DAMAGE_BONUS_PER_SWORD", "落剑每融合 1 柄 22 格内飞剑额外增伤（最高 6 剑 +60%）", NONE);
                time(effects, skill, "charge", HeavenSwordSkill.CHARGE_TICKS, "CHARGE_TICKS", KNOCKED_OUT, ACTION);
                time(effects, skill, "chop", HeavenSwordSkill.CHOP_TICKS, "CHOP_TICKS", "开始挥落后的相同行动封锁；结束才结算", ACTION);
                value(effects, skill, "stun_duration", "control_duration", HeavenSwordSkill.STUN_TICKS, "ticks", "STUN_TICKS", "融合 ≥3 柄飞剑命中附加震岳眩晕", REAL);
            }
            case FrostStacksSkill ignored -> {
                value(effects, skill, "stacks", "trigger", FrostStacksSkill.STACKS, "stack", "STACKS", "每目标独立 3 层寒霜冻成脆化冰雕", NONE);
                time(effects, skill, "basic_icd", FrostStacksSkill.BASIC_ICD_TICKS, "BASIC_ICD_TICKS", "普攻对减速或寒霜目标补霜间隔", REAL);
                time(effects, skill, "cd_refund", FrostStacksSkill.CD_REFUND_TICKS, "CD_REFUND_TICKS", "每刻首次碎冰返还 Q 与 W 冷却，小兵和空墙同样适用", REAL);
                time(effects, skill, "refund_interval", FrostStacksSkill.REFUND_INTERVAL_TICKS, "REFUND_INTERVAL_TICKS", "同一施法者的所有碎冰共享最短返还间隔", REAL);
                frost(effects, skill, "shatter_base", FrostShatter.SHATTER_BASE, "hp", "SHATTER_BASE", "所有分支共享的一级碎冰基础伤害", NONE);
                frost(effects, skill, "shatter_per_level", FrostShatter.SHATTER_PER_LEVEL, "hp_per_level", "SHATTER_PER_LEVEL", "碎冰随英雄等级增加的基础伤害", NONE);
                frost(effects, skill, "shatter_spell_scale", FrostShatter.SHATTER_SPELL_SCALE, "ratio", "SHATTER_SPELL_SCALE", "基础碎冰的总法强系数", NONE);
                frost(effects, skill, "splash_ratio", FrostShatter.SHATTER_SPLASH_RATIO, "ratio", "SHATTER_SPLASH_RATIO", "冰雕对相邻敌人的溅射比例", NONE);
                frost(effects, skill, "splash_radius", FrostShatter.SHATTER_SPLASH_RADIUS, "blocks", "SHATTER_SPLASH_RADIUS", "以碎裂冰雕为中心，受地形遮挡", NONE);
                frost(effects, skill, "immunity_slow_rate", FrostShatter.IMMUNITY_SLOW_RATE, "ratio", "IMMUNITY_SLOW_RATE", "禁锢免疫期间再满层的减速比例", NONE);
                frost(effects, skill, "immunity_slow_duration", FrostShatter.IMMUNITY_SLOW_TICKS, "ticks", "IMMUNITY_SLOW_TICKS", "禁锢免疫期间再满层的减速持续时间", REAL);
                time(effects, skill, "stack_window", FrostStacksSkill.STACK_WINDOW_TICKS, "STACK_WINDOW_TICKS", "有效叠层刷新；超过末刻清空", REAL);
                time(effects, skill, "brittle_window", FrostStacksSkill.BRITTLE_TICKS, "BRITTLE_TICKS", "冻结后可被重击碎冰的脆化持续时长", REAL);
                time(effects, skill, "immunity", FrostStacksSkill.IMMUNITY_TICKS, "IMMUNITY_TICKS", "冻结禁锢免疫窗（窗内满层仍挂脆化但转 25% 减速）", REAL);
                root(effects, skill, FrostStacksSkill.ROOT_TICKS, "3 层寒霜冻成脆化冰雕（韧性折减前）");
            }
            case RimeSkinSkill ignored -> {
                shield(effects, skill, RimeSkinSkill.SHIELD_TICKS);
                time(effects, skill, "internal_cooldown", RimeSkinSkill.COOLDOWN_TICKS, "COOLDOWN_TICKS", "冻结英雄或碎冰触发护盾的内置冷却", REAL);
                time(effects, skill, "retaliate_icd", RimeSkinSkill.RETALIATE_ICD_TICKS, "RETALIATE_ICD_TICKS", "持盾受敌方英雄攻击反挂寒霜间隔", REAL);
                slow(effects, skill, RimeSkinSkill.SLOW, RimeSkinSkill.SLOW_TICKS, "持任意护盾受敌方英雄攻击反手减速并挂 +1 层寒霜");
            }
            case IceVolleySkill ignored -> {
                shot(effects, skill, IceVolleySkill.RANGE, IceVolleySkill.SPEED, IceVolleySkill.HIT_RADIUS, FIRST_TARGET);
                time(effects, skill, "shot_gap", IceVolleySkill.SHOT_GAP_TICKS, "SHOT_GAP_TICKS", "三枚逐枚发射；每枚叠 +1 层寒霜，末锥可碎冰/轰墙", ACTION);
                slow(effects, skill, IceVolleySkill.SLOW, IceVolleySkill.SLOW_TICKS, "冰锥命中合法敌人");
            }
            case FrostShieldSkill ignored -> {
                effects.add(effect(skill, "wall_half_depth", "range", field(IceBarriers.WALL_HALF_DEPTH, "blocks",
                        source(IceBarriers.class, "WALL_HALF_DEPTH"), "冰墙与冰垒面板的半厚度", "碰撞判定", NONE)));
                effects.add(effect(skill, "collapse_radius", "range", field(IceBarriers.SHATTER_RADIUS, "blocks",
                        source(IceBarriers.class, "SHATTER_RADIUS"), "普通碎墙从面板边界向外扩散的半径", "碎墙结算", NONE)));
                value(effects, skill, "point_range", "range", FrostShieldSkill.POINT_RANGE, "blocks", "POINT_RANGE", "筑起实体玄霜冰墙的地面选点范围", NONE);
                value(effects, skill, "wall_width", "range", FrostShieldSkill.WALL_WIDTH, "blocks", "WALL_WIDTH", "玄霜冰墙宽度（阻挡敌方行走与地面突进，友军可穿）", NONE);
                time(effects, skill, "wall_duration", FrostShieldSkill.WALL_TICKS, "WALL_TICKS", "实体玄霜冰墙存续时长", REAL);
                shield(effects, skill, FrostShieldSkill.SHIELD_TICKS);
                closeRange(effects, skill, FrostShieldSkill.RADIUS, "冰墙落点周围挂霜减速范围");
                slow(effects, skill, FrostShieldSkill.SLOW, FrostShieldSkill.SLOW_TICKS, "冰墙升起时墙周敌人减速并挂 +1 层寒霜");
            }
            case AbsoluteZeroSkill ignored -> {
                point(effects, skill, AbsoluteZeroSkill.POINT_RANGE, AbsoluteZeroSkill.RADIUS);
                frost(effects, skill, "splash_limit", 1, "hits", "shatterAbsoluteZero", "本次施法每个受击者的冰雕溅射上限，墙体与自身脆化独立结算", NONE);
                value(effects, skill, "expanded_radius", "range", AbsoluteZeroSkill.EXPANDED_RADIUS, "blocks", "EXPANDED_RADIUS", "覆盖轰碎自家冰墙/冰垒后的扩大爆炸半径", NONE);
                time(effects, skill, "windup", AbsoluteZeroSkill.WINDUP_TICKS, "WINDUP_TICKS", KNOCKED_OUT, ACTION);
                root(effects, skill, AbsoluteZeroSkill.ROOT_TICKS, "蓄力结束直接冻成脆化冰雕（若已脆化先触发碎冰）");
            }
            case GlacierLanceSkill ignored -> {
                value(effects, skill, "brittle_primary_multiplier", "damage_multiplier", GlacierLanceSkill.BRITTLE_PRIMARY_MULTIPLIER, "ratio", "BRITTLE_PRIMARY_MULTIPLIER", "脆化主目标冰棱基础伤害倍率；被动额外伤仍只计一次", NONE);
                value(effects, skill, "cone_ratio", "damage_multiplier", GlacierLanceSkill.CONE_RATIO, "ratio", "CONE_RATIO", "脆化目标身后霰弹相对基础伤害的倍率", NONE);
                shot(effects, skill, GlacierLanceSkill.RANGE, GlacierLanceSkill.SPEED, GlacierLanceSkill.HIT_RADIUS, "冰棱贯穿敌阵与自家冰墙；墙和风墙可截断");
                value(effects, skill, "cone_range", "range", GlacierLanceSkill.CONE_RANGE, "blocks", "CONE_RANGE", "命中脆化冰雕后向身后 60° 喷射 50% 碎冰霰弹并挂 +2 层寒霜", NONE);
                slow(effects, skill, GlacierLanceSkill.SLOW, GlacierLanceSkill.SLOW_TICKS, "每个实际碰到的敌人");
            }
            case FrozenExpanseSkill ignored -> {
                effects.add(effect(skill, "collapse_order", "shatter", field("walls_then_primaries_then_splashes", "rule",
                        source(FrostShatter.class, "shatterArea"), "碎墙后锁定可见冰雕，先结算全部主伤害，再逐次溅射。溅射新冻成的冰雕留到下次",
                        "千里冰封收阵", NONE)));
                frost(effects, skill, "overlap_scale", FrostShatter.UA_OVERLAP_SCALE, "ratio", "UA_OVERLAP_SCALE", "收阵时碎墙、冰雕自身伤害和溅射合计，同一目标第 2 次及以后每次的伤害倍率", NONE);
                pointField(effects, skill, FrozenExpanseSkill.POINT_RANGE, FrozenExpanseSkill.RADIUS, FrozenExpanseSkill.PULSE_TICKS, FrozenExpanseSkill.DURATION_TICKS);
                time(effects, skill, "recast_delay", FrozenExpanseSkill.RECAST_DELAY_TICKS, "RECAST_DELAY_TICKS", "展开后允许二段主动引爆的最短延迟", REAL);
                slow(effects, skill, FrozenExpanseSkill.SLOW, FrozenExpanseSkill.SLOW_TICKS, PULSE);
            }
            case WinterBastionSkill ignored -> {
                value(effects, skill, "bastion_offset", "range", WinterBastionSkill.BASTION_OFFSET, "blocks", "BASTION_OFFSET", "冰垒中心相对施法者的前方距离", NONE);
                time(effects, skill, "bastion_duration", WinterBastionSkill.BASTION_TICKS, "BASTION_TICKS", "冰垒存续时长", REAL);
                value(effects, skill, "ally_radius", "range", WinterBastionSkill.ALLY_RADIUS, "blocks", "ALLY_RADIUS", supportCondition(skill), NONE);
                value(effects, skill, "enemy_radius", "range", WinterBastionSkill.ENEMY_RADIUS, "blocks", "ENEMY_RADIUS", damageCondition(skill, "damage"), NONE);
                value(effects, skill, "bastion_width", "range", WinterBastionSkill.BASTION_WIDTH, "blocks", "BASTION_WIDTH", "前方 4.5 格拔地而起的弧形玄冬冰垒宽度（友军可穿）", NONE);
                shield(effects, skill, WinterBastionSkill.SHIELD_TICKS);
                root(effects, skill, WinterBastionSkill.ROOT_TICKS, "震伤周围 5 格敌人并直接冻成脆化冰雕");
            }
            default -> throw new IllegalArgumentException(skill.getId());
        }
        if (!control) unavailable(effects, skill, "control");
        if (skill.damageFormulas().isEmpty()) unavailable(effects, skill, "damage");
        if (skill.supportAmounts().isEmpty()) unavailable(effects, skill, "shield");
        unavailable(effects, skill, "heal");
    }

    private static void frost(JsonArray effects, AbilitySkill skill, String id, Number value,
                              String unit, String member, String condition, String clock) {
        effects.add(effect(skill, id, "shatter", field(value, unit, source(FrostShatter.class, member),
                condition, "碎冰结算", clock)));
    }

    private static void pointField(JsonArray effects, AbilitySkill skill, double reach, double radius, int period, int duration) {
        point(effects, skill, reach, radius);
        time(effects, skill, "pulse_interval", period, "PULSE_TICKS", "第一个完整间隔才结算首次伤害", REAL);
        time(effects, skill, "field_duration", duration, "DURATION_TICKS", "最后一跳在字段结束刻", REAL);
    }

    private static void point(JsonArray effects, AbilitySkill skill, double reach, double radius) {
        value(effects, skill, "point_range", "range", reach, "blocks", "POINT_RANGE", "施放者确认的合法地面选点范围", NONE);
        value(effects, skill, "radius", "range", radius, "blocks", "RADIUS", "从确认时的固定区心测量三维距离", NONE);
    }

    private static void closeRange(JsonArray effects, AbilitySkill skill, double radius, String condition) {
        value(effects, skill, "radius", "range", radius, "blocks", "RADIUS", condition, NONE);
    }

    private static void shot(JsonArray effects, AbilitySkill skill, double reach, double speed, double radius, String condition) {
        value(effects, skill, "projectile_range", "range", reach, "blocks", "RANGE", condition, NONE);
        value(effects, skill, "projectile_speed", "projectile_speed", speed * HeroProjectileTuning.SPEED,
                "blocks_per_tick", "SPEED", "乘通用英雄弹体速度系数；原始未缓时推进", ACTION);
        value(effects, skill, "projectile_padding", "projectile_padding", radius * HeroProjectileTuning.ENTITY_PADDING,
                "blocks", "HIT_RADIUS", "乘英雄弹体扩张系数后的额外判定箱", NONE);
    }

    private static void slow(JsonArray effects, AbilitySkill skill, float amount, int ticks, String condition) {
        value(effects, skill, "movement_rate", "movement_slow", 1.0f - amount, "ratio", "SLOW", condition, NONE);
        value(effects, skill, "slow_duration", "control_duration", ticks, "ticks", "SLOW_TICKS", condition, REAL);
    }

    private static void root(JsonArray effects, AbilitySkill skill, int ticks, String condition) {
        value(effects, skill, "root_duration", "control_duration", ticks, "ticks", "ROOT_TICKS", condition, REAL);
    }

    private static void shield(JsonArray effects, AbilitySkill skill, int ticks) {
        value(effects, skill, "shield_duration", "shield_duration", ticks, "ticks", "SHIELD_TICKS", supportCondition(skill), REAL);
    }

    private static void time(JsonArray effects, AbilitySkill skill, String id, int ticks, String member, String condition, String clock) {
        value(effects, skill, id, "timing", ticks, "ticks", member, condition, clock);
    }

    private static void value(JsonArray effects, AbilitySkill skill, String id, String type, Object value,
                              String unit, String member, String condition, String clock) {
        effects.add(effect(skill, id, type, field(value, unit, source(skill.getClass(), member), condition, "效果结算", clock)));
    }

    private static void unavailable(JsonArray effects, AbilitySkill skill, String type) {
        effects.add(effect(skill, type, type, gap("not_applicable", "not_applicable", source(skill.getClass(), "release"),
                "独立技能定义", "技能结算", NONE, "该候选没有该效果")));
    }
}
