package com.myriad.game.realm;

import com.myriad.game.ai.AiDifficulty;
import net.minecraft.server.level.ServerPlayer;
import com.myriad.game.ai.MatchControl;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiPerceptionBuilder;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.lobby.RecallSystem;

/** One seat's delayed, entity-free view. Only friendly seats participate in task allocation.
 * Enemy positions and waves are never obtained from the roster or the objective resolver. */
public final class SkyPolicy {
    private AiReactionBuffer reaction;
    private long defendUntil;
    private int slot;
    private int campSlot = -1;
    private boolean withdraw;
    private boolean campLeader;

    public AiObservation observe(ServerPlayer hero,long now) {
        var seat=MatchControl.decisionSeat(hero.getUUID());
        if (seat==null || !seat.isAi() || RecallSystem.isChanneling(hero)) return null;
        if (reaction==null) reaction=new AiReactionBuffer(seat.difficulty(),hero.getUUID().getLeastSignificantBits());
        var raw=AiPerceptionBuilder.observe(hero.level(),hero,seat,now);
        reaction.ingest(raw,now);
        var delayed=reaction.latestAvailable();
        if (delayed==null) return null;
        var view=delayed.withSelf(raw.self());
        int rank=0, bots=1, humansAbove=0;
        boolean nonSupport = view.self().role()!=com.myriad.game.ai.AiHeroPool.Role.SUPPORT;
        int nonSupportRank = nonSupport ? 0 : -1;
        campLeader = nonSupport;
        for (var ally:view.allies()) {
            if (!ally.alive()) continue;
            var other=MatchControl.decisionSeat(ally.id());
            if (other==null || other.isHuman()) {
                if (ally.pos().y>93) humansAbove++;
                continue;
            }
            bots++;
            // Prefer a capable leader. Easy seats follow the rotation instead of leading a hard seat.
            if (other.difficulty().ordinal()>seat.difficulty().ordinal()
                    || other.difficulty()==seat.difficulty() && other.seatIndex()<seat.seatIndex()) {
                rank++;
                if (ally.role()!=com.myriad.game.ai.AiHeroPool.Role.SUPPORT) {
                    campLeader=false;
                    if (nonSupport) nonSupportRank++;
                }
            }
        }
        slot=rank;
        campSlot=nonSupportRank;
        int available=bots==1 ? 1 : bots-1;
        int parties=Math.min(available,2-humansAbove);
        boolean crisis=threatened(view) || slot>0 && towerPressure(view);
        if (crisis) defendUntil=now+80;
        float hp=hero.getHealth()/Math.max(1,hero.getMaxHealth());
        float hpFloor = easy() ? .45f : (hero.getY() >= 90 ? .26f : .28f);
        withdraw=rank>=parties || now<defendUntil || hp<hpFloor;
        return view;
    }

    private static boolean towerPressure(AiObservation view) {
        for (var tower:view.objectives()) {
            if (tower.faction()!=view.self().faction() || !"TOWER".equals(tower.kind())) continue;
            int attackers=0;
            for (var enemy:view.visibleEnemies())
                if (enemy.pos().distanceToSqr(tower.pos())<=16*16 && ++attackers>=2) return true;
        }
        return false;
    }

    private static boolean threatened(AiObservation view) {
        var home=view.arena().ownCrystal();
        if (home==null) return false;
        for (var enemy:view.visibleEnemies()) if (enemy.pos().distanceToSqr(home)<28*28) return true;
        for (var unit:view.objectives())
            if (unit.faction()!=view.self().faction() && !"TOWER".equals(unit.kind())
                    && !"CRYSTAL".equals(unit.kind()) && unit.pos().distanceToSqr(home)<20*20) return true;
        return false;
    }

    public boolean easy() { return reaction.difficulty()==AiDifficulty.EASY; }
    public boolean hard() { return reaction.difficulty()==AiDifficulty.HARD; }
    public boolean withdraw() { return withdraw; }
    boolean campLeader() { return campLeader; }
    int campSlot() { return campSlot; }
    public int slot() { return slot; }
}
