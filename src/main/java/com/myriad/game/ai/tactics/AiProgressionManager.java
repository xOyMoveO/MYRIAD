package com.myriad.game.ai.tactics;

import com.myriad.character.AttributeSpecializations;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import java.util.List;
import java.util.UUID;

/**
 * Dynamic in-match progression for the 6 first-batch AI heroes:
 * - Two complete, mutually-exclusive endgame skill builds per hero (zero cross-branch illegal picks)
 * - In-field & while-dead attribute purchasing + rank-4/8 specialization choices (no gold hoarding)
 * - Fountain-only tactical supply purchasing & in-combat usage, including mandatory anti-stealth
 *   counter-buying and deployment when facing stealth enemies (e.g. Yingxiao).
 */
public final class AiProgressionManager {
    public record HeroBuild(
            String buildName,
            String passiveId,
            String normal1Id,
            String normal2Id,
            String majorId,
            String ultimateId,
            List<String> attributePriority,
            AttributeSpecializations.Option strengthSpec,
            AttributeSpecializations.Option wisdomSpec,
            AttributeSpecializations.Option speedSpec,
            AttributeSpecializations.Option defenseSpec,
            AttributeSpecializations.Option cooldownSpec) {

        public List<String> legalSkillIds() {
            return List.of(passiveId, normal1Id, normal2Id, majorId, ultimateId);
        }
    }

    private final HeroBuild selectedBuild;
    private long lastProgressTick = -1_000_000L;
    private long lastSupplyUseTick = -1_000_000L;

    public AiProgressionManager(CharacterType hero, boolean alternateBuild) {
        this.selectedBuild = buildFor(hero, alternateBuild);
    }

    public HeroBuild build() {
        return selectedBuild;
    }

