package com.myriad.character.skills.jie;

import com.myriad.game.duel.DuelClock;
import com.myriad.network.payload.WeaponPosePayload.Move;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

public final class BoneEcho extends JieRework.Art {
    BoneEcho(Definition def) { super(def); }
    @Override public void release(Cast c) {}

    @Override public double modifyDamage(AbilityRuntime.Hit hit) {
        if (!(hit.target() instanceof ServerPlayer enemy) || enemy.getHealth() * 100 >= enemy.getMaxHealth() * 35)
            return 1;
        int rank = PlayerDataProvider.get(hit.player()).skillLevel(getId());
        return 1.1 + .025 * (rank - 1);
    }

    @Override public void tickPassive(Cast c) {
        if (!JieState.outside(c.player) || SolitarySky.layer(c.player)!=null || c.now() % 24 != 0) return;
        double range = 2.5 + .5*c.rank;
        var p = c.player;
        var nearest = p.level().players().stream()
                .filter(t -> t != p && t.isAlive() && !t.isSpectator() && t.getHealth() < t.getMaxHealth()
                        && p.distanceToSqr(t) <= range * range && !JieState.isolated(t)
                        && com.myriad.game.training.TrainingGround.mayInteract(p,t)
                        && !com.myriad.combat.SkillTargets.sameTeam(p,t))
                .min(java.util.Comparator.comparingDouble(t -> t.distanceToSqr(p))).orElse(null);
        if (nearest == null) return;
        var at = nearest.getEyePosition();
        double angle = Math.rint(Math.atan2(at.z-p.getZ(),at.x-p.getX())*4/Math.PI)*Math.PI/4;
        float volume = (float)((1 - p.distanceTo(nearest)/(range+1)) *
                (JieCombat.sight(p,p.getEyePosition(),at) ? 1 : .4));
        p.connection.send(new net.minecraft.network.protocol.game.ClientboundSoundPacket(
                net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.PLAYER_BREATH),
                SoundSource.PLAYERS,p.getX()+2*Math.cos(angle),p.getEyeY(),p.getZ()+2*Math.sin(angle),volume,.78f,p.getRandom().nextLong()));
    }

    public static void killed(ServerPlayer killer, ServerPlayer victim) {
        var data = PlayerDataProvider.get(killer);
        if (!"jie".equals(data.getCharacterId()) || killer == victim) return;
        var state = JieState.of(killer);
        long now = DuelClock.now(killer);
        state.kills.add(now);
        JieAudio.pose(killer,Move.BARRIER,Math.min(5,state.kills.size()));
        state.refreshKills(killer, now);
        var pos = victim.position().add(0,1,0);
        killer.level().sendParticles(ParticleTypes.REVERSE_PORTAL,pos.x,pos.y,pos.z,24,.35,.45,.35,.1);
        if (state.hook != null && state.hook.target == victim) state.hook.lethal = true;
        if (data.skillLevel("jie_tinggu") > 0) {
            for (String skill : new String[]{"jie_gouyue","jie_ruxi","jie_tanyue","jie_hengguan"}) {
                int remaining = data.getCooldown(skill);
                if (remaining > 0) data.setCooldown(skill,(remaining+9)/10);
            }
            if (state.hunt != null) state.hunt.discounts++;
            if (state.hook != null) state.hook.discounts++;
            double maximum = killer.getAttributeValue(ModAttributes.MAX_MANA);
            data.setMana((float)Math.min(maximum,data.getMana()+.10*maximum));
            data.setBuff("jie_reset",10);
            JieAudio.play(killer,"reset",.68f,1f);
        }
        PlayerDataProvider.syncToClient(killer);
    }
}
