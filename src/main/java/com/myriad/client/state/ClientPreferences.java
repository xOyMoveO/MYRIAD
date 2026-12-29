package com.myriad.client.state;

import com.google.gson.*;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.hud.HudLayoutConfig.State;
import com.myriad.client.render.MinimapOverlay;
import java.io.IOException;
import java.nio.file.*;
import java.util.EnumMap;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;
import java.util.Properties;
import net.minecraft.client.Minecraft;

/** One local file per installation. No server, world or account dependency. */
public final class ClientPreferences {
    public enum Option {
        BRANCH_PROMPT(4), HUB_SUGGEST(4), HUB_AUTO_CLOSE(4,0,0,1),
        PARTY_PRIVACY(4,0,0,2), PARTY_COOLDOWN(4,15,0,120), AI_INVITES(4), ANIMATIONS(0), KEY_GUIDE(0), TIDE_PREVIEW(0), TIDE_RANGE(0), TIDE_METERS(0,0,0,1), TIDE_QUALITY(2,2,0,3), TIDE_AIR(2), TEAM_NUMBERS(0,0,0,1), NUMBERS(1), LAST_HIT(1), TRAIL(1), SELF(1), RESOURCE(1),
        HEALTH_SCALE(1,100,70,150), DAMAGE(1), HEAL(1), KILLS(1), KILL_SOUND(1), KILL_SINGLE(1,0,0,1),
        HURT(2), HURT_DIRECTION(2), BLOOD(2), VIGNETTE(2,100,0,100), CAMERA(2,100,0,100), EFFECTS(2,2,0,3),
        FOV(2,100,0,100), WEAPON_MOTION(2), DIM(2), FLASH_LIMIT(2,0,0,1),
        OWN_SKILLS(2,100,0,100), OTHER_FX(2,100,0,100), HIT_STOP(2), RIVET_CALLOUTS(2,0,0,1), MATCH_BGM(2,80,0,100),
        SIGNAL_SOUND(0), SIGNAL_VOLUME(0,100,0,100), SIGNAL_VOICE(0), SIGNAL_CAPTIONS(0), MAP_TOGGLE(0,0,0,1), MAP_ROTATE(0,0,0,1), MAP_OFFERED(4,0,0,1),
        MAP_FRAME(5), MAP_OPACITY(5,100,40,100), MAP_PORTRAITS(5,100,75,125),
        MAP_HEALTH(5), MAP_ULT(5), MAP_TIMERS(5), MAP_LOW(5,0,0,1), MAP_AI(5,2,0,2),
        MAP_PALETTE(5,0,0,4), MAP_ALLY(5,0x62C7FF,0,0xFFFFFF), MAP_ENEMY(5,0xFF7068,0,0xFFFFFF),
        SULAN_COSMETICS(2), SULAN_QUALITY(2,2,0,3), SULAN_CAMERA(2),
        FENJUE_COSMETICS(2), FENJUE_TRAIL(2), FENJUE_HIT_STOP(2),
        CHIXIAO_COSMETICS(2), TIANXING_COSMETICS(2), LINGYUAN_COSMETICS(2), HANZE_COSMETICS(2),
        YUNSHENG_COSMETICS(2), SHUO_COSMETICS(2), RIVET_COSMETICS(2), CENDU_COSMETICS(2),
        YINGXIAO_COSMETICS(2), QINGLUO_COSMETICS(2), XUANCHEN_COSMETICS(2),
        YIKE_COSMETICS(2), LUOXIA_COSMETICS(2), KEHENG_COSMETICS(2), JIE_COSMETICS(2),
        QINUO_COSMETICS(2), QINUO_LESSONS(2), QINUO_PREVIEW(2),
        YINZHE_COSMETICS(2), TWIN_LESSONS(2), TWIN_RELAY(2), TWIN_ARROWS(2), TWIN_THREAD(2), TWIN_PATH(2),
        TWIN_TRANSITION(2), TWIN_INHERIT(2,0,0,1),
        HUD_DECOR(0), HUD_OPACITY(0,100,30,100), TEAM_SIGNALS(0), FLOAT_SELF(1,0,0,1), FLOAT_REWARDS(1), HEARTBEAT(2),
        UI_MODE(3,0,0,2), UI_ACCENT(3,0,0,2), UI_QUALITY(3,1,0,3), UI_MENU(3), UI_PAUSE(3), UI_INVENTORY(3),
        UI_CHAT(3), UI_LOADING(3), UI_DEATH(3), UI_LISTS(3), UI_BACKGROUND(3),
        UI_PARTICLES(3,65,0,100), UI_BLUR(3,35,0,100), UI_SPEED(3,100,50,150),
        UI_INTRO(3,0,0,2), UI_VOLUME(3,70,0,100), ANNOUNCER_VOLUME(3,80,0,100),
        HERO_VOLUME(3,80,0,100), AUDIO_CAPTIONS(3), UI_SEEN(4,0,0,1);
        public final int page, initial, min, max;
        Option(int page) { this(page,1,0,1); }
        Option(int page,int initial,int min,int max) {
            this.page=page; this.initial=initial; this.min=min; this.max=max;
        }
        public int value() { return get().values.get(this); }
        public boolean on() { return value()!=0; }
        public void set(int value) { get().change(this,value); }
        public void toggle() { set(on()?0:1); }
    }

