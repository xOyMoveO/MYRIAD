package com.myriad.game.ai;

import com.myriad.character.AttributeSpecializations;
import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.Skill;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.cendu.MeasureTide;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.character.skills.rivet.RivetRework;
import com.myriad.character.skills.shuo.CrescentGesture;
import com.myriad.character.skills.yike.YikeBasicAttack;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.combat.InputFailure;
import com.myriad.combat.MagicBullet;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.lobby.RecallSystem;
import com.myriad.game.signal.TeamSignals;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.ProgressAction;
import com.myriad.network.payload.RivetInputPayload;
import com.myriad.network.payload.TeamSignalRequest;
import com.myriad.network.payload.TideInputPayload;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;

/**
 * Authoritative action boundary for clientless AI seats.
 *
 * <p>Every combat, progression, supply, signal, and recall request flows through the exact same
 * server-side validation, pricing, cooldown, and control checks as human clients. Direct mutation
 * of positions, hits, cooldowns, resources, or gold is forbidden.
 */
public final class AiActionGateway {
    public static final AiActionGateway INSTANCE = new AiActionGateway();

    public record ActionResult(boolean accepted, String reason) {
        public static final ActionResult OK = new ActionResult(true, "");

        public static ActionResult rejected(String reason) {
            return new ActionResult(false, reason == null ? "rejected" : reason);
        }
    }

    private AiActionGateway() {}

