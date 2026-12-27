package com.myriad.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.MyriadClient;
import com.myriad.client.input.TacticalMapInput;
import com.myriad.client.state.MinimapClientState;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.intro.*;
import com.myriad.game.signal.TacticalMap;
import com.myriad.game.signal.TeamSignals;
import com.myriad.network.payload.*;
import java.io.IOException;
import java.nio.file.Files;
import net.minecraft.world.level.storage.LevelResource;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

@SuppressWarnings("UnstableApiUsage")
final class CooperationPlay {
    private static final boolean ASSISTED = "1".equals(System.getenv("MYRIAD_P06_ASSIST"));
    private static final String KEY="p06/tianxing/STANDARD/2/" + (ASSISTED ? "assist" : "normal");
    private final ClientGameTestContext client;
    private final MinecraftServer server;

    CooperationPlay(ClientGameTestContext client,MinecraftServer server) {
        this.client=client;
        this.server=server;
    }

    private static TrialStore profile(Minecraft mc) throws IOException {
        if (!mc.gameDirectory.getCanonicalFile().getName().equals("run-fabric-client-render-smoke"))
            throw new AssertionError("Requires isolated smoke profile");
        return new TrialStore(mc.gameDirectory.toPath(),mc.getUser().getProfileId());
    }

    // Only the seven prerequisite chapters are fixtures. P06 is earned by the course itself.
    static TrialStore.Progress prepare(Minecraft mc) {
        try {
            var store=profile(mc);
            var original=store.read();
            var progress=new TrialStore.Progress();
            for (int n=1;n<=8;n++) if (n!=6) {
                var card=Exercise.all().get("p0"+n);
                progress.book.record(card.asCourse("tianxing"),Exercise.Mode.STANDARD,false,100,1200,0);
            }
            progress.book.unlock(progress);
            if (progress.book.badges.contains(2)) throw new AssertionError("Early title");
            store.save(progress);
            return original;
        } catch (IOException ex) { throw new AssertionError(ex); }
    }

    static void restore(Minecraft mc, TrialStore.Progress original) {
        try { profile(mc).save(original); }
        catch (IOException e) { throw new AssertionError(e); }
    }

    private void perform(Consumer<ServerPlayer> action) {
        var call=server.submit(()->action.accept(server.getPlayerList().getPlayers().getFirst()));
        client.waitFor(mc->call.isDone(),100);
        call.join();
    }

    private void await(String hint,int timeout) {
        try { client.waitFor(mc->Trial.view().hint().contains(hint),timeout); }
        catch (AssertionError ex) {
            perform(p->System.out.println("[p06] expected "+hint+" view="+Trial.view()+" map="+TacticalMap.versionFor(p)
                    +" actors="+p.level().players().stream().map(a->a.getName().getString()+a.position()).toList()));
            throw ex;
        }
        System.out.println("[p06] "+server.getTickCount()+" "+Trial.view());
    }

    private void shot(String name) {
        if ("1".equals(System.getenv("MYRIAD_P06_CAPTURE")))
            System.out.println("[p06] "+client.takeScreenshot("p06-"+name));
    }

    private void command(double z,int choice,String name) {
        var input=client.getInput();
        input.holdKey(MyriadClient.KEY_TACTICAL_MAP);
        try {
            client.waitTicks(8);
            client.runOnClient(mc->{
                var area=TacticalMapInput.area();
                if (area==null) throw new AssertionError("Map closed "+Trial.view()+" available="+TeamSignalClient.available()
                        +" fight="+ClientDataHolder.canFight()+" map="+MinimapClientState.snapshot());
                var v=area.view();
                var point=v.project(area.projection(),-12.5,z+.5);
                var w=mc.getWindow();
                TacticalMapInput.move(mc,(point.x(v)-TacticalMapInput.cursorX())*w.getScreenWidth()/(double)w.getGuiScaledWidth(),
                        (point.y(v)-TacticalMapInput.cursorY())*w.getScreenHeight()/(double)w.getGuiScaledHeight());
            });
            if (choice!=0) input.pressKey(choice);
            client.waitTicks(2);
            shot(name);
            if (choice==0) input.pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
            else input.pressKey(InputConstants.KEY_RETURN);
            client.waitTicks(2);
        } finally { input.releaseKey(MyriadClient.KEY_TACTICAL_MAP); }
    }

    private long previousVersion;

    void skipAndRestart() {
        await("跨线集合",160);
        client.waitFor(mc->MinimapClientState.intel()!=null,100);
        previousVersion=client.computeOnClient(mc->MinimapClientState.snapshot().mapVersion());
        perform(p->{
            Trial.action(server,"skip");
            if (!Trial.view().debug() || TacticalMap.versionFor(p)!=0) throw new AssertionError("Live after skip");
        });
        client.waitTicks(4);
        client.runOnClient(mc->{
            try {
                var book=profile(mc).read().book;
                if (book.badges.contains(2) || book.records.containsKey(KEY)
                        || MinimapClientState.configured() || !com.myriad.client.hud.TeamHudOverlay.members().isEmpty())
                    throw new AssertionError("Skipped lesson retained map, record or badge");
            } catch (IOException e) { throw new AssertionError(e); }
        });
        perform(p->{
            Trial.action(server,"restart");
            if (ASSISTED) Trial.action(server,"assist");
        });
        client.waitTicks(5);
        System.out.println("[p06] skip: no score, no title, map retired");
    }

