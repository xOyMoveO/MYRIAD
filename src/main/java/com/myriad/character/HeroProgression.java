package com.myriad.character;

import com.myriad.character.AttributeSpecializations.Option;
import static com.myriad.character.AttributeSpecializations.Option.*;

/** Shared offline, queue and duel recommendations. No player, client or network state. */
public final class HeroProgression {
    private HeroProgression() {}
    public record Plan(int branches, int primary, int secondary, BuildOrder order) {}
    public record Focus(Option spec, String secondary) {}
    public record Guide(String routes, String branches, Focus starter, Focus mainstream, Focus signature) {
        Focus focus(int style) {
            return switch (style) {
                case 0 -> starter;
                case 1 -> mainstream;
                case 2 -> signature;
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
        }
    }

    public static Guide guide(String role) {
        return switch (role) {
            case "cendu" -> new Guide("23 342 526", "037",
                    new Focus(STEELBONE, "strength"), new Focus(ARMOR_PIERCE, "defense"), new Focus(BREATH, "defense"));
            case "chixiao" -> new Guide("32 234 536", "126",
                    new Focus(STEELBONE, "strength"), new Focus(ARMOR_PIERCE, "defense"), new Focus(BREATH, "defense"));
            case "fenjue" -> new Guide("32 423 235", "037",
                    new Focus(STEELBONE, "strength"), new Focus(ARMOR_PIERCE, "defense"), new Focus(COMBO, "defense"));
            case "hanze" -> new Guide("32 243 326", "126",
                    new Focus(STEELBONE, "wisdom"), new Focus(MAGIC_PIERCE, "defense"), new Focus(BREATH, "defense"));
            case "huzuo" -> new Guide("23 324 253", "037",
                    new Focus(COMBO, "defense"), new Focus(ARMOR_PIERCE, "cooldown"), new Focus(SPIRIT_ARMOR, "strength"));
            case "jie" -> new Guide("32 234 326", "126",
                    new Focus(ARMOR_PIERCE, "defense"), new Focus(COMBO, "strength"), new Focus(SPIRIT_ARMOR, "strength"));
            case "keheng" -> new Guide("42 324 253", "037",
                    new Focus(MAGIC_PIERCE, "defense"), new Focus(COMBO, "wisdom"), new Focus(SPIRIT_ARMOR, "wisdom"));
            case "lingyuan" -> new Guide("23 423 253", "126",
                    new Focus(MAGIC_PIERCE, "defense"), new Focus(STEELBONE, "wisdom"), new Focus(COMBO, "wisdom"));
            case "luoxia" -> new Guide("32 243 325", "037",
                    new Focus(ARMOR_PIERCE, "defense"), new Focus(FLURRY, "strength"), new Focus(SPIRIT_ARMOR, "strength"));
            case "qingluo" -> new Guide("32 423 352", "126",
                    new Focus(STEELBONE, "wisdom"), new Focus(BLESSING, "defense"), new Focus(BREATH, "defense"));
            case "qinuo" -> new Guide("23 324 235", "037",
                    new Focus(ARMOR_PIERCE, "defense"), new Focus(FLURRY, "strength"), new Focus(SPIRIT_ARMOR, "strength"));
            case "rivet" -> new Guide("32 532 324", "126",
                    new Focus(STEELBONE, "strength"), new Focus(ARMOR_PIERCE, "defense"), new Focus(BREATH, "defense"));
            case "shuo" -> new Guide("23 243 253", "037",
                    new Focus(ARMOR_PIERCE, "defense"), new Focus(STEELBONE, "strength"), new Focus(BREATH, "strength"));
            case "sulan" -> new Guide("32 325 326", "126",
                    new Focus(ARMOR_PIERCE, "defense"), new Focus(FLURRY, "strength"), new Focus(BREATH, "strength"));
            case "tianxing" -> new Guide("23 523 236", "037",
                    new Focus(MAGIC_PIERCE, "defense"), new Focus(COMBO, "wisdom"), new Focus(SPIRIT_ARMOR, "strength"));
            case "xuanchen" -> new Guide("32 324 325", "126",
                    new Focus(MAGIC_PIERCE, "defense"), new Focus(COMBO, "wisdom"), new Focus(SPIRIT_ARMOR, "wisdom"));
            case "yike" -> new Guide("32 342 532", "037",
                    new Focus(MAGIC_PIERCE, "defense"), new Focus(COMBO, "wisdom"), new Focus(SPIRIT_ARMOR, "wisdom"));
            case "yingxiao" -> new Guide("32 423 325", "126",
                    new Focus(ARMOR_PIERCE, "defense"), new Focus(COMBO, "strength"), new Focus(LIGHTFOOT, "strength"));
            case "yinzhe" -> new Guide("23 234 235", "037",
                    new Focus(ARMOR_PIERCE, "defense"), new Focus(STEELBONE, "strength"), new Focus(BREATH, "strength"));
            case "yunsheng" -> new Guide("23 243 253", "126",
                    new Focus(STEELBONE, "wisdom"), new Focus(BLESSING, "defense"), new Focus(BREATH, "defense"));
            default -> throw new IllegalArgumentException("Unknown hero");
        };
    }


