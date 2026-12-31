package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiReactionBuffer.TrackedEnemy;
import com.myriad.player.PlayerData;

/** Shared decision timing. The action gateway still enforces the hero's real cast and link rules. */
final class AiCombatTiming {
    private AiCombatTiming() {}

    /** A fixed angular cone at long range can release several blocks off the victim. */
    static double releaseAngle(AiDifficulty tier, double distance, double usual) {
        if (tier == AiDifficulty.EASY || distance <= 5) return usual;
        double lateral = tier == AiDifficulty.HARD ? .82 : 1.22;
        return Math.min(usual, Math.max(tier == AiDifficulty.HARD ? 2.5 : 4,
                Math.toDegrees(Math.atan2(lateral, distance))));
    }

    static int spellGap(AiDifficulty tier, AiObservation obs, TrackedEnemy focus, boolean retreat) {
        if (tier == AiDifficulty.EASY) return 8;
        boolean hard = tier == AiDifficulty.HARD;
        int usual = hard ? 3 : 5;
        if (focus == null || !focus.isCurrentlyVisible() || !focus.hasLineOfSight) return usual;
        var self = obs.self();
        double distance = self.pos().distanceToSqr(focus.lastKnownPos);
        if (retreat) return distance <= 64 && self.escapeReady() ? (hard ? 2 : 3) : usual;
        if (distance > (self.role().isRanged() ? 17 * 17 : 10 * 10)) return usual;
        if (focus.crowdControlled || AiHeroCombatRouter.effectiveLife(focus) < .28f) return hard ? 2 : 3;
        if (hard) {
            if (focus.recentOpening(obs.tick()) && self.hpRatio() > .45) return 2;
            for (var ally : obs.allies()) {
                if (ally.alive() && !ally.crowdControlled() && ally.hpRatio() >= .35f
                        && ally.pos().distanceToSqr(focus.lastKnownPos) <= 25) return 2;
            }
        }
        return usual;
    }

    /** Save the cost of a learned escape, peel or heal before paying for wave clear. */
    static boolean affordClear(CharacterType hero, PlayerData data, AiObservation obs, AiDifficulty tier, int slot) {
        var self = obs.self();
        if (tier == AiDifficulty.EASY || self.maxMana() <= 0 || self.manaRatio() > .65) return true;
        boolean threatened = self.hpRatio() < .58 || !obs.visibleHazards().isEmpty() || obs.nearDanger(self.pos(), 4);
        for (var enemy : obs.visibleEnemies()) {
            double distance = self.pos().distanceToSqr(enemy.pos());
            if (distance <= (tier == AiDifficulty.HARD ? 23 * 23 : 17 * 17)) threatened = true;
        }
        if (!threatened) return true;
        int protect = switch (hero) {
            case TIANXING, SULAN, LINGYUAN, QINGLUO, YUNSHENG -> 0;
            case RIVET, QINUO, YINZHE -> 2;
            default -> 1;
        };
        if (protect == slot || self.skillLevels()[protect] == 0 || self.skillCooldowns()[protect] > 40) return true;
        var ranks = data.getSkillLevels();
        if (!(FirstGroupSkills.resolve(hero, slot, ranks) instanceof AbilitySkill clear)
                || !(FirstGroupSkills.resolve(hero, protect, ranks) instanceof AbilitySkill response)) return true;
        float cost = clear.manaCost(data.skillLevel(clear.getId()));
        return cost <= 0 || self.mana() - cost >= response.manaCost(data.skillLevel(response.getId()));
    }
}