    /** Returns the two complete, legally compatible endgame builds for each of the 6 first-batch AI heroes. */
    public static HeroBuild buildFor(CharacterType hero, boolean buildB) {
        if (hero == null) hero = CharacterType.CHIXIAO;
        return switch (hero) {
            case CHIXIAO -> !buildB
                    // 反锋坦战
                    ? new HeroBuild("chixiao_parry_tank",
                            "g2_chixiao_pb", "g2_chixiao_n1", "g2_chixiao_n2", "g2_chixiao_ma", "g2_chixiao_ub",
                            List.of("defense", "strength", "cooldown", "movement_speed"),
                            AttributeSpecializations.Option.ARMOR_PIERCE, AttributeSpecializations.Option.BLESSING,
                            AttributeSpecializations.Option.LIGHTFOOT, AttributeSpecializations.Option.STEELBONE,
                            AttributeSpecializations.Option.COMBO)
                    // 破军收割
                    : new HeroBuild("chixiao_reaper",
                            "g2_chixiao_pa", "g2_chixiao_n1", "g2_chixiao_n2", "g2_chixiao_mb", "g2_chixiao_ua",
                            List.of("strength", "cooldown", "defense", "movement_speed"),
                            AttributeSpecializations.Option.PURSUIT, AttributeSpecializations.Option.BLESSING,
                            AttributeSpecializations.Option.FLURRY, AttributeSpecializations.Option.STEELBONE,
                            AttributeSpecializations.Option.COMBO);
            case FENJUE -> !buildB
                    // 牢笼火海
                    ? new HeroBuild("fenjue_cage_sea",
                            "g1_fenjue_pa", "g1_fenjue_n1", "g1_fenjue_n2", "g1_fenjue_ma", "g1_fenjue_ua",
                            List.of("strength", "cooldown", "defense", "movement_speed"),
                            AttributeSpecializations.Option.ARMOR_PIERCE, AttributeSpecializations.Option.MAGIC_PIERCE,
                            AttributeSpecializations.Option.LIGHTFOOT, AttributeSpecializations.Option.SPIRIT_ARMOR,
                            AttributeSpecializations.Option.BREATH)
                    // 爆发战甲
                    : new HeroBuild("fenjue_burst_armor",
                            "g1_fenjue_pb", "g1_fenjue_n1", "g1_fenjue_n2", "g1_fenjue_mb", "g1_fenjue_ub",
                            List.of("strength", "defense", "cooldown", "movement_speed"),
                            AttributeSpecializations.Option.PURSUIT, AttributeSpecializations.Option.MAGIC_PIERCE,
                            AttributeSpecializations.Option.FLURRY, AttributeSpecializations.Option.STEELBONE,
                            AttributeSpecializations.Option.COMBO);
            case HANZE -> !buildB
                    // 冰封群控
                    ? new HeroBuild("hanze_freeze_cc",
                            "g2_hanze_pa", "g2_hanze_n1", "g2_hanze_n2", "g2_hanze_ma", "g2_hanze_ua",
                            List.of("wisdom", "cooldown", "defense", "movement_speed"),
                            AttributeSpecializations.Option.ARMOR_PIERCE, AttributeSpecializations.Option.MAGIC_PIERCE,
                            AttributeSpecializations.Option.LIGHTFOOT, AttributeSpecializations.Option.SPIRIT_ARMOR,
                            AttributeSpecializations.Option.BREATH)
                    // 冰棱壁垒
                    : new HeroBuild("hanze_lance_bastion",
                            "g2_hanze_pb", "g2_hanze_n1", "g2_hanze_n2", "g2_hanze_mb", "g2_hanze_ub",
                            List.of("wisdom", "defense", "cooldown", "movement_speed"),
                            AttributeSpecializations.Option.ARMOR_PIERCE, AttributeSpecializations.Option.MAGIC_PIERCE,
                            AttributeSpecializations.Option.LIGHTFOOT, AttributeSpecializations.Option.STEELBONE,
                            AttributeSpecializations.Option.COMBO);
            case LUOXIA -> !buildB
                    // 追霞飞羽
                    ? new HeroBuild("luoxia_chase_feathers",
                            "luoxia_chase_dusk", "luoxia_dusk_mark", "luoxia_slant_step", "luoxia_feather_burst", "luoxia_thousand_feathers",
                            List.of("speed", "strength", "movement_speed", "defense"),
                            AttributeSpecializations.Option.ARMOR_PIERCE, AttributeSpecializations.Option.MAGIC_PIERCE,
                            AttributeSpecializations.Option.FLURRY, AttributeSpecializations.Option.STEELBONE,
                            AttributeSpecializations.Option.COMBO)
                    // 凝霞残阳
                    : new HeroBuild("luoxia_steady_last_sun",
                            "luoxia_steady_dusk", "luoxia_dusk_mark", "luoxia_slant_step", "luoxia_last_sun", "luoxia_sunset_line",
                            List.of("strength", "speed", "cooldown", "movement_speed"),
                            AttributeSpecializations.Option.PURSUIT, AttributeSpecializations.Option.MAGIC_PIERCE,
                            AttributeSpecializations.Option.LIGHTFOOT, AttributeSpecializations.Option.SPIRIT_ARMOR,
                            AttributeSpecializations.Option.BREATH);
            case QINGLUO -> !buildB
                    // 丹阵春晖
                    ? new HeroBuild("qingluo_ward_spring",
                            "g2_qingluo_pa", "g2_qingluo_n1", "g2_qingluo_n2", "g2_qingluo_ma", "g2_qingluo_ua",
                            List.of("wisdom", "cooldown", "defense", "movement_speed"),
                            AttributeSpecializations.Option.ARMOR_PIERCE, AttributeSpecializations.Option.BLESSING,
                            AttributeSpecializations.Option.LIGHTFOOT, AttributeSpecializations.Option.SPIRIT_ARMOR,
                            AttributeSpecializations.Option.BREATH)
                    // 采灵千丝悬壶
                    : new HeroBuild("qingluo_silk_borrowed_life",
                            "g2_qingluo_pb", "g2_qingluo_n1", "g2_qingluo_n2", "g2_qingluo_mb", "g2_qingluo_ub",
                            List.of("wisdom", "defense", "cooldown", "movement_speed"),
                            AttributeSpecializations.Option.ARMOR_PIERCE, AttributeSpecializations.Option.BLESSING,
                            AttributeSpecializations.Option.LIGHTFOOT, AttributeSpecializations.Option.STEELBONE,
                            AttributeSpecializations.Option.BREATH);
            case TIANXING -> !buildB
                    // 护体九天
                    ? new HeroBuild("tianxing_ward_nine_heavens",
                            "g1_tianxing_pa", "g1_tianxing_n1", "g1_tianxing_n2", "g1_tianxing_ma", "g1_tianxing_ua",
                            List.of("wisdom", "cooldown", "defense", "movement_speed"),
                            AttributeSpecializations.Option.ARMOR_PIERCE, AttributeSpecializations.Option.MAGIC_PIERCE,
                            AttributeSpecializations.Option.LIGHTFOOT, AttributeSpecializations.Option.SPIRIT_ARMOR,
                            AttributeSpecializations.Option.COMBO)
                    // 共鸣斩雷裁决
                    : new HeroBuild("tianxing_resonance_verdict",
                            "g1_tianxing_pb", "g1_tianxing_n1", "g1_tianxing_n2", "g1_tianxing_mb", "g1_tianxing_ub",
                            List.of("wisdom", "strength", "cooldown", "movement_speed"),
                            AttributeSpecializations.Option.PURSUIT, AttributeSpecializations.Option.MAGIC_PIERCE,
                            AttributeSpecializations.Option.FLURRY, AttributeSpecializations.Option.STEELBONE,
                            AttributeSpecializations.Option.COMBO);
            default -> buildFor(CharacterType.CHIXIAO, false);
        };
    }

