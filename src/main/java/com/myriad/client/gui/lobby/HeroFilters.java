package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.gui.astral.Dropdown;
import com.myriad.combat.DamageCalc;
import com.myriad.game.ai.AiHeroPool;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/** Shared archive/draft search. Editorial difficulty is separate from AI and combat settings. */
final class HeroFilters {
    private static final List<String> MODES = List.of("all", "favorites", "recent",
            "VANGUARD", "BRUISER", "RANGED_DPS", "MAGE", "SUPPORT", "ASSASSIN",
            "easy", "normal", "expert", "PHYSICAL", "MAGIC", "TRUE");
    private int mode;
    String search = "";

    String key() { return MODES.get(mode); }
    Button button(int x, int y, int w, int h, Runnable refresh) {
        return Dropdown.button(x, y, w, h, HeroArchiveScreen.label(key()), MODES.size(), mode,
                i -> HeroArchiveScreen.label(MODES.get(i)), i -> { mode = i; refresh.run(); });
    }
    Button panelButton(int x, int y, int w, int h, Runnable refresh) {
        return Dropdown.panelButton(x, y, w, h, HeroArchiveScreen.label(key()), MODES.size(), mode,
                i -> HeroArchiveScreen.label(MODES.get(i)), i -> { mode = i; refresh.run(); });
    }
    void clear() { mode = 0; search = ""; }
    static String difficulty(CharacterType role) {
        return switch (role) {
            case CHIXIAO, FENJUE, QINGLUO, HANZE, LUOXIA -> "easy";
            case HUZUO, QINUO, JIE, SHUO, YINZHE, YUNSHENG, KEHENG, YIKE -> "expert";
            default -> "normal";
        };
    }
    private static String alias(CharacterType role) {
        return switch (role) {
            case YINGXIAO -> "yingchayeying yeying";
            case XUANCHEN -> "xuanzhenmochen mochen";
            case RIVET -> "maoding zhanchangzhuleishi";
            case HUZUO -> "guixishuangsheng huzuo huwei";
            default -> "";
        };
    }
    static boolean hasDamage(CharacterType role, DamageCalc.Kind kind) {
        return FirstGroupSkills.candidates(role.getId()).stream()
                .anyMatch(skill -> skill.damageFormulas().stream().anyMatch(f -> f.kind() == kind));
    }
    List<CharacterType> matches() {
        var journal = HeroJournal.get();
        var term = search.toLowerCase(Locale.ROOT).replace(" ", "");
        var roles = Arrays.stream(CharacterType.playableValues()).filter(r -> {
            var name = Component.translatable(r.nameKey()).getString().toLowerCase(Locale.ROOT);
            return name.replace("·", "").replace(" ", "").contains(term)
                    || r.getId().contains(term) || alias(r).contains(term);
        }).filter(r -> switch (key()) {
            case "all" -> true;
            case "favorites" -> journal.favorite(r.getId());
            case "recent" -> journal.recency(r.getId()) >= 0;
            case "PHYSICAL", "MAGIC", "TRUE" -> hasDamage(r, DamageCalc.Kind.valueOf(key()));
            default -> r == CharacterType.KEHENG && key().equals("MAGE") || difficulty(r).equals(key()) || AiHeroPool.roleOf(r).name().equals(key());
        });
        if (key().equals("recent")) roles = roles.sorted(Comparator.comparingInt(r -> journal.recency(r.getId())));
        return roles.toList();
    }
}
