package com.myriad.game.arena;

import com.myriad.game.GameManager;
import com.myriad.game.GlobalBalance;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import net.minecraft.server.level.ServerPlayer;

/** Bounded economy and objective scaling. Values are shared by runtime and regression tests. */
public final class MatchBalance {
    public static final double FARM_GOLD_GAP_WEIGHT = .9;
    public static final double FARM_LEVEL_GAP_WEIGHT = .15;
    public static final double FARM_CATCH_UP_CAP = .45;
    public static final int FARM_GOLD_INCOME_FLOOR = 500;
    public static final double PASSIVE_GOLD_CATCH_UP_WEIGHT = 0.0;
    public static final int ASSIST_GOLD_POOL = 151;
    public static final int ASSIST_XP_POOL = 121;

    private MatchBalance() { }
    public static long elapsed(ServerPlayer p) {
        var m=GameManager.get(); return m==null?0:Math.max(0,m.getMatchElapsedTicks(p.level().getGameTime()));
    }
    public static double towerScale(long ticks, int consecutive) {
        return (1+Math.min(1,Math.max(0,ticks)/24000.0))*(1+.30*Math.min(4,Math.max(0,consecutive)));
    }
    /** 前 3 分钟防御塔承伤 75%，随后平滑衰减保护，并在 8 分钟恢复为正常承伤。 */
    public static double towerDamageTakenScale(long ticks) {
        long safeTicks = Math.max(0, ticks);
        if (safeTicks <= 3600) return .75;
        double progress = Math.min(1.0, (safeTicks - 3600) / 6000.0);
        return .75 + .25 * progress;
    }
    public static double deathScale(int deathsWithoutKill) {
        return Math.max(.3,1-.15*Math.max(0,deathsWithoutKill-1));
    }
    public static double underdogScale(int levelGap) {
        return levelGap<2?1:1+Math.min(1.0,.25*(levelGap-1));
    }
    public static int killReward(boolean xp, long elapsed, int streak, int priorDeaths, int levelGap) {
        long safeElapsed = Math.max(0, elapsed);
        double base = xp ? 100 + 140 * Math.min(1.0, safeElapsed / 14400.0) : 120 + 60 * Math.min(1.0, safeElapsed / 12000.0);
        double bounty = Math.min(5, Math.max(0, streak)) * (xp ? 30 : 45);
        return (int) Math.round((base + bounty) * deathScale(priorDeaths) * underdogScale(levelGap));
    }
    public static int pigGold(long ticks) { return 160+(int)(240*Math.min(1,Math.max(0,ticks)/9600.0)); }
    public static boolean isUnderdog(int ownLevel,int enemyLevel) { return enemyLevel-ownLevel>=2; }
    public static int farmReward(ServerPlayer player, int base, boolean xp) {
        return farmReward(player, base, xp, 1.0);
    }

    public static int passiveGoldReward(ServerPlayer player) {
        int base = GameManager.combatTempo().supply().wage(GameManager.PASSIVE_GOLD_BASE);
        return GlobalBalance.goldIncome(farmReward(player, base,
                false, PASSIVE_GOLD_CATCH_UP_WEIGHT));
    }

    private static int farmReward(ServerPlayer player, int base, boolean xp, double catchUpWeight) {
        if (catchUpWeight == 0) return base;
        var match = GameManager.get();
        if (!ModState.isActiveFor(player) || match == null || match.getPhase() != GameManager.Phase.PLAYING
                || TrainingMode.isEnabled(player)) return base;
        double bonus = match.farmBonus(player, xp);
        return (int) Math.round(base * (1 + bonus * catchUpWeight));
    }

    public static double goldCatchUp(double ownIncome, double enemyIncome) {
        return Math.min(FARM_CATCH_UP_CAP, Math.max(0,
                (enemyIncome - ownIncome) / Math.max(FARM_GOLD_INCOME_FLOOR, enemyIncome)) * FARM_GOLD_GAP_WEIGHT);
    }

    public static double xpCatchUp(int ownLevel, double enemyLevel) {
        return Math.min(FARM_CATCH_UP_CAP, Math.max(0, enemyLevel - ownLevel) * FARM_LEVEL_GAP_WEIGHT);
    }

    public static int assistShare(int pool, int count, int index) {
        return pool / count + (index < pool % count ? 1 : 0);
    }
}
