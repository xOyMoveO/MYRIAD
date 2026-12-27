package com.myriad.client;

import com.myriad.client.gui.astral.Opening;
import com.myriad.client.hud.HudGeometry;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.gui.astral.Timeline;
import com.myriad.client.gui.astral.TitleLayout;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.state.ClientPreferences.Option;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Map;

/** Physical-client checks: local options and geometry only. No event consumption or server state mutation. */
final class InterfaceChecks {
    static void verify(ClientAssertions h) {
        var unknown = new net.minecraft.client.renderer.entity.state.AvatarRenderState();
        unknown.id = -1;
        unknown.entityType = net.minecraft.world.entity.EntityTypes.PLAYER;
        h.assertTrue(!com.myriad.client.gui.lobby.HeroStage.isPreview(unknown),
                "A missing player id must not exempt a world avatar from fog");
        for (int[] size:new int[][]{{320,240},{480,270},{640,360},{768,480},{1280,720},{1920,1080},
                {2560,1440},{3840,2160},{3440,1440},{5120,1440},{720,540}}) {
            for(int scale=1;scale<=8;scale++) {
                int w=size[0]/scale,height=size[1]/scale;
                if(w<300 || height<180) continue;
                var l=TitleLayout.of(w,height);
                var plate=HudGeometry.at(HudLayoutConfig.Element.INFO,HudLayoutConfig.defaults(HudLayoutConfig.Element.INFO),w,height);
                int y=HudGeometry.noticeTop(plate,(w-150)/2,150);
                boolean clear = (w-150)/2 >= plate.x()+plate.w() || y >= plate.y()+plate.h()+3;
                h.assertTrue(clear && y+14<height/2,"Reconnect overlaps faction or crosshair");
                h.assertTrue(l.logoY()>=0 && l.logoY()+l.logoWidth()*3/4<l.top(),"logo/menu overlap");
                h.assertTrue(l.left()+l.width()+l.height()+4<w,"resume actions clipped");
                h.assertTrue(l.y(5)+l.height()<height-l.toolbar()-l.toolbar()/4,"footer overlap");
                h.assertTrue(l.stride()>l.height(),"touch targets overlap");
            }
        }
        h.assertTrue(HudGeometry.noticeTop(null,50,150)==18,"Hidden scoreboard should not offset notices");
        h.assertTrue(HudGeometry.noticeTop(new HudGeometry.Box(0,6,40,18,1),50,150)==18,"Unrelated panel moved notice");
        h.assertTrue(Opening.durationMillis(0,false,true)==7000,"first visit must get the full sequence");
        h.assertTrue(Opening.durationMillis(0,true,true)==2000,"return visit must get a short sequence");
        h.assertTrue(Opening.durationMillis(1,false,true)==2000,"first visit must respect short mode");
        h.assertTrue(Opening.durationMillis(2,false,true)==0,"disabled intro");
        h.assertTrue(Opening.durationMillis(0,false,false)==0,"motion limit");
        h.assertTrue(Opening.percent(0)==0 && Opening.percent(1)==100,"reload endpoints");
        h.assertTrue(Opening.percent(.9999f)==99,"premature completion");
        for (float invalid:new float[]{Float.NaN, Float.POSITIVE_INFINITY, -.03f, 1.1f})
            h.assertTrue(Opening.percent(invalid)==-1,"untrusted reload fraction");
        var clicks=new Opening.ClickGuard();
        clicks.remember(0,1);
        h.assertTrue(clicks.consume(0,250000000L) && !clicks.consume(0,250000000L),"guard consumes exactly once");
        clicks.remember(0,1);
        h.assertTrue(!clicks.consume(0,250000001L),"guard expires at 250 ms");
        clicks.remember(0,1);
        h.assertTrue(!clicks.consume(1,10L),"guard blocks a different button");
        int[] now={0}, calls={0};
        var t=new Timeline(100,()->now[0]).at(50,()->calls[0]++).at(99,()->calls[0]++);
        now[0]=49;
        h.assertTrue(t.advance(true,1)<.5 && calls[0]==0,"early sound");
        now[0]=50;
        t.advance(true,1); t.advance(true,1);
        h.assertTrue(calls[0]==1,"cue must fire once");
        t.close();
        now[0]=101;
        h.assertTrue(t.advance(true,1)==1 && calls[0]==1,"cue after return");
        var still=new Timeline(10,()->now[0]).at(0,()->calls[0]++);
        h.assertTrue(still.advance(false,1)==1 && calls[0]==1,"reduced motion emitted a cue");
        try {
            var dir=Files.createTempDirectory("myriad-interface");
            var existing=new ClientPreferences(dir,480,270);
            h.assertTrue(existing.value(Option.UI_ACCENT)==0,"default jade accent");
            existing.updateOptions(Map.of(Option.ANIMATIONS,0,Option.UI_MODE,12,Option.UI_PARTICLES,-1,
                    Option.UI_ACCENT,7,Option.HUD_OPACITY,4));
            var saved=new ClientPreferences(dir,640,360);
            h.assertTrue(saved.value(Option.UI_ACCENT)==2 && saved.value(Option.HUD_OPACITY)==30,"clamped theme options");
            h.assertTrue(saved.value(Option.UI_MODE)==2 && saved.value(Option.UI_PARTICLES)==0,"option bounds");
            h.assertTrue(saved.value(Option.ANIMATIONS)==0 && saved.value(Option.UI_QUALITY)==1,"preference migration");
            h.assertTrue(existing.snapshot().equals(saved.snapshot()),"HUD moved");
            var id = new java.util.UUID(42, 1);
            var mute = new ClientPreferences.Filter("Ally", true, false);
            existing.applyMap(Map.of(Option.MAP_PALETTE,4,Option.MAP_ALLY,0xFF8B01,Option.MAP_LOW,1),
                    Map.of(id,mute));
            existing.resetHud();
            var filters = new ClientPreferences(dir,640,360);
            h.assertTrue(filters.filter(id).equals(mute) && filters.value(Option.MAP_ALLY)==0xFF8B01
                    && filters.value(Option.MAP_PALETTE)==4 && filters.value(Option.MAP_LOW)==1,
                    "E7 player filters, colors and low settings survive a layout reset");
            filters.applyMap(Map.of(), Map.of(id,new ClientPreferences.Filter("Ally",false,false)));
            h.assertTrue(new ClientPreferences(dir,480,270).filters().isEmpty(), "E7 remove player filter");
            Files.delete(dir.resolve("myriad-client.json"));
            var file=dir.resolve("myriad-client.json");
            Files.createDirectory(file);
            existing.change(Option.UI_MODE,1);
            h.assertTrue(existing.canRetrySave() && existing.value(Option.UI_MODE)==1,"failed save loses preference");
            Files.delete(file);
            existing.save();
            h.assertTrue(!existing.failed() && !existing.canRetrySave(),"retry did not clear save error");
            h.assertTrue(new ClientPreferences(dir,480,270).value(Option.UI_MODE)==1,"retry lost latest preference");
            Files.delete(file);
            Files.delete(dir);
        } catch(IOException e) { throw new AssertionError(e); }
    }
}
