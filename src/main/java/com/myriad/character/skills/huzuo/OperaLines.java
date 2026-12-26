package com.myriad.character.skills.huzuo;

import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModSounds;
import net.minecraft.sounds.SoundSource;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.core.registries.BuiltInRegistries;

/** Dialogue is a local performance. Never transmit the off-screen partner's location. */
final class OperaLines {
    private final TwinState s;
    private long ready,lastKill=-1000;
    private boolean intro,low;
    OperaLines(TwinState s) { this.s=s; }
    void say(String key,boolean urgent) {
        if (s.p.connection==null || !urgent && s.now()<ready) return;
        ready=s.now()+400;
        var sound=BuiltInRegistries.SOUND_EVENT.wrapAsHolder(ModSounds.opera(key));
        s.p.connection.send(new ClientboundSoundPacket(sound,SoundSource.VOICE,
                s.p.getX(),s.p.getY(),s.p.getZ(),.75f,1,s.p.getRandom().nextLong()));
    }
    void kill() {
        if (s.now()-lastKill<=160) say("double",false);
        lastKill=s.now();
    }
    void tick() {
        if (!intro) {
            intro=true;
            String key="debut";
            for (var mate:s.level.players()) {
                if (mate==s.p || mate.distanceToSqr(s.p)>64 || !com.myriad.combat.SkillTargets.sameTeam(s.p,mate)) continue;
                String role=PlayerDataProvider.get(mate).getCharacterId();
                if ("qinuo".equals(role) || "yinzhe".equals(role)) { key=role; break; }
            }
            say(key,false);
        }
        boolean danger=!s.solo() && (s.wei?s.reserve:s.p.getHealth())<.25*s.p.getMaxHealth();
        if (!low && danger) say("danger",false);
        low=danger;
    }
}
