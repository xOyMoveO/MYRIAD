package com.myriad.character.skills.lingyuan;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.ability.AbilityVfxGeometry.*;

/** Lingyuan's authored cues only. No damage, costs, collision or movement. */
public final class SwordVisuals {
    private SwordVisuals() {}

    // Role-local signals on the existing visual packet. A single open edge owns both caps.
    static final int BOTH_CAPS = 1, RETURNING = 180, DASH_START = 1, DASH_BEHIND = 2;
    static final int RETIRED_RADIUS = 0;

    public static String ticks(int swords, int cap) {
        int active = Math.clamp(swords, 0, cap);
        return "|".repeat(active) + "·".repeat(cap - active);
    }
    static Vec3 passiveSlot(int blade){double a=blade*Math.PI/2;return new Vec3(Math.cos(a)*.8,1.4,Math.sin(a)*.8);}
    public static void passiveBlades(Cast c,int count){
        if(count>0&&c.now()%6==0)AbilityVisuals.following(c,SHIELD,c.player,.8,Math.min(4,count),7);
    }
    public static void resonance(Cast c,int stacks){
        if(stacks>0&&c.now()%5==0)AbilityVisuals.following(c,SHIELD,c.player,.8,Math.min(3,stacks),6);
    }
    static void clearResonance(Cast c){AbilityVisuals.following(c,SHIELD,c.player,.8,0,1);}

    static void personal(Cast c, net.minecraft.sounds.SoundEvent sound, float pitch) {
        var player = c.player;
        if (player.connection == null) return;
        player.connection.send(new net.minecraft.network.protocol.game.ClientboundSoundPacket(
                net.minecraft.core.Holder.direct(sound), SoundSource.PLAYERS, player.getX(), player.getEyeY(),
                player.getZ(), .42f, pitch, c.wallTime()));
    }

    static void embeddedSpawn(Cast c, EmbeddedSwords.Sword sword) {
        Vec3 pos = sword.pos();
        embeddedIdle(c, sword);
        c.player.level().playSound(null, pos.x, pos.y, pos.z, SoundEvents.ANVIL_LAND, SoundSource.PLAYERS, .22f, 1.85f);
    }

    static void embeddedIdle(Cast c, EmbeddedSwords.Sword sword) {
        int remaining = sword.remainingTicks(c.now());
        if (remaining > 0) {
            AbilityVisuals.fieldLayer(c, SEAL, sword.pos(), sword.pos(), remaining <= 30 ? .42 : .48, 0,
                    Math.min(5, remaining), sword.id());
        }
    }

    // Cleanup may run after a world change or runtime teardown. Never recreate a Cast or reveal old coordinates.
    static void retire(net.minecraft.server.level.ServerPlayer owner, EmbeddedSwords.Sword sword) {
        var packet = new com.myriad.network.payload.AbilityVfxPayload(owner.getId(), -1, LingyuanHandCues.THEME,
                3, SEAL, Vec3.ZERO, Vec3.ZERO, RETIRED_RADIUS, 0, 1, sword.level().getGameTime(), false, sword.id());
        for (var viewer : sword.level().players()) {
            if (viewer.position().distanceToSqr(sword.pos())<=80*80)
                com.myriad.network.Packets.sendToPlayer(viewer, packet);
        }
    }

    static void retire(Cast c, EmbeddedSwords.Sword sword) {
        // A zero-radius renewal supersedes the last visible seal without replaying an impact.
        AbilityVisuals.fieldLayer(c, SEAL, sword.pos(), sword.pos(), RETIRED_RADIUS, 0, 1, sword.id());
    }

    static void embeddedExpire(Cast c, Vec3 pos) {
        AbilityVisuals.dissipate(c, pos.add(0, .5, 0));
        ServerLevel level = (ServerLevel) c.player.level();
        level.sendParticles(ParticleTypes.END_ROD, pos.x, pos.y + .6, pos.z, 3, .15, .25, .15, .02);
    }

    static void recallStep(Cast c, Vec3 from, Vec3 to, int visualId) {
        if (from.distanceToSqr(to) < 1.0E-6) return;
        // The last sample must survive its own tick even on impact. No independent beam tail.
        AbilityVisuals.fieldLayer(c, FLIGHT, from, to, .14, RETURNING, 1, visualId);
    }

