package com.myriad.game.ai;

import com.myriad.character.CharacterType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * AI playable pool and role knowledge for team composition and positioning.
 *
 * <p>Humans may choose any active character; AI seats choose strictly from
 * {@link #POOL} while recognizing all heroes' roles for balanced team-filling and highlight
 * avoidance.
 */
public final class AiHeroPool {
    public enum Role {
        VANGUARD,
        BRUISER,
        RANGED_DPS,
        MAGE,
        SUPPORT,
        ASSASSIN;

        public boolean isFrontline() {
            return this == VANGUARD || this == BRUISER;
        }

        public boolean isRanged() {
            return this == RANGED_DPS || this == MAGE || this == SUPPORT;
        }

        public boolean isDamageCarry() {
            return this == RANGED_DPS || this == MAGE || this == ASSASSIN;
        }
    }

    /** Opt in only after a hero has an executable combat policy and tested progression. */
    public static final List<CharacterType> POOL = List.of(
            CharacterType.CHIXIAO,
            CharacterType.FENJUE,
            CharacterType.HANZE,
            CharacterType.LUOXIA,
            CharacterType.QINGLUO,
            CharacterType.TIANXING,
            CharacterType.YIKE,
            CharacterType.XUANCHEN,
            CharacterType.YUNSHENG,
            CharacterType.KEHENG,
            CharacterType.LINGYUAN,
            CharacterType.SULAN,
            CharacterType.YINGXIAO,
            CharacterType.JIE,
            CharacterType.CENDU,
            CharacterType.RIVET,
            CharacterType.SHUO,
            CharacterType.QINUO,
            CharacterType.YINZHE,
            CharacterType.HUZUO);

    private static final EnumSet<CharacterType> POOL_SET = EnumSet.copyOf(POOL);
    private static final Map<CharacterType, Role> ROLE_MAP = new EnumMap<>(CharacterType.class);

    static {
        ROLE_MAP.put(CharacterType.CHIXIAO, Role.VANGUARD);
        ROLE_MAP.put(CharacterType.FENJUE, Role.BRUISER);
        ROLE_MAP.put(CharacterType.HANZE, Role.MAGE);
        ROLE_MAP.put(CharacterType.LUOXIA, Role.RANGED_DPS);
        ROLE_MAP.put(CharacterType.QINGLUO, Role.SUPPORT);
        ROLE_MAP.put(CharacterType.TIANXING, Role.ASSASSIN);
        ROLE_MAP.put(CharacterType.RIVET, Role.VANGUARD);
        ROLE_MAP.put(CharacterType.CENDU, Role.VANGUARD);
        ROLE_MAP.put(CharacterType.LINGYUAN, Role.BRUISER);
        ROLE_MAP.put(CharacterType.SULAN, Role.BRUISER);
        ROLE_MAP.put(CharacterType.KEHENG, Role.ASSASSIN);
        ROLE_MAP.put(CharacterType.YIKE, Role.MAGE);
        ROLE_MAP.put(CharacterType.XUANCHEN, Role.MAGE);
        ROLE_MAP.put(CharacterType.YUNSHENG, Role.SUPPORT);
        ROLE_MAP.put(CharacterType.YINGXIAO, Role.ASSASSIN);
        ROLE_MAP.put(CharacterType.SHUO, Role.ASSASSIN);
        ROLE_MAP.put(CharacterType.YINZHE, Role.BRUISER);
        ROLE_MAP.put(CharacterType.QINUO, Role.RANGED_DPS);
        ROLE_MAP.put(CharacterType.JIE, Role.ASSASSIN);
        ROLE_MAP.put(CharacterType.HUZUO, Role.ASSASSIN);
    }

    private AiHeroPool() {}

    public static boolean contains(CharacterType type) {
        return type != null && POOL_SET.contains(type);
    }

    public static boolean containsId(String id) {
        if (id == null || id.isBlank()) return false;
        return contains(CharacterType.byId(id));
    }

    public static Role roleOf(CharacterType type) {
        if (type == null) return Role.BRUISER;
        return ROLE_MAP.getOrDefault(type, Role.BRUISER);
    }

    public static Role roleOfId(String id) {
        return roleOf(CharacterType.byId(id));
    }

    public static boolean isStealthHero(CharacterType type) {
        return type == CharacterType.YINGXIAO;
    }

    public static boolean isShieldHeavyHero(CharacterType type) {
        return type == CharacterType.QINGLUO
                || type == CharacterType.HANZE
                || type == CharacterType.FENJUE
                || type == CharacterType.YUNSHENG;
    }

    /**
     * Returns available heroes from the AI pool ordered by closest archetype similarity to
     * {@code target}, excluding {@code forbidden}.
     */
    public static List<CharacterType> orderedSubstitutes(CharacterType target, Collection<CharacterType> forbidden) {
        Set<CharacterType> blocked = forbidden == null || forbidden.isEmpty()
                ? Set.of() : EnumSet.copyOf(forbidden);
        Role desired = roleOf(target);
        List<CharacterType> candidates = new ArrayList<>();
        for (CharacterType hero : POOL) {
            if (!blocked.contains(hero)) candidates.add(hero);
        }
        candidates.sort((a, b) -> Integer.compare(
                roleDistance(desired, roleOf(a)),
                roleDistance(desired, roleOf(b))));
        return List.copyOf(candidates);
    }

    private static int roleDistance(Role desired, Role candidate) {
        if (desired == candidate) return 0;
        if (desired.isFrontline() && candidate.isFrontline()) return 1;
        if (desired.isRanged() && candidate.isRanged()) {
            if ((desired == Role.RANGED_DPS && candidate == Role.MAGE)
                    || (desired == Role.MAGE && candidate == Role.RANGED_DPS)) return 1;
            return 2;
        }
        if ((desired == Role.ASSASSIN && candidate == Role.BRUISER)
                || (desired == Role.BRUISER && candidate == Role.ASSASSIN)) return 2;
        if (desired == Role.SUPPORT && candidate == Role.VANGUARD) return 2;
        return 3;
    }
}
