package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.engine.AiDuelTactics;
import com.myriad.game.ai.tactics.AiProgressionManager.HeroBuild;

/** Same bit order as DuelBuild. An equipment preference is not a skill binding. */
public record AiBranches(boolean passiveB, boolean majorB, boolean ultimateB) {
    public static AiBranches fromMask(int mask) {
        if (mask < 0 || mask > 7) throw new IllegalArgumentException("Branch mask " + mask);
        return new AiBranches((mask & 1) != 0, (mask & 2) != 0, (mask & 4) != 0);
    }

    public int mask() { return (passiveB ? 1 : 0) | (majorB ? 2 : 0) | (ultimateB ? 4 : 0); }

    public static AiBranches of(HeroBuild build) {
        return new AiBranches(FirstGroupSkills.byId(build.passiveId()).index() == 1,
                FirstGroupSkills.byId(build.majorId()).index() == 5,
                FirstGroupSkills.byId(build.ultimateId()).index() == 7);
    }

    HeroBuild bind(CharacterType hero, HeroBuild template) {
        if (equals(of(template))) return template;
        String id = hero.getId();
        return new HeroBuild(template.buildName() + "_" + (passiveB ? "B" : "A")
                + (majorB ? "B" : "A") + (ultimateB ? "B" : "A"),
                FirstGroupSkills.node(id, passiveB ? 1 : 0).getId(), template.normal1Id(), template.normal2Id(),
                FirstGroupSkills.node(id, majorB ? 5 : 4).getId(), FirstGroupSkills.node(id, ultimateB ? 7 : 6).getId(),
                template.attributePriority(), template.strengthSpec(), template.wisdomSpec(), template.speedSpec(),
                template.defenseSpec(), template.cooldownSpec());
    }

    /** Invest in the full relay against a support until pressure calls for defense. */
    public static boolean duelRelay(CharacterType hero, CharacterType opponent, AiDuelTactics tactics) {
        if (hero != CharacterType.HUZUO || tactics.difficulty() != AiDifficulty.HARD
                || tactics.alternate() || tactics.needMana()) return false;
        var role = AiHeroPool.roleOf(opponent);
        return role == AiHeroPool.Role.SUPPORT;
    }

    /** Use the skill path actually equipped, including mixed player branches during takeover. */
    public int jieStyle() {
        if (majorB) return 2;
        return passiveB ? 0 : 1;
    }

    /** Only public picks and the bot's previous round are available at preparation. */
    public static AiBranches duel(CharacterType hero, CharacterType opponent, AiDuelTactics tactics) {
        if (tactics.difficulty() == AiDifficulty.EASY) return null;
        if (duelRelay(hero, opponent, tactics)) return new AiBranches(false, false, false);
        var role = AiHeroPool.roleOf(opponent);
        if (hero == CharacterType.HUZUO && tactics.difficulty() == AiDifficulty.HARD
                && !AiHeroPool.isStealthHero(opponent)) {
            // Frontliners can hit both bodies during Opening. Keep the decoy escape against them.
            if (role == AiHeroPool.Role.VANGUARD) return new AiBranches(true, true, true);
            return new AiBranches(!role.isRanged() || tactics.rangedPressure(), false, false);
        }
        if(hero==CharacterType.KEHENG)return new AiBranches(tactics.alternate(),false,true);
        return choose(hero, role.isRanged() || tactics.rangedPressure(),
                role == AiHeroPool.Role.ASSASSIN || tactics.holdCenter(), role.isFrontline(),
                false, false, tactics.needMana(), tactics.alternate());
    }

    static AiBranches choose(CharacterType hero, boolean ranged, boolean dive, boolean tanks,
                             boolean screen, boolean carry, boolean dry, boolean pressured) {
        return switch (hero) {
            case QINGLUO -> new AiBranches(dry || !screen, carry && !tanks, dive || pressured);
            case YUNSHENG -> new AiBranches(!carry || ranged, carry && (dive || ranged), carry && dive || pressured);
            case XUANCHEN -> new AiBranches(!dive && !pressured, dive || carry && !screen, ranged || tanks);
            case HANZE -> new AiBranches(dive || pressured, ranged || !screen, dive || carry && !screen);
            case LUOXIA -> new AiBranches(ranged || screen, ranged || tanks, ranged && !dive || pressured);
            case CHIXIAO -> new AiBranches(dive || pressured, tanks && !dive, carry && !screen || dive);
            case FENJUE -> new AiBranches(tanks, !ranged && !carry, dive || pressured);
            case CENDU -> new AiBranches(carry || pressured, ranged || !dive, ranged && !carry);
            case RIVET -> new AiBranches(!carry && !pressured, ranged && !dive, !dive && (tanks || screen));
            case SULAN -> new AiBranches(!ranged, !ranged && !pressured, carry || tanks);
            case YINGXIAO -> new AiBranches(!tanks, dive || pressured || !screen, dive || tanks);
            case TIANXING -> new AiBranches(tanks || !ranged, ranged && !pressured, dive || !tanks);
            case SHUO -> new AiBranches(dive || pressured, tanks || dive, !ranged || screen);
            case LINGYUAN -> new AiBranches(pressured || dive, tanks || carry, ranged && !dive);
            case JIE -> {
                // Fold against a front line or to protect a carry. Otherwise isolate a backliner.
                boolean fold = tanks || dive && carry || ranged && (screen || pressured);
                yield new AiBranches(fold || dive, fold, fold);
            }
            case YIKE -> new AiBranches(pressured || dive, !screen || dive, ranged || tanks);
            case QINUO -> new AiBranches(tanks || screen, screen && !dive || ranged, tanks && !pressured);
            case KEHENG -> new AiBranches(pressured, screen && !dive, !pressured || tanks);
            case YINZHE -> new AiBranches(!ranged, pressured || dive, tanks || carry);
            // Use the bridge against ranged opponents and preserve the paired root behind a screen.
            case HUZUO -> new AiBranches(dive || ranged && !screen, dive || pressured || !screen && !ranged,
                    dive || pressured && !screen);
        };
    }
}
