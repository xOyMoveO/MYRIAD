package com.myriad.client.gui.choice;

import com.myriad.character.AttributeSpecializations;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.ClientAssertions;
import com.myriad.client.gui.lobby.HeroJournal;
import com.myriad.network.payload.UiFeedbackPayload.ShopAccess;
import java.util.Map;
import java.util.Set;

public final class BuildStepsChecks {
    private BuildStepsChecks() {}

    public static void verify(ClientAssertions h) {
        var access = new ShopAccess(true, true);
        for (var hero : CharacterType.playableValues()) {
            for (var plan : HeroJournal.get().battlePlans(hero.getId())) {
                var all = BuildSteps.quote(plan, 20, 20, 0, Map.of(), Map.of(), ShopAccess.NONE, Set.of(), .0025);
                h.assertTrue(all.actions().stream().map(BuildSteps.Step::id).toList().equals(plan.route()),
                        "All skill ranks follow the archive " + plan.name());
                var opening = BuildSteps.quote(plan, 1, 1, 500, Map.of(), Map.of(), access, Set.of(), .0025);
                h.assertTrue(opening.actions().get(2).id().equals(plan.supply()) && opening.cost() <= 500
                        && opening.actions().stream().filter(s -> FirstGroupSkills.byId(s.id()) != null).count() == 2,
                        "Free passive, one active and planned supply " + plan.role());
                var opposite = FirstGroupSkills.node(hero.getId(), FirstGroupSkills.opposite(
                        FirstGroupSkills.byId(plan.route().getFirst()).index())).getId();
                var locked = BuildSteps.quote(plan, 1, 0, 359, Map.of(opposite, 1, plan.route().get(1), 1),
                        Map.of(), access, Set.of(plan.supply()), .0025);
                h.assertTrue(locked.locked() && locked.actions().isEmpty(), "Retain spend and opposite branch");
            }
        }
        var plan = HeroJournal.get().battlePlans("luoxia").stream().filter(p -> p.slot() == -1).findFirst().orElseThrow();
        var buffs = Map.of("g1_attribute_strength", 4);
        var spec = BuildSteps.quote(plan, 1, 0, 0, Map.of(plan.route().getFirst(), 1), buffs, access, Set.of(plan.supply()), .0025);
        h.assertTrue(spec.actions().size() == 1 && spec.actions().getFirst().id().equals(plan.specialty()),
                "Select only the saved specialty when unlocked");
        var other = Map.of("g1_attribute_strength", 4, AttributeSpecializations.COUNTER_PREFIX + "strength", 2);
        var retained = BuildSteps.quote(plan, 1, 0, 0, Map.of(plan.route().getFirst(), 1), other, access, Set.of(plan.supply()), .0025);
        h.assertTrue(retained.locked() && retained.actions().isEmpty(), "No overwrite of a manual specialty");
    }
}
