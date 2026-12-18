package cn.lccuc.client;

import cn.lccuc.Lccuc;
import cn.lccuc.content.ScreenBlockEntity;
import cn.lccuc.content.ScreenGeometry;
import cn.lccuc.content.ModContent;
import cn.lccuc.network.AudioCompression;
import cn.lccuc.network.BrowserNetworking;
import cn.lccuc.network.FrameDelta;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import org.lwjgl.stb.STBImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class BrowserClient {
    public static final class View {
        public Identifier texture;
        NativeImageBackedTexture backing;
        long received, stateReceived;
        long lastResync;
        long frameSequence;
        byte[] previousJpeg;
        public int width = 960, height = 540;
        public JsonObject state = new JsonObject();
        public String error = "正在连接服务器浏览器…";
        final AtomicBoolean decoding = new AtomicBoolean();
    }
    private static final class Partial {
        long sequence;
        long baseSequence;
        int total;
        int count;
        int next;
        long time;
        final ByteArrayOutputStream data = new ByteArrayOutputStream();
    }
    private static final Map<UUID, View> views = new LinkedHashMap<>();
    private static final Map<UUID, Partial> partials = new HashMap<>();
    private static final Map<BlockPos, Long> visible = new HashMap<>();
    private static final Map<BlockPos, Long> surfaces = new HashMap<>();
    private static final ExecutorService decoder = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "lccuc-jpeg-decoder"); thread.setDaemon(true); return thread;
    });
    private static int ticks;

    public static View view(UUID id) {
        if (id == null) return null;
        return views.computeIfAbsent(id, key -> new View());
    }

    public static void seen(ScreenBlockEntity screen) {
        surfaces.put(screen.getPos().toImmutable(), System.currentTimeMillis());
        if (screen.sessionId() != null) visible.put(screen.getPos().toImmutable(), System.currentTimeMillis());
    }

    public static boolean useSurface(boolean attack) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.world == null) return false;
        var hand = net.minecraft.util.Hand.MAIN_HAND;
        var stack = client.player.getStackInHand(hand);
        if (!attack && !stack.isOf(ModContent.CONNECTION_TOOL) && !stack.isOf(ModContent.SETTINGS_WAND)) {
            hand = net.minecraft.util.Hand.OFF_HAND;
            stack = client.player.getStackInHand(hand);
        }
        boolean leftSettings = attack && stack.isOf(ModContent.SETTINGS_WAND) && client.player.isSneaking();
        if (!stack.isOf(ModContent.CONNECTION_TOOL) && !leftSettings && (attack || !stack.isOf(ModContent.SETTINGS_WAND))) return false;
        BlockPos nearest = null;
        double distance = 36;
        for (BlockPos pos : surfaces.keySet()) {
            if (!(client.world.getBlockEntity(pos) instanceof ScreenBlockEntity screen)) continue;
            if (leftSettings && !(screen instanceof cn.lccuc.content.CityScreenBlockEntity city && city.processor() != null)) continue;
            var hit = ScreenGeometry.target(client.player, screen, 6);
            if (hit != null && hit.squaredDistanceTo(client.player.getEyePos()) <= distance) {
                distance = hit.squaredDistanceTo(client.player.getEyePos()); nearest = pos;
            }
        }
        if (nearest == null) return false;
        PacketByteBuf buffer = PacketByteBufs.create();
        buffer.writeBlockPos(nearest); buffer.writeBoolean(attack); buffer.writeBoolean(hand == net.minecraft.util.Hand.OFF_HAND);
        ClientPlayNetworking.send(BrowserNetworking.SURFACE, buffer);
        return true;
    }

    public static void register() {
        BrowserVideoSettings.load();
        AudioLayoutScreen.register();
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> BrowserVideoSettings.send());
        ClientPlayNetworking.registerGlobalReceiver(BrowserNetworking.AUDIO, (client, handler, buffer, responseSender) -> {
            UUID id = buffer.readUuid(); long sequence = buffer.readLong();
            byte[] pcm = buffer.readByteArray(44100);
            client.execute(() -> { if (LocalVideoClient.active(id) == null) BrowserAudioPlayer.receive(id, sequence, pcm); });
        });
        ClientPlayNetworking.registerGlobalReceiver(BrowserNetworking.AUDIO_COMPRESSED, (client, handler, buffer, responseSender) -> {
            UUID id = buffer.readUuid();
            long sequence = buffer.readLong();
            int size = buffer.readVarInt();
            byte[] pcm = AudioCompression.decode(size, buffer.readByteArray(AudioCompression.MAX_PCM));
            if (pcm != null) client.execute(() -> {
                if (LocalVideoClient.active(id) == null) BrowserAudioPlayer.receive(id, sequence, pcm);
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(BrowserNetworking.OPEN, (client, handler, buffer, responseSender) -> {
            String kind = buffer.readString(32); BlockPos pos = buffer.readBlockPos();
            if (kind.equals("audio")) {
                float radius = buffer.readFloat(), volume = buffer.readFloat(), curve = buffer.readFloat(); int channel = buffer.readVarInt();
                int model = buffer.isReadable() ? buffer.readVarInt() : -1;
                int position = buffer.isReadable() ? buffer.readVarInt() - 1 : -1;
                client.execute(() -> client.setScreen(new AudioSettingsScreen(null, pos, radius, volume, curve, channel, model, position)));
            } else if (kind.equals("screen") || kind.equals("city_screen")) {
                float[] values = new float[8];
                for (int i = 0; i < values.length; i++) values[i] = buffer.readFloat();
                float radius = buffer.readFloat(), volume = buffer.readFloat(), curve = buffer.readFloat(); int channel = buffer.readVarInt();
                client.execute(() -> client.setScreen(new ScreenSettingsScreen(pos, values, radius, volume, curve, channel, kind.equals("city_screen"))));
            } else {
                UUID id = buffer.readUuid(); String state = buffer.readString(32767);
                client.execute(() -> {
                    update(id, state);
                    client.setScreen(kind.equals("browser") ? new BrowserControlScreen(pos, id) : new ProcessorSettingsScreen(pos, id));
                });
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(BrowserNetworking.STATE, (client, handler, buffer, responseSender) -> {
            UUID id = buffer.readUuid(); String json = buffer.readString(32767);
            client.execute(() -> update(id, json));
        });
        ClientPlayNetworking.registerGlobalReceiver(BrowserNetworking.SAVED, (client, handler, buffer, responseSender) -> {
            UUID id = buffer.readUuid(), request = buffer.readUuid();
            client.execute(() -> {
                if (client.currentScreen instanceof ProcessorSettingsScreen screen && screen.sessionId.equals(id)) screen.saved(request);
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(BrowserNetworking.ERROR, (client, handler, buffer, responseSender) -> {
            String error = buffer.readString(2048);
            client.execute(() -> {
                if (client.currentScreen instanceof ProcessorSettingsScreen screen) screen.failed(error);
                if (client.currentScreen instanceof BrowserControlScreen screen) view(screen.sessionId).error = error;
                for (View view : views.values()) if (view.texture == null) view.error = error;
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(BrowserNetworking.FRAME, (client, handler, buffer, responseSender) ->
                receivePacket(client, buffer, false));
        ClientPlayNetworking.registerGlobalReceiver(BrowserNetworking.FRAME_DELTA, (client, handler, buffer, responseSender) ->
                receivePacket(client, buffer, true));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            BrowserInputGuard.tick();
            BrowserAudioPlayer.tick(client);
            LocalVideoClient.tick(client);
            if (client.world == null || client.getNetworkHandler() == null) return;
            ticks++;
            long now = System.currentTimeMillis();
            if (ticks % 20 == 0) {
                visible.entrySet().removeIf(entry -> now - entry.getValue() > 1800);
                surfaces.entrySet().removeIf(entry -> now - entry.getValue() > 1800);
                PacketByteBuf buffer = PacketByteBufs.create();
                var positions = visible.keySet().stream().limit(64).toList();
                buffer.writeVarInt(positions.size()); positions.forEach(buffer::writeBlockPos);
                ClientPlayNetworking.send(BrowserNetworking.WATCH, buffer);
                partials.entrySet().removeIf(entry -> now - entry.getValue().time > 5000);
                views.entrySet().removeIf(entry -> {
                    View value = entry.getValue();
                    boolean open = client.currentScreen instanceof BrowserControlScreen screen && screen.sessionId.equals(entry.getKey()) ||
                            client.currentScreen instanceof ProcessorSettingsScreen manager && manager.sessionId.equals(entry.getKey());
                    if (!open && now - Math.max(value.stateReceived, value.received) > 15000) {
                        if (value.texture != null) client.getTextureManager().destroyTexture(value.texture);
                        return true;
                    }
                    return false;
                });
            }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear(client));
    }

    private static void update(UUID id, String json) {
        try { View value = view(id); value.state = JsonParser.parseString(json).getAsJsonObject();
            value.stateReceived = System.currentTimeMillis();
            LocalVideoClient.update(id, value.state);
            BrowserAudioPlayer.sources(id, value.state);
            if (value.state.has("error") && !value.state.get("error").getAsString().isBlank()) value.error = value.state.get("error").getAsString();
        } catch (RuntimeException ignored) {}
    }

    private static void receivePacket(MinecraftClient client, PacketByteBuf buffer, boolean delta) {
        UUID id = buffer.readUuid();
        long sequence = buffer.readLong();
        long baseSequence = delta ? buffer.readLong() : 0;
        int total = buffer.readVarInt(), index = buffer.readVarInt(), count = buffer.readVarInt();
        if (total <= 0 || total > FrameDelta.MAX_FRAME || count != (total + FrameDelta.PART_SIZE - 1) / FrameDelta.PART_SIZE
                || index < 0 || index >= count || delta && (baseSequence < 1 || baseSequence >= sequence)) return;
        byte[] bytes = buffer.readByteArray(FrameDelta.PART_SIZE);
        if (bytes.length != Math.min(FrameDelta.PART_SIZE, total - index * FrameDelta.PART_SIZE)) return;
        client.execute(() -> receive(id, sequence, baseSequence, total, index, count, bytes));
    }

    private static void receive(UUID id, long sequence, long baseSequence, int total, int index, int count, byte[] bytes) {
        if (views.size() >= 64 && !views.containsKey(id)) return;
        View value = view(id);
        if (sequence <= value.frameSequence) return;
        if (baseSequence != 0 && baseSequence != value.frameSequence) {
            if (index == 0) requestFullFrame(id, value);
            return;
        }
        Partial partial = partials.get(id);
        if (index == 0) {
            partial = new Partial();
            partial.sequence = sequence;
            partial.baseSequence = baseSequence;
            partial.total = total;
            partial.count = count;
            partial.time = System.currentTimeMillis();
            partials.put(id, partial);
        }
        if (partial == null || partial.sequence != sequence || partial.baseSequence != baseSequence
                || partial.next != index || partial.count != count || partial.total != total) return;
        partial.data.writeBytes(bytes);
        if (++partial.next != count) return;
        partials.remove(id);
        byte[] jpeg = partial.data.toByteArray();
        if (baseSequence != 0) jpeg = FrameDelta.decode(value.previousJpeg, jpeg);
        if (jpeg == null) {
            requestFullFrame(id, value);
            return;
        }
        // Receive the next delta even if the image decoder is busy with an earlier frame.
        value.previousJpeg = jpeg;
        value.frameSequence = sequence;
        decode(id, value, sequence, jpeg);
    }

    private static void requestFullFrame(UUID id, View value) {
        long now = System.currentTimeMillis();
        if (now - value.lastResync < 1000 || !ClientPlayNetworking.canSend(BrowserNetworking.FRAME_RESYNC)) return;
        value.lastResync = now;
        var buffer = PacketByteBufs.create();
        buffer.writeUuid(id);
        ClientPlayNetworking.send(BrowserNetworking.FRAME_RESYNC, buffer);
    }

    static void decode(UUID id, View value, long sequence, byte[] jpeg) {
        if (!value.decoding.compareAndSet(false, true)) return;
        boolean local = LocalVideoClient.owns(id, value);
        decoder.execute(() -> {
            NativeImage image = null;
            try {
                var encoded = MemoryUtil.memAlloc(jpeg.length);
                try (var stack = MemoryStack.stackPush()) {
                    encoded.put(jpeg).flip();
                    var w = stack.mallocInt(1);
                    var h = stack.mallocInt(1);
                    var channels = stack.mallocInt(1);
                    if (!STBImage.stbi_info_from_memory(encoded, w, h, channels)
                            || w.get(0) <= 0 || w.get(0) > (local ? 1920 : 1280)
                            || h.get(0) <= 0 || h.get(0) > (local ? 1080 : 720)) {
                        throw new IllegalArgumentException("Invalid frame dimensions");
                    }
                    image = NativeImage.read(NativeImage.Format.RGBA, encoded);
                } finally {
                    MemoryUtil.memFree(encoded);
                }
                NativeImage decoded = image;
                MinecraftClient.getInstance().execute(() -> {
                    try {
                        if (views.get(id) != value && !LocalVideoClient.owns(id, value)) { decoded.close(); return; }
                        value.width = decoded.getWidth(); value.height = decoded.getHeight();
                        if (value.backing == null || value.backing.getImage().getWidth() != value.width || value.backing.getImage().getHeight() != value.height) {
                            if (value.texture != null) MinecraftClient.getInstance().getTextureManager().destroyTexture(value.texture);
                            value.backing = new NativeImageBackedTexture(decoded);
                            value.texture = MinecraftClient.getInstance().getTextureManager().registerDynamicTexture("lccuc/" + id, value.backing);
                        } else value.backing.setImage(decoded);
                        value.backing.upload(); value.received = System.currentTimeMillis(); value.error = "";
                    } finally { finishDecode(id, value, sequence); }
                });
            } catch (Exception e) {
                if (image != null) image.close();
                MinecraftClient.getInstance().execute(() -> finishDecode(id, value, sequence));
            }
        });
    }

    private static void finishDecode(UUID id, View value, long sequence) {
        value.decoding.set(false);
        boolean local = LocalVideoClient.owns(id, value);
        if ((views.get(id) == value || local) && value.frameSequence > sequence) {
            decode(id, value, value.frameSequence, value.previousJpeg);
        } else if (local) value.previousJpeg = null;
    }

    public static void action(BlockPos pos, UUID id, JsonObject action) {
        PacketByteBuf buffer = PacketByteBufs.create();
        buffer.writeBlockPos(pos); buffer.writeUuid(id); buffer.writeString(action.toString(), 4096);
        ClientPlayNetworking.send(BrowserNetworking.ACTION, buffer);
    }

    public static void action(BlockPos pos, UUID id, String type) {
        JsonObject action = new JsonObject(); action.addProperty("type", type); action(pos, id, action);
    }

    private static void clear(MinecraftClient client) {
        LocalVideoClient.clear();
        BrowserAudioPlayer.clear();
        for (View value : views.values()) if (value.texture != null) client.getTextureManager().destroyTexture(value.texture);
        views.clear(); visible.clear(); surfaces.clear(); partials.clear();
    }

    private BrowserClient() {}
}
