package com.myriad.game.intro;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Local coordinates, independent of lobby structure, arena layout and vanilla spawn. */
final class Island {
    static final int Y = 128, FLAG = 24, FRONT = 34, TOWER = 53, CORE = 70;
    static Vec3 at(double x,double z) { return new Vec3(.5+x,Y,.5+z); }

    static void build(ServerLevel level) {
        for (int z=-6; z<=78; z++) {
            int radius = width(z);
            for (int x=-radius; x<=radius; x++) {
                int d=Math.abs(x);
                Block stone = d==radius ? Blocks.PRISMARINE_BRICKS : d==radius-1 ? Blocks.DARK_PRISMARINE
                        : d==2 && z%3==0 ? Blocks.SEA_LANTERN : z==FLAG || z==TOWER-16 ? Blocks.GOLD_BLOCK
                        : d==0 && z%4==0 ? Blocks.CHISELED_QUARTZ_BLOCK : Blocks.SMOOTH_QUARTZ;
                level.setBlock(new BlockPos(x,Y-1,z),stone.defaultBlockState(),2);
            }
            if (z%12==0) for (int sign : new int[]{-1,1}) {
                for(int h=0;h<4;h++) level.setBlock(new BlockPos(sign*radius,Y+h,z),
                        (h==3 ? Blocks.SEA_LANTERN : Blocks.QUARTZ_PILLAR).defaultBlockState(),2);
            }
        }
        for(int h=0; h<3; h++) level.setBlockAndUpdate(new BlockPos(2,Y+h,FLAG),
                (h==2 ? Blocks.PRISMARINE_BRICKS : Blocks.END_ROD).defaultBlockState());
        for (int z=0; z<=CORE; z++) {
            var foot = new BlockPos(0,Y,z);
            if (!level.getBlockState(foot.below()).isSolid() || !level.isEmptyBlock(foot) || !level.isEmptyBlock(foot.above()))
                throw new IllegalStateException("Blocked teaching lane at "+foot);
        }
    }
    static int width(int z) {
        return z<=17 || Math.abs(z-FLAG)<5 || Math.abs(z-TOWER)<6 || z>=64 ? 9 : 6;
    }
}
