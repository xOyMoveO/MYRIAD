package com.myriad.client.gui.choice;

import com.myriad.character.BuildOrder;
import com.myriad.character.AttributeSpecializations;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.gui.lobby.HeroJournal.BattlePlan;
import com.myriad.network.ProgressAction;
import com.myriad.network.payload.UiFeedbackPayload.ShopAccess;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A finite quote for the resources seen on click. No income or points earned later can extend it. */
record BuildSteps(List<Step> actions, boolean locked, boolean away, boolean shortGold, String blocked, String reason, long missingGold) {
    record Step(String id, int previous, long price) {}
    long cost() { return actions.stream().mapToLong(Step::price).sum(); }

    static BuildSteps quote(BattlePlan plan, int level, int points, int gold, Map<String,Integer> skills,
                            Map<String,Integer> buffs, ShopAccess access, boolean skillsOnly, double moveGain) {
        var result = new ArrayList<Step>();
        var ranks = new HashMap<>(skills);
        var wanted = new HashMap<String, Integer>();
        boolean automatic = !buffs.containsKey("g1_legacy_skill_budget");
        boolean locked = false;
        String blocked = "", reason = "";
        for (String id : plan.route().subList(0, Math.min(level + 1, plan.route().size()))) {
            int rank = ranks.getOrDefault(id, 0);
            if (rank >= wanted.merge(id, 1, Integer::sum)) continue;
            var skill = FirstGroupSkills.byId(id);
            int opposite = FirstGroupSkills.opposite(skill.index());
            if (opposite >= 0 && ranks.getOrDefault(FirstGroupSkills.node(plan.role(), opposite).getId(), 0) > 0) {
                locked = true;
                if (blocked.isEmpty()) { blocked = id; reason = "message.myriad.g1.branch_locked"; }
                continue;
            }
            var error = FirstGroupSkills.learnError(plan.role(), ranks, points, level, id, automatic);
            if (error != null) {
                if (blocked.isEmpty()) { blocked = id; reason = error; }
                continue;
            }
            result.add(new Step(id, rank, 0));
            if (automatic && skill.isPassive()) ranks.put(id, FirstGroupSkills.passiveRank(level));
            else { points--; ranks.put(id, rank + 1); }
        }

        if (skillsOnly || !access.attributes())
            return new BuildSteps(List.copyOf(result), locked, !skillsOnly, false, blocked, reason, 0);
        if (plan.advanced() != null)
            return advanced(plan, level, gold, buffs, moveGain, result, locked, blocked, reason);
        boolean shortGold = false;
        long missing = 0;
        // Follow the journal priorities to the two specialization milestones, then resume primary first.
        // A permanent cap permits the other planned stat. A higher price is never a reason to switch.
        var state = new HashMap<>(buffs);
        var role = CharacterType.byId(plan.role());
        {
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
                            if (blocked.isEmpty()) {
                                blocked = id;
                                reason = error;
                                missing = FirstGroupGrowth.price(key, rank) - gold;
                            }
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
        return new BuildSteps(List.copyOf(result), locked, !access.attributes(), shortGold, blocked, reason, missing);
    }

    private static BuildSteps advanced(BattlePlan plan, int level, int gold, Map<String,Integer> buffs,
            double moveGain, ArrayList<Step> result, boolean locked, String blocked, String reason) {
        var order = plan.advanced();
        var hero = CharacterType.byId(plan.role());
        int[] ranks = new int[6], choices = new int[6], wanted = new int[6];
        int total = 0;
        for (int i = 0; i < 6; i++) {
            var key = BuildOrder.ATTRIBUTES.get(i);
            ranks[i] = buffs.getOrDefault(ProgressAction.ATTRIBUTE + key, 0);
            total += Math.clamp(ranks[i], 0, 256);
            choices[i] = buffs.getOrDefault(AttributeSpecializations.COUNTER_PREFIX + key, 0);
            if (order.choice(i) == 0) continue;
            var spec = AttributeSpecializations.choices(key).get(order.choice(i) - 1);
            if (choices[i] != 0 && choices[i] != spec.choice) {
                locked = true;
                if (blocked.isEmpty()) { blocked = spec.actionId(); reason = "message.myriad.g1.branch_locked"; }
            }
            if (AttributeSpecializations.choiceError(ranks[i], choices[i]) == null) {
                result.add(new Step(spec.actionId(), ranks[i], 0));
                choices[i] = spec.choice;
            }
        }
        // Replay occurrences against owned ranks. Other manual stats do not advance this sequence.
        int primary = BuildOrder.ATTRIBUTES.indexOf(plan.primary());
        int secondary = BuildOrder.ATTRIBUTES.indexOf(plan.secondary());
        int stalled = 0;
        int period = order.cycle().isEmpty() ? 2 : order.cycle().length();
        int end = order.purchases().length();
        for (int point = 0; result.size() < 256 && point < end + (total + 257) * period; point++) {
            int i = order.attributeAt(point);
            if (i < 0) {
                // No custom loop: continue the same 4/8 milestones as a simple plan.
                i = ranks[primary] < 4 ? primary : ranks[secondary] < 4 ? secondary :
                        ranks[primary] < 8 ? primary : ranks[secondary] < 8 ? secondary : primary;
                if (stalled != 0) i = i == primary ? secondary : primary;
            } else if (++wanted[i] <= ranks[i]) { stalled = 0; continue; }
            var key = BuildOrder.ATTRIBUTES.get(i);
            String id = ProgressAction.ATTRIBUTE + key;
            var error = FirstGroupGrowth.purchaseError(hero, level, key, ranks[i], gold, false, choices[i], moveGain);
            if (error != null) {
                boolean poor = "message.myriad.equip_no_gold".equals(error);
                if (blocked.isEmpty()) { blocked = id; reason = error; }
                if (poor) return new BuildSteps(List.copyOf(result), locked, false, true, blocked, reason,
                        blocked.equals(id) ? FirstGroupGrowth.price(key, ranks[i]) - gold : 0);
                if (point >= end && ++stalled >= period) break;
                continue;
            }
            stalled = 0;
            long price = FirstGroupGrowth.price(key, ranks[i]);
            result.add(new Step(id, ranks[i]++, price));
            gold -= Math.toIntExact(price);
            if (order.choice(i) != 0 && AttributeSpecializations.choiceError(ranks[i], choices[i]) == null) {
                var spec = AttributeSpecializations.choices(key).get(order.choice(i) - 1);
                result.add(new Step(spec.actionId(), ranks[i], 0));
                choices[i] = spec.choice;
            }
        }
        return new BuildSteps(List.copyOf(result), locked, false, false, blocked, reason, 0);
    }

    int pointsLeft(int available, boolean legacy) {
        for (var step : actions) {
            var skill = FirstGroupSkills.byId(step.id);
            if (skill != null && (legacy || !skill.isPassive())) available--;
        }
        return available;
    }

    net.minecraft.network.chat.Component obstacle() {
        if (blocked.isEmpty()) return null;
        if (missingGold > 0) return net.minecraft.network.chat.Component.translatable(
                "myriad.ui.short", HubOrder.name(blocked), missingGold);
        return HubOrder.name(blocked).copy().append(" · ").append(net.minecraft.network.chat.Component.translatable(reason));
    }
}
