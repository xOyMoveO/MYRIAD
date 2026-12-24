import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.nio.file.Path;
import static java.lang.Math.*;

/** Analytic straight-alpha materials. Four horizontal phases keep the same footprint. */
public class DrawCombatMaterials {
    static final Path OUT = Path.of("src/main/resources/assets/myriad/textures/particle/vfx");
    static double band(double distance, double width) {
        return max(0, 1 - abs(distance) / width);
    }
    static int shade(int dark, int light, double value, double opacity) {
        int pixel = (int)round(255 * clamp(opacity, 0, 1)) << 24;
        if (pixel == 0) return 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            int a = dark >> shift & 255, b = light >> shift & 255;
            pixel |= (int)round(a + (b - a) * clamp(value, 0, 1)) << shift;
        }
        return pixel;
    }

    static int sample(String name, double x, double y, double phase, int base, int highlight) {
        double r = hypot(x,y), a = atan2(y,x), t = phase * PI / 2;
        double edge = band(r-.87,.035), line = band(r-.94,.012);
        double glow = band(r-.85,.115), detail;
        switch (name) {
            case "mesh_glint" -> {
                double rays = pow(abs(cos(2*a)), 20) * pow(max(0,1-r),2);
                double core = exp(-r*r*28);
                return shade(0xB0EFFF,0xFFFFFF,core*2,core*1.4+rays*1.6+.23*exp(-r*r*5));
            }
            case "rivet_arc" -> {
                double discharge = pow(abs(cos(3*a)),16)*band(r,1);
                return shade(base,highlight,1-r,discharge+exp(-18*r*r)+band(r-.38,.04)*.6);
            }
            case "rivet_steel" -> {
                double bevel = max(abs(x),abs(y));
                double brush = .07*cos(71*y+sin(12*x))+.05*sin(49*y);
                return shade(0x86929D,0xFFFFFF,.63+brush+.35*band(bevel-.84,.06)-.45*pow(bevel,9),1);
            }
            case "rivet_flux" -> {
                double lane = y-.22*sin(4*x);
                double arc = band(sin(16*lane),.45)*band(lane,.9);
                return shade(base, highlight, arc, (.14+arc)*band(x,1)*band(y,1));
            }
            case "rivet_guard" -> {
                double h = max(abs(x),abs(y)*.866+abs(x)*.5);
                double grid = min(abs(sin(16*x)),abs(sin(14*y+8*x)));
                return shade(base,highlight,band(h-.8,.06),band(h-.8,.04)+band(h-.89,.012)+
                        (h<.8?.1+.32*band(grid,.14):0));
            }
            case "rivet_coil" -> {
                detail = band(r-.68,.09)*(cos(12*a)>.04?1:0)+band(r-.79,.13)*band(sin(24*a),.18);
                edge *= cos(4*a)>.91?0:1;
            }
            case "sword_compass" -> {
                double u = abs(IEEEremainder(a, PI/4));
                detail = band(u,.065)*band(r-.64,.32)+band(r-.61,.018);
            }
            case "wind_compass", "wind_hd_ring" -> {
                double whirl = sin(3*a+t+7*r);
                detail = band(whirl,.28)*band(r-.72,.22);
                edge *= .6+.4*sin(6*a+t);
            }
            case "frost_hd_rim" -> {
                double shard = pow(abs(cos(6*a)),12);
                detail = band(r-.81+.22*shard,.04)+shard*band(r-.8,.16);
            }
            case "herb_hd_rim" -> {
                double leaf = sin(8*a+t);
                detail = band(r-.75+.08*leaf,.026)+band(r-.75-.08*leaf,.023);
            }
            case "ink_hd_stamp" -> {
                double square = max(abs(x),abs(y));
                double ink = band(square-.65,.082)+band(square-.52,.02)+band(r-.34,.055);
                return shade(base,highlight,band(square-.68,.055)+.85*band(r-.34,.055)+.75*band(sin(4*a+t/2),.3),
                        ink+.85*band(sin(4*a+t/2),.3)*band(r-.4,.4));
            }
            case "war_hd_rim" -> {
                double tooth = abs(IEEEremainder(10*a+t,2*PI))/PI;
                detail = band(r-.69-.2*tooth,.048);
            }
            case "spirit_hd_rim" -> detail = band(r-.73-.06*cos(5*a+t),.024)+
                    band(hypot(r-.73,IEEEremainder(a-t/5,2*PI/5))-.07,.024);
            case "cendu_rim" -> detail = band(sin(36*a),.23)*band(r-.8,.13)+
                    band(r-.74-.035*sin(9*a+t),.022);
            default -> throw new IllegalArgumentException(name);
        }
        double flare = pow(.5+.5*cos(4*a-t),5);
        return shade(base,highlight,.3*glow+.7*detail+.55*edge+flare*.5+line,
                edge+.62*line+.23*glow+.9*detail+flare*glow*.3);
    }
    static void draw(String name,int size,int frames,int base,int light) throws Exception {
        var im = new BufferedImage(size*frames,size,BufferedImage.TYPE_INT_ARGB);
        for(int i=0;i<frames;i++) for(int y=0;y<size;y++) for(int x=0;x<size;x++)
            im.setRGB(i*size+x,y,sample(name,(2*x+1.)/size-1,(2*y+1.)/size-1,i,base,light));
        ImageIO.write(im,"png",OUT.resolve(name+".png").toFile());
    }
    public static void main(String[] args) throws Exception {
        for(String name : new String[]{"mesh_glint","rivet_arc","rivet_steel","rivet_flux","rivet_coil","rivet_guard"})
            draw(name,128,1,0x7CA2B5,0xFFFFFF);
        draw("wind_compass",256,1,0x128C79,0xDEFFF9);
        draw("sword_compass",256,1,0x248AAC,0xFFFFDE);
        draw("wind_hd_ring",128,4,0x17645B,0xEEFFF8);
        draw("ink_hd_stamp",128,4,0x22252B,0xE9D5AC);
        draw("frost_hd_rim",128,4,0x113C77,0xB9FAFF);
        draw("herb_hd_rim",128,4,0x246441,0xFFE986);
        draw("war_hd_rim",384,4,0xA4232B,0xFFDB77);
        draw("spirit_hd_rim",128,4,0x437D7D,0xFFF2D5);
        draw("cendu_rim",256,4,0x122A36,0x8CEEE6);
    }
}
