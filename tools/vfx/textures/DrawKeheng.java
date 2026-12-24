import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.Random;
import javax.imageio.ImageIO;
import static java.lang.Math.*;

/** Run from the repository root with java tools/vfx/textures/DrawKeheng.java. */
public class DrawKeheng {
    static final int INK=0x093451, JADE=0x087987, ICE=0x33efdf, LIGHT=0xbffff1,
            BRASS=0xbd6828, GOLD=0xffca58, WHITE=0xfffadd;
    static Graphics2D g;
    static void color(int c,int a){g.setColor(new Color(c | (a<<24),true));}
    static void cut(int c,int... xy){
        Polygon p=new Polygon();
        for(int i=0;i<xy.length;i+=2)p.addPoint(xy[i],xy[i+1]);
        color(c,255);g.fill(p);
    }
    static void arc(int r,int start,int sweep,int w,int c,int a){
        color(c,a);g.setStroke(new BasicStroke(w,BasicStroke.CAP_BUTT,BasicStroke.JOIN_BEVEL));
        g.drawArc(-r,-r,r*2,r*2,start,sweep);
    }
    static void jewel(int x,int y,int w,int h,int c){
        cut(c,x-w,y,x,y-h,x+w,y,x,y+h);
    }
    static void dial(){
        arc(121,0,360,8,INK,225);
        arc(124,0,360,2,GOLD,255);
        arc(120,0,360,2,ICE,255);
        arc(109,0,360,17,JADE,75);
        for(int i=0;i<60;i++){
            int len=i%5==0?17:i%5==3?10:6;
            cut(i%5==0?GOLD:LIGHT,118,-1,118,2,118-len,1,118-len,0);
            g.rotate(PI/30);
        }
        for(int i=0;i<12;i++){
            arc(99,5,20,4,JADE,220);
            arc(101,6,18,2,ICE,255);
            arc(93,10,10,1,LIGHT,190);
            cut(INK,124,0,105,-9,83,0,105,9);
            jewel(105,0,18,7,GOLD);
            jewel(105,0,12,5,BRASS);
            jewel(107,0,7,3,WHITE);
            if(i%3==0){
                cut(GOLD,98,0,86,-6,62,0,86,6);
                jewel(85,0,14,4,INK);jewel(85,0,7,2,ICE);
            }
            g.rotate(PI/6);
        }
    }
    static void crescents(){
        for(int i=0;i<2;i++){
            for(int j=0;j<34;j++){
                int w=2+j/2;
                arc(114-w/2,4*j,5,w+8,JADE,90);
                arc(114-w/2,4*j,5,w,i==0?ICE:GOLD,245);
                arc(113,4*j,5,2,WHITE,255);
            }
            arc(90,41,88,2,ICE,240);arc(84,94,33,2,GOLD,240);
            cut(WHITE,-87,-73,-103,-55,-76,-70,-63,-93);
            for(int j=0;j<6;j++)arc(119,112+j*6,3,4,GOLD,240);
            g.rotate(PI);
        }
    }
    static void stream(){
        cut(JADE,-125,0,-12,-31,106,-14,125,0,53,22,-60,10);
        cut(ICE,-125,0,55,-16,123,0,42,13);
        cut(WHITE,-125,0,89,-6,125,0,72,5);
        for(int sign:new int[]{-1,1}){
            g.scale(1,sign);
            cut(GOLD,-117,69,38,30,106,9,42,35);
            cut(ICE,-87,93,16,56,-4,68);
            jewel(57,37,22,7,WHITE);
        }
    }
    static void flash(){
        for(int i=0;i<12;i++){
            int l=i%3==0?125:i%2==0?82:56;
            cut(i%3==0?GOLD:ICE,-11,-18,0,-l,11,-18,0,0);
            cut(WHITE,-5,-12,0,-l+7,5,-12,0,3);
            arc(54,4,15,4,LIGHT,220);
            jewel(75,14,7,4,GOLD);g.rotate(PI/6);
        }
        jewel(0,0,35,35,WHITE);
    }
    static void veil(){
        for(int i=0;i<2;i++){
            cut(JADE,-5,-125,54,-35,9,90,0,124,27,-36);
            cut(ICE,-5,-125,54,-35,13,49,42,-35);
            cut(WHITE,0,-124,55,-35,30,12,49,-35);
            cut(GOLD,18,-125,86,-25,42,62,76,-25);
            jewel(75,36,9,26,LIGHT);g.rotate(PI);
        }
        jewel(0,0,16,124,GOLD);jewel(0,0,9,102,WHITE);
    }
    static void guard(){
        cut(INK,0,-125,98,-66,73,48,0,121,-73,48,-98,-66);
        cut(GOLD,0,-119,93,-64,69,44,0,116,-69,44,-93,-64);
        cut(JADE,0,-105,84,-59,59,41,0,103,-59,41,-84,-59);
        for(int i=0;i<2;i++){
            cut(ICE,0,101,57,38,83,-59,49,-5,44,32);
            cut(LIGHT,0,101,57,38,65,-10,50,34);
            g.scale(-1,1);
        }
        arc(53,0,360,7,INK,255);arc(53,0,360,3,GOLD,255);
        jewel(0,0,29,92,INK);jewel(0,0,23,84,GOLD);jewel(0,0,13,57,WHITE);
        jewel(0,0,16,20,BRASS);jewel(0,0,10,14,ICE);
    }
    static void draw(String name,int size,Runnable paint)throws Exception{
        var im=new BufferedImage(size,size,BufferedImage.TYPE_INT_ARGB);
        g=im.createGraphics();g.translate(size/2,size/2);paint.run();g.dispose();
        var pixels=im.getRGB(0,0,size,size,null,0,size);
        for(int y=0;y<size;y++)for(int x=0;x<size;x++){
            int dx=max(abs(x-size/2),abs(x+1-size/2)),dy=max(abs(y-size/2),abs(y+1-size/2));
            if(dx>=size/2||dy>=size/2||name.equals("ring")&&hypot(dx,dy)>125.95){
                im.setRGB(x,y,0);continue;
            }
            if(pixels[y*size+x]!=0)continue;
            int glow=0;
            for(int j=max(0,y-5);j<=min(size-1,y+5);j++)for(int i=max(0,x-5);i<=min(size-1,x+5);i++)
                if(pixels[j*size+i]>>>24>180)glow=max(glow,(int)(92-17*hypot(i-x,j-y)));
            if(glow>0)im.setRGB(x,y,ICE|(glow<<24));
        }
        ImageIO.write(im,"png",Path.of("src/main/resources/assets/myriad/textures/particle/vfx/keheng_hd_"+name+".png").toFile());
    }
    public static void main(String[] args)throws Exception{
        draw("ring",256,DrawKeheng::dial);draw("arc",256,DrawKeheng::crescents);
        draw("stream",256,DrawKeheng::stream);draw("veil",256,DrawKeheng::veil);
        draw("impact",256,DrawKeheng::flash);draw("shield",256,DrawKeheng::guard);
        draw("spark",64,()->{jewel(0,0,8,31,GOLD);jewel(0,0,25,5,ICE);jewel(0,0,5,21,WHITE);});
        draw("motes",64,()->{
            Random rng=new Random(317);
            for(int i=0;i<15;i++){
                double a=i*2.4,r=10+rng.nextInt(17);
                jewel((int)(cos(a)*r),(int)(sin(a)*r),1+i%3,2+i%5,i%2==0?GOLD:ICE);
            }
        });
    }
}
