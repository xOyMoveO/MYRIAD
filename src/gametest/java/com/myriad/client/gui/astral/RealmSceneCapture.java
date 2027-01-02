package com.myriad.client.gui.astral;

import com.myriad.MyriadClient;
import com.myriad.character.CharacterType;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.render.SkyBattleView;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.match.RealmMatchTrial;
import com.myriad.game.realm.worlds.RealmScene;
import com.myriad.game.realm.worlds.RealmTrial;
import com.myriad.game.realm.worlds.TrialGround;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

/** A disposable bundled arena, normal draft and one real network client. Only the starting
 * position and scene clock are staged. The client must discover and send its own bound key. */
final class RealmSceneCapture {
    private static final List<String> SCENES=List.of("convergence","whalesea","gatestation","machinecity",
            "ghostmarket","timeruins","mothertree","starfall","inversion","colossus");
    private RealmSceneCapture() {}

    /** Advance only the isolated scene. Never advance the match, its clients or the world. */
    private static final class Probe implements RealmScene {
        final RealmScene scene;
        final UUID host;
        final long offset;
        volatile int received;

        Probe(String key,UUID host) {
            this.host=host;
            scene=RealmMatchTrial.scene(key);
            offset=RealmMatchTrial.probeTick(key);
        }

        @Override public com.myriad.game.realm.RealmTerrain.Tile floor(Site site,int x,int z,
                com.myriad.game.realm.RealmTerrain.Tile base) { return scene.floor(site,x,z,base); }
        @Override public com.myriad.game.realm.RealmGate.Window window(ServerPlayer viewer) {
            return scene.window(viewer);
        }
        @Override public com.myriad.game.realm.TideBasin.View water(ServerPlayer viewer) { return scene.water(viewer); }
        @Override public List<com.myriad.game.realm.RealmTerrain.Cell> layout(Site s) { return scene.layout(s); }
        @Override public boolean allows(ServerPlayer p,ServerPlayer target) { return scene.allows(p,target); }
        @Override public boolean allowsBody(ServerPlayer viewer,net.minecraft.world.entity.Entity body) {
            return scene.allowsBody(viewer,body);
        }
        @Override public boolean seated(UUID id) { return scene.seated(id); }
        @Override public Hint hint(Member m) { return scene.hint(m); }
        @Override public void close(Site site) { scene.close(site); }
        @Override public void tick(Frame f) {
            scene.tick(new Frame(f.site(),f.tick()+offset,f.members(),f.presses(),f.issued()));
            if (f.presses().contains(host)) {
                System.out.println("[realmfall-client] host input "+f.issued().get(host)+" tick="+(offset+f.tick()));
                received++;
            }
        }
    }

    private static void execute(ClientGameTestContext client,MinecraftServer server,Runnable task) {
        var future=server.submit(task);
        client.waitFor(mc->future.isDone(),320);
        future.join();
    }

    /** Each role gets its own real draft. Never replace the character on a locked seat. */
    static boolean roster(ClientGameTestContext client,MinecraftServer server,UUID host) {
        var request=System.getenv("MYRIAD_REALMFALL_ROLES");
        if (request==null || request.isBlank()) return false;
        var ids=CharacterType.ids();
        var roles=request.equals("all") ? ids : List.of(request.split(","));
        if (roles.isEmpty() || !ids.containsAll(roles) || Set.copyOf(roles).size()!=roles.size())
            throw new IllegalArgumentException(request);
        for (String role:roles) {
            int index=ids.indexOf(role);
            String key=SCENES.get(index%SCENES.size());
            var group=java.util.stream.IntStream.rangeClosed(1,5)
                    .mapToObj(i->ids.get((index+i)%ids.size())).toList();
            client.runOnClient(mc->mc.gui.setScreen(null));
            client.waitTicks(14);
            execute(client,server,()->{
                System.out.println("[realmfall-roster] draft "+role+" scene="+key);
                AiEncounterCapture.draft(server,host,group,role);
            });
            client.waitFor(mc->ClientDataHolder.phase()==GameManager.Phase.PLAYING && mc.player!=null
                    && mc.player.getMainHandItem().is(ModItems.initialWeaponItem(role)),900);
            client.runOnClient(mc->mc.gui.setScreen(null));
            client.waitTicks(20);
            run(client,server,host,true,List.of(key,key),role);
            System.out.println("[realmfall-roster] restored "+role+" scene="+key);
        }
        System.out.println("[realmfall-roster] PASS drafts="+roles.size());
        return true;
    }

