package com.myriad.client;

import com.myriad.client.gui.MatchResultsScreen;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** Render the existing synthetic six-seat fixture only. No score is written to player history. */
final class ResultsMatrix {
    private ResultsMatrix(){}
    static void capture(ClientGameTestContext ctx){
        ctx.runOnClient(mc->mc.gui.setScreen(ResultArchiveChecks.celebration()));
        shot(ctx,"photo");
        for(var action:java.util.List.of("show_mvp","show_svp","honors","skip")){
            press(ctx,action);
            shot(ctx,action);
        }
        ctx.runOnClient(mc->mc.gui.setScreen(null));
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
