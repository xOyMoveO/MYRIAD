package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.game.ai.AiSeatController;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiTacticalBrain;
import java.util.SplittableRandom;

/**
 * Default factory assembling the complete Cherry Front 3v3 AI brain for each seat:
 * fair perception + 3-tier reaction buffer + real-map navigator + encounter micro +
 * macro planner + team signal coordinator + branch-aware combat & dynamic progression.
 */
public final class AiBrainFactory {
    private AiBrainFactory() {}

    /** A fresh instance owns only this seat's combo and gesture state. No generic fallback. */
    static AiHeroPolicy policyFor(CharacterType hero) {
        return switch (hero) {
            case CHIXIAO, FENJUE, HANZE, LUOXIA, QINGLUO, TIANXING -> null; // Original combat router.
            case CENDU -> new AiCenduPolicy();
            case HUZUO -> new AiHuzuoPolicy();
            case JIE -> new AiJiePolicy();
            case KEHENG -> new AiKehengPolicy();
            case LINGYUAN -> new AiLingyuanPolicy();
            case QINUO -> new AiQinuoPolicy();
            case RIVET -> new AiRivetPolicy();
            case SHUO -> new AiShuoPolicy();
            case SULAN -> new AiSulanPolicy();
            case XUANCHEN -> new AiXuanchenPolicy();
            case YIKE -> new AiYikePolicy();
            case YINGXIAO -> new AiYingxiaoPolicy();
            case YINZHE -> new AiYinzhePolicy();
            case YUNSHENG -> new AiYunshengPolicy();
        };
    }

    public static AiSeatController create(MatchSeat seat) {
        long seed = seedFor(seat);
        // Mix the whole seat seed. Sampling one low bit tied every draft to two mirrored build sets.
        boolean fallback = new SplittableRandom(seed).nextBoolean();
        var hero = CharacterType.byId(seat.lockedCharacterId());
        if (hero == null || seat.difficulty() == com.myriad.game.ai.AiDifficulty.EASY)
            return assemble(seat, seed, fallback);
        int front = 0, carries = 0, enemyRanged = 0, divers = 0, tanks = 0;
        for (var pick : com.myriad.game.ai.AiMatchRuntime.seats()) {
            var type = CharacterType.byId(pick.lockedCharacterId());
            if (type == null || seat.playerId().equals(pick.playerId())) continue;
            var role = com.myriad.game.ai.AiHeroPool.roleOf(type);
            if (pick.faction() != seat.faction()) {
                if (role.isRanged()) enemyRanged++;
                if (role == com.myriad.game.ai.AiHeroPool.Role.ASSASSIN) divers++;
                if (role.isFrontline()) tanks++;
            } else {
                if (role.isFrontline()) front++;
                if (role.isDamageCarry()) carries++;
            }
        }
        var branches = AiBranches.choose(hero, enemyRanged >= 2, divers > 0, tanks > 0,
                front > 0, carries > 0, false, false);
        boolean pick = switch (hero) {
            case CHIXIAO -> front > 0 && carries == 0;
            case QINGLUO -> enemyRanged >= 2 || front == 0;
            case HANZE -> enemyRanged >= 2 || front == 0;
            case LUOXIA -> enemyRanged >= 2;
            case HUZUO -> branches.passiveB();
            default -> fallback;
        };
        return assemble(seat, seed, pick, branches);
    }

    /** Select a build explicitly while preserving this seat's perception and movement seed. */
    public static AiSeatController createWithBuild(MatchSeat seat, boolean buildB) {
        return assemble(seat, seedFor(seat), buildB);
    }

    private static long seedFor(MatchSeat seat) {
        long matchBits = seat.matchId().getMostSignificantBits() ^ seat.matchId().getLeastSignificantBits();
        return matchBits ^ (seat.seatIndex() * 0x9E3779B97F4A7C15L);
    }

    private static AiSeatController assemble(MatchSeat seat, long seed, boolean buildB) {
        return assemble(seat, seed, buildB, null);
    }

    private static AiSeatController assemble(MatchSeat seat, long seed, boolean buildB, AiBranches branches) {
        CharacterType hero = CharacterType.byId(seat.lockedCharacterId());
        AiTeamSignalCoordinator signals = new AiTeamSignalCoordinator();
        AiMacroPlanner macro = new AiMacroPlanner(signals);
        AiProgressionManager progression = new AiProgressionManager(hero, buildB, branches);
        AiHeroCombatRouter combat = new AiHeroCombatRouter(hero, progression, macro, signals);

        return new AiTacticalBrain(seat, seed)
                .withMacroAdvisor(macro)
                .withHeroPlugin(combat);
    }
}
