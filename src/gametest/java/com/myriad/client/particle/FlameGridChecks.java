package com.myriad.client.particle;

import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.skills.fenjue.vfx.FlameGroundFlipbook;
import com.myriad.client.ClientAssertions;
import java.util.ArrayList;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.ability.AbilityVfxMaterials.*;

public final class FlameGridChecks {
    private FlameGridChecks() {}

    public static void verify(ClientAssertions h) {
        for (int material : new int[]{FENJUE_FLOW_RING,FENJUE_FLOW_FIELD}) {
            for (boolean low : new boolean[]{true,false}) for (int frame=0; frame<8; frame++) {
                var tiles = new ArrayList<Quad>();
                FlameGroundFlipbook.add(tiles,Vec3.ZERO,1,frame*2,1,material,low,192);
                int n=low?4:8;
                boolean valid=tiles.size()==n*n;
                for (int i=0; i<tiles.size(); i++) {
                    for (int row=0;row<=1;row++) for(int col=0;col<=1;col++) {
                        int packed=AbilityMeshState.groundLight(tiles.get(i),0xD00090,col,row);
                        int u=(packed>>8)&127, v=packed>>>24;
                        valid &= (packed&0xFF00FF)==0xD00090
                                && u==1+(i/n+col)*32/n+(material==FENJUE_FLOW_RING?64:0)
                                && v==1+(n-1-i%n+row)*32/n;
                    }
                }
                h.assertTrue(valid,"Continuous ground coordinates across atlas cells, independent of light and LOD");
            }
        }
    }
}
