package com.myriad.game.match;

import com.myriad.character.AttributeSpecializations;
import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.game.BaseRules;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.duel.DuelBuild;
import com.myriad.game.duel.Duels;
import com.myriad.player.LevelSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import net.minecraft.server.level.ServerPlayer;

/** T04 and the economy part of T05. Use an isolated arena fixture seat for applied(). */
public final class DuelBuildChecks {
    private DuelBuildChecks() {}

    private static void check(boolean condition, String name) {
        if (!condition) throw new AssertionError("duel build: " + name);
    }

    private static DuelBuild example(CharacterType hero) {
        return DuelBuild.of(hero, 5, new int[]{5, 0, 7, 3}, new int[]{6, 0, 0, 4, 2, 0},
                new int[]{2, 0, 0, 1, 0}, new int[]{1, 0, 1, 0, 0});
    }

    public static void run() {
        for (var hero : CharacterType.playableValues()) {
            var recommended = DuelBuild.recommended(hero);
            check(recommended != null && recommended.hero() == hero && recommended.pointsLeft() == 0
                    && recommended.remaining() >= 0, "legal default " + hero);
            for (int mask = 0; mask < 8; mask++) {
                var build = DuelBuild.of(hero, mask, new int[]{4, 3, 5, 3}, new int[6], new int[5], new int[5]);
                check(build != null && build.rank(-1) == 5 && build.node(-1).index() == (mask & 1)
                        && build.node(2).index() == 4 + ((mask >> 1) & 1)
                        && build.node(3).index() == 6 + ((mask >> 2) & 1), "branches " + hero + "/" + mask);
                var roundTrip = DuelBuild.decode(build.encode());
                check(roundTrip != null && roundTrip.encode().equals(build.encode()), "canonical round trip");
                var edited = build.edit("skill-0").edit("skill+2").edit("branch1");
                check(edited.rank(0) == 3 && edited.rank(2) == 6 && edited.branches() == (mask ^ 2)
                        && build.rank(2) == 5 && edited.pointsLeft() == 0, "free respec, no mutation");
                check(edited.edit("skill+1") == edited && edited.edit("clear").completed().pointsLeft() == 0,
                        "15 points and timeout completion");
            }
        }
        var sample = example(CharacterType.RIVET);
        check(sample != null && sample.spent() == 6457 && sample.remaining() == 43
                && sample.rank(1) == 0 && sample.node(1).baseAvailable(), "free W, five passive ranks and 6457 gold");
        check(sample.edit("supply+4") == sample && sample.edit("attr+4") == sample,
                "over-budget requests preserve the complete draft");
        var repeated = sample.edit("plan:" + sample.encode()).edit("plan:" + sample.encode());
        check(repeated.remaining() == 43 && repeated.encode().equals(sample.encode()), "duplicate plan does not stack");
        check(sample.edit("plan:" + example(CharacterType.FENJUE).encode()) == sample, "reject mismatched hero");
        check(DuelBuild.decode(sample.encode() + "0") == null && DuelBuild.decode(null) == null
                && DuelBuild.decode("rivet:" + "0".repeat(20) + "-") == null
                && DuelBuild.decode("rivet:" + "0".repeat(500)) == null
                && sample.edit("attr+6") == sample && sample.edit("skill+9") == sample, "invalid input");
        var empty = sample.edit("clear");
        check(empty.spent() == 0 && empty.remaining() == 6500 && empty.edit("spec0:1") == empty,
                "no specializations under four points");
        var str = empty;
        for (int i = 0; i < 8; i++) str = str.edit("attr+0");
        str = str.edit("spec0:2");
        check(str.spent() == 5936 && str.specialization(0) == 2
                && AttributeSpecializations.Option.PURSUIT.value(str.attribute(0), str.specialization(0))
                == AttributeSpecializations.Option.PURSUIT.improved, "tier eight upgrade");
        for (int i = 0; i < 5; i++) str = str.edit("attr-0");
        check(str.spent() == 1310 && str.specialization(0) == 0, "refund reprices and drops specialization");
        var sprint = empty;
        for (int i = 0; i < 10; i++) sprint = sprint.edit("attr+5");
        check(sprint.spent() == 6000 && DuelBuild.decode(sprint.encode()).attribute(5) == 10, "fixed movement price");
        var belt = empty.edit("supply+0").edit("supply+1").edit("supply+2").edit("supply+3");
        check(belt.edit("supply+1") == belt && belt.edit("supply+2") == belt && belt.edit("supply+3") == belt,
                "combined potion and item caps");
        var charm = belt.edit("supply+4");
        check(charm.spent() == 520 && charm.supply(3) == 0 && charm.supply(4) == 1, "single vision slot");
        int[] ranks = {4, 3, 5, 3};
        for (int[] bad : new int[][]{{2, 1, 0, 0, 0}, {1, 0, 0, 1, 1}, {0, 0, 2, 0, 0}, {-1, 0, 0, 0, 0}}) {
            check(DuelBuild.of(sample.hero(), 0, ranks, new int[6], new int[5], bad) == null, "invalid belt");
        }
        check(DuelBuild.of(sample.hero(), 0, new int[]{0, 0, 0, 4}, new int[6], new int[5], new int[5]) == null,
                "ultimate cap");
        var untouched = DuelBuild.of(sample.hero(), 0, ranks, new int[6], new int[5], new int[5]);
        ranks[0] = Integer.MAX_VALUE;
        check(untouched.rank(0) == 4 && DuelBuild.of(sample.hero(), 0, ranks, new int[6], new int[5], new int[5]) == null,
                "defensive copy and overflow guard");
    }

    public static void applied(ServerPlayer player) {
        var data = PlayerDataProvider.get(player);
        var hero = CharacterType.byId(data.getCharacterId());
        if (hero == null) {
            hero = CharacterType.RIVET;
            data.setCharacterId(hero.getId());
        }
        var sample = example(hero);
        sample.apply(player);
        sample.apply(player);
        check(data.getGold() == 43 && data.getMatchGoldEarned() == 6500 && data.getLevel() == 15
                && data.getSkillPoints() == 0 && data.spentSkillPoints() == 15 && data.skillLevel(sample.node(-1).getId()) == 5,
                "exact wallet, level and ranks");
        check(player.getInventory().getItem(1).is(ModItems.BLOOD_PILL.get())
                && player.getInventory().getItem(1).getCount() == 1
                && player.getInventory().getItem(2).is(ModItems.SPIRIT_SNARE.get())
                && player.getInventory().getItem(3).isEmpty(), "no duplicate supplies");
        if (Duels.participant(player.getUUID())) {
            var blank = sample.edit("clear").completed();
            blank.apply(player);
            check(!BaseRules.canBuyAttributes(player) && !BaseRules.canBuySupplies(player)
                    && !FirstGroupGrowth.buy(player, data, "strength")
                    && !TacticalSupplySystem.buy(player, "blood_pill"), "no combat purchases");
            check(PlayerDataProvider.grantMatchGold(player, data, 500) == 0, "no income");
            LevelSystem.addXp(player, data, 10000);
            data.setSkillPoints(1);
            CharacterActions.upgradeSkill(player, blank.node(0).getId());
            check(data.getXp() == 0 && data.getLevel() == 15 && data.getGold() == 6500
                    && data.skillLevel(blank.node(0).getId()) == blank.rank(0)
                    && player.getInventory().getItem(1).isEmpty(), "locked progress and clean replacement");
            sample.apply(player);
        }
    }
}
