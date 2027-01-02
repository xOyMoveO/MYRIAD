package com.myriad.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.MyriadClient;
import com.myriad.client.duel.DuelClient;
import com.myriad.client.duel.DuelHud;
import com.myriad.client.duel.DuelLobby;
import com.myriad.client.duel.DuelResults;
import com.myriad.client.gui.lobby.DuelBuildScreen;
import com.myriad.client.gui.lobby.LobbyScreen;
import com.myriad.client.hud.CombatHudState;
import com.myriad.client.state.TacticalBeltClient;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.network.payload.DuelActionPayload;
import com.myriad.game.duel.DuelView;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.CameraType;
import com.myriad.game.duel.DuelArena;
import com.myriad.game.duel.DuelBuild;
import com.myriad.game.duel.Duels;
import com.myriad.game.lobby.LobbyMap;
import com.myriad.game.lobby.LobbySystem;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.match.ArenaFixtureChecks;
import com.myriad.game.match.MatchRoomChecks;
import com.myriad.player.PlayerDataProvider;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.GameType;

/** Physical integrated client + disposable synthetic world. The invite recipient has no physical client. */
@SuppressWarnings("UnstableApiUsage")
final class DuelCapture {
    private static final String UI="duel.myriad.ui.";
    private static final String BUILD="duel.myriad.build.";
    private DuelCapture() {}

    private static void setup(MinecraftServer server) {
        var host=server.getPlayerList().getPlayers().getFirst();
        if (!DuelArena.create(server)) throw new AssertionError("Synthetic court: "+DuelArena.issue(server));
        ModState.setEnabled(true,server);
        if (GameManager.get()==null) {
            GameManager.create();
            GameManager.get().setServer(server);
        }
        host.setGameMode(GameType.ADVENTURE);
        if (!LobbySystem.teleportToLobby(host)) throw new AssertionError("Cannot enter lobby");
        PlayerDataProvider.broadcastModState(server);
        QueueLobby.sync(host);
        var source=server.createCommandSourceStack().withSuppressedOutput();
        server.getCommands().performPrefixedCommand(source,"time set noon");
        server.getCommands().performPrefixedCommand(source,"weather clear");
    }

