package com.myriad.client.gui.choice;

import com.myriad.character.AttributeSpecializations;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.ClientAssertions;
import com.myriad.client.gui.lobby.HeroJournal;
import com.myriad.network.payload.UiFeedbackPayload.ShopAccess;
import java.util.Map;

public final class BuildStepsChecks {
    private BuildStepsChecks() {}

    public static void verify(ClientAssertions h) {
        var access = new ShopAccess(true, true);
        for (var hero : CharacterType.playableValues()) {
            for (var plan : HeroJournal.get().battlePlans(hero.getId())) {
                var all = BuildSteps.quote(plan, 20, 20, 0, Map.of(), Map.of(), ShopAccess.NONE, false, .0025);
                h.assertTrue(all.actions().stream().map(BuildSteps.Step::id).toList().equals(plan.route()),
                        "All skill ranks follow the archive " + plan.name());
                var free = BuildSteps.quote(plan, 20, 20, 100000, Map.of(),
                        Map.of("g1_attribute_" + plan.primary(), 4), access, true, .0025);
                h.assertTrue(free.actions().equals(all.actions()) && free.cost() == 0,
                        "Unlimited training applies no attributes, specializations or supplies");
                var opening = BuildSteps.quote(plan, 1, 1, 500, Map.of(), Map.of(), access, false, .0025);
                h.assertTrue(opening.cost() == (plan.primary().equals("movement_speed") ? 0 : 360)
                        && opening.actions().stream().noneMatch(s -> com.myriad.game.arena.TacticalSupplySystem.isSupply(s.id()))
                        && opening.actions().stream().filter(s -> FirstGroupSkills.byId(s.id()) != null).count() == 2,
                        "Free passive, one active and no supply " + plan.role());
                var opposite = FirstGroupSkills.node(hero.getId(), FirstGroupSkills.opposite(
                        FirstGroupSkills.byId(plan.route().getFirst()).index())).getId();
                var locked = BuildSteps.quote(plan, 1, 0, 359, Map.of(opposite, 1, plan.route().get(1), 1),
                        Map.of(), access, false, .0025);
                h.assertTrue(locked.locked() && locked.actions().isEmpty(), "Retain spend and opposite branch");
            }
        }
        var plan = HeroJournal.get().battlePlans("luoxia").stream().filter(p -> p.slot() == -1).findFirst().orElseThrow();
        var buffs = Map.of("g1_attribute_strength", 4);
        var spec = BuildSteps.quote(plan, 1, 0, 0, Map.of(plan.route().getFirst(), 1), buffs, access, false, .0025);
        h.assertTrue(spec.actions().size() == 1 && spec.actions().getFirst().id().equals(plan.specialty()),
                "Select only the saved specialty when unlocked");
        var other = Map.of("g1_attribute_strength", 4, AttributeSpecializations.COUNTER_PREFIX + "strength", 2);
        var retained = BuildSteps.quote(plan, 1, 0, 0, Map.of(plan.route().getFirst(), 1), other, access, false, .0025);
        h.assertTrue(retained.locked() && retained.actions().isEmpty(), "No overwrite of a manual specialty");
    }
}
