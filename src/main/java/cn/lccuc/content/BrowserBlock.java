package cn.lccuc.content;

import net.minecraft.block.Block;
import net.minecraft.block.BlockEntityProvider;
import net.minecraft.block.BlockState;
import net.minecraft.block.HorizontalFacingBlock;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.state.StateManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.World;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.math.Direction.Axis;
import net.minecraft.world.BlockView;
import net.minecraft.block.ShapeContext;

public final class BrowserBlock extends HorizontalFacingBlock implements BlockEntityProvider {
    private final boolean processor;

    public BrowserBlock(boolean processor, Settings settings) {
        super(settings);
        this.processor = processor;
        setDefaultState(getStateManager().getDefaultState().with(FACING, Direction.NORTH));
    }

    @Override
    protected void appendProperties(StateManager.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public BlockState getPlacementState(ItemPlacementContext context) {
        return getDefaultState().with(FACING, context.getHorizontalPlayerFacing().getOpposite());
    }

    @Override
    public VoxelShape getOutlineShape(BlockState state, BlockView world, BlockPos pos, ShapeContext context) {
        if (processor || this == ModContent.SPEAKER) return Block.createCuboidShape(0, 0, 0, 16, 16, 16);
        return state.get(FACING).getAxis() == Axis.Z ? Block.createCuboidShape(0, 0, 6, 16, 16, 10)
                : Block.createCuboidShape(6, 0, 0, 10, 16, 16);
    }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return this == ModContent.SPEAKER ? new SpeakerBlockEntity(pos, state) : processor ? new ProcessorBlockEntity(pos, state) : new ScreenBlockEntity(pos, state);
    }

    @Override
    public void onPlaced(World world, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.onPlaced(world, pos, state, placer, stack);
        if (!world.isClient && placer instanceof PlayerEntity player) {
            if (world.getBlockEntity(pos) instanceof ProcessorBlockEntity entity) entity.setOwner(player.getUuid());
            if (world.getBlockEntity(pos) instanceof ScreenBlockEntity entity) {
                entity.setOwner(player.getUuid());
                if (entity instanceof SpeakerBlockEntity speaker && world instanceof ServerWorld server
                        && player instanceof net.minecraft.server.network.ServerPlayerEntity serverPlayer) {
                    AudioLayouts.get(server).placed(server, speaker, serverPlayer);
                }
            }
        }
    }

    @Override
    public void onStateReplaced(BlockState state, World world, BlockPos pos, BlockState replacement, boolean moved) {
        if (!state.isOf(replacement.getBlock()) && world instanceof ServerWorld server) CityModCompat.removed(server, pos);
        super.onStateReplaced(state, world, pos, replacement, moved);
    }
}
