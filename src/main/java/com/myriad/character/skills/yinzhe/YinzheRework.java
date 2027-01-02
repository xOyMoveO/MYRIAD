package com.myriad.character.skills.yinzhe;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.DamageCalc.Kind;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

public final class YinzheRework {
    private YinzheRework() {}
    public static final int DEVOUR_DELAY_TICKS = 9;
    private static final AbilityDamageFormula SWEEP=AbilityDamageFormula.physicalAttack(Kind.PHYSICAL,20,12,.55f)
            .segment("skill.myriad.damage.yinzhe_sweep",1);
    private static final AbilityDamageFormula THRUST=AbilityDamageFormula.physicalAttack(Kind.PHYSICAL,25,15,.70f)
            .segment("skill.myriad.damage.yinzhe_thrust",1);
    private static final AbilityDamageFormula LEAP=AbilityDamageFormula.physicalAttack(Kind.PHYSICAL,20,10,.55f)
            .segment("skill.myriad.damage.yinzhe_leap",1);
    private static final AbilityDamageFormula HEART=new AbilityDamageFormula(Kind.MAGIC,80,60,.80f,0,
            AbilityDamageFormula.Scaling.BONUS_PHYSICAL,1,"skill.myriad.damage.yinzhe_heart",1);


    public static AbilitySkill bind(AbilitySkill.Definition d) {
        return switch (d.index()) {
            case 0 -> new BoneVenom(d);
            case 1 -> new KindredSwarm(d);
            case 2 -> new Rend(d);
            case 3 -> new Command(d);
            case 4 -> new Pounce(d);
            case 5 -> new Molt(d);
            case 6 -> new Devour(d);
            case 7 -> new Hive(d);
            default -> throw new IllegalArgumentException(d.id());
        };
    }

    private abstract static class Art extends AbilitySkill {
        Art(Definition d) { super(d); }
        @Override public java.util.List<AbilityDamageFormula> damageFormulas() {
            return switch(index()) {
                case 2 -> java.util.List.of(SWEEP,THRUST);
                case 4 -> java.util.List.of(LEAP);
                case 6 -> java.util.List.of(HEART);
                default -> java.util.List.of();
            };
        }
        @Override public float manaCost(int rank) {
            int i=Math.clamp(rank,1,maxRank())-1;
            return switch (index()) {
                case 2 -> new int[]{40,44,48,52,55}[i];
                case 3 -> new int[]{35,39,43,47,50}[i];
                case 4 -> new int[]{45,48,50,53,55,58,60}[i];
                case 5 -> new int[]{50,53,55,58,60,63,65}[i];
                default -> getManaCost();
            };
        }
        @Override public void interruptedWindup(Cast c) {
            if (isUltimate() && !TrainingMode.isNoCooldown(c.player) && GuState.active(c.player))
                c.data.setCooldown(getId(),160);
        }
        @Override public boolean hasOwnCastSound() { return true; }
        @Override public void present(Cast c) { GuVisuals.cast(c); }
    }
    static final class BoneVenom extends Art {
        BoneVenom(Definition d) { super(d); }
        static int reduction(int rank) { return 2*rank; }
        static float onMother(int rank) { return .04f+.04f*rank; }
        @Override public void release(Cast c) {}
    }
    static final class KindredSwarm extends Art {
        KindredSwarm(Definition d) { super(d); }
        static float recovery(int rank) { return .0075f + .0025f * rank; }
        static float resonance(int rank) { return .10f + .02f * rank; }
        @Override public void release(Cast c) {}
    }
    private static final class Rend extends Art {
        Rend(Definition d) { super(d); }
        @Override public int commitWindupTicks() { return 5; }
        @Override public void preparing(Cast c) {
            GuVisuals.pose(c.player, com.myriad.network.payload.WeaponPosePayload.Move.CLEAVE_READY, 5);
        }
        @Override public void release(Cast c) {
            var x = GuState.of(c.player);
            c.offensiveAction();
            x.qUntil = c.now() + 60;
            c.buff("yz_chain", 60);
            AbilityVisuals.arc(c, c.player.position(), 4, 126);
            boolean hitAny = false;
            for (var t : c.enemies(c.player.position(), 4)) if (x.inArc(c, t)) {
                int n = c.player.distanceToSqr(t) >= 9 ? 3 : 2;
                if (GuState.strike(c, t, SWEEP.value(c), Kind.PHYSICAL)) {
                    hitAny = true;
                    x.apply(c, t, n, true, true);
                }
            }
            if (hitAny) GuVisuals.contact(c.player, 65);
        }
        @Override public boolean recastAvailable(Cast c) { return GuState.of(c.player).qUntil > c.now(); }
        @Override public void recast(Cast c) {
            var x = GuState.of(c.player);
            c.offensiveAction();
            x.qUntil = 0;
            c.buff("yz_chain", 0);
            boolean pierce = x.transformed();
            GuVisuals.sound(c, "thrust", .64f, pierce ? .95f : 1.04f);
            GuVisuals.pose(c.player, com.myriad.network.payload.WeaponPosePayload.Move.NEEDLE, 9);
            c.buff("yz_motion_2", 9);
            AbilityVisuals.arc(c, c.player.position(), pierce ? 4.4 : 4.0, pierce ? 46 : 34);
            AbilityRuntime.recordInputRecovery(c.player);
            java.util.function.Consumer<LivingEntity> strike = t -> {
                boolean deep = x.layers(t) >= 10;
                if (GuState.strike(c, t, THRUST.value(c), Kind.PHYSICAL)) {
                    GuVisuals.contact(c.player, 75);
                    AbilityVisuals.burst(c, t.position().add(0, .75, 0), 1.0);
                    x.apply(c, t, 3, true, true);
                    if (deep) c.slow(t, .25f, 20);
                }
            };
            if (pierce) c.actionDash(c.forward(4), 4, .62, (t, ignored) -> strike.accept(t), () -> {}, false, false);
            else c.actionDashFirst(c.forward(4), 4, .62, strike, () -> {});
        }
    }

