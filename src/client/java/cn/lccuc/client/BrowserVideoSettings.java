package cn.lccuc.client;

import cn.lccuc.Lccuc;
import cn.lccuc.browser.BrowserQuality;
import cn.lccuc.network.BrowserNetworking;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.loader.api.FabricLoader;
import java.nio.file.Files;
import java.nio.file.Path;

/** A local player preference, independent of the server and every other viewer. */
public final class BrowserVideoSettings {
    private static volatile int fps = 30;
    private static volatile boolean localVideo = true;
    private static BrowserQuality quality = BrowserQuality.MEDIUM;
    private static Path path() { return FabricLoader.getInstance().getConfigDir().resolve("lccuc-client.json"); }
    public static void load() {
        try {
            if (Files.exists(path())) {
                var json = JsonParser.parseString(Files.readString(path())).getAsJsonObject();
                if (json.has("quality")) quality = BrowserQuality.byId(json.get("quality").getAsInt());
                if (json.has("fps")) fps = Math.max(1, Math.min(60, json.get("fps").getAsInt()));
                if (json.has("localVideo")) localVideo = json.get("localVideo").getAsBoolean();
            }
        } catch (Exception e) { Lccuc.LOGGER.warn("无法读取客户端画质设置，使用均衡画质"); }
    }
    public static String label() { return "画质：" + quality.label; }
    public static void cycle() {
        quality = BrowserQuality.byId((quality.ordinal() + 1) % BrowserQuality.values().length);
        save();
    }
    static BrowserQuality quality() { return quality; }
    public static int fps() { return fps; }
    public static boolean localVideo() { return localVideo; }
    public static void configure(int value, boolean local) {
        fps = Math.max(1, Math.min(60, value)); localVideo = local; save();
    }
    private static void save() {
        try {
            var json = new com.google.gson.JsonObject();
            json.addProperty("quality", quality.ordinal()); json.addProperty("fps", fps);
            json.addProperty("localVideo", localVideo);
            Files.createDirectories(path().getParent()); Files.writeString(path(), json.toString());
        } catch (Exception e) { Lccuc.LOGGER.warn("Cannot save browser video preferences", e); }
        send();
    }
    public static void send() {
        if (!ClientPlayNetworking.canSend(BrowserNetworking.QUALITY)) return;
        var buffer = PacketByteBufs.create(); buffer.writeByte(quality.ordinal()); buffer.writeVarInt(fps);
        ClientPlayNetworking.send(BrowserNetworking.QUALITY, buffer);
    }
    private BrowserVideoSettings() { }
}
