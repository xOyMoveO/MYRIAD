package com.myriad.client.gui;

import com.myriad.client.gui.polish.PolishMotion;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** The eight seals are editable 9×9 reliefs. A title and a criterion always accompany the pictogram. */
final class HonorGlyphs {
    static final List<String> ORDER=List.of("damage","tank","heal","assist","siege","control","wealth","comeback");
    private static final int[] TINT={0xffff9b71,0xff91c6ed,0xff82eed6,0xffc4a6fc,0xffedcb86,0xffacb6ff,0xffffdf8c,0xfff5b0c8};
    private static final int[][] MATRIX={
        {7,15,30,92,120,48,104,196,128},
        {16,124,511,443,511,254,124,56,16},
        {56,56,56,511,511,511,56,56,56},
        {0,238,238,68,254,84,56,16,0},
        {341,511,254,238,254,238,198,198,455},
        {16,124,146,313,381,313,146,124,16},
        {16,124,254,455,471,455,254,124,16},
        {16,56,124,254,341,16,56,68,130}
    };
    static void draw(GuiGraphicsExtractor g,int n,int cx,int cy,int radius,long since){
        float progress=PolishMotion.BADGE.progress(since);
        float scale=(.9f+.1f*progress)*radius/12;
        g.pose().pushMatrix().translate(cx,cy).scale(scale,scale);
        g.pose().pushMatrix().rotate(.7853982f);
        g.fill(-9,-9,9,9,0xff0f2336);g.outline(-9,-9,18,18,TINT[n]);g.pose().popMatrix();
        for(int y=0;y<9;y++)for(int x=0;x<9;x++)if((MATRIX[n][y]&(1<<(8-x)))!=0)
            g.fill(x-4,y-4,x-3,y-3,y<3?0xfffff3d9:TINT[n]);
        g.pose().popMatrix();
    }
    private HonorGlyphs(){}
}
