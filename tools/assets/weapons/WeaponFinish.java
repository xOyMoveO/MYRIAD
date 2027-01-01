import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import javax.imageio.ImageIO;
import static java.lang.Math.*;

/** Bake a relief tile into the actual UV footprints. The source alpha controls cutouts and glass. */
class WeaponFinish {
    static final Path SRC = Path.of("art_source/weapon-finishes");
    static final Path OUT = Path.of("src/main/resources/assets/myriad/textures/item");

    static void inventory(BufferedImage grid, int slot, String item) throws IOException {
        int[] x = {0,313,624,944,1254}, y = {0,310,625,940,1254};
        int col = slot%4, row = slot/4;
        BufferedImage icon = new BufferedImage(64,64,BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = icon.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(grid,2,2,62,62,x[col],y[row],x[col+1],y[row+1],null);
        g.dispose();
        for(int v=0;v<64;v++) for(int u=0;u<64;u++) {
            int pixel = icon.getRGB(u,v);
            icon.setRGB(u,v,(pixel>>>24)<90 ? 0 : pixel|0xff000000);
        }
        ImageIO.write(icon,"png",OUT.resolve("inventory/"+item+".png").toFile());
    }

    // Average the relief covered by a destination texel. Point sampling a
    // 300px tile on a tiny bevel turns the engraving into isolated speckles.
    static double relief(BufferedImage sheet, int tile, int x, int y, int width, int height) {
        int left = (int)(tile%4*313.5)+6, top = (int)(tile/4*313.5)+6;
        int u0 = x*300/width, v0 = y*300/height;
        int u1 = max(u0+1, (x+1)*300/width), v1 = max(v0+1, (y+1)*300/height);
        int sum = 0;
        for (int v=v0; v<v1; v++) for (int u=u0; u<u1; u++)
            sum += sheet.getRGB(left+u,top+v)&255;
        return (sum / (double)((u1-u0)*(v1-v0))-127)/128;
    }

    static void material(BufferedImage sheet, String name, int tile, int scale, String[] faces) throws IOException {
        var base = ImageIO.read(SRC.resolve("base/"+name+".png").toFile());
        int w = base.getWidth()*scale, h = base.getHeight()*scale;
        // The historical spike stores its entire color strip in the top 16 of 64 rows.
        // Its tip and upper crystal use the full normalized V range.
        int scaleY = name.equals("hanze_ice_spike") ? scale * 4 : scale;
        var output = new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
        for(int y=0;y<h;y++) for(int x=0;x<w;x++)
            output.setRGB(x,y,base.getRGB(x/scale,y/scaleY));
        // Largest first. Small nested inlays take precedence, always sampled from the unlit base.
        for(String rect : faces) {
            String[] values = rect.split(",");
            int left=Integer.parseInt(values[0]), top=Integer.parseInt(values[1]);
            int right=Integer.parseInt(values[2]), bottom=Integer.parseInt(values[3]);
            int width=right-left, height=bottom-top;
            for(int y=top;y<bottom;y++) for(int x=left;x<right;x++) {
                int raw=base.getRGB(x/scale,y/scaleY);
                if((raw>>>24)==0) continue;
                double u=(x-left+.5)/width, v=(y-top+.5)/height;
                double relief=relief(sheet,tile,x-left,y-top,width,height);
                double rim=min(min(u,1-u)*width,min(v,1-v)*height);
                double bevel=rim<1 ? (u+v<1?.14:-.17) : 0;
                double gleam=exp(-pow((u+.19*v-.39)*12,2));
                double light=.94+.12*(.5-v)+.14*gleam+bevel+.32*relief;
                int result=raw&0xff000000;
                for(int shift=0;shift<=16;shift+=8) {
                    int c=raw>>shift&255;
                    result|=(int)clamp(round(c*light+gleam*7+relief*9),0,255)<<shift;
                }
                output.setRGB(x,y,result);
            }
        }
        ImageIO.write(output,"png",OUT.resolve(name+".png").toFile());
    }

    public static void main(String[] args) throws IOException {
        var sheet=ImageIO.read(SRC.resolve("relief.png").toFile());
        var icons=ImageIO.read(SRC.resolve("inventory.png").toFile());
        Files.createDirectories(OUT.resolve("inventory"));
        for(String line:Files.readAllLines(Path.of(args[0]))) {
            String[] fields=line.split(" ");
            int tile=Integer.parseInt(fields[1]);
            if(fields.length==2) inventory(icons,tile,fields[0]);
            else material(sheet,fields[0],tile,Integer.parseInt(fields[2]),fields[3].split(";"));
        }
    }
}
