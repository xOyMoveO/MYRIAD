package com.myriad.character.skills.fenjue.vfx;

/** 64-square native pixel art on a 256x128 4x2 atlas. */
public final class CrispFlameSlashFrames {
    public static final int CELL=64,WIDTH=256,HEIGHT=128;
    // Shared occupied bounds across all phases are Y=23..51. Never recenter individual animation frames.
    public static final double PIVOT_V=37.0/64;
    private CrispFlameSlashFrames(){}
    public static FlameFlipbook.Cell cell(int frame){
        int f=Math.clamp(frame,0,7),x=f%4,y=f/4;
        return new FlameFlipbook.Cell(f,(x*CELL+.5f)/WIDTH,((x+1)*CELL-.5f)/WIDTH,
            (y*CELL+.5f)/HEIGHT,((y+1)*CELL-.5f)/HEIGHT);
    }
}
