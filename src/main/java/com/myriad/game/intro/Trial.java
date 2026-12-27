package com.myriad.game.intro;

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

    public record View(Course.Step step, String hint, boolean debug,boolean repeat,boolean saved) {}
    private static volatile View view;
    private static Launch launch;
    private static Lesson lesson;

    public static void prepare(Path path, UUID owner, TrialStore store, TrialStore.Progress p, Course course) {
        pending = new Launch(path, owner, store, p, course);
    }
    static void publish(View next) { view = next; }
    public static View view() { return view; }
    public static boolean owns(ServerPlayer player) {
        return player != null && active(player.level().getServer()) && launch.owner.equals(player.getUUID());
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
    public static void recall(ServerPlayer p) {
        if (lesson==null || lesson.player!=p || !(lesson.run instanceof Chapter chapter)) return;
        chapter.teleport(1);
        chapter.recalled();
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
        if (!owns(player)) return;
        ModState.setEnabled(true);
        try {
            lesson = new Lesson(player, launch.course, launch.store, launch.progress);
        } catch (RuntimeException e) {
            com.myriad.Myriad.LOGGER.error("Unable to start lesson",e);
            view = new View(Course.Step.MOVE,"课程初始化失败，按 Esc 退出重试",true,false,false);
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
    public static void cancel() { pending = null; }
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
