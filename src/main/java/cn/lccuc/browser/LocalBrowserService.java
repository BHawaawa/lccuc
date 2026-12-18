package cn.lccuc.browser;

import cn.lccuc.Lccuc;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import java.util.zip.ZipInputStream;

/** Starts the bundled browser service with a platform-specific runtime. */
public final class LocalBrowserService {
    private static Process supervisor;
    private static long retryAfter;
    private static volatile String status = "正在准备离线浏览器";

    public static String status() { return status; }

    public static synchronized void ensure(BrowserConfig config) throws Exception {
        if (supervisor != null && supervisor.isAlive() || System.currentTimeMillis() < retryAfter) return;
        retryAfter = System.currentTimeMillis() + 30000;
        try {
            Path runtime = prepareRuntime();
            Path root = BrowserConfig.path().getParent().toAbsolutePath().normalize();
            Path logs = root.resolve("service");
            stopPreviousService(root, config, runtime);
            Path directory = runtime.resolve("service");
            String node = runtime.resolve("node/node.exe").toString();
            if (!Files.isRegularFile(Path.of(node))) node = runtime.resolve("node/bin/node").toString();
            supervisor = new ProcessBuilder(node,
                    directory.resolve("bootstrap.mjs").toString(), BrowserConfig.path().toString())
                    .directory(directory.toFile()).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(logs.resolve("service.log").toFile())).start();
            status = "离线运行环境已就绪，正在启动浏览器；详情见 config/lccuc-browser/service/service.log";
            Lccuc.LOGGER.info("{}", status);
        } catch (Exception error) {
            status = "内置浏览器启动失败：" + (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
            throw error;
        }
    }