    static void record(ClientGameTestContext c) {
        boolean phases="1".equals(System.getenv("MYRIAD_DUEL_PHASES"));
        try (var world=c.worldBuilder().setUseConsistentSettings(true).create()) {
            var server=world.getServer();
            c.getInput().resizeWindow(phases?1920:1600,phases?1080:900);
            var reload=c.computeOnClient(mc->{
                mc.options.guiScale().set(3);
                mc.resizeGui();
                mc.getLanguageManager().setSelected(System.getenv().getOrDefault("MYRIAD_DUEL_LANG","zh_cn"));
                return mc.reloadResourcePacks();
            });
            c.waitFor(mc->reload.isDone() && mc.gui.overlay()==null && mc.player!=null,400);
            reload.join();
            server.runOnServer(DuelCapture::setup);
            var fixture=server.computeOnServer(ArenaFixtureChecks.Suite::new);
            try {
                if ("tips".equals(System.getenv("MYRIAD_DUEL_CAPTURE"))) {
                    hoverCards(c, server, fixture);
                    return;
                }
                server.runOnServer(s->{
                    var host=s.getPlayerList().getPlayers().getFirst();
                    var peer=fixture.player(51);
                    if (phases) {
                        // Embedded connections do not complete a second dimension loading handshake.
                        // Begin on actual ground in the same dimension the match will use.
                        var floor=DuelArena.spawn(false);
                        peer.teleportTo(floor.x,floor.y,floor.z);
                        host.connection.send(AiMatchRuntime.createUnlistedPlayerInfoPacket(java.util.List.of(peer)));
                    }
                });
                c.waitFor(mc->mc.level!=null && mc.level.dimension().equals(LobbyMap.KEY) && mc.player!=null
                        && ClientDataHolder.modEnabled() && LobbyClient.snapshot()!=null && status("free"),400);
                c.runOnClient(mc->mc.setScreenAndShow(null));
                c.getInput().pressKey(MyriadClient.KEY_LOBBY);
                c.waitForScreen(LobbyScreen.class);
                c.runOnClient(mc -> {
                    if (find(mc.gui.screen(), UI+"entry") != null) throw new AssertionError("Duplicate arena tab");
                });
                click(c,"archive.myriad.modes");
                click(c,UI+"entry");
                shot(c,"mode-selection");
                click(c,"lobby.myriad.open_duel");
                c.waitForScreen(DuelLobby.class);
                shot(c,"lobby");
                click(c,UI+"invite");
                click(c,UI+"challenge");
                c.waitFor(mc->status("inviting") && "ArenaFixture51".equals(DuelClient.view().other()),120);
                shot(c,"challenge");
                if(phases) {
                    opponent(c,server,fixture,"accept");
                } else {
                    click(c,UI+"cancel");
                    c.waitFor(mc->status("free"),100);
                    server.runOnServer(s->fixture.removePlayers());
                    click(c,UI+"ai");
                    shot(c,"configure");
                    click(c,UI+"fight");
                }
                try {
                    c.waitFor(mc->DuelClient.phase("PICK") && DuelClient.view().ai()!=phases
                            && DuelClient.view().rival().hero().isEmpty(),180);
                } catch(AssertionError timeout) {
                    throw new AssertionError("No blind pick, received "+c.computeOnClient(mc->DuelClient.view())
                            +" server phase="+server.computeOnServer(s->GameManager.get().getPhase()),timeout);
                }
                if(phases) {
                    opponent(c,server,fixture,"pick:lingyuan","lock");
                    c.waitFor(mc->DuelClient.view().rival().ready() && DuelClient.view().rival().hero().isEmpty(),100);
                }
                click(c,"character.myriad.lingyuan");
                c.waitFor(mc->DuelClient.view().self().hero().equals("lingyuan"),100);
                shot(c,"pick");
                click(c,UI+"lock");
                c.waitForScreen(DuelBuildScreen.class);
                c.waitFor(mc->DuelClient.phase("PREPARE") && !DuelClient.view().rival().hero().isEmpty(),100);
                String initial=c.computeOnClient(mc->DuelClient.view().build());
                click(c,BUILD+"clear");
                c.waitFor(mc->!initial.equals(DuelClient.view().build())
                        && DuelBuild.decode(DuelClient.view().build()).remaining()==6500,100);
                click(c,BUILD+"undo");
                c.waitFor(mc->initial.equals(DuelClient.view().build()),100);
                shot(c,"build");
                if(phases) opponent(c,server,fixture,"ready");
                click(c,BUILD+"ready");
                c.waitFor(mc->DuelClient.phase("COUNTDOWN") && mc.gui.screen()==null
                        && DuelClient.view().self().maxHp()>0 && !DuelClient.view().rival().visible()
                        && DuelClient.view().rival().maxHp()==0 && !DuelHud.opponentVisible(),120);
                c.waitFor(mc->CombatHudState.suppressesVanillaStatus() && TacticalBeltClient.replacesVanillaHotbar()
                        && TacticalBeltClient.showsBelt() && CombatHudState.current()!=null
                        && CombatHudState.current().activeSlots().size()==4,36);
                shot(c,"covered");
                c.waitFor(mc->DuelClient.phase("FIGHT") && ClientDataHolder.canFight() && DuelClient.view().canSurrender()!=phases,140);
                shot(c,"fight");
                // Prep freezes both seats. Place the fighters in open ground once combat starts.
                server.runOnServer(s->{
                    var center=DuelArena.center();
                    var pair=Duels.players();
                    for(int i=0;i<2;i++) {
                        var fighter=pair.get(i);
                        var destination=center.add(i==0?-6:6,0,0);
                        fighter.teleportTo(destination.x,destination.y,destination.z);
                        if(fighter.position().distanceToSqr(destination)>.01)
                            throw new AssertionError("Court placement rejected for seat "+i+" at "+fighter.position());
                    }
                    System.out.println("[MYRIAD-DUEL] server sight="+com.myriad.game.lane.VisionSystem.personallySeesHero(
                            pair.get(0),pair.get(1))+" positions="+pair.get(0).position()+" / "+pair.get(1).position());
                });
                try {
                    c.waitFor(mc->DuelHud.opponentVisible(),100);
                } catch(AssertionError timeout) {
                    String state=c.computeOnClient(mc->{
                        var v=DuelClient.view();
                        var target=mc.level.getPlayerByUUID(v.rival().id());
                        return "phase="+v.phase()+" visible="+v.rival().visible()+" hpMax="+v.rival().maxHp()
                                +" self="+mc.player.position()+" rival="+(target==null?"missing":target.position())
                                +" sight="+(target!=null && mc.player.hasLineOfSight(target))
                                +" fog="+com.myriad.client.render.FogOfWarClient.view().visible();
                    });
                    throw new AssertionError("No visible enemy on client: "+state,timeout);
                }
                shot(c,"visible");
                if(phases) phases(c,server,fixture);
                c.getInput().pressKey(InputConstants.KEY_ESCAPE);
                c.waitForScreen(PauseScreen.class);
                click(c,UI+"surrender");
                shot(c,"confirm");
                click(c,UI+"surrender");
                c.waitFor(mc->DuelClient.phase("LOBBY") && mc.level!=null && mc.level.dimension().equals(LobbyMap.KEY),220);
                c.waitForScreen(DuelResults.class);
                shot(c,"finish");
                System.out.println("[MYRIAD-DUEL] PASS "+(phases?"mirror, real-time 50/60/85/90s, swap":"AI")
                        +", lobby, challenge, blind pick, draft edit/undo, blocked and visible vitals, fight, surrender, return");
            } finally {
                server.runOnServer(s->{ Duels.abort(s); fixture.removePlayers(); });
            }
        }
    }

