package cn.lccuc.browser;

import cn.lccuc.Lccuc;
import cn.lccuc.content.ProcessorBlockEntity;
import cn.lccuc.network.AudioCompression;
import cn.lccuc.network.BrowserNetworking;
import cn.lccuc.network.FrameDelta;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** One HTTP frame per processor, shared with every subscribed player. Clients may overlay independently decoded video. */
public final class BrowserRuntime {
    private static BrowserConfig config;
    private static MinecraftServer server;
    private static ExecutorService executor;
    private static ExecutorService audioExecutor;
    private static HttpClient http;
    private static long lastFrame;
    private static long lastAudio;
    private static long lastMedia;
    private static final Set<UUID> pollingStates = ConcurrentHashMap.newKeySet();
    private static long lastServiceCheck;
    private static final java.util.concurrent.atomic.AtomicBoolean preparing = new java.util.concurrent.atomic.AtomicBoolean();
    private static final Map<UUID, AudioJob> audioJobs = new ConcurrentHashMap<>();
    private static final class AudioJob {
        volatile boolean busy;
        volatile long retryAfter;
        long sequence;
    }
    private static final Map<UUID, FrameJob> frames = new ConcurrentHashMap<>();
    private static final Map<UUID, CompletableFuture<Void>> actions = new ConcurrentHashMap<>();
    private static final Map<UUID, AtomicInteger> pendingActions = new ConcurrentHashMap<>();
    private static final Map<UUID, String> states = new ConcurrentHashMap<>();
    // A viewer can return before its cached texture expires; sequence numbers must never restart.
    private static final java.util.concurrent.atomic.AtomicLong frameSequence = new java.util.concurrent.atomic.AtomicLong();
    private static final class FrameJob {
        volatile boolean busy;
        volatile long retryAfter;
        long captureRevision;
        final Map<UUID, Long> sent = new java.util.HashMap<>();
        String etag;
        // Accessed by one capture job at a time. Late viewers still get the current image.
        final Map<UUID, DeliveredFrame> delivered = new ConcurrentHashMap<>();
        final Map<BrowserQuality, EncodedFrame> encoded = new java.util.EnumMap<>(BrowserQuality.class);
        byte[] captured;
    }

    private record DeliveredFrame(long content, long wireSequence) {}

    private record EncodedFrame(long revision, long sequence, byte[] jpeg, long baseSequence, byte[] delta, int depth) {
        static EncodedFrame create(long revision, byte[] jpeg, EncodedFrame previous) {
            if (previous != null && java.util.Arrays.equals(jpeg, previous.jpeg)) {
                return new EncodedFrame(revision, previous.sequence, previous.jpeg,
                        previous.baseSequence, previous.delta, previous.depth);
            }
            long sequence = frameSequence.incrementAndGet();
            byte[] delta = previous != null && previous.depth < 24 ? FrameDelta.encode(previous.jpeg, jpeg) : null;
            return delta == null ? new EncodedFrame(revision, sequence, jpeg, 0, null, 0)
                    : new EncodedFrame(revision, sequence, jpeg, previous.sequence, delta, previous.depth + 1);
        }
    }