    static boolean transferAllowed(GuState x, LivingEntity t) {
        var v = x.hosts.get(t);
        return v != null && !x.swarm() && x.motherCount(false) == 1 && x.layers(t) == 14 && v.protectedUntil <= x.now();
    }
    private static final class Command extends Art {
        Command(Definition d) { super(d); }
        @Override public boolean canRelease(Cast c) {
            var x = GuState.of(c.player);
            var t = GuState.target(c, c.player.isShiftKeyDown() ? 4 : 7);
            if (x.wStart >= 0 || t == null) return false;
            if (c.player.isShiftKeyDown()) {
                return c.hero(t) && (x.layers(t) == 15 || transferAllowed(x, t));
            }
            return x.layers(t) >= 10 || x.layers(t) > 0 && t.distanceToSqr(c.player) <= 16;
        }
        @Override public void release(Cast c) {
            var x = GuState.of(c.player);
            if (c.player.isShiftKeyDown()) {
                var to = GuState.target(c, 4);
                var next = x.hosts.get(to);
                if (to != null && next != null && next.mature()) {
                    // Inspect Mother-Gu remaining lifetime without spending mana or cooldown.
                    if (!TrainingMode.isNoMana(c.player)) c.data.setMana(c.data.getMana() + c.skill.manaCost(c.rank));
                    c.data.setCooldown(c.skill.getId(), 0);
                    String sec = String.format(java.util.Locale.ROOT, "%.1f", Math.max(0, next.expires - c.now()) / 20.0);
                    c.player.sendSystemMessage(net.minecraft.network.chat.Component.translatable(
                            "hud.myriad.yinzhe.mother_time", sec), true);
                    PlayerDataProvider.syncToClient(c.player);
                    return;
                }
                for (var e : x.hosts.entrySet()) if (e.getValue().mature() && c.hero(e.getKey())) {
                    c.offensiveAction();
                    var old = e.getValue();
                    old.layers = 8;
                    old.refresh(c.now());
                    next.layers = 15;
                    next.expires = Math.min(c.now() + 120, old.expires + 20);
                    GuVisuals.mark(c, e.getKey(), 8);
                    GuVisuals.mark(c, to, 15);
                    GuVisuals.sound(c, "transfer", .62f, 1f);
                    GuVisuals.pose(c.player, com.myriad.network.payload.WeaponPosePayload.Move.ECHO, 9);
                    c.trail(e.getKey().getEyePosition(), to.getEyePosition());
                    return;
                }
                return;
            }
            x.wStart = c.now();
            x.wTarget = GuState.target(c, 7);
            x.releasedW = false;
            c.buff("yz_hook", 7);
            GuVisuals.pose(c.player, com.myriad.network.payload.WeaponPosePayload.Move.FOLLOW_READY, 7);
        }
    }
    public static void releaseKey(ServerPlayer player) {
        if (!GuState.active(player)) return;
        var x = GuState.of(player);
        if (x.wStart >= 0) x.releasedW = true;
    }
    private static void pullHost(Cast c, GuState x, LivingEntity host, double maxPull) {
        if (host instanceof ServerPlayer sp) {
            var d = PlayerDataProvider.get(sp);
            if (d.getBuff("g1_unstoppable") > 0 || d.getBuff("g1_control_immune") > 0) return;
        }
        if (!KnockbackBuffer.allow(host)) return;
        Vec3 delta = c.player.position().subtract(host.position()).multiply(1, 0, 1);
        double dist = delta.length();
        double pullDist = Math.max(0, Math.min(dist - 1.35, maxPull));
        if (pullDist <= 0.05) return;
        Vec3 step = delta.scale(pullDist / (dist * 4.0));
        x.lesson(3);
        c.repeat(4, 1, tick -> {
            if (!GuState.alive(host) || !c.enemy(host) || host.level() != c.player.level()) return;
            Vec3 remain = c.player.position().subtract(host.position()).multiply(1, 0, 1);
            if (remain.lengthSqr() <= 1.69) return;
            if (host.level().noCollision(host, host.getBoundingBox().move(step))) {
                Vec3 next = host.position().add(step);
                host.teleportTo(next.x, next.y, next.z);
                com.myriad.game.realm.SkyDescent.displaced(c.player,host);
            }
        });
    }
    static void resolveW(Cast c, GuState x) {
        boolean held = c.now() - x.wStart >= 7;
        boolean interrupted = c.data.getBuff("g1_stun") > 0 ||
                com.myriad.combat.effect.SilenceSystem.isSilenced(c.player);
        if (!held && !x.releasedW && !interrupted) return;
        var initial = x.wTarget;
        x.wStart = -1;
        x.wTarget = null;
        c.buff("yz_hook", 0);
        if (interrupted) {
            GuVisuals.pose(c.player, com.myriad.network.payload.WeaponPosePayload.Move.RELAX, 3);
            return;
        }
        var aimed = GuState.target(c, held ? 7 : 4);
        var t = (aimed != null && x.layers(aimed) >= (held ? 10 : 1)) ? aimed : initial;
        if (!GuState.alive(t) || !c.enemy(t) || !c.canAcquire(t) || x.layers(t) < (held ? 10 : 1)
                || t.distanceToSqr(c.player) > (held ? 49 : 16)) {
            if (!TrainingMode.isNoMana(c.player)) c.data.setMana(c.data.getMana() + c.skill.manaCost(c.rank));
            c.data.setCooldown(c.skill.getId(), 0);
            PlayerDataProvider.syncToClient(c.player);
            return;
        }
        if (held) {
            c.offensiveAction();
            GuVisuals.sound(c, "chain", .64f, 1.0f);
            GuVisuals.pose(c.player, com.myriad.network.payload.WeaponPosePayload.Move.PURSUE, 12);
            double speed = 1.0 / com.myriad.combat.HeroProjectileTuning.SPEED; // 20 blocks/s exact
            c.actionProjectileToFirst(7, speed, .35, (host, point) -> {
                var v = x.hosts.get(host);
                if (v == null || v.layers < 10) return;
                boolean mature = v.mature();
                v.layers = mature ? 10 : v.layers - 3;
                v.refresh(c.now());
                GuVisuals.mark(c, host, v.layers);
                GuVisuals.sound(c, "chain", .55f, 1.22f);
                GuVisuals.contact(c.player, 75);
                c.trail(host.getEyePosition(), c.player.getEyePosition());
                AbilityVisuals.burst(c, point, mature ? 1.35 : 0.95);
                pullHost(c, x, host, mature ? 3.5 : 2.5);
                if (mature) x.spreadFromHook(c, host);
            });
            return;
        }
        c.offensiveAction();
        boolean enterTransform = x.consumeReadyTransform(c.hero(t));
        var v = x.hosts.get(t);
        boolean mature = v.mature();
        int n = Math.min(5, v.layers);
        v.layers = mature ? 0 : v.layers - n;
        GuVisuals.mark(c, t, v.layers);
        GuVisuals.sound(c, "drain", mature ? .70f : .60f, mature ? .94f : 1.05f);
        GuVisuals.pose(c.player, com.myriad.network.payload.WeaponPosePayload.Move.ECHO, 9);
        if (GuState.consumingHit(c, t, 5 + 10 * c.rank + .10f * n * c.totalPhysicalAttack + .15f * c.totalSpellPower, mature, false)) {
            GuVisuals.contact(c.player, mature ? 85 : 55);
        }
        c.trail(t.getEyePosition(), c.player.getEyePosition());
        AbilityVisuals.burst(c, t.position().add(0, .75, 0), mature ? 1.3 : .85);
        if (c.hero(t) || Venom.boss(t)) {
            float hp = c.player.getHealth(), missing = c.player.getMaxHealth() - hp;
            float scale = Venom.boss(t) ? .5f : 1;
            float amount = mature ? (.12f * missing + .4f * c.bonusPhysicalAttack) * (x.swarm() ? .8f : 1) :
                    n * (.008f * missing + .04f * c.bonusPhysicalAttack);
            c.heal(c.player, amount * scale);
            if (mature) {
                x.line("recall");
                if (c.player.getHealth() > hp) x.lesson(4);
                x.gain(20 * scale);
            }
            if (x.transformed() && c.player.getHealth() > hp) c.shield(c.player, (c.player.getHealth() - hp) * .5f, 40);
        }
        if (enterTransform) x.transform(0, 120);
    }

