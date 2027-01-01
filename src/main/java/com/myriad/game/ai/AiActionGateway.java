package com.myriad.game.ai;

import net.minecraft.server.level.ServerPlayer;

import com.myriad.character.AttributeSpecializations;
import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.Skill;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.skills.cendu.MeasureTide;
import com.myriad.character.skills.huzuo.TwinControls;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.character.skills.qinuo.QinuoControls;
import com.myriad.character.skills.rivet.RivetRework;
import com.myriad.character.skills.shuo.CrescentGesture;
import com.myriad.character.skills.shuo.ShuoCombat;
import com.myriad.character.skills.sulan.GaleThrustSkill;
import com.myriad.character.skills.yinzhe.YinzheRework;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.combat.InputFailure;
import com.myriad.combat.MagicBullet;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.GameManager;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.duel.Duels;
import com.myriad.game.lobby.RecallSystem;
import com.myriad.game.signal.TeamSignals;
import com.myriad.game.training.TrainingMode;
import com.myriad.item.ShuoSwordItem;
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
    public ActionResult basicAttack(ServerPlayer player) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        PlayerData data = PlayerDataProvider.get(player);
        CharacterType role = data == null ? null : CharacterType.byId(data.getCharacterId());
        if (role == null) return ActionResult.rejected("no_character");
        if (role == CharacterType.LUOXIA) {
            return ActionResult.rejected("use_bow_gesture");
        }
        if (role == CharacterType.KEHENG || role == CharacterType.YIKE || role == CharacterType.JIE) return timedAttack(player);
        if (MagicBullet.isMage(player)) {
            return magicBulletAttack(player);
        }
        return meleeAttack(player);
    }

    public ActionResult meleeAttack(ServerPlayer player) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        MatchControl.poll(player);
        boolean accepted = VanillaMeleeAttack.tryAuthoritativeMelee(player);
        return record(player, "basic", -1, resultFrom(player, accepted, "melee_rejected"));
    }

    public ActionResult meleeAttackBuffered(ServerPlayer player) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        MatchControl.poll(player);
        boolean accepted = VanillaMeleeAttack.tryBufferedAndReport(player);
        return record(player, "basic", -1, resultFrom(player, accepted, "melee_buffer_rejected"));
    }

    public ActionResult magicBulletAttack(ServerPlayer player) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        MatchControl.poll(player);
        int beforeCd = MagicBullet.remaining(player);
        MagicBullet.tryFire(player, player.getMainHandItem());
        int afterCd = MagicBullet.remaining(player);
        InputFailure failure = MatchControl.poll(player);
        if (failure != null) {
            return record(player, "basic", -1, ActionResult.rejected(failure.name().toLowerCase(java.util.Locale.ROOT)));
        }
        boolean accepted = afterCd > beforeCd;
        return record(player, "basic", -1, accepted ? ActionResult.OK : ActionResult.rejected("magic_bullet_rejected"));
    }

    public ActionResult yikeBasicAttack(ServerPlayer player) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        if (!"yike".equals(PlayerDataProvider.get(player).getCharacterId())) return ActionResult.rejected("wrong_character");
        return timedAttack(player);
    }

    private ActionResult timedAttack(ServerPlayer player) {
        MatchControl.poll(player);
        int beforeCd = BasicAttackSystem.cooldownRemaining(player);
        BasicAttackSystem.tryAttack(player, -1);
        boolean accepted = BasicAttackSystem.cooldownRemaining(player) > beforeCd;
        return record(player, "basic", -1, resultFrom(player, accepted, "basic_rejected"));
    }

    /** Submits Luoxia bow press / release / cancel gestures through LuoxiaBow.input. */
    public ActionResult luoxiaBowInput(ServerPlayer player, int action, int gesture) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        MatchControl.poll(player);
        boolean wasDrawing = LuoxiaBow.drawing(player);
        if (gesture <= 0) {
            // Use server-owned monotonic gesture token when caller passes 0 (LuoxiaBow.input rejects token <= 0!).
            LuoxiaBow.input(player, action);
        } else {
            LuoxiaBow.input(player, action, gesture);
        }
        InputFailure failure = MatchControl.poll(player);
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
    public ActionResult castSkill(ServerPlayer player, int slot) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        PlayerData data = PlayerDataProvider.get(player);
        if (data == null) return ActionResult.rejected("no_data");
        MatchControl.poll(player);
        int beforeToken = AbilityRuntime.castToken(player);
        int beforePlacement = data.getPlacementType();
        CharacterType type = CharacterType.byId(data.getCharacterId());
        Skill resolved = type == null ? null : FirstGroupSkills.resolve(type, slot, data.getSkillLevels());
        int beforeCd = resolved == null ? 0 : data.getCooldown(resolved.getId());
        float beforeMana = data.getMana();
        // A paid skill's second press (e.g. Spring Grove or Frozen Expanse) consumes
        // its own recast window without creating a new token, cooldown or mana cost.
        var paid = resolved instanceof AbilitySkill skill
                ? AbilityRuntime.context(player, skill) : null;
        int beforePhase = recastPhase(paid);

        SkillSystem.cast(player, slot);

        InputFailure failure = MatchControl.poll(player);
        if (failure != null) {
            return record(player, "skill", slot, ActionResult.rejected(failure.name().toLowerCase(java.util.Locale.ROOT)));
        }
        int afterToken = AbilityRuntime.castToken(player);
        int afterPlacement = data.getPlacementType();
        // Selecting a reticle starts no cast. Credit this slot only on successful confirmation.
        if (afterPlacement >= 100 && afterPlacement != beforePlacement) return ActionResult.OK;
        int afterCd = resolved == null ? 0 : data.getCooldown(resolved.getId());
        boolean accepted = afterToken != beforeToken
                || afterPlacement != beforePlacement
                || afterCd > beforeCd
                || beforePhase != 0 && recastPhase(paid) != beforePhase
                || data.getMana() < beforeMana - 1.0E-4F;
        return record(player, "skill", slot, accepted ? ActionResult.OK : ActionResult.rejected("cast_rejected"));
    }

    /** A paid sequence may stay open through another press. Only count an actual stage change. */
    private static int recastPhase(AbilityRuntime.Cast cast) {
        if (cast == null || !cast.skill.recastAvailable(cast)) return 0;
        if ("jie".equals(cast.skill.role()) && cast.skill.index() == 4) {
            return cast.data.getBuff("jie_hunt_recast") > 0 ? 2 : 1;
        }
        if ("jie".equals(cast.skill.role()) && cast.skill.slot() == 1) {
            return 1 | (cast.data.getBuff("jie_rift") > 0 ? 2 : 0)
                    | (cast.data.getBuff("jie_return") > 0 ? 4 : 0)
                    | (cast.data.getBuff("jie_used") > 0 ? 8 : 0);
        }
        if (cast.skill instanceof GaleThrustSkill) return 1 + GaleThrustSkill.windowTicks(cast.player);
        return 1;
    }

    /** Confirms a pending ground-placement skill using the AI's current authoritative eye/look ray. */
    public ActionResult confirmPlacement(ServerPlayer player) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        PlayerData data = PlayerDataProvider.get(player);
        if (data == null || data.getPlacementType() == 0) return ActionResult.rejected("no_pending_placement");
        MatchControl.poll(player);
        int beforeToken = AbilityRuntime.castToken(player);
        int beforePlacement = data.getPlacementType();
        var skill = FirstGroupSkills.node(data.getCharacterId(), beforePlacement - 100);
        CharacterActions.confirmPlacement(player);
        InputFailure failure = MatchControl.poll(player);
        boolean accepted = skill == null ? data.getPlacementType() != beforePlacement
                : AbilityRuntime.castToken(player) != beforeToken;
        var result = failure != null ? ActionResult.rejected(failure.name().toLowerCase(java.util.Locale.ROOT))
                : accepted ? ActionResult.OK : ActionResult.rejected("placement_rejected");
        if (skill != null) {
            record(player, "skill", skill.slot(), result);
            if (!result.accepted()) return result; // Only one rejection reason per input.
        }
        return record(player, "placement_confirm", -1, result);
    }

    public ActionResult cancelPlacement(ServerPlayer player) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        PlayerData data = PlayerDataProvider.get(player);
        boolean hadPending = data != null && data.getPlacementType() != 0;
        CharacterActions.cancelPlacement(player);
        return record(player, "placement_cancel", -1, hadPending ? ActionResult.OK : ActionResult.rejected("no_pending_placement"));
    }

    public ActionResult crescentGesture(ServerPlayer player, int gesture,
            com.myriad.network.payload.CrescentInputPayload.Edge edge) {
        if (!eligibleActor(player) || edge == null) return ActionResult.rejected("ineligible");
        MatchControl.poll(player);
        CrescentGesture.input(player, gesture, edge);
        InputFailure failure = MatchControl.poll(player);
        return failure == null ? ActionResult.OK
                : ActionResult.rejected(failure.name().toLowerCase(java.util.Locale.ROOT));
    }

    public ActionResult tideInput(ServerPlayer player, TideInputPayload input) {
        if (!eligibleActor(player) || input == null) return ActionResult.rejected("ineligible");
        MatchControl.poll(player);
        MeasureTide.input(player, input);
        InputFailure failure = MatchControl.poll(player);
        return failure == null ? ActionResult.OK
                : ActionResult.rejected(failure.name().toLowerCase(java.util.Locale.ROOT));
    }

    public ActionResult rivetInput(ServerPlayer player, RivetInputPayload input) {
        if (!eligibleActor(player) || input == null) return ActionResult.rejected("ineligible");
        MatchControl.poll(player);
        RivetRework.handleInput(player, input);
        InputFailure failure = MatchControl.poll(player);
        return failure == null ? ActionResult.OK
                : ActionResult.rejected(failure.name().toLowerCase(java.util.Locale.ROOT));
    }

    // These inputs include non-attacking edges. The policy identifies the committing edge.
    public boolean qinuoInput(ServerPlayer player, int key) {
        return eligibleActor(player) && QinuoControls.press(player, key);
    }

    public boolean twinInput(ServerPlayer player, int key) {
        return eligibleActor(player) && TwinControls.press(player, key);
    }

    public boolean twinOrder(ServerPlayer player, int key) {
        return eligibleActor(player) && TwinControls.order(player, key);
    }

    public void yinzheRelease(ServerPlayer player) {
        if (eligibleActor(player)) YinzheRework.releaseKey(player);
    }

    public ActionResult sheathe(ServerPlayer player) {
        if (!eligibleActor(player) || !(player.getMainHandItem().getItem() instanceof ShuoSwordItem)) {
            return ActionResult.rejected("ineligible");
        }
        return ShuoCombat.requestSheathe(player) ? ActionResult.OK : ActionResult.rejected("sheathe_rejected");
    }

    /** Learns a branch or upgrades a skill via the shared ProgressAction sequence & validation gate. */
    public ActionResult learnOrUpgradeSkill(ServerPlayer player, String skillId) {
        if (!eligibleForProgress(player) || skillId == null || skillId.isBlank()) {
            return ActionResult.rejected("ineligible");
        }
        PlayerData data = PlayerDataProvider.get(player);
        String role = data == null ? null : data.getCharacterId();
        if (role == null || role.isBlank()) return ActionResult.rejected("no_character");
        int previousRank = data.skillLevel(skillId);
        ProgressAction action = new ProgressAction(MatchControl.sequence(player), role, skillId, previousRank, 0L);
        return record(player, "skill_learn", -1,
                action.applyForController(player) ? ActionResult.OK : ActionResult.rejected("skill_upgrade_rejected"));
    }

    /** Purchases one attribute point using the authoritative quote and ProgressAction gate. */
    public ActionResult buyAttribute(ServerPlayer player, String attributeKey) {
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
    public ActionResult buyAttributeWithQuote(ServerPlayer player, String attributeKey, int expectedRank, long quote) {
        if (!eligibleForProgress(player) || attributeKey == null || attributeKey.isBlank()) {
            return ActionResult.rejected("ineligible");
        }
        PlayerData data = PlayerDataProvider.get(player);
        String role = data == null ? null : data.getCharacterId();
        if (role == null || role.isBlank()) return ActionResult.rejected("no_character");
        ProgressAction action = new ProgressAction(
                MatchControl.sequence(player), role, ProgressAction.ATTRIBUTE + attributeKey, expectedRank, quote);
        return record(player, "attr_buy", -1,
                action.applyForController(player) ? ActionResult.OK : ActionResult.rejected("attribute_buy_rejected"));
    }

    /** Chooses an attribute specialization at rank 4/8 via ProgressAction. */
    public ActionResult chooseSpecialization(ServerPlayer player, String specializationActionId, int expectedRank) {
        if (!eligibleForProgress(player) || specializationActionId == null
                || AttributeSpecializations.fromAction(specializationActionId) == null) {
            return ActionResult.rejected("invalid_specialization");
        }
        PlayerData data = PlayerDataProvider.get(player);
        String role = data == null ? null : data.getCharacterId();
        if (role == null || role.isBlank()) return ActionResult.rejected("no_character");
        ProgressAction action = new ProgressAction(
                MatchControl.sequence(player), role, specializationActionId, expectedRank, 0L);
        return action.applyForController(player) ? ActionResult.OK : ActionResult.rejected("specialization_rejected");
    }

    /** Purchases a tactical supply item subject to fountain range, alive state, pill limit, and gold. */
    public ActionResult buySupply(ServerPlayer player, String supplyId) {
        if (!eligibleForProgress(player) || supplyId == null || !TacticalSupplySystem.isSupply(supplyId)) {
            return ActionResult.rejected("invalid_supply");
        }
        boolean bought = TacticalSupplySystem.buy(player, supplyId);
        return record(player, "supply_buy", -1, bought ? ActionResult.OK : ActionResult.rejected("supply_buy_rejected"));
    }

    /** Uses a tactical belt slot or explicit supply item slot via TacticalSupplySystem. */
    public ActionResult useSupplyBelt(ServerPlayer player, int beltSlot) {
        if (!eligibleActor(player)) return ActionResult.rejected("ineligible");
        boolean used = TacticalSupplySystem.consumeBeltSlot(player, beltSlot);
        return record(player, "supply_use", beltSlot, used ? ActionResult.OK : ActionResult.rejected("supply_use_rejected"));
    }

    public ActionResult requestRecall(ServerPlayer player) {
        if (Duels.active() || !eligibleActor(player)) return ActionResult.rejected("ineligible");
        boolean wasChanneling = RecallSystem.isChanneling(player);
        RecallSystem.request(player);
        boolean nowChanneling = RecallSystem.isChanneling(player);
        return record(player, "recall", -1, (!wasChanneling && nowChanneling) ? ActionResult.OK : ActionResult.rejected("recall_rejected"));
    }

    public ActionResult cancelRecall(ServerPlayer player) {
        if (!eligibleActor(player)) {
            return ActionResult.rejected("ineligible");
        }
        boolean wasChanneling = RecallSystem.isChanneling(player);
        RecallSystem.cancel(player);
        return wasChanneling ? ActionResult.OK : ActionResult.rejected("not_recalling");
    }

    // P06 authorizes only the local escort's two signal actions, never a match combat or shop action.
    private static boolean signalActor(ServerPlayer player) {
        return !Duels.active() && (eligibleActor(player) || com.myriad.game.intro.Trial.mapMember(player));
    }

    public ActionResult battlefield(ServerPlayer player, com.myriad.game.arena.CloudforgeEvents.Outlook view,
                                    int box, boolean start, long now) {
        if (!eligibleActor(player) || view == null || GameManager.cloudforgeEvents() == null
                || start && !view.offers(box)) return ActionResult.rejected("ineligible");
        com.myriad.game.arena.CloudforgeEvents.request(player,
                new com.myriad.network.payload.CloudforgePayload.Request(view.match(), view.round(), box, start, now));
        // Submission only. Observe the channel and the award through the next released frame.
        return ActionResult.OK;
    }

    public ActionResult answerMapOrder(ServerPlayer player, com.myriad.network.payload.SignalAckRequest reply) {
        if (!signalActor(player) || reply == null || !com.myriad.game.arena.MapSight.enabled()
                || Boolean.getBoolean("myriad.disableMapAI")) return ActionResult.rejected("ineligible");
        return TeamSignals.acknowledge(player, reply) ? ActionResult.OK : ActionResult.rejected("expired_or_limited");
    }

    public ActionResult sendTeamSignal(ServerPlayer player, TeamSignalRequest request) {
        if (!signalActor(player) || request == null) return ActionResult.rejected("ineligible");
        boolean sent = TeamSignals.request(player, request);
        return sent ? ActionResult.OK : ActionResult.rejected("signal_rejected");
    }

    private static boolean eligibleActor(ServerPlayer player) {
        return registered(player) && GameManager.get().getPhase() == GameManager.Phase.PLAYING
                && (!Duels.active() || Duels.fighting() && Duels.participant(player.getUUID()));
    }

    /** ProgressAction and the shop still validate the individual action, price and position. */
    private static boolean eligibleForProgress(ServerPlayer player) {
        return !Duels.active() && registered(player) && (GameManager.get().getPhase() == GameManager.Phase.PLAYING
                || GameManager.get().canPrepare(player));
    }

    private static boolean registered(ServerPlayer player) {
        return player != null
                && !player.isRemoved()
                && !player.hasDisconnected()
                && (AiMatchRuntime.isRegisteredAiForCurrentMatch(player) || MatchControl.driving(player));
    }

    private static ActionResult record(ServerPlayer player, String kind, int slot, ActionResult res) {
        if (player != null && res != null) {
            AiMatchTelemetry.recordAction(player.getUUID(), kind, slot, res.accepted(), res.reason());
        }
        return res;
    }

    private static ActionResult resultFrom(ServerPlayer player, boolean accepted, String fallbackReason) {
        InputFailure failure = MatchControl.poll(player);
        if (accepted) return ActionResult.OK;
        return ActionResult.rejected(failure == null
                ? fallbackReason : failure.name().toLowerCase(java.util.Locale.ROOT));
    }
}
