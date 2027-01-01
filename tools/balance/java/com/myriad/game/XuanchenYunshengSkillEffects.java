package com.myriad.game;

import static com.myriad.game.RosterSnapshot.effect;
import static com.myriad.game.SnapshotJson.field;
import static com.myriad.game.SnapshotJson.gap;
import static com.myriad.game.SnapshotJson.source;

import com.google.gson.JsonArray;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.xuanchen.*;
import com.myriad.character.skills.yunsheng.*;
import com.myriad.combat.HeroProjectileTuning;
import java.util.Map;
import java.util.function.IntUnaryOperator;
import java.util.stream.IntStream;

final class XuanchenYunshengSkillEffects {
    private static final String REAL = "real_tick";
    private static final String ACTION = "action_tick";
    private static final String NONE = "not_timed";

    private XuanchenYunshengSkillEffects() {}

    static String damageCondition(AbilitySkill skill, String id) {
        return switch (skill) {
            case SealResonanceSkill ignored -> "同一敌方英雄处于标记窗口且受异技能 ID 直接主动命中（穿门挂强效墨印亦可由普攻引爆）；目标独立冷却已结束";
            case SpiritBindSkill ignored -> "锁链首个合法敌方碰撞体；墙体及敌方风墙可拦截；穿门折出后刷新射程并提升伤害与禁锢";
            case InkBoltVolleySkill ignored -> "0.25s 蓄势后连射 3 枚穿透小兵法矢，命中首个敌方英雄或障碍物于 1.8 格爆裂（同施法后续法矢 65% 衰减）；穿门折出后刷新射程并 +25% 弹速与伤害";
            case HeavenCoverArraySkill ignored -> "引导完成后主阵与延寿两端墨门同步脉冲、施法者或墨门各有视线，逐次真实刻脉冲；同轮重叠脉冲按 50% 衰减";
            case SealedBoundarySkill ignored -> "预警结束时主界与最远端墨门镜像牢狱同步爆发（重叠按 50% 叠伤且取高禁锢）";
            case PaperCraneSkill ignored -> "敌方锁定纸鹤完成弧线飞行且目标合法、未超距、未被地形或风墙阻挡";
            case SpiritTetherSkill ignored -> "命中后首次定身；第二段要求连续存活、同世界、距离与视线有效";
            case EchoBeaconSkill ignored -> "每个合法敌方单位在区域内的首次轮询，后续离开再入也不重复伤害";
            case ConvergingChorusSkill ignored -> "引导完成后位于目标区域内且施法者有视线的敌方单位，逐次脉冲；为派生伤害";
            default -> throw new IllegalArgumentException(skill.getId() + "." + id);
        };
    }

    static String supportCondition(AbilitySkill skill) {
        return switch (skill) {
            case ArrayGuardianSkill ignored -> "主动提交或友军英雄穿行墨门时；12 格或任一墨门出口 8 格内生命百分比最低友方英雄（无则自身）";
            case PairedPortalSkill ignored -> "可见友军主动下蹲穿行己方墨门并落脚合法站立点时授予护盾与移速";
            case InkProtectionArraySkill ignored -> "开阵瞬间主阵与最远端墨门镜像子阵内可见友军授盾（重叠取大不叠加），驻留刷新非真实减伤";
            case SpiritEchoSkill ignored -> "同一目标短时间内实际得到两次主动技能有效治疗或新增盾，有最小间隔与独立冷却";
            case SpiritChimeSkill ignored -> "直接有效命中敌方英雄且内置冷却可用；治疗施法者与可见邻近友军";
            case PaperCraneSkill ignored -> "友方选路或无目标回到施法者；纸鹤到达并且受援者当前存在缺血";
            case CloudEscortSkill ignored -> "合法落点提交后按实际运动停止位置判定，要求可见友军在范围内";
            case EchoBeaconSkill ignored -> "界标每次护盾轮询时在区域内且施法者有视线；同源剩余量不低于名义盾时只刷新";
            case ConvergingChorusSkill ignored -> "引导完成后的逐次脉冲，在区域内且施法者有视线，治疗按实际缺血";
            case CovenantShelterSkill ignored -> "主动提交后立即给施法者与可见邻近友军授盾";
            default -> throw new IllegalArgumentException(skill.getId());
        };
    }

