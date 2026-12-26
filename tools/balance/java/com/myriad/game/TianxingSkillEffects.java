package com.myriad.game;

import static com.myriad.game.SnapshotJson.field;
import static com.myriad.game.SnapshotJson.source;

import com.google.gson.JsonArray;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.tianxing.NineThunderSkill;
import com.myriad.character.skills.tianxing.ThunderArcSkill;
import com.myriad.character.skills.tianxing.ThunderBlinkSkill;
import com.myriad.character.skills.tianxing.ThunderCircuit;
import com.myriad.character.skills.tianxing.ThunderGuardSkill;
import com.myriad.character.skills.tianxing.ThunderJudgmentSkill;
import com.myriad.character.skills.tianxing.ThunderResonanceSkill;
import com.myriad.character.skills.tianxing.ThunderSlashSkill;
import com.myriad.character.skills.tianxing.ThunderThirdStrikeSkill;
import com.myriad.combat.HeroProjectileTuning;

final class TianxingSkillEffects {
    private static final String REAL = "real_tick";
    private static final String ACTION = "action_tick";
    private static final String NONE = "not_timed";

    private TianxingSkillEffects() {}

    static String damageCondition(AbilitySkill skill, String id) {
        return switch (skill) {
            case ThunderThirdStrikeSkill ignored -> id.endsWith(".splash")
                    ? "4 秒内任意目标第 3 次有效普攻挂 +1 感电，并向 6 格内其他感电敌人溅射魔法伤害，不足 2 个时可连至雷楔（仅连线，溅射不计层）"
                    : "每次触发 3 层感电「雷劫麻痹」时追加真实伤害并获得 3 秒 +20% 攻速";
            case ThunderResonanceSkill ignored -> id.endsWith(".splash")
                    ? "消耗 5.5 格远程雷电剑弧后，向目标 6 格内其他感电敌人溅射 50% 魔法伤害，不足 2 个时可连至雷楔（仅连线）"
                    : "主动技能触发电路串联（≥2 节点）或雷劫麻痹后，4 秒窗内下次有效普攻附伤并挂 +1 感电、回蓝 35、返 W 冷却 1.5 秒";
            case ThunderBlinkSkill ignored -> "合法立体落点完成闪烁后，3 格内敌人各受一次法强转物理伤害并挂 +1 感电，同时在落点埋下 1 枚雷楔";
            case ThunderArcSkill ignored -> id.endsWith(".chain")
                    ? "命中敌人或己方雷楔后，沿 9 格无遮挡感电敌人与雷楔 BFS 串联跳跃（按主电弧原始伤害的 40% 结算法术传导、45% 结算雷楔法术折返，各挂 +1 感电）"
                    : "6 行动刻蓄力掷出 18 格电弧命中的首个敌方目标（亦可直接射中己方雷楔触发绕墙/绕风墙导电）";
            case ThunderGuardSkill ignored -> "4 秒内每秒对 4.5 格敌人放电并挂 +1 感电，同时与 9 格内己方雷楔连线使雷楔爆开 3.5 格 50% 磁暴电波";
            case ThunderSlashSkill ignored -> "10 行动刻蓄力 20 格穿透剑气挂 +1 感电；穿过己方雷楔立刻超载引爆（60% 9 格串联）；对 ≥2 层感电目标 +25% 伤害；首名英雄身后埋 1 枚雷楔";
            case NineThunderSkill ignored -> "14 格选点 5.5 格雷阵落雷 6 道挂 +1 感电（首道阵心埋楔、末击禁锢）；第 1/3/6 道同步向 20 格内己方雷楔与带感电敌方英雄召下 55% 副天雷";
            case ThunderJudgmentSkill ignored -> id.endsWith(".splash")
                    ? "出手瞬间引爆 16 格内所有己方雷楔（4.5 格魔法余震并消耗雷楔）与带感电目标，每层感电追加 +18% 伤害"
                    : "12 行动刻蓄力后 120° 半径 8 格扇形法强转物理重击并眩晕 0.8 秒（带感电目标每层 +18% 伤害且眩晕延长至 1.1 秒）";
            default -> throw new IllegalArgumentException(skill.getId());
        };
    }

