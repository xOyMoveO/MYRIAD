import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.function.BiConsumer;
import javax.imageio.ImageIO;

/** Run from the project root with java tools/vfx/textures/OperaLayers.java. Straight-alpha pixel art. */
public final class OperaLayers {
    private static final Color GOLD = new Color(0xffc566), EDGE = new Color(0xfff8d9);
    private static final Color BLACK = new Color(0x251527), SHADOW = new Color(0x8b2333);

    private static void shape(Graphics2D g, Color c, int... xy) {
        var polygon = new Polygon();
        for (int i = 0; i < xy.length; i += 2) polygon.addPoint(xy[i], xy[i+1]);
        g.setColor(c);
        g.fillPolygon(polygon);
    }

    private static void mask(Graphics2D g, boolean weeping) {
        Color enamel = new Color(weeping ? 0x10b5b3 : 0xe8362b);
        Color shade = weeping ? new Color(0x09365b) : SHADOW;
        for (int mirror : new int[]{1, -1}) {
            var old = g.getTransform();
            g.translate(64, 64);
            g.scale(mirror, 1);
            shape(g, GOLD, -1,-41, 19,-45, 49,-55, 42,-25, 46,-9, 37,23, 10,50, -1,54);
            shape(g, BLACK, -1,-39, 20,-42, 46,-51, 39,-23, 43,-8, 35,22, 9,47, -1,50);
            shape(g, shade, -1,-36, 41,-46, 33,-18, 39,-8, 31,20, 8,44, -1,45);
            shape(g, enamel, 0,-34, 41,-46, 24,-14, 36,0, 26,22, 6,41, 0,43);
            shape(g, EDGE, 0,-29, 9,-18, 5,-3, 11,12, 28,6, 18,28, 0,42);
            shape(g, BLACK, 2,-6, 10,-20, 39,-31, 28,-14, 37,-11, 22,5, 13,7);
            shape(g, GOLD, 4,-9, 12,-22, 36,-29, 14,-17);
            if (weeping) {
                shape(g, EDGE, 7,-5, 14,-10, 29,-3, 18,-3);
                shape(g, GOLD, 27,3, 32,12, 26,17, 23,12);
                shape(g, BLACK, -1,21, 8,22, 16,30, 6,27, -1,27);
            } else {
                shape(g, EDGE, 8,-4, 23,-12, 31,-11, 20,-8);
                shape(g, BLACK, -1,25, 10,23, 19,16, 11,28, -1,33);
            }
            shape(g, GOLD, 0,-37, 5,-29, 0,-21);
            shape(g, shade, 0,6, 6,16, 0,14);
            g.setTransform(old);
        }
    }

    private static void silk(Graphics2D g, int frame) {
        // Uncoloured woven warp, pointed folds and a travelling selvedge. Tint in the mesh.
        for (int lane = -3; lane <= 3; lane++) {
            for (int x = 3; x < 125; x++) {
                double t = (x-3)/122., envelope = Math.sin(Math.PI*t);
                double wave = Math.sin(10*t + frame*Math.PI/2 + .55*lane);
                int y = 64 + (int)((lane*10 + wave*11)*envelope);
                int w = (int)((lane == 0 ? 13 : 4)*envelope);
                if (w < 1 || (Math.abs(lane)>1 && (x+lane*7)%23 < 4)) continue;
                g.setColor(new Color(255, 244, 228, lane==0 ? 232 : 135));
                g.fillRect(x,y-w,1,2*w);
                g.setColor(new Color(255,255,253,245));
                g.fillRect(x,y-w,1,2);
            }
        }
        int x = 19 + frame*27;
        shape(g, Color.WHITE, x-11,64, x,54, x+10,64, x,74);
    }

    private static void stage(Graphics2D g, int frame) {
        g.translate(64, 64);
        for (int i=0; i<24; i++) {
            g.rotate(Math.PI/12);
            boolean lit = i%4 == frame;
            shape(g, lit ? EDGE : GOLD, -7,-57, 0,-60, 7,-57, 0,-58);
            shape(g, lit ? GOLD : new Color(0xdf9e65), -6,-54, 0,-52, 6,-54, 0,-49);
            if (i%3 == 0) {
                shape(g, GOLD, 0,-59, 6,-49, 0,-33, -6,-49);
                shape(g, SHADOW, 0,-56, 4,-49, 0,-38, -4,-49);
                shape(g, EDGE, 0,-53, 2,-49, 0,-44, -2,-49);
            } else {
                shape(g, new Color(255,187,116,170), -6,-47, 0,-43, 7,-48, 0,-40);
            }
        }
    }

    private static void confetti(Graphics2D g, int frame) {
        g.translate(64,64);
        for (int i=0; i<15; i++) {
            g.rotate(2.39996);
            int r = 10 + i%3*7 + frame*8;
            int w = 2 + (i+frame)%4;
            shape(g, new Color(255,235,204,225), -w,-r, 1,-r-11, w,-r-5, -2,-r+3);
            shape(g, Color.WHITE, -w,-r, 1,-r-11, 0,-r-5);
        }
    }

    private static void strip(String name, BiConsumer<Graphics2D,Integer> draw) throws Exception {
        var sheet = new BufferedImage(512,128,BufferedImage.TYPE_INT_ARGB);
        for (int f=0; f<4; f++) {
            var g = sheet.createGraphics();
            g.setTransform(AffineTransform.getTranslateInstance(f*128, 0));
            draw.accept(g,f);
            g.dispose();
        }
        var path = Path.of("src/main/resources/assets/myriad/textures/particle/vfx/opera_"+name+".png");
        Files.createDirectories(path.getParent());
        ImageIO.write(sheet,"png",path.toFile());
    }
    public static void main(String[] args) throws Exception {
        strip("brocade",OperaLayers::silk);
        strip("stage",OperaLayers::stage);
        strip("folds",OperaLayers::confetti);
        strip("faces",(g,f)->{
            boolean wei = f%2==1;
            if (f>=2) {
                g.translate(64,64);
                g.rotate(wei ? -.13 : .13);
                g.scale(.88,.88);
                g.translate(-64,-64);
            }
            mask(g,wei);
        });
    }
}
