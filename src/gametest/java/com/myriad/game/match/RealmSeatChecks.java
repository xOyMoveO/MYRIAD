package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.rivet.TacticalAnchor;
import com.myriad.network.payload.RivetInputPayload;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.lobby.RecallSystem;
import com.myriad.game.realm.worlds.MachineCity;
import com.myriad.game.realm.worlds.RealmScene;
import com.myriad.game.realm.worlds.RealmTrial;
import com.myriad.game.realm.worlds.TrialGround;
import com.myriad.network.NetworkSetup;
import com.myriad.network.payload.RealmFramePayload;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Four embedded connections plus two bots. All three allies are real queue seats. */
final class RealmSeatChecks {
    private final ArenaFixtureChecks.Suite s;
    private final Map<UUID,RealmFramePayload> sent = new HashMap<>();
    private RealmTrial trial;
    private long now;

    private RealmSeatChecks(ArenaFixtureChecks.Suite suite) { s=suite; }

    private void step(int steps) {
        for (int i=0;i<steps;i++) trial.tick(s.server.overworld(),++now);
    }

    private void place(ServerPlayer p,Vec3 feet) {
        p.setPos(feet);
        p.setOnGround(true);
        p.setDeltaMovement(Vec3.ZERO);
    }

    private RealmFramePayload.Press press(ServerPlayer actor,String action) {
        var frame=sent.get(actor.getUUID());
        var h=trial.hint(actor.getUUID());
        s.check(h!=null && h.actionable() && h.key().equals(action) && frame!=null,
                "input expected="+action+" actual="+h+" tick="+now);
        var request=new RealmFramePayload.Press(frame.scope().session(),frame.scope().view(),frame.sequence(),frame.tick());
        s.receive(actor,request);
        return request;
    }

    static void run(ArenaFixtureChecks.Suite s,boolean cherry) throws Exception {
        new RealmSeatChecks(s).exercise(cherry,"machinecity");
    }

    static void passage(ArenaFixtureChecks.Suite s,boolean cherry) throws Exception {
        new RealmSeatChecks(s).exercise(cherry,"gatestation");
    }

    static void gravity(ArenaFixtureChecks.Suite s,boolean cherry) throws Exception {
        new RealmSeatChecks(s).exercise(cherry,"inversion");
    }

    private void exercise(boolean cherry,String key) throws Exception {
        var level=s.server.overworld();
        var gm=GameManager.get();
        var saved=s.onSend;
        var site=TrialGround.site(level,UUID.randomUUID(),cherry,false,562);
        var scene=RealmMatchTrial.scene(key);
        var ground=new TrialGround(s.world,site,scene);
        boolean installed=false;
        try {
            var specs=new ArrayList<MatchSeat.Spec>();
            for (int i=0;i<4;i++) {
                var p=s.player(i);
                specs.add(MatchSeat.Spec.human(p.getUUID(),p.getGameProfile().name(),
                        i==3 ? Faction.DESTRUCTION : Faction.GUARDIAN));
            }
            var roles=List.of("tianxing","chixiao","rivet","sulan","hanze","luoxia");
            for (int i=4;i<6;i++) specs.add(MatchSeat.Spec.ai(Faction.DESTRUCTION,
                    AiDifficulty.NORMAL,AiStatAssist.NONE,roles.get(i)));
            s.check(gm.startSeatedMatch(s.server,s.players,specs),"crew draft");
            for(int i=0;i<6;i++) {
                var seat=gm.seat(gm.queueCurrentPicker());
                var role=roles.get(seat.seatIndex());
                s.check(seat.isAi() ? gm.lockAiPick(seat.playerId(),CharacterType.byId(role))
                        : gm.queueLock(s.server.getPlayerList().getPlayer(seat.playerId()),role),"seat "+role);
            }
            for (int t=0;t<800 && gm.getPhase()!=GameManager.Phase.PLAYING;t++) {
                s.clock(level.getGameTime()+1);
                gm.tick(s.server,level.getGameTime());
                AiMatchRuntime.tickServer(s.server,level.getGameTime());
            }
            s.check(gm.getPhase()==GameManager.Phase.PLAYING && gm.trialSeats().size()==6,"six crew seats");
            for (var c:ground.cells()) level.getChunkAt(c.pos());
            installed=ground.install();
            s.check(installed,"crew install");
            s.onSend=(p,packet)->{
                if (packet instanceof ClientboundCustomPayloadPacket msg && msg.payload() instanceof RealmFramePayload f)
                    sent.put(p.getUUID(),f);
                saved.accept(p,packet);
            };
            s.clock(gm.getMatchStartTime()+4200);
            trial=new RealmTrial(key,scene,site,4200,gm.trialSeats());
            gm.attachRealmTrial(trial);
            now=4199;
            if (scene instanceof com.myriad.game.realm.worlds.Inversion gravity) faces(site,gravity);
            else if (key.equals("gatestation")) visit(site);
            else ride(site,(MachineCity)scene);
        } finally {
            gm.attachRealmTrial(null);
            s.onSend=saved;
            AiMatchRuntime.cleanup(s.server);
            gm.resetToLobby(s.server,false);
            QueueLobby.reset(s.server);
            s.removePlayers();
            if (installed) {
                s.check(ground.restore() && s.server.saveEverything(true,true,true),"crew restore");
                ground.releaseAfterSave();
            }
        }
    }