    static void add(JsonArray effects, AbilitySkill skill) {
        switch (skill) {
            case ThunderThirdStrikeSkill ignored -> {
                add(effects, skill, "hit_count", "trigger", ThunderThirdStrikeSkill.REQUIRED_HITS, "hits", "REQUIRED_HITS", "4 秒内任意目标累计有效普攻次数", NONE);
                add(effects, skill, "hit_window", "timing", ThunderThirdStrikeSkill.HIT_WINDOW, "ticks", "HIT_WINDOW", "两次有效普攻最大间隔", REAL);
                add(effects, skill, "splash_radius", "range", ThunderThirdStrikeSkill.SPLASH_RADIUS, "blocks", "SPLASH_RADIUS", "从主目标查找其他感电敌人或雷楔", NONE);
                add(effects, skill, "splash_limit", "trigger", ThunderThirdStrikeSkill.SPLASH_LIMIT, "targets", "SPLASH_LIMIT", "单次溅射上限", NONE);
                add(effects, skill, "paralysis_attack_speed", "attack_speed", ThunderThirdStrikeSkill.AS_BONUS, "ratio", "AS_BONUS", "每次触发雷劫麻痹获得攻速加成", NONE);
                add(effects, skill, "paralysis_attack_speed_duration", "timing", ThunderThirdStrikeSkill.AS_TICKS, "ticks", "AS_TICKS", "雷劫麻痹攻速持续时长", REAL);
                addCircuitShared(effects, skill);
            }
            case ThunderResonanceSkill ignored -> {
                add(effects, skill, "ready_window", "timing", ThunderResonanceSkill.READY_WINDOW, "ticks", "READY_WINDOW", "电路串联或雷劫麻痹后强化普攻窗口", REAL);
                add(effects, skill, "internal_cooldown", "timing", ThunderResonanceSkill.INTERNAL_COOLDOWN, "ticks", "INTERNAL_COOLDOWN", "雷刃共鸣触发内置冷却", REAL);
                add(effects, skill, "arc_range", "range", ThunderResonanceSkill.ARC_RANGE, "blocks", "ARC_RANGE", "远程雷电剑弧攻击距离", NONE);
                add(effects, skill, "splash_radius", "range", ThunderResonanceSkill.SPLASH_RADIUS, "blocks", "SPLASH_RADIUS", "感电目标/雷楔溅射半径", NONE);
                add(effects, skill, "splash_limit", "trigger", ThunderResonanceSkill.SPLASH_LIMIT, "targets", "SPLASH_LIMIT", "单次溅射上限", NONE);
                add(effects, skill, "mana_restore", "mana_restore", ThunderResonanceSkill.MANA_RESTORE, "mana", "MANA_RESTORE", "消耗共鸣强化普攻回复法力", NONE);
                add(effects, skill, "w_cooldown_refund", "cooldown_refund", ThunderResonanceSkill.W_CD_REFUND_TICKS, "ticks", "W_CD_REFUND_TICKS", "消耗共鸣返还 W 当前剩余冷却", REAL);
            }
            case ThunderBlinkSkill ignored -> {
                add(effects, skill, "range", "range", ThunderBlinkSkill.HORIZONTAL, "blocks", "HORIZONTAL", "水平最大距离，需要可见且有支撑的落点", NONE);
                add(effects, skill, "maximum_rise", "range", ThunderBlinkSkill.RISE, "blocks", "RISE", "最大垂直上升距离", NONE);
                add(effects, skill, "maximum_drop", "range", ThunderBlinkSkill.DROP, "blocks", "DROP", "最大垂直下降距离", NONE);
                add(effects, skill, "radius", "range", ThunderBlinkSkill.IMPACT_RADIUS, "blocks", "IMPACT_RADIUS", "实际闪烁落点至敌人距离，同时落点埋 1 枚雷楔", NONE);
            }
            case ThunderArcSkill ignored -> {
                projectile(effects, skill, ThunderArcSkill.RANGE, ThunderArcSkill.SPEED, ThunderArcSkill.RADIUS, ThunderArcSkill.WINDUP);
                add(effects, skill, "chain_radius", "range", ThunderArcSkill.CHAIN_RADIUS, "blocks", "CHAIN_RADIUS", "9 格高压串联电路可视跳跃半径", NONE);
                add(effects, skill, "max_chain_nodes", "count", ThunderArcSkill.MAX_CHAIN_NODES, "nodes", "MAX_CHAIN_NODES", "单次 BFS 电路串联节点上限", NONE);
                add(effects, skill, "wedge_relay_ratio", "damage_multiplier", ThunderArcSkill.WEDGE_RELAY_RATIO, "ratio", "WEDGE_RELAY_RATIO", "参与电路的雷楔向 9 格最近敌人折返电弧威力倍率", NONE);
                add(effects, skill, "movement_rate", "movement_multiplier", 1 - ThunderArcSkill.SLOW_RATE, "ratio", "SLOW_RATE", "首个碰撞目标剩余移动倍率", NONE);
                add(effects, skill, "slow_duration", "control_duration", ThunderArcSkill.SLOW_TICKS, "ticks", "SLOW_TICKS", "首个碰撞目标名义减速时长", REAL);
            }
            case ThunderGuardSkill ignored -> {
                add(effects, skill, "guard_duration", "timing", ThunderGuardSkill.GUARD_TICKS, "ticks", "GUARD_TICKS", "施放后施法者携带雷环和非真伤减伤", REAL);
                add(effects, skill, "pulse_interval", "timing", ThunderGuardSkill.PULSE_INTERVAL, "ticks", "PULSE_INTERVAL", "施放后首次与后续脉冲间隔", REAL);
                add(effects, skill, "radius", "range", ThunderGuardSkill.PULSE_RADIUS, "blocks", "PULSE_RADIUS", "每次结算时以施法者为中心", NONE);
                add(effects, skill, "wedge_link_range", "range", ThunderGuardSkill.WEDGE_LINK_RANGE, "blocks", "WEDGE_LINK_RANGE", "每次脉冲自动连线的己方雷楔半径", NONE);
                add(effects, skill, "wedge_burst_radius", "range", ThunderGuardSkill.WEDGE_BURST_RADIUS, "blocks", "WEDGE_BURST_RADIUS", "雷楔同步爆开磁暴电波半径", NONE);
                add(effects, skill, "wedge_burst_ratio", "damage_multiplier", ThunderGuardSkill.WEDGE_BURST_RATIO, "ratio", "WEDGE_BURST_RATIO", "雷楔磁暴相对主脉冲的威力倍率", NONE);
                add(effects, skill, "paralysis_haste_rate", "movement_haste", ThunderGuardSkill.PARALYSIS_HASTE_RATE, "ratio", "PARALYSIS_HASTE_RATE", "护体期间触发雷劫麻痹获得的移速爆发", NONE);
                add(effects, skill, "paralysis_haste_duration", "timing", ThunderGuardSkill.PARALYSIS_HASTE_TICKS, "ticks", "PARALYSIS_HASTE_TICKS", "雷劫麻痹移速爆发时长", REAL);
                effects.add(RosterSnapshot.effect(skill, "damage_taken_rate", "damage_multiplier",
                        field(AbilityRuntime.GUARD_15_DAMAGE_TAKEN, "ratio",
                                source(AbilityRuntime.class, "GUARD_15_DAMAGE_TAKEN"), "雷环期间物理与魔法来伤", "on_effect", NONE)));
            }
            case ThunderSlashSkill ignored -> {
                projectile(effects, skill, ThunderSlashSkill.RANGE, ThunderSlashSkill.SPEED, ThunderSlashSkill.RADIUS, ThunderSlashSkill.WINDUP);
                add(effects, skill, "root_duration", "control_duration", ThunderSlashSkill.ROOT_TICKS, "ticks", "ROOT_TICKS", "剑气接触的首个合法敌方英雄", REAL);
                add(effects, skill, "charged_bonus_rate", "damage_multiplier", ThunderSlashSkill.CHARGED_BONUS_RATE, "ratio", "CHARGED_BONUS_RATE", "命中已带 ≥2 层感电目标的额外伤害倍率", NONE);
                add(effects, skill, "overload_ratio", "damage_multiplier", ThunderSlashSkill.OVERLOAD_RATIO, "ratio", "OVERLOAD_RATIO", "穿过己方雷楔超载引爆时的 9 格串联威力倍率", NONE);
            }
            case NineThunderSkill ignored -> {
                add(effects, skill, "range", "range", NineThunderSkill.RANGE, "blocks", "RANGE", "合法所选落点距离", NONE);
                add(effects, skill, "radius", "range", NineThunderSkill.RADIUS, "blocks", "RADIUS", "以固定落点为中心判定每次落雷", NONE);
                add(effects, skill, "warning", "timing", NineThunderSkill.WARNING_TICKS, "ticks", "WARNING_TICKS", "施放至首击真实刻", REAL);
                add(effects, skill, "strike_interval", "timing", NineThunderSkill.STRIKE_INTERVAL, "ticks", "STRIKE_INTERVAL", "两次落雷的真实刻间隔", REAL);
                add(effects, skill, "strikes", "trigger", NineThunderSkill.STRIKES, "hits", "STRIKES", "单次施放的落雷次数", NONE);
                add(effects, skill, "root_duration", "control_duration", NineThunderSkill.ROOT_TICKS, "ticks", "ROOT_TICKS", "最后一击结算范围内的合法敌人", REAL);
                add(effects, skill, "resonance_range", "range", NineThunderSkill.RESONANCE_RANGE, "blocks", "RESONANCE_RANGE", "第 1/3/6 道天雷全域共振搜寻半径", NONE);
                add(effects, skill, "resonance_ratio", "damage_multiplier", NineThunderSkill.RESONANCE_RATIO, "ratio", "RESONANCE_RATIO", "连锁副天雷威力倍率", NONE);
            }
            case ThunderJudgmentSkill ignored -> {
                add(effects, skill, "windup", "timing", ThunderJudgmentSkill.WINDUP, "ticks", "WINDUP", "起手期间可转向且可被打断", ACTION);
                add(effects, skill, "range", "range", ThunderJudgmentSkill.RANGE, "blocks", "RANGE", "结算时扇面半径", NONE);
                add(effects, skill, "angle", "angle", ThunderJudgmentSkill.ANGLE, "degrees", "ANGLE", "结算时扇面全角", NONE);
                add(effects, skill, "stun_duration", "control_duration", ThunderJudgmentSkill.STUN, "ticks", "STUN", "结算时扇面内的合法敌人基础眩晕", REAL);
                add(effects, skill, "charged_stun_duration", "control_duration", ThunderJudgmentSkill.CHARGED_STUN, "ticks", "CHARGED_STUN", "扇面内原本带感电目标的延长眩晕", REAL);
                add(effects, skill, "detonate_range", "range", ThunderJudgmentSkill.DETONATE_RANGE, "blocks", "DETONATE_RANGE", "出手瞬间引爆己方雷楔与感电目标的最大半径", NONE);
                add(effects, skill, "wedge_burst_radius", "range", ThunderJudgmentSkill.WEDGE_BURST_RADIUS, "blocks", "WEDGE_BURST_RADIUS", "每枚雷楔炸裂余震半径", NONE);
                add(effects, skill, "bonus_per_charged", "damage_multiplier", ThunderJudgmentSkill.BONUS_PER_CHARGED, "ratio", "BONUS_PER_CHARGED", "每消耗 1 层感电提升的裁决/引爆伤害倍率", NONE);
            }
            default -> throw new IllegalArgumentException(skill.getId());
        }
    }

