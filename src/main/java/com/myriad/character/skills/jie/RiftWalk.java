package com.myriad.character.skills.jie;

import com.myriad.game.duel.DuelClock;
import com.myriad.network.payload.WeaponPosePayload.Move;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.game.lane.VisionSystem;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.core.particles.ParticleTypes;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayDeque;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

final class RiftWalk extends JieRework.Art {
    private static final Identifier SPEED = Identifier.fromNamespaceAndPath("myriad", "jie_rift");
    RiftWalk(Definition def) { super(def); }

    @Override public int cooldownTicks(Cast c) { return 0; }
    @Override public boolean canRelease(Cast c) {
        return SolitarySky.layer(c.player)==null && super.canRelease(c) && c.data.getBuff("g1_root") == 0 && legal(c.player, c.player.position());
    }

    @Override public void release(Cast c) {
        var state = JieState.of(c.player);
        state.casting = true;
        com.myriad.character.ability.AbilityVisuals.emit(c,6,c.player.position(),c.player.position().add(c.forward(1)),1.35,11,9,false);
        JieAudio.pose(c.player,Move.STEP,9);
        JieAudio.play(c.player,"enter",.62f,1f);
        JieAudio.voice(c.player,"pass");
        c.actionWhile(6, progress -> {
            // A stale entry must never replace the current trip or its exit.
            if (JieState.find(c.player) != state || state.trip != null) return false;
            if (c.data.getBuff("g1_root") > 0 || c.data.getBuff("g1_stun") > 0
                    || SilenceSystem.isSilenced(c.player) || !legal(c.player, c.player.position())) {
                state.casting = false;
                if (!TrainingMode.isNoMana(c.player)) c.data.setMana(c.data.getMana() + manaCost(c.rank) / 2);
                if (!TrainingMode.isNoCooldown(c.player)) c.data.setCooldown(getId(), 100);
                PlayerDataProvider.syncToClient(c.player);
                return false;
            }
            if (progress < 6) return true;
            state.casting = false;
            if (c.now() >= state.comboUntil) state.step = 0;
            JieState.changeLayer(c.player);
            emitLayerVfx(c,6,c.player.position(),c.player.position().add(c.forward(1)),1.35,12,8);
            JieAudio.play(c.player,"tear",.50f,1.18f);
            emitRiftSparks(c.player,c.player.position(),false);
            state.trip = new Trip(c,false);
            return false;
        });
    }

    @Override public boolean recastAvailable(Cast c) {
        return JieState.of(c.player).trip != null || SolitarySky.layer(c.player)!=null;
    }

    @Override public void recast(Cast c) {
        var p=c.player;
        var state=JieState.of(p);
        var trip=state.trip;
        if (trip!=null) {
            if (trip.exit==null && (!trip.inner || c.now()>=trip.expires-15) && legal(p,p.position())) trip.beginExit();
            return;
        }
        var room=SolitarySky.layer(p);
        if (room==null || room.owner!=p || room.used || state.casting || !legal(p,p.position())) return;
        room.used=true;
        c.data.setBuff("jie_used",(int)(room.end-c.now()));
        JieState.changeLayer(p);
        if (c.now()>=state.comboUntil) state.step=0;
        state.trip=new Trip(c,true);
    }

    static boolean canOpen(Cast c) {
        var s=JieState.of(c.player);
        return !s.casting && (s.trip==null || !s.trip.inner && s.trip.exit==null && legal(c.player,c.player.position()));
    }

    static boolean exitFor(Cast c, Runnable action) {
        var trip=JieState.of(c.player).trip;
        if(trip==null)return false;
        if (trip.exit != null) return true; // Never replace an accepted exit.
        trip.bound=c;
        trip.onReturn=action;
        trip.beginExit();
        return true;
    }

    static void reward(ServerPlayer p, JieState s) {
        var d=PlayerDataProvider.get(p);
        s.crescentUntil=DuelClock.now(p)+60;
        s.comboUntil=s.crescentUntil;
        d.setBuff("jie_crescent",60);
        JieAudio.pose(p,Move.ECHO,11);
        JieAudio.play(p,"emerge",.68f,1f);
        if(s.step==2)d.setBuff("jie_third",60);
        SilverWake.leave(p);
        var exitCast = com.myriad.character.ability.AbilityRuntime.context(p, com.myriad.character.FirstGroupSkills.node("jie", 3));
        emitLayerVfx(exitCast, 6, p.position(), p.position().add(exitCast.forward(1)), 1.55, 33, 13);
        emitRiftSparks(p, p.position(), true);
        PlayerDataProvider.syncToClient(p);
    }