    private static final class Pounce extends Art {
        Pounce(Definition d) { super(d); }
        @Override public boolean canRelease(Cast c) { return c.data.getBuff("g1_root")==0; }
        @Override public void release(Cast c) { leap(c,false); }
        @Override public boolean recastAvailable(Cast c) { return GuState.of(c.player).leapUntil>c.now(); }
        @Override public void recast(Cast c) {
            GuState.of(c.player).leapUntil=0;
            c.buff("yz_jump",0);
            GuVisuals.sound(c, "leap", .60f, 1.15f);
            GuVisuals.pose(c.player, com.myriad.network.payload.WeaponPosePayload.Move.STEP, 9);
            leap(c,true);
        }
        private void leap(Cast c,boolean again) {
            var x=GuState.of(c.player);
            c.offensiveAction();
            var aim=GuState.target(c,7);
            double distance=again?3:aim!=null && c.hero(aim) && x.layers(aim)>=10?7:5;
            var origin=c.player.position();
            boolean cloud=x.transformed();
            c.actionDashFirst(c.forward(distance),6,.7,t->{
                boolean mature = x.layers(t) == 15;
                float damage = LEAP.value(c) * (again ? .5f : 1);
                if (!GuState.strike(c, t, damage, Kind.PHYSICAL)) return;
                GuVisuals.contact(c.player, 75);
                AbilityVisuals.burst(c, t.position().add(0, .75, 0), 1.15);
                x.apply(c, t, 2, true, true);
                if (mature && !again) {
                    x.leapUntil = c.now() + 40;
                    c.buff("yz_jump", 40);
                }
            },()->{
                if (!cloud) return;
                var at=origin.lerp(c.player.position(),.5);
                AbilityVisuals.field(c,at,1.5,40);
                c.whileActive(40,age->{
                    if (age%20==0) for(var t:c.enemies(at,1.5)) x.apply(c,t,1,false);
                    return true;
                });
            });
        }
    }

