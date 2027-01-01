package com.myriad.character.skills.jie;

import com.myriad.game.duel.DuelClock;
import com.myriad.network.payload.WeaponPosePayload.Move;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.network.Packets;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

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
        if (!JieState.outside(c.player) || SolitarySky.layer(c.player) != null || c.now() % 16 != 0) return;
        double range = 10.0 + 2.0 * (c.rank - 1);
        var p = c.player;
        for (var t : p.level().players()) {
            if (t == p || !t.isAlive() || t.isSpectator()
                    || p.distanceToSqr(t) > range * range || JieState.isolated(t)
                    || !com.myriad.game.training.TrainingGround.mayInteract(p, t)
                    || com.myriad.combat.SkillTargets.sameTeam(p, t)) continue;
            Vec3 at = t.position().add(0, .08, 0);
            var packet = new AbilityVfxPayload(p.getId(), -1, 16, index(), AbilityVfxGeometry.SEAL,
                    at, at.add(0, 0, 1), 1.45f, 360f, 18, c.wallTime(), true, t.getId());
            if (packet.valid()) {
                Packets.sendToPlayer(p, packet);
                var trip = JieState.of(p).trip;
                if (trip.ripple == null || trip.ripple.tick() != c.now()
                        || at.distanceToSqr(p.position()) < trip.ripple.point().distanceToSqr(p.position())) {
                    trip.ripple = new JieState.RiftCue(at, c.now(), true);
                }
            }
        }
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
