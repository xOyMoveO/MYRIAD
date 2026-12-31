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
            verifyDefaultMilestones(h, hero);
            for (var plan : HeroJournal.get().battlePlans(hero.getId())) {
                if (plan.slot() < 0) {
                    h.assertTrue(plan.advanced() != null && plan.advanced().valid(), "Explicit twenty point order");
                    for (int level = 1; level <= 20; level++) {
                        var partial = BuildSteps.quote(plan, level, level, level * 500, Map.of(), Map.of(), access, false, .0025);
                        h.assertTrue(partial.cost() <= level * 500 && partial.actions().subList(0, level + 1).stream()
                                .map(BuildSteps.Step::id).toList().equals(plan.route().subList(0, level + 1)),
                                "Legal prefix at level " + level + " " + plan.role());
                    }
                    var spec = AttributeSpecializations.fromAction(plan.specialty());
                    var stats = Set.of(plan.primary(), plan.secondary());
                    h.assertTrue(plan.advanced().choice(3) == 0, "All default defense paths stay manual " + plan);
                    h.assertTrue(plan.primary().equals("defense") ? spec == null :
                            spec != null && spec.attribute.equals(plan.primary()), "Matching specialty " + plan);
                    switch (hero) {
                        case QINGLUO, YUNSHENG -> {
                            h.assertTrue(!stats.contains("strength"), "Magic support basic " + plan);
                            if (plan.slot() == -2) h.assertTrue(spec == AttributeSpecializations.Option.BLESSING,
                                    "Mainstream support amplifies allied healing and shields " + plan);
                        }
                        case HANZE, YIKE, XUANCHEN, KEHENG, LINGYUAN ->
                                h.assertTrue(!stats.contains("strength"), "Spell scaling " + plan);
                        case FENJUE, HUZUO -> h.assertTrue(!stats.contains("wisdom")
                                && (plan.slot() != -2 || plan.primary().equals("strength")), "Physical scaling " + plan);
                        default -> {}
                    }
                    if (hero == CharacterType.FENJUE || hero == CharacterType.QINUO)
                        h.assertTrue(spec != AttributeSpecializations.Option.BREATH, "No mana regeneration " + plan);
                    var quote = BuildSteps.quote(plan, 20, 0, 10000, Map.of(), Map.of(), access, false, .0025);
                    h.assertTrue(quote.actions().stream().noneMatch(step ->
                            step.id().equals(AttributeSpecializations.Option.STEELBONE.actionId())
                            || step.id().equals(AttributeSpecializations.Option.SPIRIT_ARMOR.actionId())),
                            "Defense is bought without auto-locking a path " + plan);
                    if (spec != null) h.assertTrue(quote.actions().stream().filter(step -> step.id().equals(plan.specialty())
                            && step.previous() == 4 && step.price() == 0).count() == 1, "One free specialty " + plan);
                }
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
        var order = new com.myriad.character.BuildOrder(plan.advanced().skills(), "03333", "0043", "00020");
        var custom = new HeroJournal.BattlePlan(0, plan.role(), "Custom", plan.route(), "strength",
                "defense", "", plan.supply(), order);
        var manual = Map.of("g1_attribute_strength", 2, "g1_attribute_defense", 4);
        var quote = BuildSteps.quote(custom, 20, 0, 5000, Map.of(plan.route().getFirst(), 5), manual, access, false, .0025);
        h.assertTrue(quote.actions().getFirst().id().equals(AttributeSpecializations.Option.SPIRIT_ARMOR.actionId())
                && quote.actions().get(1).id().equals("g1_attribute_strength")
                && quote.actions().get(1).previous() == 2 && quote.actions().get(2).id().equals("g1_attribute_cooldown")
                && quote.actions().stream().noneMatch(s -> s.id().equals("specialization_armor_pierce")),
                "Manual ranks, repeat-weighted loop and unspecified primary");
        h.assertTrue(!new com.myriad.character.BuildOrder("R" + order.skills().substring(1), "", "", "00000").valid(),
                "No early ultimate");
        var buffs = Map.of("g1_attribute_strength", 4);
        var spec = BuildSteps.quote(plan, 1, 0, 0, Map.of(plan.route().getFirst(), 1), buffs, access, false, .0025);
        h.assertTrue(spec.actions().size() == 1 && spec.actions().getFirst().id().equals(plan.specialty()),
                "Select only the saved specialty when unlocked");
        var other = Map.of("g1_attribute_strength", 4, AttributeSpecializations.COUNTER_PREFIX + "strength", 2);
        var retained = BuildSteps.quote(plan, 1, 0, 0, Map.of(plan.route().getFirst(), 1), other, access, false, .0025);
        h.assertTrue(retained.locked() && retained.actions().isEmpty(), "No overwrite of a manual specialty");
    }
    private static void verifyDefaultMilestones(ClientAssertions h, CharacterType hero) {
        for (int style = 0; style < 3; style++) {
            for (boolean duel : new boolean[]{false, true}) {
                var plan = com.myriad.character.HeroProgression.plan(hero.getId(), style, duel);
                var order = plan.order();
                String prefix = Integer.toString(plan.primary()).repeat(4)
                        + Integer.toString(plan.secondary()).repeat(4)
                        + Integer.toString(plan.primary()).repeat(4);
                h.assertTrue(order.valid() && order.purchases().startsWith(prefix),
                        "Default purchases reach 4/4/8 before flex stats " + hero);
                int[] ranks = new int[6];
                for (int i = 0; i < order.purchases().length(); i++) {
                    int attr = order.attributeAt(i);
                    int rank = ++ranks[attr];
                    if (attr == 5) {
                        h.assertTrue(rank <= (duel ? 1 : 2), "Bound opening movement " + hero);
                    } else if (i + 1 == order.purchases().length() || order.attributeAt(i + 1) != attr) {
                        h.assertTrue(rank == 4 || rank == 8,
                                "Finish a specialization milestone before switching " + hero);
                    }
                }
                h.assertTrue(ranks[plan.primary()] == 8 && ranks[3] >= 4
                        && ranks[4] >= 4 && ranks[2] >= 4 && ranks[5] == (duel ? 1 : 2),
                        "Default core and flex purchases completed " + hero);
                var loop = order.cycle();
                h.assertTrue(loop.chars().distinct().count() == loop.length()
                        && loop.chars().allMatch(c -> ranks[c - '0'] > 0)
                        && ranks[loop.charAt(0) - '0'] == 4,
                        "Cycle starts on a cheaper completed track and avoids duplicate weights " + hero);
            }
        }
    }

}