    public static void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(BrowserRuntime::start);
        ServerLifecycleEvents.SERVER_STOPPING.register(BrowserRuntime::stop);
        ServerTickEvents.END_SERVER_TICK.register(s -> tick());
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> dispatcher.register(
                CommandManager.literal("lccuc_browser").requires(source -> source.hasPermissionLevel(2))
                        .then(CommandManager.literal("status").executes(context -> {
                            if (executor == null) return 0;
                            MinecraftServer target = server;
                            CompletableFuture.runAsync(() -> {
                                boolean ready = healthy();
                                target.execute(() -> context.getSource().sendFeedback(() -> Text.literal(ready
                                        ? "灵创工艺浏览器服务在线 · " + config.width + "×" + config.height + " · " + config.framesPerSecond + " FPS"
                                        : LocalBrowserService.status()), false));
                            }, executor);
                            return 1;
                        }))));
    }

    private static void start(MinecraftServer value) {
        if (Boolean.getBoolean("lccuc.browser.disable")) return;
        server = value;
        config = BrowserConfig.load();
        frames.clear(); actions.clear(); pendingActions.clear(); states.clear();
        audioJobs.clear(); pollingStates.clear(); lastMedia = 0; lastAudio = 0; lastFrame = 0;
        audioExecutor = Executors.newFixedThreadPool(4, runnable -> {
            Thread thread = new Thread(runnable, "lccuc-browser-audio-io"); thread.setDaemon(true); return thread;
        });
        executor = Executors.newFixedThreadPool(4, runnable -> {
            Thread thread = new Thread(runnable, "lccuc-browser-io"); thread.setDaemon(true); return thread;
        });
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        ensureLocalService();
    }

    private static void ensureLocalService() {
        if (!preparing.compareAndSet(false, true)) return;
        lastServiceCheck = System.currentTimeMillis();
        CompletableFuture.runAsync(() -> {
            try { if (!healthy()) LocalBrowserService.ensure(config); }
            catch (Exception e) { Lccuc.LOGGER.error("内置浏览器准备失败，将自动重试", e); }
            finally { preparing.set(false); }
        }, executor);
    }

    private static boolean healthy() {
        try {
            var health = JsonParser.parseString(new String(request("GET", "/health", null, 3), java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            return health.has("serviceVersion") && "0.6.1".equals(health.get("serviceVersion").getAsString());
        } catch (Exception e) { return false; }
    }

    private static byte[] request(String method, String route, String body, int timeout) throws Exception {
        return request(method, route, body, timeout, null).body();
    }

    private static HttpResponse<byte[]> request(String method, String route, String body, int timeout, String etag) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(config.endpoint.replaceAll("/+$", "") + route))
                .timeout(Duration.ofSeconds(timeout)).header("Authorization", "Bearer " + config.token);
        if (method.equals("POST")) builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body == null ? "{}" : body));
        else builder.GET();
        if (etag != null) builder.header("If-None-Match", etag);
        HttpResponse<byte[]> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200 && !(etag != null && response.statusCode() == 304)) {
            String error = new String(response.body(), java.nio.charset.StandardCharsets.UTF_8);
            try { error = JsonParser.parseString(error).getAsJsonObject().get("error").getAsString(); } catch (RuntimeException ignored) {}
            throw new IOException("浏览器服务: " + error.substring(0, Math.min(200, error.length())));
        }
        return response;
    }

    private static JsonObject directMedia(UUID id) {
        try {
            var media = JsonParser.parseString(cachedState(id)).getAsJsonObject().get("media");
            return media instanceof JsonObject object ? object : null;
        } catch (RuntimeException error) {
            return null;
        }
    }

    private static boolean isOffloaded(JsonObject media) {
        return media != null && media.has("offloaded") && media.get("offloaded").isJsonPrimitive()
                && media.get("offloaded").getAsBoolean();
    }

    private static String fullScreenVideoKey(JsonObject media) {
        if (media == null) return null;
        try {
            // Until the clock takes over, native controls still need the shared screenshot.
            if (!isOffloaded(media) && (!media.has("nativeControls") || media.get("nativeControls").getAsBoolean())) return null;
            if (!media.get("visible").getAsBoolean() || media.get("controls").getAsDouble() != 0
                    || media.get("x").getAsDouble() != 0 || media.get("y").getAsDouble() != 0
                    || media.get("width").getAsDouble() != 1 || media.get("height").getAsDouble() != 1) return null;
            return media.get("key").getAsString();
        } catch (RuntimeException error) {
            return null;
        }
    }

    public static void viewerDisconnected(UUID player) {
        frames.values().forEach(job -> job.delivered.remove(player));
    }

    public static void resyncFrame(UUID id, UUID player) {
        FrameJob job = frames.get(id);
        if (job != null) job.delivered.remove(player);
    }

    public static String cachedState(UUID id) { return states.getOrDefault(id, "{}"); }

    public static void state(ProcessorBlockEntity processor, ServerPlayerEntity player) {
        if (executor == null) return;
        UUID id = processor.sessionId();
        MinecraftServer target = server;
        CompletableFuture.runAsync(() -> {
            try {
                String json = new String(request("GET", "/session/" + id + "/state", null, 30), java.nio.charset.StandardCharsets.UTF_8);
                states.put(id, json);
                target.execute(() -> { if (server == target) BrowserNetworking.sendState(player, id, json); });
            } catch (Exception e) { report(target, player, e); }
        }, executor);
    }

    public static void action(ProcessorBlockEntity processor, JsonObject action, ServerPlayerEntity player) {
        if (executor == null) return;
        UUID id = processor.sessionId();
        AtomicInteger count = pendingActions.computeIfAbsent(id, key -> new AtomicInteger());
        if (count.incrementAndGet() > 96) { count.decrementAndGet(); return; }
        MinecraftServer target = server;
        synchronized (actions) {
            CompletableFuture<Void> previous = actions.getOrDefault(id, CompletableFuture.completedFuture(null));
            CompletableFuture<Void> next = previous.handle((ignored, error) -> null).thenRunAsync(() -> {
                try {
                    String json = new String(request("POST", "/session/" + id + "/action", action.toString(), 30), java.nio.charset.StandardCharsets.UTF_8);
                    states.put(id, json);
                    target.execute(() -> {
                        if (server != target) return;
                        BrowserNetworking.broadcastState(id, json);
                        if (action.has("requestId") && "navigate".equals(action.get("type").getAsString())) {
                            try { BrowserNetworking.saved(player, id, UUID.fromString(action.get("requestId").getAsString())); }
                            catch (IllegalArgumentException ignored) { }
                        }
                    });
                } catch (Exception e) { report(target, player, e); }
                finally { count.decrementAndGet(); }
            }, executor);
            actions.put(id, next);
            next.whenComplete((ignored, error) -> { synchronized (actions) { actions.remove(id, next); } });
        }
    }

    private static void report(MinecraftServer target, ServerPlayerEntity player, Exception exception) {
        String reason = exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
        String message = exception instanceof java.net.ConnectException
                ? LocalBrowserService.status()
                : "浏览器操作失败：" + reason + "。请检查服务器浏览器服务及 service.log";
        target.execute(() -> {
            if (server == target && player.networkHandler != null) {
                BrowserNetworking.sendError(player, message);
            }
        });
    }

    private static void tick() {
        if (executor == null || server == null) return;
        BrowserNetworking.expireSubscriptions(server);
        long now = System.currentTimeMillis();
        if (now - lastServiceCheck >= 30000) ensureLocalService();
        boolean audioDue = config.audioEnabled && now - lastAudio >= 100;
        boolean stateDue = now - lastMedia >= 500;
        boolean frameDue = now - lastFrame >= 1000 / config.framesPerSecond;
        if (!audioDue && !stateDue && !frameDue) return;
        Map<UUID, Set<UUID>> viewers = BrowserNetworking.viewers();
        if (audioDue) {
            lastAudio = now;
            pollAudio(now, server, viewers);
        }
        if (stateDue) {
            lastMedia = now;
            MinecraftServer target = server;
            for (var entry : viewers.entrySet()) {
                UUID id = entry.getKey();
                if (!pollingStates.add(id)) continue;
                String ready = BrowserNetworking.localVideoKey(entry.getValue().iterator().next(), id);
                if (ready != null) {
                    for (UUID viewer : entry.getValue()) {
                        if (!ready.equals(BrowserNetworking.localVideoKey(viewer, id))) { ready = null; break; }
                    }
                }
                String route = "/session/" + id + "/state?localReady=" + (ready == null ? "" : ready);
                CompletableFuture.runAsync(() -> {
                    try {
                        String json = new String(request("GET", route, null, 5), java.nio.charset.StandardCharsets.UTF_8);
                        states.put(id, json);
                        target.execute(() -> { if (server == target) BrowserNetworking.broadcastState(id, json); });
                    } catch (Exception ignored) { }
                    finally { pollingStates.remove(id); }
                }, executor);
            }
        }
        if (!frameDue) return;
        lastFrame = now;
        MinecraftServer target = server;
        for (Map.Entry<UUID, Set<UUID>> entry : viewers.entrySet()) {
            UUID id = entry.getKey();
            FrameJob job = frames.computeIfAbsent(id, key -> new FrameJob());
            if (job.busy || job.retryAfter > now) continue;
            Map<BrowserQuality, Set<UUID>> groups = new java.util.EnumMap<>(BrowserQuality.class);
            JsonObject media = directMedia(id);
            boolean offloaded = isOffloaded(media);
            String fullVideo = fullScreenVideoKey(media);
            for (UUID player : entry.getValue()) {
                if (!BrowserNetworking.wantsVideo(player, id)) continue;
                if (fullVideo != null && fullVideo.equals(BrowserNetworking.localVideoKey(player, id))) continue;
                BrowserQuality quality = BrowserNetworking.quality(player);
                int fps = offloaded ? Math.min(2, BrowserNetworking.fps(player)) : BrowserNetworking.fps(player);
                if (now - job.sent.getOrDefault(player, 0L) >= 1000 / fps) {
                    groups.computeIfAbsent(quality, key -> new HashSet<>()).add(player);
                    job.sent.put(player, now);
                }
            }
            if (groups.isEmpty()) continue;
            job.sent.keySet().retainAll(entry.getValue());
            job.busy = true;
            Set<UUID> recipients = Set.copyOf(entry.getValue());
            CompletableFuture.runAsync(() -> {
                try {
                    var response = request("GET", "/session/" + id + "/frame", null, 30, job.etag);
                    if (response.statusCode() == 200) {
                        byte[] frame = response.body();
                        if (frame.length == 0 || frame.length > 240000) throw new IOException("画面数据大小无效");
                        job.etag = response.headers().firstValue("ETag").orElse(null);
                        if (!java.util.Arrays.equals(frame, job.captured)) {
                            job.captured = frame;
                            job.captureRevision++;
                        }
                    }
                    job.delivered.keySet().retainAll(recipients);
                    var missing = java.util.EnumSet.noneOf(BrowserQuality.class);
                    for (BrowserQuality quality : groups.keySet()) {
                        EncodedFrame previous = job.encoded.get(quality);
                        if (previous == null || previous.revision != job.captureRevision) missing.add(quality);
                    }
                    if (!missing.isEmpty()) {
                        FrameTranscoder.encode(job.captured, missing).forEach((quality, jpeg) ->
                                job.encoded.put(quality, EncodedFrame.create(job.captureRevision, jpeg, job.encoded.get(quality))));
                    }
                    var outgoing = new java.util.EnumMap<BrowserQuality, EncodedFrame>(BrowserQuality.class);
                    groups.forEach((quality, players) -> {
                        EncodedFrame frame = job.encoded.get(quality);
                        if (players.stream().anyMatch(player -> {
                            DeliveredFrame delivered = job.delivered.get(player);
                            return delivered == null || delivered.content != frame.sequence;
                        })) outgoing.put(quality, frame);
                    });
                    if (!outgoing.isEmpty()) target.execute(() -> {
                        if (server != target) return;
                        long wireSequence = frameSequence.incrementAndGet();
                        outgoing.forEach((quality, frame) -> {
                            for (UUID player : groups.get(quality)) {
                                DeliveredFrame last = job.delivered.get(player);
                                if (last != null && last.content == frame.sequence) continue;
                                boolean hasBase = last != null && last.content == frame.baseSequence;
                                if (BrowserNetworking.sendFrame(id, wireSequence, frame.jpeg,
                                        hasBase ? frame.delta : null, hasBase ? last.wireSequence : 0, player)) {
                                    job.delivered.put(player, new DeliveredFrame(frame.sequence, wireSequence));
                                }
                            }
                        });
                    });
                } catch (Exception e) {
                    job.retryAfter = System.currentTimeMillis() + 5000;
                    target.execute(() -> {
                        if (server == target) for (UUID recipient : recipients) {
                            ServerPlayerEntity player = target.getPlayerManager().getPlayer(recipient);
                            if (player != null) BrowserNetworking.sendError(player, "浏览器服务未就绪，请查看服务器 config/lccuc-browser/service/service.log");
                        }
                    });
                } finally { job.busy = false; }
            }, executor);
        }
        frames.keySet().retainAll(viewers.keySet());
    }

    public static void archive(ProcessorBlockEntity processor) {
        if (executor == null) return;
        UUID id = processor.sessionId();
        CompletableFuture.runAsync(() -> {
            try { request("POST", "/session/" + id + "/archive", "{}", 30); }
            catch (Exception e) { Lccuc.LOGGER.warn("归档浏览器处理器失败 {}", id, e); }
        }, executor);
    }

    private static void pollAudio(long now, MinecraftServer target, Map<UUID, Set<UUID>> viewers) {
        for (var entry : viewers.entrySet()) {
            UUID id = entry.getKey();
            if (isOffloaded(directMedia(id))) continue;
            Set<UUID> recipients = BrowserNetworking.audioListeners(id, entry.getValue());
            if (recipients.isEmpty()) continue;
            AudioJob job = audioJobs.computeIfAbsent(id, key -> new AudioJob());
            if (job.busy || job.retryAfter > now) continue;
            job.busy = true;
            CompletableFuture.runAsync(() -> {
                try {
                    byte[] response = request("GET", "/session/" + id + "/audio?after=" + job.sequence, null, 5);
                    if (response.length < 8 || response.length > 44108 || (response.length - 8) % 8820 != 0) throw new IOException("无效音频数据");
                    long sequence = java.nio.ByteBuffer.wrap(response).getLong();
                    job.sequence = sequence;
                    if (response.length > 8) {
                        byte[] pcm = java.util.Arrays.copyOfRange(response, 8, response.length);
                        byte[] compressed = AudioCompression.encode(pcm);
                        target.execute(() -> {
                            if (server == target) BrowserNetworking.sendAudio(id, sequence, pcm, compressed, recipients);
                        });
                    }
                } catch (Exception e) { job.retryAfter = System.currentTimeMillis() + 3000; }
                finally { job.busy = false; }
            }, audioExecutor);
        }
        audioJobs.keySet().retainAll(viewers.keySet());
    }

    private static void stop(MinecraftServer value) {
        // Leave the detached browser process alive: playback and cookies survive Minecraft restarts.
        try { if (http != null && config != null) request("POST", "/checkpoint", "{}", 10); }
        catch (java.net.ConnectException e) { Lccuc.LOGGER.warn("浏览器服务未连接，跳过检查点保存"); }
        catch (Exception e) { Lccuc.LOGGER.warn("浏览器检查点保存未完成，使用最近的自动检查点: {}", e.getMessage()); }
        server = null;
        BrowserTunnel.stop();
        if (executor != null) executor.shutdownNow();
        if (audioExecutor != null) audioExecutor.shutdownNow();
        audioExecutor = null;
        executor = null;
        BrowserNetworking.clear();
    }

    private BrowserRuntime() {}
}
