package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.game.ai.AiSeatController;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiTacticalBrain;

/**
 * Default factory assembling the complete Cherry Front 3v3 AI brain for each seat:
 * fair perception + 3-tier reaction buffer + real-map navigator + encounter micro +
 * macro planner + team signal coordinator + dual-build 6-hero combat & dynamic progression.
 */
public final class AiBrainFactory {
    private AiBrainFactory() {}

    public static AiSeatController create(MatchSeat seat) {
        long matchBits = seat.matchId().getMostSignificantBits() ^ seat.matchId().getLeastSignificantBits();
        long seed = matchBits ^ (seat.seatIndex() * 0x9E3779B97F4A7C15L);
        CharacterType hero = CharacterType.byId(seat.lockedCharacterId());
        boolean buildB = ((seed >>> 3) & 1L) == 1L;

        AiTeamSignalCoordinator signals = new AiTeamSignalCoordinator();
        AiMacroPlanner macro = new AiMacroPlanner(signals);
        AiProgressionManager progression = new AiProgressionManager(hero, buildB);
        AiHeroCombatRouter combat = new AiHeroCombatRouter(hero, progression, macro, signals);

        return new AiTacticalBrain(seat, seed)
                .withMacroAdvisor(macro)
                .withHeroPlugin(combat);
    }
}
