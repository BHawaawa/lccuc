package cn.lccuc.content;

import net.minecraft.block.BlockState;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;

import java.util.UUID;

public class ScreenBlockEntity extends SyncedBlockEntity {
    private UUID sessionId;
    private BlockPos processorPos;
    private UUID owner;
    private float width = 3;
    private float height = 1.6875f;
    private float rotationX;
    private float rotationY;
    private float rotationZ;
    private float offsetX;
    private float offsetY;
    private float offsetZ;

    public ScreenBlockEntity(BlockPos pos, BlockState state) {
        this(ModContent.SCREEN_ENTITY, pos, state);
    }
    protected ScreenBlockEntity(net.minecraft.block.entity.BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    private float audioRadius = 32, audioVolume = 1, audioCurve = 1;
    private int audioChannel;
    public float audioRadius() { return audioRadius; }
    public float audioVolume() { return audioVolume; }
    public float audioCurve() { return audioCurve; }
    public int audioChannel() { return audioChannel; }
    public void configureAudio(float radius, float volume, float curve, int channel) {
        if (!Float.isFinite(radius) || !Float.isFinite(volume) || !Float.isFinite(curve)) return;
        audioRadius = Math.max(1, Math.min(96, radius)); audioVolume = Math.max(0, Math.min(2, volume));
        audioCurve = Math.max(.1f, Math.min(4, curve)); audioChannel = Math.max(0, Math.min(2, channel));
        changed(); updateRouting();
    }
    public void updateRouting() {
        if (world instanceof net.minecraft.server.world.ServerWorld serverWorld) AudioRoutingState.get(serverWorld).update(this);
    }
    @Override public void setWorld(net.minecraft.world.World world) { super.setWorld(world); updateRouting(); }

    public UUID sessionId() { return sessionId; }
    public BlockPos processorPos() { return processorPos; }
    public UUID owner() { return owner; }
    public void setOwner(UUID value) { owner = value; changed(); }
    public float width() { return width; }
    public float height() { return height; }
    public float rotationX() { return rotationX; }
    public float rotationY() { return rotationY; }
    public float rotationZ() { return rotationZ; }
    public float offsetX() { return offsetX; }
    public float offsetY() { return offsetY; }
    public float offsetZ() { return offsetZ; }

    public void connect(ProcessorBlockEntity processor) {
        sessionId = processor.sessionId();
        processorPos = processor.getPos().toImmutable();
        changed(); updateRouting();
    }

    public void disconnect() {
        sessionId = null;
        processorPos = null;
        changed(); updateRouting();
    }

    public void configure(float width, float height, float rx, float ry, float rz) {
        configure(width, height, rx, ry, rz, offsetX, offsetY, offsetZ);
    }

    public void configure(float width, float height, float rx, float ry, float rz, float ox, float oy, float oz) {
        if (!Float.isFinite(width) || !Float.isFinite(height) || !Float.isFinite(rx)
                || !Float.isFinite(ry) || !Float.isFinite(rz) || !Float.isFinite(ox)
                || !Float.isFinite(oy) || !Float.isFinite(oz)) return;
        this.width = Math.max(0.25f, Math.min(32, width));
        this.height = Math.max(0.25f, Math.min(32, height));
        rotationX = normalize(rx); rotationY = normalize(ry); rotationZ = normalize(rz);
        offsetX = Math.max(-32, Math.min(32, ox));
        offsetY = Math.max(-32, Math.min(32, oy));
        offsetZ = Math.max(-32, Math.min(32, oz));
        changed(); updateRouting();
    }

    private static float normalize(float degrees) {
        return ((degrees % 360) + 360) % 360;
    }

    @Override
    protected void writeNbt(NbtCompound nbt) {
        super.writeNbt(nbt);
        if (sessionId != null) nbt.putUuid("SessionId", sessionId);
        if (processorPos != null) nbt.putLong("Processor", processorPos.asLong());
        if (owner != null) nbt.putUuid("Owner", owner);
        nbt.putFloat("AudioRadius", audioRadius); nbt.putFloat("AudioVolume", audioVolume);
        nbt.putFloat("AudioCurve", audioCurve); nbt.putInt("AudioChannel", audioChannel);
        nbt.putFloat("Width", width); nbt.putFloat("Height", height);
        nbt.putFloat("RotationX", rotationX); nbt.putFloat("RotationY", rotationY); nbt.putFloat("RotationZ", rotationZ);
        nbt.putFloat("OffsetX", offsetX); nbt.putFloat("OffsetY", offsetY); nbt.putFloat("OffsetZ", offsetZ);
    }

    @Override
    public void readNbt(NbtCompound nbt) {
        super.readNbt(nbt);
        sessionId = nbt.containsUuid("SessionId") ? nbt.getUuid("SessionId") : null;
        processorPos = nbt.contains("Processor") ? BlockPos.fromLong(nbt.getLong("Processor")) : null;
        owner = nbt.containsUuid("Owner") ? nbt.getUuid("Owner") : null;
        audioRadius = nbt.contains("AudioRadius") ? safe(nbt.getFloat("AudioRadius"), 32, 1, 96) : 32;
        audioVolume = nbt.contains("AudioVolume") ? safe(nbt.getFloat("AudioVolume"), 1, 0, 2) : 1;
        audioCurve = nbt.contains("AudioCurve") ? safe(nbt.getFloat("AudioCurve"), 1, .1f, 4) : 1;
        audioChannel = Math.max(0, Math.min(2, nbt.getInt("AudioChannel")));
        width = safe(nbt.getFloat("Width"), 3, 0.25f, 32);
        height = safe(nbt.getFloat("Height"), 1.6875f, 0.25f, 32);
        rotationX = safe(nbt.getFloat("RotationX"), 0, -360, 360);
        rotationY = safe(nbt.getFloat("RotationY"), 0, -360, 360);
        rotationZ = safe(nbt.getFloat("RotationZ"), 0, -360, 360);
        offsetX = safe(nbt.getFloat("OffsetX"), 0, -32, 32);
        offsetY = safe(nbt.getFloat("OffsetY"), 0, -32, 32);
        offsetZ = safe(nbt.getFloat("OffsetZ"), 0, -32, 32);
    }

    private static float safe(float value, float fallback, float min, float max) {
        return Float.isFinite(value) && value >= min && value <= max ? value : fallback;
    }
}
