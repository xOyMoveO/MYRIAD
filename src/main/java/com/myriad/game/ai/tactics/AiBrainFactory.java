package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.game.ai.AiSeatController;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiTacticalBrain;
import java.util.SplittableRandom;

/**
 * Default factory assembling the complete Cherry Front 3v3 AI brain for each seat:
 * fair perception + 3-tier reaction buffer + real-map navigator + encounter micro +
 * macro planner + team signal coordinator + dual-build combat & dynamic progression.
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
        return assemble(seat, seed, new SplittableRandom(seed).nextBoolean());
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
        CharacterType hero = CharacterType.byId(seat.lockedCharacterId());
        AiTeamSignalCoordinator signals = new AiTeamSignalCoordinator();
        AiMacroPlanner macro = new AiMacroPlanner(signals);
        AiProgressionManager progression = new AiProgressionManager(hero, buildB);
        AiHeroCombatRouter combat = new AiHeroCombatRouter(hero, progression, macro, signals);

        return new AiTacticalBrain(seat, seed)
                .withMacroAdvisor(macro)
                .withHeroPlugin(combat);
    }
}
