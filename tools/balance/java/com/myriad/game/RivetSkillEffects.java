package com.myriad.game;

import static com.myriad.game.RosterSnapshot.effect;
import static com.myriad.game.SnapshotJson.field;
import static com.myriad.game.SnapshotJson.gap;
import static com.myriad.game.SnapshotJson.source;

import com.google.gson.JsonArray;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.rivet.BreachCharge;
import com.myriad.character.skills.rivet.BreachRhythm;
import com.myriad.character.skills.rivet.EmergencyStrut;
import com.myriad.character.skills.rivet.HoldProtocol;
import com.myriad.character.skills.rivet.ImpactHammer;
import com.myriad.character.skills.rivet.RivetBarricades;
import com.myriad.character.skills.rivet.RivetInertia;
import com.myriad.character.skills.rivet.RivetPush;
import com.myriad.character.skills.rivet.StationArmor;
import com.myriad.character.skills.rivet.TacticalAnchor;
import com.myriad.character.skills.rivet.TowCable;

final class RivetSkillEffects {
    private static final String REAL = "real_tick";
    private static final String ACTION = "action_tick";
    private static final String NONE = "not_timed";
    private static final String ANCHOR_STRIKE = "有效撞墙触点在自身锚点的触发范围内，且锚击已就绪";
    private static final String TOW_TARGET = "自身锚点可用，目视无遮挡，玩家身体扫掠及墙前落点合法";

    private RivetSkillEffects() {}

    static String damageCondition(AbilitySkill skill, String id) {
        return switch (skill) {
            case BreachRhythm ignored -> "冲击锤或破城冲击实际撞墙（含钢钉路障）并获得强化后，窗口内下一次普通攻击直接有效命中";
            case ImpactHammer ignored -> switch (id) {
                case "wall_collision" -> "扇形内每名敌人被冲击锤有效击退，且在撞墙奖励窗口内实际撞墙；带【护盾重压】与破城共享一次施放后储盾附伤";
                case "anchor_shockwave" -> "【惯性重锤】撞墙/钢钉路障或固守协议阵内壁咚时，以撞击点为中心释放半径 3 格震波（破城撞碎路障为双倍）";
                default -> "锤击扇区内每名合法敌人分别承受一次全额直伤";
            };
            case BreachCharge ignored -> id.equals("wall_collision")
                    ? "被带行的首名敌人在本次冲锋中实际撞墙"
                    : "完成蓄力冲锋后首次有效接触敌人，撞墙段另算";
            default -> throw new IllegalArgumentException(skill.getId());
        };
    }

    static String supportCondition(AbilitySkill skill) {
        return switch (skill) {
            case StationArmor ignored -> "在自身装置附近或固守阵内累计接地后获得自身盾，离阵及破盾分别处理";
            case EmergencyStrut ignored -> "合法施放时自身及范围内存活合法友方获盾，同类撑架盾只计最高剩余值";
            case HoldProtocol ignored -> "本人首次入阵全盾，友方英雄首次入阵半盾，同类取高，至区域结束";
            default -> throw new IllegalArgumentException(skill.getId());
        };
    }