    private static final int HUD_VERSION = 3;
    private static ClientPreferences instance;
    private final Path file;
    private final EnumMap<Option,Integer> values = new EnumMap<>(Option.class);
    private final EnumMap<Element,State> layout = new EnumMap<>(Element.class);
    private boolean failed, preserveOriginal;

    public record Filter(String name, boolean mute, boolean hide) {}
    private final Map<UUID, Filter> filters = new HashMap<>();
    public Map<UUID, Filter> filters() { return Map.copyOf(filters); }
    public Filter filter(UUID player) { return filters.get(player); }

    public void applyMap(Map<Option,Integer> options, Map<UUID,Filter> choices) {
        filters.clear();
        choices.forEach((id, filter) -> { if (filter.mute || filter.hide) filters.put(id, filter); });
        updateOptions(options);
    }

    private void readFilters(JsonElement data) {
        if (data == null || !data.isJsonObject()) return;
        var gson = new Gson();
        for (var entry : data.getAsJsonObject().entrySet()) {
            try {
                var filter = gson.fromJson(entry.getValue(), Filter.class);
                if (filter != null && filter.name != null && filter.name.length() <= 64 && (filter.hide || filter.mute))
                    filters.put(UUID.fromString(entry.getKey()), filter);
            } catch (RuntimeException ignored) {
                // A malformed per-player entry does not invalidate the rest of the layout.
            }
        }
    }

    /** Never stores a replacement for an existing binding. The undo record contains only keys assigned to empty slots. */
    public record KeyGuide(boolean offered, boolean completed, Map<String,String> assigned) {
        public KeyGuide { assigned = Map.copyOf(assigned); }
        private static final KeyGuide NEW = new KeyGuide(false, false, Map.of());
    }
    private final Map<UUID, KeyGuide> keyGuides = new HashMap<>();

    public KeyGuide keyGuide(UUID profile) { return keyGuides.getOrDefault(profile, KeyGuide.NEW); }
    public boolean saveKeyGuide(UUID profile, KeyGuide next) {
        var old = keyGuides.put(profile, next);
        save();
        if (!failed) return true;
        if (old == null) keyGuides.remove(profile);
        else keyGuides.put(profile, old);
        return false;
    }

