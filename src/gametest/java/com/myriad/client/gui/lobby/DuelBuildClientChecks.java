package com.myriad.client.gui.lobby;

import com.myriad.character.AttributeSpecializations.Option;
import com.myriad.character.CharacterType;
import com.myriad.client.ClientAssertions;
import com.myriad.client.gui.choice.SkillChoiceLayout.Box;
import com.myriad.game.duel.DuelBuild;

/** Pure preview checks with an isolated journal. Does not select a hero or send an action. */
public final class DuelBuildClientChecks {
    private DuelBuildClientChecks() {}

    /** In-memory test slot in the disposable client only. */
    public static void addMatchSlot() {
        HeroJournal.get().select("lingyuan", 7, new HeroJournal.Plan("Sword", 0, 0, 3, 2, 0, 1, "", false));
    }

    public static void openEditor(net.minecraft.client.Minecraft mc) {
        mc.setScreenAndShow(new PlanEditor(new HeroArchiveScreen(null), "qingluo", 0, HeroPlans.official("qingluo", 1)));
    }

    public static void verify(ClientAssertions h) {
        for (int[] size : new int[][]{{320, 240}, {534, 300}, {960, 540}}) {
            int w = size[0], height = size[1];
            var area = new Box(0, 40, w, height - 72);
            for (int x : new int[]{12, w / 2, w - 92}) {
                for (int y : new int[]{66, height / 2, height - 70}) {
                    Box anchor = new Box(x, y, 80, 18);
                    for (int content : new int[]{28, 510}) {
                        var layout = DraftSkillPreviewLayout.duel(area, anchor, 22, content, 14);
                        var card = layout.panel();
                        h.assertTrue(card.x() >= 0 && card.right() <= w && card.y() >= area.y() && card.bottom() <= area.bottom()
                                && !card.overlaps(anchor) && layout.body().h() >= 10
                                && layout.body().h() + layout.maxScroll() == content
                                && (layout.footer().h() > 0) == (layout.maxScroll() > 0),
                                "Duel preview stays off its button and scrolls to the last line " + anchor);
                    }
                }
            }
        }
        var journal = new HeroJournal();
        for (var hero : CharacterType.playableValues()) {
            var role = hero.getId();
            h.assertTrue(journal.preferredSlot(role) == -1 && journal.battlePlans(role).size() == 3,
                    "Three official choices with no saved slot " + role);
            for (int i = 0; i < 3; i++) {
                var plan = HeroPlans.official(role, i, true);
                var route = HeroPlans.route(role, plan);
                var draft = DuelBuildScreen.fromPlan(role, plan);
                h.assertTrue(draft != null && draft.hero() == hero && draft.branches() == plan.branches()
                        && draft.pointsLeft() == 0 && draft.remaining() >= 0 && draft.supply(plan.supply()) == 1,
                        "Legal arena preset " + role + " / " + i);
                h.assertTrue(draft.specialization(3) == 0 && DuelBuild.recommended(hero).specialization(3) == 0,
                        "Defense must stay manual in both match and solo plans " + role);
                h.assertTrue(draft.specialization(1) != Option.BLESSING.choice,
                        "Solo recommendations cannot amplify teammate support " + role + " / " + i);
                for (int slot = 0; slot < 4; slot++) {
                    String skill = draft.node(slot).getId();
                    long rank = route.subList(1, DuelBuild.LEVEL + 1).stream().filter(skill::equals).count();
                    h.assertTrue(draft.rank(slot) == rank, "Exactly the first fifteen active skills " + role);
                }
            }
        }
        var explicit = new HeroJournal.Plan("Armor", 0, 3, 0, 2, 0, 0, "", false);
        h.assertTrue(DuelBuildScreen.fromPlan("chixiao", explicit).specialization(3) == 2,
                "Personal defense selection survives solo conversion");
        var personal = HeroPlans.official("qingluo", 1);
        try {
            var tmp = java.nio.file.Files.createTempDirectory("myriad-steps-");
            var file = tmp.resolve("plans.json");
            journal.select("qingluo", 8, personal);
            var simple = new HeroJournal.Plan("Classic", 0, 1);
            journal.select("qingluo", 3, simple);
            h.assertTrue(journal.save(file), "Save both formats");
            var restored = HeroJournal.load(file);
            h.assertTrue(personal.equals(restored.plan("qingluo", 8))
                    && simple.equals(restored.plan("qingluo", 3)) && restored.preferredSlot("qingluo") == 3
                    && simple.equals(HeroPlans.decode("qingluo", HeroPlans.encode("qingluo", simple))),
                    "Restore simple and advanced slots, active selection and legacy code");
            java.nio.file.Files.delete(file);
            java.nio.file.Files.delete(tmp);
        } catch (java.io.IOException ex) { throw new AssertionError(ex); }
        h.assertTrue(DuelBuildScreen.fromPlan("qingluo", personal).specialization(1) == Option.BLESSING.choice,
                "An explicit personal choice survives preview even in a duel");
        for (int i = 0; i < HeroJournal.SLOTS; i++) {
            var plan = new HeroJournal.Plan("Slot " + i, i % 8, 0, 3, 2, i % 5, i % 6, "personal", false);
            journal.select("shuo", i, plan);
            var choices = journal.battlePlans("shuo");
            h.assertTrue(journal.preferredSlot("shuo") == i && choices.size() == i + 4
                    && choices.get(i).route().equals(HeroPlans.route("shuo", plan))
                    && choices.get(i).specialty().equals("specialization_pursuit"), "Saved slot selection " + i);
            DuelBuild draft = DuelBuildScreen.fromPlan("shuo", journal.plan("shuo", i));
            h.assertTrue(draft.edit("clear").spent() == 0 && draft.specialization(0) == 2
                    && plan.equals(journal.plan("shuo", i)), "Preview must not replace saved slot " + i);
        }
        h.assertTrue(DuelBuildScreen.fromPlan("shuo", null) == null, "Empty slot has no preview");
    }
}
