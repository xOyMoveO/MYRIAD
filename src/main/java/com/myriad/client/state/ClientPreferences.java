package com.myriad.client.state;

import com.google.gson.*;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.hud.HudLayoutConfig.State;
import com.myriad.client.render.MinimapOverlay;
import java.io.IOException;
import java.nio.file.*;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import net.minecraft.client.Minecraft;

/** One local file per installation. No server, world or account dependency. */
public final class ClientPreferences {
    public static final int HERO_PAGE = 3;
    public static final List<String> HERO_OPTION_IDS = List.of("cendu", "shuo", "rivet", "sulan");
    private static final int LAYOUT_VERSION = 2;
    private static final float LEGACY_FLOATERS_X = .50F;
    private static final float LEGACY_FLOATERS_Y = .75F;

    public enum Option {
        // Page 0: 界面布局（通用）
        ANIMATIONS(0), TEAM_NUMBERS(0,0,0,1),
        // Page 1: 战斗显示（通用）
        NUMBERS(1), LAST_HIT(1), TRAIL(1), SELF(1), RESOURCE(1),
        HEALTH_SCALE(1,100,70,150), DAMAGE(1), HEAL(1), KILLS(1),
        // Page 2: 视觉效果（通用）
        HURT(2), BLOOD(2), VIGNETTE(2,100,0,100), CAMERA(2,100,0,100), EFFECTS(2,2,0,3),
        FOV(2,100,0,100), OTHER_FX(2,100,0,100), HIT_STOP(2), MATCH_BGM(2,80,0,100),
        // Page 3: 角色专属
        TIDE_RANGE("cendu"), TIDE_PREVIEW("cendu"), TIDE_METERS("cendu",0,0,1),
        TIDE_QUALITY("cendu",2,0,3), TIDE_AIR("cendu"),
        WEAPON_MOTION("shuo"), DIM("shuo"), FLASH_LIMIT("shuo",0,0,1), OWN_SKILLS("shuo",100,0,100),
        RIVET_CALLOUTS("rivet",0,0,1),
        SULAN_COSMETICS("sulan"), SULAN_QUALITY("sulan",2,0,3), SULAN_CAMERA("sulan");
        public final int page, initial, min, max;
        public final String hero;
        Option(int page) { this(page,null,1,0,1); }
        Option(int page,int initial,int min,int max) { this(page,null,initial,min,max); }
        Option(String hero) { this(HERO_PAGE,hero,1,0,1); }
        Option(String hero,int initial,int min,int max) { this(HERO_PAGE,hero,initial,min,max); }
        Option(int page,String hero,int initial,int min,int max) {
            this.page=page; this.hero=hero; this.initial=initial; this.min=min; this.max=max;
        }
        public boolean isHeroSpecific() { return hero!=null; }
        public int value() { return get().values.get(this); }
        public boolean on() { return value()!=0; }
        public void set(int value) { get().change(this,value); }
        public void toggle() { set(on()?0:1); }
    }

    private static ClientPreferences instance;
    private final Path file;
    private final EnumMap<Option,Integer> values = new EnumMap<>(Option.class);
    private final EnumMap<Element,State> layout = new EnumMap<>(Element.class);
    private boolean failed, preserveOriginal;

    public static ClientPreferences get() {
        if (instance == null) {
            var mc = Minecraft.getInstance();
            instance = new ClientPreferences(mc.gameDirectory.toPath().resolve("config"),
                    mc.getWindow().getGuiScaledWidth(),mc.getWindow().getGuiScaledHeight());
        }
        return instance;
    }

    public ClientPreferences(Path dir,int width,int height) {
        file = dir.resolve("myriad-client.json");
        defaults();
        if (Files.exists(file)) {
            try {
                var root = read(file);
                var options = root.getAsJsonObject("options");
                for (var key : Option.values()) if (options.has(key.name()))
                    values.put(key,Math.clamp(options.get(key.name()).getAsInt(),key.min,key.max));
                int layoutVersion = root.has("layoutVersion") ? root.get("layoutVersion").getAsInt() : 1;
                var hud = root.getAsJsonObject("hud");
                boolean migratedLayout = false;
                for (var e : Element.values()) {
                    var saved = HudLayoutConfig.stateFrom(hud,e);
                    if (e==Element.WORLD_BARS) {
                        layout.put(e,new State(.5f,.5f,1,saved.visible()));
                    } else if (e==Element.FLOATERS && layoutVersion < LAYOUT_VERSION
                            && Math.abs(saved.x()-LEGACY_FLOATERS_X) < 1e-4f
                            && Math.abs(saved.y()-LEGACY_FLOATERS_Y) < 1e-4f) {
                        layout.put(e,new State(e.defaultX(),e.defaultY(),saved.scale(),saved.visible()));
                        migratedLayout = true;
                    } else {
                        layout.put(e,saved);
                    }
                }
                if (migratedLayout) save();
            } catch (IOException | RuntimeException error) {
                defaults();
                try {
                    Files.move(file,file.resolveSibling("myriad-client.broken-"+System.currentTimeMillis()+".json"));
                    save();
                } catch (IOException backup) {
                    failed = preserveOriginal = true;
                    com.mojang.logging.LogUtils.getLogger().warn("Cannot preserve damaged preferences",backup);
                }
            }
            return;
        }
        migrate(dir,width,height);
    }

