package com.myriad.game;

import static com.myriad.game.SnapshotJson.field;
import static com.myriad.game.SnapshotJson.source;

import com.google.gson.JsonArray;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.qingluo.*;
import com.myriad.combat.HeroProjectileTuning;
import java.util.Map;

final class QingluoSkillEffects {
    private static final String REAL = "real_tick";
    private static final String ACTION = "action_tick";
    private static final String NONE = "not_timed";

    private QingluoSkillEffects() {}

    static String damageCondition(AbilitySkill skill, String id) {
        return switch (skill) {
            case BriarSeedSkill ignored -> "发射15格灵藤花种（风墙可挡），命中首个敌方单位造成魔法伤害与0.75s禁锢，落点种下灵苞";
            default -> "灵苞盛开爆开4.5格药雾对范围内敌方单位造成荆棘魔法伤害与0.8s禁锢";
        };
    }

    static String supportCondition(AbilitySkill skill) {
        return switch (skill) {
            case KindHerbalistSkill ignored -> "技能或灵苞实际治疗/加盾生命<60%友军触发急救与15%加速，同目标4s冷却；盛开救其他残血友军补种1苞（8s冷却）";
            case HerbalEssenceSkill ignored -> "普攻或技能直接命中敌人攒药露（最多3枚，命中英雄18格灵苞+20%），下次治疗/护盾或引爆灵苞消耗并每枚回12蓝";
            case VerdantDewSkill ignored -> "指向14格内灵苞瞬间催熟绽放并返2s冷却；否则治疗12格内友军（无则自身）并使3.5格内初生灵苞+50%进度";
            case BriarSeedSkill ignored -> "花种命中敌方单位时，治疗命中点3格内可见友军并在目标脚下种下40%初始进度灵苞";
            case HeartPillArraySkill ignored -> "护心丹阵开阵全额护盾，后续各跳按刷新比例与同源余盾取高。落地种2株灵苞，阵内成长翻倍且免踩";
            case LifeThreadSkill thread -> thread.resolveDescriptionFields(
                    "为12格内友军加盾4秒，连线期间每秒治疗。超过15格、隔墙或阵亡断丝。绽放传导{relayPercent}%治疗并净化，"
                            + "生命低于{rescueThreshold}%时自动消耗最近的灵苞，按盛开治疗的{rescuePercent}%急救，每次连线限一次。", 1);
            case SpringGroveSkill ignored -> "14格内选点唤出7格春林持续5s（5跳），补种3株灵苞（上限扩至5）并催熟24格全部灵苞，1.5s后可二段连爆（重叠50%衰减）";
            case JadeCanopySkill ignored -> "为自身及8格内友军群奶、加盾5s与20%加速3s，并为12格内指向友军（未指则8格内血量比例最低友军）施加4s悬壶借命";
            default -> throw new IllegalArgumentException(skill.getId());
        };
    }

