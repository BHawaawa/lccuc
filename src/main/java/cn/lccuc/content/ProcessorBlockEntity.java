package cn.lccuc.content;

import net.minecraft.block.BlockState;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

public final class ProcessorBlockEntity extends SyncedBlockEntity {
    private final SyncedBlockEntity container;
    private UUID sessionId = UUID.randomUUID();
    private UUID owner;
    private final Set<BlockPos> screens = new LinkedHashSet<>();

    public ProcessorBlockEntity(BlockPos pos, BlockState state) {
        this(pos, state, null);
    }

    ProcessorBlockEntity(BlockPos pos, BlockState state, SyncedBlockEntity container) {
        super(ModContent.PROCESSOR_ENTITY, pos, state);
        this.container = container;
    }

    @Override
    public void changed() {
        if (container == null) super.changed();
        else container.changed();
    }

    public UUID sessionId() { return sessionId; }
    public UUID owner() { return owner; }
    public void setOwner(UUID owner) { this.owner = owner; changed(); }
    public Set<BlockPos> screens() { return Set.copyOf(screens); }
    public void addScreen(BlockPos pos) { screens.add(pos.toImmutable()); changed(); }
    public void removeScreen(BlockPos pos) { screens.remove(pos); changed(); }

    @Override
    protected void writeNbt(NbtCompound nbt) {
        super.writeNbt(nbt);
        nbt.putUuid("SessionId", sessionId);
        if (owner != null) nbt.putUuid("Owner", owner);
        nbt.putLongArray("Screens", screens.stream().mapToLong(BlockPos::asLong).toArray());
    }

    @Override
    public void readNbt(NbtCompound nbt) {
        super.readNbt(nbt);
        if (nbt.containsUuid("SessionId")) sessionId = nbt.getUuid("SessionId");
        owner = nbt.containsUuid("Owner") ? nbt.getUuid("Owner") : null;
        screens.clear();
        for (long value : nbt.getLongArray("Screens")) {
            if (screens.size() >= 64) break;
            screens.add(BlockPos.fromLong(value));
        }
    }
}