    private static final class Molt extends Art {
        Molt(Definition d) { super(d); }
        @Override public void release(Cast c) {
            var x = GuState.of(c.player);
            x.shellUntil = c.now() + 50;
            c.buff("yz_shell", 50);
            AbilityVisuals.following(c, AbilityVfxGeometry.SHIELD, c.player, 1.35, 360, 50);
            c.shield(c.player, 25 + 15 * c.rank + .08f * c.player.getMaxHealth(), 50, () -> {}, source -> {
                if (!(source.getEntity() instanceof LivingEntity t) || source.getDirectEntity() != t
                        || !c.hero(t) || !c.enemy(t) || t.distanceToSqr(c.player) > 25) return;
                var v = x.hosts.get(t);
                if (v != null && v.counter > c.now()) return;
                x.apply(c, t, 1, false, false);
                c.trail(c.player.getEyePosition(), t.getEyePosition());
                if (x.hosts.containsKey(t)) x.hosts.get(t).counter = c.now() + 12;
            });
        }
        @Override public boolean recastAvailable(Cast c) { return GuState.of(c.player).shellUntil > c.now() && c.ownShield(c.player); }
        @Override public void recast(Cast c) {
            var x = GuState.of(c.player);
            x.shellUntil = 0;
            c.buff("yz_shell", 0);
            GuVisuals.sound(c, "shell", .58f, 1.24f);
            GuVisuals.pose(c.player, com.myriad.network.payload.WeaponPosePayload.Move.CLOSE_FIELD, 7);
            ModShieldSystem.removeSource(c.player, getId() + "/" + c.player.getUUID());
            AbilityRuntime.cleanseSlows(c.player);
            if (x.transformed()) x.shedUntil = c.now() + 20;
        }
    }
    static void shellTick(Cast c, GuState x) {
        boolean expired = c.now() >= x.shellUntil;
        if (!expired && c.ownShield(c.player)) return;
        x.shellUntil = 0;
        c.buff("yz_shell", 0);
        if (x.transformed()) x.shedUntil = c.now() + 20;
        GuVisuals.sound(c, "shell_burst", .68f, expired ? 1.0f : 1.14f);
        AbilityVisuals.burst(c, c.player.position().add(0, .6, 0), expired ? 3 : 4);
        if (expired) {
            for (var t : c.enemies(c.player.position(), 3))
                if (GuState.strike(c, t, 10 + 10 * c.rank + .4f * c.bonusPhysicalAttack + .2f * c.totalSpellPower, Kind.MAGIC))
                    x.apply(c, t, 2, false, false);
        } else {
            c.enemies(c.player.position(), 4).stream()
                    .filter(t -> c.player.hasLineOfSight(t) && c.canAcquire(t))
                    .limit(3)
                    .forEach(t -> {
                        c.trail(c.player.getEyePosition(), t.getEyePosition());
                        x.apply(c, t, 3, false, false);
                    });
        }
    }