    // Each column contains all twenty active points followed by the flex attribute index.
    // Keep the opening utility, sustained damage and signature paths independent.
    private static String routes(String role) {
        return switch (role) {
            case "cendu" -> "QWERQQWRQEWRQEEEEEWW2 EQWREEQRQEQREEEQWWWW4 WEQRWEWREWEREEEWQQQQ0";
            case "chixiao" -> "QEWRQQEREWQRQEEEEWWW4 QWERQQQREWEREEEEQWWW2 WQERWWERQEEREEEWWQQQ0";
            case "fenjue" -> "QWERQQWRQEWRQEEEEEWW4 QEWRQQEREQEREEEQWWWW2 EWQREEQRWEEREEWWWQQQ0";
            case "hanze" -> "QWERQQWREQERQEEEEWWW4 QEWRQQERQEEREEEQWWWW4 WEQRWWERQWEREEEEWQQQ1";
            case "huzuo" -> "QWERQQWREWQRQEEEEEWW0 EQWREEQRQEQREEEQWWWW3 WQERWQWRQEWREEEEEWQQ4";
            case "jie" -> "QWERQQERQWERQEEEEWWW4 QEWRQEERQEEREEQQWWWW3 EQWREEWRQWEREEEWWQQQ4";
            case "keheng" -> "QWERQQERQWERQEEEEWWW4 QEWRQEERQEEREEQQWWWW3 WQERWQWRQEWREEEEEWQQ4";
            case "lingyuan" -> "QEWRQQEREQERQEEEWWWW4 WQERWQERQEEREEEQQWWW4 EQWREEQRQEEREEWWWWQQ3";
            case "luoxia" -> "QWERQQWRQEERQEEEEWWW2 EQWREEQRQQEREEEQWWWW3 WQERWQERQEWREEEEWWQQ2";
            case "qingluo" -> "QEWRQQEREQERQEEEWWWW4 EQWREQEREQQREEEQWWWW4 WQERWQWREQEREEEEWWQQ1";
            case "qinuo" -> "QWERQQWRQWERQEEEEEWW2 WQERWQQRWEQREEEEEQWW3 EWQREEWRQEEREEWWWQQQ2";
            case "rivet" -> "WQERWQWRQEERQQEEEEWW4 QWERQQWRQEWREEEEEQWW4 WEQRWEERWQEREEEWWQQQ0";
            case "shuo" -> "QEWRQQEREQERQEEEWWWW4 WQERWQWRQEEREEEEQQWW4 EQWREEQRQEEREEWWWWQQ3";
            case "sulan" -> "WQERWWQRWEQRQQEEEEEW2 WQERWQQRWQEREEEEEQWW3 EQWREEWRQWEREEEWWQQQ4";
            case "tianxing" -> "WQERWWQRWQERQQEEEEEW4 WEQRWEWRQEEREEEQQQWW3 QEWRQQEREQEREEEWWWWQ4";
            case "xuanchen" -> "QWERQQWRQEERQEEEEWWW4 EQWREEQRQEQREEEQWWWW3 WEQRWEERWQEREEEWWQQQ4";
            case "yike" -> "QWERQQWRQEQREEEEEWWW4 QEWRQQEREQEREEEQWWWW3 WQERWWQRQEEREEEEWWQQ4";
            case "yingxiao" -> "QWERQQWRQEERQEEEEWWW4 EQWREEQRQEQREEEQWWWW3 WQERWQERQEEREEEWWWQQ3";
            case "yinzhe" -> "QWERQQWRQEWRQEEEEEWW4 WQERWQWRQEEREEEEQQWW4 EQWREEQRQWEREEEWWWQQ3";
            case "yunsheng" -> "QWERQQWREQERQEEEEWWW4 QEWRQEERQQEREEEQWWWW4 WEQRWEERQWEREEEWWQQQ1";
            default -> throw new IllegalArgumentException(role);
        };
    }

