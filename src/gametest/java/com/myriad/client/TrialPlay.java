package com.myriad.client;

import com.myriad.character.CharacterActions;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.SkillSystem;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.intro.Course.Step;
import com.myriad.game.intro.Trial;
import com.myriad.player.PlayerDataProvider;
import java.util.Set;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import static com.myriad.game.intro.Course.Step.*;

@SuppressWarnings("UnstableApiUsage")
final class TrialPlay {
    private final MinecraftServer server;
    private final ClientGameTestContext client;
    private TrialPlay(ClientGameTestContext client, MinecraftServer server) { this.server=server; this.client=client; }

    static void run(ClientGameTestContext client, MinecraftServer server,String route) {
        var play=new TrialPlay(client,server);
        if ("intro.sunset".equals(route)) play.sunset();
        else if ("intro.dew".equals(route)) play.dew();
        else if (route!=null && com.myriad.game.intro.Exercise.all().containsKey(route)) play.exercise(route);
        else play.thunder();
    }
    private void exercise(String id) {
        expect(DRILL);
        com.myriad.Myriad.LOGGER.info("[trial] playing {}",id);
        switch (id) {
            case "p01" -> {
                client.waitTicks(55);
                perform(p -> {
                    aim(p,new net.minecraft.world.phys.Vec3(.5,129,13.5));
                    VanillaMeleeAttack.tryAuthoritativeMelee(p);
                });
                client.waitTicks(8);
                move(23);
                expect(DONE);
            }
            case "p02" -> {
                perform(p -> {
                    var data=PlayerDataProvider.get(p);
                    for(int i=0;i<8;i++) {
                        if (i==4) com.myriad.character.AttributeSpecializations.choose(p,data,
                                com.myriad.character.AttributeSpecializations.Option.ARMOR_PIERCE,4);
                        if (!com.myriad.character.FirstGroupGrowth.buy(p,data,"strength")) throw new AssertionError("rank "+i);
                    }
                });
                expect(DONE);
            }
            case "p03" -> {
                move(27);
                client.waitTicks(15);
                move(18);
                client.waitTicks(10);
                if (!Trial.view().hint().startsWith("2/")) throw new AssertionError("lock-on: "+Trial.view());
                strikeBuilding(39);
                strikeBuilding(53);
                strikeBuilding(70);
                expect(DONE);
            }
            case "p05" -> {
                move(23);
                send(6,0,32);
                client.waitTicks(12);
                if (!Trial.view().hint().startsWith("3/")) throw new AssertionError("objective "+Trial.view());
                move(30);
                perform(p -> {
                    for (var entity:p.level().getAllEntities()) if (entity instanceof net.minecraft.world.entity.LivingEntity living
                            && com.myriad.game.arena.MonsterManager.isMonster(living)) deal(p,living);
                });
                expect(DONE);
            }
            case "p06" -> {
                var cooperation = new CooperationPlay(client,server);
                warmup();
                cooperation.skipAndRestart();
                warmup();
                cooperation.remote();
                return;
            }
            case "p07" -> {
                perform(com.myriad.game.lobby.RecallSystem::request);
                client.waitTicks(168);
                move(17);
                client.waitTicks(12);
                client.runOnClient(mc -> com.myriad.client.state.DeathRecapStore.open());
                client.waitForScreen(com.myriad.client.gui.DeathRecapScreen.class);
                client.runOnClient(mc -> mc.gui.screen().onClose());
                move(4);
                client.waitTicks(55);
                expect(DONE);
            }
            case "p08" -> {
                perform(p -> com.myriad.character.FirstGroupGrowth.buy(p,PlayerDataProvider.get(p),"strength"));
                move(17);
                send(2,2,24);
                client.waitTicks(55);
                perform(p -> {
                    if (p.level().players().size()!=4) throw new AssertionError("2v2 seats "+p.level().players().size());
                    deal(p,actor(p,false));
                });
                strikeBuilding(53);
                strikeBuilding(70);
                expect(DONE);
            }
            case "s1" -> {
                client.waitTicks(24);
                perform(p -> {
                    aim(p,new net.minecraft.world.phys.Vec3(.5,129,13.5));
                    VanillaMeleeAttack.tryAuthoritativeMelee(p);
                });
                client.waitTicks(3);
                if (!Trial.view().hint().contains("1/20")) throw new AssertionError("last hit "+Trial.view());
            }
            case "s2" -> { client.waitTicks(15); move(13); client.waitTicks(20); }
            case "s3" -> {
                shot(21.5);
                if (!Trial.view().hint().contains("2/20")) throw new AssertionError("arrow "+Trial.view());
                if ("1".equals(System.getenv("MYRIAD_TRIAL_SCORE"))) {
                    for (int attempt=1;attempt<10;attempt++) shot(21.5);
                    expect(DONE);
                    if (!Trial.view().hint().startsWith("SSS") || !Trial.view().saved()) throw new AssertionError(Trial.view());
                    client.runOnClient(mc -> {
                        try {
                            var profile=new com.myriad.game.intro.TrialStore(mc.gameDirectory.toPath(),mc.getUser().getProfileId()).read();
                            if (!profile.book.badges.containsAll(java.util.Set.of(3,4)) || profile.completed)
                                throw new AssertionError("Scoring awarded the wrong honours");
                        } catch (java.io.IOException ex) { throw new AssertionError(ex); }
                    });
                }
            }
            case "s4" -> {
                move(10);
                client.waitTicks(27);
                perform(p -> {
                    aim(p,new net.minecraft.world.phys.Vec3(.5,129,12.5));
                    if (!VanillaMeleeAttack.tryAuthoritativeMelee(p)) throw new AssertionError("Opening hit");
                });
                client.waitTicks(6);
                perform(p -> SkillSystem.cast(p,1));
                client.waitTicks(12);
                if (!Trial.view().hint().contains("2/20")) throw new AssertionError("combo "+Trial.view());
            }
            case "s5" -> {
                perform(p -> { aim(p,actor(p,true).position().add(0,1,0)); SkillSystem.cast(p,0); });
                client.waitTicks(94);
            }
            case "s6" -> client.waitTicks(45);
            case "s7" -> {
                client.waitTicks(85);
                strikeBuilding(53);
                if (!Trial.view().hint().contains("第2轮")) throw new AssertionError("tower "+Trial.view());
            }
            case "s8" -> { send(2,2,24); move(23); client.waitTicks(50); }
            case "p04" -> {
                move(14);
                perform(p -> {
                    aim(p,new net.minecraft.world.phys.Vec3(.5,128,16.5));
                    if (!com.myriad.game.arena.TacticalSupplySystem.consumeBeltSlot(p,1)) throw new AssertionError("ward");
                });
                client.waitTicks(6);
                move(10);
                perform(p -> {
                    com.myriad.game.arena.TacticalSupplySystem.buy(p,"true_sight_charm");
                    com.myriad.game.arena.TacticalSupplySystem.consumeBeltSlot(p,1);
                });
                expect(DONE);
            }
        }
        com.myriad.Myriad.LOGGER.info("[trial] {} {}",id,Trial.view());
        if (Trial.view().step()==DONE) {
            client.waitForScreen(com.myriad.client.intro.TrialScreen.class);
            client.runOnClient(mc -> mc.gui.screen().onClose());
        }
    }

