package com.myriad.client.gui.lobby;

import com.myriad.character.FirstGroupSkills;
import com.myriad.client.ClientAssertions;
import com.myriad.network.LobbyNetworking.Seat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import static com.myriad.client.gui.lobby.DraftComposition.Trait.*;

public final class DraftCompositionChecks {
    public static void verify(ClientAssertions h) {
        for (String id : DraftComposition.CONTROL_SKILLS) {
            var skill = FirstGroupSkills.byId(id);
            h.assertTrue(skill != null && FirstGroupSkills.candidates(skill.role()).contains(skill),
                    "Missing draft capability reference " + id);
        }
        var me = new Seat(UUID.randomUUID(), "self", "guardian", "");
        var foe = new Seat(UUID.randomUUID(), "opponent", "destruction", "qingluo", "rivet", false, "");
        var shown = new Seat(UUID.randomUUID(), "ally", "guardian", "", "luoxia", false, "");
        var bot = new Seat(UUID.randomUUID(), "bot", "guardian", "rivet", "qingluo", true, "");
        var empty = DraftComposition.of(List.of(me, foe), me, "");
        h.assertTrue(empty.locked().isEmpty() && empty.tentative().isEmpty(), "Enemy influenced draft");
        var allies = List.of(me, foe, shown, bot);
        var draft = DraftComposition.of(allies, me, "qingluo");
        h.assertTrue(draft.locked().equals(Set.of(FRONT, CONTROL)), "Locked role takes precedence over old intent");
        h.assertTrue(draft.tentative().equals(Set.of(DAMAGE, SUPPORT)), "Preview and ally intent must stay provisional");
        var locked = new Seat(me.id(), "self", "guardian", "yingxiao");
        var assassin = DraftComposition.of(List.of(locked, foe), locked, "rivet");
        h.assertTrue(assassin.locked().equals(Set.of(BURST)) && assassin.tentative().isEmpty(),
                "A cleanse or movement restriction is not applied enemy control");
        var wind = DraftComposition.of(List.of(me), me, "sulan");
        h.assertTrue(wind.tentative().contains(CONTROL), "A converging wind domain can move enemies");
        var unknown = DraftComposition.of(List.of(me), me, "nonexistent_role");
        h.assertTrue(unknown.tentative().isEmpty(), "An unknown role cannot be a default frontline");
    }
}