    private void faces(RealmScene.Site site,com.myriad.game.realm.worlds.Inversion scene) {
        var all=new ArrayList<ServerPlayer>(s.players);
        all.addAll(AiMatchRuntime.aiPlayers());
        s.check(all.size()==6,"gravity participants");
        var c=site.center();
        var start=List.of(c.add(1,0,0),c.add(0,0,3),c.add(0,0,-3),c.add(-2,0,0),
                c.add(3,0,1),c.add(-3,0,-1));
        var axes=List.of(net.minecraft.core.Direction.DOWN,net.minecraft.core.Direction.EAST,
                net.minecraft.core.Direction.WEST,net.minecraft.core.Direction.UP,
                net.minecraft.core.Direction.NORTH,net.minecraft.core.Direction.SOUTH);
        var participants=new ArrayList<RealmScene.Member>();
        var pressed=new java.util.HashSet<UUID>();
        for(int i=0;i<6;i++) {
            var p=all.get(i);
            // Embedded connections may arrive suspended by the arena fixture. Leave the
            // ground control suspended and verify the original flag survives on each seat.
            p.setNoGravity(i==3 || i==4);
            place(p,start.get(i));
            p.setYRot(switch(axes.get(i)) { case EAST -> 90; case WEST -> -90; case SOUTH -> 180; default -> 0; });
            p.setXRot(i==0?-90:0);
            p.setLastClientInput(net.minecraft.world.entity.player.Input.EMPTY);
            participants.add(new RealmScene.Member(p,i<3,true,false));
            if (i!=3) pressed.add(p.getUUID());
        }
        scene.tick(new RealmScene.Frame(site,0,participants,pressed));
        for(int tick=12;tick<=32;tick++) {
            scene.tick(new RealmScene.Frame(site,tick,participants,java.util.Set.of()));
            for(int i=0;i<6;i++) {
                var p=all.get(i);
                s.check(scene.localUp(p)==axes.get(i) && p.level().noCollision(p,p.getBoundingBox())
                        && p.isNoGravity(),"simultaneous support "+axes.get(i)+" at "+tick+" "+p.position()
                        +" up="+scene.localUp(p)+" noGravity="+p.isNoGravity()+" contacts="
                        +p.level().getEntities(p,p.getBoundingBox()).stream().map(e->e.getType().toString()).toList());
            }
        }
        var a=all.getFirst();
        var b=all.get(3);
        s.check(a.hasLineOfSight(b) && b.hasLineOfSight(a) && com.myriad.combat.SkillTargets.enemy(a,b)
                && com.myriad.combat.SkillTargets.enemy(b,a),"opposed faces see one another");
        float first=a.getHealth(),second=b.getHealth();
        com.myriad.combat.DamageCalc.dealSkillDamage(a,b,50,com.myriad.combat.DamageCalc.Kind.MAGIC,2);
        com.myriad.combat.DamageCalc.dealSkillDamage(b,a,50,com.myriad.combat.DamageCalc.Kind.PHYSICAL,2);
        s.check(a.getHealth()<first && b.getHealth()<second && scene.localUp(a)==axes.getFirst()
                && b.isNoGravity(),"cross-face exchange "+a.getHealth()+"/"+first+" "+b.getHealth()+"/"+second);
        scene.close(site);
        for(int i=0;i<6;i++) s.check(all.get(i).isNoGravity()==(i==3 || i==4),"six-way release "+i);
        com.myriad.Myriad.LOGGER.info("[realmfall] gravity: 6 concurrent normals, 21 contact samples each, damage both ways, release");
    }

