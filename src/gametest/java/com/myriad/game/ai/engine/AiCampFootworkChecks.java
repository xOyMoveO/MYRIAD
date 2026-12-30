package com.myriad.game.ai.engine;

import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.tactics.AiFarmTarget;
import com.myriad.game.ai.tactics.AiMacroPlanner;
import com.myriad.character.CharacterType;
import com.myriad.game.ai.engine.AiObservation.CampView;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;

public final class AiCampFootworkChecks {
    private AiCampFootworkChecks() {}

    public static void verify(GameTestHelper h, AiObservation melee, AiObservation ranged) {
        Vec3 origin = melee.self().pos();
        var id = new UUID(52, 19);
        var center = origin.add(1.6, 0, 0);
        var threat = new CampView(id, "scout", "cherry_scout_bot", false, center, true, 310, 395, -1, center, .25f);
        var hidden = new CampView(null, "scout", "cherry_scout_bot", false, center, false, 0, 0, -1);
        var distant = new CampView(id, "scout", "cherry_scout_bot", false, origin.add(4, 0, 0), true, 310, 395, -1);
        var edge = new CampView(id, "scout", "cherry_scout_bot", false, center, true, 220, 395, -1,
                origin.add(12, 0, 0), .15f);
        var pulled = new CampView(id, "scout", "cherry_scout_bot", false, origin.add(7, 0, 0), true,
                280, 395, -1, origin.add(21, 0, 0), -1);
        for (var tier : AiDifficulty.values()) {
            for (var camp : java.util.List.of(pulled, distant)) {
                var frame = new AiObservation(ranged.tick(), ranged.self(), ranged.allies(), ranged.visibleEnemies(),
                        ranged.objectives(), java.util.List.of(camp), java.util.List.of(), java.util.List.of(),
                        java.util.List.of(), ranged.arena());
                var attack = AiFarmTarget.choose(frame, CharacterType.LUOXIA, tier, AiMacroPlanner.Directive.CLEAR_WING_CAMP,
                        60, 1, false, 15, 15, p -> true);
                h.assertTrue((attack != null) == (camp == distant), tier + " approach within tether before shooting");
            }
            var fresh = new CampView(new UUID(52, 20), "other", "cherry_scout_bot", false, origin.add(1.3, 0, 0),
                    true, 395, 395, -1);
            var pair = new AiObservation(ranged.tick(), ranged.self(), ranged.allies(), ranged.visibleEnemies(),
                    ranged.objectives(), java.util.List.of(fresh, threat), java.util.List.of(), java.util.List.of(),
                    java.util.List.of(), ranged.arena());
            var finish = AiFarmTarget.choose(pair, CharacterType.LUOXIA, tier, AiMacroPlanner.Directive.CLEAR_WING_CAMP,
                    60, 1, false, 15, 15, p -> true);
            h.assertTrue(finish != null && finish.targetId().equals(id), "keep attacking wounded scout while strafing");
            Vec3 dodge = AiCampFootwork.spacing(melee, threat, tier);
            h.assertTrue(dodge != null && dodge.distanceTo(center) > 2.5 && dodge.distanceTo(center) < 3.4,
                    tier + " evade the scout windup without leaving melee reach");
            h.assertTrue(AiCampFootwork.spacing(melee, distant, tier) == null
                    && AiCampFootwork.spacing(ranged, distant, tier) != null,
                    tier + " close for melee but maintain ranged spacing");
            h.assertTrue(AiCampFootwork.spacing(ranged, hidden, tier) == null,
                    tier + " no movement based on a hidden occupant");
            var turn = AiCampFootwork.spacing(ranged, edge, tier);
            h.assertTrue(turn != null && turn.distanceTo(edge.marker()) < 12,
                    tier + " turn back towards the marker before reaching leash range");
        }
    }
}