    private static void hoverCards(ClientGameTestContext c, TestServerContext server, ArenaFixtureChecks.Suite fixture) {
        c.waitFor(mc -> mc.level != null && mc.level.dimension().equals(LobbyMap.KEY) && ClientDataHolder.modEnabled(), 400);
        c.runOnClient(mc -> mc.setScreenAndShow(null));
        server.runOnServer(s -> MatchRoomChecks.duel(fixture, s.getPlayerList().getPlayers().getFirst(), null, "hanze", false));
        String role = "character.myriad.lingyuan";
        c.waitFor(mc -> DuelClient.phase("PICK") && find(mc.gui.screen(), role) != null, 180);
        String before = c.computeOnClient(mc -> DuelClient.view().self().hero());
        hover(c, role);
        shot(c, "role-hover");
        if (!c.computeOnClient(mc -> before.equals(DuelClient.view().self().hero()) && DuelClient.view().rival().hero().isEmpty()))
            throw new AssertionError("Hover changed blind pick");
        click(c, role);
        c.waitFor(mc -> DuelClient.view().self().hero().equals("lingyuan"), 100);
        click(c, UI + "lock");
        c.waitForScreen(DuelBuildScreen.class);
        String build = c.computeOnClient(mc -> DuelClient.view().build());
        String skill = c.computeOnClient(mc -> DuelBuildScreen.skill(DuelBuild.decode(build), 1).getString());
        hover(c, skill);
        shot(c, "skill-hover");
        if (!c.computeOnClient(mc -> build.equals(DuelClient.view().build()) && !DuelClient.view().self().ready()))
            throw new AssertionError("Hover changed the draft");
        System.out.println("[MYRIAD-DUEL] PASS blind pick and skill hover without selection or edits");
    }