    private void warmup() {
        move(17);
        send(2,2,24);
        client.waitTicks(58);
        send(1,0,11);
        move(12);
    }

    private void deal(ServerPlayer p,net.minecraft.world.entity.LivingEntity target) {
        com.myriad.combat.DamageCalc.dealBasicDamage(p,target,15000,com.myriad.combat.DamageCalc.Kind.PHYSICAL);
    }
    private void strikeBuilding(int z) {
        move(z-2);
        perform(p -> {
            for(var entity:p.level().getAllEntities()) if (entity instanceof net.minecraft.world.entity.LivingEntity building
                    && com.myriad.game.lane.LaneSystem.isBuilding(building) && entity.getBlockZ()==z) deal(p,building);
        });
        client.waitTicks(4);
    }

    private void send(int kind,double x,double z) {
        perform(p -> {
            if (!com.myriad.game.signal.TeamSignals.request(p,new com.myriad.network.payload.TeamSignalRequest(kind,
                    new net.minecraft.world.phys.Vec3(.5+x,129,.5+z)))) throw new AssertionError("Signal rejected");
        });
    }

    private void aim(ServerPlayer player,net.minecraft.world.phys.Vec3 pos) {
        var d=pos.subtract(player.getEyePosition());
        player.setYRot((float)Math.toDegrees(Math.atan2(-d.x,d.z)));
        player.setXRot((float)-Math.toDegrees(Math.atan2(d.y,d.horizontalDistance())));
    }
    private void shot(double z) {
        perform(p -> LuoxiaBow.input(p,LuoxiaBow.PRESS));
        var fired = new java.util.concurrent.atomic.AtomicBoolean();
        for (int tick=0; tick<30 && !fired.get();tick++) {
            client.waitTicks(1);
            perform(p -> {
                if (!LuoxiaBow.drawing(p)) throw new AssertionError("Bow cancelled "+p.getMainHandItem());
                if (LuoxiaBow.inSweetSpot(p)) {
                    if (Trial.view().step()==TRACK) {
                        for (var e:p.level().getAllEntities()) if (com.myriad.game.arena.JiarenManager.isJiaren(e.getUUID()))
                            aim(p,e.position().add(0,1,0));
                    } else if (Trial.view().step()==KILL) aim(p,actor(p,false).position().add(0,1,0));
                    else aim(p,new net.minecraft.world.phys.Vec3(.5,129,z));
                    LuoxiaBow.input(p,LuoxiaBow.RELEASE);
                    fired.set(true);
                }
            });
        }
        if (!fired.get()) throw new AssertionError("No sweet spot");
        client.waitTicks(12);
    }

