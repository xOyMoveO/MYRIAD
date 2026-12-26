package com.myriad.game.ai;

import com.myriad.character.CharacterType;
import com.myriad.game.Faction;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Fair, deadlock-free AI draft selector for Cherry Front 3v3.
 *
 * <p>Information boundary: strictly consumes globally locked heroes, same-faction active team
 * highlights (队内亮选), and other AI seats' singleplayer pins. Never reads any player's private
 * preselection or enemy team highlights.
 */
public final class AiDraftSelector {
    /** Natural AI lock delay: 1.5s to 3.0s (30-60 ticks). */
    public static final int MIN_PICK_DELAY_TICKS = 30;
    public static final int MAX_PICK_DELAY_TICKS = 60;

    public record Decision(CharacterType chosen, boolean substituted, CharacterType substitutedFrom) {}

    private AiDraftSelector() {}

    public static int pickDelayTicks(UUID matchId, int seatIndex) {
        long seed = (matchId == null ? 0L : matchId.getMostSignificantBits() ^ matchId.getLeastSignificantBits())
                ^ (seatIndex * 0x9E3779B97F4A7C15L);
        Random r = new Random(seed);
        return MIN_PICK_DELAY_TICKS + r.nextInt(MAX_PICK_DELAY_TICKS - MIN_PICK_DELAY_TICKS + 1);
    }

