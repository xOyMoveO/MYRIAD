package com.myriad.client.input;

import com.myriad.MyriadClient;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.gui.SkillKeyScreen;
import com.myriad.client.overlay.KeyHintOverlay;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.state.ClientPreferences.KeyGuide;
import com.myriad.game.training.TrainingGroundMap;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The automatic offer is per local profile. The actual key map is always the current instance's options. */
public final class SkillKeyGuide {
    private SkillKeyGuide() {}

    public static Component label(String key, Object... args) {
        return Component.translatable("myriad.skill_keys." + key, args);
    }

    public static UUID profile() { return Minecraft.getInstance().getUser().getProfileId(); }
    public static KeyGuide state() { return ClientPreferences.get().keyGuide(profile()); }

    public static boolean enabled() {
        return (!Boolean.getBoolean("myriad.acceptance") || Boolean.getBoolean("myriad.showHints"))
                && ClientPreferences.Option.KEY_GUIDE.on();
    }

    public static boolean locked() {
        var pick = ClientDataHolder.pickState();
        return LobbyClient.drafting() || LobbyClient.preparationSeconds() >= 0
                || pick != null && pick.myFaction() != null && !pick.myFaction().isBlank()
                && (pick.state() == 0 || pick.countdownTick() >= 0);
    }

    public static boolean offer() {
        var lobby = LobbyClient.snapshot();
        return enabled() && ClientDataHolder.modEnabled() && lobby != null && !lobby.participant()
                && lobby.voteSeconds() < 0 && LobbyClient.party().offer() == 0
                && !locked() && !state().offered() && !KeyHintOverlay.unboundSkills().isEmpty();
    }

    public static Component entry() { return label("missing", KeyHintOverlay.unboundSkills().size()); }

    /** Called only from explicit player actions. Never intercept an already queued player. */
    public static void before(Screen parent, Runnable action) {
        if (locked()) return;
        var ai = LobbyClient.aiSnapshot();
        if (offer() && LobbyClient.snapshot().position() == 0 && (ai == null || !ai.inInvite())) {
            open(parent, action);
        } else action.run();
    }

    public static void open(Screen parent, Runnable next) {
        if (locked()) return;
        var old = state();
        if (enabled() && !old.offered() && !KeyHintOverlay.unboundSkills().isEmpty()) {
            ClientPreferences.get().saveKeyGuide(profile(), new KeyGuide(true, old.completed(), old.assigned()));
        }
        Minecraft.getInstance().gui.setScreen(new SkillKeyScreen(parent, next));
    }

    public static boolean retry() {
        var old = state();
        return ClientPreferences.get().saveKeyGuide(profile(), new KeyGuide(old.offered(), false, old.assigned()));
    }

    private static boolean practicing(Minecraft mc) {
        return mc.level != null && mc.level.dimension().equals(TrainingGroundMap.KEY) && enabled()
                && ClientDataHolder.isTraining() && ClientDataHolder.modEnabled() && !locked() && !state().completed();
    }

    public static Component practiceHint(Minecraft mc) {
        if (!practicing(mc)) return null;
        var data = ClientDataHolder.currentPlayerSnapshot(mc);
        if (data == null) return null;
        var role = CharacterType.byId(data.characterId());
        boolean learned = false;
        for (var slot : KeyHintOverlay.skills()) {
            if (!(FirstGroupSkills.resolve(role, slot.slot() - 1, data.skillLevels()) instanceof AbilitySkill skill)
                    || data.skillLevels().getOrDefault(skill.getId(), 0) <= 0) continue;
            learned = true;
            if (slot.binding().isUnbound()) continue;
            var name = Component.translatable(skill.nameKey());
            var key = KeyHintOverlay.keyName(slot.binding());
            if (data.placementType() >= 100) return label("confirm");
            boolean hold = skill instanceof com.myriad.character.skills.cendu.MeasureTide
                    || skill instanceof com.myriad.character.skills.rivet.ImpactHammer
                    || skill instanceof com.myriad.character.skills.rivet.TacticalAnchor
                    || skill instanceof com.myriad.character.skills.shuo.CanYueSkill
                    || (skill.slot() == CharacterType.SLOT_W && (role == CharacterType.YINZHE || role == CharacterType.QINUO));
            return label(hold ? "hold" : skill.needsPoint() ? "place" : "cast", key, name);
        }
        return learned ? label("bind") : label("learn", KeyHintOverlay.keyName(MyriadClient.KEY_INFO));
    }

    public static void confirm(Minecraft mc, String skillId) {
        if (!practicing(mc)) return;
        var data = ClientDataHolder.currentPlayerSnapshot(mc);
        var skill = FirstGroupSkills.byId(skillId);
        if (data == null || skill == null || skill.slot() < 0 || skill.slot() >= KeyHintOverlay.skills().size()
                || data.skillLevels().getOrDefault(skillId, 0) <= 0
                || FirstGroupSkills.resolve(CharacterType.byId(data.characterId()), skill.slot(), data.skillLevels()) != skill
                || KeyHintOverlay.skills().get(skill.slot()).binding().isUnbound()) return;
        var old = state();
        boolean saved = ClientPreferences.get().saveKeyGuide(profile(), new KeyGuide(true, true, old.assigned()));
        mc.player.sendSystemMessage(saved ? label("success", Component.translatable(skill.nameKey())) : label("failed"));
    }
}
