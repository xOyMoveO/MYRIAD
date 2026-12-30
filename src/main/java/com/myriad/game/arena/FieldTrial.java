package com.myriad.game.arena;

import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.player.PlayerDataProvider;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;

/** Experimental factors in an isolated, identified six-seat run. No option on a normal server. */
public final class FieldTrial {
    private static final boolean TEST = Boolean.getBoolean("myriad.combatTests")
            && Boolean.getBoolean("fabric-api.gametest") && System.getProperty("myriad.aiMapRun") != null;
    public static final boolean ROTATIONS = TEST && Boolean.getBoolean("myriad.trialRotations");
    public static final boolean ECONOMY = TEST && Boolean.getBoolean("myriad.trialEconomy");
    public static final String SPRING = "junction_spring", FORGE = "junction_forge";
    public static final int WAVE_TICKS = 920, BOUNTY_PERCENT = 90, SHARE_PERCENT = 55;
    public static final int CHARGE = 3, CAP = 5;
    public static final float CLEAR = 1.45f, PUSH = 1.60f, HEALTH = 1.25f;
    private static final Map<Faction,Integer> STOCK = new EnumMap<>(Faction.class);
    private static final Map<UUID,Long> ACTIVE = new HashMap<>();

    private FieldTrial() {}

    public static void reset() {
        STOCK.clear();
        ACTIVE.clear();
    }

    public static boolean publicCamp(String id) {
        return SPRING.equals(id) || FORGE.equals(id);
    }

    public static int normal(int payment, MonsterType type) {
        return ECONOMY && (type.isSmallMonster() || type.isMediumMonster())
                ? Math.round(payment * BOUNTY_PERCENT / 100f) : payment;
    }

    public static int amount(String point, MonsterType type) {
        if (FORGE.equals(point) || type == MonsterType.CHERRY_RIFT_CRAB) return 3;
        return type.isSmallMonster() ? 1 : 2;
    }

    public static boolean take(Faction side) {
        int n = STOCK.getOrDefault(side, 0);
        if (!ECONOMY || n < CHARGE) return false;
        STOCK.put(side, n - CHARGE);
        return true;
    }

    public static void contribute(ServerPlayer h) {
        if (ECONOMY && h != null && h.isAlive() && !h.isSpectator()) {
            ACTIVE.put(h.getUUID(), h.level().getGameTime());
        }
    }

    public static void collect(ServerPlayer killer, String id, MonsterType type) {
        if (!ECONOMY || id == null) return;
        contribute(killer);
        var side = GameManager.get().factionOf(killer);
        if (side == null) return;
        STOCK.put(side, Math.min(CAP, STOCK.getOrDefault(side, 0) + amount(id, type)));
        if (SPRING.equals(id)) {
            for (var ally : com.myriad.game.ai.AiMatchRuntime.aiPlayers()) {
                if (!ally.isAlive() || ally.isSpectator() || ally.distanceToSqr(killer) > 18 * 18
                        || GameManager.get().factionOf(ally) != side) continue;
                ally.heal(ally.getMaxHealth() * .24f);
            }
        }
    }

    public static ServerPlayer recipient(ServerPlayer finisher, long now) {
        if (!ECONOMY || finisher == null) return null;
        var match = GameManager.get();
        ServerPlayer best = null;
        for (var h : com.myriad.game.ai.AiMatchRuntime.aiPlayers()) {
            if (h == finisher || !h.isAlive() || h.isSpectator() || match.factionOf(h) != match.factionOf(finisher)
                    || now - ACTIVE.getOrDefault(h.getUUID(), now - 1000) > 30 * 20) continue;
            var d = PlayerDataProvider.get(h);
            if (best == null) {
                best = h;
                continue;
            }
            var other = PlayerDataProvider.get(best);
            if (d.getLevel() < other.getLevel() || d.getLevel() == other.getLevel()
                    && (d.getXp() < other.getXp() || d.getXp() == other.getXp()
                    && (d.getMatchGoldEarned() < other.getMatchGoldEarned()
                    || d.getMatchGoldEarned() == other.getMatchGoldEarned() && h.getUUID().compareTo(best.getUUID()) < 0))) best = h;
        }
        return best;
    }
}
