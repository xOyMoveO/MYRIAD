package com.myriad.character.skills.huzuo;

import java.util.List;

/** All windows in server ticks. Body 0 is Hu Zuo, body 1 is Hu Wei. */
public final class TwinRules {
    private TwinRules() {}
    public static final int HOLD_TICKS = 6;
    public static final int TAP = 10, DISMISS = 11, STOP = 12;

    /** Clockwise from twelve o'clock. A neutral release never issues a partner order. */
    public static int wheelKey(int sector) {
        return switch (sector) {
            case 0 -> 6; // follow
            case 1 -> 8; // go to the aimed point
            case 2 -> 9; // retreat
            case 3 -> STOP;
            case 4 -> 7; // stay
            default -> DISMISS;
        };
    }

    public static final int SOLO=300, FATIGUE=600;
    public static final int TRICK_SHIELD_TICKS=60, ROPE_WINDOW_TICKS=70, MARK_TICKS=100;
    public static final double ROPE_STOP_DISTANCE=4.0, WEI_Q_DASH_RANGE=6.0;
    // Basic darts step directly. Q goes through the shared hero projectile multipliers.
    public static final double DART_RANGE=6, DART_SPEED=1.25, DART_PADDING=.34, BLADE_RANGE=3.3;
    public static final double ROPE_SPEED=1.8, ROPE_PADDING=.36;
    public static final int WEI_ATTACK_BONUS=6, WEI_DEFENSE_BONUS=2;
    public static final double PURCHASE_HP=.68;
    public static final double PAPER_RADIUS=3, PAPER_SLOW=.35, PAPER_AD=.55;
    public static final int PAPER_SLOW_TICKS=30, LINE_TICKS=60;
    public static final double LINE_WIDTH=.8, MASK_RADIUS=3.5, MASK_AD=.50;
    public static final double STAGE_RADIUS=4, STAGE_SLOW=.40;
    public static final int STAGE_TICKS=20, OPENING_BEAT=10;
    public static double paperHit(int rank,double ad) { return 30+12*rank+PAPER_AD*ad; }
    public static double maskHit(int rank,double ad) { return 25+10*rank+MASK_AD*ad; }
    public static int snare(int rank) { return 11+rank; }
    public static int silence(int rank) { return 10+2*rank; }
    public static int stun(int rank) { return 12+4*rank; }
    public static int stageRoot(int rank) { return 16+4*rank; }
    public record Switch(int ticks,int cooldown,boolean close,boolean lockUltimate) {}
    public static Switch tier(double distance, int trick, boolean injured) {
        double fast=10+(injured && trick>0 ? 1+trick : 0);
        if (distance<=fast) return new Switch(3,40,true,false);
        if (distance<=25) return new Switch(5,80,true,false);
        if (distance<=40) return new Switch(10,100,false,false);
        return new Switch(30,160,false,true);
    }
    public static int cost(int index,boolean wei) {
        return switch(index) {
            case 2 -> wei?40:35;
            case 3 -> wei?55:50;
            case 4 -> 40;
            case 5 -> 45;
            case 6,7 -> 90;
            default -> 0;
        };
    }
    public static int weiCooldown(int index,int rank) {
        return switch(index) {
            case 2 -> 200-20*rank;
            case 3 -> 390-30*rank;
            case 4 -> rank<=5?280-20*rank:230-10*rank;
            case 5 -> 340-20*rank;
            default -> throw new IllegalArgumentException();
        };
    }
    public static double duet(int rank) { return .02+.03*rank; }
    public static double speed(int rank) { return .07+.03*rank; }
    public static double trickShield(int rank) { return .08+.02*rank; }
    public static double relay(int level,double bonus) { return 20+3*level+.65*bonus; }
    public static double q(boolean wei,int rank,double ad) { return (wei?20+.80*ad:10+.65*ad)+15*rank; }
    public static double ultimate(int rank,double bonus) { return 80+80*rank+1.5*bonus; }
    public static double hunt(int rank,double bonus) { return 20+40*rank+.60*bonus; }
    public static double first(int rank) { return .3+.05*rank; }
    public static double roll(int rank) { return .15+.05*rank; }
    public static int actors(int rank) { return 2+2*rank; }
    public static int radius(int rank) { return 8+2*rank; }
    public static int swaps(int rank) { return rank==3?2:1; }
    public static List<Double> blades() { return List.of(.95,.95,1.25); }
    public static List<Double> dart() { return List.of(.8,.8,.65,.45); }
    public enum Rescue {
        NONE(0), KILL(.35), MASK(.45), HOME(.60);
        public final double health;
        Rescue(double health) { this.health=health; }
    }
    public static Rescue rescue(boolean home, int channel, boolean kill) {
        return home?Rescue.HOME:channel>=40?Rescue.MASK:kill?Rescue.KILL:Rescue.NONE;
    }
}