    static void add(JsonArray effects, AbilitySkill skill) {
        switch (skill) {
            case StationArmor ignored -> {
                effects.add(effect(skill, "defense_factor", "displacement_ratio", field(StationArmor.DEFENSE_FACTOR, "ratio", source(StationArmor.class, "DEFENSE_FACTOR"), "完全驻防水平击退，和撑架乘算", "on_knockback", NONE)));
                effects.add(effect(skill, "defense_ticks", "timing", field(StationArmor.DEFENSE_TICKS, "ticks", source(StationArmor.class, "DEFENSE_TICKS"), "同一阵地累计接地且驻地盾仍在", "inside_station", REAL)));
                add(effects, skill, "anchor_radius", "range", StationArmor.ANCHOR_RADIUS, "blocks", "ANCHOR_RADIUS",
                        "自身锚点可用", "inside_station", NONE);
                add(effects, skill, "grounded_time", "timing", StationArmor.GROUNDED_TICKS, "ticks", "GROUNDED_TICKS",
                        "累计接地，不要求连续接地；离阵满两秒清空累计，破盾锁满后站稳优先恢复全盾", "inside_station", REAL);
                add(effects, skill, "leave_time", "timing", StationArmor.LEAVE_TICKS, "ticks", "LEAVE_TICKS",
                        "持续离开阵地才移除该来源残盾", "outside_station", REAL);
                add(effects, skill, "break_recovery", "timing", StationArmor.BREAK_RECOVERY_TICKS, "ticks", "BREAK_RECOVERY_TICKS",
                        "此来源护盾被实际来伤耗尽", "on_shield_exhausted", REAL);
                add(effects, skill, "return_fraction", "shield_ratio", StationArmor.RETURN_SHIELD_FRACTION, "ratio", "RETURN_SHIELD_FRACTION",
                        "持续离阵后回阵并累计接地，按当时满盾值取强刷新", "on_shield_grant", NONE);
                add(effects, skill, "strike_restore_fraction", "shield_ratio", StationArmor.STRIKE_RESTORE_FRACTION, "ratio", "STRIKE_RESTORE_FRACTION",
                        "敌人在锚点或钢钉路障旁被壁咚触发【锚击】时，立即补回驻地护盾比例", "on_anchor_strike", NONE);
                inapplicable(effects, skill, "damage", "control", "heal");
            }
            case BreachRhythm ignored -> {
                add(effects, skill, "bonus_window", "timing", BreachRhythm.WINDOW_TICKS, "ticks", "WINDOW_TICKS",
                        "冲击锤或破城冲击在有效窗口内实际撞墙，且被动恢复完毕", "on_wall_hit", REAL);
                add(effects, skill, "precision_window", "timing", BreachRhythm.PRECISION_WINDOW_TICKS, "ticks", "PRECISION_WINDOW_TICKS",
                        "撞上本人钢钉路障且锚击成功时升级为【精准破阵】的强化窗口", "on_wall_hit", REAL);
                add(effects, skill, "internal_cooldown", "timing", BreachRhythm.RECOVERY_TICKS, "ticks", "RECOVERY_TICKS",
                        "墙击已触发被动", "on_wall_hit", REAL);
                add(effects, skill, "major_refund", "cooldown_refund", BreachRhythm.MAJOR_REFUND_TICKS, "ticks", "MAJOR_REFUND_TICKS",
                        "下一次直接普通攻击有效命中，归属已选 E，余量最低为零", "on_effective_basic", REAL);
                add(effects, skill, "anchor_refund", "cooldown_refund", BreachRhythm.ANCHOR_REFUND_TICKS, "ticks", "ANCHOR_REFUND_TICKS",
                        "下一次直接普通攻击有效命中，额外返还 W 战术锚点剩余冷却", "on_effective_basic", REAL);
                add(effects, skill, "precision_major_refund", "cooldown_refund", BreachRhythm.PRECISION_MAJOR_REFUND_TICKS, "ticks", "PRECISION_MAJOR_REFUND_TICKS",
                        "【精准破阵】直接普攻命中返还已选 E 剩余冷却", "on_effective_basic", REAL);
                add(effects, skill, "precision_anchor_refund", "cooldown_refund", BreachRhythm.PRECISION_ANCHOR_REFUND_TICKS, "ticks", "PRECISION_ANCHOR_REFUND_TICKS",
                        "【精准破阵】直接普攻命中返还 W 剩余冷却", "on_effective_basic", REAL);
                add(effects, skill, "precision_wave_radius", "range", BreachRhythm.PRECISION_WAVE_RADIUS, "blocks", "PRECISION_WAVE_RADIUS",
                        "【精准破阵】主目标外压力波扫描半径（仅限可达其他敌人）", "on_effective_basic", NONE);
                add(effects, skill, "precision_wave_ratio", "damage_multiplier", BreachRhythm.PRECISION_WAVE_RATIO, "ratio", "PRECISION_WAVE_RATIO",
                        "【精准破阵】压力波对可达他敌造成的被动附伤比例（无控制、不暴击、不递归）", "on_effective_basic", NONE);
                inapplicable(effects, skill, "control", "shield", "heal");
            }
            case ImpactHammer ignored -> {
                add(effects, skill, "plunge_ticks", "control_duration", ImpactHammer.PLUNGE_TICKS, "ticks", "PLUNGE_TICKS", "坠击减速持续", "on_landing", REAL);
                add(effects, skill, "plunge_slow", "movement_slow", ImpactHammer.PLUNGE_SLOW, "ratio", "PLUNGE_SLOW", "坠击减速", "on_landing", NONE);
                add(effects, skill, "plunge_radius", "range", ImpactHammer.PLUNGE_RADIUS, "blocks", "PLUNGE_RADIUS", "空中向下惯性锤落地减速范围", "on_landing", NONE);
                add(effects, skill, "medium_push", "displacement", ImpactHammer.MEDIUM_PUSH, "blocks", "MEDIUM_PUSH", "二级惯性推距", "on_effective_hit", NONE);
                add(effects, skill, "light_push", "displacement", ImpactHammer.LIGHT_PUSH, "blocks", "LIGHT_PUSH", "一级惯性推距", "on_effective_hit", NONE);
                add(effects, skill, "arc_degrees", "range", ImpactHammer.ARC_DEGREES, "degrees", "ARC_DEGREES",
                        "范围伤害与击退共用扇形角度", "on_cast_commit", NONE);
                add(effects, skill, "hit_range", "range", ImpactHammer.HIT_RANGE, "blocks", "HIT_RANGE",
                        "快按扇区内敌方单位，判身体碰撞箱", "on_cast_commit", NONE);
                add(effects, skill, "max_charge_hit_range", "range", ImpactHammer.MAX_CHARGE_HIT_RANGE, "blocks", "MAX_CHARGE_HIT_RANGE",
                        "满蓄（0.8秒）扇区挥击距离", "on_cast_commit", NONE);
                add(effects, skill, "max_charge_ticks", "timing", ImpactHammer.MAX_CHARGE_TICKS, "ticks", "MAX_CHARGE_TICKS",
                        "长按连续蓄压至自动释放时长（与惯性互斥，硬控打断）", "on_charge_start", REAL);
                add(effects, skill, "charge_slow_ratio", "movement_slow", ImpactHammer.CHARGE_SLOW_RATIO, "ratio", "CHARGE_SLOW_RATIO",
                        "蓄力期间自身移速减速比例", "during_charge", NONE);
                add(effects, skill, "full_charge_direct_bonus", "damage_multiplier", ImpactHammer.FULL_CHARGE_DIRECT_BONUS, "ratio", "FULL_CHARGE_DIRECT_BONUS",
                        "满蓄直伤增幅比例", "on_cast_commit", NONE);
                add(effects, skill, "full_charge_wall_bonus", "damage_multiplier", ImpactHammer.FULL_CHARGE_WALL_BONUS, "ratio", "FULL_CHARGE_WALL_BONUS",
                        "满蓄基础墙伤增幅比例（与完美锚击加算，仅作用基础墙伤）", "on_wall_collision", NONE);
                add(effects, skill, "perfect_wall_bonus", "damage_multiplier", ImpactHammer.PERFECT_WALL_BONUS, "ratio", "PERFECT_WALL_BONUS",
                        "完美锚击基础墙伤增幅比例（与满蓄加算，仅作用基础墙伤）", "on_wall_collision", NONE);
                add(effects, skill, "push", "displacement", ImpactHammer.PUSH_DISTANCE, "blocks", "PUSH_DISTANCE",
                        "扇形内每名敌人有效受击，且无蓄压、惯性或固守区域延长；碰撞和推移减免可截断", "on_effective_hit", NONE);
                add(effects, skill, "max_charge_push", "displacement", ImpactHammer.MAX_CHARGE_PUSH_DISTANCE, "blocks", "MAX_CHARGE_PUSH_DISTANCE",
                        "满蓄（0.8秒）基础击退距离", "on_effective_hit", NONE);
                add(effects, skill, "inertia_push", "displacement", ImpactHammer.INERTIA_PUSH_DISTANCE, "blocks", "INERTIA_PUSH_DISTANCE",
                        "三级惯性击退距离", "on_effective_hit", NONE);
                add(effects, skill, "shockwave_radius", "range", ImpactHammer.SHOCKWAVE_RADIUS, "blocks", "SHOCKWAVE_RADIUS",
                        "【锚击震波】触发半径", "on_wall_collision", NONE);
                add(effects, skill, "shockwave_slow", "movement_slow", ImpactHammer.SHOCKWAVE_SLOW, "ratio", "SHOCKWAVE_SLOW",
                        "【锚击震波】附加减速比例", "on_shockwave_hit", NONE);
                add(effects, skill, "shockwave_slow_duration", "control_duration", ImpactHammer.SHOCKWAVE_SLOW_TICKS, "ticks", "SHOCKWAVE_SLOW_TICKS",
                        "【锚击震波】减速时长", "on_shockwave_hit", REAL);
                effects.add(effect(skill, "wall_window", "timing", field(RivetPush.HAMMER_WALL_WINDOW_TICKS, "ticks",
                        source(RivetPush.class, "HAMMER_WALL_WINDOW_TICKS"), "实际侧墙碰撞可在窗口内追加伤害与控制",
                        "on_primary_push_start", REAL)));
                wallRoots(effects, skill, ImpactHammer.WALL_ROOT_TICKS, ImpactHammer.ANCHOR_ROOT_TICKS);
                inapplicable(effects, skill, "shield", "heal");
            }
            case TacticalAnchor ignored -> {
                add(effects, skill, "placement_range", "range", TacticalAnchor.PLACEMENT_RANGE, "blocks", "PLACEMENT_RANGE",
                        "准星命中已加载且边界内的实体方块侧面（墙面锚点）或开阔地面（钢钉路障）", "on_cast_request", NONE);
                add(effects, skill, "anchor_lifetime", "timing", TacticalAnchor.LIFETIME_TICKS, "ticks", "LIFETIME_TICKS",
                        "墙面锚点持续时长；支撑被破坏则移除，支撑区块未加载时停用", "on_placement_commit", REAL);
                effects.add(effect(skill, "barricade_lifetime", "timing", field(RivetBarricades.LIFETIME_TICKS, "ticks",
                        source(RivetBarricades.class, "LIFETIME_TICKS"), "指地立起的【钢钉路障】持续时长",
                        "on_placement_commit", REAL)));
                effects.add(effect(skill, "barricade_hits_to_break", "trigger", field(RivetBarricades.MAX_HITS, "hits",
                        source(RivetBarricades.class, "MAX_HITS"), "敌方普攻或技能命中路障击碎次数",
                        "on_barricade_hit", NONE)));
                add(effects, skill, "strike_radius", "range", TacticalAnchor.STRIKE_RADIUS, "blocks", "STRIKE_RADIUS",
                        "正式战斗中撞墙触点与该来源可用锚点的距离", "on_wall_collision", NONE);
                add(effects, skill, "perfect_strike_radius", "range", TacticalAnchor.PERFECT_STRIKE_RADIUS, "blocks", "PERFECT_STRIKE_RADIUS",
                        "锚击就绪且撞墙触点距真实锚心半径内优先触发【完美锚击】", "on_wall_collision", NONE);
                add(effects, skill, "strike_recovery", "timing", TacticalAnchor.STRIKE_RECOVERY_TICKS, "ticks", "STRIKE_RECOVERY_TICKS",
                        "普通锚击有效触发才开始，换锚不重置", "on_anchor_strike", REAL);
                add(effects, skill, "perfect_strike_recovery", "timing", TacticalAnchor.PERFECT_STRIKE_RECOVERY_TICKS, "ticks", "PERFECT_STRIKE_RECOVERY_TICKS",
                        "【完美锚击】将本次锚击恢复缩短至 4 秒，换锚不重置", "on_anchor_strike", REAL);
                add(effects, skill, "reclaim_ticks", "timing", TacticalAnchor.RECLAIM_TICKS, "ticks", "RECLAIM_TICKS",
                        "蹲伏 W 锁定 10 格内可见自有装置回收耗时（冷却中亦可启动）", "on_reclaim_start", REAL);
                add(effects, skill, "barricade_reclaim_lock", "timing", TacticalAnchor.BARRICADE_RECLAIM_LOCK_TICKS, "ticks", "BARRICADE_RECLAIM_LOCK_TICKS",
                        "钢钉路障部署首秒禁止回收", "on_placement_commit", REAL);
                add(effects, skill, "reclaim_cooldown_refund_ratio", "cooldown_refund", TacticalAnchor.RECLAIM_COOLDOWN_REFUND_RATIO, "ratio", "RECLAIM_COOLDOWN_REFUND_RATIO",
                        "成功回收返还当前 W 剩余冷却比例，不退蓝不重置锚击", "on_reclaim_complete", REAL);
                effects.add(effect(skill, "preparation_mana", "cost", field(0, "mana", source(AbilityRuntime.class, "preparationFor"),
                        "选角后的准备期且墙面/地面有效；锚击要等正式战斗", "on_placement_commit", NONE)));
                inapplicable(effects, skill, "damage", "control", "shield", "heal");
            }
            case EmergencyStrut ignored -> {
                effects.add(effect(skill, "shield_crush_ticks", "timing", field(RivetInertia.SHIELD_CRUSH_TICKS, "ticks", source(RivetInertia.class, "SHIELD_CRUSH_TICKS"), "重压共享一次实际撞墙", "on_cast_commit", REAL)));
                effects.add(effect(skill, "crush_cap", "damage_multiplier", field(RivetInertia.CRUSH_CAP, "ratio", source(RivetInertia.class, "CRUSH_CAP"), "按自身最大生命封顶", "on_cast_commit", NONE)));
                effects.add(effect(skill, "ally_factor", "displacement_ratio", field(EmergencyStrut.ALLY_FACTOR, "ratio", source(EmergencyStrut.class, "ALLY_FACTOR"), "队友撑架水平击退", "on_knockback", NONE)));
                effects.add(effect(skill, "resonance_ratio", "shield_ratio", field(EmergencyStrut.RESONANCE_RATIO, "ratio", source(EmergencyStrut.class, "RESONANCE_RATIO"), "共振盾同类取高", "on_cast_commit", NONE)));
                effects.add(effect(skill, "resonance_radius", "range", field(EmergencyStrut.RESONANCE_RADIUS, "blocks", source(EmergencyStrut.class, "RESONANCE_RADIUS"), "近装置施放时自有锚心共振范围", "on_cast_commit", NONE)));
                add(effects, skill, "ally_radius", "range", EmergencyStrut.ALLY_RADIUS, "blocks", "ALLY_RADIUS",
                        "盟友存活且位于施法者周围，自身始终计入", "on_cast_commit", NONE);
                add(effects, skill, "shield_duration", "shield_duration", EmergencyStrut.SHIELD_TICKS, "ticks", "SHIELD_TICKS",
                        "同来源按同类撑架最高剩余盾规则更新", "on_shield_grant", REAL);
                add(effects, skill, "self_knockback_factor", "displacement_ratio", EmergencyStrut.KNOCKBACK_FACTOR, "ratio", "KNOCKBACK_FACTOR",
                        "仅施法者在撑架持续时间内受到击退", "on_knockback", NONE);
                add(effects, skill, "anchor_radius", "range", EmergencyStrut.ANCHOR_RADIUS, "blocks", "ANCHOR_RADIUS",
                        "施法点与自己有效锚点或钢钉路障之间的距离", "on_cast_commit", NONE);
                add(effects, skill, "anchor_refund", "cooldown_refund", EmergencyStrut.ANCHOR_REFUND_TICKS, "ticks", "ANCHOR_REFUND_TICKS",
                        "施放时在锚点/路障返还范围内，W 剩余冷却最低为零，并刷新路障耐久", "on_cast_commit", REAL);
                effects.add(effect(skill, "shield_crush_ratio", "damage_multiplier", field(RivetInertia.SHIELD_CRUSH_RATIO, "ratio",
                        source(RivetInertia.class, "SHIELD_CRUSH_RATIO"), "近自有装置或阵内撑架生效后记录有效总盾，冲击锤或破城首次撞墙独立物理附伤",
                        "on_cast_commit", NONE)));
                inapplicable(effects, skill, "damage", "control", "heal");
            }
            case TowCable ignored -> {
                add(effects, skill, "glide", "displacement", TowCable.GLIDE, "blocks", "GLIDE", "松索滑行上限", "during_motion", NONE);
                add(effects, skill, "offset", "displacement", TowCable.OFFSET, "blocks", "OFFSET", "侧偏上限", "during_motion", NONE);
                add(effects, skill, "lock", "windup", TowCable.LOCK, "ticks", "LOCK", "抓钩锁定", "on_cast_request", ACTION);
                add(effects, skill, "anchor_range", "range", TowCable.RANGE, "blocks", "RANGE", TOW_TARGET, "on_cast_request", NONE);
                add(effects, skill, "motion_duration", "displacement_duration", TowCable.MOTION_TICKS, "ticks", "MOTION_TICKS",
                        "长距牵引时长，短距缩短，途中可断索接冲击锤或破城", "on_cast_commit", ACTION);
                effects.add(effect(skill, "inertia_window", "timing", field(RivetInertia.INERTIA_TICKS, "ticks",
                        source(RivetInertia.class, "INERTIA_TICKS"), "仅正常到达或主动松索后的惯性窗口",
                        "on_tow_end", REAL)));
                inapplicable(effects, skill, "damage", "control", "shield", "heal");
            }
            case HoldProtocol ignored -> {
                effects.add(effect(skill, "ally_ratio", "shield_ratio", field(HoldProtocol.ALLY_RATIO, "ratio", source(HoldProtocol.class, "ALLY_RATIO"), "其他友方英雄首次入阵", "on_shield_grant", NONE)));
                add(effects, skill, "anchor_range", "range", HoldProtocol.ANCHOR_RANGE, "blocks", "ANCHOR_RANGE",
                        "以当前自身有效锚点为中心锁定区域", "on_cast_request", NONE);
                add(effects, skill, "zone_radius", "range", HoldProtocol.ZONE_RADIUS, "blocks", "ZONE_RADIUS",
                        "外沿强化为可触发锚击的【加固护栏】，阵内壁咚引动共振震波", "inside_zone", NONE);
                add(effects, skill, "zone_duration", "shield_duration", HoldProtocol.ZONE_TICKS, "ticks", "ZONE_TICKS",
                        "从施法提交到区域结束，自盾在施法者首次入区时取剩余时间", "on_cast_commit", REAL);
                add(effects, skill, "incoming_damage_factor", "damage_reduction_ratio", HoldProtocol.INCOMING_DAMAGE_FACTOR, "ratio", "INCOMING_DAMAGE_FACTOR",
                        "阵内友方非真实伤害，重叠不叠加", "on_incoming_damage", NONE);
                add(effects, skill, "hammer_extension_rule", "displacement_rule", "target_inside_zone", "rule", "extendsHammer",
                        "目标在施法者自己的固守区域内才采用冲击锤延长距离", "on_effective_hammer_hit", NONE);
                inapplicable(effects, skill, "damage", "control", "heal");
            }
            case BreachCharge ignored -> {
                add(effects, skill, "contact_radius", "range", BreachCharge.CONTACT_RADIUS, "blocks", "CONTACT_RADIUS",
                        "冲锋基础判定半径，另加通用突进容差 0.25 格后扩展目标碰撞箱", "during_motion", NONE);
                add(effects, skill, "side_push", "displacement", BreachCharge.SIDE_PUSH, "blocks", "SIDE_PUSH", "后续敌人侧推一次", "on_effective_hit", NONE);
                add(effects, skill, "turn_per_tick", "angular_speed", BreachCharge.TURN_PER_TICK, "degrees/tick", "TURN_PER_TICK", "每行动刻最大转向角度", "during_motion", ACTION);
                add(effects, skill, "carry_turn", "angle", BreachCharge.CARRY_TURN, "degrees", "CARRY_TURN", "夹持首敌后重新计算的累计转向", "during_motion", NONE);
                add(effects, skill, "turn", "angle", BreachCharge.TURN, "degrees", "TURN", "累计转向", "during_motion", NONE);
                add(effects, skill, "medium_windup", "windup", BreachCharge.MEDIUM_WINDUP, "ticks", "MEDIUM_WINDUP", "二级惯性前摇", "on_cast_request", ACTION);
                add(effects, skill, "light_windup", "windup", BreachCharge.LIGHT_WINDUP, "ticks", "LIGHT_WINDUP", "一级惯性前摇", "on_cast_request", ACTION);
                add(effects, skill, "dash_range", "displacement", BreachCharge.DISTANCE, "blocks", "DISTANCE",
                        "完成蓄力后开始，地形和中断可缩短；首位有效命中者受带行", "on_cast_commit", NONE);
                add(effects, skill, "inertia_windup", "windup", BreachCharge.INERTIA_WINDUP_TICKS, "ticks", "INERTIA_WINDUP_TICKS",
                        "三级惯性前摇", "on_cast_request", ACTION);
                add(effects, skill, "motion_duration", "displacement_duration", BreachCharge.MOTION_TICKS, "ticks", "MOTION_TICKS",
                        "受行动缓时影响的冲锋进度，碰撞或中断可提前结束", "on_cast_commit", ACTION);
                add(effects, skill, "barricade_root", "control_duration", BreachCharge.BARRICADE_ROOT_TICKS, "ticks", "BARRICADE_ROOT_TICKS",
                        "顶撞到己方【钢钉路障】时震碎路障触发双倍震波并禁锢", "on_barricade_shatter", REAL);
                wallRoots(effects, skill, BreachCharge.WALL_ROOT_TICKS, BreachCharge.ANCHOR_ROOT_TICKS);
                inapplicable(effects, skill, "shield", "heal");
            }
            default -> throw new IllegalArgumentException(skill.getId());
        }
    }

