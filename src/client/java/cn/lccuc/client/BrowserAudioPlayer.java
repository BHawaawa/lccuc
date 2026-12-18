package cn.lccuc.client;

import cn.lccuc.Lccuc;
import net.minecraft.client.MinecraftClient;
import net.minecraft.sound.SoundCategory;
import javax.sound.sampled.*;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Bounded PCM playback off the render thread. Each processor is played once, even with multiple screens. */
public final class BrowserAudioPlayer {
    private static final Map<UUID, Stream> streams = new HashMap<>();
    private record Sources(java.util.List<cn.lccuc.browser.SpatialAudio.Source> values, long received) {}
    private static final Map<UUID, Sources> positions = new HashMap<>();
    public static void sources(UUID id, com.google.gson.JsonObject state) {
        var list = new java.util.ArrayList<cn.lccuc.browser.SpatialAudio.Source>();
        try {
            if (state.has("audioSources")) for (var element : state.getAsJsonArray("audioSources")) {
                var source = element.getAsJsonObject();
                list.add(new cn.lccuc.browser.SpatialAudio.Source(source.get("x").getAsDouble(), source.get("y").getAsDouble(),
                        source.get("z").getAsDouble(), source.get("radius").getAsDouble(), source.get("volume").getAsDouble(),
                        source.get("curve").getAsDouble(), source.get("channel").getAsInt(),
                        source.has("model") ? source.get("model").getAsInt() : 0,
                        source.has("position") ? source.get("position").getAsInt() : -1));
                if (list.size() >= 64) break;
            }
        } catch (RuntimeException ignored) { list.clear(); }
        positions.put(id, new Sources(java.util.List.copyOf(list), System.currentTimeMillis()));
    }
    private static volatile float gain = 1;
    private static volatile boolean muted;
    private record Chunk(long sequence, byte[] bytes) {}

    public static void receive(UUID id, long sequence, byte[] bytes) {
        if (bytes.length == 0 || bytes.length > 44100 || bytes.length % 8820 != 0) return;
        if (!streams.containsKey(id) && streams.size() >= 8) return;
        Stream stream = streams.computeIfAbsent(id, key -> new Stream());
        if (sequence <= stream.lastSequence) return;
        stream.lastSequence = sequence;
        stream.received = System.currentTimeMillis();
        Chunk chunk = new Chunk(sequence, bytes);
        if (!stream.queue.offer(chunk)) { stream.queue.poll(); stream.queue.offer(chunk); }
    }

    public static void tick(MinecraftClient client) {
        gain = muted ? 0 : client.options.getSoundVolume(SoundCategory.MASTER) * client.options.getSoundVolume(SoundCategory.RECORDS);
        long now = System.currentTimeMillis();
        positions.entrySet().removeIf(entry -> now - entry.getValue().received > 5000);
        for (var entry : streams.entrySet()) {
            Sources sources = positions.get(entry.getKey());
            if (client.player == null || sources == null || now - sources.received > 3000) entry.getValue().matrix = new float[entry.getValue().outputs * 2];
            else {
                var eye = client.player.getEyePos();
                entry.getValue().matrix = cn.lccuc.browser.SpatialAudio.matrix(sources.values, eye.x, eye.y, eye.z, client.player.getYaw(), entry.getValue().outputs);
            }
        }
        streams.entrySet().removeIf(entry -> {
            if (now - entry.getValue().received < 2000) return false;
            entry.getValue().close(); return true;
        });
    }

    public static void drop(UUID id) { Stream stream = streams.remove(id); if (stream != null) stream.close(); }
    public static void clear() { streams.values().forEach(Stream::close); streams.clear(); positions.clear(); }
    public static boolean muted() { return muted; }
    public static void toggleMute() { muted = !muted; if (muted) gain = 0; }

    private static final class Stream {
        final ArrayBlockingQueue<Chunk> queue = new ArrayBlockingQueue<>(3);
        volatile boolean closed;
        volatile float[] matrix = new float[4];
        volatile int outputs = 2;
        final float[] smoothed = new float[16];
        double lowPassLeft, lowPassRight;
        volatile SourceDataLine line;
        long lastSequence;
        long received = System.currentTimeMillis();
        Stream() {
            Thread worker = new Thread(this::play, "lccuc-browser-audio");
            worker.setDaemon(true); worker.start();
        }
        void play() {
            SourceDataLine output = null;
            try {
                output = openOutput();
                outputs = output.getFormat().getChannels();
                int channels = outputs;
                int stride = channels * 2;
                byte[] multi = channels == 2 ? null : new byte[44100 * channels / 2];
                line = output;
                if (closed) return;
                output.start();
                long previous = 0;
                while (!closed) {
                    Chunk chunk = queue.poll(200, TimeUnit.MILLISECONDS);
                    if (chunk == null) continue;
                    if (previous != 0 && chunk.sequence - previous != chunk.bytes.length / 8820) output.flush();
                    previous = chunk.sequence;
                    byte[] pcm = chunk.bytes;
                    float volume = gain;
                    float[] target = matrix;
                    byte[] mixed = multi == null ? pcm : multi;
                    for (int i = 0, destination = 0; i < pcm.length; i += 4, destination += stride) {
                        int left = (short)((pcm[i] & 255) | pcm[i + 1] << 8);
                        int right = (short)((pcm[i + 2] & 255) | pcm[i + 3] << 8);
                        if (channels > 2) {
                            lowPassLeft += .0336 * (left - lowPassLeft);
                            lowPassRight += .0336 * (right - lowPassRight);
                        }
                        for (int channel = 0; channel < channels; channel++) {
                            int j = 2 * channel;
                            smoothed[j] += ((target.length > j ? target[j] : 0) - smoothed[j]) * .002f;
                            smoothed[j + 1] += ((target.length > j + 1 ? target[j + 1] : 0) - smoothed[j + 1]) * .002f;
                            double leftIn = channel == 3 ? lowPassLeft : left;
                            double rightIn = channel == 3 ? lowPassRight : right;
                            int sample = (int)Math.max(-32768, Math.min(32767, (leftIn * smoothed[j] + rightIn * smoothed[j + 1]) * volume));
                            mixed[destination + j] = (byte)sample;
                            mixed[destination + j + 1] = (byte)(sample >> 8);
                        }
                    }
                    int size = pcm.length * channels / 2;
                    int offset = 0;
                    while (!closed && offset < size) offset += output.write(mixed, offset, size - offset);
                }
            } catch (Exception e) {
                if (!closed) Lccuc.LOGGER.warn("网页音频输出不可用: {}", e.getMessage());
                // Leave this stream registered until its subscription expires, avoiding repeated device opens.
            } finally { if (output != null) output.close(); }
        }
        private static SourceDataLine openOutput() throws LineUnavailableException {
            for (int channels : new int[]{8, 6, 2}) {
                AudioFormat format = new AudioFormat(22050, 16, channels, true, false);
                SourceDataLine candidate = null;
                try {
                    candidate = AudioSystem.getSourceDataLine(format);
                    candidate.open(format, 22050 * channels);
                    return candidate;
                } catch (IllegalArgumentException | LineUnavailableException error) {
                    if (candidate != null) candidate.close();
                    if (channels == 2) throw error;
                }
            }
            throw new LineUnavailableException("No PCM output");
        }
        void close() { closed = true; queue.clear(); SourceDataLine output = line; if (output != null) { output.stop(); output.flush(); output.close(); } }
    }
    private BrowserAudioPlayer() {}
}
