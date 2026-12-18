package cn.lccuc.content;

import net.minecraft.block.BlockState;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/** A CityMod display, with an internal processor when the model is an all-in-one. */
public final class CityScreenBlockEntity extends ScreenBlockEntity {
    private final CityModCompat.Panel panel;
    private final ProcessorBlockEntity processor;

    public CityScreenBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.CITY_SCREEN_ENTITY, pos, state);
        panel = CityModCompat.panel(state);
        // A mismatched saved block can be rejected by vanilla after constructing the entity.
        processor = panel != null && panel.allInOne() ? new ProcessorBlockEntity(pos, state, this) : null;
        if (processor != null) {
            connect(processor);
            processor.addScreen(pos);
        }
    }

    public CityModCompat.Panel panel() { return panel; }
    public ProcessorBlockEntity processor() { return processor; }
    @Override public float width() { return panel == null ? super.width() : panel.width(); }
    @Override public float height() { return panel == null ? super.height() : panel.height(); }
    @Override public void configure(float w, float h, float rx, float ry, float rz, float ox, float oy, float oz) { }

    @Override
    public void setWorld(World world) {
        super.setWorld(world);
        if (processor != null) processor.setWorld(world);
    }

    @Override
    protected void writeNbt(NbtCompound nbt) {
        super.writeNbt(nbt);
        if (processor != null) nbt.put("InternalProcessor", processor.createNbt());
    }

    @Override
    public void readNbt(NbtCompound nbt) {
        super.readNbt(nbt);
        if (processor != null && nbt.contains("InternalProcessor", 10)) processor.readNbt(nbt.getCompound("InternalProcessor"));
    }
}
