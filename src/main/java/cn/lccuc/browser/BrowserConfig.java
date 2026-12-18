package cn.lccuc.browser;

import cn.lccuc.Lccuc;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** The token is server-local and must never be sent to a Minecraft client. */
public final class BrowserConfig {
    public static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public String endpoint = "http://127.0.0.1:18765";
    public String token = UUID.randomUUID().toString() + UUID.randomUUID();
    public boolean autoStart = true;
    public String nodeExecutable = "node";
    public int width = 1280;
    public int height = 720;
    public int framesPerSecond = 15;
    public int jpegQuality = 85;
    public int maxSessions = 3;
    public int maxTabs = 8;
    public String dataDirectory = "profiles";
    public boolean allowPrivateNetworks = false;
    public boolean advanceMediaOnRestart = true;
    public String chromiumExecutable = "";
    public String browserProxy = "";
    public boolean audioEnabled = true;
    public int localSetupVersion = 1;
    public String ffmpegExecutable = "ffmpeg";
    public String sshHost = "";
    public int sshPort = 22;
    public String sshUser = "lccuc-tunnel";
    public String sshExecutable = "ssh";
    public String sshIdentityFile = "hk_ed25519";
    public String sshKnownHostsFile = "known_hosts";
    public int sshRemotePort = 18765;

    public static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve("lccuc-browser/config.json").toAbsolutePath();
    }

    public static BrowserConfig load() {
        return load(path());
    }

    public static BrowserConfig load(Path path) {
        try {
            Files.createDirectories(path.getParent());
            String original = Files.exists(path) ? Files.readString(path) : null;
            BrowserConfig config = original != null ? GSON.fromJson(original, BrowserConfig.class) : new BrowserConfig();
            if (config == null || config.token == null || config.token.length() < 32) {
                throw new IOException("浏览器服务 token 缺失或过短");
            }
            // 0.4 runs the bundled service on the Minecraft host. Migrate old HK files once.
            if (original != null && (!original.contains("\"localSetupVersion\"") || config.sshHost != null && !config.sshHost.isBlank())) {
                if (!Files.exists(path.resolveSibling("config.before-local.json")))
                    Files.writeString(path.resolveSibling("config.before-local.json"), original);
                config.endpoint = "http://127.0.0.1:18765";
                config.width = 1280; config.height = 720;
                config.framesPerSecond = 15; config.jpegQuality = 85;
                config.maxSessions = 3; config.maxTabs = 8;
                config.audioEnabled = true;
            }
            config.sshHost = "";
            config.autoStart = true;
            config.localSetupVersion = 1;
            config.framesPerSecond = Math.max(1, Math.min(20, config.framesPerSecond));
            config.width = Math.max(320, Math.min(1280, config.width));
            config.height = Math.max(180, Math.min(720, config.height));
            Files.writeString(path, GSON.toJson(config));
            return config;
        } catch (IOException | RuntimeException e) {
            Lccuc.LOGGER.error("无法读取浏览器服务配置", e);
            throw new IllegalStateException("无法读取 " + path, e);
        }
    }
}
