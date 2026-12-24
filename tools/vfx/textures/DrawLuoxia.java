import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/** Native pixel strips. Local coordinates run from -128 to 128, arrows travel right. */
class DrawLuoxia {
    static final int PLUM=0x803965, ROSE=0xe44763, RED=0xff6950, GOLD=0xffb439, SUN=0xffe581, HOT=0xfff8d6;
    static Graphics2D g;
    static void poly(int color,int alpha,double... xy) {
        Path2D.Double path=new Path2D.Double();
        path.moveTo(xy[0],xy[1]);
        for(int i=2;i<xy.length;i+=2) path.lineTo(xy[i],xy[i+1]);
        g.setColor(new Color(color | alpha<<24,true));
        g.fill(path);
    }
    static void gem(double x,double y,double w,double h,int color) {
        poly(color,255,x-w,y,x,y-h,x+w,y,x,y+h);
    }
    static void feather(double x,double y,double angle,double length,double width) {
        var save=g.getTransform();
        g.translate(x,y);
        g.rotate(angle);
        g.scale(length/100,width/20);
        poly(PLUM,200,0,0,31,-16,61,-19,52,-12,100,-23,77,1,57,9,62,3,25,10);
        poly(ROSE,255,0,0,32,-14,57,-18,44,-9,98,-22,64,-2,28,7);
        poly(RED,255,8,0,35,-10,47,-11,37,-5,78,-15,60,-4,25,5);
        poly(GOLD,255,0,0,33,0,94,-20,72,-7,49,1,55,-4,24,6);
        poly(HOT,255,0,0,46,-4,99,-23,56,-5,27,2);
        gem(80,0,9,2,SUN);
        g.setTransform(save);
    }
    static void arc(double r,double width,double start,double span,int color) {
        var save=g.getTransform();
        g.rotate(start);
        for(int j=0;j<48;j++){
            double a=span*j/48,b=span*(j+1.4)/48;
            double s=r-width*Math.sin(Math.PI*(j+.5)/48);
            poly(color,255,r*Math.cos(a),r*Math.sin(a),r*Math.cos(b),r*Math.sin(b),
                    s*Math.cos(b),s*Math.sin(b),s*Math.cos(a),s*Math.sin(a));
        }
        g.setTransform(save);
    }
    static void seal(int k,boolean fan) {
        int count=fan?3:4;
        for(int i=0;i<count;i++){
            double a=2*Math.PI/count;
            g.rotate(a);
            arc(98,7,.1+k*.08,a*.82,ROSE);
            arc(93,3,.14+k*.08,a*.64,SUN);
            arc(69,4,-k*.09,a*.51,GOLD);
            feather(109-k*2,0,2.74,fan?69:54,fan?21:16);
            gem(79,27,6,4,HOT);
            gem(51,0,9,4,GOLD);
        }
    }
    static void burst(int k,boolean fan,boolean lance,boolean graze) {
        int n=graze?5:fan?7:lance?8:6;
        for(int i=0;i<n;i++){
            g.rotate(2*Math.PI/n);
            double r=3+k*19+(i*13%9),len=107-r-(i*17%33);
            if(graze) {
                gem(r+20,0,len*.31,6,0xb87568);
                gem(r+28,4,9,2,0xffbd72);
                continue;
            }
            if(fan) feather(r,0,.22+k*.05,len,19-k*2);
            else {
                poly(ROSE,211,r,-2,r+len*.32,-14,r+len,-5,r+len*.35,9);
                poly(GOLD,255,r,0,r+len*.29,-8,r+len,0,r+len*.38,5);
                gem(r+len*.44,0,len*.48,4,HOT);
            }
            gem(r+42,20,8,3,GOLD);
            gem(r+30,27,3,3,RED);
            if(lance) arc(58+k*16,7-k,.04,.63,SUN);
        }
        if(!graze && k<2) {
            gem(0,0,65,16,SUN);
            gem(0,0,14,83,HOT);
            gem(0,0,44,9,HOT);
        }
    }
    static void stream(int k,boolean fan,boolean lance,boolean warning) {
        int h=warning?4:lance?12:fan?7:15;
        for(int sign:new int[]{1,-1}) {
            var save=g.getTransform();
            g.scale(1,sign);
            double y=h*(1.4+k*.22),x=-105+18*k;
            poly(PLUM,185,-126,0,10,-h,85,-h*.7,126,0);
            poly(ROSE,255,-118,0,58,-h*.8,126,0);
            poly(GOLD,255,-123,0,70,-h*.41,127,0);
            poly(HOT,255,-82,0,81,-h*.22,127,0);
            if(warning) {
                for(int i=-120;i<100;i+=60)
                    poly(SUN,255,i+6*k,-16,i+23+6*k,-4,i+12+6*k,-5);
            } else {
                poly(RED,230,x,-y,55,-h*.7,109,-h*.3,20,-h*.76);
                gem(x+18,-y-3,13,2,SUN);
                if(fan) feather(x+27,-13,.15,84,9);
                if(lance) poly(SUN,255,x,-20,52,-12,87,-16,103,-15,57,-9);
            }
            g.setTransform(save);
        }
    }
    static void release(int k,boolean fan) {
        for(int sign:new int[]{1,-1}){
            var save=g.getTransform();
            g.scale(1,sign);
            for(int i=0;i<(fan?3:2);i++)
                feather(-119+15*k,i*7,(fan?.19:.10)+i*.19+k*.065,224-i*32-k*14,28-i*5);
            g.setTransform(save);
        }
        gem(0,0,123,8,SUN);
        gem(18,0,104,4,HOT);
    }
    public static void main(String[] args) throws Exception {
        String[] names={"luoxia_wake","luoxia_impact","volley_charge","volley_crown","volley_trail","volley_hit",
                "lance_charge","lance_release","lance_trail","lance_hit","lance_graze","lance_warning"};
        for(String name:names){
            boolean fan=name.startsWith("volley"), lance=name.startsWith("lance"), warning=name.endsWith("warning");
            int w=fan||lance?256:128,h=name.endsWith("trail")||warning?64:w;
            var img=new BufferedImage(w*4,h,BufferedImage.TYPE_INT_ARGB);
            for(int k=0;k<4;k++){
                g=img.createGraphics();
                g.clipRect(k*w+1,1,w-2,h-2);
                g.translate(k*w+w/2,h/2);
                g.scale(w/256.,w/256.);
                switch(name.split("_")[1]){
                    case "wake","trail","warning" -> stream(k,fan,lance,warning);
                    case "charge" -> seal(k,fan);
                    case "release","crown" -> release(k,fan);
                    default -> burst(k,fan,lance,name.endsWith("graze"));
                }
                g.dispose();
            }
            ImageIO.write(img,"png",new File("src/main/resources/assets/myriad/textures/particle/vfx/"+name+".png"));
        }
    }
}