    private static JsonObject read(Path path) throws IOException {
        return JsonParser.parseString(Files.readString(path)).getAsJsonObject();
    }
    private void defaults() {
        for (var key : Option.values()) values.put(key,key.initial);
        for (var e : Element.values()) layout.put(e,HudLayoutConfig.defaults(e));
    }
    private void migrate(Path dir,int width,int height) {
        var old = dir.resolve("myriad_fabric_hud_layout.json");
        var map = dir.resolve("myriad_minimap.json");
        var health = dir.resolve("myriad-health.properties");
        if (!Files.exists(old) && !Files.exists(map) && !Files.exists(health)) return;
        try {
            var hud = Files.exists(old) ? read(old) : new JsonObject();
            if (hud.has("menuAnimations")) values.put(Option.ANIMATIONS,hud.get("menuAnimations").getAsBoolean()?1:0);
            for (var e : Element.values()) if (hud.has(e.id())) layout.put(e,HudLayoutConfig.stateFrom(hud,e));
            var pos = Files.exists(map) ? read(map) : new JsonObject();
            var m = layout.get(Element.MINIMAP);
            float x = pos.has("horizontal") ? pos.get("horizontal").getAsFloat() : 1;
            float y = pos.has("vertical") ? pos.get("vertical").getAsFloat() : 0;
            var legacy = hud.getAsJsonObject("minimap");
            float ax = legacy != null && legacy.has("x") ? m.x() : .92f;
            float ay = legacy != null && legacy.has("y") ? m.y() : .12f;
            layout.put(Element.MINIMAP,new State(migrateAxis(width,x,ax,.92f,m.scale()),
                    migrateAxis(height,y,ay,.12f,m.scale()),m.scale(),m.visible()));
        } catch (IOException | RuntimeException error) {
            com.mojang.logging.LogUtils.getLogger().warn("Cannot migrate HUD preferences",error);
        }
        var props = new Properties();
        if (Files.exists(health)) try (var in = Files.newInputStream(health)) {
            props.load(in);
            for (var key : new Option[]{Option.NUMBERS,Option.LAST_HIT,Option.TRAIL,Option.SELF,Option.RESOURCE})
                if ("false".equalsIgnoreCase(props.getProperty(key.name()))) values.put(key,0);
            values.put(Option.HEALTH_SCALE,Integer.parseInt(props.getProperty("scale","100")));
        } catch (IOException | RuntimeException error) {
            com.mojang.logging.LogUtils.getLogger().warn("Cannot migrate health preferences",error);
        }
        var bars = layout.get(Element.WORLD_BARS);
        values.put(Option.HEALTH_SCALE,Math.clamp(Math.round(values.get(Option.HEALTH_SCALE)*bars.scale()),70,150));
        layout.put(Element.WORLD_BARS,new State(.5f,.5f,1,bars.visible()));
        save();
    }
    private static float migrateAxis(int size,float relative,float anchor,float base,float scale) {
        float old = 6 + Math.round(Math.max(0,size-MinimapOverlay.SIZE-12)*Math.clamp(relative,0,1));
        float pixel = anchor*size + (old-base*size)*scale;
        return Math.clamp((pixel-6)/Math.max(1,size-MinimapOverlay.SIZE*scale-12),0,1);
    }

    public int value(Option key) { return values.get(key); }
    public void change(Option key,int value) {
        values.put(key,Math.clamp(value,key.min,key.max));
        save();
    }
    public State state(Element e) { return layout.get(e); }
    public void put(Element e,State state) { layout.put(e,state); }
    public Map<Element,State> snapshot() { return Map.copyOf(layout); }
    public void restore(Map<Element,State> copy) { layout.putAll(copy); save(); }
    public void resetHud() {
        for (var e : Element.values()) if (e != Element.WORLD_BARS) layout.put(e,HudLayoutConfig.defaults(e));
        save();
    }
    public void resetPage(int page) {
        for (var key : Option.values()) if (key.page == page) values.put(key,key.initial);
        if (page == 0) resetHud();
        else {
            if (page == 1) layout.put(Element.WORLD_BARS,HudLayoutConfig.defaults(Element.WORLD_BARS));
            if (page == 2) {
                var marker = state(Element.FEEDBACK);
                layout.put(Element.FEEDBACK, new State(marker.x(), marker.y(), marker.scale(),
                        HudLayoutConfig.defaults(Element.FEEDBACK).visible()));
            }
            save();
        }
    }
    public void resetHero(String heroId) {
        for (var key : Option.values()) if (Objects.equals(key.hero, heroId)) values.put(key, key.initial);
        save();
    }
    public void resetAll() { defaults(); save(); }
    public boolean failed() { return failed; }
    public void save() {
        if (preserveOriginal) return;
        var root = new JsonObject();
        var gson = new GsonBuilder().setPrettyPrinting().create();
        var hud = new JsonObject();
        layout.forEach((key,state) -> hud.add(key.id(),gson.toJsonTree(state)));
        root.addProperty("layoutVersion", LAYOUT_VERSION);
        root.add("hud",hud);
        root.add("options",gson.toJsonTree(values));
        try {
            Files.createDirectories(file.getParent());
            Path tmp = Files.createTempFile(file.getParent(),"myriad-client-", ".tmp");
            try {
                Files.writeString(tmp,gson.toJson(root));
                try { Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING); }
                catch (AtomicMoveNotSupportedException ex) { Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING); }
                failed = false;
            } finally { Files.deleteIfExists(tmp); }
        } catch (IOException error) {
            failed = true;
            com.mojang.logging.LogUtils.getLogger().warn("Cannot save local preferences",error);
        }
    }
}
