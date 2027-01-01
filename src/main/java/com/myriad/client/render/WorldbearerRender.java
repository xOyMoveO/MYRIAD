package com.myriad.client.render;

import com.google.gson.Gson;
import com.myriad.game.realm.SkyEncounter;
import com.myriad.game.realm.SkyGarden;
import com.myriad.game.realm.Worldbearer;
import com.myriad.game.realm.Worldbearer.Pose;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** WBR-CR-001. Cull individual pieces, never the anchor. All LODs share the same surface vertices. */
public final class WorldbearerRender {
    private WorldbearerRender() {}
    private static final Identifier WHITE=Identifier.withDefaultNamespace("textures/block/white_concrete.png");
    private static final double UNIT=8, PREVIEW=1d/80;
    private record Model(int[][] faces,Part[] parts) {}
    private record Part(String id,int lod,int group,int eye,int rgb,int cap,double[] vertices) {}
    private record Piece(int lod,int group,int eye,boolean lake,int[] colors,float[] xyz,float[][] tiled,AABB bounds) {}

    private static final class Mesh {
        static final long START=System.nanoTime();
        static final Model SOURCE=read();
        static final Piece[] PARTS=java.util.Arrays.stream(SOURCE.parts).map(Mesh::bake).toArray(Piece[]::new);
        static final long LOAD=System.nanoTime()-START;

        static Model read() {
            try (var stream=WorldbearerRender.class.getResourceAsStream("/assets/myriad/realm/worldbearer.json")) {
                if (stream==null) throw new IllegalStateException("Missing WBR-CR-001");
                return new Gson().fromJson(new InputStreamReader(stream,StandardCharsets.UTF_8),Model.class);
            } catch (IOException e) {
                throw new IllegalStateException("Could not load WBR-CR-001",e);
            }
        }

        private static Piece bake(Part p) {
            var points=new Vec3[8];
            for (int i=0;i<8;i++) {
                double[] v=p.vertices;
                points[i]=new Vec3(v[3*i],v[3*i+1],v[3*i+2]).scale(UNIT*PREVIEW);
            }
            var bounds=new AABB(points[0],points[1]);
            for (var v:points) bounds=bounds.minmax(new AABB(v,v));
            var xyz=new float[72];
            var colors=new int[6];
            var tiled=new float[6][];
            int n=0;
            for (int i=0;i<6;i++) {
                var face=SOURCE.faces[i];
                Vec3 a=points[face[0]];
                tiled[i]=subdivide(a,points[face[1]],points[face[2]],points[face[3]]);
                var normal=points[face[1]].subtract(a).cross(points[face[3]].subtract(a)).normalize();
                int base=normal.y>.65?p.cap:p.rgb;
                double light=.86+.19*normal.y-.10*normal.x-.05*normal.z;
                colors[i]=0xff000000 | shade(base,light,16) | shade(base,light,8) | shade(base,light,0);
                for(int index:face) {
                    var v=points[index];
                    xyz[n++]=(float)v.x;
                    xyz[n++]=(float)v.y;
                    xyz[n++]=(float)v.z;
                }
            }
            return new Piece(p.lod,p.group,p.eye,p.id.equals("lake"),colors,xyz,tiled,bounds);
        }
        // Fog distance is interpolated from the vertices. A face spanning hundreds of
        // blocks may otherwise fade out directly under a nearby, still-visible tree.
        // Bake one non-overlapping grid, replacing the coarse face only on the 1:1 route.
        private static float[] subdivide(Vec3 a,Vec3 b,Vec3 c,Vec3 d) {
            int cols=Math.max(1,(int)Math.ceil(a.distanceTo(b)/(32*PREVIEW)));
            int rows=Math.max(1,(int)Math.ceil(a.distanceTo(d)/(32*PREVIEW)));
            if (cols==1 && rows==1) return null;
            float[] data=new float[12*cols*rows];
            int n=0;
            for (int y=0;y<rows;y++) for (int x=0;x<cols;x++) {
                for (int corner=0;corner<4;corner++) {
                    double u=(x+(corner==1 || corner==2?1:0))/(double)cols;
                    double v=(y+(corner>=2?1:0))/(double)rows;
                    var point=a.lerp(b,u).lerp(d.lerp(c,u),v);
                    data[n++]=(float)point.x;
                    data[n++]=(float)point.y;
                    data[n++]=(float)point.z;
                }
            }
            return data;
        }

