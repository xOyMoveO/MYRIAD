package com.myriad.character;

import java.util.List;

/** Compact local plan. Skill letters refer to the plan's locked branch, never an arbitrary action. */
public record BuildOrder(String skills, String purchases, String cycle, String choices) {
    public static final List<String> ATTRIBUTES = FirstGroupGrowth.ATTRIBUTES;
    public static final String SLOTS = "QWER";

    public boolean valid() {
        if (skills == null || !skills.matches("[QWER]{20}") || purchases == null
                || !purchases.matches("[0-5]{0,64}") || cycle == null || !cycle.matches("[0-5]{0,24}")
                || choices == null || !choices.matches("[0-2]{5}")) return false;
        int[] ranks = new int[4];
        for (int i = 0; i < skills.length(); i++) {
            int slot = SLOTS.indexOf(skills.charAt(i));
            if (++ranks[slot] > (slot == 2 ? 7 : slot == 3 ? 3 : 5)
                    || slot == 3 && i + 1 < ranks[slot] * 4) return false;
        }
        return true;
    }

    public int choice(int attribute) {
        return attribute == 5 ? 0 : choices.charAt(attribute) - '0';
    }

    public BuildOrder withChoice(int attribute, int choice) {
        if (attribute == 5) return this;
        return new BuildOrder(skills, purchases, cycle,
                choices.substring(0, attribute) + choice + choices.substring(attribute + 1));
    }

    public int attributeAt(int point) {
        return point < purchases.length() ? purchases.charAt(point) - '0'
                : cycle.isEmpty() ? -1 : cycle.charAt((point - purchases.length()) % cycle.length()) - '0';
    }
}