    public static Plan plan(String role, int style, boolean duel) {
        var g = guide(role);
        var focus = g.focus(style);
        var option = duel && focus.spec == BLESSING ? MAGIC_PIERCE : focus.spec;
        var sequence=g.routes.split(" ")[style];
        int mask=g.branches.charAt(style)-'0';
        for(char c:sequence.toCharArray()){
            if(c=='4'||c=='5') mask=(mask&5)|((c-'4')<<1);
            if(c=='6'||c=='7') mask=(mask&3)|((c-'6')<<2);
        }
        String column = routes(role).split(" ")[style];
        int primary = BuildOrder.ATTRIBUTES.indexOf(option.attribute);
        int secondary = BuildOrder.ATTRIBUTES.indexOf(focus.secondary);
        int flex = column.charAt(20) - '0';
        boolean support = role.equals("qingluo") || role.equals("yunsheng");
        boolean physical = primary == 0 || secondary == 0 || flex == 0;
        // Finish each specialization milestone as a block before buying a different stat.
        // Defense is part of every default, but frontliners also reach its second milestone.
        // Mobility has no specialization and is intentionally bought in a small block.
        int[] ranks = new int[6];
        StringBuilder opening = new StringBuilder();
        buyTo(opening, ranks, primary, 4);
        buyTo(opening, ranks, secondary, 4);
        buyTo(opening, ranks, primary, 8);
        boolean frontline = switch (role) {
            case "chixiao", "rivet", "cendu", "fenjue", "lingyuan", "sulan", "keheng", "yinzhe" -> true;
            default -> false;
        };
        buyTo(opening, ranks, 3, frontline && !duel ? 8 : 4);
        buyTo(opening, ranks, 5, duel ? 1 : 2);
        buyTo(opening, ranks, flex, 4);
        // Lower-priority but useful tracks: finish the rank-four specialization;
        // never scatter single points across tracks or invest in an unused offense stat.
        buyTo(opening, ranks, 4, 4);
        buyTo(opening, ranks, 2, 4);

        // Only after all milestones, rotate through the purchased tracks. Start with
        // cheaper rank-four upgrades; no duplicate weights silently favor the main stat.
        StringBuilder loop = new StringBuilder();
        for (int goal : new int[]{4, 8}) {
            for (int attr : new int[]{secondary, flex, 3, 4, 2, primary}) {
                if (ranks[attr] == goal && loop.indexOf(Integer.toString(attr)) < 0)
                    loop.append(attr);
            }
        }
        loop.append(5);

        StringBuilder specs = new StringBuilder("00000");
        for (int attr = 0; attr < 5; attr++) {
            if (ranks[attr] < 4) continue;
            int choice = switch (attr) {
                case 1 -> support && !duel ? BLESSING.choice : MAGIC_PIERCE.choice;
                case 2 -> physical ? FLURRY.choice : LIGHTFOOT.choice;
                case 3 -> 0; // Defensive paths depend on the actual opposing team.
                case 4 -> !physical && style == 0 && !duel ? BREATH.choice : COMBO.choice;
                default -> ARMOR_PIERCE.choice;
            };
            specs.setCharAt(attr, (char)('0' + choice));
        }
        if (primary != 3) specs.setCharAt(primary, (char)('0' + option.choice));
        var order = new BuildOrder(column.substring(0, 20), opening.toString(),
                loop.toString(), specs.toString());
        return new Plan(mask, primary, secondary, order);
    }

    private static void buyTo(StringBuilder path, int[] ranks, int attribute, int goal) {
        while (ranks[attribute] < goal) {
            path.append(attribute);
            ranks[attribute]++;
        }
    }
}