    void remote() {
        await("跨线集合",160);
        client.waitFor(mc->MinimapClientState.intel()!=null,100);
        client.waitTicks(25);
        client.runOnClient(mc->{
            var intel=MinimapClientState.intel();
            if (Trial.view().flag()==null || intel==null || !intel.frame().enemies().isEmpty()
                    || java.util.stream.IntStream.range(0,32).noneMatch(k->intel.row(k)!=0)
                    || java.util.stream.IntStream.range(0,32).noneMatch(k->intel.row(k)!=-1)
                    || com.myriad.client.hud.TeamHudOverlay.members().size()!=1)
                throw new AssertionError("Broken team view or waypoint");
        });
        perform(p->{
            long v=TacticalMap.versionFor(p);
            if (v==0 || GameManager.get().isQueuedMatch() || !AiMatchRuntime.seats().isEmpty()
                    || v==previousVersion || TeamSignals.request(p,new MapSignalRequest(previousVersion,.3,.4,2))
                    || TeamSignals.request(p,new MapSignalRequest(v,.3,.4,0,1,1))
                    || TeamSignals.acknowledge(p,new SignalAckRequest(v,999999)))
                throw new AssertionError("Invalid order, reply or match registration");
        });
        command(58,0,"unsafe");
        await("无法支援",50);
        client.waitTicks(3);
        shot("declined");
        client.runOnClient(mc->{
            var signals=TeamSignalClient.mapSignals(MinimapClientState.snapshot().mapVersion());
            if (signals.stream().noneMatch(s->s.replies().unavailable()==1)) throw new AssertionError("Missing refusal "+signals);
        });
        client.waitTicks(22);
        command(31,0,"gather");
        await("正在赶来",55);
        client.waitTicks(4);
        client.runOnClient(mc->{
            if (TeamSignalClient.mapSignals(MinimapClientState.snapshot().mapVersion()).stream()
                    .noneMatch(s->s.replies().coming()==1)) throw new AssertionError("Missing COMING");
        });
        shot("coming");
        await("30/100",220);
        client.waitTicks(5);
        client.runOnClient(mc->{
            try {
                var book=profile(mc).read().book;
                if (book.records.containsKey(KEY) || book.badges.contains(2)) throw new AssertionError("Award before reply");
            } catch (IOException e) { throw new AssertionError(e); }
        });
        var help=client.computeOnClient(mc->TeamSignalClient.mapSignals(MinimapClientState.snapshot().mapVersion())
                .stream().filter(s->!s.sender().equals(mc.player.getUUID()) && s.kind()==3).findFirst().orElseThrow());
        command(37,0,"reply");
        await("60/100",35);
        perform(p->{
            var ack=new SignalAckRequest(TacticalMap.versionFor(p),help.serial());
            if (!TeamSignals.acknowledge(p,ack)) throw new AssertionError("Repeat reply");
        });
        client.waitTicks(4);
        if (!Trial.view().hint().contains("60/100")) throw new AssertionError("Duplicate advanced progress");
        command(44,InputConstants.KEY_2,"retreat");
        await("会合",55);
        client.waitTicks(15);
        if (Trial.view().step()!=Course.Step.DRILL) throw new AssertionError("Award without reunion");
        client.runOnClient(mc->mc.player.setYRot(32));
        client.getInput().holdKey(options->options.keyUp);
        try { client.waitFor(mc->mc.player.getZ()>19.8,120); }
        finally { client.getInput().releaseKey(options->options.keyUp); }
        await("100 分",160);
        if (!Trial.view().saved()) throw new AssertionError("Unsaved result");
        perform(p->{
            var root = server.getWorldPath(LevelResource.ROOT);
            if (Files.exists(root.resolve("myriad_fabric_match.json")) || Files.exists(root.resolve("myriad_last_match.json"))
                    || TacticalMap.versionFor(p)!=0 || GameManager.get().isQueuedMatch()
                    || p.level().players().stream().noneMatch(a->a instanceof AiHeroPlayer && a.distanceTo(p)<5))
                throw new AssertionError("Wrong arrival or map lifetime");
        });
        client.runOnClient(CooperationPlay::verify);
        client.waitFor(mc->mc.gui.screen() instanceof com.myriad.client.intro.TrialScreen,150);
        client.waitTicks(3);
        shot("result");
        client.runOnClient(mc->InterfaceCapture.press(mc.gui.screen(),"试炼档案"));
        client.waitTicks(3);
        shot("title");
        for (int n=0;n<3;n++) client.runOnClient(mc->InterfaceCapture.press(mc.gui.screen(),"下一页"));
        client.waitTicks(3);
        shot("journal");
        client.runOnClient(mc->{mc.gui.screen().onClose();mc.gui.screen().onClose();});
        client.waitTicks(3);
    }

    static void verify(Minecraft mc) {
        try {
            var store=profile(mc);
            var doc=store.read();
            var result=doc.book.records.get(KEY);
            if (doc.completed || result==null || result.attempts!=1 || result.best.score()!=100
                    || doc.book.records.size()!=8 || doc.book.badges.contains(2)==ASSISTED) throw new AssertionError("Missing or duplicate award");
            System.out.println("[p06] saved="+result.best+" badges="+doc.book.badges);
        } catch (IOException e) { throw new AssertionError(e); }
    }
}
