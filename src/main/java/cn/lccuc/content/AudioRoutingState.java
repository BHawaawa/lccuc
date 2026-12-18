package cn.lccuc.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtList;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.PersistentState;
import java.util.*;

/** Persistent routing keeps screens silent even when their connected speakers are unloaded. */
public final class AudioRoutingState extends PersistentState {
    public record Device(BlockPos pos, UUID session, boolean speaker, float radius, float volume, float curve,
                         int channel, float ox, float oy, float oz, int model, int position) {}
    private final Map<BlockPos, Device> devices = new HashMap<>();
    public static AudioRoutingState get(ServerWorld world) {
        return world.getPersistentStateManager().getOrCreate(AudioRoutingState::read, AudioRoutingState::new, "lccuc_audio_routing");
    }
    public void update(ScreenBlockEntity screen) {
        if (screen.sessionId() == null) devices.remove(screen.getPos());
        else devices.put(screen.getPos().toImmutable(), new Device(screen.getPos().toImmutable(), screen.sessionId(),
                screen instanceof SpeakerBlockEntity, screen.audioRadius(), screen.audioVolume(), screen.audioCurve(),
                screen.audioChannel(), screen.offsetX(), screen.offsetY(), screen.offsetZ(),
                screen instanceof SpeakerBlockEntity speaker ? speaker.layoutModel() : 0,
                screen instanceof SpeakerBlockEntity speaker ? speaker.channelPosition() : -1));
        markDirty();
    }
    public void remove(BlockPos pos) { if (devices.remove(pos) != null) markDirty(); }
    public void removeSession(UUID id) { if (devices.values().removeIf(d -> d.session.equals(id))) markDirty(); }
    public List<Device> devices(ServerWorld world) {
        boolean removed = devices.values().removeIf(d -> world.isChunkLoaded(d.pos)
                && (!(world.getBlockEntity(d.pos) instanceof ScreenBlockEntity screen) || !d.session.equals(screen.sessionId())));
        if (removed) markDirty();
        return List.copyOf(devices.values());
    }
    public List<Device> activeSources(ServerWorld world, UUID id) {
        var all = devices(world);
        boolean speakers = all.stream().anyMatch(d -> d.session.equals(id) && d.speaker);
        return all.stream().filter(d -> d.session.equals(id) && d.speaker == speakers && world.isChunkLoaded(d.pos)).limit(64).toList();
    }
    public JsonArray sources(ServerWorld world, UUID id) {
        JsonArray result = new JsonArray();
        activeSources(world, id).forEach(d -> {
            JsonObject source = new JsonObject();
            source.addProperty("x", d.pos.getX() + .5 + d.ox); source.addProperty("y", d.pos.getY() + .5 + d.oy);
            source.addProperty("z", d.pos.getZ() + .5 + d.oz); source.addProperty("radius", d.radius);
            source.addProperty("volume", d.volume); source.addProperty("curve", d.curve); source.addProperty("channel", d.channel);
            source.addProperty("model", d.model);
            source.addProperty("position", d.position);
            result.add(source);
        });
        return result;
    }
    @Override public NbtCompound writeNbt(NbtCompound nbt) {
        NbtList list = new NbtList();
        for (Device d : devices.values()) {
            NbtCompound tag = new NbtCompound(); tag.putLong("Pos", d.pos.asLong()); tag.putUuid("Session", d.session);
            tag.putBoolean("Speaker", d.speaker); tag.putFloat("Radius", d.radius); tag.putFloat("Volume", d.volume);
            tag.putFloat("Curve", d.curve); tag.putInt("Channel", d.channel);
            tag.putFloat("OX", d.ox); tag.putFloat("OY", d.oy); tag.putFloat("OZ", d.oz);
            tag.putInt("Model", d.model);
            tag.putInt("SoundPosition", d.position);
            list.add(tag);
        }
        nbt.put("Devices", list); return nbt;
    }
    private static AudioRoutingState read(NbtCompound nbt) {
        var state = new AudioRoutingState();
        for (var element : nbt.getList("Devices", 10)) {
            NbtCompound t = (NbtCompound)element;
            if (!t.containsUuid("Session")) continue;
            BlockPos pos = BlockPos.fromLong(t.getLong("Pos"));
            state.devices.put(pos, new Device(pos, t.getUuid("Session"), t.getBoolean("Speaker"), t.getFloat("Radius"),
                    t.getFloat("Volume"), t.getFloat("Curve"), t.getInt("Channel"), t.getFloat("OX"), t.getFloat("OY"), t.getFloat("OZ"), t.getInt("Model"),
                    t.contains("SoundPosition") ? t.getInt("SoundPosition") : -1));
        }
        return state;
    }
}
