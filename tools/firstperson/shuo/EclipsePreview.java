package com.myriad.tools;

import com.myriad.client.firstperson.blade.ShuoRig;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.Arrays;
import javax.imageio.ImageIO;
import static com.myriad.network.payload.ShuoViewPayload.*;

/** Offline projection of both exported items, with the same camera matrices as handless play. */
public final class EclipsePreview {
    public static void main(String[] args) throws Exception {
        var assets = Path.of("src/main/resources/assets/myriad");
        NightDaggerPreview.dagger = ImageIO.read(assets.resolve("textures/item/shuo_crescent.png").toFile());
        var blade = NightDaggerPreview.loadBlade(assets,"shuo_sword");
        var sheath = NightDaggerPreview.loadBlade(assets,"shuo_scabbard");
        for (int fps : new int[]{30,60,120}) {
            float near = -100;
            for (int action=0; action<=MAX_ACTION; action++) for(int n=0;n<=fps;n++)
                for(boolean drawn:new boolean[]{true,false}) {
                    var f=ShuoRig.frame(action,n/(double)fps,drawn);
                    for(boolean sword:new boolean[]{true,false}) {
                        var mat=sword?ShuoRig.blade(f,false):ShuoRig.sheath(f,false);
                        var left=sword?ShuoRig.blade(f,true):ShuoRig.sheath(f,true);
                        if(!mat.isFinite()||!left.isFinite()||Math.abs(mat.m30()+left.m30())>.0001)
                            throw new IllegalStateException("mirror "+action);
                        for(var q:sword?blade:sheath) for(var p:q.p())
                            near=Math.max(near,mat.m02()*p.x+mat.m12()*p.y+mat.m22()*p.z+mat.m32());
                    }
                }
            System.out.println(fps+" fps nearest z "+near);
            if(!(near<-.05f))throw new IllegalStateException("near clip");
        }
        int[] actions={CANCEL,GUARD,DRAW,CANCEL,SHEATHE,CANCEL};
        double[] time={0,.45,.63,0,.64,0};
        var out=new BufferedImage(1920,720,BufferedImage.TYPE_INT_RGB);
        var sheet=out.createGraphics();
        for(int i=0;i<6;i++) {
            var im=new BufferedImage(640,360,BufferedImage.TYPE_INT_RGB);
            var g=im.createGraphics();
            g.setPaint(new GradientPaint(0,0,new Color(30,45,60),0,360,new Color(75,92,82)));
            g.fillRect(0,0,640,360);g.setColor(Color.WHITE);
            g.drawLine(315,180,325,180);g.drawLine(320,175,320,185);g.dispose();
            var f=ShuoRig.frame(actions[i],time[i],i==3||i==4);
            var depth=new float[640*360];Arrays.fill(depth,Float.NEGATIVE_INFINITY);
            NightDaggerPreview.submit(im,depth,sheath,ShuoRig.sheath(f,i==5));
            NightDaggerPreview.submit(im,depth,blade,ShuoRig.blade(f,i==5));
            if(i==0||i==3||i==5) {
                int central=0;
                for(int y=148;y<212;y++)for(int x=288;x<352;x++)if(Float.isFinite(depth[y*640+x]))central++;
                if(central>0) throw new IllegalStateException("Occupied reticle: "+central);
                System.out.println("idle "+i+" center pixels "+central);
            }
            sheet.drawImage(im,i%3*640,i/3*360,null);
        }
        sheet.dispose();ImageIO.write(out,"png",Path.of(args[0]).toFile());
    }
}
