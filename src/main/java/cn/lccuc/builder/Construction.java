package cn.lccuc.builder;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.Registries;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;

/** Preflight the entire occupied prism, then recheck each write as the job advances. */
final class Construction {
    private static final BlockState[] STATES = Blueprint.MATERIALS.stream()
            .map(name -> Registries.BLOCK.get(new Identifier("minecraft",name)).getDefaultState()).toArray(BlockState[]::new);
    private final ServerWorld world;
    private final Blueprint plan;
    private final java.util.BitSet written=new java.util.BitSet();
    private int cursor, checked;

    Construction(ServerWorld world, Blueprint plan) {
        this.world=world; this.plan=plan;

        var s=plan.site;
        var box=new Box(s.x(),s.y(),s.z(),s.x()+s.w(),s.y()+plan.height,s.z()+s.d());
        if (!world.getOtherEntities(null,box,e -> !e.isSpectator()).isEmpty()) throw new IllegalArgumentException("选区内有实体，请先移开");
        scan(8192);
    }
    private boolean scan(int budget) {
        int end=plan.site.w()*plan.site.d()*plan.height;
        while (checked<end && budget-->0) check(position(checked++));
        return checked==end;
    }

    private BlockPos position(int i) {
        var s=plan.site;
        return new BlockPos(s.x()+i%s.w(),s.y()+i/(s.w()*s.d()),s.z()+i/s.w()%s.d());
    }
    private void check(BlockPos pos) {
        if (!world.isChunkLoaded(pos) || world.isOutOfHeightLimit(pos) || !world.getWorldBorder().contains(pos))
            throw new IllegalArgumentException("请靠近选区，并检查世界边界及高度");
        if (!world.getBlockState(pos).isAir()) throw new IllegalArgumentException("已有方块："+pos.toShortString()+"。请选择空地，底面从地面上方一格开始");
    }
    boolean advance(int budget) {
        if(!scan(8192)) return false;
        int work=16384, end=plan.site.w()*plan.site.d()*plan.height;
        while(cursor<end && budget>0 && work-->0) {
            int i=cursor++;
            if (plan.cells[i]==0) continue;
            BlockPos pos=position(i);
            check(pos);
            var state=STATES[plan.cells[i]];
            if (!world.canPlace(state,pos,net.minecraft.block.ShapeContext.absent()) || !world.setBlockState(pos,state,Block.NOTIFY_LISTENERS))
                throw new IllegalArgumentException("放置受阻："+pos.toShortString());
            written.set(i);
            budget--;
        }
        return cursor==end;
    }
    void rollback() {
        for(int i=written.length()-1;i>=0;i=written.previousSetBit(i-1)) {
            BlockPos pos=position(i);
            if (world.getBlockState(pos)==STATES[plan.cells[i]]) world.setBlockState(pos,Blocks.AIR.getDefaultState(),Block.NOTIFY_LISTENERS);
        }
    }
}