    /** Releases the verified bundled runtime, or the Linux service bundle with system Chromium. */
    public static synchronized Path prepareRuntime() throws Exception {
        String os = System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT);
        String arch = System.getProperty("os.arch").toLowerCase(java.util.Locale.ROOT);
        Path root = BrowserConfig.path().getParent().toAbsolutePath().normalize();
        if (os.contains("linux") && (arch.equals("amd64") || arch.equals("x86_64") || arch.equals("aarch64"))) {
            return prepareLinuxRuntime(root);
        }
        if (!os.contains("win") || !(arch.equals("amd64") || arch.equals("x86_64")))
            throw new IOException("当前离线浏览器运行环境支持 Windows x64 和 Linux x64/ARM64");
        return prepareWindowsRuntime(root);
    }

    private static Path prepareWindowsRuntime(Path root) throws Exception {
        Path logs = root.resolve("service");
        Files.createDirectories(logs);
        String resource = "/lccuc-browser-service/windows-x64.zip";
        String hash;
        try (InputStream source = LocalBrowserService.class.getResourceAsStream(resource + ".sha256")) {
            if (source == null) throw new IOException("模组缺少内置浏览器离线包校验文件");
            hash = new String(source.readAllBytes(), java.nio.charset.StandardCharsets.US_ASCII).trim();
        }
        if (!hash.matches("[0-9a-f]{64}")) throw new IOException("内置浏览器校验文件无效");
        Path runtime = root.resolve("runtime/offline-" + hash.substring(0, 16));
        if (!complete(runtime, hash)) extractZip(resource, root, runtime, hash);
        return runtime;
    }

    private static Path prepareLinuxRuntime(Path root) throws Exception {
        Path runtime = root.resolve("runtime/linux-service");
        Path marker = runtime.resolve(".ready");
        if (!Files.isRegularFile(marker) || !Files.isRegularFile(runtime.resolve("service/node_modules/playwright/index.mjs"))) {
            Path staging = root.resolve("runtime/.extract-linux-" + UUID.randomUUID());
            Files.createDirectories(staging);
            try (InputStream source = LocalBrowserService.class.getResourceAsStream("/lccuc-browser-service/linux-service.zip")) {
                if (source == null) throw new IOException("模组缺少 Linux 浏览器服务依赖包");
                try (ZipInputStream zip = new ZipInputStream(source)) {
                    java.util.zip.ZipEntry entry;
                    while ((entry = zip.getNextEntry()) != null) {
                        Path target = staging.resolve(entry.getName()).normalize();
                        if (!target.startsWith(staging)) throw new IOException("Linux 服务包包含无效路径");
                        if (entry.isDirectory()) Files.createDirectories(target);
                        else { Files.createDirectories(target.getParent()); Files.copy(zip, target); }
                    }
                }
            }
            Files.writeString(staging.resolve(".ready"), "linux-service");
            Files.createDirectories(runtime.getParent());
            if (Files.exists(runtime)) try (var paths = Files.walk(runtime)) {
                for (Path entry : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(entry);
            }
            Files.move(staging, runtime);
        }
        BrowserConfig config = BrowserConfig.load();
        String chromium = config.chromiumExecutable;
        if (chromium == null || chromium.isBlank() || !Files.isRegularFile(Path.of(chromium))) chromium = findLinuxChromium();
        if (chromium == null) throw new IOException("Linux 服务器缺少 Chromium/Google Chrome，请安装 chromium 或在 config/lccuc-browser/config.json 设置 chromiumExecutable");
        Path node = findExecutable("node");
        if (node == null) throw new IOException("Linux 服务器缺少 Node.js，请安装 Node.js 20");
        if (!chromium.equals(config.chromiumExecutable)) {
            config.chromiumExecutable = chromium;
            Files.writeString(BrowserConfig.path(), BrowserConfig.GSON.toJson(config));
        }
        Path bundledNode = runtime.resolve("node/bin/node");
        if (!Files.isRegularFile(bundledNode)) {
            Files.createDirectories(bundledNode.getParent());
            Files.copy(node, bundledNode);
            bundledNode.toFile().setExecutable(true, false);
        }
        return runtime;
    }

    private static Path findExecutable(String name) {
        try {
            Process probe = new ProcessBuilder("sh", "-c", "command -v -- " + name.replace("'", "'\"'\"'"))
                    .redirectErrorStream(true).start();
            if (probe.waitFor(2, java.util.concurrent.TimeUnit.SECONDS) && probe.exitValue() == 0) {
                String found = new String(probe.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).strip();
                if (!found.isBlank()) return Path.of(found);
            }
        } catch (Exception ignored) { }
        return null;
    }

    private static String findLinuxChromium() {
        String configured = System.getProperty("lccuc.browser.chromium");
        if (configured != null && Files.isRegularFile(Path.of(configured))) return Path.of(configured).toAbsolutePath().toString();
        for (String name : new String[]{"chromium", "chromium-browser", "google-chrome", "google-chrome-stable"}) {
            Path found = findExecutable(name);
            if (found != null) return found.toAbsolutePath().toString();
        }
        return null;
    }

    private static void extractZip(String resource, Path root, Path runtime, String hash) throws Exception {
        Path logs = root.resolve("service");
        Files.createDirectories(logs);
        status = "正在解压内置浏览器，无需联网下载";
        Lccuc.LOGGER.info("{}，首次释放可能需要数分钟", status);
        Files.writeString(logs.resolve("service.log"), status + System.lineSeparator(),
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        Path staging = root.resolve("runtime/.extract-" + UUID.randomUUID());
        Files.createDirectories(staging);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream source = openRuntimeArchive(resource, root);
                 DigestInputStream checked = new DigestInputStream(source, digest);
                 ZipInputStream zip = new ZipInputStream(checked)) {
                java.util.zip.ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    Path target = staging.resolve(entry.getName()).normalize();
                    if (!target.startsWith(staging)) throw new IOException("离线包包含无效路径");
                    if (entry.isDirectory()) Files.createDirectories(target);
                    else { Files.createDirectories(target.getParent()); Files.copy(zip, target); }
                }
                checked.transferTo(java.io.OutputStream.nullOutputStream());
            }
            if (!hash.equals(HexFormat.of().formatHex(digest.digest()))) throw new IOException("内置浏览器离线包校验失败");
            Files.writeString(staging.resolve(".ready"), hash);
            if (!complete(staging, hash)) throw new IOException("内置浏览器离线包不完整");
            Files.createDirectories(runtime.getParent());
            if (Files.exists(runtime)) throw new IOException("浏览器运行目录损坏，请移走 " + runtime);
            Files.move(staging, runtime);
        } finally {
            if (Files.exists(staging)) try (var paths = Files.walk(staging)) {
                for (Path entry : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(entry);
            }
        }
    }

    private static InputStream openRuntimeArchive(String resource, Path root) throws IOException {
        InputStream bundled = LocalBrowserService.class.getResourceAsStream(resource);
        if (bundled != null) return bundled;
        Path archive = root.resolve("windows-x64.zip");
        if (!Files.isRegularFile(archive)) throw new IOException("轻量版需要将同版本的 windows-x64.zip 放入 " + root);
        return Files.newInputStream(archive);
    }

    private static boolean complete(Path directory, String hash) throws IOException {
        return Files.isRegularFile(directory.resolve(".ready")) && Files.readString(directory.resolve(".ready")).equals(hash)
                && (Files.isRegularFile(directory.resolve("node/node.exe")) || Files.isRegularFile(directory.resolve("node/bin/node")))
                && Files.isRegularFile(directory.resolve("service/node_modules/playwright/index.mjs"))
                && Files.isRegularFile(directory.resolve("service/local-video.mjs"))
                && Files.isRegularFile(directory.resolve("service/media.mjs"))
                && Files.isRegularFile(directory.resolve("service/audio-extension/manifest.json"))
                && Files.isRegularFile(directory.resolve("service/audio-extension/capture.html"))
                && Files.isRegularFile(directory.resolve("service/audio-extension/capture.js"))
                && Files.isRegularFile(directory.resolve("service/audio-extension/pcm.js"))
                && (Files.isRegularFile(directory.resolve("browsers/chromium-1200/chrome-win64/chrome.exe")) || Files.isRegularFile(directory.resolve("browsers/chromium-1200/chrome-linux/chrome")));
    }

    // Old detached services survive Minecraft shutdown. Replace only a verified
    // supervisor belonging to this config, after saving its page state.
    private static void stopPreviousService(Path root, BrowserConfig config, Path runtime) throws Exception {
        Path lock = root.resolve("browser-supervisor.pid");
        try {
            long pid = Long.parseLong(Files.readString(lock).trim());
            var process = ProcessHandle.of(pid);
            if (process.isEmpty() || !process.get().isAlive()) return;
            String[] args = processArguments(process.get());
            if (args.length != 2) throw new IOException("无法验证旧浏览器后台进程，请关闭该服务器的旧浏览器进程后重试");
            Path script = Path.of(args[0]).toAbsolutePath().normalize();
            boolean legacy = script.equals(root.resolve("service/bootstrap.mjs"));
            boolean bundled = script.startsWith(root.resolve("runtime")) && script.endsWith(Path.of("service", "bootstrap.mjs"));
            if ((!legacy && !bundled) || !Path.of(args[1]).toAbsolutePath().normalize().equals(BrowserConfig.path().normalize()))
                throw new IOException("后台进程锁不属于此浏览器配置，无法自动替换");
            if (script.equals(runtime.resolve("service/bootstrap.mjs"))) return;
            // Checkpoint before replacing an older detached service; never kill unrelated Node processes.
            try {
                var client = java.net.http.HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(2)).build();
                var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(config.endpoint + "/checkpoint"))
                        .timeout(java.time.Duration.ofSeconds(30)).header("Authorization", "Bearer " + config.token)
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{}")).build();
                var response = client.send(request, java.net.http.HttpResponse.BodyHandlers.discarding());
                if (response.statusCode() != 200) throw new IOException("旧浏览器检查点保存失败，暂不替换进程");
            } catch (java.net.ConnectException ignored) { /* A stopped service has its periodic disk checkpoint. */ }
            var children = process.get().descendants().toList();
            process.get().destroy();
            for (var child : children) child.destroy();
            process.get().onExit().get(5, java.util.concurrent.TimeUnit.SECONDS);
            for (var child : children) if (child.isAlive()) child.onExit().get(5, java.util.concurrent.TimeUnit.SECONDS);
            Files.deleteIfExists(lock);
            Lccuc.LOGGER.info("已保存并替换旧版浏览器后台进程，使用新内置运行环境");
        } catch (java.nio.file.NoSuchFileException ignored) { /* No existing supervisor. */ }
    }

    private static String[] processArguments(ProcessHandle process) throws Exception {
        var known = process.info().arguments();
        if (known.isPresent() && known.get().length > 0) return known.get();
        // Windows Java 17 does not expose argv through ProcessHandle. Query this numeric PID only.
        String command = "[Console]::OutputEncoding=[System.Text.UTF8Encoding]::new(); "
                + "(Get-CimInstance Win32_Process -Filter 'ProcessId = " + process.pid() + "').CommandLine | ConvertTo-Json -Compress";
        Process query = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-Command", command)
                .redirectErrorStream(true).start();
        if (!query.waitFor(15, java.util.concurrent.TimeUnit.SECONDS)) {
            query.destroyForcibly(); throw new IOException("读取旧浏览器进程身份超时");
        }
        if (query.exitValue() != 0) throw new IOException("无法读取旧浏览器进程身份");
        String json = new String(query.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).strip();
        String line = com.google.gson.JsonParser.parseString(json).getAsString();
        // Our supervisor is launched with exactly an executable, a script path and a config path.
        // Windows file names cannot contain quotes; reject additional flags/arguments below.
        var matcher = java.util.regex.Pattern.compile("\"([^\"]*)\"|(\\S+)").matcher(line);
        var parts = new java.util.ArrayList<String>();
        while (matcher.find()) parts.add(matcher.group(1) != null ? matcher.group(1) : matcher.group(2));
        return parts.size() == 3 ? new String[]{parts.get(1), parts.get(2)} : new String[0];
    }

    private LocalBrowserService() { }
}
