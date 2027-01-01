package com.myriad.game.intro;

import static com.myriad.game.intro.Exercise.intro;
import com.myriad.game.ModState;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

/** In-process capability. A world name, save metadata or a remote packet cannot start a trial. */
public final class Trial {
    private Trial() {}
    private record Launch(Path path, UUID owner, TrialStore store, TrialStore.Progress progress, Course course) {}
    private static volatile Launch pending;
    private static volatile MinecraftServer active;

    public record View(Course.Step step, String hint, boolean debug,boolean repeat,boolean saved,
            net.minecraft.world.phys.Vec3 flag) {}
    private static volatile View view;
    private static Launch launch;
    private static Lesson lesson;
    private static volatile String phase;
    private static volatile boolean abort;
    public static void requestAbort() { if (phase!=null) abort=true; }
    public static boolean aborting() { return abort; }
    public static String loadingPhase() { return abort ? intro("exiting_safely") : phase; }
    static void stage(String value) { phase=value; }

    public static void prepare(Path path, UUID owner, TrialStore store, TrialStore.Progress p, Course course) {
        abort=false;
        phase=intro("creating_local_world");
        pending = new Launch(path, owner, store, p, course);
    }
    static void publish(View next) { view = next; }
    public static View view() { return view; }
    public static boolean owns(ServerPlayer player) {
        return player != null && active(player.level().getServer()) && launch.owner.equals(player.getUUID());
    }
    private static Cooperation cooperation(MinecraftServer server) {
        return active(server) && server.isSameThread() && !abort && lesson != null
                && lesson.step() == Course.Step.DRILL && lesson.run instanceof Cooperation run
                && run.remote() ? run : null;
    }

    /** Capability scoped to the live integrated-server lesson. Never add a practice actor to a queue. */
    public static boolean mapMember(ServerPlayer actor) {
        if (actor == null) return false;
        var run = cooperation(actor.level().getServer());
        return run != null && run.member(actor);
    }

    public static void mapSent(ServerPlayer p, long serial, int kind, double x, double z) {
        var run = cooperation(p.level().getServer());
        if (run != null && run.p == p) run.sent(serial, kind, x, z);
    }

    public static ServerPlayer signalPartner(MinecraftServer server, UUID id) {
        var run = cooperation(server);
        if (run == null || !run.team.ally.getUUID().equals(id) || !run.member(run.team.ally)) return null;
        return run.team.ally;
    }

    public static boolean fighter(ServerPlayer p) {
        return p != null && active(p.level().getServer()) && (owns(p) || p instanceof com.myriad.game.ai.AiHeroPlayer);
    }
    public static void healed(ServerPlayer p, LivingEntity target,boolean bloom) {
        if (lesson!=null && lesson.player==p) lesson.healed(target,bloom);
    }
    public static void pill(ServerPlayer p, boolean used) {
        if (lesson != null && lesson.player == p) lesson.pill(used);
    }
    public static void defeated(ServerPlayer p, net.minecraft.world.entity.Entity killer) {
        if (lesson != null) lesson.defeated(p,killer);
    }
    public static void arrow(ServerPlayer p, com.myriad.character.skills.luoxia.LuoxiaBow.ShotContext shot) {
        if (lesson!=null && lesson.player==p && lesson.run!=null) lesson.run.arrow(shot);
    }
    public static boolean canRecall(ServerPlayer p) {
        return lesson!=null && lesson.player==p && lesson.course.id().equals("p07");
    }
    public static void recall(ServerPlayer p) {
        if (lesson==null || lesson.player!=p) return;
        if (lesson.run instanceof Chapter chapter) {
            chapter.teleport(1);
            chapter.recalled();
        }
    }
    public static boolean farm(LivingEntity entity,ServerPlayer hitter) {
        return lesson!=null && lesson.run!=null && lesson.run.farm(entity,hitter);
    }
    public static void towerHit(ServerPlayer p) {
        if (lesson!=null && lesson.player==p && lesson.run!=null) lesson.run.towerHit();
    }
    public static boolean canBreak(ServerPlayer p,boolean core) {
        if (lesson!=null && lesson.player==p && lesson.run!=null) return !lesson.run.finished && lesson.run.canBreak(core);
        return lesson != null && lesson.player == p && lesson.step() == (core ? Course.Step.CORE : Course.Step.TOWER);
    }
    public static void destroyed(ServerPlayer p,boolean core) {
        if (canBreak(p,core)) {
            if (lesson.run!=null) lesson.run.destroyed(core);
            else lesson.destroyed(core);
        }
    }
    public static void close() {
        if (lesson != null) lesson.close();
        lesson = null;
    }
    public static void login(ServerPlayer player) {
        if (!owns(player) || abort) return;
        stage(intro("building_the_star_trail"));
        ModState.setEnabled(true);
        try {
            lesson = new Lesson(player, launch.course, launch.store, launch.progress);
            stage(intro("hero_ready"));
        } catch (RuntimeException e) {
            com.myriad.Myriad.LOGGER.error("Unable to start lesson",e);
            view = new View(Course.Step.MOVE,intro("course_failed_to_start_esc_to_exit"),true,false,false,null);
        }
    }
    public static void tick() {
        if (lesson != null && !lesson.player.isRemoved()) lesson.tick();
    }
    public static void committed(ServerPlayer player, String skill, int token) {
        if (lesson != null && lesson.player == player) lesson.commit(skill,token);
    }
    public static void hit(ServerPlayer player, LivingEntity target, boolean basic, String skill, int token) {
        if (lesson != null && lesson.player == player) lesson.hit(target,basic,skill,token);
    }
    public static void action(MinecraftServer server, String action) {
        if (active(server) && lesson != null && server.isSameThread()) lesson.action(action);
    }

    public static boolean finished() { return active == null && pending == null; }
    public static void cancel() { pending=null; phase=null; abort=false; }
    public static boolean active(MinecraftServer server) { return server != null && server == active; }

    public static void starting(MinecraftServer server) {
        var request = pending;
        if (request == null || server.isDedicatedServer()
                || !server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().equals(request.path)) return;
        if (server.getSingleplayerProfile() == null || !request.owner.equals(server.getSingleplayerProfile().id()))
            throw new IllegalStateException("Trial profile changed during launch");
        launch = request;
        active = server;
        pending = null;
    }

    public static void stopped(MinecraftServer server) {
        if (!active(server)) return;
        lesson = null;
        view = null;
        launch = null;
        active = null;
    }
}