    private void sunset() {
        move(9);
        expect(NEAR);
        perform(p -> { LuoxiaBow.input(p,LuoxiaBow.PRESS); LuoxiaBow.input(p,LuoxiaBow.CANCEL); });
        client.waitTicks(5);
        expect(NEAR);
        shot(14.5);
        expect(FAR);
        shot(23.5);
        expect(SWEET);
        shot(23.5);
        expect(TRACK);
        move(19);
        for(int i=0;i<4 && Trial.view().step()==TRACK;i++) shot(23.5);
        rally(BACKSTEP);
        perform(p -> SkillSystem.cast(p,1));
        client.waitTicks(16);
        expect(KILL);
        move(24);
        perform(p -> actor(p,false).setHealth(15));
        shot(34.5);
        expect(DONE);
    }

    private ServerPlayer actor(ServerPlayer p,boolean ally) {
        return p.level().players().stream().filter(a -> a!=p && (PlayerDataProvider.get(a).getFaction()
                ==com.myriad.game.Faction.GUARDIAN)==ally).findFirst().orElseThrow();
    }

    private void rally(Step next) {
        expect(GATHER);
        move(17);
        perform(p -> {
            if (!com.myriad.game.signal.TeamSignals.request(p, new com.myriad.network.payload.TeamSignalRequest(2,
                    new net.minecraft.world.phys.Vec3(2.5,130,24.5)))) throw new AssertionError("signal");
        });
        expect(ARRIVE);
        client.waitTicks(48);
        expect(next);
        move(28);
    }
    private void dew() {
        move(10);
        expect(HEAL);
        perform(p -> {
            aim(p,new net.minecraft.world.phys.Vec3(.5,129,16.5));
            SkillSystem.cast(p,0);
        });
        expect(BLOOM);
        client.waitTicks(10);
        perform(p -> {
            aim(p,new net.minecraft.world.phys.Vec3(.5,128,16.5));
            SkillSystem.cast(p,2);
            AbilityRuntime.confirm(p);
        });
        client.waitTicks(15);
        perform(p -> {
            var buds=com.myriad.character.skills.qingluo.SpiritBuds.snapshot(p);
            if (buds.isEmpty()) throw new AssertionError("Missing buds "+PlayerDataProvider.get(p).getSkillLevels());
            com.myriad.character.skills.qingluo.SpiritBuds.forceBloom(
                    AbilityRuntime.context(p,com.myriad.character.FirstGroupSkills.byId("g2_qingluo_n1")),buds.getFirst());
        });
        expect(RESCUE);
        client.waitTicks(12);
        perform(p -> {
            PlayerDataProvider.get(p).clearSkillCooldowns();
            aim(p,new net.minecraft.world.phys.Vec3(4.5,129,15.5));
            SkillSystem.cast(p,0);
        });
        rally(PROTECT);
        perform(p -> {
            PlayerDataProvider.get(p).clearSkillCooldowns();
            aim(p,actor(p,true).position().add(0,1,0));
            SkillSystem.cast(p,0);
        });
        client.waitTicks(12);
        perform(p -> {
            PlayerDataProvider.get(p).clearSkillCooldowns();
            aim(p,actor(p,false).position().add(0,1,0));
            SkillSystem.cast(p,1);
        });
        expect(DONE);
    }