    private void visit(RealmScene.Site site) {
        var gm=GameManager.get();
        var p=s.players.getFirst();
        var foe=s.players.get(3);
        var id=p.getUUID();
        var c=site.center();
        var entrance=c.add(0,0,-2.5);
        var origin=gm.getMatchStartTime();
        var match=gm.seat(id).matchId();
        var data=PlayerDataProvider.get(p);
        data.setCooldown("g1_tianxing_ma",67);
        int gold=data.getGold();
        var role=data.getCharacterId();
        place(p,entrance);
        place(foe,c.add(3,0,0));
        now=4200+6100;
        s.clock(origin+now);
        step(1);
        var stale=press(p,"gate.enter");
        trial.interrupt(p);
        step(1);
        s.check(p.position().distanceToSqr(entrance)<.01 && trial.intents()==0,"interrupted entrance");
        step(6);
        s.receive(p,stale);
        step(1);
        s.check(trial.intents()==0,"old entrance replay");
        press(p,"gate.enter");
        step(5);
        var inside=p.position();
        s.check(inside.y==109 && !trial.allows(p,foe) && !trial.allows(foe,p)
                && gm.trialSeats().size()==6 && gm.seat(id).matchId().equals(match),"independent hall");
        var exit=press(p,"gate.return");
        trial.interrupt(p);
        step(6);
        s.receive(p,exit);
        step(1);
        s.check(p.position().equals(inside) && trial.intents()==1,"interrupted exit or stale packet");
        press(p,"gate.return");
        step(5);
        s.check(p.position().distanceToSqr(entrance)<.01 && data==PlayerDataProvider.get(p)
                && data.getGold()==gold && data.getCooldown("g1_tianxing_ma")==67
                && gm.getMatchStartTime()==origin && gm.deathsOf(id)==0,"unchanged wallet, cooldown and clock");
        press(p,"gate.enter");
        step(5);
        var old=press(p,"gate.return");
        s.clock(origin+now);
        p.damageCooldownTime=0;
        p.hurtServer(site.level(),p.damageSources().fall(),5000);
        long deadline=HeroRespawnSystem.deadline(id);
        var fountain=p.position();
        step(1);
        s.check(deadline>origin+now && p.isSpectator() && gm.deathsOf(id)==1 && trial.hint(id)==null
                && trial.intents()==3,"pending exit revoked by death");
        s.receive(p,old);
        s.clock(deadline-1);
        HeroRespawnSystem.tick(p);
        trial.tick(site.level(),deadline-origin-1);
        s.check(HeroRespawnSystem.deadline(id)==deadline && gm.deathsOf(id)==1 && trial.intents()==3,
                "death wait preserved");
        s.clock(deadline);
        HeroRespawnSystem.tick(p);
        now=deadline-origin-1;
        step(2);
        s.check(!HeroRespawnSystem.isWaiting(p) && !p.isSpectator() && p.position().distanceToSqr(fountain)<2
                && p.getY()<86 && gm.seat(id).matchId().equals(match) && data.getCharacterId().equals(role),
                "respawn stayed at fountain "+p.position()+" expected="+fountain);
        // End a live trial with the other team still inside. Do not carry the old exit into a later match.
        place(foe,entrance);
        step(2);
        press(foe,"gate.enter");
        step(5);
        s.check(foe.getY()==109 && trial.intents()==4,"other side arrived");
        var last=press(foe,"gate.return");
        gm.attachRealmTrial(null);
        s.receive(foe,last);
        trial.tick(site.level(),now+1);
        s.check(foe.position().distanceToSqr(entrance)<.01 && trial.intents()==4 && gm.deathsOf(id)==1
                && sent.get(foe.getUUID()).kind()==RealmFramePayload.Kind.CLEAR && gm.trialSeats().size()==6,
                "evacuated once on close");
        Myriad.LOGGER.info("[realm-passage] cherry={} two interrupted transfers, one death, respawn={}, "
                +"pending return revoked, evacuated to entrance",site.cherry(),deadline);
    }