    private static void addCircuitShared(JsonArray effects, AbilitySkill skill) {
        effects.add(RosterSnapshot.effect(skill, "charged_cap", "resource_cap",
                field(ThunderCircuit.MAX_CHARGED, "stack", source(ThunderCircuit.class, "MAX_CHARGED"),
                        "同一施法者叠满感电触发麻痹，触发后清零", "on_effect", NONE)));
        effects.add(RosterSnapshot.effect(skill, "paralysis_base", "scaling",
                field(ThunderCircuit.PARALYSIS_BASE, "hp", source(ThunderCircuit.class, "PARALYSIS_BASE"),
                        "雷劫麻痹的一级基础法术伤害", "on_effect", NONE)));
        effects.add(RosterSnapshot.effect(skill, "paralysis_per_level", "scaling",
                field(ThunderCircuit.PARALYSIS_PER_LEVEL, "hp", source(ThunderCircuit.class, "PARALYSIS_PER_LEVEL"),
                        "施法者每升一级增加的雷劫麻痹伤害", "on_effect", NONE)));
        effects.add(RosterSnapshot.effect(skill, "paralysis_spell_scale", "scaling",
                field(ThunderCircuit.PARALYSIS_SPELL_SCALE, "ratio", source(ThunderCircuit.class, "PARALYSIS_SPELL_SCALE"),
                        "雷劫麻痹的总法强系数", "on_effect", NONE)));
        effects.add(RosterSnapshot.effect(skill, "immune_slow_rate", "movement_slow",
                field(ThunderCircuit.IMMUNE_SLOW_RATE, "ratio", source(ThunderCircuit.class, "IMMUNE_SLOW_RATE"),
                        "同一目标眩晕免疫窗内的替代减速比例", "on_effect", NONE)));
        effects.add(RosterSnapshot.effect(skill, "immune_slow_ticks", "control_duration",
                field(ThunderCircuit.IMMUNE_SLOW_TICKS, "ticks", source(ThunderCircuit.class, "IMMUNE_SLOW_TICKS"),
                        "麻痹替代减速的持续时间", "on_effect", REAL)));
        effects.add(RosterSnapshot.effect(skill, "charged_duration", "timing",
                field(ThunderCircuit.CHARGED_TICKS, "ticks", source(ThunderCircuit.class, "CHARGED_TICKS"),
                        "感电印记真实持续时长（每次叠加刷新）", "on_effect", REAL)));
        effects.add(RosterSnapshot.effect(skill, "paralysis_stun", "control_duration",
                field(ThunderCircuit.PARALYSIS_STUN_TICKS, "ticks", source(ThunderCircuit.class, "PARALYSIS_STUN_TICKS"),
                        "叠满 3 层感电触发雷劫麻痹眩晕时长", "on_effect", REAL)));
        effects.add(RosterSnapshot.effect(skill, "paralysis_immune_window", "timing",
                field(ThunderCircuit.PARALYSIS_IMMUNE_TICKS, "ticks", source(ThunderCircuit.class, "PARALYSIS_IMMUNE_TICKS"),
                        "同目标麻痹眩晕免疫窗（窗内改施加 30% 减速）", "on_effect", REAL)));
        effects.add(RosterSnapshot.effect(skill, "paralysis_q_refund", "cooldown_refund",
                field(ThunderCircuit.PARALYSIS_Q_CD_REFUND_TICKS, "ticks", source(ThunderCircuit.class, "PARALYSIS_Q_CD_REFUND_TICKS"),
                        "每次雷劫麻痹返还 Q 闪雷剩余冷却", "on_effect", REAL)));
        effects.add(RosterSnapshot.effect(skill, "wedge_max", "resource_cap",
                field(ThunderCircuit.MAX_WEDGES, "wedges", source(ThunderCircuit.class, "MAX_WEDGES"),
                        "场上共存己方雷楔上限（FIFO）", "on_effect", NONE)));
        effects.add(RosterSnapshot.effect(skill, "wedge_lifetime", "timing",
                field(ThunderCircuit.WEDGE_LIFETIME_TICKS, "ticks", source(ThunderCircuit.class, "WEDGE_LIFETIME_TICKS"),
                        "雷楔真实存活时长（不可被敌方破坏）", "on_effect", REAL)));
    }

    private static void projectile(JsonArray effects, AbilitySkill skill, double range, double speed, double radius, int windup) {
        add(effects, skill, "range", "range", range, "blocks", "RANGE", "名义射程，墙体或风墙可提前终止", ACTION);
        add(effects, skill, "windup", "timing", windup, "ticks", "WINDUP", "起手期间可转向且可被打断", ACTION);
        add(effects, skill, "projectile_speed", "projectile_speed", speed * HeroProjectileTuning.SPEED,
                "blocks/tick", "release", "包含共享弹道速度倍率，未受局部缓时", ACTION);
        add(effects, skill, "projectile_radius", "range", radius * HeroProjectileTuning.ENTITY_PADDING,
                "blocks", "release", "包含共享实体碰撞倍率", NONE);
    }

    private static void add(JsonArray effects, AbilitySkill skill, String id, String type, Object value,
                            String unit, String member, String condition, String clock) {
        effects.add(RosterSnapshot.effect(skill, id, type,
                field(value, unit, source(skill.getClass(), member), condition, "on_effect", clock)));
    }
}
