package com.myriad.character;

import com.myriad.character.AttributeSpecializations.Option;
import static com.myriad.character.AttributeSpecializations.Option.STEELBONE;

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
    private record SkillGuide(String routes, String branches) {}
    private record Recipe(int primary, int secondary, String purchases, String cycle, String choices) {
        Focus focus() {
            String attribute = BuildOrder.ATTRIBUTES.get(primary);
            int choice = choices.charAt(primary) - '0';
            // Defense is an intentional manual choice, not an automatically locked specialization.
            Option option = choice == 0 ? STEELBONE : AttributeSpecializations.choices(attribute).get(choice - 1);
            return new Focus(option, BuildOrder.ATTRIBUTES.get(secondary));
        }
    }

    public static Guide guide(String role) {
        var skills = skillGuide(role);
        return new Guide(skills.routes, skills.branches,
                attributes(role, 0, false).focus(), attributes(role, 1, false).focus(),
                attributes(role, 2, false).focus());
    }

    private static SkillGuide skillGuide(String role) {
        return switch (role) {
            case "cendu" -> new SkillGuide("23 342 526", "037");
            case "chixiao" -> new SkillGuide("32 234 536", "126");
            case "fenjue" -> new SkillGuide("32 423 235", "037");
            case "hanze" -> new SkillGuide("32 243 326", "126");
            case "huzuo" -> new SkillGuide("23 324 253", "037");
            case "jie" -> new SkillGuide("32 234 326", "126");
            case "keheng" -> new SkillGuide("42 324 253", "037");
            case "lingyuan" -> new SkillGuide("23 423 253", "126");
            case "luoxia" -> new SkillGuide("32 243 325", "037");
            case "qingluo" -> new SkillGuide("32 423 352", "126");
            case "qinuo" -> new SkillGuide("23 324 235", "037");
            case "rivet" -> new SkillGuide("32 532 324", "126");
            case "shuo" -> new SkillGuide("23 243 253", "037");
            case "sulan" -> new SkillGuide("32 325 326", "126");
            case "tianxing" -> new SkillGuide("23 523 236", "037");
            case "xuanchen" -> new SkillGuide("32 324 325", "126");
            case "yike" -> new SkillGuide("32 342 532", "037");
            case "yingxiao" -> new SkillGuide("32 423 325", "126");
            case "yinzhe" -> new SkillGuide("23 234 235", "037");
            case "yunsheng" -> new SkillGuide("23 243 253", "126");
            default -> throw new IllegalArgumentException("Unknown hero");
        };
    }

    /** Keep existing twenty-point skill orders and branch masks independent from purchases. */
    private static String routes(String role) {
        return switch (role) {
            case "cendu" -> "QWERQQWRQEWRQEEEEEWW EQWREEQRQEQREEEQWWWW WEQRWEWREWEREEEWQQQQ";
            case "chixiao" -> "QEWRQQEREWQRQEEEEWWW QWERQQQREWEREEEEQWWW WQERWWERQEEREEEWWQQQ";
            case "fenjue" -> "QWERQQWRQEWRQEEEEEWW QEWRQQEREQEREEEQWWWW EWQREEQRWEEREEWWWQQQ";
            case "hanze" -> "QWERQQWREQERQEEEEWWW QEWRQQERQEEREEEQWWWW WEQRWWERQWEREEEEWQQQ";
            case "huzuo" -> "QWERQQWREWQRQEEEEEWW EQWREEQRQEQREEEQWWWW WQERWQWRQEWREEEEEWQQ";
            case "jie" -> "QWERQQERQWERQEEEEWWW QEWRQEERQEEREEQQWWWW EQWREEWRQWEREEEWWQQQ";
            case "keheng" -> "QWERQQERQWERQEEEEWWW QEWRQEERQEEREEQQWWWW WQERWQWRQEWREEEEEWQQ";
            case "lingyuan" -> "QEWRQQEREQERQEEEWWWW WQERWQERQEEREEEQQWWW EQWREEQRQEEREEWWWWQQ";
            case "luoxia" -> "QWERQQWRQEERQEEEEWWW EQWREEQRQQEREEEQWWWW WQERWQERQEWREEEEWWQQ";
            case "qingluo" -> "QEWRQQEREQERQEEEWWWW EQWREQEREQQREEEQWWWW WQERWQWREQEREEEEWWQQ";
            case "qinuo" -> "QWERQQWRQWERQEEEEEWW WQERWQQRWEQREEEEEQWW EWQREEWRQEEREEWWWQQQ";
            case "rivet" -> "WQERWQWRQEERQQEEEEWW QWERQQWRQEWREEEEEQWW WEQRWEERWQEREEEWWQQQ";
            case "shuo" -> "QEWRQQEREQERQEEEWWWW WQERWQWRQEEREEEEQQWW EQWREEQRQEEREEWWWWQQ";
            case "sulan" -> "WQERWWQRWEQRQQEEEEEW WQERWQQRWQEREEEEEQWW EQWREEWRQWEREEEWWQQQ";
            case "tianxing" -> "WQERWWQRWQERQQEEEEEW WEQRWEWRQEEREEEQQQWW QEWRQQEREQEREEEWWWWQ";
            case "xuanchen" -> "QWERQQWRQEERQEEEEWWW EQWREEQRQEQREEEQWWWW WEQRWEERWQEREEEWWQQQ";
            case "yike" -> "QWERQQWRQEQREEEEEWWW QEWRQQEREQEREEEQWWWW WQERWWQRQEEREEEEWWQQ";
            case "yingxiao" -> "QWERQQWRQEERQEEEEWWW EQWREEQRQEQREEEQWWWW WQERWQERQEEREEEWWWQQ";
            case "yinzhe" -> "QWERQQWRQEWRQEEEEEWW WQERWQWRQEEREEEEQQWW EQWREEQRQWEREEEWWWQQ";
            case "yunsheng" -> "QWERQQWREQERQEEEEWWW QEWRQEERQQEREEEQWWWW WEQRWEERQWEREEEWWQQQ";
            default -> throw new IllegalArgumentException(role);
        };
    }

    // Every recipe is an independently chosen attribute route. Digits are strength, wisdom,
    // attack speed, defense, skill cooldown, movement speed in that order (0 through 5).
    // Spaces mark complete four-rank blocks; repeated cycle digits are explicit late-game
    // weights, not hidden priorities. A 1v1 prefix may spend three full rank-four tracks
    // before continuing to the main rank-eight milestone when additional gold is available.
    private static Recipe recipe(int primary, int secondary, String purchases, String cycle, String choices) {
        return new Recipe(primary, secondary, purchases.replace(" ", ""), cycle, choices);
    }

    private static Recipe attributes(String role, int style, boolean duel) {
        if (style < 0 || style > 2) throw new IllegalArgumentException("Unknown style " + style);
        return switch (role) {
            case "cendu" -> switch (style) {
                case 0 -> duel ? recipe(3, 0, "3333 0000 2222 3333 4444 0000 5", "302", "10101")
                        : recipe(3, 0, "3333 0000 3333 2222 4444 0000 55", "3023", "10101");
                case 1 -> duel ? recipe(0, 3, "0000 3333 2222 0000 4444 1111 3333 5", "032", "10101")
                        : recipe(0, 3, "0000 3333 0000 2222 1111 3333 4444 55", "0321", "10101");
                case 2 -> duel ? recipe(4, 0, "4444 0000 3333 4444 0000 2222 1111 5", "403", "10101")
                        : recipe(4, 0, "4444 0000 4444 3333 0000 2222 1111 55", "403", "10102");
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
            case "chixiao" -> switch (style) {
                case 0 -> duel ? recipe(3, 0, "3333 0000 4444 3333 2222 0000 5", "304", "10101")
                        : recipe(3, 0, "3333 0000 3333 4444 0000 2222 55", "3043", "10101");
                case 1 -> duel ? recipe(0, 3, "0000 3333 2222 0000 4444 3333 5", "023", "10101")
                        : recipe(0, 3, "0000 3333 0000 2222 4444 3333 55", "0230", "10101");
                case 2 -> duel ? recipe(4, 0, "4444 0000 3333 4444 0000 2222 5", "403", "10101")
                        : recipe(4, 0, "4444 0000 4444 3333 0000 2222 55", "4030", "10102");
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
            case "fenjue" -> switch (style) {
                case 0 -> duel ? recipe(3, 0, "3333 0000 3333 0000 4444 5", "403", "10001")
                        : recipe(3, 0, "3333 0000 3333 4444 0000 5", "403", "10001");
                case 1 -> recipe(0, 3, "0000 3333 0000 2222 3333 4444 5", "4203", "10101");
                case 2 -> duel ? recipe(4, 0, "4444 0000 3333 4444 2222 5", "3024", "10101")
                        : recipe(4, 0, "4444 0000 4444 3333 2222 5", "3024", "10101");
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
            case "hanze" -> switch (style) {
                case 0 -> duel ? recipe(3, 1, "3333 1111 4444 5 3333", "31314", "01001")
                        : recipe(3, 1, "3333 1111 3333 4444 5", "31314", "01001");
                case 1 -> duel ? recipe(1, 3, "1111 3333 4444 5 1111", "11314", "01001")
                        : recipe(1, 3, "1111 3333 1111 4444 55", "11314", "01002");
                case 2 -> duel ? recipe(4, 1, "4444 1111 3333 5 4444 1111", "41413", "01002")
                        : recipe(4, 1, "4444 1111 4444 3333 1111 55", "41413", "01002");
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
            case "huzuo" -> switch (style) {
                case 0 -> duel ? recipe(0, 3, "0000 3333 2222 5 0000 4444 3333", "0034", "10101")
                        : recipe(0, 3, "0000 3333 0000 2222 4444 3333 55", "0034", "10101");
                case 1 -> duel ? recipe(0, 4, "0000 4444 3333 5 0000 2222 4444", "0043", "10101")
                        : recipe(0, 4, "0000 4444 0000 2222 3333 55 4444", "0043", "10101");
                case 2 -> duel ? recipe(3, 0, "3333 0000 2222 5 3333 4444 0000", "3304", "10201")
                        : recipe(3, 0, "3333 0000 3333 2222 4444 55 0000", "3304", "10201");
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
            case "jie" -> switch (style) {
                case 0 -> duel ? recipe(0, 3, "0000 3333 4444 5 0000 3333 2222", "0043", "10101")
                        : recipe(0, 3, "0000 3333 0000 4444 3333 2222 55", "0043", "10101");
                case 1 -> duel ? recipe(0, 4, "0000 4444 3333 5 0000 2222 3333", "0034", "10101")
                        : recipe(0, 4, "0000 4444 0000 3333 2222 55 3333", "0034", "10101");
                case 2 -> duel ? recipe(0, 2, "0000 2222 3333 5 0000 4444 3333", "0034", "10201")
                        : recipe(0, 2, "0000 2222 0000 3333 55 4444 3333", "0034", "10201");
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
            case "keheng" -> switch (style) {
                case 0 -> duel ? recipe(1, 3, "1111 3333 4444 5 1111 2222", "11423", "01101")
                        : recipe(1, 3, "1111 3333 1111 4444 2222 55", "11423", "01101");
                case 1 -> duel ? recipe(4, 1, "4444 1111 3333 5 4444", "41314", "01001")
                        : recipe(4, 1, "4444 1111 4444 3333 55", "41314", "01001");
                case 2 -> duel ? recipe(3, 1, "3333 1111 4444 5 3333 1111", "31314", "01001")
                        : recipe(3, 1, "3333 1111 3333 1111 4444 55", "31314", "01001");
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
            case "lingyuan" -> switch (style) {
                case 0 -> duel ? recipe(1, 3, "1111 3333 1111 4444 5", "431", "01001")
                        : recipe(1, 3, "1111 3333 1111 4444 3333 5", "431", "01001");
                case 1 -> duel ? recipe(3, 1, "3333 1111 3333 2222 1111 5", "123", "01100")
                        : recipe(3, 1, "3333 1111 3333 2222 1111 4444 5", "1243", "01101");
                case 2 -> duel ? recipe(1, 4, "1111 4444 1111 3333 4444 5", "314", "01001")
                        : recipe(4, 1, "4444 1111 4444 3333 1111 5", "314", "01001");
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
            case "luoxia" -> switch (style) {
                case 0 -> duel ? recipe(0, 2, "0000 2222 3333 5 0000 4444 3333", "0034", "10201")
                        : recipe(0, 2, "0000 2222 0000 3333 4444 55 3333", "0034", "10201");
                case 1 -> duel ? recipe(2, 0, "2222 0000 3333 5 0000 4444 2222", "0034", "10101")
                        : recipe(2, 0, "2222 0000 0000 4444 3333 55 2222", "0034", "10101");
                case 2 -> duel ? recipe(0, 4, "0000 4444 3333 5 0000 2222 4444", "0043", "10201")
                        : recipe(0, 4, "0000 4444 0000 2222 3333 55 4444", "0043", "10201");
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
            case "qingluo" -> switch (style) {
                case 0 -> duel ? recipe(3, 1, "3333 1111 4444 3333 1111 2222 5", "314", "01101")
                        : recipe(3, 1, "3333 1111 3333 4444 1111 2222 55", "314", "02101");
                case 1 -> duel ? recipe(1, 3, "1111 3333 4444 1111 4444 2222 5", "134", "01101")
                        : recipe(1, 4, "1111 4444 1111 3333 4444 2222 55", "1413", "02102");
                case 2 -> duel ? recipe(4, 1, "4444 1111 3333 4444 1111 2222 5", "413", "01101")
                        : recipe(4, 1, "4444 1111 4444 3333 1111 2222 55", "4131", "02102");
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
            case "qinuo" -> switch (style) {
                case 0 -> duel ? recipe(0, 3, "0000 3333 2222 5 0000 4444 3333", "0034", "10201")
                        : recipe(0, 3, "0000 3333 0000 2222 4444 3333 55", "0034", "10201");
                case 1 -> duel ? recipe(0, 2, "2222 0000 3333 5 0000 4444 3333", "0034", "10101")
                        : recipe(0, 2, "2222 0000 0000 3333 4444 5 3333", "0034", "10101");
                case 2 -> duel ? recipe(0, 4, "0000 4444 3333 5 0000 2222 4444", "0043", "10101")
                        : recipe(0, 4, "0000 4444 0000 3333 2222 4444 5", "0043", "10101");
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
            case "rivet" -> switch (style) {
                case 0 -> duel ? recipe(3, 0, "3333 0000 1111 3333 4444 0000 5", "3014", "10001")
                        : recipe(3, 1, "3333 1111 3333 4444 0000 1111 55", "3143", "12001");
                case 1 -> duel ? recipe(0, 3, "0000 3333 4444 0000 2222 1111 3333 5", "043", "10101")
                        : recipe(0, 3, "0000 3333 0000 4444 1111 3333 2222 55", "043", "10101");
                case 2 -> duel ? recipe(4, 1, "4444 1111 3333 4444 0000 1111 5", "4130", "10001")
                        : recipe(4, 1, "4444 1111 4444 3333 1111 0000 55", "4130", "12002");
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
            case "shuo" -> switch (style) {
                case 0 -> duel ? recipe(0, 3, "0000 3333 0000 4444 5", "340", "10001")
                        : recipe(0, 3, "0000 3333 0000 4444 55", "340", "10001");
                case 1 -> duel ? recipe(3, 0, "3333 0000 3333 0000 4444 5", "403", "10001")
                        : recipe(3, 0, "3333 0000 3333 4444 0000 5", "403", "10001");
                case 2 -> duel ? recipe(4, 0, "4444 0000 3333 4444 5", "304", "10001")
                        : recipe(4, 0, "4444 0000 4444 3333 0000 55", "304", "10002");
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
            case "sulan" -> switch (style) {
                case 0 -> duel ? recipe(0, 3, "0000 3333 0000 2222 4444 5", "2340", "10101")
                        : recipe(0, 3, "0000 3333 0000 4444 2222 55", "2340", "10101");
                case 1 -> duel ? recipe(0, 2, "0000 2222 3333 0000 2222 4444 5", "304", "10101")
                        : recipe(2, 0, "2222 0000 2222 3333 0000 4444 5", "304", "10101");
                case 2 -> duel ? recipe(0, 4, "0000 4444 3333 0000 4444 5", "304", "10001")
                        : recipe(4, 0, "4444 0000 4444 3333 0000 55", "304", "10002");
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
            case "tianxing" -> switch (style) {
                case 0 -> duel ? recipe(1, 2, "1111 2222 3333 5 1111 4444 0000", "121340", "11101")
                        : recipe(1, 2, "1111 2222 1111 3333 4444 0000 55", "121340", "11102");
                case 1 -> duel ? recipe(4, 1, "4444 1111 3333 5 4444 0000", "41430", "11001")
                        : recipe(4, 1, "4444 1111 4444 3333 0000 5", "41430", "11001");
                case 2 -> duel ? recipe(3, 1, "3333 1111 4444 5 3333 0000", "31340", "11001")
                        : recipe(3, 1, "3333 1111 3333 4444 0000 55", "31340", "11001");
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
            case "xuanchen" -> switch (style) {
                case 0 -> duel ? recipe(1, 3, "1111 3333 4444 5 1111", "11314", "01001")
                        : recipe(1, 3, "1111 3333 1111 4444 55", "11314", "01001");
                case 1 -> duel ? recipe(4, 1, "4444 1111 3333 5 4444", "41413", "01001")
                        : recipe(4, 1, "4444 1111 4444 3333 5", "41413", "01001");
                case 2 -> duel ? recipe(1, 4, "1111 4444 3333 5 1111", "14143", "01001")
                        : recipe(1, 4, "1111 4444 1111 3333 55", "14143", "02001");
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
            case "yike" -> switch (style) {
                case 0 -> duel ? recipe(1, 4, "1111 4444 3333 5 1111", "11413", "01001")
                        : recipe(1, 4, "1111 4444 1111 3333 5", "11413", "01002");
                case 1 -> duel ? recipe(4, 1, "4444 1111 3333 5 4444", "41413", "01001")
                        : recipe(4, 1, "4444 1111 4444 3333 5", "41413", "01001");
                case 2 -> duel ? recipe(1, 3, "1111 3333 4444 5 1111", "13114", "01001")
                        : recipe(1, 3, "1111 3333 1111 4444 55", "13114", "01001");
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
            case "yingxiao" -> switch (style) {
                case 0 -> duel ? recipe(0, 3, "0000 3333 0000 4444 5", "430", "10001")
                        : recipe(0, 3, "0000 3333 0000 4444 55", "430", "10001");
                case 1 -> duel ? recipe(0, 4, "0000 4444 0000 3333 4444 5", "304", "10001")
                        : recipe(4, 0, "4444 0000 4444 0000 3333 5", "304", "10001");
                case 2 -> duel ? recipe(0, 2, "0000 2222 3333 0000 4444 5", "3420", "10201")
                        : recipe(0, 2, "0000 2222 0000 4444 3333 55", "3420", "10201");
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
            case "yinzhe" -> switch (style) {
                case 0 -> duel ? recipe(0, 2, "0000 2222 3333 5 0000 4444 3333", "0034", "10101")
                        : recipe(0, 2, "0000 2222 0000 3333 4444 3333 55", "0034", "10101");
                case 1 -> duel ? recipe(3, 0, "3333 0000 4444 5 3333 2222 0000", "3304", "10101")
                        : recipe(3, 0, "3333 0000 3333 4444 2222 55 0000", "3304", "10101");
                case 2 -> duel ? recipe(4, 3, "4444 3333 0000 5 4444 3333 2222", "4430", "10101")
                        : recipe(4, 3, "4444 3333 4444 0000 3333 2222 55", "4430", "10102");
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
            case "yunsheng" -> switch (style) {
                case 0 -> duel ? recipe(3, 1, "3333 1111 4444 3333 2222 1111 5", "314", "01101")
                        : recipe(3, 1, "3333 1111 3333 4444 2222 1111 55", "3124", "02101");
                case 1 -> duel ? recipe(1, 3, "1111 3333 4444 1111 2222 4444 5", "134", "01101")
                        : recipe(1, 4, "1111 4444 1111 3333 4444 2222 55", "1413", "02101");
                case 2 -> duel ? recipe(4, 1, "4444 1111 3333 4444 1111 2222 5", "413", "01101")
                        : recipe(4, 1, "4444 1111 4444 3333 1111 55 2222", "4134", "02101");
                default -> throw new IllegalArgumentException("Unknown style " + style);
            };
            default -> throw new IllegalArgumentException("Unknown hero");
        };
    }

    public static Plan plan(String role, int style, boolean duel) {
        var g = skillGuide(role);
        var attr = attributes(role, style, duel);
        var sequence = g.routes.split(" ")[style];
        int mask = g.branches.charAt(style) - '0';
        for (char c : sequence.toCharArray()) {
            if (c == '4' || c == '5') mask = (mask & 5) | ((c - '4') << 1);
            if (c == '6' || c == '7') mask = (mask & 3) | ((c - '6') << 2);
        }
        String column = routes(role).split(" ")[style];
        var order = new BuildOrder(column, attr.purchases, attr.cycle, attr.choices);
        return new Plan(mask, attr.primary, attr.secondary, order);
    }
}
