package com.myriad.game.duel;

import com.myriad.character.AttributeSpecializations;
import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.player.InitialLoadout;
import com.myriad.player.PlayerDataProvider;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * One immutable, fully repriced duel draft. No money or skills change on edit.
 * Branch bits 1/2/4 choose passive/E/R variant B. The four point counts are Q/W/E/R.
 */
public final class DuelBuild {
    public static final int LEVEL = 15;
    public static final int BUDGET = 6500;
    private static final List<String> ATTRS = FirstGroupGrowth.ATTRIBUTES;
    private static final List<String> ITEMS = TacticalSupplySystem.supplyIds();
    private static final int[] DEFAULT_SKILLS = {4, 3, 5, 3};
    private final CharacterType hero;
    private final int branches;
    private final int[] skills, attributes, specs, supplies;
    private final int spent;

    private DuelBuild(CharacterType hero, int branches, int[] skills, int[] attributes,
                      int[] specs, int[] supplies, int spent) {
        this.hero = hero;
        this.branches = branches;
        this.skills = skills;
        this.attributes = attributes;
        this.specs = specs;
        this.supplies = supplies;
        this.spent = spent;
    }

    public CharacterType hero() { return hero; }
    public int branches() { return branches; }
    public int rank(int slot) { return slot == -1 ? FirstGroupSkills.passiveRank(LEVEL) : skills[slot]; }
    public int attribute(int index) { return attributes[index]; }
    public int specialization(int index) { return index == specs.length ? 0 : specs[index]; }
    public int supply(int index) { return supplies[index]; }
    public int spent() { return spent; }
    public int remaining() { return BUDGET - spent; }
    public int pointsLeft() { return LEVEL - Arrays.stream(skills).sum(); }

    public AbilitySkill node(int slot) {
        int index = switch (slot) {
            case -1 -> branches & 1;
            case 0, 1 -> 2 + slot;
            case 2 -> 4 + ((branches >> 1) & 1);
            case 3 -> 6 + ((branches >> 2) & 1);
            default -> throw new IllegalArgumentException("Unknown duel skill slot");
        };
        return FirstGroupSkills.node(hero.getId(), index);
    }

    /** Both players and bots submit the entire plan. Never accept client prices or an arbitrary skill id. */
    public static DuelBuild of(CharacterType hero, int branches, int[] skills, int[] attributes,
                               int[] specs, int[] supplies) {
        if (hero == null || !FirstGroupSkills.active(hero.getId()) || branches < 0 || branches > 7
                || skills == null || skills.length != 4 || attributes == null || attributes.length != ATTRS.size()
                || specs == null || specs.length != 5 || supplies == null || supplies.length != ITEMS.size()) return null;
        skills = skills.clone();
        attributes = attributes.clone();
        specs = specs.clone();
        supplies = supplies.clone();
        for (int count : supplies) if (count < 0 || count > 2) return null;
        if (supplies[0] + supplies[1] > 2 || supplies[2] > 1 || supplies[3] + supplies[4] > 1) return null;
        int spent = 0;
        for (int i = 0; i < supplies.length; i++) spent += supplies[i] * TacticalSupplySystem.supplyPrice(ITEMS.get(i));
        for (int i = 0; i < attributes.length; i++) {
            String key = ATTRS.get(i);
            int points = attributes[i];
            int choice = i < specs.length ? specs[i] : 0;
            if (points < 0 || points > 10 || choice < 0 || choice > 2
                    || choice != 0 && points < AttributeSpecializations.UNLOCK_RANK) return null;
            for (int prior = 0; prior < points; prior++) {
                int selected = prior >= AttributeSpecializations.UNLOCK_RANK ? choice : 0;
                if (FirstGroupGrowth.purchaseError(hero, LEVEL, key, prior, BUDGET - spent, false, selected,
                        FirstGroupGrowth.OPENING_MOVEMENT_SPEED_GAIN) != null) return null;
                spent += (int) FirstGroupGrowth.price(key, prior);
            }
        }
        var draft = new DuelBuild(hero, branches, skills, attributes, specs, supplies, spent);
        return draft.validRanks() ? draft : null;
    }

