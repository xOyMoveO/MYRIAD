import java.awt.image.BufferedImage;
import java.nio.file.*;
import javax.imageio.ImageIO;
import static java.lang.Math.*;

/** Run from repository root with java tools/vfx/textures/FenjuePixels.java. No input images. */
public final class FenjuePixels {
    private static final Path DEST = Path.of("src/main/resources/assets/myriad/textures/particle/vfx");
    private static final String[] NAMES = {"hd_fire","pixel_flame","pixel_stream","pixel_slash",
            "crisp_slash","pixel_embers","hit","pixel_burst","pixel_ring","ground_ring","ground_field"};
    // Clear, burnt clay, copper, vermilion, orange, gold, lemon, ivory.
    private static final int[] INK = {0,0xff852715,0xffbe3611,0xffea4e0b,0xffff790a,
            0xffffa513,0xffffcf38,0xffffed78,0xfffff7c1};
    private static double rand(int x,int y) {
        int n=x*374761393+y*668265263;
        n=(n^(n>>>13))*1274126177;
        return ((n^(n>>>16))&65535)/65536.0;
    }
    private static int tone(double v) {return Math.clamp((int)floor(v),1,8);}

    // Wind individual fingers upwards, with independent roots, rising pockets and detached coals.
    private static int flame(int x,int y,int f,boolean small) {
        double phase=f*PI/4;
        int level=28-y, best=0;
        for(int k=-2;k<=2;k++){
            double wave=phase+2.45*k+(small?1.2:0);
            double height=21-abs(k)*3.8+3.5*sin(wave)+1.5*cos(2*wave);
            double t=level/height;
            if(t>1 || level<0 || (small && abs(k)==2)) continue;
            double spine=15.5+4*k+(1+t)*sin(level*.45-wave)+1.35*t*sin(phase+k);
            double width=(3.8-.58*abs(k))*(1-t)+.54+.52*sin(level*.91-wave);
            double d=abs(x-spine);
            if(d>width) continue;
            double heat=7.9-3.6*t-2.6*d/width-.45*abs(k)+.64*sin(level*.79-wave);
            best=max(best,tone(heat));
        }
        if(best!=0){
            if (level==0 && abs(x-15.5)>6 && sin(phase+.71*x)>.32) return 0;
            double notch=sin(.83*x+.37*level-phase)+sin(.78*level-phase*2+x*.25);
            if(notch>1.39 && level>2 && best<6) return 0;
            if(notch< -1.45) best=min(8,best+1);
        }
        for(int k=0;k<6;k++){
            int step=(f+3*k)%8;
            int ax=5+(int)(rand(k,10)*21)+(int)round(sin(phase+k));
            int ay=19-2*step-(k%3);
            if(x==ax && (y==ay || (step<4 && y==ay+1))) best=max(best,6-step/2);
        }
        return best;
    }

    private static int ribbon(int x,int y,int f,boolean slash){
        double t=(x-3)/25.0, phase=f*PI/4;
        double axis=slash?11+pow(t-.52,2)*27:16+1.55*sin(t*7-phase);
        double crest=sin(PI*t);
        double width=crest*(slash?2.1:3.1);
        double offset=y-axis;
        if(abs(offset)<width+.38) return tone(8.75-4*abs(offset)/(width+.38)-1.5*(1-crest));
        for(int k:new int[]{-1,1}){
            double eddy=sin(t*13-phase+k)+.45*cos(t*31-2*phase);
            if(abs(offset-k*(width+1.8+1.3*eddy))<.92*crest && eddy>-.5) return tone(3.5+eddy);
        }
        return 0;
    }

    private static int arc(int x,int y,int f) {
        if(y<23 || y>=51) return 0;
        // Round the first stair inward so the full pixel clears the floor on both diagonals.
        if(y==23 || y==50) return x==32?6:0;
        if((y==24 || y==49) && x>=39) return 0;
        double t=(y-22.5)/28.0,phase=f*PI/4;
        double front=32.5+14.5*sqrt(4*t*(1-t));
        double width=sin(PI*t)*(4.4+1.7*cos(t*24-phase)+1.1*sin(phase+t*7));
        double trail=front-(x+.5);
        if(trail<-.5) return 0;
        if(trail<.75) return 8;
        if(trail<width+1) return tone(7.3-4.8*trail/(width+1)+.6*sin(t*39-phase));
        double curl=sin(t*21-phase)+.48*sin(t*46-2*phase);
        if(curl>-.25 && abs(trail-width-3.4-curl)<1.22) return tone(3.4+curl);
        return 0;
    }

    private static int embers(int x,int y,int f) {
        for(int i=0;i<17;i++){
            int step=(f+i*3)%8;
            int dx=x-5-(int)(rand(i,44)*21)-(int)round(1.6*sin(step*.6+i));
            int dy=y-26+(int)(rand(i,7)*5)+2*step;
            if(dx==0 && dy==0) return 7-step/2;
            if(step<5 && (dy==1 && dx==0 || i%4==0 && dy==0 && dx==1)) return 4;
        }
        return 0;
    }