        private static int shade(int rgb,double scale,int shift) {
            return Math.min(255,(int)(((rgb>>shift)&255)*scale))<<shift;
        }
    }

    private static double height(Piece part,Pose pose,double step,float scale) {
        // Leave the permanent deck above the surface, never coplanar with the water.
        if (pose.passage() && part.lake) return -.125;
        return scale*offset(part.group,pose.bowed(),step);
    }

    private static double offset(int group,boolean bowed,double step) {
        return switch (group) {
            case 1 -> bowed?-.62:0;
            case 2 -> Math.max(0,step);
            case 3 -> Math.max(0,-step);
            default -> 0;
        };
    }

    static void collect(LevelRenderContext context,Vec3 camera,Pose pose,long tick) {
        var eye=Minecraft.getInstance().gameRenderer.mainCamera();
        var clip=eye.getCullFrustum();
        var anchor=pose.cherry()?SkyGarden.ALTAR:SkyEncounter.CENTER;
        // The survey view puts a test observer next to the east forefoot, at eight
        // blocks per source unit. No server chunks or entities exist at its far end.
        var center=pose.passage()?Worldbearer.CROSSING.anchor():
                pose.fullScale()?anchor.add(-196,-8,286):anchor.add(0,10,0);
        // Uniform camera-relative compression for the distant silhouette only. Change
        // depth continuously, preserve angular size, and reach 1:1 before foot contact.
        double distance=pose.passage()?Math.max(camera.x-Worldbearer.CROSSING.foot(false,true).maxX,
                camera.y-Worldbearer.CROSSING.stableCity().y):0;
        double depth=distance>26 ? 26/distance : 1;
        var relative=center.subtract(camera).scale(depth);
        var projected=camera.add(relative);
        final float scale=pose.fullScale()?(float)(depth/PREVIEW):1;
        // Physical motion cannot be switched off by low-motion mode.
        double step=pose.passage()?-Worldbearer.lift(tick)*PREVIEW:
                pose.fullScale() || com.myriad.client.LobbyClient.reducedMotion()?0:.22*Math.sin(tick*.043);
        var parts=Mesh.PARTS;
        var visible=new Piece[parts.length];
        int count=0,available=0;
        for (var part:parts) {
            if (part.lod>pose.detail().ordinal()) break;
            available++;
            double dy=height(part,pose,step,scale);
            var b=part.bounds;
            var bounds=new AABB(projected.x+b.minX*scale,projected.y+dy+b.minY*scale,projected.z+b.minZ*scale,
                    projected.x+b.maxX*scale,projected.y+dy+b.maxY*scale,projected.z+b.maxZ*scale);
            if (clip==null || clip.isVisible(bounds)) visible[count++]=part;
        }
        observed(pose,available,count,Mesh.LOAD);
        if (count==0) return;
        final int total=count;
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(),RenderTypes.entitySolid(WHITE),(matrix,buf)->{
            for (int i=0;i<total;i++) {
                var part=visible[i];
                float y=(float)(relative.y+height(part,pose,step,scale));
                boolean awake=part.eye>0 && part.eye<=pose.lit();
                for (int face=0;face<6;face++) {
                    boolean fine=pose.passage() && part.tiled[face]!=null;
                    var v=fine?part.tiled[face]:part.xyz;
                    int end=fine?v.length:12*(face+1);
                    int tint=awake?0xffffe58a:part.colors[face];
                    for (int j=fine?0:12*face;j<end;j+=3) {
                        buf.addVertex(matrix,(float)relative.x+scale*v[j],y+scale*v[j+1],(float)relative.z+scale*v[j+2])
                                .setColor(tint).setUv(.5f,.5f)
                                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(0xf000f0).setNormal(matrix,0,1,0);
                    }
                }
            }
        });
    }

    /** The optional acceptance adapter observes this boundary without retaining a camera or players. */
    private static void observed(Pose pose,int available,int visible,long loadNanos) {}
}