    private static final class Devour extends Art {
        Devour(Definition d) { super(d); }

        @Override public boolean canRelease(Cast c) {
            var t = GuState.target(c, 5);
            if (!GuState.alive(t) || !c.hero(t) || t.distanceToSqr(c.player) > 25
                    || GuState.of(c.player).layers(t) < 5) return false;
            if (c.accepted()) c.memory().target = t.getUUID();
            return true;
        }

        @Override public void present(Cast c) {
            GuVisuals.sound(c, "devour_lock", .66f, 1f);
            GuVisuals.pose(c.player, com.myriad.network.payload.WeaponPosePayload.Move.LINE_READY, DEVOUR_DELAY_TICKS);
        }

        @Override public void release(Cast c) {
            var id = c.memory().target;
            if (id == null || !(c.player.level().getEntity(id) instanceof LivingEntity host)) return;
            var venom = GuState.of(c.player).hosts.get(host);
            if (venom == null) return;
            int layers = venom.layers;
            venom.layers = 0;
            c.offensiveAction();
            GuVisuals.mark(c, host, 0);
            AbilityVisuals.warning(c, host.position(), 1.35, DEVOUR_DELAY_TICKS);
            // Control can end the casting pose, but the venom is already committed to this host.
            c.windup(DEVOUR_DELAY_TICKS, 0, () -> {});
            c.actionLater(DEVOUR_DELAY_TICKS, () -> {
                if (c.player.level().getEntity(id) instanceof LivingEntity t && GuState.alive(t)
                        && c.hero(t) && com.myriad.combat.SkillTargets.enemy(c.player, t)) {
                    detonate(c, t, layers);
                }
            });
        }

        private static void detonate(Cast c, LivingEntity t, int n) {
            var x = GuState.of(c.player);
            boolean enterTransform = x.consumeReadyTransform(true);
            x.line("burst");
            GuVisuals.cast(c);
            float damage = HEART.value(c) + n * (3 + 2 * c.rank);
            if (n == 15) damage += (.06f + .02f * c.rank) * (Venom.hp(t, true) - Venom.hp(t, false));
            c.trail(c.player.getEyePosition(), t.getEyePosition());
            AbilityVisuals.burst(c, t.position().add(0, .8, 0), n == 15 ? 2.2 : 1.65);
            GuVisuals.contact(c.player, n == 15 ? 110 : 75);
            GuState.consumingHit(c, t, damage, n == 15, true);
            if (n == 15) {
                x.gain(x.rank("shigu") > 0 ? 20 : 15);
                if (!GuState.alive(t)) {
                    c.trail(t.getEyePosition(), c.player.getEyePosition());
                    c.heal(c.player, .15f * (c.player.getMaxHealth() - c.player.getHealth()));
                } else GuBeetle.hatch(c, t);
            }
            if (enterTransform) x.transform(0, 120);
        }
    }
    private static final class Hive extends Art {
        Hive(Definition d) { super(d); }
        @Override public int commitWindupTicks() { return 10; }
        @Override public void preparing(Cast c) {
            GuVisuals.sound(c, "shell", .64f, .78f);
            GuVisuals.pose(c.player, com.myriad.network.payload.WeaponPosePayload.Move.RECAST_LIFT, 10);
            AbilityVisuals.warning(c, c.player.position(), 6 + c.rank, 10);
        }
        @Override public void release(Cast c) {
            var x = GuState.of(c.player);
            c.offensiveAction();
            double fraction = x.transformed() ? Math.clamp((x.formUntil - c.now()) / 120.0, 0.0, 1.0)
                    : Math.clamp(x.power / 100.0, 0.0, 1.0);
            x.transform(c.rank, 100 + 20 * c.rank + (int) Math.round(60 * fraction));
        }
    }
}