    private static void wallRoots(JsonArray effects, AbilitySkill skill, int wallRoot, int anchorRoot) {
        add(effects, skill, "wall_root", "control_duration", wallRoot, "ticks", "WALL_ROOT_TICKS",
                "有效撞墙，普通墙击；名义定身在韧性及同目标递减前", "on_collision", REAL);
        add(effects, skill, "anchor_root", "control_duration", anchorRoot, "ticks", "ANCHOR_ROOT_TICKS",
                ANCHOR_STRIKE + "；名义定身在韧性及同目标递减前", "on_collision", REAL);
        effects.add(effect(skill, "wall_root_dr_window", "timing", field(RivetPush.WALL_ROOT_DR_TICKS, "ticks",
                source(RivetPush.class, "WALL_ROOT_DR_TICKS"), "同一目标在窗口内再次撞墙，名义定身减半",
                "on_previous_wall_collision", REAL)));
    }

    private static void add(JsonArray effects, AbilitySkill skill, String id, String type, Object value,
            String unit, String member, String condition, String sampledAt, String clock) {
        effects.add(effect(skill, id, type, field(value, unit, source(skill.getClass(), member), condition, sampledAt, clock)));
    }

    private static void inapplicable(JsonArray effects, AbilitySkill skill, String... types) {
        for (String type : types) {
            effects.add(effect(skill, type, type, gap("not_applicable", "none", source(skill.getClass(), "release"),
                    "该技能自身", "on_effect", NONE, "该效果无独立结算")));
        }
    }
}