    /**
     * Executes legal skill learning/upgrading, dynamic attribute purchasing, specialization choices,
     * and fountain supply purchases strictly via {@link AiActionGateway}.
     */
    public void tickProgression(
            AiHeroPlayer player,
            MatchSeat seat,
            AiObservation obs,
            AiActionGateway actions,
            long now) {
        // Stagger progression ticks across seats so 5 AIs never run attribute/skill syncs on the exact same tick!
        int seatSlot = seat == null ? 0 : Math.floorMod(seat.seatIndex(), 5);
        if (lastProgressTick >= 0L && (now - lastProgressTick < 10L || Math.floorMod(now, 5L) != seatSlot)) return;
        if (lastProgressTick < 0L && Math.floorMod(now, 5L) != seatSlot) return;
        lastProgressTick = now;

        PlayerData data = PlayerDataProvider.get(player);
        if (data == null) return;

        // 1. Learn free passive + spend ALL available skill points along the chosen compatible build.
        // CRITICAL: Always unlock rank 1 of Q -> W -> E at Lv.1-3 BEFORE stacking rank 2+ on any single skill!
        if (data.skillLevel(selectedBuild.passiveId()) <= 0) {
            actions.learnOrUpgradeSkill(player, selectedBuild.passiveId());
        }
        int skillGuard = 0;
        while (data.getSkillPoints() > 0 && skillGuard++ < 6) {
            boolean spent = false;
            // Priority A: Unlock/upgrade Ultimate at Lv.4/8/12 whenever legally available.
            if (actions.learnOrUpgradeSkill(player, selectedBuild.ultimateId()).accepted()) {
                spent = true;
            }
            // Priority B: Unlock rank 1 of every basic skill first (Q -> W -> E; Qingluo Q -> E -> W).
            if (!spent) {
                List<String> unlockOrder = "qingluo".equals(data.getCharacterId())
                        ? List.of(selectedBuild.normal1Id(), selectedBuild.majorId(), selectedBuild.normal2Id())
                        : List.of(selectedBuild.normal1Id(), selectedBuild.normal2Id(), selectedBuild.majorId());
                for (String skillId : unlockOrder) {
                    if (data.skillLevel(skillId) <= 0 && actions.learnOrUpgradeSkill(player, skillId).accepted()) {
                        spent = true;
                        break;
                    }
                }
            }
            // Priority C: Once Q/W/E are all unlocked, max Q -> E -> W.
            if (!spent) {
                for (String skillId : List.of(
                        selectedBuild.normal1Id(),
                        selectedBuild.majorId(),
                        selectedBuild.normal2Id())) {
                    if (actions.learnOrUpgradeSkill(player, skillId).accepted()) {
                        spent = true;
                        break;
                    }
                }
            }
            if (!spent) break;
        }

        // 2. Choose attribute specializations immediately upon reaching rank 4 on any attribute.
        for (String attr : selectedBuild.attributePriority()) {
            if (FirstGroupGrowth.MOVEMENT_SPEED.equals(attr)) continue;
            int rank = data.firstGroupAttribute(attr);
            if (rank >= AttributeSpecializations.UNLOCK_RANK && data.specialization(attr) == 0) {
                AttributeSpecializations.Option opt = specializationFor(attr);
                if (opt != null) {
                    actions.chooseSpecialization(player, opt.actionId(), rank);
                }
            }
        }

        // 3. Fountain-only tactical supplies (check anti-stealth mandate before spending gold on attributes!).
        boolean antiStealthDuty = obs != null && obs.arena().enemyTeamHasStealthHero()
                && isDesignatedAntiStealthSeat(seat);
        if (obs != null && obs.self().alive() && obs.self().inOwnFountain()) {
            if (antiStealthDuty && !obs.self().hasTrueSightItem()
                    && data.getGold() >= TacticalSupplySystem.supplyPrice("true_sight_charm")) {
                actions.buySupply(player, "true_sight_charm");
            }
            if (!obs.self().hasWardItem() && data.getGold() >= TacticalSupplySystem.supplyPrice("scout_totem")
                    && obs.arena().matchElapsedTicks() >= 1200L) {
                actions.buySupply(player, "scout_totem");
            }
            if (!obs.self().hasHealingPill() && data.getGold() >= TacticalSupplySystem.supplyPrice("blood_pill")) {
                actions.buySupply(player, "blood_pill");
            }
            boolean manaHungry = "hanze".equals(data.getCharacterId())
                    || "qingluo".equals(data.getCharacterId())
                    || "tianxing".equals(data.getCharacterId());
            if (manaHungry && !obs.self().hasManaPill()
                    && data.getGold() >= TacticalSupplySystem.supplyPrice("mana_pill")) {
                actions.buySupply(player, "mana_pill");
            }
        }

        // 4. Dynamic attribute purchasing (works in-field OR while waiting to respawn; never hoards gold!).
        int reserveForAntiStealth = (antiStealthDuty && obs != null && !obs.self().hasTrueSightItem()) ? 300 : 0;
        int maxBuysThisTick = (obs == null || obs.self().inOwnFountain()) ? 4 : 2;
        for (int tries = 0; tries < maxBuysThisTick; tries++) {
            String nextAttr = pickNextAttributeToBuy(data, obs);
            if (nextAttr == null) break;
            int rank = data.firstGroupAttribute(nextAttr);
            long price = FirstGroupGrowth.price(nextAttr, rank);
            if (price < 0 || data.getGold() - reserveForAntiStealth < price) break;
            if (!actions.buyAttribute(player, nextAttr).accepted()) break;
        }
    }

