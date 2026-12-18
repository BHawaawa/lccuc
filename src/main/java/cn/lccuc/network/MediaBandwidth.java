package cn.lccuc.network;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Limits aggregate and per-viewer real-time media before the networking queue is populated. */
public final class MediaBandwidth {
    public static final int GLOBAL_BYTES = 2_250_000;
    private static final int VIEWER_BYTES = 337_500;
    private static final long SECOND_NS = 1_000_000_000L;
    private final Window global = new Window();
    private final Map<UUID, Window> players = new HashMap<>();

    public boolean reserve(UUID player, int bytes, long now) {
        if (bytes <= 0 || bytes > GLOBAL_BYTES) return false;
        Window viewer = players.computeIfAbsent(player, ignored -> new Window());
        global.expire(now, SECOND_NS);
        viewer.expire(now, 3 * SECOND_NS);
        if (global.bytes > GLOBAL_BYTES - bytes || viewer.bytes > VIEWER_BYTES - bytes) return false;
        global.add(now, bytes);
        viewer.add(now, bytes);
        return true;
    }

    public void remove(UUID player) { players.remove(player); }
    public void clear() { players.clear(); global.entries.clear(); global.bytes = 0; }

    private record Entry(long time, int size) {}

    private static final class Window {
        private final ArrayDeque<Entry> entries = new ArrayDeque<>();
        private int bytes;
        void expire(long now, long age) {
            while (!entries.isEmpty() && now - entries.peekFirst().time >= age) bytes -= entries.removeFirst().size;
        }
        void add(long now, int size) {
            entries.addLast(new Entry(now, size));
            bytes += size;
        }
    }
}