    private static void opponent(ClientGameTestContext c,TestServerContext server,ArenaFixtureChecks.Suite fixture,String... actions) {
        long revision=c.computeOnClient(mc->DuelClient.view().revision());
        server.runOnServer(s->{
            var peer=fixture.players.getFirst();
            String diagnostic=" peer="+peer.getUUID()+" online="+(s.getPlayerList().getPlayer(peer.getUUID())==peer)
                    +" eligible="+ModState.isActiveFor(peer)+" alive="+peer.isAlive()+" dim="+peer.level().dimension()
                    +" pos="+peer.position()+" hostToken="+revision;
            // Only the host is a physical client. Resolve the second seat via the same production
            // server handler, using only that seat's own projection and its actual registered identity.
            DuelView[] inbox=new DuelView[1];
            fixture.onSend=(recipient,packet)->{
                if(recipient==peer && packet instanceof ClientboundCustomPayloadPacket msg
                        && msg.payload() instanceof DuelView v) inbox[0]=v;
            };
            try {
                Duels.handle(peer,new DuelActionPayload(0,"refresh"));
                for(String action:actions) {
                    var before=inbox[0];
                    if(before==null || before.revision()!=revision || action.equals("accept") && !before.status().equals("invited"))
                        throw new AssertionError("Wrong projection for "+action+" received="+before+diagnostic);
                    inbox[0]=null;
                    Duels.handle(peer,new DuelActionPayload(before.revision(),action));
                    var after=inbox[0];
                    if(after==null || action.equals("accept") && !after.status().equals("waiting")
                            || action.startsWith("pick:") && !after.self().hero().equals("lingyuan")
                            || (action.equals("ready") || action.equals("lock")) && !after.self().ready())
                        throw new AssertionError("Fixture action rejected "+action+" response="+after+diagnostic);
                    System.out.println("[MYRIAD-DUEL] "+action+" -> "+after.phase()+"/"+after.status()+diagnostic);
                }
            } finally {
                fixture.onSend=(player,packet)->{};
            }
        });
    }

