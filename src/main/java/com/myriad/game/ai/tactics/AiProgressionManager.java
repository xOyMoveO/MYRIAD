package com.myriad.game.ai.tactics;

import com.myriad.character.AttributeSpecializations;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.network.payload.UseSupplyPayload;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import java.util.List;

/**
 * Dynamic in-match progression for the 6 first-batch AI heroes:
 * <ul>
 *   <li>Two complete, mutually-exclusive endgame skill builds per hero (zero cross-branch picks)</li>
 *   <li>High-tempo Rank-4 primary-stat specialization rush (never wastes 600g on low-value early
 *       movement_speed before 6:00, and buys attributes BEFORE optional pills so gold is never burned)</li>
 *   <li>Adaptive defense specialization (STEELBONE vs physical-heavy / SPIRIT_ARMOR vs magic-heavy)</li>
 *   <li>Disciplined fountain supplies & non-spamming belt usage + mandatory anti-stealth counter-buy</li>
 * </ul>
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
    private final List<String> unlockOrder;
    private final List<String> upgradeOrder;
    private long lastSeenStealthThreat = -1_000_000L;
    private long retryWardAt;
    private long lastProgressTick = -1_000_000L;
    private long lastSupplyUseTick = -1_000_000L;
    private long lastBloodBuyTick = -1_000_000L;
    private long lastManaBuyTick = -1_000_000L;
    private long lastWardBuyTick = -1_000_000L;

    public AiProgressionManager(CharacterType hero, boolean alternateBuild) {
        this.selectedBuild = buildFor(hero, alternateBuild);
        var b = selectedBuild;
        unlockOrder = hero == CharacterType.QINGLUO
                ? List.of(b.normal1Id(), b.majorId(), b.normal2Id())
                : List.of(b.normal1Id(), b.normal2Id(), b.majorId());
        upgradeOrder = List.of(b.normal1Id(), b.majorId(), b.normal2Id());
    }

    public HeroBuild build() {
        return selectedBuild;
    }

    /** Returns the two complete, legally compatible endgame builds for each of the 6 first-batch AI heroes. */
    public static HeroBuild buildFor(CharacterType hero, boolean buildB) {
        if (hero == null) hero = CharacterType.CHIXIAO;
        return switch (hero) {
            case CHIXIAO -> !buildB
                    ? new HeroBuild("chixiao_parry_tank",
                            "g2_chixiao_pb", "g2_chixiao_n1", "g2_chixiao_n2", "g2_chixiao_ma", "g2_chixiao_ub",
                            List.of("defense", "strength", "cooldown", "movement_speed"),
                            AttributeSpecializations.Option.ARMOR_PIERCE, AttributeSpecializations.Option.BLESSING,
                            AttributeSpecializations.Option.LIGHTFOOT, AttributeSpecializations.Option.STEELBONE,
                            AttributeSpecializations.Option.COMBO)
                    : new HeroBuild("chixiao_reaper",
                            "g2_chixiao_pa", "g2_chixiao_n1", "g2_chixiao_n2", "g2_chixiao_mb", "g2_chixiao_ua",
                            List.of("strength", "cooldown", "defense", "movement_speed"),
                            AttributeSpecializations.Option.PURSUIT, AttributeSpecializations.Option.BLESSING,
                            AttributeSpecializations.Option.FLURRY, AttributeSpecializations.Option.STEELBONE,
                            AttributeSpecializations.Option.COMBO);
            case FENJUE -> !buildB
                    ? new HeroBuild("fenjue_cage_sea",
                            "g1_fenjue_pa", "g1_fenjue_n1", "g1_fenjue_n2", "g1_fenjue_ma", "g1_fenjue_ua",
                            List.of("strength", "cooldown", "defense", "movement_speed"),
                            AttributeSpecializations.Option.ARMOR_PIERCE, AttributeSpecializations.Option.MAGIC_PIERCE,
                            AttributeSpecializations.Option.LIGHTFOOT, AttributeSpecializations.Option.SPIRIT_ARMOR,
                            AttributeSpecializations.Option.BREATH)
                    : new HeroBuild("fenjue_burst_armor",
                            "g1_fenjue_pb", "g1_fenjue_n1", "g1_fenjue_n2", "g1_fenjue_mb", "g1_fenjue_ub",
                            List.of("strength", "defense", "cooldown", "movement_speed"),
                            AttributeSpecializations.Option.PURSUIT, AttributeSpecializations.Option.MAGIC_PIERCE,
                            AttributeSpecializations.Option.FLURRY, AttributeSpecializations.Option.STEELBONE,
                            AttributeSpecializations.Option.COMBO);
            case HANZE -> !buildB
                    ? new HeroBuild("hanze_freeze_cc",
                            "g2_hanze_pa", "g2_hanze_n1", "g2_hanze_n2", "g2_hanze_ma", "g2_hanze_ua",
                            List.of("wisdom", "cooldown", "defense", "movement_speed"),
                            AttributeSpecializations.Option.ARMOR_PIERCE, AttributeSpecializations.Option.MAGIC_PIERCE,
                            AttributeSpecializations.Option.LIGHTFOOT, AttributeSpecializations.Option.SPIRIT_ARMOR,
                            AttributeSpecializations.Option.BREATH)
                    : new HeroBuild("hanze_lance_bastion",
                            "g2_hanze_pb", "g2_hanze_n1", "g2_hanze_n2", "g2_hanze_mb", "g2_hanze_ub",
                            List.of("wisdom", "defense", "cooldown", "movement_speed"),
                            AttributeSpecializations.Option.ARMOR_PIERCE, AttributeSpecializations.Option.MAGIC_PIERCE,
                            AttributeSpecializations.Option.LIGHTFOOT, AttributeSpecializations.Option.STEELBONE,
                            AttributeSpecializations.Option.COMBO);
            case LUOXIA -> !buildB
                    ? new HeroBuild("luoxia_chase_feathers",
                            "luoxia_chase_dusk", "luoxia_dusk_mark", "luoxia_slant_step", "luoxia_feather_burst", "luoxia_thousand_feathers",
                            List.of("speed", "strength", "defense", "movement_speed"),
                            AttributeSpecializations.Option.ARMOR_PIERCE, AttributeSpecializations.Option.MAGIC_PIERCE,
                            AttributeSpecializations.Option.FLURRY, AttributeSpecializations.Option.STEELBONE,
                            AttributeSpecializations.Option.COMBO)
                    : new HeroBuild("luoxia_steady_last_sun",
                            "luoxia_steady_dusk", "luoxia_dusk_mark", "luoxia_slant_step", "luoxia_last_sun", "luoxia_sunset_line",
                            List.of("strength", "speed", "cooldown", "movement_speed"),
                            AttributeSpecializations.Option.PURSUIT, AttributeSpecializations.Option.MAGIC_PIERCE,
                            AttributeSpecializations.Option.LIGHTFOOT, AttributeSpecializations.Option.SPIRIT_ARMOR,
                            AttributeSpecializations.Option.BREATH);
            case QINGLUO -> !buildB
                    ? new HeroBuild("qingluo_ward_spring",
                            "g2_qingluo_pa", "g2_qingluo_n1", "g2_qingluo_n2", "g2_qingluo_ma", "g2_qingluo_ua",
                            List.of("wisdom", "cooldown", "defense", "movement_speed"),
                            AttributeSpecializations.Option.ARMOR_PIERCE, AttributeSpecializations.Option.BLESSING,
                            AttributeSpecializations.Option.LIGHTFOOT, AttributeSpecializations.Option.SPIRIT_ARMOR,
                            AttributeSpecializations.Option.BREATH)
                    : new HeroBuild("qingluo_silk_borrowed_life",
                            "g2_qingluo_pb", "g2_qingluo_n1", "g2_qingluo_n2", "g2_qingluo_mb", "g2_qingluo_ub",
                            List.of("wisdom", "defense", "cooldown", "movement_speed"),
                            AttributeSpecializations.Option.ARMOR_PIERCE, AttributeSpecializations.Option.BLESSING,
                            AttributeSpecializations.Option.LIGHTFOOT, AttributeSpecializations.Option.STEELBONE,
                            AttributeSpecializations.Option.BREATH);
            case TIANXING -> !buildB
                    ? new HeroBuild("tianxing_ward_nine_heavens",
                            "g1_tianxing_pa", "g1_tianxing_n1", "g1_tianxing_n2", "g1_tianxing_ma", "g1_tianxing_ua",
                            List.of("wisdom", "cooldown", "defense", "movement_speed"),
                            AttributeSpecializations.Option.ARMOR_PIERCE, AttributeSpecializations.Option.MAGIC_PIERCE,
                            AttributeSpecializations.Option.LIGHTFOOT, AttributeSpecializations.Option.SPIRIT_ARMOR,
                            AttributeSpecializations.Option.COMBO)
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
     * Executes legal skill upgrades, Rank-4-focused attribute purchasing, adaptive specializations,
     * and disciplined fountain supplies strictly via {@link AiActionGateway}.
     */
    public void tickProgression(
            AiHeroPlayer player,
            MatchSeat seat,
            AiObservation obs,
            AiActionGateway actions,
            long now) {
        int seatSlot = seat == null ? 0 : Math.floorMod(seat.seatIndex(), 10);
        if (lastProgressTick >= 0L && (now - lastProgressTick < 10L || Math.floorMod(now, 10L) != seatSlot)) return;
        if (lastProgressTick < 0L && Math.floorMod(now, 10L) != seatSlot) return;
        lastProgressTick = now;

        PlayerData data = PlayerDataProvider.get(player);
        if (data == null) return;

        // The eligibility check is shared with the real skill menu, including the 4/8/12 ultimate gates.
        if (data.skillLevel(selectedBuild.passiveId()) <= 0 && canLearn(data, selectedBuild.passiveId())) {
            actions.learnOrUpgradeSkill(player, selectedBuild.passiveId());
        }
        for (int i = 0; data.getSkillPoints() > 0 && i < 6; i++) {
            String next = nextSkill(data);
            if (next == null || !actions.learnOrUpgradeSkill(player, next).accepted()) break;
        }

        // 2. Choose attribute specializations immediately upon reaching rank 4 (adaptive armor vs MR!).
        for (String attr : selectedBuild.attributePriority()) {
            if (FirstGroupGrowth.MOVEMENT_SPEED.equals(attr)) continue;
            int rank = data.firstGroupAttribute(attr);
            if (rank >= AttributeSpecializations.UNLOCK_RANK && data.specialization(attr) == 0) {
                AttributeSpecializations.Option opt = specializationFor(attr, seat);
                if (opt != null) {
                    actions.chooseSpecialization(player, opt.actionId(), rank);
                }
            }
        }

        // 3. Anti-stealth mandatory fountain supply FIRST when facing stealth enemies (e.g. Yingxiao).
        boolean antiStealthDuty = obs != null && obs.arena().enemyTeamHasStealthHero()
                && isDesignatedAntiStealthSeat(seat);
        if (antiStealthDuty && obs.self().alive() && obs.self().inOwnFountain()
                && !obs.self().hasTrueSightItem() && !obs.self().hasTrueSight()
                && data.getGold() >= TacticalSupplySystem.supplyPrice("true_sight_charm")) {
            actions.buySupply(player, "true_sight_charm");
        }

        // 4. BUY PERMANENT ATTRIBUTES BEFORE OPTIONAL PILLS (prevents burning 1500g+ on pills/wards!).
        int maxBuysThisTick = (obs == null || obs.self().inOwnFountain()) ? 4 : 2;
        for (int tries = 0; tries < maxBuysThisTick; tries++) {
            String nextAttr = nextAttribute(data, obs);
            if (nextAttr == null) break;
            int rank = data.firstGroupAttribute(nextAttr);
            long price = FirstGroupGrowth.price(nextAttr, rank);
            if (price < 0 || data.getGold() < price) break;
            if (!actions.buyAttribute(player, nextAttr).accepted()) break;
        }

        // Price the intended upgrade even when the wallet cannot cover it yet. Budget at most
        // one small opening purchase and avoid consuming most of the next rank after a recall.
        if (obs != null && obs.self().alive() && obs.self().inOwnFountain()) {
            String upcomingAttr = nextAttribute(data, obs);
            long nextAttrPrice = upcomingAttr == null ? 0L
                    : FirstGroupGrowth.price(upcomingAttr, data.firstGroupAttribute(upcomingAttr));
            long gold = data.getGold();
            int totalAttrs = totalAttributePoints(data);
            long discretionary = nextAttrPrice > 0 && gold >= nextAttrPrice * 0.45
                    ? Math.max(0, gold - nextAttrPrice) : gold;
            long bloodPrice = TacticalSupplySystem.supplyPrice("blood_pill");
            long manaPrice = TacticalSupplySystem.supplyPrice("mana_pill");
            long wardPrice = TacticalSupplySystem.supplyPrice("scout_totem");

            if (!obs.self().hasHealingPill()
                    && now - lastBloodBuyTick >= 1200L
                    && discretionary >= bloodPrice) {
                if (actions.buySupply(player, "blood_pill").accepted()) {
                    lastBloodBuyTick = now;
                    return;
                }
            }
            boolean manaHungry = "hanze".equals(data.getCharacterId())
                    || "qingluo".equals(data.getCharacterId())
                    || "tianxing".equals(data.getCharacterId());
            if (manaHungry && !obs.self().hasManaPill()
                    && now - lastManaBuyTick >= 1800L
                    && discretionary >= manaPrice) {
                if (actions.buySupply(player, "mana_pill").accepted()) {
                    lastManaBuyTick = now;
                    return;
                }
            }
            // Only buy 1 scout totem with genuine surplus gold (every >= 3 min) after unlocking >= 4 permanent attrs.
            if (!antiStealthDuty && !obs.self().hasWardItem() && totalAttrs >= 4
                    && obs.arena().matchElapsedTicks() >= 3600L
                    && now - lastWardBuyTick >= 3600L
                    && discretionary >= wardPrice) {
                if (actions.buySupply(player, "scout_totem").accepted()) {
                    lastWardBuyTick = now;
                }
            }
        }
    }

    /** Uses tactical supplies cleanly without spamming while buff is already active or wasting wards/pills in base! */
    public void tickSupplies(AiHeroPlayer player, AiObservation obs, AiActionGateway actions, long now) {
        if (obs == null || !obs.self().alive() || now - lastSupplyUseTick < 20L) return;
        PlayerData data = PlayerDataProvider.get(player);
        boolean bloodActive = data != null && data.getBuff("blood_pill") > 0;
        boolean manaActive = data != null && data.getBuff("mana_pill") > 0;
        boolean safeAtOwnFountain = obs.self().inOwnFountain()
                || (obs.arena().ownFountain() != null
                        && obs.self().pos().distanceToSqr(obs.arena().ownFountain()) <= 196.0
                        && noCloseEnemy(obs, 14.0));

        // Sustain proactively in lane/fights with blood pill (<72% HP), NEVER wasting pills while resting in fountain!
        if (!safeAtOwnFountain && obs.self().hasHealingPill() && !bloodActive && obs.self().hpRatio() < 0.72f) {
            if (actions.useSupplyBelt(player, UseSupplyPayload.ITEM_BLOOD_PILL).accepted()) {
                lastSupplyUseTick = now;
                return;
            }
        }
        if (!safeAtOwnFountain && obs.self().hasManaPill() && !manaActive && obs.self().manaRatio() < 0.38f) {
            if (actions.useSupplyBelt(player, UseSupplyPayload.ITEM_MANA_PILL).accepted()) {
                lastSupplyUseTick = now;
                return;
            }
        }
        if (!safeAtOwnFountain && obs.self().hasTrueSightItem() && !obs.self().hasTrueSight()
                && needsDetection(obs, now)) {
            if (actions.useSupplyBelt(player, UseSupplyPayload.ITEM_TRUE_SIGHT_CHARM).accepted()) {
                lastSupplyUseTick = now;
                return;
            }
        }
        // Only place scout_totem in real contested/fog-of-war locations (Rift Crab, jungle chokepoints, mid river),
        // NEVER beside own fountain, own crystal, or under own towers (which already grant permanent vision!).
        if (now >= retryWardAt && obs.self().hasWardItem() && obs.arena().matchElapsedTicks() >= 3000L
                && isStrategicWardLocation(obs)) {
            retryWardAt = now + 15;
            if (TacticalSupplySystem.resolveTotemPlacement(player.level(), player) == null) return;
            if (actions.useSupplyBelt(player, UseSupplyPayload.ITEM_SCOUT_TOTEM).accepted()) {
                lastSupplyUseTick = now;
            }
        }
    }

    private boolean needsDetection(AiObservation obs, long now) {
        if (!obs.arena().enemyTeamHasStealthHero()) return false;
        for (var enemy : obs.visibleEnemies()) {
            if (enemy.stealthCapable() && enemy.pos().distanceToSqr(obs.self().pos()) <= 196.0) {
                lastSeenStealthThreat = now;
                return false;
            }
        }
        boolean enteringBrush = obs.self().currentBrushId() != null && !obs.self().currentBrushId().isBlank();
        return now - lastSeenStealthThreat <= 32 || (enteringBrush && !noCloseEnemy(obs, 18));
    }

    private String nextSkill(PlayerData data) {
        if (canLearn(data, selectedBuild.ultimateId())) return selectedBuild.ultimateId();
        for (String id : unlockOrder) {
            if (data.skillLevel(id) == 0 && canLearn(data, id)) return id;
        }
        for (String id : upgradeOrder) {
            if (canLearn(data, id)) return id;
        }
        return null;
    }

    private static boolean canLearn(PlayerData data, String id) {
        return FirstGroupSkills.learnError(data.getCharacterId(), data.getSkillLevels(),
                data.getSkillPoints(), data.getLevel(), id) == null;
    }

    private static boolean noCloseEnemy(AiObservation obs, double radius) {
        double r2 = radius * radius;
        for (var e : obs.visibleEnemies()) {
            if (e.pos().distanceToSqr(obs.self().pos()) <= r2) return false;
        }
        return true;
    }

    /**
     * True only when standing in a genuinely valuable ward spot (river/crab/jungle/brush/mid contest zone),
     * strictly excluding own fountain, own crystal, and friendly tower vision circles!
     */
    public static boolean isStrategicWardLocation(AiObservation obs) {
        if (obs == null || obs.arena() == null) return false;
        var pos = obs.self().pos();
        if (obs.self().inOwnFountain()) return false;
        if (obs.arena().ownFountain() != null && pos.distanceToSqr(obs.arena().ownFountain()) <= 52.0 * 52.0) {
            return false;
        }
        if (obs.arena().ownCrystal() != null && pos.distanceToSqr(obs.arena().ownCrystal()) <= 38.0 * 38.0) {
            return false;
        }
        for (var obj : obs.objectives()) {
            if (obj.faction() == obs.self().faction() && (obj.isTower() || obj.isCrystal())
                    && pos.distanceToSqr(obj.pos()) <= 20.0 * 20.0) {
                return false;
            }
        }
        // Good ward spots: near Rift Crab, near a wing camp / jungle choke, inside/beside brush, or mid frontline!
        if (obs.self().currentBrushId() != null && !obs.self().currentBrushId().isEmpty()) return true;
        for (var camp : obs.camps()) {
            double triggerR = camp.riftCrab() ? 28.0 : 20.0;
            if (pos.distanceToSqr(camp.pos()) <= triggerR * triggerR) return true;
        }
        for (var e : obs.visibleEnemies()) {
            if (e.pos().distanceToSqr(pos) <= 24.0 * 24.0) return true;
        }
        return false;
    }

    /**
     * High-ROI attribute build order:
     * 1. Rush primary stat to Rank 4 (massive specialization power spike!) with at most 1 early
     *    survival/secondary point if behind.
     * 2. NEVER buy 600g movement_speed before 6:00 (half effectiveness early!).
     * 3. After Rank 4 primary, rush secondary stat to Rank 4, mixing 1-2 movement_speed after 6:00.
     */
    private String nextAttribute(PlayerData data, AiObservation obs) {
        List<String> order = selectedBuild.attributePriority();
        long elapsed = obs == null ? 0L : obs.arena().matchElapsedTicks();
        boolean msUpgraded = elapsed >= FirstGroupGrowth.MOVEMENT_SPEED_UPGRADE_TICK;

        String primary = order.get(0);
        int primaryRank = data.firstGroupAttribute(primary);

        // If enemy has a clearly fed carry (+2 levels), invest 1 early point in defense before Rank 4 rush!
        boolean facingFedCarry = false;
        if (obs != null) {
            for (var e : obs.enemyCues()) {
                if (e.level() >= obs.self().level() + 2) {
                    facingFedCarry = true;
                    break;
                }
            }
        }
        if (facingFedCarry && primaryRank >= 2 && data.firstGroupAttribute("defense") < 1
                && useful(data, "defense", elapsed)) return "defense";

        if (primaryRank < AttributeSpecializations.UNLOCK_RANK && useful(data, primary, elapsed)) {
            return primary;
        }

        // Phase 2: Rush secondary stat to Rank 4, then balanced scaling (including MS after 6:00!).
        int bestScore = Integer.MAX_VALUE;
        String chosen = null;
        for (int i = 0; i < order.size(); i++) {
            String attr = order.get(i);
            if (FirstGroupGrowth.MOVEMENT_SPEED.equals(attr)) {
                if (!msUpgraded) continue; // Never waste 600g on half-strength MS before 6:00!
                if (data.firstGroupAttribute(attr) >= 2) continue;
            }
            int rank = data.firstGroupAttribute(attr);
            if (!useful(data, attr, elapsed)) continue;
            int weightedRank = rank * 2 + i;
            if (rank == AttributeSpecializations.UNLOCK_RANK - 1) weightedRank -= 2; // Finish rank-4 spec!
            if (weightedRank < bestScore) {
                bestScore = weightedRank;
                chosen = attr;
            }
        }
        return chosen;
    }

    private static boolean useful(PlayerData data, String attr, long elapsed) {
        return FirstGroupGrowth.purchaseError(CharacterType.byId(data.getCharacterId()), data.getLevel(),
                attr, data.firstGroupAttribute(attr), Integer.MAX_VALUE, false, data.specialization(attr),
                FirstGroupGrowth.movementSpeedPerPoint(elapsed)) == null;
    }

    private AttributeSpecializations.Option specializationFor(String attr, MatchSeat seat) {
        if ("defense".equals(attr) && seat != null) {
            // Adapt armor (STEELBONE) vs magic resist (SPIRIT_ARMOR) to actual enemy damage composition!
            int physCount = 0;
            int magicCount = 0;
            for (MatchSeat s : AiMatchRuntime.seats()) {
                if (s.faction() == seat.faction()) continue;
                CharacterType t = CharacterType.byId(s.lockedCharacterId());
                if (t == null) continue;
                AiHeroPool.Role r = AiHeroPool.roleOf(t);
                if (r == AiHeroPool.Role.MAGE || r == AiHeroPool.Role.SUPPORT || t == CharacterType.TIANXING) {
                    magicCount++;
                } else {
                    physCount++;
                }
            }
            if (physCount > magicCount) return AttributeSpecializations.Option.STEELBONE;
            if (magicCount > physCount) return AttributeSpecializations.Option.SPIRIT_ARMOR;
        }
        return switch (attr) {
            case "strength" -> selectedBuild.strengthSpec();
            case "wisdom" -> selectedBuild.wisdomSpec();
            case "speed" -> selectedBuild.speedSpec();
            case "defense" -> selectedBuild.defenseSpec();
            case "cooldown" -> selectedBuild.cooldownSpec();
            default -> null;
        };
    }

    private static int totalAttributePoints(PlayerData data) {
        int sum = 0;
        for (String key : FirstGroupGrowth.ATTRIBUTES) {
            sum += data.firstGroupAttribute(key);
        }
        return sum;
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