    static void add(JsonArray effects, AbilitySkill skill) {
        effects.add(RosterSnapshot.effect(skill, "self_support_ratio", "support_multiplier",
                field(QingluoRework.SELF_SUPPORT_RATIO, "ratio", source(QingluoRework.class, "SELF_SUPPORT_RATIO"),
                        "青萝自身作为施术者与受益人时的治疗和护盾倍率（包含自施借命生还回复）；其他友军不变", "on_effect", NONE)));
        switch (skill) {
            case KindHerbalistSkill ignored -> {
                add(effects, skill, "low_hp_threshold", "threshold", KindHerbalistSkill.LOW_HP_THRESHOLD, "ratio", "LOW_HP_THRESHOLD", "触发仁心急救的生命上限比例", NONE);
                add(effects, skill, "haste_bonus", "movement_haste", KindHerbalistSkill.HASTE_BONUS, "ratio", "HASTE_BONUS", "触发仁心急救后的移速加成", NONE);
                add(effects, skill, "haste_duration", "timing", KindHerbalistSkill.HASTE_TICKS, "ticks", "HASTE_TICKS", "仁心加速时长", REAL);
                add(effects, skill, "per_target_cooldown", "timing", KindHerbalistSkill.PER_TARGET_COOLDOWN_TICKS, "ticks", "PER_TARGET_COOLDOWN_TICKS", "同一友军触发仁心急救的内置冷却", REAL);
                add(effects, skill, "bud_grow_ticks", "timing", SpiritBuds.PA_GROW_TICKS, "ticks", "PA_GROW_TICKS", "选择仁心后灵苞自然成熟时间（4s）", REAL);
                add(effects, skill, "reseed_cooldown", "timing", SpiritBuds.PA_RESEED_COOLDOWN_TICKS, "ticks", "PA_RESEED_COOLDOWN_TICKS", "盛开灵苞救残血补种初生灵苞的内置冷却", REAL);
            }
            case HerbalEssenceSkill ignored -> {
                add(effects, skill, "max_stacks", "resource", HerbalEssenceSkill.MAX_STACKS, "stack", "MAX_STACKS", "药露最大层数", NONE);
                add(effects, skill, "mana_per_stack", "resource", HerbalEssenceSkill.MANA_PER_STACK, "mana", "MANA_PER_STACK", "消耗每枚药露为青萝回复的法力", NONE);
                add(effects, skill, "hero_hit_bud_radius", "range", HerbalEssenceSkill.HERO_HIT_BUD_RADIUS, "blocks", "HERO_HIT_BUD_RADIUS", "命中敌方英雄催熟初生灵苞的半径", NONE);
                add(effects, skill, "hero_hit_bud_growth", "resource", HerbalEssenceSkill.HERO_HIT_BUD_GROWTH, "percent", "HERO_HIT_BUD_GROWTH", "命中敌方英雄为初生灵苞注入的成长进度", NONE);
            }
            case VerdantDewSkill ignored -> {
                add(effects, skill, "debt_rescue", "heal", VerdantDewSkill.DEBT_RESCUE, "ratio", "DEBT_RESCUE",
                        "本人借命进入透支后，首次直疗额外回复目标最大生命的比例", NONE);
                add(effects, skill, "bud_aim_range", "range", VerdantDewSkill.BUD_AIM_RANGE, "blocks", "BUD_AIM_RANGE", "远距点射灵苞瞬间催熟绽放的最远距离", NONE);
                add(effects, skill, "ally_range", "range", VerdantDewSkill.ALLY_RANGE, "blocks", "ALLY_RANGE", "指向治疗友军的最远距离", NONE);
                add(effects, skill, "bud_cooldown_refund", "cooldown_refund", VerdantDewSkill.BUD_COOLDOWN_REFUND_TICKS, "ticks", "BUD_COOLDOWN_REFUND_TICKS", "点射灵苞绽放后返还的冷却时间", REAL);
                add(effects, skill, "nearby_bud_radius", "range", VerdantDewSkill.NEARBY_BUD_RADIUS, "blocks", "NEARBY_BUD_RADIUS", "指友治疗时催熟受疗目标周围灵苞的半径", NONE);
                add(effects, skill, "nearby_bud_growth", "resource", VerdantDewSkill.NEARBY_BUD_GROWTH, "percent", "NEARBY_BUD_GROWTH", "指友治疗为周围初生灵苞注入的成长进度", NONE);
                add(effects, skill, "haste_bonus", "movement_haste", VerdantDewSkill.HASTE_BONUS, "ratio", "HASTE_BONUS", "指友治疗授予的移速加成", NONE);
                add(effects, skill, "haste_duration", "timing", VerdantDewSkill.HASTE_TICKS, "ticks", "HASTE_TICKS", "指友治疗移速加成时长", REAL);
            }
            case BriarSeedSkill ignored -> {
                add(effects, skill, "range", "range", BriarSeedSkill.RANGE, "blocks", "RANGE", "灵藤花种最大射程（风墙可挡）", ACTION);
                add(effects, skill, "effective_projectile_speed", "projectile_speed", BriarSeedSkill.SPEED * HeroProjectileTuning.SPEED,
                        "blocks/tick", "release", "共享弹道速率", ACTION);
                add(effects, skill, "root_duration", "control_duration", BriarSeedSkill.ROOT_TICKS, "ticks", "ROOT_TICKS", "命中首个敌人的禁锢时长（未减韧性）", REAL);
                add(effects, skill, "splash_heal_radius", "range", BriarSeedSkill.SPLASH_HEAL_RADIUS, "blocks", "SPLASH_HEAL_RADIUS", "命中敌人时治疗周围友军的半径", NONE);
                add(effects, skill, "hit_initial_growth", "resource", BriarSeedSkill.HIT_INITIAL_GROWTH, "percent", "HIT_INITIAL_GROWTH", "命中敌人脚下种下灵苞的初始成长进度", NONE);
                add(effects, skill, "bloom_radius", "range", SpiritBuds.BLOOM_RADIUS, "blocks", "BLOOM_RADIUS", "全技能共用的灵苞绽放范围", NONE);
                add(effects, skill, "bloom_root", "control_duration", SpiritBuds.BLOOM_ROOT_TICKS, "ticks", "BLOOM_ROOT_TICKS", "灵苞绽放时的禁锢", REAL);
                add(effects, skill, "bloom_heal", "level_formula", Map.of("base", SpiritBuds.BLOOM_HEAL_BASE,
                        "levelGrowth", SpiritBuds.BLOOM_HEAL_PER_LEVEL, "spellScale", SpiritBuds.BLOOM_HEAL_SCALE),
                        "hp_raw", "bloomBaseHeal", "每株盛放灵苞按青萝等级和总法强计算基础治疗", NONE);
                add(effects, skill, "bloom_damage", "level_formula", Map.of("base", SpiritBuds.BLOOM_DAMAGE_BASE,
                        "levelGrowth", SpiritBuds.BLOOM_DAMAGE_PER_LEVEL, "spellScale", SpiritBuds.BLOOM_DAMAGE_SCALE),
                        "hp_raw", "bloomBaseDamage", "每株盛放灵苞按青萝等级和总法强计算基础魔法伤害", NONE);
            }
            case HeartPillArraySkill ignored -> {
                add(effects, skill, "range", "range", HeartPillArraySkill.RANGE, "blocks", "RANGE", "选点最大施法距离", NONE);
                add(effects, skill, "field_radius", "range", HeartPillArraySkill.RADIUS, "blocks", "RADIUS", "护心丹阵半径（阵内灵苞成长翻倍且免疫敌踩）", NONE);
                add(effects, skill, "field_duration", "timing", HeartPillArraySkill.DURATION_TICKS, "ticks", "DURATION_TICKS", "护心丹阵持续时间", REAL);
                add(effects, skill, "shield_duration", "shield_duration", HeartPillArraySkill.SHIELD_TICKS, "ticks", "SHIELD_TICKS", "每秒刷新的护盾时长", REAL);
                add(effects, skill, "refresh_interval", "timing", HeartPillArraySkill.REFRESH_INTERVAL, "ticks", "REFRESH_INTERVAL", "开阵后相邻两次刷新之间的间隔", REAL);
                add(effects, skill, "refresh_ratio", "shield_multiplier", HeartPillArraySkill.REFRESH_RATIO, "ratio", "REFRESH_RATIO", "后续每跳护盾相对开阵盾量的比例，同源余盾较高时只刷新时长", NONE);
            }
            case LifeThreadSkill ignored -> {
                add(effects, skill, "cast_range", "range", LifeThreadSkill.CAST_RANGE, "blocks", "CAST_RANGE", "指向施加护盾与灵丝的距离", NONE);
                add(effects, skill, "break_range", "range", LifeThreadSkill.BREAK_RANGE, "blocks", "BREAK_RANGE", "渡厄灵丝超过该距离或隔墙断开", NONE);
                add(effects, skill, "duration", "shield_duration", LifeThreadSkill.DURATION_TICKS, "ticks", "DURATION_TICKS", "护盾与灵丝持续时长", REAL);
                add(effects, skill, "relay_ratio", "heal", SpiritBuds.THREAD_RELAY_RATIO, "ratio", "THREAD_RELAY_RATIO", "灵苞绽放时顺着灵丝远程传导的治疗比例", NONE);
                add(effects, skill, "auto_rescue_threshold", "threshold", SpiritBuds.THREAD_RESCUE_THRESHOLD, "ratio", "THREAD_RESCUE_THRESHOLD", "队友血量跌破该比例时自动隔空引爆最近灵苞急救", NONE);
                add(effects, skill, "auto_rescue_ratio", "heal", SpiritBuds.THREAD_RESCUE_RATIO, "ratio", "THREAD_RESCUE_RATIO", "自动抽苞急救按盛开治疗的比例", NONE);
            }
            case SpringGroveSkill ignored -> {
                add(effects, skill, "range", "range", SpringGroveSkill.RANGE, "blocks", "RANGE", "选点最大施法距离", NONE);
                add(effects, skill, "field_radius", "range", SpringGroveSkill.RADIUS, "blocks", "RADIUS", "春林持续治疗半径", NONE);
                add(effects, skill, "field_duration", "timing", SpringGroveSkill.DURATION_TICKS, "ticks", "DURATION_TICKS", "春林持续时间（5跳）", REAL);
                add(effects, skill, "grove_bud_cap", "resource", SpiritBuds.GROVE_CAP, "count", "GROVE_CAP", "春林期间临时扩容后的灵苞上限", NONE);
                add(effects, skill, "spawn_count", "resource", SpringGroveSkill.SPAWN_COUNT, "count", "SPAWN_COUNT", "展开时种下的成熟灵苞数", NONE);
                add(effects, skill, "spawn_radius", "range", SpringGroveSkill.SPAWN_RING_RADIUS, "blocks", "SPAWN_RING_RADIUS", "春林展开时种苞的环形半径", NONE);
                add(effects, skill, "detonate_range", "range", SpiritBuds.GROVE_DETONATE_RANGE, "blocks", "GROVE_DETONATE_RANGE", "催熟与二段连爆覆盖半径", NONE);
                add(effects, skill, "recast_delay", "timing", SpiritBuds.GROVE_RECAST_DELAY_TICKS, "ticks", "GROVE_RECAST_DELAY_TICKS", "开启后可主动二段引爆的最短延迟", REAL);
                add(effects, skill, "overlap_decay", "damage_multiplier", SpiritBuds.GROVE_OVERLAP_DECAY, "ratio", "GROVE_OVERLAP_DECAY", "多株灵苞重叠作用于同一目标时后续衰减比例", NONE);
            }
            case JadeCanopySkill ignored -> {
                add(effects, skill, "aoe_radius", "range", JadeCanopySkill.AOE_RADIUS, "blocks", "AOE_RADIUS", "群体治疗、护盾与加速覆盖半径", NONE);
                add(effects, skill, "shield_duration", "shield_duration", JadeCanopySkill.SHIELD_TICKS, "ticks", "SHIELD_TICKS", "群体护盾时长", REAL);
                add(effects, skill, "haste_bonus", "movement_haste", JadeCanopySkill.HASTE_BONUS, "ratio", "HASTE_BONUS", "群体移速加成", NONE);
                add(effects, skill, "haste_duration", "timing", JadeCanopySkill.HASTE_TICKS, "ticks", "HASTE_TICKS", "群体移速加成时长", REAL);
                add(effects, skill, "ward_duration", "timing", BorrowedLife.WARD_TICKS, "ticks", "WARD_TICKS", "悬壶借命免死庇护时长（4s）", REAL);
                add(effects, skill, "overdraft_duration", "timing", BorrowedLife.OVERDRAFT_TICKS, "ticks", "OVERDRAFT_TICKS", "触发免死锁1血后的借命透支时长（3s）", REAL);
                add(effects, skill, "overdraft_ms_bonus", "movement_haste", BorrowedLife.OVERDRAFT_MS_BONUS, "ratio", "OVERDRAFT_MS_BONUS", "借命透支期移速加成", NONE);
                add(effects, skill, "overdraft_as_bonus", "attack_speed", BorrowedLife.OVERDRAFT_AS_BONUS, "ratio", "OVERDRAFT_AS_BONUS", "借命透支期攻速加成", NONE);
                add(effects, skill, "survive_hp_ratio", "threshold", BorrowedLife.SURVIVE_HP_RATIO, "ratio", "SURVIVE_HP_RATIO", "透支期被治疗抬回该最大生命比例即生还", NONE);
                add(effects, skill, "survive_bonus_heal", "heal", BorrowedLife.SURVIVE_BONUS_HEAL, "ratio", "SURVIVE_BONUS_HEAL", "生还时额外回复的最大生命比例；自施借命乘自身支援倍率", NONE);
            }
            default -> throw new IllegalArgumentException(skill.getId());
        }
    }

    private static void add(JsonArray effects, AbilitySkill skill, String id, String type, Object value,
                            String unit, String member, String condition, String clock) {
        Class<?> owner = (member.startsWith("PA_") || member.startsWith("THREAD_") || member.startsWith("GROVE_")
                || member.startsWith("BLOOM_") || member.startsWith("bloomBase"))
                ? SpiritBuds.class
                : (member.startsWith("WARD_") || member.startsWith("OVERDRAFT_") || member.startsWith("SURVIVE_"))
                ? BorrowedLife.class
                : skill.getClass();
        effects.add(RosterSnapshot.effect(skill, id, type,
                field(value, unit, source(owner, member), condition, "on_effect", clock)));
    }
}