    /** Follow the normal clock, including all server ticks. Only the synthetic opponent's position is staged. */
    private static void phases(ClientGameTestContext c,TestServerContext server,ArenaFixtureChecks.Suite fixture) {
        var oldView=c.computeOnClient(mc->mc.options.getCameraType());
        int fov=c.computeOnClient(mc->mc.options.fov().get());
        int distance=c.computeOnClient(mc->mc.options.renderDistance().get());
        boolean hidden=c.computeOnClient(mc->mc.gui.hud.isHidden());
        try {
            // The standard Fabric smoke profile uses a five-chunk camera. Move its far plane
            // beyond the opposite gallery and wait for the outer islands to arrive and settle.
            c.runOnClient(mc->{
                mc.options.renderDistance().set(Math.max(distance,13));
                mc.options.broadcastOptions();
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                mc.options.fov().set(70);
                if(!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
                TrainingCamera.view=new TrainingCamera.View(DuelArena.center().add(0,74,45),180,58);
            });
            c.waitFor(mc->{
                if(mc.level==null) return false;
                var center=net.minecraft.core.BlockPos.containing(DuelArena.center());
                for(int x=-80;x<=80;x+=16) for(int z=-80;z<=80;z+=16)
                    if(!mc.level.hasChunkAt(center.offset(x,0,z))) return false;
                return true;
            },320);
            c.waitTicks(96);
            shot(c,"arena");
            c.runOnClient(mc->TrainingCamera.view=new TrainingCamera.View(DuelArena.center().add(0,30,35),180,19));
            c.waitTicks(45);
            shot(c,"panorama");
            c.runOnClient(mc->TrainingCamera.view=new TrainingCamera.View(DuelArena.center().add(-9,25,32),-164.3f,15));
            c.waitTicks(30);
            shot(c,"stands");
            c.runOnClient(mc->{
                TrainingCamera.view=new TrainingCamera.View(DuelArena.center().add(0,29,27),180,45);
                if(mc.gui.hud.isHidden()) mc.gui.hud.toggle();
            });
            for(int tick:new int[]{1000,1200,1450,1700}) {
                c.waitFor(mc->DuelClient.phase("FIGHT") && DuelClient.view().elapsed()>=tick,1150);
                var v=c.computeOnClient(mc->DuelClient.view());
                double expected=24-18*Math.clamp(v.elapsed()-1200,0,500)/500.;
                if(v.elapsed()>tick+50 || Math.abs(v.radius()-expected)>.001 || v.ticks()+v.elapsed()!=1800)
                    throw new AssertionError("Unexpected ring sample "+v.elapsed()+" / "+v.radius()+" / "+v.ticks());
                System.out.println("[MYRIAD-DUEL] elapsed="+v.elapsed()+" radius="+v.radius()+" phase="+v.phase());
                shot(c,"ring-"+tick);
            }
            server.runOnServer(s->{
                var end=DuelArena.center().add(8,0,0);
                fixture.players.getFirst().teleportTo(end.x,end.y,end.z);
            });
            c.waitFor(mc->DuelClient.phase("FIGHT") && DuelClient.view().rival().visible()
                    && DuelClient.view().rival().hp()<DuelClient.view().rival().maxHp(),60);
            shot(c,"ring-loss");
            c.waitFor(mc->DuelClient.phase("BREAK") && DuelClient.view().self().score()==1
                    && DuelClient.view().rival().score()==0 && DuelClient.view().elapsed()==1800,140);
            c.waitTicks(20);
            shot(c,"round-win");
        } finally {
            c.runOnClient(mc->{
                TrainingCamera.view=null;
                mc.options.setCameraType(oldView);
                mc.options.fov().set(fov);
                mc.options.renderDistance().set(distance);
                mc.options.broadcastOptions();
                if(mc.gui.hud.isHidden()!=hidden) mc.gui.hud.toggle();
            });
        }
        c.waitFor(mc->DuelClient.phase("PREPARE") && DuelClient.view().round()==2
                && !DuelClient.view().self().blue() && DuelClient.view().canSurrender(),140);
        c.waitForScreen(DuelBuildScreen.class);
        shot(c,"new-side");
        opponent(c,server,fixture,"ready");
        click(c,BUILD+"ready");
        c.waitFor(mc->DuelClient.phase("FIGHT") && DuelClient.view().self().score()==1,140);
        shot(c,"second");
    }

    private static boolean status(String key) {
        return DuelClient.phase("LOBBY") && key.equals(DuelClient.view().status());
    }

    private static AbstractWidget find(Screen page,String key) {
        if (page!=null) for(var child:page.children())
            if(child instanceof AbstractWidget w && w.active && w.visible
                    && (w.getMessage().getContents() instanceof TranslatableContents t ? key.equals(t.getKey())
                    : key.equals(w.getMessage().getString()))) return w;
        return null;
    }

    private static void click(ClientGameTestContext c,String key) {
        System.out.println("[MYRIAD-DUEL] click "+key);
        hover(c,key);
        c.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
    }

    private static void hover(ClientGameTestContext c,String key) {
        c.waitFor(mc->find(mc.gui.screen(),key)!=null,100);
        var point=c.computeOnClient(mc->{
            var page=mc.gui.screen();
            var w=find(page,key);
            double x=w.getX()+w.getWidth()/2.,y=w.getY()+w.getHeight()/2.;
            if(page.getChildAt(x,y).orElse(null)!=w) throw new AssertionError("Obstructed control "+key);
            return new double[]{x*mc.getWindow().getScreenWidth()/page.width,y*mc.getWindow().getScreenHeight()/page.height};
        });
        c.getInput().setCursorPos(point[0],point[1]);
        c.waitFor(mc->{ var w=find(mc.gui.screen(),key); return w!=null && w.isHovered(); },40);
    }

    private static void shot(ClientGameTestContext c,String id) {
        c.waitTicks(3);
        System.out.println("[MYRIAD-DUEL] "+c.takeScreenshot("duel-"+id));
    }
}