    private static int impact(int x,int y,int f,boolean burst) {
        double dx=x-15.5,dy=y-15.5;
        double r=hypot(dx,dy),theta=atan2(dy,dx);
        int heat=0;
        double core=(burst?7:5)*sin(PI*(f+1)/8);
        if(r<core*(.83+.22*sin(theta*5+f))) heat=tone(9.7-5*r/core);
        int rays=burst?13:9;
        for(int i=0;i<rays;i++){
            double a=i*2*PI/rays+rand(i,11)*.33;
            double radial=dx*cos(a)+dy*sin(a);
            double cross=abs(dx*sin(a)-dy*cos(a));
            double tip=(.68+.32*rand(i,70))*min(12.2,4+f*2.1);
            double tail=max(0,tip-(burst?10:8)*(1-f/8.0));
            if(radial<tail || radial>tip) continue;
            double along=(radial-tail)/(tip-tail);
            if(cross<.51+(1-along)*(1-f/8.0)*(burst?2.3:1.2))
                heat=max(heat,tone(8.4-3.2*along-f*.55));
        }
        return heat;
    }

    private static int ground(int x,int y,int f,boolean ring) {
        // Stationary faults with heat travelling through them. Cell locations never change.
        double phase=PI*f/4;
        double dx=x-31.5,dy=y-31.5,r=hypot(dx,dy);
        if(r>28) return 0;
        double a=atan2(dy,dx);
        double pulse=sin(a*7-phase+.23*r)+.45*sin(3*a+phase*2);
        if(ring){
            double edge=26.2+sin(9*a)+.6*sin(17*a);
            double gap=edge-r;
            if(gap>=-.8 && gap<2.6+1.5*pulse) return tone(6.2-abs(gap)+1.6*pulse);
            if(abs(gap-5.2)<.95 && pulse>-.48) return tone(4.1+2*pulse);
            return 0;
        }
        double first=1000,second=1000;
        int gx=x/9,gy=y/9;
        for(int i=gx-1;i<=gx+1;i++) for(int j=gy-1;j<=gy+1;j++){
            double d=hypot(x-9*i-1-7*rand(i,j),y-9*j-1-7*rand(j,i+55));
            if(d<first){second=first;first=d;} else second=min(second,d);
        }
        double gap=second-first;
        return gap<1.72+.30*pulse?tone(6.3-2.2*gap+1.4*pulse):0;
    }

    private static int pixel(String name,int x,int y,int frame) {
        return switch(name) {
            case "hd_fire" -> flame(x,y,frame,false);
            case "pixel_flame" -> flame(x,y,frame,true);
            case "pixel_stream" -> ribbon(x,y,frame,false);
            case "pixel_slash" -> ribbon(x,y,frame,true);
            case "crisp_slash" -> arc(x,y,frame);
            case "pixel_embers" -> embers(x,y,frame);
            case "hit","pixel_burst" -> impact(x,y,frame,name.equals("pixel_burst"));
            case "ground_ring","ground_field" -> ground(x,y,frame,name.equals("ground_ring"));
            case "pixel_ring" -> {
                double a=atan2(y-15.5,x-15.5),pulse=sin(a*6-frame*PI/4);
                double gap=8.1+.6*sin(4*a)-hypot(x-15.5,y-15.5);
                yield gap>=-.55 && gap<=1.5+pulse ? tone(6.4-1.6*gap+1.4*pulse) : 0;
            }
            default -> throw new IllegalArgumentException(name);
        };
    }

    public static void main(String[] args) throws Exception {
        var review=new BufferedImage(8*96,NAMES.length*96,BufferedImage.TYPE_INT_RGB);
        for(int row=0;row<NAMES.length;row++){
            String name=NAMES[row];
            int grid=name.startsWith("ground")||name.equals("crisp_slash")?64:32;
            int size=grid*8;
            var atlas=new BufferedImage(size*4,size*2,BufferedImage.TYPE_INT_ARGB);
            for(int f=0;f<8;f++){
                for(int y=0;y<grid;y++) for(int x=0;x<grid;x++){
                    int margin=grid==32?3:4;
                    if(x<margin||y<margin||x>=grid-margin||y>=grid-margin) continue;
                    int ink=INK[pixel(name,x,y,f)];
                    for(int dy=0;dy<8;dy++) for(int dx=0;dx<8;dx++)
                        atlas.setRGB(f%4*size+x*8+dx,f/4*size+y*8+dy,ink);
                }
                for(int y=0;y<96;y++)for(int x=0;x<96;x++){
                    int ink=atlas.getRGB(f%4*size+x*size/96,f/4*size+y*size/96);
                    review.setRGB(f*96+x,row*96+y,ink==0?((row+f)%2==0?0x22272d:0x30383e):ink);
                }
            }
            ImageIO.write(atlas,"png",DEST.resolve("fenjue_"+name+".png").toFile());
        }
        Files.createDirectories(Path.of("build"));
        ImageIO.write(review,"png",Path.of("build/fenjue-pixels.png").toFile());
    }
}
