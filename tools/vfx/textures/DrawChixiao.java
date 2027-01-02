import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import static java.lang.Math.*;

/** Run from the repository root with java tools/vfx/textures/DrawChixiao.java.
 * Four horizontal cells. The copper hand trail also samples cell zero of edge and ribbon.
 * Hard silhouettes, translucent penumbra, no matte. */
public final class DrawChixiao {
    private static final int INK=0x501825, RED=0xAC2033, SCARLET=0xF14632, BRASS=0xCC6C33,
            GOLD=0xFFBA55, PALE=0xFFE5A0, LIGHT=0xFFFFE4;
    private final Graphics2D g;
    private final int frame;

    private DrawChixiao(Graphics2D g, int frame) {
        this.g=g;
        this.frame=frame;
    }

    private void shape(int rgb, int alpha, double width, double... points) {
        var path=new Path2D.Double();
        path.moveTo(points[0], points[1]);
        for(int i=2;i<points.length;i+=2) path.lineTo(points[i],points[i+1]);
        g.setColor(new Color(alpha<<24 | rgb,true));
        if(width==0) g.fill(path);
        else {
            g.setStroke(new BasicStroke((float)width,BasicStroke.CAP_BUTT,BasicStroke.JOIN_BEVEL));
            g.draw(path);
        }
    }

    private void diamond(double x,double y,double w,double h,int color) {
        shape(color,255,0,x-w,y,x,y-h,x+w,y,x,y+h);
    }

    // A continuous bevel follows U. Offset gilding travels independently of the outer silhouette.
    private void steel(boolean ribbon) {
        for(int x=6;x<506;x++) {
            double u=(x-6)/500., taper=pow(sin(PI*u),.68);
            double y=64+(ribbon?9:4)*sin(2*PI*u);
            double shine=exp(-pow((u-.17-.22*frame)*10,2));
            double h=taper*(ribbon?11:16);
            for(int i=5;i>=1;i--) shape(SCARLET,12+i*6,2*h+i*6,x,y,x+1,y);
            shape(INK,230,2*h,x,y,x+1,y);
            shape(RED,255,1.65*h,x,y-.1*h,x+1,y-.1*h);
            shape(SCARLET,255,1.2*h,x,y-.3*h,x+1,y-.3*h);
            shape(GOLD,255,h,x,y-.52*h,x+1,y-.52*h);
            shape(PALE,255,.6*h,x,y-.72*h,x+1,y-.72*h);
            shape(LIGHT,255,h*(.24+.55*shine),x,y-.8*h,x+1,y-.8*h);
        }
        for(int i=0;i<6;i++) {
            int x=83+i*61;
            int y=87+(int)((ribbon?9:4)*sin(2*PI*x/512));
            shape(BRASS,210,2,x-20,y-6,x,y-6,x+6,y,x+32,y);
            diamond(x+10,y,5,4,GOLD);
        }
        int x=91+frame*110;
        double y=64+(ribbon?9:4)*sin(2*PI*x/512)-10;
        diamond(x,y,52,5,LIGHT);
        diamond(x,y,4,22,PALE);
        diamond(x,y,3,12,LIGHT);
    }

    private void lacquer() {
        shape(INK,210,0,8,64,123,46,310,34,503,56,379,68,406,73,210,92,257,81,67,86,134,67);
        shape(RED,245,0,35,64,181,42,337,38,497,56,365,64,248,81,295,68,107,77,191,60);
        shape(SCARLET,245,0,44,62,245,36,199,46,361,40,483,55,305,50,212,63,230,53);
        shape(GOLD,250,2,45,60,231,34,304,34,319,43,441,48);
        for(int i=0;i<5;i++) {
            int x=150+i*51;
            int y=60-i*2;
            shape(i==frame?LIGHT:GOLD,238,3,x-22,y+8,x+6,y+5,x+13,y-2,x+5,y-8,x-9,y-6,x-4,y-2,x+4,y-3);
        }
        for(int i=0;i<7;i++) {
            int x=75+i*48+frame*8;
            int y=i%2==0?96-i:26-i;
            shape(i%3==0?GOLD:SCARLET,215,0,x-58,y+6,x,y-3,x+22,y-3);
        }
    }