    private static void emitRiftSparks(ServerPlayer p, Vec3 at, boolean emerge) {
        var level = p.level();
        var layer = SolitarySky.layer(p);
        int count = emerge ? 14 : 10;
        for (int i = 0; i < count; i++) {
            double a = i * (2 * Math.PI / count);
            double r = emerge ? 0.55 + (i % 3) * 0.42 : 0.95;
            double ox = Math.cos(a) * r, oz = Math.sin(a) * r;
            double y = emerge ? 0.35 + (i % 4) * 0.48 : 0.40 + (i % 3) * 0.55;
            var type = (i % 2 == 0) ? ParticleTypes.END_ROD : ParticleTypes.REVERSE_PORTAL;
            double vx = emerge ? Math.cos(a) * 0.08 : -Math.cos(a) * 0.05;
            double vy = emerge ? 0.06 + (i % 3) * 0.03 : 0.04;
            double vz = emerge ? Math.sin(a) * 0.08 : -Math.sin(a) * 0.05;
            for (var viewer : level.players()) {
                if (SolitarySky.layer(viewer) == layer && viewer.distanceToSqr(at) <= 48 * 48
                        && (viewer == p || !VisionSystem.tactical(p) || VisionSystem.canSeePosition(viewer, at))) {
                    level.sendParticles(viewer, type, false, false, at.x + ox, at.y + y, at.z + oz,
                            1, vx, vy, vz, 0.06);
                }
            }
        }
    }

    /** Send a world-anchored Jie VFX packet to viewers on the same layer even while Jie is hidden in the rift. */
    static void emitLayerVfx(Cast c, int kind, Vec3 from, Vec3 to, double radius, double angle, int life) {
        var packet = new com.myriad.network.payload.AbilityVfxPayload(c.player.getId(), -1, 16, c.skill.index(),
                kind, from, to, (float) radius, (float) angle, life, c.wallTime(), false, 0);
        if (!packet.valid()) return;
        double limit = Math.pow(48 + radius, 2);
        var layer = SolitarySky.layer(c.player);
        for (var viewer : c.player.level().players()) {
            if (SolitarySky.layer(viewer) != layer) continue;
            if (viewer.distanceToSqr(from) > limit && viewer.distanceToSqr(to) > limit) continue;
            if (viewer == c.player || VisionSystem.canSeePosition(viewer, from))
                com.myriad.network.Packets.sendToPlayer(viewer, packet);
        }
    }

    static boolean legal(ServerPlayer p, Vec3 where) {
        var box = p.getBoundingBox().move(where.subtract(p.position())).deflate(.001);
        return SolitarySky.inside(p,where) && p.level().getWorldBorder().isWithinBounds(box)
                && !p.level().getBlockCollisions(p, box).iterator().hasNext();
    }

    static boolean forbidden(ServerPlayer p, Vec3 where) {
        var box = p.getBoundingBox().move(where.subtract(p.position())).deflate(.001);
        if (!SolitarySky.inside(p,where) || !p.level().getWorldBorder().isWithinBounds(box) || box.minY < p.level().getMinY()
                || box.maxY > p.level().getMaxY() + 1) return true;
        for (var pos : BlockPos.betweenClosed(box)) {
            var block = p.level().getBlockState(pos);
            if (block.is(Blocks.BARRIER) || block.is(Blocks.BEDROCK) || block.is(Blocks.END_PORTAL)
                    || block.is(Blocks.NETHER_PORTAL)) return true;
        }
        return false;
    }

    static final class Trip {
        final Cast c;
        ServerPlayer p;
        final long expires;
        final ArrayDeque<Vec3> trail = new ArrayDeque<>();
        Vec3 exit, velocity;
        JieState.RiftCue ripple, breath;
        long restore;
        final net.minecraft.server.level.ServerLevel level;
        float fall;

