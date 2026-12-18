package cn.lccuc.network;

import cn.lccuc.Lccuc;
import cn.lccuc.browser.BrowserRuntime;
import cn.lccuc.browser.BrowserQuality;
import cn.lccuc.content.BrowserToolItem;
import cn.lccuc.content.CityModCompat;
import cn.lccuc.content.CityScreenBlockEntity;
import cn.lccuc.content.AudioRoutingState;
import cn.lccuc.content.AudioLayouts;
import cn.lccuc.content.SpeakerBlockEntity;
import cn.lccuc.content.ModContent;
import cn.lccuc.content.ProcessorBlockEntity;
import cn.lccuc.content.ScreenBlockEntity;
import cn.lccuc.content.ScreenGeometry;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class BrowserNetworking {
    public static final Identifier AUDIO_LAYOUT = Lccuc.id("audio_layout_v1");
    public static final Identifier OPEN = Lccuc.id("open");
    public static final Identifier ACTION = Lccuc.id("action");
    public static final Identifier SETTINGS = Lccuc.id("settings");
    public static final Identifier SURFACE = Lccuc.id("surface");
    public static final Identifier WATCH = Lccuc.id("watch");
    public static final Identifier FRAME = Lccuc.id("frame");
    public static final Identifier FRAME_DELTA = Lccuc.id("frame_delta_v1");
    public static final Identifier FRAME_RESYNC = Lccuc.id("frame_resync_v1");
    public static final Identifier AUDIO_COMPRESSED = Lccuc.id("audio_compressed_v1");
    public static final Identifier AUDIO = Lccuc.id("audio");
    public static final Identifier STATE = Lccuc.id("state");
    public static final Identifier ERROR = Lccuc.id("error");
    public static final Identifier SAVED = Lccuc.id("saved");
    public static final Identifier PAGE = Lccuc.id("page");
    public static final Identifier AUDIO_SETTINGS = Lccuc.id("audio_settings");
    private static long lastAudibleSubscriptions;
    public static final Identifier QUALITY = Lccuc.id("quality");
    private static final Map<UUID, BrowserQuality> qualities = new HashMap<>();
    private static final Map<UUID, Integer> frameRates = new HashMap<>();
    public static final Identifier LOCAL_VIDEO = Lccuc.id("local_video_v2");
    private record LocalPlayback(String key, long time) { }
    private static final Map<UUID, Map<UUID, LocalPlayback>> localVideo = new HashMap<>();
    public static String localVideoKey(UUID player, UUID session) {
        LocalPlayback playback = localVideo.getOrDefault(player, Map.of()).get(session);
        return playback != null && System.currentTimeMillis() - playback.time() < 3500 ? playback.key() : null;
    }
    public static boolean localVideo(UUID player, UUID session) {
        return localVideoKey(player, session) != null;
    }
    public static int fps(UUID player) { return frameRates.getOrDefault(player, quality(player).fps); }
    private record Subscription(UUID session, BlockPos anchor, String dimension, long time, boolean screen, boolean video) {}
    private record Control(UUID session, BlockPos position, String dimension, boolean manage) {}
    private static final Map<UUID, Map<UUID, Subscription>> subscriptions = new HashMap<>();
    private static final Map<UUID, Control> controls = new HashMap<>();
    private static final Map<UUID, long[]> rateLimits = new HashMap<>();
    private static final Set<String> INPUT_ACTIONS = Set.of("move", "down", "up", "wheel", "text", "key", "release", "pageUp", "pageDown");
    private static final Set<String> MANAGE_ACTIONS = Set.of("addTab", "selectTab", "closeTab", "navigate", "reload", "back", "forward");

    public static void register() {
        ServerPlayNetworking.registerGlobalReceiver(SURFACE, (server, player, handler, buffer, responseSender) -> {
            BlockPos pos = buffer.readBlockPos();
            boolean attack = buffer.readBoolean(), offhand = buffer.readBoolean();
            server.execute(() -> {
                if (!allowPacket(player, 20) || player.isSpectator() || !player.getWorld().isChunkLoaded(pos)) return;
                if (!(player.getWorld().getBlockEntity(pos) instanceof ScreenBlockEntity screen)) return;
                var hit = ScreenGeometry.target(player, screen, 6);
                if (hit == null) return;
                var hand = offhand ? net.minecraft.util.Hand.OFF_HAND : net.minecraft.util.Hand.MAIN_HAND;
                var stack = player.getStackInHand(hand);
                if (attack) {
                    if (stack.isOf(ModContent.CONNECTION_TOOL)) BrowserToolItem.disconnect(player, stack, screen);
                    if (!offhand && stack.isOf(ModContent.SETTINGS_WAND) && player.isSneaking()
                            && screen instanceof CityScreenBlockEntity city && city.processor() != null
                            && BrowserToolItem.mayEdit(player, screen.owner())) openScreenSettings(player, screen);
                } else if (stack.isOf(ModContent.CONNECTION_TOOL) || stack.isOf(ModContent.SETTINGS_WAND)) {
                    stack.useOnBlock(new net.minecraft.item.ItemUsageContext(player, hand,
                            new net.minecraft.util.hit.BlockHitResult(hit, net.minecraft.util.math.Direction.UP, pos, false)));
                }
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(QUALITY, (server, player, handler, buffer, responseSender) -> {
            int quality = buffer.readUnsignedByte();
            int fps = buffer.isReadable() ? Math.max(1, Math.min(60, buffer.readVarInt())) : BrowserQuality.byId(quality).fps;
            server.execute(() -> { if (allowPacket(player, 20)) {
                qualities.put(player.getUuid(), BrowserQuality.byId(quality)); frameRates.put(player.getUuid(), fps);
            } });
        });
        ServerPlayNetworking.registerGlobalReceiver(LOCAL_VIDEO, (server, player, handler, buffer, responseSender) -> {
            UUID id = buffer.readUuid(); String key = buffer.readString(64);
            server.execute(() -> {
                if (!allowPacket(player, 120)) return;
                var map = localVideo.computeIfAbsent(player.getUuid(), ignored -> new HashMap<>());
                map.entrySet().removeIf(entry -> System.currentTimeMillis() - entry.getValue().time() > 3500);
                if (key.matches("[a-zA-Z0-9.-]{1,64}") && subscriptions.getOrDefault(player.getUuid(), Map.of()).containsKey(id)) {
                    map.put(id, new LocalPlayback(key, System.currentTimeMillis()));
                }
                else map.remove(id);
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(PAGE, (server, player, handler, buffer, responseSender) -> {
            BlockPos target = buffer.readBoolean() ? buffer.readBlockPos() : null;
            server.execute(() -> {
                if (!allowPacket(player, 20) || !player.getMainHandStack().isOf(ModContent.PAGE_PEN)) return;
                if (target != null && !near(player, target, 6)) return;
                BrowserToolItem.page(player, player.getMainHandStack(), target, "pageUp");
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(ACTION, (server, player, handler, buffer, responseSender) -> {
            BlockPos pos = buffer.readBlockPos();
            UUID id = buffer.readUuid();
            String json = buffer.readString(4096);
            server.execute(() -> handleAction(player, pos, id, json));
        });
        ServerPlayNetworking.registerGlobalReceiver(AUDIO_SETTINGS, (server, player, handler, buffer, responseSender) -> {
            BlockPos pos = buffer.readBlockPos();
            float radius = buffer.readFloat(), volume = buffer.readFloat(), curve = buffer.readFloat();
            int channel = buffer.readVarInt();
            int model = buffer.isReadable() ? buffer.readVarInt() : -1;
            int position = buffer.isReadable() ? buffer.readVarInt() - 1 : -1;
            server.execute(() -> {
                if (!allowPacket(player, 20) || !nearScreen(player, pos, 8) || !holding(player, ModContent.SETTINGS_WAND)
                        || !Float.isFinite(radius) || !Float.isFinite(volume) || !Float.isFinite(curve)) return;
                if (player.getWorld().getBlockEntity(pos) instanceof ScreenBlockEntity screen && BrowserToolItem.mayEdit(player, screen.owner())) {
                    screen.configureAudio(radius, volume, curve, channel);
                    if (screen instanceof SpeakerBlockEntity speaker && model >= 0) speaker.setLayout(model, position);
                }
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(AUDIO_LAYOUT, (server, player, handler, buffer, responseSender) -> {
            BlockPos pos = buffer.readBlockPos();
            UUID session = buffer.readUuid();
            int mode = buffer.readUnsignedByte();
            BlockPos point = mode == 2 ? buffer.readBlockPos() : pos;
            server.execute(() -> {
                if (mode > 2 || player.isSpectator() || !allowPacket(player, 20) || !near(player, pos, 16)
                        || !holding(player, ModContent.SETTINGS_WAND)) return;
                var processor = CityModCompat.processor(player.getWorld().getBlockEntity(pos));
                if (processor == null || !session.equals(processor.sessionId()) || !BrowserToolItem.mayEdit(player, processor.owner())) return;
                var world = player.getServerWorld();
                var layouts = AudioLayouts.get(world);
                if (mode == 1) {
                    layouts.remove(session);
                } else if (mode == 2) {
                    if (!world.isInBuildLimit(point) || !world.getWorldBorder().contains(point) || point.getSquaredDistance(pos) > 118 * 118) {
                        sendAudioPlan(player, processor, "收听点需在处理器 118 格内且位于世界边界内");
                        return;
                    }
                    var plan = layouts.automatic(world, processor, point, player.getHorizontalFacing());
                    if (plan == null) {
                        sendAudioPlan(player, processor, "收听点附近没有足够的空位或区块尚未加载");
                        return;
                    }
                    layouts.set(session, plan);
                    layouts.applyExisting(world, processor, plan);
                }
                sendAudioPlan(player, processor);
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(SETTINGS, (server, player, handler, buffer, responseSender) -> {
            BlockPos pos = buffer.readBlockPos();
            float width = buffer.readFloat(), height = buffer.readFloat();
            float rx = buffer.readFloat(), ry = buffer.readFloat(), rz = buffer.readFloat();
            float ox = buffer.readFloat(), oy = buffer.readFloat(), oz = buffer.readFloat();
            server.execute(() -> {
                if (!allowPacket(player, 20) || !nearScreen(player, pos, 8) || !holding(player, ModContent.SETTINGS_WAND)) return;
                if (player.getWorld().getBlockEntity(pos) instanceof ScreenBlockEntity screen && BrowserToolItem.mayEdit(player, screen.owner()) &&
                        Float.isFinite(width) && Float.isFinite(height) && Float.isFinite(rx) && Float.isFinite(ry) && Float.isFinite(rz)
                        && Float.isFinite(ox) && Float.isFinite(oy) && Float.isFinite(oz)) {
                    screen.configure(width, height, rx, ry, rz, ox, oy, oz);
                }
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(FRAME_RESYNC, (server, player, handler, buffer, responseSender) -> {
            UUID id = buffer.readUuid();
            server.execute(() -> {
                if (allowPacket(player, 120) && subscriptions.getOrDefault(player.getUuid(), Map.of()).containsKey(id)) {
                    BrowserRuntime.resyncFrame(id, player.getUuid());
                }
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(WATCH, (server, player, handler, buffer, responseSender) -> {
            int count = buffer.readVarInt();
            if (count < 0 || count > 64) return;
            ArrayList<BlockPos> positions = new ArrayList<>();
            for (int i = 0; i < count; i++) positions.add(buffer.readBlockPos());
            server.execute(() -> {
                if (!allowPacket(player, 120)) return;
                Map<UUID, Subscription> map = subscriptions.computeIfAbsent(player.getUuid(), key -> new HashMap<>());
                map.entrySet().removeIf(entry -> entry.getValue().screen && entry.getValue().video);
                for (BlockPos pos : positions) {
                    if (!nearScreen(player, pos, 96)) continue;
                    if (player.getWorld().getBlockEntity(pos) instanceof ScreenBlockEntity screen && screen.sessionId() != null) {
                        map.put(screen.sessionId(), new Subscription(screen.sessionId(), pos, dimension(player), System.currentTimeMillis(), true, true));
                    }
                }
            });
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> { BrowserRuntime.viewerDisconnected(handler.player.getUuid()); remove(handler.player.getUuid()); });
    }

    private static boolean allowPacket(ServerPlayerEntity player, int limit) {
        long now = System.currentTimeMillis();
        long[] bucket = rateLimits.computeIfAbsent(player.getUuid(), key -> new long[]{now, 0});
        if (now - bucket[0] > 1000) { bucket[0] = now; bucket[1] = 0; }
        return ++bucket[1] <= limit;
    }

    private static boolean holding(ServerPlayerEntity player, net.minecraft.item.Item item) {
        return player.getMainHandStack().isOf(item) || player.getOffHandStack().isOf(item);
    }

    private static boolean near(ServerPlayerEntity player, BlockPos pos, double range) {
        return player.getWorld().isChunkLoaded(pos) && player.squaredDistanceTo(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= range * range;
    }

    private static boolean nearScreen(ServerPlayerEntity player, BlockPos pos, double range) {
        return player.getWorld().isChunkLoaded(pos)
                && player.getWorld().getBlockEntity(pos) instanceof ScreenBlockEntity screen
                && (near(player, pos, range) || ScreenGeometry.distanceSquared(screen, player.getEyePos()) <= range * range);
    }

    private static String dimension(ServerPlayerEntity player) { return player.getWorld().getRegistryKey().getValue().toString(); }

    private static void handleAction(ServerPlayerEntity player, BlockPos pos, UUID id, String json) {
        if (!allowPacket(player, 100)) return;
        Control control = controls.get(player.getUuid());
        if (control == null || !control.session.equals(id) || !control.position.equals(pos) || !control.dimension.equals(dimension(player)) || !near(player, pos, 16)) return;
        var processor = CityModCompat.processor(player.getWorld().getBlockEntity(pos));
        if (processor == null || !processor.sessionId().equals(id) ||
                !BrowserToolItem.mayEdit(player, processor.owner())) return;
        if (!holding(player, control.manage ? ModContent.SETTINGS_WAND : ModContent.MOUSE)) return;
        try {
            JsonObject action = JsonParser.parseString(json).getAsJsonObject();
            String type = action.get("type").getAsString();
            if (type.equals("refreshState")) BrowserRuntime.state(processor, player);
            else if (INPUT_ACTIONS.contains(type) && !control.manage || MANAGE_ACTIONS.contains(type) && control.manage) {
                BrowserRuntime.action(processor, action, player);
            }
            subscriptions.computeIfAbsent(player.getUuid(), key -> new HashMap<>()).put(id,
                    new Subscription(id, pos, dimension(player), System.currentTimeMillis(), false, true));
        } catch (RuntimeException ignored) { sendError(player, "浏览器请求无效"); }
    }

    public static void openScreenSettings(ServerPlayerEntity player, ScreenBlockEntity screen) {
        PacketByteBuf buffer = PacketByteBufs.create();
        buffer.writeString(screen instanceof CityScreenBlockEntity ? "city_screen" : "screen"); buffer.writeBlockPos(screen.getPos());
        buffer.writeFloat(screen.width()); buffer.writeFloat(screen.height());
        buffer.writeFloat(screen.rotationX()); buffer.writeFloat(screen.rotationY()); buffer.writeFloat(screen.rotationZ());
        buffer.writeFloat(screen.offsetX()); buffer.writeFloat(screen.offsetY()); buffer.writeFloat(screen.offsetZ());
        buffer.writeFloat(screen.audioRadius()); buffer.writeFloat(screen.audioVolume()); buffer.writeFloat(screen.audioCurve()); buffer.writeVarInt(screen.audioChannel());
        ServerPlayNetworking.send(player, OPEN, buffer);
    }

    public static void openAudioSettings(ServerPlayerEntity player, ScreenBlockEntity screen) {
        var buffer = PacketByteBufs.create(); buffer.writeString("audio"); buffer.writeBlockPos(screen.getPos());
        buffer.writeFloat(screen.audioRadius()); buffer.writeFloat(screen.audioVolume()); buffer.writeFloat(screen.audioCurve()); buffer.writeVarInt(screen.audioChannel());
        if (screen instanceof SpeakerBlockEntity speaker) {
            buffer.writeVarInt(speaker.layoutModel());
            buffer.writeVarInt(speaker.channelPosition() + 1);
        }
        ServerPlayNetworking.send(player, OPEN, buffer);
    }

    public static void sendAudioPlan(ServerPlayerEntity player, ProcessorBlockEntity processor) {
        sendAudioPlan(player, processor, "");
    }

    private static void sendAudioPlan(ServerPlayerEntity player, ProcessorBlockEntity processor, String message) {
        if (!ServerPlayNetworking.canSend(player, AUDIO_LAYOUT)) return;
        var world = player.getServerWorld();
        var plan = AudioLayouts.get(world).plan(processor.sessionId());
        PacketByteBuf buffer = PacketByteBufs.create();
        buffer.writeUuid(processor.sessionId());
        buffer.writeString(dimension(player));
        buffer.writeBlockPos(processor.getPos());
        buffer.writeString(message);
        buffer.writeBoolean(plan != null && plan.automatic());
        if (plan != null && plan.automatic()) {
            buffer.writeBlockPos(plan.listener());
            buffer.writeVarInt(plan.model().ordinal());
            buffer.writeVarInt(plan.targets().size());
            for (var target : plan.targets().entrySet()) {
                buffer.writeVarInt(target.getKey().ordinal());
                buffer.writeBlockPos(target.getValue());
            }
        }
        ServerPlayNetworking.send(player, AUDIO_LAYOUT, buffer);
    }

    public static void openProcessor(ServerPlayerEntity player, ProcessorBlockEntity processor, boolean interact) {
        UUID id = processor.sessionId();
        controls.put(player.getUuid(), new Control(id, processor.getPos(), dimension(player), !interact));
        subscriptions.computeIfAbsent(player.getUuid(), key -> new HashMap<>()).put(id,
                new Subscription(id, processor.getPos(), dimension(player), System.currentTimeMillis(), false, true));
        PacketByteBuf buffer = PacketByteBufs.create();
        buffer.writeString(interact ? "browser" : "processor"); buffer.writeBlockPos(processor.getPos());
        buffer.writeUuid(id); buffer.writeString(BrowserRuntime.cachedState(id), 32767);
        ServerPlayNetworking.send(player, OPEN, buffer);
        BrowserRuntime.state(processor, player);
    }

    public static void sendState(ServerPlayerEntity player, UUID id, String json) {
        JsonObject state;
        try { state = JsonParser.parseString(json).getAsJsonObject(); } catch (RuntimeException e) { return; }
        state.add("audioSources", AudioRoutingState.get(player.getServerWorld()).sources(player.getServerWorld(), id));
        PacketByteBuf buffer = PacketByteBufs.create(); buffer.writeUuid(id); buffer.writeString(state.toString(), 32767);
        ServerPlayNetworking.send(player, STATE, buffer);
    }

    public static void saved(ServerPlayerEntity player, UUID session, UUID request) {
        PacketByteBuf buffer = PacketByteBufs.create();
        buffer.writeUuid(session); buffer.writeUuid(request);
        ServerPlayNetworking.send(player, SAVED, buffer);
    }

    public static void broadcastState(UUID id, String json) {
        for (ServerPlayerEntity player : onlinePlayers.values()) {
            Map<UUID, Subscription> map = subscriptions.get(player.getUuid());
            if (map != null && map.containsKey(id)) sendState(player, id, json);
        }
    }

    private static final MediaBandwidth MEDIA_BANDWIDTH = new MediaBandwidth();

    private static final Map<UUID, ServerPlayerEntity> onlinePlayers = new HashMap<>();

    public static void sendError(ServerPlayerEntity player, String error) {
        PacketByteBuf buffer = PacketByteBufs.create(); buffer.writeString(error, 2048);
        ServerPlayNetworking.send(player, ERROR, buffer);
    }

    public static void expireSubscriptions(MinecraftServer server) {
        onlinePlayers.clear();
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) onlinePlayers.put(player.getUuid(), player);
        long now = System.currentTimeMillis();
        if (now - lastAudibleSubscriptions >= 1000) {
            lastAudibleSubscriptions = now;
            for (ServerPlayerEntity player : onlinePlayers.values()) {
                var all = AudioRoutingState.get(player.getServerWorld()).devices(player.getServerWorld());
                Set<UUID> speakerSessions = new HashSet<>();
                for (var device : all) if (device.speaker()) speakerSessions.add(device.session());
                for (var device : all) {
                    if (device.speaker() != speakerSessions.contains(device.session()) || device.volume() <= 0
                            || !player.getWorld().isChunkLoaded(device.pos())
                            || player.squaredDistanceTo(device.pos().getX() + .5 + device.ox(), device.pos().getY() + .5 + device.oy(),
                            device.pos().getZ() + .5 + device.oz()) > device.radius() * device.radius()) continue;
                    var playerSubscriptions = subscriptions.computeIfAbsent(player.getUuid(), key -> new HashMap<>());
                    var existing = playerSubscriptions.get(device.session());
                    long lease = existing != null && existing.screen ? 5000 : 12000;
                    if (existing == null || !existing.video || now - existing.time > lease) {
                        playerSubscriptions.put(device.session(),
                                new Subscription(device.session(), device.pos(), dimension(player), now, true, false));
                    }
                }
            }
        }
        subscriptions.entrySet().removeIf(entry -> {
            ServerPlayerEntity player = onlinePlayers.get(entry.getKey());
            if (player == null) return true;
            entry.getValue().entrySet().removeIf(sub -> {
                Subscription value = sub.getValue();
                if (!value.dimension.equals(dimension(player)) || now - value.time > (value.screen ? 5000 : 12000)
                        || !(value.screen ? nearScreen(player, value.anchor, 96) : near(player, value.anchor, 16))) return true;
                if (value.screen) return !(player.getWorld().getBlockEntity(value.anchor) instanceof ScreenBlockEntity screen) || !value.session.equals(screen.sessionId());
                var processor = CityModCompat.processor(player.getWorld().getBlockEntity(value.anchor));
                return processor == null || !value.session.equals(processor.sessionId());
            });
            return entry.getValue().isEmpty();
        });
    }

    public static Map<UUID, Set<UUID>> viewers() {
        Map<UUID, Set<UUID>> result = new HashMap<>();
        subscriptions.forEach((player, map) -> map.forEach((id, sub) -> result.computeIfAbsent(id, key -> new HashSet<>()).add(player)));
        return result;
    }

    public static boolean wantsVideo(UUID player, UUID session) {
        var map = subscriptions.get(player);
        var subscription = map == null ? null : map.get(session);
        return subscription != null && subscription.video;
    }

    public static boolean sendFrame(UUID id, long sequence, byte[] jpeg, byte[] delta, long baseSequence, UUID recipient) {
        ServerPlayerEntity player = onlinePlayers.get(recipient);
        if (player == null || !wantsVideo(recipient, id)) return false;
        boolean useDelta = delta != null && ServerPlayNetworking.canSend(player, FRAME_DELTA);
        byte[] payload = useDelta ? delta : jpeg;
        int count = (payload.length + FrameDelta.PART_SIZE - 1) / FrameDelta.PART_SIZE;
        if (!MEDIA_BANDWIDTH.reserve(recipient, payload.length + count * 96, System.nanoTime())) return false;
        for (int chunk = 0; chunk < count; chunk++) {
            int start = chunk * FrameDelta.PART_SIZE;
            PacketByteBuf buffer = PacketByteBufs.create();
            buffer.writeUuid(id);
            buffer.writeLong(sequence);
            if (useDelta) buffer.writeLong(baseSequence);
            buffer.writeVarInt(payload.length);
            buffer.writeVarInt(chunk);
            buffer.writeVarInt(count);
            int length = Math.min(FrameDelta.PART_SIZE, payload.length - start);
            buffer.writeVarInt(length);
            buffer.writeBytes(payload, start, length);
            ServerPlayNetworking.send(player, useDelta ? FRAME_DELTA : FRAME, buffer);
        }
        return true;
    }

    public static Set<UUID> audioListeners(UUID id, Set<UUID> recipients) {
        var sources = new HashMap<net.minecraft.server.world.ServerWorld, java.util.List<AudioRoutingState.Device>>();
        Set<UUID> listeners = new HashSet<>();
        for (UUID recipient : recipients) {
            ServerPlayerEntity player = onlinePlayers.get(recipient);
            Map<UUID, Subscription> map = subscriptions.get(recipient);
            if (player == null || map == null || !map.containsKey(id) || localVideo(recipient, id)
                    || !ServerPlayNetworking.canSend(player, AUDIO)) continue;
            var eye = player.getEyePos();
            for (var source : sources.computeIfAbsent(player.getServerWorld(), w -> AudioRoutingState.get(w).activeSources(w, id))) {
                // Keep a short pre-roll as a player approaches the range boundary.
                double radius = source.radius() + 2;
                if (source.volume() > 0 && eye.squaredDistanceTo(source.pos().getX() + .5 + source.ox(),
                        source.pos().getY() + .5 + source.oy(), source.pos().getZ() + .5 + source.oz()) < radius * radius) {
                    listeners.add(recipient);
                    break;
                }
            }
        }
        return listeners;
    }

    public static void sendAudio(UUID id, long sequence, byte[] pcm, byte[] compressed, Set<UUID> recipients) {
        for (UUID recipient : recipients) {
            ServerPlayerEntity player = onlinePlayers.get(recipient);
            Map<UUID, Subscription> map = subscriptions.get(recipient);
            if (player == null || map == null || !map.containsKey(id) || localVideo(recipient, id) || !ServerPlayNetworking.canSend(player, AUDIO)) continue;
            boolean useCompressed = compressed != null && ServerPlayNetworking.canSend(player, AUDIO_COMPRESSED);
            byte[] payload = useCompressed ? compressed : pcm;
            if (!MEDIA_BANDWIDTH.reserve(recipient, payload.length + 96, System.nanoTime())) continue;
            PacketByteBuf buffer = PacketByteBufs.create();
            buffer.writeUuid(id);
            buffer.writeLong(sequence);
            if (useCompressed) buffer.writeVarInt(pcm.length);
            buffer.writeByteArray(payload);
            ServerPlayNetworking.send(player, useCompressed ? AUDIO_COMPRESSED : AUDIO, buffer);
        }
    }

    public static BrowserQuality quality(UUID player) { return qualities.getOrDefault(player, BrowserQuality.MEDIUM); }
    private static void remove(UUID player) { MEDIA_BANDWIDTH.remove(player); subscriptions.remove(player); controls.remove(player); rateLimits.remove(player); onlinePlayers.remove(player); qualities.remove(player); frameRates.remove(player); localVideo.remove(player); }
    public static void clear() { MEDIA_BANDWIDTH.clear(); subscriptions.clear(); controls.clear(); rateLimits.clear(); onlinePlayers.clear(); qualities.clear(); frameRates.clear(); localVideo.clear(); }
    private BrowserNetworking() {}
}
