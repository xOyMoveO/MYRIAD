package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.server.level.ServerPlayer;

final class Trick extends AbilitySkill {
    Trick(Definition def) { super(def); }
    @Override public void release(Cast c) {}
    static void shattered(TwinState s,ServerPlayer attacker) {
        if (s.rank(1)==0 || s.now()<s.trickReady) return;
        s.trickReady=s.now()+80;
        s.hasteUntil=s.now()+30;
        var at=attacker.position();
        s.cue("bell",at,.54f,1.15f);
        var packet=new com.myriad.network.payload.AbilityVfxPayload(s.p.getId(),-1,com.myriad.network.payload.AbilityVfxPayload.HUZUO_THEME,1,
                com.myriad.character.ability.AbilityVfxGeometry.PILLAR,at,at.add(0,1.6,0),.55f,1,20,s.p.level().getGameTime(),true);
        for (var viewer:s.level.players()) if (com.myriad.combat.SkillTargets.sameTeam(s.p,viewer))
            com.myriad.network.Packets.sendToPlayer(viewer,packet);
    }
}
