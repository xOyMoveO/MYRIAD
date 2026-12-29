package com.myriad.client.gui.choice;

import com.myriad.character.AttributeSpecializations;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.gui.lobby.HeroJournal.BattlePlan;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.network.ProgressAction;
import com.myriad.network.payload.UiFeedbackPayload.ShopAccess;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A finite quote for the resources seen on click. No income or points earned later can extend it. */
record BuildSteps(List<Step> actions, boolean locked, boolean away, boolean shortGold) {
    record Step(String id, int previous, long price) {}
    long cost() { return actions.stream().mapToLong(Step::price).sum(); }

    static BuildSteps quote(BattlePlan plan, int level, int points, int gold, Map<String,Integer> skills,
                            Map<String,Integer> buffs, ShopAccess access, Set<String> supplies, double moveGain) {
        var result = new ArrayList<Step>();
        var ranks = new HashMap<>(skills);
        var wanted = new HashMap<String, Integer>();
        boolean automatic = !buffs.containsKey("g1_legacy_skill_budget");
        boolean locked = false;
        for (String id : plan.route().subList(0, Math.min(level + 1, plan.route().size()))) {
            int rank = ranks.getOrDefault(id, 0);
            if (rank >= wanted.merge(id, 1, Integer::sum)) continue;
            var skill = FirstGroupSkills.byId(id);
            int opposite = FirstGroupSkills.opposite(skill.index());
            if (opposite >= 0 && ranks.getOrDefault(FirstGroupSkills.node(plan.role(), opposite).getId(), 0) > 0) {
                locked = true;
                continue;
            }
            if (FirstGroupSkills.learnError(plan.role(), ranks, points, level, id, automatic) != null) continue;
            result.add(new Step(id, rank, 0));
            if (automatic && skill.isPassive()) ranks.put(id, FirstGroupSkills.passiveRank(level));
            else { points--; ranks.put(id, rank + 1); }
        }

        String supply = plan.supply();
        boolean vision = supply.equals("scout_totem") || supply.equals("true_sight_charm");
        boolean conflict = vision && supplies.contains(supply.equals("scout_totem") ? "true_sight_charm" : "scout_totem");
        boolean missing = !supplies.contains(supply) && !conflict;
        boolean away = !access.attributes() || missing && !access.supplies();
        boolean shortGold = false;
        if (missing && access.supplies()) {
            int price = TacticalSupplySystem.supplyPrice(supply);
            if (gold >= price) {
                result.add(new Step(supply, 0, price));
                gold -= price;
            } else shortGold = true;
        }

        // Follow the journal priorities to the two specialization milestones, then resume primary first.
        // A permanent cap permits the other planned stat. A higher price is never a reason to switch.
        var state = new HashMap<>(buffs);
        var role = CharacterType.byId(plan.role());
        if (access.attributes()) {
            purchases:
            for (int goal : new int[]{AttributeSpecializations.UNLOCK_RANK, AttributeSpecializations.UPGRADE_RANK, Integer.MAX_VALUE}) {
                for (String key : List.of(plan.primary(), plan.secondary())) {
                    String id = ProgressAction.ATTRIBUTE + key;
                    int rank = state.getOrDefault(id, 0);
                    int choice = state.getOrDefault(AttributeSpecializations.COUNTER_PREFIX + key, 0);
                    var spec = key.equals(plan.primary()) ? AttributeSpecializations.fromAction(plan.specialty()) : null;
                    while (true) {
                        if (spec != null && choice != 0 && choice != spec.choice) locked = true;
                        if (spec != null && AttributeSpecializations.choiceError(rank, choice) == null) {
                            result.add(new Step(spec.actionId(), rank, 0));
                            choice = spec.choice;
                            state.put(AttributeSpecializations.COUNTER_PREFIX + key, choice);
                        }
                        if (rank >= goal) break;
                        var error = FirstGroupGrowth.purchaseError(role, level, key, rank, gold, false, choice, moveGain);
                        if ("message.myriad.equip_no_gold".equals(error)) {
                            shortGold = true;
                            break purchases;
                        }
                        if (error != null) break;
                        long price = FirstGroupGrowth.price(key, rank);
                        result.add(new Step(id, rank, price));
                        gold -= Math.toIntExact(price);
                        state.put(id, ++rank);
                    }
                }
            }
        }
        return new BuildSteps(List.copyOf(result), locked || conflict, away, shortGold);
    }
}
