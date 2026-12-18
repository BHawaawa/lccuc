package cn.lccuc.client;

import cn.lccuc.Lccuc;
import cn.lccuc.browser.LocalBrowserService;
import cn.lccuc.network.BrowserNetworking;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Identifier;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;

/** Client-owned Chromium decodes the public media URL. The server remains the media clock. */
public final class LocalVideoClient {
    public static final class Entry {
        final BrowserClient.View view = new BrowserClient.View();
        JsonObject media;
        Identifier texture() { return view.texture; }
        int textureWidth() { return view.width; }
        int textureHeight() { return view.height; }
        long received, sample, retryAfter;
        boolean reported;
        public float x() { return media.get("x").getAsFloat(); }
        public float y() { return media.get("y").getAsFloat(); }
        public float width() { return media.get("width").getAsFloat(); }
        public float height() { return media.get("height").getAsFloat(); }
        public float videoFraction() { return media.has("controls") ? 1 - media.get("controls").getAsFloat() : 1; }
        public boolean visible() { return !media.has("visible") || media.get("visible").getAsBoolean(); }
    }
    private static final Map<UUID, Entry> entries = new HashMap<>();
    private static final ArrayBlockingQueue<String> commands = new ArrayBlockingQueue<>(64);
    private static volatile Process process;
    private static volatile boolean starting;
    private static volatile int generation;
    private static volatile long retryAfter;
    private static int ticks;

    public static boolean owns(UUID id, BrowserClient.View value) {
        Entry entry = entries.get(id); return entry != null && entry.view == value;
    }
    public static Entry active(UUID id) {
        Entry entry = entries.get(id);
        if (entry == null || entry.media == null || !BrowserVideoSettings.localVideo()
                || System.currentTimeMillis() - entry.received > 2200 || System.currentTimeMillis() < entry.retryAfter) return null;
        if (entry.view.texture == null || process == null || !process.isAlive()) return null;
        if (!entry.media.get("paused").getAsBoolean() && System.currentTimeMillis() - entry.view.received > 2500) return null;
        return entry;
    }
    public static void update(UUID id, JsonObject state) {
        JsonObject media = state.has("media") && state.get("media").isJsonObject() ? state.getAsJsonObject("media") : null;
        if (media != null && state.has("audio") && state.getAsJsonObject("audio").has("enabled")
                && !state.getAsJsonObject("audio").get("enabled").getAsBoolean()) {
            media = media.deepCopy(); media.addProperty("muted", true);
        }
        if (media == null || !BrowserVideoSettings.localVideo()) { remove(id); return; }
        if (entries.size() >= 4 && !entries.containsKey(id)) return;
        try {
            media = media.deepCopy();
            int width = media.get("pixelWidth").getAsInt(), height = media.get("pixelHeight").getAsInt();
            if (width < 1 || height < 1) { remove(id); return; }
            var quality = BrowserVideoSettings.quality();
            int maxWidth = quality == cn.lccuc.browser.BrowserQuality.HIGH ? 1920 : quality.width;
            int maxHeight = quality == cn.lccuc.browser.BrowserQuality.HIGH ? 1080 : quality.height;
            double scale = Math.min((double)maxWidth / width, (double)maxHeight / height);
            int nativeWidth = media.has("videoWidth") ? media.get("videoWidth").getAsInt() : 0;
            int nativeHeight = media.has("videoHeight") ? media.get("videoHeight").getAsInt() : 0;
            if (nativeWidth > 0 && nativeHeight > 0) {
                // Grow the video element only while object-fit would still benefit from the source pixels.
                double widthRatio = (double)nativeWidth / width, heightRatio = (double)nativeHeight / height;
                double nativeScale = "cover".equals(media.get("fit").getAsString())
                        ? Math.min(widthRatio, heightRatio) : Math.max(widthRatio, heightRatio);
                scale = Math.min(scale, nativeScale);
            } else scale = Math.min(scale, 1);
            media.addProperty("pixelWidth", Math.max(32, (int)(width * scale)));
            media.addProperty("pixelHeight", Math.max(24, (int)(height * scale)));
            long sample = media.get("sampledAt").getAsLong();
            Entry e = entries.computeIfAbsent(id, key -> new Entry());
            if (sample <= e.sample) return;
            boolean changed = e.media != null && (!e.media.get("key").equals(media.get("key"))
                    || !e.media.get("source").equals(media.get("source"))
                    || !e.media.get("pixelWidth").equals(media.get("pixelWidth"))
                    || !e.media.get("pixelHeight").equals(media.get("pixelHeight")));
            if (changed) { remove(id); e = new Entry(); entries.put(id, e); }
            e.media = media; e.sample = sample; e.received = System.currentTimeMillis();
            if (e.retryAfter > e.received) return;
            ensure();
            JsonObject command = message(id, "sync"); command.add("media", media);
            command.addProperty("fps", BrowserVideoSettings.fps());
            command.addProperty("jpegQuality", Math.max(65, quality.jpeg + 8));
            send(command);
        } catch (RuntimeException error) { remove(id); }
    }
    private static JsonObject message(UUID id, String type) {
        var json = new JsonObject(); json.addProperty("id", id.toString()); json.addProperty("type", type); return json;
    }
    private static void send(JsonObject value) { if (process != null && process.isAlive()) commands.offer(value.toString()); }
    private static synchronized void ensure() {
        if (starting || process != null && process.isAlive() || System.currentTimeMillis() < retryAfter) return;
        starting = true;
        int epoch = generation;
        Thread starter = new Thread(() -> {
            Process owned = null;
            try {
                var runtime = LocalBrowserService.prepareRuntime();
                if (epoch != generation) return;
                var logs = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("lccuc-browser/service");
                Files.createDirectories(logs);
                var builder = new ProcessBuilder(runtime.resolve("node/node.exe").toString(), runtime.resolve("service/local-video.mjs").toString());
                builder.environment().put("PLAYWRIGHT_BROWSERS_PATH", runtime.resolve("browsers").toString());
                builder.redirectError(ProcessBuilder.Redirect.appendTo(logs.resolve("local-video.log").toFile()));
                Process child = builder.start(); owned = child;
                synchronized (LocalVideoClient.class) {
                    if (epoch != generation) { child.getOutputStream().close(); return; }
                    process = child; commands.clear();
                }
                Thread writer = new Thread(() -> {
                    try (var out = new BufferedWriter(new OutputStreamWriter(child.getOutputStream(), StandardCharsets.UTF_8))) {
                        while (child.isAlive() && epoch == generation) {
                            String line = commands.poll(250, java.util.concurrent.TimeUnit.MILLISECONDS);
                            if (line != null) { out.write(line); out.newLine(); out.flush(); }
                        }
                    } catch (Exception ignored) { }
                }, "lccuc-local-video-commands"); writer.setDaemon(true); writer.start();
                // Queue at most one upload task per processor. Replace pending frames with the latest one.
                var latestFrames = new java.util.concurrent.ConcurrentHashMap<UUID, EncodedFrame>();
                try (var input = new BufferedReader(new InputStreamReader(child.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = input.readLine()) != null) {
                        if (line.length() > 2000000) continue;
                        JsonObject value = JsonParser.parseString(line).getAsJsonObject();
                        if ("frame".equals(value.get("type").getAsString())) {
                            UUID id = UUID.fromString(value.get("id").getAsString());
                            byte[] jpeg = Base64.getDecoder().decode(value.remove("data").getAsString());
                            if (latestFrames.put(id, new EncodedFrame(value, jpeg)) == null) {
                                MinecraftClient.getInstance().execute(() -> {
                                    EncodedFrame latest = latestFrames.remove(id);
                                    if (epoch == generation && latest != null) receive(latest.message(), latest.jpeg());
                                });
                            }
                        } else MinecraftClient.getInstance().execute(() -> { if (epoch == generation) receive(value, null); });
                    }
                }
            } catch (Exception e) {
                retryAfter = System.currentTimeMillis() + 30000;
                Lccuc.LOGGER.warn("客户端视频不可用: {}", e.getMessage());
            } finally {
                if (owned != null && owned.isAlive()) {
                    try { owned.getOutputStream().close(); } catch (IOException ignored) { }
                }
                starting = false;
            }
        }, "lccuc-local-video"); starter.setDaemon(true); starter.start();
    }
    private record EncodedFrame(JsonObject message, byte[] jpeg) {}

