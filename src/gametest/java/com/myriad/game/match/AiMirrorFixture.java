package com.myriad.game.match;

import com.myriad.character.CharacterType;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.MatchSeat;
import com.myriad.player.LevelSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.player.PlayerHealthSystem;
import com.myriad.registry.ModAttributes;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.entity.ai.attributes.Attributes;

/** Fixed-level macro comparison. Never installed in the mod jar.
 * Apply the same hero before spawn, then bank all earned gold and XP without
 * allowing income to change attributes or skill ranks during the window. */
public final class AiMirrorFixture {
    private static final boolean OPENING = Boolean.getBoolean("myriad.aiMirrorOpening");
    public static final int LEVEL = OPENING ? 1 : 8;
    static final int LIMIT = (OPENING ? 70 : 600) * 20;
    private static final Set<PlayerData> accounts = Collections.newSetFromMap(new IdentityHashMap<>());
    private static Set<UUID> roster = Set.of();
    private static CharacterType hero;
    private static int invader = -1;
    private static Map<String, Integer> skills;
    private static List<Double> stats;

    private AiMirrorFixture() {}

    static void begin(String map, String builds, List<MatchSeat.Spec> seats) {
        String role = System.getProperty("myriad.aiMirror");
        if (role == null) return;
        if (map == null || !"AAAAAA".equals(builds) || !Boolean.getBoolean("myriad.aiEconomy")
                || !Boolean.getBoolean("fabric-api.gametest")
                || !"myriad:ai_full_match".equals(System.getProperty("fabric-api.gametest.filter"))
                || seats.size() != 6 || seats.stream().anyMatch(s -> s.difficulty() != seats.getFirst().difficulty()
                    || !s.statAssist().isDefault()) || !AiHeroPool.containsId(role)
                || System.getProperty("myriad.aiRaider") != null || System.getProperty("myriad.aiMixedSeats") != null)
            throw new IllegalArgumentException("mirror requires an imported, equal six-AI trial");
        invader = Integer.getInteger("myriad.aiMirrorRaider", -1);
        if (invader < -1 || invader > 5 || OPENING && invader != -1) throw new IllegalArgumentException("invalid mirror seat");
        roster = seats.stream().map(MatchSeat.Spec::playerId).collect(java.util.stream.Collectors.toUnmodifiableSet());
        hero = CharacterType.byId(role);
    }

    public static void beforeSpawn() {
        if (active()) for (var id : roster) AiMatchRuntime.onSeatLocked(id, hero);
    }

    public static boolean fixed(PlayerData d) { return hero != null && accounts.contains(d); }
    static boolean active() { return hero != null; }
    static boolean raids(int index) { return active() && invader == index; }
    static String opponent() { return invader < 0 ? "" : hero.getId(); }

    static void tick(GameManager gm) {
        if (!active() || gm.getPhase() != GameManager.Phase.PICKING && gm.getPhase() != GameManager.Phase.PLAYING) return;
        var players = AiMatchRuntime.aiPlayers();
        if (players.size() != 6) return;
        for (var p : players) {
            PlayerData d = PlayerDataProvider.get(p);
            if (!roster.contains(p.getUUID()) || !hero.getId().equals(d.getCharacterId()))
                throw new IllegalStateException("mirror identity mismatch");
            if (accounts.add(d)) {
                if (gm.getPhase() != GameManager.Phase.PICKING) throw new IllegalStateException("late mirror initialization");
                d.setLevel(LEVEL);
                d.setXp(0);
                d.setSkillPoints(LEVEL);
                LevelSystem.applyLevelAttributes(p, LEVEL);
                PlayerHealthSystem.recalculate(p);
                p.setHealth(p.getMaxHealth());
                d.setMana((float) p.getAttributeValue(ModAttributes.MAX_MANA));
            }
            if (d.getLevel() != LEVEL || d.getGold() != 0) throw new IllegalStateException("mirror progression drift");
            if (gm.getPhase() == GameManager.Phase.PLAYING) {
                if (skills == null) skills = Map.copyOf(d.getSkillLevels());
                if (skills.isEmpty() || !skills.equals(d.getSkillLevels()))
                    throw new IllegalStateException("mirror skill ranks differ");
                if (gm.getMatchElapsedTicks(p.level().getGameTime()) <= 2) {
                    var current = List.of((double) p.getMaxHealth(), p.getAttributeValue(Attributes.MOVEMENT_SPEED),
                            p.getAttributeValue(Attributes.ATTACK_DAMAGE), p.getAttributeValue(Attributes.ATTACK_SPEED),
                            p.getAttributeValue(ModAttributes.MAX_MANA), p.getAttributeValue(ModAttributes.PHYSICAL_ATTACK),
                            p.getAttributeValue(ModAttributes.SPELL_POWER), p.getAttributeValue(ModAttributes.ATTACK_SPEED),
                            p.getAttributeValue(ModAttributes.PHYSICAL_DEFENSE), p.getAttributeValue(ModAttributes.MAGIC_RESISTANCE));
                    if (stats == null) stats = current;
                    if (!stats.equals(current)) throw new IllegalStateException("mirror opening stats differ");
                }
            }
        }
    }

    static void verify() {
        if (accounts.size() != 6 || skills == null || stats == null)
            throw new IllegalStateException("incomplete mirror");
        com.myriad.Myriad.LOGGER.info("[ai-mirror] role={} level={} raider={} attributes={} skills={}",
                hero.getId(), LEVEL, invader, stats, skills);
    }

    static void clear() {
        accounts.clear();
        roster = Set.of();
        hero = null;
        skills = null;
        stats = null;
        invader = -1;
    }
}