    private boolean validRanks() {
        Map<String, Integer> ranks = new HashMap<>();
        int left = LEVEL;
        for (int slot = -1; slot < skills.length; slot++) {
            AbilitySkill n = node(slot);
            if (n == null || rank(slot) < 0 || rank(slot) > n.maxRank()) return false;
            for (int point = 1; point <= (slot == -1 ? 1 : rank(slot)); point++) {
                if (FirstGroupSkills.learnError(hero.getId(), ranks, left, LEVEL, n.getId()) != null) return false;
                ranks.put(n.getId(), slot == -1 ? rank(slot) : point);
                if (slot >= 0) left--;
            }
        }
        return true;
    }

    /** The fallback must also work on a dedicated server with no player's local journal. */
    public static DuelBuild recommended(CharacterType hero) {
        var p = com.myriad.character.HeroProgression.plan(hero.getId(), 0, true);
        int[] ranks = new int[4];
        for (int i = 0; i < LEVEL; i++)
            ranks[com.myriad.character.BuildOrder.SLOTS.indexOf(p.order().skills().charAt(i))]++;
        return planned(hero, p.branches(), ranks, p.primary(), p.secondary(), p.order(), 0);
    }

    public static DuelBuild planned(CharacterType hero, int branches, int[] skills, int primary, int secondary,
                                    com.myriad.character.BuildOrder order, int supply) {
        if (!order.valid() || supply < 0 || supply >= ITEMS.size()) return null;
        int[] items = new int[ITEMS.size()];
        items[supply] = 1;
        var result = of(hero, branches, skills, new int[6], new int[5], items);
        if (result == null) return null;
        // Reserve the existing duel belt first, then reprice the ordered purchases at the duel budget.
        for (int step = 0; step < BUDGET / 360; step++) {
            int index = order.attributeAt(step);
            if (index < 0) index = result.attribute(primary) < 4 ? primary :
                    result.attribute(secondary) < 4 ? secondary : primary;
            var next = result.edit("attr+" + index);
            if (next == result) break;
            result = next;
            if (index < 5 && result.attribute(index) == AttributeSpecializations.UNLOCK_RANK)
                result = result.edit("spec" + index + ":" + order.choice(index));
        }
        return result;
    }

    /** Materialize journal preferences without writing to the journal or purchasing anything. */
    public static DuelBuild preset(CharacterType hero, int branches, int[] skills, int primary, int secondary,
                                   int specialization, int supply) {
        if (primary < 0 || primary >= ATTRS.size() || secondary < 0 || secondary >= ATTRS.size()
                || primary == secondary || specialization < 0 || specialization > 2
                || supply < 0 || supply >= ITEMS.size()) return null;
        int[] items = new int[ITEMS.size()];
        items[supply] = 1;
        var result = of(hero, branches, skills, new int[6], new int[5], items);
        if (result == null) return null;
        // Aim for two specializations, then spend the rest in priority order, respecting permanent caps.
        for (int index : new int[]{primary, secondary}) {
            for (int i = 0; i < AttributeSpecializations.UNLOCK_RANK; i++) result = result.edit("attr+" + index);
            if (index == primary && specialization > 0) result = result.edit("spec" + index + ":" + specialization);
        }
        int third = primary != 4 && secondary != 4 ? 4 : primary != 3 && secondary != 3 ? 3 : 2;
        for (int index : new int[]{primary, secondary, third}) {
            while (true) {
                var previous = result;
                result = result.edit("attr+" + index);
                if (previous == result) break;
            }
        }
        return result;
    }

    /** Complete missing active ranks without changing branch choices or spending an intentional balance. */
    public DuelBuild completed() {
        if (pointsLeft() == 0) return this;
        var ranks = skills.clone();
        int left = pointsLeft();
        for (int pass = 0; pass < 2 && left > 0; pass++) {
            for (int i : new int[]{3, 0, 1, 2}) {
                int limit = pass == 0 ? DEFAULT_SKILLS[i] : node(i).maxRank();
                int add = Math.clamp(limit - ranks[i], 0, left);
                ranks[i] += add;
                left -= add;
            }
        }
        return of(hero, branches, ranks, attributes, specs, supplies);
    }