    static void add(JsonArray effects, AbilitySkill skill) {
        switch (skill) {
            case ArrayGuardianSkill ignored -> {
                range(effects, skill, "range", ArrayGuardianSkill.ALLY_RANGE, "ALLY_RANGE", "以施法者为中心选择最低生命比例友方英雄");
                range(effects, skill, "portal_ally_range", ArrayGuardianSkill.PORTAL_ALLY_RANGE, "PORTAL_ALLY_RANGE", "以任一己方墨门出口为中心的可视受援范围");
                ticks(effects, skill, "internal_cooldown", ArrayGuardianSkill.INTERNAL_COOLDOWN, "INTERNAL_COOLDOWN", "主动提交或友军穿门触发时开始");
                ticks(effects, skill, "shield_duration", ArrayGuardianSkill.SHIELD_TICKS, "SHIELD_TICKS", "授予护盾时开始");
                ticks(effects, skill, "portal_hit_icd_refund", ArrayGuardianSkill.PORTAL_HIT_ICD_REDUCE_TICKS, "PORTAL_HIT_ICD_REDUCE_TICKS", "穿门技能命中敌方英雄时缩短当前剩余内置冷却");
            }
            case SealResonanceSkill ignored -> {
                ticks(effects, skill, "mark_window", SealResonanceSkill.MARK_TICKS, "MARK_TICKS", "首个有效直接主动命中留下标记");
                ticks(effects, skill, "internal_cooldown", SealResonanceSkill.INTERNAL_COOLDOWN, "INTERNAL_COOLDOWN", "异技能（或强效墨印下普攻）消印后开始");
                ticks(effects, skill, "w_cooldown_refund", SealResonanceSkill.W_COOLDOWN_REFUND_TICKS, "W_COOLDOWN_REFUND_TICKS", "穿门技能引爆既有墨印时立即返还 W 当前冷却");
            }
            case SpiritBindSkill ignored -> {
                range(effects, skill, "range", SpiritBindSkill.RANGE, "RANGE", "首个合法敌人碰撞或地形可提前截断，穿门后刷新");
                range(effects, skill, "projectile_padding", SpiritBindSkill.entityPaddingBlocks(), "entityPaddingBlocks", "按通用英雄弹道倍率换算的实体扫掠扩张");
                add(effects, skill, "flight_speed", "projectile_speed", SpiritBindSkill.speedBlocksPerTick(), "blocks_per_tick",
                        "speedBlocksPerTick", "按通用投射物倍率换算，穿门后 +25%", ACTION);
                add(effects, skill, "root_duration", "control_duration", rankValues(skill, SpiritBindSkill::rootTicks),
                        "ticks", "rootTicks", "基础禁锢；穿门命中延长至 1.60s", REAL);
            }
            case PairedPortalSkill ignored -> {
                add(effects, skill, "range", "range", rankValues(skill, PairedPortalSkill::range), "blocks", "range",
                        "脚下与最远 13+r 格可站立合法端点", NONE);
                ticks(effects, skill, "portal_duration", PairedPortalSkill.DURATION_TICKS, "DURATION_TICKS", "一次仅一组墨门；R-A 成阵可延长至 R-A 结束");
                ticks(effects, skill, "portal_reuse", InkPortals.PORTAL_REUSE_TICKS, "PORTAL_REUSE_TICKS", "同一穿门者的单人复用间隔");
                ticks(effects, skill, "shield_duration", PairedPortalSkill.SHIELD_TICKS, "SHIELD_TICKS", "友军下蹲穿门瞬间获盾");
                haste(effects, skill, PairedPortalSkill.HASTE, PairedPortalSkill.HASTE_TICKS);
            }
            case InkBoltVolleySkill ignored -> {
                range(effects, skill, "range", InkBoltVolleySkill.RANGE, "RANGE", "单发法矢射程，穿门后刷新");
                range(effects, skill, "blast_radius", InkBoltVolleySkill.BLAST_RADIUS, "BLAST_RADIUS", "命中首个英雄或撞墙时产生的爆裂半径");
                add(effects, skill, "windup_duration", "windup", InkBoltVolleySkill.WINDUP_TICKS, "ticks", "WINDUP_TICKS",
                        "可打断蓄势前摇", ACTION);
                add(effects, skill, "shots", "projectile_count", InkBoltVolleySkill.SHOTS, "shots", "SHOTS",
                        "0.4s 内连续发射枚数", ACTION);
                add(effects, skill, "shot_gap", "timing", InkBoltVolleySkill.SHOT_GAP_TICKS, "ticks", "SHOT_GAP_TICKS", "本次连射相邻两发之间的间隔", ACTION);
                add(effects, skill, "flight_speed", "projectile_speed", InkBoltVolleySkill.SPEED * HeroProjectileTuning.SPEED,
                        "blocks_per_tick", "SPEED", "普通法矢乘公用弹速系数，穿门前", ACTION);
                add(effects, skill, "repeat_scale", "damage_multiplier", InkBoltVolleySkill.REPEAT_SCALE, "ratio", "REPEAT_SCALE", "同次施法第二发起对已命中目标的伤害倍率", NONE);
                slow(effects, skill, InkBoltVolleySkill.THREE_PORTAL_SLOW, InkBoltVolleySkill.THREE_PORTAL_SLOW_TICKS);
            }
            case InkProtectionArraySkill ignored -> {
                range(effects, skill, "range", InkProtectionArraySkill.RANGE, "RANGE", "地面选点");
                range(effects, skill, "radius", InkProtectionArraySkill.RADIUS, "RADIUS", "主阵半径，最远端墨门同步展开 70% 半径镜像子阵");
                ticks(effects, skill, "warning", InkProtectionArraySkill.WARNING_TICKS, "WARNING_TICKS", "提交后双阵同步地面预警");
                ticks(effects, skill, "field_duration", InkProtectionArraySkill.FIELD_TICKS, "FIELD_TICKS", "从展开起算");
                ticks(effects, skill, "shield_duration", InkProtectionArraySkill.SHIELD_TICKS, "SHIELD_TICKS", "开阵一次性授盾（子阵 60%，重叠取大）");
                ticks(effects, skill, "refresh_interval", InkProtectionArraySkill.REFRESH_TICKS, "REFRESH_TICKS", "开阵后按驻留读取内外目标");
                ticks(effects, skill, "guard_duration", InkProtectionArraySkill.GUARD_TICKS, "GUARD_TICKS", "每轮驻留刷新，离场后余时按最近刷新计算");
                guard(effects, skill, AbilityRuntime.GUARD_18_DAMAGE_TAKEN, "GUARD_18_DAMAGE_TAKEN");
                slow(effects, skill, InkProtectionArraySkill.SLOW, InkProtectionArraySkill.SLOW_TICKS);
            }
            case HeavenCoverArraySkill ignored -> {
                range(effects, skill, "radius", HeavenCoverArraySkill.RADIUS, "RADIUS", "主阵半径；成阵延寿墨门并释放 3.5 格两端墨门共振脉冲");
                add(effects, skill, "windup_duration", "windup", HeavenCoverArraySkill.WINDUP_TICKS, "ticks", "WINDUP_TICKS",
                        "扣蓝进入冷却后引导，控制可打断，局部行动速率影响用时", ACTION);
                ticks(effects, skill, "field_duration", HeavenCoverArraySkill.FIELD_TICKS, "FIELD_TICKS", "成功展开后运行 5 秒");
                ticks(effects, skill, "pulse_interval", HeavenCoverArraySkill.PULSE_TICKS, "PULSE_TICKS", "共 5 轮脉冲");
                ticks(effects, skill, "refresh_interval", HeavenCoverArraySkill.REFRESH_TICKS, "REFRESH_TICKS", "展开后按实际驻留刷新减伤和移速");
                ticks(effects, skill, "guard_duration", HeavenCoverArraySkill.GUARD_TICKS, "GUARD_TICKS", "每轮驻留刷新，离场后短余时");
                guard(effects, skill, AbilityRuntime.GUARD_25_DAMAGE_TAKEN, "GUARD_25_DAMAGE_TAKEN");
                slow(effects, skill, HeavenCoverArraySkill.SLOW, HeavenCoverArraySkill.SLOW_TICKS);
            }
            case SealedBoundarySkill ignored -> {
                range(effects, skill, "range", SealedBoundarySkill.RANGE, "RANGE", "地面选点");
                range(effects, skill, "radius", SealedBoundarySkill.RADIUS, "RADIUS", "以选点为中心并过滤视线");
                ticks(effects, skill, "warning", SealedBoundarySkill.WARNING_TICKS, "WARNING_TICKS", "提交后的地面预警，可离开");
                ticks(effects, skill, "field_duration", SealedBoundarySkill.FIELD_TICKS, "FIELD_TICKS", "开场伤害及定身后剩余地域的刷新周期");
                ticks(effects, skill, "refresh_interval", SealedBoundarySkill.REFRESH_TICKS, "REFRESH_TICKS", "只更新敌方移速减益");
                ticks(effects, skill, "root_duration", SealedBoundarySkill.ROOT_TICKS, "ROOT_TICKS", "开场合法区域内定身，韧性前名义值");
                slow(effects, skill, SealedBoundarySkill.SLOW, SealedBoundarySkill.SLOW_TICKS);
            }
            case SpiritEchoSkill ignored -> {
                add(effects, skill, "chase_haste", "movement_haste", SpiritEchoSkill.CHASE_HASTE, "ratio", "CHASE_HASTE",
                        "朝 18 格内契约队友移动时常驻移速加成", NONE);
                add(effects, skill, "support_count", "trigger", SpiritEchoSkill.REQUIRED_SUPPORTS, "applications", "REQUIRED_SUPPORTS",
                        "同一友军实际增加生命或新增盾，或触发双铃共振；完全溢出、同源无增量和被动授盾均不计", NONE);
                ticks(effects, skill, "support_interval", SpiritEchoSkill.MIN_INTERVAL, "MIN_INTERVAL", "两个可计受援事件相隔的最小真实刻数");
                ticks(effects, skill, "support_window", SpiritEchoSkill.SUPPORT_WINDOW, "SUPPORT_WINDOW", "同一友军各自计算，到期清零");
                ticks(effects, skill, "internal_cooldown", SpiritEchoSkill.INTERNAL_COOLDOWN, "INTERNAL_COOLDOWN", "每位受援者独立");
                ticks(effects, skill, "shield_duration", SpiritEchoSkill.SHIELD_TICKS, "SHIELD_TICKS", "实际触发后同时赋予目标与契约队友（或自身）");
                haste(effects, skill, SpiritEchoSkill.HASTE, SpiritEchoSkill.HASTE_TICKS);
                add(effects, skill, "self_shield_ratio", "shield_multiplier", SpiritEchoSkill.SELF_SHIELD_RATIO, "ratio", "SELF_SHIELD_RATIO", "自身同心盾倍率", NONE);
            }
            case SpiritChimeSkill ignored -> {
                ticks(effects, skill, "internal_cooldown", SpiritChimeSkill.INTERNAL_COOLDOWN, "INTERNAL_COOLDOWN", "直接有效英雄命中后起算，双铃共振额外触发");
                range(effects, skill, "radius", SpiritChimeSkill.ALLY_RANGE, "ALLY_RANGE", "施法者本体与契约队友（或回音铃台）各自半径内可见合法友军");
                haste(effects, skill, SpiritChimeSkill.HASTE, SpiritChimeSkill.HASTE_TICKS);
                ticks(effects, skill, "cooldown_refund", SpiritChimeSkill.CD_REFUND_TICKS, "CD_REFUND_TICKS", "真实契友共振返还 Q 与 W 当前冷却");
                ticks(effects, skill, "artificial_cooldown_refund", SpiritChimeSkill.ARTIFICIAL_REFUND_TICKS, "ARTIFICIAL_REFUND_TICKS", "人工源共振返还 Q 与 W 当前冷却");
                add(effects, skill, "self_heal_ratio", "heal_multiplier", SpiritChimeSkill.SELF_HEAL_RATIO, "ratio", "SELF_HEAL_RATIO", "自身共鸣治疗倍率", NONE);
            }
            case PaperCraneSkill ignored -> {
                range(effects, skill, "range", PaperCraneSkill.RANGE, "RANGE", "按准星优先敌方、其次友方（自动结契），均未选中时回自身");
                range(effects, skill, "flight_tether_range", PaperCraneSkill.MAX_TETHER_RANGE, "MAX_TETHER_RANGE", "飞行期间超过起点到锁定单位的最大距离后消失");
                add(effects, skill, "flight_duration", "timing", PaperCraneSkill.flightTicks(), "ticks", "flightTicks",
                        "无遮挡、未受投射物缓时的首次到达时间，曲线和视线按运行时重查", ACTION);
                add(effects, skill, "mana_restore", "mana_restore", PaperCraneSkill.MANA_RESTORE, "mana", "MANA_RESTORE",
                        "纸鹤合法抵达友方，按最大法力限制有效返蓝", NONE);
                add(effects, skill, "return_heal_ratio", "heal_multiplier", PaperCraneSkill.RETURN_HEAL_RATIO,
                        "ratio", "RETURN_HEAL_RATIO", "选中队友时飞回本体的治疗比例", NONE);
                add(effects, skill, "self_heal_ratio", "heal_multiplier", PaperCraneSkill.SELF_HEAL_RATIO, "ratio", "SELF_HEAL_RATIO", "无目标自放纸鹤治疗比例", NONE);
                add(effects, skill, "third_echo_ratio", "damage_multiplier", PaperCraneSkill.BEACON_ECHO_RATIO, "ratio", "BEACON_ECHO_RATIO", "真实契友在场时第三角余波", NONE);
                add(effects, skill, "mirror_damage_ratio", "damage_multiplier", PaperCraneSkill.MIRROR_DAMAGE_RATIO,
                        "ratio", "MIRROR_DAMAGE_RATIO", "真实契约友军镜像纸鹤伤害比例", NONE);
                add(effects, skill, "artificial_mirror_damage_ratio", "damage_multiplier", PaperCraneSkill.ARTIFICIAL_MIRROR_DAMAGE_RATIO,
                        "ratio", "ARTIFICIAL_MIRROR_DAMAGE_RATIO", "自主铃台或临时小铃作为第二源的纸鹤伤害比例", NONE);
                slow(effects, skill, PaperCraneSkill.SLOW, PaperCraneSkill.SLOW_TICKS);
            }
            case SpiritTetherSkill ignored -> {
                range(effects, skill, "range", SpiritTetherSkill.RANGE, "RANGE", "需要敌军可见，连接期间超过即断");
                range(effects, skill, "mirror_range", SpiritTetherSkill.MIRROR_RANGE, "MIRROR_RANGE", "契约队友或铃台同步射出镜像定契索的锁定距离");
                add(effects, skill, "mirror_damage_ratio", "damage_multiplier", SpiritTetherSkill.MIRROR_DAMAGE_RATIO,
                        "ratio", "MIRROR_DAMAGE_RATIO", "真实契约友军镜像定契索两段分别使用该伤害比例", NONE);
                add(effects, skill, "artificial_mirror_damage_ratio", "damage_multiplier", SpiritTetherSkill.ARTIFICIAL_MIRROR_DAMAGE_RATIO,
                        "ratio", "ARTIFICIAL_MIRROR_DAMAGE_RATIO", "自主铃台或临时小铃镜像索两段伤害比例", NONE);
                add(effects, skill, "third_echo_ratio", "damage_multiplier", SpiritTetherSkill.BEACON_ECHO_RATIO, "ratio", "BEACON_ECHO_RATIO", "真实契友在场时第三角余波", NONE);
                ticks(effects, skill, "tether_duration", SpiritTetherSkill.TETHER_TICKS, "TETHER_TICKS", "持续满足距离与视线才触发次段");
                ticks(effects, skill, "root_duration", SpiritTetherSkill.ROOT_TICKS, "ROOT_TICKS", "锁定后第一段，韧性前");
                ticks(effects, skill, "resonant_end_root", SpiritTetherSkill.RESONANT_END_ROOT_TICKS, "RESONANT_END_ROOT_TICKS", "双索合锁连满升级后的二段禁锢，韧性前");
                slow(effects, skill, SpiritTetherSkill.SLOW, SpiritTetherSkill.SLOW_TICKS);
            }
            case EchoBeaconSkill ignored -> {
                range(effects, skill, "range", EchoBeaconSkill.RANGE, "RANGE", "地面选点");
                range(effects, skill, "radius", EchoBeaconSkill.RADIUS, "RADIUS", "按区域和施法者视线选择敌友；契约队友入阵额外获移速与护盾加成");
                ticks(effects, skill, "field_duration", EchoBeaconSkill.FIELD_TICKS, "FIELD_TICKS", "界标提交时起算，同时作为实体铃台分身源");
                ticks(effects, skill, "first_entry_poll", EchoBeaconSkill.POLL_INTERVAL, "POLL_INTERVAL", "每次范围轮询，逐敌人最多一次");
                ticks(effects, skill, "shield_interval", EchoBeaconSkill.SHIELD_INTERVAL, "SHIELD_INTERVAL", "按留场与视线逐次判定盾刷新");
                ticks(effects, skill, "shield_duration", EchoBeaconSkill.SHIELD_TICKS, "SHIELD_TICKS", "同源盾只增至名义量并刷新期限");
                add(effects, skill, "ally_shield_bonus", "shield_multiplier", EchoBeaconSkill.ALLY_SHIELD_BONUS,
                        "ratio", "ALLY_SHIELD_BONUS", "契约队友处于覆盖范围内时的额外护盾比例", NONE);
                add(effects, skill, "self_shield_ratio", "shield_multiplier", EchoBeaconSkill.SELF_SHIELD_RATIO,
                        "ratio", "SELF_SHIELD_RATIO", "铃台给施术者自己的护盾相对基础盾量倍率", NONE);
                add(effects, skill, "refresh_ratio", "shield_multiplier", EchoBeaconSkill.REFRESH_RATIO,
                        "ratio", "REFRESH_RATIO", "铃台首盾全额，后续每跳按该倍率刷新，同来源已有更高余盾不降低", NONE);
                slow(effects, skill, EchoBeaconSkill.SLOW, EchoBeaconSkill.SLOW_TICKS);
            }
            case CloudEscortSkill ignored -> {
                range(effects, skill, "range", CloudEscortSkill.RANGE, "RANGE", "常规滑行射程；向 12 格内契约队友身边滑行时延至 COVENANT_RANGE");
                range(effects, skill, "covenant_range", CloudEscortSkill.COVENANT_RANGE, "COVENANT_RANGE", "飞身赴契最大选点射程");
                range(effects, skill, "radius", CloudEscortSkill.RADIUS, "RADIUS", "云笙落点与契约队友周围同步爆盾加速，重叠额外 +20% 盾并净化减速");
                add(effects, skill, "dash_duration", "displacement_duration", CloudEscortSkill.DASH_TICKS, "ticks", "DASH_TICKS",
                        "局部行动进度；障碍以实际停止位置为准", ACTION);
                ticks(effects, skill, "shield_duration", CloudEscortSkill.SHIELD_TICKS, "SHIELD_TICKS", "结束位置与契约队友双圈合法友军受盾");
                add(effects, skill, "overlap_shield_bonus", "shield_multiplier", CloudEscortSkill.OVERLAP_SHIELD_BONUS,
                        "ratio", "OVERLAP_SHIELD_BONUS", "两圈相交时的额外护盾比例", NONE);
                add(effects, skill, "self_shield_ratio", "shield_multiplier", CloudEscortSkill.SELF_SHIELD_RATIO, "ratio", "SELF_SHIELD_RATIO", "自身护盾倍率", NONE);
                haste(effects, skill, CloudEscortSkill.HASTE, CloudEscortSkill.HASTE_TICKS);
            }
            case ConvergingChorusSkill ignored -> {
                range(effects, skill, "range", ConvergingChorusSkill.RANGE, "RANGE", "地面选点");
                range(effects, skill, "radius", ConvergingChorusSkill.RADIUS, "RADIUS", "主域固定选点、镜像子域跟随契约队友；重叠区真实契友与人工镜像分档并触发双铃共振群体沉默");
                add(effects, skill, "windup_duration", "windup", ConvergingChorusSkill.WINDUP_TICKS, "ticks", "WINDUP_TICKS",
                        "扣费后原地摇铃引导 0.8s，可被打断；完成才展开双中心回响域", ACTION);
                ticks(effects, skill, "pulse_interval", ConvergingChorusSkill.PULSE_TICKS, "PULSE_TICKS", "引导完成后首轮间隔一周期");
                ticks(effects, skill, "field_duration", ConvergingChorusSkill.FIELD_TICKS, "FIELD_TICKS", "成功展开后运行");
                ticks(effects, skill, "overlap_poll", ConvergingChorusSkill.OVERLAP_POLL_TICKS, "OVERLAP_POLL_TICKS", "双域重叠检测间隔");
                add(effects, skill, "overlap_bonus", "effect_bonus", ConvergingChorusSkill.OVERLAP_BONUS, "ratio", "OVERLAP_BONUS", "真实契友重叠效果及其他队友重叠治疗的额外比例", NONE);
                add(effects, skill, "artificial_overlap_bonus", "effect_bonus", ConvergingChorusSkill.ARTIFICIAL_OVERLAP_BONUS, "ratio", "ARTIFICIAL_OVERLAP_BONUS", "无真实契友时重叠伤害和自身治疗的额外比例", NONE);
                add(effects, skill, "self_heal_ratio", "heal_multiplier", ConvergingChorusSkill.SELF_HEAL_RATIO, "ratio", "SELF_HEAL_RATIO", "自身每跳治疗倍率，单域或重叠都生效", NONE);
                effects.add(effect(skill, "artificial_resonance_silence", "control_duration", field(CovenantLink.ARTIFICIAL_SILENCE_TICKS,
                        "ticks", source(CovenantLink.class, "ARTIFICIAL_SILENCE_TICKS"), "人工镜像共振的首次沉默（共用免疫窗）", "on_effect", REAL)));
                effects.add(effect(skill, "artificial_resonance_ratio", "damage_multiplier", field(CovenantLink.ARTIFICIAL_RESONANCE_RATIO,
                        "ratio", source(CovenantLink.class, "ARTIFICIAL_RESONANCE_RATIO"), "人工镜像共振伤害相对真实契友的倍率", "on_effect", NONE)));
                effects.add(effect(skill, "resonance_silence", "control_duration", field(CovenantLink.SILENCE_TICKS,
                        "ticks", source(CovenantLink.class, "SILENCE_TICKS"), "真实契友未处于沉默免疫期的首次双铃共振", "on_effect", REAL)));
                effects.add(effect(skill, "silence_immunity", "timing", field(CovenantLink.SILENCE_IMMUNE_TICKS,
                        "ticks", source(CovenantLink.class, "SILENCE_IMMUNE_TICKS"), "双铃共振沉默免疫窗口", "on_effect", REAL)));
                effects.add(effect(skill, "immune_slow_ticks", "control_duration", field(CovenantLink.IMMUNE_SLOW_TICKS,
                        "ticks", source(CovenantLink.class, "IMMUNE_SLOW_TICKS"), "免疫窗口内再次共振的减速时长", "on_effect", REAL)));
                effects.add(effect(skill, "immune_movement_rate", "movement_multiplier", field(1 - Double.parseDouble(Float.toString(CovenantLink.IMMUNE_SLOW)),
                        "ratio", source(CovenantLink.class, "IMMUNE_SLOW"), "免疫窗口内再次共振时的剩余移速倍率", "on_effect", NONE)));
                effects.add(effect(skill, "resonance_damage", "level_formula", field(Map.of("base", CovenantLink.RESONANCE_BASE_DAMAGE,
                        "levelGrowth", CovenantLink.RESONANCE_LEVEL_GROWTH, "spellScale", CovenantLink.RESONANCE_SPELL_SCALE),
                        "hp_raw", source(CovenantLink.class, "triggerDualResonance"), "真实契友共振魔法伤害；人工镜像乘相应倍率", "on_effect", NONE)));
            }
            case CovenantShelterSkill ignored -> {
                range(effects, skill, "radius", CovenantShelterSkill.ALLY_RANGE, "ALLY_RANGE", "云笙本体与契约队友各自半径内可见合法友军");
                ticks(effects, skill, "shield_duration", CovenantShelterSkill.SHIELD_TICKS, "SHIELD_TICKS", "授盾时开启；同源盾只取最大剩余值");
                haste(effects, skill, CovenantShelterSkill.HASTE, CovenantShelterSkill.HASTE_TICKS);
                ticks(effects, skill, "recast_window", CovenantShelterSkill.RECAST_WINDOW_TICKS, "RECAST_WINDOW_TICKS", "免蓝二段同舟牵引（或单人 6 格滑撤）可用窗口");
                add(effects, skill, "self_shield_ratio", "shield_multiplier", CovenantShelterSkill.SELF_SHIELD_RATIO, "ratio", "SELF_SHIELD_RATIO", "首段和二段对自身护盾倍率", NONE);
                add(effects, skill, "recast_shield_ratio", "shield_multiplier", CovenantShelterSkill.RECAST_SHIELD_RATIO, "ratio", "RECAST_SHIELD_RATIO", "二段盾相对首段的倍率，保留较高余盾", NONE);
            }
            default -> throw new IllegalArgumentException(skill.getId());
        }
        if (skill.damageFormulas().isEmpty()) absent(effects, skill, "damage", "该技能本身无任何直接或派生伤害段");
        if (skill.supportAmounts().stream().noneMatch(value -> value.effect() == AbilitySkill.SupportEffect.HEAL))
            absent(effects, skill, "heal", "该技能本身不治疗");
        if (skill.supportAmounts().stream().noneMatch(value -> value.effect() == AbilitySkill.SupportEffect.SHIELD))
            absent(effects, skill, "shield", "该技能本身不授予护盾");
        if (!(skill instanceof SpiritBindSkill || skill instanceof InkBoltVolleySkill || skill instanceof InkProtectionArraySkill
                || skill instanceof HeavenCoverArraySkill || skill instanceof SealedBoundarySkill
                || skill instanceof PaperCraneSkill || skill instanceof SpiritTetherSkill || skill instanceof EchoBeaconSkill
                || skill instanceof ConvergingChorusSkill))
            absent(effects, skill, "control", "该技能本身不改变敌方行动或移动速率");
    }