    static boolean requested(ClientGameTestContext client,MinecraftServer server,UUID host,boolean cherry) {
        String request=System.getenv("MYRIAD_REALMFALL_SCENE");
        if (request==null || request.isBlank()) return false;
        var scenes=request.equals("all") ? SCENES : List.of(request.split(","));
        if (scenes.isEmpty() || !SCENES.containsAll(scenes)) throw new IllegalArgumentException(request);
        run(client,server,host,cherry,scenes,null);
        return true;
    }

    private static void run(ClientGameTestContext client,MinecraftServer server,UUID host,boolean cherry,
                            List<String> scenes,String role) {
        var selected=server.submit(()->MatchArena.arenaLevel(server));
        client.waitFor(mc->selected.isDone(),150);
        var level=selected.join();
        var spawns=new HashMap<UUID,Vec3>();
        execute(client,server,()->{
            var gm=GameManager.get();
            if (!Boolean.getBoolean("myriad.combatTests") || AiMatchRuntime.aiPlayers().size()!=5
                    || gm.trialSeats().size()!=6 || MatchArena.cloudforge()==cherry)
                throw new AssertionError("Expected isolated 1+5 deployment");
            for (var seat:gm.trialSeats()) {
                var p=gm.participantPlayer(seat.id());
                if (p==null || p.level()!=level || p.getY()>=86) throw new AssertionError("Missing ground seat");
                spawns.put(seat.id(),p.position());
            }
        });
        int oldScale=client.computeOnClient(mc->mc.options.guiScale().get());
        var oldHand=client.computeOnClient(mc->mc.options.mainHand().get());
        try {
            for (int round=0;round<scenes.size();round++) {
                String key=scenes.get(round);
                int index=SCENES.indexOf(key)+(role==null ? 0 : round);
                int scale=2+(index+(cherry?0:1))%3;
                var hand=(index%2==0)==cherry ? HumanoidArm.LEFT : HumanoidArm.RIGHT;
                client.runOnClient(mc->{
                    mc.options.guiScale().set(scale);
                    mc.options.mainHand().set(hand);
                    mc.options.broadcastOptions();
                    mc.resizeGui();
                });
                client.waitFor(mc->mc.player!=null && mc.player.getMainArm()==hand,80);
                execute(client,server,()->{
                    var player=server.getPlayerList().getPlayer(host);
                    if (player.getMainArm()!=hand) throw new AssertionError("Hand not synchronized "+key);
                    if (role!=null && (!role.equals(PlayerDataProvider.get(player).getCharacterId())
                            || !role.equals(GameManager.get().seat(host).lockedCharacterId())
                            || !player.getMainHandItem().is(ModItems.initialWeaponItem(role))))
                        throw new AssertionError("Role not synchronized "+role);
                });
                client.runOnClient(mc->{
                    System.out.println("[realmfall-client] "+key+" language="+mc.getLanguageManager().getSelected()
                            +" hand="+mc.options.mainHand().get()+" gui="+mc.getWindow().getGuiScale());
                    if (mc.getWindow().getGuiScale()!=scale || mc.options.mainHand().get()!=hand)
                        throw new AssertionError("Unapplied hand or scale " + scale);
                });
                String label=role==null ? key : role+"-"+hand+"-"+key;
                exercise(client,server,level,host,cherry,key,spawns,label);
            }
        } finally {
            client.runOnClient(mc->{
                mc.options.mainHand().set(oldHand);
                mc.options.guiScale().set(oldScale);
                mc.options.broadcastOptions();
                mc.resizeGui();
            });
            execute(client,server,()->GameManager.get().resetToLobby(server,true));
        }
        client.waitFor(mc->ClientDataHolder.phase()==GameManager.Phase.WAITING && SkyBattleView.currentHint()==null,240);
        System.out.println("[realmfall-client] PASS "+scenes.size()+" scene(s), cleared hints, lobby, cherry="+cherry);
    }

