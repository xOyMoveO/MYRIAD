package com.myriad.character.skills.lingyuan;

import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** Per-instance atlas sampling, not a globally animated sprite shared by every impact. */
public final class SwordFlipbook {
    public static final int COLUMNS=4, ROWS=2, FRAMES=8;
    private SwordFlipbook(){}
    public record Cell(int frame,float u0,float u1,float v0,float v1){}
    public static Cell cell(int frame){
        int f=Math.clamp(frame,0,FRAMES-1),x=f%COLUMNS,y=f/COLUMNS;
        return new Cell(f,x/(float)COLUMNS,(x+1)/(float)COLUMNS,y/(float)ROWS,(y+1)/(float)ROWS);
    }
    public static double ticksPerFrame(int material){
        return switch(material){
            case LINGYUAN_PIXEL_SLASH->2;
            case LINGYUAN_PIXEL_STREAM->1.5;
            case LINGYUAN_PIXEL_SEAL->3;
            case LINGYUAN_PIXEL_FILAMENT->2.5;
            case LINGYUAN_PIXEL_MOTES->3.5;
            default->2;
        };
    }
    // The slowest rotations use hundredths of a turn per 80 ticks.
    static double phase(long started,float age){
        return (Math.floorMod(started,8000L)+(double)age)*Math.PI/40;
    }
    public record Blend(Cell current,Cell next,double mix){}
    private static Blend interpolate(double frame,boolean loop){
        int i=(int)Math.floor(frame);
        int next=loop?(i+1)%FRAMES:Math.min(i+1,FRAMES-1);
        return new Blend(cell(i),cell(next),next==i?0:frame-i);
    }
    /** Whole-tick loop periods stay exact at large world times; age remains fractional. */
    public static Blend sample(int material,long started,float age,int phase){
        double step=ticksPerFrame(material);
        long period=Math.round(step*FRAMES);
        double local=(Math.floorMod(started,period)+Math.max(0.0,age))%period;
        return interpolate((local/step+Math.floorMod(phase,FRAMES))%FRAMES,true);
    }
    public static Cell loop(int material,long started,float age,int phase){
        return sample(material,started,age,phase).current();
    }
    public static Blend impact(double progress){
        return interpolate(Math.clamp(progress,0,1)*FRAMES,false);
    }
    public static Cell burst(double progress){
        return impact(progress).current();
    }
}