    /** Dispatches the role's primary basic attack through authoritative validation. */
    public ActionResult basicAttack(AiHeroPlayer player) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        PlayerData data = PlayerDataProvider.get(player);
        CharacterType role = data == null ? null : CharacterType.byId(data.getCharacterId());
        if (role == null) return ActionResult.rejected("no_character");
        if (role == CharacterType.LUOXIA) {
            return ActionResult.rejected("use_bow_gesture");
        }
        if (role == CharacterType.YIKE) {
            return yikeBasicAttack(player);
        }
        if (MagicBullet.isMage(player)) {
            return magicBulletAttack(player);
        }
        return meleeAttack(player);
    }

    public ActionResult meleeAttack(AiHeroPlayer player) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        player.pollInputFailure();
        boolean accepted = VanillaMeleeAttack.tryAuthoritativeMelee(player);
        return record(player, "basic", -1, resultFrom(player, accepted, "melee_rejected"));
    }

    public ActionResult meleeAttackBuffered(AiHeroPlayer player) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        player.pollInputFailure();
        boolean accepted = VanillaMeleeAttack.tryBufferedAndReport(player);
        return record(player, "basic", -1, resultFrom(player, accepted, "melee_buffer_rejected"));
    }

    public ActionResult magicBulletAttack(AiHeroPlayer player) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        player.pollInputFailure();
        int beforeCd = MagicBullet.remaining(player);
        MagicBullet.tryFire(player, player.getMainHandItem());
        int afterCd = MagicBullet.remaining(player);
        InputFailure failure = player.pollInputFailure();
        if (failure != null) {
            return record(player, "basic", -1, ActionResult.rejected(failure.name().toLowerCase(java.util.Locale.ROOT)));
        }
        boolean accepted = afterCd > beforeCd;
        return record(player, "basic", -1, accepted ? ActionResult.OK : ActionResult.rejected("magic_bullet_rejected"));
    }

    public ActionResult yikeBasicAttack(AiHeroPlayer player) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        player.pollInputFailure();
        int beforeCd = YikeBasicAttack.remaining(player);
        BasicAttackSystem.tryAttack(player, -1);
        int afterCd = YikeBasicAttack.remaining(player);
        InputFailure failure = player.pollInputFailure();
        if (failure != null) {
            return ActionResult.rejected(failure.name().toLowerCase(java.util.Locale.ROOT));
        }
        return afterCd > beforeCd ? ActionResult.OK : ActionResult.rejected("yike_basic_rejected");
    }

    /** Submits Luoxia bow press / release / cancel gestures through LuoxiaBow.input. */
    public ActionResult luoxiaBowInput(AiHeroPlayer player, int action, int gesture) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        player.pollInputFailure();
        boolean wasDrawing = LuoxiaBow.drawing(player);
        if (gesture <= 0) {
            // Use server-owned monotonic gesture token when caller passes 0 (LuoxiaBow.input rejects token <= 0!).
            LuoxiaBow.input(player, action);
        } else {
            LuoxiaBow.input(player, action, gesture);
        }
        InputFailure failure = player.pollInputFailure();
        if (failure != null) {
            return ActionResult.rejected(failure.name().toLowerCase(java.util.Locale.ROOT));
        }
        boolean nowDrawing = LuoxiaBow.drawing(player);
        boolean accepted = switch (action) {
            case LuoxiaBow.PRESS -> nowDrawing;
            case LuoxiaBow.RELEASE, LuoxiaBow.CANCEL -> wasDrawing && !nowDrawing;
            default -> false;
        };
        ActionResult res = accepted ? ActionResult.OK : ActionResult.rejected("bow_gesture_rejected");
        if (action == LuoxiaBow.RELEASE) record(player, "basic", -1, res);
        return res;
    }

    /** Requests a skill cast on slot 0..4 through SkillSystem.cast. */
    public ActionResult castSkill(AiHeroPlayer player, int slot) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        PlayerData data = PlayerDataProvider.get(player);
        if (data == null) return ActionResult.rejected("no_data");
        player.pollInputFailure();
        int beforeToken = AbilityRuntime.castToken(player);
        int beforePlacement = data.getPlacementType();
        CharacterType type = CharacterType.byId(data.getCharacterId());
        Skill resolved = type == null ? null : FirstGroupSkills.resolve(type, slot, data.getSkillLevels());
        int beforeCd = resolved == null ? 0 : data.getCooldown(resolved.getId());
        float beforeMana = data.getMana();
        // A paid skill's second press (e.g. Spring Grove or Frozen Expanse) consumes
        // its own recast window without creating a new token, cooldown or mana cost.
        var paid = beforeCd > 0 && resolved instanceof com.myriad.character.ability.AbilitySkill skill
                ? AbilityRuntime.context(player, skill) : null;
        boolean couldRecast = paid != null && paid.skill.recastAvailable(paid);

        SkillSystem.cast(player, slot);

        InputFailure failure = player.pollInputFailure();
        if (failure != null) {
            return record(player, "skill", slot, ActionResult.rejected(failure.name().toLowerCase(java.util.Locale.ROOT)));
        }
        int afterToken = AbilityRuntime.castToken(player);
        int afterPlacement = data.getPlacementType();
        int afterCd = resolved == null ? 0 : data.getCooldown(resolved.getId());
        boolean accepted = afterToken != beforeToken
                || afterPlacement != beforePlacement
                || afterCd > beforeCd
                || (couldRecast && !paid.skill.recastAvailable(paid))
                || data.getMana() < beforeMana - 1.0E-4F;
        return record(player, "skill", slot, accepted ? ActionResult.OK : ActionResult.rejected("cast_rejected"));
    }

    /** Confirms a pending ground-placement skill using the AI's current authoritative eye/look ray. */
    public ActionResult confirmPlacement(AiHeroPlayer player) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        PlayerData data = PlayerDataProvider.get(player);
        if (data == null || data.getPlacementType() == 0) return ActionResult.rejected("no_pending_placement");
        player.pollInputFailure();
        int beforeToken = AbilityRuntime.castToken(player);
        int beforePlacement = data.getPlacementType();
        CharacterActions.confirmPlacement(player);
        InputFailure failure = player.pollInputFailure();
        if (failure != null) {
            return record(player, "placement_confirm", -1, ActionResult.rejected(failure.name().toLowerCase(java.util.Locale.ROOT)));
        }
        boolean accepted = AbilityRuntime.castToken(player) != beforeToken || data.getPlacementType() != beforePlacement;
        return record(player, "placement_confirm", -1, accepted ? ActionResult.OK : ActionResult.rejected("placement_rejected"));
    }

    public ActionResult cancelPlacement(AiHeroPlayer player) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        PlayerData data = PlayerDataProvider.get(player);
        boolean hadPending = data != null && data.getPlacementType() != 0;
        CharacterActions.cancelPlacement(player);
        return record(player, "placement_cancel", -1, hadPending ? ActionResult.OK : ActionResult.rejected("no_pending_placement"));
    }

    public ActionResult crescentGesture(AiHeroPlayer player, int gesture,
            com.myriad.network.payload.CrescentInputPayload.Edge edge) {
        if (!eligibleActor(player) || edge == null) return ActionResult.rejected("ineligible");
        player.pollInputFailure();
        CrescentGesture.input(player, gesture, edge);
        InputFailure failure = player.pollInputFailure();
        return failure == null ? ActionResult.OK
                : ActionResult.rejected(failure.name().toLowerCase(java.util.Locale.ROOT));
    }

    public ActionResult tideInput(AiHeroPlayer player, TideInputPayload input) {
        if (!eligibleActor(player) || input == null) return ActionResult.rejected("ineligible");
        player.pollInputFailure();
        MeasureTide.input(player, input);
        InputFailure failure = player.pollInputFailure();
        return failure == null ? ActionResult.OK
                : ActionResult.rejected(failure.name().toLowerCase(java.util.Locale.ROOT));
    }

    public ActionResult rivetInput(AiHeroPlayer player, RivetInputPayload input) {
        if (!eligibleActor(player) || input == null) return ActionResult.rejected("ineligible");
        player.pollInputFailure();
        RivetRework.handleInput(player, input);
        InputFailure failure = player.pollInputFailure();
        return failure == null ? ActionResult.OK
                : ActionResult.rejected(failure.name().toLowerCase(java.util.Locale.ROOT));
    }

    /** Learns a branch or upgrades a skill via the shared ProgressAction sequence & validation gate. */
    public ActionResult learnOrUpgradeSkill(AiHeroPlayer player, String skillId) {
        if (!eligibleForProgress(player) || skillId == null || skillId.isBlank()) {
            return ActionResult.rejected("ineligible");
        }
        PlayerData data = PlayerDataProvider.get(player);
        String role = data == null ? null : data.getCharacterId();
        if (role == null || role.isBlank()) return ActionResult.rejected("no_character");
        int previousRank = data.skillLevel(skillId);
        ProgressAction action = new ProgressAction(player.nextProgressSequence(), role, skillId, previousRank, 0L);
        return record(player, "skill_learn", -1,
                action.handleAndReport(player) ? ActionResult.OK : ActionResult.rejected("skill_upgrade_rejected"));
    }

    /** Purchases one attribute point using the authoritative quote and ProgressAction gate. */
    public ActionResult buyAttribute(AiHeroPlayer player, String attributeKey) {
        if (!eligibleForProgress(player) || attributeKey == null || attributeKey.isBlank()) {
            return ActionResult.rejected("ineligible");
        }
        PlayerData data = PlayerDataProvider.get(player);
        String role = data == null ? null : data.getCharacterId();
        if (role == null || role.isBlank()) return ActionResult.rejected("no_character");
        if (!FirstGroupGrowth.ATTRIBUTES.contains(attributeKey)) {
            return ActionResult.rejected("unknown_attribute");
        }
        int rank = data.firstGroupAttribute(attributeKey);
        long quote = TrainingMode.isNoGoldCost(player) ? 0L : FirstGroupGrowth.price(attributeKey, rank);
        return buyAttributeWithQuote(player, attributeKey, rank, quote);
    }

    /** Explicit quote overload so tests and controllers can also exercise stale-quote rejection. */
    public ActionResult buyAttributeWithQuote(AiHeroPlayer player, String attributeKey, int expectedRank, long quote) {
        if (!eligibleForProgress(player) || attributeKey == null || attributeKey.isBlank()) {
            return ActionResult.rejected("ineligible");
        }
        PlayerData data = PlayerDataProvider.get(player);
        String role = data == null ? null : data.getCharacterId();
        if (role == null || role.isBlank()) return ActionResult.rejected("no_character");
        ProgressAction action = new ProgressAction(
                player.nextProgressSequence(), role, ProgressAction.ATTRIBUTE + attributeKey, expectedRank, quote);
        return record(player, "attr_buy", -1,
                action.handleAndReport(player) ? ActionResult.OK : ActionResult.rejected("attribute_buy_rejected"));
    }

    /** Chooses an attribute specialization at rank 4/8 via ProgressAction. */
    public ActionResult chooseSpecialization(AiHeroPlayer player, String specializationActionId, int expectedRank) {
        if (!eligibleForProgress(player) || specializationActionId == null
                || AttributeSpecializations.fromAction(specializationActionId) == null) {
            return ActionResult.rejected("invalid_specialization");
        }
        PlayerData data = PlayerDataProvider.get(player);
        String role = data == null ? null : data.getCharacterId();
        if (role == null || role.isBlank()) return ActionResult.rejected("no_character");
        ProgressAction action = new ProgressAction(
                player.nextProgressSequence(), role, specializationActionId, expectedRank, 0L);
        return action.handleAndReport(player) ? ActionResult.OK : ActionResult.rejected("specialization_rejected");
    }

    /** Purchases a tactical supply item subject to fountain range, alive state, pill limit, and gold. */
    public ActionResult buySupply(AiHeroPlayer player, String supplyId) {
        if (!eligibleActor(player) || supplyId == null || !TacticalSupplySystem.isSupply(supplyId)) {
            return ActionResult.rejected("invalid_supply");
        }
        boolean bought = TacticalSupplySystem.buy(player, supplyId);
        return record(player, "supply_buy", -1, bought ? ActionResult.OK : ActionResult.rejected("supply_buy_rejected"));
    }

    /** Uses a tactical belt slot or explicit supply item slot via TacticalSupplySystem. */
    public ActionResult useSupplyBelt(AiHeroPlayer player, int beltSlot) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        boolean used = TacticalSupplySystem.consumeBeltSlot(player, beltSlot);
        return record(player, "supply_use", beltSlot, used ? ActionResult.OK : ActionResult.rejected("supply_use_rejected"));
    }

    public ActionResult requestRecall(AiHeroPlayer player) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        boolean wasChanneling = RecallSystem.isChanneling(player);
        RecallSystem.request(player);
        boolean nowChanneling = RecallSystem.isChanneling(player);
        return record(player, "recall", -1, (!wasChanneling && nowChanneling) ? ActionResult.OK : ActionResult.rejected("recall_rejected"));
    }

    public ActionResult cancelRecall(AiHeroPlayer player) {
        if (player == null || !AiMatchRuntime.isRegisteredAiForCurrentMatch(player)) {
            return ActionResult.rejected("ineligible");
        }
        boolean wasChanneling = RecallSystem.isChanneling(player);
        RecallSystem.cancel(player);
        return wasChanneling ? ActionResult.OK : ActionResult.rejected("not_recalling");
    }

    public ActionResult sendTeamSignal(AiHeroPlayer player, TeamSignalRequest request) {
        if (!eligibleForProgress(player) || request == null) return ActionResult.rejected("ineligible");
        boolean sent = TeamSignals.request(player, request);
        return sent ? ActionResult.OK : ActionResult.rejected("signal_rejected");
    }

    private static boolean eligibleActor(AiHeroPlayer player) {
        return player != null
                && !player.isRemoved()
                && !player.hasDisconnected()
                && AiMatchRuntime.isRegisteredAiForCurrentMatch(player);
    }

    /** Attributes/skills/signals can be requested while alive or waiting to respawn during PLAYING. */
    private static boolean eligibleForProgress(AiHeroPlayer player) {
        return player != null
                && !player.isRemoved()
                && !player.hasDisconnected()
                && AiMatchRuntime.isRegisteredAiForCurrentMatch(player);
    }

    private static ActionResult record(AiHeroPlayer player, String kind, int slot, ActionResult res) {
        if (player != null && res != null) {
            AiMatchTelemetry.recordAction(player.getUUID(), kind, slot, res.accepted(), res.reason());
        }
        return res;
    }

    private static ActionResult resultFrom(AiHeroPlayer player, boolean accepted, String fallbackReason) {
        InputFailure failure = player.pollInputFailure();
        if (accepted) return ActionResult.OK;
        return ActionResult.rejected(failure == null
                ? fallbackReason : failure.name().toLowerCase(java.util.Locale.ROOT));
    }
}
