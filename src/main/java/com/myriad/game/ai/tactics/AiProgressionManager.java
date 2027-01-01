package com.myriad.game.ai.tactics;

import com.myriad.game.ai.MatchControl;

import net.minecraft.server.level.ServerPlayer;

import com.myriad.character.AttributeSpecializations;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lobby.RecallSystem;
import com.myriad.network.payload.UseSupplyPayload;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import java.util.List;
import net.minecraft.world.phys.Vec3;

/**
 * Dynamic in-match progression for AI heroes:
 * <ul>
 *   <li>Independent passive, major and ultimate picks on top of either attribute template</li>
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

    final AiHeroPolicy policy;
    private final CharacterType hero;
    private BuildAdaptation.Focus focus = BuildAdaptation.Focus.STANDARD;
    private int observedArmor;
    private final com.myriad.character.BuildOrder[] paths = new com.myriad.character.BuildOrder[3];
    private final boolean alternate;
    private final HeroBuild selectedBuild;
    private final List<String> unlockOrder;
    private final List<String> upgradeOrder;
    private static final int SUPPLY_BUDGET_PERCENT = 15;
    private static final int SIGHT_RESTOCK_TICKS = 120 * 20;
    private static final int SIGHT_CONTACT_TICKS = 90 * 20;
    private long supplySpent;
    private long lastSightBuyTick = -1;
    private long lastSeenStealthThreat = -1_000_000L;
    private Vec3 lastContact;
    private java.util.UUID lastContactId;
    private long contactTick;
    private long retryWardAt;
    private long lastProgressTick = -1_000_000L;
    private long lastSupplyUseTick = -1_000_000L;
    private long lastBloodBuyTick = -1_000_000L;
    private long lastManaBuyTick = -1_000_000L;
    private long lastWardBuyTick = -1_000_000L;

    public AiProgressionManager(CharacterType hero, boolean alternateBuild) {
        this(hero, alternateBuild, null);
    }

    public AiProgressionManager(CharacterType hero, boolean alternateBuild, AiBranches branches) {
        if (hero == null) hero = CharacterType.CHIXIAO;
        this.hero = hero;
        for (int i = 0; i < paths.length; i++)
            paths[i] = com.myriad.character.HeroProgression.plan(hero.getId(), i, false).order();
        alternate = hero == CharacterType.JIE && branches != null ? branches.majorB() : alternateBuild;
        policy = AiBrainFactory.policyFor(hero);
        var template = policy != null ? policy.build(alternate) : legacyBuild(hero, alternate);
        selectedBuild = branches == null ? template : branches.bind(hero, template);
        String unlock = hero == CharacterType.QINGLUO ? "QEW" : "QWE";
        unlockOrder = order(policy != null ? policy.unlockOrder(alternate) : unlock);
        upgradeOrder = order(policy != null ? policy.upgradeOrder(alternate) : "QEW");
    }

    private List<String> order(String keys) {
        if (keys.length() != 3 || keys.indexOf('Q') < 0 || keys.indexOf('W') < 0 || keys.indexOf('E') < 0) {
            throw new IllegalArgumentException("Expected Q/W/E permutation: " + keys);
        }
        String[] ordered = new String[3];
        ordered[keys.indexOf('Q')] = selectedBuild.normal1Id();
        ordered[keys.indexOf('W')] = selectedBuild.normal2Id();
        ordered[keys.indexOf('E')] = selectedBuild.majorId();
        return List.of(ordered);
    }

    public HeroBuild build() {
        return selectedBuild;
    }

    /** Resolve one of this hero's two complete, branch-compatible builds. */
    public static HeroBuild buildFor(CharacterType hero, boolean buildB) {
        return new AiProgressionManager(hero, buildB).build();
    }

    private static HeroBuild legacyBuild(CharacterType hero, boolean buildB) {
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
                            AttributeSpecializations.Option.COMBO)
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
            default -> throw new IllegalArgumentException("Missing AI policy for " + hero);
        };
    }

    /**
     * Executes legal skill upgrades, Rank-4-focused attribute purchasing, adaptive specializations,
     * and disciplined fountain supplies strictly via {@link AiActionGateway}.
     */
    public void tickProgression(
            ServerPlayer player,
            MatchSeat seat,
            AiObservation obs,
            AiActionGateway actions,
            long now) {
        if (com.myriad.game.duel.Duels.participant(player.getUUID())) return;
        int seatSlot = seat == null ? 0 : Math.floorMod(seat.seatIndex(), 10);
        if (Math.floorMod(now, 10L) != seatSlot || now - lastProgressTick < 10L) return;
        PlayerData data = PlayerDataProvider.get(player);
        if (data == null) return;
        GameManager match = GameManager.get();
        boolean preparing = obs == null && match != null && match.getPhase() == GameManager.Phase.PICKING;
        if (preparing) {
            // Wait for the server's grant. Slower seats take one or two more planning slots.
            if (seat == null || !data.openingPurseClaimed()) return;
            long opened = match.preparationOpensAt();
            int delay = switch (seat.difficulty()) {
                case HARD -> 5;
                case NORMAL -> 15;
                case EASY -> 25;
            };
            if (now - opened < delay) return;
        }
        if (obs != null && seat != null && obs.self().alive()) evaluate(player, seat, obs, now);
        boolean firstPlan = lastProgressTick < 0;
        lastProgressTick = now;

        // The eligibility check is shared with the real skill menu, including the 4/8/12 ultimate gates.
        if (data.skillLevel(selectedBuild.passiveId()) <= 0 && canLearn(data, selectedBuild.passiveId())) {
            actions.learnOrUpgradeSkill(player, selectedBuild.passiveId());
        }
        for (int i = 0; data.getSkillPoints() > 0 && i < 6; i++) {
            String next = nextSkill(data);
            if (next == null || !actions.learnOrUpgradeSkill(player, next).accepted()) break;
        }

        // Finish choosing the opening skills before spending the purse on the next slot.
        if (preparing && firstPlan) return;

        // 2. Choose attribute specializations immediately upon reaching rank 4 (adaptive armor vs MR!).
        for (String attr : FirstGroupGrowth.ATTRIBUTES) {
            if (FirstGroupGrowth.MOVEMENT_SPEED.equals(attr)) continue;
            int rank = data.firstGroupAttribute(attr);
            if (rank >= AttributeSpecializations.UNLOCK_RANK && data.specialization(attr) == 0) {
                AttributeSpecializations.Option opt = specializationFor(attr, seat);
                if (opt != null) {
                    actions.chooseSpecialization(player, opt.actionId(), rank);
                }
            }
        }

        // Only the designated opening charm can preempt permanent upgrades. Its cost still
        // counts against this seat's supply budget across recalls and deaths.
        boolean scoutDuty = obs != null && seat != null && seat.difficulty() == AiDifficulty.HARD
                && !obs.scouting().brushes().isEmpty() && !obs.arena().enemyTeamHasStealthHero()
                && AiMatchRuntime.aiSeats().stream().noneMatch(s -> s.faction() == seat.faction()
                        && s.difficulty() == AiDifficulty.HARD && s.seatIndex() < seat.seatIndex());
        boolean antiStealthDuty = obs != null && obs.arena().enemyTeamHasStealthHero()
                && isDesignatedAntiStealthSeat(seat);
        boolean needsCharm = antiStealthDuty && obs.self().alive() && obs.self().inOwnFountain()
                && !obs.self().hasTrueSightItem() && !obs.self().hasTrueSight() && !obs.self().hasWardItem();
        if (lastSightBuyTick < 0 && (needsCharm || preparing && openingCharmDuty(seat))
                && totalAttributePoints(data) == 0) {
            buyCharm(player, actions, data.getGold(), now);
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

        // Respect the same cumulative allowance for all supplies. A missing trinket alone
        // does not justify replacing it after every respawn.
        if (obs != null && obs.self().alive() && obs.self().inOwnFountain()) {
            long allowance = (long) data.getMatchGoldEarned() * SUPPLY_BUDGET_PERCENT / 100 - supplySpent;
            if (allowance <= 0) return;
            String upcomingAttr = nextAttribute(data, obs);
            long nextAttrPrice = upcomingAttr == null ? 0L
                    : FirstGroupGrowth.price(upcomingAttr, data.firstGroupAttribute(upcomingAttr));
            long gold = data.getGold();
            if (nextAttrPrice > 0 && gold >= nextAttrPrice * .8) return;
            long discretionary = Math.min(allowance, gold);
            if (needsCharm && now - lastSightBuyTick >= SIGHT_RESTOCK_TICKS
                    && lastSeenStealthThreat > lastSightBuyTick && now - lastSeenStealthThreat <= SIGHT_CONTACT_TICKS
                    && data.firstGroupAttribute(selectedBuild.attributePriority().getFirst()) >= AttributeSpecializations.UNLOCK_RANK
                    && buyCharm(player, actions, discretionary, now)) return;
            // On brush maps a 300g sweep cannot fit below the pill cutoff for a
            // 360–600g upgrade. Give vision its turn after the permanent purchases
            // and 80% saving rule, still inside the same cumulative allowance.
            if (!obs.scouting().brushes().isEmpty() && !antiStealthDuty && !obs.self().hasTrueSight()
                    && !obs.self().hasTrueSightItem() && !obs.self().hasWardItem()
                    && totalAttributePoints(data) >= 4 && obs.arena().matchElapsedTicks() >= 3600L) {
                if (scoutDuty && now - lastSightBuyTick >= SIGHT_RESTOCK_TICKS
                        && buyCharm(player, actions, discretionary, now)) return;
                if (buyWard(player, actions, discretionary, now)) return;
            }
            if (nextAttrPrice > 0 && gold >= nextAttrPrice * .45) return;
            long bloodPrice = TacticalSupplySystem.supplyPrice("blood_pill");
            long manaPrice = TacticalSupplySystem.supplyPrice("mana_pill");

            if (!obs.self().hasHealingPill()
                    && now - lastBloodBuyTick >= 1200L
                    && discretionary >= bloodPrice) {
                if (actions.buySupply(player, "blood_pill").accepted()) {
                    supplySpent += bloodPrice;
                    lastBloodBuyTick = now;
                    return;
                }
            }
            boolean manaHungry = selectedBuild.attributePriority().getFirst().equals("wisdom")
                    || obs.self().manaRatio() < .35f && obs.self().maxMana() > 0;
            if (manaHungry && !obs.self().hasManaPill()
                    && now - lastManaBuyTick >= 1800L
                    && discretionary >= manaPrice) {
                if (actions.buySupply(player, "mana_pill").accepted()) {
                    supplySpent += manaPrice;
                    lastManaBuyTick = now;
                    return;
                }
            }
            if (obs.scouting().brushes().isEmpty() && !antiStealthDuty && !obs.self().hasWardItem()
                    && !obs.self().hasTrueSightItem() && totalAttributePoints(data) >= 4
                    && obs.arena().matchElapsedTicks() >= 3600L) buyWard(player, actions, discretionary, now);
        }
    }

    private boolean buyWard(ServerPlayer player, AiActionGateway actions, long budget, long now) {
        int price = TacticalSupplySystem.supplyPrice("scout_totem");
        if (now - lastWardBuyTick < 3600L || budget < price || !actions.buySupply(player, "scout_totem").accepted()) {
            return false;
        }
        supplySpent += price;
        lastWardBuyTick = now;
        return true;
    }

    private boolean buyCharm(ServerPlayer player, AiActionGateway actions, long budget, long now) {
        int price = TacticalSupplySystem.supplyPrice("true_sight_charm");
        if (budget < price || !actions.buySupply(player, "true_sight_charm").accepted()) return false;
        supplySpent += price;
        lastSightBuyTick = now;
        return true;
    }

    /** Uses tactical supplies cleanly without spamming while buff is already active or wasting wards/pills in base! */
    public void tickSupplies(ServerPlayer player, AiObservation obs, AiActionGateway actions, long now) {
        tickSupplies(player, obs, actions, now, null);
    }

    void tickSupplies(ServerPlayer player, AiObservation obs, AiActionGateway actions, long now,
            AiMicroEngine.Decision intent) {
        if (obs == null || !obs.self().alive()) return;
        // Keep observing nearby threats even while the trinket slot is empty.
        for (var enemy : obs.visibleEnemies()) {
            if (enemy.pos().distanceToSqr(obs.self().pos()) > 14 * 14) continue;
            if (enemy.stealthCapable()) lastSeenStealthThreat = now;
            if (enemy.lineOfSight()) {
                lastContact = enemy.pos();
                lastContactId = enemy.id();
                contactTick = now;
            }
        }
        if (now - lastSupplyUseTick < 20L) return;
        PlayerData data = PlayerDataProvider.get(player);
        boolean bloodActive = data != null && data.getBuff("blood_pill") > 0;
        boolean manaActive = data != null && data.getBuff("mana_pill") > 0;
        boolean safeAtOwnFountain = obs.self().inOwnFountain()
                || (obs.arena().ownFountain() != null
                        && obs.self().pos().distanceToSqr(obs.arena().ownFountain()) <= 196.0
                        && noCloseEnemy(obs, 14.0));

        if (!safeAtOwnFountain && obs.self().hasHealingPill() && !bloodActive && obs.self().hpRatio() < 0.72f
                && canRecover(data, obs, intent, now)) {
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
                && needsDetection(player, obs, intent, now)) {
            lastSupplyUseTick = now;
            actions.useSupplyBelt(player, UseSupplyPayload.ITEM_TRUE_SIGHT_CHARM);
            return;
        }
        if (com.myriad.game.duel.Duels.participant(player.getUUID())) {
            // Reserve the one snare for a visible approach, or our last contact while withdrawing.
            // The actual placement must still be legal from the current body and viewing direction.
            if (obs.self().hasTrapItem() && !obs.self().stunned() && !obs.self().casting()
                    && !obs.self().dashing() && lastContact != null && now - contactTick <= 24
                    && obs.self().pos().distanceToSqr(lastContact) <= 81) {
                var point = TacticalSupplySystem.resolveTrapPlacement(player.level(), player);
                if (point != null && com.myriad.game.duel.DuelArena.inside(point)
                        && point.distanceToSqr(lastContact) <= 25
                        && actions.useSupplyBelt(player, UseSupplyPayload.ITEM_SPIRIT_SNARE).accepted()) {
                    lastSupplyUseTick = now;
                }
            }
            return;
        }
        // Only place scout_totem in real contested/fog-of-war locations (Rift Crab, jungle chokepoints, mid river),
        // NEVER beside own fountain, own crystal, or under own towers (which already grant permanent vision!).
        if (obs.scouting().brushes().isEmpty() && now >= retryWardAt
                && obs.self().hasWardItem() && obs.arena().matchElapsedTicks() >= 3000L
                && isStrategicWardLocation(obs)) {
            retryWardAt = now + 15;
            if (TacticalSupplySystem.resolveTotemPlacement(player.level(), player) == null) return;
            if (actions.useSupplyBelt(player, UseSupplyPayload.ITEM_SCOUT_TOTEM).accepted()) {
                lastSupplyUseTick = now;
            }
        }
    }

    private boolean needsDetection(ServerPlayer player, AiObservation obs, AiMicroEngine.Decision intent, long now) {
        var self = obs.self();
        boolean antiStealth = obs.arena().enemyTeamHasStealthHero() && lastSeenStealthThreat != now
                && (now - lastSeenStealthThreat <= 32
                        || self.currentBrushId() != null && !self.currentBrushId().isBlank() && !noCloseEnemy(obs, 18));
        if (com.myriad.game.duel.Duels.participant(player.getUUID())) {
            // Only the revealed role, last contact and public ring can justify a detector.
            return !self.stunned() && !self.casting() && !self.dashing() && !player.isUsingItem()
                    && (antiStealth || obs.arena().enemyTeamHasStealthHero() && obs.visibleEnemies().isEmpty()
                            && (self.currentBrushId() != null || obs.arena().matchElapsedTicks() >= 1540));
        }
        if (obs.scouting().brushes().isEmpty()) return antiStealth;
        if (self.stunned() || self.dashing() || self.casting() || player.isUsingItem()
                || RecallSystem.isChanneling(player) || intent != null && intent.protectConcealment()) return false;
        if (antiStealth) return true; // a ward does not break skill stealth
        if (self.hpRatio() < .55 || self.rooted() || obs.nearDanger(self.pos(), 2)
                || !obs.visibleHazards().isEmpty() || AiTerritorySafety.isInEnemyDefenseDanger(obs, self.pos())
                || !obs.scouting().devices().isEmpty() || intent != null && intent.stance() == AiMicroEngine.Stance.RETREAT) {
            return false;
        }
        for (var brush : obs.scouting().brushes()) {
            Vec3 center = AiObservation.Scouting.ground(brush);
            if (self.pos().distanceToSqr(center) > 9 * 9
                    || obs.scouting().wards().stream().anyMatch(w -> brush.id().equals(obs.scouting().brushAt(w)))
                    || obs.allies().stream().anyMatch(a -> a.alive() && brush.id().equals(obs.scouting().brushAt(a.pos())))
                    || !VisionSystem.clearSight(player.level(), self.eyePos(), center.add(0, 1, 0))) continue;
            // Look for a recent disappearance at the entrance, never for the
            // occupant. Retain the anti-stealth seat's opening charm otherwise.
            if (lastContact != null && now > contactTick && now - contactTick <= 40
                    && lastContact.distanceToSqr(center) <= 7 * 7
                    && obs.visibleEnemies().stream().noneMatch(e -> lastContactId.equals(e.id()))) return true;
            if (obs.arena().enemyTeamHasStealthHero()) continue;
            if (contestedEntrance(obs, center)) return true;
        }
        return false;
    }

    private static boolean contestedEntrance(AiObservation obs, Vec3 center) {
        // A visible approach to the flank, an allied push or pressure on the
        // adjacent friendly tower gives a sweep value before entering the grass.
        for (var enemy : obs.visibleEnemies()) {
            var toward = center.subtract(enemy.pos());
            if (toward.lengthSqr() <= 22 * 22 && toward.dot(enemy.velocity()) > .05 * toward.length()) return true;
        }
        for (var tower : obs.objectives()) {
            if (!tower.isTower() || tower.faction() != obs.self().faction()
                    || tower.pos().distanceToSqr(center) > 38 * 38) continue;
            // Tower target IDs other than our own are private. Use a visible
            // hostile wave at the defense line as the indication of pressure.
            double area = AiTerritorySafety.effectiveDefenseRange(tower) + 3;
            for (var wave : obs.objectives()) {
                if (wave.isMinion() && wave.faction() != tower.faction()
                        && wave.pos().distanceToSqr(tower.pos()) <= area * area) return true;
            }
        }
        for (var camp : obs.camps()) {
            if (camp.pos().distanceToSqr(center) > 25 * 25
                    || !camp.alive() && !camp.unscouted() && camp.respawnAtTick() > obs.tick() + TacticalSupplySystem.TRUE_SIGHT_DURATION) continue;
            if (obs.allies().stream().anyMatch(a -> a.alive() && a.pos().distanceToSqr(camp.pos()) <= 18 * 18)) return true;
        }
        return false;
    }

    private void evaluate(ServerPlayer player, MatchSeat seat, AiObservation obs, long now) {
        var history = MatchControl.adaptation(player);
        if (!history.due(now)) return;
        int gap = 0;
        boolean contest = false, visible = false;
        for (var enemy : obs.enemyCues()) {
            if (!enemy.visibleToTeam() || !enemy.alive()) continue;
            int difference = enemy.level() - obs.self().level();
            gap = visible ? Math.max(difference, gap) : difference;
            visible = true;
            contest |= enemy.nearRiftCrab() || enemy.nearNeutralCamp();
        }
        boolean rescue = obs.allies().stream().anyMatch(a -> a.alive() && (a.hpRatio() < .45f || a.crowdControlled()));
        var self = obs.self();
        history.evaluate(seat.difficulty(), now, gap, self.hpRatio(),
                self.maxMana() > 0 ? self.manaRatio() : 1,
                rescue, self.role() == AiHeroPool.Role.SUPPORT, contest);
        focus = history.current();
        observedArmor = history.armor();
    }

    /** The twin relay prioritizes Q and strength. The decoy route invests in survival and W. */
    public static int standardStyle(CharacterType hero, boolean alternate, HeroBuild build) {
        if (hero == CharacterType.JIE) return AiBranches.of(build).jieStyle();
        if (hero == CharacterType.HUZUO) return AiBranches.of(build).passiveB() ? 2 : 0;
        return alternate ? 2 : 1;
    }

    /** Change only future priorities. Keep the actual policy's mutually exclusive branches. */
    private com.myriad.character.BuildOrder path() {
        if (focus == BuildAdaptation.Focus.STANDARD) return paths[standardStyle(hero, alternate, selectedBuild)];
        if (hero == CharacterType.HUZUO) {
            // The twin recommendations list relay, resource and defense in this order.
            return paths[switch (focus) { case GUARD -> 2; case RESOURCE -> 1; default -> 0; }];
        }
        return paths[switch (focus) { case GUARD -> 0; case RESOURCE -> 2; default -> 1; }];
    }

    private String nextSkill(PlayerData data) {
        if (canLearn(data, selectedBuild.ultimateId())) return selectedBuild.ultimateId();
        for (String id : unlockOrder) {
            if (data.skillLevel(id) == 0 && canLearn(data, id)) return id;
        }
        int[] wanted = new int[4];
        String sequence = path().skills();
        for (int point = 0; point < Math.min(data.getLevel(), sequence.length()); point++) {
            int slot = com.myriad.character.BuildOrder.SLOTS.indexOf(sequence.charAt(point));
            String id = switch (slot) {
                case 0 -> selectedBuild.normal1Id();
                case 1 -> selectedBuild.normal2Id();
                case 2 -> selectedBuild.majorId();
                default -> selectedBuild.ultimateId();
            };
            if (++wanted[slot] > data.skillLevel(id) && canLearn(data, id)) return id;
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

    // No instant heal. A new hit before the first pulse would cut it to 10%.
    private static boolean canRecover(PlayerData data, AiObservation obs, AiMicroEngine.Decision intent, long now) {
        if (data == null || PlayerDataProvider.isInCombat(now, data.getLastCombatGameTime())) return false;
        if (intent != null && intent.focusEnemyId() != null && intent.stance() != AiMicroEngine.Stance.RETREAT) return false;
        var pos = obs.self().pos();
        if (!noCloseEnemy(obs, 14) || obs.nearDanger(pos, 2) || AiTerritorySafety.isInEnemyDefenseDanger(obs, pos)) return false;
        for (var shot : obs.visibleHazards()) {
            if (shot.threatEta(pos, 1.8, .4, now) <= TacticalSupplySystem.PILL_PULSE_TICKS) return false;
        }
        return true;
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
        for (var brush : obs.scouting().brushes()) {
            if (pos.distanceToSqr(AiObservation.Scouting.ground(brush)) <= 9 * 9) return true;
        }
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
                if (e.visibleToTeam() && e.alive() && e.level() >= obs.self().level() + 2) {
                    facingFedCarry = true;
                    break;
                }
            }
        }
        if (facingFedCarry && primaryRank >= 2 && data.firstGroupAttribute("defense") < 1
                && useful(data, "defense", elapsed)) return "defense";

        String flex = switch (focus) {
            case GUARD -> "defense";
            case PROTECT -> data.firstGroupAttribute("wisdom") < 4 ? "wisdom" : "cooldown";
            case RESOURCE -> "cooldown";
            case PRESSURE -> order.contains("wisdom") ? "wisdom" : "strength";
            case STANDARD -> null;
        };
        if (flex != null && data.firstGroupAttribute(flex) < (totalAttributePoints(data) < 10 ? 4 : 8)
                && useful(data, flex, elapsed)) return flex;
        if (primaryRank < AttributeSpecializations.UNLOCK_RANK && useful(data, primary, elapsed)) {
            return primary;
        }

        if (msUpgraded && totalAttributePoints(data) >= 12 && data.firstGroupAttribute("movement_speed") == 0
                && order.contains("movement_speed") && useful(data, "movement_speed", elapsed)) return "movement_speed";
        var plan = path();
        int[] requested = new int[6];
        int end = plan.purchases().length() + (totalAttributePoints(data) + 1) * plan.cycle().length();
        for (int i = 0; i < end; i++) {
            int index = plan.attributeAt(i);
            String key = FirstGroupGrowth.ATTRIBUTES.get(index);
            if (++requested[index] > data.firstGroupAttribute(key) && useful(data, key, elapsed)) return key;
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

    /** Public matchup knowledge shared by lobby bots and the arena, independent of private builds. */
    public static boolean expectsMagicDamage(CharacterType hero) {
        var role = AiHeroPool.roleOf(hero);
        return role == AiHeroPool.Role.MAGE || role == AiHeroPool.Role.SUPPORT || hero == CharacterType.TIANXING;
    }

    private AttributeSpecializations.Option specializationFor(String attr, MatchSeat seat) {
        if ("defense".equals(attr) && seat != null) {
            if (observedArmor == 1) return AttributeSpecializations.Option.STEELBONE;
            if (observedArmor == 2) return AttributeSpecializations.Option.SPIRIT_ARMOR;
            // Adapt armor (STEELBONE) vs magic resist (SPIRIT_ARMOR) to actual enemy damage composition!
            int physCount = 0;
            int magicCount = 0;
            for (MatchSeat s : AiMatchRuntime.seats()) {
                if (s.faction() == seat.faction()) continue;
                CharacterType t = CharacterType.byId(s.lockedCharacterId());
                if (t == null) continue;
                if (expectsMagicDamage(t)) {
                    magicCount++;
                } else {
                    physCount++;
                }
            }
            if (physCount > magicCount) return AttributeSpecializations.Option.STEELBONE;
            if (magicCount > physCount) return AttributeSpecializations.Option.SPIRIT_ARMOR;
        }
        if (focus == BuildAdaptation.Focus.RESOURCE && attr.equals("cooldown")
                && hero != CharacterType.QINUO && hero != CharacterType.FENJUE)
            return AttributeSpecializations.Option.BREATH;
        int index = FirstGroupGrowth.ATTRIBUTES.indexOf(attr);
        if (index >= 0 && index < 5 && path().choice(index) != 0 && !attr.equals("wisdom"))
            return AttributeSpecializations.choices(attr).get(path().choice(index) - 1);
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

    /** At the fountain only the public, locked draft is available. No live arena observation. */
    private static boolean openingCharmDuty(MatchSeat seat) {
        if (!isDesignatedAntiStealthSeat(seat)) return false;
        for (MatchSeat other : AiMatchRuntime.seats()) {
            if (other.faction() != seat.faction()
                    && AiHeroPool.isStealthHero(CharacterType.byId(other.lockedCharacterId()))) return true;
        }
        return false;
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