    private static void exercise(ClientGameTestContext client,MinecraftServer server,ServerLevel level,UUID host,
                                 boolean cherry,String key,Map<UUID,Vec3> spawns,String label) {
        var site=TrialGround.site(level,UUID.randomUUID(),cherry,false,key.equals("convergence")?451:562);
        var probe=new Probe(key,host);
        var setup=server.submit(()->{
            var ground=new TrialGround(server.getWorldPath(LevelResource.ROOT),site,probe);
            for (var c:ground.cells()) level.getChunkAt(c.pos());
            try {
                if (!ground.install()) throw new AssertionError("Occupied "+key);
            } catch (IOException e) { throw new AssertionError(e); }
            return ground;
        });
        client.waitFor(mc->setup.isDone(),240);
        var ground=setup.join();
        try {
            execute(client,server,()->{
                var gm=GameManager.get();
                var p=server.getPlayerList().getPlayer(host);
                var start=RealmMatchTrial.probeStart(key,site,gm.factionOf(p)==com.myriad.game.Faction.GUARDIAN);
                var direction=site.center().subtract(start);
                float yaw=(float)Math.toDegrees(Math.atan2(-direction.x,direction.z));
                p.teleportTo(level,start.x,start.y,start.z,Set.of(),yaw,key.equals("inversion")?-90:10,true);
                p.setDeltaMovement(Vec3.ZERO);
                gm.attachRealmTrial(new RealmTrial(key,probe,site,gm.getMatchElapsedTicks(level.getGameTime()),gm.trialSeats()));
                System.out.println("[realmfall-client] install "+key+" cells="+ground.cells().size()+" feet="+start);
            });
            client.waitFor(mc->SkyBattleView.currentHint()!=null && mc.player.getY()>=102,160);
            client.waitTicks(12);
            var h=client.computeOnClient(mc->SkyBattleView.currentHint());
            System.out.println("[realmfall-client] "+key+" local hint "+h);
            if (h==null) throw new AssertionError("Prompt revoked before display " + key);
            client.runOnClient(mc->{
                var messageKey="myriad.realm."+h.key();
                if (net.minecraft.network.chat.Component.translatable(messageKey).getString().equals(messageKey))
                    throw new AssertionError("Untranslated "+messageKey);
            });
            System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-"+label+"-prompt"));
            client.waitFor(mc->SkyBattleView.currentHint()!=null && SkyBattleView.currentHint().actionable(),140);
            client.getInput().pressKey(MyriadClient.KEY_BATTLEFIELD);
            client.waitFor(mc->probe.received==1,80);
            if (key.equals("convergence")) {
                client.waitFor(mc->SkyBattleView.currentHint()!=null
                        && SkyBattleView.currentHint().key().equals("arrival.return")
                        && SkyBattleView.currentHint().actionable() && mc.player.getY()>=107,100);
                System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-first-exit"));
                client.getInput().pressKey(MyriadClient.KEY_BATTLEFIELD);
                client.waitFor(mc->probe.received==2 && mc.player.getY()<104 && mc.player.onGround(),100);
                execute(client,server,()->{
                    var p=server.getPlayerList().getPlayer(host);
                    if (p.getY()!=site.center().y || Math.abs(p.getZ()-site.center().z)>2.5)
                        throw new AssertionError("Return did not land on the lane "+p.position());
                });
            }
            client.waitTicks(key.equals("gatestation") ? 36 : key.equals("inversion") ? 18 : 10);
            execute(client,server,()->{
                var p=server.getPlayerList().getPlayer(host);
                System.out.println("[realmfall-client] "+key+" server hand="+p.getMainArm()
                        +" feet="+p.position()+" result="+GameManager.realmTrial().hint(host));
            });
            System.out.println("[realmfall-client] "+client.takeScreenshot("realmfall-"+label+"-action"));
        } finally {
            execute(client,server,()->{
                var gm=GameManager.get();
                gm.attachRealmTrial(null);
                for (var seat:gm.trialSeats()) {
                    var p=gm.participantPlayer(seat.id());
                    if (p==null || p.level()!=level || p.getY()<84 && !host.equals(seat.id())) continue;
                    var pos=spawns.get(seat.id());
                    if (p instanceof AiHeroPlayer) p.setPos(pos);
                    else p.teleportTo(level,pos.x,pos.y,pos.z,Set.of(),0,0,true);
                    p.setDeltaMovement(Vec3.ZERO);
                    p.resetFallDistance();
                }
                try {
                    if (!ground.restore() || !server.saveEverything(true,true,true))
                        throw new AssertionError("Occupied or dirty after "+key);
                    ground.releaseAfterSave();
                } catch (IOException e) { throw new AssertionError(e); }
            });
            client.waitFor(mc->SkyBattleView.currentHint()==null && mc.player.getY()<86,120);
        }
        System.out.println("[realmfall-client] restored "+key+" presses="+probe.received);
    }
}