    private static void receive(JsonObject message, byte[] jpeg) {
        try {
            UUID id = UUID.fromString(message.get("id").getAsString()); Entry e = entries.get(id);
            if (e == null) return;
            if (message.get("type").getAsString().equals("error")) {
                e.retryAfter = System.currentTimeMillis() + 30000;
                report(id, e, false); BrowserAudioPlayer.drop(id);
                Lccuc.LOGGER.debug("本地视频加载失败: {}", message.get("message")); return;
            }
            if (e.media == null || !e.media.get("key").equals(message.get("key"))
                    || !e.media.get("source").equals(message.get("source"))) return;
            if (message.get("type").getAsString().equals("audio")) {
                if (active(id) != null) {
                    if (!e.reported) { BrowserAudioPlayer.drop(id); report(id, e, true); }
                    BrowserAudioPlayer.receive(id, message.get("sequence").getAsLong(),
                            Base64.getDecoder().decode(message.get("data").getAsString()));
                }
                return;
            }
            if (jpeg == null || jpeg.length > 1500000) return;
            e.view.previousJpeg = jpeg;
            BrowserClient.decode(id, e.view, ++e.view.frameSequence, jpeg);
        } catch (RuntimeException ignored) { }
    }
    public static void tick(MinecraftClient client) {
        if (++ticks % 10 != 0) return;
        for (UUID id : List.copyOf(entries.keySet())) {
            Entry e = entries.get(id);
            if (!BrowserVideoSettings.localVideo() || System.currentTimeMillis() - e.received > 2200) { remove(id); continue; }
            boolean ready = active(id) != null;
            if (ready != e.reported) BrowserAudioPlayer.drop(id);
            report(id, e, ready);

        }
    }
    private static void report(UUID id, Entry e, boolean ready) {
        if (!ready && !e.reported) return;
        if (ClientPlayNetworking.canSend(BrowserNetworking.LOCAL_VIDEO)) {
            var buffer = PacketByteBufs.create(); buffer.writeUuid(id); buffer.writeString(ready ? e.media.get("key").getAsString() : "", 64);
            ClientPlayNetworking.send(BrowserNetworking.LOCAL_VIDEO, buffer);
        }
        e.reported = ready;
    }
    private static void remove(UUID id) {
        Entry e = entries.remove(id); if (e == null) return;
        report(id, e, false); BrowserAudioPlayer.drop(id); send(message(id, "close"));
        if (e.view.texture != null) MinecraftClient.getInstance().getTextureManager().destroyTexture(e.view.texture);
    }
    public static synchronized void clear() {
        for (UUID id : List.copyOf(entries.keySet())) remove(id);
        generation++; commands.clear();
        Process child = process; process = null;
        if (child != null) {
            try { child.getOutputStream().close(); } catch (IOException ignored) { }
        }
    }
    private LocalVideoClient() {}
}
