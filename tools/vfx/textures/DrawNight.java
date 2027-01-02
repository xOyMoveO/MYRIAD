import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;
import static java.lang.Math.*;

/** Run from repository root with java tools/vfx/textures/DrawNight.java. */
class DrawNight {
    static Graphics2D g;
    static final int INK=12, COAL=35, GREY=75, STEEL=129, SILVER=196, LIGHT=252;
    static void paint(int v,int a){g.setColor(new Color(v,v,v,a));}
    static void shape(int v,int a,double... points){
        var p=new Path2D.Double();
        p.moveTo(points[0],points[1]);
        for(int i=2;i<points.length;i+=2)p.lineTo(points[i],points[i+1]);
        paint(v,a);g.fill(p);
    }
    // Tapered strokes in local polar coordinates.
    static void crescent(double r,double w,double start,double span,int v,int alpha){
        var p=new Path2D.Double();
        for(int i=0;i<=160;i++){
            double t=i/160.,a=start+span*t;
            double d=r-w*pow(sin(PI*t),.75);
            if(i==0)p.moveTo(d*cos(a),d*sin(a));else p.lineTo(d*cos(a),d*sin(a));
        }
        for(int i=160;i>=0;i--){
            double a=start+span*i/160.;
            p.lineTo(r*cos(a),r*sin(a));
        }
        paint(v,alpha);g.fill(p);
    }
    static void blade(double a){
        double x=46*sin(a+.2);
        shape(INK,255,-98,0,-48,-8,-65,-30,-15,-18,100,0,-15,18,-65,30,-48,8);
        shape(STEEL,255,-55,-24,-16,-15,97,0,-29,-4);
        shape(LIGHT,255,-52,-23,-15,-15,97,0,-16,-11);
        shape(GREY,255,-35,3,93,0,-24,14,-54,23);
        shape(SILVER,255,-52,23,-16,11,94,0,-14,15);
        shape(LIGHT,255,-82,0,-45,-2,-31,0,-45,2);
        shape(SILVER,255,-25,0,-13,-6,9,0,-13,6);
        shape(INK,255,-20,0,-13,-3,0,0,-13,3);
        shape(LIGHT,230,x-20,-9,x,-14,x+15,-8,x,-5);
    }
    static void slash(double t){
        g.scale(.91,.91);g.translate(-44,0);
        double a=-1.24+.48*t,b=1.52+.85*sin(PI*t);
        crescent(101,43-27*t,a,b,INK,246);
        crescent(94,21-13*t,a+.05,b*.93,COAL,255);
        crescent(103,11-7*t,a,b,SILVER,255);
        crescent(104,5,a+.12,b*.82,LIGHT,255);
        crescent(113,3,a+.23,b*.62,STEEL,190);
        crescent(80,4,a+.16,b*.64,GREY,244);
        crescent(72,7,a+.3,b*.5,INK,225);
        crescent(99,7,a+t*b*.72,.46,LIGHT,255);
        for(int i=0;i<5;i++)crescent(56+i*9,3,a+.51+i*.23,.31,INK,210);
    }
    static void wake(double a){
        for(int i=-3;i<=3;i++){
            var p=new Path2D.Double();
            for(int j=0;j<=200;j++){
                double t=(100-abs(j-100))/100.,x=-101+201*t;
                double y=(1-t)*(i*13+14*sin(t*7+a+i))+
                        (j>100?1:-1)*(i==0?18:5)*sin(PI*t);
                if(j==0)p.moveTo(x,y);else p.lineTo(x,y);
            }
            paint(abs(i)==2?STEEL:INK,abs(i)==3?120:240);g.fill(p);
        }
        double y=7*sin(a);
        shape(STEEL,245,-91,y,35,-13,100,0,22,8);
        shape(SILVER,255,-80,y,44,-9,100,0,32,4);
        shape(LIGHT,242,-86,y-12,12,-16,57,-9,5,-12);
        shape(LIGHT,255,-38,y*.5,59,-6,100,0,52,4);
    }
    static void smoke(double a){
        for(int i=-3;i<=3;i++){
            double phase=a+i*1.7;
            var p=new Path2D.Double();
            for(int j=0;j<=200;j++){
                double t=1-abs(j-100)/100.;
                double w=(19-abs(i)*3)*pow(sin(t*PI),1.4)*(j<100?1:-1);
                double x=i*(10+7*t)+sin(phase+t*7)*(7+12*t)+w+12*t*t;
                double y=64-12*abs(i)-t*(138-14*abs(i)+22*cos(phase));
                if(j==0)p.moveTo(x,y);else p.lineTo(x,y);
            }
            paint(i%2==0?INK:COAL,i==0?232:150);g.fill(p);
            paint(i%2==0?GREY:STEEL,100);g.draw(p);
        }
    }
    static void seal(double a){
        for(int i=0;i<4;i++){
            g.rotate(PI/2);
            crescent(99,12,.04,1.48,INK,255);
            crescent(99,4,.06,1.43,LIGHT,255);
            crescent(83,3,.14,1.2,STEEL,232);
            crescent(89,5,.56+.38*sin(a+.2),.35,SILVER,255);
            shape(INK,255,104,0,87,-11,59,0,87,11);
            shape(SILVER,255,101,0,87,-7,65,0,87,7);
            shape(INK,255,96,0,87,-4,74,0,87,4);
            shape(LIGHT,255,91,0,86,-2,81,0,86,2);
        }
    }
    static void impact(double t){
        double r=28+71*sqrt(t);
        for(int i=0;i<4;i++){
            g.rotate(PI/2);
            crescent(r,9-7*t,.14+t,1.39,INK,223);
            crescent(r,4-3*t,.18+t,1.26,SILVER,210);
        }
        g.rotate(-.48);
        for(int i=0;i<8;i++){
            double start=51*t*t,end=(i%2==0?102:64)*(1-.23*t),w=(1-t)*(i%2==0?13:6);
            shape(INK,245,start,0,start+6,-w,end,0,start+6,w);
            shape(LIGHT,255,start,0,start+5,-w*.52,end,0,start+5,w*.52);
            g.rotate(PI/4);
        }
    }
    public static void main(String[] args)throws Exception{
        for(String name:new String[]{"blade","slash","wake","smoke","seal","impact"}){
            int ch=name.equals("blade")?80:name.equals("wake")?128:256;
            var atlas=new BufferedImage(1024,ch*2,BufferedImage.TYPE_INT_ARGB);
            for(int i=0;i<8;i++){
                g=atlas.createGraphics();g.translate(128+256*(i%4),ch/2+ch*(i/4));
                double a=i*PI/4;
                switch(name){
                    case "blade" -> blade(a);
                    case "slash" -> slash(i/7.);
                    case "wake" -> wake(a);
                    case "smoke" -> smoke(a);
                    case "seal" -> seal(a);
                    case "impact" -> impact(i/7.);
                }
                g.dispose();
            }
            // Quantize overlaps after source-over blending, leaving coverage intact.
            int[] palette={INK,COAL,52,GREY,99,STEEL,161,SILVER,227,LIGHT};
            for(int y=0;y<atlas.getHeight();y++)for(int x=0;x<atlas.getWidth();x++){
                int argb=atlas.getRGB(x,y),v=argb&255,best=INK;
                if(argb==0)continue;
                for(int c:palette)if(abs(c-v)<abs(best-v))best=c;
                atlas.setRGB(x,y,(argb&0xff000000)|best*0x10101);
            }
            ImageIO.write(atlas,"png",new File("src/main/resources/assets/myriad/textures/vfx/night_gray_"+name+".png"));
        }
    }
}
