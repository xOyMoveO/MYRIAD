package com.myriad.client.intro;

import static com.myriad.game.intro.Exercise.intro;
import com.myriad.Myriad;
import com.myriad.client.input.SkillKeyGuide;
import com.myriad.game.intro.Trial;
import com.myriad.game.intro.TrialStore;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.LevelStorageSource;

public final class TrialClient {
    private static final Set<UUID> offered = new HashSet<>();
    private static TrialStore.Lease lease;
    private static TrialStore store;
    private static boolean launching;
    private static Screen retryScreen;
    private static int titleTicks;
    static String warning = "";

    private TrialClient() {}
    public static boolean speaking() { return Guide.speaking(); }
    public static boolean enabled() { return !Boolean.getBoolean("myriad.disableIntro"); }
    static TrialStore profile() throws IOException {
        return new TrialStore(Minecraft.getInstance().gameDirectory.toPath(), SkillKeyGuide.profile());
    }

    static boolean resume() {
        try {
            var p = profile().read();
            return p.started && !p.completed;
        } catch (Exception ignored) { return false; }
    }

    public static Component entry() {
        try {
            var p = profile().read();
            if (p.started && !p.completed) return Component.literal(intro("continue_first_realm"));
            if (!p.completed) return Component.literal(intro("tutorial"));
        } catch (Exception ignored) {}
        return Component.literal(intro("tutorial_short"));
    }

    public static void open(Screen parent) {
        var mc = Minecraft.getInstance();
        if (mc.level == null && mc.getConnection() == null && !launching && enabled())
            mc.gui.setScreen(new TrialScreen(parent, landing()));
    }

    private static TrialScreen.Page landing() {
        try {
            var progress=profile().read();
            if (progress.completed || progress.skipped && !progress.started) return TrialScreen.Page.ROUTES;
        } catch (Exception e) { problem(e); }
        return TrialScreen.Page.WELCOME;
    }

    static String keys(String raw) {
        var mc=Minecraft.getInstance();
        return raw.replace("{attack}",mc.options.keyAttack.getTranslatedKeyMessage().getString())
                .replace("{recall}",com.myriad.MyriadClient.KEY_RECALL.getTranslatedKeyMessage().getString())
                .replace("{recap}",com.myriad.MyriadClient.KEY_DEATH_RECAP.getTranslatedKeyMessage().getString())
                .replace("{vision}",com.myriad.MyriadClient.KEY_SUPPLY_VISION.getTranslatedKeyMessage().getString())
                .replace("{first}",com.myriad.MyriadClient.KEY_SKILL_Q.getTranslatedKeyMessage().getString())
                .replace("{major}",com.myriad.MyriadClient.KEY_SKILL_E.getTranslatedKeyMessage().getString())
                .replace("{map}",com.myriad.MyriadClient.KEY_TACTICAL_MAP.getTranslatedKeyMessage().getString())
                .replace("{signal}",com.myriad.MyriadClient.KEY_SIGNAL.getTranslatedKeyMessage().getString())
                .replace("{belt}",com.myriad.MyriadClient.KEY_SUPPLY_POTION.getTranslatedKeyMessage().getString())
                .replace("{ult}",com.myriad.MyriadClient.KEY_SKILL_R.getTranslatedKeyMessage().getString())
                .replace("{hub}",mc.options.keyInventory.getTranslatedKeyMessage().getString())
                .replace("{skill}",com.myriad.MyriadClient.KEY_SKILL_W.getTranslatedKeyMessage().getString());
    }

    public static void draw(net.minecraft.client.gui.GuiGraphicsExtractor g) {
        var mc = Minecraft.getInstance();
        var view = Trial.view();
        if (view == null || !Trial.active(mc.getSingleplayerServer()) || mc.gui.screen() != null) return;
        String hint=keys(view.hint());
        var area = com.myriad.client.input.TacticalMapInput.area();
        if (area != null && view.flag() != null) {
            var v = area.view();
            var point = v.project(area.projection(), view.flag().x, view.flag().z);
            if (point != null) {
                int x = point.x(v), y = point.y(v);
                for (int side : new int[]{-1,1}) {
                    g.fill(x-7,y+side*7,x+8,y+side*7+1,0xffffd892);
                    g.fill(x+side*7,y-7,x+side*7+1,y+8,0xffffd892);
                }
            }
            int w = Math.min(mc.font.width(hint)+10,g.guiWidth()-8);
            int left = (g.guiWidth()-w)/2;
            g.fill(left,1,left+w,14,0xee09162c);
            g.text(mc.font,mc.font.plainSubstrByWidth(hint,w-8),left+4,4,0xffffd892);
            return;
        }
        int width = Math.min(g.guiWidth()-16, Math.max(125,mc.font.width(hint)+16));
        Guide.caption(g,mc);
        var team = com.myriad.client.hud.TeamHudOverlay.activeBounds(g.guiWidth(),g.guiHeight());
        g.pose().pushMatrix();
        if (view.flag()!=null && team!=null && team.x()<width+8 && team.y()<61)
            g.pose().translate(0,Math.max(0,team.bottom()-26));
        g.fill(8,30,8+width,61,0xdb09162c);
        g.fill(8,30,10,61,0xffffd892);
        g.text(mc.font,view.debug() ? intro("practice_unranked") : view.step()==com.myriad.game.intro.Course.Step.DRILL ? intro("first_realm_trial") : intro("first_realm_detail")+Guide.milestone(view.step())+"/7",16,34,0xffffd892);
        g.text(mc.font,mc.font.plainSubstrByWidth(hint,width-12),16,47,Guide.highlight()?0xffffedaf:0xffebf9ff);
        if (!Guide.help().isEmpty()) g.text(mc.font,Guide.help(),12,65,0xffacf9ee);
        g.pose().popMatrix();
    }