    /** Uses tactical supplies in combat (blood pill, mana pill, scout totem, true sight charm). */
    public void tickSupplies(AiHeroPlayer player, AiObservation obs, AiActionGateway actions, long now) {
        if (obs == null || !obs.self().alive() || now - lastSupplyUseTick < 20L) return;
        // Belt slot 0 = potions (blood/mana), slot 1 = vision (totem/true_sight), slot 2 = trap.
        if (obs.self().hasHealingPill() && obs.self().hpRatio() < 0.60f) {
            if (actions.useSupplyBelt(player, 0).accepted()) {
                lastSupplyUseTick = now;
                return;
            }
        }
        if (obs.self().hasManaPill() && obs.self().manaRatio() < 0.35f) {
            if (actions.useSupplyBelt(player, 0).accepted()) {
                lastSupplyUseTick = now;
                return;
            }
        }
        // Deploy true sight charm or scout totem against stealth enemies or near brush/crab!
        boolean stealthThreat = obs.arena().enemyTeamHasStealthHero() && !obs.self().hasTrueSight();
        if (stealthThreat && (obs.self().hasTrueSightItem() || obs.self().hasWardItem())) {
            if (actions.useSupplyBelt(player, 1).accepted()) {
                lastSupplyUseTick = now;
                return;
            }
        }
        if (obs.self().hasWardItem() && obs.arena().matchElapsedTicks() >= 3000L && !obs.visibleEnemies().isEmpty()) {
            if (actions.useSupplyBelt(player, 1).accepted()) {
                lastSupplyUseTick = now;
            }
        }
    }

    private String pickNextAttributeToBuy(PlayerData data, AiObservation obs) {
        // Choose the highest-priority attribute that keeps balanced scaling without overspending on one stat.
        List<String> order = selectedBuild.attributePriority();
        int bestScore = Integer.MAX_VALUE;
        String chosen = null;
        for (int i = 0; i < order.size(); i++) {
            String attr = order.get(i);
            int rank = data.firstGroupAttribute(attr);
            long price = FirstGroupGrowth.price(attr, rank);
            if (price < 0 || data.getGold() < price) continue;
            // Slight bias toward primary stats (index 0, 1) until rank 4 specialization unlock.
            int weightedRank = rank * 2 + i;
            if (weightedRank < bestScore) {
                bestScore = weightedRank;
                chosen = attr;
            }
        }
        return chosen;
    }

    private AttributeSpecializations.Option specializationFor(String attr) {
        return switch (attr) {
            case "strength" -> selectedBuild.strengthSpec();
            case "wisdom" -> selectedBuild.wisdomSpec();
            case "speed" -> selectedBuild.speedSpec();
            case "defense" -> selectedBuild.defenseSpec();
            case "cooldown" -> selectedBuild.cooldownSpec();
            default -> null;
        };
    }

    /** Deterministically designates at least one AI seat on the faction to carry anti-stealth supplies. */
    public static boolean isDesignatedAntiStealthSeat(MatchSeat seat) {
        if (seat == null || !seat.isAi()) return false;
        int lowestAiSeat = Integer.MAX_VALUE;
        for (MatchSeat s : AiMatchRuntime.aiSeats()) {
            if (s.faction() == seat.faction() && s.seatIndex() < lowestAiSeat) {
                lowestAiSeat = s.seatIndex();
            }
        }
        return seat.seatIndex() == lowestAiSeat;
    }
}
