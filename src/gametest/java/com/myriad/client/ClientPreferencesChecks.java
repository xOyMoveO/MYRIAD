package com.myriad.client;

import com.myriad.client.hud.HudGeometry;
import com.myriad.client.hud.HudHistory;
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
public final class ClientPreferencesChecks {
    public static void runStandalone(GameTestHelper h) {
        run(h);
        h.succeed();
    }
    public static void run(GameTestHelper h) {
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
    private static void check(GameTestHelper h,Path dir) throws IOException {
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
        for (var key : Option.values()) {
            if (key.isHeroSpecific()) {
                h.assertTrue(key.page == ClientPreferences.HERO_PAGE && ClientPreferences.HERO_OPTION_IDS.contains(key.hero),
                        "Hero option must belong to HERO_PAGE and known hero: " + key);
            } else {
                h.assertTrue(key.page >= 0 && key.page < ClientPreferences.HERO_PAGE,
                        "General option must belong to general pages 0..2: " + key);
            }
        }
        fresh.change(Option.TIDE_QUALITY, 0);
        fresh.change(Option.SULAN_COSMETICS, 0);
        fresh.change(Option.OWN_SKILLS, 40);
        fresh.change(Option.CAMERA, 25);
        fresh.resetPage(2);
        h.assertTrue(fresh.value(Option.CAMERA) == Option.CAMERA.initial
                && fresh.value(Option.TIDE_QUALITY) == 0 && fresh.value(Option.SULAN_COSMETICS) == 0
                && fresh.value(Option.OWN_SKILLS) == 40,
                "General page reset must not clear hero-specific options");
        fresh.resetHero("cendu");
        h.assertTrue(fresh.value(Option.TIDE_QUALITY) == Option.TIDE_QUALITY.initial
                && fresh.value(Option.SULAN_COSMETICS) == 0 && fresh.value(Option.OWN_SKILLS) == 40,
                "Per-hero reset only restores that hero's options");
        fresh.resetAll();
        Files.writeString(dir.resolve("myriad-client.json"),
                "{\"hud\":{\"floaters\":{\"x\":0.5,\"y\":0.75,\"scale\":1.25,\"visible\":false}},\"options\":{}}");
        var migrated = new ClientPreferences(dir, 960, 540);
        h.assertTrue(migrated.state(Element.FLOATERS).equals(new State(
                        Element.FLOATERS.defaultX(), Element.FLOATERS.defaultY(), 1.25f, false)),
                "Legacy default floaters anchor migrates to combat-panel default while preserving scale and visibility");
        migrated.put(Element.FLOATERS, new State(0.5f, 0.75f, 1f, true));
        migrated.save();
        var intentional = new ClientPreferences(dir, 960, 540);
        h.assertTrue(intentional.state(Element.FLOATERS).equals(new State(0.5f, 0.75f, 1f, true)),
                "Explicit v2 floaters placement at (0.50, 0.75) is preserved across restarts");
        for (int[] size : new int[][]{{960, 540}, {640, 360}}) {
            var combat = com.myriad.client.hud.CombatHudLayout.at(size[0], size[1], 0F, 1F, 1F, 0, 0, false);
            var floater = HudGeometry.at(Element.FLOATERS, HudLayoutConfig.defaults(Element.FLOATERS), size[0], size[1]);
            h.assertTrue(combat != null && floater.y() + floater.h() <= combat.bounds().y()
                    && floater.x() >= combat.bounds().x() && floater.x() + floater.w() <= combat.bounds().right(),
                    "Default floaters box sits above personal combat panel at " + size[0] + "x" + size[1]);
        }
        h.assertTrue(Files.readString(old).equals(legacy),"Legacy backup must not be rewritten");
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