    static void convergeBeam(Cast c, Vec3 from, Vec3 to) {
        if (from.distanceToSqr(to) < 1.0E-6) return;
        AbilityVisuals.fieldLayer(c, FLIGHT, from, to, .22, RETURNING, HeavenSwordSkill.CHOP_TICKS, c.newVisualInstance());
    }

    static void convergeFlight(Cast c, Vec3 from, Vec3 to, int visualId) {
        if (from.distanceToSqr(to) < 1.0E-6) return;
        AbilityVisuals.fieldLayer(c, FLIGHT, from, to, .18, RETURNING, 4, visualId);
    }

    static void heavenGatherStreams(Cast c, Vec3 origin, java.util.List<EmbeddedSwords.Sword> eligible) {
        Vec3 sky = origin.add(0, HeavenSwordSkill.SKY_HEIGHT, 0);
        for (EmbeddedSwords.Sword s : eligible) {
            AbilityVisuals.emit(c, TRAIL, s.pos().add(0, .85, 0), sky, .10, RETURNING, 4, false);
        }
    }

    static void heavenStun(Cast c, net.minecraft.world.entity.LivingEntity target) {
        AbilityVisuals.following(c, BURST, target, .95, HeavenSwordSkill.STUN_TICKS, HeavenSwordSkill.STUN_TICKS);
    }

    static void placement(Cast c, EmbeddedSwords.Sword sword, int beat) {
        if (sword == null) return;
        Vec3 root = sword.pos();
        AbilityVisuals.emit(c, SEAL, root, root.add(c.forward(1)), .62, beat, 6, false);
    }

    public static void dash(Cast c){
        Vec3 at=c.player.position().add(0,.72,0);
        AbilityVisuals.emit(c,ARC,at,at.add(c.forward(1)),.65,80,5,false);
    }
    static void dashHit(Cast c,Vec3 at){AbilityVisuals.emit(c,BURST,at,at.add(c.forward(1)),.68,0,7,false);}
    public static void mantle(Cast c){
        var generation=c.memory("mantleArt");int token=++generation.count;
        if(!c.ownShield(c.player))return;
        AbilityVisuals.following(c,WALL,c.player,1.1,0,5);
        c.whileActive(80,age->{
            if(token!=generation.count||!c.ownShield(c.player))return false;
            if(age!=0&&age%4==0)AbilityVisuals.following(c,WALL,c.player,1.1,c.memory().until>c.now()?1:2,5);
            return true;
        });
    }
    static void volley(Cast c, Vec3 eye, Vec3 direction){
        AbilityVisuals.emit(c, SEAL, eye, eye.add(direction), .55, 360, 3, false);
    }
    static void array(Cast c, java.util.List<EmbeddedSwords.Sword> stakes, int life, int instance) {
        if (stakes.size()<2) return;
        int edges = stakes.size()==2 ? 1 : stakes.size();
        for (int i=0; i<edges; i++) {
            AbilityVisuals.fieldLayer(c, TRAIL, stakes.get(i).pos(), stakes.get((i+1)%stakes.size()).pos(),
                    .12, edges==1 ? BOTH_CAPS : 0, life, instance);
        }
    }
    static void arrayRim(Cast c,Vec3 at,Vec3 forward,int instance){
        AbilityVisuals.fieldLayer(c,SEAL,at,at.add(forward),SwordArraySkill.RADIUS,360,
                SwordArraySkill.DURATION_TICKS,instance);
    }
    static void arrayPulse(Cast c,Vec3 at,int round,int instance){
        Vec3 ground=at.add(0,.075,0);
        AbilityVisuals.fieldLayer(c, BURST, ground, ground.add(c.forward(1)),
                SwordArraySkill.RADIUS, round, instance==0 ? 4 : 8, instance);
    }
    public static void rain(Cast c) {
        AbilityVisuals.fieldLayer(c, SEAL, c.point.add(0,.06,0), c.point.add(c.forward(1)),
                ThousandSwordsSkill.RADIUS, 360, ThousandSwordsSkill.DURATION_TICKS, c.memory().count);
    }
    public static void rainPulse(Cast c,Vec3 at,int round){
        // Always show a small shower, including an empty field; authoritative damage stays in the skill.
        for(int i=0;i<3;i++){
            double a=(i/3.0+round*.137)*Math.PI*2,r=2.2+(round%3)*1.4;
            Vec3 feet=at.add(Math.cos(a)*r,.12,Math.sin(a)*r);
            AbilityVisuals.emit(c,PILLAR,feet.add(-Math.cos(a)*1.6,4.2,-Math.sin(a)*1.6),feet,.55,round,9,false);
        }
    }
    private static double heavenHalfWidth(int count) {
        return count >= HeavenSwordSkill.ENHANCE_MIN_SWORDS
                ? HeavenSwordSkill.ENHANCED_WIDTH / 2 : HeavenSwordSkill.WIDTH / 2;
    }

