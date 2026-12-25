package com.myriad.character.skills.jie;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.core.particles.ParticleTypes;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayDeque;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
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
        c.actionWhile(6, progress -> {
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
        trip.bound=c;
        trip.onReturn=action;
        trip.beginExit();
        return true;
    }

    static void reward(ServerPlayer p, JieState s) {
        var d=PlayerDataProvider.get(p);
        s.crescentUntil=p.level().getGameTime()+60;
        s.comboUntil=s.crescentUntil;
        d.setBuff("jie_crescent",60);
        if(s.step==2)d.setBuff("jie_third",60);
        SilverWake.leave(p);
        PlayerDataProvider.syncToClient(p);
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
        final ServerPlayer p;
        final long expires;
        final ArrayDeque<Vec3> trail = new ArrayDeque<>();
        Vec3 exit, velocity, wallPosition;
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
            p.getAttribute(Attributes.MOVEMENT_SPEED).addTransientModifier(new AttributeModifier(
                    SPEED, speed, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            c.data.setBuff("jie_rift", (int)(expires - c.now()) + (inner ? 4 : 8));
            PlayerDataProvider.syncToClient(p);
        }

        private Vec3 fallback() {
            while (!trail.isEmpty() && !legal(p, trail.peek())) trail.pop();
            if (!trail.isEmpty()) return trail.peek();
            var spawn = level.getRespawnData().pos();
            return Vec3.atBottomCenterOf(spawn);
        }

        void beginExit() {
            exit = legal(p, p.position()) ? p.position() : fallback();
            velocity = p.getDeltaMovement();
            fall = (float)p.fallDistance;
            int warning=inner?4:bound!=null && bound.skill.isUltimate()?14:8;
            restore = c.now() + warning;
            p.teleportTo(exit.x, exit.y, exit.z);
            c.data.setBuff("jie_rift", warning);
            c.data.setBuff("jie_return", warning);
            // The returning player's mesh is still hidden by fog. The warning must be visible independently.
            for (int i = 0; i <= 22; i++) {
                double angle = i * Math.PI / 22;
                for (var viewer : level.players()) {
                    if (SolitarySky.layer(viewer) == SolitarySky.layer(p))
                        level.sendParticles(viewer,ParticleTypes.END_ROD,false,false,exit.x+Math.cos(angle)*1.25,
                                exit.y+.12,exit.z+Math.sin(angle)*1.25,1,0,0,0,0);
                }
            }
            PlayerDataProvider.syncToClient(p);
        }

        void tick(JieState state, long now) {
            if (level != p.level()) { JieState.clear(p); return; }
            if (exit == null && now >= expires) beginExit();
            if (exit == null) {
                if (wallPosition == null && legal(p, p.position())) trail.push(p.position());
                walkWall();
                return;
            }
            if (!legal(p, exit)) {
                exit = fallback();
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

        // Keep vanilla ground support. Only horizontal movement into solid walls is simulated here.
        private void walkWall() {
            var input = p.getLastClientInput();
            int f = (input.forward()?1:0) - (input.backward()?1:0);
            int l = (input.left()?1:0) - (input.right()?1:0);
            var ahead = c.forward(1);
            var dir = ahead.scale(f).add(ahead.z*l, 0, -ahead.x*l).normalize();
            double speed = .70 * 2.16 * p.getAttributeValue(Attributes.MOVEMENT_SPEED);
            // Inside a block the client can also advance. Integrate once from the last
            // authoritative wall position so client motion cannot double the intended speed.
            Vec3 from = wallPosition == null ? p.position() : wallPosition;
            Vec3 next = from.add(dir.scale(Math.min(.4, speed)));
            if (forbidden(p, next)) next = from;
            if (wallPosition == null && legal(p, from) && legal(p, next)) return;
            if (p.position().distanceToSqr(next) > .00001) p.teleportTo(next.x, next.y, next.z);
            wallPosition = legal(p, next) ? null : next;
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
