package com.myriad.character.skills.cendu;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.training.TrainingMode;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;

/** Isolated practice targets, tied to the player's ability lifecycle. */
public final class TideDrill {
    private TideDrill() {}

    public static LiteralArgumentBuilder<CommandSourceStack> command() {
        var cmd=Commands.literal("tide").requires(src -> src.getEntity() instanceof ServerPlayer p
                && TrainingMode.isEnabled(p) && CenduRework.holdsSpear(p));
        for(String mode:new String[]{"range","charge","perfect","strafe","group"}) {
            boolean charging=mode.equals("charge") || mode.equals("perfect");
            boolean group=mode.equals("group");
            double defaultDist=charging ? 5.1 : group ? 1.7 : 5.0;
            double minDist=charging ? 4.6 : group ? 1.0 : .25;
            double maxDist=group ? 3.0 : 7.0;
            var node=Commands.literal(mode)
                    .executes(ctx->start(ctx.getSource().getPlayerOrException(),mode,defaultDist,1))
                    .then(Commands.argument("distance",DoubleArgumentType.doubleArg(minDist,maxDist))
                            .executes(ctx->start(ctx.getSource().getPlayerOrException(),mode,
                                    DoubleArgumentType.getDouble(ctx,"distance"),1))
                            .then(Commands.argument("scale",DoubleArgumentType.doubleArg(.6,1.6))
                                    .executes(ctx->start(ctx.getSource().getPlayerOrException(),mode,
                                            DoubleArgumentType.getDouble(ctx,"distance"),
                                            DoubleArgumentType.getDouble(ctx,"scale")))));
            cmd.then(node);
        }
        return cmd;
    }

    private static void discardTracked(ServerPlayer p, AbilityRuntime.Memory memory) {
        if (memory.targets.isEmpty()) return;
        for (var id : java.util.List.copyOf(memory.targets.keySet())) {
            if (p.level().getEntity(id) instanceof LivingEntity target) {
                JiarenManager.discardPracticeTarget(p, target);
            }
        }
        memory.targets.clear();
    }

    public static int start(ServerPlayer p,String mode,double distance,double scale) {
        if (!TrainingMode.isEnabled(p) || !CenduRework.holdsSpear(p)) return 0;
        var c=AbilityRuntime.context(p,FirstGroupSkills.node("cendu",4));
        var forward=SpearCombat.aimFlat(c);
        var right=new Vec3(-forward.z,0,forward.x);
        Vec3 origin=p.position();
        var memory=c.memory("practice");
        int serial=++memory.count;
        discardTracked(p, memory);
        boolean charging=mode.equals("charge") || mode.equals("perfect");
        boolean group=mode.equals("group");
        double clampedScale=Math.clamp(scale,.6,1.6);
        double baseDist=charging ? (distance < 4.6 ? 5.1 : Math.min(7.0, distance))
                : group ? Math.clamp(distance,1.0,3.0) : Math.clamp(distance,.25,7.0);
        int count=group ? 3 : 1;
        var spawned=new java.util.ArrayList<net.minecraft.world.entity.npc.villager.Villager>(count);
        var positions=new java.util.ArrayList<Vec3>(count);
        var laterals=new double[count];
        for (int i=0;i<count;i++) {
            var dummy=JiarenManager.createPracticeTarget(p);
            if (dummy==null) {
                for (var prior : spawned) JiarenManager.discardPracticeTarget(p, prior);
                return 0;
            }
            dummy.getAttribute(Attributes.SCALE).setBaseValue(clampedScale);
            dummy.refreshDimensions();
            double along=group ? baseDist+i*1.5 : baseDist;
            double lateral=group ? (i-1)*1.25 : 0;
            var feet=origin.add(forward.scale(along+dummy.getBbWidth()*.5)).add(right.scale(lateral));
            var box=dummy.getBoundingBox().move(feet.subtract(dummy.position()));
            if (!p.level().noCollision(dummy,box) || !TideRange.clear(p,p.getEyePosition(),feet.add(0,1,0))) {
                JiarenManager.discardPracticeTarget(p, dummy);
                for (var prior : spawned) JiarenManager.discardPracticeTarget(p, prior);
                return 0;
            }
            dummy.setPos(feet);
            spawned.add(dummy);
            positions.add(feet);
            laterals[i]=lateral;
        }
        for (int i=0;i<spawned.size();i++) {
            var dummy=spawned.get(i);
            var feet=positions.get(i);
            double lateral=laterals[i];
            memory.targets.put(dummy.getUUID(),(long)serial);
            int[] braced={0};
            c.whileActive(600,age->{
                if (memory.count!=serial || dummy.isRemoved() || dummy.level()!=p.level()
                        || !TrainingMode.isEnabled(p) || !JiarenManager.ownedBy(p,dummy)) return false;
                if (age%8==0 && lateral==0) for(int n=1;n<=6;n++) {
                    var at=origin.add(forward.scale(n)).add(0,.08,0);
                    p.level().sendParticles(p,ParticleTypes.END_ROD,false,false,at.x,at.y,at.z,1,0,0,0,0);
                }
                if (charging) {
                    if (!c.guarding()) return true;
                    if (++braced[0] <= (mode.equals("perfect")?0:5)) return true;
                    var delta=forward.scale(-1.2);
                    if (!p.level().noCollision(dummy,dummy.getBoundingBox().expandTowards(delta))) return false;
                    if (c.practiceIntercept(dummy,delta)) return false;
                    dummy.move(MoverType.SELF,delta);
                    return braced[0]<10;
                }
                if (mode.equals("strafe")) {
                    var delta=right.scale(1.8*Math.sin(age*.1)-dummy.position().subtract(feet).dot(right));
                    dummy.move(MoverType.SELF,delta);
                }
                return true;
            }, () -> {
                if (memory.targets.remove(dummy.getUUID(), (long)serial)) {
                    JiarenManager.discardPracticeTarget(p, dummy);
                }
            });
        }
        return 1;
    }

    static void log(AbilityRuntime.Cast c, LivingEntity target, Vec3 at, TideRange.Zone zone, boolean basic) {
        if (!TrainingMode.isEnabled(c.player) || !JiarenManager.ownedBy(c.player,target)) return;
        double distance=c.player.getEyePosition().add(0,basic ? 0 : -.12,0).distanceTo(at);
        c.later(1,false,()->c.player.sendSystemMessage(Component.translatable("message.myriad.cendu_hit",
                Component.translatable("hud.myriad.tide."+zone.name().toLowerCase(java.util.Locale.ROOT)),
                format(distance),CenduTideCrests.crests(c.player),c.data.getCooldown(MeasureTide.ID))));
    }

    static void logCloseCrossing(AbilityRuntime.Cast c, LivingEntity target) {
        if (!TrainingMode.isEnabled(c.player) || !JiarenManager.ownedBy(c.player,target)) return;
        c.later(12,false,()->{
            if(target.isRemoved() || target.level()!=c.player.level()) return;
            var from=c.player.getEyePosition().add(0,-.12,0);
            var dir=target.position().subtract(c.player.position()).multiply(1,0,1).normalize();
            var actual=TideRange.surface(c.player,target.getBoundingBox(),from,from.add(dir.scale(7)),.4);
            if(actual!=null) c.player.sendSystemMessage(Component.translatable("message.myriad.cendu_error",
                    format(from.distanceTo(actual)),format(Math.abs(from.distanceTo(actual)-CloseCrossing.PERFECT_TIP_LINE))));
        });
    }

    private static String format(double n) { return String.format(java.util.Locale.ROOT,"%.3f",n); }
}