    /** Rejected actions keep the exact previous draft. Excluding a vision item before replacing it is atomic. */
    public DuelBuild edit(String action) {
        if (action == null || action.length() > 96) return this;
        if (action.equals("reset")) return recommended(hero);
        if (action.equals("clear")) return of(hero, branches, new int[4], new int[6], new int[5], new int[5]);
        if (action.startsWith("plan:")) {
            var plan = decode(action.substring(5));
            return plan != null && plan.hero == hero ? plan : this;
        }
        int bits = branches;
        int[] points = skills.clone(), buys = attributes.clone(), choices = specs.clone(), items = supplies.clone();
        if (action.matches("branch[0-2]")) {
            bits ^= 1 << (action.charAt(6) - '0');
        } else if (action.matches("spec[0-4]:[012]")) {
            choices[action.charAt(4) - '0'] = action.charAt(6) - '0';
        } else if (action.matches("(skill[+-][0-3]|attr[+-][0-5]|supply[+-][0-4])")) {
            int i = action.charAt(action.length() - 1) - '0';
            int change = action.charAt(action.length() - 2) == '+' ? 1 : -1;
            if (action.startsWith("skill")) points[i] += change;
            else if (action.startsWith("attr")) {
                buys[i] += change;
                if (i < choices.length) {
                    if (buys[i] < AttributeSpecializations.UNLOCK_RANK) choices[i] = 0;
                    else if (i != 3 && buys[i] == AttributeSpecializations.UNLOCK_RANK && change > 0) choices[i] = 1;
                }
            } else {
                if (change > 0 && (i == 3 || i == 4)) items[7 - i] = 0;
                items[i] += change;
            }
        } else return this;
        var updated = of(hero, bits, points, buys, choices, items);
        return updated == null ? this : updated;
    }

    /** Fixed-width, canonical ASCII. Ten movement points use 'a'. */
    public String encode() {
        StringBuilder out = new StringBuilder(hero.getId()).append(':').append(branches);
        for (int[] group : List.of(skills, attributes, specs, supplies))
            for (int value : group) out.append(Character.forDigit(value, 16));
        return out.toString();
    }

    public static DuelBuild decode(String value) {
        if (value == null || value.length() > 48) return null;
        int separator = value.indexOf(':');
        if (separator < 1 || value.length() - separator != 22) return null;
        var hero = CharacterType.byId(value.substring(0, separator));
        int at = separator + 1;
        int branches = value.charAt(at++) - '0';
        int[] skills = new int[4], attrs = new int[6], specs = new int[5], supplies = new int[5];
        for (int[] group : List.of(skills, attrs, specs, supplies)) {
            for (int i = 0; i < group.length; i++) group[i] = Character.digit(value.charAt(at++), 16);
        }
        var build = of(hero, branches, skills, attrs, specs, supplies);
        return build != null && build.encode().equals(value) ? build : null;
    }

    /** Called by the authoritative round transition, never by a shop packet or reconnect. */
    public void apply(ServerPlayer player) {
        var data = PlayerDataProvider.get(player);
        if (!hero.getId().equals(data.getCharacterId())) throw new IllegalArgumentException("Duel build role mismatch");
        DuelBuild plan = completed();
        TacticalSupplySystem.clearPlayer(player);
        data.setLevel(LEVEL);
        data.setXp(0);
        data.refundAllSkillPointsForTraining();
        for (int i = -1; i < skills.length; i++) {
            if (plan.rank(i) > 0) data.setSkillLevel(node(i).getId(), plan.rank(i));
        }
        data.setSkillPoints(0);
        for (int i = 0; i < ATTRS.size(); i++) {
            data.setFirstGroupAttribute(ATTRS.get(i), attribute(i));
            data.setSpecialization(ATTRS.get(i), specialization(i));
        }
        data.setGold(remaining());
        data.resetMatchGoldEarned(BUDGET);
        InitialLoadout.resetInitialInventory(player);
        CharacterActions.applyChosenCharacter(player, data);
        int slot = 1;
        for (int i = 0; i < supplies.length; i++) {
            if (supplies[i] == 0) continue;
            var offer = TacticalSupplySystem.offer(ITEMS.get(i));
            player.getInventory().setItem(slot++, new ItemStack(offer.item().get(), supplies[i]));
        }
        player.containerMenu.broadcastChanges();
        PlayerDataProvider.syncToClient(player);
    }
}