    private void rim() {
        g.translate(192,192);
        for(int i=0;i<8;i++) {
            for(int j=0;j<5;j++) {
                int r=175-j*5;
                g.setColor(new Color(new int[]{0x62FF6A28,0xFFFFDA83,0xDFA4232B,0xFFFF6A32,0xDBFFB552}[j],true));
                g.setStroke(new BasicStroke(new float[]{9,3,7,3,2}[j]));
                g.drawArc(-r,-r,r*2,r*2,2+j,41-2*j);
            }
            g.setColor(new Color(LIGHT));
            g.setStroke(new BasicStroke(3));
            g.drawArc(-173,-173,346,346,5+frame*8,10);
            shape(GOLD,255,3,129,-49,142,-45,146,-33,139,-31,138,-37,144,-38);
            shape(INK,250,0,185,0,152,-17,121,0,152,17);
            shape(SCARLET,255,0,182,0,151,-12,128,0,151,12);
            diamond(155,0,24,8,GOLD);
            diamond(155,0,13,5,INK);
            diamond(155,0,8,3,LIGHT);
            if(i%2==0) shape(PALE,255,0,137,-15,98,0,137,15,124,0);
            g.rotate(PI/4);
        }
    }

    private void sigil() {
        g.translate(128,128);
        for(int side=0;side<2;side++) {
            shape(INK,250,0,0,-117,34,-61,95,-79,71,22,0,114);
            shape(RED,255,0,0,-109,32,-54,87,-68,62,20,0,108);
            shape(GOLD,255,0,0,-109,26,-53,0,94);
            shape(SCARLET,255,0,26,-38,84,-66,51,-8,18,12);
            shape(PALE,255,5,0,109,70,18,94,-78,35,-58);
            shape(GOLD,255,5,17,45,61,-12,69,-42,43,-29,40,-15,51,-21);
            shape(BRASS,255,0,34,46,91,3,80,29);
            g.scale(-1,1);
        }
        diamond(0,-14,30,70,INK);
        diamond(0,-14,21,56,GOLD);
        diamond(0,-14,9,41,LIGHT);
        diamond(0,31-frame*24,43,4,LIGHT);
    }

    private void flakes() {
        g.translate(128,128);
        for(int i=0;i<11;i++) {
            double x=36+frame*10+i*2;
            shape(SCARLET,95,0,x-32,1,x+12,-12,x+8,13);
            int length=i%3==0?32:15;
            shape(i%2==0?BRASS:RED,255,0,x-26,2,x+length,-8,x+length*.55,6,x,10);
            shape(i%2==0?PALE:GOLD,255,0,x-15,1,x+length,-8,x+3,3);
            diamond(x+17,17,6,3,LIGHT);
            g.rotate(2*PI/11);
        }
    }

    public static void main(String[] args) throws Exception {
        var dir=Path.of("src/main/resources/assets/myriad/textures/particle/vfx");
        for(String name:new String[]{"edge","ribbon","lacquer","rim","sigil","flakes"}) {
            int w=switch(name){case "rim"->384;case "sigil","flakes"->256;default->512;};
            int h=w==512?128:w;
            boolean grid2x2=name.equals("edge")||name.equals("ribbon")||name.equals("lacquer")||name.equals("rim");
            var image=new BufferedImage(grid2x2?2*w:4*w,grid2x2?2*h:h,BufferedImage.TYPE_INT_ARGB);
            for(int i=0;i<4;i++) {
                var g=image.createGraphics();
                g.translate(grid2x2?(i%2)*w:i*w,grid2x2?(i/2)*h:0);
                var brush=new DrawChixiao(g,i);
                switch(name) {
                    case "edge","ribbon" -> brush.steel(name.equals("ribbon"));
                    case "lacquer" -> brush.lacquer();
                    case "rim" -> brush.rim();
                    case "sigil" -> brush.sigil();
                    case "flakes" -> brush.flakes();
                }
                g.dispose();
            }
            ImageIO.write(image,"png",dir.resolve("war_hd_"+name+".png").toFile());
        }
    }
}
