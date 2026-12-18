package cn.lccuc.browser;

import cn.lccuc.Lccuc;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

/** The browser API remains private on HK; only the game server holds this restricted SSH key. */
public final class BrowserTunnel {
    private static Process process;
    private static long retryAfter;

    public static synchronized void ensure(BrowserConfig config) {
        if (config.sshHost == null || config.sshHost.isBlank() || process != null && process.isAlive()) return;
        if (System.currentTimeMillis() < retryAfter) return;
        retryAfter = System.currentTimeMillis() + 10000;
        try {
            URI endpoint = URI.create(config.endpoint);
            if (!"http".equals(endpoint.getScheme()) || !"127.0.0.1".equals(endpoint.getHost()) || endpoint.getPort() < 1 ||
                    !config.sshHost.matches("[A-Za-z0-9.-]+") || !config.sshUser.matches("[A-Za-z0-9_-]+") ||
                    config.sshHost.startsWith("-") || config.sshUser.startsWith("-") || config.sshPort < 1 || config.sshPort > 65535 ||
                    config.sshRemotePort < 1 || config.sshRemotePort > 65535) throw new IOException("SSH 隧道配置无效");
            Path directory = BrowserConfig.path().getParent();
            Path key = directory.resolve(config.sshIdentityFile).normalize();
            Path knownHosts = directory.resolve(config.sshKnownHostsFile).normalize();
            if (!Files.isRegularFile(key) || !Files.isRegularFile(knownHosts)) throw new IOException("SSH 私钥或 known_hosts 文件缺失");
            process = new ProcessBuilder(config.sshExecutable, "-N", "-T", "-o", "BatchMode=yes", "-o", "IdentitiesOnly=yes",
                    "-o", "ExitOnForwardFailure=yes", "-o", "ServerAliveInterval=15", "-o", "ServerAliveCountMax=3",
                    "-o", "ConnectTimeout=10", "-o", "StrictHostKeyChecking=yes", "-o", "UserKnownHostsFile=" + knownHosts,
                    "-i", key.toString(), "-p", String.valueOf(config.sshPort), "-L",
                    "127.0.0.1:" + endpoint.getPort() + ":127.0.0.1:" + config.sshRemotePort, config.sshUser + "@" + config.sshHost)
                    .directory(directory.toFile()).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(directory.resolve("tunnel.log").toFile())).start();
            Lccuc.LOGGER.info("正在连接共享浏览器 SSH 隧道 {}", config.sshHost);
        } catch (IOException | RuntimeException e) { Lccuc.LOGGER.warn("浏览器 SSH 隧道连接失败: {}", e.getMessage()); }
    }

    public static synchronized void stop() {
        if (process != null) process.destroy();
        process = null; retryAfter = 0;
    }
    private BrowserTunnel() {}
}