        final boolean inner;
        Runnable onReturn;
        Cast bound;
        Trip(Cast c,boolean inner) {
            this.inner=inner;
            this.c = c;
            p = c.player;
            level = p.level();
            expires = c.now() + (inner ? 20 : 80 + 30L * (c.rank - 1));
            trail.push(p.position());
            double speed = inner && c.data.skillLevel(c.skill.getId())==0 ? 0 : .05 * (1 + c.rank);
            if (inner) speed /= 1 + .05 * (1 + SolitarySky.layer(p).c.rank);
            p.getAttribute(Attributes.MOVEMENT_SPEED).addOrUpdateTransientModifier(new AttributeModifier(
                    SPEED, speed, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            c.data.setBuff("jie_rift", (int)(expires - c.now()) + (inner ? 4 : 8));
            if (inner) {
                emitLayerVfx(c, 6, p.position(), p.position().add(c.forward(1)), 1.25, 11, 7);
                emitLayerVfx(c, 6, p.position(), p.position().add(c.forward(1)), 1.25, 12, 8);
                JieAudio.play(p, "tear", .50f, 1.18f);
                emitRiftSparks(p, p.position(), false);
            }
            PlayerDataProvider.syncToClient(p);
        }

        private Vec3 fallback() {
            while (!trail.isEmpty() && !legal(p, trail.peek())) trail.pop();
            if (!trail.isEmpty()) return trail.peek();
            var spawn = level.getRespawnData().pos();
            return Vec3.atBottomCenterOf(spawn);
        }

        void beginExit() {
            JieAudio.play(p,"return",.64f,1f);
            exit = legal(p, p.position()) ? p.position() : fallback();
            velocity = p.getDeltaMovement();
            fall = (float)p.fallDistance;
            int warning=inner?4:8;
            restore = c.now() + warning;
            p.teleportTo(exit.x, exit.y, exit.z);
            c.data.setBuff("jie_rift", warning);
            c.data.setBuff("jie_return", warning);
            // The returning player's mesh is still hidden by fog. Emit the dedicated imploding tear telegraph independently.
            emitLayerVfx(c, 6, exit, exit.add(c.forward(1)), 1.45, 22, warning);
            for (int i = 0; i < 10; i++) {
                double angle = i * (2 * Math.PI / 10);
                var pt = i % 3 == 0 ? ParticleTypes.END_ROD : ParticleTypes.REVERSE_PORTAL;
                double rad = i % 3 == 0 ? 0.35 : 1.35;
                for (var viewer : level.players()) {
                    if (SolitarySky.layer(viewer) == SolitarySky.layer(p)
                            && (viewer == p || !VisionSystem.tactical(p) || VisionSystem.canSeePosition(viewer, exit)))
                        level.sendParticles(viewer,pt,false,false,exit.x+Math.cos(angle)*rad,
                                exit.y+.25+(i%3)*.45,exit.z+Math.sin(angle)*rad,1,0,.05,0,.03);
                }
            }
            PlayerDataProvider.syncToClient(p);
        }

        private void emitBaseBreath(long now) {
            if (inner || SolitarySky.layer(p) != null || now % 24 != 0) return;
            double range = 5.0;
            var nearest = p.level().players().stream()
                    .filter(t -> t != p && t.isAlive() && !t.isSpectator() && t.getHealth() < t.getMaxHealth()
                            && p.distanceToSqr(t) <= range * range && !JieState.isolated(t)
                            && com.myriad.game.training.TrainingGround.mayInteract(p, t)
                            && !com.myriad.combat.SkillTargets.sameTeam(p, t))
                    .min(java.util.Comparator.comparingDouble(t -> t.distanceToSqr(p))).orElse(null);
            if (nearest == null) return;
            var at = nearest.getEyePosition();
            double angle = Math.rint(Math.atan2(at.z - p.getZ(), at.x - p.getX()) * 4 / Math.PI) * Math.PI / 4;
            float volume = (float) ((1 - p.distanceTo(nearest) / (range + 1))
                    * (JieCombat.sight(p, p.getEyePosition(), at) ? 1 : .4));
            breath = new JieState.RiftCue(p.position().add(2 * Math.cos(angle), 0, 2 * Math.sin(angle)), now, false);
            p.connection.send(new net.minecraft.network.protocol.game.ClientboundSoundPacket(
                    net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.PLAYER_BREATH),
                    SoundSource.PLAYERS, p.getX() + 2 * Math.cos(angle), p.getEyeY(), p.getZ() + 2 * Math.sin(angle),
                    volume, .78f, p.getRandom().nextLong()));
        }

        void tick(JieState state, long now) {
            if (level != p.level()) { JieState.clear(p); return; }
            emitBaseBreath(now);
            if (exit == null && now >= expires) beginExit();
            if (exit == null) {
                if (legal(p, p.position())) {
                    if (trail.isEmpty() || trail.peek().distanceToSqr(p.position()) > .01) trail.push(p.position());
                } else if (forbidden(p, p.position())) {
                    var safe = fallback();
                    p.teleportTo(safe.x, safe.y, safe.z);
                }
                return;
            }
            if (!legal(p, exit)) {
                exit = fallback();
                if (bound != null && bound.skill instanceof MoonHook) {
                    // Q2 paid nothing. Cancel the mark without refunding the first hit.
                    if (state.hook != null) state.hook.finish(state);
                    bound = null;
                    onReturn = null;
                }
                if(bound!=null) {
                    if(!TrainingMode.isNoMana(p)) c.data.setMana(Math.min((float)p.getAttributeValue(
                            com.myriad.registry.ModAttributes.MAX_MANA), c.data.getMana()+bound.skill.manaCost(bound.rank)));
                    c.data.setCooldown(bound.skill.getId(),0);
                    bound=null;
                    onReturn=null;
                }
            }
            if (p.position().distanceToSqr(exit) > .00001) p.teleportTo(exit.x, exit.y, exit.z);
            p.setDeltaMovement(Vec3.ZERO);
            if (now < restore) return;
            close();
            state.trip = null;
            if (!inner && !TrainingMode.isNoCooldown(p))
                c.data.setCooldown(c.skill.getId(), AbilityRuntime.effectiveCooldownTicks(p, c.data, c.skill.getCooldownTicks(c.rank)));
            p.setDeltaMovement(velocity);
            p.fallDistance = fall;
            p.syncVelocity = true;
            reward(p,state);
            if (onReturn!=null) onReturn.run();
        }

        void close() {
            p.getAttribute(Attributes.MOVEMENT_SPEED).removeModifier(SPEED);
            if (p.level() == level && !p.isRemoved() && !legal(p, p.position())) {
                var safe = fallback();
                p.teleportTo(safe.x, safe.y, safe.z);
            }
            c.data.setBuff("jie_rift", 0);
            c.data.setBuff("jie_return", 0);
        }
    }
}