    private void ride(RealmScene.Site site,MachineCity machine) {
        var driver=s.players.get(0);
        var gunner=s.players.get(1);
        var tech=s.players.get(2);
        var foe=s.players.get(3);
        var actors=List.of(driver,gunner,tech);
        var c=site.center();
        place(driver,c.add(-4.76,0,0));
        place(gunner,c.add(-6,0,0));
        place(tech,c.add(-7.24,0,0));
        place(foe,c.add(0,0,-7));
        s.receive(gunner,new NetworkSetup.RecallPayload());
        s.check(RecallSystem.isChanneling(gunner),"recall allowed off vehicle");
        step(1);
        s.check(!trial.hint(gunner.getUUID()).actionable(),"must cancel recall before boarding");
        s.receive(gunner,new NetworkSetup.RecallPayload());
        step(1);
        var boarding=press(driver,"machine.driver");
        press(gunner,"machine.gunner");
        press(tech,"machine.engineer");
        step(1);
        s.check(actors.stream().allMatch(p->trial.seated(p.getUUID())) && trial.intents()==3,"three distinct leases");
        for (var p:actors) {
            s.check(!BasicAttackSystem.canAttackNow(p,PlayerDataProvider.get(p)),"role basic active while onboard");
            s.receive(p,new NetworkSetup.RecallPayload());
            s.check(!RecallSystem.isChanneling(p),"recall while onboard");
        }
        var techData=PlayerDataProvider.get(tech);
        techData.setSkillLevel(FirstGroupSkills.node("rivet",3).getId(),1);
        int token=AbilityRuntime.castToken(tech);
        float mana=techData.getMana();
        s.receive(tech,new RivetInputPayload(RivetInputPayload.Action.DEPLOY_W,0));
        s.check(TacticalAnchor.anchor(tech)==null && techData.getPlacementType()==0
                && AbilityRuntime.castToken(tech)==token && techData.getMana()==mana,"engineer role gesture leaked");
        step(14);
        int stock=machine.stock(true);
        press(driver,"machine.switch");
        press(gunner,"machine.fire");
        press(tech,"machine.repair");
        step(1);
        s.check(machine.stock(true)==stock-2 && trial.intents()==6,"simultaneous helm fire repair");
        var gm=GameManager.get();
        var time=gm.getMatchStartTime();
        driver.damageCooldownTime=0;
        driver.hurtServer(site.level(),driver.damageSources().fall(),5000);
        s.check(HeroRespawnSystem.isWaiting(driver),"driver death");
        step(1);
        var deadline=HeroRespawnSystem.deadline(driver.getUUID());
        s.check(!trial.seated(driver.getUUID()) && trial.seated(gunner.getUUID()) && trial.seated(tech.getUUID()),
                "death only releases driver");
        s.receive(driver,boarding);
        step(48);
        press(foe,"machine.break");
        step(1);
        s.check(trial.hint(gunner.getUUID()).key().equals("machine.eject"),"derailment warning");
        step(59);
        s.check(trial.seated(gunner.getUUID()) && trial.seated(tech.getUUID()),"warning lasts 60 ticks");
        step(1);
        for (var survivor:List.of(gunner,tech)) {
            s.check(!trial.seated(survivor.getUUID()) && survivor.position().distanceToSqr(machine.engine())>4
                    && BasicAttackSystem.canAttackNow(survivor,PlayerDataProvider.get(survivor)),"safe exit restores input");
        }
        s.check(trial.intents()==7 && gm.getMatchStartTime()==time && gm.deathsOf(driver)==1
                && HeroRespawnSystem.deadline(driver.getUUID())==deadline,"no stale takeover or second death");
        s.check(gm.trialSeats().size()==6 && s.server.overworld().players().stream()
                .filter(p->actors.stream().anyMatch(a->a.getUUID().equals(p.getUUID()))).count()==3,"no duplicate bodies");
        Myriad.LOGGER.info("[realm-crew] cherry={} 3 stations active, driver died, 60 tick ejection, 7 commands",site.cherry());
    }
}
