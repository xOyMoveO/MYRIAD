package com.myriad.client;

import com.myriad.client.hud.HudGeometry;
import com.myriad.client.hud.RealmLocationHud;
import com.myriad.client.hud.HudHistory;
import com.myriad.client.hud.HudProfiles;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.hud.HudLayoutConfig.State;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.state.ClientPreferences.Option;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import net.minecraft.gametest.framework.GameTestHelper;

/** Isolated filesystem round-trips, independent of the player's real game directory. */
final class ClientPreferencesChecks {
    static void run(GameTestHelper h) {
        try {
            Path dir=Files.createTempDirectory("myriad-options-");
            try { check(h,dir); }
            finally {
                try (var files=Files.list(dir)) {
                    for (var file:files.toList()) Files.delete(file);
                }
                Files.delete(dir);
            }
        } catch (IOException e) { throw new IllegalStateException(e); }
    }
    private static void checkRealmCard(GameTestHelper h) {
        var info = RealmLocationHud.reserve(Element.INFO, new HudGeometry.Box(6, 6, 148, 25, 1), null, 6, 240);
        var cards = new HudGeometry.Box(6, 37, 296, 242, 2);
        var team = RealmLocationHud.reserve(Element.TEAM, cards, info, 6, 240);
        h.assertTrue(info.y() == 48 && team.y() >= info.y() + info.h() + 6 && team.y() + team.h() <= 240,
                "Stack information and oversized team panels below the location card");
        h.assertTrue(RealmLocationHud.reserve(Element.TEAM, cards, null, 6, 240).y() == 48,
                "A hidden information group leaves no empty row");
        var custom = new HudGeometry.Box(300, 12, 148, 25, 1);
        h.assertTrue(RealmLocationHud.reserve(Element.INFO, custom, null, 6, 240).equals(custom),
                "A moved HUD outside the badge retains its position");
        var announcement = new HudGeometry.Box(48, 12, 224, 58, 1);
        var compact = RealmLocationHud.reserve(Element.ANNOUNCEMENTS, announcement, null, 4, 240);
        h.assertTrue(compact.x() >= 122 && compact.x() + compact.w() == 272,
                "A narrow notification avoids the badge without extending toward the minimap");
    }

    private static void checkClassicAnchors(GameTestHelper h, Path dir) throws IOException {
        Path file = dir.resolve("myriad-client.json");
        String themed = """
                {"hudVersion":2,"options":{"HUD_DECOR":1,"UI_MODE":1,"HURT_DIRECTION":0},
                 "hud":{"info":{"x":0.5,"y":0,"scale":1.3,"visible":false},"team":{"x":1,"y":0.23},
                        "target":{"x":0.5,"y":0.08},"minimap":{"x":0,"y":0},
                        "combat":{"x":0,"y":1},"belt":{"x":0.5,"y":1},
                        "kill_feed":{"x":0.1,"y":0.6,"scale":0.8,"visible":false}}}
                """;
        Files.writeString(file, themed);
        var migrated = new ClientPreferences(dir, 640, 360);
        h.assertTrue(migrated.state(Element.INFO).equals(new State(.02f,.04f,1.3f,false))
                && migrated.state(Element.TEAM).equals(new State(.02f,.14f,1,true))
                && migrated.state(Element.MINIMAP).equals(new State(1,0,1,true))
                && migrated.state(Element.TARGET).equals(new State(.5f,.05f,1,true)), "Restore themed v2 defaults");
        h.assertTrue(migrated.state(Element.KILL_FEED).equals(new State(.1f,.6f,.8f,false))
                && migrated.state(Element.COMBAT).x()==0 && migrated.state(Element.BELT).x()==.5f
                && migrated.value(Option.UI_MODE)==1 && migrated.value(Option.HURT_DIRECTION)==0,
                "v2 never replays the old belt swap or resets user preferences");
        var topLeft = new State(0,0,1,true);
        migrated.put(Element.MINIMAP, topLeft);
        migrated.save();
        h.assertTrue(new ClientPreferences(dir,320,240).snapshot().equals(migrated.snapshot()),
                "Manual top-left placement survives a second launch");
        Files.writeString(file, themed.replace("\"HUD_DECOR\":1,", ""));
        h.assertTrue(new ClientPreferences(dir,640,360).state(Element.MINIMAP).equals(topLeft),
                "Preserve pre-theme v2 choices");
        Files.writeString(file, themed.replace("\"x\":0,\"y\":0", "\"x\":0.36,\"y\":0.91"));
        h.assertTrue(new ClientPreferences(dir,640,360).state(Element.MINIMAP).equals(new State(.36f,.91f,1,true)),
                "Keep custom v2 coordinates");
        Files.delete(file);
    }