    private void perform(Consumer<ServerPlayer> action) {
        var result = server.submit(() -> action.accept(server.getPlayerList().getPlayers().getFirst()));
        client.waitFor(mc -> result.isDone(),100);
        result.join();
    }
    private void expect(Step step) {
        try { client.waitFor(mc -> Trial.view()!=null && Trial.view().step()==step,65); }
        catch (AssertionError error) {
            perform(p -> {
                for(var entity:p.level().getAllEntities()) if (entity instanceof net.minecraft.world.entity.LivingEntity living)
                    com.myriad.Myriad.LOGGER.info("[trial] {} {} health {}", living.getName().getString(),living.position(),
                            com.myriad.game.lane.LaneSystem.health(living));
                for (var e:p.level().getAllEntities()) if(com.myriad.game.arena.JiarenManager.isJiaren(e.getUUID()))
                com.myriad.Myriad.LOGGER.info("[trial] dummy hp {}",com.myriad.game.arena.JiarenManager.hp(e.getUUID()));
            var d=PlayerDataProvider.get(p);
                com.myriad.Myriad.LOGGER.info("[trial] skills {} mana {} placement {}",d.getSkillLevels(),d.getMana(),d.getPlacementType());
            });
            throw new AssertionError("Expected "+step+", got "+Trial.view(),error); }
        com.myriad.Myriad.LOGGER.info("[trial] verified {}",step);
    }
    private void move(double z) {
        perform(p -> p.teleportTo(p.level(),.5,128,z,Set.of(),0,9,true));
        client.waitTicks(6);
    }
    private void thunder() {
        perform(p -> Trial.action(server,"restart"));
        expect(MOVE);
        move(10);
        expect(BASIC);
        client.waitTicks(25);
        perform(p -> {
            var data = PlayerDataProvider.get(p);
            if (data.skillLevel("g1_tianxing_n1")!=1 || data.skillLevel("g1_tianxing_n2")!=0)
                throw new AssertionError("Missing initial skills");
            if (!VanillaMeleeAttack.tryAuthoritativeMelee(p)) throw new AssertionError("Melee rejected "+p.position()+" "+p.getMainHandItem());
        });
        expect(LEARN);
        perform(p -> CharacterActions.upgradeSkill(p,"g1_tianxing_n2"));
        expect(CAST);
        perform(p -> SkillSystem.cast(p,1));
        expect(HIT);
        expect(POWER);
        perform(p -> Trial.action(server,"reset"));
        expect(POWER);
        perform(p -> {
            var data=PlayerDataProvider.get(p);
            if (!com.myriad.character.FirstGroupGrowth.buy(p,data,"strength")) throw new AssertionError("strength");
        });
        expect(BUY);
        perform(p -> {
            if (!com.myriad.game.arena.TacticalSupplySystem.buy(p,"mana_pill")) throw new AssertionError("buy failed");
        });
        expect(DRINK);
        perform(p -> SkillSystem.cast(p,1));
        client.waitTicks(10);
        perform(p -> {
            if (!com.myriad.game.arena.TacticalSupplySystem.consumeBeltSlot(p,0)) throw new AssertionError("drink failed");
        });
        expect(GATHER);
        move(17);
        perform(p -> {
            if (!com.myriad.game.signal.TeamSignals.request(p, new com.myriad.network.payload.TeamSignalRequest(2,
                    new net.minecraft.world.phys.Vec3(2.5,130,24.5)))) throw new AssertionError("signal");
        });
        expect(ARRIVE);
        client.waitTicks(46);
        expect(ULT);
        move(28);
        perform(p -> {
            p.setXRot(15);
            SkillSystem.cast(p,3);
            if (PlayerDataProvider.get(p).getPlacementType()!=0) com.myriad.character.ability.AbilityRuntime.confirm(p);
        });
        expect(TOWER);
        siege(51,TOWER);
        expect(CORE);
        siege(68,CORE);
        expect(DONE);
        client.waitForScreen(com.myriad.client.intro.TrialScreen.class);
        if ("1".equals(System.getenv("MYRIAD_TRIAL_CAPTURE")))
            System.out.println("[trial] "+client.takeScreenshot("trial-done"));
        client.runOnClient(mc -> mc.gui.screen().onClose());
    }

    private void siege(double z, Step step) {
        // Give the escort wave time to reach each ring. Rushing straight into focus fire can kill the pupil.
        client.waitTicks(step==TOWER ? 75 : 55);
        move(z);
        for (int i=0;i<9 && Trial.view().step()==step;i++) {
            client.waitTicks(24);
            perform(p -> VanillaMeleeAttack.tryAuthoritativeMelee(p));
        }
    }
}