    private static void guard(JsonArray rows, AbilitySkill skill, double multiplier, String member) {
        rows.add(effect(skill, "guard_multiplier", "damage_multiplier", field(multiplier, "ratio",
                source(AbilityRuntime.class, member), "驻留获益且实际受非真实伤害，重叠的同类阵法护持取更强档", "on_damage", NONE)));
    }

    private static void slow(JsonArray rows, AbilitySkill skill, float slow, int duration) {
        add(rows, skill, "movement_rate", "movement_multiplier", 1 - Double.parseDouble(Float.toString(slow)), "ratio",
                skill instanceof InkBoltVolleySkill ? "THREE_PORTAL_SLOW" : "SLOW",
                "有效目标的剩余移动速度倍率，原地施法及攻速保持", NONE);
        ticks(rows, skill, "slow_duration", duration,
                skill instanceof InkBoltVolleySkill ? "THREE_PORTAL_SLOW_TICKS" : "SLOW_TICKS",
                "每次生效的名义时长，韧性折减前");
    }

    private static void haste(JsonArray rows, AbilitySkill skill, float haste, int duration) {
        add(rows, skill, "movement_haste", "movement_haste", haste, "ratio", "HASTE", "该次合格友军支援伴随加速", NONE);
        ticks(rows, skill, "haste_duration", duration, "HASTE_TICKS", "随本次支援起算");
    }

    private static void ticks(JsonArray rows, AbilitySkill skill, String id, int value, String member, String condition) {
        String type = switch (id) {
            case "shield_duration" -> "shield_duration";
            case "root_duration", "slow_duration" -> "control_duration";
            default -> "timing";
        };
        add(rows, skill, id, type, value, "ticks", member, condition, REAL);
    }

    private static void absent(JsonArray rows, AbilitySkill skill, String type, String reason) {
        rows.add(effect(skill, type, type, gap("not_applicable", "none", source(skill.getClass(), "release"),
                "技能本身", "on_effect", NONE, reason)));
    }

    private static void range(JsonArray rows, AbilitySkill skill, String id, double value, String member, String condition) {
        add(rows, skill, id, "range", value, "blocks", member, condition, NONE);
    }

    private static void add(JsonArray rows, AbilitySkill skill, String id, String type, Object value,
                            String unit, String member, String condition, String clock) {
        rows.add(effect(skill, id, type, field(value, unit, source(skill.getClass(), member), condition, "on_effect", clock)));
    }

    private static int[] rankValues(AbilitySkill skill, IntUnaryOperator value) {
        return IntStream.rangeClosed(1, skill.maxRank()).map(value).toArray();
    }
}
