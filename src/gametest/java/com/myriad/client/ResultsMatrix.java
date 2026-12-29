package com.myriad.client;

import com.myriad.client.gui.MatchResultsScreen;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** Render the existing synthetic six-seat fixture only. No score is written to player history. */
final class ResultsMatrix {
    private ResultsMatrix(){}
    static void capture(ClientGameTestContext ctx){
        HistoryInteractionChecks.exercise(ctx);
        ctx.runOnClient(mc->mc.gui.setScreen(ResultArchiveChecks.celebration()));
        shot(ctx,"photo");
        for(var action:java.util.List.of("show_mvp","show_svp","honors","skip")){
            press(ctx,action);
            shot(ctx,action);
        }
        ctx.runOnClient(mc->mc.gui.setScreen(ResultArchiveChecks.preview()));
        for(String tab:java.util.List.of("table","compare","personal","events","share")){
            press(ctx,tab);
            shot(ctx,tab);
        }
        for (String format : java.util.List.of("landscape","portrait","square")) {
            press(ctx,format);
            ready(ctx);
            shot(ctx,"card-"+format);
            if (format.equals("landscape")) {
                press(ctx,"names");
                press(ctx,"stats");
                ready(ctx);
                shot(ctx,"card-fields");
                press(ctx,"names");
                press(ctx,"stats");
                ready(ctx);
            }
            press(ctx,"highres");
            ready(ctx);
            var target = ctx.computeOnClient(mc -> mc.gameDirectory.toPath().resolve("myriad/exports"));
            var before = exported(target);
            press(ctx,"png");
            ready(ctx);
            var created = exported(target);
            created.removeAll(before);
            if (created.size()!=1) throw new AssertionError("Expected one new local card");
            var output = created.iterator().next();
            try (var in=javax.imageio.ImageIO.createImageInputStream(output.toFile())) {
                var reader = javax.imageio.ImageIO.getImageReaders(in).next();
                try {
                    reader.setInput(in);
                    int w=reader.getWidth(0), h=reader.getHeight(0);
                    if(w!=(format.equals("portrait")?2160:3840) || h!=(format.equals("landscape")?2160:3840))
                        throw new AssertionError("Wrong 4K card dimensions");
                    System.out.printf("[report-card] %s %dx%d %s%n",format,w,h,output.getFileName());
                } finally {reader.dispose();}
            } catch (java.io.IOException e) { throw new AssertionError(e); }
            ctx.runOnClient(mc -> mc.gui.screen().onClose());
        }
        try{
            var dir=java.nio.file.Files.createTempDirectory("myriad-history-fixture");
            try{
                var archive=ResultArchiveChecks.sampleArchive(dir);
                ctx.runOnClient(mc->mc.gui.setScreen(new com.myriad.client.gui.MatchHistoryScreen(null,archive)));
                shot(ctx,"history");
                ctx.runOnClient(mc->mc.gui.setScreen(null));
            }finally{
                try(var paths=java.nio.file.Files.walk(dir)){
                    for(var file:paths.sorted(java.util.Comparator.reverseOrder()).toList())java.nio.file.Files.deleteIfExists(file);
                }
            }
        }catch(java.io.IOException ex){throw new AssertionError(ex);}
        ctx.getInput().resizeWindow(1280,960);
        var future=ctx.computeOnClient(mc -> {
            mc.options.guiScale().set(4);mc.resizeGui();
            mc.getLanguageManager().setSelected("en_us");
            return mc.reloadResourcePacks();
        });
        ctx.waitFor(mc->future.isDone() && mc.gui.overlay()==null,400);
        future.join();
        ctx.runOnClient(mc->mc.gui.setScreen(ResultArchiveChecks.preview()));
        for (String tab : java.util.List.of("table","compare","personal","events","share","portrait")) {
            press(ctx, tab);
            if (tab.equals("portrait")) ready(ctx);
            shot(ctx,"narrow-"+tab);
        }
        ctx.runOnClient(mc->mc.gui.setScreen(null));
    }
    private static java.util.Set<java.nio.file.Path> exported(java.nio.file.Path folder) {
        if (!java.nio.file.Files.isDirectory(folder)) return java.util.Set.of();
        try (var files=java.nio.file.Files.list(folder)) {
            return files.collect(java.util.stream.Collectors.toSet());
        } catch(java.io.IOException error) { throw new AssertionError(error); }
    }
    private static void ready(ClientGameTestContext ctx) {
        ctx.waitFor(mc -> mc.gui.screen().children().stream().anyMatch(widget ->
                widget instanceof net.minecraft.client.gui.components.Button b && b.active &&
                b.getMessage().getString().equals(net.minecraft.network.chat.Component.translatable("screen.myriad.report.png").getString())),300);
    }
    private static void press(ClientGameTestContext ctx,String action){
        ctx.runOnClient(mc->InterfaceCapture.press(mc.gui.screen(),"screen.myriad.report."+action));
    }
    private static void shot(ClientGameTestContext ctx,String name){
        ctx.waitTicks(12);
        var path=ctx.takeScreenshot("report-"+name);
        System.out.println("[report-matrix] "+name+" "+path);
    }
}