    private static void check(GameTestHelper h,Path dir) throws IOException {
        checkClassicAnchors(h,dir);
        checkRealmCard(h);
        var export = dir.resolve("myriad-hud.json");
        for (var preset : HudProfiles.Preset.values()) {
            var original = HudProfiles.preset(preset);
            HudProfiles.save(export, original);
            h.assertTrue(original.equals(HudProfiles.load(export)), "HUD profile round trip " + preset);
        }
        Files.writeString(export, "{\"combat\":{\"x\":0.3,\"y\":0.8,\"scale\":1.1}}");
        h.assertTrue(HudProfiles.load(export).get(Element.COMBAT).equals(new State(.3f,.8f,1.1f,true)),
                "Old flat layout imports only the recognized positions");
        Files.writeString(export, "{\"hud\":{\"team\":{\"x\":0.2,\"y\":\"NaN\"}}}");
        boolean malformed = false;
        try { HudProfiles.load(export); } catch (IOException expected) { malformed = true; }
        h.assertTrue(malformed, "Invalid imported coordinates do not overwrite live preferences");
        var old=dir.resolve("myriad_fabric_hud_layout.json");
        String legacy="""
                {"menuAnimations":false, "minimap":{"x":0.82,"y":0.22,"scale":1,"visible":false},
                "combat":{"x":0.23,"y":0.91,"scale":1.25},"world_bars":{"x":0.2,"scale":1.2,"visible":false}}
                """;
        Files.writeString(old,legacy);
        Files.writeString(dir.resolve("myriad_minimap.json"),"{\"horizontal\":0.5,\"vertical\":0.5}");
        Files.writeString(dir.resolve("myriad-health.properties"),"scale=110\nLAST_HIT=false\n");
        var a=new ClientPreferences(dir,800,500);
        var map=HudGeometry.at(Element.MINIMAP,a.state(Element.MINIMAP),800,500);
        h.assertTrue(map.x()==243 && map.y()==223 && !a.state(Element.MINIMAP).visible(),
                "Combine legacy HUD offset and local minimap placement exactly once");
        h.assertTrue(a.value(Option.ANIMATIONS)==0 && a.value(Option.LAST_HIT)==0
                && a.value(Option.HEALTH_SCALE)==132 && a.state(Element.WORLD_BARS).x()==.5f,
                "Preserve old options and scale but keep world bars anchored");
        a.change(Option.CAMERA,30);
        a.change(Option.DAMAGE,0);
        var b=new ClientPreferences(dir,320,240);
        h.assertTrue(a.snapshot().equals(b.snapshot()) && b.value(Option.CAMERA)==30 && b.value(Option.DAMAGE)==0,
                "Restart restores normalized positions and choices at another resolution");
        b.resetHud();
        var hud=new ClientPreferences(dir,320,240);
        h.assertTrue(hud.state(Element.COMBAT).equals(HudLayoutConfig.defaults(Element.COMBAT))
                && hud.state(Element.MINIMAP).visible() && !hud.state(Element.WORLD_BARS).visible()
                && hud.value(Option.CAMERA)==30 && hud.value(Option.DAMAGE)==0 && hud.value(Option.ANIMATIONS)==0,
                "HUD reset preserves all other categories after a restart");
        hud.resetPage(1);
        h.assertTrue(hud.value(Option.DAMAGE)==1 && hud.state(Element.WORLD_BARS).visible()
                && hud.value(Option.CAMERA)==30 && hud.value(Option.ANIMATIONS)==0, "Category reset is isolated");
        hud.put(Element.FEEDBACK, new State(.3f, .4f, 1.2f, false));
        hud.resetPage(2);
        var visual = new ClientPreferences(dir,320,240);
        h.assertTrue(visual.state(Element.FEEDBACK).equals(new State(.3f, .4f, 1.2f, true))
                && visual.value(Option.CAMERA)==Option.CAMERA.initial && visual.value(Option.ANIMATIONS)==0,
                "Visual reset restores the hit marker without moving or resizing it");
        visual.resetAll();
        var fresh=new ClientPreferences(dir,800,500);
        for (var key : Option.values()) h.assertTrue(fresh.value(key)==key.initial,"Full reset " + key);
        for (var key : Element.values()) h.assertTrue(fresh.state(key).equals(HudLayoutConfig.defaults(key)),"Reset " + key);
        h.assertTrue(Files.readString(old).equals(legacy),"Legacy backup must not be rewritten");
        var config = dir.resolve("myriad-client.json");
        var previous = com.google.gson.JsonParser.parseString(Files.readString(config)).getAsJsonObject();
        previous.getAsJsonObject("options").addProperty("KILLS", 0);
        previous.getAsJsonObject("options").remove("KILL_SOUND");
        previous.getAsJsonObject("hud").remove("kill_feed");
        previous.getAsJsonObject("hud").getAsJsonObject("announcements").addProperty("visible", false);
        Files.writeString(config, previous.toString());
        h.assertTrue(!HudProfiles.load(config).get(Element.KILL_FEED).visible()
                && !HudProfiles.preset(HudProfiles.Preset.IMMERSIVE).get(Element.KILL_FEED).visible(),
                "Legacy HUD imports and the immersive preset hide the kill feed");
        var migrated = new ClientPreferences(dir, 800, 500);
        h.assertTrue(migrated.value(Option.KILLS) == 0 && migrated.value(Option.KILL_SOUND) == 0
                && !migrated.state(Element.KILL_FEED).visible(), "Legacy hidden and muted notices stay off");
        migrated.change(Option.KILL_SOUND, 1);
        var audioOnly = new ClientPreferences(dir, 800, 500);
        h.assertTrue(audioOnly.value(Option.KILLS) == 0 && audioOnly.value(Option.KILL_SOUND) == 1,
                "An explicit independent sound choice survives another restart");
        Files.writeString(dir.resolve("myriad-client.json"),"{broken");
        var recovered=new ClientPreferences(dir,800,500);
        try (var files=Files.list(dir)) {
            var backup=files.filter(p->p.getFileName().toString().startsWith("myriad-client.broken-")).findFirst().orElseThrow();
            h.assertTrue(Files.readString(backup).equals("{broken") && !recovered.failed()
                    && recovered.value(Option.ANIMATIONS)==1,"Damaged file is retained and defaults replace it");
        }
        for (var e : new Element[]{Element.MINIMAP,Element.TEAM,Element.TARGET,Element.ANNOUNCEMENTS,Element.PROMPTS,Element.FLOATERS})
            for (float pos:new float[]{0,1}) for (float scale:new float[]{.5f,1,2}) {
                var box=HudGeometry.at(e,new State(pos,pos,scale,true),320,180);
                h.assertTrue(box.x()>=0 && box.y()>=0 && box.x()+box.w()<=320 && box.y()+box.h()<=180,
                        "Scaled bounds stay on screen for "+e);
            }
        var history=new HudHistory();
        Map<Element,State> state=Map.of();
        for (int i=0;i<35;i++) {
            var next=Map.of(Element.INFO,new State(i/40f,0,1,true));
            history.record(state,next);
            state=next;
        }
        for (int i=0;i<30;i++) state=history.step(state,false);
        h.assertTrue(!history.available(false) && state.get(Element.INFO).x()==.1f,"Keep last 30 actions only");
        var redone=history.step(state,true);
        h.assertTrue(redone.get(Element.INFO).x()==.125f,"Redo one action");
        history.record(redone,Map.of());
        h.assertTrue(!history.available(true),"New edits clear redo");
    }
}
