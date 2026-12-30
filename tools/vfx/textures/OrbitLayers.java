import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.function.BiConsumer;
import javax.imageio.ImageIO;

/** Four native 128 px cells per layer. Run java tools/vfx/textures/OrbitLayers.java at the root. */
public final class OrbitLayers {
    private static final Color INK=new Color(0x11294A), COBALT=new Color(0x0065B8), ICE=new Color(0x63EAFF);
    private static final Color WHITE=new Color(0xF1FFFF), FIRE=new Color(0xFF8430), GOLD=new Color(0xFFE480);

    private static void polygon(Graphics2D g,Color color,int... xy) {
        var p=new Polygon();
        for(int i=0;i<xy.length;i+=2)p.addPoint(xy[i],xy[i+1]);
        g.setColor(color);
        g.fillPolygon(p);
    }

    // Monochrome graduations take the warning/ally tint in world space. Four open sight gates.
    private static void dial(Graphics2D g,int frame) {
        g.translate(64,64);
        for(int i=0;i<4;i++) {
            g.setColor(new Color(0x273444));
            g.setStroke(new BasicStroke(5));
            g.drawArc(-59,-59,118,118,14,62);
            g.setColor(Color.WHITE);
            g.setStroke(new BasicStroke(2));
            g.drawArc(-60,-60,120,120,14,62);
            g.drawArc(-54,-54,108,108,21+frame*5,24);
            polygon(g,Color.WHITE,-10,-61,-4,-61,0,-56,4,-61,10,-61,0,-49);
            g.fillRect(-2,-47+frame,4,4);
            for(int j=0;j<12;j++) {
                g.setColor(new Color(255,255,255,j%3==frame%3?255:125));
                g.fillRect(-1,-57,2,j%3==0?7:3);
                g.rotate(Math.PI/24);
            }
        }
    }

    // Paired rails with a travelling diamond and a solid light core. U is flight direction.
    private static void rail(Graphics2D g,int frame) {
        for(int sign : new int[]{1,-1}) {
            var h=(Graphics2D)g.create();
            h.translate(0,64);
            h.scale(1,sign);
            polygon(h,INK,3,1,47,9,74,7,109,17,125,1,85,30,39,21);
            polygon(h,COBALT,3,0,44,3,78,2,122,0,89,21,56,15);
            polygon(h,ICE,6,1,100,3,122,0,88,11);
            polygon(h,WHITE,15,0,125,0,101,5);
            for(int j=0;j<3;j++) {
                int x=9+((j*36+frame*9)%108);
                polygon(h,ICE,x,28,x+8,25,x+1,38,x-5,41);
                h.setColor(WHITE);
                h.fillRect(x-4,45,6,2);
            }
            int x=48+frame*13;
            polygon(h,FIRE,x-14,21,x,11,x+17,14,x-1,29);
            polygon(h,GOLD,x-5,21,x,15,x+11,15,x,23);
            h.dispose();
        }
    }

    // Short tapered, notched splinters. Empty centre opens as the muzzle pulse dies.
    private static void flare(Graphics2D g,int frame) {
        g.translate(64,64);
        for(int i=0;i<12;i++) {
            int outer=37+(i*13)%22+frame, inner=3+frame*7;
            int width=(i%3==0?11:7)-frame;
            polygon(g,INK,-width,inner,1,outer,width,inner);
            polygon(g,i%3==0?COBALT:FIRE,1-width,inner,0,outer-1,width-1,inner);
            polygon(g,i%3==0?ICE:GOLD,-width/2,inner,0,outer-6,width/2,inner);
            polygon(g,WHITE,-2,inner,0,outer-13,2,inner);
            g.setColor(i%2==0?WHITE:ICE);
            g.fillRect(4,outer-2,3,5);
            g.rotate(Math.PI/6);
        }
    }

    private static void lattice(Graphics2D g,int frame) {
        for(int x=0;x<128;x+=32) for(int y=0;y<128;y+=32) {
            int phase=(frame+x/32+y/32)%4;
            g.setColor(new Color(75,216,255,33+phase*24));
            g.drawPolygon(new int[]{x,x+16,x+32,x+16},new int[]{y+16,y,y+16,y+32},4);
            if(phase==3)polygon(g,ICE,x+8,y+17,x+16,y+9,x+24,y+17,x+16,y+13);
            if(phase==1)g.fillRect(x+14,y+14,4,4);
        }
        for(int y:new int[]{4,120}) {
            g.setColor(ICE);
            g.fillRect(0,y,128,2);
            for(int j=0;j<4;j++) {
                int x=4+32*j;
                polygon(g,GOLD,x,y-3,x+12,y-3,x+6,y+4,x-4,y+4);
            }
        }
    }

    private static void atlas(String name,BiConsumer<Graphics2D,Integer> painter)throws Exception {
        var image=new BufferedImage(512,128,BufferedImage.TYPE_INT_ARGB);
        var canvas=image.createGraphics();
        for(int i=0;i<4;i++) {
            var g=(Graphics2D)canvas.create(i*128,0,128,128);
            painter.accept(g,i);
            g.dispose();
        }
        canvas.dispose();
        var path=Path.of("src/main/resources/assets/myriad/textures/particle/vfx/orbit_"+name+".png");
        ImageIO.write(image,"png",path.toFile());
    }
    public static void main(String[] args)throws Exception {
        atlas("dial",OrbitLayers::dial);
        atlas("rail",OrbitLayers::rail);
        atlas("flare",OrbitLayers::flare);
        atlas("lattice",OrbitLayers::lattice);
    }
}
