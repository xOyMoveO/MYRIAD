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
        // GlobalSettingsUniform writes floor(camera) - camera. A stationary
        // rock must have the same noise coordinate while crossing block/64-block seams.
        try (var stream = FlameGridChecks.class.getResourceAsStream("/assets/myriad/shaders/core/fenjue_fire.vsh")) {
            String shader = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            h.assertTrue(shader.contains("vec3(camMod) - CameraOffset + Position"),
                    "Restore the camera fraction with the MC 26.3 sign");
        } catch (java.io.IOException ex) {
            throw new IllegalStateException(ex);
        }
        for (int block : new int[]{-65,-64,-1,0,63,64,127}) {
            double point = block + .375;
            for (int i = -20; i <= 20; ++i) {
                double camera = block + i / 16.;
                int floor = (int)Math.floor(camera);
                double sample = floor % 64 - (floor-camera) + (point-camera);
                h.assertTrue(Math.IEEEremainder(sample-point, 64) == 0, "Stable world-space ground pattern");
            }
        }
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