    public static void heaven(Cast c){
        Vec3 from=c.player.position(),delta=c.forward(HeavenSwordSkill.REACH);
        var initial=EmbeddedSwords.withinRange(c.player,from,HeavenSwordSkill.ABSORB_RANGE);
        java.util.Set<Integer> lastIds=new java.util.HashSet<>();
        for(var s:initial)lastIds.add(s.id());
        AbilityVisuals.emit(c,CHARGE,from,from.add(delta),heavenHalfWidth(initial.size()),0,4,false);
        heavenGatherStreams(c,from,initial);
        c.whileActive(HeavenSwordSkill.CHARGE_TICKS,age->{
            if(age>=HeavenSwordSkill.CHARGE_TICKS)return false;
            if(!AbilityRuntime.channeling(c.player)){AbilityVisuals.cancelSkill(c);return false;}
            Vec3 grounded=new Vec3(from.x,c.player.getY(),from.z);
            var eligible=EmbeddedSwords.withinRange(c.player,grounded,HeavenSwordSkill.ABSORB_RANGE);
            java.util.Set<Integer> ids=new java.util.HashSet<>();
            for(var s:eligible)ids.add(s.id());
            boolean changed=!ids.equals(lastIds);
            if(age>0&&(age%3==0||changed)){
                if(changed&&!lastIds.isEmpty()&&!ids.containsAll(lastIds))AbilityVisuals.cancelSkill(c);
                lastIds.clear();lastIds.addAll(ids);
                AbilityVisuals.emit(c,CHARGE,grounded,grounded.add(delta),heavenHalfWidth(eligible.size()),
                        age*360.0/HeavenSwordSkill.CHARGE_TICKS,4,false);
                heavenGatherStreams(c,grounded,eligible);
            }
            return true;});
    }
    public static void heavenRelease(Cast c,Vec3 origin,Vec3 forward){
        heavenRelease(c,origin,forward,HeavenSwordSkill.WIDTH);
    }
    public static void heavenRelease(Cast c,Vec3 origin,Vec3 forward,double width){
        AbilityVisuals.emit(c,ARC,origin,origin.add(forward.scale(HeavenSwordSkill.REACH)),width/2,110,14,false);
        c.whileActive(HeavenSwordSkill.CHOP_TICKS,age->{
            if(age>=HeavenSwordSkill.CHOP_TICKS)return false;
            if(!AbilityRuntime.channeling(c.player)){AbilityVisuals.cancelSkill(c);return false;}
            return true;});
        c.player.level().playSound(null,c.player.blockPosition(),com.myriad.registry.ModSounds.LINGYUAN_HEAVEN_SWEEP.get(),
                net.minecraft.sounds.SoundSource.PLAYERS,.95f,1f);
    }
    public static void heavenImpact(Cast c,Vec3 origin,Vec3 forward){
        heavenImpact(c,origin,forward,HeavenSwordSkill.WIDTH);
    }
    public static void heavenImpact(Cast c,Vec3 origin,Vec3 forward,double width){
        AbilityVisuals.emit(c,BEAM,origin,origin.add(forward.scale(HeavenSwordSkill.REACH)),width/2,0,12,false);
        c.player.level().playSound(null,net.minecraft.core.BlockPos.containing(origin.add(forward.scale(7.5))),
                com.myriad.registry.ModSounds.impact(com.myriad.combat.CombatImpactProfile.STRUCTURE),
                net.minecraft.sounds.SoundSource.PLAYERS,.9f,.7f);
    }
}