    private void readKeyGuides(JsonElement saved) {
        if (saved == null || !saved.isJsonObject()) return;
        var gson = new Gson();
        for (var entry : saved.getAsJsonObject().entrySet()) {
            try {
                var guide = gson.fromJson(entry.getValue(), KeyGuide.class);
                if (guide != null) keyGuides.put(UUID.fromString(entry.getKey()), guide);
            } catch (RuntimeException ignored) {
                // A damaged optional profile must not discard the player's other settings.
            }
        }
    }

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
                // Before independent switches, disabling notices also muted all five sounds.
                if (!options.has("KILL_SOUND")) values.put(Option.KILL_SOUND, values.get(Option.KILLS));
                if (!options.has(Option.HURT_DIRECTION.name())) {
                    values.put(Option.HURT_DIRECTION, values.get(Option.HURT));
                }
                var hud = root.getAsJsonObject("hud");
                int hudVersion = root.has("hudVersion") ? root.get("hudVersion").getAsInt() : 1;
                for (var e : Element.values()) {
                    var saved = HudLayoutConfig.stateFrom(hud,e);
                    layout.put(e,e==Element.WORLD_BARS ? new State(.5f,.5f,1,saved.visible()) : saved);
                }
                readKeyGuides(root.get("keyGuides"));
                readFilters(root.get("signalFilters"));
                migrateAnnouncements(hud);
                if (hudVersion < HUD_VERSION) {
                    if (hudVersion < 2) migrateSwapCombatAndBelt();
                    // v2 also shipped before the themed HUD. Do not move that version's custom anchors.
                    if (hudVersion == 2 && options.has(Option.HUD_DECOR.name())) {
                        restoreAnchor(Element.INFO, .50f, 0);
                        restoreAnchor(Element.TEAM, 1, .23f);
                        restoreAnchor(Element.MINIMAP, 0, 0);
                        restoreAnchor(Element.TARGET, .50f, .08f);
                    }
                    save();
                }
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
            migrateAnnouncements(hud);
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
    private void migrateAnnouncements(JsonObject hud) {
        if (hud.has(Element.KILL_FEED.id())) return;
        layout.put(Element.KILL_FEED, HudLayoutConfig.inheritedKillFeed(layout.get(Element.ANNOUNCEMENTS)));
    }
    /** Replace only an exact former default position. Preserve scale, visibility and all other groups. */
    private void restoreAnchor(Element element, float oldX, float oldY) {
        var state = layout.get(element);
        if (state.x() == oldX && state.y() == oldY) {
            layout.put(element, new State(element.defaultX(), element.defaultY(), state.scale(), state.visible()));
        }
    }

    private void migrateSwapCombatAndBelt() {
        var combat = layout.get(Element.COMBAT);
        if (combat != null && combat.x() == 0f && combat.y() == 1f) {
            var def = HudLayoutConfig.defaults(Element.COMBAT);
            layout.put(Element.COMBAT, new State(def.x(), def.y(), combat.scale(), combat.visible()));
        }
        var belt = layout.get(Element.BELT);
        if (belt != null && belt.x() == .5f && belt.y() == 1f) {
            var def = HudLayoutConfig.defaults(Element.BELT);
            layout.put(Element.BELT, new State(def.x(), def.y(), belt.scale(), belt.visible()));
        }
    }
    private static float migrateAxis(int size,float relative,float anchor,float base,float scale) {
        float old = 6 + Math.round(Math.max(0,size-MinimapOverlay.SIZE-12)*Math.clamp(relative,0,1));
        float pixel = anchor*size + (old-base*size)*scale;
        return Math.clamp((pixel-6)/Math.max(1,size-MinimapOverlay.SIZE*scale-12),0,1);
    }

    public int value(Option key) { return values.get(key); }
    public void updateOptions(Map<Option,Integer> changes) {
        changes.forEach((key,value)->values.put(key,Math.clamp(value,key.min,key.max)));
        save();
    }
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
    public void resetAll() { defaults(); save(); }
    public boolean failed() { return failed; }
    public boolean canRetrySave() { return failed && !preserveOriginal; }
    public void save() {
        if (preserveOriginal) return;
        var root = new JsonObject();
        root.addProperty("hudVersion", HUD_VERSION);
        var gson = new GsonBuilder().setPrettyPrinting().create();
        var hud = new JsonObject();
        layout.forEach((key,state) -> hud.add(key.id(),gson.toJsonTree(state)));
        root.add("hud",hud);
        root.add("options",gson.toJsonTree(values));
        if (!filters.isEmpty()) root.add("signalFilters", gson.toJsonTree(filters));
        if (!keyGuides.isEmpty()) root.add("keyGuides", gson.toJsonTree(keyGuides));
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
