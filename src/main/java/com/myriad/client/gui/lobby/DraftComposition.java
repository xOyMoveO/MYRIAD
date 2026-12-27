package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.gui.astral.Astral;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.network.LobbyNetworking.Seat;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import net.minecraft.network.chat.Component;

/** Team capabilities at draft time, not a claim about paid skill branches or remaining charges. */
record DraftComposition(Set<Trait> locked, Set<Trait> tentative) {
    enum Trait {
        FRONT("front"), DAMAGE("damage"), BURST("burst"), CONTROL("control"), SUPPORT("support");

        final String key;
        Trait(String key) { this.key = key; }
    }

    // One or more actual candidates per qualifying hero. A skill disabled by roots or granting
    // immunity to knockback is not itself control. Never inspect a localized tooltip for mechanics.
    static final Set<String> CONTROL_SKILLS = Set.of(
            "g1_tianxing_ua", "g1_fenjue_ma", "g1_xuanchen_n1", "g1_sulan_ub",
            "g2_lingyuan_ub", "g2_hanze_ma", "g2_qingluo_n2", "g2_chixiao_mb", "g2_yunsheng_n2",
            "rivet_impact_hammer", "cendu_bridge_guard", "shuo_duanliu", "huzuo_opening",
            "jie_gouyue", "yinzhe_yugu", "keheng_yimiao");

    static DraftComposition of(List<Seat> seats, Seat self, String privateChoice) {
        var locked = EnumSet.noneOf(Trait.class);
        var tentative = EnumSet.noneOf(Trait.class);
        for (var seat : seats) {
            if (self.faction().isBlank() || !seat.faction().equals(self.faction())) continue;
            boolean picked = !seat.role().isBlank();
            String id = picked ? seat.role()
                    : seat.id().equals(self.id()) && !privateChoice.isBlank() ? privateChoice : seat.shownRole();
            CharacterType hero = CharacterType.byId(id);
            if (hero == null) continue;
            var traits = picked ? locked : tentative;
            var role = AiHeroPool.roleOf(hero);
            if (role.isFrontline()) traits.add(Trait.FRONT);
            switch (role) {
                case BRUISER, RANGED_DPS -> traits.add(Trait.DAMAGE);
                case MAGE, ASSASSIN -> traits.add(Trait.BURST);
                case SUPPORT -> traits.add(Trait.SUPPORT);
                case VANGUARD -> { }
            }
            for (var skill : FirstGroupSkills.candidates(hero.getId())) {
                if (CONTROL_SKILLS.contains(skill.getId())) {
                    traits.add(Trait.CONTROL);
                    break;
                }
            }
        }
        tentative.removeAll(locked);
        return new DraftComposition(Set.copyOf(locked), Set.copyOf(tentative));
    }

    Component summary() {
        var result = Component.empty();
        for (var trait : Trait.values()) {
            boolean confirmed = locked.contains(trait);
            boolean possible = tentative.contains(trait);
            int color = confirmed ? Astral.JADE : possible ? Astral.GOLD : Astral.MUTED;
            String mark = confirmed ? " ✓" : possible ? " ◇" : " –";
            if (trait != Trait.FRONT) result.append("   ");
            result.append(HeroArchiveScreen.label(trait.key).copy().append(mark)
                    .withStyle(style -> style.withColor(color)));
        }
        return result;
    }
}
