package com.myriad.game.ai;

import com.myriad.game.GameManager;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.tactics.AiMacroPlanner;
import com.myriad.game.arena.MonsterType;
import com.myriad.player.LevelSystem;
import com.myriad.player.PlayerData;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

/** Optional isolated full-match audit. No observer, planner or combat code reads these results. */
public final class JungleLedger {
    private static JungleLedger active;
    private final String opponent;
    private final List<Life> lives = new ArrayList<>();
    private final List<Sample> samples = new ArrayList<>();
    private final List<Hit> hits = new ArrayList<>();
    private final Map<Integer, Map<String, Integer>> choices = new LinkedHashMap<>();
    private final transient Map<String, Long> last = new HashMap<>();

    private record Life(long tick, String point, String type, int x, int z) {}
    private record Hit(long tick, int actor, String point, int victim) {}
    private record Sample(long tick, int seat, boolean alive, int x, int z, int health, int level, int xp, int gold,
                          int visible, String reason, String job, String site, int focus, int goalX, int goalZ) {}

    private JungleLedger(String hero) { opponent = hero; }
    public static void start(String hero) { active = new JungleLedger(hero); }
    public static void stop() { active = null; }
    static JungleLedger export() { return active; }

    public static void spawn(String point, MonsterType type, BlockPos marker, long now) {
        if (active == null || point == null || !type.isSmallMonster() && !type.isMediumMonster()) return;
        active.lives.add(new Life(GameManager.get().getMatchElapsedTicks(now), point, type.getId(),
                marker.getX(), marker.getZ()));
    }

    private static int index(UUID id) {
        MatchSeat seat = id == null ? null : AiMatchRuntime.seat(id);
        return seat == null ? -1 : seat.seatIndex();
    }

    public static void count(UUID id, String why) {
        if (active != null) active.choices.computeIfAbsent(index(id), k -> new LinkedHashMap<>()).merge(why, 1, Integer::sum);
    }

    static void strike(ServerPlayer source, UUID victim, String point) {
        if (active == null) return;
        int seat = index(source.getUUID()), other = index(victim);
        if (seat < 0 || other < 0 && point == null) return;
        long now = GameManager.get().getMatchElapsedTicks(source.level().getGameTime());
        // Keep the first actual hit per attacker and target in each one-second bin.
        String key = seat + "/" + (point == null ? "#" + other : point);
        Long bin = active.last.put(key, now / 20);
        if (bin != null && bin == now / 20) return;
        active.hits.add(new Hit(now, seat, point, other));
    }

    static void sample(AiHeroPlayer actor, boolean alive, PlayerData data, long tick) {
        if (active == null || data == null || tick % 20 != 0) return;
        if (!(AiMatchRuntime.controller(actor.getUUID()) instanceof AiTacticalBrain brain)
                || !(brain.macroAdvisor() instanceof AiMacroPlanner plan)) return;
        var obs = brain.reactionBuffer().latestAvailable();
        int seen = 0, xp = data.getXp();
        for (int i = 1; i < data.getLevel(); ++i) xp += LevelSystem.xpToNext(i);
        if (alive && obs != null) for (var e : obs.enemyCues()) {
            int n = index(e.id());
            if (n >= 0 && e.alive() && e.visibleToTeam()) seen |= 1 << n;
        }
        var goal = plan.lastPlan().goal();
        active.samples.add(new Sample(tick, index(actor.getUUID()), alive, actor.getBlockX(), actor.getBlockZ(),
                Math.round(actor.getHealth() * 100 / Math.max(1f, actor.getMaxHealth())), data.getLevel(), xp,
                data.getMatchGoldEarned(), seen, plan.lastPlan().reason(), plan.assignedJob(),
                plan.assignedSite(), index(plan.teamPlan().focusEnemyId()),
                goal == null ? 9999 : (int) Math.floor(goal.x), goal == null ? 9999 : (int) Math.floor(goal.z)));
    }
}