    static void action(String name) {
        var mc = Minecraft.getInstance();
        var server = mc.getSingleplayerServer();
        if (!Trial.active(server)) return;
        mc.gui.setScreen(null);
        server.execute(() -> Trial.action(server,name));
    }

    public static void tick(Minecraft mc) {
        if (Trial.aborting() && Trial.active(mc.getSingleplayerServer()) && mc.player!=null && mc.level!=null) {
            mc.disconnectFromWorld(net.minecraft.client.multiplayer.ClientLevel.DEFAULT_QUIT_MESSAGE);
            return;
        }
        Guide.tick(mc);
        if (Trial.active(mc.getSingleplayerServer()) && mc.gui.screen() instanceof PauseScreen pause && pause.isPauseScreen()) {
            mc.gui.setScreen(new TrialScreen(null, TrialScreen.Page.PAUSE));
            return;
        }
        if (!launching && lease != null && mc.getSingleplayerServer() == null && mc.gui.screen() == retryScreen) {
            warning = intro("load_failed_retry_or_return_to_title");
            release();
        }
        if (lease != null && !launching && mc.getSingleplayerServer() == null
                && (Trial.finished() || mc.gui.screen() instanceof TitleScreen)) {
            release();
            // A deferred disconnect may replace the initial title with the saving screen.
            if (mc.level == null && mc.gui.screen() instanceof net.minecraft.client.gui.screens.GenericMessageScreen)
                mc.gui.setScreen(new TitleScreen(false));
        }
        if (launching || mc.level != null || mc.getSingleplayerServer() != null || mc.gui.overlay() != null
                || !(mc.gui.screen() instanceof TitleScreen title)) {
            titleTicks = 0;
            return;
        }
        if (lease != null) return;
        UUID owner = SkillKeyGuide.profile();
        if (!enabled() || owner == null || offered.contains(owner) || ++titleTicks < 152) return;
        offered.add(owner);
        try {
            TrialStore local = profile();
            if (local.recover() != 0) warning = intro("unverified_or_active_folder_retained");
            var p = local.read();
            if (!p.ask() || Boolean.getBoolean("myriad.acceptance") || Boolean.getBoolean("fabric.client.gametest")
                    || Boolean.getBoolean("myriad.clientChecksOnly")) return;
            p.offers++;
            local.save(p);
            open(title);
        } catch (Exception ex) { problem(ex); }
    }

    static void problem(Exception ex) {
        warning = intro("check_storage_and_retry");
        Myriad.LOGGER.warn("Trial unavailable", ex);
    }

    private static void release() {
        retryScreen = null;
        Trial.cancel();
        try {
            lease.close();
            if (store.recover() != 0) warning = intro("unverified_folder_retained");
        } catch (Exception ex) { problem(ex); }
        lease = null;
        store = null;
    }

    public static void start(Screen retry) { start(retry,null); }
    public static void start(Screen retry,String selected) { start(retry,selected,null,null); }
    public static void start(Screen retry,String selected,String hero,com.myriad.game.intro.Exercise.Mode mode) {
        var mc = Minecraft.getInstance();
        if (!enabled() || launching || lease != null || mc.level != null || mc.getConnection() != null
                || mc.getSingleplayerServer() != null) return;
        launching = true;
        retryScreen = retry;
        warning = "";
        try {
            store = profile();
            var p = store.read();
            var courses = com.myriad.game.intro.Course.load();
            String id=selected==null ? p.course : selected;
            var exercise=com.myriad.game.intro.Exercise.all().get(id);
            var course = exercise==null ? courses.getOrDefault(id,courses.get("intro.thunder"))
                    : exercise.asCourse(hero!=null ? hero : selected==null ? p.hero : exercise.hero());
            if (mode!=null) p.mode=mode;
            p.hero=course.hero();
            if (course.id().equals(p.course) && p.courseVersion!=course.version()) {
                p.checkpoint="";
                p.checkpoints.remove(course.id());
            } else if (!course.id().equals(p.course)) p.checkpoint=p.checkpoints.getOrDefault(course.id(),"");
            p.courseVersion=course.version();
            p.course=course.id();
            lease = store.create();
            Trial.prepare(lease.world(), SkillKeyGuide.profile(), store, p, course);
            var source = LevelStorageSource.createDefault(lease.root());
            var settings = new LevelSettings(intro("first_realm"), GameType.ADVENTURE, LevelSettings.DifficultySettings.DEFAULT,
                    false, WorldDataConfiguration.DEFAULT);
            new WorldOpenFlows(mc, source).createFreshLevel("trial", settings, new WorldOptions(6, false, false),
                    WorldPresets::createTestWorldDimensions, retry);
            // Fabric may defer doWorldLoad. Keep the lease until failure or return to title.
        } catch (Exception ex) {
            problem(ex);
            if (mc.getSingleplayerServer() == null) mc.gui.setScreen(retry);
        } finally {
            launching = false;
        }
    }
}
