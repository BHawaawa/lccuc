package cn.lccuc.content;

import net.minecraft.block.BlockState;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;

/** Shares ownership and processor-link persistence with a screen, but emits only audio. */
public final class SpeakerBlockEntity extends ScreenBlockEntity {
    private int model;
    private int position = -1;

    public int layoutModel() { return model; }
    public int channelPosition() { return position; }

    public void setLayout(int model, int position) {
        if (model < 0 || model >= AudioLayouts.Model.values().length || position < -1 || position >= AudioLayouts.Position.values().length) return;
        this.model = model;
        this.position = position;
        changed();
        updateRouting();
    }

    @Override protected void writeNbt(NbtCompound nbt) {
        super.writeNbt(nbt);
        nbt.putInt("LayoutModel", model);
        nbt.putInt("SoundPosition", position);
    }

    @Override public void readNbt(NbtCompound nbt) {
        super.readNbt(nbt);
        model = Math.max(0, Math.min(AudioLayouts.Model.values().length - 1, nbt.getInt("LayoutModel")));
        position = nbt.contains("SoundPosition") ? Math.max(-1, Math.min(AudioLayouts.Position.values().length - 1, nbt.getInt("SoundPosition"))) : -1;
    }

    public SpeakerBlockEntity(BlockPos pos, BlockState state) { super(ModContent.SPEAKER_ENTITY, pos, state); }
}