    /**
     * Selects a legal hero for {@code seat} from {@link AiHeroPool#POOL} (or fallback to any
     * available hero only if the entire 6-hero pool were somehow locked).
     *
     * @param seat the AI seat currently picking
     * @param allSeats all 6 seats of the current match
     * @param lockedRoles globally locked character IDs
     * @param allyShownPicks active team-only highlights for {@code seat.faction()} ONLY (never private preselects!)
     * @param lockedBySeat map of seat UUID -> locked character ID (public locks only)
     * @param rng seeded randomness for natural composition variety
     */
    public static Decision choose(
            MatchSeat seat,
            List<MatchSeat> allSeats,
            Set<String> lockedRoles,
            Map<UUID, String> allyShownPicks,
            Map<UUID, String> lockedBySeat,
            Random rng) {
        Set<CharacterType> lockedSet = EnumSet.noneOf(CharacterType.class);
        if (lockedRoles != null) {
            for (String id : lockedRoles) {
                CharacterType t = CharacterType.byId(id);
                if (t != null) lockedSet.add(t);
            }
        }
        Set<CharacterType> allyHighlightSet = EnumSet.noneOf(CharacterType.class);
        if (allyShownPicks != null) {
            for (var entry : allyShownPicks.entrySet()) {
                if (entry.getKey().equals(seat.playerId())) continue;
                CharacterType t = CharacterType.byId(entry.getValue());
                if (t != null && !lockedSet.contains(t)) {
                    allyHighlightSet.add(t);
                }
            }
        }

        // A legal solo assignment overrides all composition preferences.
        CharacterType pinned = seat.hasPinnedCharacter() ? CharacterType.byId(seat.pinnedCharacterId()) : null;
        if (AiHeroPool.contains(pinned) && !lockedSet.contains(pinned) && !allyHighlightSet.contains(pinned)) {
            return new Decision(pinned, false, null);
        }

        // 2. Build legal candidates from the 6-hero pool avoiding locked roles & ally active highlights.
        List<CharacterType> candidates = new ArrayList<>();
        for (CharacterType hero : AiHeroPool.POOL) {
            if (!lockedSet.contains(hero) && !allyHighlightSet.contains(hero)) {
                candidates.add(hero);
            }
        }
        // Deadlock safety: if ally highlights somehow covered all remaining pool heroes, fall back to unlocked pool.
        if (candidates.isEmpty()) {
            for (CharacterType hero : AiHeroPool.POOL) {
                if (!lockedSet.contains(hero)) candidates.add(hero);
            }
        }
        if (candidates.isEmpty()) {
            for (CharacterType hero : CharacterType.playableValues()) {
                if (!lockedSet.contains(hero)) return new Decision(hero, false, null);
            }
            return new Decision(AiHeroPool.POOL.getFirst(), false, null);
        }

        // Softly reserve other unpicked AI seats' solo pinned heroes when alternatives exist.
        Set<CharacterType> reservedForOtherPins = EnumSet.noneOf(CharacterType.class);
        if (allSeats != null) {
            for (MatchSeat other : allSeats) {
                if (other.playerId().equals(seat.playerId()) || !other.hasPinnedCharacter()) continue;
                if (lockedBySeat != null && lockedBySeat.containsKey(other.playerId())) continue;
                CharacterType p = CharacterType.byId(other.pinnedCharacterId());
                if (p != null) reservedForOtherPins.add(p);
            }
        }
        List<CharacterType> unreserved = candidates.stream()
                .filter(c -> !reservedForOtherPins.contains(c))
                .toList();
        List<CharacterType> poolToScore = unreserved.isEmpty() ? candidates : unreserved;
        if (AiHeroPool.contains(pinned)) {
            // A forced substitution must not take the next seat's requested hero
            // and trigger further substitutions down the draft order.
            Set<CharacterType> excluded = EnumSet.allOf(CharacterType.class);
            excluded.removeAll(poolToScore);
            var replacement = AiHeroPool.orderedSubstitutes(pinned, excluded).getFirst();
            return new Decision(replacement, true, pinned);
        }

        // Count distinct allied intentions once. Opponent composition comes only from public locks.
        Set<CharacterType> allyComp = EnumSet.noneOf(CharacterType.class);
        List<CharacterType> enemyLocked = new ArrayList<>();
        Faction myFaction = seat.faction();
        if (allSeats != null) {
            for (MatchSeat other : allSeats) {
                if (other.playerId().equals(seat.playerId())) continue;
                String lockedId = lockedBySeat == null ? "" : lockedBySeat.getOrDefault(other.playerId(), "");
                CharacterType lockedHero = CharacterType.byId(lockedId);
                if (other.faction() == myFaction) {
                    if (lockedHero != null) {
                        allyComp.add(lockedHero);
                    } else {
                        CharacterType shown = allyShownPicks == null ? null : CharacterType.byId(allyShownPicks.get(other.playerId()));
                        if (shown != null && allyHighlightSet.contains(shown)) allyComp.add(shown);
                        CharacterType allyPin = CharacterType.byId(other.pinnedCharacterId());
                        if (reservedForOtherPins.contains(allyPin) && !lockedSet.contains(allyPin)
                                && !allyHighlightSet.contains(allyPin)) allyComp.add(allyPin);
                    }
                } else if (lockedHero != null) {
                    enemyLocked.add(lockedHero);
                }
            }
        }

        boolean hasFrontline = allyComp.stream().anyMatch(h -> AiHeroPool.roleOf(h).isFrontline());
        boolean hasRanged = allyComp.stream().anyMatch(h -> AiHeroPool.roleOf(h).isRanged());
        boolean hasCarry = allyComp.stream().anyMatch(h -> AiHeroPool.roleOf(h).isDamageCarry());
        boolean hasSupport = allyComp.stream().anyMatch(h -> AiHeroPool.roleOf(h) == AiHeroPool.Role.SUPPORT);
        long meleeCount = allyComp.stream().filter(h -> !AiHeroPool.roleOf(h).isRanged()).count();
        long squishyCount = allyComp.stream().filter(h -> !AiHeroPool.roleOf(h).isFrontline()).count();

        boolean enemyHasHeavyShield = enemyLocked.stream().anyMatch(AiHeroPool::isShieldHeavyHero);
        boolean enemyHasFrontline = enemyLocked.stream().anyMatch(h -> AiHeroPool.roleOf(h).isFrontline());
        boolean enemyHasAssassin = enemyLocked.stream().anyMatch(h -> AiHeroPool.roleOf(h) == AiHeroPool.Role.ASSASSIN);

        // Complete the trio when everyone else's role is known. A support can
        // provide reach but isn't a damage carry. An assassin can supply damage
        // when both ranged carries are taken. Keep scoring if no trio fits.
        if (allyComp.size() == 2) {
            var balanced = poolToScore.stream().filter(cand -> {
                var role = AiHeroPool.roleOf(cand);
                return (hasFrontline || role.isFrontline())
                        && (hasRanged || role.isRanged())
                        && (hasCarry || role.isDamageCarry());
            }).toList();
            if (!balanced.isEmpty()) poolToScore = balanced;
        }

        CharacterType best = poolToScore.getFirst();
        double bestScore = Double.NEGATIVE_INFINITY;
        for (CharacterType cand : poolToScore) {
            AiHeroPool.Role role = AiHeroPool.roleOf(cand);
            double score = 0.0;
            // Prioritize filling missing frontline and ranged DPS.
            if (!hasFrontline && role.isFrontline()) score += 4.5;
            if ((!hasRanged || (hasFrontline && hasSupport && !hasCarry))
                    && (role == AiHeroPool.Role.RANGED_DPS || role == AiHeroPool.Role.MAGE)) score += 4.2;
            if (!hasRanged && role == AiHeroPool.Role.SUPPORT) score += 2.2;
            // Avoid extreme all-melee or all-squishy compositions when alternatives exist.
            if (meleeCount >= 2 && !role.isRanged()) score -= 3.5;
            if (squishyCount >= 2 && !role.isFrontline()) score -= 3.5;
            if (hasSupport && role == AiHeroPool.Role.SUPPORT) score -= 2.0;
            // Light counter-adjustment ONLY against publicly locked enemies.
            if (enemyHasHeavyShield && cand == CharacterType.CHIXIAO) score += 1.2;
            if (enemyHasFrontline && (cand == CharacterType.LUOXIA || cand == CharacterType.HANZE)) score += 0.9;
            if (enemyHasAssassin && (cand == CharacterType.QINGLUO || cand == CharacterType.CHIXIAO)) score += 0.9;
            // Reasonable variety across matches.
            score += (rng == null ? 0.0 : rng.nextDouble() * 1.1);
            if (score > bestScore) {
                bestScore = score;
                best = cand;
            }
        }
        return new Decision(best, false, null);
    }
}
