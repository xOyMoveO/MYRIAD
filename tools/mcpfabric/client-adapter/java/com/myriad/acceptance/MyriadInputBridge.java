package com.myriad.acceptance;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.TeamSignalClient;
import com.myriad.client.input.TacticalMapInput;
import com.myriad.client.render.RealmMapLayer;
import com.myriad.client.state.MinimapClientState;
import dev.mcpfabric.McpFabric;
import dev.mcpfabric.bridge.RpcContext;
import dev.mcpfabric.bridge.RpcException;
import dev.mcpfabric.client.ClientMc;
import dev.mcpfabric.handlers.support.Gates;
import dev.mcpfabric.handlers.support.Takeover;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Test-launch source set only: extends the authenticated MCPFabric router, never a release JAR. */
public final class MyriadInputBridge implements ClientModInitializer {
    private static final boolean ACCEPTANCE = Boolean.getBoolean("myriad.acceptance");

    private static String version(String id) {
        return net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer(id)
                .orElseThrow().getMetadata().getVersion().getFriendlyString();
    }

    @Override public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> onTick());
    }
    private record Held(KeyMapping mapping, InputConstants.Key original, int key, int button, long until) {}
    private static final List<Held> held = new ArrayList<>();
    private static boolean registered;
    private static volatile long lastRpc = System.nanoTime();
    private static long tick, keyEvents, mouseEvents;
    private static Object inputWorld;
    private static Capture capture;
    private static volatile String progress = "";
    private static long sequence;
    private static final java.util.ArrayDeque<JsonObject> presentation = new java.util.ArrayDeque<>();

    private static final class Capture {
        final String id = UUID.randomUUID().toString();
        final JsonArray frames = new JsonArray();
        final int count, interval;
        final Path directory;
        long next;
        boolean inFlight;
        String error;
        Capture(int count, int interval) throws Exception {
            this.count = count; this.interval = interval; this.next = tick;
            directory = Minecraft.getInstance().gameDirectory.toPath().resolve("screenshots/myriad/" + id);
            Files.createDirectories(directory);
        }
    }

    public static void onTick() {
        tick++;
        if (!registered && McpFabric.router() != null) {
            var router = McpFabric.router();
            // Checking the lease must not itself extend it.
            router.register("myriad.sessionIdle", c -> {
                Gates.vision();
                JsonObject result = new JsonObject();
                result.addProperty("sessionId", System.getProperty("myriad.sessionId", ""));
                result.addProperty("capture", progress);
                result.addProperty("seconds", (System.nanoTime() - lastRpc) / 1_000_000_000L);
                return result;
            });
            router.register("myriad.state", c -> onClient(() -> { Gates.vision(); return state(); }));
            if (ACCEPTANCE) router.register("myriad.beastSamples", c -> onClient(() -> {
                Gates.vision();
                Gates.uiControl();
                return BeastSamples.read(c.optInt("reset",0)==1);
            }));
            if (ACCEPTANCE) router.register("myriad.skySamples", c -> onClient(() -> {
                Gates.vision();
                Gates.uiControl();
                return SkySamples.sample(c.optInt("quality",-1),c.optInt("reduced",-1),c.optInt("restore",0)==1);
            }));
            router.register("myriad.meshSamples", c -> onClient(() -> {
                Gates.vision();
                Gates.uiControl();
                return MeshSamples.sample(c.optInt("fps", 0), c.optInt("scale", 0), c.optInt("start", 0));
            }));
            router.register("myriad.input", c -> onClient(() -> input(c)));
            router.register("myriad.release", c -> onClient(() -> {
                releaseAll();
                JsonObject result = new JsonObject();
                result.addProperty("heldInputs", held.size());
                return result;
            }));
            router.register("myriad.capture", c -> onClient(() -> startCapture(c)));
            router.register("myriad.captureStatus", c -> onClient(() -> captureStatus(c)));
            router.register("myriad.presentation", c -> onClient(() -> {
                Gates.vision(); JsonArray events=new JsonArray(); presentation.forEach(events::add);
                JsonObject result = new JsonObject();
                result.add("events", events);
                result.addProperty("lastSequence", sequence);
                return result;
            }));
            registered = true;
            McpFabric.LOGGER.info("[myriad-acceptance] native input and frame capture registered");
        }
        Minecraft mc = Minecraft.getInstance();
        try {
            if (ACCEPTANCE && !Takeover.paused()) {
                mc.options.pauseOnLostFocus = false;
                if (mc.options.tutorialStep != net.minecraft.client.tutorial.TutorialSteps.NONE)
                    mc.getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
            }
            boolean interrupted = Takeover.paused() || mc.level != inputWorld || mc.gui.screen() != null;
            for (Held key : List.copyOf(held)) if (interrupted || tick >= key.until()) release(key);
            if (capture != null && capture.error == null && capture.frames.size() < capture.count
                    && !capture.inFlight && tick >= capture.next) captureFrame(mc, capture);
        } catch (Exception error) {
            McpFabric.LOGGER.error("[myriad-acceptance] cleanup/capture failed", error);
        }
    }

    public static void observedKey() { keyEvents++; }
    public static void observedMouse() { mouseEvents++; }

    /** Observes production presentation entry points; never changes a skill or its result. */
    public static void observePresentation(String type, JsonObject detail) {
        detail.addProperty("type",type); detail.addProperty("clientTick",tick);
        detail.addProperty("sequence", ++sequence);
        var level = Minecraft.getInstance().level;
        if (level != null) detail.addProperty("worldTick", level.getGameTime());
        if(presentation.size()>=128)presentation.removeFirst();
        presentation.addLast(detail);
    }

    private static JsonObject onClient(java.util.concurrent.Callable<JsonObject> task) throws RpcException {
        return ClientMc.call(() -> {
            try {
                JsonObject result = task.call();
                lastRpc = System.nanoTime();
                return result;
            }
            catch (RpcException error) { throw error; }
            catch (Exception error) { throw new RpcException("adapter_error", error.toString()); }
        });
    }

    private static JsonObject input(RpcContext c) throws Exception {
        Gates.playerControl();
        Minecraft mc = Minecraft.getInstance();
        ClientMc.player();
        if (mc.gui.screen() != null) Gates.uiControl();
        int duration = c.optInt("holdTicks", 1);
        String kind = c.getString("kind");
        boolean trainingDraw = kind.equals("mouse") && c.getInt("button") == 0 && mc.gui.screen() == null
                && mc.player != null && mc.options.getCameraType().isFirstPerson() && mc.getCameraEntity() == mc.player
                && ClientDataHolder.isTraining() && "luoxia".equals(ClientDataHolder.characterId())
                && mc.player.getMainHandItem().is(com.myriad.registry.ModItems.GUIXIA_BOW.get());
        int maximumHold = trainingDraw ? 50 : 20;
        if (duration < 1 || duration > maximumHold) throw RpcException.badRequest("holdTicks must be 1.." + maximumHold);
        if (c.optInt("captureFrames", 0) > 0) startCapture(c);
        if (kind.equals("look")) {
            if (mc.gui.screen() != null || !mc.mouseHandler.isMouseGrabbed())
                throw RpcException.badRequest("Look requires gameplay focus");
            double dx = c.getDouble("dx"), dy = c.getDouble("dy");
            if (!(Math.abs(dx) <= 2048 && Math.abs(dy) <= 2048))
                throw RpcException.badRequest("Mouse delta out of range");
            var mouse = mc.mouseHandler;
            mouse.onMove(mc.getWindow().handle(), mouse.xpos() + dx, mouse.ypos() + dy, dx, dy);
            var result = state();
            result.addProperty("inputRoute", "native_mouse_move");
            return result;
        }
        if (kind.equals("map_move")) {
            Gates.uiControl();
            Gates.vision();
            if (!TacticalMapInput.isOpen() || mc.gui.screen() != null)
                throw RpcException.badRequest("Hold the tactical map key first");
            var window = mc.getWindow();
            double x = c.getDouble("x"), y = c.getDouble("y");
            if (!(x >= 0 && x < window.getGuiScaledWidth() && y >= 0 && y < window.getGuiScaledHeight()))
                throw RpcException.badRequest("Pointer outside GUI");
            double dx = (x - TacticalMapInput.cursorX()) * window.getScreenWidth() / window.getGuiScaledWidth();
            double dy = (y - TacticalMapInput.cursorY()) * window.getScreenHeight() / window.getGuiScaledHeight();
            mc.mouseHandler.onMove(window.handle(), mc.mouseHandler.xpos() + dx, mc.mouseHandler.ypos() + dy, dx, dy);
            var result = state();
            result.addProperty("inputRoute", "native_mouse_move");
            return result;
        }
        if (kind.equals("drag")) {
            var screen=mc.gui.screen();
            if (!(screen instanceof com.myriad.client.gui.lobby.RoomScreen))
                throw RpcException.badRequest("Drag requires a room screen");
            var window=mc.getWindow();
            double x=c.getDouble("x"),y=c.getDouble("y"),tx=c.getDouble("toX"),ty=c.getDouble("toY");
            if (!(x>=0 && x<screen.width && y>=0 && y<screen.height && tx>=0 && tx<screen.width && ty>=0 && ty<screen.height))
                throw RpcException.badRequest("Drag outside window");
            var key=new Held(null,null,-1,InputConstants.MOUSE_BUTTON_LEFT,tick+1);
            double sx=(double)window.getScreenWidth()/screen.width,sy=(double)window.getScreenHeight()/screen.height;
            mc.mouseHandler.onMove(window.handle(),x*sx,y*sy,0,0);
            mc.mouseHandler.handleAccumulatedMovement();
            held.add(key);
            try {
                dispatch(key,InputConstants.PRESS);
                for (int i=1;i<=6 && mc.gui.screen()==screen;i++) {
                    mc.mouseHandler.onMove(window.handle(),(x+(tx-x)*i/6)*sx,(y+(ty-y)*i/6)*sy,(tx-x)*sx/6,(ty-y)*sy/6);
                    mc.mouseHandler.handleAccumulatedMovement();
                }
            } finally { release(key); }
            var result=state();
            result.addProperty("inputRoute","native_room_drag");
            return result;
        }
        if (kind.equals("scroll")) {
            var screen = mc.gui.screen();
            if (screen == null) throw RpcException.badRequest("GUI scroll requires an open screen");
            var window = mc.getWindow();
            double x = c.getDouble("x"), y = c.getDouble("y"), amount = c.getDouble("amount");
            if (!Double.isFinite(amount) || Math.abs(amount) > 20) throw RpcException.badRequest("Scroll must be within 20 steps");
            mc.mouseHandler.onMove(window.handle(), x * window.getScreenWidth() / screen.width,
                    y * window.getScreenHeight() / screen.height, 0, 0);
            mc.mouseHandler.onScroll(window.handle(), 0, amount);
            var result = state();
            result.addProperty("inputRoute", "native_mouse_scroll");
            return result;
        }
        Held key;
        if (kind.equals("key")) {
            String name = c.getString("key");
            KeyMapping mapping = null;
            int code;
            InputConstants.Key original = null;
            if (name.startsWith("key.keyboard.")) {
                code = InputConstants.getKey(name).getValue();
            } else {
                for (KeyMapping candidate : mc.options.keyMappings) if (candidate.getName().equals(name)) mapping = candidate;
                if (mapping == null) throw RpcException.notFound("Unknown key mapping: " + name);
                if (mapping.isDown()) throw RpcException.unavailable("Key mapping is already held");
                original = KeyMappingHelper.getBoundKeyOf(mapping);
                code = unusedKey(mc);
                mapping.setKey(InputConstants.Type.KEYBOARD.getOrCreate(code));
                KeyMapping.resetMapping();
            }
            key = new Held(mapping, original, code, -1, tick + duration);
        } else if (kind.equals("mouse")) {
            int button = c.getInt("button");
            if (button < 0 || button > 4) throw RpcException.badRequest("button must be 0..4");
            if (mc.gui.screen() != null) {
                if (!c.has("x") || !c.has("y")) throw RpcException.badRequest("GUI mouse input needs x and y");
                var window = mc.getWindow();
                mc.mouseHandler.onMove(window.handle(),
                        c.getDouble("x") * window.getScreenWidth() / mc.gui.screen().width,
                        c.getDouble("y") * window.getScreenHeight() / mc.gui.screen().height, 0, 0);
            }
            int nativeButton = switch(button) {
                case 0 -> InputConstants.MOUSE_BUTTON_LEFT;
                case 1 -> InputConstants.MOUSE_BUTTON_RIGHT;
                case 2 -> InputConstants.MOUSE_BUTTON_MIDDLE;
                case 3 -> InputConstants.MOUSE_BUTTON_4;
                default -> InputConstants.MOUSE_BUTTON_5;
            };
            key = new Held(null, null, -1, nativeButton, tick + duration);
        } else throw RpcException.badRequest("kind must be key, mouse, look, map_move or scroll");
        float strength = mc.player.getAttackStrengthScale(.5f);
        inputWorld = mc.level;
        held.add(key);
        try { dispatch(key, InputConstants.PRESS); }
        catch (Exception error) { release(key); throw error; }
        JsonObject result = new JsonObject();
        result.addProperty("heldInputs", held.size());
        if (McpFabric.config().enableVision) {
            result = state();
            result.addProperty("meleeStrengthBeforeInput", strength);
        }
        result.addProperty("inputRoute", "native_keyboard_or_mouse_handler");
        if (capture != null) result.addProperty("captureId", capture.id);
        return result;
    }

    private static int unusedKey(Minecraft mc) throws RpcException {
        for (int code = InputConstants.KEY_F13; code <= InputConstants.KEY_F24; code++) { // SDL F13..F24; temporary, never saved to options.
            boolean used = false;
            for (KeyMapping mapping : mc.options.keyMappings)
                if (KeyMappingHelper.getBoundKeyOf(mapping).getType() == InputConstants.Type.KEYBOARD && KeyMappingHelper.getBoundKeyOf(mapping).getValue() == code) used = true;
            if (!used) return code;
        }
        throw RpcException.unavailable("No unused temporary key is available");
    }

    private static void dispatch(Held key, int action) {
        Minecraft mc = Minecraft.getInstance();
        if (key.button() >= 0) {
            mc.mouseHandler.onButton(mc.getWindow().handle(), new MouseButtonInfo(key.button(), 0), action);
        } else {
            int keycode = org.lwjgl.sdl.SDLKeyboard.SDL_GetKeyFromScancode(key.key(), (short)0, false);
            mc.keyboardHandler.keyPress(mc.getWindow().handle(), action, new KeyEvent(key.key(), keycode, 0));
        }
    }

    private static void release(Held key) throws Exception {
        try { dispatch(key, InputConstants.RELEASE); }
        finally {
            if (key.mapping() != null) {
                key.mapping().setDown(false);
                key.mapping().setKey(key.original());
                KeyMapping.resetMapping();
            }
            held.remove(key);
        }
    }
    private static void releaseAll() throws Exception { for (Held key : List.copyOf(held)) release(key); }

    public static JsonArray hurtArcs() {
        var result = new JsonArray();
        for (var arc : com.myriad.client.hud.HurtArcs.snapshot()) {
            var entry = new JsonObject();
            entry.addProperty("direction", arc.direction().name());
            entry.addProperty("source", arc.source().name());
            entry.addProperty("weight", arc.weight().name());
            entry.addProperty("angleDegrees", arc.angleDegrees());
            entry.addProperty("x", arc.x());
            entry.addProperty("y", arc.y());
            entry.addProperty("remainingMs", arc.remainingMs());
            result.add(entry);
        }
        return result;
    }

    private static JsonObject state() {
        Minecraft mc = Minecraft.getInstance();
        JsonObject o = new JsonObject();
        o.addProperty("adapterVersion", 4);
        o.add("hurtArcs", hurtArcs());
        o.addProperty("acceptance", ACCEPTANCE);
        o.addProperty("sessionId", System.getProperty("myriad.sessionId", ""));
        long flags = org.lwjgl.sdl.SDLVideo.SDL_GetWindowFlags(mc.getWindow().handle());
        o.addProperty("windowHidden", (flags & org.lwjgl.sdl.SDLVideo.SDL_WINDOW_HIDDEN) != 0);
        o.addProperty("windowOnTop", (flags & org.lwjgl.sdl.SDLVideo.SDL_WINDOW_ALWAYS_ON_TOP) != 0);
        o.addProperty("windowFocused", (flags & org.lwjgl.sdl.SDLVideo.SDL_WINDOW_INPUT_FOCUS) != 0);
        o.addProperty("adapterModVersion", version("myriad_acceptance"));
        o.addProperty("myriadVersion", version("six_myriad"));
        o.addProperty("bridgeVersion", version("mcpfabric"));
        o.addProperty("captureHintsHidden", ACCEPTANCE && !Boolean.getBoolean("myriad.showHints"));
        o.addProperty("tutorialStep", mc.options.tutorialStep.getName());
        o.addProperty("pauseOnLostFocus", mc.options.pauseOnLostFocus);
        o.addProperty("paused", mc.isPaused());
        o.addProperty("gameFocused", mc.isWindowActive());
        o.addProperty("freeCursor", Boolean.getBoolean("myriad.freeCursor"));
        o.addProperty("relativeMouse", org.lwjgl.sdl.SDLMouse.SDL_GetWindowRelativeMouseMode(mc.getWindow().handle()));
        o.addProperty("logicalMouseGrab", mc.mouseHandler.isMouseGrabbed());
        var json = new com.google.gson.Gson();
        MatchObservation.append(mc, o);
        o.add("lobby", json.toJsonTree(com.myriad.client.LobbyClient.snapshot()));
        o.add("party", json.toJsonTree(com.myriad.client.LobbyClient.party()));
        o.add("room",json.toJsonTree(com.myriad.client.gui.lobby.RoomClient.snapshot()));
        o.add("draft", json.toJsonTree(ClientDataHolder.pickState()));
        o.addProperty("phase", ClientDataHolder.phase().name());
        var map = MinimapClientState.snapshot();
        long version = map == null ? 0 : map.mapVersion();
        o.addProperty("mapVersion", version);
        var intel = MinimapClientState.intel();
        if (intel != null) {
            o.add("mapIntel", json.toJsonTree(intel.frame()));
            o.add("mapMemory", json.toJsonTree(intel.memory(mc.level.getGameTime())));
        }
        var markers = TeamSignalClient.mapSignals(version);
        var signals = json.toJsonTree(markers).getAsJsonArray();
        for (int i = 0; i < signals.size(); i++) {
            signals.get(i).getAsJsonObject().addProperty("acknowledgements", markers.get(i).acknowledgements());
        }
        o.add("mapSignals", signals);
        o.add("mapStatuses", json.toJsonTree(TeamSignalClient.statuses()));
        o.addProperty("tacticalMapOpen", TacticalMapInput.isOpen());
        if (TacticalMapInput.isOpen()) {
            o.add("tacticalMapView", json.toJsonTree(TacticalMapInput.area().view()));
            o.addProperty("tacticalMapTargetSerial", TacticalMapInput.targetSerial());
            o.addProperty("tacticalMapX", TacticalMapInput.cursorX());
            o.addProperty("tacticalMapY", TacticalMapInput.cursorY());
            var area=TacticalMapInput.area();
            var visible=new JsonArray();
            for (var pin:RealmMapLayer.visiblePins()) {
                var at=pin.point();
                var uv=area.view().project(area.projection(),at.x,at.z);
                if (uv==null) continue;
                var entry=new JsonObject();
                entry.addProperty("type",pin.mark().name());
                entry.addProperty("x",at.x);
                entry.addProperty("z",at.z);
                entry.addProperty("px",uv.x(area.view()));
                entry.addProperty("py",uv.y(area.view()));
                visible.add(entry);
            }
            if (!visible.isEmpty()) {
                o.add("realmPins",visible);
                o.addProperty("realmFloor",RealmMapLayer.floor().name());
            }
        }
        o.addProperty("reducedMotion", com.myriad.client.LobbyClient.reducedMotion());
        o.addProperty("menuAnimations", com.myriad.client.hud.HudLayoutConfig.menuAnimations());
        var lobbyHud = com.myriad.client.state.LobbyHudPolicy.current();
        o.addProperty("combatHudHidden", lobbyHud.hideCombatHud());
        o.addProperty("vanillaStatusSuppressed", lobbyHud.suppressVanillaStatusBars());
        o.addProperty("combatHudActive", com.myriad.client.hud.CombatHudState.current() != null);
        var lobbyMotion = com.myriad.client.LobbyVisuals.motionPolicy();
        o.addProperty("astrolabeSpinRadPerTick", lobbyMotion.astrolabeSpinRadPerTick());
        o.addProperty("nebulaDriftRadPerTick", lobbyMotion.nebulaDriftRadPerTick());
        o.addProperty("particleDensityScale", lobbyMotion.particleDensityScale());
        o.addProperty("astrolabeYawRad", com.myriad.client.LobbyVisuals.astrolabeYawRadians(1.0F));
        o.addProperty("nebulaDriftRad", com.myriad.client.LobbyVisuals.nebulaDriftRadians(1.0F));
        var lobbyNotice = com.myriad.client.state.LobbyHudPolicy.resolveNotice(
                com.myriad.client.state.LobbyHudPolicy.isInLobby(),
                com.myriad.client.LobbyClient.snapshot(),
                com.myriad.client.LobbyClient.preparationSeconds(),
                ClientDataHolder.characterId());
        o.addProperty("lobbyNotice", lobbyNotice == null ? "" : lobbyNotice.getString());
        if (mc.level != null) {
            o.addProperty("dimension", mc.level.dimension().identifier().toString());
            o.addProperty("worldTick", mc.level.getGameTime());
        }
        o.addProperty("platform", "fabric-26.3-sdl");
        var orbit=com.myriad.client.state.QinuoClient.view();
        if (orbit!=null) {
            JsonObject view=new JsonObject();
            view.addProperty("mode",orbit.mode());
            if (orbit.remote()) {
                view.addProperty("eyeX", orbit.eye().x);
                view.addProperty("eyeY", orbit.eye().y);
                view.addProperty("eyeZ", orbit.eye().z);
            }
            view.addProperty("generation",orbit.sequence());
            view.addProperty("left",orbit.left());
            view.addProperty("right",orbit.right());
            view.addProperty("energy",orbit.energy());
            view.addProperty("ammo",orbit.ammo());
            view.addProperty("gun",orbit.gun());
            view.addProperty("core",orbit.core());
            view.addProperty("wall",orbit.wall());
            view.addProperty("timer",orbit.timer());
            view.addProperty("q",orbit.q());
            view.addProperty("w",orbit.w());
            view.addProperty("assembly",orbit.assembly());
            view.addProperty("reload",orbit.reload());
            o.add("qinuo",view);
        }
        o.addProperty("character", ClientDataHolder.characterId());
        o.addProperty("modEnabled", ClientDataHolder.modEnabled());
        o.addProperty("training", ClientDataHolder.isTraining());
        o.addProperty("nativeKeyEvents", keyEvents);
        o.addProperty("nativeMouseEvents", mouseEvents);
        o.addProperty("heldInputs", held.size());
        o.addProperty("clientTick", tick);
        SkySamples.describe(o);
        if (ACCEPTANCE) {
            var normal=com.myriad.client.render.SkyBattleView.localUp();
            if (normal!=null) {
                o.addProperty("localUp",normal.getName());
                var camera=mc.gameRenderer.mainCamera();
                var top=camera.rotation().transform(new org.joml.Vector3f(0,1,0));
                o.addProperty("cameraSupport",top.dot(normal.getStepX(),normal.getStepY(),normal.getStepZ()));
                o.addProperty("horizon",top.y);
                if (mc.player!=null) {
                    var ray=mc.player.getLookAngle();
                    o.addProperty("aimDot",camera.forwardVector().dot((float)ray.x,(float)ray.y,(float)ray.z));
                }
            }
            o.addProperty("localRoll",com.myriad.client.render.InversionView.inputRoll());
        }
        var window=com.myriad.client.render.SkyBattleView.window();
        if (window!=null) o.add("gateWindow",json.toJsonTree(window));
        var water=com.myriad.client.render.SkyBattleView.water();
        if (water!=null) o.add("tide",json.toJsonTree(water));
        var decks=com.myriad.client.render.SkyBattleView.transit();
        if (decks!=null) {
            o.addProperty("northDeck",decks.north());
            o.addProperty("southDeck",decks.south());
        }
        var realm = com.myriad.client.render.SkyBattleView.currentHint();
        if (realm != null) {
            var hint = new JsonObject();
            hint.addProperty("key", realm.key());
            hint.addProperty("canPress", realm.actionable());
            hint.addProperty("remaining",realm.remaining());
            var peer=mc.level.players().stream().filter(p->p!=mc.player
                    && (p.getGameProfile().name().equals("MyriadPilot")
                    || p.getGameProfile().name().equals("MyriadObserver"))).findFirst();
            hint.addProperty("trackedPeer",peer.isPresent());
            hint.addProperty("visiblePeer",peer.isPresent()
                    && com.myriad.client.render.FogOfWarClient.shouldRenderPlayer(peer.get().getId()));
            hint.addProperty("x", realm.point().x);
            hint.addProperty("y", realm.point().y);
            hint.addProperty("z", realm.point().z);
            o.add("realmHint", hint);
        }
        o.addProperty("frameTimeNs", mc.getFrameTimeNs());
        o.addProperty("fps", mc.getFps());
        o.addProperty("camera", mc.options.getCameraType().name());
        var twin = com.myriad.client.state.TwinClient.view();
        if (twin != null) {
            o.add("twin", json.toJsonTree(twin));
            o.addProperty("wheelOpen", com.myriad.client.gui.lobby.TwinWheel.isOpen());
            if (com.myriad.client.gui.lobby.TwinWheel.isOpen())
                o.addProperty("wheelKey", com.myriad.client.gui.lobby.TwinWheel.selection());
        }
        o.addProperty("particles", mc.options.particles().get().name());
        o.addProperty("guiWidth", mc.getWindow().getGuiScaledWidth());
        o.addProperty("guiHeight", mc.getWindow().getGuiScaledHeight());
        o.addProperty("placementType", ClientDataHolder.placementType());
        o.addProperty("screen", mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getSimpleName());
        var data = ClientDataHolder.get();
        if (data != null) {
            o.addProperty("factionId", data.factionId());
            o.addProperty("gold", data.gold()); o.addProperty("noCooldown", data.noCooldown());
            o.addProperty("noMana", data.noMana()); o.addProperty("noGoldCost", data.noGoldCost());
            o.addProperty("level", data.level()); o.addProperty("mana", data.mana());
            o.addProperty("skillPoints", data.skillPoints());
            JsonObject ranks = new JsonObject(); data.skillLevels().forEach(ranks::addProperty); o.add("skills", ranks);
            JsonArray cooldowns = new JsonArray();
            for (int i = 0; i < 5; i++) cooldowns.add(ClientDataHolder.cooldownTicks(i));
            o.add("cooldowns", cooldowns);
        }
        if (mc.player != null) {
            o.addProperty("x", mc.player.getX()); o.addProperty("y", mc.player.getY()); o.addProperty("z", mc.player.getZ());
            o.addProperty("yaw", mc.player.getYRot()); o.addProperty("pitch", mc.player.getXRot());
            o.addProperty("camera", mc.options.getCameraType().name());
            o.addProperty("fov", mc.options.fov().get());
            o.addProperty("meleeStrength", mc.player.getAttackStrengthScale(.5f));
            o.addProperty("meleeCadence", mc.player.getCurrentItemAttackStrengthDelay());
            o.addProperty("aimedTarget", mc.crosshairPickEntity == null ? -1 : mc.crosshairPickEntity.getId());
            if (mc.crosshairPickEntity != null) {
                o.addProperty("aimedTargetType", net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                        .getKey(mc.crosshairPickEntity.getType()).toString());
                o.addProperty("aimedTargetX", mc.crosshairPickEntity.getX());
                o.addProperty("aimedTargetY", mc.crosshairPickEntity.getY());
                o.addProperty("aimedTargetZ", mc.crosshairPickEntity.getZ());
            } else {
                o.addProperty("aimedTargetType", "");
            }
            o.addProperty("mainArm", mc.player.getMainArm().name());
            o.addProperty("mainItem", net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(mc.player.getMainHandItem().getItem()).toString());
            o.addProperty("offhandEmpty", mc.player.getOffhandItem().isEmpty());
            o.addProperty("skin", mc.player.getSkin().body().texturePath().toString());
            o.addProperty("shuoDrawn", ClientDataHolder.syncedCounter("g1_shuo_drawn") > 0);
            o.addProperty("overworldClock", mc.level.getOverworldClockTime());
            o.addProperty("rain", mc.level.getRainLevel(1));
            o.addProperty("uuid", mc.player.getUUID().toString());
            o.addProperty("name", mc.player.getName().getString());
            JsonArray observed = new JsonArray();
            for (var other : mc.level.players()) {
                JsonObject player = new JsonObject();
                player.addProperty("id", other.getId());
                player.addProperty("name", other.getName().getString());
                player.addProperty("uuid", other.getUUID().toString());
                player.addProperty("x", other.getX()); player.addProperty("y", other.getY()); player.addProperty("z", other.getZ());
                player.addProperty("health", other.getHealth());
                player.addProperty("swinging", other.isSwinging());
                player.addProperty("sprinting", other.isSprinting());
                player.addProperty("invisible", other.isInvisible());
                player.addProperty("overhead", com.myriad.client.render.EnemyHealthBars.visible(other) != null);
                observed.add(player);
            }
            o.add("observedPlayers", observed);
        }
        return o;
    }

    private static JsonObject startCapture(RpcContext c) throws Exception {
        Gates.vision(); ClientMc.player();
        if (capture != null && capture.error == null && capture.frames.size() < capture.count)
            throw RpcException.unavailable("A frame capture is already running");
        int count = c.optInt("captureFrames", 20), interval = c.optInt("intervalTicks", 1);
        if (count < 1 || count > 40 || interval < 1 || interval > 10)
            throw RpcException.badRequest("captureFrames must be 1..40; intervalTicks must be 1..10");
        capture = new Capture(count, interval);
        progress = "0/" + count;
        return captureInfo(capture);
    }

    private static void captureFrame(Minecraft mc, Capture job) {
        if (mc.level == null || mc.player == null) { job.error = "World closed during capture"; return; }
        job.inFlight = true;
        JsonObject frame = state();
        Path file = job.directory.resolve(String.format("frame-%03d.png", job.frames.size()));
        Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), image -> {
            try {
                image.writeToFile(file);
                frame.addProperty("path", file.toAbsolutePath().toString());
                job.frames.add(frame);
                progress = job.frames.size() + "/" + job.count;
            } catch (Exception error) { job.error = error.toString(); }
            finally { image.close(); job.inFlight = false; job.next = tick + job.interval; }
        });
    }

    private static JsonObject captureInfo(Capture job) {
        JsonObject o = new JsonObject();
        o.addProperty("captureId", job.id); o.addProperty("complete", job.frames.size() == job.count || job.error != null);
        o.addProperty("requestedFrames", job.count); o.add("frames", job.frames.deepCopy());
        if (job.error != null) o.addProperty("error", job.error);
        return o;
    }

    private static JsonObject captureStatus(RpcContext c) throws Exception {
        Gates.vision();
        if (capture == null || !capture.id.equals(c.getString("captureId"))) throw RpcException.notFound("Capture not found");
        JsonObject result = captureInfo(capture);
        Files.writeString(capture.directory.resolve("capture.json"), result.toString());
        return result;
    }
}
